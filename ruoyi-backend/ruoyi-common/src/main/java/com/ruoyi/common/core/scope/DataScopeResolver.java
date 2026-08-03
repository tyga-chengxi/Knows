package com.ruoyi.common.core.scope;

/**
 * 数据范围解析器接口
 * 由各模块按需实现（admin 模块从 sys_data_scope 表查询）
 * 定义在 common 层，framework 和 admin 均可引用
 *
 * @author ruoyi
 */
@FunctionalInterface
public interface DataScopeResolver {

    /**
     * 根据用户ID解析数据范围类型
     *
     * @param userId 当前登录用户ID
     * @return 范围类型：A=全平台 D=本部门 S=本人，null=不过滤
     */
    String resolveScopeType(Long userId);
}
