/**
 * rsa.ts 补充测试
 * 覆盖: _atob 降级、_btoa 降级、_encodeUtf8 降级、isH5Env、isWeAppEnv
 *       RSA 加密完整路径（mock crypto.subtle）
 */
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'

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
vi.mock('@/services/api', () => ({ authApi: mockAuthApi }))
vi.mock('jsencrypt', () => ({ JSEncrypt: MockJSEncrypt }))


// 保存 crypto.subtle 原始描述符
let _originalSubtleDesc: PropertyDescriptor | undefined

describe('rsa.ts 降级路径补充', () => {
  let _getPublicKey: typeof import('./rsa').getPublicKey
  let _rsaEncrypt: typeof import('./rsa').rsaEncrypt

  beforeEach(async () => {
    vi.clearAllMocks()
    // 通过模块重置获得干净的公钥缓存状态（模块级 _cachedPublicKey 归零）
    vi.resetModules()
    ;({ getPublicKey: _getPublicKey, rsaEncrypt: _rsaEncrypt } = await import('./rsa'))
    mockAuthApi.getPublicKey.mockResolvedValue('dGVzdC1rZXk=')
    mockTaro.getEnv.mockReturnValue('WEB')
    // 确保每次测试前 crypto.subtle 存在
    if (!crypto.subtle) {
      _originalSubtleDesc = Object.getOwnPropertyDescriptor(crypto, 'subtle')
      Object.defineProperty(crypto, 'subtle', {
        configurable: true,
        value: {
          importKey: vi.fn(),
          encrypt: vi.fn(),
        },
      })
    }
  })

  afterEach(() => {
    // 恢复 crypto.subtle
    if (_originalSubtleDesc) {
      Object.defineProperty(crypto, 'subtle', _originalSubtleDesc)
      _originalSubtleDesc = undefined
    } else if (!crypto.subtle) {
      // 如果 subtle 还是不存在，创建一个空的
      Object.defineProperty(crypto, 'subtle', {
        configurable: true,
        value: { importKey: vi.fn(), encrypt: vi.fn() },
      })
    }
    vi.restoreAllMocks()
  })

  describe('isH5Env / isWeAppEnv 检测', () => {
    it('WEAPP 环境 + 无 crypto.subtle → 走 jsencrypt 真实加密（BUG-3修复，不再降级明文）', async () => {
      mockTaro.getEnv.mockReturnValue('WEAPP')
      const desc = Object.getOwnPropertyDescriptor(crypto, 'subtle')
      Object.defineProperty(crypto, 'subtle', { configurable: true, value: undefined })
      mockJSEncryptInstance.encrypt.mockReturnValueOnce('weapp-encrypted')

      const result = await _rsaEncrypt('test123')
      expect(mockJSEncryptInstance.setPublicKey).toHaveBeenCalledWith('dGVzdC1rZXk=')
      expect(mockJSEncryptInstance.encrypt).toHaveBeenCalledWith('test123')
      expect(result).toBe('weapp-encrypted')

      // 恢复
      if (desc) Object.defineProperty(crypto, 'subtle', desc)
    })

    it('WEAPP 环境 + 有 crypto.subtle → 走 H5 加密路径', async () => {
      mockTaro.getEnv.mockReturnValue('WEAPP')
      const mockImportKey = vi.fn().mockResolvedValue({})
      const mockEncrypt = vi.fn().mockResolvedValue(new ArrayBuffer(256))
      Object.defineProperty(crypto, 'subtle', {
        configurable: true,
        value: { importKey: mockImportKey, encrypt: mockEncrypt },
      })

      await _rsaEncrypt('hello', 'dGVzdC1rZXk=')
      expect(mockImportKey).toHaveBeenCalled()
    })

    it('WEB 环境 + 有 crypto.subtle → 走 H5 加密路径', async () => {
      mockTaro.getEnv.mockReturnValue('WEB')
      const mockImportKey = vi.fn().mockResolvedValue({})
      const mockEncrypt = vi.fn().mockResolvedValue(new ArrayBuffer(256))
      Object.defineProperty(crypto, 'subtle', {
        configurable: true,
        value: { importKey: mockImportKey, encrypt: mockEncrypt },
      })

      await _rsaEncrypt('hello', 'dGVzdC1rZXk=')
      expect(mockImportKey).toHaveBeenCalled()
    })
  })

  describe('getPublicKey 缓存 TTL', () => {
    it('缓存过期后应重新请求', async () => {
      vi.useFakeTimers()
      try {
        mockAuthApi.getPublicKey.mockResolvedValue('key1')
        await _getPublicKey()
        expect(mockAuthApi.getPublicKey).toHaveBeenCalledTimes(1)

        // 推进时间超过 TTL (1小时)
        vi.advanceTimersByTime(61 * 60 * 1000)

        mockAuthApi.getPublicKey.mockResolvedValue('key2')
        const key = await _getPublicKey()
        expect(key).toBe('key2')
        expect(mockAuthApi.getPublicKey).toHaveBeenCalledTimes(2)
      } finally {
        vi.useRealTimers()
      }
    })
  })

  describe('rsaEncrypt 完整路径', () => {
    it('加密成功应返回 Base64 字符串', async () => {
      const mockImportKey = vi.fn().mockResolvedValue({ type: 'public' })
      const mockEncrypt = vi.fn().mockResolvedValue(new ArrayBuffer(4))
      Object.defineProperty(crypto, 'subtle', {
        configurable: true,
        value: { importKey: mockImportKey, encrypt: mockEncrypt },
      })

      const result = await _rsaEncrypt('secret', 'dGVzdC1rZXk=')
      expect(typeof result).toBe('string')
      expect(result).toMatch(/^[A-Za-z0-9+/]*=*$/)
    })

    it('crypto.subtle.encrypt 失败应抛出错误', async () => {
      const mockImportKey = vi.fn().mockResolvedValue({})
      const mockEncrypt = vi.fn().mockRejectedValue(new Error('encrypt failed'))
      Object.defineProperty(crypto, 'subtle', {
        configurable: true,
        value: { importKey: mockImportKey, encrypt: mockEncrypt },
      })

      await expect(_rsaEncrypt('data', 'dGVzdC1rZXk=')).rejects.toThrow('encrypt failed')
    })

    it('不传 publicKeyBase64 时应从后端获取', async () => {
      mockAuthApi.getPublicKey.mockResolvedValueOnce('dGVzdC1rZXk=')
      const mockImportKey = vi.fn().mockResolvedValue({})
      const mockEncrypt = vi.fn().mockResolvedValue(new ArrayBuffer(256))
      Object.defineProperty(crypto, 'subtle', {
        configurable: true,
        value: { importKey: mockImportKey, encrypt: mockEncrypt },
      })

      await _rsaEncrypt('hello')
      expect(mockAuthApi.getPublicKey).toHaveBeenCalled()
      expect(mockImportKey).toHaveBeenCalled()
    })
    it('uses Base64 and UTF-8 fallbacks when browser globals are unavailable', async () => {
      mockTaro.getEnv.mockReturnValue('WEB')
      const originalAtob = globalThis.atob
      const originalBtoa = globalThis.btoa
      const originalTextEncoder = globalThis.TextEncoder
      Object.defineProperty(globalThis, 'atob', { configurable: true, value: undefined })
      Object.defineProperty(globalThis, 'btoa', { configurable: true, value: undefined })
      Object.defineProperty(globalThis, 'TextEncoder', { configurable: true, value: undefined })
      const subtleDescriptor = Object.getOwnPropertyDescriptor(crypto, 'subtle')
      Object.defineProperty(crypto, 'subtle', {
        configurable: true,
        value: { importKey: vi.fn().mockResolvedValue({}), encrypt: vi.fn().mockResolvedValue(new ArrayBuffer(1)) },
      })
      try {
        const result = await _rsaEncrypt('hello', 'dGVzdC1rZXk=')
        expect(result).toBe('AA==')
        expect(result).toMatch(/^[A-Za-z0-9+/]+=*$/)
      } finally {
        Object.defineProperty(globalThis, 'atob', { configurable: true, value: originalAtob })
        Object.defineProperty(globalThis, 'btoa', { configurable: true, value: originalBtoa })
        Object.defineProperty(globalThis, 'TextEncoder', { configurable: true, value: originalTextEncoder })
        if (subtleDescriptor) Object.defineProperty(crypto, 'subtle', subtleDescriptor)
      }
    })
  })
})
