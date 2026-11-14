/**
 * 信息流性能护栏（P2-1 反向守卫）：把这几轮定下的性能不变量钉成用例，防止后来"顺手"改回去。
 *
 * 这些断言读的是页面源码文本，不是运行时行为——因为它们守的正是**写法本身**：
 * - `mode="widthFix"` 会被改回来（它"看起来更自然"，但每张图落地重排一次）；
 * - `v-for` 会被人从 `renderedItems` 改回 `items`（功能完全一样，只是首帧挂几百张卡）；
 * - 模板会被人从 `cardOf(item)` 改回 `coverUrlsOf(item)`（同样是取同一个值，只是每渲染重算）。
 *
 * 行为用例（`index.spec.ts` 79 条）保证功能对；本文件保证**性能写法**不被回退。
 */
import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { describe, expect, it } from 'vitest'

// jsdom 环境下 import.meta.url 不是 file 协议，取仓库内路径走 cwd（vitest 根即 apps/mini-program）
const source = readFileSync(resolve(process.cwd(), 'src/v2/pages/feed/index.vue'), 'utf8')

describe('信息流性能护栏', () => {
  it('单图封面：aspectFill + 固定比例框，不得回退到 widthFix', () => {
    // 单图封面那一行：mode 必须是 aspectFill（widthFix 要等解码才知道高度，每图落地重排一次）
    const coverLine = source.split('\n').find((line) => line.includes('<image class="v2-feed__post-cover"'))
    expect(coverLine).toBeTruthy()
    expect(coverLine).toContain('mode="aspectFill"')
    expect(coverLine).not.toContain('widthFix')
    // 定高框：4:3（padding-bottom 75%）+ 子元素绝对定位，否则 aspectFill 没有参考框会塌
    expect(source).toContain('padding-bottom: 75%')
    expect(source).toMatch(/\.v2-feed__post-cover\s*\{[^}]*position: absolute/)
  })

  it('模板取值走视图模型：cardOf(item)，不得逐个调 coverUrlsOf/displayOf', () => {
    expect(source).toContain('function cardOf(')
    expect(source).toContain('const cardViews = computed(')
    // 模板区（首个 <template> 到 <script> 之前）：这里才是要守的渲染面
    const templateSection = source.slice(0, source.indexOf('<script'))
    expect(templateSection).toContain('cardOf(item).display')
    expect(templateSection).toContain('cardOf(item).covers')
    expect(templateSection).not.toMatch(/displayOf\(item\)/)
    expect(templateSection).not.toMatch(/coverUrlsOf\(item\)/)
    // 正文/徽章/组局时间/转发出处/点赞转发态与计数也走同一份视图模型（每卡只算一次）
    expect(templateSection).not.toMatch(/bodyOf\(item\)/)
    expect(templateSection).not.toMatch(/pinnedBadgeOf\(item\)/)
    expect(templateSection).not.toMatch(/partyWhenOf\(item\)/)
    expect(templateSection).not.toMatch(/repostQuoteAuthorLabel\(item\)/)
    expect(templateSection).not.toMatch(/likedOf\(item\)|repostedOf\(item\)|repostCountOf\(item\)/)
  })

  it('分批渲染：v-for 走 renderedItems 且与 RENDER_CHUNK 同源', () => {
    expect(source).toContain('const RENDER_CHUNK = 60')
    expect(source).toContain('const renderedItems = computed(')
    const listLine = source.split('\n').find((line) => line.includes('v-for="(item, index) in'))
    expect(listLine).toContain('renderedItems')
    // 放行必须接在滚动回调上，否则用户滚到渲染区尾部就看不到内容
    expect(source).toMatch(/usePageScroll[\s\S]{0,400}maybeInflate\(event\.scrollTop\)/)
  })

  it('滚动回调只有一份：分批放行与预取水位共用同一次测量', () => {
    // 两个 usePageScroll 各自量一次高会互相覆盖测量结果，且触发双份回调
    const pageScrollCount = (source.match(/usePageScroll\(/g) ?? []).length
    expect(pageScrollCount).toBe(1)
    expect(source).toContain('function schedulePrefetch(')
    expect(source).toContain('let prefetchAt = 0')
    // 首屏落定与翻页成功都要重新量，否则水位停留在旧页高上
    expect(source).toMatch(/settleScrollRestore\(\)[\s\S]{0,220}schedulePrefetch\(\)/)
    expect(source).toMatch(/exhausted\.value = !page\.hasMore[\s\S]{0,220}schedulePrefetch\(\)/)
  })

  it('每页 20 条：请求条数与渲染上限是两个独立旋钮，不许回退到 10', () => {
    expect(source).toContain('const FEED_PAGE_SIZE = 20')
    expect(source).not.toMatch(/limit: 10[,\s}]/)
    // 两个旋钮必须都走常量：写死 10/60 会在下一次调参时漏改一处
    expect(source).toMatch(/limit: FEED_PAGE_SIZE/)
    expect(source).toMatch(/const renderLimit = ref\(RENDER_CHUNK\)/)
  })

  it('顶部回收用等高占位，绝不靠滚动补偿（补偿会跳，跳一下就可能长按错行）', () => {
    // 渲染窗口带起点
    expect(source).toMatch(/const renderStart = ref\(0\)/)
    expect(source).toMatch(/const renderedItems = computed\(\(\) => items\.value\.slice\(renderStart\.value/)
    // 占位盒在列表最前面、按实测高度撑住
    const tpl = source.slice(0, source.indexOf('<script'))
    expect(tpl).toContain('v-if="spacerTop > 0"')
    expect(tpl).toContain(':style="{ height: `${spacerTop}px` }"')
    // 容器是 flex 列，占位盒必须 flex:none，否则高度被压掉＝页面变短＝下方卡片整体上移
    expect(source).toMatch(/\.v2-feed__recycled \{ flex: none; width: 100%; \}/)
    // 回收判定必须走共享内核（页面里不许再自己算门槛：累计占位这段最容易算错）
    expect(source).toContain("import { decideRecycle, RECYCLE_WINDOW_CHUNKS } from '../shared/list-window'")
    expect(source).toMatch(/if \(renderedItems\.value\.length < RENDER_CHUNK \* RECYCLE_WINDOW_CHUNKS\) return/)
    expect(source).toMatch(/const decision = decideRecycle\(\{/)
    expect(source).toMatch(/if \(!decision\.drop\) return/)
    // 门槛算法本身在 pages/shared/list-window.spec.ts 里覆盖（含"连续回收必须累计占位"）
    // 回收后不得出现 pageScrollTo 补偿
    const recycleAt = source.indexOf('async function maybeRecycleTop')
    const recycleBody = source.slice(recycleAt, recycleAt + 900)
    expect(recycleBody).not.toMatch(/pageScrollTo/)
    // "首帖"判定必须用全局下标：窗口起点 >0 时只判 index===0 会让中间那张卡误丢分隔线
    expect(tpl).toContain("'v2-feed__post--first': renderStart + index === 0")
    expect(tpl).not.toContain("'v2-feed__post--first': index === 0")
  })

  it('还位置前必须清掉回收占位，否则目标位置整体下移一段', () => {
    // 函数上方注释里也提到 pageScrollTo，所以不能按"切片后找下标"判断顺序；
    // 直接钉住相邻写法：占位清零紧跟着就是 pageScrollTo
    expect(source).toMatch(/spacerTop\.value = 0\r?\n\s*void Promise\.resolve\(Taro\.pageScrollTo/)
    const restoreAt = source.indexOf('function applyRememberedScroll')
    const restoreBody = source.slice(restoreAt, restoreAt + 900)
    expect(restoreBody).toMatch(/renderStart\.value = 0/)
    expect(restoreBody).toMatch(/spacerTop\.value = 0/)
  })

  it('还原滚动位置时先放行全量：否则 pageScrollTo 会被夹到渲染区底部（还错位置）', () => {
    expect(source).toMatch(/recallFeedScroll[\s\S]{0,400}renderLimit\.value = items\.value\.length/)
  })
})
