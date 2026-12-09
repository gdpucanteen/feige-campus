import { flushPromises, mount } from '@vue/test-utils'
import { expect, it, vi } from 'vitest'
import { createGlobalConfig } from '../../../test/mount-helper'
import MeetingPlaceSettings from './MeetingPlaceSettings.vue'

vi.mock('../../api/secondhandMeeting', () => ({
  getSecondhandMeetingPolicy: vi.fn(),
  saveSecondhandMeetingPolicy: vi.fn(),
}))

const api = vi.mocked(await import('../../api/secondhandMeeting'))

it('loads the private rescheduling switch and saves it with the current policy version', async () => {
  const policy = { version: 4, enabled: true, timeZone: 'Asia/Shanghai', places: [], privateReschedulingAllowed: true }
  api.getSecondhandMeetingPolicy.mockResolvedValue(policy)
  api.saveSecondhandMeetingPolicy.mockResolvedValue({ ...policy, version: 5, privateReschedulingAllowed: false })
  const wrapper = mount(MeetingPlaceSettings, createGlobalConfig())
  await wrapper.find('button').trigger('click')
  await flushPromises()
  const vm = wrapper.vm as unknown as { configuration: typeof policy; reason: string; save: () => Promise<void> }
  expect(vm.configuration.privateReschedulingAllowed).toBe(true)
  vm.configuration.privateReschedulingAllowed = false
  vm.reason = '本校改约使用公共地点'
  await vm.save()
  expect(api.saveSecondhandMeetingPolicy).toHaveBeenCalledWith({
    expectedVersion: 4, enabled: true, timeZone: 'Asia/Shanghai', places: [],
    privateReschedulingAllowed: false, reason: '本校改约使用公共地点',
  })
  expect(vm.configuration.version).toBe(5)
  wrapper.unmount()
})

it('保留旧地点的手填校区，仅在运营员选择目录后替换标签', async () => {
  api.getSecondhandMeetingPolicy.mockResolvedValue({
    version: 4, enabled: true, timeZone: 'Asia/Shanghai', privateReschedulingAllowed: true,
    places: [{ code: 'P1', campus: '旧标签', name: '图书馆', location: '大厅', enabled: true, windows: [] }],
  })
  const wrapper = mount(MeetingPlaceSettings, {
    ...createGlobalConfig(),
    props: { campuses: [{ id: 'campus-a', name: '东校区', enabled: true }] },
  })
  await wrapper.find('button').trigger('click')
  await flushPromises()
  const select = wrapper.findAllComponents({ name: 'ElSelect' })[0]
    ?? wrapper.findComponent('select')
  const vm = wrapper.vm as unknown as { configuration: { places: { campus: string }[] } }
  expect(vm.configuration.places[0].campus).toBe('旧标签')
  select.vm.$emit('update:modelValue', '东校区')
  expect(vm.configuration.places[0].campus).toBe('东校区')
  wrapper.unmount()
})
