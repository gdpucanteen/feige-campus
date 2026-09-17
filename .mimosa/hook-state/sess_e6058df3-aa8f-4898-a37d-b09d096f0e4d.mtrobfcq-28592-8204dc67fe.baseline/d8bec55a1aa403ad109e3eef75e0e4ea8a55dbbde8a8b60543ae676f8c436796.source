import { describe, expect, it, vi } from 'vitest'
import { mount } from '@vue/test-utils'

vi.mock('@tarojs/taro', () => ({ default: {} }))
vi.mock('@/services/api', () => ({
  operationApi: { courseList: vi.fn().mockResolvedValue([]) },
}))
vi.mock('@/stores/auth', () => ({ useAuthStore: () => ({ schoolId: 1 }) }))

describe('ScheduleTableBlock', () => {
  it('treats a legacy string weekStart of zero as Sunday-first', async () => {
    const mod = await import('./ScheduleTableBlock.vue')
    const wrapper = mount(mod.default, {
      props: {
        block: { id: 'schedule', type: 'schedule-table', props: {} },
        props: { weekStart: '0' },
      },
    })

    expect(wrapper.findAll('.schedule-table__day-label')[0].text()).toBe('日')
  })
})
