<template>
  <div class="knows-consumer-shell knows-theme-v2">
    <header class="knows-topbar">
      <div class="knows-topbar-inner">
        <router-link class="knows-brand" to="/app/start">
          <span class="knows-brand-mark">K</span>
          <span>Knows</span>
        </router-link>

        <nav class="knows-desktop-nav" aria-label="主导航">
          <router-link
            v-for="item in desktopNavItems"
            :key="item.path"
            :to="item.path"
            class="knows-nav-link"
            :class="{ 'is-active': isActiveNav(item.path) }"
          >{{ item.label }}</router-link>
        </nav>

        <div class="knows-topbar-actions">
          <router-link v-if="isAdminUser" to="/index" class="knows-admin-link">管理后台</router-link>
          <el-dropdown trigger="click" popper-class="knows-layer" @command="handleUserCommand">
            <button type="button" class="knows-user-trigger">
              <el-avatar :size="32" :src="userStore.avatar">{{ userInitial }}</el-avatar>
              <span class="knows-user-name">{{ displayName }}</span>
            </button>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item command="security">账号与设备安全</el-dropdown-item>
                <el-dropdown-item command="profile">个人中心</el-dropdown-item>
                <el-dropdown-item v-if="isAdminUser" command="admin">进入管理后台</el-dropdown-item>
                <el-dropdown-item divided command="logout">退出登录</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </div>
      </div>
    </header>

    <main class="knows-main" :class="{ 'has-bottom-nav': showMobileNav, 'is-immersive': isImmersive }">
      <div class="knows-main-inner">
        <router-view />
      </div>
    </main>

    <nav v-if="showMobileNav" class="knows-bottom-nav" aria-label="底部导航">
      <router-link
        v-for="item in mobileNavItems"
        :key="item.path"
        :to="item.path"
        class="knows-bottom-item"
        :class="{ 'is-active': isActiveNav(item.path) }"
      >
        <KnowsIcon :name="item.icon" :size="20" />
        <span>{{ item.label }}</span>
      </router-link>
    </nav>
  </div>
</template>

<script setup name="ConsumerLayout">
import KnowsIcon from '@/components/KnowsIcon/index.vue'
import useUserStore from '@/store/modules/user'

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()

const desktopNavItems = [
  { path: '/app/start', label: '开始面试' },
  { path: '/app/review', label: '复盘' },
  { path: '/app/resume', label: '简历' },
  { path: '/app/application', label: '投递' },
  { path: '/app/report', label: '周报' }
]
const mobileNavItems = [
  { path: '/app/start', label: '面试', icon: 'nav-interview' },
  { path: '/app/review', label: '复盘', icon: 'nav-review' },
  { path: '/app/resume', label: '简历', icon: 'nav-resume' },
  { path: '/app/application', label: '投递', icon: 'nav-application' },
  { path: '/app/security', label: '我的', icon: 'nav-me' }
]

const displayName = computed(() => userStore.nickName || userStore.name || '求职者')
const userInitial = computed(() => (displayName.value || 'K').slice(0, 1).toUpperCase())
const isAdminUser = computed(() => (userStore.roles || []).some((r) => r === 'admin' || r === 'knowledge'))
const showMobileNav = computed(() => !route.meta?.hideMobileNav)
const isImmersive = computed(() => Boolean(route.meta?.hideMobileNav || route.path.startsWith('/app/chat')))

function isActiveNav(targetPath) {
  const active = route.meta?.activeNav || route.path
  return active === targetPath || route.path.startsWith(`${targetPath}/`)
}

async function handleUserCommand(command) {
  if (command === 'security') return router.push('/app/security')
  if (command === 'profile') return router.push('/user/profile')
  if (command === 'admin') return router.push('/index')
  if (command === 'logout') {
    await userStore.logOut()
    router.replace('/app/login')
  }
}
</script>

<style lang="scss" scoped>
.knows-consumer-shell {
  display: flex; flex-direction: column;
  min-height: 100vh; min-height: 100dvh;
  background: var(--knows-surface-page);
  color: var(--knows-text-primary);
  font-family: var(--knows-font-family-base);
  font-size: var(--knows-font-base);
  line-height: var(--knows-line-height);
  -webkit-font-smoothing: antialiased;
}

.knows-topbar {
  position: sticky; top: 0; z-index: 40;
  height: calc(var(--knows-topbar-h) + var(--knows-safe-top));
  padding-top: var(--knows-safe-top);
  background: var(--knows-surface);
  border-bottom: 1px solid var(--knows-border-subtle);
}

.knows-topbar-inner {
  height: var(--knows-topbar-h);
  max-width: var(--knows-content-max-width);
  margin: 0 auto; padding: 0 var(--knows-space-5);
  display: flex; align-items: center; justify-content: space-between; gap: var(--knows-space-4);
}

.knows-brand {
  display: inline-flex; align-items: center; gap: var(--knows-space-2); flex: none;
  font-weight: var(--knows-font-weight-bold); font-size: var(--knows-font-lg);
  color: var(--knows-text-primary);
}
.knows-brand-mark {
  width: 28px; height: 28px; border-radius: var(--knows-radius-sm);
  background: var(--knows-color-primary); color: var(--knows-text-inverse);
  display: inline-flex; align-items: center; justify-content: center;
  font-size: var(--knows-font-base); font-weight: var(--knows-font-weight-bold);
}

.knows-desktop-nav { display: flex; align-items: center; gap: var(--knows-space-2); height: 100%; min-width: 0; }
.knows-nav-link {
  position: relative; display: inline-flex; align-items: center;
  min-height: var(--knows-touch-min); padding: 0 var(--knows-space-3);
  color: var(--knows-text-regular); font-size: var(--knows-font-base); white-space: nowrap;
  transition: color var(--knows-duration-base) var(--knows-ease-standard);
  &::after {
    content: ''; position: absolute; left: var(--knows-space-3); right: var(--knows-space-3); bottom: 0;
    height: 2px; border-radius: var(--knows-radius-xs); background: transparent;
  }
  &:hover { color: var(--knows-color-primary); }
  &.is-active { color: var(--knows-color-primary); font-weight: var(--knows-font-weight-semibold); }
  &.is-active::after { background: var(--knows-color-primary); }
}

.knows-topbar-actions { display: flex; align-items: center; gap: var(--knows-space-3); flex: none; }
.knows-admin-link {
  font-size: var(--knows-font-sm); color: var(--knows-text-secondary); white-space: nowrap;
  &:hover { color: var(--knows-color-primary); }
}
.knows-user-trigger {
  display: inline-flex; align-items: center; gap: var(--knows-space-2);
  min-height: var(--knows-touch-min); padding: 4px var(--knows-space-2) 4px 4px;
  border: 0; background: transparent; color: var(--knows-text-primary); cursor: pointer;
  transition: background-color var(--knows-duration-base) var(--knows-ease-standard);
  &:hover { background: var(--knows-surface-muted); border-radius: var(--knows-radius-sm); }
}
.knows-user-name {
  max-width: 96px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
  font-size: var(--knows-font-sm);
}

.knows-main { display: flex; flex: 1; flex-direction: column; width: 100%; }
.knows-main-inner {
  flex: 1; width: 100%; max-width: var(--knows-content-max-width);
  margin: 0 auto; padding: var(--knows-space-4) var(--knows-space-5);
}
.knows-bottom-nav { display: none; }

@media (max-width: 767px) {
  .knows-desktop-nav, .knows-user-name, .knows-admin-link { display: none; }
  .knows-topbar-inner, .knows-main-inner { padding-left: var(--knows-space-3); padding-right: var(--knows-space-3); }
  .knows-main.has-bottom-nav {
    padding-bottom: calc(var(--knows-bottom-bar-h) + var(--knows-safe-bottom) + var(--knows-space-2));
  }
  .knows-bottom-nav {
    position: fixed; left: 0; right: 0; bottom: 0; z-index: 45;
    display: grid; grid-template-columns: repeat(5, 1fr);
    height: calc(var(--knows-bottom-bar-h) + var(--knows-safe-bottom));
    padding-bottom: var(--knows-safe-bottom);
    background: var(--knows-surface); border-top: 1px solid var(--knows-border-subtle);
  }
  .knows-bottom-item {
    display: flex; flex-direction: column; align-items: center; justify-content: center;
    gap: var(--knows-space-1);
    min-width: var(--knows-touch-min); min-height: var(--knows-touch-min);
    font-size: var(--knows-font-xs); color: var(--knows-text-tertiary);
    transition: color var(--knows-duration-base) var(--knows-ease-standard);
    &.is-active { color: var(--knows-color-primary); font-weight: var(--knows-font-weight-semibold); }
  }
}
</style>
