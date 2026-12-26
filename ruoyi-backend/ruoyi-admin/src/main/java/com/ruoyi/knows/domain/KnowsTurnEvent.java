package com.ruoyi.knows.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.Data;

import java.io.Serializable;
import java.util.Date;

/**
 * M2 回合事件检查点与终态实体（knows_turn_event，追加型无 del_flag）。
 */
@Data
@TableName("knows_turn_event")
public class KnowsTurnEvent implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    private Long eventId;

    private Long turnId;
    private Integer seq;
    private String eventType;
    private Integer schemaVersion;
    private String payloadJson;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private Date createdAt;
}
