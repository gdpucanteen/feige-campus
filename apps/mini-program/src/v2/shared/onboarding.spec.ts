/**
 * 新手引导本地标记单测（纯前端，无后端依赖）。
 *
 * 覆盖点：
 *  - 首次进入（存储无标记）：onboardingVisible / publishBubbleVisible 默认 true；
 *  - 已完成（存储 === true）：默认 false，不再展示；
 *  - dismissOnboarding / dismissPublishBubble：写存储 + 翻响应式 ref；
 *  - resetOnboarding：清存储 + 复位为展示态；
 *  - 存储不可用（getStorageSync throw）：退化为展示态，不崩。
 */
import { describe, expect, it, vi, beforeEach } from 'vitest'
import { ONBOARDING_DONE_KEY, ONBOARDING_PUBLISH_BUBBLE_KEY } from './onboarding'

const { taro } = vi.hoisted(() => ({
  taro: {
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
  },
}))
vi.mock('@tarojs/taro', () => ({ default: taro }))

type OnboardingModule = typeof import('./onboarding')

async function freshModule(): Promise<OnboardingModule> {
  vi.resetModules()
  return import('./onboarding')
}

beforeEach(() => {
  vi.clearAllMocks()
  taro.getStorageSync.mockReturnValue('')
})

describe('新手引导：首次进入默认展示', () => {
  it('存储无标记时，引导卡片与发布气泡均默认可见', async () => {
    const m = await freshModule()
    expect(m.onboardingVisible.value).toBe(true)
    expect(m.publishBubbleVisible.value).toBe(true)
  })

  it('存储已标记 done=true 时，引导卡片默认隐藏', async () => {
    taro.getStorageSync.mockImplementation((key: string) =>
      key === ONBOARDING_DONE_KEY ? true : '',
    )
    const m = await freshModule()
    expect(m.onboardingVisible.value).toBe(false)
  })

  it('存储已标记 publishBubble=true 时，气泡默认隐藏', async () => {
    taro.getStorageSync.mockImplementation((key: string) =>
      key === ONBOARDING_PUBLISH_BUBBLE_KEY ? true : '',
    )
    const m = await freshModule()
    expect(m.publishBubbleVisible.value).toBe(false)
  })
})

describe('看完/跳过/点气泡：写存储并关闭', () => {
  it('dismissOnboarding 写 done=true 并关闭卡片', async () => {
    const m = await freshModule()
    expect(m.onboardingVisible.value).toBe(true)
    m.dismissOnboarding()
    expect(m.onboardingVisible.value).toBe(false)
    expect(taro.setStorageSync).toHaveBeenCalledWith(ONBOARDING_DONE_KEY, true)
  })

  it('dismissPublishBubble 写 bubble=true 并关闭气泡', async () => {
    const m = await freshModule()
    expect(m.publishBubbleVisible.value).toBe(true)
    m.dismissPublishBubble()
    expect(m.publishBubbleVisible.value).toBe(false)
    expect(taro.setStorageSync).toHaveBeenCalledWith(ONBOARDING_PUBLISH_BUBBLE_KEY, true)
  })
})

describe('复位（登出/测试）', () => {
  it('resetOnboarding 清存储键并恢复展示态', async () => {
    const m = await freshModule()
    m.dismissOnboarding()
    m.dismissPublishBubble()
    expect(m.onboardingVisible.value).toBe(false)
    expect(m.publishBubbleVisible.value).toBe(false)

    m.resetOnboarding()
    expect(m.onboardingVisible.value).toBe(true)
    expect(m.publishBubbleVisible.value).toBe(true)
    expect(taro.removeStorageSync).toHaveBeenCalledWith(ONBOARDING_DONE_KEY)
    expect(taro.removeStorageSync).toHaveBeenCalledWith(ONBOARDING_PUBLISH_BUBBLE_KEY)
  })
})

describe('存储不可用降级', () => {
  it('getStorageSync throw 时退化为展示态，不崩', async () => {
    taro.getStorageSync.mockImplementation(() => {
      throw new Error('storage unavailable')
    })
    const m = await freshModule()
    expect(m.onboardingVisible.value).toBe(true)
    expect(m.publishBubbleVisible.value).toBe(true)
  })

  it('setStorageSync throw 时本次会话态仍生效，不崩', async () => {
    taro.setStorageSync.mockImplementation(() => {
      throw new Error('storage unavailable')
    })
    const m = await freshModule()
    expect(() => m.dismissOnboarding()).not.toThrow()
    expect(m.onboardingVisible.value).toBe(false)
  })
})
