package com.ruoyi.knows.storage;

import java.time.Instant;

/**
 * 对象元数据（stat 结果）。
 */
public record ObjectStat(
        String bucket,
        String key,
        long size,
        String contentType,
        String etag,
        Instant lastModified
) {
}
