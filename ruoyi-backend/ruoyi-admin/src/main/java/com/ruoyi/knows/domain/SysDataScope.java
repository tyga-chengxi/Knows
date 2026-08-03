package com.ruoyi.knows.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.Data;

import java.util.Date;

/**
 * 行级数据权限配置表 sys_data_scope
 *
 * @author ruoyi
 */
@Data
@TableName("sys_data_scope")
public class SysDataScope {

    /** 权限配置ID */
    @TableId(type = IdType.AUTO)
    private Long scopeId;

    /** 系统角色ID */
    private Long roleId;

    /** 数据范围（A全平台 D本部门 S本人） */
    private String scopeType;

    /** 创建者 */
    private String createBy;

    /** 创建时间 */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private Date createTime;

    /** 更新者 */
    private String updateBy;

    /** 更新时间 */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private Date updateTime;
}
