<template>
  <div class="security-page">
    <section class="sec-card">
      <div class="sec-header">
        <div>
          <h3 class="sec-title">活跃登录设备</h3>
          <p class="sec-desc">仅展示当前账号有效会话；下线后该设备将立即失效并断开在途对话</p>
        </div>
        <div class="sec-actions">
          <el-button icon="Refresh" :loading="loading" @click="loadSessions">刷新</el-button>
          <el-button type="danger" plain :loading="revokingAll" :disabled="!sessions.length" @click="handleRevokeAll">
            全部下线
          </el-button>
        </div>
      </div>

      <el-table v-loading="loading" :data="sessions" border stripe empty-text="暂无活跃设备记录">
        <el-table-column label="客户端" width="128">
          <template #default="{ row }">
            <span>{{ formatClientType(row.clientType) }}</span>
            <el-tag v-if="row.current" size="small" type="success" class="cur-tag">当前</el-tag>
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
            <el-button link type="danger" :loading="revokingId === row.sessionId" @click="handleRevokeOne(row)">
              下线该设备
            </el-button>
          </template>
        </el-table-column>
      </el-table>
    </section>

    <section class="sec-card">
      <div class="sec-header">
        <div>
          <h3 class="sec-title">手机号绑定与换绑</h3>
          <p class="sec-desc">绑定手机号后可在 Web 端与小程序端共用同一账号，历史会话与简历自动同步</p>
        </div>
      </div>

      <el-form ref="bindFormRef" :model="bindForm" :rules="bindRules" label-width="88px" class="bind-form">
        <el-form-item label="手机号" prop="phone">
          <el-input v-model.trim="bindForm.phone" maxlength="11" placeholder="请输入 11 位中国大陆手机号" />
        </el-form-item>
        <el-form-item label="短信验证码" prop="code">
          <div class="sms-row">
            <el-input v-model.trim="bindForm.code" maxlength="6" placeholder="请输入 6 位验证码" />
            <el-button :disabled="countdown > 0 || sendingSms" :loading="sendingSms" @click="handleSendSms">
              {{ countdown > 0 ? `${countdown}s 后重发` : '获取验证码' }}
            </el-button>
          </div>
        </el-form-item>
        <el-form-item>
          <el-button type="primary" :loading="binding" @click="handleBindPhone">确认绑定</el-button>
        </el-form-item>
      </el-form>
    </section>
  </div>
</template>

<script setup name="KnowsAccountSecurity">
import { ElMessage, ElMessageBox } from 'element-plus'
import { API_ENDPOINTS, buildApiPath } from '@knows/contracts/api-paths'
import { getErrorMessage } from '@knows/contracts/errors'
import request from '@/utils/request'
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
    const res = await request({ url: API_ENDPOINTS.listAuthSessions.path, method: 'get' })
    const raw = res?.data ?? res
    sessions.value = Array.isArray(raw) ? raw : (raw?.sessions || raw?.rows || [])
  } catch (err) {
    ElMessage.error(getErrorMessage(err?.code, err?.message || '获取活跃设备失败'))
  } finally {
    loading.value = false
  }
}

async function handleRevokeOne(row) {
  const ok = await ElMessageBox.confirm(`确认强制下线该设备（${formatClientType(row.clientType)}）吗？`, '下线设备', { type: 'warning' }).catch(() => false)
  if (!ok) return
  revokingId.value = row.sessionId
  try {
    await request({ url: buildApiPath(API_ENDPOINTS.revokeSingleAuthSession.path, { sessionId: row.sessionId }), method: 'delete' })
    ElMessage.success('设备已下线')
    if (row.current) {
      await userStore.logOut()
      return router.replace(loginEntry())
    }
    await loadSessions()
  } catch (err) {
    ElMessage.error(getErrorMessage(err?.code, err?.message || '下线设备失败'))
  } finally {
    revokingId.value = ''
  }
}

async function handleRevokeAll() {
  const ok = await ElMessageBox.confirm('将立即下线当前账号在所有设备的登录态（含本机），确认继续？', '全部下线', { type: 'warning' }).catch(() => false)
  if (!ok) return
  revokingAll.value = true
  try {
    await request({ url: API_ENDPOINTS.revokeAllAuthSessions.path, method: 'post' })
    ElMessage.success('已全部下线，请重新登录')
    await userStore.logOut()
    router.replace(loginEntry())
  } catch (err) {
    ElMessage.error(getErrorMessage(err?.code, err?.message || '全部下线失败'))
  } finally {
    revokingAll.value = false
  }
}

async function handleSendSms() {
  if (!PHONE_RE.test(bindForm.phone)) return ElMessage.warning('请先输入有效的 11 位手机号')
  sendingSms.value = true
  try {
    await request({ url: API_ENDPOINTS.sendSmsCode.path, method: 'post', data: { phone: bindForm.phone, scene: 'bind' } })
    ElMessage.success('验证码已发送，请注意查收')
    countdown.value = 60
    smsTimer = setInterval(() => {
      if (--countdown.value <= 0) {
        clearInterval(smsTimer)
        smsTimer = null
      }
    }, 1000)
  } catch (err) {
    ElMessage.error(getErrorMessage(err?.code, err?.message || '验证码发送失败'))
  } finally {
    sendingSms.value = false
  }
}

async function handleBindPhone() {
  const valid = await bindFormRef.value?.validate().catch(() => false)
  if (!valid) return
  binding.value = true
  try {
    await request({ url: API_ENDPOINTS.bindPhone.path, method: 'post', data: { phone: bindForm.phone, code: bindForm.code } })
    ElMessage.success('手机号绑定成功')
    bindForm.code = ''
  } catch (err) {
    ElMessage.error(getErrorMessage(err?.code, err?.message || '手机号绑定失败'))
  } finally {
    binding.value = false
  }
}

onBeforeUnmount(() => { if (smsTimer) clearInterval(smsTimer) })
loadSessions()
</script>

<style scoped lang="scss">
.security-page { display: flex; flex-direction: column; gap: 18px; }
.sec-card {
  padding: 20px; background: var(--el-bg-color);
  border: 1px solid var(--el-border-color-light); border-radius: 14px;
}
.sec-header {
  display: flex; flex-wrap: wrap; align-items: flex-start;
  justify-content: space-between; gap: 12px; margin-bottom: 16px;
}
.sec-title { margin: 0 0 4px; font-size: 16px; font-weight: 600; color: var(--el-text-color-primary); }
.sec-desc { margin: 0; font-size: 13px; color: var(--el-text-color-secondary); }
.sec-actions { display: flex; gap: 8px; }
.cur-tag { margin-left: 6px; }
.bind-form { max-width: 440px; }
.sms-row { display: flex; gap: 10px; width: 100%; }
</style>
