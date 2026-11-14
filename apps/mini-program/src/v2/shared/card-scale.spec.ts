/**
 * 卡片内边距两档门禁（2026-11-12）。
 *
 * 为什么要这条：
 *  - 同一批「卡片」在 5 个页面里分别写了 20 / 24 / 26 / 28rpx 四种内边距，其中 26rpx 不在 4 的倍数上，
 *    2x 屏上是 13px，和隔壁 24rpx(12px)、28rpx(14px) 的卡并排时松紧肉眼可辨——用户说的「视觉不一样」里，
 *    这类差值最容易出现也最没道理。
 *  - 于是收敛成两档令牌（`design-tokens.scss` 的 `--feige-card-pad` / `--feige-card-pad-lg`）：
 *    列表卡 24rpx、主卡（汇总/详情头部）28rpx。26rpx 与裸 20rpx 退役。
 *
 * 这条用例把口径钉在代码上：卡片容器的 padding 只能是两个令牌之一，或落在 ALLOWLIST（每条都写了理由）。
 * 判断范围：`<style>` 段里**扁平声明**的 `.xxxcard { … }`（含 `__card` / `-card` / `--card` 结尾），
 * SCSS 嵌套里的 `&__card` 属于子元素，不算卡片容器。
 */
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { describe, expect, it } from 'vitest'

const HERE = path.dirname(fileURLToPath(import.meta.url))
const V2_ROOT = path.resolve(HERE, '..')
const TOKENS_SCSS = path.resolve(HERE, 'design-tokens.scss')

const CARD_PAD = 'var(--feige-card-pad)'
const CARD_PAD_LG = 'var(--feige-card-pad-lg)'

/**
 * 允许保留自有 padding 的卡片容器。每一条都要能解释「为什么不是两档之一」，
 * 不接受「先放进来再说」。
 */
const ALLOWLIST: Record<string, { padding: string; why: string }> = {
  'lowcode-help-faq__card': {
    padding: '20rpx 0',
    why: 'FAQ 分组只是把若干行括起来，横向不留白（行自己有 padding），套 24rpx 会与行内留白叠成双份',
  },
  'lowcode-rider-onboarding__empty-card': {
    padding: '40rpx',
    why: '空态卡只有一行提示，视觉重量靠大内边距撑起来，套 24rpx 会变成一条薄片',
  },
  'v2-detail__user-card': {
    padding: '24rpx 0',
    why: '帖子详情里的作者行是「卡内行」，横向留白由外层卡给，这里再加 24rpx 会双份',
  },
  'v2-topic-feed__card': {
    padding: '28rpx 0',
    why: '话题流的卡是通栏列表卡，左右留白由容器统一给，卡自身只管上下',
  },
  obg__card: {
    padding: '28rpx 28rpx 24rpx',
    why: '引导卡底部要留出按钮区，三边不等值是刻意的（上左右 28、下 24）',
  },
}

function styleText(source: string): string {
  const chunks: string[] = []
  const re = /<style[^>]*>([\s\S]*?)<\/style>/g
  // 刻意不写 `while ((m = re.exec(x)) !== null)`：本仓 RC-1 门禁把「条件里出现赋值」判为 P0，
  // 会把这种惯用写法当成 bug 报出来（7.补.70）。逐次取值、显式 break，语义相同且不触发误报。
  for (let match = re.exec(source); match !== null; match = re.exec(source)) {
    chunks.push(match[1] ?? '')
  }
  return chunks.join('\n')
}

function walkVue(dir: string, acc: string[] = []): string[] {
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name)
    if (entry.isDirectory()) walkVue(full, acc)
    else if (entry.name.endsWith('.vue')) acc.push(full)
  }
  return acc
}

interface CardRule {
  file: string
  selector: string
  padding: string | null
}

function cardRules(file: string): CardRule[] {
  const css = styleText(fs.readFileSync(file, 'utf8'))
  const rules: CardRule[] = []
  // 扁平规则：`.selector { ... }`，body 里不含 `{`（避免把嵌套块整段吞掉）
  const re = /\.([A-Za-z0-9_-]+)\s*\{([^{}]*)\}/g
  // 同 styleText：避开 RC-1「条件里赋值」的误报口径。
  for (let match = re.exec(css); match !== null; match = re.exec(css)) {
    const selector = match[1] ?? ''
    if (!/(?:^|[-_])card$/.test(selector)) continue
    const body = match[2] ?? ''
    const pad = /padding\s*:\s*([^;]+);/.exec(body)
    rules.push({
      file: path.relative(V2_ROOT, file).split(path.sep).join('/'),
      selector,
      padding: pad ? (pad[1] ?? '').trim() : null,
    })
  }
  return rules
}

describe('卡片内边距两档（--feige-card-pad / --feige-card-pad-lg）', () => {
  const tokens = fs.readFileSync(TOKENS_SCSS, 'utf8')

  it('令牌存在且是 4 的倍数（26rpx 这类奇数值不得回流）', () => {
    const base = /--feige-card-pad\s*:\s*(\d+)rpx\s*;/.exec(tokens)
    const large = /--feige-card-pad-lg\s*:\s*(\d+)rpx\s*;/.exec(tokens)
    expect(base, '--feige-card-pad 未定义').not.toBeNull()
    expect(large, '--feige-card-pad-lg 未定义').not.toBeNull()
    expect(Number(base![1]) % 4).toBe(0)
    expect(Number(large![1]) % 4).toBe(0)
    expect(Number(base![1])).toBeLessThan(Number(large![1]))
  })

  it('所有卡片容器的 padding 只用两档令牌，或落在带理由的白名单里', () => {
    const offenders: string[] = []
    for (const file of walkVue(V2_ROOT)) {
      for (const rule of cardRules(file)) {
        if (!rule.padding) continue // 没写 padding = 不参与
        if (rule.padding === CARD_PAD || rule.padding === CARD_PAD_LG) continue
        const allowed = ALLOWLIST[rule.selector]
        if (allowed && allowed.padding === rule.padding) continue
        offenders.push(`${rule.file} → .${rule.selector} padding: ${rule.padding}`)
      }
    }
    expect(
      offenders,
      `卡片内边距不在两档口径内（要么换 var(--feige-card-pad[-lg])，要么进 ALLOWLIST 并写理由）：\n${offenders.join('\n')}`,
    ).toEqual([])
  })

  it('26rpx / 裸 20rpx 不得再作为卡片内边距出现', () => {
    const offenders: string[] = []
    for (const file of walkVue(V2_ROOT)) {
      for (const rule of cardRules(file)) {
        if (!rule.padding) continue
        if (/\b26rpx\b/.test(rule.padding)) offenders.push(`${rule.file} → .${rule.selector} 用了 26rpx`)
        if (/^20rpx$/.test(rule.padding)) offenders.push(`${rule.file} → .${rule.selector} 用了裸 20rpx`)
      }
    }
    expect(offenders, `历史奇数值回流：\n${offenders.join('\n')}`).toEqual([])
  })
})
