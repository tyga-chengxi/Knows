package com.ruoyi.framework.config.knows;

import com.baomidou.mybatisplus.core.toolkit.PluginUtils;
import com.baomidou.mybatisplus.extension.plugins.inner.InnerInterceptor;
import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.common.core.scope.DataScopeResolver;
import com.ruoyi.common.core.spring.SpringContextHolder;
import com.ruoyi.common.utils.SecurityUtils;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.LongValue;
import net.sf.jsqlparser.expression.Parenthesis;
import net.sf.jsqlparser.expression.operators.conditional.AndExpression;
import net.sf.jsqlparser.expression.operators.relational.EqualsTo;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.schema.Table;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.select.PlainSelect;
import net.sf.jsqlparser.statement.select.Select;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.session.ResultHandler;
import org.apache.ibatis.session.RowBounds;

import java.sql.SQLException;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * MyBatis-Plus 数据权限拦截器（fail-closed）
 * 运行时通过 SpringContextHolder 延迟获取 DataScopeResolver，避免循环依赖。
 * 支持：A全平台、D本部门、S本人；无登录态（定时/内部任务）与管理员放行；
 * 其余范围对目标会话表的未覆盖 SQL 形状（解析失败/非 PlainSelect/with/join/子查询/非目标表）一律拒绝。
 *
 * @author ruoyi
 */
public class DataScopeInterceptor implements InnerInterceptor {

    private static final String TABLE_SESSION = "knows_interview_session";
    private static final Pattern SELECT_WORD = Pattern.compile("(?i)\\bselect\\b");

    @Override
    public void beforeQuery(Executor executor, MappedStatement ms, Object parameter,
                            RowBounds rowBounds, ResultHandler resultHandler, BoundSql boundSql) throws SQLException {
        String sql = boundSql.getSql();
        if (sql == null || !sql.toLowerCase(Locale.ROOT).contains(TABLE_SESSION)) {
            return;
        }

        LoginUser loginUser;
        try {
            loginUser = SecurityUtils.getLoginUser();
        } catch (Exception e) {
            return;
        }
        if (loginUser == null || loginUser.getUser() == null || loginUser.getUser().isAdmin()) {
            return;
        }

        // 运行时延迟获取 resolver；null/未知范围按最严格的 S 处理
        String scopeType = resolveScopeType(loginUser.getUserId());
        if ("A".equals(scopeType)) {
            return;
        }
        if (!"D".equals(scopeType)) {
            scopeType = "S";
        }

        if (countSelectWords(sql) > 1) {
            throw new SQLException("数据权限拦截：目标表查询包含子查询/联合查询，已拒绝执行");
        }
        Statement statement;
        try {
            statement = CCJSqlParserUtil.parse(sql);
        } catch (Exception e) {
            throw new SQLException("数据权限拦截：SQL 解析失败，已拒绝执行", e);
        }
        if (!(statement instanceof Select select) || !(select.getSelectBody() instanceof PlainSelect plainSelect)) {
            throw new SQLException("数据权限拦截：仅支持简单单表查询，已拒绝执行");
        }
        if (plainSelect.getWithItemsList() != null && !plainSelect.getWithItemsList().isEmpty()) {
            throw new SQLException("数据权限拦截：不支持 WITH 查询，已拒绝执行");
        }
        if (plainSelect.getJoins() != null && !plainSelect.getJoins().isEmpty()) {
            throw new SQLException("数据权限拦截：不支持 JOIN 查询，已拒绝执行");
        }
        if (!(plainSelect.getFromItem() instanceof Table table)
                || table.getName() == null
                || !TABLE_SESSION.equalsIgnoreCase(table.getName().replace("`", ""))) {
            throw new SQLException("数据权限拦截：仅支持查询目标会话表，已拒绝执行");
        }

        String qualifier = table.getAlias() != null && table.getAlias().getName() != null
                && !table.getAlias().getName().isBlank()
                ? table.getAlias().getName() : table.getName();
        Expression condition = buildCondition(scopeType, loginUser, qualifier);
        Expression where = plainSelect.getWhere();
        plainSelect.setWhere(where == null ? condition : new AndExpression(new Parenthesis(where), condition));
        PluginUtils.mpBoundSql(boundSql).sql(select.toString());
    }

    private int countSelectWords(String sql) {
        Matcher matcher = SELECT_WORD.matcher(sql);
        int count = 0;
        while (matcher.find()) {
            count++;
            if (count > 1) {
                return count;
            }
        }
        return count;
    }

    private Expression buildCondition(String scopeType, LoginUser user, String qualifier) {
        String columnName = "D".equals(scopeType) ? "dept_id" : "user_id";
        Long rawValue = "D".equals(scopeType) ? user.getDeptId() : user.getUserId();
        long value = rawValue == null ? -1L : rawValue;
        return new EqualsTo()
                .withLeftExpression(new Column(new Table(qualifier), columnName))
                .withRightExpression(new LongValue(value));
    }

    private String resolveScopeType(Long userId) {
        try {
            DataScopeResolver resolver = SpringContextHolder.getBean(DataScopeResolver.class);
            String scope = resolver == null ? null : resolver.resolveScopeType(userId);
            return scope == null ? "S" : scope;
        } catch (Exception e) {
            return "S";
        }
    }
}
