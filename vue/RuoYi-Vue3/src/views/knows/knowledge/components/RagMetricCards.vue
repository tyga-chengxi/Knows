<template>
  <div v-if="result" class="metric-cards">
    <div class="metric-card">
      <div class="metric-label">召回率 recall@{{ result.topN }}</div>
      <div class="metric-value" :class="rateClass(result.recallAtN)">{{ fmtRate(result.recallAtN) }}</div>
      <div class="metric-sub">阈值 ≥ 80%</div>
    </div>
    <div class="metric-card">
      <div class="metric-label">Top1 命中率</div>
      <div class="metric-value">{{ fmtRate(result.hitAt1) }}</div>
      <div class="metric-sub">越多越准</div>
    </div>
    <div class="metric-card">
      <div class="metric-label">MRR</div>
      <div class="metric-value">{{ result.mrr }}</div>
      <div class="metric-sub">排序质量 0~1</div>
    </div>
    <div class="metric-card">
      <div class="metric-label">P95 耗时</div>
      <div class="metric-value" :class="result.p95Ms >= 200 ? 'metric-warn' : 'metric-ok'">{{ result.p95Ms }}<span class="unit">ms</span></div>
      <div class="metric-sub">阈值 &lt; 200ms</div>
    </div>
    <div class="metric-card">
      <div class="metric-label">平均耗时</div>
      <div class="metric-value">{{ result.avgMs }}<span class="unit">ms</span></div>
      <div class="metric-sub">{{ result.useRerank ? '含重排' : '未启用重排' }}</div>
    </div>
    <div class="metric-card">
      <div class="metric-label">用例数</div>
      <div class="metric-value">{{ result.caseTotal }}</div>
      <div class="metric-sub">无效 {{ result.caseInvalid }}</div>
    </div>
  </div>
</template>

<script setup>
defineProps({
  result: { type: Object, default: null },
  fmtRate: { type: Function, required: true }
})

function rateClass(v) {
  if (v == null) return ''
  const n = Number(v)
  if (n >= 0.8) return 'metric-ok'
  if (n >= 0.6) return 'metric-warn'
  return 'metric-bad'
}
</script>

<style scoped lang="scss">
.metric-cards {
  display: grid;
  grid-template-columns: repeat(6, 1fr);
  gap: 12px;
  margin: 16px 0 4px;
}
.metric-card {
  padding: 12px 14px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 12px;
  background: var(--el-bg-color-overlay);
}
.metric-label {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.metric-value {
  margin-top: 4px;
  font-size: 20px;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
  color: var(--el-text-color-primary);
}
.metric-value .unit {
  font-size: 12px;
  font-weight: 400;
  margin-left: 2px;
}
.metric-ok {
  color: var(--knows-color-success-ink, var(--el-color-success));
}
.metric-warn {
  color: var(--knows-color-accent-ink, var(--el-color-warning));
}
.metric-bad {
  color: var(--el-color-danger);
}
.metric-sub {
  margin-top: 2px;
  font-size: 11px;
  color: var(--el-text-color-secondary);
}
@media (max-width: 768px) {
  .metric-cards { grid-template-columns: repeat(2, 1fr); }
}
</style>
