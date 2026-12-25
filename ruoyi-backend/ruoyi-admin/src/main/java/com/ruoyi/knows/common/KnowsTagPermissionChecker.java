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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 知识库标签资源权限校验（权限链路第3层：JWT → perms 功能权限 → 本层资源权限 → 配额限流 → 行数据过滤）
 *
 * 规则：
 * - admin（isAdmin）全权限放行；
 * - 有标签：全部标签均需具备对应权限位；多角色按任一角色具备该标签对应位放行（按位或）；
 * - 空角色/未登录 → 默认拒绝（admin 除外）；
 * - 无标签：读（PERM_QUERY）放行，写操作（增/改/删/上传）仅公共数据管理员可做；
 * - 未配置权限行的标签 → 默认拒绝。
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
        List<String> tagList = parseTags(tags);
        if (tagList.isEmpty()) {
            // 无标签：查询沿用行级可见性；写操作仅公共数据管理员可做
            if (requiredBit == PERM_QUERY) {
                return;
            }
            if (!OwnerAccess.canManagePublic()) {
                throw new ServiceException("无权操作无标签知识条目");
            }
            return;
        }
        if (OwnerAccess.isAdmin()) {
            return;
        }
        List<Long> roleIds = currentRoleIds();
        if (roleIds.isEmpty()) {
            throw new ServiceException("当前账号无可用角色，无权操作该知识库标签");
        }
        List<KnowsPermissionResource> rows = permMapper.selectList(new LambdaQueryWrapper<KnowsPermissionResource>()
                .in(KnowsPermissionResource::getRoleId, roleIds)
                .in(KnowsPermissionResource::getResourceTag, tagList));
        Map<String, Integer> permByTag = new HashMap<>();
        for (KnowsPermissionResource row : rows) {
            if (row == null || row.getResourceTag() == null) {
                continue;
            }
            int perm = row.getPermission() == null ? 0 : row.getPermission();
            permByTag.merge(row.getResourceTag(), perm, (a, b) -> a | b);
        }
        for (String tag : tagList) {
            int perm = permByTag.getOrDefault(tag, 0);
            if ((perm & requiredBit) == 0) {
                throw new ServiceException("无该知识库标签[" + tag + "]的操作权限");
            }
        }
    }

    /**
     * 当前用户可查询的标签集合：
     * - admin 返回 null 表示标签维度不限；
     * - 未登录/空角色返回空集；
     * - 其余返回任一角色具备 PERM_QUERY 位的 resourceTag 集合。
     */
    public Set<String> queryableTags() {
        if (OwnerAccess.isAdmin()) {
            return null;
        }
        List<Long> roleIds = currentRoleIds();
        if (roleIds.isEmpty()) {
            return Set.of();
        }
        List<KnowsPermissionResource> rows = permMapper.selectList(new LambdaQueryWrapper<KnowsPermissionResource>()
                .in(KnowsPermissionResource::getRoleId, roleIds));
        Set<String> result = new LinkedHashSet<>();
        for (KnowsPermissionResource row : rows) {
            if (row == null || StringUtils.isBlank(row.getResourceTag())) {
                continue;
            }
            int perm = row.getPermission() == null ? 0 : row.getPermission();
            if ((perm & PERM_QUERY) != 0) {
                result.add(row.getResourceTag().trim());
            }
        }
        return result;
    }

    /** 当前登录用户的全部非空角色ID（未登录返回空集，不抛异常） */
    private List<Long> currentRoleIds() {
        LoginUser loginUser;
        try {
            loginUser = SecurityUtils.getLoginUser();
        } catch (Exception e) {
            return List.of();
        }
        if (loginUser == null || loginUser.getUser() == null) {
            return List.of();
        }
        List<SysRole> roles = loginUser.getUser().getRoles();
        if (roles == null || roles.isEmpty()) {
            return List.of();
        }
        Set<Long> ids = new HashSet<>();
        for (SysRole role : roles) {
            if (role != null && role.getRoleId() != null) {
                ids.add(role.getRoleId());
            }
        }
        return new ArrayList<>(ids);
    }

    private List<String> parseTags(String tags) {
        if (StringUtils.isBlank(tags)) {
            return List.of();
        }
        Set<String> distinct = new LinkedHashSet<>();
        for (String raw : tags.split(",")) {
            String tag = raw.trim();
            if (!tag.isEmpty()) {
                distinct.add(tag);
            }
        }
        return distinct.stream().filter(Objects::nonNull).toList();
    }
}
