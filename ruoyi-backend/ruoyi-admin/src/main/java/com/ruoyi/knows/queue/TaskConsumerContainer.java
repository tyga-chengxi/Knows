package com.ruoyi.knows.queue;

import com.ruoyi.knows.config.KnowsQueueConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * M1 队列消费容器：按 knows.queue.streams 配置并发度启动守护线程消费各 Stream；
 * api 角色/测试通过 knows.worker.enabled=false 关闭，不创建任何消费线程。
 */
@Component
@ConditionalOnProperty(prefix = "knows.worker", name = "enabled",
        havingValue = "true", matchIfMissing = true)
public class TaskConsumerContainer implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(TaskConsumerContainer.class);
    private static final long STOP_JOIN_TIMEOUT_MS = 10_000L;

    private final TaskStreamConsumer consumer;
    private final KnowsQueueConfig config;
    private final List<Thread> threads = new ArrayList<>();
    private volatile boolean running;

    public TaskConsumerContainer(TaskStreamConsumer consumer, KnowsQueueConfig config) {
        this.consumer = consumer;
        this.config = config;
    }

    @Override
    public void start() {
        synchronized (this) {
            if (running) {
                return;
            }
            running = true;
            threads.clear();
            for (TaskStream stream : TaskStream.values()) {
                int concurrency = config == null ? defaultConcurrency(stream) : config.resolveConcurrency(stream);
                for (int i = 0; i < concurrency; i++) {
                    Thread thread = new Thread(() -> consumer.pollLoop(stream, () -> running),
                            "knows-queue-" + stream.name().toLowerCase(Locale.ROOT) + "-" + i);
                    thread.setDaemon(true);
                    threads.add(thread);
                    thread.start();
                }
            }
            log.info("任务队列消费者已启动: group={}, consumer={}, threads={}",
                    config == null ? "" : config.resolvedGroup(),
                    config == null ? "" : config.getConsumerName(), threads.size());
        }
    }

    @Override
    public void stop() {
        List<Thread> toJoin;
        synchronized (this) {
            if (!running && threads.isEmpty()) {
                return;
            }
            running = false;
            toJoin = new ArrayList<>(threads);
            threads.clear();
        }
        for (Thread thread : toJoin) {
            thread.interrupt();
        }
        long deadline = System.currentTimeMillis() + STOP_JOIN_TIMEOUT_MS;
        for (Thread thread : toJoin) {
            if (thread == Thread.currentThread()) {
                continue;
            }
            long remaining = deadline - System.currentTimeMillis();
            if (remaining <= 0) {
                break;
            }
            try {
                thread.join(remaining);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        for (Thread thread : toJoin) {
            if (thread.isAlive()) {
                log.warn("队列消费线程未在 {}ms 内退出: {}", STOP_JOIN_TIMEOUT_MS, thread.getName());
            }
        }
        log.info("任务队列消费者已停止: threads={}", toJoin.size());
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    private static int defaultConcurrency(TaskStream stream) {
        return stream == TaskStream.RESUME ? 2 : 1;
    }
}
