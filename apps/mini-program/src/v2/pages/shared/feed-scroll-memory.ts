/**
 * Feed 滚动位置记忆（F1-6 跨实例滚动，2026-10-15）。
 *
 * <p>背景：进详情再返回要回到原位置。此前位置记在**页面组件**里，而 H5 从深链接详情
 * 返回时 feed 会被重新挂载成新实例，组件内的记账随之清零 ⇒ 只能回到顶部
 * （曾登记为 F1-6 的已知缺口，2026-10-15 由本模块收口）。
 *
 * <p>为什么用**模块作用域**而不是本地存储：它要覆盖的正是"同一次使用中被路由重建"这一种
 * 情况，而模块在同一个 JS 上下文里存活，恰好命中；浏览器刷新 / 小程序冷启动会重装 JS，
 * 记忆自然清空 ⇒ 冷启动仍从顶部开始（这本来就是想要的行为，不需要再加"会话 id"类判据）。
 * 用存储反而会把"上次会话的位置"还给这次冷启动，是需要额外判据去抑制的副作用。
 *
 * <p>只按 tab 记**位置**，不记"当前是哪个 tab"——记住 tab 是另一个产品决定，不在本模块里顺手改。
 */
const positions: Partial<Record<string, number>> = {}

/** 记下某个 tab 的滚动位置。0 及以下视为"在顶部"，等价于没有可还原的位置。 */
export function rememberFeedScroll(tab: string, scrollTop: number): void {
  positions[tab] = scrollTop
}

/** 取某个 tab 上次的滚动位置；没有记录时返回 0（调用方据此跳过还原，不做无谓的 pageScrollTo）。 */
export function recallFeedScroll(tab: string): number {
  return positions[tab] ?? 0
}

/**
 * 遗忘位置（省略 tab 即全部遗忘）。
 *
 * <p>两个用途：① 列表被整体重置时，旧位置已经对不上新列表，应当作废；
 * ② 用例之间隔离——模块作用域天然跨用例存活，不清理会让"前一个用例滚过 420"泄漏成
 * 下一个用例的初始条件。
 */
export function forgetFeedScroll(tab?: string): void {
  if (tab === undefined) {
    for (const key of Object.keys(positions)) delete positions[key]
    return
  }
  delete positions[tab]
}
