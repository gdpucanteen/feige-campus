const DANGEROUS_TAGS = /<\/?\s*(script|iframe|object|embed|form|input|textarea|button|select|link|meta|base|svg|math|xml|xss|style|noscript|template|head)\b[^>]*>/gi
const DANGEROUS_CONTENT_TAGS = /<\s*(script|iframe|object|embed|form|svg|math|xml|xss|style|noscript|template|head)\b[^>]*>[\s\S]*?<\s*\/\s*\1\s*>/gi
// BUG-6修复: 属性名前导分隔符放宽为 [空白或/]（可选）— 覆盖"引号/斜杠后无空白"
// 的注入形态，如 <img src="x"onerror=alert(1)>、<img src="x"/onerror=alert(1)>。
// HTML5 解析器允许属性间以空白和/分隔，H5 端 rich-text(innerHTML) 会执行此类事件属性。
const EVENT_ATTRS = /(?:[\s/])*on\w+\s*=\s*(?:"[^"]*"|'[^']*'|[^\s>]+)/gi
const DANGEROUS_PROTOCOLS = /(href|src|action|xlink:href)\s*=\s*(?:"[^"]*(?:javascript|vbscript|data)\s*:[^"]*"|'[^']*(?:javascript|vbscript|data)\s*:[^']*'|[^\s"']*(?:javascript|vbscript|data)\s*:[^\s"']*)/gi
const URI_ATTRIBUTE = /(href|src|action|xlink:href|formaction|background|poster|data|cite)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))/gi
const STYLE_ATTRIBUTE = /(style)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))/gi
const DANGEROUS_STYLE = /(?:expression\s*\(|(?:javascript|vbscript|data)\s*:|behavior\s*:|@import\b|url\s*\(\s*(?:javascript|vbscript|data)\s*:)/i
const ENTITY_PATTERN = /&(?:#(\d+)|#x([\da-f]+)|([a-z]+));?/gi

function decodeEntities(value: string): string {
  return value.replace(ENTITY_PATTERN, (match, decimal, hexadecimal, named) => {
    if (decimal || hexadecimal) {
      const codePoint = decimal ? Number(decimal) : parseInt(hexadecimal, 16)
      if (!Number.isInteger(codePoint) || codePoint < 0 || codePoint > 0x10ffff) return match
      return String.fromCodePoint(codePoint)
    }
    const entities: Record<string, string> = { amp: '&', lt: '<', gt: '>', quot: '"', apos: "'" }
    return entities[String(named).toLowerCase()] || match
  })
}

function normalizeAttributeValue(value: string): string {
  return decodeEntities(value)
    // eslint-disable-next-line no-control-regex -- strip controls from untrusted attributes
    .replace(/[\u0000-\u0020]/g, '')
    .toLowerCase()
}

function sanitizeUriAttributes(html: string): string {
  return html.replace(URI_ATTRIBUTE, (full, name, doubleQuoted, singleQuoted, unquoted) => {
    const value = normalizeAttributeValue(String(doubleQuoted ?? singleQuoted ?? unquoted ?? ''))
    if (/^(?:javascript|vbscript|data):/.test(value)) {
      const quote = doubleQuoted !== undefined ? '"' : singleQuoted !== undefined ? "'" : ''
      return `${name}=${quote}#${quote}`
    }
    return full
  })
}

function sanitizeStyleAttributes(html: string): string {
  return html.replace(STYLE_ATTRIBUTE, (full, name, doubleQuoted, singleQuoted, unquoted) => {
    const value = decodeEntities(String(doubleQuoted ?? singleQuoted ?? unquoted ?? ''))
      // eslint-disable-next-line no-control-regex -- strip controls from untrusted CSS attributes
      .replace(/[\u0000-\u001f]/g, '')
      .toLowerCase()
    if (DANGEROUS_STYLE.test(value)) {
      const quote = doubleQuoted !== undefined ? '"' : singleQuoted !== undefined ? "'" : ''
      return `${name}=${quote}${quote}`
    }
    return full
  })
}

export function sanitizeHtml(html: string): string {
  if (!html) return ''
  // eslint-disable-next-line no-control-regex -- strip controls before parsing untrusted markup
  let result = html.replace(/[\x00-\x08\x0B\x0C\x0E-\x1F]/g, '')
  for (let i = 0; i < 3; i++) {
    const previous = result
    result = result
      .replace(DANGEROUS_CONTENT_TAGS, '')
      .replace(DANGEROUS_TAGS, '')
      .replace(EVENT_ATTRS, '')
      .replace(DANGEROUS_PROTOCOLS, '$1="#"')
    result = sanitizeUriAttributes(result)
    result = sanitizeStyleAttributes(result)
    if (previous === result) break
  }
  return result
}
