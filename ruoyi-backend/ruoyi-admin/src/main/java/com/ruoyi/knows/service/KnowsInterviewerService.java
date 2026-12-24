package com.ruoyi.knows.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.service.IService;
import com.ruoyi.knows.domain.KnowsInterviewer;

import java.util.List;

/**
 * 面试官 Service
 *
 * @author 太馨元
 */
public interface KnowsInterviewerService extends IService<KnowsInterviewer> {

    /** 用户端可选面试官（指定职业 + 启用 + 公共或本人，按 sortOrder 排序） */
    List<KnowsInterviewer> selectAvailableInterviewers(Long careerId);

    /** 管理端分页 */
    IPage<KnowsInterviewer> pageInterviewers(int pageNum, int pageSize, KnowsInterviewer query);

    /** 详情 */
    KnowsInterviewer selectInterviewerById(Long id);

    /** 新增 */
    int insertInterviewer(KnowsInterviewer interviewer);

    /** 编辑 */
    int updateInterviewer(KnowsInterviewer interviewer);

    /** 删除（无级联，会话存 interviewerName 快照不受影响） */
    int deleteInterviewerById(Long id);

    /** 启停 */
    int updateInterviewerStatus(KnowsInterviewer interviewer);
}
