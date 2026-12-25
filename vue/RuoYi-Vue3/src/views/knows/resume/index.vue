<template>
  <div class="app-container resume-page">
    <div class="resume-card">
      <!-- 查询区 -->
      <el-form :model="queryParams" ref="queryRef" v-show="showSearch" :inline="true" label-width="80px" class="search-form">
        <el-form-item label="简历名称" prop="resumeName">
          <el-input
            v-model="queryParams.resumeName"
            placeholder="请输入简历名称"
            clearable
            style="width: 200px"
            @keyup.enter="handleQuery"
          />
        </el-form-item>
        <el-form-item label="分析状态" prop="analysisStatus">
          <el-select v-model="queryParams.analysisStatus" placeholder="全部" clearable style="width: 140px">
            <el-option v-for="dict in knows_analysis_status" :key="dict.value" :label="dict.label" :value="dict.value" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-button class="btn-brand" icon="Search" @click="handleQuery">搜索</el-button>
          <el-button icon="Refresh" @click="resetQuery">重置</el-button>
        </el-form-item>
      </el-form>

      <el-row :gutter="10" class="mb8">
        <el-col :span="1.5">
          <el-button class="btn-brand" icon="Upload" @click="handleUpload" v-hasPermi="['knows:resume:add']">上传简历</el-button>
        </el-col>
        <right-toolbar v-model:showSearch="showSearch" @queryTable="getList" />
      </el-row>

      <!-- 列表 -->
      <el-table v-loading="loading" :data="resumeList">
        <el-table-column label="简历名称" prop="resumeName" min-width="180" :show-overflow-tooltip="true" />
        <el-table-column label="原文件" min-width="200" :show-overflow-tooltip="true">
          <template #default="{ row }">
            <el-tag size="small" type="info" style="margin-right: 6px">{{ (row.fileType || '').toUpperCase() }}</el-tag>
            <span>{{ row.fileName || '-' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="目标方向" min-width="120">
          <template #default="{ row }">{{ row.targetCareerName || '未指定' }}</template>
        </el-table-column>
        <el-table-column label="评分" width="80" align="center">
          <template #default="{ row }">
            <span v-if="row.score != null" class="score-text">{{ row.score }}</span>
            <span v-else>-</span>
          </template>
        </el-table-column>
        <el-table-column label="技能标签" min-width="200">
          <template #default="{ row }">
            <el-tag
              v-for="tag in splitTags(row.skillTags)"
              :key="tag"
              size="small"
              style="margin-right: 4px; margin-bottom: 2px;"
            >{{ tag }}</el-tag>
            <span v-if="!splitTags(row.skillTags).length">-</span>
          </template>
        </el-table-column>
        <el-table-column label="分析状态" width="100" align="center">
          <template #default="{ row }">
            <dict-tag :options="knows_analysis_status" :value="row.analysisStatus" />
          </template>
        </el-table-column>
        <el-table-column label="上传时间" align="center" prop="createTime" width="160">
          <template #default="{ row }">
            <span>{{ parseTime(row.createTime) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" align="center" width="290" class-name="small-padding fixed-width">
          <template #default="{ row }">
            <el-tooltip content="查看报告" placement="top">
              <el-button link type="primary" icon="View" @click="openReport(row)" v-hasPermi="['knows:resume:query']" />
            </el-tooltip>
            <el-tooltip content="重新分析" placement="top">
              <el-button link type="primary" icon="Refresh" @click="openReanalyze(row)" v-hasPermi="['knows:resume:analyze']" />
            </el-tooltip>
            <el-tooltip content="下载原文件" placement="top">
              <el-button link type="primary" icon="Download" @click="handleDownload(row)" v-hasPermi="['knows:resume:query']" />
            </el-tooltip>
            <el-tooltip content="重命名" placement="top">
              <el-button link type="primary" icon="Edit" @click="openRename(row)" v-hasPermi="['knows:resume:edit']" />
            </el-tooltip>
            <el-tooltip content="删除" placement="top">
              <el-button link type="primary" icon="Delete" @click="handleDelete(row)" v-hasPermi="['knows:resume:remove']" />
            </el-tooltip>
          </template>
        </el-table-column>
        <template #empty>
          <el-empty description="暂无简历，点击「上传简历」开始分析" />
        </template>
      </el-table>

      <pagination
        v-show="total > 0"
        :total="total"
        v-model:page="queryParams.pageNum"
        v-model:limit="queryParams.pageSize"
        @pagination="getList"
      />
    </div>

    <!-- 上传简历 -->
    <el-dialog title="上传简历并分析" v-model="uploadOpen" width="600px" append-to-body>
      <el-form :model="uploadForm" label-width="110px">
        <el-form-item label="简历文件" required>
          <el-upload
            ref="uploadComponent"
            :auto-upload="false"
            :show-file-list="true"
            :limit="1"
            :on-change="handleFileChange"
            accept=".pdf,.docx,.txt,.md"
          >
            <el-button type="primary" icon="FolderOpened">选择文件</el-button>
            <template #tip>
              <p class="upload-tip">支持 pdf / docx / txt / md，单文件 ≤ 10MB；扫描件 PDF 无法提取文字，请改用 DOCX</p>
            </template>
          </el-upload>
        </el-form-item>
        <el-form-item label="简历名称">
          <el-input v-model="uploadForm.resumeName" placeholder="留空则取文件名" maxlength="100" />
        </el-form-item>
        <el-form-item label="目标岗位方向">
          <el-select v-model="uploadForm.targetCareerId" placeholder="不指定（通用体检）" clearable filterable style="width: 100%">
            <el-option v-for="c in careerOptions" :key="c.careerId" :label="c.careerName" :value="c.careerId" />
          </el-select>
        </el-form-item>
        <el-form-item label="目标岗位JD">
          <el-input
            v-model="uploadForm.targetJd"
            type="textarea"
            :rows="5"
            placeholder="可选：粘贴目标岗位 JD，分析将额外给出匹配度判断"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <div class="dialog-footer">
          <el-button type="primary" :loading="uploadLoading" @click="submitUpload">上传并分析</el-button>
          <el-button @click="uploadOpen = false">取 消</el-button>
        </div>
      </template>
    </el-dialog>

    <!-- 重新分析（可换方向/JD） -->
    <el-dialog title="重新分析简历" v-model="reanalyzeOpen" width="600px" append-to-body>
      <el-form :model="reanalyzeForm" label-width="110px">
        <el-form-item label="简历">
          <span>{{ reanalyzeForm.resumeName }}</span>
        </el-form-item>
        <el-form-item label="目标岗位方向">
          <el-select v-model="reanalyzeForm.targetCareerId" placeholder="不指定（通用体检）" clearable filterable style="width: 100%">
            <el-option v-for="c in careerOptions" :key="c.careerId" :label="c.careerName" :value="c.careerId" />
          </el-select>
        </el-form-item>
        <el-form-item label="目标岗位JD">
          <el-input v-model="reanalyzeForm.targetJd" type="textarea" :rows="5" placeholder="可选：粘贴目标岗位 JD" />
        </el-form-item>
      </el-form>
      <template #footer>
        <div class="dialog-footer">
          <el-button type="primary" :loading="reanalyzeLoading" @click="submitReanalyze">开始分析</el-button>
          <el-button @click="reanalyzeOpen = false">取 消</el-button>
        </div>
      </template>
    </el-dialog>

    <!-- 重命名 -->
    <el-dialog title="重命名简历" v-model="renameOpen" width="460px" append-to-body>
      <el-form :model="renameForm" label-width="90px">
        <el-form-item label="简历名称">
          <el-input v-model="renameForm.resumeName" maxlength="100" show-word-limit />
        </el-form-item>
      </el-form>
      <template #footer>
        <div class="dialog-footer">
          <el-button type="primary" :loading="renameLoading" @click="submitRename">确 定</el-button>
          <el-button @click="renameOpen = false">取 消</el-button>
        </div>
      </template>
    </el-dialog>

    <!-- 分析报告抽屉 -->
    <el-drawer v-model="drawerVisible" :title="'简历分析 · ' + (detail.resumeName || '')" size="58%" destroy-on-close>
      <div v-loading="detailLoading">
        <div class="drawer-toolbar">
          <el-button plain icon="Download" @click="handleDownload(detail)" v-hasPermi="['knows:resume:query']">下载原文件</el-button>
          <el-button plain icon="Refresh" @click="openReanalyze(detail)" v-hasPermi="['knows:resume:analyze']">重新分析</el-button>
          <el-button
            class="btn-brand"
            icon="VideoPlay"
            :disabled="detail.analysisStatus !== '1'"
            @click="startInterview"
            v-hasPermi="['knows:session:create']"
          >用这份简历开始面试</el-button>
        </div>

        <el-descriptions :column="2" border size="small">
          <el-descriptions-item label="原文件">{{ detail.fileName || '-' }}</el-descriptions-item>
          <el-descriptions-item label="文件类型">{{ (detail.fileType || '-').toUpperCase() }}</el-descriptions-item>
          <el-descriptions-item label="文件大小">{{ formatSize(detail.fileSize) }}</el-descriptions-item>
          <el-descriptions-item label="解析字数">{{ detail.textLength ?? '-' }}</el-descriptions-item>
          <el-descriptions-item label="目标方向">{{ detail.targetCareerName || '未指定' }}</el-descriptions-item>
          <el-descriptions-item label="综合评分">
            <span v-if="detail.score != null" class="score-text">{{ detail.score }}</span>
            <span v-else>-</span>
          </el-descriptions-item>
        </el-descriptions>

        <div v-if="splitTags(detail.skillTags).length" class="tag-row">
          <span class="tag-label">技能标签</span>
          <el-tag v-for="tag in splitTags(detail.skillTags)" :key="tag" size="small" style="margin-right: 6px; margin-bottom: 4px;">
            {{ tag }}
          </el-tag>
        </div>

        <!-- 分析三态 -->
        <div v-if="detail.analysisStatus === '0'" class="report-box report-pending">
          <div class="report-title">简历体检报告</div>
          <div class="report-loading">
            <el-icon class="is-loading"><Loading /></el-icon>
            <span>AI 正在分析简历…（通常 20~60 秒，可关闭抽屉稍后回来看）</span>
          </div>
        </div>
        <div v-else-if="detail.analysisStatus === '2'" class="report-box report-failed">
          <div class="report-title">简历体检报告</div>
          <div class="report-fail-row">
            <span>生成失败：{{ latestError || 'AI 服务异常' }}</span>
            <el-button link type="primary" :loading="retrying" @click="handleRetry">重新生成</el-button>
          </div>
        </div>
        <div v-else-if="detail.report" class="report-box">
          <div class="report-title">简历体检报告</div>
          <div class="markdown-body" v-html="renderedReport"></div>
        </div>

        <el-collapse v-if="detail.rawText" class="raw-collapse">
          <el-collapse-item title="查看解析原文" name="raw">
            <div class="raw-text">{{ detail.rawText }}</div>
          </el-collapse-item>
        </el-collapse>
      </div>
    </el-drawer>
  </div>
</template>

<script setup name="KnowsResume">
import { renderSafeMarkdown } from '@/utils/sanitize'
import { Loading } from '@element-plus/icons-vue'
import {
  listResume, getResume, uploadResume, reanalyzeResume, getResumeAnalysis,
  retryResumeAnalysis, updateResume, delResume, downloadResume
} from '@/api/knows/resume'
import { listAvailableCareers } from '@/api/knows/career'
import { useRouter } from 'vue-router'

const { proxy } = getCurrentInstance()
const router = useRouter()
const { knows_analysis_status } = useDict('knows_analysis_status')

const resumeList = ref([])
const loading = ref(true)
const showSearch = ref(true)
const total = ref(0)

/** 上传 */
const uploadOpen = ref(false)
const uploadLoading = ref(false)
const uploadForm = reactive({ file: null, resumeName: '', targetCareerId: undefined, targetJd: '' })

/** 重新分析 */
const reanalyzeOpen = ref(false)
const reanalyzeLoading = ref(false)
const reanalyzeForm = reactive({ resumeId: undefined, resumeName: '', targetCareerId: undefined, targetJd: '' })

/** 重命名 */
const renameOpen = ref(false)
const renameLoading = ref(false)
const renameForm = reactive({ resumeId: undefined, resumeName: '' })

/** 报告抽屉 */
const drawerVisible = ref(false)
const detailLoading = ref(false)
const detail = ref({})
const retrying = ref(false)
let pollTimer = null
const queryParams = ref({
  pageNum: 1,
  pageSize: 10,
  resumeName: undefined,
  analysisStatus: undefined
})
/** 职业下拉（目标方向） */
const careerOptions = ref([])
const renderedReport = computed(() => detail.value.report
  ? renderSafeMarkdown(detail.value.report)
  : '')

const latestError = computed(() => detail.value.analysisError || '')

function splitTags(tags) {
  return (tags || '').split(',').map(t => t.trim()).filter(Boolean)
}

function formatSize(size) {
  if (size == null) return '-'
  if (size < 1024) return size + ' B'
  if (size < 1024 * 1024) return (size / 1024).toFixed(1) + ' KB'
  return (size / 1024 / 1024).toFixed(2) + ' MB'
}

function loadCareers() {
  listAvailableCareers().then(res => {
    careerOptions.value = res.data || []
  }).catch(() => {})
}

function getList() {
  loading.value = true
  listResume(queryParams.value).then(response => {
    resumeList.value = response.rows || []
    total.value = response.total || 0
    loading.value = false
  }).catch(() => { loading.value = false })
}

function handleQuery() {
  queryParams.value.pageNum = 1
  getList()
}

function resetQuery() {
  proxy.resetForm('queryRef')
  handleQuery()
}

// ---------------- 上传 ----------------

function handleUpload() {
  uploadForm.file = null
  uploadForm.resumeName = ''
  uploadForm.targetCareerId = undefined
  uploadForm.targetJd = ''
  if (proxy.$refs.uploadComponent) {
    proxy.$refs.uploadComponent.clearFiles()
  }
  uploadOpen.value = true
}

function handleFileChange(uploadFile) {
  uploadForm.file = uploadFile.raw
}

function submitUpload() {
  if (!uploadForm.file) {
    proxy.$modal.msgError('请选择简历文件')
    return
  }
  uploadLoading.value = true
  const formData = new FormData()
  formData.append('file', uploadForm.file)
  if (uploadForm.resumeName) formData.append('resumeName', uploadForm.resumeName)
  if (uploadForm.targetCareerId != null) formData.append('targetCareerId', uploadForm.targetCareerId)
  if (uploadForm.targetJd) formData.append('targetJd', uploadForm.targetJd)

  uploadResume(formData).then(response => {
    uploadOpen.value = false
    proxy.$modal.msgSuccess('上传成功，AI 正在分析简历')
    getList()
    // 直接打开抽屉并进入轮询，用户可即时看到生成进度
    const analysisId = response.data && response.data.analysisId
    const resumeId = response.data && response.data.resumeId
    if (resumeId) {
      openReport({ resumeId }, analysisId)
    }
  }).catch(() => {}).finally(() => {
    uploadLoading.value = false
  })
}

// ---------------- 报告抽屉与轮询 ----------------

async function openReport(row, analysisId) {
  stopPoll()
  drawerVisible.value = true
  detailLoading.value = true
  detail.value = {}
  try {
    const res = await getResume(row.resumeId)
    detail.value = res.data || {}
    if (analysisId) {
      detail.value.analysisId = analysisId
    }
    if (detail.value.analysisStatus === '0') {
      startPoll()
    }
  } catch (e) {
    proxy.$modal.msgError('简历详情加载失败')
  } finally {
    detailLoading.value = false
  }
}

/** 轮询分析结果：2s/次，至 已生成/失败 或超时(150s)停止 */
function startPoll() {
  stopPoll()
  let attempts = 0
  pollTimer = setInterval(async () => {
    if (!drawerVisible.value || ++attempts > 75) {
      stopPoll()
      return
    }
    try {
      const analysisId = detail.value.analysisId
      if (!analysisId) {
        stopPoll()
        return
      }
      const res = await getResumeAnalysis(analysisId)
      const fresh = res.data || {}
      if (fresh.status === '1' || fresh.status === '2') {
        // 终态：回读详情（同时刷新报告/评分/标签）
        const full = await getResume(detail.value.resumeId)
        detail.value = full.data || detail.value
        detail.value.analysisId = analysisId
        stopPoll()
        getList()
        if (fresh.status === '1') {
          proxy.$modal.msgSuccess('简历分析完成')
        }
      }
    } catch (e) {
      // 网络抖动忽略，等下一个周期
    }
  }, 2000)
}

function stopPoll() {
  if (pollTimer) {
    clearInterval(pollTimer)
    pollTimer = null
  }
}

async function handleRetry() {
  const analysisId = detail.value.analysisId
  if (!analysisId) return
  retrying.value = true
  try {
    await retryResumeAnalysis(analysisId)
    detail.value.analysisStatus = '0'
    detail.value.analysisError = ''
    proxy.$modal.msgSuccess('已提交重新生成')
    startPoll()
  } catch (e) {
    proxy.$modal.msgError('重试失败，请稍后再试')
  } finally {
    retrying.value = false
  }
}

/** 用这份简历开始面试：跳向导并预选简历 */
function startInterview() {
  router.push({ path: '/knows/start', query: { resumeId: detail.value.resumeId } })
}

// ---------------- 重新分析 / 重命名 ----------------

function openReanalyze(row) {
  reanalyzeForm.resumeId = row.resumeId
  reanalyzeForm.resumeName = row.resumeName
  reanalyzeForm.targetCareerId = row.targetCareerId
  reanalyzeForm.targetJd = ''
  reanalyzeOpen.value = true
}

function submitReanalyze() {
  reanalyzeLoading.value = true
  reanalyzeResume(reanalyzeForm.resumeId, {
    targetCareerId: reanalyzeForm.targetCareerId,
    targetJd: reanalyzeForm.targetJd
  }).then(response => {
    reanalyzeOpen.value = false
    proxy.$modal.msgSuccess('已提交分析，稍后查看报告')
    getList()
    if (drawerVisible.value && detail.value.resumeId === reanalyzeForm.resumeId) {
      detail.value.analysisStatus = '0'
      detail.value.analysisId = response.data && response.data.analysisId
      startPoll()
    }
  }).catch(() => {}).finally(() => {
    reanalyzeLoading.value = false
  })
}

function openRename(row) {
  renameForm.resumeId = row.resumeId
  renameForm.resumeName = row.resumeName
  renameOpen.value = true
}

function submitRename() {
  if (!renameForm.resumeName) {
    proxy.$modal.msgError('简历名称不能为空')
    return
  }
  renameLoading.value = true
  updateResume({ resumeId: renameForm.resumeId, resumeName: renameForm.resumeName }).then(() => {
    proxy.$modal.msgSuccess('修改成功')
    renameOpen.value = false
    getList()
  }).catch(() => {}).finally(() => {
    renameLoading.value = false
  })
}

// ---------------- 下载 / 删除 ----------------

function handleDownload(row) {
  if (!row || !row.resumeId) return
  const ext = row.fileType || 'pdf'
  downloadResume(row.resumeId, (row.resumeName || 'resume') + '.' + ext)
    .then(() => proxy.$modal.msgSuccess('下载成功'))
    .catch(() => proxy.$modal.msgError('下载失败，请稍后重试'))
}

function handleDelete(row) {
  proxy.$modal.confirm('是否确认删除简历「' + row.resumeName + '」？删除后原文件与全部分析报告将一并移除。')
    .then(() => delResume(row.resumeId))
    .then(() => {
      getList()
      proxy.$modal.msgSuccess('删除成功')
    }).catch(() => {})
}

onMounted(() => {
  loadCareers()
  getList()
})

/** 抽屉关闭停止轮询，页面卸载清理定时器 */
watch(() => drawerVisible.value, (v) => { if (!v) stopPoll() })
onBeforeUnmount(stopPoll)
</script>

<style scoped lang="scss">
.resume-page {
  padding: 20px 24px;
}

.resume-card {
  padding: 20px;
  background: #fff;
  border: 1px solid #e5e6eb;
  border-radius: 16px;

  :deep(.el-form--inline .el-form-item) {
    margin-right: 18px;
    margin-bottom: 18px;
  }
  :deep(.el-form--inline .el-form-item:last-child) {
    margin-right: 0;
  }
  .mb8 {
    margin-bottom: 14px;
  }
  :deep(.el-table) {
    --el-table-border-color: #f0f1f5;
    --el-table-header-bg-color: #f7f8fa;
    --el-table-header-text-color: #4e5969;
    border-radius: 12px;
    overflow: hidden;
  }
  :deep(.pagination-container) {
    padding-top: 18px;
  }
}

.btn-brand {
  border-radius: 8px;
  --el-button-bg-color: #165dff;
  --el-button-border-color: #165dff;
  --el-button-text-color: #fff;
  --el-button-hover-bg-color: #367bff;
  --el-button-hover-border-color: #367bff;
  --el-button-hover-text-color: #fff;
  --el-button-active-bg-color: #0e4fd4;
  --el-button-active-border-color: #0e4fd4;
}

.upload-tip {
  font-size: 12px;
  color: #999;
  margin: 4px 0 0;
  line-height: 1.6;
}

.score-text {
  font-weight: 600;
  color: #165dff;
}

.drawer-toolbar {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  margin-bottom: 12px;
}

.tag-row {
  margin-top: 14px;
}
.tag-label {
  margin-right: 10px;
  font-weight: 600;
  color: #1d2129;
}

.report-box {
  margin-top: 16px;
  padding: 14px 16px;
  background: #f7f8fa;
  border-radius: 8px;
}
.report-title {
  font-weight: 600;
  margin-bottom: 8px;
  color: #1d2129;
}
.report-pending {
  background: #e8f3ff;
}
.report-loading {
  display: flex;
  align-items: center;
  gap: 8px;
  color: #4e5969;
  line-height: 1.7;
}
.report-failed {
  background: #fff7e8;
}
.report-fail-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  color: #4e5969;
  line-height: 1.7;
}

/* Markdown 报告渲染 */
.markdown-body {
  line-height: 1.75;
  color: #1d2129;
  word-break: break-word;

  :deep(h1),
  :deep(h2) {
    margin: 14px 0 8px;
    font-size: 15px;
    color: #165dff;
  }
  :deep(h3) {
    margin: 12px 0 6px;
    font-size: 14px;
  }
  :deep(p) {
    margin: 6px 0;
  }
  :deep(ul),
  :deep(ol) {
    padding-left: 20px;
    margin: 6px 0;
  }
  :deep(li) {
    margin: 4px 0;
  }
  :deep(strong) {
    color: #1d2129;
  }
  :deep(code) {
    padding: 1px 4px;
    background: #f2f3f5;
    border-radius: 4px;
    font-size: 12px;
  }
}

.raw-collapse {
  margin-top: 14px;
}
.raw-text {
  white-space: pre-wrap;
  word-break: break-word;
  font-size: 12px;
  color: #4e5969;
  line-height: 1.7;
  max-height: 320px;
  overflow: auto;
}
</style>
