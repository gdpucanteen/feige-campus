/**
 * usePrivacy composable 单元测试
 * 覆盖隐私弹层、同意/拒绝、功能降级矩阵、按场景授权
 * 注意：isPrivacyAgreed/showPrivacyPopup 是模块级共享状态，需通过 resetModules 隔离
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

const mockGetStorageSync = vi.fn()
const mockSetStorageSync = vi.fn()
const mockOnNeedPrivacyAuthorization = vi.fn()
const mockGetSetting = vi.fn()
const mockAuthorize = vi.fn()

vi.mock('@tarojs/taro', () => ({
  default: {
    getStorageSync: mockGetStorageSync,
    setStorageSync: mockSetStorageSync,
    onNeedPrivacyAuthorization: mockOnNeedPrivacyAuthorization,
    getSetting: mockGetSetting,
    authorize: mockAuthorize,
    eventCenter: { on: vi.fn(), trigger: vi.fn() },
  },
}))

// 每个测试动态导入新模块实例以隔离模块级状态
async function loadModule() {
  vi.resetModules()
  return import('./usePrivacy')
}

describe('usePrivacy', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockGetStorageSync.mockReturnValue(false)
    mockOnNeedPrivacyAuthorization.mockImplementation(() => undefined)
  })

  it('initPrivacy 未同意时应显示弹层', async () => {
    mockGetStorageSync.mockReturnValue(false)
    const { usePrivacy } = await loadModule()
    const { showPrivacyPopup, initPrivacy } = usePrivacy()
    initPrivacy()
    expect(showPrivacyPopup.value).toBe(true)
  })

  it('initPrivacy 已同意且版本匹配时不应显示弹层', async () => {
    mockGetStorageSync.mockImplementation((key: string) => {
      if (key === 'privacy-agreed') return true
      if (key === 'privacy-version') return '1.0.0'
      return false
    })
    const { usePrivacy } = await loadModule()
    const { showPrivacyPopup, isPrivacyAgreed, initPrivacy } = usePrivacy()
    initPrivacy()
    expect(showPrivacyPopup.value).toBe(false)
    expect(isPrivacyAgreed.value).toBe(true)
  })

  it('initPrivacy 已同意但版本不匹配时应显示弹层', async () => {
    mockGetStorageSync.mockImplementation((key: string) => {
      if (key === 'privacy-agreed') return true
      if (key === 'privacy-version') return '0.9.0'
      return false
    })
    const { usePrivacy } = await loadModule()
    const { showPrivacyPopup, isPrivacyAgreed, initPrivacy } = usePrivacy()
    initPrivacy()
    expect(showPrivacyPopup.value).toBe(true)
    expect(isPrivacyAgreed.value).toBe(false)
  })

  it('agreePrivacy 应设置同意状态并关闭弹层', async () => {
    const { usePrivacy } = await loadModule()
    const { isPrivacyAgreed, showPrivacyPopup, agreePrivacy } = usePrivacy()
    agreePrivacy()
    expect(isPrivacyAgreed.value).toBe(true)
    expect(showPrivacyPopup.value).toBe(false)
    expect(mockSetStorageSync).toHaveBeenCalledWith('privacy-agreed', true)
    expect(mockSetStorageSync).toHaveBeenCalledWith('privacy-version', '1.0.0')
  })

  it('refusePrivacy 应设置不同意状态并关闭弹层', async () => {
    const { usePrivacy } = await loadModule()
    const { isPrivacyAgreed, showPrivacyPopup, refusePrivacy } = usePrivacy()
    refusePrivacy()
    expect(isPrivacyAgreed.value).toBe(false)
    expect(showPrivacyPopup.value).toBe(false)
    expect(mockSetStorageSync).toHaveBeenCalledWith('privacy-agreed', false)
  })

  it('isFeatureAvailable 非敏感功能应始终可用', async () => {
    const { usePrivacy } = await loadModule()
    const { isFeatureAvailable } = usePrivacy()
    expect(isFeatureAvailable('clipboard')).toBe(true)
  })

  it('isFeatureAvailable 敏感功能在未同意时应不可用', async () => {
    mockGetStorageSync.mockReturnValue(false)
    const { usePrivacy } = await loadModule()
    const { isFeatureAvailable, initPrivacy } = usePrivacy()
    initPrivacy()
    expect(isFeatureAvailable('location')).toBe(false)
    expect(isFeatureAvailable('camera')).toBe(false)
    expect(isFeatureAvailable('userInfo')).toBe(false)
  })

  it('isFeatureAvailable 敏感功能在同意后应可用', async () => {
    const { usePrivacy } = await loadModule()
    const { isFeatureAvailable, agreePrivacy } = usePrivacy()
    agreePrivacy()
    expect(isFeatureAvailable('location')).toBe(true)
    expect(isFeatureAvailable('camera')).toBe(true)
  })

  it('requestScope 未同意隐私政策时应显示弹层并返回 false', async () => {
    mockGetStorageSync.mockReturnValue(false)
    const { usePrivacy } = await loadModule()
    const { requestScope, initPrivacy } = usePrivacy()
    initPrivacy()
    const result = await requestScope('userInfo')
    expect(result).toBe(false)
  })

  it('requestScope 已同意且已有权限时应返回 true', async () => {
    mockGetStorageSync.mockImplementation((key: string) => {
      if (key === 'privacy-agreed') return true
      if (key === 'privacy-version') return '1.0.0'
      return false
    })
    mockGetSetting.mockResolvedValue({ authSetting: { 'scope.userInfo': true } })
    const { usePrivacy } = await loadModule()
    const { requestScope, initPrivacy } = usePrivacy()
    initPrivacy()
    const result = await requestScope('userInfo')
    expect(result).toBe(true)
  })

  it('requestScope 已同意但无权限时应请求授权', async () => {
    mockGetStorageSync.mockImplementation((key: string) => {
      if (key === 'privacy-agreed') return true
      if (key === 'privacy-version') return '1.0.0'
      return false
    })
    mockGetSetting.mockResolvedValue({ authSetting: {} })
    mockAuthorize.mockResolvedValue({ errMsg: 'authorize:ok' })
    const { usePrivacy } = await loadModule()
    const { requestScope, initPrivacy } = usePrivacy()
    initPrivacy()
    const result = await requestScope('userInfo')
    expect(mockAuthorize).toHaveBeenCalled()
    expect(result).toBe(true)
  })

  it('requestScope 授权失败时应返回 false', async () => {
    mockGetStorageSync.mockImplementation((key: string) => {
      if (key === 'privacy-agreed') return true
      if (key === 'privacy-version') return '1.0.0'
      return false
    })
    mockGetSetting.mockResolvedValue({ authSetting: {} })
    mockAuthorize.mockRejectedValue(new Error('denied'))
    const { usePrivacy } = await loadModule()
    const { requestScope, initPrivacy } = usePrivacy()
    initPrivacy()
    const result = await requestScope('userInfo')
    expect(result).toBe(false)
  })
})
