import DOMPurify from 'dompurify'
import type { TableRecord } from '@/api'

/** 区块属性（页面搭建器动态 schema，字段随区块类型变化） */
export type BlockProps = Record<string, unknown>

/** Normalize schema values before using them in CSS or arithmetic. */
export const toNumber = (value: unknown, fallback: number): number => {
  if (typeof value === 'number') return Number.isFinite(value) ? value : fallback
  if (typeof value !== 'string' || value.trim() === '') return fallback
  const parsed = Number(value)
  return Number.isFinite(parsed) ? parsed : fallback
}

/** 安全解析 JSON 字符串/数组为记录列表 */
export const parseJson = (val: unknown): TableRecord[] => {
  try {
    return Array.isArray(val) ? val : JSON.parse((val as string) || '[]')
  } catch {
    return []
  }
}

/**
 * BUG-11修复: 富文本编辑器 foreColor 产出 <font color>、justify* 产出 style="text-align:..."，
 * 二者必须进入白名单，否则工具栏颜色/对齐按钮的产物在每次 onInput sanitize 时被剥除。
 *
 * S6 语义保持: style 属性不放行任意 CSS，而是先经 sanitizeStyleAttr 值过滤——
 * 仅保留 color / text-align 两个声明，且值必须匹配安全模式（拒绝 url()、expression()、
 * @import、behavior 等历史 CSS 攻击向量），杜绝 CSS expression / background:url(javascript:) 绕过。
 */
const SAFE_COLOR_VALUE = /^(#[0-9a-f]{3,8}|rgba?\([\d\s,%.]+\)|hsla?\([\d\s,%.]+\)|[a-z]{3,20})$/i
const SAFE_ALIGN_VALUE = /^(left|center|right|justify|start|end)$/i

const sanitizeStyleDecl = (decl: string): string => {
  const idx = decl.indexOf(':')
  if (idx <= 0) return ''
  const prop = decl.slice(0, idx).trim().toLowerCase()
  const value = decl.slice(idx + 1).trim()
  if (!prop || !value) return ''
  // 双重保险: 无论属性名，值中出现危险模式一律丢弃
  if (/url\s*\(|expression\s*\(|javascript:|@import|behavior\s*:/i.test(value)) return ''
  if (prop === 'color') return SAFE_COLOR_VALUE.test(value) ? `color: ${value}` : ''
  if (prop === 'text-align') return SAFE_ALIGN_VALUE.test(value) ? `text-align: ${value}` : ''
  return ''
}

const sanitizeStyleAttr = (value: unknown): string => {
  if (typeof value !== 'string' || value === '') return ''
  return value
    .split(';')
    .map(sanitizeStyleDecl)
    .filter(Boolean)
    .join('; ')
}

const sanitizeColorAttr = (value: unknown): string => {
  const v = typeof value === 'string' ? value.trim() : ''
  // <font color> 仅允许颜色字面量（十六进制/rgb/hsl/颜色关键字）
  return SAFE_COLOR_VALUE.test(v) ? v : ''
}

interface SanitizeAttributeHookData {
  attrName: string
  attrValue: string
  keepAttr: boolean
}

let styleHookInstalled = false
const installSanitizeHooks = () => {
  if (styleHookInstalled) return
  styleHookInstalled = true
  // dompurify 3.x 类型未导出 addHook，这里收窄为最小 hook 接口
  const purify = DOMPurify as unknown as {
    addHook: (hook: 'uponSanitizeAttribute', cb: (_node: unknown, data: unknown) => void) => void
  }
  purify.addHook('uponSanitizeAttribute', (_node, data) => {
    const d = data as SanitizeAttributeHookData
    if (d.attrName === 'style') {
      d.attrValue = sanitizeStyleAttr(d.attrValue)
      // 净化后为空则直接移除该属性，避免输出空 style
      if (d.attrValue === '') d.keepAttr = false
    } else if (d.attrName === 'color') {
      d.attrValue = sanitizeColorAttr(d.attrValue)
      if (d.attrValue === '') d.keepAttr = false
    }
  })
}

export const sanitizeHtml = (raw: unknown): string => {
  installSanitizeHooks()
  return DOMPurify.sanitize((raw as string) || '', {
    // BUG-11: 新增 font 标签（foreColor 产物）与 color/style 属性
    ALLOWED_TAGS: ['p', 'br', 'b', 'i', 'strong', 'em', 'u', 's', 'a', 'img', 'ul', 'ol', 'li', 'h1', 'h2', 'h3', 'h4', 'h5', 'h6', 'blockquote', 'code', 'pre', 'span', 'div', 'table', 'thead', 'tbody', 'tr', 'th', 'td', 'hr', 'font'],
    ALLOWED_ATTR: ['href', 'src', 'alt', 'title', 'class', 'target', 'width', 'height', 'color', 'style'],
    ALLOW_DATA_ATTR: false,
  })
}
