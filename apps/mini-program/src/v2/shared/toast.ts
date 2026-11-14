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
  feigeToast(message, { duration })
}

/** 测试用：清空去重时间窗，避免跨用例泄漏。生产代码不要调用。 */
export function resetToastDedupeForTest(): void {
  RECENT.clear()
}

export type FeigeToastOptions = {
  /** weapp toast 图标口径；缺省 none（错误/业务提示） */
  icon?: 'none' | 'success' | 'error' | 'loading'
  duration?: number
}

/** 全站 toast 统一出口：3s 同文案去重（键含 icon 口径），其余参数透传 Taro.showToast。
 *  成功类提示请紧跟动作完成后调用（勿在 showLoading 可见期间调用，weapp 单例视图会被 hideLoading 误伤）。 */
export function feigeToast(message: string, options?: FeigeToastOptions): void {
  const icon = options?.icon ?? 'none'
  const now = Date.now()
  const key = `${icon}|${message}`
  const last = RECENT.get(key)
  if (last !== undefined && now - last < DEDUPE_WINDOW_MS) return
  RECENT.set(key, now)
  if (RECENT.size > MAX_TRACKED) {
    for (const [k, at] of RECENT) {
      if (now - at >= DEDUPE_WINDOW_MS) RECENT.delete(k)
    }
  }
  void Taro.showToast({
    title: message,
    icon,
    ...(options?.duration !== undefined ? { duration: options.duration } : {}),
  })
}

/**
 * 提交中反馈统一通道（此前全站 0 处 showLoading，提交反馈各页自绘按钮态）：
 * showLoading(mask) → fn → finally hideLoading 兜底；结果/异常原样传播。
 * 成功/失败 toast 必须在 await 之后由调用方再弹（weapp showLoading/showToast 同一单例视图）。
 */
export async function withSubmitFeedback<T>(fn: () => Promise<T> | T, options?: { title?: string; mask?: boolean }): Promise<T> {
  void Taro.showLoading?.({ title: options?.title ?? '', mask: options?.mask ?? true })
  try {
    return await fn()
  } finally {
    void Taro.hideLoading?.()
  }
}
