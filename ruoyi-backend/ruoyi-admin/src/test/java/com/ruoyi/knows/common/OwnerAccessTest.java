package com.ruoyi.knows.common;

import com.ruoyi.common.core.domain.entity.SysRole;
import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.common.core.domain.model.LoginUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * L1 纯逻辑单测：归属判定与公共数据管理放行（管理员、多角色、主角色最小 roleId、未登录安全返回）。
 */
class OwnerAccessTest {

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void unauthenticatedReturnsSafeDeny() {
        assertFalse(OwnerAccess.isAdmin());
        assertFalse(OwnerAccess.canManagePublic());
        assertNull(OwnerAccess.currentRoleId());
        assertFalse(OwnerAccess.canManage("P", null));
        assertFalse(OwnerAccess.canManage("U", 7L));
        assertFalse(OwnerAccess.canUse("P", null));
        assertFalse(OwnerAccess.canUse("U", 7L));
    }

    @Test
    void adminIsRecognizedByIdOne() {
        login(1L, user(1L));

        assertTrue(OwnerAccess.isAdmin());
        assertTrue(OwnerAccess.canManagePublic());
        assertTrue(OwnerAccess.canManage("P", 999L));
        assertTrue(OwnerAccess.canManage("U", 1L));
        assertTrue(OwnerAccess.canUse("P", 999L));
    }

    @Test
    void canManagePublicRequiresKnowledgeRoleOrAdmin() {
        login(9L, user(9L, role(3L, "knowledge"), role(5L, "seeker")));
        assertTrue(OwnerAccess.canManagePublic());
        assertTrue(OwnerAccess.canManage("P", 123L));

        login(10L, user(10L, role(5L, "seeker")));
        assertFalse(OwnerAccess.canManagePublic());
        assertFalse(OwnerAccess.canManage("P", 10L));
    }

    @Test
    void currentRoleIdPicksMinimumNonNullRoleId() {
        login(9L, user(9L, role(5L, "seeker"), null, role(3L, "knowledge")));
        assertEquals(3L, OwnerAccess.currentRoleId());

        login(10L, user(10L));
        assertNull(OwnerAccess.currentRoleId());

        login(11L, user(11L, role(4L, "visitor")));
        assertEquals(4L, OwnerAccess.currentRoleId());
    }

    @Test
    void personalRecordManageOnlyForOwner() {
        login(7L, user(7L, role(5L, "seeker")));

        assertTrue(OwnerAccess.canManage("U", 7L));
        assertFalse(OwnerAccess.canManage("U", 8L));
        assertFalse(OwnerAccess.canManage("U", null));
        assertFalse(OwnerAccess.canManage("P", 7L));
    }

    @Test
    void publicRecordUsableByAnyLoggedInUser() {
        login(7L, user(7L, role(5L, "seeker")));

        assertTrue(OwnerAccess.canUse("P", 123L));
        assertTrue(OwnerAccess.canUse("P", null));
        assertTrue(OwnerAccess.canUse("U", 7L));
        assertFalse(OwnerAccess.canUse("U", 8L));
        assertFalse(OwnerAccess.canUse("U", null));
    }

    private static void login(long loginUserId, SysUser user) {
        LoginUser loginUser = new LoginUser(user, Set.of());
        loginUser.setUserId(loginUserId);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(loginUser, null, List.of()));
    }

    private static SysUser user(long userId, SysRole... roles) {
        SysUser user = new SysUser(userId);
        List<SysRole> roleList = new ArrayList<>();
        if (roles != null) {
            for (SysRole role : roles) {
                roleList.add(role);
            }
        }
        user.setRoles(roleList);
        return user;
    }

    private static SysRole role(long roleId, String roleKey) {
        SysRole role = new SysRole(roleId);
        role.setRoleKey(roleKey);
        return role;
    }
}
