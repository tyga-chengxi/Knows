// @vitest-environment jsdom
import { describe, expect, it } from 'vitest'
import { renderSafeMarkdown } from '@/utils/sanitize'

describe('renderSafeMarkdown', () => {
  it('空内容返回空字符串，正常 Markdown 保留常见排版标签', () => {
    expect(renderSafeMarkdown('')).toBe('')
    expect(renderSafeMarkdown(null)).toBe('')
    expect(renderSafeMarkdown(undefined)).toBe('')

    const html = renderSafeMarkdown('**加粗** 与 `code`\n\n- 第一项\n- 第二项')
    expect(html).toContain('<strong>加粗</strong>')
    expect(html).toContain('<code>code</code>')
    expect(html).toContain('<li>第一项</li>')
    expect(html).toContain('<li>第二项</li>')
  })

  it('净化脚本、事件属性、iframe 与 javascript: 链接', () => {
    const html = renderSafeMarkdown([
      '<script>alert(1)</script>',
      '<img src="x" onerror="alert(2)">',
      '<iframe src="https://evil.example"></iframe>',
      '[点我](javascript:alert(3))',
      '<a href="javascript:alert(4)">危险链接</a>',
      '<div style="position:fixed" onclick="alert(5)">文本</div>'
    ].join('\n\n'))

    expect(html).not.toMatch(/<script/i)
    expect(html).not.toMatch(/onerror/i)
    expect(html).not.toMatch(/onclick/i)
    expect(html).not.toMatch(/javascript:/i)
    expect(html).not.toMatch(/<iframe/i)
    expect(html).not.toMatch(/style=/i)
    expect(html).toContain('文本')
  })

  it('外链补 target=_blank 与 rel=noopener noreferrer，站内链接不补', () => {
    const html = renderSafeMarkdown('[外部](https://example.com/a) [协议相对](//example.com/b) [站内](/knows/review)')
    expect(html).toContain('href="https://example.com/a"')
    expect(html).toContain('target="_blank"')
    expect(html).toContain('rel="noopener noreferrer"')

    const template = document.createElement('template')
    template.innerHTML = html
    const links = Array.from(template.content.querySelectorAll('a'))
    const external = links.find((a) => a.getAttribute('href') === 'https://example.com/a')
    const protocolRelative = links.find((a) => a.getAttribute('href') === '//example.com/b')
    const internal = links.find((a) => a.getAttribute('href') === '/knows/review')

    expect(external.getAttribute('target')).toBe('_blank')
    expect(external.getAttribute('rel')).toBe('noopener noreferrer')
    expect(protocolRelative.getAttribute('target')).toBe('_blank')
    expect(protocolRelative.getAttribute('rel')).toBe('noopener noreferrer')
    expect(internal.getAttribute('target')).toBeNull()
    expect(internal.getAttribute('rel')).toBeNull()
  })
})
