package com.ruoyi.knows.common.sse;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import reactor.core.Disposable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * SSE 流句柄：封装 SseEmitter 的串行发送、心跳、终态与取消语义。
 *
 * 语义区分：
 * - 正常完成 {@link #complete()}：仅置终态、取消心跳、释放上游、触发 onTerminal 监听（不触发取消监听）；
 * - 断开/超时/发送失败 {@link #abort()}：置终态 + 标记取消，额外触发 onCancel 监听（释放配额/dispose 上游）。
 */
public class SseStreamHandle {

    private static final Logger log = LoggerFactory.getLogger(SseStreamHandle.class);

    private final SseEmitter emitter;
    private final Object sendLock = new Object();
    private final Object heartbeatLock = new Object();
    private final Object listenerLock = new Object();
    private final Object disposableLock = new Object();
    private final AtomicBoolean terminal = new AtomicBoolean(false);
    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private final List<Runnable> cancelListeners = new ArrayList<>();
    private final List<Runnable> terminalListeners = new ArrayList<>();

    private ScheduledFuture<?> heartbeatFuture;
    private Disposable disposable;

    public SseStreamHandle(SseEmitter emitter) {
        this.emitter = emitter;
        emitter.onCompletion(this::handleExternalCompletion);
        emitter.onError(e -> {
            log.info("SSE 连接异常，判定断开: {}", e == null ? "-" : e.getMessage());
            abortInternal();
        });
        emitter.onTimeout(() -> {
            log.warn("SSE 连接超时，回收流资源");
            abortInternal();
        });
    }

    /** 下发业务事件（自动补充 type 字段）；发送失败即中止并返回 false */
    public boolean sendEvent(String type, Map<String, Object> data) {
        if (terminal.get()) {
            return false;
        }
        boolean failed = false;
        synchronized (sendLock) {
            if (terminal.get()) {
                return false;
            }
            try {
                Map<String, Object> payload = new HashMap<>();
                if (data != null) {
                    payload.putAll(data);
                }
                payload.put("type", type);
                emitter.send(SseEmitter.event().data(payload));
                return true;
            } catch (Exception e) {
                failed = true;
                log.info("SSE 事件发送失败({})，判定连接断开: {}", type, e.getMessage());
            }
        }
        if (failed) {
            abortInternal();
        }
        return false;
    }

    /** 心跳事件：{type:"ping", ts} */
    public boolean sendPing() {
        Map<String, Object> payload = new HashMap<>();
        payload.put("ts", System.currentTimeMillis());
        return sendEvent("ping", payload);
    }

    /** 启动心跳调度；终态时自动取消，重复启动幂等 */
    public void startHeartbeat(ScheduledExecutorService scheduler, long intervalMs) {
        if (scheduler == null || intervalMs <= 0) {
            return;
        }
        synchronized (heartbeatLock) {
            if (terminal.get() || heartbeatFuture != null) {
                return;
            }
            heartbeatFuture = scheduler.scheduleAtFixedRate(() -> {
                if (!terminal.get()) {
                    sendPing();
                }
            }, intervalMs, intervalMs, TimeUnit.MILLISECONDS);
        }
    }

    /** 正常完成：幂等；不触发取消监听 */
    public void complete() {
        if (!terminal.compareAndSet(false, true)) {
            return;
        }
        cancelHeartbeat();
        disposeQuietly();
        drainTerminal();
        try {
            emitter.complete();
        } catch (Exception e) {
            log.debug("SSE complete 异常: {}", e.getMessage());
        }
    }

    /** 中止（客户端断开/超时/发送失败）：幂等；触发取消监听 + 终态监听 */
    public void abort() {
        abortInternal();
    }

    private void abortInternal() {
        if (!terminal.compareAndSet(false, true)) {
            return;
        }
        cancelled.set(true);
        cancelHeartbeat();
        disposeQuietly();
        drainCancel();
        drainTerminal();
        try {
            emitter.complete();
        } catch (Exception e) {
            log.debug("SSE abort complete 异常: {}", e.getMessage());
        }
    }

    /** Spring 侧回调：外部完成（客户端关闭或连接生命周期结束），若尚未终态按中止处理 */
    private void handleExternalCompletion() {
        if (!terminal.compareAndSet(false, true)) {
            return;
        }
        cancelled.set(true);
        cancelHeartbeat();
        disposeQuietly();
        drainCancel();
        drainTerminal();
    }

    /** 注册取消监听（正常 complete 不触发；已中止则立即执行） */
    public void onCancel(Runnable listener) {
        if (listener == null) {
            return;
        }
        synchronized (listenerLock) {
            cancelListeners.add(listener);
        }
        if (cancelled.get()) {
            drainCancel();
        }
    }

    /** 注册终态监听（正常完成/中止均触发一次；已终态则立即执行） */
    public void onTerminal(Runnable listener) {
        if (listener == null) {
            return;
        }
        synchronized (listenerLock) {
            terminalListeners.add(listener);
        }
        if (terminal.get()) {
            drainTerminal();
        }
    }

    /** 绑定上游订阅；若句柄已终态则立即 dispose */
    public void attachDisposable(Disposable upstream) {
        if (upstream == null) {
            return;
        }
        boolean disposeNow;
        synchronized (disposableLock) {
            if (terminal.get()) {
                disposeNow = true;
            } else {
                disposable = upstream;
                disposeNow = false;
            }
        }
        if (disposeNow) {
            try {
                upstream.dispose();
            } catch (Exception e) {
                log.debug("上游订阅释放异常: {}", e.getMessage());
            }
        }
    }

    public boolean isTerminal() {
        return terminal.get();
    }

    public boolean isCancelled() {
        return cancelled.get();
    }

    private void cancelHeartbeat() {
        synchronized (heartbeatLock) {
            if (heartbeatFuture != null) {
                heartbeatFuture.cancel(false);
                heartbeatFuture = null;
            }
        }
    }

    private void disposeQuietly() {
        Disposable target;
        synchronized (disposableLock) {
            target = disposable;
            disposable = null;
        }
        if (target != null) {
            try {
                target.dispose();
            } catch (Exception e) {
                log.debug("上游订阅释放异常: {}", e.getMessage());
            }
        }
    }

    private void drainCancel() {
        List<Runnable> toRun = new ArrayList<>();
        synchronized (listenerLock) {
            if (cancelListeners.isEmpty()) {
                return;
            }
            toRun.addAll(cancelListeners);
            cancelListeners.clear();
        }
        for (Runnable r : toRun) {
            runQuietly(r);
        }
    }

    private void drainTerminal() {
        List<Runnable> toRun = new ArrayList<>();
        synchronized (listenerLock) {
            if (terminalListeners.isEmpty()) {
                return;
            }
            toRun.addAll(terminalListeners);
            terminalListeners.clear();
        }
        for (Runnable r : toRun) {
            runQuietly(r);
        }
    }

    private void runQuietly(Runnable listener) {
        try {
            listener.run();
        } catch (Exception e) {
            log.warn("SSE 监听回调执行异常: {}", e.getMessage());
        }
    }
}
