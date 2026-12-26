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
import com.ruoyi.knows.mapper.KnowsCareerMapper;
import com.ruoyi.knows.mapper.KnowsKnowledgeMapper;
import com.ruoyi.knows.service.IKnowsKnowledgeService;
import com.ruoyi.knows.service.rag.KnowledgeVectorIndexer;
import com.ruoyi.knows.storage.KnowledgeSourceRef;
import com.ruoyi.knows.storage.KnowledgeSourceStorage;
import com.ruoyi.knows.utils.DocumentParser;
import com.ruoyi.knows.utils.TextChunker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

@Service
public class KnowsKnowledgeServiceImpl extends ServiceImpl<KnowsKnowledgeMapper, KnowsKnowledge> implements IKnowsKnowledgeService {

    private static final Logger log = LoggerFactory.getLogger(KnowsKnowledgeServiceImpl.class);

    private final KnowsTagPermissionChecker tagPermissionChecker;
    private final KnowledgeVectorIndexer vectorIndexer;
    private final KnowsCareerMapper careerMapper;
    private final KnowledgeSourceStorage sourceStorage;
    private final TransactionTemplate transactionTemplate;

    public KnowsKnowledgeServiceImpl(KnowsTagPermissionChecker tagPermissionChecker,
                                     KnowledgeVectorIndexer vectorIndexer,
                                     KnowsCareerMapper careerMapper,
                                     KnowledgeSourceStorage sourceStorage,
                                     PlatformTransactionManager transactionManager) {
        this.tagPermissionChecker = tagPermissionChecker;
        this.vectorIndexer = vectorIndexer;
        this.careerMapper = careerMapper;
        this.sourceStorage = sourceStorage;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    @Override
    public List<KnowsKnowledge> selectKnowledgeList(KnowsKnowledge knowledge) {
        return list(buildKnowledgeWrapper(knowledge));
    }

    @Override
    public IPage<KnowsKnowledge> pageKnowledge(IPage<KnowsKnowledge> page, KnowsKnowledge knowledge) {
        return page(page, buildKnowledgeWrapper(knowledge));
    }

    /** 知识库查询条件（行级过滤 + 标签查位约束 + 标题/标签/状态），列表与分页共用 */
    private LambdaQueryWrapper<KnowsKnowledge> buildKnowledgeWrapper(KnowsKnowledge knowledge) {
        LambdaQueryWrapper<KnowsKnowledge> wrapper = new LambdaQueryWrapper<>();
        if (!OwnerAccess.isAdmin()) {
            // 非 admin 先叠加标签查位约束：行内全部非空标签必须在可查询标签集合内
            appendTagFilter(wrapper, tagPermissionChecker.queryableTags());
            if (!OwnerAccess.canManagePublic()) {
                Long uid = OwnerAccess.currentUserId();
                wrapper.and(w -> w.eq(KnowsKnowledge::getIsPublic, "1")
                        .or(o -> o.eq(KnowsKnowledge::getUserId, uid)));
                wrapper.eq(KnowsKnowledge::getStatus, "0");
            }
        }
        if (knowledge != null) {
            if (StrUtil.isNotBlank(knowledge.getTitle())) {
                wrapper.like(KnowsKnowledge::getTitle, knowledge.getTitle());
            }
            if (StrUtil.isNotBlank(knowledge.getTags())) {
                wrapper.apply("FIND_IN_SET({0}, tags)", knowledge.getTags());
            }
            if (StrUtil.isNotBlank(knowledge.getStatus())) {
                wrapper.eq(KnowsKnowledge::getStatus, knowledge.getStatus());
            }
        }
        wrapper.orderByDesc(KnowsKnowledge::getCreateTime);
        return wrapper;
    }

    /**
     * 标签查位约束（MySQL 8 JSON_TABLE 拆逗号标签）：
     * allowedTags == null：admin 不限；为空：仅允许无标签行；其余：行内全部非空标签需都在集合内。
     */
    private void appendTagFilter(LambdaQueryWrapper<KnowsKnowledge> wrapper, Set<String> allowedTags) {
        if (allowedTags == null) {
            return;
        }
        String existsSql = "SELECT 1 FROM JSON_TABLE(CONCAT('[\"', REPLACE(TRIM(IFNULL(tags, '')), ',', '\",\"'), '\"]'), "
                + "'$[*]' COLUMNS(tag VARCHAR(128) PATH '$')) AS jt WHERE TRIM(jt.tag) <> ''";
        if (allowedTags.isEmpty()) {
            wrapper.apply("NOT EXISTS (" + existsSql + ")");
            return;
        }
        List<String> tags = new ArrayList<>(allowedTags);
        StringBuilder placeholders = new StringBuilder();
        for (int i = 0; i < tags.size(); i++) {
            if (i > 0) {
                placeholders.append(",");
            }
            placeholders.append("{").append(i).append("}");
        }
        wrapper.apply("NOT EXISTS (" + existsSql + " AND TRIM(jt.tag) NOT IN (" + placeholders + "))",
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
            vectorIndexer.index(knowledge);
        }
        return rows;
    }

    @Override
    public int updateKnowledge(KnowsKnowledge knowledge) {
        KnowsKnowledge existing = getById(knowledge.getKnowledgeId());
        if (existing == null) {
            throw new ServiceException("知识条目不存在");
        }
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
            vectorIndexer.index(latest != null ? latest : knowledge);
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
        }
        return rows;
    }

    @Override
    public int updateKnowledgeStatus(KnowsKnowledge knowledge) {
        KnowsKnowledge existing = getById(knowledge.getKnowledgeId());
        if (existing == null) {
            throw new ServiceException("知识条目不存在");
        }
        tagPermissionChecker.check(existing.getTags(), KnowsTagPermissionChecker.PERM_EDIT);
        checkManageable(existing);
        KnowsKnowledge updateObj = new KnowsKnowledge();
        updateObj.setKnowledgeId(knowledge.getKnowledgeId());
        updateObj.setStatus(knowledge.getStatus());
        return baseMapper.updateById(updateObj);
    }

    @Override
    public int upload(MultipartFile file, String tags, String sources, String isPublic, Long careerId) {
        // 资源权限第3层：上传需具备全部标签的「16上传」位；无标签仅公共数据管理员可写
        tagPermissionChecker.check(tags, KnowsTagPermissionChecker.PERM_UPLOAD);
        if ("1".equals(isPublic) && !OwnerAccess.canManagePublic()) {
            throw new ServiceException("无权将知识设置为公开");
        }
        if (careerId != null) {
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
        Long uid = SecurityUtils.getUserId();
        String pub = "1".equals(isPublic) ? "1" : "0";
        // ① 魔数校验（进对象存储前）→ 解析 + 分片在事务外执行；格式异常不落任何半成品
        final KnowledgeSourceStorage.ValidatedSource validated;
        final List<String> chunks;
        try {
            validated = sourceStorage.validate(file);
            chunks = TextChunker.chunk(DocumentParser.parse(file));
        } catch (Exception e) {
            throw new ServiceException("上传文件解析失败: " + e.getMessage());
        }
        if (chunks.isEmpty()) {
            return 0;
        }
        // ② 原文落 knows-knowledge-src 私有桶；入库失败补偿删除对象
        final KnowledgeSourceRef ref = sourceStorage.store(
                validated.content(), validated.fileName(), validated.ext());
        final List<KnowsKnowledge> inserted;
        try {
            inserted = transactionTemplate.execute(status -> {
                List<KnowsKnowledge> saved = new ArrayList<>(chunks.size());
                for (int i = 0; i < chunks.size(); i++) {
                    KnowsKnowledge record = new KnowsKnowledge();
                    record.setTitle(chunks.size() > 1 ? validated.fileName() + "_" + (i + 1) : validated.fileName());
                    record.setContent(chunks.get(i));
                    record.setTags(tags);
                    record.setSource(sources != null ? sources : validated.fileName());
                    record.setStatus("0");
                    record.setUserId(uid);
                    record.setIsPublic(pub);
                    record.setCareerId(careerId);
                    sourceStorage.applyMetadata(record, ref);
                    baseMapper.insert(record);
                    saved.add(record);
                }
                return saved;
            });
        } catch (RuntimeException e) {
            sourceStorage.deleteQuietly(ref);
            log.warn("知识原文入库失败已补偿删除对象 key={}: {}", ref.objectKey(), e.getMessage());
            throw e;
        }
        if (inserted == null) {
            sourceStorage.deleteQuietly(ref);
            return 0;
        }
        // ③ 事务提交后再逐块建向量（向量失败吞错不影响入库）
        for (KnowsKnowledge record : inserted) {
            vectorIndexer.index(record);
        }
        return inserted.size();
    }

    @Override
    public int reindexVector() {
        return vectorIndexer.reindexAllActive();
    }

    /** 归属校验（管理权）：本人知识本人可管；公共知识 admin/知识管理员角色可管 */
    private void checkManageable(KnowsKnowledge knowledge) {
        if (knowledge.getUserId() != null && knowledge.getUserId().equals(OwnerAccess.currentUserId())) {
            return;
        }
        if ("1".equals(knowledge.getIsPublic()) && OwnerAccess.canManagePublic()) {
            return;
        }
        throw new ServiceException("无权管理该知识条目");
    }
}
