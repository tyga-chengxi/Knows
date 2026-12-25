import { beforeEach, describe, expect, it, vi } from 'vitest'
import { createPinia, defineStore, setActivePinia } from 'pinia'
import {
  buildLoginRedirect,
  buildPostLoginTarget,
  normalizeSafeRedirect,
  resolveAuthorizedTarget
} from '@/utils/routeGuard'

// 若依 store 使用 unplugin-auto-import 注入 defineStore，Node 单测环境手动挂到全局
globalThis.defineStore = defineStore

const mocks = vi.hoisted(() => ({
  getRouters: vi.fn(),
  logoutApi: vi.fn(),
  removeToken: vi.fn(),
  getToken: vi.fn(() => 'mock-token'),
  setToken: vi.fn(),
  addRoute: vi.fn(),
  hasPermiOr: vi.fn(() => true),
  hasRoleOr: vi.fn(() => true)
}))

vi.mock('@/api/menu', () => ({ getRouters: mocks.getRouters }))
vi.mock('@/api/login', () => ({ login: vi.fn(), logout: mocks.logoutApi, getInfo: vi.fn() }))
vi.mock('@/utils/auth', () => ({
  getToken: mocks.getToken,
  setToken: mocks.setToken,
  removeToken: mocks.removeToken
}))
vi.mock('@/plugins/auth', () => ({
  default: { hasPermiOr: mocks.hasPermiOr, hasRoleOr: mocks.hasRoleOr }
}))
vi.mock('@/plugins/cache', () => ({ default: { session: { set: vi.fn() } } }))
vi.mock('@/store/modules/lock', () => ({ default: () => ({ unlockScreen: vi.fn() }) }))
vi.mock('@/assets/images/profile.jpg', () => ({ default: 'avatar.jpg' }))
vi.mock('element-plus', () => ({ ElMessageBox: { confirm: vi.fn() } }))
vi.mock('@/layout/index', () => ({ default: { name: 'Layout' } }))
vi.mock('@/components/ParentView', () => ({ default: { name: 'ParentView' } }))
vi.mock('@/layout/components/InnerLink', () => ({ default: { name: 'InnerLink' } }))
vi.mock('@/router', () => ({
  default: { addRoute: mocks.addRoute },
  constantRoutes: [{ path: '/index' }],
  dynamicRoutes: [{ path: '/knows/chat', permissions: ['knows:chat:history'] }]
}))

describe('routeGuard 纯函数校验', () => {
  it('normalizeSafeRedirect 允许合法站内路径并保留查询串与锚点', () => {
    expect(normalizeSafeRedirect('/knows/chat?sessionId=abc&tab=1#top')).toBe(
      '/knows/chat?sessionId=abc&tab=1#top'
    )
    expect(normalizeSafeRedirect('%2Fknows%2Freview%3Fstatus%3D1')).toBe('/knows/review?status=1')
    expect(normalizeSafeRedirect(['/knows/start', '/other'])).toBe('/knows/start')
  })

  it('normalizeSafeRedirect 拦截外链、双斜杠、反斜杠、控制字符与循环页', () => {
    const unsafeInputs = [
      '',
      '   ',
      null,
      undefined,
      'https://evil.example/phish',
      'http://evil.example',
      '//evil.example/path',
      '%2F%2Fevil.example',
      '/\\evil.example',
      'javascript:alert(1)',
      '/knows/start\r\nSet-Cookie: a=1',
      '%E0%A4%A', // 非法百分比编码
      '/login',
      '/login?redirect=/knows/start',
      '/register',
      '/401',
      '/404',
      '/lock'
    ]
    for (const bad of unsafeInputs) {
      expect(normalizeSafeRedirect(bad)).toBe('/')
    }
  })

  it('buildLoginRedirect 对含多参数深链正确编码，对首页与受限页返回纯 /login', () => {
    expect(buildLoginRedirect('/knows/chat?sessionId=s1&mode=strict')).toBe(
      '/login?redirect=%2Fknows%2Fchat%3FsessionId%3Ds1%26mode%3Dstrict'
    )
    expect(buildLoginRedirect('/')).toBe('/login')
    expect(buildLoginRedirect('/login')).toBe('/login')
    expect(buildLoginRedirect('//evil.example')).toBe('/login')
  })

  it('buildPostLoginTarget 合并额外查询参数且不破坏深链参数与外链防线', () => {
    expect(
      buildPostLoginTarget('/knows/chat?sessionId=s1', { redirect: '/knows/chat?sessionId=s1' })
    ).toBe('/knows/chat?sessionId=s1')
    expect(
      buildPostLoginTarget('/knows/start?resumeId=9#step1', { redirect: '/x', from: 'mail' })
    ).toBe('/knows/start?resumeId=9&from=mail#step1')
    expect(buildPostLoginTarget('https://evil.example', { tab: 'a' })).toBe('/?tab=a')
  })

  it('resolveAuthorizedTarget 放行已授权路由，拦截 404 通配、空匹配与解析异常', () => {
    const router = {
      resolve: vi.fn((path) => {
        if (path.startsWith('/knows/chat')) {
          return { path: '/knows/chat', matched: [{ path: '/knows/chat', name: 'KnowsChat' }] }
        }
        if (path === '/system/user') {
          return { path: '/system/user', matched: [{ path: '/:pathMatch(.*)*' }] }
        }
        if (path === '/broken') {
          throw new Error('resolve error')
        }
        return { path, matched: [] }
      })
    }

    expect(resolveAuthorizedTarget('/knows/chat?sessionId=42', router)).toBe(
      '/knows/chat?sessionId=42'
    )
    expect(resolveAuthorizedTarget('/system/user', router)).toBe('/')
    expect(resolveAuthorizedTarget('/unknown', router)).toBe('/')
    expect(resolveAuthorizedTarget('/broken', router)).toBe('/')
    expect(resolveAuthorizedTarget('//evil.example', router)).toBe('/')
  })
})

describe('permission / user 异常恢复与动态路由卸载', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    vi.clearAllMocks()
  })

  it('generateRoutes 在 getRouters 失败时显式 reject，不永久悬挂', async () => {
    mocks.getRouters.mockRejectedValueOnce(new Error('network down'))
    const { default: usePermissionStore } = await import('@/store/modules/permission')
    const permissionStore = usePermissionStore()

    await expect(permissionStore.generateRoutes()).rejects.toThrow('network down')
  })

  it('registerRoute 与 resetRoutes 卸载所有动态路由并清空权限菜单状态', async () => {
    const removeDyn = vi.fn()
    const removeAsync = vi.fn()
    mocks.addRoute.mockReturnValueOnce(removeDyn).mockReturnValueOnce(removeAsync)
    mocks.getRouters.mockResolvedValueOnce({ data: [] })

    const { default: usePermissionStore } = await import('@/store/modules/permission')
    const permissionStore = usePermissionStore()

    await permissionStore.generateRoutes()
    permissionStore.registerRoute({ path: '/knows/start' })
    expect(mocks.addRoute).toHaveBeenCalledTimes(2)

    permissionStore.resetRoutes()
    expect(removeDyn).toHaveBeenCalledTimes(1)
    expect(removeAsync).toHaveBeenCalledTimes(1)
    expect(permissionStore.routes).toEqual([])
    expect(permissionStore.sidebarRouters).toEqual([])
  })

  it('userStore.logOut 在后端 /logout 失败时仍清空本地登录态并卸载动态路由', async () => {
    const removeHandle = vi.fn()
    mocks.addRoute.mockReturnValue(removeHandle)
    mocks.logoutApi.mockRejectedValueOnce(new Error('500 server error'))

    const { default: usePermissionStore } = await import('@/store/modules/permission')
    const { default: useUserStore } = await import('@/store/modules/user')
    const permissionStore = usePermissionStore()
    const userStore = useUserStore()

    userStore.token = 'stale-token'
    userStore.roles = ['seeker']
    userStore.permissions = ['knows:chat:send']
    permissionStore.registerRoute({ path: '/knows/start' })

    await expect(userStore.logOut()).resolves.toBeUndefined()
    expect(userStore.token).toBe('')
    expect(userStore.roles).toEqual([])
    expect(userStore.permissions).toEqual([])
    expect(mocks.removeToken).toHaveBeenCalledTimes(1)
    expect(removeHandle).toHaveBeenCalledTimes(1)
  })
})
