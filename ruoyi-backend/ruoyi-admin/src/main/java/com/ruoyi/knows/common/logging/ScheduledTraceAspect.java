package com.ruoyi.knows.common.logging;

import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.stereotype.Component;

/**
 * 定时任务追踪号切面：为每个 @Scheduled 方法调用生成 sched- 前缀的追踪号，
 * 让后台任务的日志与单次执行可关联；执行结束（含异常）还原原 MDC。
 */
@Aspect
@Component
public class ScheduledTraceAspect {

    @Around("@annotation(org.springframework.scheduling.annotation.Scheduled)")
    public Object traceScheduled(ProceedingJoinPoint joinPoint) throws Throwable {
        String previous = TraceIds.current();
        String traceId = previous == null || previous.isBlank()
                ? "sched-" + TraceIds.generate().substring(0, 16)
                : previous;
        TraceIds.set(traceId);
        try {
            return joinPoint.proceed();
        } finally {
            if (previous == null) {
                TraceIds.clear();
            } else {
                TraceIds.set(previous);
            }
        }
    }
}
