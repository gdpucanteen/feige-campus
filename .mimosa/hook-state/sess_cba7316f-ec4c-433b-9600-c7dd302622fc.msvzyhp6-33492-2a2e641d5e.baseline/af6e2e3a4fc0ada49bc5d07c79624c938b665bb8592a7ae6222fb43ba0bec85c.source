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

  async function refresh(): Promise<void> {
    page.value = 1
    list.value = []
    hasMore.value = true
    await loadMore()
  }

  async function loadMore(): Promise<void> {
    if (loading.value || !hasMore.value) return
    loading.value = true
    try {
      const result = await fn({ page: page.value, pageSize: pageSize.value })
      list.value.push(...result.list)
      total.value = result.total
      hasMore.value = result.hasMore ?? (list.value.length < result.total)
      page.value++
    } catch (err) {
      const e = err as Error
      Taro.showToast({
        title: e.message || '加载失败',
        icon: 'none',
      })
    } finally {
      loading.value = false
    }
  }

  if (immediate) {
    refresh().catch(() => { /* 错误已在 refresh/loadMore 内部处理 */ })
  }

  return { list, total, page, pageSize, hasMore, loading, refresh, loadMore }
}
