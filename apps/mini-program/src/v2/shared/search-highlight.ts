/**
 * 搜索命中高亮分段（方向 B · 2026-10-28）。
 *
 * <p>把一段文本按关键词切成「普通/命中」交替段，模板里 v-for 渲染：命中段加高亮色。
 * 纯函数无依赖（weapp 不支持 v-html/dangerouslySetInnerHTML，只能分段拼 <text>）。
 * 大小写不敏感；空关键词/空文本原样返回一段普通文本。
 */

export interface HighlightSegment {
  text: string
  hit: boolean
}

/** 大小写不敏感切分：text 中所有匹配 keyword 的位置标 hit=true。 */
export function highlightSegments(text: string, keyword: string): HighlightSegment[] {
  const q = keyword.trim()
  if (!q || !text) return [{ text, hit: false }]
  const lower = text.toLowerCase()
  const ql = q.toLowerCase()
  const segs: HighlightSegment[] = []
  let cursor = 0
  while (cursor <= text.length) {
    const found = lower.indexOf(ql, cursor)
    if (found === -1) {
      if (cursor < text.length) segs.push({ text: text.slice(cursor), hit: false })
      break
    }
    if (found > cursor) segs.push({ text: text.slice(cursor, found), hit: false })
    segs.push({ text: text.slice(found, found + q.length), hit: true })
    cursor = found + q.length
  }
  return segs
}
