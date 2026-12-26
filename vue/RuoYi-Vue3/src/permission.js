import router from './router'
import { ElMessage } from 'element-plus'
import NProgress from 'nprogress'
import 'nprogress/nprogress.css'
import { getEffectiveToken } from '@/knows-core/authSession'
import { isHttp, isPathMatch } from '@/utils/validate'
import { isRelogin } from '@/utils/request'
import { buildLoginRedirect, normalizeSafeRedirect, resolveAuthorizedTarget } from '@/utils/routeGuard'
import useUserStore from '@/store/modules/user'
import useLockStore from '@/store/modules/lock'
import useSettingsStore from '@/store/modules/settings'
import usePermissionStore from '@/store/modules/permission'

NProgress.configure({ showSpinner: false })

const whiteList = ['/login', '/register', '/app/login']
const ADMIN_ROLES = new Set(['admin', 'knowledge', 'common', 'visitor'])

const isWhiteList = (path) => {
  return whiteList.some(pattern => isPathMatch(pattern, path))
}

const isLoginPath = (path) => path === '/login' || path === '/app/login'

// 角色 5（seeker）默认落 C 端 /app/start，管理员/运营/访客默认落后台 /index
const resolveDefaultHome = (roles = []) => {
  if (!Array.isArray(roles) || roles.length === 0) {
    return '/index'
  }
  const hasAdminRole = roles.some(role => ADMIN_ROLES.has(role))
  if (!hasAdminRole && roles.includes('seeker')) {
    return '/app/start'
  }
  return '/index'
}

const buildTargetLoginRedirect = (fullPath) => {
  if (typeof fullPath === 'string' && fullPath.startsWith('/app')) {
    const safe = normalizeSafeRedirect(fullPath, '')
    if (!safe || safe === '/' || safe === '/app' || safe === '/app/login') {
      return '/app/login'
    }
    return `/app/login?redirect=${encodeURIComponent(safe)}`
  }
  return buildLoginRedirect(fullPath)
}

router.beforeEach(async (to, from) => {
  NProgress.start()
  let hasToken = Boolean(getEffectiveToken())
  if (!hasToken && !isWhiteList(to.path)) {
    try {
      // 内存 Access Token 缺失（如页面刷新）时尝试一次静默单飞刷新（存在 HttpOnly Refresh Cookie 即自动续期）
      await useUserStore().refreshAuthSession()
      hasToken = Boolean(getEffectiveToken())
    } catch {
      hasToken = false
    }
  }
  if (hasToken) {
    useUserStore().bindAuthSync()
    to.meta.title && useSettingsStore().setTitle(to.meta.title)
    const isLock = useLockStore().isLock
    if (isLoginPath(to.path)) {
      NProgress.done()
      const roles = useUserStore().roles
      return { path: roles.length > 0 ? resolveDefaultHome(roles) : '/' }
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
        const defaultHome = resolveDefaultHome(useUserStore().roles)
        if ((to.path === '/' || to.path === '/index') && defaultHome === '/app/start') {
          return { path: defaultHome, replace: true }
        }
        // 登录后回跳目标按新角色可达路由二次校验，避免跨角色直落 404
        if (isLoginPath(from.path)) {
          const authorizedTarget = resolveAuthorizedTarget(to.fullPath, router)
          if (authorizedTarget === '/' && to.path !== '/' && to.path !== '/index') {
            return { path: defaultHome, replace: true }
          }
        }
        // 重新导航到目标路由，确保动态路由已注册
        return { ...to, replace: true }
      } catch (err) {
        isRelogin.show = false
        await useUserStore().logOut()
        ElMessage.error(err?.message || err || '获取用户信息失败，请重新登录')
        NProgress.done()
        return buildTargetLoginRedirect(to.fullPath)
      }
    }
    if ((to.path === '/' || to.path === '/index') && resolveDefaultHome(useUserStore().roles) === '/app/start') {
      NProgress.done()
      return { path: '/app/start', replace: true }
    }
    return true
  } else {
    // 没有token
    if (isWhiteList(to.path)) {
      // 在免登录白名单，直接进入
      return true
    }
    NProgress.done()
    return buildTargetLoginRedirect(to.fullPath) // 否则全部重定向到登录页
  }
})

router.afterEach(() => {
  NProgress.done()
})
