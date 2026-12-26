package com.ruoyi.knows.rag.retrieve;

import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.common.utils.SecurityUtils;
import com.ruoyi.common.utils.StringUtils;
import com.ruoyi.knows.common.KnowsTagPermissionChecker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/**
 * RAG 回表二次权限复核器（fail-closed，业务铁则 5 & 8）。
 *
 * <p>对 Qdrant/FULLTEXT 召回的 {@code chunkId} 列表回查 MySQL，强制校验：
 * {@code doc.status=READY & doc.del_flag=0 & chunk.status=READY & chunk.del_flag=0
 * & (公开 or 本人) & 职业预收敛 & KnowsTagPermissionChecker 标签位掩码}。
 * 任何被过滤的 ID 均记入审计日志与累计计数，绝不进入重排或 Prompt。</p>
 */
@Component
public class KnowledgeVisibilityFilter {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeVisibilityFilter.class);

    public static final String STATUS_READY = "READY";
    public static final String DEL_FLAG_ACTIVE = "0";
    public static final String FLAG_PUBLIC = "1";

    /** 进程级越权/失效拦截累计计数（供运维日志与告警对账，正常应为 0） */
    private static final AtomicLong FILTERED_TOTAL = new AtomicLong(0);

    private final RagChunkReadDao readDao;
    private final KnowsTagPermissionChecker tagPermissionChecker;

    public KnowledgeVisibilityFilter(RagChunkReadDao readDao,
                                     KnowsTagPermissionChecker tagPermissionChecker) {
        this.readDao = readDao;
        this.tagPermissionChecker = tagPermissionChecker;
    }

    /**
     * 回 MySQL 二次权限复核并水化权威正文（保留原排名顺序，自动去重）。
     */
    public VisibilityFilterResult filterAndHydrate(List<Long> orderedChunkIds, Long userId, Long careerId) {
        if (orderedChunkIds == null || orderedChunkIds.isEmpty()) {
            return VisibilityFilterResult.empty();
        }
        Map<Long, RagChunkRecord> dbRecords = readDao.findChunksWithDocByIds(orderedChunkIds);
        Set<String> allowedTags = resolveQueryableTags(userId);
        VisibilityFilterResult result = filterLoaded(orderedChunkIds, dbRecords, userId, careerId, allowedTags);
        if (!result.filteredChunkIds().isEmpty()) {
            long total = FILTERED_TOTAL.addAndGet(result.filteredChunkIds().size());
            log.warn("[RAG_VISIBILITY_AUDIT] rag_visibility_filtered_total={} filteredCount={} userId={} careerId={} filteredChunkIds={}",
                    total, result.filteredChunkIds().size(), userId, careerId, result.filteredChunkIds());
        }
        return result;
    }

    /**
     * 兼容期对 legacy {@code knows_knowledge} 候选执行同口径标签位掩码与可见性复核。
     */
    public List<RagChunkRecord> filterLegacyRecords(List<RagChunkRecord> records, Long userId, Long careerId) {
        if (records == null || records.isEmpty()) {
            return List.of();
        }
        Set<String> allowedTags = resolveQueryableTags(userId);
        List<RagChunkRecord> allowed = new ArrayList<>(records.size());
        List<Long> filteredIds = new ArrayList<>();
        for (RagChunkRecord rec : records) {
            if (isVisible(rec, userId, careerId, allowedTags)) {
                allowed.add(rec);
            } else if (rec != null && rec.chunkId() != null) {
                filteredIds.add(rec.chunkId());
            }
        }
        if (!filteredIds.isEmpty()) {
            long total = FILTERED_TOTAL.addAndGet(filteredIds.size());
            log.warn("[RAG_VISIBILITY_AUDIT] legacy rag_visibility_filtered_total={} filteredCount={} userId={} careerId={} filteredIds={}",
                    total, filteredIds.size(), userId, careerId, filteredIds);
        }
        return List.copyOf(allowed);
    }

    /**
     * 纯逻辑复核入口（零 DB/零 SecurityContext，便于 L1 完整覆盖全部越权与失效分支）。
     *
     * @param allowedTags {@code null} 表示超管不限标签；空集表示无任何标签可读（无标签文档仍可读）
     */
    public static VisibilityFilterResult filterLoaded(List<Long> orderedChunkIds,
                                                      Map<Long, RagChunkRecord> dbRecords,
                                                      Long userId,
                                                      Long careerId,
                                                      Set<String> allowedTags) {
        if (orderedChunkIds == null || orderedChunkIds.isEmpty()) {
            return VisibilityFilterResult.empty();
        }
        Map<Long, RagChunkRecord> records = dbRecords == null ? Map.of() : dbRecords;
        Set<Long> seen = new LinkedHashSet<>();
        List<RagChunkRecord> allowed = new ArrayList<>();
        List<Long> filteredIds = new ArrayList<>();

        for (Long chunkId : orderedChunkIds) {
            if (chunkId == null || !seen.add(chunkId)) {
                continue;
            }
            RagChunkRecord rec = records.get(chunkId);
            if (isVisible(rec, userId, careerId, allowedTags)) {
                allowed.add(rec);
            } else {
                filteredIds.add(chunkId);
            }
        }
        return new VisibilityFilterResult(List.copyOf(allowed), List.copyOf(filteredIds));
    }

    /** 单条切片全维度可见性判定（任一条件不满足即 fail-closed 拒绝） */
    public static boolean isVisible(RagChunkRecord rec, Long userId, Long careerId, Set<String> allowedTags) {
        if (rec == null) {
            return false;
        }
        if (!STATUS_READY.equalsIgnoreCase(rec.docStatus()) || !DEL_FLAG_ACTIVE.equals(rec.docDelFlag())) {
            return false;
        }
        if (!STATUS_READY.equalsIgnoreCase(rec.chunkStatus()) || !DEL_FLAG_ACTIVE.equals(rec.chunkDelFlag())) {
            return false;
        }
        boolean isOwner = userId != null && userId.equals(rec.ownerId());
        boolean isPublic = FLAG_PUBLIC.equals(rec.isPublic());
        if (!isOwner && !isPublic) {
            return false;
        }
        // 职业预收敛：本人知识不受职业过滤；公开知识仅当未挂职业或匹配当前职业时放行
        if (!isOwner && careerId != null && rec.careerId() != null && !careerId.equals(rec.careerId())) {
            return false;
        }
        return isTagsAllowed(rec.tags(), allowedTags);
    }

    /** 标签位掩码判定：无标签放行读；超管（allowedTags==null）全放行；有标签须全部命中可查集合 */
    public static boolean isTagsAllowed(String tags, Set<String> allowedTags) {
        if (StringUtils.isBlank(tags)) {
            return true;
        }
        if (allowedTags == null) {
            return true;
        }
        for (String raw : tags.split(",")) {
            String tag = raw.trim();
            if (!tag.isEmpty() && !allowedTags.contains(tag)) {
                return false;
            }
        }
        return true;
    }

    /**
     * 解析目标用户的可查标签集合：
     * 若当前线程 SecurityContext 正好属于目标用户则直接走 {@link KnowsTagPermissionChecker#queryableTags()}；
     * 异步 Worker 线程或无安全上下文时按 userId 回库读取（遵守铁则 6，不依赖 ThreadLocal）。
     */
    private Set<String> resolveQueryableTags(Long userId) {
        if (userId == null) {
            return Set.of();
        }
        if (tagPermissionChecker != null && matchesCurrentLoginUser(userId)) {
            return tagPermissionChecker.queryableTags();
        }
        return readDao.findQueryableTagsByUserId(userId);
    }

    private boolean matchesCurrentLoginUser(Long userId) {
        try {
            LoginUser loginUser = SecurityUtils.getLoginUser();
            return loginUser != null && userId.equals(loginUser.getUserId());
        } catch (Exception e) {
            return false;
        }
    }

    public static long totalFilteredAuditCount() {
        return FILTERED_TOTAL.get();
    }

    /** 二次复核结果：保留的权威切片列表 + 被拦截的 chunkId 列表 */
    public record VisibilityFilterResult(List<RagChunkRecord> allowed, List<Long> filteredChunkIds) {
        public static VisibilityFilterResult empty() {
            return new VisibilityFilterResult(List.of(), List.of());
        }

        public int filteredCount() {
            return filteredChunkIds.size();
        }
    }
}
