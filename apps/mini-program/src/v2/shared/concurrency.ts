/**
 * 有界并发映射。
 *
 * <p>信息流首图取链的形态是"每卡片 1~9 张图，每张一个带鉴权的 GET"：
 * 单屏 10 卡片最坏 90 个请求。原来一次性 `Promise.all` 全扇出去会有两个后果——
 * 弱网上 90 条连接互相争抢，**首图反而更慢**；服务端瞬时压力随 feed 长度线性放大。
 * 这里把在飞请求数压到 `limit`，峰值可预期，总请求数不变。
 *
 * <p>结果按输入下标归位（顺序稳定）；单项失败归为 `rejected` 而不中断其余项——
 * 取链失败本来就该"该格少一张图"，不该拖垮整屏。
 */
export async function mapWithConcurrency<T, R>(
  items: readonly T[],
  limit: number,
  mapper: (item: T, index: number) => Promise<R>,
): Promise<Array<PromiseSettledResult<R>>> {
  const results = new Array<PromiseSettledResult<R>>(items.length)
  if (items.length === 0) return results
  const normalized = Number.isFinite(limit) ? Math.floor(limit) : 1
  const width = Math.min(Math.max(normalized, 1), items.length)
  let next = 0
  const worker = async (): Promise<void> => {
    for (;;) {
      const index = next
      next += 1
      if (index >= items.length) return
      try {
        results[index] = { status: 'fulfilled', value: await mapper(items[index], index) }
      } catch (reason) {
        results[index] = { status: 'rejected', reason }
      }
    }
  }
  await Promise.all(Array.from({ length: width }, () => worker()))
  return results
}

/** 去重且保序：取链前的候选合并用（同一媒体挂在多张卡片上只取一次链）。 */
export function uniqueInOrder(values: readonly string[]): string[] {
  const seen = new Set<string>()
  const result: string[] = []
  for (const value of values) {
    if (!value || seen.has(value)) continue
    seen.add(value)
    result.push(value)
  }
  return result
}
