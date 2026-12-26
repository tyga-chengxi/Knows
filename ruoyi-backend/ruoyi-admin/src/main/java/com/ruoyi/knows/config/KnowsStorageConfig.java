package com.ruoyi.knows.config;

import com.ruoyi.knows.storage.LocalObjectStorage;
import com.ruoyi.knows.storage.MinioBucketInitializer;
import com.ruoyi.knows.storage.MinioObjectStorage;
import com.ruoyi.knows.storage.ObjectStorage;
import com.ruoyi.knows.storage.StorageBuckets;
import io.minio.MinioClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * M1 对象存储装配：默认 local（零依赖私有目录）；type=minio 时强制校验凭据并初始化私有桶。
 *
 * <p>minio 模式缺少 endpoint / access-key / secret-key 时启动即失败，不静默降级 local。</p>
 */
@Configuration
public class KnowsStorageConfig {

    @Value("${knows.storage.type:local}")
    private String type;

    @Value("${knows.storage.local.root:${user.home}/knows-storage}")
    private String localRoot;

    @Value("${knows.storage.minio.endpoint:http://127.0.0.1:9000}")
    private String minioEndpoint;

    @Value("${knows.storage.minio.access-key:}")
    private String minioAccessKey;

    @Value("${knows.storage.minio.secret-key:}")
    private String minioSecretKey;

    @Value("${knows.storage.minio.region:us-east-1}")
    private String minioRegion;

    @Value("${knows.storage.minio.secure:false}")
    private boolean minioSecure;

    @Value("${knows.storage.minio.buckets.resume:${MINIO_BUCKET_RESUME:knows-resume}}")
    private String resumeBucket;

    @Value("${knows.storage.minio.buckets.knowledge-src:${MINIO_BUCKET_KNOWLEDGE_SRC:knows-knowledge-src}}")
    private String knowledgeBucket;

    @Value("${knows.storage.minio.buckets.export:${MINIO_BUCKET_EXPORT:knows-export}}")
    private String exportBucket;

    @Value("${knows.storage.minio.buckets.asr-temp:${MINIO_BUCKET_ASR_TEMP:knows-asr-temp}}")
    private String asrTempBucket;

    public String type() {
        return type == null || type.isBlank() ? "local" : type.trim().toLowerCase();
    }

    public Map<String, String> minioBucketMap() {
        Map<String, String> map = new LinkedHashMap<>();
        map.put(StorageBuckets.RESUME, defaultValue(resumeBucket, StorageBuckets.RESUME));
        map.put(StorageBuckets.KNOWLEDGE_SRC, defaultValue(knowledgeBucket, StorageBuckets.KNOWLEDGE_SRC));
        map.put(StorageBuckets.EXPORT, defaultValue(exportBucket, StorageBuckets.EXPORT));
        map.put(StorageBuckets.ASR_TEMP, defaultValue(asrTempBucket, StorageBuckets.ASR_TEMP));
        return map;
    }

    @Bean
    @ConditionalOnProperty(name = "knows.storage.type", havingValue = "minio")
    public MinioClient knowsMinioClient() {
        return buildMinioClient();
    }

    @Bean
    @ConditionalOnProperty(name = "knows.storage.type", havingValue = "minio")
    public MinioBucketInitializer minioBucketInitializer(MinioClient knowsMinioClient) {
        return new MinioBucketInitializer(knowsMinioClient, minioBucketMap());
    }

    @Bean
    public ObjectStorage objectStorage(ObjectProvider<MinioClient> minioClientProvider) {
        String mode = type();
        if ("local".equals(mode)) {
            return new LocalObjectStorage(localRoot);
        }
        if ("minio".equals(mode)) {
            MinioClient client = minioClientProvider.getIfAvailable();
            if (client == null) {
                client = buildMinioClient();
            }
            return new MinioObjectStorage(client, minioBucketMap());
        }
        throw new IllegalStateException("未知对象存储类型 knows.storage.type=" + type + "（仅支持 local / minio）");
    }

    private MinioClient buildMinioClient() {
        if (isBlank(minioEndpoint) || isBlank(minioAccessKey) || isBlank(minioSecretKey)) {
            throw new IllegalStateException("knows.storage.type=minio 时必须配置 endpoint/access-key/secret-key 环境变量");
        }
        String endpoint = minioEndpoint.trim();
        if (!endpoint.startsWith("http://") && !endpoint.startsWith("https://")) {
            endpoint = (minioSecure ? "https://" : "http://") + endpoint;
        }
        String region = isBlank(minioRegion) ? "us-east-1" : minioRegion.trim();
        return MinioClient.builder()
                .endpoint(endpoint)
                .credentials(minioAccessKey.trim(), minioSecretKey.trim())
                .region(region)
                .build();
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String defaultValue(String value, String fallback) {
        return isBlank(value) ? fallback : value.trim();
    }
}
