package com.ruoyi.knows.common;

import com.ruoyi.common.core.domain.entity.SysRole;
import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.knows.domain.KnowsPermissionResource;
import com.ruoyi.knows.mapper.KnowsPermissionResourceMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * L1 纯逻辑单测：标签位掩码校验（admin 直通、多角色按位或并集、默认拒绝、queryableTags 并集）。
 */
class KnowsTagPermissionCheckerTest {

    private KnowsPermissionResourceMapper permMapper;
    private KnowsTagPermissionChecker checker;

    @BeforeEach
    void setUp() {
        permMapper = mock(KnowsPermissionResourceMapper.class);
        checker = new KnowsTagPermissionChecker(permMapper);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void adminBypassesTagCheckWithoutQueryingPermissions() {
        login(1L, List.of());

        assertDoesNotThrow(() -> checker.check("内部资料", KnowsTagPermissionChecker.PERM_UPLOAD));
        verify(permMapper, never()).selectList(any());
    }

    @Test
    void multiRoleUnionPassesWhenAnyRoleHasRequiredBit() {
        login(9L, List.of(role(4L, "visitor"), role(5L, "seeker")));
        when(permMapper.selectList(any())).thenReturn(List.of(
                row(4L, "内部资料", KnowsTagPermissionChecker.PERM_ADD),
                row(5L, "内部资料", KnowsTagPermissionChecker.PERM_EDIT)));

        assertDoesNotThrow(() -> checker.check("内部资料", KnowsTagPermissionChecker.PERM_ADD));
        assertDoesNotThrow(() -> checker.check("内部资料", KnowsTagPermissionChecker.PERM_EDIT));
        ServiceException ex = assertThrows(ServiceException.class,
                () -> checker.check("内部资料", KnowsTagPermissionChecker.PERM_QUERY));
        assertTrue(ex.getMessage().contains("内部资料"));
    }

    @Test
    void deniesWhenRequiredBitMissing() {
        login(5L, List.of(role(5L, "seeker")));
        when(permMapper.selectList(any())).thenReturn(List.of(
                row(5L, "内部资料", KnowsTagPermissionChecker.PERM_QUERY)));

        ServiceException ex = assertThrows(ServiceException.class,
                () -> checker.check("内部资料", KnowsTagPermissionChecker.PERM_DELETE));
        assertEquals("无该知识库标签[内部资料]的操作权限", ex.getMessage());
    }

    @Test
    void deniesWhenNoAvailableRole() {
        login(5L, List.of());

        ServiceException ex = assertThrows(ServiceException.class,
                () -> checker.check("内部资料", KnowsTagPermissionChecker.PERM_QUERY));
        assertEquals("当前账号无可用角色，无权操作该知识库标签", ex.getMessage());
        verify(permMapper, never()).selectList(any());
    }

    @Test
    void deniesTaggedAccessWhenNotLoggedIn() {
        assertThrows(ServiceException.class,
                () -> checker.check("内部资料", KnowsTagPermissionChecker.PERM_QUERY));
        verify(permMapper, never()).selectList(any());
    }

    @Test
    void deniesUnconfiguredTagByDefault() {
        login(5L, List.of(role(5L, "seeker")));
        when(permMapper.selectList(any())).thenReturn(List.of());

        ServiceException ex = assertThrows(ServiceException.class,
                () -> checker.check("未配置标签", KnowsTagPermissionChecker.PERM_QUERY));
        assertTrue(ex.getMessage().contains("未配置标签"));
    }

    @Test
    void requiresEveryTagToHaveRequiredBit() {
        login(5L, List.of(role(5L, "seeker")));
        when(permMapper.selectList(any())).thenReturn(List.of(
                row(5L, "公开资讯", KnowsTagPermissionChecker.PERM_QUERY)));

        ServiceException ex = assertThrows(ServiceException.class,
                () -> checker.check("公开资讯,内部资料", KnowsTagPermissionChecker.PERM_QUERY));
        assertTrue(ex.getMessage().contains("内部资料"));
    }

    @Test
    void parsesTrimmedCommaSeparatedTags() {
        login(5L, List.of(role(5L, "seeker")));
        when(permMapper.selectList(any())).thenReturn(List.of(
                row(5L, "内部资料", KnowsTagPermissionChecker.PERM_QUERY)));

        assertDoesNotThrow(() -> checker.check(" , 内部资料 , ", KnowsTagPermissionChecker.PERM_QUERY));
    }

    @Test
    void untaggedReadPassesButWriteNeedsPublicManagePermission() {
        login(5L, List.of(role(5L, "seeker")));
        assertDoesNotThrow(() -> checker.check("  ", KnowsTagPermissionChecker.PERM_QUERY));
        assertThrows(ServiceException.class,
                () -> checker.check(null, KnowsTagPermissionChecker.PERM_EDIT));

        login(3L, List.of(role(3L, "knowledge")));
        assertDoesNotThrow(() -> checker.check(null, KnowsTagPermissionChecker.PERM_EDIT));
    }

    @Test
    void queryableTagsReturnsNullForAdmin() {
        login(1L, List.of());
        assertNull(checker.queryableTags());
        verify(permMapper, never()).selectList(any());
    }

    @Test
    void queryableTagsReturnsEmptyForMissingRolesOrUnauthenticated() {
        login(5L, List.of());
        assertEquals(Set.of(), checker.queryableTags());

        SecurityContextHolder.clearContext();
        assertEquals(Set.of(), checker.queryableTags());
    }

    @Test
    void queryableTagsUnionsQueryableTagsAcrossRoles() {
        login(9L, List.of(role(4L, "visitor"), role(5L, "seeker")));
        when(permMapper.selectList(any())).thenReturn(List.of(
                row(4L, "公开资讯", KnowsTagPermissionChecker.PERM_QUERY),
                row(5L, "公开资讯", KnowsTagPermissionChecker.PERM_QUERY),
                row(5L, "内部资料", KnowsTagPermissionChecker.PERM_EDIT),
                row(5L, "算法", KnowsTagPermissionChecker.PERM_QUERY | KnowsTagPermissionChecker.PERM_ADD),
                row(5L, " ", KnowsTagPermissionChecker.PERM_QUERY),
                row(5L, null, KnowsTagPermissionChecker.PERM_QUERY),
                row(5L, "空权限", null)));

        Set<String> tags = checker.queryableTags();
        assertNotNull(tags);
        assertEquals(Set.of("公开资讯", "算法"), tags);
    }

    private static void login(long userId, List<SysRole> roles) {
        SysUser user = new SysUser(userId);
        user.setRoles(roles);
        LoginUser loginUser = new LoginUser(user, Set.of());
        loginUser.setUserId(userId);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(loginUser, null, List.of()));
    }

    private static SysRole role(long roleId, String roleKey) {
        SysRole role = new SysRole(roleId);
        role.setRoleKey(roleKey);
        return role;
    }

    private static KnowsPermissionResource row(Long roleId, String tag, Integer permission) {
        KnowsPermissionResource resource = new KnowsPermissionResource();
        resource.setRoleId(roleId);
        resource.setResourceTag(tag);
        resource.setPermission(permission);
        return resource;
    }
}
