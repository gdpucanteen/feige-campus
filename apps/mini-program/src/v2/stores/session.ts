// 确保应用级 Pinia 先被激活（模块级 setActivePinia），页面/单测直接 useSessionStore() 即可。
import './pinia'
import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import { currentAccessToken, type TokensLifecycleEvent } from '../services/api/client'
import { clearCrashReport } from '../shared/crash-buffer'

/**
 * 非可逆 token 指纹（FNV-1a 32bit）：仅用于页面/跨页比较“登录态是否变化”，
 * 不落盘、不进日志、不可反推出原文；真正的 token 持久化仍由既有 client storage 封装负责。
 */
export function fingerprintAccessToken(token: string | null): string {
  if (!token) return ''
  let hash = 0x811c9dc5
  for (let index = 0; index < token.length; index += 1) {
    hash ^= token.charCodeAt(index)
    hash = Math.imul(hash, 0x01000193) >>> 0
  }
  return `t${hash.toString(16).padStart(8, '0')}`
}

export type SessionViewer = {
  id: string
  tenantId?: string
  nickname?: string
}

/**
 * 会话 store（R-15 第一刀）：只保存跨页共享的**内存态**。
 *
 * 边界（不引入第二套 token 存储）：
 * - token 只通过既有 `currentAccessToken()` 读取（Taro storage 同源键 `v2_access_token`），
 *   本 store 只保留**指纹**；不写 token 到任何新存储、不改变既有 storage 封装。
 * - `viewer` / `tenantCacheKey` 均为内存态：退出/刷新页面后由页面按需重新拉取（后续批次再做缓存策略）。
 * - 提供 `syncFromStorage()` 供页面在 onShow / 登录成功 / 401 后同步登录态变化。
 */
export const useSessionStore = defineStore('session', () => {
  const tokenFingerprint = ref('')
  const tenantCacheKey = ref('')
  const viewer = ref<SessionViewer | null>(null)
  const authenticated = computed(() => tokenFingerprint.value !== '')

  function syncFromStorage(): boolean {
    tokenFingerprint.value = fingerprintAccessToken(currentAccessToken())
    return authenticated.value
  }

  function markViewer(next: SessionViewer | null): void {
    viewer.value = next
    tenantCacheKey.value = next?.tenantId ? `tenant:${next.tenantId}` : ''
  }

  function reset(): void {
    tokenFingerprint.value = ''
    tenantCacheKey.value = ''
    viewer.value = null
    // 登出 / 会话死亡 / 换号登出：上一会话的崩溃诊断条目一并清空，避免 H5 同浏览器换号后诊断视图残留旧会话记录（#130）。
    clearCrashReport()
  }

  return { tokenFingerprint, tenantCacheKey, viewer, authenticated, syncFromStorage, markViewer, reset }
})

/**
 * 把 token 生命周期事件映射到 session store（登录成功 / 401 单飞刷新成功 = saved，
 * 登出 / 会话死亡 clear = cleared）。app.ts 与页面在事件回调里调用它，作为唯一同步入口；
 * 它只读既有 token（currentAccessToken），不写任何 storage、不引入第二套 token 存储。
 */
export function syncSessionWithTokensEvent(event: TokensLifecycleEvent): void {
  const store = useSessionStore()
  if (event === 'saved') store.syncFromStorage()
  else store.reset()
}
