import { describe, expect, it, vi, beforeEach } from 'vitest'

const { taro, content } = vi.hoisted(() => ({
  taro: { requestSubscribeMessage: vi.fn(() => Promise.resolve({})) },
  content: { listNotificationSubscriptions: vi.fn() },
}))
vi.mock('@tarojs/taro', () => ({ default: taro }))
vi.mock('../services/api/content', () => content)

/** 每个用例重新加载模块：模板表是会话级缓存，跨用例必须隔离。 */
async function loadSubscribe(): Promise<typeof import('./subscribe')> {
  vi.resetModules()
  return import('./subscribe')
}

describe('shared/subscribe（微信订阅消息授权封装）', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    delete (taro as Partial<typeof taro>).requestSubscribeMessage
    content.listNotificationSubscriptions.mockResolvedValue({ items: [] })
  })

  it('空 kinds → 不调接口，返回空结果', async () => {
    const { requestSubscribe } = await loadSubscribe()
    await expect(requestSubscribe([])).resolves.toEqual({ accepted: [], rejected: [] })
    expect(content.listNotificationSubscriptions).not.toHaveBeenCalled()
  })

  it('服务端未配置模板 → 不弹窗，全部归 rejected', async () => {
    taro.requestSubscribeMessage = vi.fn(() => Promise.resolve({}))
    const { requestSubscribe } = await loadSubscribe()
    const result = await requestSubscribe(['SOCIAL_COMMENT', 'TRADE_ORDER'])
    expect(content.listNotificationSubscriptions).toHaveBeenCalledTimes(1)
    expect(taro.requestSubscribeMessage).not.toHaveBeenCalled()
    expect(result.accepted).toEqual([])
    expect(result.rejected.sort()).toEqual(['SOCIAL_COMMENT', 'TRADE_ORDER'].sort())
  })

  it('服务端下发了模板 → 用真实模板 ID 弹窗，accept 计入 accepted，且只拉一次配置', async () => {
    content.listNotificationSubscriptions.mockResolvedValue({
      items: [{ kind: 'TRADE_ORDER', subscribeTemplateId: 'tmpl-trade-1' }],
    })
    taro.requestSubscribeMessage = vi.fn(() => Promise.resolve({ 'tmpl-trade-1': 'accept' }))
    const { requestSubscribe } = await loadSubscribe()

    const first = await requestSubscribe(['TRADE_ORDER', 'SOCIAL_COMMENT'])
    expect(taro.requestSubscribeMessage).toHaveBeenCalledWith({ tmplIds: ['tmpl-trade-1'] })
    expect(first.accepted).toEqual(['TRADE_ORDER'])
    expect(first.rejected).toEqual(['SOCIAL_COMMENT'])

    await requestSubscribe(['TRADE_ORDER'])
    expect(content.listNotificationSubscriptions).toHaveBeenCalledTimes(1)
  })

  it('配置接口失败 → 静默当作未配置，不抛错', async () => {
    content.listNotificationSubscriptions.mockRejectedValue(new Error('network down'))
    taro.requestSubscribeMessage = vi.fn(() => Promise.resolve({}))
    const { requestSubscribe } = await loadSubscribe()
    const result = await requestSubscribe(['ERRAND_ACCEPTED'])
    expect(taro.requestSubscribeMessage).not.toHaveBeenCalled()
    expect(result.rejected).toContain('ERRAND_ACCEPTED')
  })

  it('宿主无 requestSubscribeMessage（H5/测试）→ 不抛错，全部归 rejected', async () => {
    content.listNotificationSubscriptions.mockResolvedValue({
      items: [{ kind: 'ERRAND_ACCEPTED', subscribeTemplateId: 'tmpl-errand-1' }],
    })
    const { requestSubscribe } = await loadSubscribe()
    const result = await requestSubscribe(['ERRAND_ACCEPTED'])
    expect(result.accepted).toEqual([])
    expect(result.rejected).toContain('ERRAND_ACCEPTED')
  })

  it('接口 reject/抛错 → 静默不阻塞，全部归 rejected', async () => {
    content.listNotificationSubscriptions.mockResolvedValue({
      items: [{ kind: 'SOCIAL_COMMENT', subscribeTemplateId: 'tmpl-social-1' }],
    })
    taro.requestSubscribeMessage = vi.fn(() => Promise.reject(new Error('user denied')))
    const { requestSubscribe } = await loadSubscribe()
    const result = await requestSubscribe(['SOCIAL_COMMENT'])
    expect(result.accepted).toEqual([])
    expect(result.rejected).toContain('SOCIAL_COMMENT')
  })
})
