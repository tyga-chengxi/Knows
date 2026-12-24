package com.ruoyi.knows.service.impl;

import cn.hutool.core.util.IdUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.utils.SecurityUtils;
import com.ruoyi.common.utils.StringUtils;
import com.ruoyi.knows.common.KnowsAsyncExecutorConfig;
import com.ruoyi.knows.common.OwnerAccess;
import com.ruoyi.knows.domain.KnowsCareer;
import com.ruoyi.knows.domain.KnowsChatRecord;
import com.ruoyi.knows.domain.KnowsInterviewer;
import com.ruoyi.knows.domain.KnowsInterviewSession;
import com.ruoyi.knows.domain.KnowsRole;
import com.ruoyi.knows.domain.vo.KnowsReviewVo;
import com.ruoyi.knows.domain.vo.KnowsSessionVo;
import com.ruoyi.knows.mapper.KnowsCareerMapper;
import com.ruoyi.knows.mapper.KnowsChatRecordMapper;
import com.ruoyi.knows.mapper.KnowsInterviewerMapper;
import com.ruoyi.knows.mapper.KnowsInterviewSessionMapper;
import com.ruoyi.knows.mapper.KnowsRoleMapper;
import com.ruoyi.knows.service.AiService;
import com.ruoyi.knows.service.IKnowsChatService;
import com.ruoyi.knows.service.IKnowsResumeService;
import com.ruoyi.knows.service.IKnowsSessionService;
import com.ruoyi.knows.service.IKnowsUserMemoryService;
import org.redisson.api.RBucket;
import org.redisson.api.RedissonClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.stream.Collectors;

@Service
public class KnowsSessionServiceImpl implements IKnowsSessionService {

    private static final Logger log = LoggerFactory.getLogger(KnowsSessionServiceImpl.class);

    /** 总结异步状态取值（KnowsReviewVo.summarizeStatus 透出前端） */
    private static final String SUM_NONE = "NONE";
    private static final String SUM_RUNNING = "RUNNING";
    private static final String SUM_DONE = "DONE";
    private static final String SUM_FAILED = "FAILED";

    /** Redis 总结状态键前缀：key=knows:sum:{sessionId}，值=上面四态（运行态 TTL 30min，失败态 24h） */
    private static final String SUMMARY_KEY_PREFIX = "knows:sum:";
    /** 运行态防残留上限（JVM 崩溃后 RUNNING 自动过期，复盘页回 NONE 可重试） */
    private static final Duration SUMMARY_RUNNING_TTL = Duration.ofMinutes(30);
    /** 失败态保留时长 */
    private static final Duration SUMMARY_FAILED_TTL = Duration.ofHours(24);

    /** 摘要字段上限 */
    private static final int MEMORY_SNIPPET_MAX_CHARS = 1000;

    private final KnowsInterviewSessionMapper sessionMapper;
    private final KnowsRoleMapper roleMapper;
    private final KnowsChatRecordMapper chatRecordMapper;
    private final KnowsCareerMapper careerMapper;
    private final KnowsInterviewerMapper interviewerMapper;

    /** @Lazy 破循环依赖：AiServiceImpl 依赖 IKnowsSessionService，本类依赖 AiService */
    private final AiService aiService;
    /** 简历摘要来源（@Lazy 破循环：会话→简历→AiService→会话；创建会话时才调用，非构造期依赖） */
    private final IKnowsResumeService resumeService;
    /** 长期记忆来源（快照注入；只读 mapper，无循环依赖） */
    private final IKnowsUserMemoryService memoryService;
    /** 会话历史读取（doSummarize 判空用；无 SecurityUtils 依赖，异步线程安全） */
    private final IKnowsChatService chatService;
    /** 异步总结幂等门 + 状态机存储（Redisson） */
    private final RedissonClient redissonClient;
    /** 总结任务执行线程池（复用 AI SSE 线程池；拒绝时同步兜底） */
    private final Executor summaryExecutor;

    public KnowsSessionServiceImpl(KnowsInterviewSessionMapper sessionMapper,
                                   KnowsRoleMapper roleMapper,
                                   KnowsChatRecordMapper chatRecordMapper,
                                   KnowsCareerMapper careerMapper,
                                   KnowsInterviewerMapper interviewerMapper,
                                   @Lazy AiService aiService,
                                   @Lazy IKnowsResumeService resumeService,
                                   IKnowsUserMemoryService memoryService,
                                   IKnowsChatService chatService,
                                   RedissonClient redissonClient,
                                   @Qualifier(KnowsAsyncExecutorConfig.AI_SSE_EXECUTOR) Executor summaryExecutor) {
        this.sessionMapper = sessionMapper;
        this.roleMapper = roleMapper;
        this.chatRecordMapper = chatRecordMapper;
        this.careerMapper = careerMapper;
        this.interviewerMapper = interviewerMapper;
        this.aiService = aiService;
        this.resumeService = resumeService;
        this.memoryService = memoryService;
        this.chatService = chatService;
        this.redissonClient = redissonClient;
        this.summaryExecutor = summaryExecutor;
    }

    @Override
    public KnowsInterviewSession createSession(Long careerId, Integer difficultyLevel, Long interviewerId, Long resumeId) {
        LoginUser loginUser = SecurityUtils.getLoginUser();
        Long currentUserId = loginUser.getUserId();

        // ① 职业校验：存在 + 启用 + 归属可用（公共全员 / 个人仅本人）
        KnowsCareer career = careerMapper.selectById(careerId);
        if (career == null) {
            throw new ServiceException("职业不存在或已删除");
        }
        if (!"0".equals(career.getStatus())) {
            throw new ServiceException("该职业已停用，请重新选择");
        }
        if (!OwnerAccess.canUse(career.getOwnerType(), career.getOwnerUserId())) {
            throw new ServiceException("无权使用该职业");
        }

        // ② 难度校验：1~5（防非法入参）
        if (difficultyLevel == null || difficultyLevel < 1 || difficultyLevel > 5) {
            throw new ServiceException("面试难度须为 1~5");
        }

        // ③ 面试官校验：存在 + 启用 + 归属当前职业 + 归属可用
        KnowsInterviewer interviewer = interviewerMapper.selectById(interviewerId);
        if (interviewer == null) {
            throw new ServiceException("面试官不存在或已删除");
        }
        if (!"0".equals(interviewer.getStatus())) {
            throw new ServiceException("该面试官已停用，请重新选择");
        }
        if (!interviewer.getCareerId().equals(careerId)) {
            throw new ServiceException("该面试官不属于所选职业");
        }
        if (!OwnerAccess.canUse(interviewer.getOwnerType(), interviewer.getOwnerUserId())) {
            throw new ServiceException("无权使用该面试官");
        }

        // ④ 关联简历（可选）：归属校验 + 摘要快照。buildInterviewDigest 内含「仅本人」与
        //    「尚无成功分析」校验，失败直接抛用户可读错误（不静默降级，避免开一场无简历依据的面试）
        String resumeSummary = null;
        if (resumeId != null) {
            resumeSummary = resumeService.buildInterviewDigest(resumeId);
        }

        // ⑤ 长期记忆快照（选填）：跨会话沉淀的薄弱点/技能画像，创建时取一次随会话走，
        //    避免每轮 Prompt 都查库与回写命中计数（写放大）
        String memorySnippet = null;
        try {
            String snippet = memoryService.buildMemorySnippet(currentUserId, careerId);
            if (StringUtils.isNotBlank(snippet)) {
                memorySnippet = snippet.length() > MEMORY_SNIPPET_MAX_CHARS
                        ? snippet.substring(0, MEMORY_SNIPPET_MAX_CHARS) : snippet;
            }
        } catch (Exception e) {
            // 记忆属增强项，取不到不影响开场
            log.warn("长期记忆快照读取失败，本场面试不注入记忆: {}", e.getMessage());
        }

        // ⑥ 快照落库：session 自带 user/career/difficulty/interviewer/resume/memory 快照，
        //    AI 异步线程仅从 session 读取（不依赖 ThreadLocal 安全上下文）
        KnowsInterviewSession session = new KnowsInterviewSession();
        session.setSessionId(IdUtil.fastSimpleUUID());
        session.setUserId(currentUserId);
        session.setCareerId(careerId);
        session.setCareerName(career.getCareerName());
        session.setDifficultyLevel(difficultyLevel);
        session.setInterviewerId(interviewerId);
        session.setInterviewerName(interviewer.getInterviewerName());
        session.setResumeId(resumeId);
        session.setResumeSummary(resumeSummary);
        session.setMemorySnippet(memorySnippet);
        session.setRoleId(null);                 // 阶段3起弃用 roleId
        session.setInterviewType("0");
        session.setStatus("0");
        session.setTotalRounds(0);
        session.setStartedAt(new Date());
        session.setCreateBy(loginUser.getUsername());
        session.setCreateTime(new Date());
        sessionMapper.insert(session);
        return session;
    }

    @Override
    public KnowsInterviewSession getSession(String sessionId) {
        return sessionMapper.selectById(sessionId);
    }

    @Override
    public void endSession(String sessionId) {
        // 归属 + 进行中校验（快路径，返回用户可读错误）；双 end 并发由下方 CAS 兜底
        validateActive(sessionId);
        LoginUser loginUser = SecurityUtils.getLoginUser();
        endSessionInternal(sessionId, loginUser != null ? loginUser.getUsername() : null);
    }

    @Override
    public boolean endSessionBySystem(String sessionId) {
        // 异步线程专用入口：不做归属校验（入口 Controller 已校验），因此不触碰 SecurityUtils。
        // 场景：对话中识别到「结束面试」意图时，由 aiSseExecutor 线程直接结束会话。
        return endSessionInternal(sessionId, null);
    }

    /**
     * 结束会话（CAS 状态翻转 0→1 + 触发异步总结）
     * 仅更新命中的调用作为「结束者」，同一 session 并发/重复结束只成功一次，天然幂等。
     *
     * @param operator 操作人（请求线程传入用户名；异步线程传 null，避免依赖 ThreadLocal 安全上下文）
     * @return true=本次调用完成了结束动作；false=已被并发请求/归档抢先结束
     */
    private boolean endSessionInternal(String sessionId, String operator) {
        int updated = sessionMapper.update(null, new LambdaUpdateWrapper<KnowsInterviewSession>()
                .eq(KnowsInterviewSession::getSessionId, sessionId)
                .eq(KnowsInterviewSession::getStatus, "0")
                .set(KnowsInterviewSession::getStatus, "1")
                .set(KnowsInterviewSession::getEndedAt, new Date())
                .set(KnowsInterviewSession::getUpdateTime, new Date())
                .set(KnowsInterviewSession::getUpdateBy, operator));
        if (updated == 0) {
            return false; // 已被并发请求/归档抢先结束，不重复触发总结
        }
        // 结束动作立即返回：总结改异步执行（Redis 状态机防重入 + 失败可重试），不再占用请求线程数十秒
        startSummary(sessionId);
        return true;
    }

    @Override
    public void retrySummary(String sessionId) {
        KnowsInterviewSession session = validateOwnership(sessionId);
        if ("0".equals(session.getStatus())) {
            throw new ServiceException("会话尚未结束，暂不能生成总结");
        }
        // 已完成总结（DB 权威）直接返回，幂等
        if (StringUtils.isNotBlank(session.getEvaluation()) || session.getScoreTotal() != null) {
            return;
        }
        startSummary(sessionId);
    }

    /**
     * 启动异步总结（幂等门）：Redis RBucket.setIfAbsent(RUNNING) 保证同一 session 至多一个生成中任务。
     * 已 RUNNING → 静默返回；FAILED → CAS 抢占重试（end 与 retry 共用同一门，无竞态丢启动）；
     * Redis 不可用 / 线程池拒绝 → 回退同步生成，绝不让结束丢总结。
     */
    private void startSummary(String sessionId) {
        RBucket<String> bucket = redissonClient.<String>getBucket(SUMMARY_KEY_PREFIX + sessionId);
        boolean acquired;
        try {
            acquired = bucket.setIfAbsent(SUM_RUNNING);
            if (!acquired) {
                String cur = bucket.get();
                // 已在 RUNNING（他人执行中）→ 静默；FAILED → CAS 抢占为 RUNNING 后继续
                if (!SUM_FAILED.equals(cur) || !bucket.compareAndSet(SUM_FAILED, SUM_RUNNING)) {
                    return;
                }
            }
            // 防 JVM 崩溃残留卡死 RUNNING：运行态设 TTL 自动过期，复盘页回 NONE 后可重试
            bucket.expire(SUMMARY_RUNNING_TTL);
        } catch (Exception e) {
            log.warn("Redis 状态不可用，总结回退同步执行: {}", e.getMessage());
            runSummarySync(sessionId);
            return;
        }
        try {
            summaryExecutor.execute(() -> runSummaryTask(sessionId));
        } catch (RejectedExecutionException e) {
            log.warn("总结任务被线程池拒绝，同步兜底 sessionId={}", sessionId);
            runSummarySync(sessionId);
        }
    }

    /** 异步总结体：执行生成并回写 Redis 终态 */
    private void runSummaryTask(String sessionId) {
        boolean ok = doSummarize(sessionId);
        try {
            RBucket<String> bucket = redissonClient.<String>getBucket(SUMMARY_KEY_PREFIX + sessionId);
            if (ok) {
                bucket.delete();
            } else {
                bucket.set(SUM_FAILED, SUMMARY_FAILED_TTL);
            }
        } catch (Exception e) {
            log.warn("总结状态回写失败（不影响已入库评价/结束）: {}", e.getMessage());
        }
    }

    /** 同步兜底：Redis 不可用或线程池拒绝时直接生成（等价改动前行为，仅记录警告不阻塞） */
    private void runSummarySync(String sessionId) {
        try {
            doSummarize(sessionId);
        } catch (Exception e) {
            log.warn("总结同步兜底执行异常: {}", e.getMessage());
        }
    }

    /**
     * 执行总结生成并落库。true=成功（含「无对话内容无需总结」）；false=有内容但生成失败/为空 → 置 FAILED 供重试。
     * 仅依赖 chatService/aiService（均无 SecurityUtils），可在异步线程安全执行。
     */
    private boolean doSummarize(String sessionId) {
        try {
            if (chatService.getHistory(sessionId).isEmpty()) {
                return true; // 无对话：无需总结也无需重试
            }
            Map<String, Object> summary = aiService.summarizeSession(sessionId);
            if (summary == null || summary.isEmpty()) {
                return false; // 有内容但生成失败/空 → FAILED 可重试
            }
            KnowsInterviewSession upd = new KnowsInterviewSession();
            upd.setSessionId(sessionId);
            Object evaluation = summary.get("evaluation");
            if (evaluation != null) {
                upd.setEvaluation(String.valueOf(evaluation));
            }
            Object scoreTotal = summary.get("scoreTotal");
            if (scoreTotal instanceof BigDecimal) {
                upd.setScoreTotal((BigDecimal) scoreTotal);
            }
            // 直接 updateById 写库（sessionMapper 无 SecurityUtils 依赖），避开会取安全上下文的校验方法
            sessionMapper.updateById(upd);

            // 长期记忆沉淀（来源：复盘总结）：把评价里的薄弱点拆成短要点
            // 启发式拆分——评价一般是一句"薄弱点：A、B、C"，按句读/顿号切短，宁少勿滥
            try {
                KnowsInterviewSession session = sessionMapper.selectById(sessionId);
                if (session != null && evaluation != null) {
                    List<String> points = splitWeakPoints(String.valueOf(evaluation));
                    if (!points.isEmpty()) {
                        memoryService.upsert(session.getUserId(), session.getCareerId(),
                                IKnowsUserMemoryService.TYPE_WEAK, IKnowsUserMemoryService.SRC_REVIEW,
                                sessionId, points);
                    }
                }
            } catch (Exception e) {
                log.warn("复盘薄弱点沉淀为长期记忆失败 sessionId={}: {}", sessionId, e.getMessage());
            }
            return true;
        } catch (Exception e) {
            log.warn("面试总结生成异常 sessionId={}", sessionId, e);
            return false;
        }
    }

    /**
     * 把复盘评价拆成可入库的短要点
     * 规则：先按句读切分；过长的片段再按顿号/逗号二次切分；只保留 4~60 字的片段，最多 5 条。
     * 这是启发式而非语义抽取 —— 宁可漏掉几条，也不要把一句完整评价塞进"一条记忆"里。
     */
    private List<String> splitWeakPoints(String evaluation) {
        List<String> points = new ArrayList<>();
        if (StringUtils.isBlank(evaluation)) {
            return points;
        }
        for (String sentence : evaluation.split("[。；;\\n]")) {
            String s = sentence.trim();
            if (s.length() < 4) {
                continue;
            }
            if (s.length() <= 60) {
                points.add(s);
            } else {
                for (String part : s.split("[、，,]")) {
                    String p = part.trim();
                    if (p.length() >= 4 && p.length() <= 60) {
                        points.add(p);
                    }
                }
            }
            if (points.size() >= 5) {
                break;
            }
        }
        return points.size() > 5 ? points.subList(0, 5) : points;
    }

    /**
     * 复盘页总结状态推断（DB 为权威，Redis 仅解释「已结束但尚无评价」的窄窗口）：
     * evaluation/scoreTotal 非空 → DONE；会话仍在进行 → NONE；已结束且无评价 → 读 Redis 得 RUNNING/FAILED/NONE；
     * Redis 读异常 → 回退按 evaluation 推断，绝不抛错阻塞复盘查看。
     */
    private String resolveSummarizeStatus(KnowsInterviewSession session) {
        if (session == null) {
            return SUM_NONE;
        }
        if (StringUtils.isNotBlank(session.getEvaluation()) || session.getScoreTotal() != null) {
            return SUM_DONE;
        }
        if ("0".equals(session.getStatus())) {
            return SUM_NONE;
        }
        try {
            String v = redissonClient.<String>getBucket(SUMMARY_KEY_PREFIX + session.getSessionId()).get();
            if (SUM_RUNNING.equals(v)) {
                return SUM_RUNNING;
            }
            if (SUM_FAILED.equals(v)) {
                return SUM_FAILED;
            }
            return SUM_NONE;
        } catch (Exception e) {
            log.warn("读取总结状态失败，按 evaluation 推断: {}", e.getMessage());
            return StringUtils.isNotBlank(session.getEvaluation()) ? SUM_DONE : SUM_NONE;
        }
    }

    @Override
    public KnowsInterviewSession validateActive(String sessionId) {
        KnowsInterviewSession session = sessionMapper.selectById(sessionId);
        if (session == null) {
            throw new ServiceException("会话不存在");
        }
        // 归属校验（防越权）
        Long currentUserId = SecurityUtils.getUserId();
        if (!currentUserId.equals(session.getUserId())) {
            throw new ServiceException("无权访问该会话");
        }
        // 状态校验
        if (!"0".equals(session.getStatus())) {
            throw new ServiceException("会话已结束或已归档，不可操作");
        }
        return session;
    }

    @Override
    public KnowsInterviewSession validateOwnership(String sessionId) {
        // 归属校验（防越权读取聊天记录；不校验状态，已结束/已归档会话仍可查看历史）
        KnowsInterviewSession session = sessionMapper.selectById(sessionId);
        if (session == null) {
            throw new ServiceException("会话不存在");
        }
        LoginUser loginUser = SecurityUtils.getLoginUser();
        if (loginUser != null && !loginUser.getUser().isAdmin()
                && !loginUser.getUserId().equals(session.getUserId())) {
            throw new ServiceException("无权访问该会话");
        }
        return session;
    }

    @Override
    public IPage<KnowsSessionVo> pageSessions(int pageNum, int pageSize, String status) {
        // 行级数据过滤由 DataScopeInterceptor 自动完成（非管理员追加 user_id/dept_id 条件）
        Page<KnowsInterviewSession> page = new Page<>(pageNum, pageSize);
        LambdaQueryWrapper<KnowsInterviewSession> wrapper = new LambdaQueryWrapper<KnowsInterviewSession>()
                .eq(StringUtils.isNotBlank(status), KnowsInterviewSession::getStatus, status)
                .orderByDesc(KnowsInterviewSession::getStartedAt);
        IPage<KnowsInterviewSession> sessionPage = sessionMapper.selectPage(page, wrapper);

        // 批量加载面试官名称，避免 N+1
        List<Long> roleIds = sessionPage.getRecords().stream()
                .map(KnowsInterviewSession::getRoleId)
                .distinct()
                .collect(Collectors.toList());
        Map<Long, String> roleNameMap = roleIds.isEmpty() ? Map.of()
                : roleMapper.selectBatchIds(roleIds).stream()
                        .collect(Collectors.toMap(KnowsRole::getRoleId, KnowsRole::getRoleName));

        return sessionPage.convert(session -> {
            KnowsSessionVo vo = new KnowsSessionVo();
            BeanUtils.copyProperties(session, vo);
            String roleName = roleNameMap.get(session.getRoleId());
            vo.setRoleName(roleName != null ? roleName : session.getInterviewerName());
            return vo;
        });
    }

    @Override
    public KnowsReviewVo getReviewDetail(String sessionId) {
        // 行级过滤：非管理员查他人会话时 selectById 返回 null（DataScopeInterceptor 已拼 user_id 条件）
        KnowsInterviewSession session = sessionMapper.selectById(sessionId);
        if (session == null) {
            throw new ServiceException("会话不存在或无权访问");
        }
        // 纵深防御：非管理员显式校验归属（防止拦截器解析异常时越权）
        LoginUser loginUser = SecurityUtils.getLoginUser();
        if (loginUser != null && !loginUser.getUser().isAdmin()
                && !loginUser.getUserId().equals(session.getUserId())) {
            throw new ServiceException("无权访问该会话");
        }

        KnowsRole role = roleMapper.selectById(session.getRoleId());
        List<KnowsChatRecord> messages = chatRecordMapper.selectList(new LambdaQueryWrapper<KnowsChatRecord>()
                .eq(KnowsChatRecord::getSessionId, sessionId)
                .orderByAsc(KnowsChatRecord::getRoundNum)
                .orderByAsc(KnowsChatRecord::getRecordId));

        KnowsReviewVo vo = new KnowsReviewVo();
        BeanUtils.copyProperties(session, vo);
        // roleId 阶段3起为 null：优先旧数据 roleName，否则回退会话快照 interviewerName
        vo.setRoleName(role != null ? role.getRoleName() : session.getInterviewerName());
        vo.setMessages(messages);
        // 异步总结状态（DB + Redis 联合推断），复盘页据此渲染「生成中 / 失败重试」
        vo.setSummarizeStatus(resolveSummarizeStatus(session));
        return vo;
    }
}
