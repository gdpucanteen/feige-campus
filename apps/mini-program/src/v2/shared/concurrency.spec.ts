import { describe, expect, it } from 'vitest'
import { mapWithConcurrency, uniqueInOrder } from './concurrency'

/** 受控的延迟：让用例能观察"同时在飞几个"。 */
function deferred<T>(): { promise: Promise<T>; resolve: (value: T) => void; reject: (reason: unknown) => void } {
  let resolve: (value: T) => void = () => undefined
  let reject: (reason: unknown) => void = () => undefined
  const promise = new Promise<T>((res, rej) => { resolve = res; reject = rej })
  return { promise, resolve, reject }
}

const tick = (): Promise<void> => new Promise((resolve) => { setTimeout(resolve, 0) })

describe('mapWithConcurrency', () => {
  it('在飞请求数不超过上限（这是信息流首图取链不互相争抢的依据）', async () => {
    let inFlight = 0
    let peak = 0
    const gates = new Map<number, ReturnType<typeof deferred<void>>>()
    for (let index = 0; index < 12; index += 1) gates.set(index, deferred<void>())

    const running = mapWithConcurrency([...gates.keys()], 4, async (index) => {
      inFlight += 1
      peak = Math.max(peak, inFlight)
      await gates.get(index)?.promise
      inFlight -= 1
      return index
    })
    await tick()
    expect(peak).toBe(4)

    // 逐批放行：始终不超过 4 条在飞
    for (let index = 0; index < 12; index += 1) {
      gates.get(index)?.resolve()
      await tick()
    }
    const results = await running
    expect(peak).toBeLessThanOrEqual(4)
    expect(results.map((entry) => (entry.status === 'fulfilled' ? entry.value : null)))
      .toEqual([0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11])
  })

  it('结果按输入下标归位：先完成的先返回也不打乱顺序', async () => {
    const gates = [deferred<string>(), deferred<string>(), deferred<string>()]
    const running = mapWithConcurrency(['a', 'b', 'c'], 3, async (_item, index) => gates[index].promise)
    await tick()
    gates[2].resolve('C')
    gates[0].resolve('A')
    gates[1].resolve('B')
    const results = await running
    expect(results.map((entry) => (entry.status === 'fulfilled' ? entry.value : null))).toEqual(['A', 'B', 'C'])
  })

  it('单项失败归为 rejected 且不中断其余项（该格少一张图，不塌整屏）', async () => {
    const results = await mapWithConcurrency(['ok-1', 'boom', 'ok-2'], 2, async (item) => {
      if (item === 'boom') throw new Error('取链失败')
      return item.toUpperCase()
    })
    expect(results[0]).toEqual({ status: 'fulfilled', value: 'OK-1' })
    expect(results[1].status).toBe('rejected')
    expect(results[2]).toEqual({ status: 'fulfilled', value: 'OK-2' })
  })

  it('上限被夹到合法区间：非法/超量入参不会退化成无界扇出或死锁', async () => {
    const items = [1, 2, 3]
    for (const limit of [0, -5, Number.NaN, 99]) {
      const results = await mapWithConcurrency(items, limit, async (item) => item * 2)
      expect(results.map((entry) => (entry.status === 'fulfilled' ? entry.value : null))).toEqual([2, 4, 6])
    }
    expect(await mapWithConcurrency([], 4, async () => 1)).toEqual([])
  })
})

describe('uniqueInOrder', () => {
  it('去重且保序，空串视为无值', () => {
    expect(uniqueInOrder(['m-1', '', 'm-2', 'm-1', 'm-3', 'm-2'])).toEqual(['m-1', 'm-2', 'm-3'])
    expect(uniqueInOrder([])).toEqual([])
  })
})
