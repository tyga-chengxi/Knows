package com.ruoyi.knows.service.impl;

import cn.hutool.cache.Cache;
import cn.hutool.cache.CacheUtil;
import com.alibaba.fastjson2.JSON;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.knows.common.KnowsIntent;
import com.ruoyi.knows.domain.IntentResult;
import com.ruoyi.knows.domain.KnowsChatRecord;
import com.ruoyi.knows.domain.KnowsInterviewer;
import com.ruoyi.knows.domain.KnowsInterviewSession;
import com.ruoyi.knows.domain.KnowsPromptTemplate;
import com.ruoyi.knows.mapper.KnowsInterviewerMapper;
import com.ruoyi.knows.mapper.KnowsPromptTemplateMapper;
import com.ruoyi.knows.service.AiService;
import com.ruoyi.knows.service.IKnowsChatService;
import com.ruoyi.knows.service.IKnowsSessionService;
import com.ruoyi.knows.service.agent.IntentRouter;
import com.ruoyi.knows.service.rag.HybridRetriever;
import com.ruoyi.knows.utils.ResumeReportParser;
import com.ruoyi.knows.utils.ScoreBlockParser;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import reactor.core.publisher.Flux;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * AI 对话服务
 *
 * 单轮链路：意图路由（规则短路 → 模型分类 → 兜底作答）→ 分支执行
 *   → 角色Prompt → RAG召回(可选) → 历史截断 → 本轮意图约束 → 本次输入 → DashScope流式
 *
 * 两类输出隔离：
 *   1) AI 输出末尾的【评分与建议】块在流式阶段被过滤（候选人不可见），仅解析入库；
 *   2) 意图路由结果以 intent 事件先于正文下发，前端据此渲染徽标与分支提示。
 *
 * 分支行为（详见 resolveRound / intentConstraint）：
 *   ANSWER 正常作答并评分；SKIP 跳过本题不评分；REASK 重述同题不推进轮次；
 *   HINT 只给思路不评分；CHITCHAT 闲聊不入上下文（getPromptHistory 过滤）；
 *   END 零生成调用，直接结束会话并触发异步复盘。
 */
@Slf4j
@Service
public class AiServiceImpl implements AiService {

    /** AI 请求历史文本预算（字符）：仅作用于时序历史对话段，不含角色Prompt/RAG段；累计超预算即停止纳入更旧轮 */
    private static final int HISTORY_BUDGET_CHARS = 4000;
    /** 预算截取的最大轮数安全上限（防极端超长会话全表扫描；每轮至多2行 ⇒ 单次查询 LIMIT = maxRounds*2+2） */
    private static final int HISTORY_MAX_ROUNDS = 12;

    /** 角色Prompt引用数据缓存（模板 key=careerId:difficulty、面试官 key=interviewerId）。TTL 5min；管理端编辑最多延迟5分钟生效（可接受）。
     *  仅缓存配置数据（模板/人设），不缓存任何计数/会话态；get(key, loader) 自带按 key 双检锁与空值负缓存，勿手写锁。 */
    private static final Cache<String, KnowsPromptTemplate> TEMPLATE_CACHE = CacheUtil.newTimedCache(5 * 60 * 1000L);
    private static final Cache<Long, KnowsInterviewer> INTERVIEWER_CACHE = CacheUtil.newTimedCache(5 * 60 * 1000L);

    /** 总结评分正则：优先匹配 "x.x/10" 格式，其次 "总体评分/总分：x.x"（防误抓正文数字） */
    private static final Pattern SCORE_SLASH_PATTERN = Pattern.compile("(\\d+(?:\\.\\d)?)\\s*/\\s*10");
    private static final Pattern SCORE_LABEL_PATTERN = Pattern.compile("(?:总体评分|总分)[：:]\\s*(\\d+(?:\\.\\d)?)");

    /** 综合评价入库上限（knows_interview_session.evaluation varchar(2000)） */
    private static final int EVALUATION_MAX_LEN = 2000;

    /** 简历分析输入上限（字符）：超长截断，保护单次 Prompt 体量 */
    private static final int RESUME_MAX_INPUT_CHARS = 8000;
    /** 简历分析中 JD 段输入上限（字符） */
    private static final int RESUME_JD_MAX_CHARS = 2000;
    /** 简历摘要注入上限（字符）：独立于 HISTORY_BUDGET_CHARS，避免挤占对话预算 */
    private static final int RESUME_SUMMARY_MAX_CHARS = 1200;

    /** 周报统计摘要输入上限（字符） */
    private static final int WEEKLY_STATS_MAX_CHARS = 4000;
    /** 单条薄弱知识点长度上限（超出视为误抓正文） */
    private static final int WEAK_POINT_MAX_CHARS = 60;
    /** 每周沉淀的薄弱知识点条数上限 */
    private static final int MAX_WEAK_POINTS = 5;

    /** 输出格式约束（原文追加在角色 Prompt 末尾） */
    private static final String OUTPUT_FORMAT_CONSTRAINT = "\n\n【输出格式约束】\n"
            + "你完成正文回答后，必须另起一行，按如下固定格式输出评分块（该块仅用于系统记录，不会展示给候选人）：\n"
            + "【评分与建议】\n"
            + "评分：7/10\n"
            + "建议：你对候选人本题表现的优化建议，不超过200字。\n"
            + "要求：\n"
            + "正文中禁止出现 【评分与建议】 字样\n"
            + "评分块之后不得再输出任何正文内容";

    /** 默认兜底角色提示词（无模板 / 模板未配置时使用） */
    private static final String DEFAULT_ROLE_PROMPT =
            "你是一位专业严谨的模拟面试官。你的职责是：针对候选人的岗位方向，"
            + "以问答形式开展结构化面试。每次根据候选人的回答给出专业反馈、追问与评分依据，"
            + "语气友好但专业。";

    private final ChatModel chatModel;
    private final IKnowsSessionService sessionService;
    private final IKnowsChatService chatService;
    private final HybridRetriever retriever;
    private final KnowsPromptTemplateMapper templateMapper;
    private final KnowsInterviewerMapper interviewerMapper;
    /** 意图路由（规则短路 + 模型分类 + 兜底） */
    private final IntentRouter intentRouter;

    public AiServiceImpl(ChatModel chatModel,
                         IKnowsSessionService sessionService,
                         IKnowsChatService chatService,
                         HybridRetriever retriever,
                         KnowsPromptTemplateMapper templateMapper,
                         KnowsInterviewerMapper interviewerMapper,
                         IntentRouter intentRouter) {
        this.chatModel = chatModel;
        this.sessionService = sessionService;
        this.chatService = chatService;
        this.retriever = retriever;
        this.templateMapper = templateMapper;
        this.interviewerMapper = interviewerMapper;
        this.intentRouter = intentRouter;
    }

    @Override
    public void chatStream(String sessionId, String userContent, SseEmitter emitter) {
        try {
            // ① 会话获取：归属 + 进行中校验已由 Controller 在提交线程池前同步完成（此时有安全上下文）。
            //    本方法运行在 aiSseExecutor 线程池线程中，ThreadLocal 安全上下文不传递，
            //    validateActive/SecurityUtils 会抛"获取用户信息异常"，故此处仅取数据 + 判空兜底。
            KnowsInterviewSession session = sessionService.getSession(sessionId);
            if (session == null) {
                throw new ServiceException("会话不存在");
            }

            // ② 意图路由（规则短路 → 模型分类 → 兜底作答）；结果先下发，前端据此渲染意图徽标
            IntentResult intentResult = intentRouter.route(userContent);
            String intent = intentResult.intent();
            sendEvent(emitter, "intent", Map.of(
                    "intent", intent,
                    "source", intentResult.source(),
                    "latencyMs", intentResult.latencyMs()));

            // ③ 预算式历史截断（自最新整轮按字符预算动态纳入；闲聊已被 getPromptHistory 过滤）
            IKnowsChatService.PromptHistory ph = chatService.getPromptHistory(
                    sessionId, HISTORY_BUDGET_CHARS, HISTORY_MAX_ROUNDS);
            int round = resolveRound(ph.actualMaxRound(), intent);

            // ④ 结束意图：0 次生成，直接结束会话（复用 CAS + 异步复盘），以 done{ended:true} 收尾
            if (KnowsIntent.END.equals(intent)) {
                saveUserRecord(sessionId, userContent, round, intent, intentResult.latencyMs());
                boolean ended = sessionService.endSessionBySystem(sessionId);
                Map<String, Object> done = new HashMap<>();
                done.put("recordId", 0L);
                done.put("intent", intent);
                done.put("ended", ended);
                done.put("message", ended ? "已结束本次面试，正在生成复盘总结" : "本次面试已结束");
                sendEvent(emitter, "done", done);
                emitter.complete();
                return;
            }

            // ⑤ 角色Prompt（含输出格式约束）：模板(职业×难度) → 变量替换 → 人设叠加 → 简历摘要 → 兜底
            String rolePrompt = buildRolePrompt(session);

            // ⑥ RAG召回（可选段，按会话归属过滤：公开 + 本人）；闲聊不检索，省一次 embedding + 向量查询
            boolean needRag = !KnowsIntent.CHITCHAT.equals(intent);
            HybridRetriever.RetrievalResult retrieval = needRag
                    ? retriever.retrieve(userContent, session.getUserId(), session.getCareerId())
                    : HybridRetriever.RetrievalResult.empty();
            List<Map<String, Object>> knowledge = retrieval.items();
            Integer retrieveMs = needRag ? (int) retrieval.retrieveMs() : null;
            Integer rerankMs = retrieval.reranked() ? (int) retrieval.rerankMs() : null;
            String ragSnippet = buildRagSnippet(knowledge);

            // ⑦ 完整Prompt：角色 → RAG → 历史 → 本轮意图约束 → 本次输入
            Prompt prompt = buildPrompt(rolePrompt, ragSnippet, ph.messages(), userContent,
                    intentConstraint(intent));

            // ⑧ 先入库用户消息（带意图标签与分类耗时，供事后统计分类分布与开销）
            saveUserRecord(sessionId, userContent, round, intent, intentResult.latencyMs());

            // 仅「正常作答」产出本题评分：跳过/重问/提示/闲聊都不评分
            boolean allowScore = KnowsIntent.ANSWER.equals(intent);

            // 流式状态（主订阅内采集，禁止二次订阅冷流）
            StringBuilder fullAnswer = new StringBuilder(); // 完整答案（含评分块，供入库解析）
            StringBuilder deltaBuffer = new StringBuilder(); // 流式过滤累计
            boolean[] filtered = {false};                    // 是否已命中评分块分隔符
            AtomicLong totalTokens = new AtomicLong(0);      // token 采集

            Flux<ChatResponse> flux = chatModel.stream(prompt);
            flux.subscribe(
                    response -> {
                        // token 采集：流式元素携带 usage 时记录（取最后一个非空）
                        Usage usage = response.getMetadata().getUsage();
                        if (usage != null && usage.getTotalTokens() != null) {
                            totalTokens.set(usage.getTotalTokens());
                        }

                        String text = response.getResult().getOutput().getText();
                        if (text != null && !text.isEmpty()) {
                            fullAnswer.append(text);
                            sendDeltaWithFilter(emitter, text, deltaBuffer, filtered);
                        }
                    },
                    error -> {
                        // DashScope 真实错误原因在响应体里（WebClientResponseException.getMessage() 只有状态行），
                        // 提取 body 打印日志 + 透传前端，避免被"400 Bad Request"蒙蔽（如欠费 Arrearage / 模型未开通）
                        String detail = error.getMessage();
                        if (error instanceof WebClientResponseException wce) {
                            String body = wce.getResponseBodyAsString();
                            log.error("DashScope 流式调用失败 status={} body={}",
                                    wce.getStatusCode().value(), body);
                            if (body != null && !body.isBlank()) {
                                try {
                                    Object msg = JSON.parseObject(body).get("message");
                                    if (msg == null) {
                                        Object err = JSON.parseObject(body).get("error");
                                        if (err instanceof Map<?, ?> em) msg = em.get("message");
                                    }
                                    if (msg != null) detail = detail + " | " + msg;
                                } catch (Exception ignore) {
                                    detail = detail + " | " + body;
                                }
                            }
                        } else {
                            log.error("DashScope 流式调用失败", error);
                        }
                        sendEvent(emitter, "error", Map.of("message", "AI生成异常: " + detail));
                        emitter.complete();
                    },
                    () -> {
                        // 完成：解析评分块（仅作答轮）→ 入库 → done 下发 recordId/评分/意图
                        BigDecimal score = null;
                        String suggestion = null;
                        String full = fullAnswer.toString();
                        if (allowScore) {
                            int sep = ScoreBlockParser.findSeparator(full);
                            if (sep >= 0) {
                                String block = full.substring(sep + ScoreBlockParser.SEPARATOR.length());
                                score = ScoreBlockParser.parseScore(block);
                                suggestion = ScoreBlockParser.parseSuggestion(block);
                            }
                        }
                        // 无论是否评分，评分块正文都不入库、不回显（候选人看不到评分依据）
                        String body = ScoreBlockParser.stripScoreBlock(full);
                        Long refId = knowledge.isEmpty() ? null : (Long) knowledge.get(0).get("knowledgeId");
                        Integer hit = needRag ? (knowledge.isEmpty() ? 0 : 1) : null;
                        Integer tokenUsage = totalTokens.get() > 0 ? (int) totalTokens.get() : null;
                        Long recordId = saveAiRecord(sessionId, body, round, intent, refId, score, suggestion,
                                tokenUsage, retrieveMs, rerankMs, hit);

                        Map<String, Object> done = new HashMap<>();
                        done.put("recordId", recordId == null ? 0L : recordId);
                        done.put("intent", intent);
                        done.put("questionScore", score);    // null 前端不展示评分
                        done.put("suggestion", suggestion);  // null 前端不展示建议
                        sendEvent(emitter, "done", done);
                        emitter.complete();
                    }
            );
        } catch (Exception e) {
            sendEvent(emitter, "error", Map.of("message", "服务异常: " + e.getMessage()));
            emitter.complete();
        }
    }

    /**
     * 轮次推进规则：只有 ANSWER / SKIP 开启新轮，REASK / HINT / CHITCHAT 仍属当前题（不推进）。
     * 非推进意图在无历史（maxRound=0）时落到第 1 轮，避免出现 0 轮记录。
     */
    private int resolveRound(int actualMaxRound, String intent) {
        if (KnowsIntent.REASK.equals(intent) || KnowsIntent.HINT.equals(intent)
                || KnowsIntent.CHITCHAT.equals(intent)) {
            return Math.max(1, actualMaxRound);
        }
        return actualMaxRound + 1;
    }

    /**
     * 本轮意图约束（追加到 Prompt 末尾，按意图改变本轮行为）
     * 非作答轮显式要求不输出【评分与建议】块；即使模型漏了，入库侧也会因 allowScore=false 丢弃评分。
     */
    private String intentConstraint(String intent) {
        return switch (intent) {
            case KnowsIntent.SKIP -> "\n\n【本轮意图：跳过本题】候选人要求跳过当前问题。"
                    + "请用一句话简短确认，不要评分、不要追问，然后直接提出下一道新题。本轮不要输出【评分与建议】块。";
            case KnowsIntent.REASK -> "\n\n【本轮意图：重新提问】候选人希望重新听一遍当前题目（可能没听清或题意不清）。"
                    + "请用更清晰、更简短的方式重新表述同一道题，不要换题、不要评分。本轮不要输出【评分与建议】块。";
            case KnowsIntent.HINT -> "\n\n【本轮意图：请求提示】候选人请求提示。"
                    + "请给出思路方向或关键知识点提示，不要直接给完整答案；本轮不评分。本轮不要输出【评分与建议】块。";
            case KnowsIntent.CHITCHAT -> "\n\n【本轮意图：闲聊】候选人在闲聊或提与面试无关的问题。"
                    + "请用一句简短友好的话回应，并自然引导回到面试题目；本轮不评分。本轮不要输出【评分与建议】块。";
            default -> "";
        };
    }

    @Override
    public Map<String, Object> summarizeSession(String sessionId) {
        // 全量对话（按时间升序，剔除闲聊），无记录则无需总结
        List<KnowsChatRecord> records = chatService.getReviewHistory(sessionId);
        if (records == null || records.isEmpty()) {
            return null;
        }

        // 复盘总结 Prompt（独立于会话角色人设，输出固定三段式）
        StringBuilder sb = new StringBuilder();
        sb.append("你是面试复盘分析师。基于以下完整面试对话，总结候选人的薄弱知识点（200字内），")
          .append("并给出本次面试总体评分（1~10，一位小数）。\n\n【面试对话】\n");
        for (KnowsChatRecord r : records) {
            String prefix = "u".equals(r.getSender()) ? "候选人: " : "面试官: ";
            sb.append(prefix).append(r.getContent() == null ? "" : r.getContent()).append("\n");
        }
        sb.append("\n【输出格式】\n综合评价：<薄弱知识点总结，200字内>\n总体评分：<1~10，一位小数>/10");

        // 非流式同步调用（每场面试仅一次，不消耗候选人配额，不调 SecurityUtils）
        ChatResponse response = chatModel.call(new Prompt(List.of(new SystemMessage(sb.toString()))));
        String text = response == null || response.getResult() == null
                || response.getResult().getOutput() == null
                ? null : response.getResult().getOutput().getText();
        if (text == null || text.trim().isEmpty()) {
            return null;
        }

        String evaluation = text.trim();
        if (evaluation.length() > EVALUATION_MAX_LEN) {
            evaluation = evaluation.substring(0, EVALUATION_MAX_LEN);
        }
        BigDecimal scoreTotal = parseSummaryScore(text);

        Map<String, Object> result = new HashMap<>();
        result.put("evaluation", evaluation);
        result.put("scoreTotal", scoreTotal);
        return result;
    }

    @Override
    public Map<String, Object> analyzeResume(String rawText, String targetCareerName, String targetJd) {
        if (rawText == null || rawText.isBlank()) {
            return null;
        }
        String body = rawText.trim();
        if (body.length() > RESUME_MAX_INPUT_CHARS) {
            body = body.substring(0, RESUME_MAX_INPUT_CHARS);
        }

        // 简历体检 Prompt：固定六段式输出（前五段为报告正文，末两段为结构化元信息）
        StringBuilder sb = new StringBuilder();
        sb.append("你是资深秋招简历顾问。请对以下候选人简历做一次结构化「简历体检」，用中文 Markdown 输出。\n");
        if (targetCareerName != null && !targetCareerName.isBlank()) {
            sb.append("【目标岗位方向】").append(targetCareerName.trim()).append("\n");
        }
        if (targetJd != null && !targetJd.isBlank()) {
            String jd = targetJd.trim();
            if (jd.length() > RESUME_JD_MAX_CHARS) {
                jd = jd.substring(0, RESUME_JD_MAX_CHARS);
            }
            sb.append("【目标岗位JD（用于匹配度判断）】\n").append(jd).append("\n");
        }
        sb.append("【简历正文】\n").append(body).append("\n\n");
        // 注入基准日期：模型自身没有"今天"的概念，不注入会把 2026 这类年份当成未来，
        // 从而把「2026.07-至今」这类正常经历误判为"时间未结束/未来时间不合理"，
        // 也会把"在读期间有实习/项目（实习开始早于毕业年份）"误判成逻辑矛盾
        sb.append("【当前日期】").append(LocalDate.now()).append("\n")
          .append("（时间合理性一律以此日期为基准判断：\n")
          .append("- 早于或等于该日期的起止时间都属已发生/进行中，不得判为\"未来时间\"或\"时间未结束\"；\n")
          .append("- 在读学生的毕业年份晚于当前日期属正常，不得因\"实习/项目开始时间早于毕业时间\"而判为矛盾；\n")
          .append("- 仅当出现晚于该日期的开始时间、或起止顺序颠倒时，才算时间问题。）\n");
        sb.append("【输出格式（严格遵守，不要输出任何额外说明、前后缀或代码块标记）】\n")
          .append("## 综合评价\n<200字内，整体印象与竞争力判断>\n")
          .append("## 简历亮点\n1. <亮点，须能对应到简历中的具体事实>\n")
          .append("## 待改进问题\n1. <问题，并说明为什么是问题>\n")
          .append("## 优化建议\n1. <可直接落地的修改建议>\n")
          .append("## 面试问题预测\n1. <面试官最可能针对这份简历追问的问题>\n")
          .append("## 技能标签\n<用英文逗号分隔的8~15个技能关键词，只要词，不要句子>\n")
          .append("评分：x.x/10");

        // 非流式同步调用（每次分析一次；由调用方在线程池中执行，不占用请求线程）
        ChatResponse response = chatModel.call(new Prompt(List.of(new SystemMessage(sb.toString()))));
        String text = response == null || response.getResult() == null
                || response.getResult().getOutput() == null
                ? null : response.getResult().getOutput().getText();
        if (text == null || text.trim().isEmpty()) {
            return null;
        }
        String full = text.trim();

        Map<String, Object> result = new HashMap<>();
        // 报告正文剥离「技能标签」段与评分行（单独入库，前端分区展示）
        result.put("report", ResumeReportParser.stripMetaBlock(full));
        result.put("score", ResumeReportParser.parseScore(full));
        result.put("skillTags", ResumeReportParser.parseSkillTags(full));
        if (response.getMetadata() != null && response.getMetadata().getUsage() != null
                && response.getMetadata().getUsage().getTotalTokens() != null) {
            result.put("tokenUsage", response.getMetadata().getUsage().getTotalTokens().intValue());
        }
        return result;
    }

    @Override
    public Map<String, Object> weeklyReview(String statsText, String userName) {
        if (statsText == null || statsText.isBlank()) {
            return null;
        }
        String body = statsText.trim();
        if (body.length() > WEEKLY_STATS_MAX_CHARS) {
            body = body.substring(0, WEEKLY_STATS_MAX_CHARS);
        }

        // 周报复盘 Prompt：固定五段式，末段「薄弱知识点」用于沉淀长期记忆（每条一行、以 - 开头，便于机器解析）
        StringBuilder sb = new StringBuilder();
        sb.append("你是秋招陪跑教练。基于候选人本周的面试与投递数据，写一份简短、具体、可执行的本周复盘。\n");
        if (userName != null && !userName.isBlank()) {
            sb.append("候选人称呼：").append(userName.trim()).append("\n");
        }
        sb.append("【本周数据】\n").append(body).append("\n\n");
        sb.append("【输出格式（严格遵守，中文 Markdown，不要输出任何额外说明或代码块标记）】\n")
          .append("## 本周概览\n<3~4 句，概括本周投入与产出，语气务实不吹捧>\n")
          .append("## 面试表现分析\n<结合评分与轮次给出判断；没有面试数据时明确写「本周没有模拟面试记录」>\n")
          .append("## 投递进展点评\n<结合投递数、状态分布、停滞项给出判断；没有投递数据时明确说明>\n")
          .append("## 下周行动建议\n1. <可执行动作，例如「补 X 主题并做 2 场 Lv.3 模拟」>\n2. …\n")
          .append("## 薄弱知识点\n- <从面试/简历暴露出的具体知识短板，一条一行，不超过 5 条>\n");

        ChatResponse response = chatModel.call(new Prompt(List.of(new SystemMessage(sb.toString()))));
        String text = response == null || response.getResult() == null
                || response.getResult().getOutput() == null
                ? null : response.getResult().getOutput().getText();
        if (text == null || text.trim().isEmpty()) {
            return null;
        }
        String full = text.trim();

        Map<String, Object> result = new HashMap<>();
        result.put("report", full);
        result.put("weakPoints", parseWeakPoints(full));
        if (response.getMetadata() != null && response.getMetadata().getUsage() != null
                && response.getMetadata().getUsage().getTotalTokens() != null) {
            result.put("tokenUsage", response.getMetadata().getUsage().getTotalTokens().intValue());
        }
        return result;
    }

    /** 解析「薄弱知识点」段为列表（复用 ResumeReportParser 的段提取，再按行拆分去掉列表符号） */
    private List<String> parseWeakPoints(String report) {
        String section = ResumeReportParser.extractSection(report, "薄弱知识点");
        if (section == null || section.isBlank()) {
            return List.of();
        }
        List<String> points = new ArrayList<>();
        for (String line : section.split("\\R")) {
            String item = line.replaceAll("^\\s*([-*+]|\\d+[.、)])\\s*", "").trim();
            if (item.isEmpty() || item.length() > WEAK_POINT_MAX_CHARS) {
                continue;
            }
            points.add(item);
            if (points.size() >= MAX_WEAK_POINTS) {
                break;
            }
        }
        return points;
    }

    /** 解析总体评分：优先 /10 格式，其次 标签前缀格式；解析失败返回 null（留空不阻塞） */
    private BigDecimal parseSummaryScore(String text) {
        Matcher m10 = SCORE_SLASH_PATTERN.matcher(text);
        if (m10.find()) {
            return new BigDecimal(m10.group(1)).setScale(1, RoundingMode.HALF_UP);
        }
        Matcher mLabel = SCORE_LABEL_PATTERN.matcher(text);
        if (mLabel.find()) {
            return new BigDecimal(mLabel.group(1)).setScale(1, RoundingMode.HALF_UP);
        }
        return null;
    }

    /**
     * 角色Prompt渲染（阶段3+4）：
     * 模板(职业×难度, status=0) → 内置变量替换 → 面试官人设叠加 → 面试约束 → 输出格式
     * 数据全部取自会话快照（session），不依赖异步线程安全上下文
     */
    private String buildRolePrompt(KnowsInterviewSession session) {
        // ① 模板：职业×难度，仅取启用态（TTL 5min 本地缓存，消除每轮重复查库）
        KnowsPromptTemplate template = null;
        if (session.getCareerId() != null && session.getDifficultyLevel() != null) {
            String tKey = session.getCareerId() + ":" + session.getDifficultyLevel();
            template = TEMPLATE_CACHE.get(tKey, () -> templateMapper.selectOne(new LambdaQueryWrapper<KnowsPromptTemplate>()
                    .eq(KnowsPromptTemplate::getCareerId, session.getCareerId())
                    .eq(KnowsPromptTemplate::getDifficultyLevel, session.getDifficultyLevel())
                    .eq(KnowsPromptTemplate::getStatus, "0")
                    .last("LIMIT 1")));
        }

        // ② 面试官：缓存内取后仍校验启用态（管理端停用最多延迟5分钟生效）
        KnowsInterviewer interviewer = null;
        if (session.getInterviewerId() != null) {
            KnowsInterviewer got = INTERVIEWER_CACHE.get(session.getInterviewerId(),
                    () -> interviewerMapper.selectById(session.getInterviewerId()));
            if (got != null && "0".equals(got.getStatus())) {
                interviewer = got;
            }
        }

        // ③ 基础提示词：模板未配 / 空白 → 兜底
        String base = (template != null && template.getSystemPrompt() != null
                && !template.getSystemPrompt().isBlank())
                ? template.getSystemPrompt() : DEFAULT_ROLE_PROMPT;

        StringBuilder sb = new StringBuilder(render(base, session, interviewer));

        // ④ 面试官人设叠加段（选填）
        if (interviewer != null && interviewer.getPersonality() != null
                && !interviewer.getPersonality().isBlank()) {
            sb.append("\n\n【面试官人设叠加】").append(interviewer.getPersonality());
        }

        // ⑤ 简历摘要段（选填）：createSession 时快照入库，异步线程只读快照不查库、不碰安全上下文
        String resumeSummary = session.getResumeSummary();
        if (resumeSummary != null && !resumeSummary.isBlank()) {
            String digest = resumeSummary.trim();
            if (digest.length() > RESUME_SUMMARY_MAX_CHARS) {
                digest = digest.substring(0, RESUME_SUMMARY_MAX_CHARS);
            }
            sb.append("\n\n【候选人简历摘要（用于针对性提问与追问，不要逐条复述给候选人）】\n").append(digest);
        }

        // ⑥ 长期记忆段（选填）：跨会话沉淀的薄弱点与技能画像（同样来自会话快照，独立预算 500 字）
        String memorySnippet = session.getMemorySnippet();
        if (memorySnippet != null && !memorySnippet.isBlank()) {
            sb.append("\n\n【候选人历史表现记忆（避免重复考察已掌握内容，优先追问历史短板）】\n")
              .append(memorySnippet.trim());
        }

        // ⑦ 本次面试约束（难度/压力/追问频次）
        sb.append("\n\n【本次面试约束】难度等级：")
          .append(session.getDifficultyLevel() == null ? "-" : session.getDifficultyLevel()).append("/5")
          .append("，压力追问开关：").append(interviewer != null && "1".equals(interviewer.getPressureMode()) ? "开启" : "关闭")
          .append("，追问频次：")
          .append(interviewer != null && interviewer.getFollowupFrequency() != null ? interviewer.getFollowupFrequency() : "-")
          .append("/3");

        // ⑧ 输出格式约束
        sb.append(OUTPUT_FORMAT_CONSTRAINT);
        return sb.toString();
    }

    /**
     * 内置变量替换：{careerName} {difficultyLevel} {pressureMode} {followupFrequency} {interviewerName}
     * 无对应值置空串；模板中未引用的变量不受影响
     */
    private String render(String prompt, KnowsInterviewSession session, KnowsInterviewer interviewer) {
        Map<String, String> vars = new HashMap<>();
        vars.put("careerName", session.getCareerName() == null ? "" : session.getCareerName());
        vars.put("difficultyLevel", session.getDifficultyLevel() == null ? "" : String.valueOf(session.getDifficultyLevel()));
        vars.put("interviewerName", session.getInterviewerName() == null ? "" : session.getInterviewerName());
        vars.put("pressureMode", interviewer != null && "1".equals(interviewer.getPressureMode()) ? "开启" : "关闭");
        vars.put("followupFrequency",
                interviewer != null && interviewer.getFollowupFrequency() != null
                        ? String.valueOf(interviewer.getFollowupFrequency()) : "");
        String result = prompt;
        for (Map.Entry<String, String> e : vars.entrySet()) {
            result = result.replace("{" + e.getKey() + "}", e.getValue());
        }
        return result;
    }

    /** RAG片段（空命中返回空串，不进入Prompt） */
    private String buildRagSnippet(List<Map<String, Object>> knowledge) {
        if (knowledge == null || knowledge.isEmpty()) return "";
        StringBuilder sb = new StringBuilder("\n【参考知识库资料，回答时优先引用】\n");
        for (Map<String, Object> k : knowledge) {
            sb.append("- 《").append(k.get("title")).append("》: ")
              .append(k.get("content")).append("\n");
        }
        return sb.toString();
    }

    /** 完整Prompt：角色 → RAG → 历史 → 本轮意图约束 → 本次输入 */
    private Prompt buildPrompt(String rolePrompt, String ragSnippet,
                               List<KnowsChatRecord> history, String userContent, String intentConstraint) {
        StringBuilder full = new StringBuilder();
        full.append(rolePrompt);
        if (!ragSnippet.isEmpty()) full.append(ragSnippet);

        full.append("\n【历史对话】\n");
        for (KnowsChatRecord r : history) {
            String prefix = "u".equals(r.getSender()) ? "候选人: " : "面试官: ";
            full.append(prefix).append(r.getContent()).append("\n");
        }
        if (intentConstraint != null && !intentConstraint.isEmpty()) {
            full.append(intentConstraint);
        }
        full.append("\n【本次输入】\n候选人: ").append(userContent);

        return new Prompt(List.of(new SystemMessage(full.toString())));
    }

    /**
     * 流式过滤：delta 只发正文
     * 规则：
     *   1. 未命中完整分隔符 → 本次 chunk 全文发出，但尾部若部分匹配分隔符前缀则保留缓冲等补全
     *   2. 命中完整分隔符 → 只发本次 chunk 中位于分隔符之前的增量，分隔符及其后全部吞掉
     *   3. 过滤态一旦进入，后续所有 chunk 全部吞掉，不再发 delta
     */
    private void sendDeltaWithFilter(SseEmitter emitter, String chunk,
                                     StringBuilder deltaBuffer, boolean[] filtered) {
        deltaBuffer.append(chunk);

        if (!filtered[0]) {
            int sepIdx = deltaBuffer.indexOf(ScoreBlockParser.SEPARATOR);
            if (sepIdx >= 0) {
                // 进入过滤态：只发本次 chunk 中位于分隔符之前的增量
                filtered[0] = true;
                int start = deltaBuffer.length() - chunk.length();
                int end = Math.min(sepIdx, deltaBuffer.length());
                if (end > start) {
                    sendEvent(emitter, "delta", Map.of("content", deltaBuffer.substring(start, end)));
                }
                return;
            }
            // 未命中：保留分隔符前缀部分匹配的尾部，其余发出
            int safeEnd = safeEmitLength(deltaBuffer);
            int start = deltaBuffer.length() - chunk.length();
            if (safeEnd > start) {
                sendEvent(emitter, "delta", Map.of("content", deltaBuffer.substring(start, safeEnd)));
            }
        }
        // 已进入过滤态：全部吞掉
    }

    /**
     * 计算可安全发出的结束位置：末尾若与分隔符前缀部分匹配，保留这些字符等待下一 chunk 补全。
     * 返回下标（不含），即 [0, safeEnd) 可安全发出。
     */
    private int safeEmitLength(StringBuilder buffer) {
        String sep = ScoreBlockParser.SEPARATOR;
        int bufLen = buffer.length();
        for (int keep = 1; keep < sep.length(); keep++) {
            if (bufLen - keep < 0) break;
            String tail = buffer.substring(bufLen - keep);
            if (sep.startsWith(tail)) {
                return bufLen - keep;
            }
        }
        return bufLen;
    }

    /** 用户消息入库（带意图标签与分类耗时），返回主键 recordId */
    private Long saveUserRecord(String sessionId, String content, int round, String intent, long intentMs) {
        KnowsChatRecord record = new KnowsChatRecord();
        record.setSessionId(sessionId);
        record.setSender("u");
        record.setContent(content);
        record.setContentType("0");
        record.setRoundNum(round);
        record.setIntent(intent);
        record.setIntentMs((int) intentMs);
        record.setCreatedAt(new Date());
        return chatService.insertRecord(record);
    }

    /**
     * AI 消息入库（含评分/建议/token 与检索指标），返回主键 recordId
     * 检索指标挂在 AI 行：retrieveMs 检索耗时、rerankMs 重排耗时、hit 是否命中知识库
     */
    private Long saveAiRecord(String sessionId, String content, int round, String intent,
                              Long knowledgeId, BigDecimal score, String suggestion, Integer tokenUsage,
                              Integer retrieveMs, Integer rerankMs, Integer hit) {
        KnowsChatRecord record = new KnowsChatRecord();
        record.setSessionId(sessionId);
        record.setSender("a");
        record.setContent(content);
        record.setContentType("0");
        record.setKnowledgeRefId(knowledgeId);
        record.setRoundNum(round);
        record.setQuestionScore(score);
        record.setSuggestion(suggestion);
        record.setTokenUsage(tokenUsage);
        record.setIntent(intent);
        record.setRetrieveMs(retrieveMs);
        record.setRerankMs(rerankMs);
        record.setRetrievalHit(hit);
        record.setCreatedAt(new Date());
        return chatService.insertRecord(record);
    }

    /** SSE 事件发送（type 塞进 data payload，前端从 parsed.type 判断） */
    private void sendEvent(SseEmitter emitter, String type, Map<String, Object> data) {
        try {
            Map<String, Object> payload = new HashMap<>(data);
            payload.put("type", type);
            emitter.send(SseEmitter.event().data(payload));
        } catch (IOException | IllegalStateException e) {
            // 连接断开忽略
        }
    }
}
