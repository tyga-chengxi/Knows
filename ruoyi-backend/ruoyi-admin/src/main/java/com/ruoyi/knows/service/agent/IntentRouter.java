package com.ruoyi.knows.service.agent;

import cn.hutool.cache.CacheUtil;
import cn.hutool.cache.impl.TimedCache;
import com.ruoyi.common.utils.StringUtils;
import com.ruoyi.knows.ai.gateway.AiChatRequest;
import com.ruoyi.knows.ai.gateway.AiChatResult;
import com.ruoyi.knows.ai.gateway.AiGateway;
import com.ruoyi.knows.common.KnowsIntent;
import com.ruoyi.knows.common.logging.TraceIds;
import com.ruoyi.knows.domain.IntentResult;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 面试对话意图路由（三层）
 *
 * 分层设计（成本与准确率的分工）：
 *   L1-a 长度放电：输入超过 {@link #ANSWER_MIN_LEN} 字直接判「作答」，**0 次模型调用**——
 *        面试场景里长文本几乎必然是答题，这一步消掉了绝大多数分类开销；
 *   L1-b 规则命中：{@link #RULE_MAX_LEN} 字以内的短指令（跳过/换题/不会/提示/结束）由关键词正则直接命中，
 *        同样是 0 次模型调用；
 *   L2  模型分类：仅当「短文本 + 规则未命中」这一窄口子才调用一次轻量分类（约束只输出一个标签 +
 *        白名单校验 + 5 分钟缓存）。
 *
 * 可靠性约定（面试不能被路由打断）：
 *   任何异常、超时、空输出、非法标签，一律回落 {@link KnowsIntent#ANSWER}，
 *   即"拿不准就当作答"，宁可多答一题，也不能把正常答题误判成跳过。
 *
 * @author ruoyi
 */
@Slf4j
@Component
public class IntentRouter {

    /** 规则层生效的最大输入长度（超过则视为作答，不参与关键词匹配） */
    private static final int RULE_MAX_LEN = 20;
    /** 长度放电阈值：超过即判 ANSWER，不再调用模型 */
    private static final int ANSWER_MIN_LEN = 40;

    /** 分类结果缓存 TTL（同一会话反复出现的相同短句无需重复分类；容量沿用 Hutool 默认值，仅影响命中率不影响正确性） */
    private static final long CACHE_TTL_MS = 5 * 60 * 1000L;

    /** 判定来源（写入日志与指标） */
    public static final String SOURCE_RULE = "rule";
    public static final String SOURCE_LENGTH = "length";
    public static final String SOURCE_LLM = "llm";
    public static final String SOURCE_FALLBACK = "fallback";

    /** L1 规则表：顺序即优先级；仅在 RULE_MAX_LEN 内生效 */
    private static final List<Rule> RULES = List.of(
            new Rule(KnowsIntent.END, Pattern.compile(
                    "(结束面试|结束这场|不面了|不聊了|到此为止|退出面试|停止面试|结束吧|结束$)")),
            new Rule(KnowsIntent.SKIP, Pattern.compile(
                    "(跳过|下一题|下一个问题|换一题|换个题|换道题|换一个问题|不会|答不上|答不出|不知道|没思路|过这题)")),
            new Rule(KnowsIntent.REASK, Pattern.compile(
                    "(重新(问|出题|说)|再说一遍|再讲一遍|没听清|听不清|没看清|没看懂|题面|什么意思|重复一下|重复一遍)")),
            new Rule(KnowsIntent.HINT, Pattern.compile(
                    "(提示|给点思路|给个方向|求提示|帮我理一下|梳理一下|关键词|从哪入手|从哪儿入手)"))
    );

    /** 意图缓存：仅缓存成功的模型分类，避免把一次性失败长期固化 */
    private static final TimedCache<String, IntentResult> CACHE = CacheUtil.newTimedCache(CACHE_TTL_MS);

    private final AiGateway aiGateway;
    private final ChatModel chatModel;

    /** 模型分类开关：关掉即退化为「规则 + 长度放电 + 兜底作答」，本地无网/降本时可关 */
    @Value("${knows.intent.llm-enabled:true}")
    private boolean llmEnabled;

    @Autowired
    public IntentRouter(AiGateway aiGateway) {
        this.aiGateway = aiGateway;
        this.chatModel = null;
    }

    /** 兼容单测直传 ChatModel 构造器（保留既有 L1 单测零改动） */
    public IntentRouter(ChatModel chatModel) {
        this.aiGateway = null;
        this.chatModel = chatModel;
    }

    /**
     * 路由入口：返回意图与判定来源（不抛异常，任何异常都回落 ANSWER）
     */
    public IntentResult route(String userContent) {
        if (StringUtils.isBlank(userContent)) {
            return new IntentResult(KnowsIntent.ANSWER, SOURCE_FALLBACK, 0);
        }
        String text = userContent.trim();

        // L1-a 长度放电：长文本必然是作答
        if (text.length() > ANSWER_MIN_LEN) {
            return new IntentResult(KnowsIntent.ANSWER, SOURCE_LENGTH, 0);
        }
        // L1-b 规则命中
        if (text.length() <= RULE_MAX_LEN) {
            for (Rule rule : RULES) {
                if (rule.pattern().matcher(text).find()) {
                    log.info("[意图路由] 规则命中 intent={} source={}", rule.intent(), SOURCE_RULE);
                    return new IntentResult(rule.intent(), SOURCE_RULE, 0);
                }
            }
        }
        // L2 模型分类（仅短文本 + 规则未命中）
        return classify(text);
    }

    /** 模型分类：白名单校验 + 缓存 + 全异常兜底 */
    private IntentResult classify(String text) {
        if (!llmEnabled) {
            return new IntentResult(KnowsIntent.ANSWER, SOURCE_FALLBACK, 0);
        }
        String cacheKey = text.toLowerCase(Locale.ROOT);
        IntentResult cached = CACHE.get(cacheKey);
        if (cached != null) {
            return cached;
        }

        long start = System.currentTimeMillis();
        try {
            Prompt prompt = new Prompt(List.of(new SystemMessage(buildClassifyPrompt(text))));
            String rawText;
            if (aiGateway != null) {
                AiChatResult gwResult = aiGateway.chat(AiChatRequest.builder()
                        .capability(AiChatRequest.CAP_INTENT)
                        .prompt(prompt)
                        .traceId(TraceIds.current())
                        .build());
                rawText = gwResult == null ? null : gwResult.content();
            } else {
                ChatResponse response = chatModel.call(prompt);
                rawText = (response == null || response.getResult() == null
                        || response.getResult().getOutput() == null)
                        ? null : response.getResult().getOutput().getText();
            }
            long cost = System.currentTimeMillis() - start;
            String label = parseLabelText(rawText);
            IntentResult result = label == null
                    ? new IntentResult(KnowsIntent.ANSWER, SOURCE_FALLBACK, cost)
                    : new IntentResult(label, SOURCE_LLM, cost);
            if (label != null) {
                CACHE.put(cacheKey, result);
            }
            log.info("[意图路由] 模型分类 intent={} cost={}ms", result.intent(), cost);
            return result;
        } catch (Exception e) {
            long cost = System.currentTimeMillis() - start;
            log.warn("[意图路由] 分类失败回落作答 cost={}ms err={}", cost, e.getMessage());
            return new IntentResult(KnowsIntent.ANSWER, SOURCE_FALLBACK, cost);
        }
    }

    /**
     * 分类 Prompt：只输出一个标签。
     * 用字符串拼接而非 String.format —— 用户输入可能含 % 号，格式化会抛异常。
     */
    private String buildClassifyPrompt(String text) {
        return "你是面试对话的意图分类器。判断候选人这句话的意图，只输出一个标签，"
                + "不要输出任何其他字符、解释或标点。\n"
                + "标签含义：\n"
                + "ANSWER=正常作答面试题或补充回答\n"
                + "SKIP=要求跳过本题/换下一题/表示自己不会答\n"
                + "REASK=要求重新提问/没听清/没看懂题意\n"
                + "HINT=请求提示或解题思路\n"
                + "END=要求结束面试\n"
                + "CHITCHAT=闲聊、寒暄或与面试无关的内容\n"
                + "候选人输入：" + text + "\n"
                + "标签：";
    }

    /** 从模型输出中抽取白名单标签：取最早出现的一个；抽不到返回 null */
    private String parseLabelText(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String upper = text.trim().toUpperCase(Locale.ROOT);
        String found = null;
        int foundIdx = Integer.MAX_VALUE;
        for (String label : KnowsIntent.ALL) {
            int idx = upper.indexOf(label);
            if (idx >= 0 && idx < foundIdx) {
                foundIdx = idx;
                found = label;
            }
        }
        return found;
    }

    /** 规则项：意图 + 匹配模式 */
    private record Rule(String intent, Pattern pattern) {
    }
}
