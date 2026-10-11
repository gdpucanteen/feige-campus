import Taro from '@tarojs/taro'

/**
 * 信息流「没兴趣」的本地隐藏集合（V2 论坛 · 负反馈最小闭环）。
 *
 * <p>背景：此前「没兴趣」只把条目从内存列表里滤掉，刷新即复现（审计 P3-4）。
 * 契约暂无负反馈端点，先做**设备本地**的最小闭环：隐藏过的内容 id 写进本地存储，
 * 之后每次加载信息流都按该集合过滤，刷新/重进不再复现。
 *
 * <p>边界（如实登记）：
 * <ul>
 *   <li>集合是**设备本地**的，不跨设备同步，也不参与服务端推荐打分——这是"止血"而非"拒推"；</li>
 *   <li>只保留最近 {@link MAX_ENTRIES} 条，超出按 FIFO 淘汰，避免存储无界增长；</li>
 *   <li>存储读写一律 try/catch：weapp 存储配额耗尽/隐私模式读失败时退化为"本次会话不隐藏"，
 *       绝不让本地存储故障把信息流加载拖成错误页。</li>
 * </ul>
 */

/** 存储键：带 v2 版本前缀，避免与其它页面的键冲突。 */
export const HIDDEN_CONTENTS_STORAGE_KEY = 'feige.v2.feed.hiddenContents'

/** 上限：只记最近 300 条，防止无界增长。 */
export const MAX_ENTRIES = 300

function readStored(): string[] {
  try {
    const raw = Taro.getStorageSync(HIDDEN_CONTENTS_STORAGE_KEY)
    if (!Array.isArray(raw)) return []
    return raw.filter((entry): entry is string => typeof entry === 'string' && entry.length > 0)
  } catch {
    return []
  }
}

function writeStored(ids: string[]): void {
  try {
    Taro.setStorageSync(HIDDEN_CONTENTS_STORAGE_KEY, ids)
  } catch {
    // 存储不可用：本次会话的隐藏仍生效（调用方持有返回值），只是不跨刷新持久化。
  }
}

/** 读取当前隐藏集合（去重，顺序即写入顺序，较早的在前）。 */
export function loadHiddenContentIds(): Set<string> {
  return new Set(readStored())
}

/**
 * 记录一条隐藏：新 id 追加到尾部（最新在后），超出上限则丢掉最早的。
 *
 * @returns 更新后的完整集合，供调用方直接用于过滤，无需再读一次存储
 */
export function hideContentId(id: string): Set<string> {
  if (typeof id !== 'string' || id.length === 0) return loadHiddenContentIds()
  const existing = readStored().filter((entry) => entry !== id)
  existing.push(id)
  const bounded = existing.length > MAX_ENTRIES ? existing.slice(existing.length - MAX_ENTRIES) : existing
  writeStored(bounded)
  return new Set(bounded)
}

/** 清空隐藏集合（设置页/调试用）。 */
export function clearHiddenContentIds(): void {
  writeStored([])
}
