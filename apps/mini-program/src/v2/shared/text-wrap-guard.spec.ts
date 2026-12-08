/**
 * 多行截断（-webkit-line-clamp）必须允许长词折行 —— 2026-11-20 H5 实测缺陷的回归门禁。
 *
 * 为什么要有这条：
 *   `display:-webkit-box + -webkit-line-clamp + overflow:hidden` 只是"截断"，不负责"折行"。
 *   正文里一旦出现长 URL、长 token、长英文串（用户真的会贴链接、贴邀请码、贴一串 base64），
 *   没有 word-break 时那一行宽度会撑到上千 px，被 overflow:hidden **硬切**在容器右边缘，
 *   而且**不出省略号**——看起来就是"文字被裁掉半截"，不是设计上的折叠。
 *   实测证据（H5 真实渲染，390 视口）：feed 卡片正文 clientWidth 298、scrollWidth 1861，
 *   长 URL 直接切断在卡片边缘；补 `word-break: break-word` 后 scrollWidth 回到 298、正常落到第 4 行并出"…"。
 *
 * 判断范围：`.vue` / `.scss` 里扁平的样式规则。单行截断（clamp: 1 + text-overflow: ellipsis）不在此列——
 *   单行由 ellipsis 兜底，不会出现"无省略号硬切"。
 */
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { describe, expect, it } from 'vitest'

const HERE = path.dirname(fileURLToPath(import.meta.url))
const V2_ROOT = path.resolve(HERE, '..')

/**
 * 允许"本块不写 word-break"的例外：只覆盖行数、且父块已声明的修饰类。
 * key = 相对 src/v2 的路径 + 源码原样选择器。
 */
const CLAMP_ALLOWLIST: Record<string, string> = {
  'pages/shared/FeigePostCard.vue → &--clamp-2':
    '只是覆盖行数的修饰类，父块 &__body 已声明 word-break: break-word，样式继承生效',
  'pages/shared/FeigePostCard.vue → &--clamp-3':
    '只是覆盖行数的修饰类，父块 &__body 已声明 word-break: break-word，样式继承生效',
  'pages/shared/FeigePostCard.vue → &--clamp-4':
    '只是覆盖行数的修饰类，父块 &__body 已声明 word-break: break-word，样式继承生效',
}

interface Rule {
  file: string
  sel: string
  body: string
}

function walk(dir: string, acc: string[] = []): string[] {
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name)
    if (entry.isDirectory()) walk(full, acc)
    else if (entry.name.endsWith('.vue') || entry.name.endsWith('.scss')) acc.push(full)
  }
  return acc
}

function flatRules(file: string): Rule[] {
  const css = fs.readFileSync(file, 'utf8').replace(/\/\*[\s\S]*?\*\//g, '')
  const rel = path.relative(V2_ROOT, file).split(path.sep).join('/')
  const out: Rule[] = []
  const re = /^([^;{}]+)\{([^{}]*)\}/gm
  for (let m = re.exec(css); m !== null; m = re.exec(css)) {
    out.push({ file: rel, sel: (m[1] ?? '').trim().replace(/\s+/g, ' '), body: m[2] ?? '' })
  }
  return out
}

describe('多行截断必须允许长词折行', () => {
  const rules = walk(V2_ROOT).flatMap(flatRules)

  it('clamp >= 2 的规则必须声明 word-break / overflow-wrap', () => {
    const offenders: string[] = []
    for (const r of rules) {
      if (!/-webkit-line-clamp:\s*(\d+)/.test(r.body)) continue
      const clamp = Number(/-webkit-line-clamp:\s*(\d+)/.exec(r.body)?.[1] ?? '1')
      if (clamp < 2) continue
      if (/word-break|overflow-wrap/.test(r.body)) continue
      const key = `${r.file} → ${r.sel}`
      if (CLAMP_ALLOWLIST[key]) continue
      offenders.push(key)
    }
    expect(
      offenders,
      `长 URL / 长 token 会被 overflow:hidden 硬切且不出省略号，补 word-break: break-word：\n${offenders.join('\n')}`,
    ).toEqual([])
  })

  /**
   * 服务端可控的长 token 落点必须自己折行 —— 与 clamp 无关的那一半（2026-11-20 H5 实测 2.31）。
   *
   * 为什么要有这条：`word-break: normal` 的标题遇到 URL / 长 handle / 长英文串时**不会折行**，
   * 而在 flex 行里它会把整行撑宽。通知中心的标题来自服务端（契约上限 120 字，内容可能是
   * "https://…?token=…" 或一长串无空格 handle），实测 390 视口下标题行 scrollWidth 1035、
   * 卡片 clientWidth 346 —— 文字整段溢出卡片右缘。补 `word-break: break-word` + `overflow-wrap: anywhere`
   * 后宽度回落到容器宽度。
   *
   * 判断范围：这些元素既没有 clamp 也没有 ellipsis 兜底，只能靠折行。
   */
  const LONG_TOKEN_WRAP_SURFACES: Array<{ file: string; sel: string; why: string }> = [
    {
      file: 'pages/shared/NotificationsPanel.vue',
      sel: '&__title',
      why: '通知标题（服务端 120 字上限，可含长 URL / 长 handle）',
    },
  ]

  it('服务端可控长 token 的标题必须自己折行（无 clamp 时不能靠 overflow 兜底）', () => {
    const offenders: string[] = []
    for (const surface of LONG_TOKEN_WRAP_SURFACES) {
      const hit = rules.find((r) => r.file === surface.file && r.sel === surface.sel)
      if (!hit) {
        offenders.push(`${surface.file} → ${surface.sel}：规则不存在（${surface.why}）`)
        continue
      }
      if (!/word-break|overflow-wrap/.test(hit.body)) offenders.push(`${surface.file} → ${surface.sel}（${surface.why}）`)
    }
    expect(
      offenders,
      `长 URL / 长 token 会把整行撑出卡片，补 word-break: break-word：\n${offenders.join('\n')}`,
    ).toEqual([])
  })

  it('例外清单自带理由（避免白名单变成垃圾桶）', () => {
    for (const why of Object.values(CLAMP_ALLOWLIST)) expect(why.length).toBeGreaterThan(10)
  })

  /**
   * 用户可写的多段正文必须 white-space: pre-wrap。
   *
   * 为什么要有这条：`<text>` 默认 `white-space: normal`，正文里的 `\n` 会被**折叠成空格**——
   * 用户空行分段写的公告/长贴，在详情页被压成一整块（2026-11-20 H5 实测：331 字 / 7 个换行的正文
   * 渲染高度只有一段）。二手订单的 `&__desc-text` 早就写了 pre-wrap，说明这是既定口径，
   * 只是帖子正文/评论/回复漏了。这里按"正文落点"逐个锁住，新增落点时必须显式登记。
   */
  const PRE_WRAP_SURFACES: Array<{ file: string; sel: string; why: string }> = [
    { file: 'pages/content-detail/index.vue', sel: '.v2-detail__body', why: '帖子正文（多段纯文本）' },
    { file: 'pages/content-detail/index.vue', sel: '.v2-detail__comment-body', why: '评论正文' },
    { file: 'pages/content-detail/index.vue', sel: '.v2-detail__reply-body', why: '楼中楼回复正文' },
    { file: 'pages/feed/index.vue', sel: '.v2-feed__post-body', why: '信息流卡片正文（4 行截断预览）' },
    { file: 'pages-trade/secondhand-order/index.vue', sel: '&__desc-text', why: '二手商品描述' },
  ]

  it('用户可写的多段正文容器必须 white-space: pre-wrap', () => {
    const offenders: string[] = []
    for (const surface of PRE_WRAP_SURFACES) {
      const hit = rules.find((r) => r.file === surface.file && r.sel === surface.sel)
      if (!hit) {
        offenders.push(`${surface.file} → ${surface.sel}：规则不存在（${surface.why}）`)
        continue
      }
      if (!/white-space:\s*pre-wrap/.test(hit.body)) offenders.push(`${surface.file} → ${surface.sel}（${surface.why}）`)
    }
    expect(
      offenders,
      `缺 white-space: pre-wrap 时正文里的换行会被折叠成空格，多段长文压成一整块：\n${offenders.join('\n')}`,
    ).toEqual([])
  })
})
