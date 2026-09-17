/**
 * P1新增: 小程序统一请求 composable — 封装 API 调用的 loading/error/data 状态管理
 *
 * 使用方式:
 *   const { data, loading, error, execute } = useRequest(
 *     () => contentApi.getHome({ page: 1, pageSize: 20 }),
 *     { immediate: true }
 *   )
 */
import { ref, type Ref } from 'vue'
import Taro from '@tarojs/taro'

export interface UseRequestOptions<T> {
  /** 是否立即执行（默认 false） */
  immediate?: boolean
  /** 初始数据 */
  initialData?: T | null
  /** 成功回调 */
  onSuccess?: (data: T) => void
  /** 错误回调 */
  onError?: (error: Error) => void
  /** 是否自动弹出错误提示（默认 true） */
  autoErrorToast?: boolean
}

export interface UseRequestResult<T> {
  data: Ref<T | null>
  loading: Ref<boolean>
  error: Ref<Error | null>
  execute: () => Promise<T | null>
  reset: () => void
}

export function useRequest<T = unknown>(
  fn: () => Promise<T>,
  options: UseRequestOptions<T> = {},
): UseRequestResult<T> {
  const {
    immediate = false,
    initialData = null,
    onSuccess,
    onError,
    autoErrorToast = true,
  } = options

  const data = ref<T | null>(initialData) as Ref<T | null>
  const loading = ref(false)
  const error = ref<Error | null>(null)

  async function execute(): Promise<T | null> {
    loading.value = true
    error.value = null
    try {
      const result = await fn()
      data.value = result
      onSuccess?.(result)
      return result
    } catch (err) {
      const e = err as Error
      error.value = e
      if (autoErrorToast) {
        Taro.showToast({
          title: e.message || '网络异常',
          icon: 'none',
          duration: 2000,
        })
      }
      onError?.(e)
      return null
    } finally {
      loading.value = false
    }
  }

  function reset(): void {
    data.value = initialData
    loading.value = false
    error.value = null
  }

  if (immediate) {
    execute().catch(() => { /* 错误已在 execute 内部处理 */ })
  }

  return { data, loading, error, execute, reset }
}

/**
 * P1新增: 小程序分页请求 composable
 *
 * 使用方式:
 *   const { list, loading, refresh, loadMore } = usePagination(
 *     (params) => contentApi.getHome({ ...params, schoolId: 1 })
 *   )
 */
export interface UsePaginationOptions {
  pageSize?: number
  immediate?: boolean
}

export interface UsePaginationResult<T> {
  list: Ref<T[]>
  total: Ref<number>
  page: Ref<number>
  pageSize: Ref<number>
  hasMore: Ref<boolean>
  loading: Ref<boolean>
  refresh: () => Promise<void>
  loadMore: () => Promise<void>
}

export function usePagination<T = unknown>(
  fn: (params: { page: number; pageSize: number }) => Promise<{ list: T[]; total: number; hasMore?: boolean }>,
  options: UsePaginationOptions = {},
): UsePaginationResult<T> {
  const { pageSize: defaultPageSize = 20, immediate = true } = options

  const list = ref<T[]>([]) as Ref<T[]>
  const total = ref(0)
  const page = ref(1)
  const pageSize = ref(defaultPageSize)
  const hasMore = ref(true)
  const loading = ref(false)

  // BUG-5修复: 请求序号守卫 — refresh 与 in-flight loadMore 竞态时，
  // 过期响应不再污染新列表/页码
  let requestSeq = 0

  /** 内部加载：不检查 loading 守卫（refresh 需要能打断 in-flight loadMore），由调用方管理序号 */
  async function doLoad(nextPage: number, seq: number): Promise<void> {
    loading.value = true
    try {
      const result = await fn({ page: nextPage, pageSize: pageSize.value })
      // 序号过期：期间发生了新的 refresh/loadMore，丢弃本次响应
      if (seq !== requestSeq) return
      list.value.push(...result.list)
      total.value = result.total
      hasMore.value = result.hasMore ?? (list.value.length < result.total)
      page.value = nextPage + 1
    } catch (err) {
      if (seq !== requestSeq) return
      const e = err as Error
      Taro.showToast({
        title: e.message || '加载失败',
        icon: 'none',
      })
    } finally {
      // 仅当前序号持有者可以复位 loading（过期请求不得干扰新请求的状态）
      if (seq === requestSeq) loading.value = false
    }
  }

  async function refresh(): Promise<void> {
    const seq = ++requestSeq
    page.value = 1
    list.value = []
    hasMore.value = true
    // BUG-5修复: refresh 绕过 loading 守卫直接以 page=1 发起；
    // 此前 in-flight 的 loadMore 响应到达后因序号过期被丢弃，
    // 不再出现"列表清空后停留空页/旧页数据拼进新列表/页码污染"
    await doLoad(1, seq)
  }

  async function loadMore(): Promise<void> {
    if (loading.value || !hasMore.value) return
    const seq = ++requestSeq
    await doLoad(page.value, seq)
  }

  if (immediate) {
    refresh().catch(() => { /* 错误已在 refresh/loadMore 内部处理 */ })
  }

  return { list, total, page, pageSize, hasMore, loading, refresh, loadMore }
}
