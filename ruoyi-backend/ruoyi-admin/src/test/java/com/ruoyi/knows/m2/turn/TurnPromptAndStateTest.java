package com.ruoyi.knows.m2.turn;

import com.alibaba.fastjson2.JSON;
import com.ruoyi.knows.common.KnowsIntent;
import com.ruoyi.knows.domain.KnowsChatRecord;
import com.ruoyi.knows.domain.KnowsInterviewSession;
import com.ruoyi.knows.turn.TurnEventEnvelope;
import com.ruoyi.knows.turn.TurnEventType;
import com.ruoyi.knows.turn.TurnPromptAssembler;
import com.ruoyi.knows.turn.TurnStatus;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * M2 L1 纯逻辑测试：铁则 6 Prompt 拼接顺序、TurnStatus 终态不可逆、TurnEventEnvelope 序列化与 seq 去重。
 */
class TurnPromptAndStateTest {

    @Test
    void turnPromptAssembler_shouldStrictlyFollowIronRule6OrderAndBudgets() {
        TurnPromptAssembler assembler = new TurnPromptAssembler(null, null);

        KnowsInterviewSession session = new KnowsInterviewSession();
        session.setCareerName("Java后端");
        session.setDifficultyLevel(4);
        session.setInterviewerName("架构师面试官");
        session.setResumeSummary("R".repeat(TurnPromptAssembler.RESUME_SUMMARY_MAX_CHARS + 300));
        session.setMemorySnippet("历史薄弱点：分布式事务与索引下推");

        String rolePrompt = assembler.buildRolePrompt(session);
        // 简历摘要独立受 1200 字上限截断
        assertTrue(rolePrompt.contains("【候选人简历摘要"));
        assertFalse(rolePrompt.contains("R".repeat(TurnPromptAssembler.RESUME_SUMMARY_MAX_CHARS + 1)));
        assertTrue(rolePrompt.contains("历史薄弱点：分布式事务与索引下推"));
        assertTrue(rolePrompt.contains("【输出格式约束】"));

        String ragSnippet = assembler.buildRagSnippet(List.of(
                Map.of("title", "InnoDB MVCC", "content", "通过 ReadView 与 undo log 版本链实现非锁定读")));
        KnowsChatRecord h1 = new KnowsChatRecord();
        h1.setSender("u");
        h1.setContent("上一轮回答");
        KnowsChatRecord h2 = new KnowsChatRecord();
        h2.setSender("a");
        h2.setContent("上一轮追问");

        String intentConstraint = assembler.intentConstraint(KnowsIntent.HINT);
        Prompt prompt = assembler.buildPrompt(rolePrompt, ragSnippet, List.of(h1, h2), "请给一点思路提示", intentConstraint);
        String fullText = prompt.getInstructions().get(0).getText();

        int idxRole = fullText.indexOf("模拟面试官");
        int idxFormat = fullText.indexOf("【输出格式约束】");
        int idxRag = fullText.indexOf("<<<RAG_CONTEXT>>>");
        int idxRagEnd = fullText.indexOf("<<<END_RAG_CONTEXT>>>");
        int idxHistory = fullText.indexOf("【历史对话】");
        int idxIntent = fullText.indexOf("【本轮意图：请求提示】");
        int idxInput = fullText.indexOf("【本次输入】");

        assertTrue(idxRole >= 0 && idxRole < idxFormat, "角色设定须在输出格式约束之前");
        assertTrue(idxFormat < idxRag, "角色 Prompt 须在 RAG 片段之前");
        assertTrue(idxRag < idxRagEnd && idxRagEnd < idxHistory, "RAG 片段须带边界并位于历史对话之前");
        assertTrue(idxHistory < idxIntent, "历史对话须在本轮意图约束之前");
        assertTrue(idxIntent < idxInput, "意图约束须在本次用户输入之前");
        assertTrue(fullText.endsWith("候选人: 请给一点思路提示"));
    }

    @Test
    void resolveRoundAndIntentConstraints_shouldFollowBusinessRules() {
        TurnPromptAssembler assembler = new TurnPromptAssembler(null, null);
        assertEquals(4, assembler.resolveRound(3, KnowsIntent.ANSWER));
        assertEquals(4, assembler.resolveRound(3, KnowsIntent.SKIP));
        assertEquals(3, assembler.resolveRound(3, KnowsIntent.REASK));
        assertEquals(3, assembler.resolveRound(3, KnowsIntent.HINT));
        assertEquals(3, assembler.resolveRound(3, KnowsIntent.CHITCHAT));
        assertEquals(1, assembler.resolveRound(0, KnowsIntent.HINT));

        assertEquals("", assembler.intentConstraint(KnowsIntent.ANSWER));
        assertTrue(assembler.intentConstraint(KnowsIntent.SKIP).contains("不要输出【评分与建议】块"));
        assertTrue(assembler.intentConstraint(KnowsIntent.CHITCHAT).contains("不要输出【评分与建议】块"));
    }

    @Test
    void turnStatus_shouldDistinguishActiveAndTerminalStates() {
        assertTrue(TurnStatus.QUEUED.isActive());
        assertFalse(TurnStatus.QUEUED.isTerminal());
        assertTrue(TurnStatus.RUNNING.isActive());
        assertFalse(TurnStatus.RUNNING.isTerminal());

        for (TurnStatus terminal : List.of(TurnStatus.SUCCEEDED, TurnStatus.FAILED, TurnStatus.CANCELLED)) {
            assertTrue(terminal.isTerminal());
            assertFalse(terminal.isActive());
        }

        assertEquals(TurnStatus.RUNNING, TurnStatus.parse(" running "));
        assertThrows(IllegalArgumentException.class, () -> TurnStatus.parse(""));
        assertThrows(IllegalArgumentException.class, () -> TurnStatus.parse("UNKNOWN_STATE"));
    }

    @Test
    void turnEventEnvelope_shouldSerializeAndPreserveMonotonicSeqDeduplication() {
        TurnEventEnvelope e1 = TurnEventEnvelope.of(42L, 1, TurnEventType.TURN_STARTED, Map.of("turnId", 42L));
        TurnEventEnvelope e2 = TurnEventEnvelope.of(42L, 2, TurnEventType.DELTA, Map.of("content", "你好"));
        TurnEventEnvelope e2Dup = TurnEventEnvelope.of(42L, 2, TurnEventType.DELTA, Map.of("content", "你好"));
        TurnEventEnvelope e3 = TurnEventEnvelope.of(42L, 3, TurnEventType.DONE, Map.of("status", "SUCCEEDED"));

        String json = JSON.toJSONString(e2);
        TurnEventEnvelope restored = JSON.parseObject(json, TurnEventEnvelope.class);
        assertEquals(42L, restored.turnId());
        assertEquals(2, restored.seq());
        assertEquals("delta", restored.type());
        assertEquals("你好", restored.payload().get("content"));

        // 按 (turnId, seq) 去重并验证 seq 单调递增
        Map<Integer, TurnEventEnvelope> dedup = new LinkedHashMap<>();
        for (TurnEventEnvelope ev : List.of(e1, e2, e2Dup, e3)) {
            dedup.putIfAbsent(ev.seq(), ev);
        }
        assertEquals(3, dedup.size());
        int prevSeq = 0;
        for (TurnEventEnvelope ev : dedup.values()) {
            assertTrue(ev.seq() > prevSeq);
            prevSeq = ev.seq();
        }

        assertThrows(IllegalArgumentException.class,
                () -> new TurnEventEnvelope(0L, 1, 1, "delta", Map.of(), 1L));
        assertThrows(IllegalArgumentException.class,
                () -> new TurnEventEnvelope(1L, -1, 1, "delta", Map.of(), 1L));
        assertThrows(IllegalArgumentException.class,
                () -> new TurnEventEnvelope(1L, 1, 1, " ", Map.of(), 1L));
    }
}
