<template>
  <view class="knows-page resume-page">
    <view class="knows-card">
      <text class="page-title">简历</text>
      <text class="page-desc">上传简历后，AI 会提炼亮点与风险点，用于面试针对性追问。</text>
    </view>

    <view class="knows-card upload-card">
      <view class="upload-box">
        <KnowsIcon name="file-up" :size="72" color="#145E63" />
        <text class="upload-title">上传 PDF / DOCX 简历</text>
        <text class="upload-hint">文件仅本人可见，分析完成后可随时删除</text>
        <button class="knows-btn knows-btn--primary upload-btn" :disabled="true">选择文件（S3 接入）</button>
      </view>
    </view>

    <view class="knows-card">
      <text class="knows-section-title">分析结果</text>
      <view class="knows-empty">
        <KnowsIcon name="scan" :size="72" color="#AAB4BE" />
        <text class="knows-empty__text">暂无分析结果，上传简历后将在此展示摘要、亮点与风险。</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import KnowsIcon from '../../components/KnowsIcon/KnowsIcon.vue'
</script>

<style scoped>
.resume-page { padding-top: 24rpx; }
.page-title { display: block; font-size: 40rpx; font-weight: 600; color: #1F2933; }
.page-desc { display: block; margin-top: 12rpx; font-size: 26rpx; color: #6B7785; line-height: 1.6; }
.upload-card { margin-top: 24rpx; }
.upload-box {
  display: flex; flex-direction: column; align-items: center;
  padding: 40rpx 24rpx; border: 2rpx dashed #CFD6DD; border-radius: 24rpx; background-color: #FAFBFC;
}
.upload-title { margin-top: 20rpx; font-size: 30rpx; font-weight: 500; color: #2B3440; }
.upload-hint { margin-top: 10rpx; font-size: 24rpx; color: #6B7785; text-align: center; line-height: 1.6; }
.upload-btn { margin-top: 28rpx; width: 100%; }
</style>
