package com.ruoyi.knows.support.factories;

import com.ruoyi.knows.domain.KnowsKnowledge;
import com.ruoyi.knows.domain.KnowsPermissionResource;
import com.ruoyi.knows.mapper.KnowsKnowledgeMapper;
import com.ruoyi.knows.mapper.KnowsPermissionResourceMapper;
import org.springframework.stereotype.Component;

import java.util.Date;
import java.util.UUID;

/**
 * 知识与标签权限造数：支持公开/私有、启用/停用、职业维度与合成标签权限行。
 * 合成标签统一以 IT 前缀开头，基类按该前缀清理。
 */
@Component
public class KnowledgeFactory {

    private final KnowsKnowledgeMapper knowledgeMapper;
    private final KnowsPermissionResourceMapper permissionResourceMapper;

    public KnowledgeFactory(KnowsKnowledgeMapper knowledgeMapper,
                            KnowsPermissionResourceMapper permissionResourceMapper) {
        this.knowledgeMapper = knowledgeMapper;
        this.permissionResourceMapper = permissionResourceMapper;
    }

    public KnowsKnowledge create(Long userId, String title, String content, String tags,
                                 String isPublic, Long careerId, String status) {
        KnowsKnowledge knowledge = new KnowsKnowledge();
        knowledge.setTitle(title);
        knowledge.setContent(content);
        knowledge.setTags(tags);
        knowledge.setSource("IT");
        knowledge.setStatus(status);
        knowledge.setUserId(userId);
        knowledge.setCareerId(careerId);
        knowledge.setIsPublic(isPublic);
        knowledge.setVectorId("it-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8));
        knowledge.setDelFlag("0");
        knowledge.setCreateBy("it");
        knowledge.setCreateTime(new Date());
        knowledge.setUpdateBy("it");
        knowledge.setUpdateTime(new Date());
        knowledgeMapper.insert(knowledge);
        return knowledge;
    }

    public KnowsKnowledge createPublic(Long userId, String title, String content) {
        return create(userId, title, content, null, "1", null, "0");
    }

    public KnowsKnowledge createPrivate(Long userId, String title, String content) {
        return create(userId, title, content, null, "0", null, "0");
    }

    /** 写入合成标签资源权限行（resource_tag 自动加 IT 前缀，避免污染真实标签） */
    public String grantTagPermission(Long roleId, String tag, int permission) {
        String resourceTag = "IT" + tag;
        KnowsPermissionResource row = new KnowsPermissionResource();
        row.setRoleId(roleId);
        row.setResourceTag(resourceTag);
        row.setPermission(permission);
        row.setCreateBy("it");
        row.setCreateTime(new Date());
        row.setUpdateBy("it");
        row.setUpdateTime(new Date());
        permissionResourceMapper.insert(row);
        return resourceTag;
    }
}
