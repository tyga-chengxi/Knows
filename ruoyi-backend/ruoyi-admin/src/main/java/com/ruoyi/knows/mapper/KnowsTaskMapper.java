package com.ruoyi.knows.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ruoyi.knows.domain.KnowsTask;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.Date;
import java.util.List;

/**
 * M1 幂等任务 Mapper（CAS 状态流转、租约与恢复扫描）。
 */
@Mapper
public interface KnowsTaskMapper extends BaseMapper<KnowsTask> {

    /** 幂等插入任务（uk_task_key 冲突时忽略），返回插入行数 */
    int insertIgnore(KnowsTask task);

    /** 按幂等键查询未删除任务 */
    KnowsTask selectByKey(@Param("taskKey") String taskKey);

    /** 领取租约：QUEUED 或租约已过期的 RUNNING -> RUNNING，attempt_count+1 */
    int claimLease(@Param("taskId") Long taskId,
                   @Param("workerId") String workerId,
                   @Param("leaseUntil") Date leaseUntil,
                   @Param("now") Date now);

    /** 续租：仅当前租约持有者且 RUNNING 可续 */
    int extendLease(@Param("taskId") Long taskId,
                    @Param("workerId") String workerId,
                    @Param("leaseUntil") Date leaseUntil);

    /** 执行结束 CAS：RUNNING(lease_owner=当前 worker) -> 目标状态 */
    int transitionRunning(@Param("taskId") Long taskId,
                          @Param("workerId") String workerId,
                          @Param("targetStatus") String targetStatus,
                          @Param("nextVisibleAt") Date nextVisibleAt,
                          @Param("dlqAt") Date dlqAt,
                          @Param("now") Date now,
                          @Param("lastError") String lastError);

    /** 锁定扫描到期可重投的 RETRY_WAIT 任务（FOR UPDATE SKIP LOCKED） */
    List<KnowsTask> selectDueRetry(@Param("limit") int limit, @Param("now") Date now);

    /** 锁定扫描租约过期的 RUNNING 任务（FOR UPDATE SKIP LOCKED） */
    List<KnowsTask> selectExpiredLeases(@Param("limit") int limit, @Param("now") Date now);

    /** 恢复重投：RETRY_WAIT 或过期 RUNNING -> QUEUED（保留 attempt_count） */
    int resetToQueued(@Param("taskId") Long taskId);

    /** 取消任务：仅 QUEUED / RETRY_WAIT 可取消 */
    int cancelByKey(@Param("taskKey") String taskKey);

    /** 恢复流程将最后一次尝试租约过期的 RUNNING 置为 FAILED（DLQ 终态） */
    int markFailedFromRunning(@Param("taskId") Long taskId,
                              @Param("now") Date now,
                              @Param("lastError") String lastError);
}
