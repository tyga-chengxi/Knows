<template>
  <div class="app-container review-page">
    <!-- 状态筛选 + 会话列表 -->
    <div class="review-card">
      <el-tabs v-model="status" class="review-tabs" @tab-change="handleQuery">
        <el-tab-pane label="全部" name="" />
        <el-tab-pane label="进行中" name="0" />
        <el-tab-pane label="已结束" name="1" />
        <el-tab-pane label="已归档" name="2" />
      </el-tabs>

      <div class="table-wrap">
        <el-table :data="list" v-loading="loading">
          <el-table-column label="面试官" prop="roleName" min-width="140">
            <template #default="{ row }">{{ row.roleName || '-' }}</template>
          </el-table-column>
          <el-table-column label="职业" prop="careerName" min-width="120">
            <template #default="{ row }">{{ row.careerName || '-' }}</template>
          </el-table-column>
          <el-table-column label="难度" width="80" align="center">
            <template #default="{ row }">{{ row.difficultyLevel != null ? 'Lv.' + row.difficultyLevel : '-' }}</template>
          </el-table-column>
          <el-table-column label="面试类型" width="110" align="center">
            <template #default="{ row }">{{ typeText(row.interviewType) }}</template>
          </el-table-column>
          <el-table-column label="状态" width="90" align="center">
            <template #default="{ row }">
              <span class="status-tag" :class="'status-' + (row.status ?? '')">{{ statusText(row.status) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="轮数" prop="totalRounds" width="70" align="center" />
          <el-table-column label="总分" width="90" align="center">
            <template #default="{ row }">{{ row.scoreTotal ?? '-' }}</template>
          </el-table-column>
          <el-table-column label="开始时间" prop="startedAt" width="170" align="center" />
          <el-table-column label="操作" width="190" align="center" fixed="right">
            <template #default="{ row }">
              <el-button link type="primary" icon="View" @click="openReview(row)">复盘</el-button>
              <el-button
                v-if="row.status === '0'"
                v-hasPermi="['knows:chat:history']"
                link type="primary"
                icon="ChatDotRound"
                @click="continueChat(row)"
              >继续面试</el-button>
            </template>
          </el-table-column>
          <template #empty>
            <el-empty description="暂无会话记录" />
          </template>
        </el-table>

        <pagination
          v-show="total > 0"
          :total="total"
          v-model:page="queryParams.pageNum"
          v-model:limit="queryParams.pageSize"
          @pagination="getList"
        />
      </div>
    </div>

    <!-- 复盘详情抽屉：会话概览 + 综合评价 + 全量打分问答 -->
    <el-drawer
      v-model="drawerVisible"
      :title="'面试复盘 · ' + (review.roleName || '')"
      size="54%"
      destroy-on-close
    >
      <div v-loading="reviewLoading" v-if="review.sessionId">
        <div class="drawer-toolbar">
          <el-button
            v-hasPermi="['knows:word:export']"
            class="btn-brand"
            icon="Download"
            :loading="exporting"
            @click="handleExport"
          >导出Word</el-button>
        </div>
        <el-descriptions :column="2" border size="small">
          <el-descriptions-item label="面试官">{{ review.roleName || '-' }}</el-descriptions-item>
          <el-descriptions-item label="职业">{{ review.careerName || '-' }}</el-descriptions-item>
          <el-descriptions-item label="难度">{{ review.difficultyLevel != null ? 'Lv.' + review.difficultyLevel : '-' }}</el-descriptions-item>
          <el-descriptions-item label="状态">{{ statusText(review.status) }}</el-descriptions-item>
          <el-descriptions-item label="面试类型">{{ typeText(review.interviewType) }}</el-descriptions-item>
          <el-descriptions-item label="总轮数">{{ review.totalRounds ?? '-' }}</el-descriptions-item>
          <el-descriptions-item label="总分">{{ review.scoreTotal ?? '-' }}</el-descriptions-item>
          <el-descriptions-item label="开始时间">{{ review.startedAt || '-' }}</el-descriptions-item>
          <el-descriptions-item label="结束时间">{{ review.endedAt || '-' }}</el-descriptions-item>
        </el-descriptions>

        <!-- 综合评价：异步总结三态（生成中 / 失败可重试 / 完成或无需） -->
        <div v-if="review.summarizeStatus === 'RUNNING'" class="eval-box eval-pending">
          <div class="eval-title">综合评价</div>
          <div class="eval-loading">
            <el-icon class="is-loading"><Loading /></el-icon>
            <span>综合评价生成中…（面试已结束，正在异步分析整场对话）</span>
          </div>
        </div>
        <div v-else-if="review.summarizeStatus === 'FAILED' && !review.evaluation" class="eval-box eval-failed">
          <div class="eval-title">综合评价</div>
          <div class="eval-fail-row">
            <span>综合评价生成失败，不影响查看下方打分问答，可稍后重试。</span>
            <el-button v-hasPermi="['knows:session:end']" link type="primary" :loading="retrying" @click="handleRetrySummary">重新生成</el-button>
          </div>
        </div>
        <div v-else-if="review.evaluation" class="eval-box">
          <div class="eval-title">综合评价</div>
          <div class="eval-content">{{ review.evaluation }}</div>
        </div>

        <!-- 全量问答时间线 -->
        <div class="review-timeline">
          <div
            v-for="(msg, idx) in review.messages"
            :key="idx"
            class="msg-item"
            :class="msg.sender === 'u' ? 'msg-user' : 'msg-ai'"
          >
            <div class="msg-head">
              <span class="msg-name">{{ msg.sender === 'u' ? '我' : review.roleName || 'AI面试官' }}</span>
              <span class="msg-round">第{{ msg.roundNum }}轮</span>
              <span class="msg-time">{{ msg.createdAt }}</span>
            </div>
            <div class="msg-content">{{ msg.content }}</div>
            <div
              v-if="msg.sender === 'a' && (msg.questionScore != null || msg.suggestion)"
              class="msg-score"
            >
              <span v-if="msg.questionScore != null" class="score">本题评分：{{ msg.questionScore }}</span>
              <span v-if="msg.suggestion" class="suggestion">建议：{{ msg.suggestion }}</span>
            </div>
          </div>
          <el-empty v-if="!review.messages || !review.messages.length" description="暂无问答记录" />
        </div>
      </div>
    </el-drawer>
  </div>
</template>

<script setup>
import { ref, watch, onMounted, onBeforeUnmount } from 'vue'
import { useRouter } from 'vue-router'
import { listSessions, getSessionReview, exportSessionWord, retrySummary } from '@/api/knows/session'
import { Loading } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'

const router = useRouter()

const loading = ref(false)
const list = ref([])
const total = ref(0)
const status = ref('')
const queryParams = ref({ pageNum: 1, pageSize: 10 })

const drawerVisible = ref(false)
const reviewLoading = ref(false)
const review = ref({})
const exporting = ref(false)
const retrying = ref(false)
const retrySessionId = ref('')   // 正在轮询/重试的会话ID
let summaryTimer = null           // 异步总结轮询定时器（2s/次，最长 150s 兜底）

const typeText = (t) => ({ '0': '标准面试', '1': '专项刷题', '2': '自由对话' }[t] ?? '-')
const statusText = (s) => ({ '0': '进行中', '1': '已结束', '2': '已归档' }[s] ?? '-')

/** 加载会话列表（行级过滤后端完成，无需前端处理） */
async function getList() {
  loading.value = true
  try {
    const res = await listSessions({ ...queryParams.value, status: status.value })
    list.value = res.rows || []
    total.value = res.total || 0
  } finally {
    loading.value = false
  }
}

/** 切换状态 Tabs */
function handleQuery() {
  queryParams.value.pageNum = 1
  getList()
}

/** 打开复盘详情抽屉 */
async function openReview(row) {
  stopSummaryPoll()
  drawerVisible.value = true
  reviewLoading.value = true
  review.value = {}
  try {
    const res = await getSessionReview(row.sessionId)
    review.value = res.data || {}
    // 综合评价异步生成中 → 自动轮询至完成/失败
    if (review.value.summarizeStatus === 'RUNNING') {
      startSummaryPoll(row.sessionId)
    }
  } catch (e) {
    ElMessage.error('复盘数据加载失败')
  } finally {
    reviewLoading.value = false
  }
}

/** 启动异步总结轮询：RUNNING → 每2s拉取，至 DONE/FAILED/NONE 或超时(150s)停止 */
function startSummaryPoll(sessionId) {
  stopSummaryPoll()
  retrySessionId.value = sessionId
  let attempts = 0
  summaryTimer = setInterval(async () => {
    if (!drawerVisible.value || ++attempts > 75) {
      stopSummaryPoll()
      return
    }
    try {
      const res = await getSessionReview(sessionId)
      const fresh = res.data || {}
      review.value = fresh
      const st = fresh.summarizeStatus
      if (st === 'DONE' || st === 'FAILED' || st === 'NONE') {
        stopSummaryPoll()
        if (st === 'DONE') ElMessage.success('综合评价生成完成')
      }
    } catch (e) {
      // 网络抖动忽略，等待下个周期
    }
  }, 2000)
}

/** 停止异步总结轮询 */
function stopSummaryPoll() {
  if (summaryTimer) {
    clearInterval(summaryTimer)
    summaryTimer = null
  }
  retrySessionId.value = ''
}

/** 总结失败后手动重试：触发后端异步生成并进入轮询 */
async function handleRetrySummary() {
  const sid = review.value.sessionId || retrySessionId.value
  if (!sid) return
  retrying.value = true
  try {
    await retrySummary(sid)
    review.value.summarizeStatus = 'RUNNING'
    ElMessage.success('已重新生成，完成后自动刷新')
    startSummaryPoll(sid)
  } catch (e) {
    ElMessage.error('重试失败，请稍后再试')
  } finally {
    retrying.value = false
  }
}

/** 继续进行中的面试 */
function continueChat(row) {
  router.push({ path: '/knows/chat', query: { sessionId: row.sessionId } })
}

/** 导出整场复盘 Word（固定结构，后台生成 .docx） */
async function handleExport() {
  exporting.value = true
  try {
    const filename = '面试复盘-' + (review.value.roleName || '面试') + '.docx'
    await exportSessionWord(review.value.sessionId, filename)
    ElMessage.success('Word 导出成功')
  } catch (e) {
    ElMessage.error('Word 导出失败，请稍后重试')
  } finally {
    exporting.value = false
  }
}

onMounted(getList)

/** 抽屉关闭时停止轮询，避免后台空转 */
watch(() => drawerVisible.value, (v) => { if (!v) stopSummaryPoll() })

/** 页面卸载清理定时器 */
onBeforeUnmount(stopSummaryPoll)
</script>

<style scoped lang="scss">
.review-page {
  padding: 20px 24px;
}

/* 会话列表卡片容器 */
.review-card {
  padding: 8px 20px 4px;
  background: #fff;
  border: 1px solid #e5e6eb;
  border-radius: 16px;
}

/* Tabs：品牌激活态 */
.review-tabs {
  :deep(.el-tabs__nav-wrap::after) {
    height: 1px;
    background-color: #e5e6eb;
  }
  :deep(.el-tabs__item) {
    height: 44px;
    color: #4e5969;
    &:hover {
      color: #165dff;
    }
    &.is-active {
      color: #165dff;
      font-weight: 500;
    }
  }
  :deep(.el-tabs__active-bar) {
    height: 2px;
    background-color: #165dff;
  }
}

.table-wrap {
  padding: 8px 0 8px;

  :deep(.el-table) {
    --el-table-border-color: #f0f1f5;
    --el-table-header-bg-color: #f7f8fa;
    --el-table-header-text-color: #4e5969;
    border-radius: 12px;
    overflow: hidden;
  }
}

/* 状态标签：浅底克制风格 */
.status-tag {
  display: inline-flex;
  align-items: center;
  padding: 2px 8px;
  font-size: 12px;
  line-height: 18px;
  border-radius: 4px;
  white-space: nowrap;
}
.status-0 {
  color: #165dff;
  background: #e8f3ff;
}
.status-1 {
  color: #4e5969;
  background: #f2f3f5;
}
.status-2 {
  color: #86909c;
  background: #f2f3f5;
}

/* 品牌主色按钮（导出Word） */
.btn-brand {
  border-radius: 8px;
  --el-button-bg-color: #165dff;
  --el-button-border-color: #165dff;
  --el-button-text-color: #fff;
  --el-button-hover-bg-color: #367bff;
  --el-button-hover-border-color: #367bff;
  --el-button-hover-text-color: #fff;
  --el-button-active-bg-color: #0e4fd4;
  --el-button-active-border-color: #0e4fd4;
}

/* 抽屉内 */
.drawer-toolbar {
  display: flex;
  justify-content: flex-end;
  margin-bottom: 12px;
}
.eval-box {
  margin-top: 14px;
  padding: 14px 16px;
  background: #f2f3f5;
  border-radius: 8px;
}
.eval-title {
  font-weight: 600;
  margin-bottom: 6px;
  color: #1d2129;
}
.eval-content {
  line-height: 1.7;
  color: #4e5969;
  white-space: pre-wrap;
}
/* 综合评价-生成中 */
.eval-pending {
  background: #e8f3ff;
}
.eval-loading {
  display: flex;
  align-items: center;
  gap: 8px;
  color: #4e5969;
  line-height: 1.7;
}
/* 综合评价-生成失败 */
.eval-failed {
  background: #fff7e8;
}
.eval-fail-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  color: #4e5969;
  line-height: 1.7;
}
.review-timeline {
  margin-top: 16px;
  padding: 4px 0;
}
.msg-item {
  margin-bottom: 12px;
}
.msg-head {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 4px;
}
.msg-name {
  font-weight: 600;
  font-size: 13px;
  color: #1d2129;
}
.msg-round {
  font-size: 12px;
  color: #86909c;
}
.msg-time {
  font-size: 12px;
  color: #86909c;
}
.msg-content {
  padding: 10px 12px;
  border-radius: 8px;
  line-height: 1.7;
  white-space: pre-wrap;
  word-break: break-word;
}
.msg-user .msg-content {
  background: #e8f3ff;
}
.msg-ai .msg-content {
  background: #f2f3f5;
}
.msg-score {
  margin-top: 4px;
  font-size: 12px;
  line-height: 1.8;
}
.msg-score .score {
  color: #165dff;
  margin-right: 12px;
}
.msg-score .suggestion {
  color: #86909c;
}
</style>
