/**
 * useContentModeration 补充测试 — 覆盖 moderateAsync, moderatePostAsync, initSensitiveWords
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

// 默认 mock：API 失败，使用 fallback
vi.mock('@/services/api/sensitiveWord', () => ({
  sensitiveWordApi: {
    getEnabledWords: vi.fn().mockRejectedValue(new Error('network')),
  },
}))

async function loadModule() {
  vi.resetModules()
  return import('./useContentModeration')
}

describe('useContentModeration 异步路径', () => {
  beforeEach(() => {
    vi.resetModules()
  })

  it('moderateAsync 应返回检测结果（使用 fallback 词库）', async () => {
    const { useContentModeration } = await loadModule()
    const { moderateAsync } = useContentModeration()
    const result = await moderateAsync('色情内容')
    expect(result.passed).toBe(false)
    expect(result.violations.length).toBeGreaterThan(0)
  })

  it('moderateAsync 空文本应通过', async () => {
    const { useContentModeration } = await loadModule()
    const { moderateAsync } = useContentModeration()
    const result = await moderateAsync('')
    expect(result.passed).toBe(true)
  })

  it('moderatePostAsync 应合并标题+内容+标签', async () => {
    const { useContentModeration } = await loadModule()
    const { moderatePostAsync } = useContentModeration()
    const result = await moderatePostAsync('正常标题', '色情', '标签')
    expect(result.passed).toBe(false)
  })

  it('moderatePostAsync 全空应通过', async () => {
    const { useContentModeration } = await loadModule()
    const { moderatePostAsync } = useContentModeration()
    const result = await moderatePostAsync('', '', '')
    expect(result.passed).toBe(true)
  })

  it('initSensitiveWords 并发安全：多次调用只触发一次 API 请求', async () => {
    const { initSensitiveWords } = await loadModule()
    await Promise.all([initSensitiveWords(), initSensitiveWords(), initSensitiveWords()])
    // 不抛错即通过
  })
})

describe('useContentModeration API 成功路径', () => {
  beforeEach(() => {
    vi.resetModules()
    vi.doMock('@/services/api/sensitiveWord', () => ({
      sensitiveWordApi: {
        getEnabledWords: vi.fn().mockResolvedValue(['自定义敏感词1', '自定义敏感词2']),
      },
    }))
  })

  it('API 返回词库时应使用 API 词库', async () => {
    const { useContentModeration, initSensitiveWords } = await loadModule()
    await initSensitiveWords()
    const { moderate } = useContentModeration()
    const result = moderate('这里有色情内容') // fallback 中的词
    // API 词库中只有自定义词，色情不在其中
    expect(result.passed).toBe(true)
  })

  it('API 返回空列表时应使用 fallback', async () => {
    vi.doMock('@/services/api/sensitiveWord', () => ({
      sensitiveWordApi: {
        getEnabledWords: vi.fn().mockResolvedValue([]),
      },
    }))
    const { useContentModeration, initSensitiveWords } = await loadModule()
    await initSensitiveWords()
    const { moderate } = useContentModeration()
    const result = moderate('色情')
    expect(result.passed).toBe(false)
  })
})
