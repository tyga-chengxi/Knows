<template>
  <view class="knows-page resume-page">
    <view class="knows-card page-head">
      <text class="page-title">我的简历</text>
      <text class="page-desc">上传简历后，AI 会提炼亮点与风险点，用于面试针对性追问。</text>
    </view>

    <view class="knows-card">
      <text class="knows-section-title">上传简历</text>
      <text class="section-hint">支持 PDF / DOCX，单个文件不超过 10MB。文件仅本人可见。</text>

      <view class="upload-box" :class="{ 'upload-box--error': !!fileError }" @tap="chooseResumeFile">
        <view class="upload-box__icon">
          <KnowsIcon name="file-up" :size="64" color="#145E63" />
        </view>
        <text class="upload-box__title">{{ selectedFile ? selectedFile.name : '选择 PDF / DOCX 简历' }}</text>
        <text class="upload-box__hint">
          {{ selectedFile ? formatFileSize(selectedFile.size) : '点击选择文件，分析完成后可随时删除' }}
        </text>
      </view>
      <text v-if="fileError" class="field-error">{{ fileError }}</text>

      <view class="upload-actions">
        <button
          class="knows-btn knows-btn--primary upload-btn"
          :loading="phase === 'uploading'"
          :disabled="!canUpload || isBusy"
          @tap="onUpload"
        >
          {{ phase === 'uploading' ? '上传中...' : '上传并分析' }}
        </button>
        <button
          v-if="selectedFile && !isBusy"
          class="knows-btn knows-btn--secondary clear-btn"
          @tap="onClearFile"
        >清除</button>
      </view>
    </view>

    <view class="knows-card">
      <view class="section-head">
        <text class="knows-section-title">分析结果</text>
        <view v-if="detailStatusLabel" :class="['status-pill', statusPillClass]">
          <text class="status-pill__text">{{ detailStatusLabel }}</text>
        </view>
      </view>

      <view v-if="!detail" class="knows-empty">
        <KnowsIcon name="scan" :size="72" color="#AAB4BE" />
        <text class="knows-empty__text">暂无分析结果，上传简历后将在此展示摘要、评分与技能标签。</text>
      </view>

      <view v-else class="detail-wrap">
        <view class="detail-meta">
          <text class="detail-name">{{ detail.resumeName || detail.fileName || '简历' }}</text>
          <text class="detail-sub">{{ detailMetaText }}</text>
        </view>

        <!-- Progress / status steps -->
        <view class="steps-card">
          <view class="step-row">
            <view :class="['step-dot', stepStateClass('upload')]">
              <text class="step-dot__text">{{ stepDone('upload') ? '✓' : '1' }}</text>
            </view>
            <view class="step-main">
              <text class="step-title">上传简历</text>
              <text class="step-desc">{{ stepDescUpload }}</text>
            </view>
          </view>
          <view class="step-line" />
          <view class="step-row">
            <view :class="['step-dot', stepStateClass('analyze')]">
              <text class="step-dot__text">{{ stepDone('analyze') ? '✓' : '2' }}</text>
            </view>
            <view class="step-main">
              <text class="step-title">AI 分析</text>
              <text class="step-desc">{{ stepDescAnalyze }}</text>
            </view>
          </view>
        </view>

        <view v-if="isAnalyzing" class="progress-card">
          <view class="progress-bar">
            <view class="progress-bar__fill progress-bar__fill--active" />
          </view>
          <text class="progress-text">正在分析简历内容，通常需要几秒到几十秒…</text>
        </view>

        <view v-if="showError" class="error-card">
          <text class="error-card__title">分析未完成</text>
          <text class="error-card__desc">{{ errorMessage }}</text>
          <button
            v-if="canRetryAnalysis"
            class="knows-btn knows-btn--secondary retry-btn"
            :disabled="isBusy"
            @tap="onRetry"
          >重试分析</button>
        </view>

        <view v-if="hasResult" class="result-block">
          <view class="score-card">
            <text class="score-label">综合评分</text>
            <text class="score-value knows-num">{{ scoreText }}</text>
            <text class="score-hint">满分 10 分</text>
          </view>

          <view class="result-section">
            <text class="knows-section-title">技能标签</text>
            <view v-if="skillTags.length" class="tag-list">
              <text v-for="tag in skillTags" :key="tag" class="tag-chip">{{ tag }}</text>
            </view>
            <text v-else class="muted-text">暂无技能标签</text>
          </view>

          <view class="result-section">
            <text class="knows-section-title">分析报告</text>
            <view v-if="reportText" class="report-card">
              <text class="report-text">{{ reportText }}</text>
            </view>
            <text v-else class="muted-text">暂无报告内容</text>
          </view>
        </view>

        <view class="detail-actions">
          <button
            class="knows-btn knows-btn--secondary danger-btn"
            :disabled="isBusy"
            @tap="onDeleteCurrent"
          >删除简历</button>
        </view>
      </view>
    </view>

    <view class="knows-card">
      <view class="section-head">
        <text class="knows-section-title">我的简历记录</text>
        <text class="section-count knows-num">{{ resumes.length }}</text>
      </view>

      <view v-if="loadingList" class="skeleton-list">
        <view v-for="i in 3" :key="i" class="knows-skeleton skeleton-row" />
      </view>

      <view v-else-if="listError" class="inline-error">
        <text class="inline-error__text">{{ listError }}</text>
        <button class="knows-btn knows-btn--secondary inline-retry" @tap="reloadList">重试</button>
      </view>

      <view v-else-if="resumes.length === 0" class="knows-empty">
        <KnowsIcon name="file-text" :size="72" color="#AAB4BE" />
        <text class="knows-empty__text">暂无简历记录</text>
      </view>

      <view v-else class="resume-list">
        <view
          v-for="item in resumes"
          :key="item.resumeId"
          :class="['resume-row', { 'resume-row--active': currentResumeId === item.resumeId }]"
          hover-class="resume-row--hover"
          :hover-stay-time="80"
          @tap="onOpenResume(item)"
        >
          <view class="resume-row__icon">
            <KnowsIcon name="file-text" :size="40" :color="currentResumeId === item.resumeId ? '#145E63' : '#6B7785'" />
          </view>
          <view class="resume-row__main">
            <text class="resume-row__name">{{ item.resumeName || item.fileName || ('简历 #' + item.resumeId) }}</text>
            <text class="resume-row__meta">{{ formatResumeMeta(item) }}</text>
          </view>
          <view class="resume-row__right">
            <text :class="['mini-status', miniStatusClass(item.analysisStatus)]">{{ statusText(item.analysisStatus) }}</text>
          </view>
        </view>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import KnowsIcon from '../../components/KnowsIcon/KnowsIcon.vue'
import { useResumeUpload, formatFileSize, analysisStatusLabel, splitSkillTags, normalizeAnalysisStatus } from '../../composables/useResumeUpload'
import { validateResumeFileMeta, getFileExtension } from '../../services/resume'

const {
  phase, loadingList, listError, resumes,
  selectedFile, fileError, currentResumeId, detail,
  actionError, actionMessage, isBusy, canUpload,
  pickFile, clearPickedFile, refreshList, openResume,
  submitUpload, retryCurrentAnalysis, removeResume,
} = useResumeUpload()

const detailStatusLabel = computed(() => {
  if (!detail.value) return ''
  return analysisStatusLabel(detail.value.analysisStatus)
})

const statusPillClass = computed(() => {
  const s = normalizeAnalysisStatus(detail.value?.analysisStatus)
  if (s === '1') return 'status-pill--ok'
  if (s === '2') return 'status-pill--danger'
  if (s === '0' || phase.value === 'analyzing' || phase.value === 'uploading') return 'status-pill--active'
  return ''
})

const isAnalyzing = computed(() => phase.value === 'uploading' || phase.value === 'analyzing' || normalizeAnalysisStatus(detail.value?.analysisStatus) === '0')
const hasResult = computed(() => normalizeAnalysisStatus(detail.value?.analysisStatus) === '1')
const canRetryAnalysis = computed(() => {
  const s = normalizeAnalysisStatus(detail.value?.analysisStatus)
  return !!detail.value?.analysisId && (s === '2' || phase.value === 'failed')
})

const scoreText = computed(() => {
  const v = detail.value?.score
  if (v === null || v === undefined || v === '') return '--'
  const n = Number(v)
  if (Number.isFinite(n)) return n.toFixed(1).replace(/\.0$/, '')
  return String(v)
})

const skillTags = computed(() => splitSkillTags(detail.value?.skillTags))
const reportText = computed(() => String(detail.value?.report || '').trim())
const errorMessage = computed(() => actionError.value?.message || String(detail.value?.analysisError || '') || '分析失败，请稍后重试')
const showError = computed(() => phase.value === 'failed' || normalizeAnalysisStatus(detail.value?.analysisStatus) === '2')

const detailMetaText = computed(() => {
  const parts: string[] = []
  if (detail.value?.fileType) parts.push(String(detail.value.fileType).toUpperCase())
  if (detail.value?.fileSize) parts.push(formatFileSize(detail.value.fileSize))
  if (detail.value?.createTime) parts.push(String(detail.value.createTime))
  return parts.join(' · ') || '简历文件'
})

function statusText(status: unknown): string {
  return analysisStatusLabel(status)
}

function miniStatusClass(status: unknown): string {
  const s = normalizeAnalysisStatus(status)
  if (s === '1') return 'mini-status--ok'
  if (s === '2') return 'mini-status--danger'
  if (s === '0') return 'mini-status--active'
  return ''
}

function stepDone(step: 'upload' | 'analyze'): boolean {
  if (step === 'upload') return !!detail.value?.resumeId && phase.value !== 'uploading'
  return normalizeAnalysisStatus(detail.value?.analysisStatus) === '1'
}

function stepStateClass(step: 'upload' | 'analyze'): string {
  if (step === 'upload') {
    if (phase.value === 'uploading') return 'step-dot--active'
    if (detail.value?.resumeId) return 'step-dot--done'
    return ''
  }
  const s = normalizeAnalysisStatus(detail.value?.analysisStatus)
  if (s === '1') return 'step-dot--done'
  if (s === '2') return 'step-dot--danger'
  if (s === '0' || phase.value === 'analyzing') return 'step-dot--active'
  return ''
}

const stepDescUpload = computed(() => {
  if (phase.value === 'uploading') return '正在上传文件...'
  if (detail.value?.resumeId) return '文件已上传'
  return '等待选择并上传'
})

const stepDescAnalyze = computed(() => {
  const s = normalizeAnalysisStatus(detail.value?.analysisStatus)
  if (s === '1') return '分析完成，可查看报告'
  if (s === '2') return '分析失败，可重试'
  if (s === '0' || phase.value === 'analyzing') return 'AI 正在提炼亮点与风险点...'
  return '上传后自动开始'
})

function formatResumeMeta(item: any): string {
  const parts: string[] = []
  if (item?.fileType) parts.push(String(item.fileType).toUpperCase())
  if (item?.createTime) parts.push(String(item.createTime))
  if (item?.score != null && item?.score !== '') parts.push(`评分 ${item.score}`)
  return parts.join(' · ') || '点击查看详情'
}

function showToast(title: string) {
  uni.showToast({ title, icon: 'none', duration: 1800 })
}

function chooseResumeFile() {
  if (isBusy.value) return
  const anyUni = uni as any
  const handleSuccess = (res: any) => {
    const files = Array.isArray(res?.tempFiles) ? res.tempFiles : []
    const f = files[0]
    if (!f) return
    const name = String(f.name || f.path || 'resume').trim()
    const size = typeof f.size === 'number' ? f.size : undefined
    const path = String(f.path || '')
    if (!path) {
      showToast('未获取到文件路径，请重试')
      return
    }
    const err = validateResumeFileMeta(name, size)
    if (err) {
      pickFile({ path, name, size })
      showToast(err)
      return
    }
    // extra guard for extension
    const ext = getFileExtension(name)
    if (!['pdf', 'docx'].includes(ext)) {
      showToast('仅支持 PDF / DOCX 格式的简历')
      return
    }
    pickFile({ path, name, size })
  }
  const handleFail = (err: any) => {
    // user cancel is common; don't toast aggressively
    const msg = String(err?.errMsg || '')
    if (msg.toLowerCase().includes('cancel')) return
  }

  if (typeof anyUni.chooseMessageFile === 'function') {
    anyUni.chooseMessageFile({
      count: 1,
      type: 'file',
      extension: ['pdf', 'docx'],
      success: handleSuccess,
      fail: handleFail,
    })
    return
  }
  if (typeof (uni as any).chooseFile === 'function') {
    ;(uni as any).chooseFile({
      count: 1,
      type: 'all',
      extension: ['.pdf', '.docx', '.PDF', '.DOCX'],
      success: handleSuccess,
      fail: handleFail,
    })
    return
  }
  showToast('当前环境不支持文件选择')
}

async function onUpload() {
  const result = await submitUpload()
  if (result) {
    showToast('上传成功，正在分析')
  } else if (actionError.value?.message) {
    showToast(actionError.value.message)
  }
}

function onClearFile() {
  clearPickedFile()
}

async function onRetry() {
  const ok = await retryCurrentAnalysis()
  if (ok) showToast('已提交重试')
  else if (actionError.value?.message) showToast(actionError.value.message)
}

function onOpenResume(item: any) {
  if (!item?.resumeId) return
  void openResume(item.resumeId)
}

function onDeleteCurrent() {
  const id = currentResumeId.value
  if (!id) return
  const name = detail.value?.resumeName || '该简历'
  uni.showModal({
    title: '删除简历',
    content: `确认删除「${name}」吗？删除后原文件与分析结果将一并移除，且无法恢复。`,
    confirmText: '删除',
    cancelText: '取消',
    confirmColor: '#C0392B',
    success: async (res) => {
      if (!res.confirm) return
      const ok = await removeResume(id)
      showToast(ok ? '删除成功' : (actionError.value?.message || '删除失败'))
    },
  })
}

async function reloadList() {
  await refreshList()
}

onShow(() => {
  void refreshList()
})
</script>

<style scoped>
.resume-page { padding: 32rpx 32rpx 40rpx; }
.page-head { margin-bottom: 24rpx; }
.page-title { display: block; font-size: 44rpx; font-weight: 600; color: #1F2933; letter-spacing: 0; }
.page-desc { display: block; margin-top: 12rpx; font-size: 26rpx; color: #6B7785; line-height: 1.6; }
.section-hint { display: block; margin-top: 8rpx; margin-bottom: 20rpx; font-size: 24rpx; color: #6B7785; line-height: 1.6; }

.upload-box {
  display: flex;
  flex-direction: column;
  align-items: center;
  padding: 40rpx 24rpx;
  border: 2rpx dashed #CFD6DD;
  border-radius: 24rpx;
  background-color: #FAFBFC;
  min-height: 220rpx;
  box-sizing: border-box;
  justify-content: center;
}
.upload-box--error { border-color: rgba(192, 57, 43, 0.35); background-color: #FFF9F8; }
.upload-box__icon { width: 96rpx; height: 96rpx; display: flex; align-items: center; justify-content: center; }
.upload-box__title {
  margin-top: 16rpx; font-size: 30rpx; font-weight: 500; color: #2B3440; text-align: center;
  word-break: break-all; line-height: 1.5;
}
.upload-box__hint { margin-top: 10rpx; font-size: 24rpx; color: #6B7785; text-align: center; line-height: 1.6; }
.field-error { display: block; margin-top: 16rpx; font-size: 24rpx; color: #C0392B; line-height: 1.5; }
.upload-actions { margin-top: 24rpx; display: flex; gap: 16rpx; }
.upload-btn { flex: 1; }
.clear-btn { width: 180rpx; flex: 0 0 180rpx; }

.section-head { display: flex; align-items: center; justify-content: space-between; gap: 16rpx; }
.section-count { font-size: 26rpx; color: #6B7785; }
.status-pill {
  padding: 8rpx 16rpx; border-radius: 999rpx; background-color: #F0F2F5;
}
.status-pill--active { background-color: #EDF6F6; }
.status-pill--ok { background-color: #EDF7F2; }
.status-pill--danger { background-color: #FBF1F0; }
.status-pill__text { font-size: 22rpx; color: #5F6B76; line-height: 1.4; }
.status-pill--active .status-pill__text { color: #145E63; }
.status-pill--ok .status-pill__text { color: #126B4A; }
.status-pill--danger .status-pill__text { color: #C0392B; }

.detail-wrap { margin-top: 8rpx; }
.detail-meta { padding: 8rpx 0 20rpx; }
.detail-name { display: block; font-size: 32rpx; font-weight: 600; color: #1F2933; line-height: 1.4; word-break: break-all; }
.detail-sub { display: block; margin-top: 8rpx; font-size: 24rpx; color: #6B7785; line-height: 1.5; }

.steps-card { padding: 20rpx 0 8rpx; }
.step-row { display: flex; align-items: flex-start; }
.step-dot {
  width: 44rpx; height: 44rpx; border-radius: 999rpx; background-color: #E5E9ED; color: #6B7785;
  display: flex; align-items: center; justify-content: center; flex-shrink: 0; margin-right: 20rpx;
}
.step-dot--active { background-color: #145E63; color: #FFFFFF; }
.step-dot--done { background-color: #E8F3F2; color: #145E63; border: 2rpx solid rgba(20,94,99,0.24); box-sizing: border-box; }
.step-dot--danger { background-color: #FBF1F0; color: #C0392B; border: 2rpx solid rgba(192,57,43,0.2); box-sizing: border-box; }
.step-dot__text { font-size: 22rpx; font-weight: 600; line-height: 1; }
.step-main { flex: 1; min-width: 0; padding-bottom: 8rpx; }
.step-title { display: block; font-size: 28rpx; color: #1F2933; font-weight: 500; line-height: 1.4; }
.step-desc { display: block; margin-top: 6rpx; font-size: 24rpx; color: #6B7785; line-height: 1.5; }
.step-line { width: 2rpx; height: 28rpx; background-color: #E5E9ED; margin-left: 21rpx; margin-bottom: 8rpx; }

.progress-card { margin-top: 16rpx; padding: 20rpx 24rpx; background-color: #F7F9FA; border-radius: 20rpx; }
.progress-bar { height: 10rpx; background-color: #E8ECEF; border-radius: 999rpx; overflow: hidden; }
.progress-bar__fill { height: 100%; background-color: #145E63; border-radius: 999rpx; width: 35%; }
.progress-bar__fill--active { width: 60%; }
.progress-text { display: block; margin-top: 16rpx; font-size: 24rpx; color: #6B7785; line-height: 1.6; }

.error-card { margin-top: 20rpx; padding: 24rpx; background-color: #FFF9F8; border-radius: 20rpx; border: 1rpx solid rgba(192,57,43,0.12); }
.error-card__title { display: block; font-size: 28rpx; font-weight: 600; color: #8C2F25; }
.error-card__desc { display: block; margin-top: 8rpx; font-size: 24rpx; color: #8C4A44; line-height: 1.6; word-break: break-word; }
.retry-btn { margin-top: 20rpx; min-width: 220rpx; }

.result-block { margin-top: 8rpx; }
.score-card {
  margin-top: 16rpx; padding: 32rpx 24rpx; background-color: #F7FAFA; border-radius: 24rpx;
  display: flex; flex-direction: column; align-items: center;
}
.score-label { font-size: 24rpx; color: #6B7785; }
.score-value { margin-top: 8rpx; font-size: 80rpx; font-weight: 600; color: #145E63; line-height: 1.1; }
.score-hint { margin-top: 10rpx; font-size: 22rpx; color: #8A96A3; }

.result-section { margin-top: 28rpx; }
.tag-list { display: flex; flex-wrap: wrap; gap: 12rpx; margin-top: 16rpx; }
.tag-chip {
  padding: 10rpx 20rpx; background-color: #F3F8F8; color: #145E63; border-radius: 999rpx;
  font-size: 24rpx; line-height: 1.4; border: 1rpx solid rgba(20,94,99,0.10);
}
.muted-text { display: block; margin-top: 16rpx; font-size: 24rpx; color: #8A96A3; line-height: 1.6; }
.report-card { margin-top: 16rpx; padding: 24rpx; background-color: #FAFBFC; border-radius: 20rpx; border: 1rpx solid #EDF0F2; }
.report-text { font-size: 26rpx; color: #2B3440; line-height: 1.75; white-space: pre-wrap; word-break: break-word; }

.detail-actions { margin-top: 28rpx; display: flex; justify-content: flex-end; }
.danger-btn { min-width: 220rpx; color: #C0392B; border-color: rgba(192,57,43,0.28); }

.skeleton-list { display: flex; flex-direction: column; gap: 16rpx; margin-top: 16rpx; }
.skeleton-row { height: 112rpx; width: 100%; }
.inline-error { padding: 24rpx 0 8rpx; }
.inline-error__text { display: block; font-size: 26rpx; color: #6B7785; line-height: 1.6; }
.inline-retry { margin-top: 16rpx; min-width: 180rpx; }

.resume-list { margin-top: 16rpx; display: flex; flex-direction: column; }
.resume-row {
  display: flex; align-items: center; min-height: 120rpx; padding: 20rpx 0;
  border-bottom: 1rpx solid rgba(60,60,67,0.08);
}
.resume-row:last-child { border-bottom: none; }
.resume-row--hover { opacity: 0.86; }
.resume-row--active .resume-row__name { color: #145E63; }
.resume-row__icon { width: 64rpx; height: 64rpx; display: flex; align-items: center; justify-content: center; margin-right: 16rpx; flex-shrink: 0; }
.resume-row__main { flex: 1; min-width: 0; }
.resume-row__name { display: block; font-size: 30rpx; color: #1F2933; line-height: 1.45; font-weight: 500; word-break: break-all; }
.resume-row__meta { display: block; margin-top: 8rpx; font-size: 24rpx; color: #6B7785; line-height: 1.5; }
.resume-row__right { margin-left: 16rpx; flex-shrink: 0; }
.mini-status { font-size: 22rpx; color: #8A96A3; line-height: 1.4; }
.mini-status--active { color: #145E63; }
.mini-status--ok { color: #126B4A; }
.mini-status--danger { color: #C0392B; }
</style>

