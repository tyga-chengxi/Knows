package com.ruoyi.knows.service.agent;

import com.ruoyi.knows.common.KnowsIntent;
import com.ruoyi.knows.domain.IntentResult;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * L1 零库单测：IntentRouter（长度放电、规则短路与优先级、模型分类替身与异常兜底）
 *
 * 注意：IntentRouter.CACHE 为静态缓存，各模型分类用例须使用互不重复的测试输入，防止跨用例串扰。
 */
class IntentRouterTest {

    @Test
    void blankInputFallsBackToAnswerWithoutModelCall() {
        ChatModel chatModel = mock(ChatModel.class);
        IntentRouter router = new IntentRouter(chatModel);

        IntentResult result = router.route("   ");
        assertThat(result.intent()).isEqualTo(KnowsIntent.ANSWER);
        assertThat(result.source()).isEqualTo(IntentRouter.SOURCE_FALLBACK);
        verifyNoInteractions(chatModel);
    }

    @Test
    void longInputOver40CharsShortCircuitsAsLengthAnswer() {
        ChatModel chatModel = mock(ChatModel.class);
        IntentRouter router = new IntentRouter(chatModel);
        String longAnswer = "我觉得这道题跳过不太好，我先讲一下 HashMap 在 JDK 1.8 中的数组加链表加红黑树结构以及扩容触发条件。";

        IntentResult result = router.route(longAnswer);
        assertThat(result.intent()).isEqualTo(KnowsIntent.ANSWER);
        assertThat(result.source()).isEqualTo(IntentRouter.SOURCE_LENGTH);
        assertThat(result.latencyMs()).isZero();
        verifyNoInteractions(chatModel);
    }

    @Test
    void shortRulesMatchAllFourIntentsAndRespectPriorityOrder() {
        ChatModel chatModel = mock(ChatModel.class);
        IntentRouter router = new IntentRouter(chatModel);

        assertThat(router.route("结束面试").intent()).isEqualTo(KnowsIntent.END);
        assertThat(router.route("这题我不会，跳过").intent()).isEqualTo(KnowsIntent.SKIP);
        assertThat(router.route("没听清，再说一遍").intent()).isEqualTo(KnowsIntent.REASK);
        assertThat(router.route("能给点思路吗").intent()).isEqualTo(KnowsIntent.HINT);

        // END 优先级高于 SKIP/HINT
        IntentResult priority = router.route("不想提示了直接结束面试");
        assertThat(priority.intent()).isEqualTo(KnowsIntent.END);
        assertThat(priority.source()).isEqualTo(IntentRouter.SOURCE_RULE);
        verifyNoInteractions(chatModel);
    }

    @Test
    void disabledLlmFallsBackToAnswerForAmbiguousShortInput() {
        ChatModel chatModel = mock(ChatModel.class);
        IntentRouter router = new IntentRouter(chatModel);
        ReflectionTestUtils.setField(router, "llmEnabled", false);

        IntentResult result = router.route("今天天气不错呀");
        assertThat(result.intent()).isEqualTo(KnowsIntent.ANSWER);
        assertThat(result.source()).isEqualTo(IntentRouter.SOURCE_FALLBACK);
        verifyNoInteractions(chatModel);
    }

    @Test
    void enabledLlmParsesEarliestWhitelistLabelAndCachesSuccess() {
        ChatModel chatModel = mock(ChatModel.class);
        when(chatModel.call(any(Prompt.class)))
                .thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage("标签：CHITCHAT (not ANSWER)")))));

        IntentRouter router = new IntentRouter(chatModel);
        ReflectionTestUtils.setField(router, "llmEnabled", true);

        String uniqueText = "你好呀面试官_case_cache_1";
        IntentResult first = router.route(uniqueText);
        IntentResult second = router.route(uniqueText);

        assertThat(first.intent()).isEqualTo(KnowsIntent.CHITCHAT);
        assertThat(first.source()).isEqualTo(IntentRouter.SOURCE_LLM);
        assertThat(second.intent()).isEqualTo(KnowsIntent.CHITCHAT);
        verify(chatModel, times(1)).call(any(Prompt.class));
    }

    @Test
    void llmExceptionOrInvalidLabelFallsBackToAnswerWithoutCachingFailure() {
        ChatModel chatModel = mock(ChatModel.class);
        when(chatModel.call(any(Prompt.class)))
                .thenThrow(new RuntimeException("simulated timeout"))
                .thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage("UNKNOWN_TAG")))));

        IntentRouter router = new IntentRouter(chatModel);
        ReflectionTestUtils.setField(router, "llmEnabled", true);

        IntentResult onError = router.route("模拟超时短句_case_err_2");
        assertThat(onError.intent()).isEqualTo(KnowsIntent.ANSWER);
        assertThat(onError.source()).isEqualTo(IntentRouter.SOURCE_FALLBACK);

        IntentResult onInvalid = router.route("模拟非法标签_case_inv_3");
        assertThat(onInvalid.intent()).isEqualTo(KnowsIntent.ANSWER);
        assertThat(onInvalid.source()).isEqualTo(IntentRouter.SOURCE_FALLBACK);
    }
}
