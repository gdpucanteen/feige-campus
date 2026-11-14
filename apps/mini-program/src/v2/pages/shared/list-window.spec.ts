import { describe, expect, it } from 'vitest'
import { RECYCLE_WINDOW_CHUNKS, decideRecycle } from './list-window'

const CHUNK = 30
/** 造 n 条等高卡片，默认 200px 一条。 */
function heights(n: number, each = 200): number[] {
  return Array.from({ length: n }, () => each)
}

describe('decideRecycle（顶部回收判定）', () => {
  it('窗口不足两批：不回收（否则会把正在看的卡片换成空白）', () => {
    const decision = decideRecycle({ windowLength: CHUNK, chunkSize: CHUNK, heights: heights(CHUNK), spacerTop: 0, scrollTop: 99999 })
    expect(RECYCLE_WINDOW_CHUNKS).toBe(2)
    expect(decision).toEqual({ drop: false, droppedHeight: 0 })
  })

  it('实测条数与窗口不一致：不回收（量不齐就不能拿它撑占位）', () => {
    const decision = decideRecycle({ windowLength: CHUNK * 2, chunkSize: CHUNK, heights: heights(CHUNK * 2 - 1), spacerTop: 0, scrollTop: 99999 })
    expect(decision.drop).toBe(false)
  })

  it('高度全为 0（端上量不到）：不回收', () => {
    const decision = decideRecycle({ windowLength: CHUNK * 2, chunkSize: CHUNK, heights: heights(CHUNK * 2, 0), spacerTop: 0, scrollTop: 99999 })
    expect(decision).toEqual({ drop: false, droppedHeight: 0 })
  })

  it('顶部那批还没完全滑出视口：不回收', () => {
    // 本批 30 × 200 = 6000，scrollTop 差 1px 没越过
    const decision = decideRecycle({ windowLength: CHUNK * 2, chunkSize: CHUNK, heights: heights(CHUNK * 2), spacerTop: 0, scrollTop: 5998 })
    expect(decision.drop).toBe(false)
  })

  it('刚好越过本批底部：回收，且返回的正是这一批的实测高度和', () => {
    const decision = decideRecycle({ windowLength: CHUNK * 2, chunkSize: CHUNK, heights: heights(CHUNK * 2), spacerTop: 0, scrollTop: 5999 })
    expect(decision).toEqual({ drop: true, droppedHeight: 6000 })
  })

  it('连续回收门槛必须算累计占位：已回收 6000 后，第二批要滚到 12000 才动手', () => {
    // 只看本批高度（6000）会在 scrollTop=6000 时误收，把仍在视口里的卡片撤掉
    const tooEarly = decideRecycle({ windowLength: CHUNK * 2, chunkSize: CHUNK, heights: heights(CHUNK * 2), spacerTop: 6000, scrollTop: 6100 })
    expect(tooEarly.drop).toBe(false)
    const ok = decideRecycle({ windowLength: CHUNK * 2, chunkSize: CHUNK, heights: heights(CHUNK * 2), spacerTop: 6000, scrollTop: 12000 })
    expect(ok).toEqual({ drop: true, droppedHeight: 6000 })
  })

  it('高度不均（真实卡片高矮不一）时按实测累加，不用平均值', () => {
    const uneven = heights(CHUNK * 2)
    uneven[0] = 500
    const decision = decideRecycle({ windowLength: CHUNK * 2, chunkSize: CHUNK, heights: uneven, spacerTop: 0, scrollTop: 500 + 200 * (CHUNK - 1) })
    expect(decision.drop).toBe(true)
    expect(decision.droppedHeight).toBe(500 + 200 * (CHUNK - 1))
  })
})
