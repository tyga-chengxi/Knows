<template>
  <div class="app-container knows-page knows-theme-v2 review-page">
    <KnowsPageHeader title="面试复盘" />

    <KnowsCard padding="sm" class="review-card">
      <div class="filter-bar" role="group" aria-label="会话状态筛选">
        <KnowsIcon name="filter" :size="16" class="filter-icon" aria-hidden="true" />
        <KnowsChip
          v-for="item in statusFilters"
          :key="item.value"
          as="button"
          :tone="status === item.value ? 'primary' : 'neutral'"
          class="filter-chip knows-touch-target-mobile"
          :aria-pressed="status === item.value"
          @click="selectStatus(item.value)"
        >{{ item.label }}</KnowsChip>
      </div>

      <div class="knows-ui-table-shell desktop-table">
        <el-table :data="list" v-loading="loading" :row-style="{ height: '56px' }" class="review-table">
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
          <el-table-column label="状态" width="100" align="center">
            <template #default="{ row }">
              <KnowsChip :tone="statusTone(row.status)" size="sm">{{ statusText(row.status) }}</KnowsChip>
            </template>
          </el-table-column>
          <el-table-column label="轮数" prop="totalRounds" width="70" align="center" />
          <el-table-column label="总分" width="90" align="center">
            <template #default="{ row }"><span class="num-cell">{{ row.scoreTotal ?? '-' }}</span></template>
          </el-table-column>
          <el-table-column label="开始时间" prop="startedAt" width="170" align="center" />
          <el-table-column label="操作" width="190" align="center" fixed="right">
            <template #default="{ row }">
              <KnowsButton type="text" size="sm" icon="eye" class="knows-touch-target-mobile" @click="openReview(row)">复盘</KnowsButton>
              <KnowsButton
                v-if="row.status === '0'"
                v-hasPermi="['knows:chat:history']"
                type="text"
                size="sm"
                icon="external-link"
                class="knows-touch-target-mobile"
                @click="continueChat(row)"
              >继续面试</KnowsButton>
            </template>
          </el-table-column>
          <template #empty>
            <KnowsEmpty icon="list" description="暂无会话记录" />
          </template>
        </el-table>
      </div>

      <div class="mobile-list">
        <KnowsCard v-for="row in list" :key="row.sessionId" padding="sm" class="mobile-card">
          <div class="mobile-head">
            <span class="mobile-title">{{ row.roleName || '-' }}</span>
            <KnowsChip :tone="statusTone(row.status)" size="sm">{{ statusText(row.status) }}</KnowsChip>
          </div>
          <div class="mobile-meta">
            <span>职业：{{ row.careerName || '-' }}</span>
            <span>难度：{{ row.difficultyLevel != null ? 'Lv.' + row.difficultyLevel : '-' }}</span>
            <span>类型：{{ typeText(row.interviewType) }}</span>
            <span>轮数：{{ row.totalRounds ?? '-' }}</span>
            <span class="num-cell">总分：{{ row.scoreTotal ?? '-' }}</span>
            <span>开始时间：{{ row.startedAt || '-' }}</span>
          </div>
          <div class="mobile-actions">
            <KnowsButton type="text" size="sm" icon="eye" class="knows-touch-target-mobile" @click="openReview(row)">复盘</KnowsButton>
            <KnowsButton
              v-if="row.status === '0'"
              v-hasPermi="['knows:chat:history']"
              type="text"
              size="sm"
              icon="external-link"
              class="knows-touch-target-mobile"
              @click="continueChat(row)"
            >继续面试</KnowsButton>
          </div>
        </KnowsCard>
        <KnowsEmpty v-if="!loading && !list.length" icon="list" description="暂无会话记录" />
      </div>

      <pagination
        v-show="total > 0"
        :total="total"
        v-model:page="queryParams.pageNum"
        v-model:limit="queryParams.pageSize"
        @pagination="getList"
      />
    </KnowsCard>

    <!-- 复盘详情抽屉：会话概览 + 综合评价 + 全量打分问答 -->
    <ReviewDrawer
      v-model:visible="drawerVisible"
      :review="review"
      :loading="reviewLoading"
      :exporting="exporting"
      :retrying="retrying"
      :status-text="statusText"
      :type-text="typeText"
      @export="handleExport"
      @retry="handleRetrySummary"
    />
  </div>
</template>

<script setup>
import { ref, watch, onMounted, onBeforeUnmount } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import KnowsPageHeader from '@/components/KnowsUI/KnowsPageHeader.vue'
import KnowsCard from '@/components/KnowsUI/KnowsCard.vue'
import KnowsChip from '@/components/KnowsUI/KnowsChip.vue'
import KnowsButton from '@/components/KnowsUI/KnowsButton.vue'
import KnowsEmpty from '@/components/KnowsUI/KnowsEmpty.vue'
import KnowsIcon from '@/components/KnowsIcon/index.vue'
import ReviewDrawer from './components/ReviewDrawer.vue'
import { knowsMessage } from '@/knows-core/feedback'
import { listSessions, getSessionReview, exportSessionWord, retrySummary } from '@/api/knows/session'

const router = useRouter()
const route = useRoute()

const loading = ref(false)
const list = ref([])
const total = ref(0)
const status = ref('')
const queryParams = ref({ pageNum: 1, pageSize: 10 })
const statusFilters = [
  { label: '全部', value: '' },
  { label: '进行中', value: '0' },
  { label: '已结束', value: '1' },
  { label: '已归档', value: '2' }
]

const drawerVisible = ref(false)
const reviewLoading = ref(false)
const review = ref({})
const exporting = ref(false)
const retrying = ref(false)
const retrySessionId = ref('')   // 正在轮询/重试的会话ID
let summaryTimer = null           // 异步总结轮询定时器（2s/次，最长 150s 兜底）

const typeText = (t) => ({ '0': '标准面试', '1': '专项刷题', '2': '自由对话' }[t] ?? '-')
const statusText = (s) => ({ '0': '进行中', '1': '已结束', '2': '已归档' }[s] ?? '-')
const statusTone = (s) => ({ '0': 'primary', '1': 'success', '2': 'neutral' }[s] ?? 'neutral')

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

/** 切换状态胶囊筛选 */
function selectStatus(value) {
  status.value = value
  handleQuery()
}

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
    knowsMessage.error('复盘数据加载失败')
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
        if (st === 'DONE') knowsMessage.success('综合评价生成完成')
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
    knowsMessage.success('已重新生成，完成后自动刷新')
    startSummaryPoll(sid)
  } catch (e) {
    knowsMessage.error('重试失败，请稍后再试')
  } finally {
    retrying.value = false
  }
}

/** 继续进行中的面试：C 端路由留在 C 壳，后台菜单入口保持兼容 */
function continueChat(row) {
  const chatPath = route.path.startsWith('/app') ? '/app/chat' : '/knows/chat'
  router.push({ path: chatPath, query: { sessionId: row.sessionId } })
}

/** 导出整场复盘 Word（固定结构，后台生成 .docx） */
async function handleExport() {
  exporting.value = true
  try {
    const filename = '面试复盘-' + (review.value.roleName || '面试') + '.docx'
    await exportSessionWord(review.value.sessionId, filename)
    knowsMessage.success('Word 导出成功')
  } catch (e) {
    knowsMessage.error('Word 导出失败，请稍后重试')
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
  display: flex;
  flex-direction: column;
  gap: var(--knows-space-4);
  padding: var(--knows-space-5) var(--knows-space-6);
}
.review-card {
  --knows-ui-card-pad: var(--knows-space-3);
}
.filter-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--knows-space-2);
  margin-bottom: var(--knows-space-3);
}
.filter-icon {
  color: var(--knows-text-tertiary);
}
.num-cell {
  font-variant-numeric: tabular-nums;
}
.desktop-table {
  :deep(.el-table) {
    --el-table-border-color: var(--knows-border-lighter);
    --el-table-header-bg-color: var(--knows-surface-subtle);
    --el-table-header-text-color: var(--knows-text-secondary);
    --el-table-row-hover-bg-color: var(--knows-surface-muted);
    font-size: var(--knows-font-sm);
  }
  :deep(.el-table th.el-table__cell) {
    height: 44px;
    padding: 0;
    border-bottom: 1px solid var(--knows-border-subtle);
    font-weight: var(--knows-font-weight-medium);
  }
  :deep(.el-table td.el-table__cell) {
    height: 56px;
    padding: 0;
    border-bottom: 1px solid var(--knows-border-lighter);
  }
  :deep(.el-table--striped .el-table__body tr.el-table__row--striped td.el-table__cell) {
    background: var(--knows-surface);
  }
}
.mobile-list {
  display: none;
  flex-direction: column;
  gap: var(--knows-space-3);
}
.mobile-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--knows-space-2);
}
.mobile-title {
  font-size: var(--knows-font-md);
  font-weight: var(--knows-font-weight-semibold);
  color: var(--knows-text-primary);
}
.mobile-meta {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: var(--knows-space-1) var(--knows-space-3);
  font-size: var(--knows-font-sm);
  color: var(--knows-text-secondary);
}
.mobile-actions {
  display: flex;
  flex-wrap: wrap;
  gap: var(--knows-space-2);
  padding-top: var(--knows-space-2);
  border-top: 1px solid var(--knows-border-lighter);
}
@media (max-width: 767px) {
  .review-page { padding: var(--knows-space-4); }
  .desktop-table { display: none; }
  .mobile-list { display: flex; }
  .filter-chip { min-height: var(--knows-touch-min); }
}
</style>
