package com.ruoyi.knows.controller;

import com.ruoyi.common.core.controller.BaseController;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.knows.ratelimit.KnowsRateLimit;
import com.ruoyi.knows.ratelimit.RateLimitDimension;
import com.ruoyi.knows.turn.TurnEventsResponse;
import com.ruoyi.knows.turn.TurnService;
import com.ruoyi.knows.turn.TurnSubmitResult;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * M2 回合任务化与可续传 SSE / 小程序轮询控制器。
 *
 * <p>权限复用既有 {@code knows:chat:send} 与 {@code knows:chat:history}，零新增 C 端菜单变更；
 * 所有写/读端点均经 JWT → perms → 会话/回合归属校验。</p>
 */
@RestController
@RequestMapping("/knows")
public class KnowsTurnController extends BaseController {

    private final TurnService turnService;

    public KnowsTurnController(TurnService turnService) {
        this.turnService = turnService;
    }

    /** 提交新回合（幂等，成功返回 HTTP 202 Accepted；同会话活跃冲突返回 HTTP 409） */
    @KnowsRateLimit(rule = "ai-turn", dimension = RateLimitDimension.IP_AND_USER, windowSeconds = 60, maxRequests = 20)
    @PreAuthorize("@ss.hasPermi('knows:chat:send')")
    @PostMapping("/sessions/{sessionId}/turns")
    public ResponseEntity<AjaxResult> submitTurn(
            @PathVariable String sessionId,
            @RequestHeader(value = "Idempotency-Key", required = false) String headerIdempKey,
            @RequestBody Map<String, Object> body) {
        if (body == null) {
            return ResponseEntity.badRequest().body(AjaxResult.error(400, "请求体不能为空"));
        }
        String content = body.get("content") instanceof String s ? s : null;
        String idempKey = (headerIdempKey != null && !headerIdempKey.isBlank())
                ? headerIdempKey
                : (body.get("idempotencyKey") instanceof String s ? s : null);
        Long retryOfTurnId = parseOptionalLong(body.get("retryOfTurnId"));
        try {
            TurnSubmitResult result = turnService.submitTurn(sessionId, content, idempKey, retryOfTurnId);
            return ResponseEntity.accepted().body(AjaxResult.success(result));
        } catch (ServiceException e) {
            int status = e.getCode() != null && e.getCode() >= 400 && e.getCode() < 600 ? e.getCode() : 500;
            return ResponseEntity.status(status).body(AjaxResult.error(status, e.getMessage()));
        }
    }

    /** 查询回合快照（小程序状态恢复/首屏对齐） */
    @PreAuthorize("@ss.hasPermi('knows:chat:history')")
    @GetMapping("/turns/{turnId}")
    public AjaxResult getTurn(@PathVariable Long turnId) {
        return success(turnService.getTurnSnapshot(turnId));
    }

    /**
     * 订阅回合事件流（Web SSE 续传）或按增量轮询（小程序 mode=poll）。
     * afterSeq 优先取 query 参数，缺省回落 Last-Event-ID 请求头。
     */
    @PreAuthorize("@ss.hasPermi('knows:chat:history')")
    @GetMapping("/turns/{turnId}/events")
    public Object events(
            @PathVariable Long turnId,
            @RequestParam(value = "afterSeq", required = false) Integer afterSeq,
            @RequestParam(value = "mode", required = false, defaultValue = "sse") String mode,
            @RequestParam(value = "limit", required = false, defaultValue = "50") Integer limit,
            @RequestHeader(value = "Last-Event-ID", required = false) String lastEventId) {
        int resolvedAfter = resolveAfterSeq(afterSeq, lastEventId);
        if ("poll".equalsIgnoreCase(mode)) {
            TurnEventsResponse resp = turnService.pollEvents(turnId, resolvedAfter, limit == null ? 50 : limit);
            return ResponseEntity.ok(AjaxResult.success(resp));
        }
        return turnService.subscribeSse(turnId, resolvedAfter);
    }

    /** 显式取消回合（QUEUED 直接取消退还配额，RUNNING 通知 worker 中止上游） */
    @PreAuthorize("@ss.hasPermi('knows:chat:send')")
    @PostMapping("/turns/{turnId}/cancel")
    public AjaxResult cancelTurn(@PathVariable Long turnId) {
        return success(turnService.cancelTurn(turnId));
    }

    private static int resolveAfterSeq(Integer afterSeq, String lastEventId) {
        if (afterSeq != null && afterSeq >= 0) {
            return afterSeq;
        }
        if (lastEventId != null && !lastEventId.isBlank()) {
            try {
                return Math.max(0, Integer.parseInt(lastEventId.trim()));
            } catch (NumberFormatException ignored) {
                return 0;
            }
        }
        return 0;
    }

    private static Long parseOptionalLong(Object value) {
        if (value instanceof Number n) {
            return n.longValue();
        }
        if (value instanceof String s && !s.isBlank()) {
            try {
                return Long.valueOf(s.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }
}
