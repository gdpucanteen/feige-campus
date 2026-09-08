/**
 * P1新增: 统一请求 composable — 封装 API 调用的 loading/error/data 状态管理
 *
 * 使用方式:
 *   const { data, loading, error, execute } = useRequest(
 *     () => contentApi.getHome({ page: 1, pageSize: 20 }),
 *     { immediate: true, onError: (e) => ElMessage.error(e.message) }
 *   )
 *
 *   // 手动触发
 *   await execute()
 *
 *   // 模板中使用
 *   <el-loading v-loading="loading" />
 *   <div v-if="error">加载失败: {{ error.message }}</div>
 *   <div v-for="item in data?.list">{{ item.title }}</div>
 */
import { ref, type Ref } from 'vue'
import { ElMessage } from 'element-plus'
import { ApiError } from '@/api'

export interface UseRequestOptions<T> {
  /** 是否立即执行（默认 false） */
  immediate?: boolean
  /** 初始数据 */
  initialData?: T | null
  /** 成功回调 */
  onSuccess?: (data: T) => void
  /** 错误回调（默认弹出 ElMessage） */
  onError?: (error: Error) => void
  /** 是否自动弹出错误提示（默认 true） */
  autoErrorToast?: boolean
}

export interface UseRequestResult<T> {
  /** 响应数据 */
  data: Ref<T | null>
  /** 加载状态 */
  loading: Ref<boolean>
  /** 错误信息 */
  error: Ref<Error | null>
  /** 执行请求 */
  execute: () => Promise<T | null>
  /** 重置状态 */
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
        // ApiError 显示业务消息，其他错误显示通用消息
        if (e instanceof ApiError) {
          ElMessage.error(e.message || '请求失败')
        } else {
          ElMessage.error('网络异常，请稍后重试')
        }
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
    execute()
  }

  return { data, loading, error, execute, reset }
}

/**
 * P1新增: 统一分页请求 composable — 封装分页列表的加载/翻页/刷新
 *
 * 使用方式:
 *   const { list, total, page, pageSize, loading, refresh, nextPage } = usePagination(
 *     (params) => contentApi.getHome({ ...params, schoolId: 1 }),
 *     { pageSize: 20 }
 *   )
 */
export interface UsePaginationOptions {
  /** 每页条数（默认 20） */
  pageSize?: number
  /** 是否立即加载（默认 true） */
  immediate?: boolean
}

export interface UsePaginationResult<T> {
  /** 列表数据 */
  list: Ref<T[]>
  /** 总数 */
  total: Ref<number>
  /** 当前页码 */
  page: Ref<number>
  /** 每页条数 */
  pageSize: Ref<number>
  /** 是否还有更多 */
  hasMore: Ref<boolean>
  /** 加载状态 */
  loading: Ref<boolean>
  /** 刷新（重置到第一页） */
  refresh: () => Promise<void>
  /** 加载下一页 */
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

  // BUG-2修复: 请求序号守卫（与 CrudTable 的 requestSeq 同思路）。
  // refresh 与在途 loadMore 并发时，序号递增使过期响应被丢弃，
  // 防止清空后的列表被在途第 N 页数据污染、页码错乱。
  let seq = 0

  /** 统一加载失败提示 */
  function showLoadError(err: unknown): void {
    const e = err as Error
    if (e instanceof ApiError) {
      ElMessage.error(e.message || '加载失败')
    } else {
      ElMessage.error('网络异常，请稍后重试')
    }
  }

  async function refresh(): Promise<void> {
    const cur = ++seq // 使在途 loadMore 的结果作废
    page.value = 1
    list.value = []
    hasMore.value = true
    loading.value = true
    try {
      // BUG-2修复: 不再委托 loadMore（其 loading 门禁会导致刷新被在途请求吞掉），直接请求第一页
      const result = await fn({ page: 1, pageSize: pageSize.value })
      if (cur !== seq) return // 过期响应，丢弃
      list.value = result.list
      total.value = result.total
      hasMore.value = result.hasMore ?? (list.value.length < result.total)
      page.value = 2
    } catch (err) {
      if (cur !== seq) return
      showLoadError(err)
    } finally {
      if (cur === seq) loading.value = false
    }
  }

  async function loadMore(): Promise<void> {
    if (loading.value || !hasMore.value) return
    const cur = ++seq
    loading.value = true
    try {
      const result = await fn({ page: page.value, pageSize: pageSize.value })
      if (cur !== seq) return // 过期响应（期间发生了 refresh），丢弃
      list.value.push(...result.list)
      total.value = result.total
      hasMore.value = result.hasMore ?? (list.value.length < result.total)
      page.value++
    } catch (err) {
      if (cur !== seq) return
      showLoadError(err)
    } finally {
      // 仅当仍是最新请求时才复位 loading（否则 loading 归 refresh/后续请求所有）
      if (cur === seq) loading.value = false
    }
  }

  if (immediate) {
    refresh()
  }

  return { list, total, page, pageSize, hasMore, loading, refresh, loadMore }
}
