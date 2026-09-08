/**
 * rsa.ts RSA 加密工具测试
 * 覆盖: getPublicKey, clearPublicKeyCache, rsaEncrypt, 环境检测
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

// Mock @tarojs/taro
const { mockTaro, mockAuthApi, mockJSEncryptInstance, MockJSEncrypt } = vi.hoisted(() => {
  // BUG-3修复: 小程序端走 jsencrypt 真实加密，mock 其实现
  const mockJSEncryptInstance = {
    setPublicKey: vi.fn(),
    encrypt: vi.fn(),
  }
  class MockJSEncrypt {
    constructor() {
      return mockJSEncryptInstance
    }
  }
  return {
    mockTaro: {
      getEnv: vi.fn(() => 'WEB'),
      ENV_TYPE: { WEAPP: 'WEAPP', WEB: 'WEB', ALIPAY: 'ALIPAY', TT: 'TT' },
      request: vi.fn(),
      getStorageSync: vi.fn(() => ''),
    },
    mockAuthApi: {
      getPublicKey: vi.fn(),
    },
    mockJSEncryptInstance,
    MockJSEncrypt,
  }
})

vi.mock('@tarojs/taro', () => ({ default: mockTaro }))

vi.mock('@/services/api', () => ({
  authApi: mockAuthApi,
}))

vi.mock('jsencrypt', () => ({
  JSEncrypt: MockJSEncrypt,
}))

import { getPublicKey, clearPublicKeyCache, rsaEncrypt } from './rsa'

describe('rsa.ts RSA 加密工具', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    clearPublicKeyCache()
    mockAuthApi.getPublicKey.mockResolvedValue('test-public-key-base64')
    mockTaro.getEnv.mockReturnValue('WEB')
  })

  describe('getPublicKey', () => {
    it('应从后端获取公钥', async () => {
      const key = await getPublicKey()
      expect(key).toBe('test-public-key-base64')
      expect(mockAuthApi.getPublicKey).toHaveBeenCalled()
    })

    it('应缓存公钥（同一会话内不重复请求）', async () => {
      await getPublicKey()
      await getPublicKey()
      expect(mockAuthApi.getPublicKey).toHaveBeenCalledTimes(1)
    })

    it('公钥为空时应抛出错误', async () => {
      mockAuthApi.getPublicKey.mockResolvedValueOnce('')
      await expect(getPublicKey()).rejects.toThrow('获取RSA公钥失败')
    })

    it('公钥为 null 应抛出错误', async () => {
      mockAuthApi.getPublicKey.mockResolvedValueOnce(null)
      await expect(getPublicKey()).rejects.toThrow('获取RSA公钥失败')
    })
  })

  describe('clearPublicKeyCache', () => {
    it('清除缓存后应重新请求公钥', async () => {
      await getPublicKey()
      expect(mockAuthApi.getPublicKey).toHaveBeenCalledTimes(1)
      clearPublicKeyCache()
      await getPublicKey()
      expect(mockAuthApi.getPublicKey).toHaveBeenCalledTimes(2)
    })
  })

  describe('rsaEncrypt', () => {
    it('微信小程序环境（无 crypto.subtle）应使用 jsencrypt 真实加密（BUG-3修复，不再降级明文）', async () => {
      mockTaro.getEnv.mockReturnValue('WEAPP')
      // 临时移除 crypto.subtle 模拟非 H5 环境
      const originalSubtle = crypto.subtle
      Object.defineProperty(crypto, 'subtle', { configurable: true, value: undefined })
      mockJSEncryptInstance.encrypt.mockReturnValueOnce('rsa-ciphertext-base64')

      const result = await rsaEncrypt('password123')

      expect(mockJSEncryptInstance.setPublicKey).toHaveBeenCalledWith('test-public-key-base64')
      expect(mockJSEncryptInstance.encrypt).toHaveBeenCalledWith('password123')
      expect(result).toBe('rsa-ciphertext-base64')
      // 恢复
      Object.defineProperty(crypto, 'subtle', { configurable: true, value: originalSubtle })
    })

    it('微信小程序环境 jsencrypt 加密失败（返回 false）应抛出错误', async () => {
      mockTaro.getEnv.mockReturnValue('WEAPP')
      const originalSubtle = crypto.subtle
      Object.defineProperty(crypto, 'subtle', { configurable: true, value: undefined })
      mockJSEncryptInstance.encrypt.mockReturnValueOnce(false)

      await expect(rsaEncrypt('password123')).rejects.toThrow('RSA 加密失败')

      Object.defineProperty(crypto, 'subtle', { configurable: true, value: originalSubtle })
    })

    it('传入 publicKeyBase64 参数应跳过后端获取', async () => {
      // Mock crypto.subtle.importKey 和 encrypt
      const mockImportKey = vi.fn().mockResolvedValue({})
      const mockEncrypt = vi.fn().mockResolvedValue(new ArrayBuffer(256))
      const originalImportKey = crypto.subtle.importKey
      const originalEncrypt = crypto.subtle.encrypt
      crypto.subtle.importKey = mockImportKey
      crypto.subtle.encrypt = mockEncrypt
      const result = await rsaEncrypt('hello', 'dGVzdC1rZXk=') // base64 of "test-key"
      expect(mockAuthApi.getPublicKey).not.toHaveBeenCalled()
      expect(mockImportKey).toHaveBeenCalled()
      expect(mockEncrypt).toHaveBeenCalled()
      expect(typeof result).toBe('string')
      // 恢复
      crypto.subtle.importKey = originalImportKey
      crypto.subtle.encrypt = originalEncrypt
    })

    it('不传 publicKeyBase64 时应从后端获取', async () => {
      // 使用有效的 base64 字符串作为公钥 mock 返回值
      mockAuthApi.getPublicKey.mockResolvedValueOnce('dGVzdC1rZXk=') // base64 of "test-key"
      const mockImportKey = vi.fn().mockResolvedValue({})
      const mockEncrypt = vi.fn().mockResolvedValue(new ArrayBuffer(256))
      const originalImportKey = crypto.subtle.importKey
      const originalEncrypt = crypto.subtle.encrypt
      crypto.subtle.importKey = mockImportKey
      crypto.subtle.encrypt = mockEncrypt
      const result = await rsaEncrypt('hello')
      expect(mockAuthApi.getPublicKey).toHaveBeenCalled()
      expect(mockImportKey).toHaveBeenCalled()
      expect(typeof result).toBe('string')
      // 恢复
      crypto.subtle.importKey = originalImportKey
      crypto.subtle.encrypt = originalEncrypt
    })

    it('crypto.subtle.importKey 失败应抛出错误', async () => {
      const mockImportKey = vi.fn().mockRejectedValue(new Error('Invalid key'))
      const originalImportKey = crypto.subtle.importKey
      crypto.subtle.importKey = mockImportKey
      await expect(rsaEncrypt('hello', 'dGVzdC1rZXk=')).rejects.toThrow()
      // 恢复
      crypto.subtle.importKey = originalImportKey
    })
  })
})
