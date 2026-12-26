package com.ruoyi.knows.storage;

import io.minio.BucketExistsArgs;
import io.minio.GetObjectArgs;
import io.minio.MinioClient;
import io.minio.ObjectWriteResponse;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.StatObjectArgs;
import io.minio.StatObjectResponse;
import io.minio.errors.ErrorResponseException;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.Map;

/**
 * MinIO 私有桶对象存储实现（type=minio 时启用）。
 *
 * <p>业务按 {@link StorageBuckets} 逻辑桶名调用，内部映射到配置的实际桶名；
 * 所有异常统一包装为不泄漏内网地址与凭据的 {@link StorageException}。</p>
 */
public class MinioObjectStorage implements ObjectStorage {

    private final MinioClient client;
    private final Map<String, String> bucketNames;

    public MinioObjectStorage(MinioClient client) {
        this(client, Map.of());
    }

    public MinioObjectStorage(MinioClient client, Map<String, String> bucketNames) {
        if (client == null) {
            throw new StorageException("MinIO 客户端不能为空");
        }
        this.client = client;
        this.bucketNames = bucketNames == null ? Map.of() : Map.copyOf(bucketNames);
    }

    @Override
    public String provider() {
        return "minio";
    }

    @Override
    public StoredObject put(String bucket, String key, InputStream in, long size,
                            String contentType, Map<String, String> metadata) {
        String safeBucket = StorageBuckets.requireKnown(bucket);
        String safeKey = LocalObjectStorage.requireSafeKey(key);
        if (in == null) {
            throw new StorageException("对象内容流不能为空");
        }
        String ct = contentType == null || contentType.isBlank() ? "application/octet-stream" : contentType;
        long uploadSize = size;
        try {
            if (uploadSize < 0) {
                byte[] bytes = readAll(in);
                in = new ByteArrayInputStream(bytes);
                uploadSize = bytes.length;
            }
            PutObjectArgs.Builder builder = PutObjectArgs.builder()
                    .bucket(actualBucket(safeBucket))
                    .object(safeKey)
                    .stream(in, uploadSize, -1)
                    .contentType(ct);
            if (metadata != null && !metadata.isEmpty()) {
                builder.userMetadata(metadata);
            }
            ObjectWriteResponse response = client.putObject(builder.build());
            return new StoredObject(safeBucket, safeKey, provider(), uploadSize, ct,
                    stripQuotes(response.etag()), metadata);
        } catch (IOException e) {
            throw new StorageException("对象读取失败", e);
        } catch (Exception e) {
            throw new StorageException("对象写入失败", e);
        }
    }

    @Override
    public StoredObjectStream open(String bucket, String key) {
        String safeBucket = StorageBuckets.requireKnown(bucket);
        String safeKey = LocalObjectStorage.requireSafeKey(key);
        ObjectStat stat = stat(safeBucket, safeKey);
        try {
            InputStream stream = client.getObject(GetObjectArgs.builder()
                    .bucket(actualBucket(safeBucket))
                    .object(safeKey)
                    .build());
            return new StoredObjectStream(stream, stat.size(), stat.contentType(), stat.etag());
        } catch (Exception e) {
            if (isNotFound(e)) {
                throw new StorageException("对象不存在", e);
            }
            throw new StorageException("对象读取失败", e);
        }
    }

    @Override
    public ObjectStat stat(String bucket, String key) {
        String safeBucket = StorageBuckets.requireKnown(bucket);
        String safeKey = LocalObjectStorage.requireSafeKey(key);
        try {
            StatObjectResponse stat = client.statObject(StatObjectArgs.builder()
                    .bucket(actualBucket(safeBucket))
                    .object(safeKey)
                    .build());
            String ct = stat.contentType() == null || stat.contentType().isBlank()
                    ? "application/octet-stream" : stat.contentType();
            Instant modified = stat.lastModified() == null ? Instant.now() : stat.lastModified().toInstant();
            return new ObjectStat(safeBucket, safeKey, stat.size(), ct,
                    stripQuotes(stat.etag()), modified);
        } catch (Exception e) {
            if (isNotFound(e)) {
                throw new StorageException("对象不存在", e);
            }
            throw new StorageException("对象元数据读取失败", e);
        }
    }

    @Override
    public boolean exists(String bucket, String key) {
        String safeBucket = StorageBuckets.requireKnown(bucket);
        String safeKey = LocalObjectStorage.requireSafeKey(key);
        try {
            client.statObject(StatObjectArgs.builder()
                    .bucket(actualBucket(safeBucket))
                    .object(safeKey)
                    .build());
            return true;
        } catch (Exception e) {
            if (isNotFound(e)) {
                return false;
            }
            throw new StorageException("对象状态查询失败", e);
        }
    }

    @Override
    public void delete(String bucket, String key) {
        String safeBucket = StorageBuckets.requireKnown(bucket);
        String safeKey = LocalObjectStorage.requireSafeKey(key);
        try {
            client.removeObject(RemoveObjectArgs.builder()
                    .bucket(actualBucket(safeBucket))
                    .object(safeKey)
                    .build());
        } catch (Exception e) {
            if (isNotFound(e)) {
                return;
            }
            throw new StorageException("对象删除失败", e);
        }
    }

    /** 校验 MinIO 连接与全部桶（供启动初始化自检） */
    public void verifyBucket(String bucket) {
        String safeBucket = StorageBuckets.requireKnown(bucket);
        try {
            if (!client.bucketExists(BucketExistsArgs.builder()
                    .bucket(actualBucket(safeBucket)).build())) {
                throw new StorageException("MinIO 存储桶未初始化: " + safeBucket);
            }
        } catch (StorageException e) {
            throw e;
        } catch (Exception e) {
            throw new StorageException("MinIO 存储桶检查失败", e);
        }
    }

    public String actualBucket(String bucket) {
        String safeBucket = StorageBuckets.requireKnown(bucket);
        String mapped = bucketNames.get(safeBucket);
        return mapped == null || mapped.isBlank() ? safeBucket : mapped;
    }

    private static boolean isNotFound(Exception e) {
        if (e instanceof ErrorResponseException ere) {
            String code = ere.errorResponse() == null ? null : ere.errorResponse().code();
            return "NoSuchKey".equals(code) || "NoSuchObject".equals(code) || "NoSuchBucket".equals(code);
        }
        return false;
    }

    private static String stripQuotes(String etag) {
        if (etag == null) {
            return null;
        }
        String trimmed = etag.trim();
        if (trimmed.length() >= 2 && trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
            return trimmed.substring(1, trimmed.length() - 1);
        }
        return trimmed;
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int n;
        while ((n = in.read(buffer)) != -1) {
            if (n > 0) {
                out.write(buffer, 0, n);
            }
        }
        return out.toByteArray();
    }
}
