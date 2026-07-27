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
      if (e instanceof ApiError) {
        ElMessage.error(e.message || '加载失败')
      } else {
        ElMessage.error('网络异常，请稍后重试')
      }
    } finally {
      loading.value = false
    }
  }

  if (immediate) {
    refresh()
  }

  return { list, total, page, pageSize, hasMore, loading, refresh, loadMore }
}
