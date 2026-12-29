<template>
  <el-form
    v-show="showSearch"
    ref="queryRef"
    :model="queryParams"
    :inline="true"
    label-width="80px"
    class="knows-ui-filter-bar resume-filter"
    @submit.prevent
  >
    <el-form-item label="简历名称" prop="resumeName">
      <el-input
        v-model="queryParams.resumeName"
        class="field-name"
        placeholder="请输入简历名称"
        clearable
        @keyup.enter="emit('query')"
      />
    </el-form-item>
    <el-form-item label="分析状态" prop="analysisStatus">
      <el-select
        v-model="queryParams.analysisStatus"
        placeholder="全部"
        clearable
        class="field-status"
        popper-class="knows-layer"
      >
        <el-option v-for="dict in knows_analysis_status" :key="dict.value" :label="dict.label" :value="dict.value" />
      </el-select>
    </el-form-item>
    <el-form-item class="filter-actions">
      <KnowsButton icon="search" @click="emit('query')">搜索</KnowsButton>
      <KnowsButton icon="refresh" @click="onReset">重置</KnowsButton>
    </el-form-item>
  </el-form>
</template>

<script setup>
import KnowsButton from '@/components/KnowsUI/KnowsButton.vue'

defineProps({
  queryParams: { type: Object, required: true },
  showSearch: { type: Boolean, default: true },
  knows_analysis_status: { type: Array, default: () => [] }
})
const emit = defineEmits(['query', 'reset'])
const { proxy } = getCurrentInstance()

function onReset() {
  proxy.resetForm('queryRef')
  emit('reset')
}

defineExpose({ resetForm: () => proxy.resetForm('queryRef') })
</script>

<style scoped lang="scss">
.resume-filter {
  gap: var(--knows-space-3);
  padding: var(--knows-space-4);
  margin-bottom: var(--knows-space-3);
  :deep(.el-form-item) {
    margin-right: 0;
    margin-bottom: 0;
  }
  :deep(.el-input__wrapper),
  :deep(.el-select__wrapper) {
    min-height: var(--knows-control-h-md);
    border-radius: var(--knows-control-radius);
  }
}
.field-name { width: 200px; }
.field-status { width: 140px; }
.filter-actions {
  display: flex;
  gap: var(--knows-space-2);
}
@media (max-width: 767px) {
  .resume-filter {
    flex-direction: column;
    align-items: stretch;
    :deep(.el-form-item) {
      display: flex;
      margin-bottom: var(--knows-space-2);
    }
    :deep(.el-form-item__label) { flex: none; }
    :deep(.el-form-item__content) { flex: 1; min-width: 0; }
    .field-name, .field-status { width: 100%; }
  }
}
</style>
