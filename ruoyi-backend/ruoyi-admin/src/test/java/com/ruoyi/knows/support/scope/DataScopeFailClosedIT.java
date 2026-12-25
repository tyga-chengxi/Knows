package com.ruoyi.knows.support.scope;

import cn.hutool.cache.Cache;
import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.framework.config.knows.DataScopeInterceptor;
import com.ruoyi.knows.scope.KnowsDataScopeResolver;
import com.ruoyi.knows.support.AbstractIsolatedDbIT;
import com.ruoyi.knows.support.factories.SecurityTestSupport;
import com.ruoyi.knows.support.factories.TestUserFactory;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.lang.reflect.Field;
import java.sql.SQLException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * L2 独立隔离库：数据范围解析与拦截器 fail-closed（缺配置/未知值/空角色/多角色取最严；未覆盖 SQL 形状一律拒绝）。
 */
class DataScopeFailClosedIT extends AbstractIsolatedDbIT {

    @Autowired
    private KnowsDataScopeResolver dataScopeResolver;
    @Autowired
    private TestUserFactory userFactory;
    @Autowired
    private SecurityTestSupport security;

    @Test
    void resolverFailsClosedForMissingConfigUnknownValueAndNotLoggedIn() {
        String original4 = readScope(4L);
        String original3 = readScope(3L);
        try {
            // 缺配置行 → S
            jdbc().update("DELETE FROM sys_data_scope WHERE role_id = ?", 4L);
            clearScopeCache();
            LoginUser role4User = userFactory.createUser(4L);
            security.login(role4User);
            assertThat(dataScopeResolver.resolveScopeType(role4User.getUserId())).isEqualTo("S");

            // 未知范围值 → S
            writeScope(3L, "Q");
            LoginUser role3User = userFactory.createUser(3L);
            security.login(role3User);
            assertThat(dataScopeResolver.resolveScopeType(role3User.getUserId())).isEqualTo("S");

            // 未登录 → S
            security.logout();
            assertThat(dataScopeResolver.resolveScopeType(123456L)).isEqualTo("S");
        } finally {
            restoreScope(4L, original4);
            restoreScope(3L, original3);
        }
    }

    @Test
    void resolverReturnsExplicitAAndD() {
        String original5 = readScope(5L);
        String original4 = readScope(4L);
        try {
            writeScope(5L, "A");
            LoginUser role5User = userFactory.createUser(5L);
            security.login(role5User);
            assertThat(dataScopeResolver.resolveScopeType(role5User.getUserId())).isEqualTo("A");

            writeScope(4L, "D");
            LoginUser role4User = userFactory.createUser(4L);
            security.login(role4User);
            assertThat(dataScopeResolver.resolveScopeType(role4User.getUserId())).isEqualTo("D");
        } finally {
            restoreScope(5L, original5);
            restoreScope(4L, original4);
        }
    }

    @Test
    void resolverPicksStrictestAcrossMultipleRoles() {
        String original5 = readScope(5L);
        String original4 = readScope(4L);
        try {
            LoginUser baseUser = userFactory.createUser(5L);
            jdbc().update("INSERT INTO sys_user_role(user_id, role_id) VALUES (?, ?)", baseUser.getUserId(), 4L);
            LoginUser multiRoleUser = userFactory.loadLoginUser(baseUser.getUserId());
            security.login(multiRoleUser);

            writeScope(5L, "A");
            writeScope(4L, "D");
            assertThat(dataScopeResolver.resolveScopeType(multiRoleUser.getUserId())).isEqualTo("D");

            writeScope(5L, "D");
            writeScope(4L, "S");
            assertThat(dataScopeResolver.resolveScopeType(multiRoleUser.getUserId())).isEqualTo("S");

            writeScope(5L, "S");
            writeScope(4L, "D");
            assertThat(dataScopeResolver.resolveScopeType(multiRoleUser.getUserId())).isEqualTo("S");

            writeScope(5L, "A");
            writeScope(4L, "A");
            assertThat(dataScopeResolver.resolveScopeType(multiRoleUser.getUserId())).isEqualTo("A");
        } finally {
            restoreScope(5L, original5);
            restoreScope(4L, original4);
        }
    }

    @Test
    void resolverEmptyRolesFailsClosed() {
        LoginUser user = userFactory.createUser(5L);
        jdbc().update("DELETE FROM sys_user_role WHERE user_id = ?", user.getUserId());
        LoginUser noRoleUser = userFactory.loadLoginUser(user.getUserId());
        security.login(noRoleUser);
        assertThat(dataScopeResolver.resolveScopeType(user.getUserId())).isEqualTo("S");
    }

    @Test
    void interceptorAddsSelfConditionWithAliasAndParenthesizesOriginalWhere() throws Exception {
        LoginUser user = userFactory.createUser(5L);
        security.login(user);
        String uid = String.valueOf(user.getUserId());

        String withAlias = intercept(
                "SELECT s.* FROM knows_interview_session s WHERE s.status = '0'").getSql();
        assertThat(withAlias).containsPattern("s\\.user_id\\s*=\\s*" + uid);
        assertThat(withAlias).containsPattern("\\(\\s*s\\.status\\s*=\\s*'0'\\s*\\)\\s+AND\\b");

        String orWhere = intercept(
                "SELECT * FROM knows_interview_session WHERE status = '0' OR status = '1'").getSql();
        assertThat(orWhere).containsPattern(
                "\\(\\s*status\\s*=\\s*'0'\\s+OR\\s+status\\s*=\\s*'1'\\s*\\)\\s+AND\\b");
        assertThat(orWhere).containsPattern("knows_interview_session\\.user_id\\s*=\\s*" + uid);

        String noAlias = intercept(
                "SELECT * FROM knows_interview_session WHERE status = '0'").getSql();
        assertThat(noAlias).containsPattern("knows_interview_session\\.user_id\\s*=\\s*" + uid);

        String noWhere = intercept("SELECT * FROM knows_interview_session").getSql();
        assertThat(noWhere).containsPattern("WHERE\\s+knows_interview_session\\.user_id\\s*=\\s*" + uid);

        String countSql = intercept(
                "SELECT COUNT(*) AS total FROM knows_interview_session WHERE status = '0'").getSql();
        assertThat(countSql).containsPattern("knows_interview_session\\.user_id\\s*=\\s*" + uid);
    }

    @Test
    void interceptorUsesDeptColumnForDScopeAndFailsClosedForUnknownScope() {
        String original4 = readScope(4L);
        String original3 = readScope(3L);
        try {
            writeScope(4L, "D");
            LoginUser role4User = userFactory.createUser(4L);
            security.login(role4User);
            String deptSql = unwrap(() -> intercept("SELECT * FROM knows_interview_session").getSql());
            assertThat(deptSql).containsPattern("dept_id\\s*=\\s*105");
            assertThat(deptSql).doesNotContain("user_id");

            writeScope(3L, "Z");
            LoginUser role3User = userFactory.createUser(3L);
            security.login(role3User);
            String unknownSql = unwrap(
                    () -> intercept("SELECT * FROM knows_interview_session WHERE status = '0'").getSql());
            assertThat(unknownSql).containsPattern(
                    "knows_interview_session\\.user_id\\s*=\\s*" + role3User.getUserId());
        } finally {
            restoreScope(4L, original4);
            restoreScope(3L, original3);
        }
    }

    @Test
    void interceptorSkipsAdminExplicitAUnloggedAndNonTargetTable() throws Exception {
        String joinSql = "SELECT s.* FROM knows_interview_session s JOIN sys_user u ON s.user_id = u.user_id";

        LoginUser admin = userFactory.loadLoginUser(1L);
        security.login(admin);
        assertThat(intercept(joinSql).getSql()).isEqualTo(joinSql);

        String original5 = readScope(5L);
        try {
            writeScope(5L, "A");
            LoginUser role5User = userFactory.createUser(5L);
            security.login(role5User);
            assertThat(intercept(joinSql).getSql()).isEqualTo(joinSql);
        } finally {
            restoreScope(5L, original5);
        }

        security.logout();
        assertThat(intercept(joinSql).getSql()).isEqualTo(joinSql);

        String otherTableSql = "SELECT * FROM sys_user";
        assertThat(intercept(otherTableSql).getSql()).isEqualTo(otherTableSql);
    }

    @Test
    void interceptorRejectsUnsupportedSqlShapesForRestrictedScope() {
        LoginUser user = userFactory.createUser(5L);
        security.login(user);

        assertRejected("SELECT s.* FROM knows_interview_session s JOIN sys_user u ON s.user_id = u.user_id");
        assertRejected("SELECT * FROM knows_interview_session WHERE user_id IN "
                + "(SELECT user_id FROM sys_user)");
        assertRejected("SELECT * FROM knows_interview_session UNION "
                + "SELECT * FROM knows_interview_session");
        assertRejected("WITH t AS (SELECT 1 AS x) SELECT * FROM knows_interview_session");
        assertRejected("SELECT * FROM knows_interview_session WHERE (");
        assertRejected("(SELECT * FROM knows_interview_session)");
        assertRejected("SELECT * FROM sys_user WHERE remark = 'knows_interview_session'");
        assertRejected("UPDATE knows_interview_session SET status = '1'");
    }

    private BoundSql intercept(String sql) throws SQLException {
        BoundSql boundSql = new BoundSql(new Configuration(), sql, List.of(), null);
        new DataScopeInterceptor().beforeQuery(null, null, null, null, null, boundSql);
        return boundSql;
    }

    private void assertRejected(String sql) {
        assertThatThrownBy(() -> intercept(sql))
                .as("应拒绝 SQL: %s", sql)
                .isInstanceOf(SQLException.class);
    }

    private interface SqlSupplier {
        String get() throws SQLException;
    }

    private String unwrap(SqlSupplier supplier) {
        try {
            return supplier.get();
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private String readScope(long roleId) {
        List<String> values = jdbc().queryForList(
                "SELECT scope_type FROM sys_data_scope WHERE role_id = ?", String.class, roleId);
        return values.isEmpty() ? null : values.get(0);
    }

    private void writeScope(long roleId, String scopeType) {
        int updated = jdbc().update(
                "UPDATE sys_data_scope SET scope_type = ? WHERE role_id = ?", scopeType, roleId);
        if (updated == 0) {
            jdbc().update("INSERT INTO sys_data_scope(role_id, scope_type, create_by, create_time) "
                    + "VALUES (?, ?, 'it', NOW())", roleId, scopeType);
        }
        clearScopeCache();
    }

    private void restoreScope(long roleId, String original) {
        if (original == null) {
            jdbc().update("DELETE FROM sys_data_scope WHERE role_id = ?", roleId);
        } else {
            int updated = jdbc().update(
                    "UPDATE sys_data_scope SET scope_type = ? WHERE role_id = ?", original, roleId);
            if (updated == 0) {
                jdbc().update("INSERT INTO sys_data_scope(role_id, scope_type, create_by, create_time) "
                        + "VALUES (?, ?, 'it', NOW())", roleId, original);
            }
        }
        clearScopeCache();
    }

    private static void clearScopeCache() {
        try {
            Field field = KnowsDataScopeResolver.class.getDeclaredField("SCOPE_CACHE");
            field.setAccessible(true);
            Object value = field.get(null);
            if (value instanceof Cache<?, ?> cache) {
                cache.clear();
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("清理 SCOPE_CACHE 失败", e);
        }
    }
}
