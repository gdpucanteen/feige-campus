import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { describe, expect, it } from 'vitest'

/**
 * 管理订单页的性能护栏（行为用例抓不住这类回退：把 v-for 改回 items，13 条用例照样全绿）。
 * 读源码断言写法，和信息流 index-perf.spec.ts 同一思路。
 */
const source = readFileSync(resolve(process.cwd(), 'src/v2/pages-trade/admin-orders/index.vue'), 'utf8')
const tpl = source.slice(0, source.indexOf('<script'))

describe('管理订单页 · 分批渲染护栏', () => {
  it('列表走渲染窗口，不是全量 v-for', () => {
    expect(tpl).toContain('v-for="item in renderedOrders"')
    expect(tpl).not.toMatch(/v-for="item in items"/)
    expect(source).toContain('const ORDER_CHUNK = 30')
    expect(source).toMatch(/const renderedOrders = computed\(\(\) => items\.value\.slice\(orderStart\.value, orderStart\.value \+ orderRenderLimit\.value\)\)/)
  })

  it('首屏重置窗口、翻页后整页放行（否则"加载更多"点了看不见）', () => {
    expect(source).toMatch(/items\.value = page\?\.items \?\? \[\]\r?\n\s*orderRenderLimit\.value = ORDER_CHUNK/)
    expect(source).toMatch(/orderRenderLimit\.value = Math\.max\(orderRenderLimit\.value, items\.value\.length\)/)
  })

  it('触底两段式：先放完渲染窗口，再去请求下一页', () => {
    expect(source).toMatch(/useReachBottom\(\(\) => \{\r?\n\s*if \(orderRenderLimit\.value < items\.value\.length\)/)
  })
})

describe('管理订单页 · 顶部回收护栏', () => {
  it('占位盒在列表最前面、按实测高度撑住，且不可被压缩', () => {
    expect(tpl).toContain('id="order-list"')
    expect(tpl).toContain('v-if="orderSpacerTop > 0"')
    expect(tpl).toContain(':style="{ height: `${orderSpacerTop}px` }"')
    expect(source).toMatch(/\.v2-ado__recycled \{ flex: none; width: 100%; \}/)
  })

  it('回收判定走共享内核，页面里不许自己算门槛（含累计占位）', () => {
    expect(source).toContain("import { decideRecycle, RECYCLE_WINDOW_CHUNKS } from '../../pages/shared/list-window'")
    expect(source).toMatch(/if \(renderedOrders\.value\.length < ORDER_CHUNK \* RECYCLE_WINDOW_CHUNKS\) return/)
    expect(source).toMatch(/const decision = decideRecycle\(\{/)
    expect(source).toMatch(/if \(!decision\.drop\) return/)
    expect(source).toMatch(/orderSpacerTop\.value \+= decision\.droppedHeight/)
  })

  it('回收不做滚动补偿（位置守恒靠等高占位，补偿反而会跳）', () => {
    const recycleAt = source.indexOf('async function maybeRecycleOrders')
    const recycleBody = source.slice(recycleAt, recycleAt + 800)
    expect(recycleBody).not.toMatch(/pageScrollTo/)
  })

  it('量不到高度就放弃回收（返回空数组，不拿估算值撑占位）', () => {
    const measureAt = source.indexOf('function measureOrderHeights')
    const measureBody = source.slice(measureAt, measureAt + 1400)
    expect(measureBody).toMatch(/typeof createQuery !== 'function'/)
    expect(measureBody).toMatch(/resolve\(\[\]\)/)
    expect(measureBody).toContain('#order-list .v2-ado__card')
  })

  it('滚动钩子用运行时空值判断注册（mock 缺 usePageScroll 时不能炸 setup）', () => {
    expect(source).toMatch(/const orderScrollHook = \(Taro as unknown as \{ usePageScroll\?:/)
    expect(source).toMatch(/if \(typeof orderScrollHook === 'function'\)/)
    expect(source).toMatch(/orderScrollHook\(\(event\) => \{/)
  })

  it('首屏加载必须清掉回收起点与占位（否则重新加载后位置整体下移）', () => {
    expect(source).toMatch(/orderRenderLimit\.value = ORDER_CHUNK\r?\n\s*orderStart\.value = 0\r?\n\s*orderSpacerTop\.value = 0/)
  })
})
