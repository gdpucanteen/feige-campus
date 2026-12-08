import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, expect, it, vi } from 'vitest'
import { createGlobalConfig } from '@/test/mount-helper'

const api = vi.hoisted(() => ({
  listSchoolSanctionAppeals: vi.fn(),
  decideSchoolSanctionAppeal: vi.fn(),
}))
vi.mock('../../api/admin', () => api)

const appeal = (appealVersion = 1) => ({
  appealId: '019ae123-0000-7000-8000-000000000011',
  sanctionId: '019ae123-0000-7000-8000-000000000012',
  subjectId: '019ae123-0000-7000-8000-000000000013',
  reason: '请核实处分事实',
  status: 'OPEN',
  submittedAt: '2026-11-30T01:00:00Z',
  reviewerId: null,
  reviewedAt: null,
  reviewReason: null,
  appealVersion,
  sanctionVersion: 3,
  actions: ['forum.post.normal'],
  actionLabels: [{ actionKey: 'forum.post.normal', label: '普通帖' }],
  startsAt: '2026-11-29T01:00:00Z',
  endsAt: null,
  revokedAt: null,
  publicReason: '禁止发布普通帖',
})

beforeEach(() => {
  vi.clearAllMocks()
  api.listSchoolSanctionAppeals.mockResolvedValue({ items: [appeal()], nextCursor: null, hasMore: false })
})

it('shows localized action labels and submits the selected decision with MFA and both versions', async () => {
  api.decideSchoolSanctionAppeal.mockResolvedValue({ ...appeal(), status: 'UPHELD' })
  const component = await import('./index.vue')
  const wrapper = mount(component.default, createGlobalConfig())
  await flushPromises()

  expect(wrapper.text()).toContain('普通帖')
  expect(wrapper.text()).not.toContain('forum.post.normal')
  wrapper.vm.openDecision(appeal(), true)
  wrapper.vm.reviewReason = '申诉成立，处分已解除'
  wrapper.vm.otpCode = '123456'
  await wrapper.vm.confirm()

  expect(api.decideSchoolSanctionAppeal).toHaveBeenCalledWith(appeal().appealId, {
    expectedAppealVersion: 1,
    expectedSanctionVersion: 3,
    uphold: true,
    reviewReason: '申诉成立，处分已解除',
    otpCode: '123456',
  })
})

it('replaces the open dialog row with reloaded versions after a decision conflict', async () => {
  api.decideSchoolSanctionAppeal.mockRejectedValueOnce(new Error('version conflict'))
  api.listSchoolSanctionAppeals
    .mockResolvedValueOnce({ items: [appeal(1)], nextCursor: null, hasMore: false })
    .mockResolvedValueOnce({ items: [appeal(2)], nextCursor: null, hasMore: false })
  const component = await import('./index.vue')
  const wrapper = mount(component.default, createGlobalConfig())
  await flushPromises()
  wrapper.vm.openDecision(appeal(1), false)
  wrapper.vm.reviewReason = '申诉材料不足'

  await wrapper.vm.confirm()

  expect(wrapper.vm.activeRow?.appealVersion).toBe(2)
  expect(api.listSchoolSanctionAppeals).toHaveBeenCalledTimes(2)
})
