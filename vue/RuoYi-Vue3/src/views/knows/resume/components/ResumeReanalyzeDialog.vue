<template>
  <el-dialog
    :model-value="open"
    title="重新分析简历"
    width="600px"
    class="knows-layer resume-reanalyze-dialog"
    modal-class="knows-layer-overlay"
    append-to-body
    @update:model-value="v => emit('update:open', v)"
  >
    <el-form :model="form" label-width="110px" class="form-grid">
      <div class="form-field form-field--full">
        <el-form-item label="简历">
          <span>{{ form.resumeName }}</span>
        </el-form-item>
      </div>
      <div class="form-field form-field--full">
        <el-form-item label="目标岗位方向">
          <el-select
            v-model="form.targetCareerId"
            placeholder="不指定（通用体检）"
            clearable
            filterable
            class="dialog-control"
            popper-class="knows-layer"
          >
            <el-option v-for="c in careerOptions" :key="c.careerId" :label="c.careerName" :value="c.careerId" />
          </el-select>
        </el-form-item>
      </div>
      <div class="form-field form-field--full">
        <el-form-item label="目标岗位JD">
          <el-input v-model="form.targetJd" type="textarea" :rows="5" placeholder="可选：粘贴目标岗位 JD" />
        </el-form-item>
      </div>
    </el-form>
    <template #footer>
      <div class="dialog-footer">
        <KnowsButton type="primary" :loading="loading" @click="emit('submit')">开始分析</KnowsButton>
        <KnowsButton @click="emit('update:open', false)">取 消</KnowsButton>
      </div>
    </template>
  </el-dialog>
</template>

<script setup>
import KnowsButton from '@/components/KnowsUI/KnowsButton.vue'

defineProps({
  open: { type: Boolean, default: false },
  loading: { type: Boolean, default: false },
  form: { type: Object, required: true },
  careerOptions: { type: Array, default: () => [] }
})
const emit = defineEmits(['update:open', 'submit'])
</script>

<style scoped lang="scss">
.resume-reanalyze-dialog {
  border-radius: var(--knows-dialog-radius);
  :deep(.el-select__wrapper) {
    min-height: var(--knows-control-h-md);
    border-radius: var(--knows-control-radius);
  }
}
.dialog-control { width: 100%; }
.dialog-footer {
  display: flex;
  justify-content: flex-end;
  gap: var(--knows-space-2);
}
@media (max-width: 767px) {
  .resume-reanalyze-dialog { max-width: calc(100vw - var(--knows-space-6)); }
}
</style>
