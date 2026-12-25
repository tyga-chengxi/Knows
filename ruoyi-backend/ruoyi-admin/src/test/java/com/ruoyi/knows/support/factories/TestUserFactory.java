package com.ruoyi.knows.support.factories;

import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.framework.web.service.SysPermissionService;
import com.ruoyi.system.domain.SysUserRole;
import com.ruoyi.system.mapper.SysUserMapper;
import com.ruoyi.system.mapper.SysUserRoleMapper;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 测试用户造数：在隔离库 sys_user / sys_user_role 创建合成用户（user_id >= 100），
 * 并按真实权限服务装配 LoginUser；不依赖真实口令登录流程。
 */
@Component
public class TestUserFactory {

    private static final AtomicInteger SEQ = new AtomicInteger();

    private final SysUserMapper userMapper;
    private final SysUserRoleMapper userRoleMapper;
    private final SysPermissionService permissionService;

    public TestUserFactory(SysUserMapper userMapper,
                           SysUserRoleMapper userRoleMapper,
                           SysPermissionService permissionService) {
        this.userMapper = userMapper;
        this.userRoleMapper = userRoleMapper;
        this.permissionService = permissionService;
    }

    /** 创建指定系统角色（sys_role.role_id）的测试用户并返回登录态对象 */
    public LoginUser createUser(Long roleId) {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String userName = "it_u_" + SEQ.incrementAndGet() + "_" + suffix;
        SysUser user = new SysUser();
        user.setDeptId(105L);
        user.setUserName(userName);
        user.setNickName("IT-" + userName);
        user.setPassword("it-placeholder-password");
        user.setStatus("0");
        user.setSex("0");
        user.setCreateBy("it");
        user.setRemark("isolated test user");
        userMapper.insertUser(user);

        SysUserRole userRole = new SysUserRole();
        userRole.setUserId(user.getUserId());
        userRole.setRoleId(roleId);
        userRoleMapper.batchUserRole(Collections.singletonList(userRole));
        return loadLoginUser(user.getUserId());
    }

    /** 按用户 ID 从数据库加载角色与权限，装配 LoginUser */
    public LoginUser loadLoginUser(Long userId) {
        SysUser loaded = userMapper.selectUserById(userId);
        if (loaded == null) {
            throw new IllegalStateException("测试用户不存在: " + userId);
        }
        Set<String> permissions = permissionService.getMenuPermission(loaded);
        return new LoginUser(loaded.getUserId(), loaded.getDeptId(), loaded, permissions);
    }
}
