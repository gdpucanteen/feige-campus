export interface FinancePage<T> {
  list?: T[]
  records?: T[]
  hasMore?: boolean
  total?: number
  page?: number
  pageSize?: number
}

const MAX_SAFE_CENTS = BigInt(Number.MAX_SAFE_INTEGER)

export function toCents(value: number | string | undefined): number {
  const raw = String(value ?? '').trim()
  const match = /^(-?)(\d+)(?:\.(\d+))?$/.exec(raw)
  if (!match) return 0

  const [, sign, whole, fraction = ''] = match
  let cents = BigInt(whole) * 100n + BigInt((fraction + '00').slice(0, 2))
  if (fraction.length > 2 && fraction.charCodeAt(2) >= 53) cents += 1n
  if (cents > MAX_SAFE_CENTS) return 0

  return Number(sign === '-' ? -cents : cents)
}

export function formatPrice(value: number | string | undefined): string {
  return formatCents(toCents(value))
}

export function formatCents(cents: number): string {
  if (!Number.isSafeInteger(cents)) return '0.00'
  const sign = cents < 0 ? '-' : ''
  const absolute = Math.abs(cents)
  return `${sign}${Math.floor(absolute / 100)}.${String(absolute % 100).padStart(2, '0')}`
}

export function normalizeFinancePage<T>(
  value: FinancePage<T> | T[] | null | undefined,
  fallbackPage: number,
): { list: T[]; hasMore: boolean } {
  if (Array.isArray(value)) return { list: value, hasMore: false }

  const list = value?.list ?? value?.records ?? []
  const currentPage = value?.page ?? fallbackPage
  const pageSize = value?.pageSize ?? 10
  const hasMore = value?.hasMore ?? (value?.total !== undefined
    ? currentPage * pageSize < value.total
    : list.length >= pageSize)

  return { list, hasMore }
}
