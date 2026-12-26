package com.ruoyi.knows.turn;

import com.ruoyi.knows.rag.RagCitation;

import java.util.List;

/**
 * 回合快照与增量事件轮询响应契约（供 GET /knows/turns/{turnId} 与 ?mode=poll 小程序自适应轮询共用）。
 */
public record TurnEventsResponse(
        Long turnId,
        String sessionId,
        TurnStatus status,
        int lastSeq,
        boolean completed,
        int nextPollDelayMs,
        List<TurnEventEnvelope> events,
        String assistantContent,
        List<RagCitation> citations,
        Long recordId,
        String errorCode,
        String errorMsg
) {

    public TurnEventsResponse {
        events = events == null ? List.of() : List.copyOf(events);
        citations = citations == null ? List.of() : List.copyOf(citations);
        nextPollDelayMs = Math.max(0, nextPollDelayMs);
    }
}
