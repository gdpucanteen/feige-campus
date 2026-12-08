import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { describe, expect, it } from 'vitest'

/**
 * 评论区分批渲染的防回退护栏（与信息流 index-perf.spec.ts 同一思路）。
 *
 * 这些改动不改变任何功能行为，行为用例抓不住回退——比如有人把 `v-for="comment in renderedComments"`
 * 改回 `comments`，129 条用例照样全绿，但长评论区又变回一次挂几百个节点。
 * 所以这里直接读页面源码断言写法，把"渲染窗口"和"窗口放行顺序"钉住。
 */
const source = readFileSync(resolve(process.cwd(), 'src/v2/pages/content-detail/index.vue'), 'utf8')
const templateSection = source.slice(0, source.indexOf('<script'))

describe('内容详情页 · 评论区分批渲染护栏', () => {
  it('评论列表走渲染窗口，不是全量 v-for', () => {
    expect(templateSection).toContain('v-for="comment in renderedComments"')
    expect(templateSection).not.toMatch(/v-for="comment in comments"/)
    expect(source).toContain('const COMMENT_CHUNK = 30')
    expect(source).toContain('const commentRenderLimit = ref(COMMENT_CHUNK)')
    // 允许楼层锚定时只渲染锚点根评论（anchorContext），但默认路径必须仍是 comments 的窗口切片。
    expect(source).toMatch(/const renderedComments = computed\(\(\) =>[\s\S]{0,160}comments\.value\.slice\(0, commentRenderLimit\.value\)\)/)
  })

  it('楼层锚点跳转前必须先把渲染窗口放到目标楼层（否则 #c-<id> 找不到节点，定位静默失效）', () => {
    const anchorAt = source.indexOf('Taro.pageScrollTo?.({ selector: `#c-')
    expect(anchorAt).toBeGreaterThan(0)
    const guardAt = source.indexOf('commentRenderLimit.value = floorIndex + 1')
    expect(guardAt).toBeGreaterThan(0)
    // 放行必须发生在 pageScrollTo 之前
    expect(guardAt).toBeLessThan(anchorAt)
  })

  it('首屏加载重置窗口、翻页后把新页放行（点了"加载更多"必须真的看得见）', () => {
    // 注意源文件是 CRLF，正则里必须容忍 \r
    expect(source).toMatch(/comments\.value = page\.items\r?\n\s*pinnedComment\.value = page\.pinnedComment \?\? null\r?\n\s*pinSource\.value = page\.pinSource \?\? null\r?\n\s*commentRenderLimit\.value = COMMENT_CHUNK/)
    expect(source).toMatch(/commentRenderLimit\.value = Math\.max\(commentRenderLimit\.value, comments\.value\.length\)/)
  })

  it('触底钩子走运行时空值判断（单测 mock 无此导出时不得抛错）', () => {
    expect(source).toContain('const reachBottomHook = (Taro as unknown as { useReachBottom?')
    expect(source).toMatch(/if \(typeof reachBottomHook === 'function'\)/)
  })
})
