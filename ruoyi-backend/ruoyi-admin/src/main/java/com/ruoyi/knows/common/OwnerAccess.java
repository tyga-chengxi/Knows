package com.ruoyi.knows.common;

import com.ruoyi.common.core.domain.entity.SysRole;
import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.common.utils.SecurityUtils;

import java.util.List;
import java.util.Objects;

/**
 * 公共数据管理放行与归属判定
 *
 * @作者: 太馨元
 * @创建时间: 2026/8/24 14:08
 */
public final class OwnerAccess {

    public static final String OP_ROLE_KEY = "knowledge";

    private OwnerAccess() {
    }

    /** 安全获取登录态；未登录/上下文缺失时返回 null 而不抛异常 */
    private static LoginUser loginUserOrNull() {
        try {
            return SecurityUtils.getLoginUser();
        } catch (Exception e) {
            return null;
        }
    }

    /** 是否超级管理员 */
    public static boolean isAdmin() {
        LoginUser loginUser = loginUserOrNull();
        return loginUser != null && loginUser.getUser() != null && loginUser.getUser().isAdmin();
    }

    // 登录态用户ID
    public static Long currentUserId() {
        return SecurityUtils.getUserId();
    }

    /** 当前登录用户ID（安全版，未登录返回 null） */
    private static Long currentUserIdOrNull() {
        LoginUser loginUser = loginUserOrNull();
        return loginUser == null ? null : loginUser.getUserId();
    }

    // 当前登录用户主系统角色ID（配额绑定系统角色；多角色按 roleId 最小确定；无角色返回 null=额度视为不限）
    public static Long currentRoleId() {
        LoginUser loginUser = loginUserOrNull();
        if (loginUser == null || loginUser.getUser() == null) {
            return null;
        }
        List<SysRole> roles = loginUser.getUser().getRoles();
        if (roles == null || roles.isEmpty()) {
            return null;
        }
        return roles.stream()
                .filter(Objects::nonNull)
                .map(SysRole::getRoleId)
                .filter(Objects::nonNull)
                .min(Long::compareTo)
                .orElse(null);
    }

    // 用户是否有公共数据管理权
    public static boolean canManagePublic() {
        LoginUser loginUser = loginUserOrNull();
        if (loginUser == null || loginUser.getUser() == null) {
            return false;
        }
        if (loginUser.getUser().isAdmin()) {
            return true;
        }
        List<SysRole> roles = loginUser.getUser().getRoles();
        if (roles == null || roles.isEmpty()) {
            return false;
        }
        return roles.stream()
                .filter(Objects::nonNull)
                .map(SysRole::getRoleKey)
                .anyMatch(OP_ROLE_KEY::equals);
    }

    // 某条记录当前用户是否可管理（P 需公共管理权；U 仅归属本人）
    public static boolean canManage(String ownerType, Long ownerUserId) {
        if ("P".equals(ownerType)) {
            return canManagePublic();
        }
        Long uid = currentUserIdOrNull();
        return uid != null && ownerUserId != null && ownerUserId.equals(uid);
    }

    // 某条记录当前用户是否可使用（公共数据任意登录用户可用；个人数据仅归属本人可用）
    public static boolean canUse(String ownerType, Long ownerUserId) {
        Long uid = currentUserIdOrNull();
        if (uid == null) {
            return false;
        }
        if ("P".equals(ownerType)) {
            return true;
        }
        return ownerUserId != null && ownerUserId.equals(uid);
    }
}
