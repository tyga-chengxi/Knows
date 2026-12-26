package com.ruoyi.knows.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.utils.SecurityUtils;
import com.ruoyi.common.utils.StringUtils;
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
import com.ruoyi.knows.service.IKnowsResumeService;
import com.ruoyi.knows.storage.FileSignatureValidator;
import com.ruoyi.knows.storage.ResumeDownload;
import com.ruoyi.knows.storage.ResumeFileStorage;
import com.ruoyi.knows.storage.StorageException;
import com.ruoyi.knows.storage.StoredObject;
import com.ruoyi.knows.task.ResumeAnalysisTaskPublisher;
import com.ruoyi.knows.utils.DocumentParser;
import com.ruoyi.knows.utils.ResumeReportParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 简历智能分析服务实现：原文件经对象存储落盘；分析任务与简历同事务入队，
 * 由 {@link com.ruoyi.knows.task.handler.ResumeAnalysisTaskHandler} 异步重查库执行（不依赖安全上下文）；
 * 所有读写按 user_id 归属过滤，不在行级拦截表集合内。
 */
@Service
public class KnowsResumeServiceImpl extends ServiceImpl<KnowsResumeMapper, KnowsResume> implements IKnowsResumeService {

    private static final Logger log = LoggerFactory.getLogger(KnowsResumeServiceImpl.class);

    private static final Set<String> ALLOWED_EXT = Set.of("pdf", "docx", "txt", "md");
    private static final int DIGEST_MAX_LEN = 1200;
    private static final int RESUME_NAME_MAX_LEN = 100;

    private final KnowsResumeAnalysisMapper analysisMapper;
    private final KnowsCareerMapper careerMapper;
    private final QuotaRateLimiter quotaRateLimiter;
    private final TransactionTemplate transactionTemplate;
    private final ResumeFileStorage resumeFileStorage;
    private final ResumeAnalysisTaskPublisher taskPublisher;

    /** 记录生成模型名（与 AI 配置保持一致；取不到留空） */
    @Value("${spring.ai.dashscope.chat.options.model:}")
    private String modelName;

    public KnowsResumeServiceImpl(KnowsResumeAnalysisMapper analysisMapper,
                                  KnowsCareerMapper careerMapper,
                                  QuotaRateLimiter quotaRateLimiter,
                                  PlatformTransactionManager transactionManager,
                                  ResumeFileStorage resumeFileStorage,
                                  ResumeAnalysisTaskPublisher taskPublisher) {
        this.analysisMapper = analysisMapper;
        this.careerMapper = careerMapper;
        this.quotaRateLimiter = quotaRateLimiter;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.resumeFileStorage = resumeFileStorage;
        this.taskPublisher = taskPublisher;
    }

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
        QuotaReservation reservation = quotaRateLimiter.reserve(
                OwnerAccess.currentRoleId(), userId, QuotaRateLimiter.API_TYPE_RESUME);
        try {
            final byte[] content;
            final String rawText;
            try {
                content = file.getBytes();
                FileSignatureValidator.validateResume(content, ext);
                rawText = DocumentParser.parse(file);
            } catch (IllegalArgumentException e) {
                throw new ServiceException(e.getMessage());
            } catch (Exception e) {
                throw new ServiceException("简历解析失败: " + e.getMessage());
            }
            if (rawText == null || rawText.isBlank()) {
                throw new ServiceException("简历内容为空，请确认文件内容后重试");
            }
            final StoredObject stored = resumeFileStorage.store(userId, content, ext, file.getContentType());
            final Long[] ids = new Long[2];
            try {
                transactionTemplate.executeWithoutResult(status -> {
                    KnowsResume resume = new KnowsResume();
                    resume.setUserId(userId);
                    resume.setResumeName(displayName(resumeName, originalName));
                    resume.setFileName(originalName == null ? "" : originalName);
                    resume.setFilePath(stored.key());
                    resume.setStorageProvider(stored.provider());
                    resume.setFileType(ext);
                    resume.setFileSize((long) content.length);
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
                    taskPublisher.publish(analysis.getAnalysisId(), userId);
                });
            } catch (RuntimeException e) {
                resumeFileStorage.delete(stored.provider(), stored.key());
                throw e;
            }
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
        QuotaReservation reservation = quotaRateLimiter.reserve(
                OwnerAccess.currentRoleId(), userId, QuotaRateLimiter.API_TYPE_RESUME);
        try {
            KnowsResumeAnalysis analysis = new KnowsResumeAnalysis();
            analysis.setResumeId(resume.getResumeId());
            analysis.setUserId(userId);
            analysis.setTargetCareerId(targetCareerId);
            analysis.setTargetJd(StringUtils.isBlank(targetJd) ? null : targetJd.trim());
            analysis.setStatus(ST_RUNNING);
            analysis.setModelName(modelName);
            transactionTemplate.executeWithoutResult(status -> {
                analysisMapper.insert(analysis);
                taskPublisher.publish(analysis.getAnalysisId(), userId);
            });
            return analysis.getAnalysisId();
        } catch (RuntimeException e) {
            reservation.release();
            throw e;
        }
    }

    @Override
    public void retryAnalysis(Long analysisId) {
        KnowsResumeAnalysis analysis = requireOwnedAnalysis(analysisId);
        if (!ST_FAILED.equals(analysis.getStatus())) {
            throw new ServiceException("仅失败的分析可重试");
        }
        QuotaReservation reservation = quotaRateLimiter.reserve(
                OwnerAccess.currentRoleId(), SecurityUtils.getUserId(), QuotaRateLimiter.API_TYPE_RESUME);
        try {
            transactionTemplate.executeWithoutResult(status -> {
                // CAS 2→0：并发重复点击只有一次生效，避免重复调用大模型
                int updated = analysisMapper.update(null, new LambdaUpdateWrapper<KnowsResumeAnalysis>()
                        .eq(KnowsResumeAnalysis::getAnalysisId, analysisId)
                        .eq(KnowsResumeAnalysis::getStatus, ST_FAILED)
                        .set(KnowsResumeAnalysis::getStatus, ST_RUNNING)
                        .set(KnowsResumeAnalysis::getErrorMsg, null)
                        .set(KnowsResumeAnalysis::getUpdateTime, new Date()));
                if (updated == 0) {
                    throw new ServiceException("该分析正在重新生成，请稍候");
                }
                taskPublisher.publishRetry(analysisId, analysis.getUserId());
            });
        } catch (RuntimeException e) {
            reservation.release();
            throw e;
        }
    }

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
        // 简历含个人信息：逻辑删后 best-effort 删除原文件（对象存储/历史本地；失败仅记日志，不阻断删除）
        if (StringUtils.isNotBlank(resume.getFilePath())) {
            resumeFileStorage.delete(resume.getStorageProvider(), resume.getFilePath());
        }
        return 1;
    }

    @Override
    public ResumeDownload download(Long resumeId) {
        KnowsResume resume = requireOwnedResume(resumeId);
        if (StringUtils.isBlank(resume.getFilePath())) {
            throw new ServiceException("该简历没有可下载的原文件");
        }
        try {
            return resumeFileStorage.open(resume);
        } catch (StorageException e) {
            log.warn("简历原文件读取失败 resumeId={}: {}", resumeId, e.getMessage());
            throw new ServiceException("简历原文件不存在，可能已被清理");
        }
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

    private String extensionOf(String fileName) {
        if (fileName == null || !fileName.contains(".")) {
            throw new ServiceException("文件名缺少后缀，无法识别格式");
        }
        return fileName.substring(fileName.lastIndexOf('.') + 1).toLowerCase();
    }
}
