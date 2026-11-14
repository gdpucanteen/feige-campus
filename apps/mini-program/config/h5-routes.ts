/**
 * H5 稳定路由别名的**唯一来源**（P3-5）。
 *
 * 同一个常量被两处消费，之前各自硬编码，改一处忘一处就会立刻出问题：
 *   - `config/index.ts` 的 `h5.router.customRoutes`：编译期把别名映射到真实页面；
 *   - `src/app.ts` 的 H5 外壳：别名页与底栏目的地同级（都是"落地页"），不能多挂一条返回栏。
 *
 * 为什么别名页要算 chromeless：`/#/home` 这类链接是**分享出去的入口**（对方点开就落地这页），
 * 此时页面栈里没有上一页，返回栏只能回退到 `#/home`——等于原地打转。
 * 底栏已在高亮，用户有出口，这条返回栏是纯噪音。
 */

/** 低代码运行时页面的对外固定路径（低代码页面由 pageKey 决定内容）。 */
export const H5_LOWCODE_ALIASES = [
  '/home', '/activity', '/product', '/forum', '/errand', '/list', '/article', '/profile', '/secondhand',
  '/feed-lowcode', '/publish-lowcode', '/content-detail-lowcode', '/dm-list-lowcode', '/chat-lowcode',
  '/notifications-lowcode', '/settings-lowcode', '/favorites-lowcode', '/address-book-lowcode', '/topics-lowcode', '/topic-feed-lowcode',
  '/search-lowcode', '/search-all-lowcode', '/user-profile-lowcode',
  '/wallet-lowcode', '/invite-lowcode', '/feedback-lowcode', '/help-lowcode', '/errand-order-lowcode',
  '/secondhand-order-lowcode', '/rider-onboarding-lowcode',
] as const

/** 低代码编辑器画布/预览宿主（admin 编辑器 iframe 打开它）。 */
export const H5_EDITOR_PREVIEW_ALIAS = '/editor-preview-v3'
