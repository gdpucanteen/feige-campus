/**
 * P1-2: 跑腿大厅筛选参数构建 单元测试
 */
import { describe, it, expect } from 'vitest'
import {
  HALL_SORTS,
  HALL_KINDS,
  DEFAULT_HALL_FILTERS,
  normalizeHallSort,
  parseCostInput,
  buildHallListParams,
  buildHallShareTitle,
} from './filters'

describe('normalizeHallSort', () => {
  it('应放行白名单取值', () => {
    expect(normalizeHallSort('latest')).toBe('latest')
    expect(normalizeHallSort('price_desc')).toBe('price_desc')
    expect(normalizeHallSort('price_asc')).toBe('price_asc')
  })

  it('非法/null/空值应回退 latest（与后端白名单兜底一致）', () => {
    expect(normalizeHallSort('DROP TABLE')).toBe('latest')
    expect(normalizeHallSort('')).toBe('latest')
    expect(normalizeHallSort(null)).toBe('latest')
    expect(normalizeHallSort(undefined)).toBe('latest')
  })
})

describe('parseCostInput', () => {
  it('空串/空白应返回 undefined（不过滤）', () => {
    expect(parseCostInput('')).toBeUndefined()
    expect(parseCostInput('  ')).toBeUndefined()
  })
  it('合法数字应解析为数值', () => {
    expect(parseCostInput('3.5')).toBe(3.5)
    expect(parseCostInput('0')).toBe(0)
  })
  it('非数字/负数应返回 undefined', () => {
    expect(parseCostInput('abc')).toBeUndefined()
    expect(parseCostInput('-1')).toBeUndefined()
  })
})

describe('buildHallListParams', () => {
  it('默认筛选（全部/最新/无区间）不应携带 orderKind/sort/金额参数', () => {
    const params = buildHallListParams({ page: 1, pageSize: 10, schoolId: 1, filters: { ...DEFAULT_HALL_FILTERS } })
    expect(params).toEqual({
      page: 1,
      pageSize: 10,
      schoolId: 1,
      orderKind: undefined,
      sort: undefined,
      minCost: undefined,
      maxCost: undefined,
    })
  })

  it('分类与排序应正确透传', () => {
    const params = buildHallListParams({
      page: 2,
      pageSize: 10,
      schoolId: 1,
      filters: { orderKind: '代取', sort: 'price_desc', minCost: '', maxCost: '' },
    })
    expect(params.orderKind).toBe('代取')
    expect(params.sort).toBe('price_desc')
  })

  it('金额区间应解析并透传，非法输入不过滤', () => {
    const params = buildHallListParams({
      page: 1,
      pageSize: 10,
      schoolId: 1,
      filters: { orderKind: '', sort: 'latest', minCost: '2', maxCost: '8.8' },
    })
    expect(params.minCost).toBe(2)
    expect(params.maxCost).toBe(8.8)
    expect(params.sort).toBeUndefined()

    const bad = buildHallListParams({
      page: 1,
      pageSize: 10,
      schoolId: 1,
      filters: { orderKind: '', sort: 'latest', minCost: 'abc', maxCost: '-3' },
    })
    expect(bad.minCost).toBeUndefined()
    expect(bad.maxCost).toBeUndefined()
  })
})

describe('buildHallShareTitle', () => {
  it('无数据应返回大厅兜底标题', () => {
    expect(buildHallShareTitle(null)).toBe('肥哥校园 · 跑腿大厅，闲置跑腿赚零花')
    expect(buildHallShareTitle({})).toBe('肥哥校园 · 跑腿大厅，闲置跑腿赚零花')
  })
  it('应带订单摘要与金额', () => {
    expect(buildHallShareTitle({ orderTitle: '代取快递', orderCost: 5 })).toBe('【跑腿】代取快递 ¥5')
  })
  it('超长标题应截断到20字', () => {
    const title = buildHallShareTitle({ orderTitle: '长'.repeat(30), orderCost: 1 })
    expect(title).toBe(`【跑腿】${'长'.repeat(20)}… ¥1`)
  })
})

describe('选项常量', () => {
  it('排序选项应与后端白名单对齐', () => {
    expect(HALL_SORTS.map((s) => s.value)).toEqual(['latest', 'price_desc', 'price_asc'])
  })
  it('分类选项应含全部', () => {
    expect(HALL_KINDS[0]).toEqual({ value: '', label: '全部' })
  })
})
