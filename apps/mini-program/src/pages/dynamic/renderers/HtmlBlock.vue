<template>
  <view :style="getWrapperStyle(p)">
    <rich-text :nodes="sanitizedHtml" />
  </view>
</template>

<script setup lang="ts">
import { getWrapperStyle } from './composables'
import { computed } from 'vue'

interface HtmlBlockData {
  content?: string
  html?: string
  bgColor?: string
  borderRadius?: number
  [key: string]: unknown
}

interface BlockData {
  type?: string
  props?: HtmlBlockData
}

const props = defineProps<{ block: BlockData; props: HtmlBlockData }>()
const p = computed(() => props.props || props.block?.props || {})

/**
 * P1-5 安全加固: HTML 消毒 — 移除所有 XSS 向量
 *
 * 防护层级:
 *   1. 移除 null 字符（防止 on\x00click 绕过）
 *   2. 解码 HTML 实体（防止 &#106;avascript: 绕过）
 *   3. 移除危险标签: script, iframe, object, embed, base, meta, svg, math, form, link
 *   4. 移除所有 on* 事件属性
 *   5. 移除 javascript:/vbscript:/data: URI
 *   6. 移除 style 属性中的 expression()
 *   7. 移除 formaction, xlink:href 等危险属性
 *
 * 虽然 rich-text 组件本身会过滤部分标签，
 * 但仍需在渲染前完成全面消毒，防止绕过和未来组件变更。
 */

/** HTML 实体解码映射（常见 XSS 绕过用实体） */
const ENTITY_MAP: Record<string, string> = {
  '&lt;': '<',
  '&gt;': '>',
  '&quot;': '"',
  '&#39;': "'",
  '&apos;': "'",
  '&#x27;': "'",
  '&#39': "'",
  '&#x2f;': '/',
  '&#47;': '/',
  '&#x60;': '`',
  '&#96;': '`',
  '&#60;': '<',
  '&#62;': '>',
  '&#34;': '"',
  '&amp;': '&',
}

/** 解码 HTML 实体（仅解码可能与 XSS 绕过相关的实体） */
function decodeEntities(html: string): string {
  // 解码命名实体
  let result = html.replace(/&(lt|gt|quot|apos|amp);/gi, (m) => ENTITY_MAP[m.toLowerCase()] || m)
  // 解码数字实体（十进制和十六进制）
  result = result.replace(/&#(\d+);/g, (_, dec) => String.fromCharCode(parseInt(dec, 10)))
  result = result.replace(/&#x([0-9a-f]+);/gi, (_, hex) => String.fromCharCode(parseInt(hex, 16)))
  return result
}

/** 危险标签及其处理方式: 移除标签和内容（void 标签只移除自身） */
const DANGEROUS_TAGS_WITH_CONTENT = [
  'script', 'iframe', 'object', 'embed', 'svg', 'math',
  'form', 'noscript', 'template', 'style', 'xml',
].join('|')

/** 危险自闭合/void 标签: 只移除标签本身 */
const DANGEROUS_VOID_TAGS = ['base', 'meta', 'link'].join('|')

const sanitizedHtml = computed(() => {
  const raw = String(p.value.content || p.value.html || '')
  if (!raw) return ''

  let html = raw

  // 1. 移除 null 字符和控制字符（防止 on\x00click 等绕过）
  // eslint-disable-next-line no-control-regex -- 安全用途: 移除控制字符防止 XSS 绕过
  html = html.replace(/[\x00-\x08\x0B\x0C\x0E-\x1F]/g, '')

  // 2. 解码 HTML 实体（在后续过滤之前解码，防止实体编码绕过）
  html = decodeEntities(html)
  // 解码后可能产生新的实体，再解码一次
  html = decodeEntities(html)

  // 3. 移除 HTML 注释（条件注释可包含 IE 条件执行代码）
  html = html.replace(/<!--[\s\S]*?-->/g, '')
  html = html.replace(/<!\[if[\s\S]*?\]>/gi, '')
  html = html.replace(/<!\[endif\]>/gi, '')

  // 4. 移除危险标签及其内容（script, iframe, object, embed, svg, math, form 等）
  html = html.replace(
    new RegExp(`<(${DANGEROUS_TAGS_WITH_CONTENT})\\b[^>]*>[\\s\\S]*?<\\/\\1>`, 'gi'),
    '',
  )
  // 移除未闭合的危险标签
  html = html.replace(
    new RegExp(`<(${DANGEROUS_TAGS_WITH_CONTENT})\\b[^>]*/?>`, 'gi'),
    '',
  )
  // 移除危险 void 标签（base, meta, link）
  html = html.replace(
    new RegExp(`<(${DANGEROUS_VOID_TAGS})\\b[^>]*/?>`, 'gi'),
    '',
  )

  // 5. 移除所有 on* 事件属性 (onclick, onload, onerror 等)
  //    覆盖: on\w+="..." / on\w+='...' / on\w+=value / on\w+ (布尔属性)
  html = html.replace(/\s+on\w+\s*=\s*"[^"]*"/gi, '')
  html = html.replace(/\s+on\w+\s*=\s*'[^']*'/gi, '')
  html = html.replace(/\s+on\w+\s*=\s*[^\s>]+/gi, '')
  html = html.replace(/\s+on\w+(?=\s|>|\/)/gi, '')

  // 6. 移除 javascript: / vbscript: URI (href, src, action, formaction, xlink:href 等)
  const DANGER_URI_ATTR = '(href|src|action|formaction|xlink:href|background|poster|data|cite)'
  html = html.replace(
    new RegExp(`${DANGER_URI_ATTR}\\s*=\\s*["']?\\s*(javascript|vbscript|data):`, 'gi'),
    '$1="#"',
  )

  // 7. 移除 style 属性中的 expression() (IE CSS 表达式 XSS)
  html = html.replace(/style\s*=\s*"[^"]*expression\s*\([^"]*"/gi, 'style=""')
  html = html.replace(/style\s*=\s*'[^']*expression\s*\([^']*'/gi, "style=''")
  // 移除 style 属性中的 url(javascript:...)
  html = html.replace(/style\s*=\s*"[^"]*url\s*\(\s*['"]?\s*javascript:[^"]*"/gi, 'style=""')
  html = html.replace(/style\s*=\s*'[^']*url\s*\(\s*['"]?\s*javascript:[^']*'/gi, "style=''")
  // 移除 style 属性中的 -moz-binding (Firefox XSS 向量)
  html = html.replace(/style\s*=\s*"[^"]*-moz-binding[^"]*"/gi, 'style=""')
  html = html.replace(/style\s*=\s*'[^']*-moz-binding[^']*'/gi, "style=''")

  // 8. 移除 xmlns 属性（防止 SVG 命名空间注入）
  html = html.replace(/\s+xmlns\s*=\s*"[^"]*"/gi, '')
  html = html.replace(/\s+xmlns\s*=\s*'[^']*'/gi, '')

  return html
})
</script>
