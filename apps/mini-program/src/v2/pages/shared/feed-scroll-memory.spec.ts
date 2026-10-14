/**
 * Feed 滚动位置记忆用例（F1-6 跨实例滚动）。
 *
 * <p>模块作用域是这个模块的**全部意义**：位置必须活过组件实例的销毁，否则 H5 从深链接
 * 详情返回时 feed 重新挂载就只剩"回到顶部"。故第一例专门钉住"同一模块实例内跨调用可见"。
 */
import { beforeEach, describe, expect, it } from 'vitest'
import { forgetFeedScroll, recallFeedScroll, rememberFeedScroll } from './feed-scroll-memory'

beforeEach(() => {
  forgetFeedScroll()
})

describe('v2 feed 滚动位置记忆', () => {
  it('同一模块实例内跨组件实例可见：记下的位置不会随调用方一起消失', () => {
    rememberFeedScroll('RECOMMEND', 880)
    // 模拟"另一个组件实例"来读（本模块没有实例态，读到的就是刚才那份）
    expect(recallFeedScroll('RECOMMEND')).toBe(880)
  })

  it('按 tab 分别记：切 tab 不会互相覆盖', () => {
    rememberFeedScroll('RECOMMEND', 880)
    rememberFeedScroll('SCHOOL', 120)
    expect(recallFeedScroll('RECOMMEND')).toBe(880)
    expect(recallFeedScroll('SCHOOL')).toBe(120)
  })

  it('没有记录返回 0（调用方据此跳过还原，不做无谓的 pageScrollTo）', () => {
    expect(recallFeedScroll('FOLLOWING')).toBe(0)
    // 显式记 0 与没记过同义：都表示"没有可还原的位置"
    rememberFeedScroll('FOLLOWING', 0)
    expect(recallFeedScroll('FOLLOWING')).toBe(0)
  })

  it('遗忘：指定 tab 只清那一个，省略则全清', () => {
    rememberFeedScroll('RECOMMEND', 880)
    rememberFeedScroll('SCHOOL', 120)
    forgetFeedScroll('SCHOOL')
    expect(recallFeedScroll('SCHOOL')).toBe(0)
    expect(recallFeedScroll('RECOMMEND')).toBe(880)

    forgetFeedScroll()
    expect(recallFeedScroll('RECOMMEND')).toBe(0)
  })
})
