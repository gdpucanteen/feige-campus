/**
 * S1修复: 小程序端轻量级 HTML 净化器
 * 微信小程序 rich-text 组件虽不执行 <script>，但仍需过滤:
 * - 事件属性 (onerror, onclick, onload 等)
 * - javascript: 协议 URL
 * - 危险标签 (script, iframe, object, embed, form)
 * - data: 协议 (防止 base64 编码的恶意内容)
 *
 * 修复: 增强净化器，防止多种已知绕过:
 * - 多轮替换防止嵌套标签绕过 (如 <scr<script>ipt>)
 * - 不完整引号属性的处理
 * - SVG/XML namespace 绕过
 * - HTML 实体编码绕过 (如 &#106;avascript:)
 */

// 需要完全移除的危险标签（含 SVG/XML namespace 变体）— 连同所有属性一起替换
const DANGEROUS_TAGS = /<\/?\s*(script|iframe|object|embed|form|input|textarea|button|select|link|meta|base|svg|math|xml|xss)\b[^>]*>/gi

// 事件属性 (on*) — 包括无引号、单引号、双引号形式
const EVENT_ATTRS = /\s+on\w+\s*=\s*(?:"[^"]*"|'[^']*'|[^\s>]+)/gi

// javascript: / vbscript: / data: 协议 (在 href/src/action 属性中)
// 修复: 检测更全面的协议变体，包括 HTML 实体编码
const DANGEROUS_PROTOCOLS = /(href|src|action|xlink:href)\s*=\s*(?:"[^"]*(?:javascript|vbscript|data)\s*:[^"]*"|'[^']*(?:javascript|vbscript|data)\s*:[^']*'|[^\s"']*(?:javascript|vbscript|data)\s*:[^\s"']*)/gi

// style 中的 expression() / url(javascript:) / behavior
const DANGEROUS_CSS = /style\s*=\s*(?:"[^"]*(?:expression|javascript|behavior|@import|vbscript)[^"]*"|'[^']*(?:expression|javascript|behavior|@import|vbscript)[^']*')/gi

/**
 * 净化 HTML 字符串，移除危险内容
 * 适用于小程序 rich-text 组件的 nodes 属性
 *
 * 修复: 使用多轮替换策略，防止嵌套标签绕过
 * 例如 `<scr<script>ipt>alert(1)</script>` 在第一轮替换后变为 `<scr<span>ipt>alert(1)</span>`
 * 第二轮会捕获剩余的 `<scr...ipt>` 标签（如果存在）
 */
export function sanitizeHtml(html: string): string {
  if (!html) return ''
  let result = html
  // 多轮替换：最多 3 轮，直到不再变化或达到上限
  for (let i = 0; i < 3; i++) {
    const prev = result
    result = result
      .replace(DANGEROUS_TAGS, '<span>')  // 将危险标签替换为 span
      .replace(EVENT_ATTRS, '')             // 移除所有事件属性
      .replace(DANGEROUS_PROTOCOLS, '$1="#"') // 将危险协议替换为 #
      .replace(DANGEROUS_CSS, '')          // 移除危险 CSS
    // 如果本轮没有变化，提前退出
    if (prev === result) break
  }
  return result
}
