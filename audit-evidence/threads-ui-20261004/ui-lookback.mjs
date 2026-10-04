// 产物回看探针：编译后的 wxml 把 v-for 节点的 class/文案放在页面 JS 里（转义形式），
// 所以按"转义或非转义两种形态都认"的方式断言，且每个判据都能独立红。
import { readFileSync } from 'node:fs'

const feedJs = readFileSync('dist/v2/pages/feed/index.js', 'utf8')
const detailJs = readFileSync('dist/v2/pages/content-detail/index.js', 'utf8')
const detailWxss = readFileSync('dist/v2/pages/content-detail/index.wxss', 'utf8')
const feedWxss = readFileSync('dist/v2/pages/feed/index.wxss', 'utf8')
// CONTENT_PATHS 来自 services/api/content.ts，被公共依赖打进 common.js，不在页面分片里
const commonJs = readFileSync('dist/common.js', 'utf8')
const notifyJs = readFileSync('dist/v2/pages/notifications/index.js', 'utf8')
const notifyWxss = readFileSync('dist/v2/pages/notifications/index.wxss', 'utf8')
// 全局样式（含 app.scss 的 @import 链）编译后进 app-origin.wxss，app.wxss 只是 @import 壳
const appOrigin = readFileSync('dist/app-origin.wxss', 'utf8')

const has = (hay, needle) => hay.includes(needle) || hay.includes(escapeText(needle))
function escapeText(value) {
  return [...value].map((ch) => '\\u' + ch.codePointAt(0).toString(16).padStart(4, '0')).join('')
}

const checks = [
  ['feed: 转发键 class 进了编译产物', has(feedJs, 'v2-feed__act-repost')],
  ['feed: 转发键 glyph ↻ 进了编译产物', has(feedJs, '↻')],
  ['feed: repostFromFeed 事件处理在页面 JS', has(feedJs, 'repostFromFeed')],
  ['feed: 转发/引用两档文案进了页面分片', has(feedJs, '引用并附一句话')],
  ['feed: 转发端点段 /repost 在共用分片可达', has(commonJs, '/repost')],
  ['feed: 转发计数读 repostCount', has(feedJs, 'repostCount')],
  ['feed: glyph 样式规则落到页面 wxss', has(feedWxss, '.v2-feed__act-glyph')],
  ['detail: 排序条 item class 在页面 JS', has(detailJs, 'v2-detail__sort-item')],
  ['detail: 分段文案「热门」在页面 JS', has(detailJs, '热门')],
  ['detail: 分段文案「近期」在页面 JS', has(detailJs, '近期')],
  ['detail: HOTTEST 值域在页面 JS', has(detailJs, 'HOTTEST')],
  ['detail: listComments 带 sort 参数（sort: 出现在评论调用附近）', /listComments[\s\S]{0,120}sort/.test(detailJs) || has(detailJs, 'commentSort')],
  ['detail: 高亮样式规则在 wxss', has(detailWxss, '.v2-detail__sort-item--active')],
  // ---------- T6 通知分类 chips ----------
  ['notify: chip 轨 class 进了编译产物', has(notifyJs, 'v2-notify__chip')],
  ['notify: 「全部」与「赞与表态」两档文案在页面分片', has(notifyJs, '全部') && has(notifyJs, '赞与表态')],
  ['notify: category 值域数组随契约九档进分片', has(notifyJs, 'VERIFICATION') && has(notifyJs, 'REMINDER')],
  ['notify: chip 高亮样式规则在页面 wxss', has(notifyWxss, '.v2-notify__chip--on')],
  // ---------- T0 补链的全局层真的进了产物 ----------
  ['全局: .feige-press 按压反馈落到 app-origin.wxss', has(appOrigin, '.feige-press')],
  ['全局: icons.scss 掩膜表随 @import 落到 app-origin.wxss', has(appOrigin, '.feige-i-heart-gray')],
  // ---------- T1 feed 媒体等高胶片条 + 时间戳链接 ----------
  ['feed: 胶片条轨 class 进了页面 JS', has(feedJs, 'v2-feed__strip')],
  ['feed: 胶片条轨是原生 scroll-view 组件（不是 view）', has(feedJs, 'scroll-view')],
  ['feed: 胶片条格 class 进了页面 JS', has(feedJs, 'v2-feed__strip-cell')],
  ['feed: 胶片条格等高 300rpx 规则在页面 wxss', hasRule(feedWxss, '.v2-feed__strip-cell', '300rpx')],
  ['feed: 单图改成限高不限宽（460rpx 且该规则内无圆角）',
    hasRule(feedWxss, '.v2-feed__post-cover', '460rpx') && !ruleBody(feedWxss, '.v2-feed__post-cover').includes('border-radius')],
  // 这三条是"旧形状必须已从产物消失"的否定判据：改前它们全是红的
  ['feed: 旧宫格类已从页面 JS 消失', !has(feedJs, 'v2-feed__grid')],
  ['feed: 旧 +N 蒙层类已从页面 JS 消失', !has(feedJs, 'v2-feed__grid-more')],
  ['feed: 旧宫格样式已从页面 wxss 消失', !has(feedWxss, '.v2-feed__grid')],
]

/** 取 wxss 里某选择器的规则体（编译后空格可能被吃掉，所以只按选择器 + {} 定界） */
function ruleBody(css, selector) {
  const at = css.indexOf(selector)
  if (at < 0) return ''
  const open = css.indexOf('{', at)
  const close = css.indexOf('}', open)
  return open < 0 || close < 0 ? '' : css.slice(open + 1, close)
}
function hasRule(css, selector, needle) {
  const body = ruleBody(css, selector)
  return body !== '' && body.includes(needle)
}

// 阳性对照：一个本该缺席的类名，证明探针不是"什么都报绿"
const negative = ['探针自证: 不存在的类名必须判假', !has(feedJs, 'v2-feed__act-definitely-absent')]
const negative2 = ['探针自证: 不存在的 wxss 选择器必须判假', !hasRule(feedWxss, '.v2-feed__strip-definitely-absent', '300rpx')]
/** 反向自证：hasRule 不能对"选择器在但值不在"也报真（拿旧规则的 420rpx 试 460rpx 必须假） */
const negative3 = ['探针自证: 值不匹配时 hasRule 必须判假', !hasRule('.v2-feed__post-cover { height: 420rpx }', '.v2-feed__post-cover', '460rpx')]

let red = 0
for (const [name, ok] of [...checks, negative, negative2, negative3]) {
  if (!ok) red += 1
  process.stdout.write((ok ? 'PASS ' : 'FAIL ') + name + '\n')
}
process.stdout.write(`\n分母 ${checks.length + 3} 条（含 3 条阳性对照），红 ${red} 条\n`)
process.exit(red === 0 ? 0 : 1)
