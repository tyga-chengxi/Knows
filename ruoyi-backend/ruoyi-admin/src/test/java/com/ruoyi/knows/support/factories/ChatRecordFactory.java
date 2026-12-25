package com.ruoyi.knows.support.factories;

import com.ruoyi.knows.domain.KnowsChatRecord;
import com.ruoyi.knows.mapper.KnowsChatRecordMapper;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.Date;

/**
 * 聊天记录造数：按轮次插入用户（u）与 AI（a）两条记录。
 */
@Component
public class ChatRecordFactory {

    private final KnowsChatRecordMapper chatRecordMapper;

    public ChatRecordFactory(KnowsChatRecordMapper chatRecordMapper) {
        this.chatRecordMapper = chatRecordMapper;
    }

    public KnowsChatRecord createMessage(String sessionId, String sender, int roundNum, String content) {
        KnowsChatRecord record = new KnowsChatRecord();
        record.setSessionId(sessionId);
        record.setSender(sender);
        record.setContent(content);
        record.setContentType("0");
        record.setRoundNum(roundNum);
        record.setTokenUsage(0);
        record.setCreatedAt(new Date());
        if ("a".equals(sender)) {
            record.setQuestionScore(new BigDecimal("8.0"));
            record.setSuggestion("继续加强");
        }
        chatRecordMapper.insert(record);
        return record;
    }

    /** 插入 1~rounds 轮对话，每轮 u + a 两条 */
    public void createRounds(String sessionId, int rounds) {
        for (int i = 1; i <= rounds; i++) {
            createMessage(sessionId, "u", i, "第" + i + "轮问题");
            createMessage(sessionId, "a", i, "第" + i + "轮回答");
        }
    }
}
