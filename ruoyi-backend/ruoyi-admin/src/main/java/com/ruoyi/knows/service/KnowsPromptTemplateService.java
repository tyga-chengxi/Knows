package com.ruoyi.knows.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.ruoyi.knows.domain.KnowsPromptTemplate;

import java.util.List;

    /**
     * 提示词模板 Service
     */
    public interface KnowsPromptTemplateService extends IService<KnowsPromptTemplate> {

        /** 某职业下 1~5 全部模板 */
        List<KnowsPromptTemplate> selectTemplatesByCareer(Long careerId);

        /** 单条（职业×难度） */
        KnowsPromptTemplate selectTemplate(Long careerId, Integer difficultyLevel);

        int insertTemplate(KnowsPromptTemplate template);

        int updateTemplate(KnowsPromptTemplate template);

        int deleteTemplateById(Long templateId);
    }

