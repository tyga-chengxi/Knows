package com.ruoyi.knows.rag.retrieve;

import com.ruoyi.common.utils.StringUtils;
import com.ruoyi.knows.common.KnowsTagPermissionChecker;
import com.ruoyi.knows.rag.VectorSearchHit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * RAG 检索专用只读 DAO（基于 JdbcTemplate）：
 * 仅读取 knows_knowledge_chunk / knows_knowledge_document / knows_rag_collection_state /
 * knows_permission_resource / sys_user_role 与兼容期只读 knows_knowledge，
 * 与入库切片（G3）的 MyBatis Mapper 物理隔离。
 */
@Repository
public class RagChunkReadDao {

    private static final Logger log = LoggerFactory.getLogger(RagChunkReadDao.class);

    private static final int MAX_PREFILTER_KEYWORDS = 5;

    private final JdbcTemplate jdbcTemplate;

    public RagChunkReadDao(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * MySQL 8 FULLTEXT ngram 关键词检索（大小写不敏感，utf8mb4_general_ci）。
     * SQL 侧同时做 READY 状态、公开/本人归属与职业预收敛；结果后续仍需经 KnowledgeVisibilityFilter 二次复核。
     */
    public List<VectorSearchHit> searchChunksByFulltext(String query, Long userId, Long careerId, int limit) {
        if (StringUtils.isBlank(query) || limit <= 0) {
            return List.of();
        }
        StringBuilder sql = new StringBuilder(
                "SELECT c.chunk_id, MATCH(c.title, c.content) AGAINST (? IN NATURAL LANGUAGE MODE) AS ft_score "
                        + "FROM knows_knowledge_chunk c "
                        + "INNER JOIN knows_knowledge_document d ON c.doc_id = d.doc_id "
                        + "WHERE c.del_flag = '0' AND d.del_flag = '0' "
                        + "AND c.status = 'READY' AND d.status = 'READY' ");
        List<Object> params = new ArrayList<>(6);
        params.add(query);
        appendDocumentScope(sql, params, userId, careerId);
        sql.append("AND MATCH(c.title, c.content) AGAINST (? IN NATURAL LANGUAGE MODE) > 0 ")
                .append("ORDER BY ft_score DESC, c.chunk_id DESC LIMIT ?");
        params.add(query);
        params.add(limit);

        return jdbcTemplate.query(sql.toString(), (rs, rowNum) -> new VectorSearchHit(
                rs.getLong("chunk_id"),
                rs.getDouble("ft_score"),
                VectorSearchHit.SOURCE_KEYWORD
        ), params.toArray());
    }

    /**
     * 按 chunkId 批量回表读取权威正文与文档权限元数据（用于二次权限复核，不做状态预过滤，
     * 由 KnowledgeVisibilityFilter 显式逐项判定并记录被拦截 ID 审计日志）。
     */
    public Map<Long, RagChunkRecord> findChunksWithDocByIds(Collection<Long> chunkIds) {
        if (chunkIds == null || chunkIds.isEmpty()) {
            return Map.of();
        }
        List<Long> ids = new ArrayList<>(new LinkedHashSet<>(chunkIds));
        String placeholders = String.join(",", Collections.nCopies(ids.size(), "?"));
        String sql = "SELECT c.chunk_id, c.doc_id, c.legacy_knowledge_id, c.chunk_index, "
                + "c.title AS chunk_title, c.content, c.status AS chunk_status, c.del_flag AS chunk_del_flag, "
                + "d.owner_id, d.is_public, d.career_id, d.tags, d.source, "
                + "d.title AS doc_title, d.status AS doc_status, d.del_flag AS doc_del_flag "
                + "FROM knows_knowledge_chunk c "
                + "INNER JOIN knows_knowledge_document d ON c.doc_id = d.doc_id "
                + "WHERE c.chunk_id IN (" + placeholders + ")";

        Map<Long, RagChunkRecord> result = new LinkedHashMap<>(ids.size());
        jdbcTemplate.query(sql, (ResultSet rs) -> {
            RagChunkRecord rec = mapChunkRecord(rs);
            result.put(rec.chunkId(), rec);
        }, ids.toArray());
        return result;
    }

    /**
     * 查询指定用户可读取（含 PERM_QUERY 位）的知识标签集合，不依赖 ThreadLocal/SecurityUtils，
     * 供异步 Worker 与离线评测使用。超级管理员（userId=1）返回 null 表示标签不限。
     */
    public Set<String> findQueryableTagsByUserId(Long userId) {
        if (userId == null) {
            return Set.of();
        }
        if (userId == 1L) {
            return null;
        }
        String sql = "SELECT p.resource_tag, p.permission "
                + "FROM knows_permission_resource p "
                + "INNER JOIN sys_user_role ur ON p.role_id = ur.role_id "
                + "INNER JOIN sys_role r ON r.role_id = ur.role_id "
                + "WHERE ur.user_id = ? AND r.status = '0' AND r.del_flag = '0'";
        Map<String, Integer> permByTag = new HashMap<>();
        jdbcTemplate.query(sql, rs -> {
            String tag = rs.getString("resource_tag");
            int perm = rs.getInt("permission");
            if (StringUtils.isNotBlank(tag)) {
                permByTag.merge(tag.trim(), perm, (a, b) -> a | b);
            }
        }, userId);

        Set<String> allowed = new HashSet<>();
        for (Map.Entry<String, Integer> entry : permByTag.entrySet()) {
            if ((entry.getValue() & KnowsTagPermissionChecker.PERM_QUERY) != 0) {
                allowed.add(entry.getKey());
            }
        }
        return allowed;
    }

    /** 读取当前激活集合状态（集合名与向量模型，异常时返回 null 由调用方兜底配置） */
    public ActiveCollectionInfo findActiveCollection(String aliasName) {
        if (StringUtils.isBlank(aliasName)) {
            return null;
        }
        try {
            List<ActiveCollectionInfo> list = jdbcTemplate.query(
                    "SELECT collection_name, embedding_model FROM knows_rag_collection_state "
                            + "WHERE alias_name = ? AND is_active = 1 LIMIT 1",
                    (rs, rowNum) -> new ActiveCollectionInfo(
                            rs.getString("collection_name"),
                            rs.getString("embedding_model")
                    ),
                    aliasName
            );
            return list.isEmpty() ? null : list.get(0);
        } catch (Exception e) {
            log.debug("读取 knows_rag_collection_state 失败，回退默认配置: {}", e.getMessage());
            return null;
        }
    }

    /**
     * 兼容模式（qdrant.enabled=false 且新切片表无命中时）对旧 knows_knowledge 表的有界关键词检索。
     * 严禁全表无上限扫描，强制施加 LIMIT、归属/职业/启用状态过滤，返回结构统一为 RagChunkRecord。
     */
    public List<RagChunkRecord> searchLegacyKnowledge(List<String> keywords, Long userId, Long careerId, int limit) {
        if (keywords == null || keywords.isEmpty() || limit <= 0) {
            return List.of();
        }
        List<String> usable = keywords.stream()
                .filter(StringUtils::isNotBlank)
                .map(k -> k.replace("%", "").replace("_", "").trim())
                .filter(StringUtils::isNotBlank)
                .distinct()
                .limit(MAX_PREFILTER_KEYWORDS)
                .toList();
        if (usable.isEmpty()) {
            return List.of();
        }

        StringBuilder sql = new StringBuilder(
                "SELECT knowledge_id, title, content, tags, source, user_id, is_public, career_id, status, del_flag "
                        + "FROM knows_knowledge WHERE del_flag = '0' AND status = '0' ");
        List<Object> params = new ArrayList<>();
        if (userId != null && careerId != null) {
            sql.append("AND (user_id = ? OR (is_public = '1' AND (career_id IS NULL OR career_id = ?))) ");
            params.add(userId);
            params.add(careerId);
        } else if (userId != null) {
            sql.append("AND (user_id = ? OR is_public = '1') ");
            params.add(userId);
        } else if (careerId != null) {
            sql.append("AND (is_public = '1' AND (career_id IS NULL OR career_id = ?)) ");
            params.add(careerId);
        } else {
            sql.append("AND is_public = '1' ");
        }

        sql.append("AND (");
        for (int i = 0; i < usable.size(); i++) {
            if (i > 0) {
                sql.append(" OR ");
            }
            sql.append("(LOWER(title) LIKE ? OR LOWER(content) LIKE ? OR LOWER(tags) LIKE ?)");
            String pattern = "%" + usable.get(i).toLowerCase() + "%";
            params.add(pattern);
            params.add(pattern);
            params.add(pattern);
        }
        sql.append(") ORDER BY knowledge_id DESC LIMIT ?");
        params.add(limit);

        return jdbcTemplate.query(sql.toString(), (rs, rowNum) -> {
            long kid = rs.getLong("knowledge_id");
            Long cid = rs.getObject("career_id") == null ? null : rs.getLong("career_id");
            Long uid = rs.getObject("user_id") == null ? null : rs.getLong("user_id");
            String title = rs.getString("title");
            return new RagChunkRecord(
                    kid, kid, kid, 0,
                    title, rs.getString("content"),
                    "READY", rs.getString("del_flag"),
                    uid, rs.getString("is_public"), cid,
                    rs.getString("tags"), rs.getString("source"),
                    title, "READY", rs.getString("del_flag")
            );
        }, params.toArray());
    }

    private void appendDocumentScope(StringBuilder sql, List<Object> params, Long userId, Long careerId) {
        if (userId != null && careerId != null) {
            sql.append("AND (d.owner_id = ? OR (d.is_public = '1' AND (d.career_id IS NULL OR d.career_id = ?))) ");
            params.add(userId);
            params.add(careerId);
        } else if (userId != null) {
            sql.append("AND (d.owner_id = ? OR d.is_public = '1') ");
            params.add(userId);
        } else if (careerId != null) {
            sql.append("AND (d.is_public = '1' AND (d.career_id IS NULL OR d.career_id = ?)) ");
            params.add(careerId);
        } else {
            sql.append("AND d.is_public = '1' ");
        }
    }

    private RagChunkRecord mapChunkRecord(ResultSet rs) throws SQLException {
        Long legacyId = rs.getObject("legacy_knowledge_id") == null ? null : rs.getLong("legacy_knowledge_id");
        Long ownerId = rs.getObject("owner_id") == null ? null : rs.getLong("owner_id");
        Long careerId = rs.getObject("career_id") == null ? null : rs.getLong("career_id");
        return new RagChunkRecord(
                rs.getLong("chunk_id"),
                rs.getLong("doc_id"),
                legacyId,
                rs.getInt("chunk_index"),
                rs.getString("chunk_title"),
                rs.getString("content"),
                rs.getString("chunk_status"),
                rs.getString("chunk_del_flag"),
                ownerId,
                rs.getString("is_public"),
                careerId,
                rs.getString("tags"),
                rs.getString("source"),
                rs.getString("doc_title"),
                rs.getString("doc_status"),
                rs.getString("doc_del_flag")
        );
    }

    /** 当前激活 Qdrant 集合摘要 */
    public record ActiveCollectionInfo(String collectionName, String embeddingModel) {
    }
}
