/**
 * S1修复: 小程序端轻量级 HTML 净化器
 * 微信小程序 rich-text 组件虽不执行 <script>，但仍需过滤:
 * - 事件属性 (onerror, onclick, onload 等)
 * - javascript: 协议 URL
 * - 危险标签 (script, iframe, object, embed, form)
 * - data: 协议 (防止 base64 编码的恶意内容)
 */

// 需要完全移除的危险标签
const DANGEROUS_TAGS = /(<\/?)(script|iframe|object|embed|form|input|textarea|button|select|link|meta|base)([\s>/])/gi

// 事件属性 (on*)
const EVENT_ATTRS = /\s+on\w+\s*=\s*(?:"[^"]*"|'[^']*'|[^\s>]+)/gi

// javascript: / vbscript: / data: 协议 (在 href/src/action 属性中)
const DANGEROUS_PROTOCOLS = /(href|src|action)\s*=\s*(?:"[^"]*(?:javascript|vbscript|data)\s*:[^"]*"|'[^']*(?:javascript|vbscript|data)\s*:[^']*')/gi

// style 中的 expression() / url(javascript:) / behavior
const DANGEROUS_CSS = /style\s*=\s*(?:"[^"]*(?:expression|javascript|behavior|@import)[^"]*"|'[^']*(?:expression|javascript|behavior|@import)[^']*')/gi

/**
 * 净化 HTML 字符串，移除危险内容
 * 适用于小程序 rich-text 组件的 nodes 属性
 */
export function sanitizeHtml(html: string): string {
  if (!html) return ''
  return html
    .replace(DANGEROUS_TAGS, '$1span$3')  // 将危险标签替换为 span
    .replace(EVENT_ATTRS, '')              // 移除所有事件属性
    .replace(DANGEROUS_PROTOCOLS, '$1="#"') // 将危险协议替换为 #
    .replace(DANGEROUS_CSS, '')            // 移除危险 CSS
}
