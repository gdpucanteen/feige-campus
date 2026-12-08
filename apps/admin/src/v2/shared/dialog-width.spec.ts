/**
 * 后台弹窗宽度三档门禁（2026-11-12）。
 *
 * 起因：70 个 `el-dialog` 的 `width` 曾散成 9 种（460/480/520/560/600/640/660/720/860px），
 * 其中 520 与 560 各有 31 / 23 个——差 40px，开着两个弹窗来回切时能感到「怎么又不一样」，
 * 且没有任何规则说明哪种场景该用哪个。
 *
 * 现在的口径（按内容形态，而不是按页面归属）：
 *  - 480px：单字段确认（改名、备注、一条理由）
 *  - 560px：标准表单（多数增删改查、详情）
 *  - 720px：宽内容（表格/多列、批量导入、会话记录、证据图）
 * 860px 是协议正文的例外（长段落，窄了要横向滚动），进 ALLOWLIST 并写明理由。
 *
 * 新弹窗宽度不在三档内即失败；改档时不用改这里，只有「真的要新开一档」才需要同时更新本用例的理由表。
 */
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { describe, expect, it } from 'vitest'

const HERE = path.dirname(fileURLToPath(import.meta.url))
const V2_ROOT = path.resolve(HERE, '..')

const TIERS = [480, 560, 720]

/** 允许自带宽度的弹窗：文件 → { width, why } */
const ALLOWLIST: Record<string, { width: number; why: string }> = {
  'views/agreements/index.vue': {
    width: 860,
    why: '协议正文编辑器：长段落 + 富文本，压到 720 会出现横向滚动条，阅读体验更差',
  },
  'views/forum/ProfileMenuDesigner.vue': {
    width: 1040,
    why: '四组入口并排编排：卡片同时放名称输入与目标页下拉，压到 720 会挤压字段并频繁换行，无法一屏比较跨组拖拽落点',
  },
  'views/nav-config/index.vue': {
    width: 880,
    why: '底栏模板库需要三列并排比较五入口预览；720px 只能容纳两列，增加运营反复滚动',
  },
}

function walkVue(dir: string, acc: string[] = []): string[] {
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name)
    if (entry.isDirectory()) walkVue(full, acc)
    else if (entry.name.endsWith('.vue')) acc.push(full)
  }
  return acc
}

interface DialogTag {
  file: string
  width: number | null
  tag: string
}

function dialogs(file: string): DialogTag[] {
  const src = fs.readFileSync(file, 'utf8')
  const rel = path.relative(V2_ROOT, file).split(path.sep).join('/')
  const re = /<el-dialog\b[^>]*>/g
  const out: DialogTag[] = []
  let match: RegExpExecArray | null
  while ((match = re.exec(src)) !== null) {
    const tag = match[0]
    const w = /width\s*=\s*"(\d+(?:\.\d+)?)px"/.exec(tag)
    out.push({ file: rel, width: w ? Number(w[1]) : null, tag: tag.replace(/\s+/g, ' ') })
  }
  return out
}

describe('后台弹窗宽度三档（480 / 560 / 720）', () => {
  const all = walkVue(V2_ROOT).flatMap(dialogs)

  it('能扫到弹窗（防扫描口径失效导致假绿）', () => {
    expect(all.length).toBeGreaterThan(50)
  })

  it('每个 el-dialog 都写了 width（不靠 50% 缺省）', () => {
    const missing = all.filter((d) => d.width === null).map((d) => `${d.file} → ${d.tag}`)
    expect(missing, `未写 width 的弹窗：\n${missing.join('\n')}`).toEqual([])
  })

  it('宽度只能是三档之一，或落在带理由的白名单', () => {
    const offenders: string[] = []
    for (const d of all) {
      if (d.width === null) continue
      if (TIERS.includes(d.width)) continue
      const allowed = ALLOWLIST[d.file]
      if (allowed && allowed.width === d.width) continue
      offenders.push(`${d.file} → ${d.width}px · ${d.tag.slice(0, 110)}`)
    }
    expect(
      offenders,
      `弹窗宽度不在三档口径内（480 单项确认 / 560 标准表单 / 720 宽内容）：\n${offenders.join('\n')}`,
    ).toEqual([])
  })

  it('退役档位（460 / 520 / 600 / 640 / 660px）不得回流', () => {
    const retired = [460, 520, 600, 640, 660]
    const offenders = all
      .filter((d) => d.width !== null && retired.includes(d.width))
      .map((d) => `${d.file} → ${d.width}px`)
    expect(offenders, `历史宽度回流：\n${offenders.join('\n')}`).toEqual([])
  })
})
