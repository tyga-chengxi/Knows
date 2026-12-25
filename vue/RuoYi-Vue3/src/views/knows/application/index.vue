<template>
  <div class="app-container application-page">
    <!-- 统计看板 -->
    <div class="stat-cards">
      <div class="stat-card">
        <div class="stat-label">投递总数</div>
        <div class="stat-value">{{ stats.total }}</div>
      </div>
      <div class="stat-card">
        <div class="stat-label">推进中</div>
        <div class="stat-value">{{ stats.interviewing }}</div>
        <div class="stat-sub">笔试及以后</div>
      </div>
      <div class="stat-card">
        <div class="stat-label">笔试通过率</div>
        <div class="stat-value">{{ stats.progressRate }}<span class="stat-unit">%</span></div>
        <div class="stat-sub">进入笔试及以后占比</div>
      </div>
      <div class="stat-card stat-offer">
        <div class="stat-label">Offer</div>
        <div class="stat-value">{{ stats.offerCount }}</div>
        <div class="stat-sub">已挂 / 放弃 {{ stats.closedCount }}</div>
      </div>
    </div>

    <div class="stat-panels">
      <div class="panel">
        <div class="panel-title">进度漏斗</div>
        <div v-if="stats.byStatus.length" class="bar-list">
          <div v-for="item in stats.byStatus" :key="item.key" class="bar-row">
            <span class="bar-name">{{ statusLabel(item.key) }}</span>
            <el-progress
              :percentage="percent(item.count, funnelMax)"
              :stroke-width="10"
              :show-text="false"
              :color="statusColor(item.key)"
              class="bar-track"
            />
            <span class="bar-count">{{ item.count }}</span>
          </div>
        </div>
        <el-empty v-else description="暂无数据" :image-size="60" />
      </div>

      <div class="panel">
        <div class="panel-title">渠道分布</div>
        <div v-if="stats.byChannel.length" class="bar-list">
          <div v-for="item in stats.byChannel" :key="item.key" class="bar-row">
            <span class="bar-name">{{ channelLabel(item.key) }}</span>
            <el-progress
              :percentage="percent(item.count, channelMax)"
              :stroke-width="10"
              :show-text="false"
              color="#165dff"
              class="bar-track"
            />
            <span class="bar-count">{{ item.count }}</span>
          </div>
        </div>
        <el-empty v-else description="暂无数据" :image-size="60" />
      </div>

      <div class="panel">
        <div class="panel-title">近6月投递量</div>
        <div class="month-chart">
          <div v-for="m in stats.monthly" :key="m.month" class="month-col">
            <div class="month-bar-wrap">
              <div class="month-bar" :style="{ height: percent(m.count, monthMax) + '%' }" :title="m.count + ' 条'"></div>
            </div>
            <div class="month-label">{{ m.month.slice(5) }}月</div>
            <div class="month-count">{{ m.count }}</div>
          </div>
        </div>
      </div>
    </div>

    <!-- 提醒状态提示（通知开关在个人中心，这里只做状态透出与跳转） -->
    <div v-if="notifyHint" class="notify-hint">
      <el-alert :type="reminderEnabled ? 'success' : 'info'" :closable="false" show-icon>
        <template #title>
          {{ notifyHint }}
          <el-button link type="primary" @click="goNotifySetting">去设置</el-button>
        </template>
      </el-alert>
    </div>

    <!-- 待跟进 -->
    <div v-if="stats.upcoming.length" class="panel upcoming-panel">
      <div class="panel-title">待跟进（按日期升序）</div>
      <div class="upcoming-list">
        <div v-for="u in stats.upcoming" :key="u.applicationId" class="upcoming-item" :class="{ overdue: isOverdue(u.nextDate) }">
          <span class="up-company">{{ u.companyName }}</span>
          <span class="up-position">{{ u.positionName || '-' }}</span>
          <dict-tag :options="knows_apply_status" :value="u.status" />
          <span class="up-action">{{ u.nextAction || '待跟进' }}</span>
          <span class="up-date">{{ u.nextDate }}{{ isOverdue(u.nextDate) ? '（已逾期）' : '' }}</span>
        </div>
      </div>
    </div>

    <!-- 列表 -->
    <div class="application-card">
      <el-form :model="queryParams" ref="queryRef" v-show="showSearch" :inline="true" label-width="80px" class="search-form">
        <el-form-item label="公司名称" prop="companyName">
          <el-input v-model="queryParams.companyName" placeholder="请输入公司名称" clearable style="width: 180px" @keyup.enter="handleQuery" />
        </el-form-item>
        <el-form-item label="岗位" prop="positionName">
          <el-input v-model="queryParams.positionName" placeholder="请输入岗位" clearable style="width: 160px" @keyup.enter="handleQuery" />
        </el-form-item>
        <el-form-item label="进度" prop="status">
          <el-select v-model="queryParams.status" placeholder="全部" clearable style="width: 130px">
            <el-option v-for="dict in knows_apply_status" :key="dict.value" :label="dict.label" :value="dict.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="渠道" prop="channel">
          <el-select v-model="queryParams.channel" placeholder="全部" clearable style="width: 130px">
            <el-option v-for="dict in knows_apply_channel" :key="dict.value" :label="dict.label" :value="dict.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="投递日期">
          <el-date-picker
            v-model="dateRange"
            type="daterange"
            value-format="YYYY-MM-DD"
            range-separator="至"
            start-placeholder="开始日期"
            end-placeholder="结束日期"
            style="width: 240px"
          />
        </el-form-item>
        <el-form-item>
          <el-button class="btn-brand" icon="Search" @click="handleQuery">搜索</el-button>
          <el-button icon="Refresh" @click="resetQuery">重置</el-button>
        </el-form-item>
      </el-form>

      <el-row :gutter="10" class="mb8">
        <el-col :span="1.5">
          <el-button class="btn-brand" icon="Plus" @click="handleAdd" v-hasPermi="['knows:application:add']">新增投递</el-button>
        </el-col>
        <el-col :span="1.5">
          <el-button plain icon="Download" @click="handleExport" v-hasPermi="['knows:application:export']">导出Excel</el-button>
        </el-col>
        <right-toolbar v-model:showSearch="showSearch" @queryTable="getList" />
      </el-row>

      <el-table v-loading="loading" :data="applicationList" @selection-change="handleSelectionChange">
        <el-table-column label="公司名称" prop="companyName" min-width="150" :show-overflow-tooltip="true" />
        <el-table-column label="投递岗位" prop="positionName" min-width="140" :show-overflow-tooltip="true">
          <template #default="{ row }">{{ row.positionName || '-' }}</template>
        </el-table-column>
        <el-table-column label="城市" prop="city" width="100">
          <template #default="{ row }">{{ row.city || '-' }}</template>
        </el-table-column>
        <el-table-column label="渠道" width="110" align="center">
          <template #default="{ row }">
            <dict-tag :options="knows_apply_channel" :value="row.channel" />
          </template>
        </el-table-column>
        <el-table-column label="进度" width="100" align="center">
          <template #default="{ row }">
            <dict-tag :options="knows_apply_status" :value="row.status" />
          </template>
        </el-table-column>
        <el-table-column label="投递日期" width="110" align="center">
          <template #default="{ row }">{{ row.applyDate || '-' }}</template>
        </el-table-column>
        <el-table-column label="下一步" prop="nextAction" min-width="140" :show-overflow-tooltip="true">
          <template #default="{ row }">{{ row.nextAction || '-' }}</template>
        </el-table-column>
        <el-table-column label="跟进日期" width="120" align="center">
          <template #default="{ row }">
            <span :class="{ 'date-overdue': isOverdue(row.nextDate) }">{{ row.nextDate || '-' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="关联简历" width="100" align="center">
          <template #default="{ row }">{{ row.resumeId ? '已关联' : '-' }}</template>
        </el-table-column>
        <el-table-column label="操作" align="center" width="200" class-name="small-padding fixed-width">
          <template #default="{ row }">
            <el-tooltip content="进度时间线" placement="top">
              <el-button link type="primary" icon="Clock" @click="openTimeline(row)" v-hasPermi="['knows:application:query']" />
            </el-tooltip>
            <el-tooltip content="修改" placement="top">
              <el-button link type="primary" icon="Edit" @click="handleUpdate(row)" v-hasPermi="['knows:application:edit']" />
            </el-tooltip>
            <el-tooltip content="删除" placement="top">
              <el-button link type="primary" icon="Delete" @click="handleDelete(row)" v-hasPermi="['knows:application:remove']" />
            </el-tooltip>
          </template>
        </el-table-column>
        <template #empty>
          <el-empty description="暂无投递记录，点击「新增投递」开始记录秋招进度" />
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

    <!-- 新增/修改 -->
    <el-dialog :title="title" v-model="open" width="760px" append-to-body>
      <el-form ref="applicationRef" :model="form" :rules="rules" label-width="100px">
        <el-row :gutter="20">
          <el-col :span="12">
            <el-form-item label="公司名称" prop="companyName">
              <el-input v-model="form.companyName" placeholder="请输入公司名称" maxlength="100" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="投递岗位" prop="positionName">
              <el-input v-model="form.positionName" placeholder="如：Java后端开发" maxlength="100" />
            </el-form-item>
          </el-col>
        </el-row>
        <el-row :gutter="20">
          <el-col :span="12">
            <el-form-item label="工作城市" prop="city">
              <el-input v-model="form.city" placeholder="如：北京" maxlength="50" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="薪资范围" prop="salaryRange">
              <el-input v-model="form.salaryRange" placeholder="如：20k-30k" maxlength="50" />
            </el-form-item>
          </el-col>
        </el-row>
        <el-row :gutter="20">
          <el-col :span="12">
            <el-form-item label="投递渠道" prop="channel">
              <el-select v-model="form.channel" placeholder="请选择渠道" style="width: 100%">
                <el-option v-for="dict in knows_apply_channel" :key="dict.value" :label="dict.label" :value="dict.value" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="进度状态" prop="status">
              <el-select v-model="form.status" placeholder="请选择进度" style="width: 100%">
                <el-option v-for="dict in knows_apply_status" :key="dict.value" :label="dict.label" :value="dict.value" />
              </el-select>
            </el-form-item>
          </el-col>
        </el-row>
        <el-row :gutter="20">
          <el-col :span="12">
            <el-form-item label="投递日期" prop="applyDate">
              <el-date-picker v-model="form.applyDate" type="date" value-format="YYYY-MM-DD" placeholder="选择日期" style="width: 100%" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="关联简历" prop="resumeId">
              <el-select v-model="form.resumeId" placeholder="不关联" clearable filterable style="width: 100%">
                <el-option v-for="r in resumeOptions" :key="r.resumeId" :label="r.resumeName" :value="r.resumeId" />
              </el-select>
            </el-form-item>
          </el-col>
        </el-row>
        <el-row :gutter="20">
          <el-col :span="12">
            <el-form-item label="下一步" prop="nextAction">
              <el-input v-model="form.nextAction" placeholder="如：准备二面（项目深挖）" maxlength="200" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="跟进日期" prop="nextDate">
              <el-date-picker v-model="form.nextDate" type="date" value-format="YYYY-MM-DD" placeholder="选择日期" style="width: 100%" />
            </el-form-item>
          </el-col>
        </el-row>
        <el-form-item label="岗位链接" prop="jobLink">
          <el-input v-model="form.jobLink" placeholder="岗位原始链接（选填）" maxlength="500" />
        </el-form-item>
        <el-form-item label="岗位JD" prop="jdText">
          <el-input v-model="form.jdText" type="textarea" :rows="4" placeholder="粘贴 JD，便于复盘时对照（选填）" />
        </el-form-item>
        <el-form-item label="备注" prop="remark">
          <el-input v-model="form.remark" type="textarea" :rows="2" placeholder="选填" maxlength="500" />
        </el-form-item>
        <el-form-item v-if="form.applicationId" label="变更备注">
          <el-input v-model="form.eventNote" placeholder="选填：本次进度变更的说明，会记入时间线" maxlength="500" />
        </el-form-item>
      </el-form>
      <template #footer>
        <div class="dialog-footer">
          <el-button type="primary" :loading="submitting" @click="submitForm">确 定</el-button>
          <el-button @click="cancel">取 消</el-button>
        </div>
      </template>
    </el-dialog>

    <!-- 进度时间线抽屉 -->
    <el-drawer v-model="timelineVisible" :title="'投递进度 · ' + (current.companyName || '')" size="42%" destroy-on-close>
      <div v-loading="timelineLoading">
        <el-descriptions :column="2" border size="small">
          <el-descriptions-item label="岗位">{{ current.positionName || '-' }}</el-descriptions-item>
          <el-descriptions-item label="城市">{{ current.city || '-' }}</el-descriptions-item>
          <el-descriptions-item label="渠道">{{ channelLabel(current.channel) }}</el-descriptions-item>
          <el-descriptions-item label="当前进度">{{ statusLabel(current.status) }}</el-descriptions-item>
          <el-descriptions-item label="投递日期">{{ current.applyDate || '-' }}</el-descriptions-item>
          <el-descriptions-item label="跟进日期">{{ current.nextDate || '-' }}</el-descriptions-item>
        </el-descriptions>

        <div class="note-row">
          <el-input v-model="newNote" placeholder="补记一条进度备注，如：9/20 一面（技术面）" maxlength="500" @keyup.enter="submitNote" />
          <el-button type="primary" :loading="noteLoading" @click="submitNote">补记</el-button>
        </div>

        <el-timeline class="progress-timeline">
          <el-timeline-item
            v-for="ev in events"
            :key="ev.eventId"
            :timestamp="ev.eventDate || (ev.createTime || '').slice(0, 10)"
            placement="top"
            :type="eventType(ev)"
          >
            <div class="ev-title">
              <template v-if="ev.toStatus">
                状态更新：{{ ev.fromStatus ? statusLabel(ev.fromStatus) : '新建' }} → <b>{{ statusLabel(ev.toStatus) }}</b>
              </template>
              <template v-else>进度备注</template>
            </div>
            <div v-if="ev.note" class="ev-note">{{ ev.note }}</div>
            <div class="ev-time">{{ ev.createTime }}</div>
          </el-timeline-item>
          <el-empty v-if="!events.length" description="暂无进度记录" :image-size="60" />
        </el-timeline>
      </div>
    </el-drawer>
  </div>
</template>

<script setup name="KnowsApplication">
import {
  listApplication, getApplication, listApplicationEvents, applicationStats,
  addApplication, updateApplication, delApplication, addApplicationEvent
} from '@/api/knows/application'
import { listResume } from '@/api/knows/resume'
import { getNotifySetting } from '@/api/knows/notify'
import auth from '@/plugins/auth'
import { useRouter } from 'vue-router'

const { proxy } = getCurrentInstance()
const router = useRouter()
const { knows_apply_status, knows_apply_channel } = useDict('knows_apply_status', 'knows_apply_channel')

/** 投递提醒状态（开关本身在个人中心） */
const reminderEnabled = ref(false)
const notifyHint = ref('')

const applicationList = ref([])
const loading = ref(true)
const showSearch = ref(true)
const total = ref(0)
const dateRange = ref([])
const open = ref(false)
const title = ref('')
const submitting = ref(false)

/** 统计看板 */
const stats = ref({
  total: 0, interviewing: 0, offerCount: 0, closedCount: 0, progressRate: 0,
  byStatus: [], byChannel: [], monthly: [], upcoming: []
})

/** 关联简历下拉 */
const resumeOptions = ref([])

/** 时间线 */
const timelineVisible = ref(false)
const timelineLoading = ref(false)
const events = ref([])
const current = ref({})
const newNote = ref('')
const noteLoading = ref(false)

const data = reactive({
  form: {},
  queryParams: {
    pageNum: 1,
    pageSize: 10,
    companyName: undefined,
    positionName: undefined,
    status: undefined,
    channel: undefined,
    beginDate: undefined,
    endDate: undefined
  },
  rules: {
    companyName: [{ required: true, message: '公司名称不能为空', trigger: 'blur' }],
    status: [{ required: true, message: '请选择进度状态', trigger: 'change' }]
  }
})

const { queryParams, form, rules } = toRefs(data)

/** 漏斗/渠道条形图基准值 */
const funnelMax = computed(() => Math.max(1, ...stats.value.byStatus.map(i => i.count)))
const channelMax = computed(() => Math.max(1, ...stats.value.byChannel.map(i => i.count)))
const monthMax = computed(() => Math.max(1, ...stats.value.monthly.map(i => i.count)))

function percent(count, max) {
  if (!count) return 0
  return Math.max(4, Math.round((count / max) * 100))
}

function statusLabel(value) {
  if (value == null || value === '') return '-'
  const hit = (knows_apply_status.value || []).find(d => String(d.value) === String(value))
  return hit ? hit.label : String(value)
}

function channelLabel(value) {
  if (value == null || value === '') return '-'
  const hit = (knows_apply_channel.value || []).find(d => String(d.value) === String(value))
  return hit ? hit.label : String(value)
}

function statusColor(value) {
  if (String(value) === '6') return '#00b42a'
  if (String(value) === '7') return '#f53f3f'
  if (String(value) === '8') return '#86909c'
  return '#165dff'
}

function eventType(ev) {
  if (ev.toStatus === '6') return 'success'
  if (ev.toStatus === '7') return 'danger'
  if (!ev.toStatus) return 'info'
  return 'primary'
}

/** 跟进日期是否逾期（早于今天） */
function isOverdue(date) {
  if (!date) return false
  const today = new Date()
  today.setHours(0, 0, 0, 0)
  return new Date(date + 'T00:00:00') < today
}

// ---------------- 数据加载 ----------------

function getList() {
  loading.value = true
  const params = { ...queryParams.value }
  if (dateRange.value && dateRange.value.length === 2) {
    params.beginDate = dateRange.value[0]
    params.endDate = dateRange.value[1]
  } else {
    params.beginDate = undefined
    params.endDate = undefined
  }
  listApplication(params).then(response => {
    applicationList.value = response.rows || []
    total.value = response.total || 0
    loading.value = false
  }).catch(() => { loading.value = false })
}

function loadStats() {
  applicationStats().then(res => {
    stats.value = res.data || stats.value
  }).catch(() => {})
}

function loadResumeOptions() {
  if (!auth.hasPermi('knows:resume:list')) return
  listResume({ pageNum: 1, pageSize: 100, analysisStatus: '1' }).then(res => {
    resumeOptions.value = res.rows || []
  }).catch(() => {})
}

/** 读取投递提醒开关状态，用于页面顶部提示 */
function loadNotifyStatus() {
  if (!auth.hasPermi('knows:notify:query')) return
  getNotifySetting().then(res => {
    const data = res.data || {}
    const setting = data.setting || {}
    reminderEnabled.value = setting.reminderEnabled === '1'
    const interval = setting.reminderIntervalDays || 2
    if (reminderEnabled.value) {
      notifyHint.value = `投递提醒已开启：未终结的投递在到期或停滞时会邮件提醒（同一投递间隔 ${interval} 天）`
    } else if (data.mailConfigured === false) {
      notifyHint.value = '投递提醒未开启（邮件通道也未配置），可在「个人中心 → 消息通知」开启'
    } else {
      notifyHint.value = '投递提醒未开启，开启后会在投递需要跟进时邮件提醒你'
    }
  }).catch(() => {})
}

function goNotifySetting() {
  router.push({ name: 'Profile', params: { activeTab: 'notify' } })
}
function handleQuery() {
  queryParams.value.pageNum = 1
  getList()
  loadStats()
}
function resetQuery() {
  dateRange.value = []
  proxy.resetForm('queryRef')
  queryParams.value.beginDate = undefined
  queryParams.value.endDate = undefined
  handleQuery()
}
function handleSelectionChange() {}

// ---------------- 新增 / 修改 ----------------

function reset() {
  form.value = {
    applicationId: undefined,
    companyName: undefined,
    positionName: undefined,
    city: undefined,
    channel: '0',
    status: '0',
    applyDate: undefined,
    salaryRange: undefined,
    jobLink: undefined,
    jdText: undefined,
    resumeId: undefined,
    nextAction: undefined,
    nextDate: undefined,
    remark: undefined,
    eventNote: undefined
  }
  proxy.resetForm('applicationRef')
}

function handleAdd() {
  reset()
  form.value.applyDate = new Date().toISOString().slice(0, 10)
  open.value = true
  title.value = '新增投递记录'
}

function handleUpdate(row) {
  reset()
  getApplication(row.applicationId).then(response => {
    form.value = response.data || {}
    form.value.eventNote = undefined
    open.value = true
    title.value = '修改投递记录'
  }).catch(() => {})
}

function submitForm() {
  proxy.$refs['applicationRef'].validate(valid => {
    if (!valid) return
    submitting.value = true
    const isUpdate = form.value.applicationId != undefined
    const request = isUpdate ? updateApplication(form.value) : addApplication(form.value)
    request.then(() => {
      proxy.$modal.msgSuccess(isUpdate ? '修改成功' : '新增成功')
      open.value = false
      getList()
      loadStats()
    }).catch(() => {}).finally(() => {
      submitting.value = false
    })
  })
}

function cancel() {
  open.value = false
  reset()
}

function handleDelete(row) {
  proxy.$modal.confirm('是否确认删除「' + row.companyName + ' · ' + (row.positionName || '') + '」这条投递记录？')
    .then(() => delApplication(row.applicationId))
    .then(() => {
      getList()
      loadStats()
      proxy.$modal.msgSuccess('删除成功')
    }).catch(() => {})
}

/** 导出 Excel（后端按当前查询条件导出，不分页） */
function handleExport() {
  const params = { ...queryParams.value }
  if (dateRange.value && dateRange.value.length === 2) {
    params.beginDate = dateRange.value[0]
    params.endDate = dateRange.value[1]
  }
  proxy.download('/knows/application/export', params, '秋招投递日志_' + new Date().getTime() + '.xlsx')
}

// ---------------- 时间线 ----------------

function openTimeline(row) {
  current.value = { ...row }
  timelineVisible.value = true
  timelineLoading.value = true
  events.value = []
  newNote.value = ''
  listApplicationEvents(row.applicationId).then(res => {
    events.value = res.data || []
    timelineLoading.value = false
  }).catch(() => { timelineLoading.value = false })
}

function submitNote() {
  if (!newNote.value) {
    proxy.$modal.msgError('请填写备注内容')
    return
  }
  noteLoading.value = true
  addApplicationEvent({
    applicationId: current.value.applicationId,
    note: newNote.value,
    eventDate: new Date().toISOString().slice(0, 10)
  }).then(() => {
    newNote.value = ''
    proxy.$modal.msgSuccess('已记入时间线')
    listApplicationEvents(current.value.applicationId).then(res => {
      events.value = res.data || []
    })
  }).catch(() => {}).finally(() => {
    noteLoading.value = false
  })
}

onMounted(() => {
  getList()
  loadStats()
  loadResumeOptions()
  loadNotifyStatus()
})
</script>

<style scoped lang="scss">
.application-page {
  padding: 20px 24px;
}

/* 顶部指标卡 */
.stat-cards {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 14px;
  margin-bottom: 14px;
}
.stat-card {
  padding: 16px 18px;
  background: #fff;
  border: 1px solid #e5e6eb;
  border-radius: 14px;
}
.stat-label {
  font-size: 13px;
  color: #86909c;
}
.stat-value {
  margin-top: 6px;
  font-size: 26px;
  font-weight: 700;
  color: #1d2129;
  line-height: 1.2;
}
.stat-unit {
  font-size: 14px;
  font-weight: 500;
  margin-left: 2px;
}
.stat-sub {
  margin-top: 4px;
  font-size: 12px;
  color: #c9cdd4;
}
.stat-offer .stat-value {
  color: #00b42a;
}

/* 面板 */
.stat-panels {
  display: grid;
  grid-template-columns: 1.1fr 1fr 1fr;
  gap: 14px;
  margin-bottom: 14px;
}
.panel {
  padding: 14px 18px 18px;
  background: #fff;
  border: 1px solid #e5e6eb;
  border-radius: 14px;
}
.panel-title {
  font-size: 14px;
  font-weight: 600;
  color: #1d2129;
  margin-bottom: 12px;
}
.bar-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.bar-row {
  display: flex;
  align-items: center;
  gap: 10px;
}
.bar-name {
  width: 62px;
  font-size: 12px;
  color: #4e5969;
  text-align: right;
  flex-shrink: 0;
}
.bar-track {
  flex: 1;
  :deep(.el-progress-bar__outer) {
    background: #f2f3f5;
    border-radius: 6px;
  }
}
.bar-count {
  width: 26px;
  font-size: 12px;
  color: #86909c;
  text-align: right;
  flex-shrink: 0;
}

/* 月度柱状 */
.month-chart {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  height: 148px;
  gap: 6px;
}
.month-col {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  height: 100%;
}
.month-bar-wrap {
  flex: 1;
  width: 100%;
  display: flex;
  align-items: flex-end;
  justify-content: center;
}
.month-bar {
  width: 60%;
  min-height: 2px;
  background: linear-gradient(180deg, #4a8cff, #165dff);
  border-radius: 4px 4px 0 0;
  transition: height .3s;
}
.month-label {
  margin-top: 6px;
  font-size: 12px;
  color: #86909c;
}
.month-count {
  font-size: 12px;
  color: #4e5969;
}

/* 提醒状态提示 */
.notify-hint {
  margin-bottom: 14px;
}

/* 待跟进 */
.upcoming-panel {
  margin-bottom: 14px;
}
.upcoming-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.upcoming-item {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 8px 12px;
  background: #f7f8fa;
  border-radius: 8px;
  font-size: 13px;
}
.upcoming-item.overdue {
  background: #fff7e8;
}
.up-company {
  font-weight: 600;
  color: #1d2129;
  min-width: 120px;
}
.up-position {
  color: #4e5969;
  min-width: 130px;
}
.up-action {
  flex: 1;
  color: #4e5969;
}
.up-date {
  color: #86909c;
}
.date-overdue {
  color: #f53f3f;
}

/* 列表卡片 */
.application-card {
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

/* 时间线抽屉 */
.note-row {
  display: flex;
  gap: 10px;
  margin: 16px 0 4px;
}
.progress-timeline {
  margin-top: 16px;
  padding-left: 4px;
}
.ev-title {
  font-size: 13px;
  color: #1d2129;
}
.ev-note {
  margin-top: 4px;
  font-size: 13px;
  color: #4e5969;
  line-height: 1.7;
}
.ev-time {
  margin-top: 2px;
  font-size: 12px;
  color: #c9cdd4;
}
</style>
