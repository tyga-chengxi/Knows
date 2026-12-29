<template>
  <el-form
    v-show="showSearch"
    ref="queryRef"
    :model="queryParams"
    :inline="true"
    label-width="80px"
    class="knows-ui-filter-bar application-filter"
    @submit.prevent
  >
    <el-form-item label="公司名称" prop="companyName">
      <el-input
        v-model="queryParams.companyName"
        class="field-company"
        placeholder="请输入公司名称"
        clearable
        @keyup.enter="emit('query')"
      />
    </el-form-item>
    <el-form-item label="岗位" prop="positionName">
      <el-input
        v-model="queryParams.positionName"
        class="field-position"
        placeholder="请输入岗位"
        clearable
        @keyup.enter="emit('query')"
      />
    </el-form-item>
    <el-form-item label="进度" prop="status">
      <el-select v-model="queryParams.status" placeholder="全部" clearable class="field-select" popper-class="knows-layer">
        <el-option v-for="dict in knows_apply_status" :key="dict.value" :label="dict.label" :value="dict.value" />
      </el-select>
    </el-form-item>
    <el-form-item label="渠道" prop="channel">
      <el-select v-model="queryParams.channel" placeholder="全部" clearable class="field-select" popper-class="knows-layer">
        <el-option v-for="dict in knows_apply_channel" :key="dict.value" :label="dict.label" :value="dict.value" />
      </el-select>
    </el-form-item>
    <el-form-item label="投递日期">
      <el-date-picker
        :model-value="dateRange"
        type="daterange"
        value-format="YYYY-MM-DD"
        range-separator="至"
        start-placeholder="开始日期"
        end-placeholder="结束日期"
        class="field-date"
        popper-class="knows-layer"
        @update:model-value="v => emit('update:dateRange', v)"
      />
    </el-form-item>
    <el-form-item class="filter-actions">
      <KnowsButton icon="search" @click="emit('query')">搜索</KnowsButton>
      <KnowsButton @click="onReset">重置</KnowsButton>
    </el-form-item>
  </el-form>
</template>

<script setup>
import KnowsButton from '@/components/KnowsUI/KnowsButton.vue'

const props = defineProps({
  queryParams: { type: Object, required: true },
  dateRange: { type: Array, required: true },
  showSearch: { type: Boolean, default: true },
  knows_apply_status: { type: Array, default: () => [] },
  knows_apply_channel: { type: Array, default: () => [] }
})
const emit = defineEmits(['query', 'reset', 'update:dateRange'])
const { proxy } = getCurrentInstance()

function onReset() {
  proxy.resetForm('queryRef')
  emit('reset')
}

defineExpose({ resetForm: () => proxy.resetForm('queryRef') })
</script>

<style scoped lang="scss">
.application-filter {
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
.field-company { width: 180px; }
.field-position { width: 160px; }
.field-select { width: 130px; }
.field-date { width: 240px; }
.filter-actions {
  display: flex;
  gap: var(--knows-space-2);
}
@media (max-width: 767px) {
  .application-filter {
    flex-direction: column;
    align-items: stretch;
    :deep(.el-form-item) {
      display: flex;
      margin-bottom: var(--knows-space-2);
    }
    :deep(.el-form-item__label) { flex: none; }
    :deep(.el-form-item__content) { flex: 1; min-width: 0; }
    .field-company, .field-position, .field-select, .field-date { width: 100%; }
  }
}
</style>
