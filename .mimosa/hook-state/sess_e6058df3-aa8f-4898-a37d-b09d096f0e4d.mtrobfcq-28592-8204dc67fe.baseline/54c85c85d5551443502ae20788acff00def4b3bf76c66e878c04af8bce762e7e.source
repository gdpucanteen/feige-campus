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
 * XSS 防护: 对所有 v-html 内容进行 DOMPurify 净化
 * S6修复: 移除 style 属性白名单，防止 CSS expression / background:url(javascript:) 绕过
 */
export const sanitizeHtml = (raw: unknown): string => {
  return DOMPurify.sanitize((raw as string) || '', {
    ALLOWED_TAGS: ['p', 'br', 'b', 'i', 'strong', 'em', 'u', 's', 'a', 'img', 'ul', 'ol', 'li', 'h1', 'h2', 'h3', 'h4', 'h5', 'h6', 'blockquote', 'code', 'pre', 'span', 'div', 'table', 'thead', 'tbody', 'tr', 'th', 'td', 'hr'],
    ALLOWED_ATTR: ['href', 'src', 'alt', 'title', 'class', 'target', 'width', 'height'],
    ALLOW_DATA_ATTR: false,
  })
}
