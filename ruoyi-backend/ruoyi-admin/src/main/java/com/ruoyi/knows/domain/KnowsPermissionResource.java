package com.ruoyi.knows.domain;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.Data;

import java.util.Date;

/**
 * 知识库标签资源权限（knows_permission_resource）
 *
 * 绑定 系统角色 + 资源标签，权限位掩码：1查 2增 4改 8删 16上传（按位与）。
 * 默认拒绝：未配置行的角色对该标签无操作权限（定稿五.3）。
 *
 * @author ruoyi
 */
@Data
@TableName("knows_permission_resource")
public class KnowsPermissionResource {

    /** 权限ID */
    @TableId(type = IdType.AUTO)
    private Long permId;

    /** 系统角色ID */
    private Long roleId;

    /** 资源标签（如 JVM/MySQL/Redis） */
    private String resourceTag;

    /** 权限位掩码（1查 2增 4改 8删 16上传，按位与） */
    private Integer permission;

    @TableField(fill = FieldFill.INSERT)
    private String createBy;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    @TableField(fill = FieldFill.INSERT)
    private Date createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private String updateBy;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private Date updateTime;
}
