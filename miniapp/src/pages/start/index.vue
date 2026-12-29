<template>
  <view class="knows-page start-page">
    <view class="step-header">
      <text class="step-title">开始模拟面试</text>
      <text class="step-subtitle">三步配置你的专属面试</text>
      <view class="step-track" aria-label="步骤进度">
        <view class="step-node">
          <view :class="['step-dot', { 'step-dot--active': step >= 1, 'step-dot--done': step > 1 }]">{{ step > 1 ? '✓' : '1' }}</view>
          <text :class="['step-label', { 'step-label--active': step === 1 }]">职业</text>
        </view>
        <view :class="['step-line', { 'step-line--active': step > 1 }]" />
        <view class="step-node">
          <view :class="['step-dot', { 'step-dot--active': step >= 2, 'step-dot--done': step > 2 }]">{{ step > 2 ? '✓' : '2' }}</view>
          <text :class="['step-label', { 'step-label--active': step === 2 }]">难度</text>
        </view>
        <view :class="['step-line', { 'step-line--active': step > 2 }]" />
        <view class="step-node">
          <view :class="['step-dot', { 'step-dot--active': step >= 3 }]">3</view>
          <text :class="['step-label', { 'step-label--active': step === 3 }]">面试官</text>
        </view>
      </view>
    </view>

    <view v-if="loadError" class="knows-card state-card">
      <text class="state-card__title">加载失败</text>
      <text class="state-card__desc">{{ loadError }}</text>
      <button class="knows-btn knows-btn--secondary retry-btn" @tap="reloadCurrentStep">重试</button>
    </view>

    <!-- Step 1: career -->
    <view v-else-if="step === 1" class="knows-card">
      <text class="knows-section-title">选择职业方向</text>
      <text class="step-hint">先选你要模拟的岗位方向。</text>
      <view v-if="loading" class="skeleton-list">
        <view v-for="i in 4" :key="i" class="knows-skeleton skeleton-row" />
      </view>
      <view v-else-if="careers.length === 0" class="knows-empty">
        <KnowsIcon name="career" :size="72" color="#AAB4BE" />
        <text class="knows-empty__text">暂无可选职业方向</text>
      </view>
      <view v-else class="option-list">
        <view
          v-for="item in careers"
          :key="item.careerId"
          :class="['option-row', { 'option-row--selected': selectedCareerId === item.careerId }]"
          hover-class="option-row--hover"
          :hover-stay-time="80"
          @tap="selectCareer(item)"
        >
          <view class="option-row__icon">
            <KnowsIcon name="career" :size="40" :color="selectedCareerId === item.careerId ? '#145E63' : '#6B7785'" />
          </view>
          <view class="option-row__main">
            <text class="option-row__label">{{ item.careerName || '未命名职业' }}</text>
            <text v-if="item.description" class="option-row__desc">{{ item.description }}</text>
          </view>
          <view class="option-row__check">
            <KnowsIcon v-if="selectedCareerId === item.careerId" name="check" :size="36" color="#145E63" />
          </view>
        </view>
      </view>
    </view>

    <!-- Step 2: difficulty -->
    <view v-else-if="step === 2" class="knows-card">
      <text class="knows-section-title">选择面试难度</text>
      <text class="step-hint">难度会影响追问深度与评分标准。</text>
      <view class="option-list">
        <view
          v-for="item in difficultyOptions"
          :key="item.value"
          :class="['option-row', { 'option-row--selected': selectedDifficulty === item.value }]"
          hover-class="option-row--hover"
          :hover-stay-time="80"
          @tap="selectedDifficulty = item.value"
        >
          <view class="option-row__icon">
            <KnowsIcon :name="item.icon" :size="40" :color="selectedDifficulty === item.value ? '#145E63' : '#6B7785'" />
          </view>
          <view class="option-row__main">
            <text class="option-row__label">{{ item.label }}</text>
            <text class="option-row__desc">{{ item.desc }}</text>
          </view>
          <view class="option-row__check">
            <KnowsIcon v-if="selectedDifficulty === item.value" name="check" :size="36" color="#145E63" />
          </view>
        </view>
      </view>
    </view>

    <!-- Step 3: interviewer + optional resume -->
    <view v-else class="step3-wrap">
      <view class="knows-card">
        <text class="knows-section-title">选择面试官</text>
        <text class="step-hint">不同面试官会带来不同的提问风格。</text>
        <view v-if="loading" class="skeleton-list">
          <view v-for="i in 3" :key="i" class="knows-skeleton skeleton-row" />
        </view>
        <view v-else-if="interviewers.length === 0" class="knows-empty knows-empty--compact">
          <KnowsIcon name="interviewer" :size="64" color="#AAB4BE" />
          <text class="knows-empty__text">该职业暂无可选面试官，可返回上一步</text>
        </view>
        <view v-else class="option-list">
          <view
            v-for="item in interviewers"
            :key="item.interviewerId"
            :class="['option-row', { 'option-row--selected': selectedInterviewerId === item.interviewerId }]"
            hover-class="option-row--hover"
            :hover-stay-time="80"
            @tap="selectedInterviewerId = item.interviewerId"
          >
            <view class="option-row__icon">
              <KnowsIcon name="interviewer" :size="40" :color="selectedInterviewerId === item.interviewerId ? '#145E63' : '#6B7785'" />
            </view>
            <view class="option-row__main">
              <text class="option-row__label">{{ item.interviewerName || '未命名面试官' }}</text>
              <text v-if="item.styleDesc || item.description" class="option-row__desc">{{ item.styleDesc || item.description }}</text>
            </view>
            <view class="option-row__check">
              <KnowsIcon v-if="selectedInterviewerId === item.interviewerId" name="check" :size="36" color="#145E63" />
            </view>
          </view>
        </view>
      </view>

      <view class="knows-card resume-card">
        <view class="resume-card__head">
          <text class="knows-section-title">关联简历（可选）</text>
          <text class="resume-card__optional">可跳过</text>
        </view>
        <text class="step-hint">关联后，面试官会结合你的经历提问。</text>
        <view v-if="resumeLoading" class="skeleton-list">
          <view class="knows-skeleton skeleton-row skeleton-row--sm" />
        </view>
        <view v-else class="option-list option-list--compact">
          <view
            :class="['option-row option-row--compact', { 'option-row--selected': selectedResumeId === null }]"
            hover-class="option-row--hover"
            :hover-stay-time="80"
            @tap="selectedResumeId = null"
          >
            <view class="option-row__main">
              <text class="option-row__label">不关联简历</text>
            </view>
            <view class="option-row__check">
              <KnowsIcon v-if="selectedResumeId === null" name="check" :size="36" color="#145E63" />
            </view>
          </view>
          <view
            v-for="r in resumes"
            :key="r.resumeId"
            :class="['option-row option-row--compact', { 'option-row--selected': selectedResumeId === r.resumeId }]"
            hover-class="option-row--hover"
            :hover-stay-time="80"
            @tap="selectedResumeId = r.resumeId"
          >
            <view class="option-row__main">
              <text class="option-row__label">{{ r.resumeName || ('简历 #' + r.resumeId) }}</text>
              <text class="option-row__desc">{{ formatResumeMeta(r) }}</text>
            </view>
            <view class="option-row__check">
              <KnowsIcon v-if="selectedResumeId === r.resumeId" name="check" :size="36" color="#145E63" />
            </view>
          </view>
        </view>
      </view>
    </view>

    <view class="bottom-bar knows-safe-bottom">
      <button v-if="step > 1" class="knows-btn knows-btn--secondary bottom-btn bottom-btn--secondary" :disabled="submitting" @tap="prevStep">上一步</button>
      <button
        class="knows-btn knows-btn--primary bottom-btn"
        :disabled="!canProceed || submitting"
        :loading="submitting"
        @tap="nextStep"
      >
        {{ primaryLabel }}
      </button>
    </view>
  </view>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { onLoad } from '@dcloudio/uni-app'
import KnowsIcon from '../../components/KnowsIcon/KnowsIcon.vue'
import { http } from '../../services/http'
import { mapApiError } from '../../utils/error-map'

type Career = { careerId: number; careerName: string; description?: string }
type Interviewer = { interviewerId: number; interviewerName: string; styleDesc?: string; description?: string }
type Resume = { resumeId: number; resumeName?: string; analysisStatus?: number; createTime?: string }

const step = ref<1 | 2 | 3>(1)
const loading = ref(false)
const resumeLoading = ref(false)
const submitting = ref(false)
const loadError = ref('')

const careers = ref<Career[]>([])
const interviewers = ref<Interviewer[]>([])
const resumes = ref<Resume[]>([])

const selectedCareerId = ref<number | null>(null)
const selectedCareerName = ref('')
const selectedDifficulty = ref<number | null>(null)
const selectedInterviewerId = ref<number | null>(null)
const selectedResumeId = ref<number | null>(null)

const difficultyOptions = [
  { value: 1, label: '入门', desc: '基础概念与常见场景，适合热身', icon: 'level' },
  { value: 2, label: '进阶', desc: '原理理解与项目实践，考察深度', icon: 'chart-line' },
  { value: 3, label: '高阶', desc: '系统设计与疑难追问，贴近实战', icon: 'interviewer' },
]

const canProceed = computed(() => {
  if (step.value === 1) return selectedCareerId.value != null
  if (step.value === 2) return selectedDifficulty.value != null
  return selectedInterviewerId.value != null && !submitting.value
})

const primaryLabel = computed(() => {
  if (step.value < 3) return '下一步'
  return submitting.value ? '正在创建…' : '开始面试'
})

function asList<T>(res: unknown): T[] {
  if (Array.isArray(res)) return res as T[]
  const r = res as any
  if (Array.isArray(r?.rows)) return r.rows as T[]
  if (Array.isArray(r?.data)) return r.data as T[]
  if (Array.isArray(r?.list)) return r.list as T[]
  return []
}

function showToast(title: string) {
  uni.showToast({ title, icon: 'none', duration: 1800 })
}

async function loadCareers() {
  loading.value = true
  loadError.value = ''
  try {
    const res = await http.get<unknown>('/knows/career/available')
    careers.value = asList<Career>(res)
  } catch (e) {
    loadError.value = mapApiError(e, '职业列表加载失败，请重试').message
  } finally {
    loading.value = false
  }
}

async function loadInterviewers() {
  if (!selectedCareerId.value) return
  loading.value = true
  loadError.value = ''
  try {
    const res = await http.get<unknown>(`/knows/interviewer/available?careerId=${encodeURIComponent(String(selectedCareerId.value))}`)
    interviewers.value = asList<Interviewer>(res)
  } catch (e) {
    loadError.value = mapApiError(e, '面试官列表加载失败，请重试').message
  } finally {
    loading.value = false
  }
}

async function loadResumes() {
  resumeLoading.value = true
  try {
    const res = await http.get<any>('/knows/resume/list?pageNum=1&pageSize=20')
    resumes.value = asList<Resume>(res)
  } catch {
    // resume is optional; fail silently with empty list
    resumes.value = []
  } finally {
    resumeLoading.value = false
  }
}

function reloadCurrentStep() {
  if (step.value === 1) return loadCareers()
  if (step.value === 3) return loadInterviewers()
}

function selectCareer(item: Career) {
  selectedCareerId.value = item.careerId
  selectedCareerName.value = item.careerName || ''
}

function prevStep() {
  if (submitting.value) return
  if (step.value === 3) { step.value = 2; return }
  if (step.value === 2) { step.value = 1; return }
}

async function nextStep() {
  if (!canProceed.value || submitting.value) return
  if (step.value === 1) {
    step.value = 2
    return
  }
  if (step.value === 2) {
    step.value = 3
    selectedInterviewerId.value = null
    await Promise.all([loadInterviewers(), loadResumes()])
    return
  }
  await createAndEnter()
}

function formatResumeMeta(r: Resume): string {
  const statusMap: Record<number, string> = { 0: '解析中', 1: '已生成', 2: '分析失败' }
  const status = typeof r.analysisStatus === 'number' ? (statusMap[r.analysisStatus] || '') : ''
  return status || '可用于个性化提问'
}

async function createAndEnter() {
  if (!selectedCareerId.value || !selectedDifficulty.value || !selectedInterviewerId.value) return
  submitting.value = true
  try {
    const payload: Record<string, unknown> = {
      careerId: selectedCareerId.value,
      difficulty: selectedDifficulty.value,
      interviewerId: selectedInterviewerId.value,
    }
    if (selectedResumeId.value != null) payload.resumeId = selectedResumeId.value
    const res = await http.post<any>('/knows/session/create', payload)
    const sessionId = Number(res?.sessionId ?? res?.data?.sessionId ?? res)
    if (!Number.isInteger(sessionId) || sessionId <= 0) {
      throw { code: 'INVALID_RESPONSE', message: '创建会话失败：未返回会话编号' }
    }
    const q = `sessionId=${encodeURIComponent(String(sessionId))}&careerName=${encodeURIComponent(selectedCareerName.value)}`
    uni.redirectTo({ url: `/pages/chat/index?${q}` })
  } catch (e) {
    const err = mapApiError(e, '创建会话失败，请稍后重试')
    showToast(err.message)
  } finally {
    submitting.value = false
  }
}

onLoad(() => {
  void loadCareers()
})
</script>

<style scoped>
.start-page {
  padding: 32rpx 32rpx 180rpx;
}
.step-header {
  margin-bottom: 28rpx;
}
.step-title {
  display: block;
  font-size: 44rpx;
  font-weight: 600;
  color: #1F2933;
  letter-spacing: 0;
}
.step-subtitle {
  display: block;
  margin-top: 8rpx;
  font-size: 26rpx;
  color: #6B7785;
}
.step-track {
  display: flex;
  align-items: flex-start;
  margin-top: 32rpx;
}
.step-node {
  display: flex;
  flex-direction: column;
  align-items: center;
  width: 96rpx;
}
.step-dot {
  width: 48rpx;
  height: 48rpx;
  border-radius: 999rpx;
  background-color: #E5E9ED;
  color: #6B7785;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 24rpx;
  font-weight: 600;
}
.step-dot--active {
  background-color: #145E63;
  color: #FFFFFF;
}
.step-dot--done {
  background-color: #E8F3F2;
  color: #145E63;
  border: 2rpx solid rgba(20, 94, 99, 0.24);
}
.step-label {
  margin-top: 10rpx;
  font-size: 22rpx;
  color: #9AA6B2;
}
.step-label--active {
  color: #145E63;
  font-weight: 500;
}
.step-line {
  flex: 1;
  height: 2rpx;
  background-color: #E5E9ED;
  margin: 24rpx 8rpx 0;
}
.step-line--active {
  background-color: rgba(20, 94, 99, 0.35);
}
.step-hint {
  display: block;
  margin-top: 8rpx;
  margin-bottom: 20rpx;
  font-size: 24rpx;
  color: #6B7785;
  line-height: 1.6;
}
.option-list {
  display: flex;
  flex-direction: column;
  gap: 16rpx;
}
.option-list--compact {
  gap: 12rpx;
}
.option-row {
  display: flex;
  align-items: center;
  min-height: 112rpx;
  padding: 24rpx;
  background-color: #FFFFFF;
  border: 2rpx solid #E5E9ED;
  border-radius: 20rpx;
  box-sizing: border-box;
  transition: transform 120ms ease, opacity 120ms ease, background-color 120ms ease;
}
.option-row--compact {
  min-height: 96rpx;
  padding: 20rpx 24rpx;
}
.option-row--hover {
  opacity: 0.92;
}
.option-row--selected {
  background-color: #F3F8F8;
  border-color: rgba(20, 94, 99, 0.45);
  box-shadow: 0 0 0 2rpx rgba(20, 94, 99, 0.06) inset;
}
.option-row__icon {
  width: 56rpx;
  height: 56rpx;
  display: flex;
  align-items: center;
  justify-content: center;
  margin-right: 16rpx;
  flex-shrink: 0;
}
.option-row__main {
  flex: 1;
  min-width: 0;
}
.option-row__label {
  display: block;
  font-size: 30rpx;
  color: #1F2933;
  font-weight: 500;
  line-height: 1.4;
}
.option-row__desc {
  display: block;
  margin-top: 6rpx;
  font-size: 24rpx;
  color: #6B7785;
  line-height: 1.5;
}
.option-row__check {
  width: 40rpx;
  height: 40rpx;
  margin-left: 16rpx;
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}
.skeleton-list {
  display: flex;
  flex-direction: column;
  gap: 16rpx;
}
.skeleton-row {
  height: 112rpx;
  width: 100%;
}
.skeleton-row--sm {
  height: 96rpx;
}
.state-card__title {
  display: block;
  font-size: 32rpx;
  font-weight: 600;
  color: #1F2933;
}
.state-card__desc {
  display: block;
  margin-top: 12rpx;
  font-size: 26rpx;
  color: #6B7785;
  line-height: 1.6;
}
.retry-btn {
  margin-top: 24rpx;
}
.step3-wrap {
  display: flex;
  flex-direction: column;
  gap: 24rpx;
}
.resume-card__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.resume-card__optional {
  font-size: 22rpx;
  color: #7A8692;
}
.bottom-bar {
  position: fixed;
  left: 0;
  right: 0;
  bottom: 0;
  display: flex;
  gap: 16rpx;
  padding: 16rpx 32rpx;
  background-color: rgba(255, 255, 255, 0.96);
  border-top: 1rpx solid rgba(60, 60, 67, 0.08);
  box-sizing: border-box;
}
.bottom-btn {
  flex: 1;
}
.bottom-btn--secondary {
  flex: 0 0 220rpx;
}
</style>
