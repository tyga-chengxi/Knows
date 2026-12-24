package com.ruoyi.knows.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.service.IService;
import com.ruoyi.knows.domain.KnowsKnowledge;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

public interface IKnowsKnowledgeService extends IService<KnowsKnowledge> {

    List<KnowsKnowledge> selectKnowledgeList(KnowsKnowledge knowledge);

    /** 分页查询（行级过滤已内置） */
    IPage<KnowsKnowledge> pageKnowledge(IPage<KnowsKnowledge> page, KnowsKnowledge knowledge);

    KnowsKnowledge selectKnowledgeById(Long id);

    int insertKnowledge(KnowsKnowledge knowledge);

    int updateKnowledge(KnowsKnowledge knowledge);

    int deleteKnowledgeById(Long id);

    int updateKnowledgeStatus(KnowsKnowledge knowledge);

    int upload(MultipartFile file, String tags, String sources, String isPublic, Long careerId);

    /** 存量向量重建/修复（遍历全部启用知识块重建向量），返回成功行数 */
    int reindexVector();
}
