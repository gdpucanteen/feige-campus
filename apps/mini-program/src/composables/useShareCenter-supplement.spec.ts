/**
 * useShareCenter 补充测试 — 覆盖 configValue 对象解析、扁平结构、裁切、缓存等路径
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

const {
  mockGetImageInfo,
  mockCreateOffscreenCanvas,
  mockCanvasToTempFilePath,
  mockGetConfig,
  mockGetSchoolId,
} = vi.hoisted(() => ({
  mockGetImageInfo: vi.fn(),
  // BUG-8修复: 裁切实现改为离屏画布
  mockCreateOffscreenCanvas: vi.fn(),
  mockCanvasToTempFilePath: vi.fn(),
  mockGetConfig: vi.fn(),
  mockGetSchoolId: vi.fn(() => 1),
}))

vi.mock('@tarojs/taro', () => ({
  default: {
    getImageInfo: mockGetImageInfo,
    createOffscreenCanvas: mockCreateOffscreenCanvas,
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
    // BUG-8修复后 cropShareImage5x4 以 promise 风格调用 getImageInfo
    mockGetImageInfo.mockImplementation((opts: { src: string }) =>
      Promise.resolve({ width: 500, height: 400, path: opts.src }))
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

  /**
   * BUG-8修复: mock 离屏画布 — createImage 返回的图片对象在 src 赋值时同步触发 onload，
   * getContext 返回带 clearRect/drawImage 的 2d 上下文
   */
  function mockOffscreenCanvas() {
    const drawImage = vi.fn()
    mockCreateOffscreenCanvas.mockImplementation(() => ({
      width: 500,
      height: 400,
      getContext: () => ({
        clearRect: vi.fn(),
        drawImage,
      }),
      createImage: () => ({
        onload: null as (() => void) | null,
        onerror: null as (() => void) | null,
        set src(_v: string) {
          this.onload?.()
        },
      }),
    }))
    return { drawImage }
  }

  it('有 defaultImageUrl 且裁切成功时返回裁切路径', async () => {
    mockGetConfig.mockResolvedValue({
      configValue: JSON.stringify({
        titleTemplate: '{title}',
        pathTemplate: 'pages/test',
        defaultImageUrl: 'https://example.com/img.png',
      }),
    })
    // 模拟裁切：比例不匹配5:4，触发离屏画布
    mockGetImageInfo.mockImplementation((opts: { src: string }) =>
      Promise.resolve({ width: 800, height: 400, path: opts.src }))
    mockOffscreenCanvas()
    mockCanvasToTempFilePath.mockResolvedValue({ tempFilePath: '/tmp/cropped.png' })

    const { useShareCenter } = await loadModule()
    const { shareInfo, ensureShare } = useShareCenter('post', { id: 'c001', title: '测试' })
    await ensureShare()
    expect(shareInfo.value.imageUrl).toBe('/tmp/cropped.png')
  })

  it('图太宽时按高度裁切宽度', async () => {
    mockGetImageInfo.mockImplementation((opts: { src: string }) =>
      Promise.resolve({ width: 1000, height: 400, path: opts.src }))
    const { drawImage } = mockOffscreenCanvas()
    mockCanvasToTempFilePath.mockResolvedValue({ tempFilePath: '/tmp/wide.png' })

    const { cropShareImage5x4 } = await loadModule()
    const result = await cropShareImage5x4('https://example.com/wide.png')
    expect(result).toBe('/tmp/wide.png')
    expect(drawImage).toHaveBeenCalled()
  })

  it('图太高时按宽度裁切高度', async () => {
    mockGetImageInfo.mockImplementation((opts: { src: string }) =>
      Promise.resolve({ width: 400, height: 1000, path: opts.src }))
    mockOffscreenCanvas()
    mockCanvasToTempFilePath.mockResolvedValue({ tempFilePath: '/tmp/tall.png' })

    const { cropShareImage5x4 } = await loadModule()
    const result = await cropShareImage5x4('https://example.com/tall.png')
    expect(result).toBe('/tmp/tall.png')
  })

  it('canvasToTempFilePath 失败时返回原图', async () => {
    mockGetImageInfo.mockImplementation((opts: { src: string }) =>
      Promise.resolve({ width: 1000, height: 400, path: opts.src }))
    mockOffscreenCanvas()
    mockCanvasToTempFilePath.mockRejectedValue(new Error('canvas error'))

    const { cropShareImage5x4 } = await loadModule()
    const result = await cropShareImage5x4('https://example.com/fail.png')
    expect(result).toBe('https://example.com/fail.png')
  })

  it('离屏画布不可用（如低版本基础库）时回退原图', async () => {
    mockGetImageInfo.mockImplementation((opts: { src: string }) =>
      Promise.resolve({ width: 1000, height: 400, path: opts.src }))
    // 离屏画布创建失败（返回 undefined）
    mockCreateOffscreenCanvas.mockImplementation(() => undefined)

    const { cropShareImage5x4 } = await loadModule()
    const result = await cropShareImage5x4('https://example.com/legacy.png')
    expect(result).toBe('https://example.com/legacy.png')
    expect(mockCanvasToTempFilePath).not.toHaveBeenCalled()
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
