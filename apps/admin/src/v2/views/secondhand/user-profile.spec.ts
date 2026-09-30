import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig } from '../../../test/mount-helper'
import Profile from './user-profile.vue'

vi.mock('../../api/admin', () => ({
  getSecondhandUserProfile: vi.fn(),
}))

const mockAdminApi = vi.mocked(await import('../../api/admin'), true)

const profileView = {
  userId: '018f0000-0000-7000-8000-00000000d1a1',
  verification: 'VERIFIED',
  listingStats: { total: 3, onSale: 1, reviewing: 1, rejected: 0, sold: 1 },
  orderStats: { buyerTotal: 2, buyerCompleted: 2, sellerTotal: 1, sellerCompleted: 0 },
  credit: { score: 100, sufficientData: true },
  recentListings: [
    { id: '018f0000-0000-7000-8000-00000000e1e1', title: '考研真题', state: 'ON_SALE',
      createdAt: '2026-09-30T02:00:00Z' },
  ],
  auditedAt: '2026-09-30T04:00:00Z',
}

const USER_ID = '018f0000-0000-7000-8000-00000000d1a1'

async function mountPage() {
  const wrapper = mount(Profile, createGlobalConfig())
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.clearAllMocks()
  mockAdminApi.getSecondhandUserProfile.mockResolvedValue(profileView as never)
})

describe('用户二手 360° 档案（V2）', () => {
  it('初始相位 ready 且无档案：等待输入，不发请求', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.phase).toBe('ready')
    expect(wrapper.vm.profile).toBeNull()
    expect(mockAdminApi.getSecondhandUserProfile).not.toHaveBeenCalled()
  })

  it('输入 ID+理由后加载：档案与统计就位', async () => {
    const wrapper = await mountPage()
    wrapper.vm.userId = USER_ID
    wrapper.vm.reason = '投诉处置核查'
    await wrapper.vm.load()
    expect(mockAdminApi.getSecondhandUserProfile).toHaveBeenCalledWith(USER_ID, '投诉处置核查')
    expect(wrapper.vm.profile?.listingStats.total).toBe(3)
    expect(wrapper.vm.profile?.credit.sufficientData).toBe(true)
    expect(wrapper.vm.profile?.recentListings).toHaveLength(1)
  })

  it('加载失败进错误相位；不伪装成功', async () => {
    mockAdminApi.getSecondhandUserProfile.mockRejectedValue(new Error('无权限'))
    const wrapper = await mountPage()
    wrapper.vm.userId = USER_ID
    wrapper.vm.reason = '投诉处置核查'
    await wrapper.vm.load()
    expect(wrapper.vm.phase).toBe('error')
    expect(wrapper.vm.errorText).toContain('无权限')
    expect(wrapper.vm.profile).toBeNull()
  })
})
