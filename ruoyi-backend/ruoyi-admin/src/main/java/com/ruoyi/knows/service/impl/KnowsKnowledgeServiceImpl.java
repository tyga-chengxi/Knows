package com.ruoyi.knows.service.impl;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.utils.SecurityUtils;
import com.ruoyi.knows.common.KnowsTagPermissionChecker;
import com.ruoyi.knows.common.OwnerAccess;
import com.ruoyi.knows.domain.KnowsCareer;
import com.ruoyi.knows.domain.KnowsKnowledge;
import com.ruoyi.knows.domain.KnowsKnowledgeDocument;
import com.ruoyi.knows.mapper.KnowsCareerMapper;
import com.ruoyi.knows.mapper.KnowsKnowledgeMapper;
import com.ruoyi.knows.rag.ingest.KnowledgeIngestCoordinator;
import com.ruoyi.knows.rag.ingest.RagReconcileTask;
import com.ruoyi.knows.service.IKnowsKnowledgeService;
import com.ruoyi.knows.service.rag.KnowledgeVectorIndexer;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * 知识库服务实现：保留标签位掩码与行级可见性校验，
 * 上传/CRUD 异步切片入库与版本重建按 {@code knows.rag.async-ingest-enabled} 委托 {@link KnowledgeIngestCoordinator}。
 */
@Service
@RequiredArgsConstructor
public class KnowsKnowledgeServiceImpl extends ServiceImpl<KnowsKnowledgeMapper, KnowsKnowledge> implements IKnowsKnowledgeService {

    private static final String TAG_JSON_EXISTS_SQL =
            "SELECT 1 FROM JSON_TABLE(CONCAT('[\"', REPLACE(TRIM(IFNULL(tags, '')), ',', '\",\"'), '\"]'), "
            + "'$[*]' COLUMNS(tag VARCHAR(128) PATH '$')) AS jt WHERE TRIM(jt.tag) <> ''";

    private final KnowsTagPermissionChecker tagPermissionChecker;
    private final KnowledgeVectorIndexer vectorIndexer;
    private final KnowsCareerMapper careerMapper;
    private final KnowledgeIngestCoordinator ingestCoordinator;
    private final RagReconcileTask reconcileTask;

    @Override
    public List<KnowsKnowledge> selectKnowledgeList(KnowsKnowledge knowledge) {
        return list(buildKnowledgeWrapper(knowledge));
    }

    @Override
    public IPage<KnowsKnowledge> pageKnowledge(IPage<KnowsKnowledge> page, KnowsKnowledge knowledge) {
        return page(page, buildKnowledgeWrapper(knowledge));
    }

    private LambdaQueryWrapper<KnowsKnowledge> buildKnowledgeWrapper(KnowsKnowledge knowledge) {
        LambdaQueryWrapper<KnowsKnowledge> wrapper = new LambdaQueryWrapper<>();
        if (!OwnerAccess.isAdmin()) {
            appendTagFilter(wrapper, tagPermissionChecker.queryableTags());
            if (!OwnerAccess.canManagePublic()) {
                Long uid = OwnerAccess.currentUserId();
                wrapper.and(w -> w.eq(KnowsKnowledge::getIsPublic, "1")
                        .or(o -> o.eq(KnowsKnowledge::getUserId, uid)));
                wrapper.eq(KnowsKnowledge::getStatus, "0");
            }
        }
        if (knowledge != null) {
            wrapper.like(StrUtil.isNotBlank(knowledge.getTitle()), KnowsKnowledge::getTitle, knowledge.getTitle());
            if (StrUtil.isNotBlank(knowledge.getTags())) {
                wrapper.apply("FIND_IN_SET({0}, tags)", knowledge.getTags());
            }
            wrapper.eq(StrUtil.isNotBlank(knowledge.getStatus()), KnowsKnowledge::getStatus, knowledge.getStatus());
        }
        return wrapper.orderByDesc(KnowsKnowledge::getCreateTime);
    }

    private void appendTagFilter(LambdaQueryWrapper<KnowsKnowledge> wrapper, Set<String> allowedTags) {
        if (allowedTags == null) {
            return;
        }
        if (allowedTags.isEmpty()) {
            wrapper.apply("NOT EXISTS (" + TAG_JSON_EXISTS_SQL + ")");
            return;
        }
        List<String> tags = new ArrayList<>(allowedTags);
        String placeholders = IntStream.range(0, tags.size())
                .mapToObj(i -> "{" + i + "}")
                .collect(Collectors.joining(","));
        wrapper.apply("NOT EXISTS (" + TAG_JSON_EXISTS_SQL + " AND TRIM(jt.tag) NOT IN (" + placeholders + "))",
                tags.toArray());
    }

    @Override
    public KnowsKnowledge selectKnowledgeById(Long id) {
        KnowsKnowledge knowledge = getById(id);
        if (knowledge == null) {
            return null;
        }
        if (!OwnerAccess.isAdmin()) {
            if (!OwnerAccess.canManagePublic()) {
                boolean visible = "0".equals(knowledge.getStatus())
                        && ("1".equals(knowledge.getIsPublic())
                        || OwnerAccess.currentUserId().equals(knowledge.getUserId()));
                if (!visible) {
                    throw new ServiceException("无权访问该知识条目");
                }
            }
            tagPermissionChecker.check(knowledge.getTags(), KnowsTagPermissionChecker.PERM_QUERY);
        }
        return knowledge;
    }

    @Override
    public int insertKnowledge(KnowsKnowledge knowledge) {
        tagPermissionChecker.check(knowledge.getTags(), KnowsTagPermissionChecker.PERM_ADD);
        if (!OwnerAccess.canManagePublic() && "1".equals(knowledge.getIsPublic())) {
            throw new ServiceException("无权将知识设置为公开");
        }
        knowledge.setUserId(SecurityUtils.getUserId());
        if (!"1".equals(knowledge.getIsPublic())) {
            knowledge.setIsPublic("0");
        }
        int rows = baseMapper.insert(knowledge);
        if (rows > 0) {
            syncIndexAfterWrite(knowledge);
        }
        return rows;
    }

    @Override
    public int updateKnowledge(KnowsKnowledge knowledge) {
        KnowsKnowledge existing = requireExisting(knowledge.getKnowledgeId());
        tagPermissionChecker.check(knowledge.getTags(), KnowsTagPermissionChecker.PERM_EDIT);
        tagPermissionChecker.check(existing.getTags(), KnowsTagPermissionChecker.PERM_EDIT);
        checkManageable(existing);
        String effectivePublic = knowledge.getIsPublic() != null ? knowledge.getIsPublic() : existing.getIsPublic();
        if (!OwnerAccess.canManagePublic() && "1".equals(effectivePublic)) {
            throw new ServiceException("无权将知识设置为公开");
        }
        knowledge.setUserId(existing.getUserId());
        if (knowledge.getIsPublic() == null) {
            knowledge.setIsPublic(existing.getIsPublic());
        }
        int rows = baseMapper.updateById(knowledge);
        if (rows > 0) {
            KnowsKnowledge latest = getById(knowledge.getKnowledgeId());
            syncIndexAfterWrite(latest != null ? latest : knowledge);
        }
        return rows;
    }

    @Override
    public int deleteKnowledgeById(Long id) {
        KnowsKnowledge existing = getById(id);
        if (existing == null) {
            return 0;
        }
        tagPermissionChecker.check(existing.getTags(), KnowsTagPermissionChecker.PERM_DELETE);
        checkManageable(existing);
        int rows = baseMapper.deleteById(id);
        if (rows > 0) {
            vectorIndexer.deleteByKnowledgeId(id);
            if (ingestCoordinator.isAsyncIngestEnabled()) {
                ingestCoordinator.markDeletedAndEnqueue(id);
            }
        }
        return rows;
    }

    @Override
    public int updateKnowledgeStatus(KnowsKnowledge knowledge) {
        KnowsKnowledge existing = requireExisting(knowledge.getKnowledgeId());
        tagPermissionChecker.check(existing.getTags(), KnowsTagPermissionChecker.PERM_EDIT);
        checkManageable(existing);
        KnowsKnowledge updateObj = new KnowsKnowledge();
        updateObj.setKnowledgeId(knowledge.getKnowledgeId());
        updateObj.setStatus(knowledge.getStatus());
        int rows = baseMapper.updateById(updateObj);
        if (rows > 0 && ingestCoordinator.isAsyncIngestEnabled()) {
            KnowsKnowledge latest = getById(knowledge.getKnowledgeId());
            ingestCoordinator.syncStatusChange(latest != null ? latest : updateObj);
        }
        return rows;
    }

    @Override
    public int upload(MultipartFile file, String tags, String sources, String isPublic, Long careerId) {
        return uploadDocument(file, tags, sources, isPublic, careerId).savedLegacyCount();
    }

    @Override
    public KnowledgeIngestCoordinator.UploadIngestResult uploadDocument(
            MultipartFile file, String tags, String sources, String isPublic, Long careerId) {
        tagPermissionChecker.check(tags, KnowsTagPermissionChecker.PERM_UPLOAD);
        if ("1".equals(isPublic) && !OwnerAccess.canManagePublic()) {
            throw new ServiceException("无权将知识设置为公开");
        }
        validateCareerUsable(careerId);
        return ingestCoordinator.uploadOrSyncLegacy(
                file, tags, sources, isPublic, careerId, SecurityUtils.getUserId());
    }

    @Override
    public int reindexVector() {
        if (ingestCoordinator.isAsyncIngestEnabled()) {
            ingestCoordinator.submitReindex(SecurityUtils.getUserId());
            return 1;
        }
        return vectorIndexer.reindexAllActive();
    }

    @Override
    public KnowledgeIngestCoordinator.ReindexSubmitResult submitReindexVector() {
        return ingestCoordinator.submitReindex(SecurityUtils.getUserId());
    }

    @Override
    public IPage<KnowsKnowledgeDocument> pageDocuments(IPage<KnowsKnowledgeDocument> page, String title, String status) {
        return ingestCoordinator.pageDocuments(page, title, status,
                OwnerAccess.currentUserId(), OwnerAccess.isAdmin(), OwnerAccess.canManagePublic());
    }

    @Override
    public KnowsKnowledgeDocument selectDocumentById(Long docId) {
        return ingestCoordinator.getDocumentById(docId,
                OwnerAccess.currentUserId(), OwnerAccess.isAdmin(), OwnerAccess.canManagePublic());
    }

    @Override
    public KnowsKnowledgeDocument retryDocument(Long docId) {
        return ingestCoordinator.retryDocument(docId,
                OwnerAccess.currentUserId(), OwnerAccess.isAdmin(), OwnerAccess.canManagePublic());
    }

    @Override
    public RagReconcileTask.ReconcileReport reconcileRagIndex() {
        return reconcileTask.reconcileNow();
    }

    private void syncIndexAfterWrite(KnowsKnowledge knowledge) {
        if (ingestCoordinator.isAsyncIngestEnabled()) {
            ingestCoordinator.submitSingleSync(knowledge);
        } else {
            vectorIndexer.index(knowledge);
        }
    }

    private KnowsKnowledge requireExisting(Long id) {
        KnowsKnowledge existing = getById(id);
        if (existing == null) {
            throw new ServiceException("知识条目不存在");
        }
        return existing;
    }

    private void validateCareerUsable(Long careerId) {
        if (careerId == null) {
            return;
        }
        KnowsCareer career = careerMapper.selectById(careerId);
        if (career == null) {
            throw new ServiceException("关联职业不存在");
        }
        if (!"0".equals(career.getStatus())) {
            throw new ServiceException("关联职业已停用");
        }
        if (!OwnerAccess.canUse(career.getOwnerType(), career.getOwnerUserId())) {
            throw new ServiceException("无权使用所选职业");
        }
    }

    private void checkManageable(KnowsKnowledge knowledge) {
        boolean own = knowledge.getUserId() != null && knowledge.getUserId().equals(OwnerAccess.currentUserId());
        if (own || ("1".equals(knowledge.getIsPublic()) && OwnerAccess.canManagePublic())) {
            return;
        }
        throw new ServiceException("无权管理该知识条目");
    }
}
