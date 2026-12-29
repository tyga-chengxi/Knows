import defaultSettings from '@/settings'
import { useDark, useToggle } from '@vueuse/core'
import { useDynamicTitle } from '@/utils/dynamicTitle'
import { handleThemeStyle } from '@/utils/theme'

const isDark = useDark()
const toggleDark = useToggle(isDark)

const { theme, sideTheme, showSettings, navType, tagsView, tagsViewPersist, tagsIcon, tagsViewStyle, fixedHeader, sidebarLogo, dynamicTitle, footerVisible, footerContent } = defaultSettings

/** 旧 layout-setting 一次性迁移：旧默认蓝归一为墨青、旧默认深色侧栏归一为浅色，保留用户自定义色与手动深色切换 */
const LEGACY_DEFAULT_THEMES = ['#165DFF', '#409EFF']
const LAYOUT_SETTING_VERSION = 2

function readStorageSetting() {
  let stored = null
  try {
    stored = JSON.parse(localStorage.getItem('layout-setting')) || {}
  } catch {
    stored = {}
  }
  if (!stored || typeof stored !== 'object') return {}
  if (Number(stored.layoutSettingVersion) >= LAYOUT_SETTING_VERSION) return stored
  const migrated = { ...stored }
  if (LEGACY_DEFAULT_THEMES.includes(String(migrated.theme || '').toUpperCase())) {
    migrated.theme = theme
  }
  if (migrated.sideTheme === 'theme-dark') {
    migrated.sideTheme = sideTheme
  }
  migrated.layoutSettingVersion = LAYOUT_SETTING_VERSION
  try {
    localStorage.setItem('layout-setting', JSON.stringify(migrated))
  } catch { /* localStorage 不可用时忽略持久化 */ }
  return migrated
}

const storageSetting = readStorageSetting()

const useSettingsStore = defineStore(
  'settings',
  {
    state: () => ({
      title: '',
      theme: storageSetting.theme || theme,
      sideTheme: storageSetting.sideTheme || sideTheme,
      showSettings: showSettings,
      navType: storageSetting.navType === undefined ? navType : storageSetting.navType,
      tagsView: storageSetting.tagsView === undefined ? tagsView : storageSetting.tagsView,
      tagsViewPersist: storageSetting.tagsViewPersist === undefined ? tagsViewPersist : storageSetting.tagsViewPersist,
      tagsIcon: storageSetting.tagsIcon === undefined ? tagsIcon : storageSetting.tagsIcon,
      tagsViewStyle: storageSetting.tagsViewStyle === undefined ? tagsViewStyle : storageSetting.tagsViewStyle,
      fixedHeader: storageSetting.fixedHeader === undefined ? fixedHeader : storageSetting.fixedHeader,
      sidebarLogo: storageSetting.sidebarLogo === undefined ? sidebarLogo : storageSetting.sidebarLogo,
      dynamicTitle: storageSetting.dynamicTitle === undefined ? dynamicTitle : storageSetting.dynamicTitle,
      footerVisible: storageSetting.footerVisible === undefined ? footerVisible : storageSetting.footerVisible,
      footerContent: footerContent,
      isDark: isDark.value
    }),
    actions: {
      // 修改布局设置
      changeSetting(data) {
        const { key, value } = data
        if (this.hasOwnProperty(key)) {
          this[key] = value
        }
      },
      // 设置网页标题
      setTitle(title) {
        this.title = title
        useDynamicTitle()
      },
      // 切换暗黑模式
      toggleTheme() {
        this.isDark = !this.isDark
        toggleDark()
        nextTick(() => {
          handleThemeStyle(this.theme)
        })
      }
    }
  }
)

export default useSettingsStore
