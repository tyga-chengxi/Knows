package com.ruoyi.knows.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.utils.DateUtils;
import com.ruoyi.common.utils.SecurityUtils;
import com.ruoyi.common.utils.StringUtils;
import com.ruoyi.knows.domain.KnowsJobApplication;
import com.ruoyi.knows.domain.KnowsJobApplicationEvent;
import com.ruoyi.knows.domain.vo.KnowsApplicationStatsVo;
import com.ruoyi.knows.mapper.KnowsJobApplicationEventMapper;
import com.ruoyi.knows.mapper.KnowsJobApplicationMapper;
import com.ruoyi.knows.service.IKnowsJobApplicationService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 秋招投递日志服务实现
 *
 * 统计聚合在 Java 内存完成（单用户数据量小；knows 模块 Mapper 统一为 BaseMapper，不引入 XML）。
 * 只返回字典键值，标签文案由前端 useDict 映射。
 *
 * @author ruoyi
 */
@Service
public class KnowsJobApplicationServiceImpl extends ServiceImpl<KnowsJobApplicationMapper, KnowsJobApplication>
        implements IKnowsJobApplicationService {

    /** 终态集合（不计入「进行中」，也不再进入待跟进） */
    private static final Set<String> TERMINAL_STATUS = Set.of(ST_OFFER, ST_REJECTED, ST_DROPPED);

    /** 漏斗顺序（字典 knows_apply_status 的键值） */
    private static final String[] STATUS_ORDER = {"0", "1", "2", "3", "4", "5", "6", "7", "8"};

    /** 近 N 月投递量 */
    private static final int MONTH_WINDOW = 6;

    /** 待跟进最多返回条数 */
    private static final int UPCOMING_LIMIT = 10;

    /** 备注类字段上限 */
    private static final int NOTE_MAX_LEN = 500;

    private final KnowsJobApplicationEventMapper eventMapper;
    private final TransactionTemplate transactionTemplate;

    public KnowsJobApplicationServiceImpl(KnowsJobApplicationEventMapper eventMapper,
                                          PlatformTransactionManager transactionManager) {
        this.eventMapper = eventMapper;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    // ------------------------------------------------------------------
    // 查询
    // ------------------------------------------------------------------

    @Override
    public IPage<KnowsJobApplication> pageApplications(int pageNum, int pageSize, KnowsJobApplication query,
                                                       String beginDate, String endDate) {
        return baseMapper.selectPage(new Page<>(pageNum, pageSize), buildQuery(query, beginDate, endDate));
    }

    @Override
    public List<KnowsJobApplication> listApplications(KnowsJobApplication query, String beginDate, String endDate) {
        return baseMapper.selectList(buildQuery(query, beginDate, endDate));
    }

    @Override
    public KnowsJobApplication getApplication(Long applicationId) {
        return requireOwned(applicationId);
    }

    @Override
    public List<KnowsJobApplicationEvent> listEvents(Long applicationId) {
        requireOwned(applicationId);
        return eventMapper.selectList(new LambdaQueryWrapper<KnowsJobApplicationEvent>()
                .eq(KnowsJobApplicationEvent::getApplicationId, applicationId)
                .orderByAsc(KnowsJobApplicationEvent::getEventDate)
                .orderByAsc(KnowsJobApplicationEvent::getEventId));
    }

    // ------------------------------------------------------------------
    // 变更
    // ------------------------------------------------------------------

    @Override
    public int insertApplication(KnowsJobApplication application) {
        validate(application, true);
        Long userId = SecurityUtils.getUserId();
        application.setUserId(userId);
        if (StringUtils.isBlank(application.getStatus())) {
            application.setStatus(ST_APPLIED);
        }
        if (application.getApplyDate() == null) {
            application.setApplyDate(new Date());
        }
        transactionTemplate.executeWithoutResult(status -> {
            baseMapper.insert(application);
            // 创建事件：fromStatus 为空表示建档
            insertEvent(application.getApplicationId(), userId, null, application.getStatus(),
                    application.getApplyDate(), application.getEventNote());
        });
        return 1;
    }

    @Override
    public int updateApplication(KnowsJobApplication application) {
        if (application == null || application.getApplicationId() == null) {
            throw new ServiceException("投递记录ID不能为空");
        }
        KnowsJobApplication existing = requireOwned(application.getApplicationId());
        validate(application, false);

        String oldStatus = existing.getStatus();
        String newStatus = StringUtils.isBlank(application.getStatus()) ? oldStatus : application.getStatus();
        application.setStatus(newStatus);

        transactionTemplate.executeWithoutResult(status -> {
            baseMapper.updateById(application);
            // 状态流转才写时间线（同一状态重复保存不产生噪音事件）
            if (!newStatus.equals(oldStatus)) {
                insertEvent(application.getApplicationId(), existing.getUserId(), oldStatus, newStatus,
                        new Date(), application.getEventNote());
            }
        });
        return 1;
    }

    @Override
    public int deleteApplicationById(Long applicationId) {
        requireOwned(applicationId);
        transactionTemplate.executeWithoutResult(status -> {
            baseMapper.deleteById(applicationId);
            eventMapper.delete(new LambdaQueryWrapper<KnowsJobApplicationEvent>()
                    .eq(KnowsJobApplicationEvent::getApplicationId, applicationId));
        });
        return 1;
    }

    @Override
    public Long addEvent(Long applicationId, String note, Date eventDate) {
        KnowsJobApplication existing = requireOwned(applicationId);
        if (StringUtils.isBlank(note)) {
            throw new ServiceException("备注内容不能为空");
        }
        KnowsJobApplicationEvent event = new KnowsJobApplicationEvent();
        event.setApplicationId(existing.getApplicationId());
        event.setUserId(existing.getUserId());
        event.setEventDate(eventDate == null ? new Date() : eventDate);
        event.setNote(truncate(note, NOTE_MAX_LEN));
        eventMapper.insert(event);
        return event.getEventId();
    }

    // ------------------------------------------------------------------
    // 统计
    // ------------------------------------------------------------------

    @Override
    public KnowsApplicationStatsVo stats() {
        Long userId = SecurityUtils.getUserId();
        List<KnowsJobApplication> all = baseMapper.selectList(new LambdaQueryWrapper<KnowsJobApplication>()
                .eq(KnowsJobApplication::getUserId, userId)
                .orderByAsc(KnowsJobApplication::getApplyDate));

        KnowsApplicationStatsVo vo = new KnowsApplicationStatsVo();
        vo.setTotal(all.size());

        int interviewing = 0;
        int offer = 0;
        int closed = 0;
        Map<String, Integer> statusCount = new TreeMap<>();
        Map<String, Integer> channelCount = new LinkedHashMap<>();
        for (KnowsJobApplication a : all) {
            String st = a.getStatus() == null ? ST_APPLIED : a.getStatus();
            statusCount.merge(st, 1, Integer::sum);
            if (a.getChannel() != null) {
                channelCount.merge(a.getChannel(), 1, Integer::sum);
            }
            if (ST_OFFER.equals(st)) {
                offer++;
            } else if (TERMINAL_STATUS.contains(st)) {
                closed++;
            } else if (!ST_APPLIED.equals(st)) {
                interviewing++;
            }
        }
        vo.setInterviewing(interviewing);
        vo.setOfferCount(offer);
        vo.setClosedCount(closed);
        vo.setProgressRate(all.isEmpty() ? 0 : Math.round((interviewing + offer) * 100f / all.size()));

        // 漏斗（按状态值升序，仅返回有数据的阶段）
        for (String st : STATUS_ORDER) {
            Integer c = statusCount.get(st);
            if (c != null && c > 0) {
                vo.getByStatus().add(new KnowsApplicationStatsVo.CountItem(st, c));
            }
        }

        // 渠道分布（按数量降序）
        channelCount.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                .forEach(e -> vo.getByChannel().add(new KnowsApplicationStatsVo.CountItem(e.getKey(), e.getValue())));

        // 近6月投递量（含 0 值月份，便于看板展示趋势）
        YearMonth now = YearMonth.now();
        Map<String, Integer> monthCount = new LinkedHashMap<>();
        for (int i = MONTH_WINDOW - 1; i >= 0; i--) {
            monthCount.put(now.minusMonths(i).toString(), 0);
        }
        for (KnowsJobApplication a : all) {
            if (a.getApplyDate() == null) {
                continue;
            }
            String key = YearMonth.from(a.getApplyDate().toInstant().atZone(ZoneId.systemDefault()).toLocalDate())
                    .toString();
            if (monthCount.containsKey(key)) {
                monthCount.merge(key, 1, Integer::sum);
            }
        }
        monthCount.forEach((k, v) -> vo.getMonthly().add(new KnowsApplicationStatsVo.MonthItem(k, v)));

        // 待跟进：有跟进日期且未终结，日期升序（逾期在最前）
        // 注意：status 兜底为「已投递」，避免历史脏数据（null）触发 Set.of(...).contains(null) 抛 NPE
        List<KnowsJobApplication> upcoming = new ArrayList<>();
        for (KnowsJobApplication a : all) {
            String st = a.getStatus() == null ? ST_APPLIED : a.getStatus();
            if (a.getNextDate() != null && !TERMINAL_STATUS.contains(st)) {
                upcoming.add(a);
            }
        }
        upcoming.sort(Comparator.comparing(KnowsJobApplication::getNextDate));
        for (KnowsJobApplication a : upcoming) {
            if (vo.getUpcoming().size() >= UPCOMING_LIMIT) {
                break;
            }
            KnowsApplicationStatsVo.UpcomingItem item = new KnowsApplicationStatsVo.UpcomingItem();
            item.setApplicationId(a.getApplicationId());
            item.setCompanyName(a.getCompanyName());
            item.setPositionName(a.getPositionName());
            item.setStatus(a.getStatus());
            item.setNextAction(a.getNextAction());
            item.setNextDate(a.getNextDate());
            vo.getUpcoming().add(item);
        }
        return vo;
    }

    // ------------------------------------------------------------------
    // 内部工具
    // ------------------------------------------------------------------

    /** 查询条件：一律叠加 user_id 过滤（新表不受 DataScopeInterceptor 覆盖） */
    private LambdaQueryWrapper<KnowsJobApplication> buildQuery(KnowsJobApplication query,
                                                               String beginDate, String endDate) {
        KnowsJobApplication q = query == null ? new KnowsJobApplication() : query;
        Date begin = StringUtils.isNotBlank(beginDate) ? DateUtils.parseDate(beginDate) : null;
        Date end = StringUtils.isNotBlank(endDate) ? DateUtils.parseDate(endDate) : null;
        return new LambdaQueryWrapper<KnowsJobApplication>()
                .eq(KnowsJobApplication::getUserId, SecurityUtils.getUserId())
                .like(StringUtils.isNotBlank(q.getCompanyName()), KnowsJobApplication::getCompanyName, q.getCompanyName())
                .like(StringUtils.isNotBlank(q.getPositionName()), KnowsJobApplication::getPositionName, q.getPositionName())
                .eq(StringUtils.isNotBlank(q.getStatus()), KnowsJobApplication::getStatus, q.getStatus())
                .eq(StringUtils.isNotBlank(q.getChannel()), KnowsJobApplication::getChannel, q.getChannel())
                .eq(q.getResumeId() != null, KnowsJobApplication::getResumeId, q.getResumeId())
                .ge(begin != null, KnowsJobApplication::getApplyDate, begin)
                .le(end != null, KnowsJobApplication::getApplyDate, end)
                .orderByDesc(KnowsJobApplication::getApplyDate)
                .orderByDesc(KnowsJobApplication::getApplicationId);
    }

    /** 归属校验（仅本人；投递日志为个人求职数据） */
    private KnowsJobApplication requireOwned(Long applicationId) {
        if (applicationId == null) {
            throw new ServiceException("投递记录ID不能为空");
        }
        KnowsJobApplication existing = baseMapper.selectById(applicationId);
        if (existing == null) {
            throw new ServiceException("投递记录不存在或已删除");
        }
        if (!SecurityUtils.getUserId().equals(existing.getUserId())) {
            throw new ServiceException("无权操作该投递记录");
        }
        return existing;
    }

    /** 写入时间线事件（note 可空；超长截断） */
    private void insertEvent(Long applicationId, Long userId, String fromStatus, String toStatus,
                             Date eventDate, String note) {
        KnowsJobApplicationEvent event = new KnowsJobApplicationEvent();
        event.setApplicationId(applicationId);
        event.setUserId(userId);
        event.setFromStatus(fromStatus);
        event.setToStatus(toStatus);
        event.setEventDate(eventDate == null ? new Date() : eventDate);
        event.setNote(StringUtils.isBlank(note) ? "" : truncate(note, NOTE_MAX_LEN));
        eventMapper.insert(event);
    }

    /** 入参校验（新增校验公司名；修改允许只改状态等部分字段） */
    private void validate(KnowsJobApplication application, boolean isInsert) {
        if (application == null) {
            throw new ServiceException("投递记录不能为空");
        }
        if (isInsert && StringUtils.isBlank(application.getCompanyName())) {
            throw new ServiceException("公司名称不能为空");
        }
        if (application.getCompanyName() != null && application.getCompanyName().length() > 100) {
            throw new ServiceException("公司名称不能超过100字");
        }
        if (application.getJobLink() != null && application.getJobLink().length() > 500) {
            throw new ServiceException("岗位链接不能超过500字");
        }
        // userId 服务端强制：忽略前端传入，防伪造
        application.setUserId(null);
    }

    private String truncate(String text, int max) {
        return text.length() > max ? text.substring(0, max) : text;
    }
}
