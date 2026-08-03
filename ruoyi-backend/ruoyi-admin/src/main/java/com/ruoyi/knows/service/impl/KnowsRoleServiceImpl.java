package com.ruoyi.knows.service.impl;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.ruoyi.knows.domain.KnowsRole;
import com.ruoyi.knows.mapper.KnowsRoleMapper;
import com.ruoyi.knows.service.IKnowsRoleService;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 面试官角色 Service 实现
 *
 * @author ruoyi
 */
@Service
public class KnowsRoleServiceImpl extends ServiceImpl<KnowsRoleMapper, KnowsRole> implements IKnowsRoleService {

    @Override
    public List<KnowsRole> selectAvailableRoles() {
        return list(new LambdaQueryWrapper<KnowsRole>()
                .eq(KnowsRole::getStatus, "0")
                .orderByAsc(KnowsRole::getSortOrder));
    }

    @Override
    public List<KnowsRole> selectRoleList(KnowsRole role) {
        LambdaQueryWrapper<KnowsRole> wrapper=new LambdaQueryWrapper<>();
        if(role!=null){
            if(StrUtil.isNotBlank(role.getRoleName())){
                wrapper.like(KnowsRole::getRoleName,role.getRoleName());
            }
            if(StrUtil.isNotBlank(role.getStatus())){
                wrapper.eq(KnowsRole::getStatus,role.getStatus());
            }

        }
        wrapper.orderByAsc(KnowsRole::getSortOrder);
        return list(wrapper);
    }

    @Override
    public KnowsRole selectRoleById(Long roleId) {
        return getById(roleId);
    }

    @Override
    public int insertRole(KnowsRole role) {
        return baseMapper.insert(role);
    }

    @Override
    public int updateRole(KnowsRole role) {
        return baseMapper.updateById(role);
    }

    @Override
    public int deleteRoleById(Long id) {
        return baseMapper.deleteById(id);
    }

    @Override
    public int updateRoleStatus(KnowsRole role) {
        KnowsRole r=new KnowsRole();
        r.setRoleId(role.getRoleId());
        r.setStatus(role.getStatus());

        return baseMapper.updateById(r);
    }
}
