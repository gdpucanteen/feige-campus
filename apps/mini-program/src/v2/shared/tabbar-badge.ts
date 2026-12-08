import Taro from '@tarojs/taro'
import { forumDraftScope } from '../stores/forum-draft-owner'

type TabBar = { setData?: (data: Record<string, unknown>) => void }
function currentTabBar(): TabBar | undefined {
  const page = Taro.getCurrentInstance()?.page as unknown as { getTabBar?: () => TabBar } | undefined
  return page?.getTabBar?.()
}

export async function readNavBadge() {
  const owner = forumDraftScope().session
  if (!owner) return null
  try {
    const { listNotifications, getDmUnreadSummary } = await import('../services/api/content')
    const [notifications, dm] = await Promise.all([listNotifications({ limit: 1 }), getDmUnreadSummary()])
    if (owner !== forumDraftScope().session) return null
    const dmDot = (dm.unreadConversations ?? 0) > 0 || dm.pendingRequests > 0
    Taro.setStorageSync?.('feige_dm_badge_v1', { ...dm, session: owner })
    return { dmDot, notifDot: dmDot || (notifications.unreadCount ?? 0) > 0 }
  } catch {
    return null
  }
}

export async function refreshWeappNotifDot(): Promise<boolean | null> {
  const bar = currentTabBar()
  if (!bar?.setData) return null
  const badge = await readNavBadge()
  if (!badge) return null
  currentTabBar()?.setData?.(badge)
  return badge.notifDot
}

const listeners = new Set<() => void | Promise<unknown>>()
let scheduled = false
let dirty = false

export function onBadgeChange(refresh: () => void | Promise<unknown>) {
  listeners.add(refresh)
  return () => listeners.delete(refresh)
}

export function invalidateBadge() {
  if (!listeners.size) return
  dirty = true
  if (scheduled) return
  scheduled = true
  setTimeout(async () => {
    dirty = false
    try { await Promise.allSettled([...listeners].map(listener => listener())) }
    finally {
      scheduled = false
      if (dirty) invalidateBadge()
    }
  }, 150)
}
