<template>
  <view class="knows-page login-page">
    <view class="brand-block">
      <view class="brand-mark">
        <KnowsIcon name="career" :size="56" color="#145E63" />
      </view>
      <text class="brand-title">Knows</text>
      <text class="brand-subtitle">AI 模拟面试，沉稳练习每一场</text>
    </view>

    <view class="knows-card login-card">
      <text class="knows-section-title">手机号登录</text>
      <input class="knows-input login-input" type="number" placeholder="请输入手机号" :disabled="true" />
      <input class="knows-input login-input" type="number" placeholder="请输入验证码" :disabled="true" />
      <button class="knows-btn knows-btn--primary login-btn" :disabled="true">获取验证码 / 登录（S1 接入）</button>
      <button class="knows-btn knows-btn--secondary login-btn" :disabled="true">微信一键登录（S1 接入）</button>
    </view>

    <text class="login-footnote">登录即表示同意服务协议与隐私政策</text>
  </view>
</template>

<script setup lang="ts">
import KnowsIcon from '../../components/KnowsIcon/KnowsIcon.vue'
</script>

<style scoped>
.login-page {
  padding-top: 120rpx;
}
.brand-block {
  display: flex;
  flex-direction: column;
  align-items: center;
  margin-bottom: 64rpx;
}
.brand-mark {
  width: 112rpx;
  height: 112rpx;
  border-radius: 28rpx;
  background-color: #E8F3F2;
  display: flex;
  align-items: center;
  justify-content: center;
  margin-bottom: 24rpx;
}
.brand-title {
  font-size: 48rpx;
  font-weight: 600;
  color: #1F2933;
  letter-spacing: 1rpx;
}
.brand-subtitle {
  margin-top: 12rpx;
  font-size: 26rpx;
  color: #6B7785;
}
.login-card {
  padding: 40rpx 32rpx;
}
.login-input {
  margin-top: 24rpx;
}
.login-btn {
  margin-top: 24rpx;
  width: 100%;
}
.login-footnote {
  display: block;
  margin-top: 40rpx;
  text-align: center;
  font-size: 24rpx;
  color: #6B7785;
}
</style>
