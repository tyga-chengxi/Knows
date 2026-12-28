/**
 * KnowsIcon 图标注册表（核心 55 个规范名冻结于 P0，其余 27 个在 P5a 前补齐）
 *
 * 跨端规范（M4）：
 * - Web：由 KnowsIcon/index.vue 内联本地 raw SVG（构建期 import.meta.glob 打包，不引外网/字体/Element 图标）。
 * - 小程序：可构建期读取 icons/*.svg，将 currentColor 替换为 tokens.css 中对应静态 hex 后生成 data-URI，
 *   或转换为小程序组件；每个 SVG 固定 viewBox="0 0 24 24"、fill="none"、stroke="currentColor"、
 *   stroke-width="1.75"、round 端点，不含 style、CSS 变量、外链 href、foreignObject、脚本或 ID 引用。
 * - 图标名即文件名（kebab-case），只允许引用冻结名单；未知名生产不渲染，dev 由组件 console.warn。
 */
const modules = import.meta.glob('./icons/*.svg', { eager: true, query: '?raw', import: 'default' })

function toIconName(filePath) {
  const file = filePath.slice(filePath.lastIndexOf('/') + 1)
  return file.replace(/\.svg$/i, '')
}

const iconMap = {}
for (const [filePath, raw] of Object.entries(modules)) {
  iconMap[toIconName(filePath)] = String(raw || '').trim()
}

export const iconNames = Object.freeze(Object.keys(iconMap).sort())

export function getIcon(name) {
  if (typeof name !== 'string' || !Object.prototype.hasOwnProperty.call(iconMap, name)) return ''
  return iconMap[name]
}

export function getIconBody(name) {
  const raw = getIcon(name)
  if (!raw) return ''
  return raw.replace(/^<svg[^>]*>/i, '').replace(/<\/svg>\s*$/i, '').trim()
}
