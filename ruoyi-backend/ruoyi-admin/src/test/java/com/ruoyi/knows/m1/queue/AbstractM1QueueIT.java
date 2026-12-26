package com.ruoyi.knows.m1.queue;

import com.ruoyi.knows.config.KnowsQueueConfig;
import com.ruoyi.knows.mapper.KnowsTaskAttemptMapper;
import com.ruoyi.knows.mapper.KnowsTaskMapper;
import com.ruoyi.knows.mapper.KnowsTaskOutboxMapper;
import com.ruoyi.knows.queue.TaskEnvelopeCodec;
import com.ruoyi.knows.queue.TaskHandlerRegistry;
import com.ruoyi.knows.queue.TaskOutboxRelay;
import com.ruoyi.knows.queue.TaskQueue;
import com.ruoyi.knows.queue.TaskRecovery;
import com.ruoyi.knows.queue.TaskStream;
import com.ruoyi.knows.queue.TaskStreamConsumer;
import com.ruoyi.knows.support.AbstractIsolatedDbIT;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.List;

/**
 * M1 任务队列 L2 隔离库测试公共基类：复用 AbstractIsolatedDbIT 的 MySQL/Redis 容器，
 * 并在不启用后台轮询线程的前提下提供手动单步驱动 Relay / 消费 / Recovery 的辅助方法。
 */
public abstract class AbstractM1QueueIT extends AbstractIsolatedDbIT {

    @Autowired
    protected TaskQueue taskQueue;

    @Autowired
    protected TaskOutboxRelay outboxRelay;

    @Autowired
    protected TaskRecovery taskRecovery;

    @Autowired
    protected TaskStreamConsumer taskStreamConsumer;

    @Autowired
    protected TaskHandlerRegistry taskHandlerRegistry;

    @Autowired
    protected KnowsTaskMapper taskMapper;

    @Autowired
    protected KnowsTaskOutboxMapper outboxMapper;

    @Autowired
    protected KnowsTaskAttemptMapper attemptMapper;

    @Autowired
    protected KnowsQueueConfig queueConfig;

    @Autowired
    protected TaskEnvelopeCodec envelopeCodec;

    @Autowired
    @Qualifier("knowsCoreStringRedisTemplate")
    protected StringRedisTemplate coreRedisTemplate;

    @Autowired
    protected PlatformTransactionManager transactionManager;

    /** 确保消费组存在并从指定 Stream 拉取一批消息交由消费者单步处理，返回处理条数 */
    protected int drainStreamOnce(TaskStream stream) {
        String streamKey = stream.streamKey();
        String group = queueConfig.resolvedGroup();
        ensureConsumerGroup(streamKey, group);
        List<MapRecord<String, Object, Object>> records = coreRedisTemplate.opsForStream().read(
                Consumer.from(group, queueConfig.getConsumerName()),
                StreamReadOptions.empty().count(20),
                StreamOffset.create(streamKey, ReadOffset.lastConsumed()));
        if (records == null || records.isEmpty()) {
            return 0;
        }
        for (MapRecord<String, Object, Object> record : records) {
            taskStreamConsumer.handleMessage(stream, record);
        }
        return records.size();
    }

    /** 读取指定 Stream 长度（不存在返回 0） */
    protected long streamLength(String streamKey) {
        Long size = coreRedisTemplate.opsForStream().size(streamKey);
        return size == null ? 0L : size;
    }

    protected void ensureConsumerGroup(String streamKey, String group) {
        try {
            coreRedisTemplate.opsForStream().createGroup(streamKey, ReadOffset.from("0-0"), group);
        } catch (Exception ignored) {
            // BUSYGROUP 幂等忽略
        }
    }
}
