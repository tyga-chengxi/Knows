<template>
  <view class="knows-page review-page">
    <view class="knows-card score-card">
      <text class="score-label">本场总分</text>
      <text class="score-value knows-num">--</text>
      <text class="score-hint">完成一场面试后，这里将展示复盘报告</text>
    </view>

    <view class="knows-card">
      <text class="knows-section-title">复盘维度</text>
      <view class="metric-row" v-for="item in metrics" :key="item">
        <text class="metric-name">{{ item }}</text>
        <view class="metric-bar"><view class="metric-bar__fill" style="width: 0%" /></view>
        <text class="metric-score knows-num">--</text>
      </view>
    </view>

    <view class="knows-card">
      <text class="knows-section-title">历史记录</text>
      <view class="knows-empty">
        <KnowsIcon name="history" :size="72" color="#AAB4BE" />
        <text class="knows-empty__text">暂无复盘记录（S3 接入列表与详情）</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import KnowsIcon from '../../components/KnowsIcon/KnowsIcon.vue'
const metrics = ['内容准确性', '表达清晰度', '深度与结构', '实战落地']
</script>

<style scoped>
.review-page { padding-top: 24rpx; }
.score-card { display: flex; flex-direction: column; align-items: center; padding: 48rpx 32rpx; }
.score-label { font-size: 26rpx; color: #6B7785; }
.score-value { margin-top: 16rpx; font-size: 88rpx; font-weight: 600; color: #145E63; line-height: 1.1; }
.score-hint { margin-top: 16rpx; font-size: 24rpx; color: #6B7785; }
.metric-row { display: flex; align-items: center; margin-top: 24rpx; }
.metric-name { width: 160rpx; font-size: 26rpx; color: #2B3440; }
.metric-bar { flex: 1; height: 12rpx; background-color: #EEF1F4; border-radius: 999rpx; overflow: hidden; margin: 0 20rpx; }
.metric-bar__fill { height: 100%; background-color: #145E63; border-radius: 999rpx; }
.metric-score { width: 56rpx; text-align: right; font-size: 26rpx; color: #6B7785; }
</style>
