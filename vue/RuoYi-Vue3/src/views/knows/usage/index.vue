<template>
  <div class="app-container knows-page knows-admin-surface usage-page">
    <KnowsPageHeader title="AI成本与用量" />
    <KnowsCard v-if="!canView" padding="md" class="usage-card">
      <el-result icon="warning" title="暂无访问权限" sub-title="该页面仅对管理员与知识库运营开放（knows:ai:usage:list）" />
    </KnowsCard>

    <KnowsCard v-else padding="md" class="usage-card knows-ui-admin-table">
      <el-form :inline="true" class="usage-toolbar">
        <el-form-item label="统计区间">
          <el-date-picker
            v-model="dateRange"
            type="daterange"
            value-format="YYYY-MM-DD"
            range-separator="至"
            start-placeholder="开始日期"
            end-placeholder="结束日期"
            :clearable="true"
            popper-class="knows-admin-layer"
            style="width: 260px"
          />
        </el-form-item>
        <el-form-item>
          <KnowsButton type="primary" icon="search" :loading="loading" v-hasPermi="['knows:ai:usage:list']" @click="loadSummary">查询</KnowsButton>
          <KnowsButton icon="refresh" :disabled="loading" @click="resetFilter">最近7天</KnowsButton>
        </el-form-item>
        <span v-if="summary.from && summary.to" class="usage-period">统计口径：{{ summary.from }} ~ {{ summary.to }}</span>
      </el-form>

      <el-row :gutter="16" class="kpi-row" v-loading="loading">
        <el-col :xs="24" :sm="12" :md="6">
          <div class="kpi-card">
            <div class="kpi-label">总调用次数</div>
            <div class="kpi-value">{{ formatInt(summary.totals.callCount) }}</div>
            <div class="kpi-sub">失败 {{ formatInt(summary.totals.failedCount) }} · 降级 {{ formatInt(summary.totals.fallbackCount) }}</div>
          </div>
        </el-col>
        <el-col :xs="24" :sm="12" :md="6">
          <div class="kpi-card">
            <div class="kpi-label">总 Token 消耗</div>
            <div class="kpi-value">{{ formatInt(summary.totals.totalTokens) }}</div>
            <div class="kpi-sub">输入 {{ formatInt(summary.totals.promptTokens) }} · 输出 {{ formatInt(summary.totals.completionTokens) }}</div>
          </div>
        </el-col>
        <el-col :xs="24" :sm="12" :md="6">
          <div class="kpi-card">
            <div class="kpi-label">累计预估成本（元）</div>
            <div class="kpi-value is-primary">¥ {{ formatYuan(summary.totalCostYuan, summary.totals.costMicros) }}</div>
            <div class="kpi-sub">按台账单价版本累计结算</div>
          </div>
        </el-col>
        <el-col :xs="24" :sm="12" :md="6">
          <div class="kpi-card">
            <div class="kpi-label">估算补齐条数</div>
            <div class="kpi-value">{{ formatInt(summary.totals.estimatedCount) }}</div>
            <div class="kpi-sub">分组明细共 {{ summary.breakdown.length }} 行</div>
          </div>
        </el-col>
      </el-row>

      <el-table v-loading="loading" :data="summary.breakdown" empty-text="当前日期区间暂无 AI 调用台账">
        <el-table-column label="日期" prop="statDate" width="118" align="center" />
        <el-table-column label="供应商" prop="provider" min-width="110" show-overflow-tooltip />
        <el-table-column label="模型" prop="model" min-width="150" show-overflow-tooltip />
        <el-table-column label="能力" prop="capability" width="120" align="center">
          <template #default="{ row }">
            <KnowsChip size="sm" tone="info">{{ row.capability || '-' }}</KnowsChip>
          </template>
        </el-table-column>
        <el-table-column label="调用次数" prop="callCount" width="96" align="right">
          <template #default="{ row }">{{ formatInt(row.callCount) }}</template>
        </el-table-column>
        <el-table-column label="输入 Token" prop="promptTokens" width="112" align="right">
          <template #default="{ row }">{{ formatInt(row.promptTokens) }}</template>
        </el-table-column>
        <el-table-column label="输出 Token" prop="completionTokens" width="112" align="right">
          <template #default="{ row }">{{ formatInt(row.completionTokens) }}</template>
        </el-table-column>
        <el-table-column label="总 Token" prop="totalTokens" width="112" align="right">
          <template #default="{ row }">{{ formatInt(row.totalTokens) }}</template>
        </el-table-column>
        <el-table-column label="成本（元）" width="116" align="right">
          <template #default="{ row }">¥ {{ formatMicrosToYuan(row.costMicros) }}</template>
        </el-table-column>
        <el-table-column label="估算/降级/失败" width="132" align="center">
          <template #default="{ row }">
            <span>{{ formatInt(row.estimatedCount) }} / {{ formatInt(row.fallbackCount) }} / {{ formatInt(row.failedCount) }}</span>
          </template>
        </el-table-column>
      </el-table>
    </KnowsCard>
  </div>
</template>

<script setup name="KnowsAiUsage">
import { validateAiUsageSummary } from '@knows/contracts/validators'
import { getErrorMessage } from '@knows/contracts/errors'
import { getAiUsageSummary } from '@/api/knows/usage'
import auth from '@/plugins/auth'
import KnowsPageHeader from '@/components/KnowsUI/KnowsPageHeader.vue'
import KnowsCard from '@/components/KnowsUI/KnowsCard.vue'
import KnowsChip from '@/components/KnowsUI/KnowsChip.vue'
import KnowsButton from '@/components/KnowsUI/KnowsButton.vue'
import { knowsMessage, KNOWS_ADMIN_LAYER } from '@/knows-core/feedback'

const canView = computed(() => auth.hasPermi('knows:ai:usage:list'))
const loading = ref(false)
const dateRange = ref([])
const summary = reactive({
  from: '',
  to: '',
  totalCostYuan: '0.0000',
  totals: {},
  breakdown: []
})

function formatInt(val) {
  const num = Number(val)
  return Number.isFinite(num) ? num.toLocaleString('zh-CN') : '0'
}

function formatMicrosToYuan(micros) {
  const num = Number(micros)
  if (!Number.isFinite(num) || num <= 0) return '0.0000'
  return (num / 1000000).toFixed(4)
}

function formatYuan(totalCostYuan, costMicros) {
  if (totalCostYuan !== undefined && totalCostYuan !== null && totalCostYuan !== '') {
    const num = Number(totalCostYuan)
    return Number.isFinite(num) ? num.toFixed(4) : String(totalCostYuan)
  }
  return formatMicrosToYuan(costMicros)
}

async function loadSummary() {
  if (!canView.value) return
  loading.value = true
  try {
    const params = {}
    if (Array.isArray(dateRange.value) && dateRange.value.length === 2) {
      params.from = dateRange.value[0]
      params.to = dateRange.value[1]
    }
    const res = await getAiUsageSummary(params)
    const raw = res?.data ?? res
    const validated = validateAiUsageSummary(raw)
    summary.from = validated.from || ''
    summary.to = validated.to || ''
    summary.totalCostYuan = validated.totalCostYuan ?? ''
    summary.totals = validated.totals || {}
    summary.breakdown = validated.breakdown || []
  } catch (err) {
    knowsMessage({ type: 'error', message: getErrorMessage(err?.code, err?.message || '加载 AI 成本汇总失败') }, KNOWS_ADMIN_LAYER)
  } finally {
    loading.value = false
  }
}

function resetFilter() {
  dateRange.value = []
  loadSummary()
}

if (canView.value) {
  loadSummary()
}
</script>

<style scoped lang="scss">
.usage-page {
  padding: 20px 24px;
}

.usage-card {
  background: var(--knows-surface);
  border: 1px solid var(--knows-border-subtle);
  border-radius: var(--knows-radius-lg);
}

.usage-toolbar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  margin-bottom: 12px;
}

.usage-period {
  margin-left: auto;
  margin-bottom: 18px;
  font-size: 13px;
  color: var(--el-text-color-secondary);
}

.kpi-row {
  margin-bottom: 16px;
}

.kpi-card {
  padding: 16px 18px;
  margin-bottom: 12px;
  background: var(--el-fill-color-lighter);
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 12px;
}

.kpi-label {
  font-size: 13px;
  color: var(--el-text-color-secondary);
}

.kpi-value {
  margin: 8px 0 6px;
  font-size: 24px;
  font-weight: 700;
  color: var(--el-text-color-primary);
  &.is-primary {
    color: var(--el-color-primary);
  }
}

.kpi-sub {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
</style>
