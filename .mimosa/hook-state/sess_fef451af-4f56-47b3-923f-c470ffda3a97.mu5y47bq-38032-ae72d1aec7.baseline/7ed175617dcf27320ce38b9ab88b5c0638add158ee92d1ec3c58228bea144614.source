import { describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'

vi.mock('@tarojs/taro', () => ({ default: {} }))
vi.mock('@/stores/auth', () => ({ useAuthStore: () => ({ schoolId: 1 }) }))
vi.mock('@/services/api', () => ({
  contentApi: {
    getPlates: vi.fn().mockResolvedValue([]),
    toggleJoinPlate: vi.fn(),
  },
  partyApi: { list: vi.fn().mockResolvedValue({ list: [] }) },
  ratingApi: {
    objectList: vi.fn().mockResolvedValue({
      list: Array.from({ length: 11 }, (_, index) => ({ id: String(index + 1) })),
    }),
  },
  secondhandApi: { list: vi.fn().mockResolvedValue({ list: [] }) },
  activityApi: { list: vi.fn().mockResolvedValue({ list: [] }), signUp: vi.fn() },
  errandApi: { list: vi.fn().mockResolvedValue({ list: [] }) },
  request: vi.fn().mockResolvedValue({ list: [] }),
}))

describe('dynamic renderer numeric settings', () => {
  it('clamps plate grid columns to a safe positive integer', async () => {
    const mod = await import('./PlateGridBlock.vue')
    const wrapper = mount(mod.default, {
      props: {
        block: { id: 'plate', type: 'plate-grid', props: {} },
        props: { columns: '0' },
      },
    })

    await flushPromises()
    expect(wrapper.find('.plate-grid').attributes('style')).toContain('repeat(3, 1fr)')
  })

  it('clamps secondhand grid columns and page size', async () => {
    const { secondhandApi } = await import('@/services/api')
    const mod = await import('./SecondhandListBlock.vue')
    mount(mod.default, {
      props: {
        block: { id: 'secondhand', type: 'secondhand-list', props: {} },
        props: { columns: '-2', pageSize: '0' },
      },
    })

    await flushPromises()
    expect(secondhandApi.list).toHaveBeenCalledWith({ page: 1, size: 10 })
  })

  it('clamps product card columns before calculating width', async () => {
    const mod = await import('./ProductCardBlock.vue')
    const wrapper = mount(mod.default, {
      props: {
        block: { type: 'product-card', props: {} },
        props: { columns: '0' as unknown as number, products: [{ title: 'Book' }] },
      },
    })

    expect(wrapper.html()).toContain('width: calc(50% - 16rpx)')
  })

  it('clamps activity and errand page sizes', async () => {
    const { activityApi, errandApi } = await import('@/services/api')
    const activityMod = await import('./ActivitySignupListBlock.vue')
    const errandMod = await import('./ErrandListBlock.vue')

    mount(activityMod.default, {
      props: {
        block: { id: 'activity', type: 'activity-signup-list', props: {} },
        props: { pageSize: '-1' },
      },
    })
    mount(errandMod.default, {
      props: {
        block: { id: 'errand', type: 'errand-list', props: {} },
        props: { pageSize: '101' },
      },
    })

    await flushPromises()
    expect(activityApi.list).toHaveBeenCalledWith({ page: 1, pageSize: 10, state: 0, schoolId: 1 })
    expect(errandApi.list).toHaveBeenCalledWith({ page: 1, pageSize: 100 })
  })

  it('clamps party page size', async () => {
    const { partyApi } = await import('@/services/api')
    const mod = await import('./PartyListBlock.vue')
    mount(mod.default, {
      props: {
        block: { id: 'party', type: 'party-list', props: {} },
        props: { pageSize: '-1' },
      },
    })

    await flushPromises()
    expect(partyApi.list).toHaveBeenCalledWith({ page: 1, pageSize: 10 })
  })

  it('uses the standard fallback when rating page size is zero', async () => {
    const mod = await import('./RatingCardBlock.vue')
    const wrapper = mount(mod.default, {
      props: {
        block: { id: 'rating', type: 'rating-card', props: {} },
        props: { pageSize: '0' },
      },
    })

    await flushPromises()
    expect(wrapper.findAll('.rating-card')).toHaveLength(10)
  })

  it('floors and clamps rider ranking limit', async () => {
    const { request } = await import('@/services/api')
    const mod = await import('./RiderRankingBlock.vue')
    mount(mod.default, {
      props: {
        block: { id: 'rider', type: 'rider-ranking', props: {} },
        props: { limit: '1.9' },
      },
    })

    await flushPromises()
    expect(request).toHaveBeenCalledWith({ url: '/v1/rider/ranking', params: { page: 1, pageSize: 1 } })
  })
})
