package com.ruoyi.knows.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.utils.StringUtils;
import com.ruoyi.knows.common.OwnerAccess;
import com.ruoyi.knows.domain.KnowsCareer;
import com.ruoyi.knows.domain.KnowsInterviewer;
import com.ruoyi.knows.mapper.KnowsCareerMapper;
import com.ruoyi.knows.mapper.KnowsInterviewerMapper;
import com.ruoyi.knows.service.KnowsInterviewerService;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 面试官实现（归属字段在实体上：公共 P / 个人 U）
 *
 * @author 太馨元
 */
@Service
public class KnowsInterviewerServiceImpl extends ServiceImpl<KnowsInterviewerMapper, KnowsInterviewer>
        implements KnowsInterviewerService {

    private final KnowsCareerMapper careerMapper;

    public KnowsInterviewerServiceImpl(KnowsCareerMapper careerMapper) {
        this.careerMapper = careerMapper;
    }

    /** 校验挂载职业存在、启用且当前用户可使用 */
    private void checkCareer(Long careerId) {
        if (careerId == null) {
            throw new ServiceException("面试官必须关联职业");
        }
        KnowsCareer career = careerMapper.selectById(careerId);
        if (career == null) {
            throw new ServiceException("关联职业不存在");
        }
        if (!"0".equals(career.getStatus())) {
            throw new ServiceException("关联职业已停用");
        }
        if (!OwnerAccess.canUse(career.getOwnerType(), career.getOwnerUserId())) {
            throw new ServiceException("无权使用该职业");
        }
    }

    @Override
    public List<KnowsInterviewer> selectAvailableInterviewers(Long careerId) {
        return list(new LambdaQueryWrapper<KnowsInterviewer>()
                .eq(KnowsInterviewer::getStatus, "0")
                .eq(careerId != null, KnowsInterviewer::getCareerId, careerId)
                // 公共 或 本人（uid 条件必须放在 or 块内，否则公共面试官被滤掉）
                .and(w -> w.eq(KnowsInterviewer::getOwnerType, "P")
                        .or(o -> o.eq(KnowsInterviewer::getOwnerType, "U")
                                .eq(KnowsInterviewer::getOwnerUserId, OwnerAccess.currentUserId())))
                .orderByAsc(KnowsInterviewer::getSortOrder));
    }

    @Override
    public IPage<KnowsInterviewer> pageInterviewers(int pageNum, int pageSize, KnowsInterviewer query) {
        LambdaQueryWrapper<KnowsInterviewer> wrapper = new LambdaQueryWrapper<>();
        // 行级过滤：公共 OR 本人
        wrapper.and(w -> w.eq(KnowsInterviewer::getOwnerType, "P")
                .or(o -> o.eq(KnowsInterviewer::getOwnerType, "U")
                        .eq(KnowsInterviewer::getOwnerUserId, OwnerAccess.currentUserId())));
        if (query != null) {
            if (query.getCareerId() != null) {
                wrapper.eq(KnowsInterviewer::getCareerId, query.getCareerId());
            }
            if (StringUtils.isNotBlank(query.getInterviewerName())) {
                wrapper.like(KnowsInterviewer::getInterviewerName, query.getInterviewerName());
            }
            if (StringUtils.isNotBlank(query.getStatus())) {
                wrapper.eq(KnowsInterviewer::getStatus, query.getStatus());
            }
        }
        wrapper.orderByAsc(KnowsInterviewer::getCareerId)
                .orderByAsc(KnowsInterviewer::getSortOrder);
        return page(new Page<>(pageNum, pageSize), wrapper);
    }

    @Override
    public KnowsInterviewer selectInterviewerById(Long id) {
        KnowsInterviewer interviewer = getById(id);
        if (interviewer == null) {
            return null;
        }
        // 可见性：管理员或公共或本人，否则拒绝
        if (!OwnerAccess.isAdmin()
                && !OwnerAccess.canUse(interviewer.getOwnerType(), interviewer.getOwnerUserId())) {
            throw new ServiceException("无权访问该面试官");
        }
        return interviewer;
    }

    @Override
    public int insertInterviewer(KnowsInterviewer interviewer) {
        checkCareer(interviewer.getCareerId());
        if ("P".equals(interviewer.getOwnerType())) {
            if (!OwnerAccess.canManagePublic()) {
                throw new ServiceException("无权创建公共面试官");
            }
            interviewer.setOwnerUserId(0L);
        } else {
            interviewer.setOwnerType("U");
            interviewer.setOwnerUserId(OwnerAccess.currentUserId());
        }
        if (interviewer.getSortOrder() == null) {
            interviewer.setSortOrder(0);
        }
        if (StringUtils.isBlank(interviewer.getStatus())) {
            interviewer.setStatus("0");
        }
        return baseMapper.insert(interviewer);
    }

    @Override
    public int updateInterviewer(KnowsInterviewer interviewer) {
        KnowsInterviewer db = getById(interviewer.getInterviewerId());
        if (db == null) {
            throw new ServiceException("面试官不存在");
        }
        // 归属校验以 DB 记录为准（防伪造请求体字段绕过）
        if (!OwnerAccess.canManage(db.getOwnerType(), db.getOwnerUserId())) {
            throw new ServiceException("无权修改该面试官");
        }
        if (interviewer.getCareerId() != null && !interviewer.getCareerId().equals(db.getCareerId())) {
            checkCareer(interviewer.getCareerId());
        }
        // 归属字段不可修改（创建时定死）
        interviewer.setOwnerType(null);
        interviewer.setOwnerUserId(null);
        return baseMapper.updateById(interviewer);
    }

    @Override
    public int deleteInterviewerById(Long id) {
        KnowsInterviewer db = getById(id);
        if (db == null) {
            throw new ServiceException("面试官不存在");
        }
        if (!OwnerAccess.canManage(db.getOwnerType(), db.getOwnerUserId())) {
            throw new ServiceException("无权删除该面试官");
        }
        return baseMapper.deleteById(id);
    }

    @Override
    public int updateInterviewerStatus(KnowsInterviewer interviewer) {
        KnowsInterviewer db = getById(interviewer.getInterviewerId());
        if (db == null) {
            throw new ServiceException("面试官不存在");
        }
        if (!OwnerAccess.canManage(db.getOwnerType(), db.getOwnerUserId())) {
            throw new ServiceException("无权修改该面试官状态");
        }
        KnowsInterviewer update = new KnowsInterviewer();
        update.setInterviewerId(interviewer.getInterviewerId());
        update.setStatus(interviewer.getStatus());
        return baseMapper.updateById(update);
    }
}
