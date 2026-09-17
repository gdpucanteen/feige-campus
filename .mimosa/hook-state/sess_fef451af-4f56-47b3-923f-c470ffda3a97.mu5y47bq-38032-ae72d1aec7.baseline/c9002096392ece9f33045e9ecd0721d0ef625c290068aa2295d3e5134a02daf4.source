import { describe, expect, it } from 'vitest'
import {
  formatCents,
  formatPrice,
  normalizeFinancePage,
  toCents,
} from './finance-detail.utils'

describe('finance detail helpers', () => {
  it('rounds decimal monetary values using cents without floating-point drift', () => {
    expect(toCents('19.995')).toBe(2000)
    expect(toCents('0.005')).toBe(1)
    expect(formatPrice('19.995')).toBe('20.00')
    expect(formatCents(2000)).toBe('20.00')
  })

  it('returns zero for malformed or unsafe monetary values', () => {
    expect(toCents('')).toBe(0)
    expect(toCents('not-a-number')).toBe(0)
    expect(toCents('90071992547409.92')).toBe(0)
  })

  it('uses the server hasMore value and accepts the standard list response', () => {
    const records = [{ id: 'trade-1' }]

    expect(normalizeFinancePage({
      list: records,
      page: 1,
      pageSize: 10,
      total: 100,
      hasMore: false,
    }, 1)).toEqual({ list: records, hasMore: false })
  })

  it('supports legacy records pages and derives hasMore when the server omits it', () => {
    const records = [{ id: 'trade-1' }, { id: 'trade-2' }]

    expect(normalizeFinancePage({ records, page: 2, pageSize: 2, total: 5 }, 1))
      .toEqual({ list: records, hasMore: true })
  })
})
