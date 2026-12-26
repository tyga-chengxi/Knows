package com.ruoyi.knows.m2.ai;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.knows.ai.budget.AiCostCalculator;
import com.ruoyi.knows.ai.budget.AiPlatformBudgetGuard;
import com.ruoyi.knows.ai.gateway.AiBudgetExceededException;
import com.ruoyi.knows.ai.gateway.AiChatRequest;
import com.ruoyi.knows.ai.gateway.AiChatResult;
import com.ruoyi.knows.ai.gateway.AiGateway;
import com.ruoyi.knows.common.QuotaRateLimiter;
import com.ruoyi.knows.config.KnowsAiGatewayConfig;
import com.ruoyi.knows.domain.KnowsAiPriceRule;
import com.ruoyi.knows.domain.KnowsAiUsageLedger;
import com.ruoyi.knows.mapper.KnowsAiPriceRuleMapper;
import com.ruoyi.knows.mapper.KnowsAiUsageLedgerMapper;
import com.ruoyi.knows.support.AbstractIsolatedDbIT;
import com.ruoyi.knows.support.factories.SecurityTestSupport;
import com.ruoyi.knows.support.factories.TestUserFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * M2 L2 隔离库测试：AI Gateway 真实 MySQL+Redis 台账入库、micros 成本计算、
 * 平台预算与角色配额分离以及 /knows/ai/usage/summary 权限边界。
 */
class AiGatewayLedgerBudgetIT extends AbstractIsolatedDbIT {

    @Autowired
    private AiGateway aiGateway;

    @Autowired
    private ChatModel chatModel;

    @Autowired
    private KnowsAiUsageLedgerMapper ledgerMapper;

    @Autowired
    private KnowsAiPriceRuleMapper priceRuleMapper;

    @Autowired
    private KnowsAiGatewayConfig gatewayConfig;

    @Autowired
    private AiPlatformBudgetGuard budgetGuard;

    @Autowired
    private QuotaRateLimiter quotaRateLimiter;

    @Autowired
    private TestUserFactory userFactory;

    @Autowired
    private SecurityTestSupport security;

    @Autowired
    private MockMvc mockMvc;

    @AfterEach
    void restoreConfig() {
        gatewayConfig.getBudget().setEnabled(false);
        gatewayConfig.getBudget().setMode("enforce");
        gatewayConfig.getBudget().setDailyMicros(50_000_000L);
        Mockito.reset(chatModel);
        security.logout();
    }

    @Test
    void chatThroughGateway_shouldPersistLedgerWithMicrosCost() {
        Usage usage = mock(Usage.class);
        when(usage.getPromptTokens()).thenReturn(1000);
        when(usage.getCompletionTokens()).thenReturn(500);
        when(usage.getTotalTokens()).thenReturn(1500);

        ChatResponse response = new ChatResponse(
                List.of(new Generation(new AssistantMessage("这是隔离库网关测试回答"))),
                ChatResponseMetadata.builder().usage(usage).build());
        when(chatModel.call(any(Prompt.class))).thenReturn(response);

        AiChatRequest req = AiChatRequest.builder()
                .capability(AiChatRequest.CAP_CHAT)
                .prompt(new Prompt(List.of(new UserMessage("什么是事务隔离级别"))))
                .userId(101L)
                .sessionId("it-gw-session-1")
                .traceId("it-trace-gw-1")
                .build();

        AiChatResult result = aiGateway.chat(req);
        assertEquals("这是隔离库网关测试回答", result.content());
        assertEquals(1500, result.usage().totalTokens());

        List<KnowsAiUsageLedger> rows = ledgerMapper.selectList(
                new LambdaQueryWrapper<KnowsAiUsageLedger>().eq(KnowsAiUsageLedger::getTraceId, "it-trace-gw-1"));
        assertEquals(1, rows.size());
        KnowsAiUsageLedger row = rows.get(0);
        assertEquals("SUCCEEDED", row.getStatus());
        assertEquals(1000, row.getPromptTokens());
        assertEquals(500, row.getCompletionTokens());
        assertEquals(0, row.getEstimated());

        KnowsAiPriceRule rule = priceRuleMapper.selectOne(new LambdaQueryWrapper<KnowsAiPriceRule>()
                .eq(KnowsAiPriceRule::getProvider, row.getProvider())
                .eq(KnowsAiPriceRule::getModel, row.getModel())
                .eq(KnowsAiPriceRule::getStatus, "0")
                .last("LIMIT 1"));
        if (rule != null) {
            long expectedMicros = AiCostCalculator.computeMicros(result.usage(), rule);
            assertEquals(expectedMicros, row.getCostMicros());
        }
    }

    @Test
    void platformBudgetExceeded_shouldBlockWithoutCorruptingRoleQuota() {
        LoginUser role5 = userFactory.createUser(5L);
        gatewayConfig.getBudget().setEnabled(true);
        gatewayConfig.getBudget().setMode("enforce");
        gatewayConfig.getBudget().setDailyMicros(100L);
        budgetGuard.recordCostMicros(100L);

        AiChatRequest req = AiChatRequest.builder()
                .capability(AiChatRequest.CAP_CHAT)
                .prompt(new Prompt(List.of(new UserMessage("预算测试"))))
                .userId(role5.getUserId())
                .sessionId("it-gw-budget")
                .build();

        assertThrows(AiBudgetExceededException.class, () -> aiGateway.chat(req));
        // 平台预算拦截不破坏角色 QuotaRateLimiter 正常可用性
        assertDoesNotThrow(() -> quotaRateLimiter.check(5L, role5.getUserId(), QuotaRateLimiter.API_TYPE_AI));
    }

    @Test
    void usageSummaryEndpoint_shouldAllowRole3AndRejectRole4AndRole5() throws Exception {
        LoginUser role3 = userFactory.createUser(3L);
        LoginUser role4 = userFactory.createUser(4L);
        LoginUser role5 = userFactory.createUser(5L);

        mockMvc.perform(security.withBearer(get("/knows/ai/usage/summary"), security.createBearerToken(role3)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        mockMvc.perform(security.withBearer(get("/knows/ai/usage/summary"), security.createBearerToken(role4)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403));

        mockMvc.perform(security.withBearer(get("/knows/ai/usage/summary"), security.createBearerToken(role5)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403));
    }
}
