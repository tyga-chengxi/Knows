<template>
  <div class="knows-ui-table-shell application-table-shell">
    <!-- 桌面细线表格：保留全部 10 列 -->
    <el-table
      v-loading="loading"
      :data="list"
      class="application-table desktop-table"
      @selection-change="emit('selection-change')"
    >
      <el-table-column label="公司名称" prop="companyName" min-width="150" :show-overflow-tooltip="true">
        <template #default="{ row }">
          <button type="button" class="company-link" @click="emit('timeline', row)">{{ row.companyName }}</button>
        </template>
      </el-table-column>
      <el-table-column label="投递岗位" prop="positionName" min-width="140" :show-overflow-tooltip="true">
        <template #default="{ row }">{{ row.positionName || '-' }}</template>
      </el-table-column>
      <el-table-column label="城市" prop="city" width="100">
        <template #default="{ row }">{{ row.city || '-' }}</template>
      </el-table-column>
      <el-table-column label="渠道" width="110" align="center">
        <template #default="{ row }">
          <KnowsChip :tone="channelTone(row.channel)" size="sm">{{ channelLabel(row.channel) }}</KnowsChip>
        </template>
      </el-table-column>
      <el-table-column label="进度" width="100" align="center">
        <template #default="{ row }">
          <KnowsChip :tone="statusTone(row.status)" size="sm">{{ statusLabel(row.status) }}</KnowsChip>
        </template>
      </el-table-column>
      <el-table-column label="投递日期" width="110" align="center">
        <template #default="{ row }"><span class="num-cell">{{ row.applyDate || '-' }}</span></template>
      </el-table-column>
      <el-table-column label="下一步" prop="nextAction" min-width="140" :show-overflow-tooltip="true">
        <template #default="{ row }">{{ row.nextAction || '-' }}</template>
      </el-table-column>
      <el-table-column label="跟进日期" width="120" align="center">
        <template #default="{ row }">
          <span class="num-cell" :class="{ 'date-overdue': isOverdue(row.nextDate) }">{{ row.nextDate || '-' }}</span>
        </template>
      </el-table-column>
      <el-table-column label="关联简历" width="100" align="center">
        <template #default="{ row }">{{ row.resumeId ? '已关联' : '-' }}</template>
      </el-table-column>
      <el-table-column label="操作" align="center" width="190" class-name="small-padding fixed-width">
        <template #default="{ row }">
          <div class="row-actions">
            <KnowsButton
              type="text"
              size="sm"
              icon="history"
              class="knows-touch-target-mobile"
              aria-label="进度时间线"
              v-hasPermi="['knows:application:query']"
              @click="emit('timeline', row)"
            />
            <KnowsButton
              type="text"
              size="sm"
              icon="edit"
              class="knows-touch-target-mobile"
              aria-label="修改"
              v-hasPermi="['knows:application:edit']"
              @click="emit('update', row)"
            />
            <KnowsButton
              type="text"
              size="sm"
              icon="trash"
              class="knows-touch-target-mobile"
              aria-label="删除"
              v-hasPermi="['knows:application:remove']"
              @click="emit('delete', row)"
            />
          </div>
        </template>
      </el-table-column>
      <template #empty>
        <KnowsEmpty icon="nav-application" description="暂无投递记录，点击「新增投递」开始记录秋招进度" />
      </template>
    </el-table>

    <!-- 移动端：同字段两行卡片 -->
    <div v-loading="loading" class="mobile-list">
      <KnowsCard v-for="row in list" :key="row.applicationId" padding="sm" class="mobile-card">
        <div class="mobile-head">
          <button type="button" class="company-link" @click="emit('timeline', row)">{{ row.companyName }}</button>
          <KnowsChip :tone="statusTone(row.status)" size="sm">{{ statusLabel(row.status) }}</KnowsChip>
        </div>
        <div class="mobile-meta">
          <span>岗位：{{ row.positionName || '-' }}</span>
          <span>城市：{{ row.city || '-' }}</span>
          <span>渠道：{{ channelLabel(row.channel) }}</span>
          <span class="num-cell">投递日期：{{ row.applyDate || '-' }}</span>
          <span>下一步：{{ row.nextAction || '-' }}</span>
          <span class="num-cell" :class="{ 'date-overdue': isOverdue(row.nextDate) }">跟进日期：{{ row.nextDate || '-' }}</span>
          <span>关联简历：{{ row.resumeId ? '已关联' : '-' }}</span>
        </div>
        <div class="row-actions">
          <KnowsButton
            type="text"
            size="sm"
            icon="history"
            class="knows-touch-target-mobile"
            aria-label="进度时间线"
            v-hasPermi="['knows:application:query']"
            @click="emit('timeline', row)"
          />
          <KnowsButton
            type="text"
            size="sm"
            icon="edit"
            class="knows-touch-target-mobile"
            aria-label="修改"
            v-hasPermi="['knows:application:edit']"
            @click="emit('update', row)"
          />
          <KnowsButton
            type="text"
            size="sm"
            icon="trash"
            class="knows-touch-target-mobile"
            aria-label="删除"
            v-hasPermi="['knows:application:remove']"
            @click="emit('delete', row)"
          />
        </div>
      </KnowsCard>
      <KnowsEmpty
        v-if="!loading && !list.length"
        icon="nav-application"
        description="暂无投递记录，点击「新增投递」开始记录秋招进度"
      />
    </div>
  </div>
</template>

<script setup>
import KnowsButton from '@/components/KnowsUI/KnowsButton.vue'
import KnowsCard from '@/components/KnowsUI/KnowsCard.vue'
import KnowsChip from '@/components/KnowsUI/KnowsChip.vue'
import KnowsEmpty from '@/components/KnowsUI/KnowsEmpty.vue'

defineProps({
  list: { type: Array, default: () => [] },
  loading: { type: Boolean, default: false },
  statusLabel: { type: Function, required: true },
  channelLabel: { type: Function, required: true },
  statusTone: { type: Function, required: true },
  channelTone: { type: Function, required: true },
  isOverdue: { type: Function, required: true }
})
const emit = defineEmits(['timeline', 'update', 'delete', 'selection-change'])
</script>

<style scoped lang="scss">
.application-table-shell {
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
.company-link {
  padding: 0;
  color: var(--knows-color-primary);
  font: inherit;
  font-weight: var(--knows-font-weight-medium);
  background: none;
  border: 0;
  cursor: pointer;
}
.company-link:hover { text-decoration: underline; }
.num-cell { font-variant-numeric: tabular-nums; }
.date-overdue { color: var(--knows-color-danger-ink); }
.row-actions {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: var(--knows-space-1);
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
  font-size: var(--knows-font-md);
  font-weight: var(--knows-font-weight-semibold);
}
.mobile-meta {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: var(--knows-space-1) var(--knows-space-3);
  color: var(--knows-text-secondary);
  font-size: var(--knows-font-sm);
}
.mobile-card .row-actions {
  justify-content: flex-start;
  padding-top: var(--knows-space-2);
  border-top: 1px solid var(--knows-border-lighter);
}
@media (max-width: 767px) {
  .desktop-table { display: none; }
  .mobile-list { display: flex; }
}
</style>
