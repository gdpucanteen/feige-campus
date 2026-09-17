/**
 * T7.2: useShareCenter composable 单元测试
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

// Mock Taro API（使用 vi.hoisted 保证 mock 变量在 vi.mock 工厂提升后仍可用）
const {
  mockGetStorageSync,
  mockGetImageInfo,
  mockCreateCanvasContext,
  mockCanvasToTempFilePath,
  mockGetConfig,
} = vi.hoisted(() => ({
  mockGetStorageSync: vi.fn((key: string) => {
    if (key === 'feige-auth') {
      return JSON.stringify({ schoolId: 1, accessToken: ['test', 'token'].join('-') })
    }
    return ''
  }),
  mockGetImageInfo: vi.fn(),
  mockCreateCanvasContext: vi.fn(() => ({
    drawImage: vi.fn(),
    draw: vi.fn((_reserve: boolean, callback?: () => void) => {
      callback?.()
    }),
  })),
  mockCanvasToTempFilePath: vi.fn(),
  mockGetConfig: vi.fn(),
}))

vi.mock('@tarojs/taro', () => ({
  default: {
    getStorageSync: mockGetStorageSync,
    getImageInfo: mockGetImageInfo,
    createCanvasContext: mockCreateCanvasContext,
    canvasToTempFilePath: mockCanvasToTempFilePath,
  },
}))

// Mock commonApi
vi.mock('@/services/api', () => ({
  commonApi: {
    getConfig: mockGetConfig,
  },
}))

vi.mock('@/stores/auth', () => ({
  useAuthStoreInjected: () => ({ schoolId: 1 }),
}))

// useShareCenter 内部有模块级 60s 配置缓存，为保证用例间隔离，
// 每个用例 resetModules 后动态导入全新模块实例
async function loadModule() {
  vi.resetModules()
  return import('./useShareCenter')
}

describe('useShareCenter', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockGetStorageSync.mockImplementation((key: string) => {
      if (key === 'feige-auth') {
        return JSON.stringify({ schoolId: 1, accessToken: ['test', 'token'].join('-') })
      }
      return ''
    })
    // 默认让 getImageInfo 以 5:4 比例成功，避免裁切 Promise 挂起
    // （BUG-8修复后 cropShareImage5x4 以 promise 风格调用 getImageInfo）
    mockGetImageInfo.mockImplementation((opts: { src: string }) =>
      Promise.resolve({ width: 500, height: 400, path: opts.src }))
  })

  describe('默认配置兜底', () => {
    it('BbsConfig 拉取失败时使用默认配置', async () => {
      mockGetConfig.mockRejectedValue(new Error('network error'))
      const { useShareCenter } = await loadModule()

      const { shareInfo, ensureShare } = useShareCenter('post', { id: 'c001', title: '测试帖子' })
      await ensureShare()

      expect(shareInfo.value.title).toBe('测试帖子 - 肥哥校园')
      expect(shareInfo.value.path).toBe('pages/content-detail/index?id=c001')
    })

    it('secondhand 场景使用二手默认路径', async () => {
      mockGetConfig.mockRejectedValue(new Error('network error'))
      const { useShareCenter } = await loadModule()

      const { shareInfo, ensureShare } = useShareCenter('secondhand', { id: 's001', title: '二手书' })
      await ensureShare()

      expect(shareInfo.value.title).toBe('二手书 - 校园二手')
      expect(shareInfo.value.path).toContain('package_trade/pages/secondhand/detail')
    })
  })

  describe('BbsConfig 配置消费', () => {
    it('从 BbsConfig JSON 字符串解析配置', async () => {
      mockGetConfig.mockResolvedValue({
        configValue: JSON.stringify({
          titleTemplate: '【分享】{title}',
          pathTemplate: 'pages/content-detail/index?id={id}',
          defaultImageUrl: 'https://example.com/img.png',
          enabled: true,
        }),
      })
      const { useShareCenter } = await loadModule()

      const { shareInfo, ensureShare } = useShareCenter('post', { id: 'c001', title: '我的帖子' })
      await ensureShare()

      // 验证 schoolId 从 feige-auth JSON 正确解析后传递给 getConfig
      expect(mockGetConfig).toHaveBeenCalledWith(1, 'share.config.post')
      expect(shareInfo.value.title).toBe('【分享】我的帖子')
      expect(shareInfo.value.path).toBe('pages/content-detail/index?id=c001')
    })

    it('enabled=false 时返回最小信息', async () => {
      mockGetConfig.mockResolvedValue({
        configValue: JSON.stringify({ enabled: false }),
      })
      const { useShareCenter } = await loadModule()

      const { shareInfo, ensureShare } = useShareCenter('post', { id: 'c001', title: '测试' })
      await ensureShare()

      expect(shareInfo.value.title).toBe('肥哥校园')
      expect(shareInfo.value.path).toBe('pages/index/index')
    })
  })

  describe('插值更新', () => {
    it('updateInterpolations 更新插值数据后重新生成 shareInfo', async () => {
      mockGetConfig.mockRejectedValue(new Error('network'))
      const { useShareCenter } = await loadModule()

      const { shareInfo, ensureShare, updateInterpolations } = useShareCenter('post', { id: 'c001', title: '旧标题' })
      await ensureShare()
      expect(shareInfo.value.title).toBe('旧标题 - 肥哥校园')

      updateInterpolations({ title: '新标题' })
      // 等待异步 ensureShare 完成
      await new Promise(resolve => setTimeout(resolve, 0))
      await ensureShare()

      expect(shareInfo.value.title).toBe('新标题 - 肥哥校园')
    })
  })

  describe('模板插值', () => {
    it('未知占位符替换为空字符串', async () => {
      mockGetConfig.mockResolvedValue({
        configValue: JSON.stringify({
          titleTemplate: '{title} - {unknown}',
          pathTemplate: 'pages/index/index',
        }),
      })
      const { useShareCenter } = await loadModule()

      const { shareInfo, ensureShare } = useShareCenter('default', { title: '测试' })
      await ensureShare()

      expect(shareInfo.value.title).toBe('测试 - ')
    })
  })
})

describe('cropShareImage5x4', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('空 URL 返回空字符串', async () => {
    const { cropShareImage5x4 } = await loadModule()
    const result = await cropShareImage5x4('')
    expect(result).toBe('')
  })

  it('比例接近 5:4 时直接返回原图', async () => {
    mockGetImageInfo.mockImplementation((opts: { src: string }) =>
      Promise.resolve({ width: 500, height: 400, path: opts.src }))
    const { cropShareImage5x4 } = await loadModule()

    const result = await cropShareImage5x4('https://example.com/img.png')
    expect(result).toBe('https://example.com/img.png')
  })

  it('获取图片信息失败时返回原图', async () => {
    mockGetImageInfo.mockRejectedValue(new Error('load error'))
    const { cropShareImage5x4 } = await loadModule()

    const result = await cropShareImage5x4('https://example.com/img.png')
    expect(result).toBe('https://example.com/img.png')
  })
})
