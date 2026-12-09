import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { createGlobalConfig } from '../../../test/mount-helper'
import { V2ApiError } from '../../api/client'
import CampusDirectorySettings from './CampusDirectorySettings.vue'

const api = vi.hoisted(() => ({ getSecondhandCampuses: vi.fn(), saveSecondhandCampuses: vi.fn() }))
vi.mock('../../api/secondhandCampuses', () => api)

const campus = { id: '018d359e-7825-7000-8000-000000000001', name: '东校区', enabled: true }

beforeEach(() => {
  vi.resetAllMocks()
  api.getSecondhandCampuses.mockResolvedValue({ version: 3, campuses: [campus] })
})

afterEach(() => { sessionStorage.clear() })

it('停用现有校区保留 ID，新增校区省略 ID，保存响应更新选项', async () => {
  const wrapper = mount(CampusDirectorySettings, createGlobalConfig())
  await flushPromises()
  const vm = wrapper.vm as unknown as {
    draft: { id?: string; name: string; enabled: boolean }[]
    reason: string
    save: () => Promise<void>
  }
  vm.draft[0].enabled = false
  vm.draft.push({ name: ' 西校区 ', enabled: true })
  vm.reason = '新增西区并停用东区'
  const campuses = [
    { ...campus, enabled: false },
    { id: '018d359e-7825-7000-8000-000000000002', name: '西校区', enabled: true },
  ]
  api.saveSecondhandCampuses.mockResolvedValue({ version: 4, campuses })
  await vm.save()
  expect(api.saveSecondhandCampuses).toHaveBeenCalledWith({
    expectedVersion: 3, reason: '新增西区并停用东区',
    campuses: [{ ...campus, enabled: false }, { name: '西校区', enabled: true }],
  }, expect.objectContaining({ assertCurrent: expect.any(Function) }))
  expect(wrapper.emitted('change')?.at(-1)).toEqual([campuses])
  wrapper.unmount()
})

it('并发冲突后须读取最新版本才能再次保存', async () => {
  const wrapper = mount(CampusDirectorySettings, createGlobalConfig())
  await flushPromises()
  const vm = wrapper.vm as unknown as { reason: string; save: () => Promise<void>; load: () => Promise<void> }
  vm.reason = '变更校区名称'
  api.saveSecondhandCampuses.mockRejectedValueOnce(new V2ApiError({ httpStatus: 409, code: 'CONFLICT',
    number: 409, message: '版本冲突', traceId: '', retryable: false, details: {}, envelope: true }))
  await vm.save()
  await vm.save()
  expect(api.saveSecondhandCampuses).toHaveBeenCalledTimes(1)
  api.getSecondhandCampuses.mockResolvedValueOnce({ version: 4, campuses: [campus] })
  await vm.load()
  vm.reason = '重新核对校区信息'
  api.saveSecondhandCampuses.mockResolvedValue({ version: 5, campuses: [campus] })
  await vm.save()
  expect(api.saveSecondhandCampuses).toHaveBeenLastCalledWith(expect.objectContaining({ expectedVersion: 4 }), expect.any(Object))
  wrapper.unmount()
})

it('切换学校后拒绝提交旧学校目录', async () => {
  sessionStorage.setItem('v2_access_token', 'school-a')
  const wrapper = mount(CampusDirectorySettings, createGlobalConfig())
  await flushPromises()
  const vm = wrapper.vm as unknown as { reason: string; save: () => Promise<void> }
  sessionStorage.setItem('v2_access_token', 'school-b')
  vm.reason = '旧学校的变更'
  await vm.save()
  expect(api.saveSecondhandCampuses).not.toHaveBeenCalled()
  expect(wrapper.emitted('change')?.at(-1)).toEqual([[]])
  wrapper.unmount()
})
