import { defineStore } from 'pinia'
import { ref } from 'vue'

/**
 * 应用全局状态管理
 * 侧边栏折叠、未读消息数等
 */
export const useAppStore = defineStore('app', () => {
  const sidebarCollapsed = ref(false)
  const unreadCount = ref<number | null>(0)

  function toggleSidebar() {
    sidebarCollapsed.value = !sidebarCollapsed.value
  }

  function setUnreadCount(count: number | null) {
    unreadCount.value = count
  }

  return {
    sidebarCollapsed,
    unreadCount,
    toggleSidebar,
    setUnreadCount,
  }
})
