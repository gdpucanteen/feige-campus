import { beforeEach, describe, expect, it, vi } from 'vitest'
// error-reporter 默认 deps 直接依赖 Taro；测试通过 __setErrorReporterDeps 注入全部依赖，
// 故与其它共享 spec 同一约定 mock 掉 Taro，避免加载真 @tarojs/runtime 触发
// ENABLE_INNER_HTML 未定义（套件级失败，0 用例计入）。
vi.mock('@tarojs/taro', () => ({ default: {} }))
import {
  __setErrorReporterDeps,
  dispatch,
  flushPendingReports,
  pendingReports,
  reportApiFailure,
  reportJsError,
  reportRenderError,
  DEBOUNCE_MS,
  MAX_PENDING,
  type ErrorReportPayload,
} from './error-reporter'

function makePayload(over: Partial<ErrorReportPayload> = {}): ErrorReportPayload {
  return {
    errorType: 'JS_ERROR',
    pagePath: '/v2/pages/feed/index',
    errorMessage: 'TypeError: boom',
    stackSummary: 'at feed.ts:1',
    networkStatus: 'wifi',
    clientTime: 1_000,
    ...over,
  }
}

describe('error-reporter（V120 客户端错误上报）', () => {
  let storage: Record<string, unknown>
  let clock: number
  let upload: ReturnType<typeof vi.fn>

  beforeEach(() => {
    storage = {}
    // 基准时钟必须大于 DEBOUNCE_MS：dispatch 以「now - last(初始 0)」判防抖，
    // 生产 now=Date.now() 恒大于 30s；测试若从 0/1000 起算，首条会被防抖误吞。
    clock = 60_000
    upload = vi.fn(async () => ({}))
    __setErrorReporterDeps({
      upload: upload as unknown as (payload: ErrorReportPayload) => Promise<unknown>,
      getStorage: (key) => storage[key],
      setStorage: (key, value) => { storage[key] = value },
      removeStorage: (key) => { delete storage[key] },
      getNetworkType: async () => 'wifi',
      now: () => clock,
    })
  })

  it('首次同错直接上报', async () => {
    await dispatch(makePayload())
    expect(upload).toHaveBeenCalledTimes(1)
    expect(upload.mock.calls[0][0]).toMatchObject({ errorType: 'JS_ERROR', errorMessage: 'TypeError: boom' })
  })

  it('同页同错 30 秒内只报一次（防抖）', async () => {
    await dispatch(makePayload())
    await dispatch(makePayload())
    clock += DEBOUNCE_MS - 1_000
    await dispatch(makePayload())
    expect(upload).toHaveBeenCalledTimes(1)
    clock += 2_000
    await dispatch(makePayload())
    expect(upload).toHaveBeenCalledTimes(2)
  })

  it('上报失败落本地队列，恢复后 flush 重发成功即出队', async () => {
    upload.mockRejectedValueOnce(new Error('network down'))
    await dispatch(makePayload({ errorMessage: 'first' }))
    expect(upload).toHaveBeenCalledTimes(1)
    expect(pendingReports()).toHaveLength(1)

    upload.mockResolvedValue({})
    await flushPendingReports()
    expect(pendingReports()).toHaveLength(0)
  })

  it('本地失败队列最多 20 条，超出丢最旧', async () => {
    upload.mockRejectedValue(new Error('down'))
    for (let index = 0; index < MAX_PENDING + 5; index += 1) {
      clock += DEBOUNCE_MS + 1_000
      await dispatch(makePayload({ errorMessage: `err-${index}` }))
    }
    expect(pendingReports()).toHaveLength(MAX_PENDING)
    expect(pendingReports()[0].errorMessage).toBe('err-5')
  })

  it('reportJsError / reportApiFailure 不抛错且走到 upload', async () => {
    reportJsError('TypeError: x', 'stack line')
    reportApiFailure({ name: 'NetworkError', message: 'timeout' } as never, '/api/v2/feed')
    await flushPendingReports()
    // 两次事件都入队（upload 成功则清空），不抛即通过
    expect(upload).toHaveBeenCalled()
  })

  it('reportRenderError 带 pageKey/releaseId 进入 RENDER_ERROR 通道', async () => {
    reportRenderError('home', 'rel_home_1', { kind: 'unknown-type', message: '暂不支持的组件' })
    await vi.waitFor(() => expect(upload).toHaveBeenCalled())
    expect(upload.mock.calls[0][0]).toMatchObject({
      errorType: 'RENDER_ERROR',
      errorMessage: '[lowcode:home@rel_home_1] [unknown-type] 暂不支持的组件',
    })
  })

  it('reportRenderError 对空 releaseId 用 no-release，不产生 @ 空串', async () => {
    reportRenderError('feed-slot', '', { kind: 'unknown-type', message: '组件缺失' })
    await vi.waitFor(() => expect(upload).toHaveBeenCalled())
    expect(upload.mock.calls[0][0]).toMatchObject({
      errorType: 'RENDER_ERROR',
      errorMessage: '[lowcode:feed-slot@no-release] [unknown-type] 组件缺失',
    })
  })
})
