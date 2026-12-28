<template>
  <div class="app-container knows-page knows-theme-v2 report-page">
    <KnowsPageHeader title="周报" />

    <KnowsCard padding="sm" class="report-card">
      <el-tabs v-model="activeTab" class="knows-ui-underline-tabs report-tabs">
        <el-tab-pane label="我的周报" name="report">
          <div class="tab-toolbar">
            <span class="toolbar-tip">
              每周日 20:00 自动汇总本周面试与投递情况并邮件推送；开关在「个人中心 → 消息通知」。
            </span>
            <KnowsButton plain icon="refresh" class="knows-touch-target-mobile" @click="loadReports">刷新</KnowsButton>
          </div>
          <div class="knows-ui-table-shell desktop-table">
            <el-table :data="reports" v-loading="loading" max-height="560" :row-style="{ height: '56px' }" class="report-table">
              <el-table-column label="周次" prop="weekKey" width="120" />
              <el-table-column label="统计区间" width="200">
                <template #default="{ row }"><span class="tabular">{{ row.weekStart || '-' }} ~ {{ row.weekEnd || '-' }}</span></template>
              </el-table-column>
              <el-table-column label="本周概况" min-width="260" :show-overflow-tooltip="true">
                <template #default="{ row }">{{ summaryOf(row) }}</template>
              </el-table-column>
              <el-table-column label="生成状态" width="100" align="center">
                <template #default="{ row }">
                  <KnowsChip :tone="statusTag(row.status)" size="sm">{{ statusText(row.status) }}</KnowsChip>
                </template>
              </el-table-column>
              <el-table-column label="邮件" width="100" align="center">
                <template #default="{ row }">
                  <KnowsChip :tone="emailTag(row.emailStatus)" size="sm">{{ emailText(row.emailStatus) }}</KnowsChip>
                </template>
              </el-table-column>
              <el-table-column label="生成时间" prop="createTime" width="160" align="center" />
              <el-table-column label="操作" width="170" align="center" fixed="right">
                <template #default="{ row }">
                  <KnowsButton type="text" size="sm" icon="eye" class="knows-touch-target-mobile" @click="openDetail(row)" v-hasPermi="['knows:report:query']">
                    查看
                  </KnowsButton>
                  <KnowsButton
                    type="text"
                    size="sm"
                    icon="refresh"
                    class="knows-touch-target-mobile"
                    @click="handleRegenerate(row)"
                    v-hasPermi="['knows:report:regenerate']"
                  >重生成</KnowsButton>
                </template>
              </el-table-column>
              <template #empty>
                <KnowsEmpty icon="calendar" description="暂无周报。开启周报后，每周日自动生成本周复盘" />
              </template>
            </el-table>
          </div>

          <div class="mobile-list">
            <KnowsCard v-for="row in reports" :key="row.reportId" padding="sm" class="mobile-card">
              <div class="mobile-head">
                <span class="mobile-title">{{ row.weekKey }}</span>
                <KnowsChip :tone="statusTag(row.status)" size="sm">{{ statusText(row.status) }}</KnowsChip>
              </div>
              <div class="mobile-meta">
                <span class="tabular">{{ row.weekStart || '-' }} ~ {{ row.weekEnd || '-' }}</span>
                <span>{{ summaryOf(row) }}</span>
                <span>邮件：<KnowsChip :tone="emailTag(row.emailStatus)" size="sm">{{ emailText(row.emailStatus) }}</KnowsChip></span>
                <span class="tabular">生成时间：{{ row.createTime || '-' }}</span>
              </div>
              <div class="mobile-actions">
                <KnowsButton type="text" size="sm" icon="eye" class="knows-touch-target-mobile" @click="openDetail(row)" v-hasPermi="['knows:report:query']">查看</KnowsButton>
                <KnowsButton type="text" size="sm" icon="refresh" class="knows-touch-target-mobile" @click="handleRegenerate(row)" v-hasPermi="['knows:report:regenerate']">重生成</KnowsButton>
              </div>
            </KnowsCard>
            <KnowsEmpty v-if="!loading && !reports.length" icon="calendar" description="暂无周报。开启周报后，每周日自动生成本周复盘" />
          </div>
        </el-tab-pane>

        <el-tab-pane v-if="canViewNotifyLogs" label="提醒记录" name="log">
          <div class="tab-toolbar">
            <span class="toolbar-tip">
              周报与投递提醒的每次发送都会留痕：状态为「通道未配置」表示服务端没配 MAIL_USERNAME，内容仍可在站内查看。
            </span>
            <KnowsButton plain icon="refresh" class="knows-touch-target-mobile" @click="loadLogs">刷新</KnowsButton>
          </div>
          <div class="knows-ui-table-shell desktop-table">
            <el-table :data="logs" v-loading="logLoading" max-height="560" :row-style="{ height: '56px' }" class="report-table">
              <el-table-column label="时间" prop="createTime" width="170" align="center" />
              <el-table-column label="类型" width="90" align="center">
                <template #default="{ row }">
                  <KnowsChip :tone="row.notifyType === '1' ? 'success' : 'warning'" size="sm">
                    {{ row.notifyType === '1' ? '周报' : '投递提醒' }}
                  </KnowsChip>
                </template>
              </el-table-column>
              <el-table-column label="主题" prop="title" min-width="220" :show-overflow-tooltip="true" />
              <el-table-column label="摘要" prop="summary" min-width="200" :show-overflow-tooltip="true">
                <template #default="{ row }">{{ row.summary || '-' }}</template>
              </el-table-column>
              <el-table-column label="涉及条数" prop="targetCount" width="90" align="center" />
              <el-table-column label="状态" width="110" align="center">
                <template #default="{ row }">
                  <KnowsChip :tone="logTag(row.status)" size="sm">{{ logText(row.status) }}</KnowsChip>
                </template>
              </el-table-column>
              <el-table-column label="收件邮箱" prop="email" width="200" :show-overflow-tooltip="true" />
              <el-table-column label="失败原因" prop="errorMsg" min-width="180" :show-overflow-tooltip="true">
                <template #default="{ row }">{{ row.errorMsg || '-' }}</template>
              </el-table-column>
              <template #empty>
                <KnowsEmpty icon="history" description="暂无发送记录" />
              </template>
            </el-table>
          </div>

          <div class="mobile-list">
            <KnowsCard v-for="(row, idx) in logs" :key="row.logId || row.createTime || idx" padding="sm" class="mobile-card">
              <div class="mobile-head">
                <span class="mobile-title">{{ row.title }}</span>
                <KnowsChip :tone="logTag(row.status)" size="sm">{{ logText(row.status) }}</KnowsChip>
              </div>
              <div class="mobile-meta">
                <span class="tabular">{{ row.createTime || '-' }}</span>
                <span>类型：{{ row.notifyType === '1' ? '周报' : '投递提醒' }}</span>
                <span>摘要：{{ row.summary || '-' }}</span>
                <span class="tabular">涉及条数：{{ row.targetCount ?? '-' }}</span>
                <span>收件邮箱：{{ row.email || '-' }}</span>
                <span>失败原因：{{ row.errorMsg || '-' }}</span>
              </div>
            </KnowsCard>
            <KnowsEmpty v-if="!logLoading && !logs.length" icon="history" description="暂无发送记录" />
          </div>
        </el-tab-pane>
      </el-tabs>
    </KnowsCard>

    <!-- 周报详情 -->
    <ReportDrawer
      v-model:visible="drawerVisible"
      :current="current"
      :loading="detailLoading"
      :stat-items="statItems"
      :rendered-report="renderedReport"
      :status-text="statusText"
      :email-text="emailText"
      @regenerate="handleRegenerate"
    />
  </div>
</template>

<script setup name="KnowsReport">
import KnowsPageHeader from '@/components/KnowsUI/KnowsPageHeader.vue'
import KnowsCard from '@/components/KnowsUI/KnowsCard.vue'
import KnowsChip from '@/components/KnowsUI/KnowsChip.vue'
import KnowsButton from '@/components/KnowsUI/KnowsButton.vue'
import KnowsEmpty from '@/components/KnowsUI/KnowsEmpty.vue'
import ReportDrawer from './components/ReportDrawer.vue'
import { knowsConfirm, knowsMessage } from '@/knows-core/feedback'
import { renderSafeMarkdown } from '@/utils/sanitize'
import { listWeeklyReports, getWeeklyReport, regenerateWeeklyReport } from '@/api/knows/report'
import { listNotifyLogs } from '@/api/knows/notify'
import auth from '@/plugins/auth'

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
const statusTag = (s) => ({ '0': 'info', '1': 'success', '2': 'danger', '3': 'neutral' }[s] ?? 'neutral')
const emailText = (s) => ({ '0': '未发送', '1': '已发送', '2': '发送失败', '3': '通道未配置' }[s] ?? '-')
const emailTag = (s) => ({ '0': 'info', '1': 'success', '2': 'danger', '3': 'warning' }[s] ?? 'info')
const logText = (s) => ({ '0': '发送中', '1': '已发送', '2': '发送失败', '3': '通道未配置', '4': '跳过' }[s] ?? '-')
const logTag = (s) => ({ '0': 'info', '1': 'success', '2': 'danger', '3': 'warning', '4': 'neutral' }[s] ?? 'neutral')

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
    await knowsConfirm('重新生成会用最新数据覆盖本周报告并重发邮件，确认继续？', '提示')
  } catch (e) {
    return
  }
  try {
    const res = await regenerateWeeklyReport(row.reportId)
    knowsMessage.success(res.msg || '已重新生成')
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
  display: flex;
  flex-direction: column;
  gap: var(--knows-space-4);
  padding: var(--knows-space-5) var(--knows-space-6);
}
.report-card {
  --knows-ui-card-pad: var(--knows-space-3);
}
.tabular {
  font-variant-numeric: tabular-nums;
}
.report-tabs {
  :deep(.el-tabs__header) {
    margin-bottom: 0;
  }
}
.tab-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--knows-space-3);
  margin: var(--knows-space-2) 0 var(--knows-space-3);
  padding: var(--knows-space-3) var(--knows-space-4);
  background: var(--knows-surface-muted);
  border-radius: var(--knows-radius-md);
}
.toolbar-tip {
  font-size: var(--knows-font-xs);
  color: var(--knows-text-secondary);
  line-height: 1.6;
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
  word-break: break-word;
}
.mobile-meta {
  display: flex;
  flex-direction: column;
  gap: var(--knows-space-1);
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
  .report-page { padding: var(--knows-space-4); }
  .tab-toolbar { flex-direction: column; align-items: stretch; }
  .desktop-table { display: none; }
  .mobile-list { display: flex; }
}
</style>
