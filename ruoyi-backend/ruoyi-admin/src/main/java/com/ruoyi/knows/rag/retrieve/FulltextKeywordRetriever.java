package com.ruoyi.knows.rag.retrieve;

import com.ruoyi.knows.rag.VectorSearchHit;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * MySQL 8 FULLTEXT ngram 关键词检索器（大小写无关）。
 *
 * <p>依赖 {@code knows_knowledge_chunk.ft_chunk_content (title, content) WITH PARSER ngram}，
 * 消除旧实现全表 {@code LIKE '%kw%'} 扫描与大小写敏感问题。</p>
 */
@Component
public class FulltextKeywordRetriever {

    /** 传入 MySQL MATCH AGAINST 的最大查询长度（防超长文本拖慢分词器） */
    private static final int MAX_QUERY_CHARS = 500;

    private final RagChunkReadDao readDao;

    public FulltextKeywordRetriever(RagChunkReadDao readDao) {
        this.readDao = readDao;
    }

    /**
     * 执行有界 FULLTEXT ngram 检索。
     *
     * @param query    用户提问文本
     * @param userId   当前用户ID（允许公开或本人）
     * @param careerId 职业方向ID（可空；仅对公开文档预收敛）
     * @param limit    候选条数上限（必须 >0 且 ≤ MAX_CANDIDATE_LIMIT）
     */
    public List<VectorSearchHit> search(String query, Long userId, Long careerId, int limit) {
        if (limit <= 0 || limit > HybridRagEngine.MAX_CANDIDATE_LIMIT) {
            throw new IllegalArgumentException("关键词检索 limit 须在 1~" + HybridRagEngine.MAX_CANDIDATE_LIMIT + " 之间");
        }
        String normalized = normalizeQuery(query);
        if (normalized.isEmpty()) {
            return List.of();
        }
        return readDao.searchChunksByFulltext(normalized, userId, careerId, limit);
    }

    /** 清理控制字符、合并多余空白并截断超长输入（保持中英文大小写由 MySQL utf8mb4_general_ci 统一处理） */
    public static String normalizeQuery(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String cleaned = raw.replaceAll("[\\p{Cntrl}]+", " ").replaceAll("\\s+", " ").trim();
        if (cleaned.length() > MAX_QUERY_CHARS) {
            return cleaned.substring(0, MAX_QUERY_CHARS).trim();
        }
        return cleaned;
    }
}
