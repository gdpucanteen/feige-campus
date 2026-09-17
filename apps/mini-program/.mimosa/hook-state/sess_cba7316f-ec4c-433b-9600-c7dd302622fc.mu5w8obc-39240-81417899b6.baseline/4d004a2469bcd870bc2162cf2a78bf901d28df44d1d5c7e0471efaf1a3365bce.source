import { describe, expect, it, vi } from 'vitest'
import { mount } from '@vue/test-utils'

vi.mock('@tarojs/taro', () => ({ default: {} }))
vi.mock('@/services/api', () => ({
  ratingApi: {
    objectList: vi.fn().mockResolvedValue({
      list: Array.from({ length: 11 }, (_, index) => ({ id: String(index + 1), name: `Object ${index + 1}` })),
    }),
  },
}))
vi.mock('@/stores/auth', () => ({ useAuthStore: () => ({ schoolId: 1 }) }))

describe('RatingCardBlock', () => {
  it('falls back to the default page size for invalid legacy values', async () => {
    const mod = await import('./RatingCardBlock.vue')
    const wrapper = mount(mod.default, {
      props: {
        block: { id: 'rating', type: 'rating-card', props: {} },
        props: { pageSize: 'invalid' },
      },
    })

    await vi.waitFor(() => expect(wrapper.findAll('.rating-card')).toHaveLength(10))
  })
})
