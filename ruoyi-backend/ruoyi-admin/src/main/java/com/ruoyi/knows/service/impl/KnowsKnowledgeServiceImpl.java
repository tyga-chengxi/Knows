package com.ruoyi.knows.service.impl;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.ruoyi.knows.domain.KnowsKnowledge;
import com.ruoyi.knows.mapper.KnowsKnowledgeMapper;
import com.ruoyi.knows.service.IKnowsKnowledgeService;
import com.ruoyi.knows.utils.DocumentParser;
import com.ruoyi.knows.utils.TextChunker;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

@Service
public class KnowsKnowledgeServiceImpl extends ServiceImpl<KnowsKnowledgeMapper, KnowsKnowledge> implements IKnowsKnowledgeService {

    @Override
    public List<KnowsKnowledge> selectKnowledgeList(KnowsKnowledge knowledge) {
        LambdaQueryWrapper<KnowsKnowledge> wrapper = new LambdaQueryWrapper<>();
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
        return list(wrapper);
    }

    @Override
    public KnowsKnowledge selectKnowledgeById(Long id) {
        return getById(id);
    }

    @Override
    public int insertKnowledge(KnowsKnowledge knowledge) {
        return baseMapper.insert(knowledge);
    }

    @Override
    public int updateKnowledge(KnowsKnowledge knowledge) {
        return baseMapper.updateById(knowledge);
    }

    @Override
    public int deleteKnowledgeById(Long id) {
        return baseMapper.deleteById(id);
    }

    @Override
    public int updateKnowledgeStatus(KnowsKnowledge knowledge) {
        KnowsKnowledge updateObj = new KnowsKnowledge();
        updateObj.setKnowledgeId(knowledge.getKnowledgeId());
        updateObj.setStatus(knowledge.getStatus());
        return baseMapper.updateById(updateObj);
    }

    @Override
    public int upload(MultipartFile file, String tags, String sources) {

        try {
            //解析文本
            String text = DocumentParser.parse(file);
            //文本分片
            List<String> chunks = TextChunker.chunk(text);

            //入库
            String fileName = file.getOriginalFilename();
            int count = 0;
            for (int i = 0; i < chunks.size(); i++) {
                KnowsKnowledge record = new KnowsKnowledge();
                record.setTitle(chunks.size() > 1
                        ? fileName + "_" + (i + 1)
                        : fileName);
                record.setContent(chunks.get(i));
                record.setTags(tags);
                record.setSource(sources != null ? sources : fileName);
                record.setStatus("0");

                baseMapper.insert(record);
                count++;

            }
            return count;

        } catch (Exception e) {
            throw new RuntimeException("上传文本解析失败" + e);
        }
    }
}
