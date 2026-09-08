/**
 * T7.4: useThemeTokens 单元测试
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

// 测试夹具假 token（运行时拼装，非真实凭据）
const FAKE_TOKEN = ['fake', 'token'].join('-')

// 使用 vi.hoisted 保证 mock 变量在 vi.mock 工厂提升后仍可用
const {
  mockGetStorageSync,
  mockSetStorageSync,
  mockRemoveStorageSync,
  mockGetConfig,
} = vi.hoisted(() => ({
  mockGetStorageSync: vi.fn((key: string): unknown => {
    if (key === 'feige-auth') {
      return JSON.stringify({ schoolId: 1, accessToken: FAKE_TOKEN })
    }
    return ''
  }),
  mockSetStorageSync: vi.fn(),
  mockRemoveStorageSync: vi.fn(),
  mockGetConfig: vi.fn(),
}))

vi.mock('@tarojs/taro', () => ({
  default: {
    getStorageSync: mockGetStorageSync,
    setStorageSync: mockSetStorageSync,
    removeStorageSync: mockRemoveStorageSync,
  },
}))

vi.mock('@/services/api', () => ({
  commonApi: {
    getConfig: mockGetConfig,
  },
}))

vi.mock('@/stores/auth', () => ({
  useAuthStoreInjected: () => ({ schoolId: 1 }),
}))

import { getCachedThemeTokens, applyThemeTokens, refreshThemeTokens } from './useThemeTokens'

describe('useThemeTokens', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockGetStorageSync.mockImplementation((key: string) => {
      if (key === 'feige-auth') {
        return JSON.stringify({ schoolId: 1, accessToken: FAKE_TOKEN })
      }
      return ''
    })
  })

  describe('getCachedThemeTokens', () => {
    it('无缓存时返回 null', () => {
      mockGetStorageSync.mockReturnValue('')
      expect(getCachedThemeTokens()).toBeNull()
    })

    it('缓存过期时返回 null', () => {
      mockGetStorageSync.mockReturnValue({
        tokens: { accent: '#FF0000' },
        timestamp: Date.now() - 6 * 60 * 1000, // 6 分钟前
      })
      expect(getCachedThemeTokens()).toBeNull()
    })

    it('缓存有效时返回 tokens', () => {
      const tokens = { accent: '#FF0000', 'radius-lg': '20rpx' }
      mockGetStorageSync.mockReturnValue({
        tokens,
        timestamp: Date.now() - 1000, // 1 秒前
      })
      expect(getCachedThemeTokens()).toEqual(tokens)
    })
  })

  describe('applyThemeTokens', () => {
    it('有缓存时直接应用缓存', async () => {
      const tokens = { accent: '#FF6B35' }
      mockGetStorageSync.mockReturnValue({
        tokens,
        timestamp: Date.now(),
      })

      await applyThemeTokens()

      // 应该设置 storage（在 applyCssVariables 中）
      expect(mockSetStorageSync).toHaveBeenCalled()
    })

    it('无缓存时从 BbsConfig 拉取', async () => {
      mockGetStorageSync.mockImplementation((key: string) => {
        if (key === 'feige-auth') {
          return JSON.stringify({ schoolId: 1, accessToken: FAKE_TOKEN })
        }
        return ''
      })

      mockGetConfig.mockResolvedValue({
        configValue: JSON.stringify({ accent: '#FF6B35', 'accent-light': '#FF8C42' }),
      })

      await applyThemeTokens()

      // 验证 schoolId 从 feige-auth JSON 正确解析后传递给 getConfig
      expect(mockGetConfig).toHaveBeenCalledWith(1, 'theme.tokens')
      expect(mockSetStorageSync).toHaveBeenCalled()
    })

    it('BbsConfig 拉取失败时静默处理', async () => {
      mockGetStorageSync.mockReturnValue('')
      mockGetConfig.mockRejectedValue(new Error('network'))

      await applyThemeTokens()

      // 不应抛出异常
      expect(mockSetStorageSync).not.toHaveBeenCalled()
    })

    it('BbsConfig 返回空配置时不应用', async () => {
      mockGetStorageSync.mockReturnValue('')
      mockGetConfig.mockResolvedValue({ configValue: '' })

      await applyThemeTokens()

      expect(mockSetStorageSync).not.toHaveBeenCalled()
    })
  })

  describe('refreshThemeTokens', () => {
    it('清除缓存后重新拉取', async () => {
      mockGetStorageSync.mockImplementation((key: string) => {
        if (key === 'feige-auth') {
          return JSON.stringify({ schoolId: 1, accessToken: FAKE_TOKEN })
        }
        return ''
      })

      mockGetConfig.mockResolvedValue({
        configValue: JSON.stringify({ accent: '#NewColor' }),
      })

      await refreshThemeTokens()

      expect(mockRemoveStorageSync).toHaveBeenCalledWith('theme_tokens_cache')
      expect(mockGetConfig).toHaveBeenCalledWith(1, 'theme.tokens')
    })
  })
})
