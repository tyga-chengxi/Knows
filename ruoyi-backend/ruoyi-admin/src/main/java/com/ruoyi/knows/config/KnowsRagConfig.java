package com.ruoyi.knows.config;

import com.ruoyi.knows.rag.VectorStore;
import com.ruoyi.knows.rag.store.NoopVectorStore;
import com.ruoyi.knows.rag.store.QdrantHttpVectorStore;
import lombok.Data;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * M2 RAG 引擎与 Qdrant 向量库配置（绑定 {@code knows.rag.*}）。
 *
 * <p>默认 {@code knows.rag.qdrant.enabled=false}，装配 {@link NoopVectorStore} 以保障
 * 本地零 Docker 开发与既有测试无外部依赖；开启后装配基于 Spring {@code RestClient} 的
 * {@link QdrantHttpVectorStore}（零 gRPC/protobuf 依赖冲突）。</p>
 */
@Configuration
@ConfigurationProperties(prefix = "knows.rag")
@Data
public class KnowsRagConfig {

    private static final Logger log = LoggerFactory.getLogger(KnowsRagConfig.class);

    public static final int MAX_EMBED_BATCH_SIZE = 32;
    public static final int DEFAULT_EMBED_BATCH_SIZE = 16;
    public static final int DEFAULT_CHUNK_MAX_CHARS = 800;
    public static final int DEFAULT_CHUNK_OVERLAP_CHARS = 120;
    public static final int DEFAULT_VECTOR_DIM = 1024;

    private int candidateLimit = 200;
    private boolean rerankEnabled = true;
    private String rerankModel = "gte-rerank-v2";
    private int rerankTimeoutMs = 800;
    private double denseMinCosine = 0.35d;
    private int rrfK = 60;
    private boolean asyncIngestEnabled = true;
    private String embeddingModel = "text-embedding-v3";
    private String embeddingVersion = "v1";
    private int chunkMaxChars = DEFAULT_CHUNK_MAX_CHARS;
    private int chunkOverlapChars = DEFAULT_CHUNK_OVERLAP_CHARS;
    private int embedBatchSize = DEFAULT_EMBED_BATCH_SIZE;
    private Qdrant qdrant = new Qdrant();

    @Bean
    public VectorStore vectorStore() {
        Qdrant cfg = qdrant == null ? new Qdrant() : qdrant;
        if (!cfg.isEnabled()) {
            log.info("Qdrant 向量库未启用（knows.rag.qdrant.enabled=false），装配 NoopVectorStore");
            return new NoopVectorStore();
        }
        String url = cfg.getUrl();
        if (url == null || url.isBlank()) {
            throw new IllegalStateException("knows.rag.qdrant.enabled=true 时必须配置 knows.rag.qdrant.url");
        }
        log.info("启用 Qdrant HTTP 向量库 url={} alias={} defaultCollection={} dim={}",
                url.trim(), resolvedAlias(), resolvedDefaultCollection(), resolvedVectorDim());
        return new QdrantHttpVectorStore(url.trim(), cfg.getApiKey(), cfg.getTimeoutMs());
    }

    public String resolvedAlias() {
        String alias = qdrant == null ? null : qdrant.getAlias();
        return alias == null || alias.isBlank() ? "knows_chunks_active" : alias.trim();
    }

    public String resolvedDefaultCollection() {
        String coll = qdrant == null ? null : qdrant.getDefaultCollection();
        return coll == null || coll.isBlank() ? "knows_chunks_v1" : coll.trim();
    }

    public int resolvedVectorDim() {
        int dim = qdrant == null ? DEFAULT_VECTOR_DIM : qdrant.getVectorDim();
        return dim > 0 ? dim : DEFAULT_VECTOR_DIM;
    }

    public String resolvedEmbeddingModel() {
        return embeddingModel == null || embeddingModel.isBlank() ? "text-embedding-v3" : embeddingModel.trim();
    }

    public String resolvedEmbeddingVersion() {
        return embeddingVersion == null || embeddingVersion.isBlank() ? "v1" : embeddingVersion.trim();
    }

    public int resolvedEmbedBatchSize() {
        if (embedBatchSize <= 0) {
            return DEFAULT_EMBED_BATCH_SIZE;
        }
        return Math.min(embedBatchSize, MAX_EMBED_BATCH_SIZE);
    }

    public int resolvedChunkMaxChars() {
        return chunkMaxChars > 0 ? chunkMaxChars : DEFAULT_CHUNK_MAX_CHARS;
    }

    public int resolvedChunkOverlapChars() {
        int max = resolvedChunkMaxChars();
        if (chunkOverlapChars < 0) {
            return 0;
        }
        return Math.min(chunkOverlapChars, Math.max(0, max - 1));
    }

    @Data
    public static class Qdrant {
        private boolean enabled = false;
        private String url = "http://127.0.0.1:6333";
        private String apiKey = "";
        private String alias = "knows_chunks_active";
        private String defaultCollection = "knows_chunks_v1";
        private int vectorDim = DEFAULT_VECTOR_DIM;
        private int timeoutMs = 3000;
    }
}
