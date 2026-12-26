package com.ruoyi.knows.storage;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 对象写入结果。
 */
public record StoredObject(
        String bucket,
        String key,
        String provider,
        long size,
        String contentType,
        String etag,
        Map<String, String> metadata
) {

    public StoredObject {
        metadata = metadata == null || metadata.isEmpty()
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(metadata));
    }
}
