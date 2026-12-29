<template>
  <el-dialog
    :model-value="open"
    title="上传简历并分析"
    width="600px"
    class="knows-layer resume-layer-dialog"
    modal-class="knows-layer-overlay"
    append-to-body
    @update:model-value="v => emit('update:open', v)"
  >
    <el-form :model="form" label-width="110px" class="form-grid">
      <div class="form-field form-field--full">
        <el-form-item label="简历文件" required>
          <el-upload
            ref="uploadComponent"
            :auto-upload="false"
            :show-file-list="true"
            :limit="1"
            :on-change="onFileChange"
            accept=".pdf,.docx,.txt,.md"
          >
            <KnowsButton type="primary" icon="upload">选择文件</KnowsButton>
            <template #tip>
              <p class="upload-tip">支持 pdf / docx / txt / md，单文件 ≤ 10MB；扫描件 PDF 无法提取文字，请改用 DOCX</p>
            </template>
          </el-upload>
        </el-form-item>
      </div>
      <div class="form-field">
        <el-form-item label="简历名称">
          <el-input v-model="form.resumeName" placeholder="留空则取文件名" maxlength="100" />
        </el-form-item>
      </div>
      <div class="form-field">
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
          <el-input
            v-model="form.targetJd"
            type="textarea"
            :rows="5"
            placeholder="可选：粘贴目标岗位 JD，分析将额外给出匹配度判断"
          />
        </el-form-item>
      </div>
    </el-form>
    <template #footer>
      <div class="dialog-footer">
        <KnowsButton type="primary" :loading="loading" @click="emit('submit')">上传并分析</KnowsButton>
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
const emit = defineEmits(['update:open', 'submit', 'file-change'])
const { proxy } = getCurrentInstance()

function onFileChange(uploadFile) {
  emit('file-change', uploadFile)
}

defineExpose({ clearFiles: () => proxy.$refs.uploadComponent?.clearFiles?.() })
</script>

<style scoped lang="scss">
.resume-layer-dialog {
  border-radius: var(--knows-dialog-radius);
  :deep(.el-input__wrapper),
  :deep(.el-select__wrapper) {
    min-height: var(--knows-control-h-md);
    border-radius: var(--knows-control-radius);
  }
}
.form-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 0 var(--knows-space-4);
}
.form-field--full { grid-column: 1 / -1; }
.dialog-control { width: 100%; }
.upload-tip {
  margin: var(--knows-space-1) 0 0;
  color: var(--knows-text-tertiary);
  font-size: var(--knows-font-xs);
  line-height: var(--knows-line-height-relaxed);
}
.dialog-footer {
  display: flex;
  justify-content: flex-end;
  gap: var(--knows-space-2);
}
@media (max-width: 767px) {
  .resume-layer-dialog { max-width: calc(100vw - var(--knows-space-6)); }
  .form-grid { grid-template-columns: 1fr; }
}
</style>
