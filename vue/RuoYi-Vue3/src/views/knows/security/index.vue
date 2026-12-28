<template>
  <div class="app-container knows-page knows-theme-v2 security-page">
    <KnowsPageHeader title="账号安全" />

    <KnowsCard class="sec-card">
      <template #header>
        <div class="sec-header">
          <div class="sec-heading">
            <KnowsIcon name="monitor" :size="18" />
            <div>
              <h2 class="sec-title">活跃登录设备</h2>
              <p class="sec-desc">仅展示当前账号有效会话；下线后该设备将立即失效并断开在途对话</p>
            </div>
          </div>
          <div class="sec-actions">
            <KnowsButton icon="refresh" class="knows-touch-target-mobile" :loading="loading" @click="loadSessions">刷新</KnowsButton>
            <KnowsButton type="danger" plain class="knows-touch-target-mobile" :loading="revokingAll" :disabled="!sessions.length" @click="handleRevokeAll">
              全部下线
            </KnowsButton>
          </div>
        </div>
      </template>

      <div class="knows-ui-table-shell">
        <el-table v-loading="loading" :data="sessions" empty-text="暂无活跃设备记录">
          <el-table-column label="客户端" width="128">
            <template #default="{ row }">
              <span>{{ formatClientType(row.clientType) }}</span>
              <KnowsChip v-if="row.current" tone="success" size="sm" icon="check" class="cur-tag">当前</KnowsChip>
            </template>
          </el-table-column>
          <el-table-column label="设备标识" min-width="140" show-overflow-tooltip>
            <template #default="{ row }">{{ row.deviceId || row.ua || '未命名设备' }}</template>
          </el-table-column>
          <el-table-column label="最近 IP" width="136" show-overflow-tooltip>
            <template #default="{ row }">{{ row.ip || '-' }}</template>
          </el-table-column>
          <el-table-column label="最近活跃" width="164">
            <template #default="{ row }">{{ row.lastSeenAt ? parseTime(row.lastSeenAt) : '-' }}</template>
          </el-table-column>
          <el-table-column label="签发时间" width="164">
            <template #default="{ row }">{{ row.issuedAt ? parseTime(row.issuedAt) : '-' }}</template>
          </el-table-column>
          <el-table-column label="操作" width="110" align="center" fixed="right">
            <template #default="{ row }">
              <KnowsButton type="text" size="sm" class="danger-link knows-touch-target-mobile" :loading="revokingId === row.sessionId" @click="handleRevokeOne(row)">
                下线该设备
              </KnowsButton>
            </template>
          </el-table-column>
        </el-table>
      </div>
    </KnowsCard>

    <KnowsCard class="sec-card">
      <template #header>
        <div class="sec-heading">
          <KnowsIcon name="smartphone" :size="18" />
          <div>
            <h2 class="sec-title">手机号绑定与换绑</h2>
            <p class="sec-desc">绑定手机号后可在 Web 端与小程序端共用同一账号，历史会话与简历自动同步</p>
          </div>
        </div>
      </template>

      <el-form ref="bindFormRef" :model="bindForm" :rules="bindRules" label-width="88px" class="bind-form">
        <el-form-item label="手机号" prop="phone">
          <el-input v-model.trim="bindForm.phone" maxlength="11" placeholder="请输入 11 位中国大陆手机号" />
        </el-form-item>
        <el-form-item label="短信验证码" prop="code">
          <div class="sms-row">
            <el-input v-model.trim="bindForm.code" maxlength="6" placeholder="请输入 6 位验证码" />
            <KnowsButton class="sms-code-btn knows-touch-target-mobile" :disabled="countdown > 0 || sendingSms" :loading="sendingSms" @click="handleSendSms">
              {{ countdown > 0 ? `${countdown}s 后重发` : '获取验证码' }}
            </KnowsButton>
          </div>
        </el-form-item>
        <el-form-item>
          <KnowsButton type="primary" size="lg" class="knows-touch-target-mobile" :loading="binding" @click="handleBindPhone">确认绑定</KnowsButton>
        </el-form-item>
      </el-form>
    </KnowsCard>
  </div>
</template>

<script setup name="KnowsAccountSecurity">
import KnowsPageHeader from '@/components/KnowsUI/KnowsPageHeader.vue'
import KnowsCard from '@/components/KnowsUI/KnowsCard.vue'
import KnowsButton from '@/components/KnowsUI/KnowsButton.vue'
import KnowsChip from '@/components/KnowsUI/KnowsChip.vue'
import KnowsIcon from '@/components/KnowsIcon/index.vue'
import { knowsConfirm, knowsMessage } from '@/knows-core/feedback'
import { getErrorMessage } from '@knows/contracts/errors'
import {
  listAuthSessions,
  revokeSingleAuthSession,
  revokeAllAuthSessions,
  sendSmsCode,
  bindPhone,
} from '@/api/knows/auth'
import { parseTime } from '@/utils/ruoyi'
import useUserStore from '@/store/modules/user'

const router = useRouter()
const route = useRoute()
const userStore = useUserStore()

const loading = ref(false)
const revokingAll = ref(false)
const revokingId = ref('')
const sendingSms = ref(false)
const binding = ref(false)
const countdown = ref(0)
const sessions = ref([])
const bindFormRef = ref(null)
const bindForm = reactive({ phone: '', code: '' })
let smsTimer = null

const PHONE_RE = /^1\d{10}$/
const CLIENT_LABELS = { web: 'Web 端', admin: '管理后台', mini_program: '微信小程序' }
const bindRules = {
  phone: [{ required: true, pattern: PHONE_RE, message: '请输入有效的 11 位手机号', trigger: 'blur' }],
  code: [{ required: true, min: 4, max: 6, message: '请输入短信验证码', trigger: 'blur' }]
}

const formatClientType = (type) => CLIENT_LABELS[type] || type || '未知端'
const loginEntry = () => (route.path.startsWith('/app') ? '/app/login' : '/login')

async function loadSessions() {
  loading.value = true
  try {
    const res = await listAuthSessions()
    const raw = res?.data ?? res
    sessions.value = Array.isArray(raw) ? raw : (raw?.sessions || raw?.rows || [])
  } catch (err) {
    knowsMessage.error(getErrorMessage(err?.code, err?.userMessage || err?.message || '获取活跃设备失败'))
  } finally {
    loading.value = false
  }
}

async function handleRevokeOne(row) {
  const ok = await knowsConfirm(`确认强制下线该设备（${formatClientType(row.clientType)}）吗？`, '下线设备', { type: 'warning' }).catch(() => false)
  if (!ok) return
  revokingId.value = row.sessionId
  try {
    await revokeSingleAuthSession(row.sessionId)
    knowsMessage.success('设备已下线')
    if (row.current) {
      await userStore.logOut()
      return router.replace(loginEntry())
    }
    await loadSessions()
  } catch (err) {
    knowsMessage.error(getErrorMessage(err?.code, err?.userMessage || err?.message || '下线设备失败'))
  } finally {
    revokingId.value = ''
  }
}

async function handleRevokeAll() {
  const ok = await knowsConfirm('将立即下线当前账号在所有设备的登录态（含本机），确认继续？', '全部下线', { type: 'warning' }).catch(() => false)
  if (!ok) return
  revokingAll.value = true
  try {
    await revokeAllAuthSessions()
    knowsMessage.success('已全部下线，请重新登录')
    await userStore.logOut()
    router.replace(loginEntry())
  } catch (err) {
    knowsMessage.error(getErrorMessage(err?.code, err?.userMessage || err?.message || '全部下线失败'))
  } finally {
    revokingAll.value = false
  }
}

async function handleSendSms() {
  if (!PHONE_RE.test(bindForm.phone)) return knowsMessage.warning('请先输入有效的 11 位手机号')
  sendingSms.value = true
  try {
    await sendSmsCode({ phone: bindForm.phone, scene: 'bind' })
    knowsMessage.success('验证码已发送，请注意查收')
    countdown.value = 60
    smsTimer = setInterval(() => {
      if (--countdown.value <= 0) {
        clearInterval(smsTimer)
        smsTimer = null
      }
    }, 1000)
  } catch (err) {
    knowsMessage.error(getErrorMessage(err?.code, err?.userMessage || err?.message || '验证码发送失败'))
  } finally {
    sendingSms.value = false
  }
}

async function handleBindPhone() {
  const valid = await bindFormRef.value?.validate().catch(() => false)
  if (!valid) return
  binding.value = true
  try {
    await bindPhone({ phone: bindForm.phone, code: bindForm.code, scene: 'bind' })
    knowsMessage.success('手机号绑定成功')
    bindForm.code = ''
  } catch (err) {
    knowsMessage.error(getErrorMessage(err?.code, err?.userMessage || err?.message || '手机号绑定失败'))
  } finally {
    binding.value = false
  }
}

onBeforeUnmount(() => { if (smsTimer) clearInterval(smsTimer) })
loadSessions()
</script>

<style scoped lang="scss">
.security-page { display: flex; flex-direction: column; gap: var(--knows-space-4); }
.sec-header { display: flex; flex-wrap: wrap; align-items: flex-start; justify-content: space-between; gap: var(--knows-space-3); }
.sec-heading { display: flex; align-items: flex-start; gap: var(--knows-space-2); min-width: 0; color: var(--knows-color-primary); }
.sec-title { margin: 0 0 var(--knows-space-1); font-size: var(--knows-font-md); font-weight: var(--knows-font-weight-semibold); color: var(--knows-text-primary); }
.sec-desc { margin: 0; font-size: var(--knows-font-sm); color: var(--knows-text-secondary); line-height: 1.6; }
.sec-actions { display: flex; flex-wrap: wrap; gap: var(--knows-space-2); }
.cur-tag { margin-left: var(--knows-space-2); }
.danger-link { color: var(--knows-color-danger-ink); }
.bind-form { max-width: 440px; }
.sms-row { display: flex; gap: var(--knows-space-2); width: 100%; }
.sms-code-btn { flex: none; }
:deep(.el-input__wrapper) { border-radius: var(--knows-control-radius); min-height: var(--knows-control-h-md); }
</style>
