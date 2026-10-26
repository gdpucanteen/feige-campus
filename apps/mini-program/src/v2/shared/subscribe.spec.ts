import { describe, expect, it, vi, beforeEach } from 'vitest'
import { requestSubscribe, type SubscribeKind } from './subscribe'

const { taro } = vi.hoisted(() => ({
  taro: { requestSubscribeMessage: vi.fn(() => Promise.resolve({})) },
}))
vi.mock('@tarojs/taro', () => ({ default: taro }))

describe('shared/subscribe（微信订阅消息授权封装）', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    delete (taro as Partial<typeof taro>).requestSubscribeMessage
  })

  it('空 kinds → 不调接口，返回空结果', async () => {
    await expect(requestSubscribe([])).resolves.toEqual({ accepted: [], rejected: [] })
  })

  it('所有类型模板 ID 未配置（本地占位为空）→ 不弹窗，全部归 rejected', async () => {
    taro.requestSubscribeMessage = vi.fn(() => Promise.resolve({}))
    const result = await requestSubscribe(['SOCIAL_COMMENT', 'TRADE_ORDER'])
    expect(taro.requestSubscribeMessage).not.toHaveBeenCalled()
    expect(result.accepted).toEqual([])
    expect(result.rejected.sort()).toEqual(['SOCIAL_COMMENT', 'TRADE_ORDER'].sort())
  })

  it('宿主无 requestSubscribeMessage（H5/测试）→ 不抛错，全部归 rejected', async () => {
    const result = await requestSubscribe(['ERRAND_ACCEPTED' as SubscribeKind])
    expect(result.accepted).toEqual([])
    expect(result.rejected).toContain('ERRAND_ACCEPTED')
  })

  it('接口 reject/抛错 → 静默不阻塞，全部归 rejected', async () => {
    taro.requestSubscribeMessage = vi.fn(() => Promise.reject(new Error('user denied')))
    const result = await requestSubscribe(['SOCIAL_COMMENT' as SubscribeKind])
    expect(result.accepted).toEqual([])
    expect(result.rejected).toContain('SOCIAL_COMMENT')
  })
})
