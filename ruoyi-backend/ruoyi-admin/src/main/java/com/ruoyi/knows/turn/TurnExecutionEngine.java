package com.ruoyi.knows.turn;

import com.alibaba.fastjson2.JSON;
import com.ruoyi.knows.ai.gateway.AiChatRequest;
import com.ruoyi.knows.ai.gateway.AiGateway;
import com.ruoyi.knows.ai.gateway.AiGatewayException;
import com.ruoyi.knows.ai.gateway.AiMidStreamException;
import com.ruoyi.knows.ai.gateway.AiStreamChunk;
import com.ruoyi.knows.ai.gateway.AiUsage;
import com.ruoyi.knows.common.KnowsIntent;
import com.ruoyi.knows.common.sse.StreamDeltaFilter;
import com.ruoyi.knows.config.KnowsTurnConfig;
import com.ruoyi.knows.domain.IntentResult;
import com.ruoyi.knows.domain.KnowsChatTurn;
import com.ruoyi.knows.domain.KnowsInterviewSession;
import com.ruoyi.knows.mapper.KnowsChatTurnMapper;
import com.ruoyi.knows.rag.RagCitation;
import com.ruoyi.knows.service.IKnowsChatService;
import com.ruoyi.knows.service.IKnowsSessionService;
import com.ruoyi.knows.service.agent.IntentRouter;
import com.ruoyi.knows.service.impl.KnowsChatRoundWriter;
import com.ruoyi.knows.service.rag.HybridRetriever;
import com.ruoyi.knows.utils.AiStreamErrorSupport;
import com.ruoyi.knows.utils.ScoreBlockParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.stereotype.Component;
import reactor.core.Disposable;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * M2 Worker 侧回合执行引擎：完全从会话快照与回合表取数（严禁调 SecurityUtils/ThreadLocal），
 * 按铁则 6 顺序拼 Prompt → 调 {@link AiGateway#chatStream} → 过滤评分块并按单调 seq 写事件流
 * → 同事务落 {@code knows_chat_record} 与 {@code knows_chat_turn} 终态。
 */
@Component
public class TurnExecutionEngine {

    private static final Logger log = LoggerFactory.getLogger(TurnExecutionEngine.class);
    private static final long STREAM_MAX_WAIT_SECONDS = 300L;

    private final KnowsChatTurnMapper turnMapper;
    private final IKnowsSessionService sessionService;
    private final IKnowsChatService chatService;
    private final IntentRouter intentRouter;
    private final HybridRetriever retriever;
    private final TurnPromptAssembler promptAssembler;
    private final AiGateway aiGateway;
    private final KnowsChatRoundWriter roundWriter;
    private final TurnEventStore eventStore;
    private final TurnCancelSignalBus cancelBus;
    private final KnowsTurnConfig config;

    public TurnExecutionEngine(KnowsChatTurnMapper turnMapper, IKnowsSessionService sessionService,
                               IKnowsChatService chatService, IntentRouter intentRouter,
                               HybridRetriever retriever, TurnPromptAssembler promptAssembler,
                               AiGateway aiGateway, KnowsChatRoundWriter roundWriter,
                               TurnEventStore eventStore, TurnCancelSignalBus cancelBus,
                               KnowsTurnConfig config) {
        this.turnMapper = turnMapper;
        this.sessionService = sessionService;
        this.chatService = chatService;
        this.intentRouter = intentRouter;
        this.retriever = retriever;
        this.promptAssembler = promptAssembler;
        this.aiGateway = aiGateway;
        this.roundWriter = roundWriter;
        this.eventStore = eventStore;
        this.cancelBus = cancelBus;
        this.config = config;
    }

    public void execute(Long turnId, Long taskId) {
        KnowsChatTurn turn = turnMapper.selectById(turnId);
        if (turn == null || TurnStatus.parse(turn.getStatus()).isTerminal()) {
            return;
        }
        AtomicInteger seq = new AtomicInteger(turn.getLastSeq() == null ? 0 : turn.getLastSeq());
        if (Integer.valueOf(1).equals(turn.getCancelRequested())) {
            finishCancelled(turn, seq);
            return;
        }
        if (turnMapper.markRunning(turnId, new Date()) != 1) {
            return;
        }
        KnowsInterviewSession session = sessionService.getSession(turn.getSessionId());
        if (session == null) {
            failTurn(turn, seq, null, null, "SESSION_NOT_FOUND", "会话不存在");
            return;
        }

        emit(turnId, seq, TurnEventType.TURN_STARTED, Map.of("turnId", turnId, "sessionId", turn.getSessionId()));

        IntentResult intentResult = intentRouter.route(turn.getUserContent());
        String intent = intentResult.intent();
        emit(turnId, seq, TurnEventType.INTENT, Map.of(
                "intent", intent, "source", intentResult.source(), "latencyMs", intentResult.latencyMs()));

        IKnowsChatService.PromptHistory ph = chatService.getPromptHistory(
                turn.getSessionId(), TurnPromptAssembler.HISTORY_BUDGET_CHARS, TurnPromptAssembler.HISTORY_MAX_ROUNDS);
        int round = promptAssembler.resolveRound(ph.actualMaxRound(), intent);

        if (KnowsIntent.END.equals(intent)) {
            boolean ended = sessionService.endSessionBySystem(turn.getSessionId());
            String msg = ended ? "已结束本次面试，正在生成复盘总结" : "本次面试已结束";
            Map<String, Object> donePayload = Map.of(
                    "recordId", 0L, "intent", intent, "ended", ended, "status", TurnStatus.SUCCEEDED.name(), "message", msg);
            int finalSeq = emit(turnId, seq, TurnEventType.DONE, donePayload);
            turnMapper.finishTurn(turnId, TurnStatus.SUCCEEDED.name(), round, intent, intentResult.source(),
                    (int) intentResult.latencyMs(), finalSeq, msg, 0L, null, null, null, null, null, 1, new Date());
            return;
        }

        String rolePrompt = promptAssembler.buildRolePrompt(session);
        boolean needRag = !KnowsIntent.CHITCHAT.equals(intent);
        HybridRetriever.RetrievalResult retrieval = needRag
                ? retriever.retrieve(turn.getUserContent(), session.getUserId(), session.getCareerId())
                : HybridRetriever.RetrievalResult.empty();
        List<Map<String, Object>> knowledge = retrieval.items();
        List<RagCitation> citations = toCitations(knowledge);
        String citationsJson = citations.isEmpty() ? null : JSON.toJSONString(citations);
        if (!citations.isEmpty()) {
            emit(turnId, seq, TurnEventType.CITATION, Map.of("citations", citations));
        }

        Prompt prompt = promptAssembler.buildPrompt(rolePrompt, promptAssembler.buildRagSnippet(knowledge),
                ph.messages(), turn.getUserContent(), promptAssembler.intentConstraint(intent));
        streamAndFinalize(turn, taskId, round, intentResult, needRag, retrieval, knowledge, citationsJson, prompt, seq);
    }

    private void streamAndFinalize(KnowsChatTurn turn, Long taskId, int round, IntentResult intentResult,
                                   boolean needRag, HybridRetriever.RetrievalResult retrieval,
                                   List<Map<String, Object>> knowledge, String citationsJson,
                                   Prompt prompt, AtomicInteger seq) {
        Long turnId = turn.getTurnId();
        String intent = intentResult.intent();
        AtomicBoolean cancelled = new AtomicBoolean(false);
        AtomicReference<Disposable> subRef = new AtomicReference<>();
        AtomicReference<Throwable> errorRef = new AtomicReference<>();
        AtomicReference<AiUsage> usageRef = new AtomicReference<>();
        StringBuilder fullAnswer = new StringBuilder();
        StringBuilder deltaBuf = new StringBuilder();
        StreamDeltaFilter deltaFilter = new StreamDeltaFilter();
        CountDownLatch latch = new CountDownLatch(1);
        long[] lastFlush = {System.currentTimeMillis()};
        long flushMs = config == null ? 50L : Math.max(10L, config.getDeltaFlushMs());
        int flushChars = config == null ? 32 : Math.max(8, config.getDeltaFlushChars());

        try (AutoCloseable cancelSub = cancelBus.subscribe(turnId, () -> {
            cancelled.set(true);
            Disposable d = subRef.get();
            if (d != null && !d.isDisposed()) {
                d.dispose();
            }
            latch.countDown();
        })) {
            AiChatRequest req = AiChatRequest.builder()
                    .capability(AiChatRequest.CAP_CHAT)
                    .prompt(prompt)
                    .userId(turn.getUserId())
                    .sessionId(turn.getSessionId())
                    .turnId(turnId)
                    .taskId(taskId)
                    .traceId(turn.getTraceId())
                    .build();

            Disposable sub = aiGateway.chatStream(req).subscribe(
                    chunk -> {
                        if (cancelled.get()) {
                            return;
                        }
                        if (chunk.usage() != null) {
                            usageRef.set(chunk.usage());
                        }
                        if (chunk.text() != null && !chunk.text().isEmpty()) {
                            fullAnswer.append(chunk.text());
                            String safe = deltaFilter.feed(chunk.text());
                            if (!safe.isEmpty()) {
                                deltaBuf.append(safe);
                                long now = System.currentTimeMillis();
                                if (deltaBuf.length() >= flushChars || now - lastFlush[0] >= flushMs) {
                                    emit(turnId, seq, TurnEventType.DELTA, Map.of("content", deltaBuf.toString()));
                                    deltaBuf.setLength(0);
                                    lastFlush[0] = now;
                                }
                            }
                        }
                    },
                    err -> {
                        errorRef.set(err);
                        latch.countDown();
                    },
                    latch::countDown
            );
            subRef.set(sub);
            if (!latch.await(STREAM_MAX_WAIT_SECONDS, TimeUnit.SECONDS)) {
                sub.dispose();
                errorRef.set(new AiGatewayException(AiGatewayException.CODE_TIMEOUT, "AI 流式生成超时", true, 504));
            }
        } catch (Exception e) {
            errorRef.set(e);
        }

        if (cancelled.get() || isCancelFlagSet(turnId)) {
            finishCancelled(turn, seq);
            return;
        }
        if (errorRef.get() != null) {
            Throwable err = errorRef.get();
            String code = err instanceof AiMidStreamException ? AiGatewayException.CODE_MID_STREAM_FAILED
                    : (err instanceof AiGatewayException ge ? ge.getErrorCode() : AiGatewayException.CODE_UPSTREAM_ERROR);
            String msg = "AI生成异常: " + AiStreamErrorSupport.describe(err);
            failTurn(turn, seq, round, intentResult, code, msg);
            return;
        }

        String tail = deltaFilter.finish();
        if (!tail.isEmpty()) {
            deltaBuf.append(tail);
        }
        if (deltaBuf.length() > 0) {
            emit(turnId, seq, TurnEventType.DELTA, Map.of("content", deltaBuf.toString()));
        }

        String full = fullAnswer.toString();
        BigDecimal score = null;
        String suggestion = null;
        if (KnowsIntent.ANSWER.equals(intent)) {
            int sep = ScoreBlockParser.findSeparator(full);
            if (sep >= 0) {
                String block = full.substring(sep + ScoreBlockParser.SEPARATOR.length());
                score = ScoreBlockParser.parseScore(block);
                suggestion = ScoreBlockParser.parseSuggestion(block);
            }
        }
        String body = ScoreBlockParser.stripScoreBlock(full);
        Long refId = knowledge.isEmpty() ? null : toLong(knowledge.get(0).get("knowledgeId"));
        Integer hit = needRag ? (knowledge.isEmpty() ? 0 : 1) : null;
        AiUsage usage = usageRef.get();
        Integer tokenUsage = usage != null && usage.totalTokens() > 0 ? usage.totalTokens() : null;
        Integer retrieveMs = needRag ? (int) retrieval.retrieveMs() : null;
        Integer rerankMs = retrieval.reranked() ? (int) retrieval.rerankMs() : null;

        Long recordId = roundWriter.writeRound(turn.getSessionId(), round, intent, intentResult.latencyMs(),
                turn.getUserContent(), body, score, suggestion, refId, tokenUsage,
                retrieveMs, rerankMs, hit, turnId, citationsJson);

        if (score != null || suggestion != null) {
            Map<String, Object> sp = new LinkedHashMap<>();
            if (score != null) sp.put("questionScore", score);
            if (suggestion != null) sp.put("suggestion", suggestion);
            emit(turnId, seq, TurnEventType.SCORE, sp);
        }
        if (usage != null) {
            emit(turnId, seq, TurnEventType.USAGE, Map.of(
                    "promptTokens", usage.promptTokens(), "completionTokens", usage.completionTokens(),
                    "totalTokens", usage.totalTokens(), "estimated", usage.estimated()));
        }
        Map<String, Object> done = new LinkedHashMap<>();
        done.put("status", TurnStatus.SUCCEEDED.name());
        done.put("recordId", recordId == null ? 0L : recordId);
        done.put("intent", intent);
        if (score != null) done.put("questionScore", score);
        if (suggestion != null) done.put("suggestion", suggestion);
        int finalSeq = emit(turnId, seq, TurnEventType.DONE, done);
        turnMapper.finishTurn(turnId, TurnStatus.SUCCEEDED.name(), round, intent, intentResult.source(),
                (int) intentResult.latencyMs(), finalSeq, body, recordId, score, suggestion,
                citationsJson, null, null, 1, new Date());
    }

    public void markTerminalFailureIfActive(Long turnId, String errorCode, String errorMsg) {
        KnowsChatTurn turn = turnMapper.selectById(turnId);
        if (turn == null || TurnStatus.parse(turn.getStatus()).isTerminal()) {
            return;
        }
        AtomicInteger seq = new AtomicInteger(turn.getLastSeq() == null ? 0 : turn.getLastSeq());
        failTurn(turn, seq, turn.getRoundNum(), null, errorCode, errorMsg);
    }

    private void finishCancelled(KnowsChatTurn turn, AtomicInteger seq) {
        int finalSeq = emit(turn.getTurnId(), seq, TurnEventType.DONE,
                Map.of("status", TurnStatus.CANCELLED.name(), "cancelled", true));
        turnMapper.finishTurn(turn.getTurnId(), TurnStatus.CANCELLED.name(), turn.getRoundNum(),
                turn.getIntent(), turn.getIntentSource(), turn.getIntentMs(), finalSeq,
                turn.getAssistantContent(), turn.getRecordId(), null, null, null,
                "TURN_CANCELLED", "用户已取消本轮生成", 1, new Date());
    }

    private void failTurn(KnowsChatTurn turn, AtomicInteger seq, Integer round, IntentResult ir,
                          String errorCode, String errorMsg) {
        String safeMsg = errorMsg == null ? "AI生成失败" : (errorMsg.length() > 500 ? errorMsg.substring(0, 500) : errorMsg);
        Map<String, Object> errPayload = new LinkedHashMap<>();
        errPayload.put("code", errorCode);
        errPayload.put("message", safeMsg);
        errPayload.put("traceId", turn.getTraceId() == null ? "" : turn.getTraceId());
        int finalSeq = emit(turn.getTurnId(), seq, TurnEventType.ERROR, errPayload);
        turnMapper.finishTurn(turn.getTurnId(), TurnStatus.FAILED.name(), round,
                ir == null ? turn.getIntent() : ir.intent(),
                ir == null ? turn.getIntentSource() : ir.source(),
                ir == null ? turn.getIntentMs() : (int) ir.latencyMs(),
                finalSeq, null, null, null, null, null, errorCode, safeMsg, 1, new Date());
    }

    private int emit(Long turnId, AtomicInteger seq, TurnEventType type, Map<String, Object> payload) {
        int next = seq.incrementAndGet();
        eventStore.append(TurnEventEnvelope.of(turnId, next, type, payload));
        turnMapper.updateLastSeq(turnId, next);
        return next;
    }

    private boolean isCancelFlagSet(Long turnId) {
        KnowsChatTurn latest = turnMapper.selectById(turnId);
        return latest != null && Integer.valueOf(1).equals(latest.getCancelRequested());
    }

    private static List<RagCitation> toCitations(List<Map<String, Object>> knowledge) {
        if (knowledge == null || knowledge.isEmpty()) {
            return List.of();
        }
        List<RagCitation> list = new ArrayList<>(knowledge.size());
        for (int i = 0; i < knowledge.size(); i++) {
            Map<String, Object> k = knowledge.get(i);
            Long kid = toLong(k.get("knowledgeId"));
            Long docId = toLong(k.get("docId"));
            Long chunkId = toLong(k.get("chunkId"));
            String title = k.get("title") == null ? "" : String.valueOf(k.get("title"));
            String source = k.get("source") == null ? "" : String.valueOf(k.get("source"));
            double score = k.get("score") instanceof Number n ? n.doubleValue() : 0d;
            list.add(new RagCitation(docId != null ? docId : kid, chunkId != null ? chunkId : kid,
                    kid, i, title, source, score));
        }
        return list;
    }

    private static Long toLong(Object value) {
        if (value instanceof Number n) return n.longValue();
        if (value == null) return null;
        try {
            return Long.valueOf(String.valueOf(value));
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
