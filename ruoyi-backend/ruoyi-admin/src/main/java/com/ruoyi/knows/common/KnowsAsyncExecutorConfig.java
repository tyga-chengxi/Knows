package com.ruoyi.knows.common;

import com.ruoyi.knows.common.logging.MdcTaskDecorator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;

/**
 * AI 流式对话专用线程池（替代原裸 new Thread）
 *
 * 设计考量：
 *   - 一次流式对话可能持续数秒到数十秒（占住一个工作线程），因此并发不宜过大，
 *     采用「核心 8 + 队列 32 + 最大 16」：排队超过上限走 AbortPolicy 拒绝，
 *     Controller 捕获 RejectedExecutionException 向客户端回显"服务繁忙"SSE，避免无界堆积拖垮服务。
 *   - 优雅停机：等待在途任务完成（waitForTasksToCompleteOnShutdown + awaitTermination），
 *     避免发布时截断正在生成的流。
 *
 * 注意：池内线程不继承请求线程的 SecurityContext（ThreadLocal），AI 链路须基于会话快照取数
 * （参见 AiServiceImpl / KnowsSessionServiceImpl 的设计约定）。
 *
 * @author 太馨元
 */
@Configuration
public class KnowsAsyncExecutorConfig {

    /** AI SSE 流式执行器 bean 名（Controller 以 @Qualifier 注入） */
    public static final String AI_SSE_EXECUTOR = "aiSseExecutor";

    @Bean(AI_SSE_EXECUTOR)
    public Executor aiSseExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(8);
        executor.setMaxPoolSize(16);
        executor.setQueueCapacity(32);
        executor.setThreadNamePrefix("ai-sse-");
        // 请求线程的 MDC（traceId）透传到 AI 流式/总结/简历分析异步任务，执行后还原
        executor.setTaskDecorator(new MdcTaskDecorator());
        // 拒绝策略：队列满载时抛 RejectedExecutionException（Controller 捕获 → SSE 提示繁忙重试），
        // 不用 CallerRuns：流式长任务若回退到请求线程执行会长时间占住 Servlet 线程。
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(30);
        executor.initialize();
        return executor;
    }
}
