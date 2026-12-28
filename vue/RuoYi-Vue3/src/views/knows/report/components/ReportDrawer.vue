<template>
  <el-drawer
    :model-value="visible"
    :title="'周报 · ' + (current.weekKey || '')"
    :size="drawerSize"
    class="knows-layer report-drawer"
    modal-class="knows-layer-overlay"
    destroy-on-close
    @update:model-value="(v) => emit('update:visible', v)"
  >
    <div v-loading="loading" class="drawer-body">
      <div class="drawer-toolbar">
        <KnowsButton
          v-hasPermi="['knows:report:regenerate']"
          plain
          icon="refresh"
          class="knows-touch-target-mobile"
          @click="emit('regenerate', current)"
        >重新生成并重发</KnowsButton>
      </div>

      <div class="overview-grid">
        <div class="overview-item"><span class="overview-label">周次</span><span class="overview-value">{{ current.weekKey || '-' }}</span></div>
        <div class="overview-item"><span class="overview-label">区间</span><span class="overview-value tabular">{{ current.weekStart }} ~ {{ current.weekEnd }}</span></div>
        <div class="overview-item"><span class="overview-label">生成状态</span><span class="overview-value">{{ statusText(current.status) }}</span></div>
        <div class="overview-item"><span class="overview-label">邮件状态</span><span class="overview-value">{{ emailText(current.emailStatus) }}</span></div>
        <div class="overview-item"><span class="overview-label">消耗 token</span><span class="overview-value tabular">{{ current.tokenUsage ?? '-' }}</span></div>
        <div class="overview-item"><span class="overview-label">生成模型</span><span class="overview-value">{{ current.modelName || '-' }}</span></div>
      </div>

      <div v-if="current.status === '0'" class="report-box report-pending">
        <div class="report-title">本周复盘</div>
        <div class="report-loading">
          <KnowsIcon name="loading" :size="16" class="knows-spin" />
          <span>正在生成…</span>
        </div>
      </div>
      <div v-else-if="current.status === '2'" class="report-box report-failed">
        <div class="report-title">本周复盘</div>
        <div class="report-fail-row">
          <span>生成失败：{{ current.errorMsg || 'AI 服务异常' }}</span>
          <KnowsButton
            v-hasPermi="['knows:report:regenerate']"
            type="text"
            size="sm"
            @click="emit('regenerate', current)"
          >重新生成</KnowsButton>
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
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import KnowsButton from '@/components/KnowsUI/KnowsButton.vue'
import KnowsIcon from '@/components/KnowsIcon/index.vue'

defineOptions({ name: 'ReportDrawer' })

const props = defineProps({
  visible: { type: Boolean, default: false },
  current: { type: Object, default: () => ({}) },
  loading: { type: Boolean, default: false },
  statItems: { type: Array, default: () => [] },
  renderedReport: { type: String, default: '' },
  statusText: { type: Function, required: true },
  emailText: { type: Function, required: true }
})
const emit = defineEmits(['update:visible', 'regenerate'])

const isMobile = ref(false)
const syncViewport = () => { isMobile.value = typeof window !== 'undefined' && window.innerWidth < 768 }
const drawerSize = computed(() => (isMobile.value ? '100%' : 'clamp(360px, 56vw, 760px)'))

onMounted(() => {
  syncViewport()
  if (typeof window !== 'undefined') window.addEventListener('resize', syncViewport)
})
onBeforeUnmount(() => {
  if (typeof window !== 'undefined') window.removeEventListener('resize', syncViewport)
})
</script>

<style scoped lang="scss">
:deep(.el-drawer__header) {
  margin-bottom: 0;
  padding: var(--knows-space-4) var(--knows-space-5);
  border-bottom: 1px solid var(--knows-border-subtle);
  color: var(--knows-text-primary);
  font-size: var(--knows-font-md);
  font-weight: var(--knows-font-weight-semibold);
}
:deep(.el-drawer__body) {
  padding: var(--knows-space-5);
  font-size: var(--knows-font-base);
}
.drawer-toolbar {
  display: flex;
  justify-content: flex-end;
  margin-bottom: var(--knows-space-3);
}
.overview-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: var(--knows-space-2) var(--knows-space-4);
  padding: var(--knows-space-4);
  background: var(--knows-surface-subtle);
  border: 1px solid var(--knows-border-subtle);
  border-radius: var(--knows-radius-md);
}
.overview-item {
  display: flex;
  min-width: 0;
  align-items: baseline;
  gap: var(--knows-space-2);
  font-size: var(--knows-font-sm);
}
.overview-label {
  flex: none;
  color: var(--knows-text-secondary);
}
.overview-value {
  min-width: 0;
  color: var(--knows-text-primary);
  word-break: break-word;
}
.tabular {
  font-variant-numeric: tabular-nums;
}
.report-box {
  margin-top: var(--knows-space-4);
  padding: var(--knows-space-3) var(--knows-space-4);
  background: var(--knows-surface-muted);
  border-radius: var(--knows-radius-md);
}
.report-title {
  margin-bottom: var(--knows-space-2);
  font-weight: var(--knows-font-weight-semibold);
  color: var(--knows-text-primary);
}
.report-pending {
  background: var(--knows-color-primary-soft);
}
.report-loading {
  display: flex;
  align-items: center;
  gap: var(--knows-space-2);
  color: var(--knows-text-secondary);
}
.report-failed {
  background: var(--knows-color-accent-soft);
}
.report-fail-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: var(--knows-space-3);
  color: var(--knows-text-regular);
  line-height: var(--knows-line-height-relaxed);
}
.markdown-body {
  line-height: var(--knows-line-height-relaxed);
  color: var(--knows-text-primary);
  word-break: break-word;
  :deep(h1),
  :deep(h2),
  :deep(h3),
  :deep(h4) {
    margin: var(--knows-space-4) 0 var(--knows-space-2);
    color: var(--knows-color-primary);
    font-weight: var(--knows-font-weight-semibold);
    line-height: 1.35;
  }
  :deep(h1) { font-size: var(--knows-font-lg); }
  :deep(h2),
  :deep(h3) { font-size: var(--knows-font-md); }
  :deep(p) { margin: var(--knows-space-2) 0; }
  :deep(ul),
  :deep(ol) { margin: var(--knows-space-2) 0; padding-left: var(--knows-space-5); }
  :deep(li) { margin: var(--knows-space-1) 0; }
  :deep(table) {
    width: 100%;
    margin: var(--knows-space-3) 0;
    border-collapse: collapse;
    font-size: var(--knows-font-sm);
  }
  :deep(th),
  :deep(td) {
    padding: var(--knows-space-2) var(--knows-space-3);
    border: 1px solid var(--knows-border-subtle);
    text-align: left;
  }
  :deep(th) { background: var(--knows-surface-subtle); color: var(--knows-text-secondary); }
  :deep(blockquote) {
    margin: var(--knows-space-3) 0;
    padding: var(--knows-space-2) var(--knows-space-3);
    border-left: 3px solid var(--knows-color-primary-border);
    background: var(--knows-color-primary-soft);
    color: var(--knows-text-secondary);
  }
  :deep(code) {
    padding: 1px var(--knows-space-1);
    background: var(--knows-surface-soft);
    border-radius: var(--knows-radius-xs);
    font-family: var(--knows-font-family-mono);
    font-size: var(--knows-font-xs);
  }
  :deep(pre) {
    margin: var(--knows-space-3) 0;
    padding: var(--knows-space-3);
    overflow-x: auto;
    background: var(--knows-surface-soft);
    border-radius: var(--knows-radius-md);
  }
  :deep(pre code) { padding: 0; background: transparent; }
  :deep(a) { color: var(--knows-color-primary); }
}
.stat-block {
  margin-top: var(--knows-space-4);
  padding: var(--knows-space-3) var(--knows-space-4);
  background: var(--knows-surface-muted);
  border-radius: var(--knows-radius-md);
}
.stat-title {
  margin-bottom: var(--knows-space-2);
  font-weight: var(--knows-font-weight-semibold);
  color: var(--knows-text-primary);
}
.stat-row {
  display: flex;
  gap: var(--knows-space-3);
  font-size: var(--knows-font-sm);
  line-height: 1.9;
}
.stat-key {
  flex: none;
  width: 130px;
  color: var(--knows-text-secondary);
}
.stat-value {
  color: var(--knows-text-primary);
  font-variant-numeric: tabular-nums;
}
@media (max-width: 767px) {
  .overview-grid { grid-template-columns: minmax(0, 1fr); }
  .stat-key { width: 108px; }
}
</style>
