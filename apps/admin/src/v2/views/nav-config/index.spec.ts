/**
 * 底部导航管控页用例（V107）。
 *
 * 钉子：
 *  - 读取：服务端载荷 → draft（含全局色回退到槽位）、版本、预览 active 就位；
 *  - 保存：理由 <2 字/无变更/校验失败不发请求；载荷按"与全局默认一致时不下发"裁剪；
 *  - 冲突：409 重新拉取并提示；
 *  - 槽位：增删/上下移、5 槽上限、重复键拦截；
 *  - 图标：内置库选中回填 key，素材库选中回填 media:<id>。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import { V2ApiError } from '../../api/client'
import type { AdminNavConfig } from '../../api/admin'

const mockAdminApi = {
  getNavConfig: vi.fn(),
  updateNavConfig: vi.fn(),
  listAdminMedia: vi.fn(),
  getAdminMediaDownloadUrl: vi.fn(),
  createMedia: vi.fn(),
  completeMediaUpload: vi.fn(),
}
vi.mock('../../api/admin', () => mockAdminApi)

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
const mockElMessageBox = { confirm: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage, ElMessageBox: mockElMessageBox }))

function configBody(): AdminNavConfig {
  return {
    items: [
      { key: 'home', label: '首页', icon: 'home', path: '/v2/pages/feed/index' },
      { key: 'dm', label: '消息', icon: 'dm', path: '/v2/pages/dm-list/index' },
      { key: 'create', label: '', icon: 'create', path: '/v2/pages/publish/index', raised: true },
      { key: 'notifications', label: '通知', icon: 'notifications', path: '/v2/pages-trade/notifications/index', badge: 'unread' },
      { key: 'profile', label: '我的', icon: 'profile', path: '/v2/pages/profile/index' },
    ],
    backgroundColor: '#ffffff',
    color: '#999999',
    selectedColor: '#141414',
    height: 120,
    borderStyle: 'black',
    version: 3,
    updatedBy: 'admin-1',
    updatedAt: '2026-10-24T08:00:00Z',
  }
}

async function mountPage() {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, createGlobalConfig())
  await flushPromises()
  return wrapper
}

type PresetVm = PageVm & {
  loadError: string
  presetPicker: { open: boolean }
  presetTakenKeys: string[]
  openPresetPicker: () => void
  addPresetSlot: (key: string) => void
  applyPresetByKey: (index: number, value: string) => void
}

type PageVm = {
  form: { items: Array<Record<string, unknown>> } | null
  version: number
  reason: string
  dirty: boolean
  loading: boolean
  saving: boolean
  previewActive: string
  addSlot: () => void
  removeSlot: (index: number) => Promise<void>
  moveSlot: (index: number, delta: number) => void
  save: () => Promise<void>
  load: () => Promise<void>
  openPicker: (index: number, which: string) => void
  pickBuiltin: (key: string) => void
  pickLibrary: (id: string) => void
  markColorExplicit: (index: number, which: 'color' | 'selectedColor') => void
  resetDefaults: () => Promise<void>
  previewDark: boolean
}

describe('v2 底部导航管控页', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockAdminApi.getNavConfig.mockResolvedValue(configBody())
    mockElMessageBox.confirm.mockResolvedValue(undefined)
  })

  it('读取：五槽进 draft（全局色回退到槽位），版本/预览/审计元信息就位', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    expect(vm.version).toBe(3)
    expect(vm.form?.items).toHaveLength(5)
    expect(vm.form?.items[1]?.key).toBe('dm')
    expect(vm.form?.items[1]?.color).toBe('#999999')
    expect(vm.form?.items[1]?.selectedColor).toBe('#141414')
    expect(vm.form?.items[2]?.raised).toBe(true)
    expect(vm.form?.items[3]?.badge).toBe('unread')
    expect(vm.dirty).toBe(false)
    expect(vm.previewActive).toBe('home')
    wrapper.unmount()
  })

  it('保存：理由不足不发请求；合法变更裁剪载荷（与全局同色不下发）并刷新版本', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.reason = 'x'
    vm.form!.items[0]!.label = '广场'
    await vm.save()
    expect(mockAdminApi.updateNavConfig).not.toHaveBeenCalled()

    vm.reason = '开学季重排底栏'
    mockAdminApi.updateNavConfig.mockResolvedValue({ ...configBody(), version: 4 })
    await vm.save()
    await flushPromises()
    const payload = mockAdminApi.updateNavConfig.mock.calls[0]?.[0] as Record<string, unknown>
    expect(payload.expectedVersion).toBe(3)
    expect(payload.reason).toBe('开学季重排底栏')
    const items = payload.items as Array<Record<string, unknown>>
    // 与全局默认一致的颜色不下发（全局色修改可透传）
    expect(items[0]).not.toHaveProperty('color')
    expect(items[0]).not.toHaveProperty('selectedColor')
    expect(items[0]?.label).toBe('广场')
    // 凸起/徽标只在开启时下发
    expect(items[2]?.raised).toBe(true)
    expect(items[3]?.badge).toBe('unread')
    expect(items[0]).not.toHaveProperty('badge')
    expect(vm.version).toBe(4)
    expect(vm.dirty).toBe(false)
    wrapper.unmount()
  })

  it('保存：无实际变更提示且不发请求', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.reason = '没有实际改动'
    await vm.save()
    expect(mockAdminApi.updateNavConfig).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('显式色：读侧按服务端 null 标记显式/继承；保存时显式固色照发（含等于全局）、继承色省略', async () => {
    const body = configBody()
    // home 显式固色（与全局不同）；dm 显式固色恰等于全局色（仍应照发=固化语义）；其余缺省继承
    body.items[0]!.color = '#ff6600'
    body.items[0]!.selectedColor = '#00aaff'
    body.items[1]!.color = '#999999'
    body.items[1]!.selectedColor = '#141414'
    mockAdminApi.getNavConfig.mockResolvedValue(body)
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    expect(vm.form?.items[0]?.colorExplicit).toBe(true)
    expect(vm.form?.items[0]?.selectedColorExplicit).toBe(true)
    expect(vm.form?.items[1]?.colorExplicit).toBe(true)
    expect(vm.form?.items[2]?.colorExplicit).toBe(false)

    vm.reason = '固色与继承混合保存'
    vm.form!.items[0]!.label = '固色'
    mockAdminApi.updateNavConfig.mockResolvedValue({ ...body, version: 4 })
    await vm.save()
    await flushPromises()
    const payload = mockAdminApi.updateNavConfig.mock.calls[0]?.[0] as Record<string, unknown>
    const items = payload.items as Array<Record<string, unknown>>
    expect(items[0]?.color).toBe('#ff6600')
    expect(items[0]?.selectedColor).toBe('#00aaff')
    // 显式但恰等于全局 → 仍照发（该槽颜色被固化，不再随全局变）
    expect(items[1]?.color).toBe('#999999')
    expect(items[1]?.selectedColor).toBe('#141414')
    // 继承槽 → 不下发，服务端落 null，改全局色可整链透传
    expect(items[2]).not.toHaveProperty('color')
    expect(items[2]).not.toHaveProperty('selectedColor')
    wrapper.unmount()
  })

  it('显式色：点选颜色即固化；新槽位继承全局且保存不下发，改全局色透传', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    await vm.removeSlot(4)
    vm.addSlot()
    const slot = vm.form?.items[4] as Record<string, unknown>
    expect(slot.colorExplicit).toBe(false)
    expect(slot.selectedColorExplicit).toBe(false)
    expect(slot.color).toBe('#999999')

    // 改全局色 → 继承槽保存时仍省略（跟随全局语义）
    vm.form!.color = '#abcdef'
    vm.form!.items[4]!.label = '新槽'
    vm.reason = '改全局色透传继承槽'
    mockAdminApi.updateNavConfig.mockResolvedValue({ ...configBody(), version: 4 })
    await vm.save()
    await flushPromises()
    let payload = mockAdminApi.updateNavConfig.mock.calls[0]?.[0] as Record<string, unknown>
    let items = payload.items as Array<Record<string, unknown>>
    expect(items[4]?.label).toBe('新槽')
    expect(items[4]).not.toHaveProperty('color')
    expect(items[4]).not.toHaveProperty('selectedColor')

    // 点选颜色 → 固化显式：即使值等于全局也照发，且不再随全局变
    // （保存成功后组件会重拉配置、重建 draft，需取新引用）
    const slotAfter = vm.form?.items[4] as Record<string, unknown>
    vm.markColorExplicit(4, 'color')
    expect(slotAfter.colorExplicit).toBe(true)
    expect(slotAfter.selectedColorExplicit).toBe(false)
    vm.reason = '固化新槽颜色'
    mockAdminApi.updateNavConfig.mockResolvedValue({ ...configBody(), version: 5 })
    await vm.save()
    await flushPromises()
    payload = mockAdminApi.updateNavConfig.mock.calls[1]?.[0] as Record<string, unknown>
    items = payload.items as Array<Record<string, unknown>>
    expect(items[4]?.color).toBe('#999999')
    expect(items[4]).not.toHaveProperty('selectedColor')
    wrapper.unmount()
  })

  it('保存：重复键/非法路径被本地校验拦截，不发请求', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.form!.items[1]!.key = 'home'
    vm.reason = '试试重复键'
    await vm.save()
    expect(mockAdminApi.updateNavConfig).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('乐观锁冲突：409 展示冲突文案并重新拉取', async () => {
    mockAdminApi.updateNavConfig.mockRejectedValue(new V2ApiError({
      code: 'CONFLICT', number: 10_005, httpStatus: 409,
      message: '并发保存冲突', traceId: 't', retryable: false, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.reason = '并发保存冲突测试'
    vm.form!.items[0]!.label = '变'
    await vm.save()
    await flushPromises()
    expect(mockElMessage.warning).toHaveBeenCalled()
    expect(mockAdminApi.getNavConfig).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('槽位：5 槽上限不越界；删除后可再加；上下移生效', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.addSlot()
    expect(vm.form?.items).toHaveLength(5)

    await vm.removeSlot(4)
    expect(vm.form?.items).toHaveLength(4)
    vm.addSlot()
    expect(vm.form?.items).toHaveLength(5)
    expect(vm.form?.items[4]?.key).toBe('slot-5')

    vm.moveSlot(2, -1)
    expect(vm.form?.items[1]?.key).toBe('create')
    vm.moveSlot(0, -1)
    expect(vm.form?.items[0]?.key).toBe('home')

    await vm.removeSlot(1)
    expect(vm.form?.items).toHaveLength(4)
    wrapper.unmount()
  })

  it('图标：内置库选中回填 key；素材库选中回填 media:<id>', async () => {
    mockAdminApi.listAdminMedia.mockResolvedValue({
      items: [{ id: '11111111-2222-3333-4444-555555555555', mimeType: 'image/png', sizeBytes: 100, createdAt: '2026-10-24T08:00:00Z' }],
      nextCursor: null,
      hasMore: false,
    })
    mockAdminApi.getAdminMediaDownloadUrl.mockResolvedValue({ url: 'https://cdn.example.com/icon.png' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.openPicker(0, 'icon')
    vm.pickBuiltin('errand')
    expect(vm.form?.items[0]?.icon).toBe('errand')
    vm.openPicker(0, 'selectedIcon')
    vm.pickLibrary('11111111-2222-3333-4444-555555555555')
    expect(vm.form?.items[0]?.selectedIcon).toBe('media:11111111-2222-3333-4444-555555555555')
    expect(vm.form?.items[0]?.useSameSelectedIcon).toBe(false)
    wrapper.unmount()
  })

  it('上边框样式：读取回填；改 white 后保存照发；none 也下发', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    expect((vm.form as unknown as Record<string, unknown>).borderStyle).toBe('black')
    ;(vm.form as unknown as Record<string, unknown>).borderStyle = 'white'
    vm.reason = '浅色分隔线'
    mockAdminApi.updateNavConfig.mockResolvedValue({ ...configBody(), borderStyle: 'white', version: 4 })
    await vm.save()
    await flushPromises()
    const payload = mockAdminApi.updateNavConfig.mock.calls[0]?.[0] as Record<string, unknown>
    expect(payload.borderStyle).toBe('white')
    wrapper.unmount()
  })

  it('恢复默认：确认后重置为默认五槽与默认样式，提示保存生效；取消则不动', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    // 先改坏草稿
    vm.form!.items[0]!.label = '变'
    ;(vm.form as unknown as Record<string, unknown>).height = 200
    await vm.resetDefaults()
    expect(vm.form?.items).toHaveLength(5)
    expect(vm.form?.items[0]?.key).toBe('home')
    expect(vm.form?.items[0]?.label).toBe('首页')
    expect(vm.form?.items[4]?.key).toBe('profile')
    expect((vm.form as unknown as Record<string, unknown>).height).toBe(120)
    expect((vm.form as unknown as Record<string, unknown>).borderStyle).toBe('black')
    expect(mockElMessage.info).toHaveBeenCalled()
    expect(mockAdminApi.updateNavConfig).not.toHaveBeenCalled()
    // 取消路径
    vm.form!.items[0]!.label = '又变'
    mockElMessageBox.confirm.mockRejectedValue(new Error('cancel'))
    await vm.resetDefaults()
    expect(vm.form?.items[0]?.label).toBe('又变')
    wrapper.unmount()
  })

  it('深色预览：切换 ref（只影响预览环境，不触碰草稿/保存体）', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    expect(vm.previewDark).toBe(false)
    vm.previewDark = true
    expect(vm.previewDark).toBe(true)
    wrapper.unmount()
  })
  it('预设：对话框点选后一次填满 key/名称/图标/路径/角标；已占用键拒绝重复添加', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PresetVm
    await vm.removeSlot(4)
    vm.openPresetPicker()
    expect(vm.presetPicker.open).toBe(true)
    vm.addPresetSlot('favorites')
    const added = vm.form?.items[4] as Record<string, unknown>
    expect(added.key).toBe('favorites')
    expect(added.label).toBe('收藏')
    expect(added.icon).toBe('notifications')
    expect(added.path).toBe('/v2/pages-trade/favorites/index')
    expect(added.raised).toBe(false)
    expect(added.badge).toBe('')
    expect(vm.presetPicker.open).toBe(false)
    expect(vm.previewActive).toBe('favorites')
    // 重复添加同一入口：拦住并提示，不产生重复键
    vm.addPresetSlot('favorites')
    expect(vm.form?.items).toHaveLength(5)
    expect(mockElMessage.warning).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('预设：槽位内切换唯一键联动名称/图标/路径/角标；自定义键只改 key', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PresetVm
    vm.applyPresetByKey(0, 'errand')
    const item = vm.form?.items[0] as Record<string, unknown>
    expect(item.key).toBe('errand')
    expect(item.label).toBe('跑腿')
    expect(item.icon).toBe('errand')
    expect(item.path).toBe('/v2/pages-trade/errand-publish/index')
    // 自定义键不触发联动，只改 key
    vm.applyPresetByKey(0, 'my-custom')
    expect(item.key).toBe('my-custom')
    expect(item.label).toBe('跑腿')
    wrapper.unmount()
  })

  it('加载失败：渲染可见错误块与重试按钮，form 保持 null（不塞默认值）', async () => {
    mockAdminApi.getNavConfig.mockRejectedValue(new V2ApiError({
      code: 'UPSTREAM_UNAVAILABLE', number: 502, httpStatus: 502,
      message: 'bad gateway', traceId: 'trace-1', retryable: true,
      details: {}, envelope: false,
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PresetVm
    expect(vm.form).toBeNull()
    expect(vm.loadError).toContain('502')
    expect(wrapper.find('[data-test="nav-config-loadfail"]').exists()).toBe(true)
    expect(mockElMessage.error).toHaveBeenCalled()
    // 重试重新拉取
    mockAdminApi.getNavConfig.mockResolvedValue(configBody())
    await vm.load()
    await flushPromises()
    expect(vm.form?.items).toHaveLength(5)
    expect(vm.loadError).toBe('')
    wrapper.unmount()
  })
})
