<template>
  <view class="knows-page start-page">
    <view class="step-header">
      <text class="step-title">开始模拟面试</text>
      <text class="step-subtitle">三步配置你的专属面试</text>
      <view class="step-track">
        <view class="step-dot step-dot--active">1</view>
        <view class="step-line" />
        <view class="step-dot">2</view>
        <view class="step-line" />
        <view class="step-dot">3</view>
      </view>
    </view>

    <view class="knows-card">
      <text class="knows-section-title">选择职业方向</text>
      <view class="knows-list" style="margin-top: 16rpx;">
        <view class="knows-list-row knows-list-row--pressable">
          <KnowsIcon name="career" :size="40" color="#145E63" />
          <text class="knows-list-row__label option-label">Java 后端（示例）</text>
          <KnowsIcon name="chevron-right" :size="32" color="#AAB4BE" />
        </view>
      </view>
      <text class="placeholder-note">S2 将接入职业 / 难度 / 面试官三步向导与真实数据。</text>
    </view>

    <button class="knows-btn knows-btn--primary start-btn" :disabled="true">下一步（S2 接入）</button>
  </view>
</template>

<script setup lang="ts">
import KnowsIcon from '../../components/KnowsIcon/KnowsIcon.vue'
</script>

<style scoped>
.start-page { padding-top: 32rpx; }
.step-header { margin-bottom: 32rpx; }
.step-title { display: block; font-size: 44rpx; font-weight: 600; color: #1F2933; }
.step-subtitle { display: block; margin-top: 8rpx; font-size: 26rpx; color: #6B7785; }
.step-track { display: flex; align-items: center; margin-top: 32rpx; }
.step-dot {
  width: 48rpx; height: 48rpx; border-radius: 999rpx; background-color: #E5E9ED;
  color: #6B7785; display: flex; align-items: center; justify-content: center;
  font-size: 24rpx; font-weight: 600;
}
.step-dot--active { background-color: #145E63; color: #FFFFFF; }
.step-line { flex: 1; height: 2rpx; background-color: #E5E9ED; margin: 0 16rpx; }
.option-label { margin-left: 16rpx; }
.placeholder-note { display: block; margin-top: 24rpx; font-size: 24rpx; color: #6B7785; line-height: 1.6; }
.start-btn { margin-top: 48rpx; width: 100%; }
</style>
