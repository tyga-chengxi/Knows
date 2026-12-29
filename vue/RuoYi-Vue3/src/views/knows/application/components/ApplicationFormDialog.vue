<template>
  <el-dialog
    :model-value="open"
    :title="title"
    width="760px"
    class="knows-layer application-form-dialog"
    modal-class="knows-layer-overlay"
    append-to-body
    @update:model-value="v => emit('update:open', v)"
  >
    <el-form ref="applicationForm" :model="form" :rules="rules" label-width="100px" class="form-grid">
      <div class="form-field">
        <el-form-item label="公司名称" prop="companyName">
          <el-input v-model="form.companyName" placeholder="请输入公司名称" maxlength="100" />
        </el-form-item>
      </div>
      <div class="form-field">
        <el-form-item label="投递岗位" prop="positionName">
          <el-input v-model="form.positionName" placeholder="如：Java后端开发" maxlength="100" />
        </el-form-item>
      </div>
      <div class="form-field">
        <el-form-item label="工作城市" prop="city">
          <el-input v-model="form.city" placeholder="如：北京" maxlength="50" />
        </el-form-item>
      </div>
      <div class="form-field">
        <el-form-item label="薪资范围" prop="salaryRange">
          <el-input v-model="form.salaryRange" placeholder="如：20k-30k" maxlength="50" />
        </el-form-item>
      </div>
      <div class="form-field">
        <el-form-item label="投递渠道" prop="channel">
          <el-select v-model="form.channel" placeholder="请选择渠道" class="dialog-control" popper-class="knows-layer">
            <el-option v-for="dict in knows_apply_channel" :key="dict.value" :label="dict.label" :value="dict.value" />
          </el-select>
        </el-form-item>
      </div>
      <div class="form-field">
        <el-form-item label="进度状态" prop="status">
          <el-select v-model="form.status" placeholder="请选择进度" class="dialog-control" popper-class="knows-layer">
            <el-option v-for="dict in knows_apply_status" :key="dict.value" :label="dict.label" :value="dict.value" />
          </el-select>
        </el-form-item>
      </div>
      <div class="form-field">
        <el-form-item label="投递日期" prop="applyDate">
          <el-date-picker
            v-model="form.applyDate"
            type="date"
            value-format="YYYY-MM-DD"
            placeholder="选择日期"
            class="dialog-control"
            popper-class="knows-layer"
          />
        </el-form-item>
      </div>
      <div class="form-field">
        <el-form-item label="关联简历" prop="resumeId">
          <el-select
            v-model="form.resumeId"
            placeholder="不关联"
            clearable
            filterable
            class="dialog-control"
            popper-class="knows-layer"
          >
            <el-option v-for="r in resumeOptions" :key="r.resumeId" :label="r.resumeName" :value="r.resumeId" />
          </el-select>
        </el-form-item>
      </div>
      <div class="form-field">
        <el-form-item label="下一步" prop="nextAction">
          <el-input v-model="form.nextAction" placeholder="如：准备二面（项目深挖）" maxlength="200" />
        </el-form-item>
      </div>
      <div class="form-field">
        <el-form-item label="跟进日期" prop="nextDate">
          <el-date-picker
            v-model="form.nextDate"
            type="date"
            value-format="YYYY-MM-DD"
            placeholder="选择日期"
            class="dialog-control"
            popper-class="knows-layer"
          />
        </el-form-item>
      </div>
      <div class="form-field form-field--full">
        <el-form-item label="岗位链接" prop="jobLink">
          <el-input v-model="form.jobLink" placeholder="岗位原始链接（选填）" maxlength="500" />
        </el-form-item>
      </div>
      <div class="form-field form-field--full">
        <el-form-item label="岗位JD" prop="jdText">
          <el-input v-model="form.jdText" type="textarea" :rows="4" placeholder="粘贴 JD，便于复盘时对照（选填）" />
        </el-form-item>
      </div>
      <div class="form-field form-field--full">
        <el-form-item label="备注" prop="remark">
          <el-input v-model="form.remark" type="textarea" :rows="2" placeholder="选填" maxlength="500" />
        </el-form-item>
      </div>
      <div v-if="form.applicationId" class="form-field form-field--full">
        <el-form-item label="变更备注">
          <el-input v-model="form.eventNote" placeholder="选填：本次进度变更的说明，会记入时间线" maxlength="500" />
        </el-form-item>
      </div>
    </el-form>
    <template #footer>
      <div class="dialog-footer">
        <KnowsButton type="primary" :loading="submitting" @click="emit('submit')">确 定</KnowsButton>
        <KnowsButton @click="emit('cancel')">取 消</KnowsButton>
      </div>
    </template>
  </el-dialog>
</template>

<script setup>
import KnowsButton from '@/components/KnowsUI/KnowsButton.vue'

defineProps({
  open: { type: Boolean, default: false },
  title: { type: String, default: '' },
  form: { type: Object, required: true },
  rules: { type: Object, required: true },
  submitting: { type: Boolean, default: false },
  resumeOptions: { type: Array, default: () => [] },
  knows_apply_channel: { type: Array, default: () => [] },
  knows_apply_status: { type: Array, default: () => [] }
})
const emit = defineEmits(['update:open', 'submit', 'cancel'])
const { proxy } = getCurrentInstance()

defineExpose({
  validate: (callback) => proxy.$refs.applicationForm.validate(callback),
  clearValidate: () => proxy.$refs.applicationForm?.clearValidate?.()
})
</script>

<style scoped lang="scss">
.application-form-dialog {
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
  gap: 0 var(--knows-space-5);
}
.form-field--full { grid-column: 1 / -1; }
.dialog-control { width: 100%; }
.dialog-footer {
  display: flex;
  justify-content: flex-end;
  gap: var(--knows-space-2);
}
@media (max-width: 767px) {
  .application-form-dialog { max-width: calc(100vw - var(--knows-space-6)); }
  .form-grid { grid-template-columns: 1fr; }
}
</style>
