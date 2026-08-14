/**
 * useCache composable 单元测试
 * 覆盖 LRU 缓存、TTL 过期、getOrSet、清理
 */
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { useCache } from './useCache'

describe('useCache', () => {
  beforeEach(() => { vi.useFakeTimers() })
  afterEach(() => { vi.useRealTimers() })

  it('get 不存在的 key 应返回 null', () => {
    const { get } = useCache()
    expect(get('missing')).toBeNull()
  })

  it('set + get 应正确存取', () => {
    const { set, get } = useCache()
    set('key1', 'value1')
    expect(get('key1')).toBe('value1')
  })

  it('TTL 过期后 get 应返回 null', () => {
    const { set, get } = useCache({ defaultTTL: 1000 })
    set('key1', 'value1')
    vi.advanceTimersByTime(1001)
    expect(get('key1')).toBeNull()
  })

  it('自定义 TTL 应覆盖默认 TTL', () => {
    const { set, get } = useCache({ defaultTTL: 10000 })
    set('key1', 'value1', 500)
    vi.advanceTimersByTime(501)
    expect(get('key1')).toBeNull()
  })

  it('LRU 淘汰：超过 maxSize 时应淘汰最久未使用的', () => {
    const { set, get, size } = useCache({ maxSize: 3 })
    set('a', 1)
    set('b', 2)
    set('c', 3)
    expect(size.value).toBe(3)
    set('d', 4) // 应淘汰 'a'
    expect(size.value).toBe(3)
    expect(get('a')).toBeNull()
    expect(get('b')).toBe(2)
  })

  it('LRU 更新：get 后再 set 不应淘汰刚访问的', () => {
    const { set, get } = useCache({ maxSize: 3 })
    set('a', 1)
    set('b', 2)
    set('c', 3)
    get('a') // 访问 'a'，移到末尾
    set('d', 4) // 应淘汰 'b'
    expect(get('a')).toBe(1)
    expect(get('b')).toBeNull()
  })

  it('getOrSet 缓存未命中时应执行 fn 并缓存', async () => {
    const fn = vi.fn().mockResolvedValue('computed')
    const { getOrSet, get } = useCache()
    const result = await getOrSet('key1', fn)
    expect(result).toBe('computed')
    expect(fn).toHaveBeenCalledTimes(1)
    expect(get('key1')).toBe('computed')
  })

  it('getOrSet 缓存命中时不应执行 fn', async () => {
    const fn = vi.fn().mockResolvedValue('computed')
    const { set, getOrSet } = useCache()
    set('key1', 'cached')
    const result = await getOrSet('key1', fn)
    expect(result).toBe('cached')
    expect(fn).not.toHaveBeenCalled()
  })

  it('remove 应删除指定缓存', () => {
    const { set, remove, get } = useCache()
    set('key1', 'value1')
    remove('key1')
    expect(get('key1')).toBeNull()
  })

  it('clear 应清空所有缓存', () => {
    const { set, clear, size } = useCache()
    set('a', 1)
    set('b', 2)
    clear()
    expect(size.value).toBe(0)
  })

  it('cleanup 应清理过期缓存', () => {
    const { set, cleanup, size, get } = useCache({ defaultTTL: 1000 })
    set('a', 1)
    set('b', 2)
    vi.advanceTimersByTime(1001)
    cleanup()
    expect(size.value).toBe(0)
    expect(get('a')).toBeNull()
  })

  it('prefix 应用于缓存 key', () => {
    const { set, get } = useCache({ prefix: 'test' })
    set('key1', 'value1')
    expect(get('key1')).toBe('value1')
    // 不同 prefix 互不干扰
    const { get: getOther } = useCache({ prefix: 'other' })
    expect(getOther('key1')).toBeNull()
  })
})
