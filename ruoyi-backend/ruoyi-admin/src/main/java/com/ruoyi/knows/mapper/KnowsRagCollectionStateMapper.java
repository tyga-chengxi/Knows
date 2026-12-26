package com.ruoyi.knows.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ruoyi.knows.domain.KnowsRagCollectionState;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;

/**
 * M2 Qdrant 集合版本与切流状态 Mapper。
 */
@Mapper
public interface KnowsRagCollectionStateMapper extends BaseMapper<KnowsRagCollectionState> {

    @Insert("INSERT IGNORE INTO knows_rag_collection_state "
            + "(collection_name, alias_name, embedding_model, vector_dim, distance_metric, is_active, point_count) "
            + "VALUES (#{collectionName}, #{aliasName}, #{embeddingModel}, #{vectorDim}, "
            + "#{distanceMetric}, #{isActive}, #{pointCount})")
    int insertIgnore(KnowsRagCollectionState state);
}
