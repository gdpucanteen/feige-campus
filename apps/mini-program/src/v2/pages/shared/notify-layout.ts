/**
 * 通知中心顶部类目入口版式（2026-11-22）。
 *
 * 服务端键 notifications.layoutMode：0=横滚胶囊，1=4×2 图标宫格（默认），
 * 2=2×4 横向卡片，3=5×2 图标 Dock。只改展示，不动类目值域与筛选语义。
 *
 * 单飞加载 + 会话内缓存；拉取失败按宫格降级并清空 inflight，下一次交互会重试——
 * 不能让一次瞬时故障把用户永久打回旧版横滚胶囊。
 */
import { getForumSettingsClient } from '../../services/api/content'

export type NotifyLayout = 'chips' | 'grid' | 'bento' | 'dock'

export const DEFAULT_NOTIFY_LAYOUT: NotifyLayout = 'grid'

const BY_MODE: Record<number, NotifyLayout> = {
  0: 'chips',
  1: 'grid',
  2: 'bento',
  3: 'dock',
}

let cached: NotifyLayout | null = null
let inflight: Promise<NotifyLayout> | null = null

/** 同步取当前生效版式：未加载完成时按默认宫格渲染，页面不等待配置。 */
export function notifyLayout(): NotifyLayout {
  return cached ?? DEFAULT_NOTIFY_LAYOUT
}

/** 把查询串里的调试覆盖值收窄到合法版式；非法值返回 null，交回服务端设置。 */
export function parseNotifyLayout(raw: unknown): NotifyLayout | null {
  const value = String(raw ?? '').trim()
  return value === 'chips' || value === 'grid' || value === 'bento' || value === 'dock' ? value : null
}

export function loadNotifyLayout(): Promise<NotifyLayout> {
  if (cached) return Promise.resolve(cached)
  if (!inflight) {
    inflight = Promise.resolve()
      .then(() => getForumSettingsClient())
      .then((res) => {
        const mode = Number(res.values['notifications.layoutMode'])
        cached = BY_MODE[mode] ?? DEFAULT_NOTIFY_LAYOUT
        return cached
      })
      .catch(() => {
        inflight = null
        return DEFAULT_NOTIFY_LAYOUT
      })
  }
  return inflight
}

/** 测试隔离用：清空会话内缓存（生产代码不得调用）。 */
export function resetNotifyLayout(): void {
  cached = null
  inflight = null
}
