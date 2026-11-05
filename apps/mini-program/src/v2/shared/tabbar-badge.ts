/**
 * 未读通知红点（weapp 自定义 tabBar）的唯一实现。
 *
 * 为什么要抽出来：这个点此前只有一个生产者——`pages/feed/index.vue` 的 `useDidShow` 里那段
 * 60 秒节流轮询。卡 #55 把通知实时帧接上之后，"帧到了"和"轮询到点了"要写的是同一件事；
 * 复制一份就会有两处口径（一处看 unreadCount、一处看列表长度）——那种分叉正是红点
 * "明明有新通知却不亮 / 明明读光了还亮"的来源。
 *
 * 口径与抽之前一致：
 * - 只认服务端的 `unreadCount`；拿不到数字就不点亮（不靠"列表非空"猜未读）。
 * - 未登录/离线/取不到 tabBar 一律静默：这里没有用户可见的失败态可渲染，
 *   把"没核实"伪装成"已核实为空"才是错的。
 * - 不设节流：节流属于触发器（轮询 60s、实时帧即时），不属于这一个动作。
 */
import Taro from '@tarojs/taro'

type TabBarCapable = {
  getTabBar?: () => { setData?: (data: Record<string, unknown>) => void } | undefined | null
}

export async function refreshWeappNotifDot(): Promise<boolean | null> {
  const page = Taro.getCurrentInstance()?.page as unknown as TabBarCapable | undefined
  const tabBar = page?.getTabBar?.()
  if (!tabBar?.setData) return null
  try {
    const { listNotifications } = await import('../services/api/content')
    const pageData = await listNotifications({ limit: 1 })
    const unread = (pageData.unreadCount ?? 0) > 0
    tabBar.setData({ notifDot: unread })
    return unread
  } catch {
    // 未登录/离线：不显示红点（不伪装已核实）
    return null
  }
}
