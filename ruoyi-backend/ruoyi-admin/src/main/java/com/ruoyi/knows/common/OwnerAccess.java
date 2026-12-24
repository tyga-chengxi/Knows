package com.ruoyi.knows.common;

import com.ruoyi.common.core.domain.entity.SysRole;
import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.common.utils.SecurityUtils;
import org.springframework.security.core.parameters.P;

/**
 * @描述: 公共数据管理放行
 * @作者: 太馨元
 * @创建时间: 2026/8/24 14:08
 */
public final class OwnerAccess {

        public static  final String OP_ROLE_KEY="knowledge";


        private OwnerAccess(){}


        //登录态
        public static Long currentUserId(){
            return SecurityUtils.getUserId();
        }

        //当前登录用户主系统角色ID（配额绑定系统角色；无角色返回 null=额度视为不限）
        public static Long currentRoleId(){
            LoginUser loginUser=SecurityUtils.getLoginUser();
            if(loginUser==null||loginUser.getUser()==null)  return  null;
            java.util.List<SysRole> roles=loginUser.getUser().getRoles();
            if(roles==null||roles.isEmpty())  return  null;
            return roles.get(0).getRoleId();
        }

        //用户权限
        public static boolean canManagePublic(){
            LoginUser loginUser=SecurityUtils.getLoginUser();
            if(loginUser==null)  return  false;
            if ((loginUser.getUser().isAdmin())) return true;
            return loginUser.getUser().getRoles().stream()
                    .map(SysRole::getRoleKey)
                    .anyMatch(OP_ROLE_KEY::equals);
        }

        //某条记录当前用户是否可管理
        public static boolean canManage(String ownerType ,Long ownerUserId){
            if ("P".equals(ownerType) ){
                return canManagePublic();

            }
            return ownerUserId!=null&&ownerUserId.equals(currentUserId());

        }

        //某条记录当前用户是否可使用（使用语义，区别于 canManage 的管理语义）
        //公共数据（P）任意登录用户可用；个人数据（U）仅归属本人可用
        public static boolean canUse(String ownerType ,Long ownerUserId){
            if (SecurityUtils.getLoginUser() == null) {
                return false;
            }
            if ("P".equals(ownerType) ){
                return true;
            }
            return ownerUserId!=null&&ownerUserId.equals(currentUserId());
        }

}