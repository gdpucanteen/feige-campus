import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, expect, it, vi } from 'vitest'

const { page, post, key } = vi.hoisted(() => ({ page: vi.fn(), post: vi.fn(), key: vi.fn() }))
vi.mock('../../services/api/client', () => ({ generateIdempotencyKey: key }))
vi.mock('../../services/api/identity', () => ({ listMySchoolSanctions: page, appealMySchoolSanction: post }))
vi.mock('@tarojs/taro', () => ({ default: { navigateTo: vi.fn() } }))
vi.mock('../../stores/session', () => ({ useSessionStore: () => ({ authenticated: true, syncFromStorage: vi.fn() }) }))

beforeEach(() => {
  page.mockReset()
  post.mockReset()
  key.mockReset()
  key.mockReturnValueOnce('appeal-key-1').mockReturnValueOnce('appeal-key-2')
})

it('loads the next page and submits an appeal for the selected receipt', async () => {
  const id = '019ae123-0000-7000-8000-000000000001'
  page.mockResolvedValueOnce({ items: [{
    sanctionId: id, actions: ['FORUM_POST_NORMAL'], actionLabels: [{ actionKey: 'forum.post.normal', label: '普通帖' }], startsAt: '2026-11-30T01:00:00Z',
    endsAt: null, revokedAt: null, publicReason: '公开理由', active: true, fulfillmentPaths: [],
  }], nextCursor: id, hasMore: true })
  page.mockResolvedValueOnce({ items: [], nextCursor: null, hasMore: false })
  post.mockResolvedValue({ sanctionId: id, version: 1, replayed: false })
  const component = await import('./index.vue')
  const wrapper = mount(component.default, {
    global: { stubs: { FeigeTopbar: true }, config: { warnHandler: () => undefined } },
  })
  await flushPromises()
  expect(wrapper.text()).toContain('公开理由')
  expect(wrapper.text()).toContain('普通帖')
  expect(wrapper.text()).not.toContain('forum.post.normal')
  await wrapper.get('[data-test="load-more"]').trigger('tap')
  await flushPromises()
  expect(page).toHaveBeenLastCalledWith({ cursor: id, limit: 20 })
  await wrapper.get('[data-test="appeal-open"]').trigger('tap')
  await wrapper.get('textarea').setValue('请复核本次处分')
  await wrapper.get('[data-test="appeal-submit"]').trigger('tap')
  await flushPromises()
  expect(post).toHaveBeenCalledWith(id,
    { reason: '请复核本次处分' }, expect.objectContaining({ idempotencyKey: expect.any(String) }))
  expect(wrapper.find('textarea').exists()).toBe(false)
})

it('shows the appeal review result and keeps the appeal form closed while a decision is open', async () => {
  const id = '019ae123-0000-7000-8000-000000000006'
  page.mockResolvedValueOnce({ items: [{
    sanctionId: id, actions: ['FORUM_POST_NORMAL'], actionLabels: [{ actionKey: 'forum.post.normal', label: '普通帖' }],
    startsAt: '2026-11-30T01:00:00Z', endsAt: null, revokedAt: null,
    publicReason: '可申诉的处分', active: true, fulfillmentPaths: [],
    appealStatus: 'OPEN', appealSubmittedAt: '2026-11-30T02:00:00Z',
    appealReviewedAt: null, appealReviewReason: null,
  }], nextCursor: null, hasMore: false })
  const component = await import('./index.vue')
  const wrapper = mount(component.default, { global: { stubs: { FeigeTopbar: true }, config: { warnHandler: () => undefined } } })
  await flushPromises()

  expect(wrapper.get('[data-test="appeal-result"]').text()).toContain('待审核')
  expect(wrapper.text()).toContain('提交时间')
  expect(wrapper.find('[data-test="appeal-open"]').exists()).toBe(false)
})

it('shows the user-visible reason and decision time for a rejected appeal', async () => {
  const id = '019ae123-0000-7000-8000-000000000007'
  page.mockResolvedValueOnce({ items: [{
    sanctionId: id, actions: ['FORUM_POST_NORMAL'], actionLabels: [{ actionKey: 'forum.post.normal', label: '普通帖' }],
    startsAt: '2026-11-30T01:00:00Z', endsAt: null, revokedAt: null,
    publicReason: '可申诉的处分', active: true, fulfillmentPaths: [],
    appealStatus: 'REJECTED', appealSubmittedAt: '2026-11-30T02:00:00Z',
    appealReviewedAt: '2026-11-30T03:00:00Z', appealReviewReason: '证据支持原处分',
  }], nextCursor: null, hasMore: false })
  const component = await import('./index.vue')
  const wrapper = mount(component.default, { global: { stubs: { FeigeTopbar: true }, config: { warnHandler: () => undefined } } })
  await flushPromises()

  expect(wrapper.get('[data-test="appeal-result"]').text()).toContain('申诉已驳回')
  expect(wrapper.get('[data-test="appeal-result"]').text()).toContain('证据支持原处分')
  expect(wrapper.get('[data-test="appeal-result"]').text()).toContain('裁决时间')
  expect(wrapper.find('[data-test="appeal-open"]').exists()).toBe(true)
})

it('keeps loaded sanctions visible when the next page fails and retries the same cursor', async () => {
  const id = '019ae123-0000-7000-8000-000000000002'
  page.mockResolvedValueOnce({ items: [{ sanctionId: id, actions: ['FORUM_POST_NORMAL'], actionLabels: [{ actionKey: 'forum.post.normal', label: '普通帖' }],
    startsAt: '2026-11-30T01:00:00Z', endsAt: null, revokedAt: null,
    publicReason: '已加载的处分', active: false, fulfillmentPaths: [] }], nextCursor: id, hasMore: true })
  page.mockRejectedValueOnce(new Error('Network error'))
  page.mockResolvedValueOnce({ items: [], nextCursor: null, hasMore: false })
  const component = await import('./index.vue')
  const wrapper = mount(component.default, { global: { stubs: { FeigeTopbar: true }, config: { warnHandler: () => undefined } } })
  await flushPromises()
  await wrapper.get('[data-test="load-more"]').trigger('tap')
  await flushPromises()
  expect(wrapper.text()).toContain('已加载的处分')
  expect(wrapper.find('[data-test="page-error"]').exists()).toBe(true)
  expect(wrapper.find('.v2-sanctions__state--error').exists()).toBe(false)
  expect(wrapper.find('[data-test="load-more"]').exists()).toBe(true)
  await wrapper.get('[data-test="load-more"]').trigger('tap')
  await flushPromises()
  expect(page).toHaveBeenNthCalledWith(3, { cursor: id, limit: 20 })
})

it('reuses the same idempotency key after an uncertain appeal response', async () => {
  const id = '019ae123-0000-7000-8000-000000000003'
  page.mockResolvedValue({ items: [{ sanctionId: id, actions: ['FORUM_POST_NORMAL'], actionLabels: [{ actionKey: 'forum.post.normal', label: '普通帖' }],
    startsAt: '2026-11-30T01:00:00Z', endsAt: null, revokedAt: null,
    publicReason: '可申诉的处分', active: true, fulfillmentPaths: [] }], nextCursor: null, hasMore: false })
  post.mockRejectedValueOnce(new Error('Network error')).mockResolvedValueOnce({ sanctionId: id, version: 1 })
  const component = await import('./index.vue')
  const wrapper = mount(component.default, { global: { stubs: { FeigeTopbar: true }, config: { warnHandler: () => undefined } } })
  await flushPromises()
  await wrapper.get('[data-test="appeal-open"]').trigger('tap')
  await wrapper.get('textarea').setValue('请复核本次处分')
  await wrapper.get('[data-test="appeal-submit"]').trigger('tap')
  await flushPromises()
  await wrapper.get('[data-test="appeal-submit"]').trigger('tap')
  await flushPromises()
  expect(post).toHaveBeenCalledTimes(2)
  expect(post.mock.calls[0]).toEqual(post.mock.calls[1])
  expect(key).toHaveBeenCalledTimes(1)
})

it('uses a new idempotency key when the appeal reason changes after a failed request', async () => {
  const id = '019ae123-0000-7000-8000-000000000004'
  page.mockResolvedValue({ items: [{ sanctionId: id, actions: ['FORUM_POST_NORMAL'], actionLabels: [{ actionKey: 'forum.post.normal', label: '普通帖' }],
    startsAt: '2026-11-30T01:00:00Z', endsAt: null, revokedAt: null,
    publicReason: '可申诉的处分', active: true, fulfillmentPaths: [] }], nextCursor: null, hasMore: false })
  post.mockRejectedValueOnce(new Error('Network error')).mockResolvedValueOnce({ sanctionId: id, version: 1 })
  const component = await import('./index.vue')
  const wrapper = mount(component.default, { global: { stubs: { FeigeTopbar: true }, config: { warnHandler: () => undefined } } })
  await flushPromises()
  await wrapper.get('[data-test="appeal-open"]').trigger('tap')
  await wrapper.get('textarea').setValue('第一次申诉理由')
  await wrapper.get('[data-test="appeal-submit"]').trigger('tap')
  await flushPromises()
  expect(wrapper.find('.v2-sanctions__inline-error').text()).toContain('提交失败')
  await wrapper.get('textarea').setValue('修正后的申诉理由')
  await wrapper.get('[data-test="appeal-submit"]').trigger('tap')
  await flushPromises()
  expect(post.mock.calls[0]?.[2]?.idempotencyKey).toBe('appeal-key-1')
  expect(post.mock.calls[1]?.[2]?.idempotencyKey).toBe('appeal-key-2')
  expect(key).toHaveBeenCalledTimes(2)
})

it('retries the first page after a load failure and names buyer and seller order links separately', async () => {
  const id = '019ae123-0000-7000-8000-000000000005'
  page.mockRejectedValueOnce(new Error('Network error'))
  page.mockResolvedValueOnce({ items: [{ sanctionId: id, actions: ['SECONDHAND_ORDER_BUY'], actionLabels: [],
    startsAt: '2026-11-30T01:00:00Z', endsAt: null, revokedAt: null,
    publicReason: '订单限制', active: false, fulfillmentPaths: [
      '/v2/pages-trade/secondhand-order/index?tab=BUYER',
      '/v2/pages-trade/secondhand-order/index?tab=SELLER',
    ] }], nextCursor: null, hasMore: false })
  const component = await import('./index.vue')
  const wrapper = mount(component.default, { global: { stubs: { FeigeTopbar: true }, config: { warnHandler: () => undefined } } })
  await flushPromises()
  expect(wrapper.text()).toContain('处分记录加载失败')
  await wrapper.get('.v2-sanctions__retry').trigger('tap')
  await flushPromises()
  expect(page).toHaveBeenCalledTimes(2)
  expect(wrapper.text()).toContain('其他限制')
  expect(wrapper.text()).toContain('买入订单')
  expect(wrapper.text()).toContain('卖出订单')
})
