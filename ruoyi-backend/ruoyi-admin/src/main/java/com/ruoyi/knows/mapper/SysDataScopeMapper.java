package com.ruoyi.knows.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ruoyi.knows.domain.SysDataScope;
import org.apache.ibatis.annotations.Select;

/**
 * 行级数据权限 Mapper
 *
 * @author ruoyi
 */
public interface SysDataScopeMapper extends BaseMapper<SysDataScope> {

    /**
     * 根据系统角色ID查询数据范围
     */
    @Select("SELECT * FROM sys_data_scope WHERE role_id = #{roleId}")
    SysDataScope selectByRoleId(Long roleId);
}
