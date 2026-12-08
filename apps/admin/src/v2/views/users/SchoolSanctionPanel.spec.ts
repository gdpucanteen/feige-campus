import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, expect, it, vi } from 'vitest'
import { createGlobalConfig } from '@/test/mount-helper'

const api = vi.hoisted(() => ({
  listUserSanctions: vi.fn(), previewUserSanction: vi.fn(), createUserSanction: vi.fn(), revokeUserSanction: vi.fn(),
}))
vi.mock('../../api/admin', () => api)
vi.mock('../../api/client', () => ({ generateIdempotencyKey: () => 'sanction-attempt-key' }))

const subjectId = '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001'
const sanctionId = '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0002'
const actionOptions = [{
  key: 'forum.post.normal', label: '普通帖', requirements: '发布动作生效', baseline: 'CONDITIONAL / CONDITIONAL', authorized: true,
}]
const page = (items: unknown[], hasMore = false, nextCursor: string | null = null) => ({ items, hasMore, nextCursor })

beforeEach(() => {
  vi.resetAllMocks()
  api.listUserSanctions.mockResolvedValue(page([]))
  api.previewUserSanction.mockResolvedValue({
    subjectId, startsAt: '2026-11-30T10:00:00Z', endsAt: null,
    actions: [{ actionKey: 'forum.post.normal', label: '普通帖', overlappingSanctions: 1 }],
    appealPath: '/api/v2/me/sanctions', fulfillmentPaths: [],
  })
  api.createUserSanction.mockResolvedValue({ sanctionId, version: 1, replayed: false })
  api.revokeUserSanction.mockResolvedValue({ sanctionId, version: 2, replayed: false })
})

async function panel() {
  const module = await import('./SchoolSanctionPanel.vue')
  const wrapper = mount(module.default, {
    props: { subjectId, canManage: true, actionOptions },
    global: createGlobalConfig(),
  })
  await flushPromises()
  return wrapper
}

it('requires impact preview before creating and refreshes history after success', async () => {
  const wrapper = await panel()
  await wrapper.get('input[type="checkbox"]').setValue(true)
  await wrapper.get('input[type="datetime-local"]').setValue('2026-11-30T10:00')
  await wrapper.get('[data-test="public-reason"]').setValue('违反校规')
  await wrapper.get('[data-test="evidence"]').setValue('核验材料')
  await wrapper.get('[data-test="case"]').setValue('CASE-11D')
  expect(wrapper.get('button[type="submit"]').attributes('disabled')).toBeDefined()

  await wrapper.get('[data-test="preview"]').trigger('click')
  await flushPromises()
  expect(api.previewUserSanction).toHaveBeenCalledWith(subjectId, expect.objectContaining({
    sourceType: 'ADMIN_USER_DIRECTORY', sourceId: subjectId, sourceRole: 'SUBJECT',
    actions: ['forum.post.normal'], publicReason: '违反校规', internalEvidence: '核验材料', caseReference: 'CASE-11D',
  }))
  expect(wrapper.text()).toContain('重叠处分 1 条')
  await wrapper.get('form').trigger('submit')
  await flushPromises()
  expect(api.createUserSanction).toHaveBeenCalledWith(subjectId, expect.objectContaining({
    actions: ['forum.post.normal'], caseReference: 'CASE-11D',
  }), expect.objectContaining({ idempotencyKey: 'sanction-attempt-key' }))
  expect(api.listUserSanctions).toHaveBeenCalledTimes(2)
})

it('uses the selected history version to revoke only that sanction', async () => {
  api.listUserSanctions.mockResolvedValueOnce(page([{
    sanctionId, subjectId, actions: ['FORUM_POST_NORMAL'], startsAt: '2026-11-30T10:00:00Z',
    endsAt: null, revokedAt: null, publicReason: '校规处分', internalEvidence: '案件材料',
    caseReference: 'CASE-11D', operatorId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0003', version: 7,
  }])).mockResolvedValueOnce(page([]))
  const wrapper = await panel()
  await wrapper.get('[data-test="revoke-open"]').trigger('click')
  await wrapper.get('[data-test="public-reason"]').setValue('复核后解除')
  await wrapper.get('[data-test="evidence"]').setValue('复核记录')
  await wrapper.get('[data-test="case"]').setValue('CASE-11D-R')
  await wrapper.get('form').trigger('submit')
  await flushPromises()
  expect(api.revokeUserSanction).toHaveBeenCalledWith(subjectId, sanctionId, expect.objectContaining({
    expectedVersion: 7, publicReason: '复核后解除', caseReference: 'CASE-11D-R',
  }), expect.objectContaining({ idempotencyKey: 'sanction-attempt-key' }))
})

it('keeps action-specific permissions visible and prevents unauthorized action selection', async () => {
  const wrapper = mount((await import('./SchoolSanctionPanel.vue')).default, {
    props: { subjectId, canManage: true, actionOptions: [{ ...actionOptions[0], authorized: false }] },
    global: createGlobalConfig(),
  })
  await flushPromises()
  expect(wrapper.text()).toContain('缺少此动作权限')
  expect(wrapper.get('input[type="checkbox"]').attributes('disabled')).toBeDefined()
})
