package com.ruoyi.knows.turn;

import java.util.Date;

/**
 * POST /knows/sessions/{sessionId}/turns 提交结果（HTTP 202 响应载体）。
 */
public record TurnSubmitResult(
        Long turnId,
        String sessionId,
        TurnStatus status,
        int seq,
        boolean deduplicated,
        String traceId,
        Date createdAt
) {
}
