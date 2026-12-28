<template>
  <div class="knows-consumer-shell knows-theme-v2 consumer-login">
    <div class="login-layout">
      <aside class="login-brand">
        <div class="login-brand-inner">
          <span class="brand-mark">K</span>
          <h1>Knows AI 面试助手</h1>
          <ul class="login-brand-points" aria-label="产品能力">
            <li><KnowsIcon name="career" :size="18" /><span>秋招模拟面试</span></li>
            <li><KnowsIcon name="mic" :size="18" /><span>语音作答</span></li>
            <li><KnowsIcon name="chart-bar" :size="18" /><span>复盘与简历分析</span></li>
          </ul>
        </div>
      </aside>

      <div class="login-box">
        <div class="login-tabs" role="tablist" aria-label="登录方式">
          <button
            type="button" role="tab" class="login-tab"
            :class="{ 'is-active': activeTab === 'phone' }"
            :aria-selected="activeTab === 'phone'"
            @click="activeTab = 'phone'"
          >手机号登录</button>
          <button
            type="button" role="tab" class="login-tab"
            :class="{ 'is-active': activeTab === 'password' }"
            :aria-selected="activeTab === 'password'"
            @click="activeTab = 'password'"
          >密码登录</button>
        </div>

        <el-form v-if="activeTab === 'phone'" ref="phoneFormRef" :model="phoneForm" :rules="phoneRules" @submit.prevent>
          <el-form-item prop="phone">
            <el-input v-model.trim="phoneForm.phone" size="large" maxlength="11" placeholder="请输入 11 位手机号" />
          </el-form-item>
          <el-form-item prop="code">
            <div class="sms-row">
              <el-input v-model.trim="phoneForm.code" size="large" maxlength="6" placeholder="请输入短信验证码" @keyup.enter="handlePhoneLogin" />
              <KnowsButton class="sms-code-btn" size="lg" :disabled="countdown > 0 || sendingSms" :loading="sendingSms" @click="handleSendSms">
                {{ countdown > 0 ? `${countdown}s` : '获取验证码' }}
              </KnowsButton>
            </div>
          </el-form-item>
          <KnowsButton type="primary" size="lg" class="submit-btn" :loading="submitting" @click="handlePhoneLogin">
            登录 / 自动注册
          </KnowsButton>
        </el-form>

        <el-form v-else ref="pwdFormRef" :model="pwdForm" :rules="pwdRules" @submit.prevent>
          <el-form-item prop="account">
            <el-input v-model.trim="pwdForm.account" size="large" placeholder="手机号或用户名" />
          </el-form-item>
          <el-form-item prop="password">
            <el-input v-model="pwdForm.password" type="password" size="large" show-password placeholder="请输入密码" @keyup.enter="handlePasswordLogin" />
          </el-form-item>
          <KnowsButton type="primary" size="lg" class="submit-btn" :loading="submitting" @click="handlePasswordLogin">
            登 录
          </KnowsButton>
        </el-form>

        <div class="login-footer-links">
          <router-link to="/register">注册账号</router-link>
          <router-link to="/login">管理后台登录</router-link>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup name="ConsumerLogin">
import KnowsIcon from '@/components/KnowsIcon/index.vue'
import KnowsButton from '@/components/KnowsUI/KnowsButton.vue'
import { knowsMessage } from '@/knows-core/feedback'
import { getErrorMessage } from '@knows/contracts/errors'
import { sendSmsCode, loginByPhoneCode, loginByPassword } from '@/api/knows/auth'
import { buildPostLoginTarget } from '@/utils/routeGuard'
import useUserStore from '@/store/modules/user'

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()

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
  if (!payload?.accessToken) return knowsMessage.error('登录响应缺少有效令牌，请重试')
  userStore.applyAuthSession({ ...payload, clientType: payload.clientType || 'web' })
  router.replace(buildPostLoginTarget(route.query?.redirect, route.query, '/app/start'))
}

async function handleSendSms() {
  if (!PHONE_RE.test(phoneForm.phone)) return knowsMessage.warning('请先输入有效的 11 位手机号')
  sendingSms.value = true
  try {
    await sendSmsCode({ phone: phoneForm.phone, scene: 'login' })
    knowsMessage.success('验证码已发送')
    countdown.value = 60
    smsTimer = setInterval(() => {
      if (--countdown.value <= 0) {
        clearInterval(smsTimer)
        smsTimer = null
      }
    }, 1000)
  } catch (err) {
    knowsMessage.error(getErrorMessage(err?.code, err?.userMessage || err?.message || '验证码发送失败'))
  } finally {
    sendingSms.value = false
  }
}

async function handlePhoneLogin() {
  if (!(await phoneFormRef.value?.validate().catch(() => false))) return
  submitting.value = true
  try {
    const res = await loginByPhoneCode({ phone: phoneForm.phone, code: phoneForm.code, clientType: 'web' })
    finishLogin(res)
  } catch (err) {
    knowsMessage.error(getErrorMessage(err?.code, err?.userMessage || err?.message || '手机号登录失败'))
  } finally {
    submitting.value = false
  }
}

async function handlePasswordLogin() {
  if (!(await pwdFormRef.value?.validate().catch(() => false))) return
  submitting.value = true
  try {
    const res = await loginByPassword({
      phone: pwdForm.account,
      username: pwdForm.account,
      password: pwdForm.password,
      clientType: 'web'
    })
    finishLogin(res)
  } catch (err) {
    knowsMessage.error(getErrorMessage(err?.code, err?.userMessage || err?.message || '密码登录失败'))
  } finally {
    submitting.value = false
  }
}

onBeforeUnmount(() => { if (smsTimer) clearInterval(smsTimer) })
</script>

<style lang="scss" scoped>
.consumer-login {
  display: flex; align-items: center; justify-content: center;
  min-height: 100vh; min-height: 100dvh;
  padding: var(--knows-space-5);
  background: var(--knows-surface-page);
}
.login-layout {
  display: grid; grid-template-columns: minmax(0, 1fr) 420px;
  width: 100%; max-width: 1040px; min-height: 560px;
  background: var(--knows-surface);
  border: 1px solid var(--knows-border-subtle);
  border-radius: var(--knows-radius-xl);
  box-shadow: none; overflow: hidden;
}
.login-brand {
  display: flex; align-items: center; justify-content: center;
  padding: var(--knows-space-12);
  background: var(--knows-surface-muted);
  border-right: 1px solid var(--knows-border-subtle);
}
.login-brand-inner { width: 100%; max-width: 360px; }
.brand-mark {
  width: 48px; height: 48px; margin-bottom: var(--knows-space-5);
  border-radius: var(--knows-radius-md);
  background: var(--knows-color-primary); color: var(--knows-text-inverse);
  font-weight: var(--knows-font-weight-bold); font-size: var(--knows-font-2xl);
  display: flex; align-items: center; justify-content: center;
}
.login-brand h1 {
  margin: 0; color: var(--knows-text-primary);
  font-size: var(--knows-font-2xl); font-weight: var(--knows-font-weight-semibold);
  line-height: var(--knows-line-height-tight);
}
.login-brand-points {
  display: flex; flex-direction: column; gap: var(--knows-space-3);
  margin: var(--knows-space-6) 0 0; padding: 0; list-style: none;
  li { display: flex; align-items: center; gap: var(--knows-space-3); color: var(--knows-text-secondary); font-size: var(--knows-font-base); }
  .knows-icon { color: var(--knows-color-primary); }
}
.login-box {
  display: flex; flex-direction: column; justify-content: center;
  padding: var(--knows-space-10) var(--knows-space-8);
  background: var(--knows-surface);
}
.login-tabs {
  display: grid; grid-template-columns: repeat(2, 1fr);
  margin-bottom: var(--knows-space-6);
  border-bottom: 1px solid var(--knows-border-subtle);
}
.login-tab {
  position: relative; appearance: none; border: 0; background: transparent;
  min-height: var(--knows-touch-min); padding: 0 var(--knows-space-2);
  color: var(--knows-text-secondary); font-family: var(--knows-font-family-base);
  font-size: var(--knows-font-md); font-weight: var(--knows-font-weight-medium); cursor: pointer;
  transition: color var(--knows-duration-base) var(--knows-ease-standard);
  &::after {
    content: ''; position: absolute; left: 0; right: 0; bottom: -1px;
    height: 2px; background: transparent;
  }
  &.is-active { color: var(--knows-color-primary); font-weight: var(--knows-font-weight-semibold); }
  &.is-active::after { background: var(--knows-color-primary); }
}
:deep(.el-form-item) { margin-bottom: var(--knows-space-4); }
:deep(.el-input__wrapper) {
  min-height: var(--knows-control-h-lg); padding: 0 var(--knows-space-4);
  border-radius: var(--knows-control-radius);
}
:deep(.el-input__inner) { height: var(--knows-control-h-lg); font-size: var(--knows-font-base); }
.sms-row { display: flex; gap: var(--knows-space-2); width: 100%; }
.sms-code-btn { flex: none; }
.submit-btn { width: 100%; margin-top: var(--knows-space-2); }
.login-footer-links {
  margin-top: var(--knows-space-6); display: flex; justify-content: space-between;
  font-size: var(--knows-font-sm); color: var(--knows-text-secondary);
  a:hover { color: var(--knows-color-primary); }
}

@media (max-width: 959px) {
  .consumer-login { padding: var(--knows-space-4); align-items: flex-start; }
  .login-layout { grid-template-columns: minmax(0, 1fr); max-width: 460px; min-height: 0; }
  .login-brand {
    justify-content: flex-start; padding: var(--knows-space-6);
    border-right: 0; border-bottom: 1px solid var(--knows-border-subtle);
  }
  .brand-mark { width: 40px; height: 40px; margin-bottom: var(--knows-space-3); }
  .login-brand h1 { font-size: var(--knows-font-xl); }
  .login-brand-points { margin-top: var(--knows-space-4); gap: var(--knows-space-2); }
  .login-box { padding: var(--knows-space-6); }
}
</style>
