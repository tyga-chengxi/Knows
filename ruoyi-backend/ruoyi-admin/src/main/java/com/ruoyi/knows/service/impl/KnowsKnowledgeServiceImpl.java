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
import com.ruoyi.knows.utils.DocumentParser;
import com.ruoyi.knows.utils.TextChunker;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

@Service
public class KnowsKnowledgeServiceImpl extends ServiceImpl<KnowsKnowledgeMapper, KnowsKnowledge> implements IKnowsKnowledgeService {

    private final KnowsTagPermissionChecker tagPermissionChecker;
    private final KnowledgeVectorIndexer vectorIndexer;
    private final KnowsCareerMapper careerMapper;
    /** 编程式事务模板：多块上传统一事务，任一块失败整体回滚（依赖 DruidConfig @Primary 默认事务管理器） */
    private final TransactionTemplate transactionTemplate;

    public KnowsKnowledgeServiceImpl(KnowsTagPermissionChecker tagPermissionChecker,
                                     KnowledgeVectorIndexer vectorIndexer,
                                     KnowsCareerMapper careerMapper,
                                     PlatformTransactionManager transactionManager) {
        this.tagPermissionChecker = tagPermissionChecker;
        this.vectorIndexer = vectorIndexer;
        this.careerMapper = careerMapper;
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
            // 非公共数据管理员再叠加行级「公开 or 本人」+ 启用状态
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
     * - allowedTags == null：admin 不限，不追加条件；
     * - allowedTags 为空：仅允许无标签（tags 为空/空串/全空标签）的行；
     * - 其余：任一行内非空标签不在 allowedTags 中即排除整行（多标签需全部可查）。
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
            // 有标签需具备全部标签的「1查」位；无标签读放行（沿用行级可见性）
            tagPermissionChecker.check(knowledge.getTags(), KnowsTagPermissionChecker.PERM_QUERY);
        }
        return knowledge;
    }

    @Override
    public int insertKnowledge(KnowsKnowledge knowledge) {
        // 资源权限第3层：新增需具备全部标签的「2增」位；无标签仅公共数据管理员可写
        tagPermissionChecker.check(knowledge.getTags(), KnowsTagPermissionChecker.PERM_ADD);
        // 禁止非管理者将知识设为公开
        if (!OwnerAccess.canManagePublic() && "1".equals(knowledge.getIsPublic())) {
            throw new ServiceException("无权将知识设置为公开");
        }
        // 归属强制：userId 服务端赋值（防请求体伪造归属），isPublic 默认私密
        knowledge.setUserId(SecurityUtils.getUserId());
        if (!"1".equals(knowledge.getIsPublic())) {
            knowledge.setIsPublic("0");
        }
        int rows = baseMapper.insert(knowledge);
        // 入库后同步建向量（MP 已回填 knowledgeId；索引器吞错，不影响 CRUD 结果）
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
        // 资源权限第3层：修改需具备新标签与旧标签的「4改」位（防通过改标签绕过管控）
        tagPermissionChecker.check(knowledge.getTags(), KnowsTagPermissionChecker.PERM_EDIT);
        tagPermissionChecker.check(existing.getTags(), KnowsTagPermissionChecker.PERM_EDIT);
        // 归属校验（本人 | 公共+管理员）
        checkManageable(existing);
        // 非管理者不得将知识置为公开（isPublic 缺省按 DB 现值判定，含更新既有公开行）
        String effectivePublic = knowledge.getIsPublic() != null ? knowledge.getIsPublic() : existing.getIsPublic();
        if (!OwnerAccess.canManagePublic() && "1".equals(effectivePublic)) {
            throw new ServiceException("无权将知识设置为公开");
        }
        // 归属兜底：userId 不可改（服务端强制）；isPublic 请求为空保持 DB 现值
        knowledge.setUserId(existing.getUserId());
        if (knowledge.getIsPublic() == null) {
            knowledge.setIsPublic(existing.getIsPublic());
        }
        int rows = baseMapper.updateById(knowledge);
        // 内容/标题可能变更 → 以更新后的完整行重建向量（覆盖式幂等；索引器吞错，不影响 CRUD）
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
        // 资源权限第3层：删除需具备原标签的「8删」位
        tagPermissionChecker.check(existing.getTags(), KnowsTagPermissionChecker.PERM_DELETE);
        // 归属校验（本人 | 公共+管理员）
        checkManageable(existing);
        int rows = baseMapper.deleteById(id);
        // 主表为逻辑删除（del_flag）；向量表物理删同步清理，避免脏向量残留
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
        // 资源权限第3层：启用/停用视为修改，需具备原标签的「4改」位
        tagPermissionChecker.check(existing.getTags(), KnowsTagPermissionChecker.PERM_EDIT);
        // 归属校验（本人 | 公共+管理员）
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
        // 禁止非管理者将知识设为公开
        if ("1".equals(isPublic) && !OwnerAccess.canManagePublic()) {
            throw new ServiceException("无权将知识设置为公开");
        }
        // 关联职业校验（先校验后解析文件）：存在、启用且当前用户可用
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
        // 归属强制：userId 服务端赋值（防伪造），isPublic 默认私密
        Long uid = SecurityUtils.getUserId();
        String pub = "1".equals(isPublic) ? "1" : "0";
        String fileName = file.getOriginalFilename();

        // ① 解析 + 分片在事务外执行（慢 IO）；文件格式异常直接抛用户可读错误，不落任何半成品
        final List<String> chunks;
        try {
            chunks = TextChunker.chunk(DocumentParser.parse(file));
        } catch (Exception e) {
            throw new ServiceException("上传文件解析失败: " + e.getMessage());
        }
        if (chunks.isEmpty()) {
            return 0;
        }

        // ② 全部分块一个事务内落库：任一块失败自动整体回滚（RuntimeException），不留半份文件。
        //    MP insert 在同一连接内同步回填自增 knowledgeId，与提交时机无关，无需事务后重查。
        List<KnowsKnowledge> inserted = transactionTemplate.execute(status -> {
            List<KnowsKnowledge> saved = new ArrayList<>(chunks.size());
            for (int i = 0; i < chunks.size(); i++) {
                KnowsKnowledge record = new KnowsKnowledge();
                record.setTitle(chunks.size() > 1
                        ? fileName + "_" + (i + 1)
                        : fileName);
                record.setContent(chunks.get(i));
                record.setTags(tags);
                record.setSource(sources != null ? sources : fileName);
                record.setStatus("0");
                record.setUserId(uid);
                record.setIsPublic(pub);
                record.setCareerId(careerId);

                baseMapper.insert(record);
                saved.add(record);
            }
            return saved;
        });

        // ③ 事务提交后再逐块建向量（向量失败吞错不影响入库；不回滚已入库文件）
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
