/**
 * 请求取消 composable — 防止快速切换时旧请求覆盖新数据
 * 使用版本号机制：每次请求递增版本号，响应到达时检查版本是否匹配
 */
import { ref, type Ref } from 'vue'

export interface CancelableRequest {
  /** 当前活跃版本号 */
  version: Ref<number>
  /** 执行可取消的请求 */
  run: <T>(fn: () => Promise<T>) => Promise<T | null>
  /** 取消当前请求 */
  cancel: () => void
}

export function useRequestCancel(): CancelableRequest {
  const version = ref(0)

  const run = async <T>(fn: () => Promise<T>): Promise<T | null> => {
    const myVersion = ++version.value
    try {
      const result = await fn()
      // 版本不匹配说明已有更新的请求发出，丢弃当前结果
      if (myVersion !== version.value) return null
      return result
    } catch {
      if (myVersion !== version.value) return null
      throw new Error('request cancelled or failed')
    }
  }

  const cancel = () => {
    version.value++
  }

  return { version, run, cancel }
}
