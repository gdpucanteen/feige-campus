/**
 * 轻量 Markdown → 结构化节点解析（P1-3: AI 回复 Markdown 渲染）
 *
 * 安全模型: 按"行"解析为结构化节点数组，模板中全部经 Vue 插值渲染（自动转义），
 * 全程不产生 HTML 字符串、不使用 rich-text/v-html —— 注入面为零，优于"消毒后拼 HTML"。
 * 支持子集: 围栏代码块``` / 标题#~### / 无序·有序列表 / 引用> / 行内 **加粗** 与 `代码`；
 * 其余标记（*斜体*、~~删除线~~、[链接]() 等）按字面文本展示，不解析不丢字。
 */

/** 行内片段: text 普通文本 / bold 加粗 / code 行内代码 */
export type MdInline =
  | { type: 'text'; text: string }
  | { type: 'bold'; text: string }
  | { type: 'code'; text: string }

/** 块级节点 */
export type MdBlock =
  | { type: 'code'; lang: string; code: string }
  | { type: 'heading'; level: number; spans: MdInline[] }
  | { type: 'list'; ordered: boolean; items: MdInline[][] }
  | { type: 'quote'; spans: MdInline[] }
  | { type: 'paragraph'; spans: MdInline[] }

/** 行内解析: `code` 优先于 **bold**（代码内容不再二次解析）；未闭合标记保持字面 */
export function parseInline(raw: string): MdInline[] {
  const spans: MdInline[] = []
  const re = /`([^`\n]+)`|\*\*([^*\n]+)\*\*/g
  let last = 0
  let m: RegExpExecArray | null
  while ((m = re.exec(raw)) !== null) {
    if (m.index > last) spans.push({ type: 'text', text: raw.slice(last, m.index) })
    if (m[1] !== undefined) spans.push({ type: 'code', text: m[1] })
    else spans.push({ type: 'bold', text: m[2] })
    last = m.index + m[0].length
  }
  if (last < raw.length) spans.push({ type: 'text', text: raw.slice(last) })
  return spans
}

const HEADING_RE = /^(#{1,6})\s+(.*)$/
const UL_RE = /^\s*[-*+]\s+(.*)$/
const OL_RE = /^\s*\d{1,3}[.、)]\s*(.*)$/
const QUOTE_RE = /^\s*>\s?(.*)$/
const FENCE_RE = /^\s*```\s*(\S*)\s*$/

/** 主解析: 逐行状态机，输出块级节点数组；输入为空/空白时返回空数组 */
export function parseMarkdown(src: string): MdBlock[] {
  const blocks: MdBlock[] = []
  if (!src) return blocks
  const lines = src.split('\n')

  let i = 0
  while (i < lines.length) {
    const line = lines[i]

    // 围栏代码块（未闭合时吃到结尾）
    const fence = FENCE_RE.exec(line)
    if (fence) {
      const lang = fence[1] || ''
      const codeLines: string[] = []
      i += 1
      while (i < lines.length && !FENCE_RE.test(lines[i])) {
        codeLines.push(lines[i])
        i += 1
      }
      i += 1 // 跳过闭合围栏（或越界结束）
      blocks.push({ type: 'code', lang, code: codeLines.join('\n') })
      continue
    }

    // 空行: 段落/列表边界
    if (!line.trim()) {
      i += 1
      continue
    }

    // 标题（渲染最多 3 级，更深按 3 级）
    const heading = HEADING_RE.exec(line)
    if (heading) {
      blocks.push({
        type: 'heading',
        level: Math.min(heading[1].length, 3),
        spans: parseInline(heading[2].replace(/\s+#+\s*$/, '')),
      })
      i += 1
      continue
    }

    // 列表: 连续项合并为一个列表块（同 block 内不允许无序/有序混排，遇到异类即断开）
    const ul = UL_RE.exec(line)
    const ol = OL_RE.exec(line)
    if (ul || ol) {
      const ordered = !ul
      const items: MdInline[][] = []
      while (i < lines.length) {
        const u = UL_RE.exec(lines[i])
        const o = OL_RE.exec(lines[i])
        const hit = ordered ? o : u
        if (!hit) break
        items.push(parseInline(hit[1]))
        i += 1
      }
      blocks.push({ type: 'list', ordered, items })
      continue
    }

    // 引用: 连续 > 行合并为单个引用块
    const quote = QUOTE_RE.exec(line)
    if (quote) {
      const quoteLines: string[] = []
      while (i < lines.length) {
        const q = QUOTE_RE.exec(lines[i])
        if (!q) break
        quoteLines.push(q[1])
        i += 1
      }
      blocks.push({ type: 'quote', spans: parseInline(quoteLines.join('\n')) })
      continue
    }

    // 段落: 连续普通文本行合并（\n 保留，交由 <text> 原样换行）
    const paraLines: string[] = [line]
    i += 1
    while (i < lines.length) {
      const next = lines[i]
      if (!next.trim() || FENCE_RE.test(next) || HEADING_RE.test(next) || UL_RE.test(next) || OL_RE.test(next) || QUOTE_RE.test(next)) break
      paraLines.push(next)
      i += 1
    }
    blocks.push({ type: 'paragraph', spans: parseInline(paraLines.join('\n')) })
  }
  return blocks
}

/** 取块内全部纯文本（复制/预览用） */
export function mdPlainText(src: string): string {
  return parseMarkdown(src)
    .map((b) => {
      if (b.type === 'code') return b.code
      if (b.type === 'list') return b.items.map((it) => it.map((s) => s.text).join('')).join('\n')
      return b.spans.map((s) => s.text).join('')
    })
    .join('\n\n')
}
