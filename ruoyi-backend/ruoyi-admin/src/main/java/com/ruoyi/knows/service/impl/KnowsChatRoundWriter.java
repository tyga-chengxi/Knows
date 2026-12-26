package com.ruoyi.knows.service.impl;

import com.ruoyi.knows.domain.KnowsChatRecord;
import com.ruoyi.knows.service.IKnowsChatService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Date;

/**
 * 正常完成轮次的事务写入器：同一事务内写用户提问行与 AI 回复行，任一失败整体回滚，避免半轮记录。
 * END 意图不走本组件。
 */
@Service
public class KnowsChatRoundWriter {

    private final IKnowsChatService chatService;

    public KnowsChatRoundWriter(IKnowsChatService chatService) {
        this.chatService = chatService;
    }

    @Transactional(rollbackFor = Exception.class)
    public Long writeRound(String sessionId, int round, String intent, long intentMs,
                           String userContent, String aiContent, BigDecimal score, String suggestion,
                           Long knowledgeId, Integer tokenUsage, Integer retrieveMs,
                           Integer rerankMs, Integer hit) {
        return writeRound(sessionId, round, intent, intentMs, userContent, aiContent, score, suggestion,
                knowledgeId, tokenUsage, retrieveMs, rerankMs, hit, null, null);
    }

    @Transactional(rollbackFor = Exception.class)
    public Long writeRound(String sessionId, int round, String intent, long intentMs,
                           String userContent, String aiContent, BigDecimal score, String suggestion,
                           Long knowledgeId, Integer tokenUsage, Integer retrieveMs,
                           Integer rerankMs, Integer hit, Long turnId, String citationsJson) {
        KnowsChatRecord user = new KnowsChatRecord();
        user.setSessionId(sessionId);
        user.setSender("u");
        user.setContent(userContent);
        user.setContentType("0");
        user.setRoundNum(round);
        user.setIntent(intent);
        user.setIntentMs((int) intentMs);
        user.setTurnId(turnId);
        user.setCreatedAt(new Date());
        chatService.insertRecord(user);

        KnowsChatRecord ai = new KnowsChatRecord();
        ai.setSessionId(sessionId);
        ai.setSender("a");
        ai.setContent(aiContent);
        ai.setContentType("0");
        ai.setKnowledgeRefId(knowledgeId);
        ai.setRoundNum(round);
        ai.setQuestionScore(score);
        ai.setSuggestion(suggestion);
        ai.setTokenUsage(tokenUsage);
        ai.setIntent(intent);
        ai.setRetrieveMs(retrieveMs);
        ai.setRerankMs(rerankMs);
        ai.setRetrievalHit(hit);
        ai.setTurnId(turnId);
        ai.setCitationsJson(citationsJson);
        ai.setCreatedAt(new Date());
        return chatService.insertRecord(ai);
    }
}
