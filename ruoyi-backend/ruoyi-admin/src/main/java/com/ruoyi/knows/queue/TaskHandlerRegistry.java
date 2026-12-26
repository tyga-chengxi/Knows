package com.ruoyi.knows.queue;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 任务类型 → Handler 注册表。
 *
 * <p>Spring 启动时收集所有 {@link TaskHandler} bean 并按 {@link TaskHandler#taskType()}
 * 注册；taskType 重复属于配置错误，启动即失败。未知类型按永久失败处理。</p>
 */
@Component
public class TaskHandlerRegistry {

    private final Map<String, TaskHandler> handlers = new ConcurrentHashMap<>();

    /** 手动构造/测试用空注册表 */
    public TaskHandlerRegistry() {
    }

    @Autowired
    public TaskHandlerRegistry(List<TaskHandler> handlers) {
        if (handlers != null) {
            for (TaskHandler handler : handlers) {
                register(handler);
            }
        }
    }

    /** 注册处理器；类型为空或重复时抛 IllegalArgumentException/IllegalStateException */
    public void register(TaskHandler handler) {
        if (handler == null) {
            throw new IllegalArgumentException("TaskHandler 不能为空");
        }
        String taskType = handler.taskType();
        if (taskType == null || taskType.isBlank()) {
            throw new IllegalArgumentException("TaskHandler.taskType() 不能为空: "
                    + handler.getClass().getName());
        }
        String normalized = taskType.trim();
        TaskHandler existing = handlers.putIfAbsent(normalized, handler);
        if (existing != null) {
            throw new IllegalStateException("任务类型重复注册: " + normalized
                    + "（" + existing.getClass().getName() + " / " + handler.getClass().getName() + "）");
        }
    }

    /** 获取处理器；未注册抛 TaskPermanentException（未知类型立即 DLQ） */
    public TaskHandler require(String taskType) {
        TaskHandler handler = taskType == null ? null : handlers.get(taskType.trim());
        if (handler == null) {
            throw new TaskPermanentException("未知任务类型: " + taskType);
        }
        return handler;
    }

    /** 可选查询处理器 */
    public Optional<TaskHandler> find(String taskType) {
        return taskType == null ? Optional.empty() : Optional.ofNullable(handlers.get(taskType.trim()));
    }

    /** 已注册任务类型（排序后返回不可变集合） */
    public Set<String> registeredTypes() {
        return Collections.unmodifiableSet(new TreeSet<>(handlers.keySet()));
    }
}
