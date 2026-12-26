package com.ruoyi.knows.storage;

import io.minio.BucketExistsArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.SetBucketLifecycleArgs;
import io.minio.errors.ErrorResponseException;
import io.minio.messages.Expiration;
import io.minio.messages.LifecycleConfiguration;
import io.minio.messages.LifecycleRule;
import io.minio.messages.RuleFilter;
import io.minio.messages.Status;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;

import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;

/**
 * MinIO 启动初始化：幂等确保四个业务私有桶存在，并为 knows-asr-temp 配置 1 天过期兜底。
 *
 * <p>桶均为默认私有（不写入匿名读策略）；业务下载一律经后端鉴权接口流式转发。</p>
 */
public class MinioBucketInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(MinioBucketInitializer.class);

    private final MinioClient client;
    private final Map<String, String> bucketNames;

    public MinioBucketInitializer(MinioClient client) {
        this(client, Map.of());
    }

    public MinioBucketInitializer(MinioClient client, Map<String, String> bucketNames) {
        if (client == null) {
            throw new StorageException("MinIO 客户端不能为空");
        }
        this.client = client;
        this.bucketNames = bucketNames == null ? Map.of() : Map.copyOf(bucketNames);
    }

    @Override
    public void run(ApplicationArguments args) {
        initialize();
    }

    public void initialize() {
        ensureBuckets();
        applyAsrTempLifecycle();
        log.info("MinIO 存储桶初始化完成: buckets={}, asrExpiryDays={}",
                StorageBuckets.ALL.size(), StorageBuckets.ASR_TEMP_EXPIRY_DAYS);
    }

    public void ensureBuckets() {
        for (String logical : StorageBuckets.ALL) {
            ensureBucket(actualBucket(logical));
        }
    }

    public void applyAsrTempLifecycle() {
        String bucket = actualBucket(StorageBuckets.ASR_TEMP);
        try {
            Expiration expiration = new Expiration((ZonedDateTime) null,
                    StorageBuckets.ASR_TEMP_EXPIRY_DAYS, null);
            LifecycleRule rule = new LifecycleRule(Status.ENABLED, null, expiration,
                    new RuleFilter(""), "knows-asr-temp-expire-1d", null, null, null);
            LifecycleConfiguration config = new LifecycleConfiguration(List.of(rule));
            client.setBucketLifecycle(SetBucketLifecycleArgs.builder()
                    .bucket(bucket)
                    .config(config)
                    .build());
        } catch (ErrorResponseException e) {
            throw new StorageException("MinIO ASR 临时桶生命周期配置失败: " + bucket, e);
        } catch (Exception e) {
            throw new StorageException("MinIO ASR 临时桶生命周期配置失败: " + bucket, e);
        }
    }

    public String actualBucket(String logical) {
        String safe = StorageBuckets.requireKnown(logical);
        String mapped = bucketNames.get(safe);
        return mapped == null || mapped.isBlank() ? safe : mapped;
    }

    private void ensureBucket(String bucket) {
        try {
            boolean exists = client.bucketExists(BucketExistsArgs.builder().bucket(bucket).build());
            if (!exists) {
                try {
                    client.makeBucket(MakeBucketArgs.builder().bucket(bucket).build());
                    log.info("MinIO 创建私有桶: {}", bucket);
                } catch (Exception createError) {
                    boolean nowExists = client.bucketExists(BucketExistsArgs.builder().bucket(bucket).build());
                    if (!nowExists) {
                        throw createError;
                    }
                }
            }
        } catch (Exception e) {
            throw new StorageException("MinIO 存储桶初始化失败: " + bucket, e);
        }
    }
}
