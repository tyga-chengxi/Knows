package com.ruoyi.knows.scope;

import cn.hutool.cache.Cache;
import cn.hutool.cache.CacheUtil;
import com.ruoyi.common.core.scope.DataScopeResolver;
import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.common.utils.SecurityUtils;
import com.ruoyi.knows.domain.SysDataScope;
import com.ruoyi.knows.mapper.SysDataScopeMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 数据范围解析器实现
 * 从 sys_data_scope 表读取角色维度数据范围，带5分钟本地缓存
 *
 * @author ruoyi
 */
@Component
public class KnowsDataScopeResolver implements DataScopeResolver {

    /** 角色范围缓存（roleId → scopeType），5分钟过期 */
    private static final Cache<Long, String> SCOPE_CACHE = CacheUtil.newTimedCache(300_000);

    @Autowired
    private SysDataScopeMapper dataScopeMapper;

    @Override
    public String resolveScopeType(Long userId) {
        // 获取当前用户所有角色，取第一个非A的范围
        try {
            LoginUser loginUser = SecurityUtils.getLoginUser();
            if (loginUser == null) return "S"; // 默认本人

            return loginUser.getUser().getRoles().stream()
                    .map(role -> SCOPE_CACHE.get(role.getRoleId(),
                            () -> {
                                SysDataScope scope = dataScopeMapper.selectByRoleId(role.getRoleId());
                                return scope != null ? scope.getScopeType() : null;
                            }))
                    .filter(t -> t != null && !"A".equals(t))
                    .findFirst()
                    .orElse("A"); // 全部角色都是A或未配置 → 不拦截
        } catch (Exception e) {
            return "S"; // 异常时默认本人
        }
    }
}
