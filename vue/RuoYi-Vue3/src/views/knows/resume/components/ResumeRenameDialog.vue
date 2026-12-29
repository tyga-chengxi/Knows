<template>
  <el-dialog
    :model-value="open"
    title="重命名简历"
    width="460px"
    class="knows-layer resume-rename-dialog"
    modal-class="knows-layer-overlay"
    append-to-body
    @update:model-value="v => emit('update:open', v)"
  >
    <el-form :model="form" label-width="90px">
      <el-form-item label="简历名称">
        <el-input v-model="form.resumeName" maxlength="100" show-word-limit />
      </el-form-item>
    </el-form>
    <template #footer>
      <div class="dialog-footer">
        <KnowsButton type="primary" :loading="loading" @click="emit('submit')">确 定</KnowsButton>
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
  form: { type: Object, required: true }
})
const emit = defineEmits(['update:open', 'submit'])
</script>

<style scoped lang="scss">
.resume-rename-dialog {
  border-radius: var(--knows-dialog-radius);
  :deep(.el-input__wrapper) {
    min-height: var(--knows-control-h-md);
    border-radius: var(--knows-control-radius);
  }
}
.dialog-footer {
  display: flex;
  justify-content: flex-end;
  gap: var(--knows-space-2);
}
@media (max-width: 767px) {
  .resume-rename-dialog { max-width: calc(100vw - var(--knows-space-6)); }
}
</style>
