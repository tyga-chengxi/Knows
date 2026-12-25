package com.ruoyi.knows.common.logging;

import com.ruoyi.knows.common.KnowsAsyncExecutorConfig;
import org.aspectj.lang.ProceedingJoinPoint;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * L1 零库单测：MDC 经 MdcTaskDecorator / aiSseExecutor 透传，以及 @Scheduled 切面追踪号生命周期。
 */
class LoggingPropagationTest {

    @AfterEach
    void clearMdc() {
        TraceIds.clear();
    }

    @Test
    void taskDecoratorPropagatesTraceIdAndClearsAfterRun() {
        TraceIds.set("trace-req-001");
        AtomicReference<String> observed = new AtomicReference<>();
        Runnable decorated = new MdcTaskDecorator().decorate(() -> observed.set(TraceIds.current()));

        TraceIds.clear();
        decorated.run();

        assertThat(observed.get()).isEqualTo("trace-req-001");
        assertThat(TraceIds.current()).isNull();
    }

    @Test
    void taskDecoratorDoesNotLeakStaleContextIntoWorker() {
        AtomicReference<String> observed = new AtomicReference<>("unset");
        Runnable decorated = new MdcTaskDecorator().decorate(() -> observed.set(TraceIds.current()));

        TraceIds.set("worker-stale");
        decorated.run();

        assertThat(observed.get()).isNull();
        assertThat(TraceIds.current()).isEqualTo("worker-stale");
    }

    @Test
    void aiSseExecutorPropagatesTraceIdToWorkerThread() throws Exception {
        KnowsAsyncExecutorConfig config = new KnowsAsyncExecutorConfig();
        Executor executor = config.aiSseExecutor();
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<String> observed = new AtomicReference<>();
        try {
            TraceIds.set("trace-sse-002");
            executor.execute(() -> {
                observed.set(TraceIds.current());
                done.countDown();
            });
            assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(observed.get()).isEqualTo("trace-sse-002");
        } finally {
            ((ThreadPoolTaskExecutor) executor).shutdown();
            TraceIds.clear();
        }
    }

    @Test
    void scheduledAspectAssignsSchedTraceIdAndClearsAfter() throws Throwable {
        ScheduledTraceAspect aspect = new ScheduledTraceAspect();
        ProceedingJoinPoint joinPoint = mock(ProceedingJoinPoint.class);
        AtomicReference<String> observed = new AtomicReference<>();
        when(joinPoint.proceed()).thenAnswer(invocation -> {
            observed.set(TraceIds.current());
            return "ok";
        });

        Object result = aspect.traceScheduled(joinPoint);

        assertThat(result).isEqualTo("ok");
        assertThat(observed.get()).startsWith("sched-").hasSize(22);
        assertThat(TraceIds.current()).isNull();
    }

    @Test
    void scheduledAspectRestoresExistingTraceId() throws Throwable {
        ScheduledTraceAspect aspect = new ScheduledTraceAspect();
        ProceedingJoinPoint joinPoint = mock(ProceedingJoinPoint.class);
        AtomicReference<String> observed = new AtomicReference<>();
        when(joinPoint.proceed()).thenAnswer(invocation -> {
            observed.set(TraceIds.current());
            return null;
        });
        TraceIds.set("outer-trace");

        aspect.traceScheduled(joinPoint);

        assertThat(observed.get()).isEqualTo("outer-trace");
        assertThat(TraceIds.current()).isEqualTo("outer-trace");
    }
}
