package com.ruoyi.knows.task;

import cn.hutool.core.util.IdUtil;
import com.ruoyi.knows.queue.TaskQueue;
import com.ruoyi.knows.queue.TaskStream;
import com.ruoyi.knows.queue.TaskSubmitRequest;
import com.ruoyi.knows.queue.TaskTypes;
import com.ruoyi.knows.queue.TaskView;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 简历分析任务发布者：在简历/分析落库同一事务内写幂等任务与 Outbox，
 * 首次提交幂等键固定 {@code resume-analysis:{analysisId}}；任务载荷仅放 analysisId。
 */
@Component
public class ResumeAnalysisTaskPublisher {

    private final ObjectProvider<TaskQueue> taskQueueProvider;
    private final TaskQueue directTaskQueue;

    @Autowired
    public ResumeAnalysisTaskPublisher(ObjectProvider<TaskQueue> taskQueueProvider) {
        this.taskQueueProvider = taskQueueProvider;
        this.directTaskQueue = null;
    }

    public ResumeAnalysisTaskPublisher(TaskQueue taskQueue) {
        this.taskQueueProvider = null;
        this.directTaskQueue = taskQueue;
    }

    /** 构造标准提交请求（首次提交/重新分析用固定幂等键） */
    public TaskSubmitRequest build(Long analysisId, Long userId, String traceId) {
        return buildWithKey(analysisId, userId, ResumeTaskConstants.taskKey(analysisId), traceId);
    }

    /** 提交首次分析/重新分析任务（须在业务事务内调用） */
    public TaskView publish(Long analysisId, Long userId) {
        return submit(build(analysisId, userId, null));
    }

    /** 提交失败分析的手动重试任务（CAS 2→0 成功后在同事务内调用，避免复用已终态的 taskKey） */
    public TaskView publishRetry(Long analysisId, Long userId) {
        String key = ResumeTaskConstants.retryTaskKey(analysisId, IdUtil.fastSimpleUUID());
        return submit(buildWithKey(analysisId, userId, key, null));
    }

    public static String taskKey(Long analysisId) {
        return ResumeTaskConstants.taskKey(analysisId);
    }

    private TaskSubmitRequest buildWithKey(Long analysisId, Long userId, String taskKey, String traceId) {
        if (analysisId == null || analysisId <= 0) {
            throw new IllegalArgumentException("analysisId 不能为空");
        }
        String payload = "{\"" + TaskTypes.PAYLOAD_ANALYSIS_ID + "\":" + analysisId + "}";
        return TaskSubmitRequest.builder()
                .taskKey(taskKey)
                .taskType(TaskTypes.RESUME_ANALYSIS)
                .stream(TaskStream.RESUME)
                .bizType(ResumeTaskConstants.BIZ_TYPE)
                .bizId(String.valueOf(analysisId))
                .userId(userId)
                .payload(payload)
                .traceId(traceId)
                .maxAttempts(TaskTypes.BIZ_MAX_ATTEMPTS)
                .build();
    }

    private TaskView submit(TaskSubmitRequest request) {
        TaskQueue queue = directTaskQueue != null
                ? directTaskQueue
                : (taskQueueProvider == null ? null : taskQueueProvider.getIfAvailable());
        if (queue == null) {
            throw new IllegalStateException("任务队列尚未装配，无法提交简历分析任务");
        }
        return queue.submit(request);
    }
}
