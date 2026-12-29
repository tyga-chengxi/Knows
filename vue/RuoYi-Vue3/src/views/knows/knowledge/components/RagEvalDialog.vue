<template>
  <el-dialog
    title="检索评测"
    v-model="visible"
    width="1000px"
    append-to-body
    destroy-on-close
    class="knows-admin-layer"
    modal-class="knows-admin-layer-overlay"
    @open="handleOpen"
  >
    <el-alert type="info" :closable="false" class="eval-tip">
      <template #title>
        只检索不生成，一次全量评测为秒级、零生成成本。改检索链路后跑一次与历史报表对比，确认正收益再上线。
        候选窗口填 0 或负数表示<b>不限窗口</b>（复现改造前行为，做基线对照）。
      </template>
    </el-alert>

    <!-- 运行配置 -->
    <div class="eval-config">
      <div class="config-item">
        <span class="config-label">评测条数 TopN</span>
        <el-input-number v-model="form.topN" :min="1" :max="20" size="small" controls-position="right" style="width: 110px" />
      </div>
      <div class="config-item">
        <span class="config-label">候选窗口</span>
        <el-input-number v-model="form.candidateLimit" :min="-1" :max="100000" size="small" controls-position="right" style="width: 130px" />
      </div>
      <div class="config-item">
        <span class="config-label">启用重排</span>
        <el-switch v-model="form.useRerank" />
      </div>
      <div class="config-item">
        <span class="config-label">保存报表</span>
        <el-switch v-model="form.saveReport" />
      </div>
      <div class="config-actions">
        <el-button size="small" plain :loading="running" @click="runBaseline">跑基线（不限窗口+关重排）</el-button>
        <el-button size="small" type="primary" :loading="running" @click="runEval">运行评测</el-button>
      </div>
    </div>

    <!-- 指标 -->
    <RagMetricCards :result="result" :fmt-rate="fmtRate" />

    <!-- 逐用例明细 -->
    <el-tabs v-if="result" v-model="activeTab" class="eval-tabs">
      <el-tab-pane label="逐用例明细" name="detail">
        <div class="table-scroll">
          <el-table :data="result.details" size="small" :row-class-name="rowClass" max-height="360">
            <el-table-column label="主题" prop="topic" width="80" />
            <el-table-column label="查询" prop="query" min-width="260" :show-overflow-tooltip="true" />
            <el-table-column label="命中" width="70" align="center">
              <template #default="{ row }">
                <KnowsChip v-if="row.matchMode === 'invalid'" size="sm" tone="neutral">无标注</KnowsChip>
                <KnowsChip v-else size="sm" :tone="row.hit ? 'success' : 'danger'">{{ row.hit ? '命中' : '未命中' }}</KnowsChip>
              </template>
            </el-table-column>
            <el-table-column label="位次" prop="rank" width="60" align="center">
              <template #default="{ row }">{{ row.rank > 0 ? row.rank : '-' }}</template>
            </el-table-column>
            <el-table-column label="Top1 检索结果" prop="top1Title" min-width="200" :show-overflow-tooltip="true">
              <template #default="{ row }">{{ row.top1Title || '（空召回）' }}</template>
            </el-table-column>
            <el-table-column label="耗时" prop="elapsedMs" width="80" align="center">
              <template #default="{ row }">{{ row.elapsedMs }}ms</template>
            </el-table-column>
          </el-table>
        </div>
        <div class="detail-hint">
          未命中行标红。若某主题整片未命中，多半是知识库没覆盖该主题（属覆盖缺口，可补知识或停用该用例），
          而不是检索算法问题 —— 这正是逐用例明细的价值。
        </div>
      </el-tab-pane>

      <el-tab-pane v-if="canViewReports" label="历史报表" name="history">
        <div class="table-scroll">
          <el-table :data="reports" size="small" max-height="360">
            <el-table-column label="运行时间" prop="runAt" width="160" />
            <el-table-column label="候选窗口" prop="candidateLimit" width="90" align="center">
              <template #default="{ row }">
                <span :class="{ 'baseline-mark': row.candidateLimit <= 0 }">{{ row.candidateLimit <= 0 ? '不限(基线)' : row.candidateLimit }}</span>
              </template>
            </el-table-column>
            <el-table-column label="重排" width="70" align="center">
              <template #default="{ row }">
                <KnowsChip size="sm" :tone="row.useRerank === 1 ? 'success' : 'neutral'">{{ row.useRerank === 1 ? '开' : '关' }}</KnowsChip>
              </template>
            </el-table-column>
            <el-table-column label="用例" prop="caseTotal" width="70" align="center" />
            <el-table-column label="召回率" width="90" align="center">
              <template #default="{ row }">{{ fmtRate(row.recallAtN) }}</template>
            </el-table-column>
            <el-table-column label="Top1" width="90" align="center">
              <template #default="{ row }">{{ fmtRate(row.hitAt1) }}</template>
            </el-table-column>
            <el-table-column label="MRR" prop="mrr" width="80" align="center" />
            <el-table-column label="平均/P95" width="130" align="center">
              <template #default="{ row }">{{ row.avgMs }} / {{ row.p95Ms }} ms</template>
            </el-table-column>
            <el-table-column label="执行人" prop="operator" width="100" />
          </el-table>
        </div>
      </el-tab-pane>
    </el-tabs>

    <template #footer>
      <div class="dialog-footer">
        <el-button @click="visible = false">关 闭</el-button>
      </div>
    </template>
  </el-dialog>
</template>

<script setup>
import { runRagEval, getRagEvalConfig, listRagEvalReports } from '@/api/knows/rag'
import auth from '@/plugins/auth'
import RagMetricCards from './RagMetricCards.vue'
import KnowsChip from '@/components/KnowsUI/KnowsChip.vue'
import { knowsMessage, KNOWS_ADMIN_LAYER } from '@/knows-core/feedback'

const { proxy } = getCurrentInstance()
const canViewReports = computed(() => auth.hasPermi('knows:rag:report'))
const visible = defineModel({ type: Boolean, default: false })
const running = ref(false)
const activeTab = ref('detail')
const result = ref(null)
const reports = ref([])
const form = reactive({ topN: 3, candidateLimit: 200, useRerank: true, saveReport: true })

async function handleOpen() {
  try {
    const res = await getRagEvalConfig()
    if (res.data && res.data.candidateLimit != null) {
      form.candidateLimit = res.data.candidateLimit
    }
  } catch (e) { /* 配置读取失败沿用默认 */ }
  loadReports()
}

async function loadReports() {
  if (!canViewReports.value) return
  try {
    const res = await listRagEvalReports(20)
    reports.value = res.data || []
  } catch (e) { reports.value = [] }
}

async function runEval() {
  running.value = true
  try {
    const res = await runRagEval({ ...form })
    result.value = res.data
    activeTab.value = 'detail'
    knowsMessage({
      message: `评测完成：recall@${form.topN} = ${fmtRate(res.data.recallAtN)}，P95 = ${res.data.p95Ms}ms`,
      type: 'success'
    }, KNOWS_ADMIN_LAYER)
    loadReports()
  } catch (e) {
    // 错误提示由请求拦截器统一处理
  } finally {
    running.value = false
  }
}

/** 基线对照：不限窗口 + 关闭重排 = 复现改造前的检索行为 */
async function runBaseline() {
  const keepRerank = form.useRerank
  const keepLimit = form.candidateLimit
  form.useRerank = false
  form.candidateLimit = 0
  try {
    await runEval()
  } finally {
    form.useRerank = keepRerank
    form.candidateLimit = keepLimit
  }
}

function fmtRate(v) {
  if (v == null) return '-'
  return (Number(v) * 100).toFixed(1) + '%'
}

function rowClass({ row }) {
  if (row.matchMode === 'invalid') return ''
  return row.hit ? '' : 'row-miss'
}
</script>

<style scoped lang="scss">
.eval-tip {
  margin-bottom: 14px;
}
.eval-config {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 18px;
  padding: 12px 14px;
  background: var(--el-fill-color-light);
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 12px;
}
.config-item {
  display: flex;
  align-items: center;
  gap: 8px;
}
.config-label {
  font-size: 13px;
  color: var(--el-text-color-secondary);
}
.config-actions {
  margin-left: auto;
  display: flex;
  gap: 8px;
}

.eval-tabs {
  margin-top: 12px;
}
.table-scroll {
  max-height: 380px;
  overflow: auto;
}
:deep(.row-miss) {
  background: var(--el-color-danger-light-9);
}
.detail-hint {
  margin-top: 8px;
  font-size: 12px;
  line-height: 1.7;
  color: var(--el-text-color-secondary);
}
.baseline-mark {
  color: var(--knows-color-accent-ink, var(--el-color-warning));
}
</style>
