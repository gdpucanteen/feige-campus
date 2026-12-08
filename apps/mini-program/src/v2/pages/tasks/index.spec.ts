import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'

const { taro, growthApi } = vi.hoisted(() => ({
  taro: {
    showToast: vi.fn(),
    getCurrentInstance: vi.fn(),
  },
  growthApi: {
    getTodayGrowthTasks: vi.fn(),
    claimGrowthTaskReward: vi.fn(),
  },
}))

vi.mock('@tarojs/taro', () => ({ default: taro }))
vi.mock('../../services/api/growth', () => growthApi)

function task(code: string, overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    code, target: 1, progress: 0, completed: false, claimed: false, rewardPoints: 5, ...overrides,
  }
}

async function mountPage(): Promise<VueWrapper<unknown>> {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, { global: { config: { warnHandler: () => undefined } } })
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.clearAllMocks()
  growthApi.getTodayGrowthTasks.mockResolvedValue({
    date: '2026-10-31',
    tasks: [
      task('POST', { progress: 2, completed: true, rewardPoints: 5 }),
      task('COMMENT', { rewardPoints: 3 }),
      task('SIGN_IN', { claimed: true, completed: true, rewardPoints: 2 }),
    ],
  })
})

describe('v2 今日任务', () => {
  it('渲染任务名/进度/奖励/领取状态；已完成可领、已领取显示禁用', async () => {
    const wrapper = await mountPage()

    expect(wrapper.text()).toContain('今日任务')
    expect(wrapper.text()).toContain('2026-10-31')
    expect(wrapper.text()).toContain('发布内容')
    expect(wrapper.text()).toContain('进度 2/1')
    expect(wrapper.text()).toContain('+5 积分')
    expect(wrapper.text()).toContain('领取')
    expect(wrapper.text()).toContain('已领取')
    expect(wrapper.text()).toContain('未完成')
    wrapper.unmount()
  })

  it('领取已完成任务：调用接口、置为已领取并提示到账积分', async () => {
    growthApi.claimGrowthTaskReward.mockResolvedValue({
      code: 'POST', rewardPoints: 5, alreadyClaimed: false, claimedAt: '2026-10-31T04:00:00Z',
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { tasks: Array<Record<string, unknown>>; claim: (t: Record<string, unknown>) => Promise<void> }

    await vm.claim(vm.tasks[0])
    await flushPromises()

    expect(growthApi.claimGrowthTaskReward).toHaveBeenCalledWith('POST')
    expect(vm.tasks[0].claimed).toBe(true)
    expect(taro.showToast).toHaveBeenCalledWith({ title: '+5 积分已到账', icon: 'none' })
    wrapper.unmount()
  })

  it('未完成任务不发起领取；领取失败提示重试', async () => {
    growthApi.claimGrowthTaskReward.mockRejectedValue(new Error('network'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      tasks: Array<Record<string, unknown>>
      claim: (t: Record<string, unknown>) => Promise<void>
    }

    await vm.claim(vm.tasks[1])
    expect(growthApi.claimGrowthTaskReward).not.toHaveBeenCalled()

    await vm.claim({ ...vm.tasks[1], completed: true })
    await flushPromises()
    expect(taro.showToast).toHaveBeenCalledWith({ title: '领取失败，请稍后重试', icon: 'none' })
    wrapper.unmount()
  })

  it('未登记任务码直出原码，不误标成"成交"', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { taskName: (code: string) => string }
    expect(vm.taskName('FUTURE_TASK')).toBe('FUTURE_TASK')
    expect(vm.taskName('FUTURE_TASK')).not.toBe(vm.taskName('TRADE'))
    wrapper.unmount()
  })

  it('加载失败：展示错误态与重试入口', async () => {
    growthApi.getTodayGrowthTasks.mockRejectedValue(new Error('network'))
    const wrapper = await mountPage()
    expect((wrapper.vm as unknown as { phase: string }).phase).toBe('error')
    expect(wrapper.text()).toContain('任务加载失败')
    wrapper.unmount()
  })
})
