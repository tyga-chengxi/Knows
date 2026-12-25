package com.ruoyi.knows.common.sse;

import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import reactor.core.Disposable;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * L1 零库单测：SseStreamHandle 正常完成 / 中止 / 发送失败 / 幂等 / 心跳取消 / 上游释放。
 */
class SseStreamHandleTest {

    @Test
    void normalCompleteTriggersTerminalOnlyAndNotCancel() {
        SseEmitter emitter = mock(SseEmitter.class);
        SseStreamHandle handle = new SseStreamHandle(emitter);
        AtomicInteger cancelCount = new AtomicInteger();
        AtomicInteger terminalCount = new AtomicInteger();
        handle.onCancel(cancelCount::incrementAndGet);
        handle.onTerminal(terminalCount::incrementAndGet);

        handle.complete();
        handle.complete();
        handle.abort();

        assertThat(handle.isTerminal()).isTrue();
        assertThat(handle.isCancelled()).isFalse();
        assertThat(cancelCount.get()).isZero();
        assertThat(terminalCount.get()).isEqualTo(1);
        verify(emitter, times(1)).complete();
    }

    @Test
    void sendFailureAbortsAndRunsCancelOnceAndRejectsFurtherSend() throws Exception {
        SseEmitter emitter = mock(SseEmitter.class);
        doThrow(new IOException("broken pipe")).when(emitter).send(any(SseEmitter.SseEventBuilder.class));
        SseStreamHandle handle = new SseStreamHandle(emitter);
        AtomicInteger cancelCount = new AtomicInteger();
        AtomicInteger terminalCount = new AtomicInteger();
        handle.onTerminal(terminalCount::incrementAndGet);
        handle.onCancel(cancelCount::incrementAndGet);

        assertThat(handle.sendEvent("delta", Map.of("content", "x"))).isFalse();
        handle.abort();
        handle.complete();
        assertThat(handle.sendEvent("delta", Map.of("content", "y"))).isFalse();

        assertThat(handle.isTerminal()).isTrue();
        assertThat(handle.isCancelled()).isTrue();
        assertThat(cancelCount.get()).isEqualTo(1);
        assertThat(terminalCount.get()).isEqualTo(1);
        verify(emitter, times(1)).complete();
    }

    @Test
    void lateListenersAfterAbortRunImmediately() {
        SseEmitter emitter = mock(SseEmitter.class);
        SseStreamHandle handle = new SseStreamHandle(emitter);
        handle.abort();
        AtomicInteger cancelCount = new AtomicInteger();
        AtomicInteger terminalCount = new AtomicInteger();
        handle.onCancel(cancelCount::incrementAndGet);
        handle.onTerminal(terminalCount::incrementAndGet);
        assertThat(cancelCount.get()).isEqualTo(1);
        assertThat(terminalCount.get()).isEqualTo(1);
    }

    @Test
    void externalErrorCallbackIsTreatedAsAbort() {
        SseEmitter emitter = mock(SseEmitter.class);
        SseStreamHandle handle = new SseStreamHandle(emitter);
        AtomicInteger cancelCount = new AtomicInteger();
        handle.onCancel(cancelCount::incrementAndGet);
        // 捕获构造器注册到 emitter 的 onError 回调并主动触发
        org.mockito.ArgumentCaptor<java.util.function.Consumer<Throwable>> captor =
                org.mockito.ArgumentCaptor.forClass(java.util.function.Consumer.class);
        verify(emitter).onError(captor.capture());
        captor.getValue().accept(new RuntimeException("connection reset"));
        assertThat(handle.isTerminal()).isTrue();
        assertThat(handle.isCancelled()).isTrue();
        assertThat(cancelCount.get()).isEqualTo(1);
    }

    @Test
    void terminalCancelsHeartbeatFuture() {
        SseEmitter emitter = mock(SseEmitter.class);
        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        ScheduledFuture<?> future = mock(ScheduledFuture.class);
        org.mockito.Mockito.doReturn(future).when(scheduler)
                .scheduleAtFixedRate(any(Runnable.class), anyLong(), anyLong(), any(TimeUnit.class));
        SseStreamHandle handle = new SseStreamHandle(emitter);
        handle.startHeartbeat(scheduler, 20_000L);
        handle.startHeartbeat(scheduler, 20_000L);
        verify(scheduler, times(1))
                .scheduleAtFixedRate(any(Runnable.class), anyLong(), anyLong(), any(TimeUnit.class));

        handle.complete();
        verify(future, times(1)).cancel(false);
    }

    @Test
    void terminalDisposesAttachedUpstreamAndDisposesLateAttachment() {
        SseEmitter emitter = mock(SseEmitter.class);
        SseStreamHandle handle = new SseStreamHandle(emitter);
        Disposable upstream = mock(Disposable.class);
        handle.attachDisposable(upstream);
        handle.abort();
        verify(upstream, times(1)).dispose();

        SseStreamHandle completed = new SseStreamHandle(emitter);
        completed.complete();
        Disposable late = mock(Disposable.class);
        completed.attachDisposable(late);
        verify(late, times(1)).dispose();
    }

    @Test
    void successfulSendEventAddsTypeAndPingCarriesTimestamp() throws Exception {
        SseEmitter emitter = mock(SseEmitter.class);
        SseStreamHandle handle = new SseStreamHandle(emitter);
        assertThat(handle.sendEvent("intent", Map.of("intent", "ANSWER"))).isTrue();
        assertThat(handle.sendPing()).isTrue();
        verify(emitter, times(2)).send(any(SseEmitter.SseEventBuilder.class));
        verify(emitter, never()).complete();
    }

    @Test
    void nullListenersAndInvalidHeartbeatAreIgnored() {
        SseEmitter emitter = mock(SseEmitter.class);
        SseStreamHandle handle = new SseStreamHandle(emitter);
        handle.onCancel(null);
        handle.onTerminal(null);
        handle.attachDisposable(null);
        handle.startHeartbeat(null, 0L);
        handle.startHeartbeat(mock(ScheduledExecutorService.class), 0L);
        handle.startHeartbeat(mock(ScheduledExecutorService.class), -1L);
        assertThat(handle.isTerminal()).isFalse();
        assertThat(handle.isCancelled()).isFalse();
    }
}
