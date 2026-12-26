package com.ruoyi.knows.m1.storage;

import com.ruoyi.knows.support.AbstractIsolatedDbIT;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

import java.time.Duration;

/**
 * M1 对象存储 L2 隔离库测试基类：仅本子类族额外启动 MinIO 容器，
 * 不拖累既有 12 个 IT（既有 IT 仍走 local 模式）。
 */
public abstract class AbstractM1StorageIT extends AbstractIsolatedDbIT {

    protected static final String MINIO_ACCESS = "knows-it-minio";
    protected static final String MINIO_SECRET = "knows-it-minio-secret-1234";

    protected static final GenericContainer<?> MINIO = new GenericContainer<>(
            DockerImageName.parse("minio/minio:RELEASE.2025-04-22T22-12-26Z"))
            .withExposedPorts(9000)
            .withEnv("MINIO_ROOT_USER", MINIO_ACCESS)
            .withEnv("MINIO_ROOT_PASSWORD", MINIO_SECRET)
            .withCommand("server", "/data")
            .waitingFor(Wait.forHttp("/minio/health/live").forPort(9000)
                    .withStartupTimeout(Duration.ofSeconds(60)));

    private static boolean minioStarted;

    @DynamicPropertySource
    static void registerMinioProperties(DynamicPropertyRegistry registry) {
        startMinio();
        registry.add("knows.storage.type", () -> "minio");
        registry.add("knows.storage.minio.endpoint", AbstractM1StorageIT::minioEndpoint);
        registry.add("knows.storage.minio.access-key", () -> MINIO_ACCESS);
        registry.add("knows.storage.minio.secret-key", () -> MINIO_SECRET);
        registry.add("knows.storage.minio.region", () -> "us-east-1");
        registry.add("knows.storage.minio.secure", () -> "false");
    }

    private static synchronized void startMinio() {
        if (minioStarted) {
            return;
        }
        MINIO.start();
        minioStarted = true;
    }

    protected static String minioEndpoint() {
        return "http://" + MINIO.getHost() + ":" + MINIO.getMappedPort(9000);
    }
}
