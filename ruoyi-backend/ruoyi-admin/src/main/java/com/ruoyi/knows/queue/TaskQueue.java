package com.ruoyi.knows.queue;

import java.util.Optional;

/**
 * M1 任务队列端口（MySQL 幂等任务 + Outbox 同事务提交）。
 *
 * <p>实现由切片 C 提供：{@link #submit(TaskSubmitRequest)} 在当前事务（无事务则自建）
 * 内写 knows_task + knows_task_outbox；按 taskKey 幂等，已存在返回原任务，不重复写/投递。</p>
 */
public interface TaskQueue {

    /** 幂等提交任务并写 Outbox（与业务写操作同事务） */
    TaskView submit(TaskSubmitRequest request);

    /** 按幂等键查询任务视图 */
    Optional<TaskView> find(String taskKey);

    /** 按任务 ID 查询任务视图 */
    Optional<TaskView> findById(Long taskId);

    /** 取消任务：仅 QUEUED / RETRY_WAIT 可取消，返回是否取消成功 */
    boolean cancel(String taskKey);
}
