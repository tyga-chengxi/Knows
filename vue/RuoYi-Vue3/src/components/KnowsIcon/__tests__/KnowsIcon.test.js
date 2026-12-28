import { describe, expect, it } from 'vitest'
import { iconNames, getIcon, getIconBody } from '@/components/KnowsIcon/registry'

const CORE_55 = [
  'nav-interview', 'nav-review', 'nav-resume', 'nav-application', 'nav-report',
  'nav-me', 'admin', 'back', 'chevron-down', 'chevron-right',
  'search', 'refresh', 'plus', 'edit', 'trash', 'eye', 'download', 'upload',
  'filter', 'check', 'warning', 'info', 'loading',
  'career', 'level', 'interviewer', 'star', 'star-filled',
  'send', 'mic', 'stopwatch', 'stop-square', 'ai', 'user', 'speaker', 'bolt',
  'list', 'file-text', 'chart-bar', 'chart-line', 'pie', 'calendar', 'history',
  'file-up', 'scan', 'tag', 'check-circle',
  'building', 'map-pin', 'funnel', 'external-link',
  'shield', 'smartphone', 'lock', 'monitor'
]

describe('KnowsIcon 核心图标注册表', () => {
  it('核心 55 个规范图标全部注册且命名唯一', () => {
    expect(CORE_55).toHaveLength(55)
    expect(new Set(CORE_55).size).toBe(55)
    expect(iconNames).toEqual([...CORE_55].sort())
    expect(Object.isFrozen(iconNames)).toBe(true)
  })

  it('每个图标均为 24x24 圆角线性 SVG，且不含脚本、样式、外链或 ID 引用', () => {
    for (const name of CORE_55) {
      const raw = getIcon(name)
      expect(raw, `${name} 应存在`).toBeTruthy()
      expect(raw.startsWith('<svg '), `${name} 根节点`).toBe(true)
      expect(raw.endsWith('</svg>'), `${name} 闭合标签`).toBe(true)
      expect(raw).toContain('viewBox="0 0 24 24"')
      expect(raw).toContain('fill="none"')
      expect(raw).toContain('stroke="currentColor"')
      expect(raw).toContain('stroke-width="1.75"')
      expect(raw).toContain('stroke-linecap="round"')
      expect(raw).toContain('stroke-linejoin="round"')

      expect(raw, `${name} 内嵌脚本`).not.toMatch(/<script/i)
      expect(raw, `${name} 内嵌样式`).not.toMatch(/<style/i)
      expect(raw, `${name} foreignObject`).not.toMatch(/<foreignObject/i)
      expect(raw, `${name} 事件属性`).not.toMatch(/\son[a-z]+\s*=/i)
      expect(raw, `${name} 样式属性`).not.toMatch(/\sstyle\s*=/i)
      expect(raw, `${name} ID 引用`).not.toMatch(/\sid\s*=/i)
      expect(raw, `${name} 外链`).not.toMatch(/\s(href|xlink:href)\s*=/i)
      expect(raw, `${name} 脚本协议`).not.toMatch(/javascript:/i)
      expect(raw.match(/<svg\b/g), `${name} 单一 SVG 根`).toHaveLength(1)
      expect(raw.match(/<\/svg>/g), `${name} 单一闭合 SVG`).toHaveLength(1)

      const body = getIconBody(name)
      expect(body, `${name} 图标主体`).toBeTruthy()
      expect(body).not.toMatch(/<\/?svg/i)
    }
  })

  it('未知图标名与非法入参安全返回空值且不抛错', () => {
    const unknown = '__not_a_registered_icon__'
    expect(() => getIcon(unknown)).not.toThrow()
    expect(() => getIconBody(unknown)).not.toThrow()
    expect(getIcon(unknown)).toBe('')
    expect(getIconBody(unknown)).toBe('')
    expect(getIcon('toString')).toBe('')
    expect(getIcon('../icons/search')).toBe('')
    expect(getIcon(undefined)).toBe('')
    expect(getIcon(null)).toBe('')
    expect(getIconBody('')).toBe('')
  })
})
