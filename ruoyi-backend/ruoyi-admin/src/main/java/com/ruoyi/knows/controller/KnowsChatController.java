package com.ruoyi.knows.controller;

import com.ruoyi.common.core.controller.BaseController;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.utils.SecurityUtils;
import com.ruoyi.common.utils.StringUtils;
import com.ruoyi.knows.common.KnowsAsyncExecutorConfig;
import com.ruoyi.knows.common.QuotaRateLimiter;
import com.ruoyi.knows.common.logging.TraceIds;
import com.ruoyi.knows.domain.KnowsChatRecord;
import com.ruoyi.knows.domain.KnowsInterviewer;
import com.ruoyi.knows.domain.KnowsInterviewSession;
import com.ruoyi.knows.mapper.KnowsInterviewerMapper;
import com.ruoyi.knows.service.IKnowsChatService;
import com.ruoyi.knows.service.IKnowsSessionService;
import com.ruoyi.knows.service.AiService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

@RestController
@RequestMapping("/knows/chat")
public class KnowsChatController extends BaseController {

    private static final Logger log = LoggerFactory.getLogger(KnowsChatController.class);

    /**
     * SSE 超时（毫秒）：5 分钟。
     * 原实现用 new SseEmitter(0L)（永不超时），一旦客户端异常断开（拔网线/杀进程/代理断连），
     * emitter 不会被回收，长连接与响应缓冲会持续堆积 —— 属资源泄漏，故改为有限超时。
     */
    private static final long SSE_TIMEOUT_MS = 5 * 60 * 1000L;

    /** 心跳间隔（毫秒）：20s 一次 ping。作用一是防止中间代理按空闲超时断流，二是探测死连接并即时回收 */
    private static final long SSE_HEARTBEAT_MS = 20 * 1000L;

    private final IKnowsChatService chatService;
    private final IKnowsSessionService sessionService;
    private final AiService aiService;
    private final QuotaRateLimiter quotaRateLimiter;
    private final KnowsInterviewerMapper interviewerMapper;
    private final Executor aiSseExecutor;
    /** 心跳调度（复用若依框架 scheduledExecutorService，不动 AI 流式线程池） */
    private final ScheduledExecutorService scheduledExecutorService;

    public KnowsChatController(IKnowsChatService chatService,
                               IKnowsSessionService sessionService,
                               AiService aiService,
                               QuotaRateLimiter quotaRateLimiter,
                               KnowsInterviewerMapper interviewerMapper,
                               @Qualifier(KnowsAsyncExecutorConfig.AI_SSE_EXECUTOR) Executor aiSseExecutor,
                               @Qualifier("scheduledExecutorService") ScheduledExecutorService scheduledExecutorService) {
        this.chatService = chatService;
        this.sessionService = sessionService;
        this.aiService = aiService;
        this.quotaRateLimiter = quotaRateLimiter;
        this.interviewerMapper = interviewerMapper;
        this.aiSseExecutor = aiSseExecutor;
        this.scheduledExecutorService = scheduledExecutorService;
    }

    /** 当前登录用户主系统角色ID（配额绑定系统角色；无角色视为不受限返回null） */
    private Long currentUserRoleId() {
        List<com.ruoyi.common.core.domain.entity.SysRole> roles =
                SecurityUtils.getLoginUser().getUser().getRoles();
        if (roles == null || roles.isEmpty()) {
            return null;
        }
        return roles.get(0).getRoleId();
    }

    /** ② 历史消息 */
    @PreAuthorize("@ss.hasPermi('knows:chat:history')")
    @GetMapping("/history/{sessionId}")
    public AjaxResult history(@PathVariable String sessionId) {
        // 归属校验（防越权读取他人会话聊天记录；聊天记录表不在行过滤拦截范围，必须显式校验）
        KnowsInterviewSession session = sessionService.validateOwnership(sessionId);
        List<KnowsChatRecord> list = chatService.getHistory(sessionId);
        Map<String, Object> data = new HashMap<>();
        data.put("messages", list);
        // 会话快照信息（chat 页头部展示：面试官名/职业/难度；压力模式取面试官当前配置）
        data.put("sessionId", session.getSessionId());
        data.put("careerName", session.getCareerName());
        data.put("interviewerName", session.getInterviewerName());
        data.put("difficultyLevel", session.getDifficultyLevel());
        KnowsInterviewer interviewer = session.getInterviewerId() == null ? null
                : interviewerMapper.selectById(session.getInterviewerId());
        data.put("pressureMode", interviewer != null ? interviewer.getPressureMode() : null);
        data.put("followupFrequency", interviewer != null ? interviewer.getFollowupFrequency() : null);
        return success(data);
    }

    /** ③ 发送消息（SSE 流式） */
    @PreAuthorize("@ss.hasPermi('knows:chat:send')")
    @PostMapping("/send")
    public SseEmitter send(@RequestBody Map<String, Object> body) {
        String sessionId = (String) body.get("sessionId");
        String content = (String) body.get("content");
        // 会话校验（进行中 + 归属），校验失败抛 500
        sessionService.validateActive(sessionId);
        // AI 配额校验（apiType=1；roleId 定额度、userId 定计数；超限抛 403）
        quotaRateLimiter.check(currentUserRoleId(), SecurityUtils.getUserId(), QuotaRateLimiter.API_TYPE_AI);
        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);
        // 心跳保活 + 死连接回收：任一终态回调都取消心跳，避免调度任务泄漏
        ScheduledFuture<?> heartbeat = scheduledExecutorService.scheduleAtFixedRate(
                () -> emitPing(emitter), SSE_HEARTBEAT_MS, SSE_HEARTBEAT_MS, TimeUnit.MILLISECONDS);
        emitter.onCompletion(() -> heartbeat.cancel(false));
        emitter.onError(e -> heartbeat.cancel(false));
        emitter.onTimeout(() -> {
            heartbeat.cancel(false);
            log.warn("SSE 连接超时回收（{}分钟无终态），sessionId={}", SSE_TIMEOUT_MS / 60000, sessionId);
            emitter.complete();
        });
        // 提交到 AI 流式线程池执行，避免阻塞 Servlet 线程（池内线程不携带请求 SecurityContext，
        // AI 链路按设计从会话快照取数）；队列满载被拒 → SSE 回显繁忙，不抛 500。
        try {
            aiSseExecutor.execute(() -> aiService.chatStream(sessionId, content, emitter));
        } catch (RejectedExecutionException e) {
            log.warn("AI 流式任务被拒绝（线程池满载），sessionId={}", sessionId);
            emitErrorAndComplete(emitter, "当前服务繁忙，请稍后重试");
        }
        return emitter;
    }

    /**
     * SSE 心跳：下发 {type:"ping"}（前端无业务语义，仅保活）
     * 发送失败即判定客户端已断开 —— 立即取消心跳并结束 emitter，避免死连接长期占用资源。
     */
    private void emitPing(SseEmitter emitter) {
        try {
            Map<String, Object> payload = new HashMap<>();
            payload.put("type", "ping");
            payload.put("ts", System.currentTimeMillis());
            emitter.send(SseEmitter.event().data(payload));
        } catch (Exception e) {
            log.info("SSE 心跳失败，判定连接已断开并回收: {}", e.getMessage());
            emitter.complete();
        }
    }

    /** SSE 下发错误事件并结束（任务被拒/前置失败时对客户端可见的兜底） */
    private void emitErrorAndComplete(SseEmitter emitter, String message) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("type", "error");
        payload.put("message", message);
        payload.put("traceId", TraceIds.currentOr("-"));
        try {
            emitter.send(SseEmitter.event().data(payload));
        } catch (Exception ignore) {
            // 连接已断开，忽略
        }
        emitter.complete();
    }

    /** ④ 清空上下文 */
    @PreAuthorize("@ss.hasPermi('knows:chat:clear')")
    @PostMapping("/clear")
    public AjaxResult clear(@RequestBody Map<String, Object> body) {
        String sessionId = (String) body.get("sessionId");
        String mode = (String) body.get("mode");
        // keepRounds 可缺省：缺省/非法时后端回退 sys_config(knows.context.keepRounds) 默认5
        Object kr = body.get("keepRounds");
        Integer keepRounds = null;
        if (kr instanceof Number) {
            keepRounds = ((Number) kr).intValue();
        } else if (kr != null && StringUtils.isNotBlank(String.valueOf(kr))) {
            try {
                keepRounds = Integer.parseInt(String.valueOf(kr).trim());
            } catch (NumberFormatException ignored) {
                keepRounds = null;
            }
        }
        sessionService.validateActive(sessionId);
        chatService.clearContext(sessionId, mode, keepRounds);
        return success();
    }
}
