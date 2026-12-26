package com.ruoyi.knows.service.impl;

import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.knows.ai.gateway.AiChatRequest;
import com.ruoyi.knows.ai.gateway.AiChatResult;
import com.ruoyi.knows.ai.gateway.AiGateway;
import com.ruoyi.knows.ai.gateway.AiStreamChunk;
import com.ruoyi.knows.ai.gateway.AiUsage;
import com.ruoyi.knows.common.KnowsIntent;
import com.ruoyi.knows.common.QuotaReservation;
import com.ruoyi.knows.common.logging.TraceIds;
import com.ruoyi.knows.common.sse.SseStreamHandle;
import com.ruoyi.knows.common.sse.StreamDeltaFilter;
import com.ruoyi.knows.domain.IntentResult;
import com.ruoyi.knows.domain.KnowsChatRecord;
import com.ruoyi.knows.domain.KnowsInterviewSession;
import com.ruoyi.knows.service.AiService;
import com.ruoyi.knows.service.IKnowsChatService;
import com.ruoyi.knows.service.IKnowsSessionService;
import com.ruoyi.knows.service.agent.IntentRouter;
import com.ruoyi.knows.service.rag.HybridRetriever;
import com.ruoyi.knows.turn.TurnPromptAssembler;
import com.ruoyi.knows.utils.AiStreamErrorSupport;
import com.ruoyi.knows.utils.ResumeReportParser;
import com.ruoyi.knows.utils.ScoreBlockParser;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.stereotype.Service;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * AI 对话与非流式分析服务（M2 统一收口至 {@link AiGateway} 与 {@link TurnPromptAssembler}）。
 *
 * <p>旧版 {@link #chatStream} 保留既有 SSE 契约供 M2 兼容过渡窗口使用；
 * Prompt 拼接顺序严格遵守铁则 6（委托 {@link TurnPromptAssembler}），全部模型调用经 {@link AiGateway}
 * 享受熔断、首 token 前降级、Token 计量与平台预算护栏。</p>
 */
@Slf4j
@Service
public class AiServiceImpl implements AiService {

    /** 总结评分正则：优先匹配 "x.x/10" 格式，其次 "总体评分/总分：x.x" */
    private static final Pattern SCORE_SLASH_PATTERN = Pattern.compile("(\\d+(?:\\.\\d)?)\\s*/\\s*10");
    private static final Pattern SCORE_LABEL_PATTERN = Pattern.compile("(?:总体评分|总分)[：:]\\s*(\\d+(?:\\.\\d)?)");

    private static final int EVALUATION_MAX_LEN = 2000;
    private static final int RESUME_MAX_INPUT_CHARS = 8000;
    private static final int RESUME_JD_MAX_CHARS = 2000;
    private static final int WEEKLY_STATS_MAX_CHARS = 4000;
    private static final int WEAK_POINT_MAX_CHARS = 60;
    private static final int MAX_WEAK_POINTS = 5;

    private final AiGateway aiGateway;
    private final TurnPromptAssembler promptAssembler;
    private final IKnowsSessionService sessionService;
    private final IKnowsChatService chatService;
    private final HybridRetriever retriever;
    private final IntentRouter intentRouter;
    private final KnowsChatRoundWriter roundWriter;

    public AiServiceImpl(AiGateway aiGateway,
                         TurnPromptAssembler promptAssembler,
                         IKnowsSessionService sessionService,
                         IKnowsChatService chatService,
                         HybridRetriever retriever,
                         IntentRouter intentRouter,
                         KnowsChatRoundWriter roundWriter) {
        this.aiGateway = aiGateway;
        this.promptAssembler = promptAssembler;
        this.sessionService = sessionService;
        this.chatService = chatService;
        this.retriever = retriever;
        this.intentRouter = intentRouter;
        this.roundWriter = roundWriter;
    }

    @Override
    public void chatStream(String sessionId, String userContent, SseStreamHandle handle, QuotaReservation reservation) {
        AtomicBoolean externalStarted = new AtomicBoolean(false);
        handle.onCancel(() -> {
            if (!externalStarted.get()) {
                reservation.release();
            }
        });
        if (handle.isTerminal()) {
            reservation.release();
            return;
        }
        try {
            KnowsInterviewSession session = sessionService.getSession(sessionId);
            if (session == null) {
                throw new ServiceException("会话不存在");
            }

            IntentResult intentResult = intentRouter.route(userContent);
            String intent = intentResult.intent();
            if (!handle.sendEvent("intent", Map.of(
                    "intent", intent,
                    "source", intentResult.source(),
                    "latencyMs", intentResult.latencyMs()))) {
                reservation.release();
                return;
            }

            IKnowsChatService.PromptHistory ph = chatService.getPromptHistory(
                    sessionId, TurnPromptAssembler.HISTORY_BUDGET_CHARS, TurnPromptAssembler.HISTORY_MAX_ROUNDS);
            int round = promptAssembler.resolveRound(ph.actualMaxRound(), intent);

            if (KnowsIntent.END.equals(intent)) {
                reservation.release();
                boolean ended = sessionService.endSessionBySystem(sessionId);
                Map<String, Object> done = new HashMap<>();
                done.put("recordId", 0L);
                done.put("intent", intent);
                done.put("ended", ended);
                done.put("message", ended ? "已结束本次面试，正在生成复盘总结" : "本次面试已结束");
                handle.sendEvent("done", done);
                handle.complete();
                return;
            }

            String rolePrompt = promptAssembler.buildRolePrompt(session);

            externalStarted.set(true);
            boolean needRag = !KnowsIntent.CHITCHAT.equals(intent);
            HybridRetriever.RetrievalResult retrieval = needRag
                    ? retriever.retrieve(userContent, session.getUserId(), session.getCareerId())
                    : HybridRetriever.RetrievalResult.empty();
            List<Map<String, Object>> knowledge = retrieval.items();
            Integer retrieveMs = needRag ? (int) retrieval.retrieveMs() : null;
            Integer rerankMs = retrieval.reranked() ? (int) retrieval.rerankMs() : null;

            Prompt prompt = promptAssembler.buildPrompt(rolePrompt, promptAssembler.buildRagSnippet(knowledge),
                    ph.messages(), userContent, promptAssembler.intentConstraint(intent));
            if (handle.isTerminal()) {
                return;
            }

            boolean allowScore = KnowsIntent.ANSWER.equals(intent);
            StringBuilder fullAnswer = new StringBuilder();
            StreamDeltaFilter deltaFilter = new StreamDeltaFilter();
            AtomicLong totalTokens = new AtomicLong(0);

            AiChatRequest gwRequest = AiChatRequest.builder()
                    .capability(AiChatRequest.CAP_CHAT)
                    .prompt(prompt)
                    .userId(session.getUserId())
                    .sessionId(sessionId)
                    .traceId(TraceIds.current())
                    .build();

            Flux<AiStreamChunk> flux = aiGateway.chatStream(gwRequest);
            Disposable subscription = flux.subscribe(
                    chunk -> {
                        if (handle.isTerminal()) {
                            return;
                        }
                        AiUsage usage = chunk.usage();
                        if (usage != null && usage.totalTokens() > 0) {
                            totalTokens.set(usage.totalTokens());
                        }
                        String text = chunk.text();
                        if (text != null && !text.isEmpty()) {
                            fullAnswer.append(text);
                            String delta = deltaFilter.feed(text);
                            if (!delta.isEmpty()) {
                                handle.sendEvent("delta", Map.of("content", delta));
                            }
                        }
                    },
                    error -> {
                        if (handle.isTerminal()) {
                            return;
                        }
                        String detail = AiStreamErrorSupport.describe(error);
                        Map<String, Object> payload = new HashMap<>(
                                AiStreamErrorSupport.errorPayload("AI生成异常: " + detail));
                        payload.put("reason", "upstream_error");
                        handle.sendEvent("error", payload);
                        handle.complete();
                    },
                    () -> {
                        if (handle.isTerminal()) {
                            return;
                        }
                        String tail = deltaFilter.finish();
                        if (!tail.isEmpty()) {
                            handle.sendEvent("delta", Map.of("content", tail));
                        }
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
                        String body = ScoreBlockParser.stripScoreBlock(full);
                        Long refId = knowledge.isEmpty() ? null : (Long) knowledge.get(0).get("knowledgeId");
                        Integer hit = needRag ? (knowledge.isEmpty() ? 0 : 1) : null;
                        Integer tokenUsage = totalTokens.get() > 0 ? (int) totalTokens.get() : null;
                        Long recordId;
                        try {
                            recordId = roundWriter.writeRound(sessionId, round, intent, intentResult.latencyMs(),
                                    userContent, body, score, suggestion, refId, tokenUsage,
                                    retrieveMs, rerankMs, hit);
                        } catch (Exception e) {
                            log.warn("对话轮次入库失败 sessionId={}: {}", sessionId, e.getMessage());
                            Map<String, Object> payload = new HashMap<>(
                                    AiStreamErrorSupport.errorPayload("回复保存失败，请重试"));
                            payload.put("reason", "persist_failed");
                            handle.sendEvent("error", payload);
                            handle.complete();
                            return;
                        }
                        Map<String, Object> done = new HashMap<>();
                        done.put("recordId", recordId == null ? 0L : recordId);
                        done.put("intent", intent);
                        done.put("questionScore", score);
                        done.put("suggestion", suggestion);
                        handle.sendEvent("done", done);
                        handle.complete();
                    }
            );
            handle.attachDisposable(subscription);
        } catch (Exception e) {
            if (!externalStarted.get()) {
                reservation.release();
            }
            log.warn("AI 流式处理异常 sessionId={}: {}", sessionId, e.getMessage());
            Map<String, Object> payload = new HashMap<>(
                    AiStreamErrorSupport.errorPayload("服务异常: " + e.getMessage()));
            payload.put("reason", "server_error");
            handle.sendEvent("error", payload);
            handle.complete();
        }
    }

    @Override
    public Map<String, Object> summarizeSession(String sessionId) {
        List<KnowsChatRecord> records = chatService.getReviewHistory(sessionId);
        if (records == null || records.isEmpty()) {
            return null;
        }

        StringBuilder sb = new StringBuilder();
        sb.append("你是面试复盘分析师。基于以下完整面试对话，总结候选人的薄弱知识点（200字内），")
          .append("并给出本次面试总体评分（1~10，一位小数）。\n\n【面试对话】\n");
        for (KnowsChatRecord r : records) {
            String prefix = "u".equals(r.getSender()) ? "候选人: " : "面试官: ";
            sb.append(prefix).append(r.getContent() == null ? "" : r.getContent()).append("\n");
        }
        sb.append("\n【输出格式】\n综合评价：<薄弱知识点总结，200字内>\n总体评分：<1~10，一位小数>/10");

        AiChatResult gwResult = aiGateway.chat(AiChatRequest.builder()
                .capability(AiChatRequest.CAP_SUMMARY)
                .prompt(new Prompt(List.of(new SystemMessage(sb.toString()))))
                .sessionId(sessionId)
                .traceId(TraceIds.current())
                .build());
        String text = gwResult == null ? null : gwResult.content();
        if (text == null || text.trim().isEmpty()) {
            return null;
        }

        String evaluation = text.trim();
        if (evaluation.length() > EVALUATION_MAX_LEN) {
            evaluation = evaluation.substring(0, EVALUATION_MAX_LEN);
        }
        Map<String, Object> result = new HashMap<>();
        result.put("evaluation", evaluation);
        result.put("scoreTotal", parseSummaryScore(text));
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

        AiChatResult gwResult = aiGateway.chat(AiChatRequest.builder()
                .capability(AiChatRequest.CAP_RESUME)
                .prompt(new Prompt(List.of(new SystemMessage(sb.toString()))))
                .traceId(TraceIds.current())
                .build());
        String text = gwResult == null ? null : gwResult.content();
        if (text == null || text.trim().isEmpty()) {
            return null;
        }
        String full = text.trim();

        Map<String, Object> result = new HashMap<>();
        result.put("report", ResumeReportParser.stripMetaBlock(full));
        result.put("score", ResumeReportParser.parseScore(full));
        result.put("skillTags", ResumeReportParser.parseSkillTags(full));
        if (gwResult.usage() != null && gwResult.usage().totalTokens() > 0) {
            result.put("tokenUsage", gwResult.usage().totalTokens());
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

        AiChatResult gwResult = aiGateway.chat(AiChatRequest.builder()
                .capability(AiChatRequest.CAP_WEEKLY)
                .prompt(new Prompt(List.of(new SystemMessage(sb.toString()))))
                .traceId(TraceIds.current())
                .build());
        String text = gwResult == null ? null : gwResult.content();
        if (text == null || text.trim().isEmpty()) {
            return null;
        }
        String full = text.trim();

        Map<String, Object> result = new HashMap<>();
        result.put("report", full);
        result.put("weakPoints", parseWeakPoints(full));
        if (gwResult.usage() != null && gwResult.usage().totalTokens() > 0) {
            result.put("tokenUsage", gwResult.usage().totalTokens());
        }
        return result;
    }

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
}
