package com.ruoyi.knows.turn;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.knows.queue.TaskContext;
import com.ruoyi.knows.queue.TaskHandler;
import com.ruoyi.knows.queue.TaskPermanentException;
import com.ruoyi.knows.queue.TaskTypes;
import org.springframework.stereotype.Component;

/**
 * M2 AI 对话回合任务处理器：消费 {@code stream:task:ai-turn}，
 * 仅从任务载荷解析 {@code turnId} 并委托 {@link TurnExecutionEngine} 执行。
 */
@Component
public class AiTurnTaskHandler implements TaskHandler {

    private final TurnExecutionEngine executionEngine;

    public AiTurnTaskHandler(TurnExecutionEngine executionEngine) {
        this.executionEngine = executionEngine;
    }

    @Override
    public String taskType() {
        return TaskTypes.AI_TURN;
    }

    @Override
    public void handle(TaskContext ctx) {
        Long turnId = resolveTurnId(ctx);
        if (turnId == null || turnId <= 0) {
            throw new TaskPermanentException("AI 回合任务缺少有效 turnId");
        }
        executionEngine.execute(turnId, ctx.taskId());
    }

    @Override
    public void onTerminalFailure(TaskContext ctx, Throwable error) {
        Long turnId = resolveTurnId(ctx);
        if (turnId != null && turnId > 0) {
            String msg = error == null || error.getMessage() == null ? "回合执行失败" : error.getMessage();
            executionEngine.markTerminalFailureIfActive(turnId, "TURN_EXECUTION_FAILED", msg);
        }
    }

    private static Long resolveTurnId(TaskContext ctx) {
        if (ctx == null) {
            return null;
        }
        if (ctx.bizId() != null && !ctx.bizId().isBlank()) {
            try {
                return Long.valueOf(ctx.bizId().trim());
            } catch (NumberFormatException ignored) {
                // 回落 payload 解析
            }
        }
        if (ctx.payload() == null || ctx.payload().isBlank()) {
            return null;
        }
        try {
            JSONObject obj = JSON.parseObject(ctx.payload());
            return obj == null ? null : obj.getLong(TaskTypes.PAYLOAD_TURN_ID);
        } catch (Exception e) {
            return null;
        }
    }
}
