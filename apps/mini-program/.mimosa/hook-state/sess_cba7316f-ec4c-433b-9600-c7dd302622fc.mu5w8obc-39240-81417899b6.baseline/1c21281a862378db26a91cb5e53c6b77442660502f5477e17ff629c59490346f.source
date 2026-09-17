/**
 * useContentModeration composable 单元测试
 * 覆盖敏感词检测、多类型违规、帖子审核
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

// 使用 vi.doMock 避免 vi.resetModules 清除 mock 导致真实模块加载
beforeEach(() => {
  vi.resetModules()
  vi.doMock('@/services/api/sensitiveWord', () => ({
    sensitiveWordApi: {
      getEnabledWords: vi.fn().mockRejectedValue(new Error('network not available in test')),
    },
  }))
})

async function loadModule() {
  return import('./useContentModeration')
}

describe('useContentModeration', () => {
  let useContentModeration: typeof import('./useContentModeration')['useContentModeration']

  beforeEach(async () => {
    const mod = await loadModule()
    useContentModeration = mod.useContentModeration
  })

  // 获取当前的 moderate 和 moderatePost
  const getFns = () => {
    const { moderate, moderatePost } = useContentModeration()
    return { moderate, moderatePost }
  }

  it('空文本应通过', () => {
    const { moderate } = getFns()
    const result = moderate('')
    expect(result.passed).toBe(true)
    expect(result.violations).toHaveLength(0)
  })

  it('纯空格文本应通过', () => {
    const { moderate } = getFns()
    const result = moderate('   ')
    expect(result.passed).toBe(true)
  })

  it('正常文本应通过', () => {
    const { moderate } = getFns()
    const result = moderate('这是一个正常的帖子内容')
    expect(result.passed).toBe(true)
    expect(result.violations).toHaveLength(0)
  })

  it('检测到色情敏感词应不通过', () => {
    const { moderate } = getFns()
    const result = moderate('这里有色情内容')
    expect(result.passed).toBe(false)
    expect(result.violations.length).toBeGreaterThan(0)
    expect(result.violations[0].type).toBe('adult')
  })

  it('检测到政治敏感词应不通过', () => {
    const { moderate } = getFns()
    const result = moderate('反动言论')
    expect(result.passed).toBe(false)
    expect(result.violations[0].type).toBe('political')
  })

  it('检测到暴力敏感词应不通过', () => {
    const { moderate } = getFns()
    const result = moderate('炸弹制作方法')
    expect(result.passed).toBe(false)
    expect(result.violations[0].type).toBe('violence')
  })

  it('检测到广告敏感词应不通过', () => {
    const { moderate } = getFns()
    const result = moderate('加微信好友')
    expect(result.passed).toBe(false)
    expect(result.violations[0].type).toBe('spam')
  })

  it('检测到隐私敏感词应不通过', () => {
    const { moderate } = getFns()
    const result = moderate('我的身份证号是123')
    expect(result.passed).toBe(false)
    expect(result.violations[0].type).toBe('privacy')
  })

  it('多个敏感词应全部检测到', () => {
    const { moderate } = getFns()
    const result = moderate('色情加微信炸弹')
    expect(result.passed).toBe(false)
    expect(result.violations.length).toBeGreaterThanOrEqual(3)
  })

  it('warning 应包含违规类型标签', () => {
    const { moderate } = getFns()
    const result = moderate('色情内容')
    expect(result.warning).toContain('色情')
  })

  it('warning 应包含匹配到的敏感词', () => {
    const { moderate } = getFns()
    const result = moderate('色情')
    expect(result.warning).toContain('色情')
  })

  it('moderatePost 应合并标题、内容、标签', () => {
    const { moderatePost } = getFns()
    const result = moderatePost('正常标题', '色情内容', '标签1')
    expect(result.passed).toBe(false)
  })

  it('moderatePost 无标签时也应正常工作', () => {
    const { moderatePost } = getFns()
    const result = moderatePost('正常标题', '正常内容')
    expect(result.passed).toBe(true)
  })

  it('moderatePost 全空时应通过', () => {
    const { moderatePost } = getFns()
    const result = moderatePost('', '', '')
    expect(result.passed).toBe(true)
  })
})
