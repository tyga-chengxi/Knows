<template>
  <div v-loading="loading" class="resume-grid">
    <KnowsCard v-for="row in list" :key="row.resumeId" padding="md" class="resume-card">
      <div class="card-head">
        <h3 class="resume-name" :title="row.resumeName">{{ row.resumeName }}</h3>
        <KnowsChip :tone="statusTone(row.analysisStatus)" size="sm">{{ statusLabel(row.analysisStatus) }}</KnowsChip>
      </div>

      <div class="card-meta">
        <div class="meta-row">
          <span class="meta-label">原文件</span>
          <span class="meta-value file-value">
            <KnowsChip tone="neutral" size="sm">{{ (row.fileType || '').toUpperCase() }}</KnowsChip>
            <span :title="row.fileName || '-'">{{ row.fileName || '-' }}</span>
          </span>
        </div>
        <div class="meta-row">
          <span class="meta-label">目标方向</span>
          <span class="meta-value">{{ row.targetCareerName || '未指定' }}</span>
        </div>
        <div class="meta-row">
          <span class="meta-label">评分</span>
          <span class="meta-value">
            <span v-if="row.score != null" class="score-text num-cell">{{ row.score }}</span>
            <span v-else>-</span>
          </span>
        </div>
        <div class="meta-row">
          <span class="meta-label">技能标签</span>
          <span class="meta-value tag-list">
            <KnowsChip v-for="tag in splitTags(row.skillTags)" :key="tag" tone="primary" size="sm">{{ tag }}</KnowsChip>
            <span v-if="!splitTags(row.skillTags).length">-</span>
          </span>
        </div>
        <div class="meta-row">
          <span class="meta-label">上传时间</span>
          <span class="meta-value num-cell">{{ parseTime(row.createTime) }}</span>
        </div>
      </div>

      <div class="card-actions">
        <KnowsButton
          type="primary"
          size="sm"
          icon="eye"
          class="knows-touch-target-mobile"
          v-hasPermi="['knows:resume:query']"
          @click="emit('report', row)"
        >查看报告</KnowsButton>
        <div class="icon-actions">
          <el-tooltip content="重新分析" placement="top">
            <KnowsButton
              type="text"
              size="sm"
              icon="refresh"
              class="knows-touch-target-mobile"
              aria-label="重新分析"
              v-hasPermi="['knows:resume:analyze']"
              @click="emit('reanalyze', row)"
            />
          </el-tooltip>
          <el-tooltip content="下载原文件" placement="top">
            <KnowsButton
              type="text"
              size="sm"
              icon="download"
              class="knows-touch-target-mobile"
              aria-label="下载原文件"
              v-hasPermi="['knows:resume:query']"
              @click="emit('download', row)"
            />
          </el-tooltip>
          <el-tooltip content="重命名" placement="top">
            <KnowsButton
              type="text"
              size="sm"
              icon="edit"
              class="knows-touch-target-mobile"
              aria-label="重命名"
              v-hasPermi="['knows:resume:edit']"
              @click="emit('rename', row)"
            />
          </el-tooltip>
          <el-tooltip content="删除" placement="top">
            <KnowsButton
              type="text"
              size="sm"
              icon="trash"
              class="knows-touch-target-mobile"
              aria-label="删除"
              v-hasPermi="['knows:resume:remove']"
              @click="emit('delete', row)"
            />
          </el-tooltip>
        </div>
      </div>
    </KnowsCard>

    <KnowsEmpty
      v-if="!loading && !list.length"
      class="resume-empty"
      icon="file-up"
      description="暂无简历，点击「上传简历」开始分析"
    >
      <template #action>
        <KnowsButton
          type="primary"
          icon="upload"
          class="knows-touch-target-mobile"
          v-hasPermi="['knows:resume:add']"
          @click="emit('upload')"
        >上传简历</KnowsButton>
      </template>
    </KnowsEmpty>
  </div>
</template>

<script setup>
import KnowsCard from '@/components/KnowsUI/KnowsCard.vue'
import KnowsChip from '@/components/KnowsUI/KnowsChip.vue'
import KnowsButton from '@/components/KnowsUI/KnowsButton.vue'
import KnowsEmpty from '@/components/KnowsUI/KnowsEmpty.vue'

defineProps({
  list: { type: Array, default: () => [] },
  loading: { type: Boolean, default: false },
  splitTags: { type: Function, required: true },
  statusLabel: { type: Function, required: true },
  statusTone: { type: Function, required: true }
})
const emit = defineEmits(['upload', 'report', 'reanalyze', 'download', 'rename', 'delete'])
</script>

<style scoped lang="scss">
.resume-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: var(--knows-space-4);
}
.resume-card {
  min-width: 0;
  gap: var(--knows-space-3);
}
.card-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--knows-space-2);
}
.resume-name {
  min-width: 0;
  margin: 0;
  overflow: hidden;
  color: var(--knows-text-primary);
  font-size: var(--knows-font-md);
  font-weight: var(--knows-font-weight-semibold);
  text-overflow: ellipsis;
  white-space: nowrap;
}
.card-meta {
  display: flex;
  flex-direction: column;
  gap: var(--knows-space-2);
}
.meta-row {
  display: flex;
  align-items: flex-start;
  gap: var(--knows-space-3);
  font-size: var(--knows-font-sm);
}
.meta-label {
  flex: none;
  width: 64px;
  color: var(--knows-text-tertiary);
}
.meta-value {
  min-width: 0;
  color: var(--knows-text-secondary);
  overflow: hidden;
  text-overflow: ellipsis;
}
.file-value {
  display: flex;
  align-items: center;
  gap: var(--knows-space-2);
}
.tag-list {
  display: flex;
  flex-wrap: wrap;
  gap: var(--knows-space-1);
}
.score-text {
  color: var(--knows-color-primary);
  font-weight: var(--knows-font-weight-semibold);
}
.num-cell { font-variant-numeric: tabular-nums; }
.card-actions {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--knows-space-2);
  padding-top: var(--knows-space-3);
  border-top: 1px solid var(--knows-border-lighter);
}
.icon-actions {
  display: flex;
  align-items: center;
  gap: var(--knows-space-1);
}
.resume-empty {
  grid-column: 1 / -1;
}
@media (max-width: 767px) {
  .resume-grid { grid-template-columns: 1fr; gap: var(--knows-space-3); }
}
</style>
