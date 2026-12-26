package com.ruoyi.knows.rag.retrieve;

/**
 * 知识切片与所属文档的只读视图（回 MySQL 复核后的权威正文与权限元数据）。
 */
public record RagChunkRecord(
        Long chunkId,
        Long docId,
        Long legacyKnowledgeId,
        int chunkIndex,
        String title,
        String content,
        String chunkStatus,
        String chunkDelFlag,
        Long ownerId,
        String isPublic,
        Long careerId,
        String tags,
        String source,
        String docTitle,
        String docStatus,
        String docDelFlag
) {

    /** 有效展示标题：优先切片标题，空则回退文档标题 */
    public String effectiveTitle() {
        if (title != null && !title.isBlank()) {
            return title.trim();
        }
        return docTitle == null ? "" : docTitle.trim();
    }

    /** 兼容旧链路的 knowledgeId：优先映射 legacyKnowledgeId，否则回退 docId */
    public Long effectiveKnowledgeId() {
        return legacyKnowledgeId != null ? legacyKnowledgeId : docId;
    }
}
