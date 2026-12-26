package com.ruoyi.knows.turn;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.TypeReference;
import com.ruoyi.knows.config.KnowsTurnConfig;
import com.ruoyi.knows.domain.KnowsTurnEvent;
import com.ruoyi.knows.mapper.KnowsTurnEventMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.Limit;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * M2 回合事件双层存储：
 * - 热路径写 Redis Stream {@code stream:turn:events:{turnId}}（设 TTL 与容量上界）；
 * - 同步落 {@code knows_turn_event} 表（{@code uk_turn_event_seq} 幂等去重）；
 * - 断线续传 / 轮询优先从 Redis Stream 按 {@code seq > afterSeq} 回放，缺失或被裁剪时无缝回落 DB。
 */
@Component
public class TurnEventStore {

    private static final Logger log = LoggerFactory.getLogger(TurnEventStore.class);
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    private final StringRedisTemplate coreTemplate;
    private final KnowsTurnEventMapper eventMapper;
    private final KnowsTurnConfig config;

    public TurnEventStore(@Qualifier("knowsCoreStringRedisTemplate") StringRedisTemplate coreTemplate,
                          KnowsTurnEventMapper eventMapper,
                          KnowsTurnConfig config) {
        this.coreTemplate = coreTemplate;
        this.eventMapper = eventMapper;
        this.config = config;
    }

    public static String streamKey(Long turnId) {
        return "stream:turn:events:" + turnId;
    }

    /** 追加一条回合事件：写 DB 持久化 + 写 Redis Stream 热缓冲（单边 Redis 故障不丢事件） */
    public void append(TurnEventEnvelope envelope) {
        if (envelope == null) {
            return;
        }
        String payloadJson = JSON.toJSONString(envelope.payload());
        KnowsTurnEvent dbRow = new KnowsTurnEvent();
        dbRow.setTurnId(envelope.turnId());
        dbRow.setSeq(envelope.seq());
        dbRow.setEventType(envelope.type());
        dbRow.setSchemaVersion(envelope.schemaVersion());
        dbRow.setPayloadJson(payloadJson);
        dbRow.setCreatedAt(new Date(envelope.timestampMs()));
        eventMapper.insertIgnore(dbRow);

        if (coreTemplate != null) {
            try {
                String key = streamKey(envelope.turnId());
                Map<String, String> fields = new LinkedHashMap<>();
                fields.put("turnId", String.valueOf(envelope.turnId()));
                fields.put("seq", String.valueOf(envelope.seq()));
                fields.put("schemaVersion", String.valueOf(envelope.schemaVersion()));
                fields.put("type", envelope.type());
                fields.put("payload", payloadJson);
                fields.put("ts", String.valueOf(envelope.timestampMs()));
                coreTemplate.opsForStream().add(key, fields);
                long maxLen = config == null ? 500L : Math.max(50L, config.getStreamMaxLen());
                coreTemplate.opsForStream().trim(key, maxLen, true);
                long ttlSec = config == null ? 3600L : Math.max(60L, config.getStreamTtlSeconds());
                coreTemplate.expire(key, Duration.ofSeconds(ttlSec));
            } catch (Exception e) {
                log.warn("写入回合事件热缓冲失败（已落 DB）turnId={} seq={}: {}",
                        envelope.turnId(), envelope.seq(), e.getMessage());
            }
        }
    }

    /** 按 seq > afterSeq 读取增量事件：优先 Redis Stream，缺失或有断层则回落 knows_turn_event */
    public List<TurnEventEnvelope> readAfter(Long turnId, int afterSeq, int limit) {
        if (turnId == null || turnId <= 0) {
            return List.of();
        }
        int safeAfter = Math.max(0, afterSeq);
        int safeLimit = Math.max(1, Math.min(limit <= 0 ? 50 : limit, 200));

        List<TurnEventEnvelope> fromRedis = readFromRedis(turnId, safeAfter, safeLimit);
        if (fromRedis != null) {
            return fromRedis;
        }
        return readFromDb(turnId, safeAfter, safeLimit);
    }

    private List<TurnEventEnvelope> readFromRedis(Long turnId, int afterSeq, int limit) {
        if (coreTemplate == null) {
            return null;
        }
        try {
            String key = streamKey(turnId);
            long maxRead = config == null ? 500L : Math.max(200L, config.getStreamMaxLen());
            List<MapRecord<String, Object, Object>> records = coreTemplate.opsForStream()
                    .range(key, Range.unbounded(), Limit.limit().count((int) Math.min(1000L, maxRead)));
            if (records == null || records.isEmpty()) {
                return null;
            }
            List<TurnEventEnvelope> result = new ArrayList<>();
            int minSeqInStream = Integer.MAX_VALUE;
            for (MapRecord<String, Object, Object> record : records) {
                TurnEventEnvelope env = parseRecord(turnId, record);
                if (env == null) {
                    continue;
                }
                if (env.seq() < minSeqInStream) {
                    minSeqInStream = env.seq();
                }
                if (env.seq() > afterSeq) {
                    result.add(env);
                    if (result.size() >= limit) {
                        break;
                    }
                }
            }
            // 若流开头已被裁剪且丢失了 afterSeq+1，回落 DB 保证逐字连续不丢包
            if (minSeqInStream > afterSeq + 1) {
                return null;
            }
            return result;
        } catch (Exception e) {
            log.warn("读取回合事件热缓冲失败，回落 DB turnId={}: {}", turnId, e.getMessage());
            return null;
        }
    }

    private List<TurnEventEnvelope> readFromDb(Long turnId, int afterSeq, int limit) {
        List<KnowsTurnEvent> rows = eventMapper.selectAfterSeq(turnId, afterSeq, limit);
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        List<TurnEventEnvelope> list = new ArrayList<>(rows.size());
        for (KnowsTurnEvent row : rows) {
            Map<String, Object> payload = parsePayload(row.getPayloadJson());
            long ts = row.getCreatedAt() == null ? System.currentTimeMillis() : row.getCreatedAt().getTime();
            int version = row.getSchemaVersion() == null ? TurnEventEnvelope.CURRENT_SCHEMA_VERSION : row.getSchemaVersion();
            list.add(new TurnEventEnvelope(row.getTurnId(), row.getSeq(), version, row.getEventType(), payload, ts));
        }
        return list;
    }

    private static TurnEventEnvelope parseRecord(Long turnId, MapRecord<String, Object, Object> record) {
        Map<Object, Object> raw = record.getValue();
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        try {
            int seq = Integer.parseInt(String.valueOf(raw.get("seq")));
            String type = String.valueOf(raw.get("type"));
            Object verObj = raw.get("schemaVersion");
            int version = verObj == null ? TurnEventEnvelope.CURRENT_SCHEMA_VERSION : Integer.parseInt(String.valueOf(verObj));
            Object tsObj = raw.get("ts");
            long ts = tsObj == null ? System.currentTimeMillis() : Long.parseLong(String.valueOf(tsObj));
            Map<String, Object> payload = parsePayload(raw.get("payload") == null ? null : String.valueOf(raw.get("payload")));
            return new TurnEventEnvelope(turnId, seq, version, type, payload, ts);
        } catch (Exception e) {
            return null;
        }
    }

    private static Map<String, Object> parsePayload(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            Map<String, Object> map = JSON.parseObject(json, MAP_TYPE);
            return map == null ? Map.of() : map;
        } catch (Exception e) {
            return Map.of();
        }
    }
}
