package com.ruoyi.knows.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.service.IService;
import com.ruoyi.knows.domain.KnowsJobApplication;
import com.ruoyi.knows.domain.KnowsJobApplicationEvent;
import com.ruoyi.knows.domain.vo.KnowsApplicationStatsVo;

import java.util.Date;
import java.util.List;

/**
 * 秋招投递日志服务
 *
 * 行级归属：全部方法按 user_id = 当前用户过滤（新表不在 DataScopeInterceptor 的表集合内，需手动过滤）。
 * 状态时间线：新增记录写一条创建事件；状态变更写一条流转事件；另可手动补记进度备注。
 *
 * @author ruoyi
 */
public interface IKnowsJobApplicationService extends IService<KnowsJobApplication> {

    /** 投递进度：已投递（初始态） */
    String ST_APPLIED = "0";
    /** 终态：Offer */
    String ST_OFFER = "6";
    /** 终态：已挂 */
    String ST_REJECTED = "7";
    /** 终态：已放弃 */
    String ST_DROPPED = "8";

    /** 分页查询（含公司/岗位/状态/渠道/投递日期区间筛选，按投递日期倒序） */
    IPage<KnowsJobApplication> pageApplications(int pageNum, int pageSize, KnowsJobApplication query,
                                                String beginDate, String endDate);

    /** 全量查询（导出用，条件同上） */
    List<KnowsJobApplication> listApplications(KnowsJobApplication query, String beginDate, String endDate);

    /** 详情（归属校验） */
    KnowsJobApplication getApplication(Long applicationId);

    /** 新增（userId 服务端赋值；写入创建事件） */
    int insertApplication(KnowsJobApplication application);

    /** 修改（归属校验；状态变化时写入流转事件，备注取 eventNote） */
    int updateApplication(KnowsJobApplication application);

    /** 删除（归属校验；逻辑删记录与其事件） */
    int deleteApplicationById(Long applicationId);

    /** 进度时间线（归属校验，按事件时间升序） */
    List<KnowsJobApplicationEvent> listEvents(Long applicationId);

    /** 手动补记进度备注（归属校验；toStatus 为空） */
    Long addEvent(Long applicationId, String note, Date eventDate);

    /** 统计看板：总数/漏斗/渠道分布/近6月投递量/待跟进 */
    KnowsApplicationStatsVo stats();
}
