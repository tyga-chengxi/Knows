package com.ruoyi.knows.common;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.ruoyi.common.core.domain.entity.SysRole;
import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.utils.SecurityUtils;
import com.ruoyi.common.utils.StringUtils;
import com.ruoyi.knows.domain.KnowsPermissionResource;
import com.ruoyi.knows.mapper.KnowsPermissionResourceMapper;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 知识库标签资源权限校验（权限链路第3层：JWT → perms 功能权限 → 本层资源权限 → 配额限流 → 行数据过滤）
 *
 * 规则（定稿五.3 + 拍板点4）：
 * - admin（isAdmin）全权限放行；
 * - 校验维度 = 登录用户主系统角色 + 文档标签，按权限位掩码按位与（1查 2增 4改 8删 16上传）；
 * - 未配置权限行的角色 → 默认拒绝；
 * - 多标签文档 → 全部标签均需具备对应操作位（安全优先）；
 * - 无标签文档不纳入标签权限管控（定稿未覆盖，待架构师确认）。
 *
 * @author ruoyi
 */
@Component
public class KnowsTagPermissionChecker {

    /** 权限位掩码（与 knows_permission_resource.permission 一致） */
    public static final int PERM_QUERY = 1;
    public static final int PERM_ADD = 2;
    public static final int PERM_EDIT = 4;
    public static final int PERM_DELETE = 8;
    public static final int PERM_UPLOAD = 16;

    private final KnowsPermissionResourceMapper permMapper;

    public KnowsTagPermissionChecker(KnowsPermissionResourceMapper permMapper) {
        this.permMapper = permMapper;
    }

    /** 校验登录用户对 tags 集合是否具备 requiredBit 操作位，不满足抛 ServiceException */
    public void check(String tags, int requiredBit) {
        if (StringUtils.isBlank(tags)) {
            return; // 无标签资源不纳入标签权限管控
        }
        LoginUser loginUser = SecurityUtils.getLoginUser();
        if (loginUser == null || loginUser.getUser().isAdmin()) {
            return; // 未登录由 JWT 层拦截；admin 全权限
        }
        List<SysRole> roles = loginUser.getUser().getRoles();
        if (roles == null || roles.isEmpty()) {
            return; // 无系统角色：perms 层已拦截，此处兜底放行
        }
        Long roleId = roles.get(0).getRoleId();
        for (String raw : tags.split(",")) {
            String tag = raw.trim();
            if (StringUtils.isBlank(tag)) {
                continue;
            }
            KnowsPermissionResource row = permMapper.selectOne(new LambdaQueryWrapper<KnowsPermissionResource>()
                    .eq(KnowsPermissionResource::getRoleId, roleId)
                    .eq(KnowsPermissionResource::getResourceTag, tag)
                    .last("limit 1"));
            // 默认拒绝：未配置行或掩码不含该操作位均视为无权限
            if (row == null || (row.getPermission() & requiredBit) == 0) {
                throw new ServiceException("无该知识库标签[" + tag + "]的操作权限");
            }
        }
    }
}
