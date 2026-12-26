package com.ruoyi.knows.turn;

import com.alibaba.fastjson2.JSON;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.utils.SecurityUtils;
import com.ruoyi.knows.ai.budget.AiPlatformBudgetGuard;
import com.ruoyi.knows.auth.KnowsAuthRevocationBus;
import com.ruoyi.knows.common.OwnerAccess;
import com.ruoyi.knows.common.QuotaRateLimiter;
import com.ruoyi.knows.common.QuotaReservation;
import com.ruoyi.knows.common.logging.TraceIds;
import com.ruoyi.knows.config.KnowsTurnConfig;
import com.ruoyi.knows.contract.KnowsErrorCode;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import com.ruoyi.knows.domain.KnowsChatTurn;
import com.ruoyi.knows.mapper.KnowsChatTurnMapper;
import com.ruoyi.knows.observability.KnowsMetrics;
import com.ruoyi.knows.queue.TaskQueue;
import com.ruoyi.knows.queue.TaskStream;
import com.ruoyi.knows.queue.TaskSubmitRequest;
import com.ruoyi.knows.queue.TaskTypes;
import com.ruoyi.knows.rag.RagCitation;
import com.ruoyi.knows.service.IKnowsSessionService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * M2 回合服务：负责提交幂等/活跃冲突校验、可续传 SSE 订阅（15s 具名 heartbeat，断连不杀 worker）、
 * 小程序自适应轮询增量拉取与协作式取消。
 */
@Service
public class TurnService {

    private static final Logger log = LoggerFactory.getLogger(TurnService.class);
    private static final int CONTENT_MAX_LEN = 4000;
    private static final int[] ADAPTIVE_POLL_DELAYS = {500, 800, 1000, 1400, 2000};
    private static final long SSE_POLL_INTERVAL_MS = 250L;

    private final KnowsChatTurnMapper turnMapper;
    private final IKnowsSessionService sessionService;
    private final QuotaRateLimiter quotaRateLimiter;
    private final AiPlatformBudgetGuard budgetGuard;
    private final TaskQueue taskQueue;
    private final TurnEventStore eventStore;
    private final TurnCancelSignalBus cancelBus;
    private final TurnSseSubscriptionLimiter sseLimiter;
    private final KnowsTurnConfig config;
    private final TransactionTemplate transactionTemplate;
    private final ScheduledExecutorService scheduledExecutor;
    private final KnowsAuthRevocationBus revocationBus;
    private final ConcurrentHashMap<Long, QuotaReservation> localReservations = new ConcurrentHashMap<>();
    private final Set<ActiveSse> activeSses = ConcurrentHashMap.newKeySet();
    private KnowsMetrics metrics = KnowsMetrics.NOOP;
    private AutoCloseable revocationSub;

    public TurnService(KnowsChatTurnMapper turnMapper, IKnowsSessionService sessionService,
                       QuotaRateLimiter quotaRateLimiter, AiPlatformBudgetGuard budgetGuard,
                       TaskQueue taskQueue, TurnEventStore eventStore,
                       TurnCancelSignalBus cancelBus, TurnSseSubscriptionLimiter sseLimiter,
                       KnowsTurnConfig config, PlatformTransactionManager transactionManager,
                       @Qualifier("scheduledExecutorService") ScheduledExecutorService scheduledExecutor,
                       KnowsAuthRevocationBus revocationBus) {
        this.turnMapper = turnMapper;
        this.sessionService = sessionService;
        this.quotaRateLimiter = quotaRateLimiter;
        this.budgetGuard = budgetGuard;
        this.taskQueue = taskQueue;
        this.eventStore = eventStore;
        this.cancelBus = cancelBus;
        this.sseLimiter = sseLimiter;
        this.config = config;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.scheduledExecutor = scheduledExecutor;
        this.revocationBus = revocationBus;
    }

    @Autowired(required = false)
    public void setMetrics(KnowsMetrics metrics) {
        this.metrics = metrics == null ? KnowsMetrics.NOOP : metrics;
    }

    @PostConstruct
    void initRevocationListener() {
        if (revocationBus != null) {
            this.revocationSub = revocationBus.subscribe(this::onAuthRevoked);
        }
    }

    @PreDestroy
    void destroyRevocationListener() {
        if (revocationSub != null) {
            try {
                revocationSub.close();
            } catch (Exception ignored) {
                // 关闭监听忽略
            }
        }
    }

    private void onAuthRevoked(KnowsAuthRevocationBus.RevocationEvent event) {
        if (event == null || event.userId() == null) return;
        for (ActiveSse sub : activeSses) {
            boolean matchUser = event.userId().equals(sub.userId());
            boolean matchSid = event.sessionId() == null || event.sessionId().isBlank()
                    || event.sessionId().equals(sub.authSessionId());
            if (matchUser && matchSid) {
                metrics.recordSseEvent("revoked_close");
                sub.terminateRevoked();
            }
        }
    }

    /** 提交新回合：幂等去重 → 单活跃冲突 409 → 配额预占 → 同事务落 turn + task + outbox */
    public TurnSubmitResult submitTurn(String sessionId, String content, String idempotencyKey, Long retryOfTurnId) {
        validateSubmitInput(sessionId, content, idempotencyKey);
        sessionService.validateActive(sessionId);
        Long userId = SecurityUtils.getUserId();
        String normKey = idempotencyKey.trim();

        KnowsChatTurn existing = turnMapper.selectBySessionAndIdemp(sessionId, normKey);
        if (existing != null) {
            verifyOwner(existing, userId);
            return toSubmitResult(existing, true);
        }
        KnowsChatTurn active = turnMapper.selectActiveBySession(sessionId);
        if (active != null) {
            throw new ServiceException("当前会话已有进行中的回复，请稍候（turnId=" + active.getTurnId() + "）", 409);
        }

        // 平台预算预检（独立于角色配额）+ 角色配额原子预占
        try (AiPlatformBudgetGuard.Permit ignored = budgetGuard.checkAndAcquire(userId)) {
            // 仅校验预算未触线，立即释放用户并发槽留给实际 AI 调用
        }
        QuotaReservation reservation = quotaRateLimiter.reserve(
                OwnerAccess.currentRoleId(), userId, QuotaRateLimiter.API_TYPE_AI);
        String traceId = TraceIds.normalize(TraceIds.current());
        if (traceId == null) {
            traceId = TraceIds.generate();
        }
        final String effectiveTraceId = traceId;
        try {
            KnowsChatTurn created = transactionTemplate.execute(status -> {
                KnowsChatTurn turn = new KnowsChatTurn();
                turn.setSessionId(sessionId);
                turn.setUserId(userId);
                turn.setIdempotencyKey(normKey);
                turn.setActiveSessionLock(sessionId);
                turn.setRetryOfTurnId(retryOfTurnId);
                turn.setUserContent(content);
                turn.setStatus(TurnStatus.QUEUED.name());
                turn.setCancelRequested(0);
                turn.setLastSeq(0);
                turn.setQuotaSettled(0);
                turn.setTraceId(effectiveTraceId);
                turn.setDelFlag("0");
                turnMapper.insert(turn);

                String payload = "{\"turnId\":" + turn.getTurnId() + "}";
                taskQueue.submit(TaskSubmitRequest.builder()
                        .taskKey("ai-turn:" + turn.getTurnId())
                        .taskType(TaskTypes.AI_TURN)
                        .stream(TaskStream.AI_TURN)
                        .bizType("chat_turn")
                        .bizId(String.valueOf(turn.getTurnId()))
                        .userId(userId)
                        .payload(payload)
                        .traceId(effectiveTraceId)
                        .maxAttempts(TaskTypes.TURN_MAX_ATTEMPTS)
                        .build());
                return turn;
            });
            if (created == null || created.getTurnId() == null) {
                reservation.release();
                throw new ServiceException("回合创建失败，请重试", 500);
            }
            localReservations.put(created.getTurnId(), reservation);
            return toSubmitResult(created, false);
        } catch (DuplicateKeyException dup) {
            reservation.release();
            KnowsChatTurn dedup = turnMapper.selectBySessionAndIdemp(sessionId, normKey);
            if (dedup != null) {
                return toSubmitResult(dedup, true);
            }
            throw new ServiceException("当前会话已有进行中的回复，请稍候", 409);
        } catch (RuntimeException e) {
            reservation.release();
            throw e;
        }
    }

    /** 查询回合当前快照（含终态正文与引用） */
    public TurnEventsResponse getTurnSnapshot(Long turnId) {
        KnowsChatTurn turn = requireOwnedTurn(turnId);
        return buildEventsResponse(turn, List.of(), 0);
    }

    /** 小程序自适应轮询：按 afterSeq 拉取增量事件并返回建议下次轮询延迟 */
    public TurnEventsResponse pollEvents(Long turnId, int afterSeq, int limit) {
        KnowsChatTurn turn = requireOwnedTurn(turnId);
        List<TurnEventEnvelope> events = eventStore.readAfter(turnId, afterSeq, limit);
        int delayIdx = events.isEmpty() ? 2 : 0;
        return buildEventsResponse(turn, events, delayIdx);
    }

    /** Web 可续传 SSE 订阅：支持 afterSeq / Last-Event-ID、15s 具名 heartbeat；断连仅退订不中止 worker */
    public SseEmitter subscribeSse(Long turnId, int afterSeq) {
        KnowsChatTurn turn = requireOwnedTurn(turnId);
        TurnSseSubscriptionLimiter.Lease lease = sseLimiter.acquire(turn.getUserId());
        metrics.recordSseEvent(afterSeq > 0 ? "resume" : "connect");
        long timeoutMs = config == null ? 300_000L : Math.max(30_000L, config.getSseTimeoutMs());
        SseEmitter emitter = new SseEmitter(timeoutMs);
        AtomicBoolean closed = new AtomicBoolean(false);
        AtomicInteger cursor = new AtomicInteger(Math.max(0, afterSeq));

        ScheduledFuture<?>[] futures = new ScheduledFuture<?>[2];
        String authSid = resolveCurrentAuthSessionId();
        ActiveSse[] holder = new ActiveSse[1];
        Runnable cleanup = () -> {
            if (closed.compareAndSet(false, true)) {
                if (holder[0] != null) activeSses.remove(holder[0]);
                for (ScheduledFuture<?> f : futures) {
                    if (f != null) f.cancel(false);
                }
                lease.close();
            }
        };
        holder[0] = new ActiveSse(turn.getUserId(), authSid, turnId, emitter, cursor, cleanup);
        activeSses.add(holder[0]);
        emitter.onCompletion(cleanup);
        emitter.onTimeout(() -> {
            metrics.recordSseEvent("timeout");
            cleanup.run();
            emitter.complete();
        });
        emitter.onError(ex -> cleanup.run());

        // 首次同步回放已有事件；若已终态立即完成
        if (drainToEmitter(turnId, emitter, cursor, closed)) {
            cleanup.run();
            emitter.complete();
            return emitter;
        }

        long hbMs = config == null ? 15_000L : Math.max(5_000L, config.getHeartbeatMs());
        futures[0] = scheduledExecutor.scheduleAtFixedRate(() -> {
            if (closed.get()) return;
            try {
                Map<String, Object> hb = Map.of("serverTime", System.currentTimeMillis(), "lastSeq", cursor.get());
                emitter.send(SseEmitter.event().name(TurnEventType.HEARTBEAT.eventName()).data(hb));
            } catch (IOException | IllegalStateException e) {
                cleanup.run();
            }
        }, hbMs, hbMs, TimeUnit.MILLISECONDS);

        futures[1] = scheduledExecutor.scheduleWithFixedDelay(() -> {
            if (closed.get()) return;
            try {
                if (drainToEmitter(turnId, emitter, cursor, closed)) {
                    cleanup.run();
                    emitter.complete();
                }
            } catch (Exception e) {
                log.debug("SSE 订阅推送结束 turnId={}: {}", turnId, e.getMessage());
                cleanup.run();
            }
        }, SSE_POLL_INTERVAL_MS, SSE_POLL_INTERVAL_MS, TimeUnit.MILLISECONDS);

        return emitter;
    }

    /** 协作取消回合：QUEUED 直接取消并退还配额，RUNNING 发取消信号由 worker 终止上游 */
    public TurnEventsResponse cancelTurn(Long turnId) {
        KnowsChatTurn turn = requireOwnedTurn(turnId);
        metrics.recordSseEvent("cancel");
        TurnStatus status = TurnStatus.parse(turn.getStatus());
        if (status.isTerminal()) {
            return buildEventsResponse(turn, List.of(), 0);
        }
        if (status == TurnStatus.QUEUED && turnMapper.cancelQueued(turnId, new Date()) == 1) {
            taskQueue.cancel("ai-turn:" + turnId);
            QuotaReservation reservation = localReservations.remove(turnId);
            if (reservation != null) {
                reservation.release();
            }
            int nextSeq = (turn.getLastSeq() == null ? 0 : turn.getLastSeq()) + 1;
            eventStore.append(TurnEventEnvelope.of(turnId, nextSeq, TurnEventType.DONE,
                    Map.of("status", TurnStatus.CANCELLED.name(), "cancelled", true)));
            turnMapper.updateLastSeq(turnId, nextSeq);
            return buildEventsResponse(turnMapper.selectById(turnId), List.of(), 0);
        }
        turnMapper.requestCancel(turnId);
        cancelBus.publishCancel(turnId);
        return buildEventsResponse(turnMapper.selectById(turnId), List.of(), 0);
    }

    private boolean drainToEmitter(Long turnId, SseEmitter emitter, AtomicInteger cursor, AtomicBoolean closed) {
        if (closed.get()) {
            return true;
        }
        List<TurnEventEnvelope> batch = eventStore.readAfter(turnId, cursor.get(), 100);
        for (TurnEventEnvelope env : batch) {
            if (closed.get()) return true;
            try {
                emitter.send(SseEmitter.event()
                        .id(String.valueOf(env.seq()))
                        .name(env.type())
                        .data(env));
                cursor.set(env.seq());
                if (TurnEventType.fromEventName(env.type()).isTerminal()) {
                    return true;
                }
            } catch (IOException | IllegalStateException e) {
                closed.set(true);
                return true;
            }
        }
        KnowsChatTurn latest = turnMapper.selectById(turnId);
        if (latest == null) {
            return true;
        }
        TurnStatus status = TurnStatus.parse(latest.getStatus());
        if (status.isTerminal()) {
            localReservations.remove(turnId);
            // 极端兜底：若事件表已过 7 天清理且客户首次拉取，合成终态快照避免丢正文
            if (cursor.get() == 0 && latest.getAssistantContent() != null && !latest.getAssistantContent().isBlank()) {
                try {
                    TurnEventEnvelope synthDelta = TurnEventEnvelope.of(turnId, 1, TurnEventType.DELTA,
                            Map.of("content", latest.getAssistantContent()));
                    TurnEventEnvelope synthDone = TurnEventEnvelope.of(turnId, 2, TurnEventType.DONE,
                            Map.of("status", status.name(), "recordId", latest.getRecordId() == null ? 0L : latest.getRecordId()));
                    emitter.send(SseEmitter.event().id("1").name(synthDelta.type()).data(synthDelta));
                    emitter.send(SseEmitter.event().id("2").name(synthDone.type()).data(synthDone));
                } catch (IOException | IllegalStateException ignored) {
                    // 客户端断开忽略
                }
            }
            return true;
        }
        return false;
    }

    private KnowsChatTurn requireOwnedTurn(Long turnId) {
        if (turnId == null || turnId <= 0) {
            throw new ServiceException("回合ID无效", 400);
        }
        KnowsChatTurn turn = turnMapper.selectById(turnId);
        if (turn == null) {
            throw new ServiceException("回合不存在", 404);
        }
        verifyOwner(turn, SecurityUtils.getUserId());
        return turn;
    }

    private static void verifyOwner(KnowsChatTurn turn, Long currentUserId) {
        if (turn.getUserId() == null || !turn.getUserId().equals(currentUserId)) {
            throw new ServiceException("无权访问该对话回合", 403);
        }
    }

    private static void validateSubmitInput(String sessionId, String content, String idempotencyKey) {
        if (sessionId == null || sessionId.isBlank()) {
            throw new ServiceException("会话ID不能为空", 400);
        }
        if (content == null || content.isBlank()) {
            throw new ServiceException("消息内容不能为空", 400);
        }
        if (content.length() > CONTENT_MAX_LEN) {
            throw new ServiceException("消息内容过长，请精简后重试", 400);
        }
        if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.trim().length() > 64) {
            throw new ServiceException("Idempotency-Key 不能为空且不超过 64 字符", 400);
        }
    }

    private static TurnSubmitResult toSubmitResult(KnowsChatTurn turn, boolean deduplicated) {
        return new TurnSubmitResult(turn.getTurnId(), turn.getSessionId(), TurnStatus.parse(turn.getStatus()),
                turn.getLastSeq() == null ? 0 : turn.getLastSeq(), deduplicated,
                turn.getTraceId() == null ? "" : turn.getTraceId(), turn.getCreateTime());
    }

    private static TurnEventsResponse buildEventsResponse(KnowsChatTurn turn, List<TurnEventEnvelope> events, int delayIdx) {
        TurnStatus status = TurnStatus.parse(turn.getStatus());
        boolean completed = status.isTerminal();
        int nextDelay = completed ? 0 : ADAPTIVE_POLL_DELAYS[Math.min(delayIdx, ADAPTIVE_POLL_DELAYS.length - 1)];
        List<RagCitation> citations = turn.getCitationsJson() == null || turn.getCitationsJson().isBlank()
                ? List.of() : JSON.parseArray(turn.getCitationsJson(), RagCitation.class);
        return new TurnEventsResponse(turn.getTurnId(), turn.getSessionId(), status,
                turn.getLastSeq() == null ? 0 : turn.getLastSeq(), completed, nextDelay, events,
                turn.getAssistantContent(), citations, turn.getRecordId(), turn.getErrorCode(), turn.getErrorMsg());
    }

    private static String resolveCurrentAuthSessionId() {
        try {
            return SecurityUtils.getLoginUser().getToken();
        } catch (Exception e) {
            return null;
        }
    }

    private record ActiveSse(Long userId, String authSessionId, Long turnId,
                             SseEmitter emitter, AtomicInteger cursor, Runnable cleanup) {
        void terminateRevoked() {
            try {
                TurnEventEnvelope err = TurnEventEnvelope.of(turnId, cursor.get() + 1, TurnEventType.ERROR,
                        Map.of("code", KnowsErrorCode.AUTH_SESSION_REVOKED.code(),
                                "message", KnowsErrorCode.AUTH_SESSION_REVOKED.userMessage()));
                emitter.send(SseEmitter.event().name(TurnEventType.ERROR.eventName()).data(err));
            } catch (IOException | IllegalStateException ignored) {
                // 客户端已断开忽略
            } finally {
                cleanup.run();
                try {
                    emitter.complete();
                } catch (Exception ignored) {
                    // 忽略重复关闭
                }
            }
        }
    }
}
