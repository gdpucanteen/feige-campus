/**
 * 禁用态按钮必须仍可读 —— 2026-11-20 H5 实测缺陷的回归门禁。
 *
 * 为什么要有这条：
 *   Taro 内置样式表里有一条 `taro-button-core[disabled] { color: rgba(255,255,255,.6) }`，
 *   选择器权重 (0,1,1) 高于页面业务类 `.v2-x__ghost` (0,1,0)。于是凡是没有自己写
 *   `[disabled]` 颜色的次要按钮，一旦禁用，文字就被这条内置规则染成 60% 白：
 *   - 浅色主题下 `__ghost` 一类是"浅粉底 + 危险色字"，白字落在 #fef2f2 上实测对比度 1.05:1；
 *   - 眼睛看到的就是一颗**没有文字的浅粉色胶囊**，配合"点了没反应"的观感，
 *     用户会直接判定按钮坏了（跑腿页"异议处理中"实测复现）。
 *   修法不是在每个页面补一遍 `&[disabled]`（全仓约 90 个可禁用按钮类），而是在
 *   design-tokens.scss 里用 (0,2,1) 权重统一把禁用态收成"中性底 + 三级灰字"，
 *   深浅两套主题都可读。这条 gate 守住那两句规则本身，避免被重构顺手删掉。
 */
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { describe, expect, it } from 'vitest'

const HERE = path.dirname(fileURLToPath(import.meta.url))
const TOKENS = path.resolve(HERE, 'design-tokens.scss')

const css = fs.readFileSync(TOKENS, 'utf8').replace(/\/\*[\s\S]*?\*\//g, '')

/** 取出所有包含 `[disabled]` 的扁平规则（选择器 + 声明体）。 */
function disabledRules(source: string): { sel: string; body: string }[] {
  const out: { sel: string; body: string }[] = []
  const re = /^([^;{}]+)\{([^{}]*)\}/gm
  for (let m = re.exec(source); m !== null; m = re.exec(source)) {
    const sel = (m[1] ?? '').trim().replace(/\s+/g, ' ')
    if (!sel.includes('[disabled]')) continue
    out.push({ sel, body: m[2] ?? '' })
  }
  return out
}

describe('禁用态按钮文字必须可读（不被 Taro 内置白字覆盖）', () => {
  const rules = disabledRules(css)

  it('存在一条同时压过 H5 (taro-button-core) 与 weapp (button) 的全局禁用态规则', () => {
    const global = rules.filter(
      (r) =>
        r.sel.includes('taro-button-core[disabled]') &&
        r.sel.includes('button[disabled]') &&
        r.sel.includes('[class]'),
    )
    expect(
      global.length,
      `design-tokens.scss 缺少禁用态兜底规则；Taro 内置 taro-button-core[disabled] 的 60% 白字会\n` +
        `把浅底次要按钮（__ghost 等）的文字吃掉。现有 [disabled] 规则：\n${rules.map((r) => r.sel).join('\n')}`,
    ).toBeGreaterThan(0)

    for (const r of global) {
      expect(r.body, `「${r.sel}」必须把禁用态底色收成中性面`).toMatch(/--feige-surface-muted/)
      expect(r.body, `「${r.sel}」必须把禁用态文字改成三级灰（深色 4.9:1 / 浅色 4.3:1）`).toMatch(
        /--feige-text-tertiary/,
      )
      // 不透明度必须是 1：靠颜色表达禁用，而不是靠整体半透明（半透明会让底色透上来再次降对比）
      expect(r.body, `「${r.sel}」应显式 opacity: 1`).toMatch(/opacity:\s*1/)
    }
  })

  it('不覆盖 .feige-button 自己的禁用口径（它有本色 + 0.35 透明度的既定设计）', () => {
    const global = rules.filter((r) => r.sel.includes('[class]') && r.sel.includes('taro-button-core'))
    for (const r of global) {
      expect(r.sel, `「${r.sel}」必须 :not([class*='feige-button'])，否则会盖掉设计系统自己的禁用样式`).toMatch(
        /feige-button/,
      )
    }
  })
})
