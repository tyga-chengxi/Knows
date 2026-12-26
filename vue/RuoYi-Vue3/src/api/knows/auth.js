import { API_ENDPOINTS, buildApiPath } from '@knows/contracts/api-paths'
import { validateAuthTokenResponse } from '@knows/contracts/validators'
import { knowsRequest } from '@/knows-core/httpClient'

const callEndpoint = (ep, opts = {}) => knowsRequest({ ...opts, url: ep.path, method: ep.method })

/** 发送限流短信验证码 */
export const sendSmsCode = (body, opts = {}) =>
  callEndpoint(API_ENDPOINTS.sendSmsCode, { ...opts, body, retryOn401: false })

/** 手机号短信验证码登录/注册 */
export const loginByPhoneCode = (body, opts = {}) =>
  callEndpoint(API_ENDPOINTS.loginByPhoneCode, { ...opts, body, includeCsrf: true, retryOn401: false, validator: validateAuthTokenResponse })

/** 手机号/用户名密码登录 */
export const loginByPassword = (body, opts = {}) =>
  callEndpoint(API_ENDPOINTS.loginByPassword, { ...opts, body, includeCsrf: true, retryOn401: false, validator: validateAuthTokenResponse })

/** 微信登录换取会话 */
export const loginByWeChatCode = (body, opts = {}) =>
  callEndpoint(API_ENDPOINTS.loginByWeChatCode, { ...opts, body, includeCsrf: true, retryOn401: false })

/** 刷新轮换会话令牌 */
export const refreshAuthSession = (opts = {}) =>
  callEndpoint(API_ENDPOINTS.refreshAuthSession, { ...opts, includeCsrf: true, idempotent: false, retryOn401: false, validator: validateAuthTokenResponse })

/** 登出并撤销当前服务端会话 */
export const logoutSession = (opts = {}) =>
  callEndpoint(API_ENDPOINTS.logoutSession, { ...opts, includeCsrf: true, idempotent: false, retryOn401: false })

/** 查询当前账号活跃登录设备列表 */
export const listAuthSessions = (opts = {}) =>
  callEndpoint(API_ENDPOINTS.listAuthSessions, opts)

/** 踢下线单个设备会话 */
export const revokeSingleAuthSession = (sessionId, opts = {}) =>
  knowsRequest({ ...opts, url: buildApiPath(API_ENDPOINTS.revokeSingleAuthSession.path, { sessionId }), method: API_ENDPOINTS.revokeSingleAuthSession.method, includeCsrf: true })

/** 全部设备下线 */
export const revokeAllAuthSessions = (opts = {}) =>
  callEndpoint(API_ENDPOINTS.revokeAllAuthSessions, { ...opts, includeCsrf: true })

/** 绑定或换绑手机号 */
export const bindPhone = (body, opts = {}) =>
  callEndpoint(API_ENDPOINTS.bindPhone, { ...opts, body, includeCsrf: true })
