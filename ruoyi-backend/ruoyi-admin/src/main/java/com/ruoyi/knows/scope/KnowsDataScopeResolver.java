package com.ruoyi.knows.scope;

import cn.hutool.cache.Cache;
import cn.hutool.cache.CacheUtil;
import com.ruoyi.common.core.domain.entity.SysRole;
import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.common.core.scope.DataScopeResolver;
import com.ruoyi.common.utils.SecurityUtils;
import com.ruoyi.knows.domain.SysDataScope;
import com.ruoyi.knows.mapper.SysDataScopeMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;

/**
 * 数据范围解析器实现
 * 从 sys_data_scope 表读取角色维度数据范围，带5分钟本地缓存。
 * fail-closed：缺失配置/空角色/未知范围/异常均返回 S；多角色取最严格（S > D > A）；仅全部角色显式 A 才返回 A。
 *
 * @author ruoyi
 */
@Component
public class KnowsDataScopeResolver implements DataScopeResolver {

    /** 角色范围缓存（roleId → 归一化后的 scopeType），5分钟过期 */
    private static final Cache<Long, String> SCOPE_CACHE = CacheUtil.newTimedCache(300_000);

    @Autowired
    private SysDataScopeMapper dataScopeMapper;

    @Override
    public String resolveScopeType(Long userId) {
        try {
            LoginUser loginUser = SecurityUtils.getLoginUser();
            if (loginUser == null || loginUser.getUser() == null) {
                return "S";
            }
            List<SysRole> roles = loginUser.getUser().getRoles();
            if (roles == null || roles.isEmpty()) {
                return "S";
            }
            String strictest = "A";
            for (SysRole role : roles) {
                String normalized;
                if (role == null || role.getRoleId() == null) {
                    normalized = "S";
                } else {
                    Long roleId = role.getRoleId();
                    normalized = normalizeScopeType(SCOPE_CACHE.get(roleId, () -> {
                        SysDataScope scope = dataScopeMapper.selectByRoleId(roleId);
                        return normalizeScopeType(scope != null ? scope.getScopeType() : null);
                    }));
                }
                strictest = stricter(strictest, normalized);
            }
            return strictest;
        } catch (Exception e) {
            return "S";
        }
    }

    /** 仅显式 A/D 保留，其余（含 null、空串、未知值）一律按 S 处理 */
    private static String normalizeScopeType(String raw) {
        if (raw == null) {
            return "S";
        }
        return switch (raw.trim().toUpperCase(Locale.ROOT)) {
            case "A" -> "A";
            case "D" -> "D";
            default -> "S";
        };
    }

    /** 取更严格的范围：S > D > A */
    private static String stricter(String left, String right) {
        if ("S".equals(left) || "S".equals(right)) {
            return "S";
        }
        if ("D".equals(left) || "D".equals(right)) {
            return "D";
        }
        return "A";
    }
}
