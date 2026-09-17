/**
 * useShareCenter 补充测试 — 覆盖 configValue 对象解析、扁平结构、裁切、缓存等路径
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

const {
  mockGetImageInfo,
  mockCreateCanvasContext,
  mockCanvasToTempFilePath,
  mockGetConfig,
  mockGetSchoolId,
} = vi.hoisted(() => ({
  mockGetImageInfo: vi.fn(),
  mockCreateCanvasContext: vi.fn(() => ({
    drawImage: vi.fn(),
    draw: vi.fn((_reserve: boolean, callback?: () => void) => {
      callback?.()
    }),
  })),
  mockCanvasToTempFilePath: vi.fn(),
  mockGetConfig: vi.fn(),
  mockGetSchoolId: vi.fn(() => 1),
}))

vi.mock('@tarojs/taro', () => ({
  default: {
    getImageInfo: mockGetImageInfo,
    createCanvasContext: mockCreateCanvasContext,
    canvasToTempFilePath: mockCanvasToTempFilePath,
  },
}))

vi.mock('@/services/api', () => ({
  commonApi: { getConfig: mockGetConfig },
}))

vi.mock('@/stores/auth', () => ({
  useAuthStoreInjected: () => ({ schoolId: mockGetSchoolId() }),
}))

vi.mock('@/services/api/auth-di', () => ({
  getAuthProvider: () => ({ getSchoolId: mockGetSchoolId }),
}))

async function loadModule() {
  vi.resetModules()
  return import('./useShareCenter')
}

describe('useShareCenter 补充路径', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockGetSchoolId.mockReturnValue(1)
    mockGetImageInfo.mockImplementation(({ src, success }) => {
      success({ width: 500, height: 400, path: src })
    })
  })

  it('configValue 为对象时应正确解析配置', async () => {
    mockGetConfig.mockResolvedValue({
      configValue: {
        titleTemplate: '【{title}】分享',
        pathTemplate: 'pages/test?id={id}',
        defaultImageUrl: 'https://example.com/img.png',
        enabled: true,
      },
    })
    const { useShareCenter } = await loadModule()
    const { shareInfo, ensureShare } = useShareCenter('post', { id: 'c001', title: '测试' })
    await ensureShare()
    expect(shareInfo.value.title).toBe('【测试】分享')
    expect(shareInfo.value.path).toBe('pages/test?id=c001')
  })

  it('configValue 为非 JSON 字符串时按简单模板处理', async () => {
    mockGetConfig.mockResolvedValue({
      configValue: '简单标题模板 {title}',
    })
    const { useShareCenter } = await loadModule()
    const { shareInfo, ensureShare } = useShareCenter('post', { id: 'c001', title: '我的帖子' })
    await ensureShare()
    expect(shareInfo.value.title).toBe('简单标题模板 我的帖子')
  })

  it('后端返回扁平结构（无 configValue）时应正确解析', async () => {
    mockGetConfig.mockResolvedValue({
      titleTemplate: '扁平模式 {title}',
      pathTemplate: 'pages/flat?id={id}',
      enabled: true,
    })
    const { useShareCenter } = await loadModule()
    const { shareInfo, ensureShare } = useShareCenter('post', { id: 'c001', title: '测试' })
    await ensureShare()
    expect(shareInfo.value.title).toBe('扁平模式 测试')
  })

  it('configValue 为空字符串时使用最小配置', async () => {
    mockGetConfig.mockResolvedValue({
      configValue: '',
    })
    const { useShareCenter } = await loadModule()
    const { shareInfo, ensureShare } = useShareCenter('post', { id: 'c001', title: '测试' })
    await ensureShare()
    // configValue 为空字符串，config 保持 { enabled: true }，无 titleTemplate
    expect(shareInfo.value.title).toBe('肥哥校园')
  })

  it('raw 为 null 时使用最小配置', async () => {
    mockGetConfig.mockResolvedValue(null)
    const { useShareCenter } = await loadModule()
    const { shareInfo, ensureShare } = useShareCenter('post', { id: 'c001', title: '测试' })
    await ensureShare()
    // raw 为 null，不进入任何分支，config 保持 { enabled: true }
    expect(shareInfo.value.title).toBe('肥哥校园')
  })

  it('party 场景使用默认配置', async () => {
    mockGetConfig.mockRejectedValue(new Error('network'))
    const { useShareCenter } = await loadModule()
    const { shareInfo, ensureShare } = useShareCenter('party', { id: 'p001', title: '组局' })
    await ensureShare()
    expect(shareInfo.value.title).toContain('组局')
    expect(shareInfo.value.path).toContain('party-detail')
  })

  it('activity 场景使用默认配置', async () => {
    mockGetConfig.mockRejectedValue(new Error('network'))
    const { useShareCenter } = await loadModule()
    const { shareInfo, ensureShare } = useShareCenter('activity', { id: 'a001', title: '活动' })
    await ensureShare()
    expect(shareInfo.value.title).toContain('活动')
    expect(shareInfo.value.path).toContain('activity-list')
  })

  it('default 场景使用默认配置', async () => {
    mockGetConfig.mockRejectedValue(new Error('network'))
    const { useShareCenter } = await loadModule()
    const { shareInfo, ensureShare } = useShareCenter('default', { title: '测试' })
    await ensureShare()
    expect(shareInfo.value.title).toBe('测试 - 肥哥校园')
    expect(shareInfo.value.path).toBe('pages/index/index')
  })

  it('有 defaultImageUrl 且裁切成功时返回裁切路径', async () => {
    mockGetConfig.mockResolvedValue({
      configValue: JSON.stringify({
        titleTemplate: '{title}',
        pathTemplate: 'pages/test',
        defaultImageUrl: 'https://example.com/img.png',
      }),
    })
    // 模拟裁切：比例不匹配5:4，触发 canvas
    mockGetImageInfo.mockImplementation(({ src, success }) => {
      success({ width: 800, height: 400, path: src })
    })
    // draw 的回调必须同步触发，否则 canvasToTempFilePath 不会被调用
    mockCreateCanvasContext.mockReturnValue({
      drawImage: vi.fn(),
      draw: vi.fn((_reserve: boolean, cb: () => void) => { cb() }),
    })
    mockCanvasToTempFilePath.mockImplementation(({ success }) => {
      success({ tempFilePath: '/tmp/cropped.png' })
    })

    const { useShareCenter } = await loadModule()
    const { shareInfo, ensureShare } = useShareCenter('post', { id: 'c001', title: '测试' })
    await ensureShare()
    expect(shareInfo.value.imageUrl).toBe('/tmp/cropped.png')
  })

  it('图太宽时按高度裁切宽度', async () => {
    mockGetImageInfo.mockImplementation(({ src, success }) => {
      success({ width: 1000, height: 400, path: src })
    })
    const drawImageMock = vi.fn()
    mockCreateCanvasContext.mockReturnValue({
      drawImage: drawImageMock,
      draw: vi.fn((_reserve: boolean, cb: () => void) => { cb() }),
    })
    mockCanvasToTempFilePath.mockImplementation(({ success }) => {
      success({ tempFilePath: '/tmp/wide.png' })
    })

    const { cropShareImage5x4 } = await loadModule()
    const result = await cropShareImage5x4('https://example.com/wide.png')
    expect(result).toBe('/tmp/wide.png')
    expect(drawImageMock).toHaveBeenCalled()
  })

  it('图太高时按宽度裁切高度', async () => {
    mockGetImageInfo.mockImplementation(({ src, success }) => {
      success({ width: 400, height: 1000, path: src })
    })
    mockCreateCanvasContext.mockReturnValue({
      drawImage: vi.fn(),
      draw: vi.fn((_reserve: boolean, cb: () => void) => { cb() }),
    })
    mockCanvasToTempFilePath.mockImplementation(({ success }) => {
      success({ tempFilePath: '/tmp/tall.png' })
    })

    const { cropShareImage5x4 } = await loadModule()
    const result = await cropShareImage5x4('https://example.com/tall.png')
    expect(result).toBe('/tmp/tall.png')
  })

  it('canvasToTempFilePath 失败时返回原图', async () => {
    mockGetImageInfo.mockImplementation(({ src, success }) => {
      success({ width: 1000, height: 400, path: src })
    })
    mockCreateCanvasContext.mockReturnValue({
      drawImage: vi.fn(),
      draw: vi.fn((_reserve: boolean, cb: () => void) => { cb() }),
    })
    mockCanvasToTempFilePath.mockImplementation(({ fail }) => {
      fail(new Error('canvas error'))
    })

    const { cropShareImage5x4 } = await loadModule()
    const result = await cropShareImage5x4('https://example.com/fail.png')
    expect(result).toBe('https://example.com/fail.png')
  })

  it('configValue 为空字符串且 raw 有其他字段时使用最小配置', async () => {
    mockGetConfig.mockResolvedValue({
      configValue: '',
      someOtherField: 'value',
    })
    const { useShareCenter } = await loadModule()
    const { shareInfo, ensureShare } = useShareCenter('post', { id: 'c001', title: '测试' })
    await ensureShare()
    // configValue 为空字符串，raw 无 titleTemplate 等字段，config 保持默认 { enabled: true }
    // 无 titleTemplate 时返回 '肥哥校园'
    expect(shareInfo.value.title).toBe('肥哥校园')
  })

  it('configValue 为 null 时使用最小配置', async () => {
    mockGetConfig.mockResolvedValue({
      configValue: null,
    })
    const { useShareCenter } = await loadModule()
    const { shareInfo, ensureShare } = useShareCenter('post', { id: 'c001', title: '测试' })
    await ensureShare()
    // configValue 为 null，不进入任何分支，config 保持默认 { enabled: true }
    expect(shareInfo.value.title).toBe('肥哥校园')
  })

  it('无 titleTemplate 时使用默认标题', async () => {
    mockGetConfig.mockResolvedValue({
      configValue: JSON.stringify({
        pathTemplate: 'pages/custom',
      }),
    })
    const { useShareCenter } = await loadModule()
    const { shareInfo, ensureShare } = useShareCenter('post', { id: 'c001', title: '测试' })
    await ensureShare()
    expect(shareInfo.value.title).toBe('肥哥校园')
    expect(shareInfo.value.path).toBe('pages/custom')
  })

  it('无 pathTemplate 时使用默认路径', async () => {
    mockGetConfig.mockResolvedValue({
      configValue: JSON.stringify({
        titleTemplate: '自定义标题',
      }),
    })
    const { useShareCenter } = await loadModule()
    const { shareInfo, ensureShare } = useShareCenter('post', { id: 'c001', title: '测试' })
    await ensureShare()
    expect(shareInfo.value.title).toBe('自定义标题')
    expect(shareInfo.value.path).toBe('pages/index/index')
  })

  it('缓存命中时不再次请求 API', async () => {
    mockGetConfig.mockResolvedValue({
      configValue: JSON.stringify({ titleTemplate: '缓存测试 {title}' }),
    })
    const { useShareCenter } = await loadModule()
    const { shareInfo, ensureShare } = useShareCenter('post', { id: 'c001', title: '测试' })
    await ensureShare()
    expect(mockGetConfig).toHaveBeenCalledTimes(1)
    // 第二次应命中缓存
    await ensureShare()
    expect(mockGetConfig).toHaveBeenCalledTimes(1)
    expect(shareInfo.value.title).toBe('缓存测试 测试')
  })

  it('插值值为 null 时替换为空字符串', async () => {
    mockGetConfig.mockResolvedValue({
      configValue: JSON.stringify({
        titleTemplate: '{title} by {author}',
        pathTemplate: 'pages/test',
      }),
    })
    const { useShareCenter } = await loadModule()
    const { shareInfo, ensureShare } = useShareCenter('post', { id: 'c001', title: '测试', author: null })
    await ensureShare()
    expect(shareInfo.value.title).toBe('测试 by ')
  })
})
