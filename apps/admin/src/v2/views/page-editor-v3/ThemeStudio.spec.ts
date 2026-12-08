/**
 * 「换 UI」面板用例（2026-12-01）。
 *
 * 钉子：
 *  - 读出当前 skinPolicy 后，六套 UI 全渲染，当前那套打「当前」标；
 *  - 没填理由 / 和现在一样 都不发请求（保存链路的两个反义提示别混用）；
 *  - 应用时**只替换 skinPolicy**，底栏槽位、颜色、材质、版本原样回传（全量替换接口不能把底栏冲掉）；
 *  - FORCED 是新策略时先二次确认，取消则不发请求；
 *  - 409 重新拉取并提示，不把旧版本继续往上撞。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import type { AdminNavConfig } from '../../api/admin'

const mockAdminApi = {
  getNavConfig: vi.fn(),
  updateNavConfig: vi.fn(),
}
vi.mock('../../api/admin', () => mockAdminApi)

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
const mockElMessageBox = { confirm: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage, ElMessageBox: mockElMessageBox }))

function configBody(overrides: Partial<AdminNavConfig> = {}): AdminNavConfig {
  return {
    items: [
      { key: 'home', label: '首页', icon: 'home', path: '/v2/pages/feed/index' },
      { key: 'dm', label: '消息', icon: 'dm', path: '/v2/pages/dm-list/index' },
      { key: 'profile', label: '我的', icon: 'profile', path: '/v2/pages/profile/index' },
    ],
    backgroundColor: '#ffffff',
    color: '#999999',
    selectedColor: '#141414',
    height: 120,
    borderStyle: 'white',
    version: 7,
    glass: { fillOpacity: 20, blur: 8, darkFillOpacity: 33, enabled: true },
    skinPolicy: { skin: 'threads', policy: 'USER_CHOICE', tabBarFollowSkin: false },
    ...overrides,
  } as AdminNavConfig
}

async function mountPanel() {
  const mod = await import('./ThemeStudio.vue')
  const wrapper = mount(mod.default, {
    ...createGlobalConfig(),
    props: { modelValue: false },
  })
  await wrapper.setProps({ modelValue: true })
  await flushPromises()
  return wrapper
}

type PanelVm = {
  draft: { skin: string; policy: string; tabBarFollowSkin: boolean }
  reason: string
  apply: () => Promise<void>
  load: () => Promise<void>
}

const vmOf = (wrapper: Awaited<ReturnType<typeof mountPanel>>) => wrapper.vm as unknown as PanelVm

beforeEach(() => {
  vi.clearAllMocks()
  mockAdminApi.getNavConfig.mockResolvedValue(configBody())
  mockAdminApi.updateNavConfig.mockResolvedValue(configBody({
    version: 8,
    skinPolicy: { skin: 'sunny', policy: 'USER_CHOICE', tabBarFollowSkin: true },
  }))
  mockElMessageBox.confirm.mockResolvedValue('confirm')
})

describe('ThemeStudio', () => {
  it('打开时读当前皮肤：六套 UI 全在，当前那套打标', async () => {
    const wrapper = await mountPanel()
    expect(mockAdminApi.getNavConfig).toHaveBeenCalledTimes(1)
    expect(wrapper.findAll('[data-skin]')).toHaveLength(6)
    expect(wrapper.find('[data-skin="threads"]').classes()).toContain('is-active')
    expect(wrapper.text()).toContain('当前')
  })

  it('理由不足 2 字不发请求', async () => {
    const wrapper = await mountPanel()
    const vm = vmOf(wrapper)
    vm.draft.skin = 'sunny'
    vm.reason = '换'
    await vm.apply()
    expect(mockAdminApi.updateNavConfig).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalled()
  })

  it('未改动时不发请求（不是"保存失败"，是"无需保存"）', async () => {
    const wrapper = await mountPanel()
    const vm = vmOf(wrapper)
    vm.reason = '重新应用一次界面'
    await vm.apply()
    expect(mockAdminApi.updateNavConfig).not.toHaveBeenCalled()
    expect(mockElMessage.info).toHaveBeenCalled()
  })

  it('应用时只换 skinPolicy，底栏槽位/颜色/材质/版本原样回传', async () => {
    const wrapper = await mountPanel()
    const vm = vmOf(wrapper)
    vm.draft.skin = 'sunny'
    vm.draft.tabBarFollowSkin = true
    vm.reason = '上线明亮黄界面'
    await vm.apply()
    expect(mockAdminApi.updateNavConfig).toHaveBeenCalledTimes(1)
    const body = mockAdminApi.updateNavConfig.mock.calls[0][0]
    expect(body.expectedVersion).toBe(7)
    expect(body.reason).toBe('上线明亮黄界面')
    expect(body.items).toHaveLength(3)
    expect(body.items[0].key).toBe('home')
    expect(body.backgroundColor).toBe('#ffffff')
    expect(body.height).toBe(120)
    expect(body.glass).toMatchObject({ enabled: true })
    expect(body.skinPolicy).toEqual({ skin: 'sunny', policy: 'USER_CHOICE', tabBarFollowSkin: true })
    expect(mockElMessage.success).toHaveBeenCalled()
  })

  it('改成强制统一要先确认；取消就不发请求', async () => {
    mockElMessageBox.confirm.mockRejectedValueOnce('cancel')
    const wrapper = await mountPanel()
    const vm = vmOf(wrapper)
    vm.draft.policy = 'FORCED'
    vm.reason = '统一全站界面'
    await vm.apply()
    expect(mockElMessageBox.confirm).toHaveBeenCalledTimes(1)
    expect(mockAdminApi.updateNavConfig).not.toHaveBeenCalled()
  })

  it('409 冲突：重新拉取最新配置并提示，不继续用旧版本', async () => {
    mockAdminApi.updateNavConfig.mockRejectedValueOnce(Object.assign(new Error('conflict'), { httpStatus: 409 }))
    mockAdminApi.getNavConfig
      .mockResolvedValueOnce(configBody())
      .mockResolvedValueOnce(configBody({ version: 9, skinPolicy: { skin: 'mint', policy: 'USER_CHOICE', tabBarFollowSkin: false } }))
    const wrapper = await mountPanel()
    const vm = vmOf(wrapper)
    vm.draft.skin = 'sunny'
    vm.reason = '上线明亮黄界面'
    await vm.apply()
    await flushPromises()
    expect(mockAdminApi.getNavConfig).toHaveBeenCalledTimes(2)
    expect(mockElMessage.warning).toHaveBeenCalled()
  })
})
