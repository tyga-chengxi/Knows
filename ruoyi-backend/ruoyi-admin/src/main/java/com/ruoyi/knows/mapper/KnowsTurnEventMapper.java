package com.ruoyi.knows.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ruoyi.knows.domain.KnowsTurnEvent;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.Date;
import java.util.List;

/**
 * M2 回合事件检查点 Mapper。
 */
@Mapper
public interface KnowsTurnEventMapper extends BaseMapper<KnowsTurnEvent> {

    int insertIgnore(KnowsTurnEvent event);

    List<KnowsTurnEvent> selectAfterSeq(@Param("turnId") Long turnId,
                                        @Param("afterSeq") int afterSeq,
                                        @Param("limit") int limit);

    int deleteOlderThan(@Param("cutoff") Date cutoff, @Param("limit") int limit);
}
