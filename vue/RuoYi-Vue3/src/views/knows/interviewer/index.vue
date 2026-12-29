<template>
  <div class="app-container knows-page knows-admin-surface interviewer-page">
    <KnowsPageHeader title="面试官管理" />
    <KnowsCard padding="md" class="knows-ui-admin-table">
    <el-form :model="queryParams" ref="queryRef" v-show="showSearch" :inline="true" label-width="80px">
      <el-form-item label="面试官" prop="interviewerName">
        <el-input
          v-model="queryParams.interviewerName"
          placeholder="请输入面试官名称"
          clearable
          style="width: 180px"
          @keyup.enter="handleQuery"
        />
      </el-form-item>
      <el-form-item label="职业" prop="careerId">
        <el-select v-model="queryParams.careerId" placeholder="全部职业" clearable filterable popper-class="knows-admin-layer" style="width: 180px">
          <el-option v-for="c in careerOptions" :key="c.careerId" :label="c.careerName" :value="c.careerId" />
        </el-select>
      </el-form-item>
      <el-form-item label="状态" prop="status">
        <el-select v-model="queryParams.status" placeholder="面试官状态" clearable popper-class="knows-admin-layer" style="width: 120px">
          <el-option v-for="dict in sys_normal_disable" :key="dict.value" :label="dict.label" :value="dict.value" />
        </el-select>
      </el-form-item>
      <el-form-item>
        <KnowsButton type="primary" icon="search" @click="handleQuery">搜索</KnowsButton>
        <KnowsButton icon="refresh" @click="resetQuery">重置</KnowsButton>
      </el-form-item>
    </el-form>

    <el-row :gutter="10" class="mb8">
      <el-col :span="1.5">
        <KnowsButton type="primary" plain icon="plus" @click="handleAdd" v-hasPermi="['knows:interviewer:add']">新增</KnowsButton>
      </el-col>
      <el-col :span="1.5">
        <KnowsButton type="success" plain icon="edit" :disabled="single" @click="handleUpdate" v-hasPermi="['knows:interviewer:edit']">修改</KnowsButton>
      </el-col>
      <el-col :span="1.5">
        <KnowsButton type="danger" plain icon="trash" :disabled="multiple" @click="handleDelete" v-hasPermi="['knows:interviewer:remove']">删除</KnowsButton>
      </el-col>
      <right-toolbar v-model:showSearch="showSearch" @queryTable="getList" />
    </el-row>

    <el-table v-loading="loading" :data="interviewerList" @selection-change="handleSelectionChange">
      <el-table-column type="selection" width="50" align="center" />
      <el-table-column label="ID" prop="interviewerId" width="70" />
      <el-table-column label="面试官" prop="interviewerName" min-width="110" :show-overflow-tooltip="true" />
      <el-table-column label="所属职业" min-width="120">
        <template #default="scope">
          {{ careerName(scope.row.careerId) }}
        </template>
      </el-table-column>
      <el-table-column label="归属" prop="ownerType" width="80" align="center">
        <template #default="scope">
          <KnowsChip size="sm" :tone="scope.row.ownerType === 'P' ? 'success' : 'neutral'">
            {{ scope.row.ownerType === 'P' ? '公共' : '个人' }}
          </KnowsChip>
        </template>
      </el-table-column>
      <el-table-column label="压力模式" prop="pressureMode" width="90" align="center">
        <template #default="scope">
          <KnowsChip size="sm" :tone="scope.row.pressureMode === '1' ? 'warning' : 'neutral'">
            {{ scope.row.pressureMode === '1' ? '开' : '关' }}
          </KnowsChip>
        </template>
      </el-table-column>
      <el-table-column label="追问频次" prop="followupFrequency" width="90" align="center">
        <template #default="scope">
          {{ scope.row.followupFrequency ?? '-' }}
        </template>
      </el-table-column>
      <el-table-column label="排序" prop="sortOrder" width="70" align="center" />
      <el-table-column label="状态" width="80" align="center">
        <template #default="scope">
          <el-switch
            v-model="scope.row.status"
            active-value="0"
            inactive-value="1"
            :disabled="!canEdit"
            @change="handleStatusChange(scope.row)"
          />
        </template>
      </el-table-column>
      <el-table-column label="操作" align="center" width="160" class-name="small-padding fixed-width">
        <template #default="scope">
          <el-tooltip content="修改" placement="top">
            <KnowsButton type="text" size="sm" icon="edit" aria-label="修改" @click="handleUpdate(scope.row)" v-hasPermi="['knows:interviewer:edit']" />
          </el-tooltip>
          <el-tooltip content="删除" placement="top">
            <KnowsButton type="text" size="sm" icon="trash" aria-label="删除" @click="handleDelete(scope.row)" v-hasPermi="['knows:interviewer:remove']" />
          </el-tooltip>
        </template>
      </el-table-column>
    </el-table>

    <pagination
      v-show="total > 0"
      :total="total"
      v-model:page="queryParams.pageNum"
      v-model:limit="queryParams.pageSize"
      @pagination="getList"
    />
    </KnowsCard>

    <el-dialog :title="title" v-model="open" width="680px" append-to-body class="knows-admin-layer" modal-class="knows-admin-layer-overlay">
      <el-form ref="interviewerRef" :model="form" :rules="rules" label-width="100px">
        <el-row :gutter="20">
          <el-col :span="12">
            <el-form-item label="面试官名称" prop="interviewerName">
              <el-input v-model="form.interviewerName" placeholder="请输入面试官名称" maxlength="30" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="所属职业" prop="careerId">
              <el-select v-model="form.careerId" placeholder="请选择职业" filterable popper-class="knows-admin-layer" style="width: 100%">
                <el-option v-for="c in careerOptions" :key="c.careerId" :label="c.careerName" :value="c.careerId" />
              </el-select>
            </el-form-item>
          </el-col>
        </el-row>
        <el-form-item label="归属" prop="ownerType">
          <el-radio-group v-model="form.ownerType">
            <el-radio value="P">公共面试官（全员可见）</el-radio>
            <el-radio value="U">个人面试官（仅自己可见）</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-row :gutter="20">
          <el-col :span="12">
            <el-form-item label="压力模式" prop="pressureMode">
              <el-radio-group v-model="form.pressureMode">
                <el-radio value="1">开启</el-radio>
                <el-radio value="0">关闭</el-radio>
              </el-radio-group>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="追问频次" prop="followupFrequency">
              <el-select v-model="form.followupFrequency" placeholder="1~3" popper-class="knows-admin-layer" style="width: 100%">
                <el-option v-for="n in 3" :key="n" :label="n" :value="n" />
              </el-select>
            </el-form-item>
          </el-col>
        </el-row>
        <el-row :gutter="20">
          <el-col :span="12">
            <el-form-item label="排序" prop="sortOrder">
              <el-input-number v-model="form.sortOrder" controls-position="right" :min="0" :max="9999" style="width: 100%" />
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
        <el-form-item label="人设叠加段" prop="personality">
          <el-input
            v-model="form.personality"
            type="textarea"
            :rows="4"
            placeholder="选填：身份/语气/追问习惯等个性化描述，会拼接到该职业难度模板之后"
            maxlength="2000"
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

<script setup name="KnowsInterviewer">
import { listInterviewer, getInterviewer, addInterviewer, updateInterviewer, delInterviewer, changeInterviewerStatus } from "@/api/knows/interviewer"
import { listAvailableCareers } from "@/api/knows/career"
import auth from "@/plugins/auth"
import KnowsPageHeader from '@/components/KnowsUI/KnowsPageHeader.vue'
import KnowsCard from '@/components/KnowsUI/KnowsCard.vue'
import KnowsChip from '@/components/KnowsUI/KnowsChip.vue'
import KnowsButton from '@/components/KnowsUI/KnowsButton.vue'
import { knowsConfirm, knowsMessage, KNOWS_ADMIN_LAYER } from '@/knows-core/feedback'

const { proxy } = getCurrentInstance()
const { sys_normal_disable } = useDict("sys_normal_disable")
const canEdit = computed(() => auth.hasPermi("knows:interviewer:edit"))

const careerOptions = ref([])
const interviewerList = ref([])
const open = ref(false)
const loading = ref(true)
const showSearch = ref(true)
const ids = ref([])
const single = ref(true)
const multiple = ref(true)
const total = ref(0)
const title = ref("")

const data = reactive({
  form: {},
  queryParams: {
    pageNum: 1,
    pageSize: 10,
    interviewerName: undefined,
    careerId: undefined,
    status: undefined
  },
  rules: {
    interviewerName: [{ required: true, message: "面试官名称不能为空", trigger: "blur" }],
    careerId: [{ required: true, message: "请选择所属职业", trigger: "change" }],
    ownerType: [{ required: true, message: "请选择归属", trigger: "change" }],
    pressureMode: [{ required: true, message: "请选择压力模式", trigger: "change" }],
    followupFrequency: [{ required: true, message: "请选择追问频次", trigger: "change" }]
  }
})

const { queryParams, form, rules } = toRefs(data)

/** 职业名映射 */
function careerName(careerId) {
  const c = careerOptions.value.find(item => item.careerId === careerId)
  return c ? c.careerName : (careerId ?? '-')
}

/** 加载职业下拉 */
function loadCareers() {
  listAvailableCareers().then(res => {
    careerOptions.value = res.data
  }).catch(() => {})
}

/** 查询面试官列表 */
function getList() {
  loading.value = true
  listInterviewer(queryParams.value).then(response => {
    interviewerList.value = response.rows
    total.value = response.total
    loading.value = false
  }).catch(() => {
    loading.value = false
  })
}

/** 搜索 */
function handleQuery() {
  queryParams.value.pageNum = 1
  getList()
}

/** 重置 */
function resetQuery() {
  proxy.resetForm("queryRef")
  handleQuery()
}

/** 多选 */
function handleSelectionChange(selection) {
  ids.value = selection.map(item => item.interviewerId)
  single.value = selection.length != 1
  multiple.value = !selection.length
}

/** 启禁切换 */
function handleStatusChange(row) {
  let text = row.status === "0" ? "启用" : "停用"
  knowsConfirm('确认要"' + text + '" "' + row.interviewerName + '" 面试官吗？', '', {}, KNOWS_ADMIN_LAYER).then(function () {
    return changeInterviewerStatus({ interviewerId: row.interviewerId, status: row.status })
  }).then(() => {
    knowsMessage({ message: text + "成功", type: "success" }, KNOWS_ADMIN_LAYER)
  }).catch(function () {
    row.status = row.status === "0" ? "1" : "0"
  })
}

/** 重置表单 */
function reset() {
  form.value = {
    interviewerId: undefined,
    interviewerName: undefined,
    careerId: undefined,
    ownerType: "U",
    pressureMode: "0",
    followupFrequency: 2,
    sortOrder: 0,
    status: "0",
    personality: undefined
  }
  proxy.resetForm("interviewerRef")
}

/** 新增 */
function handleAdd() {
  reset()
  open.value = true
  title.value = "新增面试官"
}

/** 修改 */
function handleUpdate(row) {
  reset()
  const interviewerId = row.interviewerId || ids.value
  getInterviewer(interviewerId).then(response => {
    form.value = response.data
    open.value = true
    title.value = "修改面试官"
  }).catch(() => {})
}

/** 提交 */
function submitForm() {
  proxy.$refs["interviewerRef"].validate(valid => {
    if (valid) {
      const request = form.value.interviewerId != undefined
        ? updateInterviewer(form.value) : addInterviewer(form.value)
      request.then(() => {
        knowsMessage({ message: form.value.interviewerId != undefined ? "修改成功" : "新增成功", type: "success" }, KNOWS_ADMIN_LAYER)
        open.value = false
        getList()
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
  const interviewerIds = row.interviewerId || ids.value
  knowsConfirm('是否确认删除面试官编号为"' + interviewerIds + '"的数据项？', '', {}, KNOWS_ADMIN_LAYER).then(function () {
    return delInterviewer(interviewerIds)
  }).then(() => {
    getList()
    knowsMessage({ message: "删除成功", type: "success" }, KNOWS_ADMIN_LAYER)
  }).catch(() => {})
}

loadCareers()
getList()
</script>

<style scoped>
</style>
