<template>
  <div class="role-home">
    <!-- 头部区 -->
    <div class="role-header">
      <div>
        <h2 class="role-title">选择面试官，开始你的模拟面试</h2>
        <p class="role-sub">还原真实面试节奏：多轮问答、每轮评分、语音作答，面试结束自动生成复盘报告。</p>
      </div>
      <!-- 管理入口：仅具备增删改权限的角色可见（候选用户持有 knows:role:list 但无 add，不会显示） -->
      <el-button v-hasPermi="['knows:role:add']" class="manage-entry" @click="goManage">管理面试官</el-button>
    </div>

    <!-- 面试官卡片墙 -->
    <div v-loading="loading" class="role-grid">
      <div
        v-for="role in roleList"
        :key="role.roleId"
        class="role-card"
        @click="startInterview(role)"
      >
        <div class="role-top">
          <span class="role-icon">
            <el-icon :size="22"><component :is="roleIcon(role.roleId)" /></el-icon>
          </span>
          <div class="role-info">
            <h3 class="role-name">{{ role.roleName }}</h3>
            <div class="role-tags">
              <span class="tag tag-stars">{{ stars(role.difficultyLevel) }}</span>
              <span v-if="role.pressureMode === '1'" class="tag tag-pressure">压力模式</span>
              <span class="tag tag-followup">追问 {{ role.followupFrequency }}/3</span>
            </div>
          </div>
        </div>
        <p class="role-desc">{{ role.remark || '专业面试官，专注还原真实面试场景' }}</p>
      </div>
    </div>

    <!-- 空状态 -->
    <el-empty
      v-if="!loading && !roleList.length"
      class="role-empty"
      description="暂无可用面试官，请管理员在「面试官管理」中启用"
    />

    <!-- 能力提示 -->
    <div class="role-tips">
      <span>✓ 每轮自动评分</span>
      <span>✓ 语音实时作答</span>
      <span>✓ 一键导出 Word 复盘报告</span>
    </div>
  </div>
</template>

<script setup name="KnowsRole">
import { listAvailableRoles } from "@/api/knows/role"
import { createSession } from '@/api/knows/chat'
import { useRouter } from 'vue-router'

const { proxy } = getCurrentInstance()
const router = useRouter()

const roleList = ref([])
const loading = ref(true)

// 角色简约线性图标（按 roleId 映射，Element Plus 全局图标组件）
const roleIcons = { 1: 'Cpu', 2: 'Monitor', 3: 'Suitcase', 4: 'User' }

function roleIcon(roleId) {
  return roleIcons[roleId] || 'Avatar'
}

/** 难度转星级文案 */
function stars(level) {
  const n = Number(level) || 0
  return '★'.repeat(n) + '☆'.repeat(5 - n)
}

/** 点击卡片：创建会话并跳转聊天页 */
async function startInterview(role) {
  try {
    localStorage.setItem('currentRoleId', role.roleId)
    const res = await createSession(role.roleId)
    // 动态菜单 path 无参数位，会话跳转走 query
    router.push({ path: '/knows/chat', query: { sessionId: res.data.sessionId } })
  } catch (e) {
    proxy.$modal.msgError('创建会话失败')
  }
}

/** 管理入口（仅管理员可见） */
function goManage() {
  router.push('/knows/role-manage')
}

/** 获取可用面试官列表（用户端接口，仅启用中的角色） */
function getList() {
  loading.value = true
  listAvailableRoles().then(res => {
    roleList.value = res.data || []
    loading.value = false
  }).catch(() => {
    loading.value = false
  })
}

getList()
</script>

<style scoped lang="scss">
.role-home {
  min-height: 100%;
  padding: 40px 32px 32px;
  background: #f7f8fa;
  animation: role-in .2s ease-out;
  font-family: "Helvetica Neue", Helvetica, "PingFang SC", "Microsoft YaHei", Arial, sans-serif;
}

/* 头部区 */
.role-header {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 16px;
  max-width: 1080px;
  margin: 0 auto 32px;

  .role-title {
    margin: 0 0 10px;
    font-size: 24px;
    font-weight: 600;
    color: #1d2129;
  }
  .role-sub {
    margin: 0;
    font-size: 14px;
    color: #4e5969;
  }
  .manage-entry {
    flex: none;
    color: #165dff;
    background: #fff;
    border: 1px solid #165dff;
    border-radius: 8px;
    transition: background .2s ease, color .2s ease;
    &:hover {
      color: #fff;
      background: #165dff;
    }
  }
}

/* 面试官卡片墙 */
.role-grid {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 20px;
  max-width: 1080px;
  margin: 0 auto;

  .role-card {
    padding: 28px 24px 20px;
    background: #fff;
    border: 1px solid #e5e6eb;
    border-radius: 16px;
    cursor: pointer;
    transition: transform .2s ease, box-shadow .2s ease, border-color .2s ease;

    &:hover {
      transform: translateY(-4px);
      border-color: #c9cdd4;
      box-shadow: 0 8px 24px rgba(29, 33, 41, 0.08);
    }

    .role-top {
      display: flex;
      align-items: center;
      gap: 14px;
      margin-bottom: 16px;
    }
    .role-icon {
      display: flex;
      align-items: center;
      justify-content: center;
      flex: none;
      width: 48px;
      height: 48px;
      color: #165dff;
      background: #e8f3ff;
      border-radius: 12px;
    }
    .role-info {
      min-width: 0;
    }
    .role-name {
      margin: 0 0 10px;
      font-size: 17px;
      font-weight: 600;
      color: #1d2129;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
    }
    .role-tags {
      display: flex;
      flex-wrap: wrap;
      gap: 6px;
    }
    .tag {
      display: inline-flex;
      align-items: center;
      padding: 2px 8px;
      font-size: 12px;
      line-height: 18px;
      border-radius: 4px;
      white-space: nowrap;
    }
    .tag-stars {
      color: #86909c;
      background: #f2f3f5;
      letter-spacing: 1px;
    }
    .tag-pressure {
      color: #f53f3f;
      background: #fff2f2;
    }
    .tag-followup {
      color: #165dff;
      background: #e8f3ff;
    }

    .role-desc {
      display: -webkit-box;
      -webkit-line-clamp: 2;
      -webkit-box-orient: vertical;
      overflow: hidden;
      min-height: 48px;
      margin: 0;
      font-size: 14px;
      line-height: 1.7;
      color: #4e5969;
    }
  }
}

.role-empty {
  max-width: 1080px;
  margin: 20px auto 0;
}

/* 能力提示条 */
.role-tips {
  display: flex;
  justify-content: center;
  flex-wrap: wrap;
  gap: 8px 36px;
  max-width: 1080px;
  margin: 32px auto 0;
  padding: 14px 24px;
  background: #f2f3f5;
  border-radius: 12px;
  font-size: 13px;
  color: #4e5969;
}

@keyframes role-in {
  from {
    opacity: 0;
    transform: translateY(8px);
  }
  to {
    opacity: 1;
    transform: translateY(0);
  }
}

/* 移动端：卡片 2 列 */
@media (max-width: 768px) {
  .role-home {
    padding: 24px 16px 16px;
  }
  .role-header {
    flex-direction: column;
    align-items: flex-start;
    margin-bottom: 20px;
  }
  .role-grid {
    grid-template-columns: repeat(2, 1fr);
    gap: 12px;

    .role-card {
      padding: 20px 16px 16px;
    }
    .role-icon {
      width: 40px;
      height: 40px;
    }
  }
  .role-tips {
    margin-top: 20px;
    gap: 8px 20px;
  }
}
</style>
