/**
 * 长列表"顶部回收"的判定内核（P2-1 第三方案）。
 *
 * 背景：页面级滚动下，分批渲染只管"往下放"，滑到第 300 条时 DOM 仍是 300 张。回收要解决的是
 * 这个——把已经滑出视口的那一批从页面上撤掉，但**留一条等高的空盒**撑住位置，于是页面总高
 * 与下方卡片的 y 坐标都不变，**不需要滚动补偿**，也就没有"回收瞬间跳一下"的问题。
 *
 * 这里只放纯判定（不碰 Taro、不碰 DOM、不碰 ref），因为它是最容易算错、也最需要单测覆盖的部分：
 * 门槛按"已回收高度累计 + 本批实测高度"算，一旦算错就是回收了还在看的卡片，或者永远不回收。
 */

/** 一次回收一批，窗口至少要满两批才动手（只有一批时回收会把刚看的卡片换成空白）。 */
export const RECYCLE_WINDOW_CHUNKS = 2

export interface RecycleInput {
  /** 当前窗口内已渲染条数。 */
  windowLength: number
  /** 每批条数（RENDER_CHUNK）。 */
  chunkSize: number
  /** 当前窗口内每条卡片的实测高度，顺序与渲染顺序一致；量不到时传空数组。 */
  heights: readonly number[]
  /** 顶部已累计的占位高度（px）。 */
  spacerTop: number
  /** 当前页面滚动偏移。 */
  scrollTop: number
}

export interface RecycleDecision {
  /** 是否回收这一批。 */
  drop: boolean
  /** 回收时应当累加到占位上的高度（px）；不回收时为 0。 */
  droppedHeight: number
}

/**
 * 判定是否回收顶部一批。
 *
 * 四个必要条件（缺一条都不回收）：
 * 1. 窗口条数 ≥ 两批；
 * 2. 实测高度条数与窗口条数**完全一致**——少一条就说明有卡片没量到（或在飞），按不齐的数据
 *    撑占位会算错页面高度；
 * 3. 本批高度和 > 0；
 * 4. `scrollTop` 已经越过"已回收累计 + 本批高度"——也就是说这一批**完全**滑出了视口顶部。
 *    门槛必须算累计：连续回收时 `scrollTop` 是相对于整页原点的，只看本批高度会导致第二批起
 *    越收越早（回收掉仍在视口里的卡片）。
 */
export function decideRecycle(input: RecycleInput): RecycleDecision {
  const { windowLength, chunkSize, heights, spacerTop, scrollTop } = input
  const keep: RecycleDecision = { drop: false, droppedHeight: 0 }
  if (chunkSize <= 0) return keep
  if (windowLength < chunkSize * RECYCLE_WINDOW_CHUNKS) return keep
  if (heights.length !== windowLength) return keep
  let droppedHeight = 0
  for (let index = 0; index < chunkSize; index += 1) {
    droppedHeight += heights[index] ?? 0
  }
  if (droppedHeight <= 0) return keep
  if (scrollTop + 1 < spacerTop + droppedHeight) return keep
  return { drop: true, droppedHeight }
}
