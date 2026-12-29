<template>
  <div class="app-container knows-page knows-admin-surface career-page">
    <KnowsPageHeader title="职业管理" />
    <KnowsCard padding="md" class="knows-ui-admin-table">
    <el-form :model="queryParams" ref="queryRef" v-show="showSearch" :inline="true" label-width="80px">
      <el-form-item label="职业名称" prop="careerName">
        <el-input
          v-model="queryParams.careerName"
          placeholder="请输入职业名称"
          clearable
          style="width: 200px"
          @keyup.enter="handleQuery"
        />
      </el-form-item>
      <el-form-item label="状态" prop="status">
        <el-select v-model="queryParams.status" placeholder="职业状态" clearable popper-class="knows-admin-layer" style="width: 120px">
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
        <KnowsButton type="primary" plain icon="plus" @click="handleAdd" v-hasPermi="['knows:career:add']">新增</KnowsButton>
      </el-col>
      <el-col :span="1.5">
        <KnowsButton type="success" plain icon="edit" :disabled="single" @click="handleUpdate" v-hasPermi="['knows:career:edit']">修改</KnowsButton>
      </el-col>
      <el-col :span="1.5">
        <KnowsButton type="danger" plain icon="trash" :disabled="multiple" @click="handleDelete" v-hasPermi="['knows:career:remove']">删除</KnowsButton>
      </el-col>
      <right-toolbar v-model:showSearch="showSearch" @queryTable="getList" />
    </el-row>

    <el-table v-loading="loading" :data="careerList" @selection-change="handleSelectionChange">
      <el-table-column type="selection" width="50" align="center" />
      <el-table-column label="职业ID" prop="careerId" width="80" />
      <el-table-column label="职业名称" prop="careerName" min-width="120" :show-overflow-tooltip="true" />
      <el-table-column label="面试方向" prop="description" min-width="220" :show-overflow-tooltip="true" />
      <el-table-column label="归属" prop="ownerType" width="90" align="center">
        <template #default="scope">
          <KnowsChip size="sm" :tone="scope.row.ownerType === 'P' ? 'success' : 'neutral'">
            {{ scope.row.ownerType === 'P' ? '公共' : '个人' }}
          </KnowsChip>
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
      <el-table-column label="创建时间" align="center" prop="createTime" width="160">
        <template #default="scope">
          <span>{{ parseTime(scope.row.createTime) }}</span>
        </template>
      </el-table-column>
      <el-table-column label="操作" align="center" width="160" class-name="small-padding fixed-width">
        <template #default="scope">
          <el-tooltip content="修改" placement="top">
            <KnowsButton type="text" size="sm" icon="edit" aria-label="修改" @click="handleUpdate(scope.row)" v-hasPermi="['knows:career:edit']" />
          </el-tooltip>
          <el-tooltip content="删除" placement="top">
            <KnowsButton type="text" size="sm" icon="trash" aria-label="删除" @click="handleDelete(scope.row)" v-hasPermi="['knows:career:remove']" />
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

    <el-dialog :title="title" v-model="open" width="600px" append-to-body class="knows-admin-layer" modal-class="knows-admin-layer-overlay">
      <el-form ref="careerRef" :model="form" :rules="rules" label-width="100px">
        <el-form-item label="职业名称" prop="careerName">
          <el-input v-model="form.careerName" placeholder="请输入职业名称" maxlength="50" />
        </el-form-item>
        <el-form-item label="面试方向" prop="description">
          <el-input v-model="form.description" type="textarea" :rows="3" placeholder="面试考察方向 / 岗位要求描述（选填）" maxlength="500" />
        </el-form-item>
        <el-form-item label="归属" prop="ownerType">
          <el-radio-group v-model="form.ownerType">
            <el-radio value="P">公共职业（全员可见）</el-radio>
            <el-radio value="U">个人职业（仅自己可见）</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-row :gutter="20">
          <el-col :span="12">
            <el-form-item label="排序" prop="sortOrder">
              <el-input-number v-model="form.sortOrder" controls-position="right" :min="0" :max="9999" />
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

<script setup name="KnowsCareer">
import { listCareer, getCareer, addCareer, updateCareer, delCareer, changeCareerStatus } from "@/api/knows/career"
import auth from "@/plugins/auth"
import KnowsPageHeader from '@/components/KnowsUI/KnowsPageHeader.vue'
import KnowsCard from '@/components/KnowsUI/KnowsCard.vue'
import KnowsChip from '@/components/KnowsUI/KnowsChip.vue'
import KnowsButton from '@/components/KnowsUI/KnowsButton.vue'
import { knowsConfirm, knowsMessage, KNOWS_ADMIN_LAYER } from '@/knows-core/feedback'

const { proxy } = getCurrentInstance()
const { sys_normal_disable } = useDict("sys_normal_disable")
const canEdit = computed(() => auth.hasPermi("knows:career:edit"))

const careerList = ref([])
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
    careerName: undefined,
    status: undefined
  },
  rules: {
    careerName: [{ required: true, message: "职业名称不能为空", trigger: "blur" }],
    ownerType: [{ required: true, message: "请选择归属", trigger: "change" }]
  }
})

const { queryParams, form, rules } = toRefs(data)

/** 查询职业列表 */
function getList() {
  loading.value = true
  listCareer(queryParams.value).then(response => {
    careerList.value = response.rows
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
  ids.value = selection.map(item => item.careerId)
  single.value = selection.length != 1
  multiple.value = !selection.length
}

/** 启禁切换 */
function handleStatusChange(row) {
  let text = row.status === "0" ? "启用" : "停用"
  knowsConfirm('确认要"' + text + '" "' + row.careerName + '" 职业吗？', '', {}, KNOWS_ADMIN_LAYER).then(function () {
    return changeCareerStatus({ careerId: row.careerId, status: row.status })
  }).then(() => {
    knowsMessage({ message: text + "成功", type: "success" }, KNOWS_ADMIN_LAYER)
  }).catch(function () {
    row.status = row.status === "0" ? "1" : "0"
  })
}

/** 重置表单 */
function reset() {
  form.value = {
    careerId: undefined,
    careerName: undefined,
    description: undefined,
    ownerType: "U",
    sortOrder: 0,
    status: "0"
  }
  proxy.resetForm("careerRef")
}

/** 新增 */
function handleAdd() {
  reset()
  open.value = true
  title.value = "新增职业"
}

/** 修改 */
function handleUpdate(row) {
  reset()
  const careerId = row.careerId || ids.value
  getCareer(careerId).then(response => {
    form.value = response.data
    open.value = true
    title.value = "修改职业"
  }).catch(() => {})
}

/** 提交 */
function submitForm() {
  proxy.$refs["careerRef"].validate(valid => {
    if (valid) {
      const request = form.value.careerId != undefined
        ? updateCareer(form.value) : addCareer(form.value)
      request.then(() => {
        knowsMessage({ message: form.value.careerId != undefined ? "修改成功" : "新增成功", type: "success" }, KNOWS_ADMIN_LAYER)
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

/** 删除（级联删除面试官/模板，进行中会话会拦截） */
function handleDelete(row) {
  const careerIds = row.careerId || ids.value
  knowsConfirm('是否确认删除职业编号为"' + careerIds + '"的数据项？<br/>删除将级联删除该职业下的面试官与提示词模板，存在进行中会话时会被拦截。', '', {}, KNOWS_ADMIN_LAYER).then(function () {
    return delCareer(careerIds)
  }).then(() => {
    getList()
    knowsMessage({ message: "删除成功", type: "success" }, KNOWS_ADMIN_LAYER)
  }).catch(() => {})
}

getList()
</script>

<style scoped>
</style>
