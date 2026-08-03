package com.ruoyi.framework.config.knows;

import com.baomidou.mybatisplus.core.toolkit.PluginUtils;
import com.baomidou.mybatisplus.extension.plugins.inner.InnerInterceptor;
import com.ruoyi.common.core.scope.DataScopeResolver;
import com.ruoyi.common.core.spring.SpringContextHolder;
import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.common.utils.SecurityUtils;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.LongValue;
import net.sf.jsqlparser.expression.operators.conditional.AndExpression;
import net.sf.jsqlparser.expression.operators.relational.EqualsTo;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.schema.Table;
import net.sf.jsqlparser.statement.select.PlainSelect;
import net.sf.jsqlparser.statement.select.Select;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.session.ResultHandler;
import org.apache.ibatis.session.RowBounds;

import java.sql.SQLException;

/**
 * MyBatis-Plus 数据权限拦截器
 * 运行时通过 SpringUtil 延迟获取 DataScopeResolver，避免循环依赖
 * 支持：A全平台、D本部门、S本人
 *
 * @author ruoyi
 */
public class DataScopeInterceptor implements InnerInterceptor {

    private static final String TABLE_SESSION = "knows_interview_session";

    @Override
    public void beforeQuery(Executor executor, MappedStatement ms, Object parameter,
                            RowBounds rowBounds, ResultHandler resultHandler, BoundSql boundSql) throws SQLException {
        String sql = boundSql.getSql();
        if (!sql.contains(TABLE_SESSION)) return;

        LoginUser loginUser;
        try {
            loginUser = SecurityUtils.getLoginUser();
        } catch (Exception e) {
            return;
        }
        if (loginUser == null || loginUser.getUser().isAdmin()) return;

        // 运行时延迟获取 resolver，避免 sqlSessionFactory 初始化时循环依赖
        String scopeType = resolveScopeType(loginUser.getUserId());
        if (scopeType == null || "A".equals(scopeType)) return;

        try {
            Select select = (Select) CCJSqlParserUtil.parse(sql);
            if (!(select.getSelectBody() instanceof PlainSelect plainSelect)) return;
            if (!isTargetTable(plainSelect)) return;

            Expression condition = buildCondition(scopeType, loginUser);
            if (condition == null) return;

            Expression where = plainSelect.getWhere();
            plainSelect.setWhere(where == null ? condition : new AndExpression(where, condition));

            PluginUtils.mpBoundSql(boundSql).sql(select.toString());
        } catch (Exception e) {
            // 解析异常跳过
        }
    }

    private boolean isTargetTable(PlainSelect select) {
        if (select.getFromItem() instanceof Table table) {
            return TABLE_SESSION.equals(table.getName().toLowerCase());
        }
        return false;
    }

    private Expression buildCondition(String scopeType, LoginUser user) {
        return switch (scopeType) {
            case "S" -> new EqualsTo()
                    .withLeftExpression(new Column("user_id"))
                    .withRightExpression(new LongValue(user.getUserId()));
            case "D" -> new EqualsTo()
                    .withLeftExpression(new Column("dept_id"))
                    .withRightExpression(new LongValue(user.getDeptId()));
            default -> null;
        };
    }

    private String resolveScopeType(Long userId) {
        try {
            DataScopeResolver resolver = SpringContextHolder.getBean(DataScopeResolver.class);
            return resolver.resolveScopeType(userId);
        } catch (Exception e) {
            return null;
        }
    }
}
