package com.ruoyi.knows.storage;

/**
 * 知识原文对象元数据引用（与 knows_knowledge.source_* 列一一对应）。
 */
public record KnowledgeSourceRef(
        String storageProvider,
        String objectKey,
        String fileName,
        String fileType,
        long fileSize,
        String fileHash
) {

    public String provider() {
        return storageProvider;
    }

    public String key() {
        return objectKey;
    }

    public long size() {
        return fileSize;
    }

    public String sha256() {
        return fileHash;
    }
}
