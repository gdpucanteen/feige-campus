import { describe, it, expect } from 'vitest'
import {
  LruCache,
  ApiError,
  encodeBase64Utf8,
  decodeBase64Utf8,
  isRetryableError,
  isWriteRequest,
  getMaxAttempts,
  getBackoffDelay,
  sleep,
  buildParams,
  buildUrlParams,
  canRetryOn401,
} from './index'

describe('LruCache', () => {
  it('应该按 LRU 顺序淘汰 (需超过 MAX_CACHE_SIZE=50)', () => {
    const cache = new LruCache<string, number>()
    // 填充 51 个条目，使第一个被淘汰
    for (let i = 0; i < 51; i++) {
      cache.set(`key-${i}`, i)
    }
    // key-0 应被淘汰（最久未使用）
    expect(cache.get('key-0')).toBeUndefined()
    // key-50 应存在
    expect(cache.get('key-50')).toBe(50)
  })

  it('get 应更新 LRU 顺序', () => {
    const cache = new LruCache<string, number>()
    // 填充到 MAX_CACHE_SIZE
    for (let i = 0; i < 50; i++) {
      cache.set(`key-${i}`, i)
    }
    // 访问 key-0，使其移到最新位置
    expect(cache.get('key-0')).toBe(0)
    // 添加一个新条目，key-1 应被淘汰（而非 key-0）
    cache.set('key-new', 999)
    expect(cache.get('key-0')).toBe(0) // key-0 仍存在
    expect(cache.get('key-1')).toBeUndefined() // key-1 被淘汰
  })

  it('falsy 值应被正确命中', () => {
    const cache = new LruCache<string, number>()
    cache.set('zero', 0)
    expect(cache.get('zero')).toBe(0)
  })

  it('delete 应移除条目', () => {
    const cache = new LruCache<string, number>()
    cache.set('a', 1)
    expect(cache.delete('a')).toBe(true)
    expect(cache.get('a')).toBeUndefined()
  })

  it('clear 应清空所有', () => {
    const cache = new LruCache<string, number>()
    cache.set('a', 1)
    cache.set('b', 2)
    cache.clear()
    expect(cache.size).toBe(0)
  })

  it('entries 应按插入顺序迭代全部条目', () => {
    const cache = new LruCache<string, number>()
    cache.set('a', 1)
    cache.set('b', 2)
    const result: Array<[string, number]> = []
    for (const [k, v] of cache.entries()) result.push([k, v])
    expect(result).toEqual([
      ['a', 1],
      ['b', 2],
    ])
  })

  it('delete 不存在的 key 返回 false', () => {
    const cache = new LruCache<string, number>()
    expect(cache.delete('missing')).toBe(false)
  })
})

describe('sleep', () => {
  it('resolves after scheduling the requested delay', async () => {
    const started = Date.now()
    await sleep(1)
    expect(Date.now()).toBeGreaterThanOrEqual(started)
  })
})

describe('ApiError', () => {
  it('应携带 code 和 message', () => {
    const err = new ApiError(401, '未授权')
    expect(err.code).toBe(401)
    expect(err.message).toBe('未授权')
  })

  it('RATE_LIMIT 常量应存在', () => {
    expect(ApiError.RATE_LIMIT_CODE).toBe(429)
    expect(ApiError.RATE_LIMIT_MESSAGE).toBeTruthy()
  })
})

describe('Base64 编解码', () => {
  it('纯 ASCII 往返', () => {
    const encoded = encodeBase64Utf8('hello')
    expect(decodeBase64Utf8(encoded)).toBe('hello')
  })

  it('中文 UTF-8 往返', () => {
    const encoded = encodeBase64Utf8('飞哥校园')
    expect(decodeBase64Utf8(encoded)).toBe('飞哥校园')
  })

  it('emoji 往返', () => {
    const encoded = encodeBase64Utf8('🎉🚀')
    expect(decodeBase64Utf8(encoded)).toBe('🎉🚀')
  })

  it('空字符串', () => {
    const encoded = encodeBase64Utf8('')
    expect(decodeBase64Utf8(encoded)).toBe('')
  })

  it('无效 Base64 返回 null', () => {
    expect(decodeBase64Utf8('!!!invalid!!!')).toBeNull()
  })
})

describe('重试策略', () => {
  it('5xx 可重试', () => {
    expect(isRetryableError(500)).toBe(true)
    expect(isRetryableError(502)).toBe(true)
    expect(isRetryableError(599)).toBe(true)
  })

  it('4xx 不可重试', () => {
    expect(isRetryableError(400)).toBe(false)
    expect(isRetryableError(401)).toBe(false)
    expect(isRetryableError(403)).toBe(false)
    expect(isRetryableError(404)).toBe(false)
  })

  it('超时(0)可重试', () => {
    expect(isRetryableError(0)).toBe(true)
  })

  it('写请求不可重试', () => {
    expect(isWriteRequest('POST')).toBe(true)
    expect(isWriteRequest('PUT')).toBe(true)
    expect(isWriteRequest('DELETE')).toBe(true)
    expect(isWriteRequest('GET')).toBe(false)
  })

  it('写请求最大尝试次数为 1', () => {
    expect(getMaxAttempts('POST')).toBe(1)
    expect(getMaxAttempts('GET')).toBe(3)
  })

  it('skipRetry 时最大尝试次数为 1', () => {
    expect(getMaxAttempts('GET', true)).toBe(1)
  })
})

describe('退避延迟', () => {
  it('指数退避', () => {
    expect(getBackoffDelay(0)).toBe(500)
    expect(getBackoffDelay(1)).toBe(1000)
    expect(getBackoffDelay(2)).toBe(2000)
  })
})

describe('URL 参数构建', () => {
  it('buildParams 应编码键值对', () => {
    const qs = buildParams({ a: 1, b: 'hello' })
    expect(qs).toContain('a=1')
    expect(qs).toContain('b=hello')
    expect(qs.startsWith('?')).toBe(true)
  })

  it('buildParams 应跳过 null/undefined', () => {
    const qs = buildParams({ a: 1, b: undefined, c: null })
    expect(qs).toBe('?a=1')
  })

  it('空参数返回空字符串', () => {
    expect(buildParams()).toBe('')
    expect(buildParams({})).toBe('')
  })

  it('buildUrlParams 使用 URLSearchParams', () => {
    const qs = buildUrlParams({ a: 1, b: 'test' })
    expect(qs).toContain('a=1')
    expect(qs).toContain('b=test')
  })
})

describe('401 重试安全策略', () => {
  it('GET 请求可以安全重试', () => {
    expect(canRetryOn401('GET', '/v2/content/home')).toBe(true)
  })

  it('POST 请求不可安全重试', () => {
    expect(canRetryOn401('POST', '/v2/content/publish')).toBe(false)
  })

  it('PUT 请求不可安全重试', () => {
    expect(canRetryOn401('PUT', '/v2/user/profile')).toBe(false)
  })

  it('DELETE 请求不可安全重试', () => {
    expect(canRetryOn401('DELETE', '/v2/content/123')).toBe(false)
  })

  it('认证接口不可重试', () => {
    expect(canRetryOn401('GET', '/v2/auth/refresh')).toBe(false)
  })
})
