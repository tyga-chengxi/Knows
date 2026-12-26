package com.ruoyi.knows.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ruoyi.knows.domain.KnowsAiUsageLedger;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.Date;
import java.util.List;
import java.util.Map;

/**
 * M2 AI 调用计量与成本台账 Mapper。
 */
@Mapper
public interface KnowsAiUsageLedgerMapper extends BaseMapper<KnowsAiUsageLedger> {

    /** 汇总指定起始时间之后的平台总成本（micros，仅计成功与已产生消耗的调用） */
    Long sumCostMicrosSince(@Param("since") Date since);

    /** 按日/供应商/模型/能力维度聚合用量与成本 */
    List<Map<String, Object>> summarizeByGroup(@Param("from") Date from, @Param("to") Date to);

    /** 汇总时间区间内的总量、估算条数与降级/失败次数 */
    Map<String, Object> summarizeTotals(@Param("from") Date from, @Param("to") Date to);
}
