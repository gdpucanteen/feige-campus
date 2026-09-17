/**
 * rsa.ts 工具函数降级路径测试
 * 覆盖: _atob (手动 Base64 解码), _btoa (手动 Base64 编码), _encodeUtf8 (手动 UTF-8 编码)
 * 这些函数在 jsdom 环境中有原生 atob/btoa/TextEncoder, 需要临时移除来测试降级。
 * BUG-3修复后 WEAPP 环境走 jsencrypt 真实加密（不再有明文降级路径），
 * _atob/_btoa/_encodeUtf8 由 H5 WebCrypto 路径使用，故统一在 WEB 环境下测试。
 */
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'

const { mockTaro, mockAuthApi, mockJSEncryptInstance, MockJSEncrypt } = vi.hoisted(() => {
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

import { rsaEncrypt } from './rsa'

describe('rsa.ts 工具函数降级', () => {
  const originalAtob = global.atob
  const originalBtoa = global.btoa
  const originalTextEncoder = global.TextEncoder

  beforeEach(() => {
    vi.clearAllMocks()
    mockAuthApi.getPublicKey.mockResolvedValue('dGVzdC1rZXk=')
    mockTaro.getEnv.mockReturnValue('WEB')
  })

  afterEach(() => {
    // 恢复全局函数
    if (originalAtob) global.atob = originalAtob
    else delete (global as Record<string, unknown>).atob
    if (originalBtoa) global.btoa = originalBtoa
    else delete (global as Record<string, unknown>).btoa
    if (originalTextEncoder) global.TextEncoder = originalTextEncoder
    else delete (global as Record<string, unknown>).TextEncoder
    vi.restoreAllMocks()
  })

  /** H5 加密路径的 crypto.subtle mock */
  function mockSubtle() {
    const mockImportKey = vi.fn().mockResolvedValue({})
    const mockEncrypt = vi.fn().mockResolvedValue(new ArrayBuffer(256))
    Object.defineProperty(crypto, 'subtle', {
      configurable: true,
      value: { importKey: mockImportKey, encrypt: mockEncrypt },
    })
    return { mockImportKey, mockEncrypt }
  }

  it('无 atob 时 _atob 应手动解码 Base64', async () => {
    // 移除 atob
    delete (global as Record<string, unknown>).atob

    // WEB 环境 H5 加密路径中 _atob 负责解码公钥
    const { mockImportKey } = mockSubtle()

    const result = await rsaEncrypt('AB', 'dGVzdC1rZXk=')
    expect(mockImportKey).toHaveBeenCalled()
    expect(typeof result).toBe('string')
    expect(result.length).toBeGreaterThan(0)
  })

  it('无 btoa 时 _btoa 应手动编码 Base64', async () => {
    // 移除 btoa — H5 加密路径的结果编码由 _btoa 完成
    delete (global as Record<string, unknown>).btoa

    const { mockEncrypt } = mockSubtle()
    mockEncrypt.mockResolvedValue(new ArrayBuffer(1)) // 单字节 0x00 → 'AA=='

    const result = await rsaEncrypt('test', 'dGVzdC1rZXk=')
    expect(typeof result).toBe('string')
    // _btoa 的结果应该是 Base64 编码
    expect(result).toMatch(/^[A-Za-z0-9+/]*=*$/)
  })

  it('无 TextEncoder 时 _encodeUtf8 应手动编码 UTF-8', async () => {
    // 移除 TextEncoder
    delete (global as Record<string, unknown>).TextEncoder

    // 设置 crypto.subtle mock
    const { mockImportKey } = mockSubtle()

    // rsaEncrypt 会调用 _encodeUtf8（如果 TextEncoder 不存在）
    await rsaEncrypt('héllo 世界', 'dGVzdC1rZXk=')
    expect(mockImportKey).toHaveBeenCalled()
  })

  it('_atob 降级: 处理带 padding 的 Base64', async () => {
    delete (global as Record<string, unknown>).atob
    mockSubtle()

    // 传入带 padding 的公钥
    const result = await rsaEncrypt('Hello World 123!', 'dGVzdC1rZXk=')
    expect(typeof result).toBe('string')
  })

  it('_btoa 降级: 处理非 ASCII 字符', async () => {
    delete (global as Record<string, unknown>).btoa
    const { mockEncrypt } = mockSubtle()
    mockEncrypt.mockResolvedValue(new Uint8Array([0xE4, 0xBD, 0xA0]).buffer) // "你" 的 UTF-8 前 3 字节

    // 包含中文等非 ASCII 字符（经 _encodeUtf8 转字节后逐字节编码）
    const result = await rsaEncrypt('你好世界', 'dGVzdC1rZXk=')
    expect(typeof result).toBe('string')
    expect(result).toMatch(/^[A-Za-z0-9+/]*=*$/)
  })

  it('_encodeUtf8 降级: 处理 surrogate pair (emoji)', async () => {
    delete (global as Record<string, unknown>).TextEncoder
    const { mockImportKey } = mockSubtle()

    // emoji 需要 surrogate pair
    await rsaEncrypt('😀🎉', 'dGVzdC1rZXk=')
    expect(mockImportKey).toHaveBeenCalled()
  })

  it('H5 环境加密完整路径 (crypto.subtle mock)', async () => {
    const { mockImportKey, mockEncrypt } = mockSubtle()

    const result = await rsaEncrypt('test data', 'dGVzdC1rZXk=')
    expect(mockImportKey).toHaveBeenCalled()
    expect(mockEncrypt).toHaveBeenCalled()
    expect(typeof result).toBe('string')
  })

  it('WEAPP 环境（无 crypto.subtle）走 jsencrypt，不触碰 atob/btoa 降级', async () => {
    mockTaro.getEnv.mockReturnValue('WEAPP')
    Object.defineProperty(crypto, 'subtle', { configurable: true, value: undefined })
    mockJSEncryptInstance.encrypt.mockReturnValueOnce('weapp-ciphertext')

    const result = await rsaEncrypt('hello')
    expect(mockJSEncryptInstance.encrypt).toHaveBeenCalledWith('hello')
    expect(result).toBe('weapp-ciphertext')
  })
})
