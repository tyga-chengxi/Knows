package com.ruoyi.knows.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ruoyi.knows.domain.KnowsTaskOutbox;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.Date;
import java.util.List;

/**
 * M1 任务 Outbox Mapper（Relay 锁批与投递状态回写）。
 */
@Mapper
public interface KnowsTaskOutboxMapper extends BaseMapper<KnowsTaskOutbox> {

    /** 锁定扫描待投递 Outbox 行（FOR UPDATE SKIP LOCKED） */
    List<KnowsTaskOutbox> selectPendingForUpdate(@Param("limit") int limit, @Param("now") Date now);

    /** 投递成功：NEW -> PUBLISHED */
    int markPublished(@Param("outboxId") Long outboxId, @Param("now") Date now);

    /** 投递失败可重试：retry_count+1 并推迟 available_at */
    int markRetry(@Param("outboxId") Long outboxId,
                  @Param("retryCount") int retryCount,
                  @Param("availableAt") Date availableAt,
                  @Param("error") String error);

    /** 投递失败达到阈值：NEW -> FAILED */
    int markFailed(@Param("outboxId") Long outboxId,
                   @Param("retryCount") int retryCount,
                   @Param("error") String error);
}
