/**
 * P1-2: 跑腿大厅筛选参数构建（纯函数，供 errand-list 页面与单测复用）
 *
 * 排序取值对齐后端 ErrandOrderService 白名单常量（SORT_LATEST/SORT_PRICE_DESC/SORT_PRICE_ASC），
 * 非法值在前端就回退 latest，避免依赖后端兜底。
 */

export type HallSort = 'latest' | 'price_desc' | 'price_asc'

/** 排序选项（label 为 i18n key，页面用 t() 渲染） */
export const HALL_SORTS: ReadonlyArray<{ value: HallSort; label: string }> = [
  { value: 'latest', label: '最新' },
  { value: 'price_desc', label: '金额最高' },
  { value: 'price_asc', label: '金额最低' },
] as const

/** 分类选项（orderKind 为后端自由字符串，'' 表示全部） */
export const HALL_KINDS: ReadonlyArray<{ value: string; label: string }> = [
  { value: '', label: '全部' },
  { value: '帮买', label: '帮买' },
  { value: '帮送', label: '帮送' },
  { value: '代取', label: '代取' },
  { value: '其他', label: '其他' },
] as const

export interface HallFilterState {
  orderKind: string
  sort: HallSort
  minCost: string
  maxCost: string
}

export const DEFAULT_HALL_FILTERS: HallFilterState = {
  orderKind: '',
  sort: 'latest',
  minCost: '',
  maxCost: '',
}

/** 白名单校验：非法排序值回退 latest */
export function normalizeHallSort(sort: string | null | undefined): HallSort {
  return sort === 'price_desc' || sort === 'price_asc' ? sort : 'latest'
}

/** 解析金额输入：非数字/负数返回 undefined（不过滤） */
export function parseCostInput(input: string): number | undefined {
  const trimmed = (input ?? '').trim()
  if (!trimmed) return undefined
  const n = Number(trimmed)
  if (!Number.isFinite(n) || n < 0) return undefined
  return n
}

export interface HallListParams {
  page: number
  pageSize: number
  schoolId: number
  filters: HallFilterState
}

/**
 * 组装 list 接口 query：空分类/非法金额不过滤，排序仅在非 latest 时携带
 */
export function buildHallListParams(params: HallListParams): Record<string, string | number | undefined> {
  const { page, pageSize, schoolId, filters } = params
  const minCost = parseCostInput(filters.minCost)
  const maxCost = parseCostInput(filters.maxCost)
  return {
    page,
    pageSize,
    schoolId,
    orderKind: filters.orderKind || undefined,
    sort: normalizeHallSort(filters.sort) === 'latest' ? undefined : normalizeHallSort(filters.sort),
    minCost,
    maxCost,
  }
}

/** 分享卡片标题：带订单摘要（金额优先展示） */
export function buildHallShareTitle(sample?: { orderTitle?: string; orderCost?: number } | null): string {
  if (!sample || !sample.orderTitle) return '肥哥校园 · 跑腿大厅，闲置跑腿赚零花'
  const cost = typeof sample.orderCost === 'number' && sample.orderCost > 0 ? ` ¥${sample.orderCost}` : ''
  const title = sample.orderTitle.length > 20 ? `${sample.orderTitle.slice(0, 20)}…` : sample.orderTitle
  return `【跑腿】${title}${cost}`
}
