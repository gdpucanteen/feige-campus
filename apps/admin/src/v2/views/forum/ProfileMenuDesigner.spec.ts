/**
 * “我的”页入口低代码编排器（2026-11-22）。
 *
 * 钉子：
 *  - 打开即读 profile.menuLayout + profile.menuItems，坏配置回落完整 23 项；
 *  - 拖拽/上下移只改内存顺序，不改动其他入口，不改 path；
 *  - 改名与目标页变化会连同理由落成 profile.menuItems JSON；
 *  - 无变化不发请求，避免制造空变更记录。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import { V2ApiError } from '../../api/client'
import type { AdminForumSettings } from '../../api/admin'

const mockApi = {
  getForumSettings: vi.fn(),
  updateForumSettings: vi.fn(),
}
vi.mock('../../api/admin', () => mockApi)

const mockMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
const mockBox = { confirm: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockMessage, ElMessageBox: mockBox }))

function settingsBody(overrides: Record<string, number | string> = {}): AdminForumSettings {
  return {
    values: {
      'profile.menuLayout': 5,
      'profile.menuItems': '',
      ...overrides,
    },
    version: 7,
    updatedAt: '2026-11-22T10:00:00Z',
  }
}

async function mountDesigner() {
  const mod = await import('./ProfileMenuDesigner.vue')
  const wrapper = mount(mod.default, {
    props: { modelValue: true },
    ...createGlobalConfig(),
  })
  await flushPromises()
  return wrapper
}

type DesignerVm = {
  items: { key: string; group: string; label: string; path: string }[]
  layout: number
  dirty: boolean
  conflict: boolean
  saveError: string
  reason: string
  save: () => Promise<void>
  reloadLatest: () => Promise<void>
  onDragStart: (event: DragEvent, item: { key: string; group: string }) => void
  onDragOver: (group: string, index: number) => void
  onDrop: (group: string, index: number) => void
  moveWithinGroup: (item: { key: string; group: string }, delta: number) => void
  resetToDefault: () => void
  requestClose: () => Promise<void>
}

beforeEach(() => {
  vi.clearAllMocks()
  mockBox.confirm.mockReset()
  mockBox.confirm.mockResolvedValue(undefined)
  mockApi.getForumSettings.mockResolvedValue(settingsBody())
  mockApi.updateForumSettings.mockResolvedValue({ ...settingsBody(), version: 8 })
})

describe('我的页入口低代码编排器', () => {
  it('打开即读服务端配置：版式 5 + 完整 23 项，初始无变更', async () => {
    const wrapper = await mountDesigner()
    const vm = wrapper.vm as unknown as DesignerVm
    expect(vm.layout).toBe(5)
    expect(vm.items).toHaveLength(23)
    expect(vm.items.every((item) => item.label === '')).toBe(true)
    expect(vm.dirty).toBe(false)
    expect(mockApi.getForumSettings).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('坏 menuItems 落回完整默认菜单，不半套渲染', async () => {
    mockApi.getForumSettings.mockResolvedValueOnce(settingsBody({ 'profile.menuItems': '{oops' }))
    const wrapper = await mountDesigner()
    expect((wrapper.vm as unknown as DesignerVm).items).toHaveLength(23)
    wrapper.unmount()
  })

  it('拖拽跨组：被拖入口换组并落到目标索引，其他入口不丢', async () => {
    const wrapper = await mountDesigner()
    const vm = wrapper.vm as unknown as DesignerVm
    const settings = vm.items.find((item) => item.key === 'settings')!
    const event = { dataTransfer: { setData: vi.fn(), effectAllowed: '' } } as unknown as DragEvent
    vm.onDragStart(event, settings)
    vm.onDragOver('trade', 0)
    vm.onDrop('trade', 0)
    const moved = vm.items.find((item) => item.key === 'settings')!
    expect(moved.group).toBe('trade')
    expect(vm.items).toHaveLength(23)
    expect(vm.items.filter((item) => item.group === 'trade')[0]!.key).toBe('settings')
    expect(vm.dirty).toBe(true)
    wrapper.unmount()
  })

  it('上下移按钮走同一落点算法', async () => {
    const wrapper = await mountDesigner()
    const vm = wrapper.vm as unknown as DesignerVm
    const account = vm.items.filter((item) => item.group === 'account')
    const second = account[1]!
    vm.moveWithinGroup(second, -1)
    expect(vm.items.filter((item) => item.group === 'account')[0]!.key).toBe(second.key)
    wrapper.unmount()
  })

  it('改名 + 改目标页 + 改版式 → 一次提交两个键并带理由', async () => {
    const wrapper = await mountDesigner()
    const vm = wrapper.vm as unknown as DesignerVm
    const settings = vm.items.find((item) => item.key === 'settings')!
    settings.label = '账号设置'
    settings.path = '/v2/pages/help/index'
    vm.layout = 4
    vm.reason = '按运营要求调整'
    await vm.save()
    expect(mockApi.updateForumSettings).toHaveBeenCalledTimes(1)
    const payload = mockApi.updateForumSettings.mock.calls[0]![0] as {
      expectedVersion: number
      reason: string
      overrides: Record<string, number | string>
    }
    expect(payload.expectedVersion).toBe(7)
    expect(payload.reason).toBe('按运营要求调整')
    expect(payload.overrides['profile.menuLayout']).toBe(4)
    const saved = JSON.parse(String(payload.overrides['profile.menuItems']))
    expect(saved.find((item: { key: string }) => item.key === 'settings')).toMatchObject({
      label: '账号设置',
      path: '/v2/pages/help/index',
    })
    expect(saved).toHaveLength(23)
    expect(mockMessage.success).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('无变化不发请求；恢复默认会重新变 dirty', async () => {
    const wrapper = await mountDesigner()
    const vm = wrapper.vm as unknown as DesignerVm
    await vm.save()
    expect(mockApi.updateForumSettings).not.toHaveBeenCalled()
    expect(mockMessage.warning).toHaveBeenCalled()
    vm.layout = 6
    expect(vm.dirty).toBe(true)
    vm.resetToDefault()
    expect(vm.items).toHaveLength(23)
    expect(vm.layout).toBe(1)
    wrapper.unmount()
  })

  it('无改动时关闭不弹确认，直接通知父级收起', async () => {
    const wrapper = await mountDesigner()
    const vm = wrapper.vm as unknown as DesignerVm
    await vm.requestClose()
    expect(mockBox.confirm).not.toHaveBeenCalled()
    expect(wrapper.emitted('update:modelValue')?.at(-1)).toEqual([false])
    wrapper.unmount()
  })

  it('有未保存改动时关闭先确认；取消则留在弹窗，确认才收起', async () => {
    const wrapper = await mountDesigner()
    const vm = wrapper.vm as unknown as DesignerVm
    vm.layout = 6
    mockBox.confirm.mockRejectedValueOnce(new Error('cancel'))
    await vm.requestClose()
    expect(mockBox.confirm).toHaveBeenCalledTimes(1)
    expect(wrapper.emitted('update:modelValue')).toBeUndefined()

    mockBox.confirm.mockResolvedValueOnce(undefined)
    await vm.requestClose()
    expect(wrapper.emitted('update:modelValue')?.at(-1)).toEqual([false])
    wrapper.unmount()
  })

  it('409 不关窗、不丢改动：锁住保存，确认后重新加载最新配置', async () => {
    const wrapper = await mountDesigner()
    const vm = wrapper.vm as unknown as DesignerVm
    const settings = vm.items.find((item) => item.key === 'settings')!
    settings.label = '冲突前改名'
    mockApi.updateForumSettings.mockRejectedValueOnce(new V2ApiError({
      code: 'OPTIMISTIC_LOCK_CONFLICT',
      number: 409,
      httpStatus: 409,
      message: '设置已被他人更新',
      traceId: 'trace-conflict',
      retryable: false,
      details: {},
      envelope: true,
    }))
    await vm.save()
    expect(vm.conflict).toBe(true)
    expect(vm.saveError).toBe('')
    expect(vm.dirty).toBe(true)
    expect(vm.items.find((item) => item.key === 'settings')?.label).toBe('冲突前改名')
    expect(wrapper.emitted('update:modelValue')).toBeUndefined()
    expect(mockMessage.success).not.toHaveBeenCalled()

    mockApi.getForumSettings.mockResolvedValueOnce({ ...settingsBody(), version: 8 })
    await vm.reloadLatest()
    expect(mockBox.confirm).toHaveBeenCalled()
    expect(vm.conflict).toBe(false)
    expect(vm.dirty).toBe(false)
    expect(vm.items.find((item) => item.key === 'settings')?.label).toBe('')
    wrapper.unmount()
  })

  it('500 保留弹窗和改动，给出持久失败提示；重试可成功', async () => {
    const wrapper = await mountDesigner()
    const vm = wrapper.vm as unknown as DesignerVm
    const settings = vm.items.find((item) => item.key === 'settings')!
    settings.label = '失败后仍保留'
    mockApi.updateForumSettings.mockRejectedValueOnce(new V2ApiError({
      code: 'INTERNAL_ERROR',
      number: 500,
      httpStatus: 500,
      message: '服务短暂不可用',
      traceId: 'trace-500',
      retryable: true,
      details: {},
      envelope: true,
    }))
    await vm.save()
    expect(vm.conflict).toBe(false)
    expect(vm.saveError).toContain('服务短暂不可用')
    expect(vm.dirty).toBe(true)
    expect(vm.items.find((item) => item.key === 'settings')?.label).toBe('失败后仍保留')
    expect(wrapper.emitted('update:modelValue')).toBeUndefined()

    await vm.save()
    expect(mockApi.updateForumSettings).toHaveBeenCalledTimes(2)
    expect(vm.saveError).toBe('')
    expect(wrapper.emitted('update:modelValue')?.at(-1)).toEqual([false])
    wrapper.unmount()
  })
})
