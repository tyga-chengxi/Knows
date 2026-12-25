package com.ruoyi.knows.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.knows.common.OwnerAccess;
import com.ruoyi.knows.domain.KnowsCareer;
import com.ruoyi.knows.domain.KnowsPromptTemplate;
import com.ruoyi.knows.mapper.KnowsCareerMapper;
import com.ruoyi.knows.mapper.KnowsPromptTemplateMapper;
import com.ruoyi.knows.service.KnowsPromptTemplateService;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 提示词模板实现
 * 模板无独立归属字段，归属跟随所属职业：公共职业→公共模板，个人职业→本人模板。
 * 因此操作前校验「所属职业」是否可管理。
 *
 * @author 太馨元
 */
@Service
public class KnowsPromptTemplateServiceImpl extends ServiceImpl<KnowsPromptTemplateMapper, KnowsPromptTemplate>
        implements KnowsPromptTemplateService {

    private final KnowsCareerMapper careerMapper;

    public KnowsPromptTemplateServiceImpl(KnowsCareerMapper careerMapper) {
        this.careerMapper = careerMapper;
    }

    /** 校验并返回所属职业（不存在或不可管理则抛错） */
    private KnowsCareer requireManageableCareer(Long careerId) {
        if (careerId == null) {
            throw new ServiceException("模板必须关联职业");
        }
        KnowsCareer career = careerMapper.selectById(careerId);
        if (career == null) {
            throw new ServiceException("关联职业不存在");
        }
        if (!OwnerAccess.canManage(career.getOwnerType(), career.getOwnerUserId())) {
            throw new ServiceException("无权操作该职业下的模板");
        }
        return career;
    }

    /** 校验唯一：同职业同难度已存在（excludeId 用于编辑时排除自身） */
    private void checkUnique(KnowsPromptTemplate template, Long excludeId) {
        Long count = count(new LambdaQueryWrapper<KnowsPromptTemplate>()
                .eq(KnowsPromptTemplate::getCareerId, template.getCareerId())
                .eq(KnowsPromptTemplate::getDifficultyLevel, template.getDifficultyLevel())
                .ne(excludeId != null, KnowsPromptTemplate::getTemplateId, excludeId));
        if (count != null && count > 0) {
            throw new ServiceException("该职业下此难度模板已存在");
        }
    }

    @Override
    public List<KnowsPromptTemplate> selectTemplatesByCareer(Long careerId) {
        requireManageableCareer(careerId);
        return list(new LambdaQueryWrapper<KnowsPromptTemplate>()
                .eq(KnowsPromptTemplate::getCareerId, careerId)
                .orderByAsc(KnowsPromptTemplate::getDifficultyLevel));
    }

    @Override
    public KnowsPromptTemplate selectTemplate(Long careerId, Integer difficultyLevel) {
        requireManageableCareer(careerId);
        return getOne(new LambdaQueryWrapper<KnowsPromptTemplate>()
                .eq(KnowsPromptTemplate::getCareerId, careerId)
                .eq(KnowsPromptTemplate::getDifficultyLevel, difficultyLevel)
                .last("LIMIT 1"));
    }

    @Override
    public int insertTemplate(KnowsPromptTemplate template) {
        requireManageableCareer(template.getCareerId());
        checkUnique(template, null);
        return baseMapper.insert(template);
    }

    @Override
    public int updateTemplate(KnowsPromptTemplate template) {
        KnowsPromptTemplate db = getById(template.getTemplateId());
        if (db == null) {
            throw new ServiceException("模板不存在");
        }
        // 归属校验以 DB 记录为准（防伪造请求体字段绕过）；显式传入新职业时同时校验新职业可管理
        requireManageableCareer(db.getCareerId());
        if (template.getCareerId() != null) {
            requireManageableCareer(template.getCareerId());
        }
        // 未改动的唯一键字段用 DB 值兜底，避免空值参与唯一校验
        KnowsPromptTemplate check = new KnowsPromptTemplate();
        check.setTemplateId(template.getTemplateId());
        check.setCareerId(template.getCareerId() != null ? template.getCareerId() : db.getCareerId());
        check.setDifficultyLevel(template.getDifficultyLevel() != null ? template.getDifficultyLevel() : db.getDifficultyLevel());
        checkUnique(check, template.getTemplateId());
        return baseMapper.updateById(template);
    }

    @Override
    public int deleteTemplateById(Long templateId) {
        KnowsPromptTemplate db = getById(templateId);
        if (db == null) {
            throw new ServiceException("模板不存在");
        }
        requireManageableCareer(db.getCareerId());
        return baseMapper.deleteById(templateId);
    }
}
