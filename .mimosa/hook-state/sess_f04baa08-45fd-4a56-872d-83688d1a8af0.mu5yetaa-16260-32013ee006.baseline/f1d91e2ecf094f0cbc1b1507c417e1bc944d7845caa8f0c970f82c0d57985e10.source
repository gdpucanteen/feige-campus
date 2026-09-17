/**
 * Admin App Store 单元测试
 * 覆盖: sidebarCollapsed/toggleSidebar, unreadCount/setUnreadCount
 */
import { describe, it, expect, beforeEach } from 'vitest'
import { setActivePinia, createPinia } from 'pinia'
import { useAppStore } from './app'

describe('Admin App Store', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
  })

  it('初始状态 sidebarCollapsed 应为 false', () => {
    const store = useAppStore()
    expect(store.sidebarCollapsed).toBe(false)
  })

  it('初始状态 unreadCount 应为 0', () => {
    const store = useAppStore()
    expect(store.unreadCount).toBe(0)
  })

  it('toggleSidebar 应切换折叠状态', () => {
    const store = useAppStore()
    expect(store.sidebarCollapsed).toBe(false)
    store.toggleSidebar()
    expect(store.sidebarCollapsed).toBe(true)
    store.toggleSidebar()
    expect(store.sidebarCollapsed).toBe(false)
  })

  it('setUnreadCount 应设置未读消息数', () => {
    const store = useAppStore()
    store.setUnreadCount(5)
    expect(store.unreadCount).toBe(5)
  })

  it('setUnreadCount(null) 应清除未读消息数', () => {
    const store = useAppStore()
    store.setUnreadCount(10)
    expect(store.unreadCount).toBe(10)
    store.setUnreadCount(null)
    expect(store.unreadCount).toBeNull()
  })
})
