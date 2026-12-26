<template>
  <div class="knows-consumer-shell consumer-login">
    <div class="login-box knows-card">
      <div class="login-brand">
        <span class="brand-mark">K</span>
        <h1>Knows AI 面试助手</h1>
        <p>秋招模拟面试 · 语音作答 · 复盘与简历分析</p>
      </div>

      <el-tabs v-model="activeTab" stretch>
        <el-tab-pane label="手机号登录" name="phone">
          <el-form ref="phoneFormRef" :model="phoneForm" :rules="phoneRules" @submit.prevent>
            <el-form-item prop="phone">
              <el-input v-model.trim="phoneForm.phone" size="large" maxlength="11" placeholder="请输入 11 位手机号" />
            </el-form-item>
            <el-form-item prop="code">
              <div class="sms-row">
                <el-input v-model.trim="phoneForm.code" size="large" maxlength="6" placeholder="请输入短信验证码" @keyup.enter="handlePhoneLogin" />
                <el-button size="large" :disabled="countdown > 0 || sendingSms" :loading="sendingSms" @click="handleSendSms">
                  {{ countdown > 0 ? `${countdown}s` : '获取验证码' }}
                </el-button>
              </div>
            </el-form-item>
            <el-button type="primary" size="large" class="submit-btn" :loading="submitting" @click="handlePhoneLogin">
              登录 / 自动注册
            </el-button>
          </el-form>
        </el-tab-pane>

        <el-tab-pane label="密码登录" name="password">
          <el-form ref="pwdFormRef" :model="pwdForm" :rules="pwdRules" @submit.prevent>
            <el-form-item prop="account">
              <el-input v-model.trim="pwdForm.account" size="large" placeholder="手机号或用户名" />
            </el-form-item>
            <el-form-item prop="password">
              <el-input v-model="pwdForm.password" type="password" size="large" show-password placeholder="请输入密码" @keyup.enter="handlePasswordLogin" />
            </el-form-item>
            <el-button type="primary" size="large" class="submit-btn" :loading="submitting" @click="handlePasswordLogin">
              登 录
            </el-button>
          </el-form>
        </el-tab-pane>
      </el-tabs>

      <div class="login-footer-links">
        <router-link to="/register">注册账号</router-link>
        <router-link to="/login">管理后台登录</router-link>
      </div>
    </div>
  </div>
</template>

<script setup name="ConsumerLogin">
import { ElMessage } from 'element-plus'
import { API_ENDPOINTS } from '@knows/contracts/api-paths'
import { getErrorMessage } from '@knows/contracts/errors'
import request from '@/utils/request'
import { setToken } from '@/utils/auth'
import { buildPostLoginTarget } from '@/utils/routeGuard'
import useLockStore from '@/store/modules/lock'

const route = useRoute()
const router = useRouter()

const activeTab = ref('phone')
const sendingSms = ref(false)
const submitting = ref(false)
const countdown = ref(0)
const phoneFormRef = ref(null)
const pwdFormRef = ref(null)
const phoneForm = reactive({ phone: '', code: '' })
const pwdForm = reactive({ account: '', password: '' })
let smsTimer = null

const PHONE_RE = /^1\d{10}$/
const phoneRules = {
  phone: [{ required: true, pattern: PHONE_RE, message: '请输入有效的 11 位手机号', trigger: 'blur' }],
  code: [{ required: true, min: 4, max: 6, message: '请输入短信验证码', trigger: 'blur' }]
}
const pwdRules = {
  account: [{ required: true, message: '请输入手机号或用户名', trigger: 'blur' }],
  password: [{ required: true, message: '请输入密码', trigger: 'blur' }]
}

function finishLogin(res) {
  const payload = res?.data ?? res
  const token = payload?.accessToken || payload?.token
  if (!token) return ElMessage.error('登录响应缺少有效令牌，请重试')
  setToken(token)
  useLockStore().unlockScreen()
  router.replace(buildPostLoginTarget(route.query?.redirect, route.query, '/app/start'))
}

async function handleSendSms() {
  if (!PHONE_RE.test(phoneForm.phone)) return ElMessage.warning('请先输入有效的 11 位手机号')
  sendingSms.value = true
  try {
    await request({ url: API_ENDPOINTS.sendSmsCode.path, method: 'post', headers: { isToken: false }, data: { phone: phoneForm.phone, scene: 'login' } })
    ElMessage.success('验证码已发送')
    countdown.value = 60
    smsTimer = setInterval(() => {
      if (--countdown.value <= 0) {
        clearInterval(smsTimer)
        smsTimer = null
      }
    }, 1000)
  } catch (err) {
    ElMessage.error(getErrorMessage(err?.code, err?.message || '验证码发送失败'))
  } finally {
    sendingSms.value = false
  }
}

async function handlePhoneLogin() {
  if (!(await phoneFormRef.value?.validate().catch(() => false))) return
  submitting.value = true
  try {
    const res = await request({
      url: API_ENDPOINTS.loginByPhoneCode.path,
      method: 'post',
      headers: { isToken: false },
      data: { phone: phoneForm.phone, code: phoneForm.code, clientType: 'web' }
    })
    finishLogin(res)
  } catch (err) {
    ElMessage.error(getErrorMessage(err?.code, err?.message || '手机号登录失败'))
  } finally {
    submitting.value = false
  }
}

async function handlePasswordLogin() {
  if (!(await pwdFormRef.value?.validate().catch(() => false))) return
  submitting.value = true
  try {
    const res = await request({
      url: API_ENDPOINTS.loginByPassword.path,
      method: 'post',
      headers: { isToken: false },
      data: { account: pwdForm.account, username: pwdForm.account, password: pwdForm.password, clientType: 'web' }
    })
    finishLogin(res)
  } catch (err) {
    ElMessage.error(getErrorMessage(err?.code, err?.message || '密码登录失败'))
  } finally {
    submitting.value = false
  }
}

onBeforeUnmount(() => { if (smsTimer) clearInterval(smsTimer) })
</script>

<style lang="scss" scoped>
@use '@/assets/styles/knows-tokens.scss';

.consumer-login {
  display: flex; align-items: center; justify-content: center;
  padding: var(--knows-space-5);
}
.login-box { width: 100%; max-width: 410px; padding: var(--knows-space-8) var(--knows-space-6); }
.login-brand {
  text-align: center; margin-bottom: var(--knows-space-5);
  .brand-mark {
    width: 40px; height: 40px; margin: 0 auto var(--knows-space-2);
    border-radius: var(--knows-radius-md); background: var(--knows-brand);
    color: #fff; font-weight: 700; font-size: var(--knows-font-lg);
    display: flex; align-items: center; justify-content: center;
  }
  h1 { margin: 0 0 var(--knows-space-1); font-size: var(--knows-font-xl); color: var(--knows-text-primary); }
  p { margin: 0; font-size: var(--knows-font-sm); color: var(--knows-text-secondary); }
}
.sms-row { display: flex; gap: var(--knows-space-2); width: 100%; }
.submit-btn { width: 100%; margin-top: var(--knows-space-2); }
.login-footer-links {
  margin-top: var(--knows-space-5); display: flex; justify-content: space-between;
  font-size: var(--knows-font-sm); color: var(--knows-text-secondary);
  a:hover { color: var(--knows-brand); }
}
</style>
