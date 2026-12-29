<template>
  <div class="kpi-grid" aria-label="投递统计概览">
    <KnowsCard padding="sm" class="kpi-card">
      <div class="kpi-label">投递总数</div>
      <div class="kpi-value">{{ stats.total }}</div>
    </KnowsCard>
    <KnowsCard padding="sm" class="kpi-card">
      <div class="kpi-label">推进中</div>
      <div class="kpi-value">{{ stats.interviewing }}</div>
      <div class="kpi-sub">笔试及以后</div>
    </KnowsCard>
    <KnowsCard padding="sm" class="kpi-card">
      <div class="kpi-label">笔试通过率</div>
      <div class="kpi-value">{{ stats.progressRate }}<span class="kpi-unit">%</span></div>
      <div class="kpi-sub">进入笔试及以后占比</div>
    </KnowsCard>
    <KnowsCard padding="sm" class="kpi-card kpi-offer">
      <div class="kpi-label">Offer</div>
      <div class="kpi-value">{{ stats.offerCount }}</div>
      <div class="kpi-sub">已挂 / 放弃 {{ stats.closedCount }}</div>
    </KnowsCard>
  </div>
</template>

<script setup>
import KnowsCard from '@/components/KnowsUI/KnowsCard.vue'

defineProps({
  stats: { type: Object, required: true }
})
</script>

<style scoped lang="scss">
.kpi-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: var(--knows-space-3);
  margin-bottom: var(--knows-space-4);
}
.kpi-card {
  gap: var(--knows-space-1);
  padding: var(--knows-space-4);
}
.kpi-label {
  color: var(--knows-text-secondary);
  font-size: var(--knows-font-sm);
}
.kpi-value {
  color: var(--knows-text-primary);
  font-size: var(--knows-font-2xl);
  font-weight: var(--knows-font-weight-semibold);
  line-height: var(--knows-line-height-tight);
  font-variant-numeric: tabular-nums;
}
.kpi-unit {
  margin-left: 2px;
  font-size: var(--knows-font-base);
  font-weight: var(--knows-font-weight-medium);
}
.kpi-sub {
  margin-top: var(--knows-space-1);
  color: var(--knows-text-tertiary);
  font-size: var(--knows-font-xs);
  font-variant-numeric: tabular-nums;
}
.kpi-offer .kpi-value {
  color: var(--knows-color-success-ink);
}
@media (max-width: 991px) {
  .kpi-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
@media (max-width: 767px) {
  .kpi-grid { gap: var(--knows-space-2); }
  .kpi-card { padding: var(--knows-space-3); }
  .kpi-value { font-size: var(--knows-font-xl); }
}
</style>
