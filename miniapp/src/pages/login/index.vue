<template>
  <view class="knows-page login-page">
    <view class="brand-block">
      <view class="brand-mark">
        <KnowsIcon name="career" :size="56" color="#145E63" />
      </view>
      <text class="brand-title">Knows</text>
      <text class="brand-subtitle">AI 模拟面试，沉稳练习每一轮</text>
    </view>

    <view class="knows-card login-card">
      <text class="knows-section-title">手机号登录</text>

      <view class="field-group">
        <text class="field-label">手机号</text>
        <input
          class="knows-input login-input"
          type="number"
          maxlength="11"
          placeholder="请输入手机号"
          :value="phone"
          @input="onPhoneInput"
        />
      </view>

      <view class="field-group">
        <text class="field-label">验证码</text>
        <view class="code-row">
          <input
            class="knows-input login-input code-input"
            type="number"
            maxlength="6"
            placeholder="请输入验证码"
            :value="smsCode"
            @input="onCodeInput"
          />
          <button
            class="knows-btn knows-btn--secondary code-btn"
            :disabled="!canSendCode"
            @tap="handleSendCode"
          >
            {{ countdown > 0 ? `${countdown}s` : '获取验证码' }}
          </button>
        </view>
      </view>

      <text v-if="errorText" class="error-text">{{ errorText }}</text>

      <button
        class="knows-btn knows-btn--primary login-btn"
        :loading="submitting && submitAction === 'sms'"
        :disabled="!canSubmitSms || submitting"
        @tap="handleSmsLogin"
      >
        登录
      </button>

      <view class="divider-row">
        <view class="divider-line" />
        <text class="divider-text">或</text>
        <view class="divider-line" />
      </view>

      <button
        class="knows-btn knows-btn--secondary login-btn wechat-btn"
        :loading="submitting && submitAction === 'wechat'"
        :disabled="submitting"
        @tap="handleWechatLogin"
      >
        微信一键登录
      </button>
    </view>

    <text class="login-footnote">登录即表示同意服务协议与隐私政策</text>
  </view>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import KnowsIcon from '../../components/KnowsIcon/KnowsIcon.vue'
import { useAuthSession } from '../../composables/useAuthSession'
import { mapApiError } from '../../utils/error-map'

const { requestSmsCode, loginWithSms, loginWithWeChat } = useAuthSession()

const phone = ref('')
const smsCode = ref('')
const countdown = ref(0)
const submitting = ref(false)
const submitAction = ref<'sms' | 'wechat' | ''>('')
const errorText = ref('')
let timer: ReturnType<typeof setInterval> | null = null

const isPhoneValid = computed(() => /^1\d{10}$/.test(phone.value.trim()))
const isCodeValid = computed(() => /^\d{4,6}$/.test(smsCode.value.trim()))
const canSendCode = computed(() => isPhoneValid.value && countdown.value === 0 && !submitting.value)
const canSubmitSms = computed(() => isPhoneValid.value && isCodeValid.value && !submitting.value)

function onPhoneInput(e: any) {
  phone.value = String(e?.detail?.value ?? '').replace(/\D/g, '').slice(0, 11)
}

function onCodeInput(e: any) {
  smsCode.value = String(e?.detail?.value ?? '').replace(/\D/g, '').slice(0, 6)
}

function startCountdown(seconds = 60) {
  clearCountdown()
  countdown.value = seconds
  timer = setInterval(() => {
    countdown.value -= 1
    if (countdown.value <= 0) {
      clearCountdown()
    }
  }, 1000)
}

function clearCountdown() {
  if (timer) {
    clearInterval(timer)
    timer = null
  }
  if (countdown.value < 0) countdown.value = 0
}

function showError(err: unknown, fallback: string) {
  const view = mapApiError(err, fallback)
  errorText.value = view.message || fallback
  if (typeof uni !== 'undefined') {
    uni.showToast({ title: errorText.value, icon: 'none' })
  }
}

function goAfterLogin() {
  if (typeof uni === 'undefined') return
  uni.reLaunch({ url: '/pages/start/index' })
}

async function handleSendCode() {
  if (!canSendCode.value) return
  errorText.value = ''
  submitting.value = true
  submitAction.value = 'sms'
  try {
    await requestSmsCode(phone.value.trim())
    startCountdown(60)
    if (typeof uni !== 'undefined') {
      uni.showToast({ title: '验证码已发送', icon: 'none' })
    }
  } catch (err) {
    showError(err, '验证码发送失败，请稍后重试')
  } finally {
    submitting.value = false
    submitAction.value = ''
  }
}

async function handleSmsLogin() {
  if (!canSubmitSms.value) return
  errorText.value = ''
  submitting.value = true
  submitAction.value = 'sms'
  try {
    await loginWithSms(phone.value.trim(), smsCode.value.trim())
    goAfterLogin()
  } catch (err) {
    showError(err, '登录失败，请稍后重试')
  } finally {
    submitting.value = false
    submitAction.value = ''
  }
}

async function handleWechatLogin() {
  if (submitting.value) return
  errorText.value = ''
  submitting.value = true
  submitAction.value = 'wechat'
  try {
    const res = await loginWithWeChat()
    if (res.bindRequired) {
      errorText.value = '当前微信号未绑定手机号，请先使用手机号验证码登录'
      if (typeof uni !== 'undefined') {
        uni.showToast({ title: errorText.value, icon: 'none' })
      }
      return
    }
    goAfterLogin()
  } catch (err) {
    showError(err, '微信登录失败，请稍后重试')
  } finally {
    submitting.value = false
    submitAction.value = ''
  }
}
</script>

<style scoped>
.login-page {
  min-height: 100vh;
  padding: 120rpx 40rpx 64rpx;
  background-color: #F5F6F7;
  box-sizing: border-box;
}

.brand-block {
  display: flex;
  flex-direction: column;
  align-items: center;
  margin-bottom: 72rpx;
  padding-top: 24rpx;
}

.brand-mark {
  width: 120rpx;
  height: 120rpx;
  border-radius: 32rpx;
  background-color: #E8F3F2;
  display: flex;
  align-items: center;
  justify-content: center;
  margin-bottom: 28rpx;
}

.brand-title {
  font-size: 52rpx;
  font-weight: 600;
  color: #1F2933;
  letter-spacing: 1rpx;
  line-height: 1.2;
}

.brand-subtitle {
  margin-top: 16rpx;
  font-size: 26rpx;
  color: #6B7785;
  line-height: 1.6;
}

.login-card {
  padding: 40rpx 32rpx 36rpx;
  border-radius: 32rpx;
  background-color: #FFFFFF;
  box-shadow: 0 2rpx 12rpx rgba(31, 41, 51, 0.04);
}

.field-group {
  margin-top: 28rpx;
}

.field-label {
  display: block;
  margin-bottom: 12rpx;
  font-size: 24rpx;
  color: #6B7785;
  line-height: 1.4;
}

.login-input {
  height: 96rpx;
  padding: 0 28rpx;
  border-radius: 20rpx;
  background-color: #F7F8F9;
  border: 1px solid rgba(60, 60, 67, 0.08);
  font-size: 30rpx;
  color: #1F2933;
  box-sizing: border-box;
}

.code-row {
  display: flex;
  align-items: center;
  gap: 16rpx;
}

.code-input {
  flex: 1;
}

.code-btn {
  width: 220rpx;
  min-width: 220rpx;
  height: 96rpx;
  padding: 0 16rpx;
  font-size: 26rpx;
  border-radius: 20rpx;
}

.login-btn {
  margin-top: 28rpx;
  width: 100%;
  height: 96rpx;
  line-height: 96rpx;
  border-radius: 20rpx;
  font-size: 32rpx;
  font-weight: 500;
}

.login-btn::after {
  border: none;
}

.knows-btn--primary {
  background-color: #145E63;
  color: #FFFFFF;
}

.knows-btn--primary[disabled],
.knows-btn--primary[loading] {
  background-color: #8AAEB1;
  color: #FFFFFF;
}

.knows-btn--secondary {
  background-color: #FFFFFF;
  color: #145E63;
  border: 1px solid rgba(20, 94, 99, 0.28);
}

.knows-btn--secondary[disabled] {
  color: #8C959D;
  border-color: rgba(60, 60, 67, 0.12);
  background-color: #FAFAFA;
}

.login-btn:active:not([disabled]) {
  transform: scale(0.98);
  opacity: 0.92;
}

.divider-row {
  margin-top: 28rpx;
  display: flex;
  align-items: center;
  gap: 16rpx;
}

.divider-line {
  flex: 1;
  height: 1px;
  background-color: rgba(60, 60, 67, 0.1);
}

.divider-text {
  font-size: 22rpx;
  color: #8C959D;
}

.wechat-btn {
  margin-top: 20rpx;
}

.error-text {
  display: block;
  margin-top: 20rpx;
  font-size: 24rpx;
  line-height: 1.6;
  color: #C0392B;
}

.login-footnote {
  display: block;
  margin-top: 40rpx;
  text-align: center;
  font-size: 22rpx;
  color: #8C959D;
  line-height: 1.6;
}
</style>
