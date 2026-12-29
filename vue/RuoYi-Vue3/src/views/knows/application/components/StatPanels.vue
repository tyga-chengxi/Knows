<template>
  <div class="stat-panels">
    <KnowsCard padding="md" class="stat-panel">
      <KnowsSectionTitle title="进度漏斗" :level="16" />
      <div v-if="stats.byStatus.length" class="bar-list">
        <div v-for="item in stats.byStatus" :key="item.key" class="bar-row">
          <span class="bar-name">{{ statusLabel(item.key) }}</span>
          <el-progress
            :percentage="percent(item.count, funnelMax)"
            :stroke-width="10"
            :show-text="false"
            :color="statusColor(item.key)"
            class="bar-track"
          />
          <span class="bar-count">{{ item.count }}</span>
        </div>
      </div>
      <KnowsEmpty v-else icon="chart-bar" description="暂无数据" />
    </KnowsCard>

    <KnowsCard padding="md" class="stat-panel">
      <KnowsSectionTitle title="渠道分布" :level="16" />
      <div v-if="stats.byChannel.length" class="bar-list">
        <div v-for="item in stats.byChannel" :key="item.key" class="bar-row">
          <span class="bar-name">{{ channelLabel(item.key) }}</span>
          <el-progress
            :percentage="percent(item.count, channelMax)"
            :stroke-width="10"
            :show-text="false"
            color="var(--knows-color-primary)"
            class="bar-track"
          />
          <span class="bar-count">{{ item.count }}</span>
        </div>
      </div>
      <KnowsEmpty v-else icon="pie" description="暂无数据" />
    </KnowsCard>

    <KnowsCard padding="md" class="stat-panel">
      <KnowsSectionTitle title="近6月投递量" :level="16" />
      <div class="month-chart">
        <div v-for="m in stats.monthly" :key="m.month" class="month-col">
          <div class="month-bar-wrap">
            <div class="month-bar" :style="{ height: percent(m.count, monthMax) + '%' }" :title="m.count + ' 条'"></div>
          </div>
          <div class="month-label">{{ m.month.slice(5) }}月</div>
          <div class="month-count">{{ m.count }}</div>
        </div>
      </div>
    </KnowsCard>
  </div>
</template>

<script setup>
import KnowsCard from '@/components/KnowsUI/KnowsCard.vue'
import KnowsSectionTitle from '@/components/KnowsUI/KnowsSectionTitle.vue'
import KnowsEmpty from '@/components/KnowsUI/KnowsEmpty.vue'

defineProps({
  stats: { type: Object, required: true },
  statusLabel: { type: Function, required: true },
  channelLabel: { type: Function, required: true },
  statusColor: { type: Function, required: true },
  percent: { type: Function, required: true },
  funnelMax: { type: Number, required: true },
  channelMax: { type: Number, required: true },
  monthMax: { type: Number, required: true }
})
</script>

<style scoped lang="scss">
.stat-panels {
  display: grid;
  grid-template-columns: 1.1fr 1fr 1fr;
  gap: var(--knows-space-4);
  margin-bottom: var(--knows-space-4);
}
.stat-panel {
  min-width: 0;
}
.bar-list {
  display: flex;
  flex-direction: column;
  gap: var(--knows-space-2);
}
.bar-row {
  display: flex;
  align-items: center;
  gap: var(--knows-space-2);
}
.bar-name {
  width: 62px;
  flex-shrink: 0;
  color: var(--knows-text-secondary);
  font-size: var(--knows-font-xs);
  text-align: right;
}
.bar-track {
  flex: 1;
  :deep(.el-progress-bar__outer) {
    background: var(--knows-surface-muted);
    border-radius: var(--knows-radius-sm);
  }
}
.bar-count {
  width: 26px;
  flex-shrink: 0;
  color: var(--knows-text-secondary);
  font-size: var(--knows-font-xs);
  font-variant-numeric: tabular-nums;
  text-align: right;
}
.month-chart {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  height: 148px;
  gap: var(--knows-space-1);
}
.month-col {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  height: 100%;
}
.month-bar-wrap {
  flex: 1;
  width: 100%;
  display: flex;
  align-items: flex-end;
  justify-content: center;
}
.month-bar {
  width: 60%;
  min-height: 2px;
  background: var(--knows-color-primary);
  border-radius: var(--knows-radius-xs) var(--knows-radius-xs) 0 0;
  transition: height var(--knows-duration-slow) var(--knows-ease-standard);
}
.month-label {
  margin-top: var(--knows-space-1);
  color: var(--knows-text-tertiary);
  font-size: var(--knows-font-xs);
}
.month-count {
  color: var(--knows-text-secondary);
  font-size: var(--knows-font-xs);
  font-variant-numeric: tabular-nums;
}
@media (max-width: 991px) {
  .stat-panels { grid-template-columns: 1fr; }
}
</style>
