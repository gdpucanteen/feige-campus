/**
 * 前端缓存策略 composable — LRU 缓存 + TTL 过期
 * 适用于：首页帖子列表、热门话题、用户信息等不频繁变化的数据
 */
import { ref, type Ref } from 'vue'

interface CacheEntry<T> {
  data: T
  expireAt: number
  timestamp: number
}

export interface UseCacheOptions {
  /** 默认 TTL（毫秒），默认 5 分钟 */
  defaultTTL?: number
  /** 最大缓存条目数，默认 50 */
  maxSize?: number
  /** 前缀，用于隔离不同模块的缓存 */
  prefix?: string
}

export function useCache<T = unknown>(options: UseCacheOptions = {}) {
  const { defaultTTL = 5 * 60 * 1000, maxSize = 50, prefix = 'cache' } = options
  const cache = new Map<string, CacheEntry<T>>()
  const size: Ref<number> = ref(0)

  const key = (k: string) => `${prefix}:${k}`

  /** 获取缓存 */
  const get = (k: string): T | null => {
    const fullKey = key(k)
    const entry = cache.get(fullKey)
    if (!entry) return null
    if (Date.now() > entry.expireAt) {
      cache.delete(fullKey)
      size.value = cache.size
      return null
    }
    // LRU: 移到末尾（最近使用）
    cache.delete(fullKey)
    cache.set(fullKey, entry)
    return entry.data
  }

  /** 设置缓存 */
  const set = (k: string, data: T, ttl?: number): void => {
    const fullKey = key(k)
    // 如果已存在，先删除（更新位置）
    if (cache.has(fullKey)) cache.delete(fullKey)

    // 超出最大容量时删除最老的条目（LRU 淘汰）
    while (cache.size >= maxSize) {
      const oldestKey = cache.keys().next().value
      if (oldestKey) cache.delete(oldestKey)
    }

    cache.set(fullKey, {
      data,
      expireAt: Date.now() + (ttl ?? defaultTTL),
      timestamp: Date.now(),
    })
    size.value = cache.size
  }

  /** 获取或设置 — 如果缓存存在则返回，否则执行 fn 并缓存 */
  const getOrSet = async (k: string, fn: () => Promise<T>, ttl?: number): Promise<T> => {
    const cached = get(k)
    if (cached !== null) return cached
    const data = await fn()
    set(k, data, ttl)
    return data
  }

  /** 删除指定缓存 */
  const remove = (k: string): void => {
    cache.delete(key(k))
    size.value = cache.size
  }

  /** 清空所有缓存 */
  const clear = (): void => {
    cache.clear()
    size.value = 0
  }

  /** 清理过期缓存 */
  const cleanup = (): void => {
    const now = Date.now()
    for (const [k, entry] of cache.entries()) {
      if (now > entry.expireAt) cache.delete(k)
    }
    size.value = cache.size
  }

  return { get, set, getOrSet, remove, clear, cleanup, size }
}
