package com.ruoyi.knows.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ruoyi.knows.domain.KnowsTaskAttempt;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.Date;
import java.util.List;

/**
 * M1 任务尝试审计 Mapper。
 */
@Mapper
public interface KnowsTaskAttemptMapper extends BaseMapper<KnowsTaskAttempt> {

    /** 写入一次尝试起始记录（status=RUNNING） */
    int insertStart(@Param("taskId") Long taskId,
                    @Param("attemptNo") int attemptNo,
                    @Param("workerId") String workerId,
                    @Param("startedAt") Date startedAt,
                    @Param("traceId") String traceId);

    /** 结束一次尝试（仅 RUNNING 可结束） */
    int markFinished(@Param("taskId") Long taskId,
                     @Param("attemptNo") int attemptNo,
                     @Param("status") String status,
                     @Param("errorMsg") String errorMsg,
                     @Param("finishedAt") Date finishedAt);

    /** 按任务 ID 查询尝试记录（按尝试序号升序） */
    List<KnowsTaskAttempt> selectByTaskId(@Param("taskId") Long taskId);
}
