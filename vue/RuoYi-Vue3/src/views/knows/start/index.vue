<template>
  <div class="app-container knows-page knows-theme-v2 start-page">
    <KnowsPageHeader title="开始一场模拟面试" description="选定职业方向与难度，匹配专属面试官，即刻开练" />

    <ol class="start-steps" aria-label="面试准备步骤">
      <li
        v-for="(step, idx) in steps"
        :key="step.title"
        class="start-step"
        :class="{ 'is-current': current === idx, 'is-done': current > idx }"
        :aria-current="current === idx ? 'step' : undefined"
      >
        <span class="step-indicator">
          <KnowsIcon v-if="current > idx" name="check" :size="14" />
          <template v-else>{{ idx + 1 }}</template>
        </span>
        <span class="step-copy">
          <span class="step-title">{{ step.title }}</span>
          <span class="step-desc">{{ step.description }}</span>
        </span>
      </li>
    </ol>

    <!-- 第1步：职业 -->
    <div v-show="current === 0" v-loading="careerLoading" class="step-panel">
      <div v-if="careerList.length" class="card-grid">
        <button
          v-for="c in careerList"
          :key="c.careerId"
          type="button"
          class="pick-card knows-ui-card"
          :class="{ active: careerId === c.careerId }"
          @click="pickCareer(c)"
        >
          <KnowsIcon v-if="careerId === c.careerId" name="check" :size="16" class="pick-check" />
          <span class="card-title">
            {{ c.careerName }}
            <KnowsChip v-if="c.ownerType === 'P'" tone="success" size="sm">公共</KnowsChip>
          </span>
          <span class="card-desc">{{ c.description || '暂无方向描述' }}</span>
        </button>
      </div>
      <KnowsEmpty v-else-if="!careerLoading" title="暂无可用职业，请先到「职业管理」配置">
        <template #action>
          <KnowsButton type="primary" plain @click="loadCareers">重新加载</KnowsButton>
        </template>
      </KnowsEmpty>
    </div>

    <!-- 第2步：难度 -->
    <div v-show="current === 1" class="step-panel">
      <div class="diff-grid">
        <button
          v-for="n in 5"
          :key="n"
          type="button"
          class="diff-card knows-ui-card"
          :class="{ active: difficulty === n }"
          :aria-pressed="difficulty === n"
          @click="difficulty = n"
        >
          <span class="diff-lv">Lv.{{ n }}</span>
          <span class="diff-bars" aria-hidden="true">
            <span v-for="s in 5" :key="s" class="diff-bar" :class="{ filled: s <= n }" />
          </span>
          <span class="diff-tip">{{ diffTip(n) }}</span>
        </button>
      </div>
    </div>

    <!-- 第3步：面试官 -->
    <div v-show="current === 2" v-loading="interviewerLoading" class="step-panel">
      <div v-if="interviewerList.length" class="card-grid">
        <button
          v-for="it in interviewerList"
          :key="it.interviewerId"
          type="button"
          class="pick-card knows-ui-card"
          :class="{ active: interviewerId === it.interviewerId }"
          @click="interviewerId = it.interviewerId"
        >
          <KnowsIcon v-if="interviewerId === it.interviewerId" name="check" :size="16" class="pick-check" />
          <span class="card-title">{{ it.interviewerName }}</span>
          <span class="card-desc">{{ it.personality || '专业面试官，还原真实面试场景' }}</span>
          <span class="card-tags">
            <KnowsChip v-if="it.pressureMode === '1'" tone="warning" size="sm">压力模式</KnowsChip>
            <KnowsChip tone="info" size="sm">追问 {{ it.followupFrequency ?? '-' }}/3</KnowsChip>
          </span>
        </button>
      </div>
      <KnowsEmpty v-else-if="!interviewerLoading" title="该职业暂无可用面试官，请先到「面试官管理」配置">
        <template #action>
          <KnowsButton type="primary" plain @click="loadInterviewers">重新加载</KnowsButton>
        </template>
      </KnowsEmpty>

      <!-- 可选：关联一份已分析完成的简历，AI 将针对简历内容深挖提问 -->
      <div class="resume-pick knows-ui-card">
        <span class="resume-label">关联简历</span>
        <el-select
          v-model="resumeId"
          popper-class="knows-layer"
          placeholder="可选：针对某份简历提问"
          clearable
          filterable
          class="resume-select"
        >
          <el-option v-for="r in resumeOptions" :key="r.resumeId" :label="r.resumeName" :value="r.resumeId" />
        </el-select>
        <span class="resume-tip">
          {{ resumeOptions.length ? '不关联则按职业方向通用提问' : '暂无已分析完成的简历，可先到「简历分析」上传' }}
        </span>
      </div>
    </div>

    <div class="start-footer">
      <KnowsButton v-if="current > 0" size="lg" class="knows-touch-target-mobile" @click="current--">上一步</KnowsButton>
      <KnowsButton v-if="current < 2" type="primary" size="lg" class="knows-touch-target-mobile" :disabled="!stepReady" @click="current++">
        下一步
      </KnowsButton>
      <KnowsButton v-else type="primary" size="lg" class="knows-touch-target-mobile" :loading="creating" @click="start">
        开始面试
      </KnowsButton>
    </div>
  </div>
</template>

<script setup name="KnowsStart">
import { useRouter, useRoute } from 'vue-router'
import KnowsPageHeader from '@/components/KnowsUI/KnowsPageHeader.vue'
import KnowsButton from '@/components/KnowsUI/KnowsButton.vue'
import KnowsChip from '@/components/KnowsUI/KnowsChip.vue'
import KnowsEmpty from '@/components/KnowsUI/KnowsEmpty.vue'
import KnowsIcon from '@/components/KnowsIcon/index.vue'
import { knowsMessage } from '@/knows-core/feedback'
import { listAvailableCareers } from '@/api/knows/career'
import { listAvailableInterviewers } from '@/api/knows/interviewer'
import { createSession } from '@/api/knows/session'
import { listResume } from '@/api/knows/resume'
import auth from '@/plugins/auth'

const router = useRouter()
const route = useRoute()

const steps = [
  { title: '选择职业', description: '确定面试方向' },
  { title: '选择难度', description: 'Lv.1 ~ Lv.5' },
  { title: '匹配面试官', description: '选人开面' }
]

const current = ref(0)
const careerLoading = ref(true)
const interviewerLoading = ref(false)
const creating = ref(false)

const careerList = ref([])
const interviewerList = ref([])
const resumeOptions = ref([])
const careerId = ref(undefined)
const careerName = ref('')
const difficulty = ref(undefined)
const interviewerId = ref(undefined)
/** 关联简历（可选）：仅列出分析成功(status=1)的简历 */
const resumeId = ref(undefined)

/** 当前步是否可前进 */
const stepReady = computed(() => {
  if (current.value === 0) return careerId.value != null
  if (current.value === 1) return difficulty.value != null
  return interviewerId.value != null
})

function diffTip(n) {
  const tips = { 1: '入门热身', 2: '基础考核', 3: '常规面试', 4: '拔高挑战', 5: '压力极限' }
  return tips[n] || ''
}

/** 选择职业：重置难度/面试官选择 */
function pickCareer(c) {
  careerId.value = c.careerId
  careerName.value = c.careerName
  difficulty.value = undefined
  interviewerId.value = undefined
  interviewerList.value = []
}

function loadCareers() {
  careerLoading.value = true
  listAvailableCareers().then(res => {
    careerList.value = res.data || []
    careerLoading.value = false
  }).catch(() => {
    careerLoading.value = false
  })
}

function loadInterviewers() {
  interviewerLoading.value = true
  listAvailableInterviewers(careerId.value).then(res => {
    interviewerList.value = res.data || []
    interviewerLoading.value = false
  }).catch(() => {
    interviewerLoading.value = false
  })
}

/** 加载可选简历（仅已分析完成的，未完成的无法注入面试） */
function loadResumes() {
  if (!auth.hasPermi('knows:resume:list')) return
  listResume({ pageNum: 1, pageSize: 100, analysisStatus: '1' }).then(res => {
    resumeOptions.value = res.rows || []
    // 从「简历分析」页跳转带入的预选（?resumeId=x）
    const preset = route.query.resumeId
    if (preset && resumeOptions.value.some(r => String(r.resumeId) === String(preset))) {
      resumeId.value = Number(preset)
    }
  }).catch(() => {})
}

// 进入第3步时按所选职业拉取面试官
watch(current, (v) => {
  if (v === 2) loadInterviewers()
})

/** 开始面试：三步信息 + 可选简历落库 → 跳转聊天页 */
async function start() {
  creating.value = true
  try {
    const payload = {
      careerId: careerId.value,
      difficultyLevel: difficulty.value,
      interviewerId: interviewerId.value
    }
    if (resumeId.value != null) {
      payload.resumeId = resumeId.value
    }
    const res = await createSession(payload)
    localStorage.setItem('currentSessionId', res.data.sessionId)
    localStorage.setItem('currentCareerName', careerName.value)
    router.push({
      path: route.path.startsWith('/app') ? '/app/chat' : '/knows/chat',
      query: { sessionId: res.data.sessionId }
    })
  } catch (e) {
    knowsMessage.error('创建会话失败，请稍后重试')
  } finally {
    creating.value = false
  }
}

loadCareers()
loadResumes()
</script>

<style scoped lang="scss">
.start-page { padding: var(--knows-space-6) var(--knows-space-5) var(--knows-space-10); }

.start-steps {
  display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: var(--knows-space-3);
  margin: 0 0 var(--knows-space-6); padding: 0; list-style: none;
}
.start-step {
  display: flex; align-items: center; gap: var(--knows-space-3);
  padding: var(--knows-space-3) var(--knows-space-4);
  background: var(--knows-surface);
  border: 1px solid var(--knows-border-subtle);
  border-radius: var(--knows-radius-lg);
  color: var(--knows-text-tertiary);
}
.start-step.is-current {
  border-color: var(--knows-color-primary-border);
  background: var(--knows-color-primary-soft);
}
.step-indicator {
  display: inline-flex; flex: none; align-items: center; justify-content: center;
  width: 28px; height: 28px; border-radius: var(--knows-radius-circle);
  background: var(--knows-surface-soft); color: var(--knows-text-secondary);
  font-size: var(--knows-font-sm); font-weight: var(--knows-font-weight-semibold);
  font-variant-numeric: tabular-nums;
}
.start-step.is-current .step-indicator { background: var(--knows-color-primary); color: var(--knows-text-inverse); }
.start-step.is-done .step-indicator { background: var(--knows-color-success-soft); color: var(--knows-color-success-ink); }
.step-copy { display: flex; flex-direction: column; min-width: 0; }
.step-title { color: var(--knows-text-primary); font-size: var(--knows-font-base); font-weight: var(--knows-font-weight-semibold); }
.step-desc { color: var(--knows-text-tertiary); font-size: var(--knows-font-xs); }

.step-panel { min-height: 260px; }
.card-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(220px, 1fr)); gap: var(--knows-space-4); }
.pick-card {
  position: relative; min-height: 120px; text-align: left; appearance: none; cursor: pointer;
  font-family: var(--knows-font-family-base);
  border-color: var(--knows-border-subtle);
  transition: border-color var(--knows-duration-base) var(--knows-ease-standard),
    background-color var(--knows-duration-base) var(--knows-ease-standard);
  &:hover { border-color: var(--knows-color-primary-border); }
  &.active {
    border-color: var(--knows-color-primary);
    background: var(--knows-color-primary-soft);
  }
}
.pick-check {
  position: absolute; top: var(--knows-space-3); right: var(--knows-space-3);
  color: var(--knows-color-primary);
}
.card-title {
  display: flex; flex-wrap: wrap; align-items: center; gap: var(--knows-space-2);
  color: var(--knows-text-primary); font-size: var(--knows-font-md); font-weight: var(--knows-font-weight-semibold);
}
.card-desc {
  display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden;
  min-height: 36px; margin: 0; color: var(--knows-text-secondary); font-size: var(--knows-font-sm);
}
.card-tags { display: flex; flex-wrap: wrap; gap: var(--knows-space-2); }

.diff-grid { display: grid; grid-template-columns: repeat(5, minmax(0, 1fr)); gap: var(--knows-space-4); }
.diff-card {
  display: flex; flex-direction: column; align-items: center; gap: var(--knows-space-2);
  padding: var(--knows-space-5) var(--knows-space-2); appearance: none; cursor: pointer;
  font-family: var(--knows-font-family-base); border-color: var(--knows-border-subtle);
  transition: border-color var(--knows-duration-base) var(--knows-ease-standard),
    background-color var(--knows-duration-base) var(--knows-ease-standard);
  &:hover { border-color: var(--knows-color-primary-border); }
  &.active { border-color: var(--knows-color-primary); background: var(--knows-color-primary-soft); }
}
.diff-lv { color: var(--knows-text-primary); font-size: var(--knows-font-xl); font-weight: var(--knows-font-weight-bold); }
.diff-bars { display: flex; gap: var(--knows-space-1); width: 72%; }
.diff-bar {
  flex: 1; height: 6px; border-radius: var(--knows-radius-pill);
  background: var(--knows-surface-soft);
}
.diff-bar.filled { background: var(--knows-color-primary); }
.diff-tip { color: var(--knows-text-secondary); font-size: var(--knows-font-xs); }

.start-footer {
  display: flex; flex-wrap: wrap; justify-content: center; gap: var(--knows-space-4);
  margin-top: var(--knows-space-8);
}
.resume-pick {
  display: flex; flex-wrap: wrap; align-items: center; gap: var(--knows-space-3);
  margin-top: var(--knows-space-5); padding: var(--knows-space-4);
  background: var(--knows-surface-subtle);
}
.resume-label { color: var(--knows-text-primary); font-size: var(--knows-font-base); font-weight: var(--knows-font-weight-semibold); }
.resume-select { width: 320px; max-width: 100%; }
.resume-tip { color: var(--knows-text-tertiary); font-size: var(--knows-font-xs); }

@media (max-width: 767px) {
  .start-page { padding: var(--knows-space-4) var(--knows-space-3) var(--knows-space-8); }
  .start-steps { grid-template-columns: minmax(0, 1fr); }
  .diff-grid { grid-template-columns: repeat(5, minmax(0, 1fr)); gap: var(--knows-space-2); }
  .diff-card { min-height: var(--knows-touch-min); padding: var(--knows-space-3) var(--knows-space-1); }
  .pick-card, .diff-card { min-height: var(--knows-touch-min); }
  .resume-select { width: 100%; }
  .start-footer { flex-direction: column; }
  .start-footer .knows-ui-button { width: 100%; }
}
</style>
