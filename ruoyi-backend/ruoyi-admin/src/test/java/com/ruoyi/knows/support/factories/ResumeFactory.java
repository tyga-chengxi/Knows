package com.ruoyi.knows.support.factories;

import com.ruoyi.knows.domain.KnowsResume;
import com.ruoyi.knows.domain.KnowsResumeAnalysis;
import com.ruoyi.knows.mapper.KnowsResumeAnalysisMapper;
import com.ruoyi.knows.mapper.KnowsResumeMapper;
import org.springframework.stereotype.Component;

import java.util.Date;
import java.util.UUID;

/**
 * 简历与简历分析造数：归属用户由调用方指定，用于归属校验与分页隔离测试。
 */
@Component
public class ResumeFactory {

    private final KnowsResumeMapper resumeMapper;
    private final KnowsResumeAnalysisMapper analysisMapper;

    public ResumeFactory(KnowsResumeMapper resumeMapper, KnowsResumeAnalysisMapper analysisMapper) {
        this.resumeMapper = resumeMapper;
        this.analysisMapper = analysisMapper;
    }

    public KnowsResume createResume(Long userId) {
        String id = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        KnowsResume resume = new KnowsResume();
        resume.setUserId(userId);
        resume.setResumeName("IT简历-" + id);
        resume.setFileName("it-" + id + ".txt");
        resume.setFilePath("it/" + id + ".txt");
        resume.setFileType("txt");
        resume.setFileSize(32L);
        resume.setRawText("Java backend resume " + id);
        resume.setTextLength(resume.getRawText().length());
        resume.setDelFlag("0");
        resume.setCreateBy("it");
        resume.setCreateTime(new Date());
        resume.setUpdateBy("it");
        resume.setUpdateTime(new Date());
        resumeMapper.insert(resume);
        return resume;
    }

    public KnowsResumeAnalysis createAnalysis(Long resumeId, Long userId, String status) {
        KnowsResumeAnalysis analysis = new KnowsResumeAnalysis();
        analysis.setResumeId(resumeId);
        analysis.setUserId(userId);
        analysis.setStatus(status);
        analysis.setModelName("it-model");
        analysis.setDelFlag("0");
        analysis.setCreateBy("it");
        analysis.setCreateTime(new Date());
        analysis.setUpdateBy("it");
        analysis.setUpdateTime(new Date());
        analysisMapper.insert(analysis);
        return analysis;
    }
}
