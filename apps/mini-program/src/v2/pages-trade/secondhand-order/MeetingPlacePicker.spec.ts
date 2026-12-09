import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import MeetingPlacePicker from './MeetingPlacePicker.vue'
import OrderMeetingDetails from './OrderMeetingDetails.vue'

const api = vi.hoisted(() => ({
  directory: vi.fn(), slots: vi.fn(), order: vi.fn(), negotiations: vi.fn(), propose: vi.fn(), decide: vi.fn(),
  me: vi.fn(), key: vi.fn(() => 'meeting-key-01'), generation: 0,
  changeIdentity: undefined as (() => void) | undefined,
}))

vi.mock('../../i18n', () => ({ useMiniI18n: () => ({ t: (key: string) => key }) }))
vi.mock('../../services/api/client', () => ({
  currentIdentityGeneration: () => api.generation,
  generateIdempotencyKey: () => api.key(),
  onTokensLifecycle: (listener: () => void) => {
    api.changeIdentity = listener
    return () => { api.changeIdentity = undefined }
  },
}))
vi.mock('../../services/api/secondhand-meeting', () => ({
  listSecondhandMeetingPlaces: api.directory, listSecondhandMeetingSlots: api.slots, getSecondhandOrderMeeting: api.order,
}))
vi.mock('../../services/api/secondhand-meeting-negotiations', () => ({
  getSecondhandMeetingNegotiations: api.negotiations,
  proposeSecondhandMeetingChange: api.propose,
  decideSecondhandMeetingChange: api.decide,
}))
vi.mock('../../services/api/identity', () => ({ me: api.me }))

const date = '2026-12-05T02:00:00Z'
const location = { code: 'LIBRARY', campus: '主校区', name: '图书馆', location: '南门服务台' }
const directory = { policyVersion: 2, timeZone: 'Asia/Shanghai', places: [location] }
const slots = { policyVersion: 2, slots: [{ at: date, localLabel: '12-05 10:00 +08:00' }] }
const snapshot = { placeCode: 'LIBRARY', campus: location.campus, placeName: location.name, location: location.location,
  timeZone: 'Asia/Shanghai', at: date, policyVersion: 2 }

function choose(element: Element, index: string | number) {
  element.dispatchEvent(new CustomEvent('change', { detail: { value: index } }))
}

describe('公共面交点预约', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    api.generation = 0
    api.changeIdentity = undefined
    api.key.mockReturnValue('meeting-key-01')
    api.me.mockResolvedValue({ userId: 'buyer-id' })
  })

  it('selects a server-provided time and emits the exact order snapshot input', async () => {
    api.directory.mockImplementation(async (scope: { assertCurrent(): void }) => { scope.assertCurrent(); return directory })
    api.slots.mockImplementation(async (_code: string, scope: { assertCurrent(): void }) => { scope.assertCurrent(); return slots })
    const wrapper = mount(MeetingPlacePicker, { props: { disabled: false } })
    await wrapper.find('button').trigger('tap')
    await flushPromises()
    choose(wrapper.find('picker').element, '99')
    await flushPromises()
    expect(api.slots).not.toHaveBeenCalled()
    choose(wrapper.find('picker').element, 0)
    await flushPromises()
    expect(api.slots).toHaveBeenCalledWith('LIBRARY', expect.objectContaining({ assertCurrent: expect.any(Function) }))
    expect(wrapper.text()).toContain('南门服务台')
    choose(wrapper.findAll('picker')[1]!.element, 0)
    await flushPromises()
    expect(wrapper.emitted('update:modelValue')?.at(-1)).toEqual([{
      placeCode: 'LIBRARY', policyVersion: 2, at: date,
    }])
    await wrapper.setProps({ modelValue: { placeCode: 'LIBRARY', policyVersion: 2, at: date }, disabled: true })
    expect(wrapper.text()).toContain('12-05 10:00 +08:00')
    expect(wrapper.find('button').attributes('disabled')).toBeDefined()
    await wrapper.setProps({ disabled: false })
    await wrapper.find('button').trigger('tap')
    expect(wrapper.emitted('update:modelValue')?.at(-1)).toEqual([undefined])
    wrapper.unmount()
  })

  it('offers retries for connectivity and policy changes, and renders honest empty states', async () => {
    api.directory.mockRejectedValueOnce(new Error('disconnected'))
      .mockResolvedValueOnce({ ...directory, places: [] }).mockResolvedValue(directory)
    api.slots.mockRejectedValueOnce(new Error('weak network'))
      .mockResolvedValueOnce({ ...slots, slots: [] }).mockResolvedValueOnce({ ...slots, policyVersion: 3 })
    const wrapper = mount(MeetingPlacePicker, { props: { disabled: false } })
    await wrapper.find('button').trigger('tap')
    await flushPromises()
    expect(wrapper.text()).toContain('mini.secondhandMeeting.retry')
    await wrapper.find('button').trigger('tap')
    await flushPromises()
    expect(wrapper.text()).toContain('mini.secondhandMeeting.empty')
    await wrapper.find('button').trigger('tap')
    await wrapper.find('button').trigger('tap')
    await flushPromises()
    choose(wrapper.find('picker').element, 0)
    await flushPromises()
    expect(wrapper.text()).toContain('mini.secondhandMeeting.retry')
    choose(wrapper.find('picker').element, 0)
    await flushPromises()
    expect(wrapper.text()).toContain('mini.secondhandMeeting.slotsEmpty')
    choose(wrapper.find('picker').element, 0)
    await flushPromises()
    expect(wrapper.findAll('picker')).toHaveLength(0)
    expect(wrapper.text()).toContain('mini.secondhandMeeting.retry')
    wrapper.unmount()
  })

  it('discards a late school directory and prevents transport replay after switching accounts', async () => {
    let release: ((value: typeof directory) => void) | undefined
    api.directory.mockImplementation(() => new Promise(resolve => { release = resolve }))
    const wrapper = mount(MeetingPlacePicker, { props: { disabled: false } })
    await wrapper.find('button').trigger('tap')
    expect(wrapper.text()).toContain('mini.common.loading')
    api.changeIdentity?.()
    expect(wrapper.find('button').exists()).toBe(false)
    api.generation++
    api.changeIdentity?.()
    const scope = api.directory.mock.calls[0]![0]
    expect(() => scope.assertCurrent()).toThrow('meeting picker session changed')
    expect(release).toBeDefined()
    release!(directory)
    await flushPromises()
    expect(wrapper.find('picker').exists()).toBe(false)
    wrapper.unmount()
  })

  it('lets only the invited counterparty accept and keeps a rejected proposal from replacing the current location', async () => {
    const pending = { version: 2, eventId: 'proposal-1', actorId: 'seller-id', action: 'PROPOSE', status: 'PENDING',
      at: date, intent: { placeCode: null, campus: '北校区', name: '公用集合点', location: '两人可见的位置',
        timeZone: 'Asia/Shanghai', at: date, policyVersion: 0, privateLocation: true } }
    api.negotiations.mockResolvedValue({ current: snapshot, revision: 2, available: false, canReschedule: true,
      events: [{ ...pending, version: 1, action: 'BASELINE', status: 'ACCEPTED', actorId: 'buyer-id' }, pending] })
    api.me.mockResolvedValue({ userId: 'buyer-id' })
    api.decide.mockResolvedValue({ current: snapshot, revision: 3, available: false, canReschedule: true,
      events: [{ ...pending, version: 1, action: 'BASELINE', status: 'ACCEPTED', actorId: 'buyer-id' },
        pending, { ...pending, version: 3, eventId: 'rejected-1', action: 'REJECT', status: 'REJECTED', intent: undefined }] })
    const wrapper = mount(OrderMeetingDetails, { props: { orderId: 'order-1' } })
    await flushPromises()
    expect(wrapper.text()).toContain('两人可见的位置')
    expect(wrapper.text()).toContain('mini.secondhandMeeting.accept')
    expect(wrapper.findAll('button').find(button => button.text() === 'mini.secondhandMeeting.accept')!
      .attributes('disabled')).toBeUndefined()
    await wrapper.findAll('button').find(button => button.text() === 'mini.secondhandMeeting.reject')!.trigger('tap')
    await flushPromises()
    expect(api.decide).toHaveBeenCalledWith('order-1', { expectedRevision: 2, decision: 'REJECT' },
      expect.objectContaining({ idempotencyKey: 'meeting-key-01' }))
    expect(wrapper.text()).toContain('两人可见的位置')
    expect(wrapper.text()).toContain('mini.secondhandMeeting.rejected')
    expect(wrapper.text()).not.toContain('mini.secondhandMeeting.accept')
    wrapper.unmount()
  })

  it('lets only the proposer withdraw a pending change and preserves the current appointment', async () => {
    const pending = { version: 2, eventId: 'proposal-1', actorId: 'buyer-id', action: 'PROPOSE', status: 'PENDING',
      at: date, intent: { placeCode: null, campus: '北校区', name: '公用集合点', location: '两人可见的位置',
        timeZone: 'Asia/Shanghai', at: date, policyVersion: 0, privateLocation: true } }
    api.negotiations.mockResolvedValue({ current: snapshot, revision: 2, available: true, canReschedule: true,
      events: [{ ...pending, version: 1, action: 'BASELINE', status: 'ACCEPTED' }, pending] })
    api.me.mockResolvedValue({ userId: 'buyer-id' })
    api.decide.mockResolvedValue({ current: snapshot, revision: 3, available: true, canReschedule: true,
      events: [{ ...pending, version: 1, action: 'BASELINE', status: 'ACCEPTED' }, pending,
        { ...pending, version: 3, eventId: 'withdrawn-1', action: 'WITHDRAW', status: 'WITHDRAWN', intent: undefined }] })
    const wrapper = mount(OrderMeetingDetails, { props: { orderId: 'order-1' } })
    await flushPromises()
    expect(wrapper.text()).toContain('mini.secondhandMeeting.withdraw')
    expect(wrapper.findAll('button').some(button => button.text() === 'mini.secondhandMeeting.accept')).toBe(false)
    await wrapper.findAll('button').find(button => button.text() === 'mini.secondhandMeeting.withdraw')!.trigger('tap')
    await flushPromises()
    expect(api.decide).toHaveBeenCalledWith('order-1', { expectedRevision: 2, decision: 'WITHDRAW' },
      expect.objectContaining({ idempotencyKey: 'meeting-key-01' }))
    expect(wrapper.text()).toContain('mini.secondhandMeeting.withdrawn')
    expect(wrapper.text()).toContain('两人可见的位置')
    wrapper.unmount()
  })

  it('hides accepting a private proposal when private rescheduling is disabled and keeps rejection available', async () => {
    const pending = { version: 2, eventId: 'proposal-1', actorId: 'seller-id', action: 'PROPOSE', status: 'PENDING',
      at: date, intent: { placeCode: null, campus: '北校区', name: '公用集合点', location: '两人可见的位置',
        timeZone: 'Asia/Shanghai', at: date, policyVersion: 0, privateLocation: true } }
    api.negotiations.mockResolvedValue({ current: snapshot, revision: 2, available: false, canReschedule: true,
      privateReschedulingAllowed: false, events: [pending] })
    api.me.mockResolvedValue({ userId: 'buyer-id' })
    const wrapper = mount(OrderMeetingDetails, { props: { orderId: 'order-1' } })
    await flushPromises()
    expect(wrapper.findAll('button').some(button => button.text() === 'mini.secondhandMeeting.accept')).toBe(false)
    expect(wrapper.text()).toContain('mini.secondhandMeeting.reject')
    wrapper.unmount()
  })

  it('submits a private proposal with the school form revision and preserves the same form values during conflict feedback', async () => {
    api.negotiations.mockResolvedValue({ current: snapshot, revision: 1, available: false, canReschedule: true,
      events: [{ version: 1, eventId: 'baseline-1', actorId: 'buyer-id', action: 'BASELINE', status: 'ACCEPTED', at: date }] })
    api.me.mockResolvedValue({ userId: 'buyer-id' })
    api.propose.mockResolvedValue({ current: snapshot, revision: 2, available: false, canReschedule: true,
      events: [{ version: 1, eventId: 'baseline-1', actorId: 'buyer-id', action: 'BASELINE', status: 'ACCEPTED', at: date },
        { version: 2, eventId: 'proposal-2', actorId: 'buyer-id', action: 'PROPOSE', status: 'PENDING', at: date,
          intent: { ...snapshot, privateLocation: true } }] })
    const wrapper = mount(OrderMeetingDetails, { props: { orderId: 'order-1' } })
    await flushPromises()
    await wrapper.findAll('button').find(button => button.text() === 'mini.secondhandMeeting.change')!.trigger('tap')
    const inputs = wrapper.findAll('input')
    await inputs[0]!.setValue('公共集合点')
    await wrapper.findAll('textarea')[0]!.setValue('北校区')
    await wrapper.findAll('textarea')[1]!.setValue('有监控的公共广场入口')
    await wrapper.findAll('button').find(button => button.text() === 'mini.secondhandMeeting.propose')!.trigger('tap')
    await flushPromises()
    expect(api.propose).toHaveBeenCalledWith('order-1', expect.objectContaining({
      expectedRevision: 1, privateCampus: '北校区', privateName: '公共集合点',
      privateLocation: '有监控的公共广场入口', privateTimeZone: expect.any(String), at: expect.any(String),
    }), expect.objectContaining({ idempotencyKey: 'meeting-key-01' }))
    expect(wrapper.text()).toContain('mini.secondhandMeeting.proposed')
    wrapper.unmount()
  })

  it('does not expose the negotiation or send late responses after access denial and account switching', async () => {
    api.negotiations.mockRejectedValueOnce(new Error('forbidden'))
    api.me.mockResolvedValueOnce({ userId: 'buyer-id' })
    const denied = mount(OrderMeetingDetails, { props: { orderId: 'other-order' } })
    await flushPromises()
    expect(denied.text()).toBe('')
    denied.unmount()

    let resolveHistory: ((value: unknown) => void) | undefined
    api.negotiations.mockImplementationOnce(() => new Promise(resolve => { resolveHistory = resolve }))
    api.me.mockResolvedValueOnce({ userId: 'buyer-id' })
    const switched = mount(OrderMeetingDetails, { props: { orderId: 'order-1' } })
    api.generation++
    api.changeIdentity?.()
    const calls = api.negotiations.mock.calls.at(-1)!
    expect(() => calls[1].assertCurrent()).toThrow('meeting negotiation session changed')
    expect(resolveHistory).toBeDefined()
    resolveHistory!({ current: snapshot, revision: 1, available: true, events: [] })
    await flushPromises()
    expect(switched.text()).toBe('')
    switched.unmount()
  })

  it('retains school-local times for both current and proposed appointments and clears old user history on switch', async () => {
    api.negotiations.mockResolvedValue({ current: snapshot, revision: 2, available: true,
      events: [{ version: 1, eventId: 'baseline-1', actorId: 'buyer-id', action: 'BASELINE', status: 'ACCEPTED', at: date,
        intent: { ...snapshot, privateLocation: false } }] })
    api.me.mockResolvedValue({ userId: 'buyer-id' })
    const wrapper = mount(OrderMeetingDetails, { props: { orderId: 'order-1' } })
    await flushPromises()
    expect(wrapper.text()).toContain('Asia/Shanghai')
    expect(wrapper.text()).toContain('mini.secondhandMeeting.original')
    api.generation++
    api.changeIdentity?.()
    await flushPromises()
    expect(wrapper.text()).toBe('')
    wrapper.unmount()
  })
})
