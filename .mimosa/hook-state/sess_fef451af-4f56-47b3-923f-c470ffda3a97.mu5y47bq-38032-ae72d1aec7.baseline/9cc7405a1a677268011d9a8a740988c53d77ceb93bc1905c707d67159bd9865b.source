import { describe, expect, it, vi } from 'vitest'
import { mount } from '@vue/test-utils'

vi.mock('@tarojs/taro', () => ({ default: {} }))
vi.mock('@/services/api', () => ({
  partyApi: { list: vi.fn().mockResolvedValue({ list: [] }) },
}))

describe('PartyListBlock', () => {
  it('normalizes the configured page size before calling the API', async () => {
    const { partyApi } = await import('@/services/api')
    const mod = await import('./PartyListBlock.vue')

    mount(mod.default, {
      props: {
        block: { id: 'party', type: 'party-list', props: {} },
        props: { pageSize: '7' },
      },
    })

    expect(partyApi.list).toHaveBeenCalledWith({ page: 1, pageSize: 7 })
  })
})
