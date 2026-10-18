import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { createGlobalConfig } from '../../../test/mount-helper'
import Profile from './user-profile.vue'

// 页面模板文本已接 vue-i18n（admin.v2.secondhand.userProfile.*）；按全仓惯例 mock 成恒等 t()
vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (s: string) => s }) }))

vi.mock('../../api/admin', () => ({
  getSecondhandUserProfile: vi.fn(),
  lookupSecondhandUserByPhone: vi.fn(),
}))

const mockAdminApi = vi.mocked(await import('../../api/admin'), true)

const USER_ID = '018f0000-0000-7000-8000-00000000d1a1'
const profileView = {
  userId: USER_ID,
  verification: 'VERIFIED',
  listingStats: { total: 3, onSale: 1, reviewing: 1, rejected: 0, sold: 1 },
  orderStats: { buyerTotal: 2, buyerCompleted: 2, sellerTotal: 1, sellerCompleted: 0 },
  credit: { score: 100, sufficientData: true },
  recentListings: [
    { id: '018f0000-0000-7000-8000-00000000e1e1', title: 'Graduate exam papers', state: 'ON_SALE', createdAt: '2026-09-30T02:00:00Z' },
  ],
  auditedAt: '2026-09-30T04:00:00Z',
  identity: { displayName: 'Student A', phone: '13800138000', userId: USER_ID },
  listings: [{ id: 'listing-full-1', title: 'Mechanical Keyboard', state: 'ON_SALE', createdAt: '2026-09-30T02:00:00Z' }],
  orders: [{ id: 'order-full-1', orderNo: 'SH-1001', role: 'BUYER', state: 'COMPLETED', amountMinor: 9900, createdAt: '2026-09-29T02:00:00Z' }],
  errandOrders: [{ id: 'errand-1', role: 'PUBLISHER', state: 'COMPLETED_AUTO', createdAt: '2026-09-28T02:00:00Z' }],
  conversations: [{ conversationId: 'conversation-1', listingId: 'listing-full-1', messages: [{ id: 'message-1', body: 'Hello', sentAt: '2026-09-30T03:00:00Z', readStatus: 'READ', readAt: '2026-09-30T03:01:00Z', contentState: 'DESTROYED', attachmentPresent: false }] }],
  creditEvents: [{ delta: 2, reasonCode: 'TRADE_COMPLETED', sourceRef: 'order-full-1', occurredAt: '2026-09-29T04:00:00Z' }],
  ratings: { available: false, items: [] },
}

async function mountPage() {
  const wrapper = mount(Profile, createGlobalConfig())
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.clearAllMocks()
  mockAdminApi.getSecondhandUserProfile.mockResolvedValue(profileView as never)
})

describe('V2 secondhand user 360 profile', () => {
  it('starts ready without a profile and makes no request', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.phase).toBe('ready')
    expect(wrapper.vm.profile).toBeNull()
    expect(mockAdminApi.getSecondhandUserProfile).not.toHaveBeenCalled()
  })

  it('loads a profile after user ID and reason are provided', async () => {
    const wrapper = await mountPage()
    wrapper.vm.userId = USER_ID
    wrapper.vm.reason = 'complaint review audit'
    await wrapper.vm.load()
    expect(mockAdminApi.getSecondhandUserProfile).toHaveBeenCalledWith(USER_ID, 'complaint review audit')
    expect(wrapper.vm.profile?.listingStats.total).toBe(3)
    expect(wrapper.vm.profile?.credit.sufficientData).toBe(true)
    expect(wrapper.vm.profile?.recentListings).toHaveLength(1)
  })

  it('supports exact phone lookup and fills the profile ID', async () => {
    mockAdminApi.lookupSecondhandUserByPhone.mockResolvedValue({
      userId: USER_ID,
      displayName: 'Student A',
      phone: '13800138000',
      auditedAt: '2026-09-30T04:00:00Z',
    } as never)
    const wrapper = await mountPage()
    wrapper.vm.phone = '13800138000'
    wrapper.vm.reason = 'complaint review audit'
    await wrapper.vm.lookupByPhone()
    expect(mockAdminApi.lookupSecondhandUserByPhone).toHaveBeenCalledWith('13800138000', 'complaint review audit')
    expect(wrapper.vm.userId).toBe(USER_ID)
  })

  it('enters the error phase without pretending the load succeeded', async () => {
    mockAdminApi.getSecondhandUserProfile.mockRejectedValue(new Error('forbidden'))
    const wrapper = await mountPage()
    wrapper.vm.userId = USER_ID
    wrapper.vm.reason = 'complaint review audit'
    await wrapper.vm.load()
    expect(wrapper.vm.phase).toBe('error')
    expect(wrapper.vm.errorText).toContain('forbidden')
    expect(wrapper.vm.profile).toBeNull()
  })

  it('exposes the admin identity and full history data', async () => {
    const wrapper = await mountPage()
    wrapper.vm.userId = USER_ID
    wrapper.vm.reason = 'complaint review audit'
    await wrapper.vm.load()
    expect(wrapper.text()).toContain('13800138000')
    expect(wrapper.vm.profile?.identity.displayName).toBe('Student A')
    expect(wrapper.vm.profile?.listings[0]?.title).toBe('Mechanical Keyboard')
    expect(wrapper.vm.profile?.orders[0]?.orderNo).toBe('SH-1001')
    expect(wrapper.vm.profile?.errandOrders[0]?.state).toBe('COMPLETED_AUTO')
    expect(wrapper.vm.profile?.conversations[0]?.messages[0]?.contentState).toBe('DESTROYED')
    expect(wrapper.vm.profile?.conversations[0]?.messages[0]?.attachmentPresent).toBe(false)
    expect(wrapper.vm.profile?.creditEvents[0]?.reasonCode).toBe('TRADE_COMPLETED')
  })
})