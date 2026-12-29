import { ref, computed, watch, onMounted, onBeforeUnmount } from 'vue'
import { useRouter } from 'vue-router'
import { renderSafeMarkdown } from '@/utils/sanitize'
import {
  listResume, getResume, uploadResume, reanalyzeResume, getResumeAnalysis,
  retryResumeAnalysis, updateResume, delResume, downloadResume
} from '@/api/knows/resume'
import { listAvailableCareers } from '@/api/knows/career'
import { knowsMessage, knowsConfirm } from '@/knows-core/feedback'

/** 简历列表、上传/重分析/重命名弹窗与报告轮询逻辑（请求时序与轮询不变）。 */
export function useResumeList({ filterBarRef, uploadDialogRef } = {}) {
  const router = useRouter()
  const { knows_analysis_status } = useDict('knows_analysis_status')

  const resumeList = ref([])
  const loading = ref(true)
  const showSearch = ref(true)
  const total = ref(0)
  const queryParams = ref({ pageNum: 1, pageSize: 10, resumeName: undefined, analysisStatus: undefined })
  /** 职业下拉（目标方向） */
  const careerOptions = ref([])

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

  const renderedReport = computed(() => (detail.value.report ? renderSafeMarkdown(detail.value.report) : ''))
  const latestError = computed(() => detail.value.analysisError || '')

  function splitTags(tags) { return (tags || '').split(',').map(t => t.trim()).filter(Boolean) }
  function formatSize(size) {
    if (size == null) return '-'
    if (size < 1024) return size + ' B'
    if (size < 1024 * 1024) return (size / 1024).toFixed(1) + ' KB'
    return (size / 1024 / 1024).toFixed(2) + ' MB'
  }
  function statusLabel(value) {
    if (value == null || value === '') return '-'
    const hit = (knows_analysis_status.value || []).find(d => String(d.value) === String(value))
    return hit ? hit.label : String(value)
  }
  /** 分析中琥珀、已完成成功、失败危险，颜色之外保留字典文字 */
  function statusTone(value) {
    if (String(value) === '0') return 'warning'
    if (String(value) === '1') return 'success'
    if (String(value) === '2') return 'danger'
    const hit = (knows_analysis_status.value || []).find(d => String(d.value) === String(value))
    return hit?.elTagType || 'neutral'
  }
  function loadCareers() {
    listAvailableCareers().then(res => { careerOptions.value = res.data || [] }).catch(() => {})
  }
  function getList() {
    loading.value = true
    listResume(queryParams.value).then(response => {
      resumeList.value = response.rows || []
      total.value = response.total || 0
      loading.value = false
    }).catch(() => { loading.value = false })
  }
  function handleQuery() { queryParams.value.pageNum = 1; getList() }
  function resetQuery() { filterBarRef.value?.resetForm(); handleQuery() }

  // ---------------- 上传 ----------------
  function handleUpload() {
    uploadForm.file = null
    uploadForm.resumeName = ''
    uploadForm.targetCareerId = undefined
    uploadForm.targetJd = ''
    uploadDialogRef.value?.clearFiles()
    uploadOpen.value = true
  }
  function handleFileChange(uploadFile) { uploadForm.file = uploadFile.raw }

  function submitUpload() {
    if (!uploadForm.file) {
      knowsMessage.error('请选择简历文件')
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
      knowsMessage.success('上传成功，AI 正在分析简历')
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
      knowsMessage.error('简历详情加载失败')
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
            knowsMessage.success('简历分析完成')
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
      knowsMessage.success('已提交重新生成')
      startPoll()
    } catch (e) {
      knowsMessage.error('重试失败，请稍后再试')
    } finally {
      retrying.value = false
    }
  }

  /** 用这份简历开始面试：跳 C 端向导并预选简历 */
  function startInterview() {
    router.push({ path: '/app/start', query: { resumeId: detail.value.resumeId } })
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
      knowsMessage.success('已提交分析，稍后查看报告')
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
      knowsMessage.error('简历名称不能为空')
      return
    }
    renameLoading.value = true
    updateResume({ resumeId: renameForm.resumeId, resumeName: renameForm.resumeName }).then(() => {
      knowsMessage.success('修改成功')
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
      .then(() => knowsMessage.success('下载成功'))
      .catch(() => knowsMessage.error('下载失败，请稍后重试'))
  }

  function handleDelete(row) {
    knowsConfirm('是否确认删除简历「' + row.resumeName + '」？删除后原文件与全部分析报告将一并移除。')
      .then(() => delResume(row.resumeId))
      .then(() => {
        getList()
        knowsMessage.success('删除成功')
      }).catch(() => {})
  }

  onMounted(() => {
    loadCareers()
    getList()
  })

  /** 抽屉关闭停止轮询，页面卸载清理定时器 */
  watch(() => drawerVisible.value, (v) => { if (!v) stopPoll() })
  onBeforeUnmount(stopPoll)

  return {
    knows_analysis_status, resumeList, loading, showSearch, total, queryParams, careerOptions,
    uploadOpen, uploadLoading, uploadForm, handleUpload, handleFileChange, submitUpload,
    reanalyzeOpen, reanalyzeLoading, reanalyzeForm, openReanalyze, submitReanalyze,
    renameOpen, renameLoading, renameForm, openRename, submitRename,
    drawerVisible, detailLoading, detail, retrying, renderedReport, latestError,
    openReport, handleRetry, startInterview, splitTags, formatSize, statusLabel, statusTone,
    getList, handleQuery, resetQuery, handleDownload, handleDelete
  }
}
