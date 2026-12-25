<template>
  <div class="notify-setting">
    <el-alert
      v-if="!mailConfigured"
      type="warning"
      :closable="false"
      show-icon
      class="mail-tip"
      title="邮件通道未配置"
    >
      <template #default>
        服务端未设置 <b>MAIL_USERNAME / MAIL_PASSWORD</b> 环境变量，开启后仍会正常生成周报与提醒记录，
        但不会真正发出邮件（可在「我的周报」页站内查看）。
      </template>
    </el-alert>

    <el-form ref="settingRef" :model="form" label-width="130px" v-loading="loading">
      <el-divider content-position="left">投递跟进提醒</el-divider>
      <el-form-item label="开启提醒">
        <el-switch v-model="form.reminderEnabled" active-value="1" inactive-value="0" />
        <span class="item-tip">未终结的投递在「跟进日期到期」或「长期无更新」时提醒</span>
      </el-form-item>
      <el-form-item label="提醒间隔（天）">
        <el-input-number v-model="form.reminderIntervalDays" :min="1" :max="30" :disabled="!reminderOn" controls-position="right" />
        <span class="item-tip">同一投递在该间隔内不重复提醒（默认 2 天）</span>
      </el-form-item>
      <el-form-item label="停滞阈值（天）">
        <el-input-number v-model="form.idleDaysThreshold" :min="1" :max="60" :disabled="!reminderOn" controls-position="right" />
        <span class="item-tip">状态超过该天数没有更新即纳入提醒（默认 4 天，用于"投了没回音"的跟进）</span>
      </el-form-item>

      <el-divider content-position="left">周报复盘</el-divider>
      <el-form-item label="开启周报">
        <el-switch v-model="form.weeklyEnabled" active-value="1" inactive-value="0" />
        <span class="item-tip">每周日 20:00 汇总本周面试与投递情况，生成复盘建议并邮件推送</span>
      </el-form-item>

      <el-divider content-position="left">收件邮箱</el-divider>
      <el-form-item label="当前收件邮箱">
        <el-tag v-if="resolvedEmail" type="success" size="small">{{ resolvedEmail }}</el-tag>
        <el-tag v-else type="danger" size="small">未设置</el-tag>
        <span v-if="!form.emailOverride && resolvedEmail" class="item-tip">取自账号邮箱（个人中心 → 基本资料）</span>
        <span v-if="!resolvedEmail" class="item-tip">
          请先到「个人中心 → 基本资料」维护账号邮箱，或在此填写专用收件邮箱
        </span>
      </el-form-item>
      <el-form-item label="专用收件邮箱">
        <el-input v-model="form.emailOverride" placeholder="留空则使用账号邮箱" maxlength="100" style="width: 280px" />
      </el-form-item>

      <el-form-item>
        <el-button v-hasPermi="['knows:notify:edit']" type="primary" :loading="saving" @click="submit">保 存</el-button>
        <el-button v-hasPermi="['knows:notify:edit']" plain :loading="testing" @click="handleTest">发送测试邮件</el-button>
      </el-form-item>
    </el-form>

    <el-divider content-position="left">已沉淀的长期记忆</el-divider>
    <div class="memory-block">
      <div class="memory-hint">
        系统会把每次复盘的薄弱点与简历分析的技能画像沉淀为长期记忆，下次模拟面试自动注入，
        用于避免重复考察已掌握内容、优先追问历史短板。
      </div>
      <el-table :data="memories" size="small" max-height="240" v-loading="memoryLoading">
        <el-table-column label="类型" width="90" align="center">
          <template #default="{ row }">
            <el-tag size="small" :type="row.memoryType === '1' ? 'success' : 'warning'">
              {{ row.memoryType === '1' ? '技能' : (row.memoryType === '0' ? '薄弱点' : '偏好') }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="内容" prop="content" min-width="300" :show-overflow-tooltip="true" />
        <el-table-column label="来源" width="100" align="center">
          <template #default="{ row }">{{ sourceText(row.sourceType) }}</template>
        </el-table-column>
        <el-table-column label="已注入" width="80" align="center">
          <template #default="{ row }">{{ row.hitCount ?? 0 }} 次</template>
        </el-table-column>
        <template #empty>
          <el-empty description="还没有沉淀记忆，完成一次面试复盘或简历分析后自动生成" :image-size="60" />
        </template>
      </el-table>
    </div>
  </div>
</template>

<script setup name="NotifySetting">
import { getNotifySetting, saveNotifySetting, sendTestMail, listMemories } from '@/api/knows/notify'
import auth from '@/plugins/auth'

const { proxy } = getCurrentInstance()
const canQueryNotify = () => auth.hasPermi('knows:notify:query')

const loading = ref(false)
const saving = ref(false)
const testing = ref(false)
const memoryLoading = ref(false)
const mailConfigured = ref(true)
const resolvedEmail = ref('')
const memories = ref([])

const form = ref({
  weeklyEnabled: '0',
  reminderEnabled: '0',
  reminderIntervalDays: 2,
  idleDaysThreshold: 4,
  emailOverride: ''
})

const reminderOn = computed(() => form.value.reminderEnabled === '1')

async function loadSetting() {
  if (!canQueryNotify()) return
  loading.value = true
  try {
    const res = await getNotifySetting()
    const data = res.data || {}
    if (data.setting) {
      form.value = { ...form.value, ...data.setting }
    }
    mailConfigured.value = data.mailConfigured !== false
    resolvedEmail.value = data.resolvedEmail || ''
  } catch (e) {
    // 拦截器已提示
  } finally {
    loading.value = false
  }
}

async function loadMemories() {
  if (!canQueryNotify()) return
  memoryLoading.value = true
  try {
    const res = await listMemories(50)
    memories.value = res.data || []
  } catch (e) {
    memories.value = []
  } finally {
    memoryLoading.value = false
  }
}

async function submit() {
  saving.value = true
  try {
    await saveNotifySetting({ ...form.value })
    proxy.$modal.msgSuccess('保存成功')
    loadSetting()
  } catch (e) {
    // 后端会返回可读原因（例如未填邮箱）
  } finally {
    saving.value = false
  }
}

async function handleTest() {
  testing.value = true
  try {
    const res = await sendTestMail()
    proxy.$modal.msgSuccess(res.msg || '测试邮件已发送，请查收（含垃圾箱）')
  } catch (e) {
    // 拦截器已提示失败原因
  } finally {
    testing.value = false
  }
}

function sourceText(type) {
  return { '0': '面试复盘', '1': '简历分析', '2': '周报' }[type] ?? '-'
}

loadSetting()
loadMemories()
</script>

<style scoped lang="scss">
.notify-setting {
  padding: 4px 8px;
}
.mail-tip {
  margin-bottom: 18px;
}
.item-tip {
  margin-left: 12px;
  font-size: 12px;
  color: #86909c;
}
.memory-block {
  margin-top: 6px;
}
.memory-hint {
  margin-bottom: 10px;
  font-size: 12px;
  line-height: 1.7;
  color: #86909c;
}
</style>
