/**
 * useShareCard composable 单元测试
 * 覆盖 Canvas 绘制、文本截断、canvasToTempFilePath
 */
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'

const mockCreateCanvasContext = vi.fn()
const mockCanvasToTempFilePath = vi.fn()

vi.mock('@tarojs/taro', () => ({
  default: {
    createCanvasContext: (...args: unknown[]) => mockCreateCanvasContext(...args),
    canvasToTempFilePath: (...args: unknown[]) => mockCanvasToTempFilePath(...args),
    eventCenter: { on: vi.fn(), trigger: vi.fn() },
  },
}))

import { useShareCard } from './useShareCard'

describe('useShareCard', () => {
  let mockCtx: Record<string, ReturnType<typeof vi.fn>>

  beforeEach(() => {
    vi.clearAllMocks()
    vi.useFakeTimers()
    mockCtx = {
      setFillStyle: vi.fn(),
      fillRect: vi.fn(),
      setFontSize: vi.fn(),
      setTextAlign: vi.fn(),
      fillText: vi.fn(),
      drawImage: vi.fn(),
      setStrokeStyle: vi.fn(),
      setLineWidth: vi.fn(),
      beginPath: vi.fn(),
      moveTo: vi.fn(),
      lineTo: vi.fn(),
      stroke: vi.fn(),
      measureText: vi.fn().mockReturnValue({ width: 10 }),
      draw: vi.fn((reserve: boolean, cb: () => void) => {
        setTimeout(cb, 0)
      }),
    }
    mockCreateCanvasContext.mockReturnValue(mockCtx)
    mockCanvasToTempFilePath.mockImplementation((opts: { success: (res: { tempFilePath: string }) => void }) => {
      opts.success({ tempFilePath: '/tmp/share_card.png' })
    })
  })

  afterEach(() => {
    vi.useRealTimers()
  })

  it('canvasId 应为 shareCard', () => {
    const { canvasId } = useShareCard()
    expect(canvasId).toBe('shareCard')
  })

  it('canvasWidth 应为 600', () => {
    const { canvasWidth } = useShareCard()
    expect(canvasWidth).toBe(600)
  })

  it('canvasHeight 应为 900', () => {
    const { canvasHeight } = useShareCard()
    expect(canvasHeight).toBe(900)
  })

  it('generateShareCard 应绘制背景和品牌', async () => {
    const { generateShareCard } = useShareCard()
    const promise = generateShareCard({
      title: '测试标题',
      content: '测试内容',
      authorName: '张三',
      contentId: 'c001',
    })

    // draw 内部有 setTimeout
    vi.advanceTimersByTime(300)

    const result = await promise
    expect(result).toBe('/tmp/share_card.png')
    expect(mockCreateCanvasContext).toHaveBeenCalledWith('shareCard')
    expect(mockCtx.setFillStyle).toHaveBeenCalled()
    expect(mockCtx.fillRect).toHaveBeenCalled()
    expect(mockCtx.fillText).toHaveBeenCalled()
  })

  it('generateShareCard 有封面图时应绘制', async () => {
    const { generateShareCard } = useShareCard()
    const promise = generateShareCard({
      title: '标题',
      content: '内容',
      authorName: '作者',
      coverUrl: 'https://example.com/cover.png',
      contentId: 'c001',
    })

    vi.advanceTimersByTime(300)
    await promise

    expect(mockCtx.drawImage).toHaveBeenCalledWith('https://example.com/cover.png', expect.any(Number), expect.any(Number), expect.any(Number), expect.any(Number))
  })

  it('generateShareCard 有头像时应绘制', async () => {
    const { generateShareCard } = useShareCard()
    const promise = generateShareCard({
      title: '标题',
      content: '内容',
      authorName: '作者',
      authorAvatar: 'https://example.com/avatar.png',
      contentId: 'c001',
    })

    vi.advanceTimersByTime(300)
    await promise

    expect(mockCtx.drawImage).toHaveBeenCalledWith('https://example.com/avatar.png', expect.any(Number), expect.any(Number), 40, 40)
  })

  it('generateShareCard canvasToTempFilePath 失败时应 reject', async () => {
    mockCanvasToTempFilePath.mockImplementation((opts: { fail: (err: Error) => void }) => {
      opts.fail(new Error('生成失败'))
    })

    const { generateShareCard } = useShareCard()
    const promise = generateShareCard({
      title: '标题',
      content: '内容',
      authorName: '作者',
      contentId: 'c001',
    })

    vi.advanceTimersByTime(300)

    await expect(promise).rejects.toThrow('生成失败')
  })

  it('tolerates image drawing failures and truncates long text', async () => {
    mockCtx.drawImage.mockImplementation(() => { throw new Error('image unavailable') })
    mockCtx.measureText.mockImplementation((value: string) => ({ width: value.length * 400 }))
    const { generateShareCard } = useShareCard()
    const promise = generateShareCard({
      title: 'A very long title that needs truncation',
      content: 'A very long content summary that needs truncation',
      authorName: '',
      coverUrl: 'cover.png',
      authorAvatar: 'avatar.png',
      contentId: 'c002',
    })
    vi.advanceTimersByTime(300)
    await expect(promise).resolves.toBe('/tmp/share_card.png')
    expect(mockCtx.drawImage).toHaveBeenCalledTimes(2)
    expect(mockCtx.fillText.mock.calls.some(([text]) => String(text).endsWith('...'))).toBe(true)
  })
})
