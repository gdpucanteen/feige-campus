/**
 * 页标题字号：只允许一种，例外必须登记。
 *
 * <p>后台的页标题（`xx__title`）默认**继承** `.el-card__header` 的 `14.5px / 600`
 * （`styles/index.css` L660–667）。但 11 个页面在自己的 `<style>` 里又声明了 font-size，
 * 于是同一层级的标题出现了 5 种取值。
 *
 * <p>真机实测（1280×960，`/v2/<route>`，读第一层 `__title` 的 computed）：
 *
 * | 页面 | 字号 / 字重 |
 * | --- | --- |
 * | users / roles / courses / rewards / audit-logs | **14.5px / 600**（继承） |
 * | nav-config / contact-config / page-skin | 15px / 600 |
 * | agreements / push / notification-channels | 16px / 600 |
 * | cross-tenant | 20px / 600 |
 * | overview / operational-reports | **22px / 700** |
 *
 * <p>为什么先「冻结」而不是直接统一：三种取值里 `15px` 与 `14.5px` 肉眼无差，
 * 真正可见的是 `16px`（4 页）与 `22px`（2 页看板）。这些文件当前多半在他人工作树里
 * 被同时改动（`MM`），改一行字号会把两个人的改动缠在一起。所以先把现状钉住、禁止新增，
 * 待归属明确后一次性收敛到「继承」。
 *
 * <p>允许的例外，连同理由：
 * - `overview` / `operational-reports`：看板大标题（22px/700），层级语义与内页标题不同；
 * - `login`：登录页品牌标题（16px）；
 * - `cross-tenant`：独立安全页（20px）。
 * 其余 7 处属欠账，登记在 {@link KNOWN_DIVERGENT}。
 *
 * <p>管不到什么：
 * - 只认 `xx__title { … }` 这种**自己写样式块**的字号声明；用 `:style` 内联或组件属性
 *   设置的字号扫不到（当前仓库内没有这种写法）。
 * - 只判「有没有另一套字号」，不判这个字号好不好看。
 */
import { describe, expect, it } from 'vitest'
import fs from 'node:fs'
import path from 'node:path'

const repoRoot = path.resolve(__dirname, '../../../../../')
const viewsRoot = path.join(repoRoot, 'apps/admin/src/v2/views')

/** 有意留着的例外（看板大标题 / 登录页品牌标题 / 独立安全页）。 */
const INTENTIONAL: readonly { file: string; selector: string; value: string }[] = [
  { file: 'operational-reports/index.vue', selector: '.v2-reports__title', value: '22px' },
  { file: 'login/index.vue', selector: '.v2-login-page__title', value: '16px' },
  { file: 'cross-tenant/index.vue', selector: '.v2-cross-tenant__title', value: '20px' },
  // 运营驾驶舱：Hero 大标题与区块/卡片标题是**阅读层级刻度**（Hero 30/24、区块 17、
  // 卡片 13~15.5），不是「页标题另一套字号」。运营概况与评论治理两页同属看板类版式。
  { file: 'overview/index.vue', selector: '.cockpit-hero__title', value: '30px' },
  { file: 'overview/index.vue', selector: '.cockpit-hero__title', value: '24px' },
  { file: 'overview/index.vue', selector: '.cockpit-section__title', value: '17px' },
  { file: 'overview/index.vue', selector: '.biz-card__title', value: '15.5px' },
  { file: 'overview/index.vue', selector: '.health-card__title', value: '13px' },
  { file: 'overview/index.vue', selector: '.chart-card__title', value: '13px' },
  { file: 'overview/index.vue', selector: '.funnel-card__title', value: '14px' },
  { file: 'comments/index.vue', selector: '.comments-hero__title', value: '22px' },
]

/**
 * 欠账基线：同一层级的内页标题，本该继承 14.5px，却各自声明了别的字号。
 * 归属明确后应逐条删掉「font-size」这一行，而不是把这里的数字改小。
 */
const KNOWN_DIVERGENT: readonly { file: string; selector: string; value: string }[] = [
  { file: 'agreements/index.vue', selector: '&__title', value: '16px' },
  { file: 'contact-config/index.vue', selector: '.v2-contact-config__title', value: '15px' },
  { file: 'nav-config/index.vue', selector: '.v2-nav-config__title', value: '15px' },
  { file: 'notification-channels/index.vue', selector: '&__title', value: '16px' },
  { file: 'page-skin/index.vue', selector: '.v2-page-skin__title', value: '15px' },
  { file: 'push/index.vue', selector: '&__title', value: '16px' },
  { file: 'rewards/index.vue', selector: '.v2-rewards__title', value: 'calc(16px * var(--feige-font-scale))' },
]

interface Declared {
  file: string
  selector: string
  value: string
}

function walkVue(dir: string): string[] {
  const out: string[] = []
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name)
    if (entry.isDirectory()) out.push(...walkVue(full))
    else if (entry.name.endsWith('.vue')) out.push(full)
  }
  return out
}

function collect(): Declared[] {
  const found: Declared[] = []
  for (const file of walkVue(viewsRoot)) {
    const rel = path.relative(viewsRoot, file).replace(/\\/g, '/')
    const source = fs.readFileSync(file, 'utf8')
    for (const match of source.matchAll(/(?:\.|&)[a-zA-Z0-9_-]*__title\s*\{/g)) {
      const after = source.slice(match.index ?? 0, (match.index ?? 0) + 400)
      const close = after.indexOf('}')
      const body = after.slice(0, close > 0 ? close : 200)
      const size = /font-size\s*:\s*([^;]+);/.exec(body)
      if (!size) continue
      found.push({
        file: rel,
        selector: match[0].replace(/\s*\{/, '').trim(),
        value: size[1].trim(),
      })
    }
  }
  return found
}

const declared = collect()
const keyOf = (d: { file: string; selector: string; value: string }) => `${d.file}::${d.selector}::${d.value}`

describe('页标题字号（继承 14.5px 为标准，例外须登记）', () => {
  it('扫到的声明数足够，避免正则失效导致哑绿', () => {
    expect(declared.length).toBeGreaterThanOrEqual(10)
  })

  it('不允许新出现一套页标题字号', () => {
    const known = new Set([...INTENTIONAL, ...KNOWN_DIVERGENT].map(keyOf))
    const offenders = declared.filter((d) => !known.has(keyOf(d))).map(keyOf)
    expect(offenders).toEqual([])
  })

  it('已登记的例外/欠账仍然存在，避免豁免悬空', () => {
    const actual = new Set(declared.map(keyOf))
    const stale = [...INTENTIONAL, ...KNOWN_DIVERGENT].filter((d) => !actual.has(keyOf(d))).map(keyOf)
    expect(stale).toEqual([])
  })

  it('界面上的实测口径与本表一致（14.5px 是继承来的，不是写死的）', () => {
    const cardHeader = fs.readFileSync(path.join(repoRoot, 'apps/admin/src/styles/index.css'), 'utf8')
    const block = cardHeader.slice(cardHeader.indexOf('.el-card__header {'))
    const close = block.indexOf('}')
    const body = block.slice(0, close > 0 ? close : 400)
    expect(body).toContain('font-size: 14.5px')
    expect(body).toContain('font-weight: 600')
  })
})
