<template>
  <el-drawer
    :model-value="visible"
    :title="'简历分析 · ' + (detail.resumeName || '')"
    :size="drawerSize"
    class="knows-layer resume-report-drawer"
    modal-class="knows-layer-overlay"
    destroy-on-close
    @update:model-value="v => emit('update:visible', v)"
  >
    <div v-loading="loading" class="drawer-body">
      <div class="drawer-toolbar">
        <KnowsButton
          plain
          icon="download"
          class="knows-touch-target-mobile"
          v-hasPermi="['knows:resume:query']"
          @click="emit('download', detail)"
        >下载原文件</KnowsButton>
        <KnowsButton
          plain
          icon="refresh"
          class="knows-touch-target-mobile"
          v-hasPermi="['knows:resume:analyze']"
          @click="emit('reanalyze', detail)"
        >重新分析</KnowsButton>
        <KnowsButton
          type="primary"
          icon="nav-interview"
          :disabled="detail.analysisStatus !== '1'"
          class="knows-touch-target-mobile"
          v-hasPermi="['knows:session:create']"
          @click="emit('start-interview')"
        >用这份简历开始面试</KnowsButton>
      </div>

      <el-descriptions :column="2" border size="small">
        <el-descriptions-item label="原文件">{{ detail.fileName || '-' }}</el-descriptions-item>
        <el-descriptions-item label="文件类型">{{ (detail.fileType || '-').toUpperCase() }}</el-descriptions-item>
        <el-descriptions-item label="文件大小">{{ formatSize(detail.fileSize) }}</el-descriptions-item>
        <el-descriptions-item label="解析字数">{{ detail.textLength ?? '-' }}</el-descriptions-item>
        <el-descriptions-item label="目标方向">{{ detail.targetCareerName || '未指定' }}</el-descriptions-item>
        <el-descriptions-item label="综合评分">
          <span v-if="detail.score != null" class="score-text num-cell">{{ detail.score }}</span>
          <span v-else>-</span>
        </el-descriptions-item>
      </el-descriptions>

      <div v-if="splitTags(detail.skillTags).length" class="tag-row">
        <span class="tag-label">技能标签</span>
        <KnowsChip v-for="tag in splitTags(detail.skillTags)" :key="tag" tone="primary" size="sm" class="tag-item">
          {{ tag }}
        </KnowsChip>
      </div>

      <!-- 分析三态 -->
      <div v-if="detail.analysisStatus === '0'" class="report-box report-pending">
        <div class="report-title">简历体检报告</div>
        <div class="report-loading">
          <KnowsIcon name="loading" :size="16" class="knows-spin" />
          <span>AI 正在分析简历…（通常 20~60 秒，可关闭抽屉稍后回来看）</span>
        </div>
      </div>
      <div v-else-if="detail.analysisStatus === '2'" class="report-box report-failed">
        <div class="report-title">简历体检报告</div>
        <div class="report-fail-row">
          <span>生成失败：{{ latestError || 'AI 服务异常' }}</span>
          <KnowsButton type="primary" link :loading="retrying" @click="emit('retry')">重新生成</KnowsButton>
        </div>
      </div>
      <div v-else-if="detail.report" class="report-box">
        <div class="report-title">简历体检报告</div>
        <div class="markdown-body" v-html="renderedReport"></div>
      </div>

      <el-collapse v-if="detail.rawText" class="raw-collapse">
        <el-collapse-item title="查看解析原文" name="raw">
          <div class="raw-text">{{ detail.rawText }}</div>
        </el-collapse-item>
      </el-collapse>
    </div>
  </el-drawer>
</template>

<script setup>
import { ref, computed, onMounted, onBeforeUnmount } from 'vue'
import KnowsButton from '@/components/KnowsUI/KnowsButton.vue'
import KnowsChip from '@/components/KnowsUI/KnowsChip.vue'
import KnowsIcon from '@/components/KnowsIcon/index.vue'

defineProps({
  visible: { type: Boolean, default: false },
  loading: { type: Boolean, default: false },
  detail: { type: Object, default: () => ({}) },
  retrying: { type: Boolean, default: false },
  renderedReport: { type: String, default: '' },
  latestError: { type: String, default: '' },
  splitTags: { type: Function, required: true },
  formatSize: { type: Function, required: true }
})
const emit = defineEmits(['update:visible', 'download', 'reanalyze', 'start-interview', 'retry'])

const isMobile = ref(false)
const syncViewport = () => { isMobile.value = typeof window !== 'undefined' && window.innerWidth < 768 }
const drawerSize = computed(() => (isMobile.value ? '100%' : 'clamp(360px, 58vw, 760px)'))

onMounted(() => {
  syncViewport()
  if (typeof window !== 'undefined') window.addEventListener('resize', syncViewport)
})
onBeforeUnmount(() => {
  if (typeof window !== 'undefined') window.removeEventListener('resize', syncViewport)
})
</script>

<style scoped lang="scss">
.resume-report-drawer {
  border-radius: var(--knows-drawer-radius) 0 0 var(--knows-drawer-radius);
}
.drawer-toolbar {
  display: flex;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: var(--knows-space-2);
  margin-bottom: var(--knows-space-3);
}
.score-text {
  color: var(--knows-color-primary);
  font-weight: var(--knows-font-weight-semibold);
}
.num-cell { font-variant-numeric: tabular-nums; }
.tag-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--knows-space-2);
  margin-top: var(--knows-space-4);
}
.tag-label {
  color: var(--knows-text-primary);
  font-weight: var(--knows-font-weight-semibold);
  font-size: var(--knows-font-sm);
}
.report-box {
  margin-top: var(--knows-space-4);
  padding: var(--knows-space-4);
  background: var(--knows-surface-muted);
  border-radius: var(--knows-radius-md);
}
.report-title {
  margin-bottom: var(--knows-space-2);
  color: var(--knows-text-primary);
  font-weight: var(--knows-font-weight-semibold);
}
.report-pending { background: var(--knows-color-primary-soft); }
.report-loading {
  display: flex;
  align-items: center;
  gap: var(--knows-space-2);
  color: var(--knows-text-secondary);
  line-height: var(--knows-line-height-relaxed);
}
.report-failed { background: var(--knows-color-accent-soft); }
.report-fail-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--knows-space-3);
  color: var(--knows-text-secondary);
  line-height: var(--knows-line-height-relaxed);
}
.markdown-body {
  color: var(--knows-text-primary);
  line-height: var(--knows-line-height-relaxed);
  word-break: break-word;
  :deep(h1), :deep(h2) {
    margin: var(--knows-space-4) 0 var(--knows-space-2);
    color: var(--knows-color-primary);
    font-size: var(--knows-font-md);
  }
  :deep(h3) {
    margin: var(--knows-space-3) 0 var(--knows-space-1);
    font-size: var(--knows-font-base);
  }
  :deep(p) { margin: var(--knows-space-2) 0; }
  :deep(ul), :deep(ol) {
    margin: var(--knows-space-2) 0;
    padding-left: var(--knows-space-5);
  }
  :deep(li) { margin: var(--knows-space-1) 0; }
  :deep(strong) { color: var(--knows-text-primary); }
  :deep(code) {
    padding: 1px var(--knows-space-1);
    background: var(--knows-surface-muted);
    border-radius: var(--knows-radius-xs);
    font-size: var(--knows-font-xs);
  }
}
.raw-collapse { margin-top: var(--knows-space-4); }
.raw-text {
  max-height: 320px;
  overflow: auto;
  color: var(--knows-text-secondary);
  font-size: var(--knows-font-xs);
  line-height: var(--knows-line-height-relaxed);
  white-space: pre-wrap;
  word-break: break-word;
}
@media (max-width: 767px) {
  .resume-report-drawer { border-radius: 0; }
  .drawer-toolbar { justify-content: flex-start; }
}
</style>
