<template>
  <view class="knows-page chat-page">
    <view class="knows-card chat-header">
      <view class="chat-header__row">
        <text class="chat-title">模拟面试</text>
        <text class="knows-chip knows-chip--primary">准备中</text>
      </view>
      <text class="chat-meta">会话状态机与轮询将在 S2 接入</text>
    </view>

    <view class="chat-messages">
      <view class="bubble bubble--ai">
        <text class="bubble__role">AI 面试官</text>
        <text class="bubble__text">你好，我是你的面试官。准备好后我们开始今天的模拟面试。</text>
      </view>
      <view class="bubble bubble--user">
        <text class="bubble__role">我</text>
        <text class="bubble__text">好的，我准备好了。</text>
      </view>
    </view>

    <view class="chat-input-bar knows-safe-bottom">
      <input class="knows-input chat-input" placeholder="输入你的回答..." :disabled="true" />
      <button class="knows-btn knows-btn--primary send-btn" :disabled="true">发送</button>
    </view>
  </view>
</template>

<script setup lang="ts">
// S2: wire useTurnPolling + turn service + ASR entry.
</script>

<style scoped>
.chat-page { padding-bottom: 180rpx; }
.chat-header__row { display: flex; align-items: center; justify-content: space-between; }
.chat-title { font-size: 36rpx; font-weight: 600; color: #1F2933; }
.chat-meta { display: block; margin-top: 12rpx; font-size: 24rpx; color: #6B7785; }
.chat-messages { margin-top: 24rpx; }
.bubble { max-width: 88%; padding: 24rpx; border-radius: 24rpx; margin-bottom: 20rpx; box-shadow: 0 2rpx 4rpx rgba(16,24,32,0.04); }
.bubble--ai { background-color: #FFFFFF; margin-right: auto; }
.bubble--user { background-color: #E8F3F2; margin-left: auto; }
.bubble__role { display: block; font-size: 22rpx; color: #6B7785; margin-bottom: 8rpx; }
.bubble__text { display: block; font-size: 30rpx; color: #2B3440; line-height: 1.6; }
.chat-input-bar {
  position: fixed; left: 0; right: 0; bottom: 0;
  display: flex; align-items: center; gap: 16rpx;
  padding: 16rpx 24rpx; background-color: rgba(255,255,255,0.96);
  border-top: 1rpx solid rgba(60,60,67,0.08);
}
.chat-input { flex: 1; }
.send-btn { min-width: 140rpx; padding: 0 24rpx; }
</style>
