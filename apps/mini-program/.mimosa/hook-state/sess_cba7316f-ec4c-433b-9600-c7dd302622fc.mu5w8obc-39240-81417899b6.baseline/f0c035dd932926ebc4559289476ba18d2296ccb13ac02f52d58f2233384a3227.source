import { describe, expect, it, vi } from 'vitest'
import { mount } from '@vue/test-utils'

vi.mock('@tarojs/taro', () => ({ default: { showToast: vi.fn() } }))
vi.mock('@/services/api', () => ({
  userApi: {
    checkIn: vi.fn(),
    getCheckinStatus: vi.fn().mockResolvedValue({}),
  },
}))

describe('SignCalendarBlock', () => {
  it('normalizes string day settings before rendering and comparing days', async () => {
    const mod = await import('./SignCalendarBlock.vue')
    const wrapper = mount(mod.default, {
      props: {
        block: { id: 'sign', type: 'sign-calendar', props: {} },
        props: { totalDays: '3', continuousDays: '2' },
      },
    })

    expect(wrapper.findAll('.sign-cal__day')).toHaveLength(3)
    expect(wrapper.findAll('.sign-cal__day--today')).toHaveLength(1)
  })
})
