package com.ruoyi.knows.common;

import org.redisson.api.RScript;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 配额预占凭证：配额检查通过后持有已自增的计数键，本地失败/END 等未发生外部调用时归还。
 * release() 幂等；仅对实际自增的维度按键存在且计数大于 0 才 DECR。
 */
public class QuotaReservation {

    private static final Logger log = LoggerFactory.getLogger(QuotaReservation.class);

    private static final String RELEASE_SCRIPT =
            "for i=1,#KEYS do "
                    + "local v = tonumber(redis.call('GET', KEYS[i]) or '0') "
                    + "if v and v > 0 then redis.call('DECR', KEYS[i]) end "
                    + "end return 1";

    private final RedissonClient redissonClient;
    private final List<String> countedKeys;
    private final AtomicBoolean released = new AtomicBoolean(false);

    private QuotaReservation(RedissonClient redissonClient, List<String> countedKeys) {
        this.redissonClient = redissonClient;
        this.countedKeys = countedKeys;
    }

    /** 不限配额（roleId=null 或日/月均不限）的空凭证 */
    public static QuotaReservation noop() {
        return new QuotaReservation(null, List.of());
    }

    static QuotaReservation of(RedissonClient redissonClient, String dayKey, boolean dayCounted,
                               String monthKey, boolean monthCounted) {
        List<String> keys = new ArrayList<>(2);
        if (dayCounted) {
            keys.add(dayKey);
        }
        if (monthCounted) {
            keys.add(monthKey);
        }
        if (keys.isEmpty()) {
            return noop();
        }
        return new QuotaReservation(redissonClient, List.copyOf(keys));
    }

    /** 是否实际预占了配额计数 */
    public boolean isCounted() {
        return !countedKeys.isEmpty();
    }

    public boolean isReleased() {
        return released.get();
    }

    /** 归还预占计数（幂等；Redis 异常吞掉并记录） */
    public void release() {
        if (countedKeys.isEmpty() || !released.compareAndSet(false, true)) {
            return;
        }
        try {
            RScript script = redissonClient.getScript(StringCodec.INSTANCE);
            script.eval(RScript.Mode.READ_WRITE, RELEASE_SCRIPT, RScript.ReturnType.INTEGER,
                    new ArrayList<Object>(countedKeys));
        } catch (Exception e) {
            log.warn("配额预占释放失败 keys={}: {}", countedKeys, e.getMessage());
        }
    }
}
