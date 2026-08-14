/**
 * 分页 composable — 可复用分页逻辑 + 加载状态 + 防抖
 * 适用于任何需要分页加载的列表页面
 */
import { ref, type Ref } from 'vue'

export interface PaginationOptions<T> {
  /** 获取数据的函数，接收 page 和 pageSize 参数 */
  fetchFn: (page: number, pageSize: number) => Promise<{ list: T[]; hasMore: boolean; total?: number }>
  /** 每页条数，默认 10 */
  pageSize?: number
  /** 初始页码，默认 1 */
  initialPage?: number
}

export function usePagination<T>(options: PaginationOptions<T>) {
  const list: Ref<T[]> = ref([])
  const loading = ref(false)
  const loadingMore = ref(false)
  const page = ref(options.initialPage ?? 1)
  const hasMore = ref(true)
  const total = ref(0)
  const error = ref<string | null>(null)

  const pageSize = options.pageSize ?? 10

  /** 加载第一页（重置） */
  const loadFirst = async () => {
    loading.value = true
    error.value = null
    page.value = 1
    try {
      const res = await options.fetchFn(1, pageSize)
      list.value = res.list
      hasMore.value = res.hasMore
      total.value = res.total ?? res.list.length
    } catch (e) {
      error.value = e instanceof Error ? e.message : String(e)
      list.value = []
    } finally {
      loading.value = false
    }
  }

  /** 加载下一页 */
  const loadMore = async () => {
    if (loadingMore.value || loading.value || !hasMore.value) return
    loadingMore.value = true
    try {
      const nextPage = page.value + 1
      const res = await options.fetchFn(nextPage, pageSize)
      list.value = [...list.value, ...res.list]
      hasMore.value = res.hasMore
      page.value = nextPage
      if (res.total !== undefined) total.value = res.total
    } catch (e) {
      error.value = e instanceof Error ? e.message : String(e)
    } finally {
      loadingMore.value = false
    }
  }

  /** 刷新当前页（保持页码不变，重新加载所有数据） */
  const refresh = async () => {
    await loadFirst()
  }

  /** 重置到初始状态 */
  const reset = () => {
    list.value = []
    page.value = options.initialPage ?? 1
    hasMore.value = true
    total.value = 0
    error.value = null
  }

  return {
    list,
    loading,
    loadingMore,
    page,
    hasMore,
    total,
    error,
    pageSize,
    loadFirst,
    loadMore,
    refresh,
    reset,
  }
}
