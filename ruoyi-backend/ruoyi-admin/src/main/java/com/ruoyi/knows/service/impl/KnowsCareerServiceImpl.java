package com.ruoyi.knows.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.utils.StringUtils;
import com.ruoyi.knows.common.OwnerAccess;
import com.ruoyi.knows.domain.*;
import com.ruoyi.knows.mapper.KnowsCareerMapper;
import com.ruoyi.knows.mapper.KnowsInterviewSessionMapper;
import com.ruoyi.knows.mapper.KnowsInterviewerMapper;
import com.ruoyi.knows.mapper.KnowsKnowledgeMapper;
import com.ruoyi.knows.mapper.KnowsPromptTemplateMapper;
import com.ruoyi.knows.service.KnowsCareerService;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * @描述: 职业维护实现
 * @作者: 太馨元
 * @创建时间: 2026/8/24 15:11
 */
@Service
public class KnowsCareerServiceImpl extends ServiceImpl<KnowsCareerMapper, KnowsCareer> implements KnowsCareerService {

    private final KnowsInterviewerMapper interviewerMapper;
    private final KnowsPromptTemplateMapper templateMapper;
    private final KnowsKnowledgeMapper knowledgeMapper;
    private final KnowsInterviewSessionMapper sessionMapper;

    public KnowsCareerServiceImpl(KnowsInterviewerMapper interviewerMapper,
                                  KnowsPromptTemplateMapper templateMapper,
                                  KnowsKnowledgeMapper knowledgeMapper,
                                  KnowsInterviewSessionMapper sessionMapper) {
        this.interviewerMapper = interviewerMapper;
        this.templateMapper = templateMapper;
        this.knowledgeMapper = knowledgeMapper;
        this.sessionMapper = sessionMapper;
    }



    @Override
    public List<KnowsCareer> selectAvailableCareers() {


        return list(new LambdaQueryWrapper<KnowsCareer>()
                .eq(KnowsCareer::getStatus, "0")
                // 公共 或 本人（uid 条件必须放在 or 块内，否则公共职业被滤掉）
                .and(w -> w.eq(KnowsCareer::getOwnerType, "P")
                        .or(o -> o.eq(KnowsCareer::getOwnerType, "U")
                                .eq(KnowsCareer::getOwnerUserId, OwnerAccess.currentUserId())))
                .orderByAsc(KnowsCareer::getSortOrder)
        );
    }


    @Override
    public IPage<KnowsCareer> pageCareers(int pageNum, int pageSize, KnowsCareer query) {
        LambdaQueryWrapper<KnowsCareer> wrapper = new LambdaQueryWrapper<>();
        // 行级过滤：公共 OR 本人
        wrapper.and(w -> w.eq(KnowsCareer::getOwnerType, "P")
                .or(o -> o.eq(KnowsCareer::getOwnerType, "U")
                        .eq(KnowsCareer::getOwnerUserId, OwnerAccess.currentUserId())));

        if (query != null) {
            if (StringUtils.isNotBlank(query.getCareerName())) {
                wrapper.like(KnowsCareer::getCareerName, query.getCareerName());
            }
            if (StringUtils.isNotBlank(query.getStatus())) {
                wrapper.eq(KnowsCareer::getStatus, query.getStatus());
            }
        }

        wrapper.orderByAsc(KnowsCareer::getSortOrder);
        return  page(new Page<>(pageNum,pageSize),wrapper);
    }

    @Override
    public KnowsCareer selectCareerById(Long id) {
        return getById(id);
    }

    @Override
    public int insertCareer(KnowsCareer knowsCareer) {
        if("P".equals(knowsCareer.getOwnerType()))
        {
            if (!OwnerAccess.canManagePublic()) {
                throw new ServiceException("无权创建公共职业");
            }
            knowsCareer.setOwnerUserId(0L);
        }else
        {
            knowsCareer.setOwnerType("U");
            knowsCareer.setOwnerUserId(OwnerAccess.currentUserId());
        }
        return baseMapper.insert(knowsCareer);
    }

    @Override
    public int updateCareer(KnowsCareer knowsCareer) {
        KnowsCareer db=getById(knowsCareer.getCareerId());
        if(db==null) throw new ServiceException("职业不存在");
        //归属校验
        if (!OwnerAccess.canManage(db.getOwnerType(),db.getOwnerUserId())) throw new ServiceException("无权修改该职业");
        // 归属字段不可经编辑转移（创建时定死）
        knowsCareer.setOwnerType(null);
        knowsCareer.setOwnerUserId(null);

        return baseMapper.updateById(knowsCareer);
    }

    @Override
    public int deleteCareerById(Long careerId) {
        KnowsCareer db = getById(careerId);
        if (db == null) throw new ServiceException("职业不存在");
        if (!OwnerAccess.canManage(db.getOwnerType(), db.getOwnerUserId())) {
            throw new ServiceException("无权删除该职业");
        }
        // 未结束会话拦截
        Long active = sessionMapper.selectCount(new LambdaQueryWrapper<KnowsInterviewSession>()
                .eq(KnowsInterviewSession::getCareerId, careerId)
                .eq(KnowsInterviewSession::getStatus, "0"));
        if (active != null && active > 0) {
            throw new ServiceException("该职业存在进行中的会话，不能删除");
        }
        // 级联软删：面试官 + 模板
        interviewerMapper.delete(new LambdaQueryWrapper<KnowsInterviewer>()
                .eq(KnowsInterviewer::getCareerId, careerId));
        templateMapper.delete(new LambdaQueryWrapper<KnowsPromptTemplate>()
                .eq(KnowsPromptTemplate::getCareerId, careerId));
        // 知识解绑职业（降为通用，保留数据）
        List<KnowsKnowledge> list = knowledgeMapper.selectList(
                new LambdaQueryWrapper<KnowsKnowledge>()
                        .eq(KnowsKnowledge::getCareerId, careerId));
        for (KnowsKnowledge k : list) {
            k.setCareerId(null);
            knowledgeMapper.updateById(k);
        }
        return baseMapper.deleteById(careerId);
    }

    @Override
    public int updateCareerStatus(KnowsCareer knowsCareer) {
        KnowsCareer career = getById(knowsCareer.getCareerId());
        if (career == null) {
            throw new ServiceException("职业不存在");
        }
        // 归属校验以 DB 记录为准（防伪造请求体字段绕过）
        if (!OwnerAccess.canManage(career.getOwnerType(), career.getOwnerUserId())) {
            throw new ServiceException("无权修改该职业状态");
        }
        KnowsCareer update = new KnowsCareer();
        update.setCareerId(knowsCareer.getCareerId());
        update.setStatus(knowsCareer.getStatus());
        return baseMapper.updateById(update);
    }

}