package com.ruoyi.knows.controller;

import com.ruoyi.common.core.controller.BaseController;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.utils.SecurityUtils;
import com.ruoyi.common.utils.StringUtils;
import com.ruoyi.knows.common.KnowsAsyncExecutorConfig;
import com.ruoyi.knows.common.OwnerAccess;
import com.ruoyi.knows.common.QuotaRateLimiter;
import com.ruoyi.knows.common.QuotaReservation;
import com.ruoyi.knows.common.sse.SseStreamHandle;
import com.ruoyi.knows.common.sse.SseStreamRegistry;
import com.ruoyi.knows.domain.KnowsChatRecord;
import com.ruoyi.knows.domain.KnowsInterviewer;
import com.ruoyi.knows.domain.KnowsInterviewSession;
import com.ruoyi.knows.mapper.KnowsInterviewerMapper;
import com.ruoyi.knows.ratelimit.KnowsRateLimit;
import com.ruoyi.knows.ratelimit.RateLimitDimension;
import com.ruoyi.knows.service.IKnowsChatService;
import com.ruoyi.knows.service.IKnowsSessionService;
import com.ruoyi.knows.service.AiService;
import com.ruoyi.knows.utils.AiStreamErrorSupport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;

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

    /** 单条用户消息长度上限（字符） */
    private static final int CONTENT_MAX_LEN = 4000;

    private final IKnowsChatService chatService;
    private final IKnowsSessionService sessionService;
    private final AiService aiService;
    private final QuotaRateLimiter quotaRateLimiter;
    private final SseStreamRegistry streamRegistry;
    private final KnowsInterviewerMapper interviewerMapper;
    private final Executor aiSseExecutor;
    /** 心跳调度（复用若依框架 scheduledExecutorService，不动 AI 流式线程池） */
    private final ScheduledExecutorService scheduledExecutorService;

    /** M2 兼容过渡开关：默认 true 保留旧 /knows/chat/send；M3 前端切新回合协议后关闭 */
    @Value("${knows.chat.legacy-send-enabled:true}")
    private boolean legacySendEnabled;

    public KnowsChatController(IKnowsChatService chatService,
                               IKnowsSessionService sessionService,
                               AiService aiService,
                               QuotaRateLimiter quotaRateLimiter,
                               SseStreamRegistry streamRegistry,
                               KnowsInterviewerMapper interviewerMapper,
                               @Qualifier(KnowsAsyncExecutorConfig.AI_SSE_EXECUTOR) Executor aiSseExecutor,
                               @Qualifier("scheduledExecutorService") ScheduledExecutorService scheduledExecutorService) {
        this.chatService = chatService;
        this.sessionService = sessionService;
        this.aiService = aiService;
        this.quotaRateLimiter = quotaRateLimiter;
        this.streamRegistry = streamRegistry;
        this.interviewerMapper = interviewerMapper;
        this.aiSseExecutor = aiSseExecutor;
        this.scheduledExecutorService = scheduledExecutorService;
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
        data.put("status", session.getStatus());
        data.put("careerName", session.getCareerName());
        data.put("interviewerName", session.getInterviewerName());
        data.put("difficultyLevel", session.getDifficultyLevel());
        KnowsInterviewer interviewer = session.getInterviewerId() == null ? null
                : interviewerMapper.selectById(session.getInterviewerId());
        data.put("pressureMode", interviewer != null ? interviewer.getPressureMode() : null);
        data.put("followupFrequency", interviewer != null ? interviewer.getFollowupFrequency() : null);
        return success(data);
    }

    /** ③ 发送消息（SSE 流式，M2 保留兼容过渡窗口并内切 AiGateway） */
    @KnowsRateLimit(rule = "ai-turn", dimension = RateLimitDimension.IP_AND_USER, windowSeconds = 60, maxRequests = 20)
    @PreAuthorize("@ss.hasPermi('knows:chat:send')")
    @PostMapping("/send")
    public SseEmitter send(@RequestBody Map<String, Object> body) {
        if (!legacySendEnabled) {
            throw new ServiceException("旧流式接口已下线，请升级至 /knows/sessions/{sessionId}/turns", 410);
        }
        if (body == null) {
            throw new ServiceException("请求体不能为空", 400);
        }
        Object rawSessionId = body.get("sessionId");
        Object rawContent = body.get("content");
        if (!(rawSessionId instanceof String) || StringUtils.isBlank((String) rawSessionId)) {
            throw new ServiceException("会话ID不能为空", 400);
        }
        if (!(rawContent instanceof String) || StringUtils.isBlank((String) rawContent)) {
            throw new ServiceException("消息内容不能为空", 400);
        }
        String sessionId = (String) rawSessionId;
        String content = (String) rawContent;
        if (content.length() > CONTENT_MAX_LEN) {
            throw new ServiceException("消息内容过长，请精简后重试", 400);
        }
        // 会话校验（进行中 + 归属）
        sessionService.validateActive(sessionId);
        // 同会话流式占位（重复进入 409；Redis 异常 503）
        SseStreamRegistry.Lease lease = streamRegistry.tryAcquire(sessionId);
        // AI 配额预占（apiType=1；roleId 定额度、userId 定计数；超限 403，失败归还占位）
        QuotaReservation reservation;
        try {
            reservation = quotaRateLimiter.reserve(OwnerAccess.currentRoleId(), SecurityUtils.getUserId(),
                    QuotaRateLimiter.API_TYPE_AI);
        } catch (RuntimeException e) {
            lease.release();
            throw e;
        }
        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);
        SseStreamHandle handle = new SseStreamHandle(emitter);
        // 任一终态（正常完成/断开/超时/拒绝）都释放会话占位
        handle.onTerminal(lease::release);
        handle.startHeartbeat(scheduledExecutorService, SSE_HEARTBEAT_MS);
        // 提交到 AI 流式线程池执行，避免阻塞 Servlet 线程（池内线程不携带请求 SecurityContext，
        // AI 链路按设计从会话快照取数）；队列满载被拒 → SSE 回显繁忙并释放预占，不抛 500。
        try {
            aiSseExecutor.execute(() -> aiService.chatStream(sessionId, content, handle, reservation));
        } catch (RejectedExecutionException e) {
            log.warn("AI 流式任务被拒绝（线程池满载），sessionId={}", sessionId);
            reservation.release();
            Map<String, Object> payload = new HashMap<>(
                    AiStreamErrorSupport.errorPayload("当前服务繁忙，请稍后重试"));
            payload.put("reason", "busy");
            handle.sendEvent("error", payload);
            handle.complete();
        }
        return emitter;
    }

    /** ④ 清空上下文 */
    @PreAuthorize("@ss.hasPermi('knows:chat:clear')")
    @PostMapping("/clear")
    public AjaxResult clear(@RequestBody Map<String, Object> body) {
        if (body == null) {
            throw new ServiceException("请求体不能为空", 400);
        }
        String sessionId = (String) body.get("sessionId");
        String mode = (String) body.get("mode");
        if (!"all".equals(mode) && !"recent".equals(mode)) {
            throw new ServiceException("不支持清空模式", 400);
        }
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
