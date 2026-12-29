<template>
  <el-drawer
    :model-value="modelValue"
    title="知识文档异步入库状态"
    size="min(940px, 94vw)"
    destroy-on-close
    class="knows-admin-layer"
    modal-class="knows-admin-layer-overlay"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <div class="ingest-drawer knows-ui-admin-table">
      <div class="ingest-toolbar">
        <el-input
          v-model="query.title"
          placeholder="搜索文档标题"
          clearable
          style="width: 200px"
          @keyup.enter="handleQuery"
        />
        <el-select v-model="query.status" placeholder="入库状态" clearable popper-class="knows-admin-layer" style="width: 140px" @change="handleQuery">
          <el-option v-for="item in statusOptions" :key="item.value" :label="item.label" :value="item.value" />
        </el-select>
        <KnowsButton type="primary" icon="search" :loading="loading" @click="handleQuery">查询</KnowsButton>
        <KnowsButton icon="refresh" :loading="loading" @click="loadDocuments">刷新</KnowsButton>
        <KnowsButton
          type="warning"
          plain
          icon="check-circle"
          class="reconcile-btn"
          :loading="reconciling"
          v-hasPermi="['knows:rag:reconcile']"
          @click="handleReconcile"
        >
          执行向量对账
        </KnowsButton>
      </div>

      <el-alert
        v-if="reconcileReport"
        type="info"
        show-icon
        closable
        class="reconcile-alert"
        :title="reconcileTitle"
        :description="reconcileDesc"
        @close="reconcileReport = null"
      />

      <el-table v-loading="loading" :data="docList" empty-text="暂无知识文档入库记录">
        <el-table-column label="文档ID" prop="docId" width="84" align="center" />
        <el-table-column label="文档标题" prop="title" min-width="170" show-overflow-tooltip />
        <el-table-column label="类型" prop="sourceFileType" width="76" align="center">
          <template #default="{ row }">{{ (row.sourceFileType || '-').toUpperCase() }}</template>
        </el-table-column>
        <el-table-column label="状态" prop="status" width="112" align="center">
          <template #default="{ row }">
            <KnowsChip :tone="statusTone(row.status)" size="sm">{{ statusLabel(row.status) }}</KnowsChip>
          </template>
        </el-table-column>
        <el-table-column label="版本 / 切片" width="106" align="center">
          <template #default="{ row }">v{{ row.version ?? 1 }} / {{ row.chunkCount ?? 0 }}</template>
        </el-table-column>
        <el-table-column label="异常信息" min-width="170" show-overflow-tooltip>
          <template #default="{ row }">
            <span v-if="row.errorCode || row.errorMsg" class="err-text">
              {{ [row.errorCode, row.errorMsg].filter(Boolean).join('：') }}
            </span>
            <span v-else class="muted-text">-</span>
          </template>
        </el-table-column>
        <el-table-column label="更新时间" prop="updateTime" width="160" align="center">
          <template #default="{ row }">{{ parseTime(row.updateTime || row.createTime) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="104" align="center" fixed="right">
          <template #default="{ row }">
            <KnowsButton
              type="text"
              size="sm"
              :loading="retryingId === row.docId"
              :disabled="row.status === 'PROCESSING' || row.status === 'DELETED'"
              v-hasPermi="['knows:knowledge:edit']"
              @click="handleRetry(row)"
            >
              重试入库
            </KnowsButton>
          </template>
        </el-table-column>
      </el-table>

      <div class="ingest-pager" v-if="total > 0">
        <el-pagination
          background
          layout="total, prev, pager, next"
          :total="total"
          v-model:current-page="query.pageNum"
          v-model:page-size="query.pageSize"
          @current-change="loadDocuments"
        />
      </div>
    </div>
  </el-drawer>
</template>

<script setup name="DocumentIngestDrawer">
import { getErrorMessage } from '@knows/contracts/errors'
import { listKnowledgeDocuments, retryKnowledgeDocument, reconcileRagIndex } from '@/api/knows/usage'
import { parseTime } from '@/utils/ruoyi'
import KnowsButton from '@/components/KnowsUI/KnowsButton.vue'
import KnowsChip from '@/components/KnowsUI/KnowsChip.vue'
import { knowsConfirm, knowsMessage, KNOWS_ADMIN_LAYER } from '@/knows-core/feedback'

const props = defineProps({
  modelValue: { type: Boolean, default: false }
})
const emit = defineEmits(['update:modelValue'])

const statusOptions = [
  { value: 'UPLOADED', label: '已上传' },
  { value: 'PROCESSING', label: '入库中' },
  { value: 'READY', label: '已就绪' },
  { value: 'FAILED', label: '入库失败' },
  { value: 'DELETED', label: '已删除' }
]

const loading = ref(false)
const reconciling = ref(false)
const retryingId = ref(null)
const docList = ref([])
const total = ref(0)
const reconcileReport = ref(null)
const query = reactive({ title: '', status: '', pageNum: 1, pageSize: 10 })

const reconcileTitle = computed(() => {
  const r = reconcileReport.value
  if (!r) return ''
  return r.vectorStoreEnabled ? `向量对账完成（集合：${r.collectionName || '-'}）` : '向量库未启用，仅统计 MySQL 就绪切片'
})

const reconcileDesc = computed(() => {
  const r = reconcileReport.value
  if (!r) return ''
  return `DB 就绪切片 ${r.dbReadyCount ?? 0}，Qdrant 向量点 ${r.qdrantPointCount ?? 0}，清理孤儿点 ${r.orphanDeleted ?? 0}，补投缺失文档 ${r.missingDocsEnqueued ?? 0}`
})

function statusLabel(status) {
  return statusOptions.find((item) => item.value === status)?.label || status || '-'
}

function statusTone(status) {
  if (status === 'READY') return 'success'
  if (status === 'PROCESSING') return 'warning'
  if (status === 'FAILED') return 'danger'
  return 'neutral'
}

async function loadDocuments() {
  loading.value = true
  try {
    const res = await listKnowledgeDocuments({
      title: query.title || undefined,
      status: query.status || undefined,
      pageNum: query.pageNum,
      pageSize: query.pageSize
    })
    docList.value = res?.rows || res?.data?.records || []
    total.value = Number(res?.total ?? res?.data?.total ?? docList.value.length)
  } catch (err) {
    knowsMessage({ type: 'error', message: getErrorMessage(err?.code, err?.message || '查询文档入库状态失败') }, KNOWS_ADMIN_LAYER)
  } finally {
    loading.value = false
  }
}

function handleQuery() {
  query.pageNum = 1
  loadDocuments()
}

async function handleRetry(row) {
  retryingId.value = row.docId
  try {
    await retryKnowledgeDocument(row.docId)
    knowsMessage({ type: 'success', message: `已重新提交文档 #${row.docId} 入库任务` }, KNOWS_ADMIN_LAYER)
    await loadDocuments()
  } catch (err) {
    knowsMessage({ type: 'error', message: getErrorMessage(err?.code, err?.message || '重试入库失败') }, KNOWS_ADMIN_LAYER)
  } finally {
    retryingId.value = null
  }
}

async function handleReconcile() {
  try {
    await knowsConfirm('将比对 MySQL 就绪切片与 Qdrant 向量点，清理孤儿点并补投缺失文档，确认执行？', '向量对账', { type: 'warning' }, KNOWS_ADMIN_LAYER)
  } catch {
    return
  }
  reconciling.value = true
  try {
    const res = await reconcileRagIndex()
    reconcileReport.value = res?.data ?? res
    knowsMessage({ type: 'success', message: '向量对账已执行完成' }, KNOWS_ADMIN_LAYER)
    await loadDocuments()
  } catch (err) {
    knowsMessage({ type: 'error', message: getErrorMessage(err?.code, err?.message || '向量对账执行失败') }, KNOWS_ADMIN_LAYER)
  } finally {
    reconciling.value = false
  }
}

watch(() => props.modelValue, (visible) => {
  if (visible) {
    loadDocuments()
  }
})
</script>

<style scoped lang="scss">
.ingest-drawer {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.ingest-toolbar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
}

.reconcile-btn {
  margin-left: auto;
}

.reconcile-alert {
  margin-bottom: 2px;
}

.err-text {
  color: var(--el-color-danger);
  font-size: 12px;
}

.muted-text {
  color: var(--el-text-color-placeholder);
}

.ingest-pager {
  display: flex;
  justify-content: flex-end;
  padding-top: 6px;
}
</style>
