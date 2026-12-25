<template>
  <div class="start-page">
    <div class="start-header">
      <h2>开始一场模拟面试</h2>
      <p>选定职业方向与难度，匹配专属面试官，即刻开练</p>
    </div>

    <el-steps :active="current" align-center class="start-steps">
      <el-step title="选择职业" description="确定面试方向" :icon="Briefcase" />
      <el-step title="选择难度" description="Lv.1 ~ Lv.5" :icon="Medal" />
      <el-step title="匹配面试官" description="选人开面" :icon="User" />
    </el-steps>

    <!-- 第1步：职业 -->
    <div v-show="current === 0" v-loading="careerLoading" class="step-panel">
      <div v-if="careerList.length" class="card-grid">
        <div
          v-for="c in careerList"
          :key="c.careerId"
          class="pick-card"
          :class="{ active: careerId === c.careerId }"
          @click="pickCareer(c)"
        >
          <div class="card-title">
            {{ c.careerName }}
            <el-tag v-if="c.ownerType === 'P'" size="small" type="success">公共</el-tag>
          </div>
          <p class="card-desc">{{ c.description || '暂无方向描述' }}</p>
        </div>
      </div>
      <el-empty v-else-if="!careerLoading" description="暂无可用职业，请先到「职业管理」配置">
        <el-button type="primary" plain @click="loadCareers">重新加载</el-button>
      </el-empty>
    </div>

    <!-- 第2步：难度 -->
    <div v-show="current === 1" class="step-panel">
      <div class="diff-grid">
        <div
          v-for="n in 5"
          :key="n"
          class="diff-card"
          :class="{ active: difficulty === n }"
          @click="difficulty = n"
        >
          <div class="diff-lv">Lv.{{ n }}</div>
          <div class="diff-stars">{{ stars(n) }}</div>
          <div class="diff-tip">{{ diffTip(n) }}</div>
        </div>
      </div>
    </div>

    <!-- 第3步：面试官 -->
    <div v-show="current === 2" v-loading="interviewerLoading" class="step-panel">
      <div v-if="interviewerList.length" class="card-grid">
        <div
          v-for="it in interviewerList"
          :key="it.interviewerId"
          class="pick-card"
          :class="{ active: interviewerId === it.interviewerId }"
          @click="interviewerId = it.interviewerId"
        >
          <div class="card-title">
            {{ it.interviewerName }}
          </div>
          <p class="card-desc">{{ it.personality || '专业面试官，还原真实面试场景' }}</p>
          <div class="card-tags">
            <el-tag v-if="it.pressureMode === '1'" size="small" type="danger">压力模式</el-tag>
            <el-tag size="small" type="info">追问 {{ it.followupFrequency ?? '-' }}/3</el-tag>
          </div>
        </div>
      </div>
      <el-empty v-else-if="!interviewerLoading" description="该职业暂无可用面试官，请先到「面试官管理」配置">
        <el-button type="primary" plain @click="loadInterviewers">重新加载</el-button>
      </el-empty>

      <!-- 可选：关联一份已分析完成的简历，AI 将针对简历内容深挖提问 -->
      <div class="resume-pick">
        <span class="resume-label">关联简历</span>
        <el-select
          v-model="resumeId"
          placeholder="可选：针对某份简历提问"
          clearable
          filterable
          style="width: 320px"
        >
          <el-option v-for="r in resumeOptions" :key="r.resumeId" :label="r.resumeName" :value="r.resumeId" />
        </el-select>
        <span class="resume-tip">
          {{ resumeOptions.length ? '不关联则按职业方向通用提问' : '暂无已分析完成的简历，可先到「简历分析」上传' }}
        </span>
      </div>
    </div>

    <div class="start-footer">
      <el-button v-if="current > 0" @click="current--">上一步</el-button>
      <el-button v-if="current < 2" type="primary" :disabled="!stepReady" @click="current++">下一步</el-button>
      <el-button v-else type="primary" :loading="creating" @click="start">开始面试</el-button>
    </div>
  </div>
</template>

<script setup name="KnowsStart">
import { Briefcase, Medal, User } from '@element-plus/icons-vue'
import { useRouter, useRoute } from 'vue-router'
import { listAvailableCareers } from '@/api/knows/career'
import { listAvailableInterviewers } from '@/api/knows/interviewer'
import { createSession } from '@/api/knows/session'
import { listResume } from '@/api/knows/resume'
import auth from '@/plugins/auth'

const { proxy } = getCurrentInstance()
const router = useRouter()
const route = useRoute()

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

function stars(n) {
  return '★'.repeat(n) + '☆'.repeat(5 - n)
}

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
    router.push({ path: '/knows/chat', query: { sessionId: res.data.sessionId } })
  } catch (e) {
    proxy.$modal.msgError('创建会话失败，请稍后重试')
  } finally {
    creating.value = false
  }
}

loadCareers()
loadResumes()
</script>

<style scoped>
.start-page {
  max-width: 960px;
  margin: 0 auto;
  padding: 24px 16px;
}

.start-header {
  text-align: center;
  margin-bottom: 32px;
}
.start-header h2 {
  margin: 0 0 8px;
  font-size: 22px;
  color: var(--el-text-color-primary);
}
.start-header p {
  margin: 0;
  color: var(--el-text-color-secondary);
  font-size: 14px;
}

.start-steps {
  margin-bottom: 28px;
}

.step-panel {
  min-height: 260px;
}

.card-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(220px, 1fr));
  gap: 16px;
}

.pick-card {
  border: 1px solid var(--el-border-color-light);
  border-radius: 8px;
  padding: 16px;
  cursor: pointer;
  transition: all .2s;
  background: var(--el-bg-color);
}
.pick-card:hover {
  border-color: var(--el-color-primary);
  transform: translateY(-2px);
  box-shadow: 0 4px 12px rgba(0, 0, 0, .08);
}
.pick-card.active {
  border-color: var(--el-color-primary);
  background: var(--el-color-primary-light-9);
  box-shadow: 0 4px 12px rgba(64, 158, 255, .15);
}

.card-title {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 16px;
  font-weight: 600;
  margin-bottom: 8px;
}
.card-desc {
  margin: 0 0 10px;
  font-size: 13px;
  color: var(--el-text-color-secondary);
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
  min-height: 36px;
}
.card-tags {
  display: flex;
  gap: 6px;
}

.diff-grid {
  display: grid;
  grid-template-columns: repeat(5, 1fr);
  gap: 16px;
}
.diff-card {
  text-align: center;
  padding: 20px 8px;
  border: 1px solid var(--el-border-color-light);
  border-radius: 8px;
  cursor: pointer;
  transition: all .2s;
}
.diff-card:hover {
  border-color: var(--el-color-primary);
  transform: translateY(-2px);
}
.diff-card.active {
  border-color: var(--el-color-primary);
  background: var(--el-color-primary-light-9);
}
.diff-lv {
  font-size: 20px;
  font-weight: 700;
  margin-bottom: 6px;
}
.diff-stars {
  color: #f7ba2a;
  letter-spacing: 2px;
  margin-bottom: 8px;
}
.diff-tip {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

.start-footer {
  display: flex;
  justify-content: center;
  gap: 16px;
  margin-top: 28px;
}

.resume-pick {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-top: 20px;
  padding-top: 16px;
  border-top: 1px dashed var(--el-border-color-light);
}
.resume-label {
  font-size: 14px;
  font-weight: 600;
  color: var(--el-text-color-primary);
}
.resume-tip {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
</style>
