package com.ruoyi.knows.m2.rag;

import com.ruoyi.knows.m1.queue.AbstractM1QueueIT;
import com.ruoyi.knows.rag.VectorStore;
import com.ruoyi.knows.rag.store.RagCollectionManager;
import com.ruoyi.knows.service.rag.VectorCodec;
import org.mockito.Mockito;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * M2 RAG 隔离库集成测试基类：
 * 继承 {@link AbstractM1QueueIT}（复用 MySQL 8 + Redis 7 容器与单步队列驱动），
 * 额外静态启动 {@code qdrant/qdrant:v1.13.2} 容器（端口 6333，健康检查 /readyz），
 * 仅在 M2 RAG 测试类族开启 {@code knows.rag.qdrant.enabled=true}，不拖累既有 19 个 IT。
 */
public abstract class AbstractM2RagIT extends AbstractM1QueueIT {

    protected static final int QDRANT_HTTP_PORT = 6333;
    protected static final int TEST_VECTOR_DIM = 1024;

    protected static final GenericContainer<?> QDRANT = new GenericContainer<>(
            DockerImageName.parse("qdrant/qdrant:v1.13.2"))
            .withExposedPorts(QDRANT_HTTP_PORT)
            .waitingFor(Wait.forHttp("/readyz").forPort(QDRANT_HTTP_PORT)
                    .withStartupTimeout(Duration.ofSeconds(60)));

    private static boolean qdrantStarted;

    @Autowired
    protected VectorStore vectorStore;

    @Autowired
    protected RagCollectionManager collectionManager;

    @Autowired
    protected EmbeddingModel embeddingModel;

    @DynamicPropertySource
    static void registerQdrantProperties(DynamicPropertyRegistry registry) {
        startQdrant();
        registry.add("knows.rag.qdrant.enabled", () -> "true");
        registry.add("knows.rag.qdrant.url", AbstractM2RagIT::qdrantUrl);
        registry.add("knows.rag.qdrant.api-key", () -> "");
        registry.add("knows.rag.qdrant.alias", () -> "knows_chunks_active");
        registry.add("knows.rag.qdrant.default-collection", () -> "knows_chunks_v1");
        registry.add("knows.rag.qdrant.vector-dim", () -> String.valueOf(TEST_VECTOR_DIM));
        registry.add("knows.rag.async-ingest-enabled", () -> "true");
        registry.add("knows.rag.rerank-enabled", () -> "false");
    }

    private static synchronized void startQdrant() {
        if (qdrantStarted) {
            return;
        }
        QDRANT.start();
        qdrantStarted = true;
    }

    protected static String qdrantUrl() {
        return "http://" + QDRANT.getHost() + ":" + QDRANT.getMappedPort(QDRANT_HTTP_PORT);
    }

    /** 为隔离测试提供零网络确定性 1024 维归一化向量替身（同主题文本余弦相似度高，无关文本正交） */
    protected void stubDeterministicEmbedding() {
        Mockito.reset(embeddingModel);
        Mockito.when(embeddingModel.embed(Mockito.anyList())).thenAnswer(inv -> {
            List<String> texts = inv.getArgument(0);
            List<float[]> out = new ArrayList<>(texts.size());
            for (String text : texts) {
                out.add(deterministicVector(text));
            }
            return out;
        });
        Mockito.when(embeddingModel.embed(Mockito.anyString())).thenAnswer(inv -> {
            String text = inv.getArgument(0);
            return deterministicVector(text);
        });
    }

    /** 基于关键词桶 + 字节 n-gram 哈希生成 1024 维归一化向量，零真实模型调用 */
    protected static float[] deterministicVector(String text) {
        float[] vec = new float[TEST_VECTOR_DIM];
        String safe = text == null ? "" : text.toLowerCase();
        if (safe.contains("mvcc") || safe.contains("innodb") || safe.contains("索引")) {
            vec[0] += 8.0f;
            vec[1] += 4.0f;
        }
        if (safe.contains("redis") || safe.contains("持久化") || safe.contains("aof")) {
            vec[2] += 8.0f;
            vec[3] += 4.0f;
        }
        if (safe.contains("jvm") || safe.contains("gc") || safe.contains("垃圾回收")) {
            vec[4] += 8.0f;
            vec[5] += 4.0f;
        }
        if (safe.contains("绝密") || safe.contains("薪资") || safe.contains("private-secret")) {
            vec[6] += 8.0f;
            vec[7] += 4.0f;
        }
        byte[] bytes = safe.getBytes(StandardCharsets.UTF_8);
        for (int i = 0; i < bytes.length; i++) {
            int bucket = 16 + (Math.abs(bytes[i] * 31 + (i + 1 < bytes.length ? bytes[i + 1] : 0)) % (TEST_VECTOR_DIM - 16));
            vec[bucket] += 0.2f;
        }
        if (bytes.length == 0) {
            vec[TEST_VECTOR_DIM - 1] = 1.0f;
        }
        return VectorCodec.normalize(vec);
    }
}
