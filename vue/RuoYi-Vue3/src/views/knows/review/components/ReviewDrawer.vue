<template>
  <el-drawer
    :model-value="visible"
    :title="'面试复盘 · ' + (review.roleName || '')"
    :size="drawerSize"
    class="knows-layer review-drawer"
    modal-class="knows-layer-overlay"
    destroy-on-close
    @update:model-value="(v) => emit('update:visible', v)"
  >
    <div v-if="review.sessionId" v-loading="loading" class="drawer-body">
      <div class="drawer-toolbar">
        <KnowsButton
          v-hasPermi="['knows:word:export']"
          type="primary"
          icon="download"
          :loading="exporting"
          class="knows-touch-target-mobile"
          @click="emit('export')"
        >导出Word</KnowsButton>
      </div>

      <div class="overview-grid">
        <div class="overview-item"><span class="overview-label">面试官</span><span class="overview-value">{{ review.roleName || '-' }}</span></div>
        <div class="overview-item"><span class="overview-label">职业</span><span class="overview-value">{{ review.careerName || '-' }}</span></div>
        <div class="overview-item"><span class="overview-label">难度</span><span class="overview-value">{{ review.difficultyLevel != null ? 'Lv.' + review.difficultyLevel : '-' }}</span></div>
        <div class="overview-item"><span class="overview-label">状态</span><span class="overview-value">{{ statusText(review.status) }}</span></div>
        <div class="overview-item"><span class="overview-label">面试类型</span><span class="overview-value">{{ typeText(review.interviewType) }}</span></div>
        <div class="overview-item"><span class="overview-label">总轮数</span><span class="overview-value">{{ review.totalRounds ?? '-' }}</span></div>
        <div class="overview-item"><span class="overview-label">总分</span><span class="overview-value num stat-strong">{{ review.scoreTotal ?? '-' }}</span></div>
        <div class="overview-item"><span class="overview-label">开始时间</span><span class="overview-value">{{ review.startedAt || '-' }}</span></div>
        <div class="overview-item"><span class="overview-label">结束时间</span><span class="overview-value">{{ review.endedAt || '-' }}</span></div>
      </div>

      <!-- 综合评价：异步总结三态（生成中 / 失败可重试 / 完成或无需） -->
      <div v-if="review.summarizeStatus === 'RUNNING'" class="eval-box eval-pending">
        <div class="eval-title">综合评价</div>
        <div class="eval-loading">
          <KnowsIcon name="loading" :size="16" class="knows-spin" />
          <span>综合评价生成中…（面试已结束，正在异步分析整场对话）</span>
        </div>
      </div>
      <div v-else-if="review.summarizeStatus === 'FAILED' && !review.evaluation" class="eval-box eval-failed">
        <div class="eval-title">综合评价</div>
        <div class="eval-fail-row">
          <span>综合评价生成失败，不影响查看下方打分问答，可稍后重试。</span>
          <KnowsButton
            v-hasPermi="['knows:session:end']"
            type="text"
            size="sm"
            :loading="retrying"
            @click="emit('retry')"
          >重新生成</KnowsButton>
        </div>
      </div>
      <div v-else-if="review.evaluation" class="eval-box">
        <div class="eval-title">综合评价</div>
        <div class="eval-content">{{ review.evaluation }}</div>
      </div>

      <!-- 全量问答时间线 -->
      <div class="review-timeline">
        <div
          v-for="(msg, idx) in review.messages"
          :key="idx"
          class="msg-item"
          :class="msg.sender === 'u' ? 'msg-user' : 'msg-ai'"
        >
          <div class="msg-head">
            <span class="msg-name">{{ msg.sender === 'u' ? '我' : review.roleName || 'AI面试官' }}</span>
            <span class="msg-round">第{{ msg.roundNum }}轮</span>
            <span class="msg-time">{{ msg.createdAt }}</span>
          </div>
          <div class="msg-content">{{ msg.content }}</div>
          <div
            v-if="msg.sender === 'a' && (msg.questionScore != null || msg.suggestion)"
            class="msg-score"
          >
            <span v-if="msg.questionScore != null" class="score">本题评分：{{ msg.questionScore }}</span>
            <span v-if="msg.suggestion" class="suggestion">建议：{{ msg.suggestion }}</span>
          </div>
        </div>
        <KnowsEmpty v-if="!review.messages || !review.messages.length" icon="file-text" description="暂无问答记录" />
      </div>
    </div>
  </el-drawer>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import KnowsButton from '@/components/KnowsUI/KnowsButton.vue'
import KnowsEmpty from '@/components/KnowsUI/KnowsEmpty.vue'
import KnowsIcon from '@/components/KnowsIcon/index.vue'

defineOptions({ name: 'ReviewDrawer' })

const props = defineProps({
  visible: { type: Boolean, default: false },
  review: { type: Object, default: () => ({}) },
  loading: { type: Boolean, default: false },
  exporting: { type: Boolean, default: false },
  retrying: { type: Boolean, default: false },
  statusText: { type: Function, required: true },
  typeText: { type: Function, required: true }
})
const emit = defineEmits(['update:visible', 'export', 'retry'])

const isMobile = ref(false)
const syncViewport = () => { isMobile.value = typeof window !== 'undefined' && window.innerWidth < 768 }
const drawerSize = computed(() => (isMobile.value ? '100%' : 'clamp(360px, 52vw, 720px)'))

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
  font-variant-numeric: tabular-nums;
}
.stat-strong {
  font-size: var(--knows-font-xl);
  font-weight: var(--knows-font-weight-semibold);
  color: var(--knows-color-primary);
}
.eval-box {
  margin-top: var(--knows-space-4);
  padding: var(--knows-space-3) var(--knows-space-4);
  background: var(--knows-surface-muted);
  border-radius: var(--knows-radius-md);
}
.eval-title {
  margin-bottom: var(--knows-space-2);
  font-weight: var(--knows-font-weight-semibold);
  color: var(--knows-text-primary);
}
.eval-content {
  line-height: var(--knows-line-height-relaxed);
  color: var(--knows-text-regular);
  white-space: pre-wrap;
}
.eval-pending {
  background: var(--knows-color-primary-soft);
}
.eval-loading {
  display: flex;
  align-items: center;
  gap: var(--knows-space-2);
  color: var(--knows-text-secondary);
  line-height: var(--knows-line-height-relaxed);
}
.eval-failed {
  background: var(--knows-color-accent-soft);
}
.eval-fail-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: var(--knows-space-3);
  color: var(--knows-text-regular);
  line-height: var(--knows-line-height-relaxed);
}
.review-timeline {
  margin-top: var(--knows-space-4);
  padding: var(--knows-space-1) 0;
}
.msg-item {
  margin-bottom: var(--knows-space-3);
}
.msg-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--knows-space-2);
  margin-bottom: var(--knows-space-1);
}
.msg-name {
  font-weight: var(--knows-font-weight-semibold);
  font-size: var(--knows-font-sm);
  color: var(--knows-text-primary);
}
.msg-round,
.msg-time {
  font-size: var(--knows-font-xs);
  color: var(--knows-text-tertiary);
}
.msg-content {
  padding: var(--knows-space-3);
  border-radius: var(--knows-radius-md);
  line-height: var(--knows-line-height-relaxed);
  white-space: pre-wrap;
  word-break: break-word;
}
.msg-user .msg-content {
  background: var(--knows-color-primary-soft);
  border: 1px solid var(--knows-color-primary-border);
}
.msg-ai .msg-content {
  background: var(--knows-surface);
  border: 1px solid var(--knows-border-subtle);
}
.msg-score {
  margin-top: var(--knows-space-1);
  font-size: var(--knows-font-xs);
  line-height: 1.8;
}
.msg-score .score {
  color: var(--knows-color-primary);
  margin-right: var(--knows-space-3);
  font-variant-numeric: tabular-nums;
}
.msg-score .suggestion {
  color: var(--knows-text-tertiary);
}
@media (max-width: 767px) {
  .overview-grid { grid-template-columns: minmax(0, 1fr); }
}
</style>
