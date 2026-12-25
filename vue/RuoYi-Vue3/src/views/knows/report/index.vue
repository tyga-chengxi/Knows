<template>
  <div class="app-container report-page">
    <div class="report-card">
      <el-tabs v-model="activeTab" class="report-tabs">
        <el-tab-pane label="我的周报" name="report">
          <div class="tab-toolbar">
            <span class="toolbar-tip">
              每周日 20:00 自动汇总本周面试与投递情况并邮件推送；开关在「个人中心 → 消息通知」。
            </span>
            <el-button plain icon="Refresh" @click="loadReports">刷新</el-button>
          </div>
          <el-table :data="reports" v-loading="loading" max-height="560">
            <el-table-column label="周次" prop="weekKey" width="120" />
            <el-table-column label="统计区间" width="200">
              <template #default="{ row }">{{ row.weekStart || '-' }} ~ {{ row.weekEnd || '-' }}</template>
            </el-table-column>
            <el-table-column label="本周概况" min-width="260" :show-overflow-tooltip="true">
              <template #default="{ row }">{{ summaryOf(row) }}</template>
            </el-table-column>
            <el-table-column label="生成状态" width="100" align="center">
              <template #default="{ row }">
                <el-tag size="small" :type="statusTag(row.status)">{{ statusText(row.status) }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="邮件" width="100" align="center">
              <template #default="{ row }">
                <el-tag size="small" :type="emailTag(row.emailStatus)">{{ emailText(row.emailStatus) }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="生成时间" prop="createTime" width="160" align="center" />
            <el-table-column label="操作" width="170" align="center" fixed="right">
              <template #default="{ row }">
                <el-button link type="primary" icon="View" @click="openDetail(row)" v-hasPermi="['knows:report:query']">
                  查看
                </el-button>
                <el-button
                  link type="primary"
                  icon="Refresh"
                  @click="handleRegenerate(row)"
                  v-hasPermi="['knows:report:regenerate']"
                >重生成</el-button>
              </template>
            </el-table-column>
            <template #empty>
              <el-empty description="暂无周报。开启周报后，每周日自动生成本周复盘" />
            </template>
          </el-table>
        </el-tab-pane>

        <el-tab-pane v-if="canViewNotifyLogs" label="提醒记录" name="log">
          <div class="tab-toolbar">
            <span class="toolbar-tip">
              周报与投递提醒的每次发送都会留痕：状态为「通道未配置」表示服务端没配 MAIL_USERNAME，内容仍可在站内查看。
            </span>
            <el-button plain icon="Refresh" @click="loadLogs">刷新</el-button>
          </div>
          <el-table :data="logs" v-loading="logLoading" max-height="560">
            <el-table-column label="时间" prop="createTime" width="170" align="center" />
            <el-table-column label="类型" width="90" align="center">
              <template #default="{ row }">
                <el-tag size="small" :type="row.notifyType === '1' ? 'success' : 'warning'">
                  {{ row.notifyType === '1' ? '周报' : '投递提醒' }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="主题" prop="title" min-width="220" :show-overflow-tooltip="true" />
            <el-table-column label="摘要" prop="summary" min-width="200" :show-overflow-tooltip="true">
              <template #default="{ row }">{{ row.summary || '-' }}</template>
            </el-table-column>
            <el-table-column label="涉及条数" prop="targetCount" width="90" align="center" />
            <el-table-column label="状态" width="110" align="center">
              <template #default="{ row }">
                <el-tag size="small" :type="logTag(row.status)">{{ logText(row.status) }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="收件邮箱" prop="email" width="200" :show-overflow-tooltip="true" />
            <el-table-column label="失败原因" prop="errorMsg" min-width="180" :show-overflow-tooltip="true">
              <template #default="{ row }">{{ row.errorMsg || '-' }}</template>
            </el-table-column>
            <template #empty>
              <el-empty description="暂无发送记录" :image-size="60" />
            </template>
          </el-table>
        </el-tab-pane>
      </el-tabs>
    </div>

    <!-- 周报详情 -->
    <el-drawer v-model="drawerVisible" :title="'周报 · ' + (current.weekKey || '')" size="56%" destroy-on-close>
      <div v-loading="detailLoading">
        <div class="drawer-toolbar">
          <el-button plain icon="Refresh" @click="handleRegenerate(current)" v-hasPermi="['knows:report:regenerate']">
            重新生成并重发
          </el-button>
        </div>
        <el-descriptions :column="2" border size="small">
          <el-descriptions-item label="周次">{{ current.weekKey || '-' }}</el-descriptions-item>
          <el-descriptions-item label="区间">{{ current.weekStart }} ~ {{ current.weekEnd }}</el-descriptions-item>
          <el-descriptions-item label="生成状态">{{ statusText(current.status) }}</el-descriptions-item>
          <el-descriptions-item label="邮件状态">{{ emailText(current.emailStatus) }}</el-descriptions-item>
          <el-descriptions-item label="消耗 token">{{ current.tokenUsage ?? '-' }}</el-descriptions-item>
          <el-descriptions-item label="生成模型">{{ current.modelName || '-' }}</el-descriptions-item>
        </el-descriptions>

        <div v-if="current.status === '0'" class="report-box report-pending">
          <div class="report-title">本周复盘</div>
          <div class="report-loading">
            <el-icon class="is-loading"><Loading /></el-icon>
            <span>正在生成…</span>
          </div>
        </div>
        <div v-else-if="current.status === '2'" class="report-box report-failed">
          <div class="report-title">本周复盘</div>
          <div class="report-fail-row">
            <span>生成失败：{{ current.errorMsg || 'AI 服务异常' }}</span>
            <el-button v-hasPermi="['knows:report:regenerate']" link type="primary" @click="handleRegenerate(current)">重新生成</el-button>
          </div>
        </div>
        <div v-else-if="current.status === '3'" class="report-box">
          <div class="report-title">本周复盘</div>
          <div class="report-fail-row">本周没有面试与投递记录，未生成报告（不发空邮件）。</div>
        </div>
        <div v-else-if="current.report" class="report-box">
          <div class="report-title">本周复盘</div>
          <div class="markdown-body" v-html="renderedReport"></div>
        </div>

        <div v-if="statItems.length" class="stat-block">
          <div class="stat-title">本周数据快照</div>
          <div v-for="(item, idx) in statItems" :key="idx" class="stat-row">
            <span class="stat-key">{{ item.key }}</span>
            <span class="stat-value">{{ item.value }}</span>
          </div>
        </div>
      </div>
    </el-drawer>
  </div>
</template>

<script setup name="KnowsReport">
import { renderSafeMarkdown } from '@/utils/sanitize'
import { Loading } from '@element-plus/icons-vue'
import { listWeeklyReports, getWeeklyReport, regenerateWeeklyReport } from '@/api/knows/report'
import { listNotifyLogs } from '@/api/knows/notify'
import auth from '@/plugins/auth'

const { proxy } = getCurrentInstance()
const canViewNotifyLogs = computed(() => auth.hasPermi('knows:notify:query'))

const activeTab = ref('report')
const loading = ref(false)
const logLoading = ref(false)
const reports = ref([])
const logs = ref([])

const drawerVisible = ref(false)
const detailLoading = ref(false)
const current = ref({})

const renderedReport = computed(() => current.value.report
  ? renderSafeMarkdown(current.value.report)
  : '')

/** 统计快照展开为 key-value 列表（statJson 由后端落库） */
const statItems = computed(() => {
  const json = current.value.statJson
  if (!json) return []
  try {
    const data = JSON.parse(json)
    const items = []
    if (data.interviewCount != null) items.push({ key: '本周面试场次', value: data.interviewCount })
    if (data.avgScore != null) items.push({ key: '面试平均分', value: data.avgScore })
    if (data.maxScore != null) items.push({ key: '面试最高分', value: data.maxScore })
    if (data.careerSummary) items.push({ key: '方向分布', value: data.careerSummary })
    if (data.weekApplyCount != null) items.push({ key: '本周新增投递', value: data.weekApplyCount })
    if (data.pipelineTotal != null) items.push({ key: '在途投递', value: data.pipelineTotal })
    if (data.statusSummaryText) items.push({ key: '投递状态分布', value: data.statusSummaryText })
    if (data.advancedCount != null) items.push({ key: '本周状态推进', value: data.advancedCount + ' 次' })
    if (data.stalledCount != null) items.push({ key: '停滞待跟进', value: data.stalledCount + ' 条' })
    return items
  } catch (e) {
    return []
  }
})

function summaryOf(row) {
  try {
    const data = JSON.parse(row.statJson || '{}')
    return data.summaryText || '-'
  } catch (e) {
    return '-'
  }
}

const statusText = (s) => ({ '0': '生成中', '1': '已生成', '2': '生成失败', '3': '无数据' }[s] ?? '-')
const statusTag = (s) => ({ '0': 'info', '1': 'success', '2': 'danger', '3': 'info' }[s] ?? 'info')
const emailText = (s) => ({ '0': '未发送', '1': '已发送', '2': '发送失败', '3': '通道未配置' }[s] ?? '-')
const emailTag = (s) => ({ '0': 'info', '1': 'success', '2': 'danger', '3': 'warning' }[s] ?? 'info')
const logText = (s) => ({ '0': '发送中', '1': '已发送', '2': '发送失败', '3': '通道未配置', '4': '跳过' }[s] ?? '-')
const logTag = (s) => ({ '0': 'info', '1': 'success', '2': 'danger', '3': 'warning', '4': 'info' }[s] ?? 'info')

async function loadReports() {
  loading.value = true
  try {
    const res = await listWeeklyReports(20)
    reports.value = res.data || []
  } catch (e) {
    reports.value = []
  } finally {
    loading.value = false
  }
}

async function loadLogs() {
  if (!canViewNotifyLogs.value) return
  logLoading.value = true
  try {
    const res = await listNotifyLogs(50)
    logs.value = res.data || []
  } catch (e) {
    logs.value = []
  } finally {
    logLoading.value = false
  }
}

async function openDetail(row) {
  drawerVisible.value = true
  detailLoading.value = true
  current.value = { ...row }
  try {
    const res = await getWeeklyReport(row.reportId)
    current.value = res.data || current.value
  } catch (e) {
    // 拦截器已提示
  } finally {
    detailLoading.value = false
  }
}

async function handleRegenerate(row) {
  if (!row || !row.reportId) return
  try {
    await proxy.$modal.confirm('重新生成会用最新数据覆盖本周报告并重发邮件，确认继续？')
  } catch (e) {
    return
  }
  try {
    const res = await regenerateWeeklyReport(row.reportId)
    proxy.$modal.msgSuccess(res.msg || '已重新生成')
    loadReports()
    loadLogs()
    if (drawerVisible.value) {
      openDetail(row)
    }
  } catch (e) {
    // 拦截器已提示
  }
}

onMounted(() => {
  loadReports()
  if (canViewNotifyLogs.value) {
    loadLogs()
  }
})
</script>

<style scoped lang="scss">
.report-page {
  padding: 20px 24px;
}
.report-card {
  padding: 8px 20px 4px;
  background: #fff;
  border: 1px solid #e5e6eb;
  border-radius: 16px;

  :deep(.el-table) {
    --el-table-border-color: #f0f1f5;
    --el-table-header-bg-color: #f7f8fa;
    --el-table-header-text-color: #4e5969;
    border-radius: 12px;
    overflow: hidden;
  }
}
.report-tabs {
  :deep(.el-tabs__item.is-active) {
    color: #165dff;
    font-weight: 500;
  }
  :deep(.el-tabs__active-bar) {
    background-color: #165dff;
  }
}
.tab-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin: 6px 0 12px;
}
.toolbar-tip {
  font-size: 12px;
  color: #86909c;
  line-height: 1.6;
}
.drawer-toolbar {
  display: flex;
  justify-content: flex-end;
  margin-bottom: 12px;
}
.report-box {
  margin-top: 16px;
  padding: 14px 16px;
  background: #f7f8fa;
  border-radius: 8px;
}
.report-title {
  font-weight: 600;
  margin-bottom: 8px;
  color: #1d2129;
}
.report-pending {
  background: #e8f3ff;
}
.report-loading {
  display: flex;
  align-items: center;
  gap: 8px;
  color: #4e5969;
}
.report-failed {
  background: #fff7e8;
}
.report-fail-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  color: #4e5969;
}
.markdown-body {
  line-height: 1.75;
  color: #1d2129;
  word-break: break-word;

  :deep(h2),
  :deep(h3) {
    margin: 14px 0 8px;
    font-size: 15px;
    color: #165dff;
  }
  :deep(p) {
    margin: 6px 0;
  }
  :deep(ul),
  :deep(ol) {
    padding-left: 20px;
    margin: 6px 0;
  }
  :deep(li) {
    margin: 4px 0;
  }
}
.stat-block {
  margin-top: 16px;
  padding: 12px 16px;
  background: #f2f3f5;
  border-radius: 8px;
}
.stat-title {
  font-weight: 600;
  margin-bottom: 8px;
  color: #1d2129;
}
.stat-row {
  display: flex;
  font-size: 13px;
  line-height: 1.9;
}
.stat-key {
  width: 130px;
  color: #86909c;
}
.stat-value {
  color: #1d2129;
}
</style>
