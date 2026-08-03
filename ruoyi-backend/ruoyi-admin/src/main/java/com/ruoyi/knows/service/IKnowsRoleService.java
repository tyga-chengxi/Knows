package com.ruoyi.knows.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.ruoyi.knows.domain.KnowsRole;

import java.util.List;

/**
 * 面试官角色 Service 接口
 *
 * @author ruoyi
 */
public interface IKnowsRoleService extends IService<KnowsRole> {

    /**
     * 用户端分页查询
     */
    List<KnowsRole> selectAvailableRoles();

    //管理端分页查询
    List<KnowsRole> selectRoleList(KnowsRole role);

    //详情
    KnowsRole selectRoleById(Long roleId);
    //新增
    int insertRole(KnowsRole role);
    //编辑
    int updateRole(KnowsRole role);
    //删除
    int deleteRoleById(Long id);
    //启禁切换
    int updateRoleStatus(KnowsRole role);
}
