<template>
  <view class="knows-page review-page">
    <!-- Detail view -->
    <template v-if="view === 'detail'">
      <view class="top-bar">
        <button class="knows-btn knows-btn--secondary back-btn" @tap="backToList">返回列表</button>
        <text class="top-bar__title">面试复盘</text>
        <view class="top-bar__spacer" />
      </view>

      <view v-if="detailLoading" class="knows-card">
        <view class="knows-skeleton skeleton-line skeleton-line--lg" />
        <view class="knows-skeleton skeleton-line" />
        <view class="knows-skeleton skeleton-line" />
      </view>

      <view v-else-if="detailError" class="knows-card state-card">
        <text class="state-card__title">加载失败</text>
        <text class="state-card__desc">{{ detailError }}</text>
        <button class="knows-btn knows-btn--secondary retry-btn" @tap="loadDetail(selectedSessionId)">重试</button>
      </view>

      <template v-else-if="detail">
        <view class="knows-card score-card">
          <view class="score-card__head">
            <view>
              <text class="score-label">本场总分</text>
              <text class="score-sub">{{ detailTitle }}</text>
            </view>
            <view :class="['status-pill', statusPillClass(detail.status)]">
              <text class="status-pill__text">{{ sessionStatusLabel(detail.status) }}</text>
            </view>
          </view>
          <view class="score-main">
            <text class="score-value knows-num">{{ scoreText }}</text>
            <text class="score-suffix">/ 10</text>
          </view>
          <text class="score-hint">{{ scoreHint }}</text>
          <view class="meta-grid">
            <view class="meta-item">
              <text class="meta-label">职业</text>
              <text class="meta-value">{{ detail.careerName || '-' }}</text>
            </view>
            <view class="meta-item">
              <text class="meta-label">难度</text>
              <text class="meta-value">{{ difficultyLabel(detail.difficultyLevel) }}</text>
            </view>
            <view class="meta-item">
              <text class="meta-label">轮次</text>
              <text class="meta-value knows-num">{{ detail.totalRounds ?? '-' }}</text>
            </view>
            <view class="meta-item">
              <text class="meta-label">面试官</text>
              <text class="meta-value">{{ detail.interviewerName || detail.roleName || '-' }}</text>
            </view>
          </view>
        </view>

        <view class="knows-card">
          <view class="section-head">
            <text class="knows-section-title">综合评价</text>
            <view v-if="isSummaryRunning" class="status-pill status-pill--active">
              <text class="status-pill__text">生成中</text>
            </view>
          </view>

          <view v-if="isSummaryRunning" class="progress-card">
            <view class="progress-bar"><view class="progress-bar__fill" /></view>
            <text class="progress-text">复盘报告正在生成中，可稍后刷新查看。</text>
            <button class="knows-btn knows-btn--secondary inline-btn" @tap="refreshDetail">刷新</button>
          </view>

          <view v-else-if="isSummaryFailed" class="error-card">
            <text class="error-card__title">评价生成失败</text>
            <text class="error-card__desc">可重试生成复盘总结。</text>
            <button
              class="knows-btn knows-btn--secondary inline-btn"
              :disabled="retryingSummary || isArchived"
              @tap="onRetrySummary"
            >{{ retryingSummary ? '提交中...' : '重试生成' }}</button>
          </view>

          <text v-else-if="detail.evaluation" class="evaluation-text">{{ detail.evaluation }}</text>
          <text v-else class="muted-text">暂无综合评价。</text>
        </view>

        <view class="knows-card">
          <view class="section-head">
            <text class="knows-section-title">分项评分</text>
            <text class="section-count knows-num">{{ scoredRounds.length }} 题</text>
          </view>
          <view v-if="scoredRounds.length === 0" class="muted-block">
            <text class="muted-text">暂无评分明细。</text>
          </view>
          <view v-else class="metric-list">
            <view v-for="item in scoredRounds" :key="item.key" class="metric-row">
              <text class="metric-name">第 {{ item.roundNum }} 题</text>
              <view class="metric-bar">
                <view class="metric-bar__fill" :style="{ width: item.percent + '%' }" />
              </view>
              <text class="metric-score knows-num">{{ item.scoreText }}</text>
            </view>
          </view>
        </view>

        <view class="knows-card">
          <view class="section-head">
            <text class="knows-section-title">问答回放</text>
            <text class="section-count knows-num">{{ groupedRounds.length }} 轮</text>
          </view>

          <view v-if="groupedRounds.length === 0" class="muted-block">
            <text class="muted-text">暂无问答记录。</text>
          </view>

          <view v-else class="round-list">
            <view v-for="round in groupedRounds" :key="round.roundNum" class="round-card">
              <view class="round-head" @tap="toggleRound(round.roundNum)">
                <view class="round-head__left">
                  <text class="round-title">第 {{ round.roundNum }} 轮</text>
                  <text v-if="round.scoreText" class="round-score knows-num">{{ round.scoreText }} 分</text>
                </view>
                <text class="round-toggle">{{ expandedRounds[round.roundNum] ? '收起' : '展开' }}</text>
              </view>

              <view v-if="expandedRounds[round.roundNum]" class="round-body">
                <view v-for="msg in round.messages" :key="msg.recordId || msg._k" class="msg-block">
                  <text class="msg-role">{{ msg.sender === 'u' ? '我' : 'AI 面试官' }}</text>
                  <text class="msg-content">{{ msg.content || '（空）' }}</text>
                  <text v-if="msg.sender === 'a' && msg.suggestion" class="msg-suggestion">建议：{{ msg.suggestion }}</text>
                </view>
                <view v-if="round.messages.length === 0" class="muted-block">
                  <text class="muted-text">本轮暂无内容。</text>
                </view>
              </view>
            </view>
          </view>
        </view>

        <view class="knows-card actions-card">
          <text class="actions-note">{{ isArchived ? '该会话已归档，为只读记录。' : '复盘记录仅本人可见。' }}</text>
          <view class="actions-row">
            <button class="knows-btn knows-btn--secondary action-btn" @tap="refreshDetail">刷新</button>
            <button class="knows-btn knows-btn--secondary action-btn" :loading="exporting" :disabled="exporting" @tap="onExport">导出 Word</button>
          </view>
        </view>
      </template>
    </template>

    <!-- List view -->
    <template v-else>
      <view class="knows-card page-head">
        <text class="page-title">面试复盘</text>
        <text class="page-desc">查看历史面试记录与复盘报告，归档记录仅支持查看。</text>
      </view>

      <view class="knows-card">
        <view class="section-head">
          <text class="knows-section-title">历史记录</text>
          <button class="knows-btn knows-btn--secondary refresh-btn" :disabled="listLoading" @tap="loadList">刷新</button>
        </view>

        <view class="filter-row">
          <view
            v-for="opt in statusFilters"
            :key="opt.value"
            :class="['filter-chip', { 'filter-chip--active': statusFilter === opt.value }]"
            @tap="onFilterChange(opt.value)"
          >
            <text class="filter-chip__text">{{ opt.label }}</text>
          </view>
        </view>

        <view v-if="listLoading" class="skeleton-list">
          <view v-for="i in 4" :key="i" class="knows-skeleton skeleton-row" />
        </view>

        <view v-else-if="listError" class="inline-error">
          <text class="inline-error__text">{{ listError }}</text>
          <button class="knows-btn knows-btn--secondary inline-btn" @tap="loadList">重试</button>
        </view>

        <view v-else-if="sessions.length === 0" class="knows-empty">
          <KnowsIcon name="history" :size="72" color="#AAB4BE" />
          <text class="knows-empty__text">暂无复盘记录，完成一场面试后即可查看。</text>
        </view>

        <view v-else class="session-list">
          <view
            v-for="item in sessions"
            :key="item.sessionId"
            class="session-row"
            hover-class="session-row--hover"
            :hover-stay-time="80"
            @tap="openDetail(item.sessionId)"
          >
            <view class="session-row__main">
              <view class="session-row__title-line">
                <text class="session-row__title">{{ sessionTitle(item) }}</text>
                <view :class="['status-pill', statusPillClass(item.status)]">
                  <text class="status-pill__text">{{ sessionStatusLabel(item.status) }}</text>
                </view>
              </view>
              <text class="session-row__meta">{{ sessionMeta(item) }}</text>
            </view>
            <view class="session-row__right">
              <text class="session-score knows-num">{{ formatScore(item.scoreTotal) }}</text>
              <text class="session-score-label">分</text>
            </view>
          </view>
        </view>
      </view>
    </template>
  </view>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { onShow, onHide, onUnload } from '@dcloudio/uni-app'
import KnowsIcon from '../../components/KnowsIcon/KnowsIcon.vue'
import { http, createTraceId, getHttpConfig } from '../../services/http'
import { getAccessToken } from '../../stores/session'
import { mapApiError } from '../../utils/error-map'

type SessionStatus = '0' | '1' | '2' | string

interface SessionItem {
  sessionId: string
  roleId?: number
  roleName?: string
  careerName?: string
  difficultyLevel?: number
  interviewType?: string
  status?: SessionStatus
  totalRounds?: number
  scoreTotal?: number | string | null
  evaluation?: string
  startedAt?: string
  endedAt?: string
  archivedAt?: string
  createTime?: string
  [key: string]: unknown
}

interface ChatRecord {
  recordId?: number
  sessionId?: string
  sender?: string
  content?: string
  roundNum?: number
  questionScore?: number | string | null
  suggestion?: string | null
  _k?: string
  [key: string]: unknown
}

interface ReviewDetail extends SessionItem {
  interviewerName?: string
  summarizeStatus?: string
  messages?: ChatRecord[]
}

const view = ref<'list' | 'detail'>('list')
const statusFilter = ref('')

const sessions = ref<SessionItem[]>([])
const listLoading = ref(false)
const listError = ref('')

const selectedSessionId = ref('')
const detail = ref<ReviewDetail | null>(null)
const detailLoading = ref(false)
const detailError = ref('')
const retryingSummary = ref(false)
const exporting = ref(false)
const expandedRounds = ref<Record<number, boolean>>({})

let summaryPollTimer: any = null
let summaryPollInFlight = false
const SUMMARY_POLL_MS = 3000
const SUMMARY_POLL_MAX = 40
let summaryPollAttempts = 0

const statusFilters = [
  { label: '全部', value: '' },
  { label: '进行中', value: '0' },
  { label: '已结束', value: '1' },
  { label: '已归档', value: '2' },
]

function sessionStatusLabel(status: unknown): string {
  const s = String(status ?? '')
  if (s === '0') return '进行中'
  if (s === '1') return '已结束'
  if (s === '2') return '已归档'
  return '未知'
}

function statusPillClass(status: unknown): string {
  const s = String(status ?? '')
  if (s === '0') return 'status-pill--active'
  if (s === '1') return 'status-pill--ok'
  if (s === '2') return 'status-pill--muted'
  return ''
}

function difficultyLabel(v: unknown): string {
  const n = Number(v)
  if (n === 1) return '初级'
  if (n === 2) return '中级'
  if (n === 3) return '高级'
  if (n === 4) return '专家'
  if (n === 5) return '挑战'
  if (Number.isFinite(n) && n > 0) return `L${n}`
  return '-'
}

function formatScore(v: unknown): string {
  if (v === null || v === undefined || v === '') return '--'
  const n = Number(v)
  if (Number.isFinite(n)) return n.toFixed(1).replace(/\.0$/, '')
  return String(v)
}

function sessionTitle(item: SessionItem): string {
  const career = item.careerName || '模拟面试'
  const interviewer = item.interviewerName || item.roleName
  return interviewer ? `${career} · ${interviewer}` : career
}

function sessionMeta(item: SessionItem): string {
  const parts: string[] = []
  parts.push(difficultyLabel(item.difficultyLevel))
  if (item.totalRounds != null) parts.push(`${item.totalRounds} 轮`)
  const t = item.endedAt || item.startedAt || item.createTime
  if (t) parts.push(String(t))
  return parts.join(' · ')
}

const isArchived = computed(() => String(detail.value?.status ?? '') === '2')
const isSummaryRunning = computed(() => String(detail.value?.summarizeStatus ?? '').toUpperCase() === 'RUNNING')
const isSummaryFailed = computed(() => String(detail.value?.summarizeStatus ?? '').toUpperCase() === 'FAILED')

const scoreText = computed(() => formatScore(detail.value?.scoreTotal))
const scoreHint = computed(() => {
  if (isSummaryRunning.value) return '复盘报告生成中，评分可能稍后更新。'
  if (detail.value?.scoreTotal == null || detail.value?.scoreTotal === '') return '暂无总分，可能尚未生成复盘。'
  return '基于本场问答表现生成。'
})
const detailTitle = computed(() => {
  if (!detail.value) return ''
  return sessionTitle(detail.value)
})

const scoredRounds = computed(() => {
  const msgs = Array.isArray(detail.value?.messages) ? (detail.value?.messages as ChatRecord[]) : []
  const seen = new Set<number>()
  const out: Array<{ key: string; roundNum: number; score: number; scoreText: string; percent: number }> = []
  for (const m of msgs) {
    const rn = Number(m.roundNum)
    if (!Number.isInteger(rn) || rn <= 0) continue
    const scoreRaw = m.questionScore
    if (scoreRaw === null || scoreRaw === undefined || scoreRaw === '') continue
    const score = Number(scoreRaw)
    if (!Number.isFinite(score)) continue
    if (seen.has(rn)) continue
    seen.add(rn)
    const pct = Math.max(0, Math.min(100, (score / 10) * 100))
    out.push({ key: `${rn}`, roundNum: rn, score, scoreText: formatScore(score), percent: pct })
  }
  out.sort((a, b) => a.roundNum - b.roundNum)
  return out
})

const groupedRounds = computed(() => {
  const msgs = Array.isArray(detail.value?.messages) ? (detail.value?.messages as ChatRecord[]) : []
  const map = new Map<number, ChatRecord[]>()
  for (let i = 0; i < msgs.length; i++) {
    const m = msgs[i]
    const rn = Number(m.roundNum)
    const key = Number.isInteger(rn) && rn > 0 ? rn : 0
    if (!map.has(key)) map.set(key, [])
    map.get(key)!.push({ ...m, _k: String(m.recordId ?? `${key}-${i}`) })
  }
  const rounds = Array.from(map.entries())
    .filter(([rn]) => rn > 0)
    .sort((a, b) => a[0] - b[0])
    .map(([roundNum, list]) => {
      // pick assistant score/suggestion for round header
      const scored = list.find((x) => x.sender === 'a' && x.questionScore != null && x.questionScore !== '')
      return {
        roundNum,
        scoreText: scored ? formatScore(scored.questionScore) : '',
        messages: list,
      }
    })
  return rounds
})

function clearSummaryPoll() {
  if (summaryPollTimer != null) {
    clearTimeout(summaryPollTimer)
    summaryPollTimer = null
  }
  summaryPollInFlight = false
}

function scheduleSummaryPoll() {
  clearSummaryPoll()
  if (view.value !== 'detail' || !selectedSessionId.value) return
  if (!isSummaryRunning.value) return
  if (summaryPollAttempts >= SUMMARY_POLL_MAX) return
  summaryPollTimer = setTimeout(() => { void pollSummaryOnce() }, SUMMARY_POLL_MS)
}

async function pollSummaryOnce() {
  if (view.value !== 'detail' || !selectedSessionId.value) return
  if (!isSummaryRunning.value) return
  if (summaryPollInFlight) return
  summaryPollInFlight = true
  summaryPollAttempts += 1
  try {
    const res = await http.get<any>(`/knows/session/review/${encodeURIComponent(selectedSessionId.value)}`)
    if (view.value !== 'detail') return
    detail.value = normalizeDetail(res)
    if (isSummaryRunning.value) scheduleSummaryPoll()
    else clearSummaryPoll()
  } catch {
    // transient error: keep trying until max
    if (isSummaryRunning.value) scheduleSummaryPoll()
  } finally {
    summaryPollInFlight = false
  }
}

function normalizeListResponse(res: unknown): SessionItem[] {
  const r = res as any
  if (Array.isArray(r)) return r as SessionItem[]
  if (Array.isArray(r?.rows)) return r.rows as SessionItem[]
  if (Array.isArray(r?.data)) return r.data as SessionItem[]
  if (Array.isArray(r?.records)) return r.records as SessionItem[]
  return []
}

function normalizeDetail(res: unknown): ReviewDetail {
  const r = res as any
  if (r && typeof r === 'object') {
    if ('sessionId' in r || 'messages' in r) return r as ReviewDetail
    if (r.data && typeof r.data === 'object') return r.data as ReviewDetail
  }
  return (r || {}) as ReviewDetail
}

async function loadList() {
  listLoading.value = true
  listError.value = ''
  try {
    const qs: string[] = ['pageNum=1', 'pageSize=50']
    if (statusFilter.value) qs.push(`status=${encodeURIComponent(statusFilter.value)}`)
    const res = await http.get<unknown>(`/knows/session/list?${qs.join('&')}`)
    sessions.value = normalizeListResponse(res)
  } catch (err) {
    listError.value = mapApiError(err, '复盘列表加载失败，请重试').message
    sessions.value = []
  } finally {
    listLoading.value = false
  }
}

async function loadDetail(sessionId: string) {
  if (!sessionId) return
  detailLoading.value = true
  detailError.value = ''
  try {
    const res = await http.get<any>(`/knows/session/review/${encodeURIComponent(sessionId)}`)
    detail.value = normalizeDetail(res)
    // default expand all rounds (small count) for readability
    const next: Record<number, boolean> = {}
    const rounds = groupedRoundsFrom(detail.value)
    for (const r of rounds) next[r] = true
    expandedRounds.value = next
    summaryPollAttempts = 0
    if (isSummaryRunning.value) scheduleSummaryPoll()
    else clearSummaryPoll()
  } catch (err) {
    detailError.value = mapApiError(err, '复盘详情加载失败，请重试').message
    detail.value = null
  } finally {
    detailLoading.value = false
  }
}

function groupedRoundsFrom(d: ReviewDetail | null): number[] {
  const msgs = Array.isArray(d?.messages) ? d!.messages : []
  const set = new Set<number>()
  for (const m of msgs) {
    const rn = Number(m.roundNum)
    if (Number.isInteger(rn) && rn > 0) set.add(rn)
  }
  return Array.from(set).sort((a, b) => a - b)
}

function openDetail(sessionId: string) {
  if (!sessionId) return
  selectedSessionId.value = String(sessionId)
  view.value = 'detail'
  void loadDetail(selectedSessionId.value)
}

function backToList() {
  clearSummaryPoll()
  view.value = 'list'
  detail.value = null
  detailError.value = ''
  selectedSessionId.value = ''
}

function refreshDetail() {
  if (!selectedSessionId.value) return
  void loadDetail(selectedSessionId.value)
}

function onFilterChange(v: string) {
  if (statusFilter.value === v) return
  statusFilter.value = v
  void loadList()
}

function toggleRound(roundNum: number) {
  expandedRounds.value = { ...expandedRounds.value, [roundNum]: !expandedRounds.value[roundNum] }
}

async function onRetrySummary() {
  if (!selectedSessionId.value || isArchived.value || retryingSummary.value) return
  retryingSummary.value = true
  try {
    await http.post(`/knows/session/retrySummary/${encodeURIComponent(selectedSessionId.value)}`, {})
    uni.showToast({ title: '已提交重试', icon: 'none' })
    await loadDetail(selectedSessionId.value)
  } catch (err) {
    uni.showToast({ title: mapApiError(err, '重试失败，请稍后再试').message, icon: 'none' })
  } finally {
    retryingSummary.value = false
  }
}

function buildExportUrl(sessionId: string): string {
  const base = (getHttpConfig().baseUrl || '').replace(/\/+$/, '')
  return `${base}/knows/session/export/${encodeURIComponent(sessionId)}`
}

async function onExport() {
  if (!selectedSessionId.value || exporting.value) return
  exporting.value = true
  try {
    const url = buildExportUrl(selectedSessionId.value)
    const token = getAccessToken()
    const header: Record<string, string> = { 'X-Client-Type': 'mini_program', 'X-Trace-Id': createTraceId() }
    if (token) header['Authorization'] = `Bearer ${token}`
    const downloadRes: any = await new Promise((resolve, reject) => {
      uni.downloadFile({
        url,
        header,
        success: (res: any) => resolve(res),
        fail: (err: any) => reject(err),
      })
    })
    const status = Number(downloadRes?.statusCode || 0)
    const tempPath = String(downloadRes?.tempFilePath || '')
    if (status < 200 || status >= 300 || !tempPath) {
      throw { code: String(status || 'EXPORT_FAILED'), message: '导出失败，请稍后重试' }
    }
    // Try open document (best effort on miniapp)
    const anyUni = uni as any
    if (typeof anyUni.openDocument === 'function') {
      await new Promise<void>((resolve, reject) => {
        anyUni.openDocument({
          filePath: tempPath,
          fileType: 'docx',
          showMenu: true,
          success: () => resolve(),
          fail: (e: any) => reject(e),
        })
      })
      uni.showToast({ title: '已导出', icon: 'none' })
    } else {
      uni.showToast({ title: '已下载到临时文件', icon: 'none' })
    }
  } catch (err) {
    const msg = mapApiError(err, '导出失败，请稍后重试').message
    uni.showToast({ title: msg, icon: 'none' })
  } finally {
    exporting.value = false
  }
}

onShow(() => {
  if (view.value === 'list') {
    void loadList()
  } else if (view.value === 'detail' && selectedSessionId.value) {
    // refresh when coming back; also resume summary polling if needed
    void loadDetail(selectedSessionId.value)
  }
})

onHide(() => {
  clearSummaryPoll()
})

onUnload(() => {
  clearSummaryPoll()
})
</script>

<style scoped>
.review-page { padding: 32rpx 32rpx 40rpx; }
.page-head { margin-bottom: 24rpx; }
.page-title { display: block; font-size: 44rpx; font-weight: 600; color: #1F2933; }
.page-desc { display: block; margin-top: 12rpx; font-size: 26rpx; color: #6B7785; line-height: 1.6; }

.top-bar { display: flex; align-items: center; margin-bottom: 24rpx; gap: 16rpx; }
.back-btn { min-width: 160rpx; height: 72rpx; padding: 0 24rpx; font-size: 26rpx; }
.top-bar__title { flex: 1; text-align: center; font-size: 32rpx; font-weight: 600; color: #1F2933; }
.top-bar__spacer { width: 160rpx; flex: 0 0 160rpx; }

.score-card { padding: 32rpx; }
.score-card__head { display: flex; align-items: flex-start; justify-content: space-between; gap: 16rpx; }
.score-label { display: block; font-size: 28rpx; font-weight: 600; color: #1F2933; }
.score-sub { display: block; margin-top: 8rpx; font-size: 24rpx; color: #6B7785; line-height: 1.5; }
.score-main { margin-top: 24rpx; display: flex; align-items: flex-end; }
.score-value { font-size: 96rpx; font-weight: 600; color: #145E63; line-height: 1; }
.score-suffix { margin-left: 8rpx; margin-bottom: 14rpx; font-size: 28rpx; color: #8A96A3; }
.score-hint { display: block; margin-top: 16rpx; font-size: 24rpx; color: #6B7785; line-height: 1.6; }
.meta-grid { margin-top: 28rpx; display: flex; flex-wrap: wrap; border-top: 1rpx solid rgba(60,60,67,0.08); padding-top: 20rpx; }
.meta-item { width: 50%; padding: 12rpx 0; box-sizing: border-box; }
.meta-label { display: block; font-size: 22rpx; color: #8A96A3; }
.meta-value { display: block; margin-top: 8rpx; font-size: 26rpx; color: #2B3440; line-height: 1.5; }

.section-head { display: flex; align-items: center; justify-content: space-between; gap: 16rpx; }
.section-count { font-size: 24rpx; color: #8A96A3; }
.muted-text { display: block; font-size: 26rpx; color: #6B7785; line-height: 1.7; }
.muted-block { padding: 16rpx 0 8rpx; }
.evaluation-text { display: block; margin-top: 16rpx; font-size: 28rpx; color: #2B3440; line-height: 1.8; white-space: pre-wrap; word-break: break-word; }

.progress-card { margin-top: 16rpx; padding: 20rpx 0 4rpx; }
.progress-bar { height: 10rpx; background-color: #E8ECEF; border-radius: 999rpx; overflow: hidden; }
.progress-bar__fill { width: 55%; height: 100%; background-color: #145E63; border-radius: 999rpx; }
.progress-text { display: block; margin-top: 16rpx; font-size: 24rpx; color: #6B7785; line-height: 1.6; }
.inline-btn { margin-top: 20rpx; min-width: 200rpx; align-self: flex-start; }

.error-card { margin-top: 16rpx; padding: 24rpx; background-color: #FFF9F8; border-radius: 20rpx; border: 1rpx solid rgba(192,57,43,0.12); }
.error-card__title { display: block; font-size: 28rpx; font-weight: 600; color: #8C2F25; }
.error-card__desc { display: block; margin-top: 8rpx; font-size: 24rpx; color: #8C4A44; line-height: 1.6; }

.metric-list { margin-top: 8rpx; }
.metric-row { display: flex; align-items: center; margin-top: 24rpx; }
.metric-name { width: 120rpx; font-size: 26rpx; color: #2B3440; }
.metric-bar { flex: 1; height: 12rpx; background-color: #EEF1F4; border-radius: 999rpx; overflow: hidden; margin: 0 20rpx; }
.metric-bar__fill { height: 100%; background-color: #145E63; border-radius: 999rpx; min-width: 0; }
.metric-score { width: 72rpx; text-align: right; font-size: 26rpx; color: #1F2933; font-weight: 500; }

.round-list { margin-top: 16rpx; display: flex; flex-direction: column; gap: 16rpx; }
.round-card { background-color: #FAFBFC; border-radius: 20rpx; border: 1rpx solid #EDF0F2; overflow: hidden; }
.round-head { min-height: 96rpx; padding: 24rpx; display: flex; align-items: center; justify-content: space-between; gap: 16rpx; box-sizing: border-box; }
.round-head__left { display: flex; align-items: center; gap: 16rpx; flex: 1; min-width: 0; }
.round-title { font-size: 28rpx; color: #1F2933; font-weight: 500; }
.round-score { font-size: 24rpx; color: #145E63; }
.round-toggle { font-size: 24rpx; color: #6B7785; flex-shrink: 0; }
.round-body { padding: 0 24rpx 24rpx; border-top: 1rpx solid #EDF0F2; }
.msg-block { padding-top: 20rpx; }
.msg-role { display: block; font-size: 22rpx; color: #8A96A3; margin-bottom: 8rpx; }
.msg-content { display: block; font-size: 28rpx; color: #2B3440; line-height: 1.75; white-space: pre-wrap; word-break: break-word; }
.msg-suggestion { display: block; margin-top: 12rpx; font-size: 24rpx; color: #5F6F63; line-height: 1.7; white-space: pre-wrap; word-break: break-word; }

.actions-card { padding: 28rpx 32rpx; }
.actions-note { display: block; font-size: 24rpx; color: #6B7785; line-height: 1.6; margin-bottom: 20rpx; }
.actions-row { display: flex; gap: 16rpx; }
.action-btn { flex: 1; }

.filter-row { display: flex; gap: 12rpx; margin-top: 16rpx; flex-wrap: wrap; }
.filter-chip { padding: 12rpx 24rpx; border-radius: 999rpx; background-color: #F3F5F7; min-height: 64rpx; box-sizing: border-box; display: flex; align-items: center; }
.filter-chip--active { background-color: #EDF6F6; }
.filter-chip__text { font-size: 24rpx; color: #5F6B76; line-height: 1.4; }
.filter-chip--active .filter-chip__text { color: #145E63; font-weight: 500; }
.refresh-btn { min-width: 140rpx; height: 72rpx; padding: 0 24rpx; font-size: 24rpx; }

.skeleton-list { display: flex; flex-direction: column; gap: 16rpx; margin-top: 20rpx; }
.skeleton-row { height: 128rpx; width: 100%; }
.skeleton-line { height: 28rpx; width: 100%; margin-top: 20rpx; }
.skeleton-line--lg { height: 56rpx; width: 50%; margin-top: 0; }

.state-card__title { display: block; font-size: 32rpx; font-weight: 600; color: #1F2933; }
.state-card__desc { display: block; margin-top: 12rpx; font-size: 26rpx; color: #6B7785; line-height: 1.6; }
.retry-btn { margin-top: 24rpx; min-width: 200rpx; }
.inline-error { padding: 20rpx 0 8rpx; }
.inline-error__text { display: block; font-size: 26rpx; color: #6B7785; line-height: 1.6; }

.session-list { margin-top: 8rpx; }
.session-row {
  display: flex; align-items: center; min-height: 132rpx; padding: 24rpx 0;
  border-bottom: 1rpx solid rgba(60,60,67,0.08);
}
.session-row:last-child { border-bottom: none; }
.session-row--hover { opacity: 0.86; }
.session-row__main { flex: 1; min-width: 0; }
.session-row__title-line { display: flex; align-items: center; gap: 16rpx; }
.session-row__title { font-size: 30rpx; color: #1F2933; font-weight: 500; line-height: 1.45; flex: 1; min-width: 0; }
.session-row__meta { display: block; margin-top: 10rpx; font-size: 24rpx; color: #6B7785; line-height: 1.5; }
.session-row__right { margin-left: 20rpx; display: flex; align-items: flex-end; flex-shrink: 0; }
.session-score { font-size: 44rpx; font-weight: 600; color: #145E63; line-height: 1; }
.session-score-label { margin-left: 4rpx; margin-bottom: 6rpx; font-size: 22rpx; color: #8A96A3; }

.status-pill { padding: 8rpx 16rpx; border-radius: 999rpx; background-color: #F0F2F5; flex-shrink: 0; }
.status-pill--active { background-color: #EDF6F6; }
.status-pill--ok { background-color: #EDF7F2; }
.status-pill--muted { background-color: #F3F4F6; }
.status-pill__text { font-size: 22rpx; color: #5F6B76; line-height: 1.4; }
.status-pill--active .status-pill__text { color: #145E63; }
.status-pill--ok .status-pill__text { color: #126B4A; }
.status-pill--muted .status-pill__text { color: #6B7785; }
</style>

