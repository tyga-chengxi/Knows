import { ref, computed, toRefs, reactive } from 'vue'
import { useRouter } from 'vue-router'
import {
  listApplication, getApplication, listApplicationEvents, applicationStats,
  addApplicationEvent
} from '@/api/knows/application'
import { listResume } from '@/api/knows/resume'
import { getNotifySetting } from '@/api/knows/notify'
import auth from '@/plugins/auth'
import { knowsMessage } from '@/knows-core/feedback'

/**
 * 投递日志列表、统计看板、提醒状态与时间线逻辑。
 * 导出仍走若依 proxy.download（后端按当前查询条件导出，不分页）。
 */
export function useApplications({ filterBarRef } = {}) {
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
    queryParams: {
      pageNum: 1,
      pageSize: 10,
      companyName: undefined,
      positionName: undefined,
      status: undefined,
      channel: undefined,
      beginDate: undefined,
      endDate: undefined
    }
  })
  const { queryParams } = toRefs(data)

  /** 漏斗/渠道条形图基准值 */
  const funnelMax = computed(() => Math.max(1, ...stats.value.byStatus.map(i => i.count)))
  const channelMax = computed(() => Math.max(1, ...stats.value.byChannel.map(i => i.count)))
  const monthMax = computed(() => Math.max(1, ...stats.value.monthly.map(i => i.count)))

  function percent(count, max) {
    if (!count) return 0
    return Math.max(4, Math.round((count / max) * 100))
  }

  function dictLabel(options, value) {
    if (value == null || value === '') return '-'
    const hit = (options.value || []).find(d => String(d.value) === String(value))
    return hit ? hit.label : String(value)
  }

  function statusLabel(value) {
    return dictLabel(knows_apply_status, value)
  }

  function channelLabel(value) {
    return dictLabel(knows_apply_channel, value)
  }

  /** 字典 listClass 映射为语义标签色调 */
  function dictTone(options, value) {
    const hit = (options.value || []).find(d => String(d.value) === String(value))
    return hit?.elTagType || 'neutral'
  }

  function statusTone(value) {
    return dictTone(knows_apply_status, value)
  }

  function channelTone(value) {
    return dictTone(knows_apply_channel, value)
  }

  function statusColor(value) {
    if (String(value) === '6') return 'var(--knows-color-success)'
    if (String(value) === '7') return 'var(--knows-color-danger)'
    if (String(value) === '8') return 'var(--knows-text-tertiary)'
    return 'var(--knows-color-primary)'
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

  function buildParams() {
    const params = { ...queryParams.value }
    if (dateRange.value && dateRange.value.length === 2) {
      params.beginDate = dateRange.value[0]
      params.endDate = dateRange.value[1]
    } else {
      params.beginDate = undefined
      params.endDate = undefined
    }
    return params
  }

  function getList() {
    loading.value = true
    listApplication(buildParams()).then(response => {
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
    filterBarRef.value?.resetForm()
    queryParams.value.beginDate = undefined
    queryParams.value.endDate = undefined
    handleQuery()
  }

  function handleSelectionChange() {}

  /** 导出 Excel（后端按当前查询条件导出，不分页） */
  function handleExport() {
    proxy.download('/knows/application/export', buildParams(), '秋招投递日志_' + new Date().getTime() + '.xlsx')
  }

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
      knowsMessage.error('请填写备注内容')
      return
    }
    noteLoading.value = true
    addApplicationEvent({
      applicationId: current.value.applicationId,
      note: newNote.value,
      eventDate: new Date().toISOString().slice(0, 10)
    }).then(() => {
      newNote.value = ''
      knowsMessage.success('已记入时间线')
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

  return {
    proxy, knows_apply_status, knows_apply_channel,
    applicationList, loading, showSearch, total, dateRange, stats, resumeOptions,
    queryParams, reminderEnabled, notifyHint,
    funnelMax, channelMax, monthMax,
    percent, statusLabel, channelLabel, statusTone, channelTone, statusColor, eventType, isOverdue,
    getList, loadStats, handleQuery, resetQuery, handleSelectionChange, handleExport, goNotifySetting,
    timelineVisible, timelineLoading, events, current, newNote, noteLoading, openTimeline, submitNote
  }
}
