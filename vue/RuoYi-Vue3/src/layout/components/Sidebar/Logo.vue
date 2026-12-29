<template>
  <div class="sidebar-logo-container" :class="{ 'collapse': collapse }">
    <transition name="sidebarLogoFade">
      <router-link v-if="collapse" key="collapse" class="sidebar-logo-link" to="/">
        <h1 class="sidebar-title">Knows</h1>
      </router-link>
      <router-link v-else key="expand" class="sidebar-logo-link" to="/">
        <div class="logo-brand">
          <h1 class="sidebar-title">Knows</h1>
          <span class="logo-subtitle">秋招AI面试助手</span>
        </div>
      </router-link>
    </transition>
  </div>
</template>

<script setup>
import useSettingsStore from '@/store/modules/settings'
import variables from '@/assets/styles/variables.module.scss'

defineProps({
  collapse: {
    type: Boolean,
    required: true
  }
})

const settingsStore = useSettingsStore()
const sideTheme = computed(() => settingsStore.sideTheme)

// 获取Logo背景色（品牌区比侧边栏更深，形成识别区）
const getLogoBackground = computed(() => {
  if (settingsStore.isDark) {
    return 'var(--sidebar-bg)'
  }
  if (settingsStore.navType == 3) {
    return variables.menuLightBg
  }
  return sideTheme.value === 'theme-dark' ? '#000b17' : variables.menuLightBg
})

// 获取Logo文字颜色
const getLogoTextColor = computed(() => {
  if (settingsStore.isDark) {
    return 'var(--sidebar-logo-text)'
  }
  if (settingsStore.navType == 3) {
    return variables.menuLightText
  }
  return sideTheme.value === 'theme-dark' ? '#fff' : variables.menuLightText
})
</script>

<style lang="scss" scoped>
.sidebarLogoFade-enter-active {
  transition: opacity 1.5s;
}

.sidebarLogoFade-enter,
.sidebarLogoFade-leave-to {
  opacity: 0;
}

.sidebar-logo-container {
  position: relative;
  height: 50px;
  line-height: 50px;
  background: v-bind(getLogoBackground);
  overflow: hidden;

  & .sidebar-logo-link {
    height: 100%;
    width: 100%;

    & .sidebar-title {
      margin: 0;
      color: v-bind(getLogoTextColor);
      font-weight: 600;
      line-height: 50px;
      font-size: 16px;
      font-family: Avenir, Helvetica Neue, Arial, Helvetica, sans-serif;
    }
  }

  /* 展开态：Knows + 副标题 两行品牌区 */
  & .logo-brand {
    display: flex;
    flex-direction: column;
    justify-content: center;
    height: 50px;
    padding-left: 20px;
    text-align: left;

    .sidebar-title {
      line-height: 1.1;
      letter-spacing: 1px;
    }

    .logo-subtitle {
      margin-top: 4px;
      font-size: 10px;
      line-height: 1;
      color: #74808C;
      letter-spacing: 0.5px;
    }
    :global(html.dark) .logo-subtitle {
      color: rgba(255, 255, 255, 0.55);
    }
  }

  /* 折叠态：仅 Knows 居中 */
  &.collapse {
    .sidebar-title {
      font-size: 15px;
      text-align: center;
    }
  }
}
</style>