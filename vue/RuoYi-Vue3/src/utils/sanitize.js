import { marked } from 'marked'
import DOMPurify from 'dompurify'

// 允许展示的 Markdown 产物标签/属性（白名单，按需收窄）
const ALLOWED_TAGS = [
  'a', 'p', 'br', 'strong', 'b', 'em', 'i', 'del', 's',
  'code', 'pre', 'blockquote', 'ul', 'ol', 'li', 'hr',
  'h1', 'h2', 'h3', 'h4', 'h5', 'h6',
  'table', 'thead', 'tbody', 'tr', 'th', 'td',
  'img', 'span', 'div', 'input'
]
const ALLOWED_ATTR = [
  'href', 'title', 'src', 'alt', 'class', 'align',
  'colspan', 'rowspan', 'type', 'checked', 'disabled', 'start'
]
const EXTERNAL_LINK_RE = /^(?:https?:)?\/\//i

/**
 * 将 Markdown 渲染为可安全用于 v-html 的 HTML。
 * 统一经 DOMPurify 白名单净化，外链补 target=_blank 与 rel=noopener noreferrer。
 */
export function renderSafeMarkdown(content) {
  if (content === null || content === undefined || content === '') return ''
  const rawHtml = marked(String(content), { breaks: true, gfm: true })
  const html = typeof rawHtml === 'string' ? rawHtml : ''
  const clean = DOMPurify.sanitize(html, {
    ALLOWED_TAGS,
    ALLOWED_ATTR,
    ALLOW_DATA_ATTR: false,
    ALLOW_ARIA_ATTR: false,
    FORBID_TAGS: ['style', 'script', 'iframe', 'object', 'embed', 'form']
  })
  if (typeof document === 'undefined') return clean

  const template = document.createElement('template')
  template.innerHTML = clean
  template.content.querySelectorAll('a[href]').forEach((link) => {
    const href = link.getAttribute('href') || ''
    if (EXTERNAL_LINK_RE.test(href)) {
      link.setAttribute('target', '_blank')
      link.setAttribute('rel', 'noopener noreferrer')
    }
  })
  return template.innerHTML
}

export default renderSafeMarkdown
