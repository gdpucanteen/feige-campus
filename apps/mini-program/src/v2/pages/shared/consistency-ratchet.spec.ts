/**
 * 全端一致性棘轮（F3 §5.1 第 8 条：内容被删除/隐藏/限制访问/裁决后，各面显示一致）。
 *
 * 这一类要求的共同点是「同一件事只能有一处定义」——详情路径、认证引导文案，
 * 一旦被抄成第二份，"一致"就只是当下的巧合：改口径时漏改一处，用户就在某个面
 * 看到与其它面不同的东西，而且**不报错**。把这种漂移写成判据，比写在注释里可靠。
 *
 * 扫描范围：src/v2 全树（跳过 *.spec.ts 自身与持有针的常量定义文件）。
 */
import { existsSync, readdirSync, readFileSync } from 'node:fs'
import { join, sep } from 'node:path'
import { describe, expect, it } from 'vitest'

/** src/v2 根：vitest 的工作目录即 apps/mini-program（import.meta.url 转换后不是 file: URL，故用 cwd）。 */
const V2_ROOT = join(process.cwd(), 'src', 'v2')

/** 持有针的字面量定义点：它们本来就该包含这段文本。 */
const DEFINITION_FILES = new Set([
  'pages/shared/content-status.ts',
  'pages/shared/page-utils.ts',
  // UI 收口批次：toast 唯一出口（feigeToast 内部透传 Taro.showToast 的定义点）
  'shared/toast.ts',
])

/** 递归收集 src/v2 下的 .ts/.vue 源码，跳过用例自身与定义点。 */
function collectSources(dir: string, acc: string[] = []): string[] {
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    const full = join(dir, entry.name)
    if (entry.isDirectory()) {
      collectSources(full, acc)
      continue
    }
    if (!/\.(ts|vue)$/.test(entry.name)) continue
    if (entry.name.endsWith('.spec.ts')) continue
    const relative = full.slice(V2_ROOT.length + 1).split(sep).join('/')
    if (DEFINITION_FILES.has(relative)) continue
    acc.push(full)
  }
  return acc
}

/** 扫一遍全树，返回含针的文件（相对 src/v2 的路径，正斜杠）。 */
function filesContaining(needle: string): string[] {
  // 先确认扫描根真的存在、且真扫到了东西：扫了空目录的话 [] 会假绿。
  expect(existsSync(V2_ROOT)).toBe(true)
  const sources = collectSources(V2_ROOT)
  expect(sources.length).toBeGreaterThan(50)
  return sources
    .filter((file) => readFileSync(file, 'utf-8').includes(needle))
    .map((file) => file.slice(V2_ROOT.length + 1).split(sep).join('/'))
}

describe('v2 全端一致性棘轮', () => {
  it('内容详情路径只有一处构造：除 contentDetailPath 外无人再拼串', () => {
    // 2026-10-15 一次归一 14 处（feed / 详情 / 话题流 / 搜索 / 收藏 / 通知面板）。
    expect(filesContaining('/v2/pages/content-detail/index?id=')).toEqual([])
  })

  it('学生认证引导文案只有一处字面量：各面引用 STUDENT_VERIFY_GUIDE_TEXT', () => {
    // 四处列表（feed / 话题流 / 搜索 / 个人主页）此前各写一遍同一句话，
    // 话题流那份还是硬编码副本——改口径时它会被漏掉。
    expect(filesContaining('完成学生认证后可查看')).toEqual([])
  })

  it('登录引导的动作键只有一处字面量：各面引用 SIGN_IN_ACTION_TEXT', () => {
    // 此前错误相位组件与提交类失败出口各写一遍同三个字（都跳认证页，语义完全相同）。
    // 这是"唯一构造点"第三例（前两例：详情路径 14 处手拼、学生认证陈述句 4 处副本）。
    expect(filesContaining('去登录')).toEqual([])
  })

  it('学生认证动作键与登录动作键都已收口：语言包是唯一字面量出处', () => {
    // R-12 第二批：page-utils 的三段文案迁入 `mini.shared.*` 语言包（语言包不在 src/v2 扫描根），
    // 详情页受限按钮也改用 studentVerifyActionText()——两条清单都该是零命中。
    expect(filesContaining('去完成学生认证')).toEqual([])
    expect(filesContaining('完成学生认证后可查看')).toEqual([])
  })

  it('裸调 Taro.showToast 只允许统一出口 toast.ts 与 3 个 taro-lazy 低代码组件', () => {
    // UI 收口批次：全站 246 处裸调迁到 shared/toast 的 feigeToast（3s 同文案去重）。
    // 三个 LowcodeSettings* 组件刻意走 taro-lazy（静态 import @tarojs/taro 会在 jsdom
    // 触发 Taro DOM 扩展缺失，见组件注释）——是登记过的合法保留点，不是漏网。
    expect(filesContaining('Taro.showToast')).toEqual([
      'lowcode/render/components/LowcodeSettingsAccount.vue',
      'lowcode/render/components/LowcodeSettingsConsent.vue',
      'lowcode/render/components/LowcodeSettingsNotification.vue',
    ])
  })

  it('手写 spinner 加载相位只剩组件定义点：页面一律用 FeigeLoading / FeigeSkeleton', () => {
    // UI 收口批次：42 文件的手写 `<view class="feige-phase"><view class="feige-spinner">`
    // 三行模板收口为 FeigeLoading（列表首屏再升 FeigeSkeleton）。回归即红。
    expect(filesContaining('<view class="feige-phase"><view class="feige-spinner"')).toEqual([
      'pages/shared/FeigeLoading.vue',
    ])
  })

  it('手写 feige-empty 模板只剩组件定义点与两处登记保留', () => {
    // UI 收口批次：36 处手写空态收口为 FeigeEmpty（icon/title/copy/compact/CTA 插槽）。
    // 保留两处已登记：feed 的 Threads 极简页级覆盖（后代选择器穿透组件）、
    // rider-earnings 的 copy-only compact（组件 title 必填，塞空串会多出空 text 节点）。
    expect(filesContaining('feige-empty__icon')).toEqual([
      'pages/feed/index.vue',
      'pages/shared/FeigeEmpty.vue',
      'pages-trade/rider-earnings/index.vue',
    ])
  })

  it('旧品牌蓝 #1d6ce0 已全站清零，不得回潮', () => {
    // UI 精修批次：全站旧品牌蓝（feed/errand-order/app.scss 等）迁令牌，实测零残留。
    // 新代码再引入 #1d6ce0 直接红（editor-preview-v3 画布常量此前用色为 #f5f6fa 系，不含此值）。
    expect(filesContaining('#1d6ce0')).toEqual([])
  })

  it('统一状态/图片组件的使用面不得缩水（防"组件建了没人用"回退）', () => {
    // UI 收口批次铺开时的实测量，作为下限棘轮：后续迁移只会增加引用文件数，
    // 把这里改成更小的数字或删组件引用都会红。
    expect(filesContaining("from '../shared/FeigeLoading.vue'").length + filesContaining("from '../../pages/shared/FeigeLoading.vue'").length).toBeGreaterThanOrEqual(25)
    expect(filesContaining("from '../shared/FeigeEmpty.vue'").length + filesContaining("from '../../pages/shared/FeigeEmpty.vue'").length).toBeGreaterThanOrEqual(25)
    expect(filesContaining("from '../shared/FeigeSkeleton.vue'").length + filesContaining("from '../../pages/shared/FeigeSkeleton.vue'").length).toBeGreaterThanOrEqual(10)
    expect(filesContaining("from '../shared/FeigeImage.vue'").length + filesContaining("from '../../pages/shared/FeigeImage.vue'").length).toBeGreaterThanOrEqual(10)
  })

  it('帖子简卡模板收口：正文回退与状态 pill 只在共享组件与登记页出现', () => {
    // 帖子卡抽取批次（2026-11-15）：topic-feed / search 内容域 / board / user-profile 四页的
    // 手写 Content 简卡收口为 pages/shared/FeigePostCard.vue。两条针把「手写帖子卡」与
    // 其它卡（goods/errand 卡）区分开——goods/errand 契约没有 excerpt/state 字段，不会命中：
    //  · `excerpt || item.body` 是契约 Content 简卡的正文回退写法；search 保留 bodyOf 是为把
    //    正文切成高亮段喂给组件（titleSegments/bodySegments），白名单登记，不是手写卡回归；
    //  · `!isPublicContentState(item.state)` 是手写状态 pill 的模板指纹；组件内已收成 computed。
    // feed 的富卡（双击点赞/媒体轮播/乐观互动）不在抽取范围，是登记过的合法保留点。
    expect(filesContaining('excerpt || item.body')).toEqual([
      'pages/feed/index.vue',
      'pages/shared/FeigePostCard.vue',
      'pages-trade/search/index.vue',
    ])
    expect(filesContaining('!isPublicContentState(item.state)')).toEqual([
      'pages/feed/index.vue',
      'pages/shared/FeigePostCard.vue',
    ])
  })
})
