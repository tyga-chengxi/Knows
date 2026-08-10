<template>
  <div class="app-container">
    <!-- 快速开始面试 -->
    <el-card class="quick-start" shadow="never">
      <template #header>
        <span>选择面试官，立即开始面试</span>
      </template>
      <el-row :gutter="16">
        <el-col v-for="role in roleList" :key="role.roleId" :span="6">
          <el-card :body-style="{ padding: '16px' }" hoverable shadow="hover" @click="startInterview(role)">
            <div class="role-card">
              <h3>{{ role.roleName }}</h3>
              <p>难度: {{ role.difficultyLevel }} / 5</p>
              <p>{{ role.remark }}</p>
            </div>
          </el-card>
        </el-col>
      </el-row>
    </el-card>

    <el-form :model="queryParams" ref="queryRef" v-show="showSearch" :inline="true" label-width="80px">
      <el-form-item label="角色名称" prop="roleName">
        <el-input
          v-model="queryParams.roleName"
          placeholder="请输入角色名称"
          clearable
          style="width: 200px"
          @keyup.enter="handleQuery"
        />
      </el-form-item>
      <el-form-item label="状态" prop="status">
        <el-select v-model="queryParams.status" placeholder="角色状态" clearable style="width: 120px">
          <el-option v-for="dict in sys_normal_disable" :key="dict.value" :label="dict.label" :value="dict.value" />
        </el-select>
      </el-form-item>
      <el-form-item>
        <el-button type="primary" icon="Search" @click="handleQuery">搜索</el-button>
        <el-button icon="Refresh" @click="resetQuery">重置</el-button>
      </el-form-item>
    </el-form>

    <el-row :gutter="10" class="mb8">
      <el-col :span="1.5">
        <el-button type="primary" plain icon="Plus" @click="handleAdd" v-hasPermi="['knows:role:add']">新增</el-button>
      </el-col>
      <el-col :span="1.5">
        <el-button type="success" plain icon="Edit" :disabled="single" @click="handleUpdate" v-hasPermi="['knows:role:edit']">修改</el-button>
      </el-col>
      <el-col :span="1.5">
        <el-button type="danger" plain icon="Delete" :disabled="multiple" @click="handleDelete" v-hasPermi="['knows:role:remove']">删除</el-button>
      </el-col>
      <right-toolbar v-model:showSearch="showSearch" @queryTable="getList" />
    </el-row>

    <!-- 表格 -->
    <el-table v-loading="loading" :data="roleList" @selection-change="handleSelectionChange">
      <el-table-column type="selection" width="50" align="center" />
      <el-table-column label="角色ID" prop="roleId" width="80" />
      <el-table-column label="角色名称" prop="roleName" min-width="140" :show-overflow-tooltip="true" />
      <el-table-column label="难度" prop="difficultyLevel" width="60" align="center" />
      <el-table-column label="压力模式" prop="pressureMode" width="80" align="center">
        <template #default="scope">
          <dict-tag :options="sys_yes_no" :value="scope.row.pressureMode" />
        </template>
      </el-table-column>
      <el-table-column label="追问频次" prop="followupFrequency" width="80" align="center" />
      <el-table-column label="排序" prop="sortOrder" width="60" align="center" />
      <el-table-column label="人设Prompt" min-width="200">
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
      <el-table-column label="创建时间" align="center" prop="createTime" width="160">
        <template #default="scope">
          <span>{{ parseTime(scope.row.createTime) }}</span>
        </template>
      </el-table-column>
      <el-table-column label="操作" align="center" width="160" class-name="small-padding fixed-width">
        <template #default="scope">
          <el-tooltip content="修改" placement="top">
            <el-button link type="primary" icon="Edit" @click="handleUpdate(scope.row)" v-hasPermi="['knows:role:edit']" />
          </el-tooltip>
          <el-tooltip content="删除" placement="top">
            <el-button link type="primary" icon="Delete" @click="handleDelete(scope.row)" v-hasPermi="['knows:role:remove']" />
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

    <!-- 新增/编辑对话框 -->
    <el-dialog :title="title" v-model="open" width="700px" append-to-body>
      <el-form ref="roleRef" :model="form" :rules="rules" label-width="120px">
        <el-form-item label="角色名称" prop="roleName">
          <el-input v-model="form.roleName" placeholder="请输入角色名称" maxlength="50" />
        </el-form-item>
        <el-row :gutter="20">
          <el-col :span="8">
            <el-form-item label="难度等级" prop="difficultyLevel">
              <el-select v-model="form.difficultyLevel" placeholder="1~5">
                <el-option v-for="n in 5" :key="n" :label="n" :value="n" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="压力模式" prop="pressureMode">
              <el-radio-group v-model="form.pressureMode">
                <el-radio value="0">关闭</el-radio>
                <el-radio value="1">开启</el-radio>
              </el-radio-group>
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="追问频次" prop="followupFrequency">
              <el-select v-model="form.followupFrequency" placeholder="1~3">
                <el-option v-for="n in 3" :key="n" :label="n" :value="n" />
              </el-select>
            </el-form-item>
          </el-col>
        </el-row>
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
        <el-form-item label="AI人设Prompt" prop="systemPrompt">
          <el-input
            v-model="form.systemPrompt"
            type="textarea"
            :rows="8"
            placeholder="请输入面试官人设系统提示词"
            maxlength="65535"
            show-word-limit
          />
        </el-form-item>
        <el-form-item label="备注" prop="remark">
          <el-input v-model="form.remark" type="textarea" placeholder="请输入备注" maxlength="500" />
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

<script setup name="KnowsRole">
import { listKnowsRole, getKnowsRole, addKnowsRole, updateKnowsRole, delKnowsRole, changeKnowsRoleStatus } from "@/api/knows/role"
import { createSession } from '@/api/knows/chat'
import { useRouter } from 'vue-router'

const { proxy } = getCurrentInstance()
const router = useRouter()
const { sys_normal_disable, sys_yes_no } = useDict("sys_normal_disable", "sys_yes_no")

/** 点击角色卡片，创建会话并跳转到聊天页 */
async function startInterview(role) {
  try {
    localStorage.setItem('currentRoleId', role.roleId)
    const res = await createSession(role.roleId)
    // 动态菜单 path 无参数位，会话详情跳转走 query
    router.push({ path: '/knows/chat', query: { sessionId: res.data.sessionId } })
  } catch (e) {
    proxy.$modal.msgError('创建会话失败')
  }
}

const roleList = ref([])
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
    roleName: undefined,
    status: undefined
  },
  rules: {
    roleName: [{ required: true, message: "角色名称不能为空", trigger: "blur" }],
    difficultyLevel: [{ required: true, message: "请选择难度等级", trigger: "change" }],
    pressureMode: [{ required: true, message: "请选择压力模式", trigger: "change" }],
    followupFrequency: [{ required: true, message: "请选择追问频次", trigger: "change" }]
  }
})

const { queryParams, form, rules } = toRefs(data)

/** 查询面试官列表 */
function getList() {
  loading.value = true
  listKnowsRole(queryParams.value).then(response => {
    roleList.value = response.rows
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
  ids.value = selection.map(item => item.roleId)
  single.value = selection.length != 1
  multiple.value = !selection.length
}

/** 启禁切换 */
function handleStatusChange(row) {
  let text = row.status === "0" ? "启用" : "停用"
  proxy.$modal.confirm('确认要"' + text + '" "' + row.roleName + '" 角色吗？').then(function () {
    return changeKnowsRoleStatus({ roleId: row.roleId, status: row.status })
  }).then(() => {
    proxy.$modal.msgSuccess(text + "成功")
  }).catch(function () {
    row.status = row.status === "0" ? "1" : "0"
  })
}

/** 重置表单 */
function reset() {
  form.value = {
    roleId: undefined,
    roleName: undefined,
    systemPrompt: undefined,
    difficultyLevel: 3,
    pressureMode: "0",
    followupFrequency: 2,
    sortOrder: 0,
    status: "0",
    remark: undefined
  }
  proxy.resetForm("roleRef")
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
  const roleId = row.roleId || ids.value
  getKnowsRole(roleId).then(response => {
    form.value = response.data
    open.value = true
    title.value = "修改面试官"
  }).catch(() => {})
}

/** 提交 */
function submitForm() {
  proxy.$refs["roleRef"].validate(valid => {
    if (valid) {
      const request = form.value.roleId != undefined
        ? updateKnowsRole(form.value) : addKnowsRole(form.value)
      request.then(() => {
        proxy.$modal.msgSuccess(form.value.roleId != undefined ? "修改成功" : "新增成功")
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
  const roleIds = row.roleId || ids.value
  proxy.$modal.confirm('是否确认删除角色编号为"' + roleIds + '"的数据项？').then(function () {
    return delKnowsRole(roleIds)
  }).then(() => {
    getList()
    proxy.$modal.msgSuccess("删除成功")
  }).catch(() => {})
}

getList()
</script>

<style scoped>
.prompt-preview {
  display: inline-block;
  max-width: 200px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.quick-start {
  margin-bottom: 16px;
}
.role-card {
  cursor: pointer;
}
.role-card h3 {
  margin: 0 0 8px 0;
  font-size: 16px;
}
.role-card p {
  margin: 4px 0;
  color: #909399;
  font-size: 13px;
}
</style>
