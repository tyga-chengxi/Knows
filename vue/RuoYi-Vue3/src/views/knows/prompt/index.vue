<template>
  <div class="app-container knows-page knows-admin-surface prompt-page">
    <KnowsPageHeader title="提示词模板" />
    <KnowsCard padding="md" class="knows-ui-admin-table">
    <el-form :inline="true">
      <el-form-item label="选择职业">
        <el-select
          v-model="selectedCareerId"
          placeholder="请选择职业"
          clearable
          popper-class="knows-admin-layer"
          style="width: 240px"
          filterable
          @change="handleCareerChange"
        >
          <el-option v-for="c in careerOptions" :key="c.careerId" :label="c.careerName" :value="c.careerId" />
        </el-select>
      </el-form-item>
      <el-form-item>
        <KnowsButton type="primary" plain icon="plus" :disabled="!selectedCareerId" @click="handleAdd" v-hasPermi="['knows:prompt:add']">新增模板</KnowsButton>
      </el-form-item>
      <el-form-item>
        <el-tooltip content="每个职业可配置 1~5 五个难度等级的独立系统提示词，支持内置变量 {careerName} {difficultyLevel} {pressureMode} {followupFrequency} {interviewerName}" placement="top">
          <KnowsIcon name="info" :size="16" class="prompt-hint-icon" />
        </el-tooltip>
      </el-form-item>
    </el-form>

    <el-table
      v-loading="loading"
      :data="templateList"
      :empty-text="selectedCareerId ? '该职业暂无模板，点击「新增模板」按难度配置' : '请先选择职业'"
    >
      <el-table-column label="难度" prop="difficultyLevel" width="110" align="center">
        <template #default="scope">
          <KnowsChip size="sm" :tone="difficultyTone(scope.row.difficultyLevel)">Lv.{{ scope.row.difficultyLevel }}</KnowsChip>
        </template>
      </el-table-column>
      <el-table-column label="系统提示词" min-width="320">
        <template #default="scope">
          <el-tooltip :content="scope.row.systemPrompt" placement="top" :show-after="500">
            <span class="prompt-preview">{{ scope.row.systemPrompt || '-' }}</span>
          </el-tooltip>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="80" align="center">
        <template #default="scope">
          <el-switch
            v-model="scope.row.status"
            active-value="0"
            inactive-value="1"
            @change="handleStatusChange(scope.row)"
          />
        </template>
      </el-table-column>
      <el-table-column label="操作" align="center" width="160" class-name="small-padding fixed-width">
        <template #default="scope">
          <el-tooltip content="修改" placement="top">
            <KnowsButton type="text" size="sm" icon="edit" aria-label="修改" @click="handleUpdate(scope.row)" v-hasPermi="['knows:prompt:edit']" />
          </el-tooltip>
          <el-tooltip content="删除" placement="top">
            <KnowsButton type="text" size="sm" icon="trash" aria-label="删除" @click="handleDelete(scope.row)" v-hasPermi="['knows:prompt:remove']" />
          </el-tooltip>
        </template>
      </el-table-column>
    </el-table>
    </KnowsCard>

    <el-dialog :title="title" v-model="open" width="720px" append-to-body class="knows-admin-layer" modal-class="knows-admin-layer-overlay">
      <el-form ref="promptRef" :model="form" :rules="rules" label-width="100px">
        <el-row :gutter="20">
          <el-col :span="12">
            <el-form-item label="难度等级" prop="difficultyLevel">
              <el-select v-model="form.difficultyLevel" placeholder="1~5" popper-class="knows-admin-layer" style="width: 100%">
                <el-option v-for="n in 5" :key="n" :label="'Lv.' + n" :value="n" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="状态" prop="status">
              <el-radio-group v-model="form.status">
                <el-radio v-for="dict in sys_normal_disable" :key="dict.value" :value="dict.value">{{ dict.label }}</el-radio>
              </el-radio-group>
            </el-form-item>
          </el-col>
        </el-row>
        <el-form-item label="系统提示词" prop="systemPrompt">
          <el-input
            v-model="form.systemPrompt"
            type="textarea"
            :rows="12"
            placeholder="请编写该职业该难度下的面试官系统提示词，支持变量：{careerName} {difficultyLevel} {pressureMode} {followupFrequency} {interviewerName}"
            maxlength="65535"
            show-word-limit
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <div class="dialog-footer">
          <el-button type="primary" @click="submitForm">确 定</el-button>
          <el-button @click="cancel">取 消</el-button>
        </div>
      </template>
    </el-dialog>
  </div>
</template>

<script setup name="KnowsPrompt">
import { listPromptByCareer, getPrompt, addPrompt, updatePrompt, delPrompt } from "@/api/knows/prompt"
import { listAvailableCareers } from "@/api/knows/career"
import KnowsPageHeader from '@/components/KnowsUI/KnowsPageHeader.vue'
import KnowsCard from '@/components/KnowsUI/KnowsCard.vue'
import KnowsChip from '@/components/KnowsUI/KnowsChip.vue'
import KnowsButton from '@/components/KnowsUI/KnowsButton.vue'
import KnowsIcon from '@/components/KnowsIcon/index.vue'
import { knowsConfirm, knowsMessage, KNOWS_ADMIN_LAYER } from '@/knows-core/feedback'

const { proxy } = getCurrentInstance()
const { sys_normal_disable } = useDict("sys_normal_disable")

const careerOptions = ref([])
const selectedCareerId = ref(undefined)
const templateList = ref([])
const open = ref(false)
const loading = ref(false)
const title = ref("")

const data = reactive({
  form: {},
  rules: {
    difficultyLevel: [{ required: true, message: "请选择难度等级", trigger: "change" }],
    systemPrompt: [{ required: true, message: "系统提示词不能为空", trigger: "blur" }]
  }
})

const { form, rules } = toRefs(data)

/** 加载职业下拉 */
function loadCareers() {
  listAvailableCareers().then(res => {
    careerOptions.value = res.data
  }).catch(() => {})
}

/** 切换职业 */
function handleCareerChange(val) {
  selectedCareerId.value = val
  if (val) {
    getTemplates()
  } else {
    templateList.value = []
  }
}

/** 查询该职业模板 */
function getTemplates() {
  loading.value = true
  listPromptByCareer(selectedCareerId.value).then(res => {
    templateList.value = res.data
    loading.value = false
  }).catch(() => {
    loading.value = false
  })
}

/** 难度标签配色（语义 tone，琥珀文字用 ink 保证对比度） */
function difficultyTone(level) {
  const map = { 1: "neutral", 2: "primary", 3: "warning", 4: "danger", 5: "danger" }
  return map[level] || "neutral"
}

/** 启禁切换 */
function handleStatusChange(row) {
  const text = row.status === "0" ? "启用" : "停用"
  knowsConfirm('确认要"' + text + '" Lv.' + row.difficultyLevel + ' 模板吗？', '', {}, KNOWS_ADMIN_LAYER).then(function () {
    return updatePrompt({ templateId: row.templateId, status: row.status })
  }).then(() => {
    knowsMessage({ message: text + "成功", type: "success" }, KNOWS_ADMIN_LAYER)
  }).catch(function () {
    row.status = row.status === "0" ? "1" : "0"
  })
}

/** 重置表单 */
function reset() {
  form.value = {
    templateId: undefined,
    careerId: selectedCareerId.value,
    difficultyLevel: 1,
    systemPrompt: undefined,
    status: "0"
  }
  proxy.resetForm("promptRef")
}

/** 新增 */
function handleAdd() {
  reset()
  open.value = true
  title.value = "新增模板"
}

/** 修改 */
function handleUpdate(row) {
  reset()
  getPrompt(row.careerId, row.difficultyLevel).then(res => {
    form.value = res.data
    open.value = true
    title.value = "修改模板"
  }).catch(() => {})
}

/** 提交 */
function submitForm() {
  proxy.$refs["promptRef"].validate(valid => {
    if (valid) {
      form.value.careerId = selectedCareerId.value
      const request = form.value.templateId != undefined
        ? updatePrompt(form.value) : addPrompt(form.value)
      request.then(() => {
        knowsMessage({ message: form.value.templateId != undefined ? "修改成功" : "新增成功", type: "success" }, KNOWS_ADMIN_LAYER)
        open.value = false
        getTemplates()
      }).catch(() => {})
    }
  })
}

/** 取消 */
function cancel() {
  open.value = false
  reset()
}

/** 删除 */
function handleDelete(row) {
  knowsConfirm('是否确认删除 Lv.' + row.difficultyLevel + ' 的模板？', '', {}, KNOWS_ADMIN_LAYER).then(function () {
    return delPrompt(row.templateId)
  }).then(() => {
    getTemplates()
    knowsMessage({ message: "删除成功", type: "success" }, KNOWS_ADMIN_LAYER)
  }).catch(() => {})
}

loadCareers()
</script>

<style scoped>
.prompt-preview {
  display: inline-block;
  max-width: 420px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.prompt-hint-icon {
  margin-top: 10px;
  color: var(--knows-text-tertiary);
}
</style>
