import router from './router'
import { ElMessage } from 'element-plus'
import NProgress from 'nprogress'
import 'nprogress/nprogress.css'
import { getToken } from '@/utils/auth'
import { isHttp, isPathMatch } from '@/utils/validate'
import { isRelogin } from '@/utils/request'
import { buildLoginRedirect, resolveAuthorizedTarget } from '@/utils/routeGuard'
import useUserStore from '@/store/modules/user'
import useLockStore from '@/store/modules/lock'
import useSettingsStore from '@/store/modules/settings'
import usePermissionStore from '@/store/modules/permission'

NProgress.configure({ showSpinner: false })

const whiteList = ['/login', '/register']

const isWhiteList = (path) => {
  return whiteList.some(pattern => isPathMatch(pattern, path))
}

router.beforeEach(async (to, from) => {
  NProgress.start()
  if (getToken()) {
    to.meta.title && useSettingsStore().setTitle(to.meta.title)
    const isLock = useLockStore().isLock
    if (to.path === '/login') {
      NProgress.done()
      return { path: '/' }
    }
    if (isWhiteList(to.path)) {
      return true
    }
    if (isLock && to.path !== '/lock') {
      NProgress.done()
      return { path: '/lock' }
    }
    if (!isLock && to.path === '/lock') {
      NProgress.done()
      return { path: '/' }
    }
    if (useUserStore().roles.length === 0) {
      isRelogin.show = true
      try {
        // 拉取user_info信息
        await useUserStore().getInfo()
        isRelogin.show = false
        // 根据roles权限生成可访问的路由
        const permissionStore = usePermissionStore()
        const accessRoutes = await permissionStore.generateRoutes()
        accessRoutes.forEach(route => {
          if (!isHttp(route.path)) {
            permissionStore.registerRoute(route)
          }
        })
        // 登录后回跳目标按新角色可达路由二次校验，避免跨角色直落 404
        if (from.path === '/login') {
          const authorizedTarget = resolveAuthorizedTarget(to.fullPath, router)
          if (authorizedTarget === '/' && to.path !== '/' && to.path !== '/index') {
            return { path: '/', replace: true }
          }
        }
        // 重新导航到目标路由，确保动态路由已注册
        return { ...to, replace: true }
      } catch (err) {
        isRelogin.show = false
        await useUserStore().logOut()
        ElMessage.error(err?.message || err || '获取用户信息失败，请重新登录')
        NProgress.done()
        return buildLoginRedirect(to.fullPath)
      }
    }
    return true
  } else {
    // 没有token
    if (isWhiteList(to.path)) {
      // 在免登录白名单，直接进入
      return true
    }
    NProgress.done()
    return buildLoginRedirect(to.fullPath) // 否则全部重定向到登录页
  }
})

router.afterEach(() => {
  NProgress.done()
})
