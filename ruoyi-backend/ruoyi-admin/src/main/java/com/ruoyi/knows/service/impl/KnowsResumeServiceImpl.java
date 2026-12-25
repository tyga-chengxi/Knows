package com.ruoyi.knows.service.impl;

import cn.hutool.core.util.IdUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.utils.SecurityUtils;
import com.ruoyi.common.utils.StringUtils;
import com.ruoyi.knows.common.KnowsAsyncExecutorConfig;
import com.ruoyi.knows.common.OwnerAccess;
import com.ruoyi.knows.common.QuotaRateLimiter;
import com.ruoyi.knows.common.QuotaReservation;
import com.ruoyi.knows.domain.KnowsCareer;
import com.ruoyi.knows.domain.KnowsResume;
import com.ruoyi.knows.domain.KnowsResumeAnalysis;
import com.ruoyi.knows.domain.vo.KnowsResumeVo;
import com.ruoyi.knows.mapper.KnowsCareerMapper;
import com.ruoyi.knows.mapper.KnowsResumeAnalysisMapper;
import com.ruoyi.knows.mapper.KnowsResumeMapper;
import com.ruoyi.knows.service.AiService;
import com.ruoyi.knows.service.IKnowsResumeService;
import com.ruoyi.knows.service.IKnowsUserMemoryService;
import com.ruoyi.knows.utils.DocumentParser;
import com.ruoyi.knows.utils.ResumeReportParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.File;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

/**
 * 简历智能分析服务实现（关键约束：异步任务只带 analysisId 并重新查库、禁止安全上下文；
 * 解析/落盘在事务外且落库失败补删文件；所有读写按 user_id 归属过滤，不在行级拦截表集合内）。
 * @author ruoyi
 */
@Service
public class KnowsResumeServiceImpl extends ServiceImpl<KnowsResumeMapper, KnowsResume> implements IKnowsResumeService {

    private static final Logger log = LoggerFactory.getLogger(KnowsResumeServiceImpl.class);

    /** 允许的简历文件后缀 */
    private static final Set<String> ALLOWED_EXT = Set.of("pdf", "docx", "txt", "md");

    /** 失败原因入库上限（knows_resume_analysis.error_msg varchar(500)） */
    private static final int ERROR_MAX_LEN = 500;

    /** 面试用摘要上限（与 AiServiceImpl.RESUME_SUMMARY_MAX_CHARS 对齐） */
    private static final int DIGEST_MAX_LEN = 1200;

    /** 简历展示名上限（knows_resume.resume_name varchar(100)） */
    private static final int RESUME_NAME_MAX_LEN = 100;

    private final KnowsResumeAnalysisMapper analysisMapper;
    private final KnowsCareerMapper careerMapper;
    private final AiService aiService;
    private final QuotaRateLimiter quotaRateLimiter;
    private final Executor analysisExecutor;
    private final TransactionTemplate transactionTemplate;
    /** 长期记忆沉淀（技能画像；只读 mapper，无循环依赖） */
    private final IKnowsUserMemoryService memoryService;

    /** 简历原文件存储根目录（默认用户目录下私有目录，**不可**配置到 ruoyi.profile 公共静态目录） */
    @Value("${knows.resume.storePath:${user.home}/knows-resume}")
    private String storePath;

    /** 记录生成模型名（与 AI 配置保持一致；取不到留空） */
    @Value("${spring.ai.dashscope.chat.options.model:}")
    private String modelName;

    public KnowsResumeServiceImpl(KnowsResumeAnalysisMapper analysisMapper,
                                  KnowsCareerMapper careerMapper,
                                  AiService aiService,
                                  QuotaRateLimiter quotaRateLimiter,
                                  @Qualifier(KnowsAsyncExecutorConfig.AI_SSE_EXECUTOR) Executor analysisExecutor,
                                  PlatformTransactionManager transactionManager,
                                  IKnowsUserMemoryService memoryService) {
        this.analysisMapper = analysisMapper;
        this.careerMapper = careerMapper;
        this.aiService = aiService;
        this.quotaRateLimiter = quotaRateLimiter;
        this.analysisExecutor = analysisExecutor;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.memoryService = memoryService;
    }

    // ------------------------------------------------------------------
    // 上传与分析
    // ------------------------------------------------------------------

    @Override
    public UploadResult upload(MultipartFile file, String resumeName, Long targetCareerId, String targetJd) {
        if (file == null || file.isEmpty()) {
            throw new ServiceException("请选择要上传的简历文件");
        }
        String originalName = file.getOriginalFilename();
        String ext = extensionOf(originalName);
        if (!ALLOWED_EXT.contains(ext)) {
            throw new ServiceException("简历仅支持 pdf/docx/txt/md 格式");
        }

        Long userId = SecurityUtils.getUserId();
        // ① 配额预占（apiType=2 简历分析；本地失败或线程池拒绝归还，已发起模型调用保留）
        QuotaReservation reservation = quotaRateLimiter.reserve(
                OwnerAccess.currentRoleId(), userId, QuotaRateLimiter.API_TYPE_RESUME);
        try {
            // ② 解析全文（慢 IO，事务外）；格式/扫描件问题直接抛用户可读错误，不落任何半成品
            final String rawText;
            try {
                rawText = DocumentParser.parse(file);
            } catch (IllegalArgumentException e) {
                throw new ServiceException(e.getMessage());
            } catch (Exception e) {
                throw new ServiceException("简历解析失败: " + e.getMessage());
            }
            if (rawText == null || rawText.isBlank()) {
                throw new ServiceException("简历内容为空，请确认文件内容后重试");
            }
            // ③ 原文件落私有目录（先落盘；落库失败补删并归还预占）
            final String filePath = storeFile(file, ext);
            // ④ 同一事务落库：简历 + 首次分析任务
            final Long[] ids = new Long[2];
            try {
                transactionTemplate.executeWithoutResult(status -> {
                    KnowsResume resume = new KnowsResume();
                    resume.setUserId(userId);
                    resume.setResumeName(displayName(resumeName, originalName));
                    resume.setFileName(originalName == null ? "" : originalName);
                    resume.setFilePath(filePath);
                    resume.setFileType(ext);
                    resume.setFileSize(file.getSize());
                    resume.setRawText(rawText);
                    resume.setTextLength(rawText.length());
                    baseMapper.insert(resume);
                    ids[0] = resume.getResumeId();

                    KnowsResumeAnalysis analysis = new KnowsResumeAnalysis();
                    analysis.setResumeId(resume.getResumeId());
                    analysis.setUserId(userId);
                    analysis.setTargetCareerId(targetCareerId);
                    analysis.setTargetJd(StringUtils.isBlank(targetJd) ? null : targetJd.trim());
                    analysis.setStatus(ST_RUNNING);
                    analysis.setModelName(modelName);
                    analysisMapper.insert(analysis);
                    ids[1] = analysis.getAnalysisId();
                });
            } catch (RuntimeException e) {
                deleteQuietly(new File(storeRoot(), filePath));
                throw e;
            }
            // ⑤ 提交异步分析（拒绝则置失败并归还预占，由前端「重新分析」重试）
            submitAnalysis(ids[1], reservation);
            return new UploadResult(ids[0], ids[1]);
        } catch (RuntimeException e) {
            reservation.release();
            throw e;
        }
    }

    @Override
    public Long reanalyze(Long resumeId, Long targetCareerId, String targetJd) {
        KnowsResume resume = requireOwnedResume(resumeId);
        Long userId = SecurityUtils.getUserId();
        QuotaReservation reservation = quotaRateLimiter.reserve(OwnerAccess.currentRoleId(), userId, QuotaRateLimiter.API_TYPE_RESUME);
        KnowsResumeAnalysis analysis = new KnowsResumeAnalysis();
        analysis.setResumeId(resume.getResumeId());
        analysis.setUserId(userId);
        analysis.setTargetCareerId(targetCareerId);
        analysis.setTargetJd(StringUtils.isBlank(targetJd) ? null : targetJd.trim());
        analysis.setStatus(ST_RUNNING);
        analysis.setModelName(modelName);
        try {
            analysisMapper.insert(analysis);
        } catch (RuntimeException e) {
            reservation.release();
            throw e;
        }
        submitAnalysis(analysis.getAnalysisId(), reservation);
        return analysis.getAnalysisId();
    }

    @Override
    public void retryAnalysis(Long analysisId) {
        KnowsResumeAnalysis analysis = requireOwnedAnalysis(analysisId);
        if (!ST_FAILED.equals(analysis.getStatus())) {
            throw new ServiceException("仅失败的分析可重试");
        }
        QuotaReservation reservation = quotaRateLimiter.reserve(OwnerAccess.currentRoleId(), SecurityUtils.getUserId(), QuotaRateLimiter.API_TYPE_RESUME);
        // CAS 2→0：并发重复点击只有一次生效，避免重复调用大模型
        int updated = analysisMapper.update(null, new LambdaUpdateWrapper<KnowsResumeAnalysis>()
                .eq(KnowsResumeAnalysis::getAnalysisId, analysisId)
                .eq(KnowsResumeAnalysis::getStatus, ST_FAILED)
                .set(KnowsResumeAnalysis::getStatus, ST_RUNNING)
                .set(KnowsResumeAnalysis::getErrorMsg, null)
                .set(KnowsResumeAnalysis::getUpdateTime, new Date()));
        if (updated == 0) {
            reservation.release();
            throw new ServiceException("该分析正在重新生成，请稍候");
        }
        submitAnalysis(analysisId, reservation);
    }

    /** 提交异步分析任务；线程池拒绝时置失败态（可重试）并归还配额预占，不阻塞请求线程 */
    private void submitAnalysis(Long analysisId, QuotaReservation reservation) {
        try {
            analysisExecutor.execute(() -> runAnalysisTask(analysisId));
        } catch (RejectedExecutionException e) {
            log.warn("简历分析任务被线程池拒绝 analysisId={}", analysisId);
            markFailed(analysisId, "分析服务繁忙，请稍后点击重新分析");
            reservation.release();
        }
    }

    /**
     * 异步分析任务体：重新查库（不依赖安全上下文）→ 调模型 → 回写结果
     * 成功写 status=1 + 报告/评分/标签；异常写 status=2 + 原因（报告原文不落半成品）
     */
    private void runAnalysisTask(Long analysisId) {
        try {
            KnowsResumeAnalysis analysis = analysisMapper.selectById(analysisId);
            if (analysis == null) {
                return; // 简历已删除
            }
            KnowsResume resume = baseMapper.selectById(analysis.getResumeId());
            if (resume == null) {
                markFailed(analysisId, "简历不存在或已删除");
                return;
            }
            String careerName = null;
            if (analysis.getTargetCareerId() != null) {
                KnowsCareer career = careerMapper.selectById(analysis.getTargetCareerId());
                if (career != null) {
                    careerName = career.getCareerName();
                }
            }

            Map<String, Object> result = aiService.analyzeResume(resume.getRawText(), careerName, analysis.getTargetJd());
            if (result == null) {
                markFailed(analysisId, "AI 未返回有效内容，请重新分析");
                return;
            }

            Object score = result.get("score");
            Object tokenUsage = result.get("tokenUsage");
            analysisMapper.update(null, new LambdaUpdateWrapper<KnowsResumeAnalysis>()
                    .eq(KnowsResumeAnalysis::getAnalysisId, analysisId)
                    .set(KnowsResumeAnalysis::getStatus, ST_DONE)
                    .set(KnowsResumeAnalysis::getReport, result.get("report"))
                    .set(KnowsResumeAnalysis::getScore, score instanceof BigDecimal ? score : null)
                    .set(KnowsResumeAnalysis::getSkillTags, result.get("skillTags"))
                    .set(KnowsResumeAnalysis::getTokenUsage, tokenUsage instanceof Integer ? tokenUsage : null)
                    .set(KnowsResumeAnalysis::getModelName, modelName)
                    .set(KnowsResumeAnalysis::getErrorMsg, null)
                    .set(KnowsResumeAnalysis::getUpdateTime, new Date()));
            log.info("简历分析完成 analysisId={} score={} reportLen={}", analysisId, score,
                    result.get("report") == null ? 0 : String.valueOf(result.get("report")).length());

            // 技能标签沉淀为长期记忆（来源：简历分析）——让后续模拟面试带上技能画像
            try {
                Object tags = result.get("skillTags");
                if (tags != null && StringUtils.isNotBlank(String.valueOf(tags))) {
                    List<String> items = new ArrayList<>();
                    for (String tag : String.valueOf(tags).split(",")) {
                        String t = tag.trim();
                        if (!t.isEmpty() && t.length() <= 60) {
                            items.add(t);
                        }
                    }
                    if (!items.isEmpty()) {
                        memoryService.upsert(resume.getUserId(), analysis.getTargetCareerId(),
                                IKnowsUserMemoryService.TYPE_SKILL, IKnowsUserMemoryService.SRC_RESUME,
                                String.valueOf(analysisId), items);
                    }
                }
            } catch (Exception e) {
                log.warn("简历技能标签沉淀为长期记忆失败 analysisId={}: {}", analysisId, e.getMessage());
            }
        } catch (Exception e) {
            log.warn("简历分析失败 analysisId={}", analysisId, e);
            markFailed(analysisId, "分析失败: " + e.getMessage());
        }
    }

    /** 置失败态（原因截断，异常吞掉不影响主流程） */
    private void markFailed(Long analysisId, String reason) {
        try {
            String msg = reason == null ? "分析失败" : reason;
            if (msg.length() > ERROR_MAX_LEN) {
                msg = msg.substring(0, ERROR_MAX_LEN);
            }
            analysisMapper.update(null, new LambdaUpdateWrapper<KnowsResumeAnalysis>()
                    .eq(KnowsResumeAnalysis::getAnalysisId, analysisId)
                    .set(KnowsResumeAnalysis::getStatus, ST_FAILED)
                    .set(KnowsResumeAnalysis::getErrorMsg, msg)
                    .set(KnowsResumeAnalysis::getUpdateTime, new Date()));
        } catch (Exception e) {
            log.warn("简历分析失败态回写异常 analysisId={}: {}", analysisId, e.getMessage());
        }
    }

    // ------------------------------------------------------------------
    // 查询
    // ------------------------------------------------------------------

    @Override
    public IPage<KnowsResumeVo> pageResumes(int pageNum, int pageSize, String resumeName, String analysisStatus) {
        Long userId = SecurityUtils.getUserId();
        Page<KnowsResume> page = new Page<>(pageNum, pageSize);
        LambdaQueryWrapper<KnowsResume> wrapper = new LambdaQueryWrapper<KnowsResume>()
                .eq(KnowsResume::getUserId, userId)
                .like(StringUtils.isNotBlank(resumeName), KnowsResume::getResumeName, resumeName)
                .orderByDesc(KnowsResume::getResumeId);

        if (StringUtils.isNotBlank(analysisStatus)) {
            // 按「最新一次分析状态」精确过滤：先取本人全部简历的最新分析，再据此限定简历ID（保证 total 准确）
            Map<Long, KnowsResumeAnalysis> latestAll = latestAnalysisByResume(
                    new LambdaQueryWrapper<KnowsResumeAnalysis>().eq(KnowsResumeAnalysis::getUserId, userId));
            List<Long> hitIds = new ArrayList<>();
            for (Map.Entry<Long, KnowsResumeAnalysis> e : latestAll.entrySet()) {
                if (analysisStatus.equals(e.getValue().getStatus())) {
                    hitIds.add(e.getKey());
                }
            }
            if (hitIds.isEmpty()) {
                IPage<KnowsResumeVo> empty = new Page<>(pageNum, pageSize, 0);
                empty.setRecords(new ArrayList<>());
                return empty;
            }
            wrapper.in(KnowsResume::getResumeId, hitIds);
        }

        // 列表不查解析全文（大字段）
        wrapper.select(KnowsResume.class, i -> !"rawText".equals(i.getProperty()));
        IPage<KnowsResume> resumePage = baseMapper.selectPage(page, wrapper);

        IPage<KnowsResumeVo> voPage = new Page<>(resumePage.getCurrent(), resumePage.getSize(), resumePage.getTotal());
        voPage.setRecords(toVoList(resumePage.getRecords(), false));
        return voPage;
    }

    @Override
    public KnowsResumeVo getResumeDetail(Long resumeId) {
        KnowsResume resume = requireOwnedResume(resumeId);
        List<KnowsResumeVo> vos = toVoList(List.of(resume), true);
        return vos.isEmpty() ? null : vos.get(0);
    }

    @Override
    public KnowsResumeAnalysis getAnalysis(Long analysisId) {
        return requireOwnedAnalysis(analysisId);
    }

    // ------------------------------------------------------------------
    // 变更与删除
    // ------------------------------------------------------------------

    @Override
    public int updateResume(KnowsResume resume) {
        if (resume == null || resume.getResumeId() == null) {
            throw new ServiceException("简历ID不能为空");
        }
        KnowsResume existing = requireOwnedResume(resume.getResumeId());
        String name = resume.getResumeName();
        if (StringUtils.isBlank(name)) {
            throw new ServiceException("简历名称不能为空");
        }
        KnowsResume upd = new KnowsResume();
        upd.setResumeId(existing.getResumeId());
        upd.setResumeName(name.trim().length() > RESUME_NAME_MAX_LEN
                ? name.trim().substring(0, RESUME_NAME_MAX_LEN) : name.trim());
        return baseMapper.updateById(upd);
    }

    @Override
    public int deleteResumeById(Long resumeId) {
        KnowsResume resume = requireOwnedResume(resumeId);
        // 逻辑删简历 + 其全部分析（同一事务）
        transactionTemplate.executeWithoutResult(status -> {
            baseMapper.deleteById(resumeId);
            analysisMapper.delete(new LambdaQueryWrapper<KnowsResumeAnalysis>()
                    .eq(KnowsResumeAnalysis::getResumeId, resumeId));
        });
        // 简历含个人信息：逻辑删后 best-effort 物理删除原文件（失败仅记日志，不阻断删除）
        if (StringUtils.isNotBlank(resume.getFilePath())) {
            deleteQuietly(new File(storeRoot(), resume.getFilePath()));
        }
        return 1;
    }

    @Override
    public ResumeFile download(Long resumeId) {
        KnowsResume resume = requireOwnedResume(resumeId);
        if (StringUtils.isBlank(resume.getFilePath())) {
            throw new ServiceException("该简历没有可下载的原文件");
        }
        File file = new File(storeRoot(), resume.getFilePath());
        if (!file.exists() || !file.isFile()) {
            throw new ServiceException("简历原文件不存在，可能已被清理");
        }
        String ext = StringUtils.isNotBlank(resume.getFileType()) ? resume.getFileType() : "pdf";
        return new ResumeFile(file, resume.getResumeName() + "." + ext);
    }

    @Override
    public String buildInterviewDigest(Long resumeId) {
        KnowsResume resume = requireOwnedResume(resumeId);
        // 取该简历最新一条「已生成」分析
        Map<Long, KnowsResumeAnalysis> doneMap = latestAnalysisByResume(new LambdaQueryWrapper<KnowsResumeAnalysis>()
                .eq(KnowsResumeAnalysis::getResumeId, resume.getResumeId())
                .eq(KnowsResumeAnalysis::getStatus, ST_DONE));
        KnowsResumeAnalysis latest = doneMap.get(resume.getResumeId());
        if (latest == null) {
            throw new ServiceException("该简历尚未完成分析，请先完成简历分析再关联面试");
        }

        StringBuilder sb = new StringBuilder();
        String summary = ResumeReportParser.extractSection(latest.getReport(), "综合评价");
        if (StringUtils.isNotBlank(summary)) {
            sb.append("综合评价：").append(summary).append("\n");
        }
        if (StringUtils.isNotBlank(latest.getSkillTags())) {
            sb.append("技能标签：").append(latest.getSkillTags()).append("\n");
        }
        String questions = ResumeReportParser.extractSection(latest.getReport(), "面试问题预测");
        if (StringUtils.isNotBlank(questions)) {
            sb.append("面试问题预测：\n").append(questions).append("\n");
        }
        String digest = sb.toString().trim();
        if (digest.isEmpty()) {
            throw new ServiceException("该简历分析结果为空，请重新分析后再关联面试");
        }
        return digest.length() > DIGEST_MAX_LEN ? digest.substring(0, DIGEST_MAX_LEN) : digest;
    }

    // ------------------------------------------------------------------
    // 内部工具
    // ------------------------------------------------------------------

    /** 归属校验（仅本人；简历为个人信息，不开放管理员越权） */
    private KnowsResume requireOwnedResume(Long resumeId) {
        if (resumeId == null) {
            throw new ServiceException("简历ID不能为空");
        }
        KnowsResume resume = baseMapper.selectById(resumeId);
        if (resume == null) {
            throw new ServiceException("简历不存在或已删除");
        }
        if (!SecurityUtils.getUserId().equals(resume.getUserId())) {
            throw new ServiceException("无权访问该简历");
        }
        return resume;
    }

    /** 分析归属校验（经简历归属间接校验） */
    private KnowsResumeAnalysis requireOwnedAnalysis(Long analysisId) {
        if (analysisId == null) {
            throw new ServiceException("分析ID不能为空");
        }
        KnowsResumeAnalysis analysis = analysisMapper.selectById(analysisId);
        if (analysis == null) {
            throw new ServiceException("分析记录不存在");
        }
        requireOwnedResume(analysis.getResumeId());
        return analysis;
    }

    /** 每份简历的最新一次分析（wrapper 决定范围；按 analysis_id 倒序取首条） */
    private Map<Long, KnowsResumeAnalysis> latestAnalysisByResume(LambdaQueryWrapper<KnowsResumeAnalysis> wrapper) {
        List<KnowsResumeAnalysis> list = analysisMapper.selectList(
                wrapper.orderByDesc(KnowsResumeAnalysis::getAnalysisId));
        Map<Long, KnowsResumeAnalysis> map = new HashMap<>();
        for (KnowsResumeAnalysis a : list) {
            map.putIfAbsent(a.getResumeId(), a);
        }
        return map;
    }

    /** 实体 → VO 批量转换（批量回填最新分析与目标方向名称，避免 N+1） */
    private List<KnowsResumeVo> toVoList(List<KnowsResume> resumes, boolean detail) {
        List<KnowsResumeVo> vos = new ArrayList<>();
        if (resumes == null || resumes.isEmpty()) {
            return vos;
        }
        List<Long> resumeIds = new ArrayList<>();
        for (KnowsResume r : resumes) {
            resumeIds.add(r.getResumeId());
        }
        Map<Long, KnowsResumeAnalysis> latest = latestAnalysisByResume(
                new LambdaQueryWrapper<KnowsResumeAnalysis>().in(KnowsResumeAnalysis::getResumeId, resumeIds));
        Map<Long, String> careerNames = careerNameMap(latest.values());

        for (KnowsResume resume : resumes) {
            KnowsResumeVo vo = new KnowsResumeVo();
            BeanUtils.copyProperties(resume, vo);
            if (!detail) {
                vo.setRawText(null);
            }
            KnowsResumeAnalysis a = latest.get(resume.getResumeId());
            if (a != null) {
                vo.setAnalysisId(a.getAnalysisId());
                vo.setAnalysisStatus(a.getStatus());
                vo.setScore(a.getScore());
                vo.setSkillTags(a.getSkillTags());
                vo.setAnalysisError(a.getErrorMsg());
                vo.setTargetCareerId(a.getTargetCareerId());
                vo.setTargetCareerName(careerNames.get(a.getTargetCareerId()));
                if (detail) {
                    vo.setReport(a.getReport());
                }
            }
            vos.add(vo);
        }
        return vos;
    }

    /** 批量查询职业名称（id → name） */
    private Map<Long, String> careerNameMap(Collection<KnowsResumeAnalysis> analyses) {
        Set<Long> careerIds = new HashSet<>();
        for (KnowsResumeAnalysis a : analyses) {
            if (a.getTargetCareerId() != null) {
                careerIds.add(a.getTargetCareerId());
            }
        }
        Map<Long, String> names = new HashMap<>();
        if (careerIds.isEmpty()) {
            return names;
        }
        for (KnowsCareer career : careerMapper.selectBatchIds(careerIds)) {
            if (career != null && career.getCareerId() != null) {
                names.put(career.getCareerId(), career.getCareerName());
            }
        }
        return names;
    }

    /** 简历展示名：入参优先，其次原文件名（去后缀），截断至100字 */
    private String displayName(String resumeName, String originalName) {
        String name = StringUtils.isNotBlank(resumeName) ? resumeName.trim() : null;
        if (name == null && StringUtils.isNotBlank(originalName)) {
            int dot = originalName.lastIndexOf('.');
            name = dot > 0 ? originalName.substring(0, dot) : originalName;
        }
        if (name == null) {
            name = "未命名简历";
        }
        return name.length() > RESUME_NAME_MAX_LEN ? name.substring(0, RESUME_NAME_MAX_LEN) : name;
    }

    /** 原文件落私有目录，返回相对路径（yyyy/MM/dd/uuid.ext） */
    private String storeFile(MultipartFile file, String ext) {
        String relative = LocalDate.now().format(DateTimeFormatter.ofPattern("yyyy/MM/dd"))
                + "/" + IdUtil.fastSimpleUUID() + "." + ext;
        File target = new File(storeRoot(), relative).getAbsoluteFile();
        File parent = target.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new ServiceException("简历存储目录创建失败: " + parent.getAbsolutePath());
        }
        try {
            file.transferTo(target);
        } catch (Exception e) {
            throw new ServiceException("简历文件保存失败: " + e.getMessage());
        }
        return relative;
    }

    private File storeRoot() {
        return new File(storePath);
    }

    /** 删除文件（失败仅记日志，不抛异常） */
    private void deleteQuietly(File file) {
        if (file != null && file.exists() && !file.delete()) {
            log.warn("简历文件删除失败，需人工清理: {}", file.getAbsolutePath());
        }
    }

    private String extensionOf(String fileName) {
        if (fileName == null || !fileName.contains(".")) {
            throw new ServiceException("文件名缺少后缀，无法识别格式");
        }
        return fileName.substring(fileName.lastIndexOf('.') + 1).toLowerCase();
    }
}
