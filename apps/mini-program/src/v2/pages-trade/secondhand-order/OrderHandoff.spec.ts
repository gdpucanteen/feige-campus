import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import OrderHandoff from './OrderHandoff.vue'

const mocks = vi.hoisted(() => ({
  get: vi.fn(), issue: vi.fn(), revoke: vi.fn(), verify: vi.fn(), modal: vi.fn(), scanCode: vi.fn(), qr: vi.fn(), generation: 0,
  identityChanged: undefined as (() => void) | undefined,
}))

vi.mock('@tarojs/taro', () => ({ default: { showModal: mocks.modal, scanCode: mocks.scanCode } }))
vi.mock('qrcode', () => ({ default: { toDataURL: mocks.qr } }))
vi.mock('../../i18n', () => ({ useMiniI18n: () => ({
  t: (key: string, params?: { count?: number }) => params?.count === undefined ? key : `${key}:${params.count}`,
}) }))
vi.mock('../../pages/shared/page-utils', () => ({ formatDateTime: (value: string) => value }))
vi.mock('../../services/api/client', () => ({
  currentIdentityGeneration: () => mocks.generation,
  onTokensLifecycle: (callback: () => void) => {
    mocks.identityChanged = callback
    return () => { mocks.identityChanged = undefined }
  },
  V2ApiError: class extends Error {},
}))
vi.mock('../../services/api/secondhand-handoff', () => ({
  getSecondhandHandoff: mocks.get, issueSecondhandHandoff: mocks.issue,
  revokeSecondhandHandoff: mocks.revoke, verifySecondhandHandoff: mocks.verify,
}))

const notIssued = { status: 'NOT_ISSUED', version: 0, remainingAttempts: 0 }
const issued = { status: 'ACTIVE', version: 1, remainingAttempts: 5,
  expiresAt: new Date(Date.now() + 600_000).toISOString() }

describe('OrderHandoff', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    mocks.qr.mockResolvedValue('data:image/png;base64,handoff-qr')
    mocks.generation = 0
    mocks.identityChanged = undefined
  })

  it('requires the buyer to affirm inspection and erases a revoked code', async () => {
    mocks.get.mockResolvedValue(notIssued)
    mocks.modal.mockResolvedValueOnce({ confirm: false }).mockResolvedValueOnce({ confirm: true })
    mocks.issue.mockResolvedValue({ ...issued, code: '12345678' })
    mocks.revoke.mockResolvedValue({ status: 'REVOKED', version: 2, remainingAttempts: 0 })
    const wrapper = mount(OrderHandoff, { props: { orderId: 'order-1', buyer: true, phase: 'SHIPPED' } })
    await wrapper.find('button').trigger('tap')
    await flushPromises()
    await wrapper.findAll('button').find((button) => button.text() === 'mini.secondhandHandoff.issue')!.trigger('tap')
    await flushPromises()
    expect(mocks.issue).not.toHaveBeenCalled()
    await wrapper.findAll('button').find((button) => button.text() === 'mini.secondhandHandoff.issue')!.trigger('tap')
    await flushPromises()
    expect(mocks.issue).toHaveBeenCalledWith('order-1', 0, expect.objectContaining({ assertCurrent: expect.any(Function) }))
    expect(wrapper.text()).toContain('12345678')
    await wrapper.findAll('button').find((button) => button.text() === 'mini.secondhandHandoff.revoke')!.trigger('tap')
    await flushPromises()
    expect(mocks.revoke).toHaveBeenCalledWith('order-1', 1, expect.any(Object))
    expect(wrapper.text()).not.toContain('12345678')
    wrapper.unmount()
  })

  it('shows the seller the persisted failure count and emits only after a verified response', async () => {
    mocks.get.mockResolvedValue(issued)
    mocks.verify.mockResolvedValueOnce({ ...issued, version: 2, remainingAttempts: 4 })
      .mockResolvedValueOnce({ status: 'VERIFIED', version: 3, verifiedAt: '2026-12-05T10:00:00Z', remainingAttempts: 0 })
    const wrapper = mount(OrderHandoff, { props: { orderId: 'order-1', buyer: false, phase: 'SHIPPED' } })
    await wrapper.find('button').trigger('tap')
    await flushPromises()
    await wrapper.find('input').setValue('22222222')
    await wrapper.findAll('button').find((button) => button.text() === 'mini.secondhandHandoff.verify')!.trigger('tap')
    await flushPromises()
    expect(mocks.verify).toHaveBeenCalledWith('order-1', 1, '22222222', expect.any(Object))
    expect(wrapper.text()).toContain('mini.secondhandHandoff.invalid:4')
    expect(wrapper.emitted('verified')).toBeUndefined()
    await wrapper.find('input').setValue('12345678')
    await wrapper.findAll('button').find((button) => button.text() === 'mini.secondhandHandoff.verify')!.trigger('tap')
    await flushPromises()
    expect(mocks.verify).toHaveBeenLastCalledWith('order-1', 2, '12345678', expect.any(Object))
    expect(wrapper.emitted('verified')).toHaveLength(1)
    wrapper.unmount()
  })

  it('shows a scannable buyer QR containing the current order and code', async () => {
    mocks.get.mockResolvedValue({ ...issued, code: '12345678' })
    const wrapper = mount(OrderHandoff, { props: { orderId: 'order-1', buyer: true, phase: 'SHIPPED' } })
    await wrapper.find('button').trigger('tap')
    await flushPromises()
    expect(mocks.qr).toHaveBeenCalledWith(JSON.stringify({ orderId: 'order-1', code: '12345678' }),
      expect.objectContaining({ width: 240, margin: 2 }))
    expect(wrapper.find('image').attributes('src')).toBe('data:image/png;base64,handoff-qr')
    wrapper.unmount()
  })

  it('scans and verifies only a valid code for the currently displayed order', async () => {
    mocks.get.mockResolvedValue(issued)
    mocks.scanCode.mockResolvedValue({ result: JSON.stringify({ orderId: 'order-1', code: '12345678' }) })
    mocks.verify.mockResolvedValue({ status: 'VERIFIED', version: 2, verifiedAt: '2026-12-05T10:00:00Z', remainingAttempts: 0 })
    const wrapper = mount(OrderHandoff, { props: { orderId: 'order-1', buyer: false, phase: 'SHIPPED' } })
    await wrapper.find('button').trigger('tap')
    await flushPromises()
    await wrapper.findAll('button').find((button) => button.text().includes('mini.secondhandHandoff.scan'))?.trigger('tap')
    await flushPromises()
    expect(mocks.scanCode).toHaveBeenCalledWith({ onlyFromCamera: true, scanType: ['qrCode'] })
    expect(mocks.verify).toHaveBeenCalledWith('order-1', 1, '12345678', expect.any(Object))
    expect(wrapper.emitted('verified')).toHaveLength(1)
    wrapper.unmount()
  })

  it('emits a buyer rejection shortcut without issuing a handoff code', async () => {
    mocks.get.mockResolvedValue(notIssued)
    const wrapper = mount(OrderHandoff, { props: { orderId: 'order-1', buyer: true, phase: 'SHIPPED' } })
    await wrapper.find('button').trigger('tap')
    await flushPromises()
    await wrapper.findAll('button').find((button) => button.text().includes('mini.secondhandHandoff.rejectForSupport'))?.trigger('tap')
    expect(wrapper.emitted('rejection')).toHaveLength(1)
    expect(mocks.issue).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it.each([
    ['a different order', JSON.stringify({ orderId: 'order-2', code: '12345678' })],
    ['a malformed code', JSON.stringify({ orderId: 'order-1', code: '12A45678' })],
    ['non-JSON data', '12345678'],
  ])('rejects scanned data for %s without calling the verify API', async (_label, result) => {
    mocks.get.mockResolvedValue(issued)
    mocks.scanCode.mockResolvedValue({ result })
    const wrapper = mount(OrderHandoff, { props: { orderId: 'order-1', buyer: false, phase: 'SHIPPED' } })
    await wrapper.find('button').trigger('tap')
    await flushPromises()
    await wrapper.findAll('button').find((button) => button.text().includes('mini.secondhandHandoff.scan'))?.trigger('tap')
    await flushPromises()
    expect(mocks.verify).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('mini.secondhandHandoff.invalidQr')
    wrapper.unmount()
  })

  it('clears sensitive in-flight results when switching schools or accounts', async () => {
    let release: ((data: unknown) => void) | undefined
    mocks.get.mockImplementation(() => new Promise(resolve => { release = resolve }))
    const wrapper = mount(OrderHandoff, { props: { orderId: 'order-1', buyer: true, phase: 'SHIPPED' } })
    await wrapper.find('button').trigger('tap')
    mocks.generation++
    mocks.identityChanged?.()
    expect(release).toBeDefined()
    release!({ ...issued, code: '12345678' })
    await flushPromises()
    expect(wrapper.text()).not.toContain('12345678')
    expect(wrapper.find('button').exists()).toBe(false)
    wrapper.unmount()
  })
})
