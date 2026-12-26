package com.ruoyi.knows.storage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.util.Map;
import java.util.Optional;

/**
 * 导出归档旁路：Word 导出仍同步返回 byte[]，开关开启时额外写入 knows-export 私有桶。
 * 键固定 {@code export/{userId}/{sessionId}/interview.docx}（确定性覆盖，容量有界）；
 * 归档失败只记告警，绝不影响导出主流程。
 */
@Component
public class ExportObjectArchiver {

    private static final Logger log = LoggerFactory.getLogger(ExportObjectArchiver.class);
    private static final String DOCX_CONTENT_TYPE =
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document";

    private final ObjectStorage objectStorage;
    private boolean enabled;

    public ExportObjectArchiver(ObjectStorage objectStorage) {
        this(objectStorage, false);
    }

    @Autowired
    public ExportObjectArchiver(ObjectStorage objectStorage,
                                @Value("${knows.export.store-object:false}") boolean enabled) {
        this.objectStorage = objectStorage;
        this.enabled = enabled;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public Optional<StoredObject> archiveIfEnabled(Long userId, String sessionId, byte[] docx) {
        if (!enabled || sessionId == null || sessionId.isBlank() || docx == null) {
            return Optional.empty();
        }
        String key = buildKey(userId, sessionId);
        try {
            StoredObject stored = objectStorage.put(StorageBuckets.EXPORT, key,
                    new ByteArrayInputStream(docx), docx.length, DOCX_CONTENT_TYPE,
                    Map.of("sessionId", sanitizeSegment(sessionId)));
            return Optional.of(stored);
        } catch (RuntimeException e) {
            log.warn("Word 导出归档写入失败（忽略，不影响同步导出） sessionId={}: {}", sessionId, e.getMessage());
            return Optional.empty();
        }
    }

    public static String buildKey(Long userId, String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            throw new IllegalArgumentException("sessionId 不能为空");
        }
        long uid = (userId != null && userId > 0) ? userId : 0L;
        return "export/" + uid + "/" + sanitizeSegment(sessionId) + "/interview.docx";
    }

    private static String sanitizeSegment(String value) {
        String cleaned = value.trim().replaceAll("[^A-Za-z0-9._-]", "_");
        if (cleaned.isEmpty() || ".".equals(cleaned) || "..".equals(cleaned)) {
            throw new IllegalArgumentException("sessionId 格式不合法");
        }
        return cleaned;
    }
}
