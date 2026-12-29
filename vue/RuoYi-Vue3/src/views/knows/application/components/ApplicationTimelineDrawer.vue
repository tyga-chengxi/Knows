<template>
  <el-drawer
    :model-value="visible"
    :title="'投递进度 · ' + (current.companyName || '')"
    :size="drawerSize"
    class="knows-layer application-timeline-drawer"
    modal-class="knows-layer-overlay"
    destroy-on-close
    @update:model-value="v => emit('update:visible', v)"
  >
    <div v-loading="loading" class="timeline-body">
      <el-descriptions :column="2" border size="small">
        <el-descriptions-item label="岗位">{{ current.positionName || '-' }}</el-descriptions-item>
        <el-descriptions-item label="城市">{{ current.city || '-' }}</el-descriptions-item>
        <el-descriptions-item label="渠道">{{ channelLabel(current.channel) }}</el-descriptions-item>
        <el-descriptions-item label="当前进度">{{ statusLabel(current.status) }}</el-descriptions-item>
        <el-descriptions-item label="投递日期">{{ current.applyDate || '-' }}</el-descriptions-item>
        <el-descriptions-item label="跟进日期">{{ current.nextDate || '-' }}</el-descriptions-item>
      </el-descriptions>

      <div class="note-row">
        <el-input
          :model-value="note"
          placeholder="补记一条进度备注，如：9/20 一面（技术面）"
          maxlength="500"
          @update:model-value="v => emit('update:note', v)"
          @keyup.enter="emit('submit-note')"
        />
        <KnowsButton type="primary" :loading="noteLoading" @click="emit('submit-note')">补记</KnowsButton>
      </div>

      <el-timeline class="progress-timeline">
        <el-timeline-item
          v-for="ev in events"
          :key="ev.eventId"
          :timestamp="ev.eventDate || (ev.createTime || '').slice(0, 10)"
          placement="top"
          :type="eventType(ev)"
        >
          <div class="ev-title">
            <template v-if="ev.toStatus">
              状态更新：{{ ev.fromStatus ? statusLabel(ev.fromStatus) : '新建' }} → <b>{{ statusLabel(ev.toStatus) }}</b>
            </template>
            <template v-else>进度备注</template>
          </div>
          <div v-if="ev.note" class="ev-note">{{ ev.note }}</div>
          <div class="ev-time">{{ ev.createTime }}</div>
        </el-timeline-item>
        <KnowsEmpty v-if="!events.length" icon="history" description="暂无进度记录" />
      </el-timeline>
    </div>
  </el-drawer>
</template>

<script setup>
import { ref, computed, onMounted, onBeforeUnmount } from 'vue'
import KnowsButton from '@/components/KnowsUI/KnowsButton.vue'
import KnowsEmpty from '@/components/KnowsUI/KnowsEmpty.vue'

defineProps({
  visible: { type: Boolean, default: false },
  loading: { type: Boolean, default: false },
  current: { type: Object, default: () => ({}) },
  events: { type: Array, default: () => [] },
  note: { type: String, default: '' },
  noteLoading: { type: Boolean, default: false },
  statusLabel: { type: Function, required: true },
  channelLabel: { type: Function, required: true },
  eventType: { type: Function, required: true }
})
const emit = defineEmits(['update:visible', 'update:note', 'submit-note'])

const isMobile = ref(false)
const syncViewport = () => { isMobile.value = typeof window !== 'undefined' && window.innerWidth < 768 }
const drawerSize = computed(() => (isMobile.value ? '100%' : 'clamp(360px, 42vw, 640px)'))

onMounted(() => {
  syncViewport()
  if (typeof window !== 'undefined') window.addEventListener('resize', syncViewport)
})
onBeforeUnmount(() => {
  if (typeof window !== 'undefined') window.removeEventListener('resize', syncViewport)
})
</script>

<style scoped lang="scss">
.application-timeline-drawer {
  border-radius: var(--knows-drawer-radius) 0 0 var(--knows-drawer-radius);
}
.note-row {
  display: flex;
  gap: var(--knows-space-2);
  margin: var(--knows-space-4) 0 var(--knows-space-1);
}
.progress-timeline {
  margin-top: var(--knows-space-4);
  padding-left: var(--knows-space-1);
}
.ev-title {
  color: var(--knows-text-primary);
  font-size: var(--knows-font-sm);
}
.ev-note {
  margin-top: var(--knows-space-1);
  color: var(--knows-text-secondary);
  font-size: var(--knows-font-sm);
  line-height: var(--knows-line-height-relaxed);
}
.ev-time {
  margin-top: 2px;
  color: var(--knows-text-tertiary);
  font-size: var(--knows-font-xs);
  font-variant-numeric: tabular-nums;
}
@media (max-width: 767px) {
  .application-timeline-drawer { border-radius: 0; }
  .note-row { flex-direction: column; }
}
</style>
