<template>
  <div class="app-container knows-page knows-admin-surface knowledge-page">
    <KnowsPageHeader title="知识库管理" />
    <KnowsCard padding="md" class="knowledge-card knows-ui-admin-table">
      <el-form :model="queryParams" ref="queryRef" v-show="showSearch" :inline="true" label-width="80px" class="search-form">
        <el-form-item label="知识标题" prop="title">
          <el-input
            v-model="queryParams.title"
            placeholder="请输入知识标题"
            clearable
            style="width: 200px"
            @keyup.enter="handleQuery"
          />
        </el-form-item>
        <el-form-item label="标签" prop="tags">
          <el-input
            v-model="queryParams.tags"
            placeholder="输入标签搜索"
            clearable
            style="width: 200px"
            @keyup.enter="handleQuery"
          />
        </el-form-item>
        <el-form-item label="状态" prop="status">
          <el-select v-model="queryParams.status" placeholder="状态" clearable popper-class="knows-admin-layer" style="width: 120px">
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
          <KnowsButton type="primary" icon="plus" @click="handleAdd" v-hasPermi="['knows:knowledge:add']">新增</KnowsButton>
        </el-col>
        <el-col :span="1.5">
          <KnowsButton plain icon="edit" :disabled="single" @click="handleUpdate" v-hasPermi="['knows:knowledge:edit']">修改</KnowsButton>
        </el-col>
        <el-col :span="1.5">
          <KnowsButton plain icon="trash" :disabled="multiple" @click="handleDelete" v-hasPermi="['knows:knowledge:remove']">删除</KnowsButton>
        </el-col>
        <el-col :span="1.5">
          <KnowsButton plain icon="upload" @click="handleUpload" v-hasPermi="['knows:knowledge:add']">上传文档</KnowsButton>
        </el-col>
        <el-col :span="1.5">
          <KnowsButton plain icon="chart-bar" @click="evalOpen = true" v-hasPermi="['knows:rag:eval']">检索评测</KnowsButton>
        </el-col>
        <el-col :span="1.5">
          <KnowsButton plain icon="check-circle" @click="ingestOpen = true" v-hasPermi="['knows:knowledge:list']">入库状态</KnowsButton>
        </el-col>
        <right-toolbar v-model:showSearch="showSearch" @queryTable="getList" />
      </el-row>

      <el-table v-loading="loading" :data="knowledgeList" @selection-change="handleSelectionChange">
        <el-table-column type="selection" width="50" align="center" />
        <el-table-column label="编号" prop="knowledgeId" width="70" />
        <el-table-column label="知识标题" prop="title" min-width="180" :show-overflow-tooltip="true" />
        <el-table-column label="标签" min-width="200">
          <template #default="scope">
            <KnowsChip
              v-for="tag in (scope.row.tags || '').split(',')"
              :key="tag"
              size="sm"
              style="margin-right: 4px; margin-bottom: 2px;"
            >{{ tag }}</KnowsChip>
          </template>
        </el-table-column>
        <el-table-column label="归属" width="80" align="center">
          <template #default="scope">
            <KnowsChip size="sm" :tone="scope.row.isPublic === '1' ? 'success' : 'neutral'">
              {{ scope.row.isPublic === '1' ? '公共' : '个人' }}
            </KnowsChip>
          </template>
        </el-table-column>
        <el-table-column label="所属职业" width="110" align="center">
          <template #default="scope">
            {{ careerName(scope.row.careerId) }}
          </template>
        </el-table-column>
        <el-table-column label="来源" prop="source" width="120" :show-overflow-tooltip="true" />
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
              <KnowsButton type="text" size="sm" icon="edit" aria-label="修改" @click="handleUpdate(scope.row)" v-hasPermi="['knows:knowledge:edit']" />
            </el-tooltip>
            <el-tooltip content="删除" placement="top">
              <KnowsButton type="text" size="sm" icon="trash" aria-label="删除" @click="handleDelete(scope.row)" v-hasPermi="['knows:knowledge:remove']" />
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

    <el-dialog :title="title" v-model="open" width="700px" append-to-body class="knows-admin-layer" modal-class="knows-admin-layer-overlay">
      <el-form ref="knowledgeRef" :model="form" :rules="rules" label-width="100px">
        <el-form-item label="知识标题" prop="title">
          <el-input v-model="form.title" placeholder="请输入知识标题" maxlength="200" />
        </el-form-item>
        <el-form-item label="标签" prop="tags">
          <el-input v-model="form.tags" placeholder="多个标签用逗号分隔，如：算法,数据库,项目经验" maxlength="200" />
        </el-form-item>
        <el-row :gutter="20">
          <el-col :span="12">
            <el-form-item label="来源" prop="source">
              <el-input v-model="form.source" placeholder="如：面试笔记、个人总结" maxlength="100" />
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
        <el-row :gutter="20">
          <el-col :span="12">
            <el-form-item label="是否公开" prop="isPublic">
              <el-radio-group v-model="form.isPublic">
                <el-radio value="0">私密（仅自己可见）</el-radio>
                <el-radio value="1">公开（全员可召回）</el-radio>
              </el-radio-group>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="所属职业" prop="careerId">
              <el-select v-model="form.careerId" placeholder="通用（不挂职业）" clearable filterable popper-class="knows-admin-layer" style="width: 100%">
                <el-option v-for="c in careerOptions" :key="c.careerId" :label="c.careerName" :value="c.careerId" />
              </el-select>
            </el-form-item>
          </el-col>
        </el-row>
        <el-form-item label="知识正文" prop="content">
          <el-input
            v-model="form.content"
            type="textarea"
            :rows="12"
            placeholder="请输入知识正文内容"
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

    <!-- 上传文档对话框 -->
    <el-dialog title="上传文档" v-model="uploadOpen" width="500px" append-to-body class="knows-admin-layer" modal-class="knows-admin-layer-overlay">
      <el-form ref="uploadRef" :model="uploadForm" label-width="100px">
        <el-form-item label="选择文件" prop="file">
          <el-upload
            ref="uploadComponent"
            :auto-upload="false"
            :show-file-list="true"
            :limit="1"
            :on-change="handleFileChange"
            accept=".txt,.md,.pdf,.docx"
          >
            <KnowsButton type="primary" icon="file-up">选择文件</KnowsButton>
            <template #tip>
              <p style="font-size:12px;color:var(--el-text-color-secondary);margin-top:4px;">支持 txt / md / pdf / docx，单文件 ≤ 10MB</p>
            </template>
          </el-upload>
        </el-form-item>
        <el-form-item label="标签">
          <el-input v-model="uploadForm.tags" placeholder="多个标签用逗号分隔，如：算法,数据库" />
        </el-form-item>
        <el-form-item label="来源">
          <el-input v-model="uploadForm.source" placeholder="留空则用文件名" />
        </el-form-item>
        <el-form-item label="是否公开">
          <el-radio-group v-model="uploadForm.isPublic">
            <el-radio value="0">私密</el-radio>
            <el-radio value="1">公开</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="所属职业">
          <el-select v-model="uploadForm.careerId" placeholder="通用（不挂职业）" clearable filterable popper-class="knows-admin-layer" style="width: 100%">
            <el-option v-for="c in careerOptions" :key="c.careerId" :label="c.careerName" :value="c.careerId" />
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <div class="dialog-footer">
          <el-button type="primary" :loading="uploadLoading" @click="submitUpload">上传并解析</el-button>
          <el-button @click="uploadOpen = false">取 消</el-button>
        </div>
      </template>
    </el-dialog>

    <!-- 检索评测（运维入口：只检索不生成，用于验证检索链路改动的正负收益） -->
    <RagEvalDialog v-model="evalOpen" class="knows-admin-layer" modal-class="knows-admin-layer-overlay" />
    <DocumentIngestDrawer v-model="ingestOpen" class="knows-admin-layer" modal-class="knows-admin-layer-overlay" />
  </div>
</template>

<script setup name="KnowsKnowledge">
import { listKnowledge, getKnowledge, addKnowledge, updateKnowledge, delKnowledge, changeKnowledgeStatus, uploadKnowledge } from "@/api/knows/knowledge"
import { listAvailableCareers } from "@/api/knows/career"
import auth from "@/plugins/auth"
import RagEvalDialog from './components/RagEvalDialog.vue'
import DocumentIngestDrawer from './components/DocumentIngestDrawer.vue'
import KnowsPageHeader from '@/components/KnowsUI/KnowsPageHeader.vue'
import KnowsCard from '@/components/KnowsUI/KnowsCard.vue'
import KnowsChip from '@/components/KnowsUI/KnowsChip.vue'
import KnowsButton from '@/components/KnowsUI/KnowsButton.vue'
import { knowsConfirm, knowsMessage, KNOWS_ADMIN_LAYER } from '@/knows-core/feedback'

const { proxy } = getCurrentInstance()
const { sys_normal_disable } = useDict("sys_normal_disable")
const canEdit = computed(() => auth.hasPermi("knows:knowledge:edit"))

const knowledgeList = ref([])
const open = ref(false)
const loading = ref(true)
const showSearch = ref(true)
const ids = ref([])
const single = ref(true)
const multiple = ref(true)
const total = ref(0)
const title = ref("")

/** 上传 */
const uploadOpen = ref(false)
const uploadLoading = ref(false)
const uploadForm = reactive({ file: null, tags: '', source: '', isPublic: '0', careerId: undefined })

/** 检索评测弹窗 */
const evalOpen = ref(false)
const ingestOpen = ref(false)

/** 职业下拉（挂载/展示用） */
const careerOptions = ref([])

/** 职业名映射（未挂载显示"通用"） */
function careerName(careerId) {
  if (careerId == null) return '通用'
  const c = careerOptions.value.find(item => item.careerId === careerId)
  return c ? c.careerName : String(careerId)
}

/** 加载职业下拉 */
function loadCareers() {
  listAvailableCareers().then(res => {
    careerOptions.value = res.data || []
  }).catch(() => {})
}

const data = reactive({
  form: {},
  queryParams: {
    pageNum: 1,
    pageSize: 10,
    title: undefined,
    tags: undefined,
    status: undefined
  },
  rules: {
    title: [{ required: true, message: "知识标题不能为空", trigger: "blur" }],
    content: [{ required: true, message: "知识正文不能为空", trigger: "blur" }]
  }
})

const { queryParams, form, rules } = toRefs(data)

function getList() {
  loading.value = true
  listKnowledge(queryParams.value).then(response => {
    knowledgeList.value = response.rows
    total.value = response.total
    loading.value = false
  }).catch(() => { loading.value = false })
}

function handleQuery() {
  queryParams.value.pageNum = 1
  getList()
}

function resetQuery() {
  proxy.resetForm("queryRef")
  handleQuery()
}

function handleSelectionChange(selection) {
  ids.value = selection.map(item => item.knowledgeId)
  single.value = selection.length != 1
  multiple.value = !selection.length
}

function handleStatusChange(row) {
  let text = row.status === "0" ? "启用" : "停用"
  knowsConfirm('确认要"' + text + '" "' + row.title + '" 吗？', '', {}, KNOWS_ADMIN_LAYER).then(function () {
    return changeKnowledgeStatus({ knowledgeId: row.knowledgeId, status: row.status })
  }).then(() => {
    knowsMessage({ message: text + "成功", type: "success" }, KNOWS_ADMIN_LAYER)
  }).catch(function () {
    row.status = row.status === "0" ? "1" : "0"
  })
}

function reset() {
  form.value = {
    knowledgeId: undefined,
    title: undefined,
    content: undefined,
    tags: undefined,
    source: undefined,
    isPublic: "0",
    careerId: undefined,
    status: "0"
  }
  proxy.resetForm("knowledgeRef")
}

function handleAdd() {
  reset()
  open.value = true
  title.value = "新增知识条目"
}

function handleUpdate(row) {
  reset()
  const id = row.knowledgeId || ids.value
  getKnowledge(id).then(response => {
    form.value = response.data
    open.value = true
    title.value = "修改知识条目"
  }).catch(() => {})
}

function submitForm() {
  proxy.$refs["knowledgeRef"].validate(valid => {
    if (valid) {
      const request = form.value.knowledgeId != undefined
        ? updateKnowledge(form.value) : addKnowledge(form.value)
      request.then(() => {
        knowsMessage({ message: form.value.knowledgeId != undefined ? "修改成功" : "新增成功", type: "success" }, KNOWS_ADMIN_LAYER)
        open.value = false
        getList()
      }).catch(() => {})
    }
  })
}

function cancel() {
  open.value = false
  reset()
}

/** 删除：兼容行内单删与工具栏批量删除（后端为单值接口，批量时逐条调用） */
function handleDelete(row) {
  // 工具栏按钮不带参，Vue 会把原生事件当 row 传入，取不到 knowledgeId 时回落到勾选项
  const idsArr = row && row.knowledgeId != null
    ? [row.knowledgeId]
    : (ids.value.length ? [...ids.value] : [])
  if (!idsArr.length) {
    knowsMessage({ message: '请先选择要删除的数据', type: 'error' }, KNOWS_ADMIN_LAYER)
    return
  }
  knowsConfirm('是否确认删除编号为"' + idsArr.join(',') + '"的数据项？', '', {}, KNOWS_ADMIN_LAYER).then(async () => {
    // 逐条走单删接口，保证每条记录都经过资源权限「8删」位校验
    for (const id of idsArr) {
      await delKnowledge(id)
    }
    getList()
    knowsMessage({ message: "删除成功", type: "success" }, KNOWS_ADMIN_LAYER)
  }).catch(() => {})
}

/** 上传文档弹窗 */
function handleUpload() {
  uploadForm.file = null
  uploadForm.tags = ''
  uploadForm.source = ''
  uploadForm.isPublic = '0'
  uploadForm.careerId = undefined
  uploadOpen.value = true
}

/** 文件选择回调 */
function handleFileChange(uploadFile) {
  uploadForm.file = uploadFile.raw
}

/** 提交上传 */
function submitUpload() {
  if (!uploadForm.file) {
    knowsMessage({ message: "请选择文件", type: "error" }, KNOWS_ADMIN_LAYER)
    return
  }
  uploadLoading.value = true
  const formData = new FormData()
  formData.append("file", uploadForm.file)
  formData.append("tags", uploadForm.tags)
  formData.append("source", uploadForm.source)
  formData.append("isPublic", uploadForm.isPublic)
  if (uploadForm.careerId != null) {
    formData.append("careerId", uploadForm.careerId)
  }
  uploadKnowledge(formData).then(response => {
    knowsMessage({ message: response.msg, type: "success" }, KNOWS_ADMIN_LAYER)
    uploadOpen.value = false
    getList()
  }).catch(() => {}).finally(() => {
    uploadLoading.value = false
  })
}

loadCareers()
getList()
</script>

<style scoped lang="scss">
/* 页面主体白卡片容器（暗色下随 --knows-* 联动） */
.knowledge-card {
  background: var(--knows-surface);
  border: 1px solid var(--knows-border-subtle);
  border-radius: var(--knows-radius-lg);

  .mb8 {
    margin-bottom: 14px;
  }
  :deep(.el-table__empty-block) {
    padding: 24px 0;
  }
  :deep(.pagination-container) {
    padding-top: 18px;
  }
}
</style>
