import Taro from '@tarojs/taro'

/**
 * 错误 toast 去重出口。
 *
 * 弱网/重试场景下同一个失败会在短时间内被连续弹出：订单操作失败→静默重拉→又失败、
 * 留言失败立刻点重试、想要/收藏连点……weapp 的 toast 本就单条，连弹等于互相顶掉，
 * 用户只看到一闪而过、还分不清是新错还是旧错。这里按「文案」去重：
 * 3s 窗口内相同 message 只真正弹一次，窗口外放行。
 *
 * 成功类提示（icon:'success'，如「已收藏」「发布成功」）不走这里——它们是单次动作反馈，
 * 也几乎不会在 catch 里出现；本函数固定 icon:'none'，专给错误/业务提示用。
 */
const RECENT = new Map<string, number>()
const DEDUPE_WINDOW_MS = 3000
/** 长会话里 Map 只增不减会缓慢累积：超过这个条数就顺手剪一次过期键。 */
const MAX_TRACKED = 64

/**
 * 弹一条错误/提示 toast，3s 内相同文案不重复弹。
 * @param message 提示文案（按文案去重）
 * @param duration 展示时长，默认 2000ms
 */
export function dedupeToast(message: string, duration = 2000): void {
  const now = Date.now()
  const last = RECENT.get(message)
  if (last !== undefined && now - last < DEDUPE_WINDOW_MS) return
  RECENT.set(message, now)
  if (RECENT.size > MAX_TRACKED) {
    for (const [key, at] of RECENT) {
      if (now - at >= DEDUPE_WINDOW_MS) RECENT.delete(key)
    }
  }
  void Taro.showToast({ title: message, icon: 'none', duration })
}

/** 测试用：清空去重时间窗，避免跨用例泄漏。生产代码不要调用。 */
export function resetToastDedupeForTest(): void {
  RECENT.clear()
}
