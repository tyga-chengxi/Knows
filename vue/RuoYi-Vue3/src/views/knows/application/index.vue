<template>
  <div class="app-container knows-page knows-theme-v2 application-page">
    <KnowsPageHeader title="投递日志">
      <template #actions>
        <KnowsButton
          type="primary"
          icon="plus"
          class="knows-touch-target-mobile"
          v-hasPermi="['knows:application:add']"
          @click="handleFormAdd"
        >新增投递</KnowsButton>
        <KnowsButton
          plain
          icon="download"
          class="knows-touch-target-mobile"
          v-hasPermi="['knows:application:export']"
          @click="handleExport"
        >导出Excel</KnowsButton>
      </template>
    </KnowsPageHeader>

    <StatCards :stats="stats" />

    <StatPanels
      :stats="stats"
      :status-label="statusLabel"
      :channel-label="channelLabel"
      :status-color="statusColor"
      :percent="percent"
      :funnel-max="funnelMax"
      :channel-max="channelMax"
      :month-max="monthMax"
    />

    <!-- 提醒状态提示（通知开关在个人中心，这里只做状态透出与跳转） -->
    <div v-if="notifyHint" class="notify-hint">
      <el-alert :type="reminderEnabled ? 'success' : 'info'" :closable="false" show-icon>
        <template #title>
          {{ notifyHint }}
          <KnowsButton type="primary" link @click="goNotifySetting">去设置</KnowsButton>
        </template>
      </el-alert>
    </div>

    <!-- 待跟进 -->
    <KnowsCard v-if="stats.upcoming.length" padding="md" class="upcoming-panel">
      <KnowsSectionTitle title="待跟进（按日期升序）" :level="16" />
      <div class="upcoming-list">
        <div
          v-for="u in stats.upcoming"
          :key="u.applicationId"
          class="upcoming-item"
          :class="{ overdue: isOverdue(u.nextDate) }"
        >
          <span class="up-company">{{ u.companyName }}</span>
          <span class="up-position">{{ u.positionName || '-' }}</span>
          <KnowsChip :tone="statusTone(u.status)" size="sm">{{ statusLabel(u.status) }}</KnowsChip>
          <span class="up-action">{{ u.nextAction || '待跟进' }}</span>
          <span class="up-date num-cell">{{ u.nextDate }}{{ isOverdue(u.nextDate) ? '（已逾期）' : '' }}</span>
        </div>
      </div>
    </KnowsCard>

    <KnowsCard padding="sm" class="application-card">
      <ApplicationFilterBar
        ref="filterBarRef"
        v-model:date-range="dateRange"
        :query-params="queryParams"
        :show-search="showSearch"
        :knows_apply_status="knows_apply_status"
        :knows_apply_channel="knows_apply_channel"
        @query="handleQuery"
        @reset="resetQuery"
      />

      <el-row :gutter="10" class="mb8">
        <right-toolbar v-model:showSearch="showSearch" @queryTable="getList" />
      </el-row>

      <ApplicationTable
        :list="applicationList"
        :loading="loading"
        :status-label="statusLabel"
        :channel-label="channelLabel"
        :status-tone="statusTone"
        :channel-tone="channelTone"
        :is-overdue="isOverdue"
        @timeline="openTimeline"
        @update="handleUpdate"
        @delete="handleDelete"
        @selection-change="handleSelectionChange"
      />

      <pagination
        v-show="total > 0"
        :total="total"
        v-model:page="queryParams.pageNum"
        v-model:limit="queryParams.pageSize"
        @pagination="getList"
      />
    </KnowsCard>

    <ApplicationFormDialog
      ref="applicationRef"
      :open="open"
      :title="title"
      :form="form"
      :rules="rules"
      :submitting="submitting"
      :resume-options="resumeOptions"
      :knows_apply_channel="knows_apply_channel"
      :knows_apply_status="knows_apply_status"
      @update:open="open = $event"
      @submit="submitForm"
      @cancel="cancel"
    />

    <ApplicationTimelineDrawer
      v-model:visible="timelineVisible"
      :loading="timelineLoading"
      :current="current"
      :events="events"
      v-model:note="newNote"
      :note-loading="noteLoading"
      :status-label="statusLabel"
      :channel-label="channelLabel"
      :event-type="eventType"
      @submit-note="submitNote"
    />
  </div>
</template>

<script setup name="KnowsApplication">
import { ref } from 'vue'
import KnowsPageHeader from '@/components/KnowsUI/KnowsPageHeader.vue'
import KnowsCard from '@/components/KnowsUI/KnowsCard.vue'
import KnowsChip from '@/components/KnowsUI/KnowsChip.vue'
import KnowsButton from '@/components/KnowsUI/KnowsButton.vue'
import KnowsSectionTitle from '@/components/KnowsUI/KnowsSectionTitle.vue'
import StatCards from './components/StatCards.vue'
import StatPanels from './components/StatPanels.vue'
import ApplicationFilterBar from './components/ApplicationFilterBar.vue'
import ApplicationTable from './components/ApplicationTable.vue'
import ApplicationFormDialog from './components/ApplicationFormDialog.vue'
import ApplicationTimelineDrawer from './components/ApplicationTimelineDrawer.vue'
import { useApplications } from './useApplications'
import { useApplicationForm } from './useApplicationForm'

const filterBarRef = ref(null)
const app = useApplications({ filterBarRef })
const {
  open, title, submitting, form, rules,
  handleAdd, handleUpdate, submitForm, cancel, handleDelete
} = useApplicationForm({ onSaved: () => { app.getList(); app.loadStats() } })

const {
  applicationList, loading, showSearch, total, dateRange, stats, resumeOptions,
  queryParams, reminderEnabled, notifyHint,
  knows_apply_status, knows_apply_channel,
  funnelMax, channelMax, monthMax,
  percent, statusLabel, channelLabel, statusTone, channelTone, statusColor, eventType, isOverdue,
  getList, handleQuery, resetQuery, handleSelectionChange, handleExport, goNotifySetting,
  timelineVisible, timelineLoading, events, current, newNote, noteLoading, openTimeline, submitNote
} = app
</script>

<style scoped lang="scss">
.application-page {
  display: flex;
  flex-direction: column;
  gap: var(--knows-space-4);
  padding: var(--knows-space-5) var(--knows-space-6);
}
.notify-hint {
  margin-bottom: calc(var(--knows-space-4) * -1);
}
.upcoming-panel {
  gap: var(--knows-space-3);
}
.upcoming-list {
  display: flex;
  flex-direction: column;
  gap: var(--knows-space-2);
}
.upcoming-item {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--knows-space-3);
  padding: var(--knows-space-2) var(--knows-space-3);
  background: var(--knows-surface-muted);
  border-radius: var(--knows-radius-sm);
  font-size: var(--knows-font-sm);
}
.upcoming-item.overdue {
  background: var(--knows-color-accent-soft);
}
.up-company {
  min-width: 120px;
  color: var(--knows-text-primary);
  font-weight: var(--knows-font-weight-semibold);
}
.up-position {
  min-width: 130px;
  color: var(--knows-text-secondary);
}
.up-action {
  flex: 1;
  color: var(--knows-text-secondary);
}
.up-date {
  color: var(--knows-text-tertiary);
}
.num-cell {
  font-variant-numeric: tabular-nums;
}
.application-card {
  --knows-ui-card-pad: var(--knows-space-3);
  :deep(.pagination-container) {
    padding-top: var(--knows-space-4);
  }
}
.mb8 {
  margin-bottom: var(--knows-space-3);
}
@media (max-width: 767px) {
  .application-page { padding: var(--knows-space-4); }
  .upcoming-item { gap: var(--knows-space-2); }
  .up-company, .up-position { min-width: 0; }
}
</style>
