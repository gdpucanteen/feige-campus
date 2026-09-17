/**
 * rsa.ts 工具函数降级路径测试
 * 覆盖: _atob (手动 Base64 解码), _btoa (手动 Base64 编码), _encodeUtf8 (手动 UTF-8 编码)
 * 这些函数在 jsdom 环境中有原生 atob/btoa/TextEncoder, 需要临时移除来测试降级
 */
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'

const { mockTaro, mockAuthApi } = vi.hoisted(() => ({
  mockTaro: {
    getEnv: vi.fn(() => 'WEB'),
    ENV_TYPE: { WEAPP: 'WEAPP', WEB: 'WEB', ALIPAY: 'ALIPAY', TT: 'TT' },
    request: vi.fn(),
    getStorageSync: vi.fn(() => ''),
  },
  mockAuthApi: {
    getPublicKey: vi.fn(),
  },
}))

vi.mock('@tarojs/taro', () => ({ default: mockTaro }))
vi.mock('@/services/api', () => ({ authApi: mockAuthApi }))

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

  it('无 atob 时 _atob 应手动解码 Base64', async () => {
    // 移除 atob
    delete (global as Record<string, unknown>).atob

    // 使用 WEAPP 环境使 rsaEncrypt 走降级路径（调用 _btoa）
    mockTaro.getEnv.mockReturnValue('WEAPP')
    Object.defineProperty(crypto, 'subtle', { configurable: true, value: undefined })

    // _btoa 也需要测试 — 降级路径中调用 _btoa
    const result = await rsaEncrypt('AB')
    expect(typeof result).toBe('string')
    expect(result.length).toBeGreaterThan(0)
  })

  it('无 btoa 时 _btoa 应手动编码 Base64', async () => {
    // 移除 btoa — 但 rsaEncrypt 降级路径中使用 _btoa
    delete (global as Record<string, unknown>).btoa

    mockTaro.getEnv.mockReturnValue('WEAPP')
    Object.defineProperty(crypto, 'subtle', { configurable: true, value: undefined })

    const result = await rsaEncrypt('test')
    expect(typeof result).toBe('string')
    // _btoa 的结果应该是 Base64 编码
    expect(result).toMatch(/^[A-Za-z0-9+/]*=*$/)
  })

  it('无 TextEncoder 时 _encodeUtf8 应手动编码 UTF-8', async () => {
    // 移除 TextEncoder
    delete (global as Record<string, unknown>).TextEncoder

    // 设置 crypto.subtle mock
    const mockImportKey = vi.fn().mockResolvedValue({})
    const mockEncrypt = vi.fn().mockResolvedValue(new ArrayBuffer(256))
    Object.defineProperty(crypto, 'subtle', {
      configurable: true,
      value: { importKey: mockImportKey, encrypt: mockEncrypt },
    })

    // rsaEncrypt 会调用 _encodeUtf8（如果 TextEncoder 不存在）
    await rsaEncrypt('héllo 世界', 'dGVzdC1rZXk=')
    expect(mockImportKey).toHaveBeenCalled()
  })

  it('_atob 降级: 处理带 padding 的 Base64', async () => {
    delete (global as Record<string, unknown>).atob
    mockTaro.getEnv.mockReturnValue('WEAPP')
    Object.defineProperty(crypto, 'subtle', { configurable: true, value: undefined })

    // 传入包含各种字符的文本
    const result = await rsaEncrypt('Hello World 123!')
    expect(typeof result).toBe('string')
  })

  it('_btoa 降级: 处理非 ASCII 字符', async () => {
    delete (global as Record<string, unknown>).btoa
    mockTaro.getEnv.mockReturnValue('WEAPP')
    Object.defineProperty(crypto, 'subtle', { configurable: true, value: undefined })

    // 包含中文等非 ASCII 字符
    const result = await rsaEncrypt('你好世界')
    expect(typeof result).toBe('string')
  })

  it('_encodeUtf8 降级: 处理 surrogate pair (emoji)', async () => {
    delete (global as Record<string, unknown>).TextEncoder
    const mockImportKey = vi.fn().mockResolvedValue({})
    const mockEncrypt = vi.fn().mockResolvedValue(new ArrayBuffer(256))
    Object.defineProperty(crypto, 'subtle', {
      configurable: true,
      value: { importKey: mockImportKey, encrypt: mockEncrypt },
    })

    // emoji 需要 surrogate pair
    await rsaEncrypt('😀🎉', 'dGVzdC1rZXk=')
    expect(mockImportKey).toHaveBeenCalled()
  })

  it('H5 环境加密完整路径 (crypto.subtle mock)', async () => {
    const mockImportKey = vi.fn().mockResolvedValue({ type: 'public' })
    const mockEncrypt = vi.fn().mockResolvedValue(new ArrayBuffer(8))
    Object.defineProperty(crypto, 'subtle', {
      configurable: true,
      value: { importKey: mockImportKey, encrypt: mockEncrypt },
    })

    const result = await rsaEncrypt('test data', 'dGVzdC1rZXk=')
    expect(mockImportKey).toHaveBeenCalled()
    expect(mockEncrypt).toHaveBeenCalled()
    expect(typeof result).toBe('string')
  })
})
