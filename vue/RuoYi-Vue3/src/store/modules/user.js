import router from '@/router'
import cache from '@/plugins/cache'
import { ElMessageBox, } from 'element-plus'
import { login, logout, getInfo } from '@/api/login'
import { logoutSession } from '@/api/knows/auth'
import { getToken, setToken, removeToken } from '@/utils/auth'
import {
  getEffectiveToken,
  hasMemoryToken,
  setSession,
  clearSession,
  singleFlightRefresh,
  subscribeAuthSession,
} from '@/knows-core/authSession'
import { isHttp, isEmpty } from "@/utils/validate"
import useLockStore from '@/store/modules/lock'
import usePermissionStore from '@/store/modules/permission'
import defAva from '@/assets/images/profile.jpg'

const useUserStore = defineStore(
  'user',
  {
    state: () => ({
      token: getEffectiveToken(),
      sessionId: '',
      clientType: 'web',
      _authSyncBound: false,
      id: '',
      name: '',
      nickName: '',
      avatar: '',
      roles: [],
      permissions: []
    }),
    actions: {
      // 绑定跨标签页内存会话同步（幂等）
      bindAuthSync() {
        if (this._authSyncBound) return
        this._authSyncBound = true
        subscribeAuthSession((evt) => {
          if (evt.type === 'TOKEN_UPDATED') {
            this.token = evt.accessToken || ''
            this.sessionId = evt.sessionId || ''
            this.clientType = evt.clientType || this.clientType
          } else if (evt.type === 'LOGOUT') {
            this.token = ''
            this.sessionId = ''
            this.roles = []
            this.permissions = []
          }
        })
      },
      // M3 统一账号登录/刷新写入内存 Access Token（不落 localStorage）
      applyAuthSession(payload = {}) {
        this.bindAuthSync()
        setSession(payload, { broadcast: true })
        this.token = payload.accessToken || ''
        this.sessionId = payload.sessionId || ''
        this.clientType = payload.clientType || 'web'
        useLockStore().unlockScreen()
      },
      // 单飞静默刷新（供页面刷新恢复与路由守卫复用）
      refreshAuthSession() {
        this.bindAuthSync()
        return singleFlightRefresh().then((res) => {
          this.token = res.accessToken || ''
          this.sessionId = res.sessionId || this.sessionId
          return res
        })
      },
      // 登录（保留旧 Admin-Token 过渡兼容）
      login(userInfo) {
        const username = userInfo.username.trim()
        const password = userInfo.password
        const code = userInfo.code
        const uuid = userInfo.uuid
        return new Promise((resolve, reject) => {
          login(username, password, code, uuid).then(res => {
            setToken(res.token)
            this.token = res.token
            useLockStore().unlockScreen()
            resolve()
          }).catch(error => {
            reject(error)
          })
        })
      },
      // 获取用户信息
      getInfo() {
        return new Promise((resolve, reject) => {
          getInfo().then(res => {
            const user = res.user
            let avatar = user.avatar || ""
            if (!isHttp(avatar)) {
              avatar = (isEmpty(avatar)) ? defAva : import.meta.env.VITE_APP_BASE_API + avatar
            }
            if (res.roles && res.roles.length > 0) { // 验证返回的roles是否是一个非空数组
              this.roles = res.roles
              this.permissions = res.permissions
            } else {
              this.roles = ['ROLE_DEFAULT']
            }
            this.id = user.userId
            this.name = user.userName
            this.nickName = user.nickName
            this.avatar = avatar
            cache.session.set('pwrChrtype', res.pwdChrtype)
            /* 初始密码提示 */
            if(res.isDefaultModifyPwd) {
              ElMessageBox.confirm('您的密码还是初始密码，请修改密码！',  '安全提示', {  confirmButtonText: '确定',  cancelButtonText: '取消',  type: 'warning' }).then(() => {
                router.push({ name: 'Profile', params: { activeTab: 'resetPwd' } })
              }).catch(() => {})
            }
            /* 过期密码提示 */
            if(!res.isDefaultModifyPwd && res.isPasswordExpired) {
              ElMessageBox.confirm('您的密码已过期，请尽快修改密码！',  '安全提示', {  confirmButtonText: '确定',  cancelButtonText: '取消',  type: 'warning' }).then(() => {
                router.push({ name: 'Profile', params: { activeTab: 'resetPwd' } })
              }).catch(() => {})
            }
            resolve(res)
          }).catch(error => {
            reject(error)
          })
        })
      },
      // 退出系统（同步撤销 M3 服务端会话并兼容旧登出；异常时仍强制清理本地态与动态路由）
      logOut() {
        const tasks = []
        const hasMemory = hasMemoryToken()
        if (hasMemory) {
          tasks.push(logoutSession().catch(() => {}))
        }
        const legacyToken = getToken() || (!hasMemory ? this.token : '')
        if (legacyToken) {
          tasks.push(logout(legacyToken).catch(() => {}))
        }
        return new Promise((resolve) => {
          Promise.allSettled(tasks).finally(() => {
            clearSession({ broadcast: true, reason: 'logout' })
            this.token = ''
            this.sessionId = ''
            this.roles = []
            this.permissions = []
            removeToken()
            usePermissionStore().resetRoutes()
            resolve()
          })
        })
      }
    }
  })

export default useUserStore
