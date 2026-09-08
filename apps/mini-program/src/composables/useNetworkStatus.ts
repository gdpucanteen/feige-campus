/**
 * 网络状态 composable — 离线检测 + 请求排队 + 自动重连
 * 监听网络状态变化，离线时缓存请求，恢复在线时自动重发
 */
import Taro from '@tarojs/taro'
import { useAuthStoreInjected } from '@/stores/auth'
import { ref, onUnmounted } from 'vue'

interface QueuedRequest {
  url: string
  method: 'GET' | 'POST' | 'PUT' | 'DELETE'
  data?: Record<string, unknown>
  timestamp: number
}

const STORAGE_KEY = 'feige_offline_queue'
const MAX_QUEUE_SIZE = 50

export function useNetworkStatus() {
  const isOnline = ref(true)
  const networkType = ref<string>('unknown')
  const offlineQueue = ref<QueuedRequest[]>([])

  // 从本地存储恢复离线队列
  const restoreQueue = () => {
    try {
      const stored = Taro.getStorageSync(STORAGE_KEY)
      if (Array.isArray(stored)) offlineQueue.value = stored
    } catch { /* ignore */ }
  }

  // 保存离线队列到本地存储
  const persistQueue = () => {
    try {
      Taro.setStorageSync(STORAGE_KEY, offlineQueue.value)
    } catch { /* ignore */ }
  }

  // 监听网络状态变化
  const handleNetworkChange = (res: { networkType: string }) => {
    networkType.value = res.networkType
    const wasOffline = !isOnline.value
    isOnline.value = res.networkType !== 'none'

    // 从离线恢复到在线，自动重发队列
    if (wasOffline && isOnline.value && offlineQueue.value.length > 0) {
      flushOfflineQueue()
    }
  }

  // 初始化网络状态
  // BUG-9修复: 异步注册与 onUnmounted 竞态 — 组件在 getNetworkType await 期间卸载时，
  // 此前会先执行 no-op 的 off 再注册监听，导致监听器永久泄漏。
  // 引入卸载标志：注册前已卸载则不再注册。
  let disposed = false
  const initNetwork = async () => {
    restoreQueue()
    try {
      const res = await Taro.getNetworkType()
      networkType.value = res.networkType
      isOnline.value = res.networkType !== 'none'
    } catch { /* ignore */ }
    if (disposed) return
    Taro.onNetworkStatusChange(handleNetworkChange)
  }

  // 将请求加入离线队列
  const enqueueOffline = (req: Omit<QueuedRequest, 'timestamp'>) => {
    if (offlineQueue.value.length >= MAX_QUEUE_SIZE) {
      offlineQueue.value.shift() // 淘汰最旧的
    }
    offlineQueue.value.push({ ...req, timestamp: Date.now() })
    persistQueue()
  }

  // 重发离线队列中的请求
  const flushOfflineQueue = async () => {
    if (offlineQueue.value.length === 0) return
    const batch = [...offlineQueue.value]
    offlineQueue.value = []
    persistQueue()

for (const req of batch) {
try {
// MP-NET-01修复: 从 Storage 读取 Token 并附加到请求头
const token = useAuthStoreInjected().accessToken
const header: Record<string, string> = { 'Content-Type': 'application/json' }
if (token) {
header['Authorization'] = `Bearer ${token}`
}
await Taro.request({
url: req.url,
method: req.method,
data: req.data,
header,
timeout: 10000,
})
} catch {
// 重发失败，重新加入队列
offlineQueue.value.push(req)
}
}
    persistQueue()
  }

  // 显示离线提示
  const showOfflineToast = () => {
    if (!isOnline.value) {
      Taro.showToast({
        title: '当前网络不可用，请求将在恢复后自动重试',
        icon: 'none',
        duration: 2000,
      })
    }
  }

  initNetwork()

  onUnmounted(() => {
    // BUG-9修复: 先置卸载标志，initNetwork 若尚未注册监听则跳过注册，避免泄漏
    disposed = true
    Taro.offNetworkStatusChange(handleNetworkChange)
  })

  return {
    isOnline,
    networkType,
    offlineQueue,
    enqueueOffline,
    flushOfflineQueue,
    showOfflineToast,
  }
}
