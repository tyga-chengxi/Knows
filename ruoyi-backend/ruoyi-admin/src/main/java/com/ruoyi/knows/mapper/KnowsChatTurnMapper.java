package com.ruoyi.knows.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ruoyi.knows.domain.KnowsChatTurn;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.math.BigDecimal;
import java.util.Date;

/**
 * M2 对话回合 Mapper（幂等查询、活跃冲突检查与 CAS 状态流转）。
 */
@Mapper
public interface KnowsChatTurnMapper extends BaseMapper<KnowsChatTurn> {

    KnowsChatTurn selectBySessionAndIdemp(@Param("sessionId") String sessionId,
                                          @Param("idempotencyKey") String idempotencyKey);

    KnowsChatTurn selectActiveBySession(@Param("sessionId") String sessionId);

    int markRunning(@Param("turnId") Long turnId, @Param("now") Date now);

    int requestCancel(@Param("turnId") Long turnId);

    int cancelQueued(@Param("turnId") Long turnId, @Param("now") Date now);

    int updateLastSeq(@Param("turnId") Long turnId, @Param("lastSeq") int lastSeq);

    int finishTurn(@Param("turnId") Long turnId,
                   @Param("targetStatus") String targetStatus,
                   @Param("roundNum") Integer roundNum,
                   @Param("intent") String intent,
                   @Param("intentSource") String intentSource,
                   @Param("intentMs") Integer intentMs,
                   @Param("lastSeq") int lastSeq,
                   @Param("assistantContent") String assistantContent,
                   @Param("recordId") Long recordId,
                   @Param("questionScore") BigDecimal questionScore,
                   @Param("suggestion") String suggestion,
                   @Param("citationsJson") String citationsJson,
                   @Param("errorCode") String errorCode,
                   @Param("errorMsg") String errorMsg,
                   @Param("quotaSettled") int quotaSettled,
                   @Param("now") Date now);
}
