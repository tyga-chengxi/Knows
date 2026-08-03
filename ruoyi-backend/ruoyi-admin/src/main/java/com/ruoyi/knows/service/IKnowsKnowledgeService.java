package com.ruoyi.knows.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.ruoyi.knows.domain.KnowsKnowledge;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

public interface IKnowsKnowledgeService extends IService<KnowsKnowledge> {

    List<KnowsKnowledge> selectKnowledgeList(KnowsKnowledge knowledge);

    KnowsKnowledge selectKnowledgeById(Long id);

    int insertKnowledge(KnowsKnowledge knowledge);

    int updateKnowledge(KnowsKnowledge knowledge);

    int deleteKnowledgeById(Long id);

    int updateKnowledgeStatus(KnowsKnowledge knowledge);

    int upload(MultipartFile file, String tags, String sources);
}
