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
import { NAV_MENU_PRESETS, NAV_STYLE_PRESETS } from './nav-style-presets'
import { NAV_BASE_TEMPLATES } from './nav-base-templates'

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
      { key: 'create', label: '', icon: 'create', path: '/v2/pages/publish/index', raised: true, labelVisible: false, labelFontSize: 30, slotWidth: 120, activeStyle: 'pill', activeBgColor: '#FF00AA', activeBgOpacity: 40, activeBorderOpacity: 60, activeBorderColor: '#223344', activeBorderWidth: 3, underlineWidth: 3, glowOpacity: 55, glowRadius: 7, idleOpacity: 68, idleStyle: 'pill', idleBgOpacity: 26, idleBgColor: '#00AA55', selectedIconSize: 84 },
      { key: 'notifications', label: '通知', icon: 'notifications', path: '/v2/pages-trade/notifications/index', badge: 'unread', badgeColor: '#FF8800', badgeSize: 22 },
      { key: 'profile', label: '我的', icon: 'profile', path: '/v2/pages/profile/index' },
    ],
    backgroundColor: '#ffffff',
    color: '#999999',
    selectedColor: '#141414',
    height: 120,
    borderStyle: 'black',
    glass: { fillOpacity: 20, blur: 8, darkFillOpacity: 33, enabled: true },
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
  form: {
    items: Array<Record<string, unknown>>
    glass: Record<string, unknown>
    skinPolicy: { skin: string; policy: string; tabBarFollowSkin: boolean }
  } | null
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
  resetSlotStyle: (index: number) => Promise<void>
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
    expect(vm.form?.items[2]?.labelVisible).toBe(false)
    expect(vm.form?.items[2]?.labelFontSize).toBe(30)
    expect(vm.form?.items[2]?.slotWidth).toBe(120)
    expect(vm.form?.items[2]?.activeStyle).toBe('pill')
    expect(vm.form?.items[2]?.activeBgColor).toBe('#FF00AA')
    expect(vm.form?.items[2]?.activeBgOpacity).toBe(40)
    expect(vm.form?.items[2]?.activeBorderOpacity).toBe(60)
    expect(vm.form?.items[2]?.underlineWidth).toBe(3)
    expect(vm.form?.items[2]?.glowOpacity).toBe(55)
    expect(vm.form?.items[2]?.glowRadius).toBe(7)
    expect(vm.form?.items[2]?.idleOpacity).toBe(68)
    expect(vm.form?.items[2]?.idleStyle).toBe('pill')
    expect(vm.form?.items[2]?.idleBgOpacity).toBe(26)
    expect(vm.form?.items[2]?.idleBgColor).toBe('#00AA55')
    expect(vm.form?.items[2]?.selectedIconSize).toBe(84)
    expect(vm.form?.items[3]?.badge).toBe('unread')
    expect(vm.form?.items[3]?.badgeColor).toBe('#FF8800')
    expect(vm.form?.items[3]?.badgeSize).toBe(22)
    // 玻璃字段缺省逐项回落默认，不把「没配」显示成 0/全透明
    expect(vm.form?.glass.fillOpacity).toBe(20)
    expect(vm.form?.glass.blur).toBe(8)
    expect(vm.form?.glass.darkFillOpacity).toBe(33)
    expect(vm.form?.glass.tintOpacity).toBe(18)
    expect(vm.form?.glass.enabled).toBe(true)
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
    const glass = payload.glass as Record<string, unknown>
    expect(glass.fillOpacity).toBe(20)
    expect(glass.blur).toBe(8)
    expect(glass.darkFillOpacity).toBe(33)
    expect(glass.radius).toBe(60) // 缺省字段补齐后照发，客户端不依赖散落默认值
    expect(glass.labelVisible).toBe(true)
    const items = payload.items as Array<Record<string, unknown>>
    // 与全局默认一致的颜色不下发（全局色修改可透传）
    expect(items[0]).not.toHaveProperty('color')
    expect(items[0]).not.toHaveProperty('selectedColor')
    expect(items[0]?.label).toBe('广场')
    // 凸起/徽标只在开启时下发
    expect(items[2]?.raised).toBe(true)
    expect(items[2]?.labelVisible).toBe(false)
    expect(items[2]?.labelFontSize).toBe(30)
    expect(items[2]?.slotWidth).toBe(120)
    expect(items[2]?.activeStyle).toBe('pill')
    expect(items[2]?.activeBgColor).toBe('#FF00AA')
    expect(items[2]?.activeBgOpacity).toBe(40)
    expect(items[2]?.activeBorderOpacity).toBe(60)
    expect(items[2]?.underlineWidth).toBe(3)
    expect(items[2]?.glowOpacity).toBe(55)
    expect(items[2]?.glowRadius).toBe(7)
    expect(items[2]?.idleOpacity).toBe(68)
    expect(items[2]?.idleStyle).toBe('none')
    expect(items[2]?.idleBgOpacity).toBe(20)
    expect(items[2]?.idleBgColor).toBe('')
    expect(items[2]?.selectedIconSize).toBe(84)
    expect(items[3]?.badge).toBe('unread')
    expect(items[3]?.badgeColor).toBe('#FF8800')
    expect(items[3]?.badgeSize).toBe(22)
    expect(items[0]).not.toHaveProperty('badge')
    expect(vm.version).toBe(4)
    expect(vm.dirty).toBe(false)
    wrapper.unmount()
  })

  it('保存：无实际变更提示"没有需要保存的改动"（info，不再与"有未保存的修改"反义混用）且不发请求', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.reason = '没有实际改动'
    await vm.save()
    expect(mockAdminApi.updateNavConfig).not.toHaveBeenCalled()
    expect(mockElMessage.info).toHaveBeenCalled()
    expect(mockElMessage.warning).not.toHaveBeenCalled() // dirty 文案是"有未保存的修改"，与"没改动"互为反义，不得在这里出现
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

  it('清空槽位颜色：显式固化标记回退继承，保存不发 JSON null（此前必吃 400）', async () => {
    const body = configBody()
    body.items[0]!.color = '#ff6600'
    body.items[0]!.selectedColor = '#00aaff'
    mockAdminApi.getNavConfig.mockResolvedValue(body)
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm & { summaryError: string }
    expect(vm.form?.items[0]?.colorExplicit).toBe(true)

    // 模拟 el-color-picker 清空：v-model 写 null 后触发 @change
    ;(vm.form!.items[0] as unknown as { color: unknown }).color = null
    vm.markColorExplicit(0, 'color')
    expect(vm.form?.items[0]?.colorExplicit).toBe(false)

    vm.reason = '清空槽位色回到继承'
    mockAdminApi.updateNavConfig.mockResolvedValue({ ...body, version: 4 })
    await vm.save()
    await flushPromises()
    const payload = mockAdminApi.updateNavConfig.mock.calls[0]?.[0] as Record<string, unknown>
    const items = payload.items as Array<Record<string, unknown>>
    expect(items[0]).not.toHaveProperty('color')
    expect(items[0]?.selectedColor).toBe('#00aaff') // 仍显式的选中色照发
    expect(JSON.stringify(payload)).not.toContain('null') // 全包无 JSON null 颜色
    wrapper.unmount()
  })

  it('全局三色被清空或敲成非法值：summaryError 就地拦截，不发请求', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm & { summaryError: string }
    // 清空背景色（picker 回 null）
    ;(vm.form as unknown as Record<string, unknown>).backgroundColor = null
    expect(vm.summaryError).not.toBe('')
    vm.reason = '清空了背景色'
    await vm.save()
    expect(mockAdminApi.updateNavConfig).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalled()

    // 非法 HEX 同样拦
    ;(vm.form as unknown as Record<string, unknown>).backgroundColor = '#fff'
    expect(vm.summaryError).not.toBe('')
    ;(vm.form as unknown as Record<string, unknown>).backgroundColor = '#ffffff'
    expect(vm.summaryError).toBe('')
    wrapper.unmount()
  })

  it('非 409 保存失败：失败原话透出（describeActionFailure），不再折叠成一句"保存失败"', async () => {
    mockAdminApi.updateNavConfig.mockRejectedValue(new V2ApiError({
      code: 'VALIDATION_FAILED', number: 400, httpStatus: 400,
      message: 'height 必须在 80~220 之间', traceId: 'tr-9', retryable: false, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.reason = '非法高度测试'
    vm.form!.height = 999
    await vm.save()
    await flushPromises()
    const errText = mockElMessage.error.mock.calls[0]?.[0] as string
    expect(errText).toContain('height 必须在 80~220 之间')
    wrapper.unmount()
  })

  it('媒体库拉取失败：面板内常驻"不可用"说明，不再弹一闪而过的 toast；成功后说明退场', async () => {
    mockAdminApi.listAdminMedia.mockRejectedValue(new V2ApiError({
      code: 'ACCESS_DENIED', number: 40_300, httpStatus: 403,
      message: '需要 media.review 权限', traceId: 'tr-403', retryable: false, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PresetVm & { library: { unavailable: boolean } }
    vm.openPicker(0, 'icon') // 首次打开即拉库
    await flushPromises()
    expect(vm.library.unavailable).toBe(true)
    const notice = wrapper.find('[data-test="nav-media-library-unavailable"]')
    expect(notice.exists()).toBe(true)
    // 失败路径不再弹通用 toast（load 失败才会弹 error；这里 load 成功）
    expect(mockElMessage.error).not.toHaveBeenCalled()

    // 恢复：重新拉库成功后说明退场
    mockAdminApi.listAdminMedia.mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
    ;(vm.library as unknown as { unavailable: boolean }).unavailable = true
    vm.openPicker(1, 'icon')
    await flushPromises()
    expect(vm.library.unavailable).toBe(false)
    expect(wrapper.find('[data-test="nav-media-library-unavailable"]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('媒体图标签名失败：灰块占位 + 悬浮提示，不再是纯黑方块', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm & { iconPreviewTitle: (item: unknown, selected: boolean) => string }
    const mediaId = '11111111-2222-3333-4444-555555555555'
    ;(vm.form!.items[0] as unknown as { icon: string }).icon = `media:${mediaId}`
    // getAdminMediaDownloadUrl 失败（默认 mock 未配置 resolve）→ 无签名 URL
    mockAdminApi.getAdminMediaDownloadUrl.mockRejectedValue(new Error('sign failed'))
    await flushPromises()
    const item = vm.form!.items[0]
    const bg = (wrapper.vm as unknown as { iconBg: (i: unknown, s: boolean) => string }).iconBg(item, false)
    expect(bg).toContain('#d9d9d9')
    expect(bg).not.toContain('#000000')
    expect(vm.iconPreviewTitle(item, false)).not.toBe('')
    // 内置图标不受影响：无提示
    ;(vm.form!.items[1] as unknown as { icon: string }).icon = 'home'
    const homeItem = vm.form!.items[1]
    expect(vm.iconPreviewTitle(homeItem, false)).toBe('')
    wrapper.unmount()
  })

  it('套用整栏风格：只改全局色/材质，槽位的页面/图标/文案原样保留', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm & {
      applyStylePreset: (preset: (typeof NAV_STYLE_PRESETS)[number]) => void
      stylePresetActive: (preset: (typeof NAV_STYLE_PRESETS)[number]) => boolean
    }
    const before = vm.form!.items.map((item) => ({ key: item.key, icon: item.icon, path: item.path, label: item.label }))
    const night = NAV_STYLE_PRESETS.find((p) => p.key === 'solid-dark')!
    vm.applyStylePreset(night)
    await flushPromises()
    expect(vm.stylePresetActive(night)).toBe(true)
    expect(vm.form!.items.map((item) => ({ key: item.key, icon: item.icon, path: item.path, label: item.label }))).toEqual(before)
    expect((vm.form!.items[0] as unknown as { colorExplicit: boolean }).colorExplicit).toBe(false)
    expect((vm.form as unknown as { backgroundColor: string }).backgroundColor).toBe('#17181A')
    expect(vm.form!.glass.enabled).toBe(false)
    wrapper.unmount()
  })

  it('套用整栏菜单组合：5 个槽位的入口/图标/路径一次到位，风格不动', async () => {
    mockElMessageBox.confirm.mockResolvedValue('confirm')
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm & { applyMenuPreset: (menu: (typeof NAV_MENU_PRESETS)[number]) => Promise<void> }
    const backgroundColor = (vm.form as unknown as { backgroundColor: string }).backgroundColor
    const service = NAV_MENU_PRESETS.find((m) => m.key === 'campus-service')!
    await vm.applyMenuPreset(service)
    await flushPromises()
    expect(vm.form!.items.map((i) => i.key)).toEqual(['home', 'errand', 'create', 'notifications', 'profile'])
    expect(vm.form!.items[1].path).toBe('/v2/pages-trade/errand-publish/index')
    expect((vm.form as unknown as { backgroundColor: string }).backgroundColor).toBe(backgroundColor)
    wrapper.unmount()
  })

  it('液态总开关是独立开关：关掉不显示液态调参，打开再显示', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.form!.glass.enabled = false
    await flushPromises()
    expect(wrapper.find('[data-test="nav-glass-quick"]').exists()).toBe(false)
    vm.form!.glass.enabled = true
    await flushPromises()
    expect(wrapper.find('[data-test="nav-glass-quick"]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('每栏快捷图标：未选中/选中可各选一枚，选选中图标自动解除同一枚', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm & {
      setItemBuiltinIcon: (index: number, field: 'icon' | 'selectedIcon', key: string) => void
    }
    vm.setItemBuiltinIcon(0, 'icon', 'errand')
    vm.setItemBuiltinIcon(1, 'selectedIcon', 'errand')
    await flushPromises()
    expect(vm.form!.items[0].icon).toBe('errand')
    expect(vm.form!.items[1].selectedIcon).toBe('errand')
    expect(vm.form!.items[1].useSameSelectedIcon).toBe(false)
    wrapper.unmount()
  })

  it('每栏重置样式：只重置大小/颜色/字号/宽度/选中态，保留页面、名称和图标', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    const item = vm.form!.items[2] as Record<string, unknown>
    item.label = '发布'
    item.icon = 'media:keep-icon'
    await vm.resetSlotStyle(2)
    await flushPromises()
    expect(item.label).toBe('发布')
    expect(item.icon).toBe('media:keep-icon')
    expect(item.iconSize).toBe(52)
    expect(item.activeStyle).toBe('inherit')
    expect(item.activeBgColor).toBe('')
    expect(item.activeBgOpacity).toBe(16)
    expect(item.activeBorderOpacity).toBe(36)
    expect(item.underlineWidth).toBe(2)
    expect(item.glowOpacity).toBe(42)
    expect(item.glowRadius).toBe(5)
    expect(item.idleOpacity).toBe(100)
    expect(item.idleStyle).toBe('none')
    expect(item.idleBgOpacity).toBe(20)
    expect(item.labelVisible).toBe(true)
    expect(item.labelFontSize).toBe(0)
    expect(item.slotWidth).toBe(0)
    expect(item.colorExplicit).toBe(false)
    expect(item.selectedColorExplicit).toBe(false)
    wrapper.unmount()
  })

  it('共用布局参数在液态关闭时仍渲染（布局/文字/发布键），不是在玻璃开关里藏起来', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.form!.glass.enabled = false
    await flushPromises()
    expect(wrapper.find('[data-test="nav-glass-quick"]').exists()).toBe(false)
    expect(wrapper.find('[data-test="nav-glass-off"]').exists()).toBe(true)
    expect(wrapper.text()).not.toContain('液态玻璃 · 深色模式')
    const text = wrapper.text()
    expect(text).toContain('全局布局与文字')
    expect(text).toContain('选中态与发布键')
    expect(text).toContain('发布键颜色取本栏选中色')
    expect(text).toContain('单槽还能在下面覆盖')
    wrapper.unmount()
  })

  it('基础模板库只留两套：原生白底和原生夜间，且都能解析', () => {
    expect(NAV_BASE_TEMPLATES.map((t) => t.key)).toEqual(['native-community', 'night-campus'])
    expect(NAV_STYLE_PRESETS.map((p) => p.key)).toEqual(['paper-white', 'solid-dark'])
    for (const t of NAV_BASE_TEMPLATES) {
      expect(NAV_STYLE_PRESETS.some((p) => p.key === t.styleKey)).toBe(true)
      const menu = NAV_MENU_PRESETS.find((m) => m.key === t.menuKey)
      expect(menu?.itemKeys.length).toBe(5)
    }
  })

  it('套用基础模板会同时换整栏风格和 5 个槽位', async () => {
    mockElMessageBox.confirm.mockResolvedValue(true)
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm & {
      applyBaseTemplate: (t: (typeof NAV_BASE_TEMPLATES)[number]) => Promise<void>
    }
    const tpl = NAV_BASE_TEMPLATES.find((t) => t.key === 'night-campus')!
    await vm.applyBaseTemplate(tpl)
    await flushPromises()
    expect((vm.form as unknown as { backgroundColor: string }).backgroundColor).toBe('#17181A')
    expect(vm.form!.glass.enabled).toBe(false)
    expect(vm.form!.items.map((i) => i.key)).toEqual(['home', 'dm', 'create', 'notifications', 'profile'])
    wrapper.unmount()
  })

  it('皮肤策略：读取回填，改强制/底栏跟随后只靠策略也能触发保存', async () => {
    mockAdminApi.getNavConfig.mockResolvedValue({
      ...configBody(),
      skinPolicy: { skin: 'ocean', policy: 'USER_CHOICE', tabBarFollowSkin: false },
    })
    mockAdminApi.updateNavConfig.mockResolvedValue({
      ...configBody(),
      version: 4,
      skinPolicy: { skin: 'ocean', policy: 'FORCED', tabBarFollowSkin: true },
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    expect(vm.form.skinPolicy).toEqual({ skin: 'ocean', policy: 'USER_CHOICE', tabBarFollowSkin: false })

    vm.form.skinPolicy.policy = 'FORCED'
    vm.form.skinPolicy.tabBarFollowSkin = true
    expect(vm.dirty).toBe(true)
    vm.reason = '统一海盐蓝并让底栏跟随'
    await vm.save()
    await flushPromises()
    const payload = mockAdminApi.updateNavConfig.mock.calls.at(-1)?.[0] as Record<string, unknown>
    expect(payload.skinPolicy).toEqual({ skin: 'ocean', policy: 'FORCED', tabBarFollowSkin: true })
    expect(vm.dirty).toBe(false)
    wrapper.unmount()
  })

  it('红点颜色与大小：只在开启未读红点时出现，改回无红点后隐藏', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    const slot = () => wrapper.findAll('.v2-nav-config__slot')[0]!
    expect(slot().find('[data-test="nav-item-badge-color"]').exists()).toBe(false)
    expect(slot().find('[data-test="nav-item-badge-size"]').exists()).toBe(false)

    vm.form!.items[0].badge = 'unread'
    await flushPromises()
    await wrapper.vm.$nextTick()
    expect(slot().find('[data-test="nav-item-badge-color"]').exists()).toBe(true)
    expect(slot().find('[data-test="nav-item-badge-size"]').exists()).toBe(true)

    vm.form!.items[0].badge = ''
    await flushPromises()
    await wrapper.vm.$nextTick()
    expect(slot().find('[data-test="nav-item-badge-color"]').exists()).toBe(false)
    expect(slot().find('[data-test="nav-item-badge-size"]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('未选中形状：默认无形状，切到底板才显示浓度滑杆，发布键槽不显示', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    const slot = () => wrapper.findAll('.v2-nav-config__slot')[0]!
    expect(slot().find('[data-test="nav-item-idle-style"]').exists()).toBe(true)
    expect(slot().find('[data-test="nav-item-idle-bg-opacity"]').exists()).toBe(false)
    expect(slot().find('[data-test="nav-item-idle-bg"]').exists()).toBe(false)

    vm.form!.items[0].idleStyle = 'pill'
    await flushPromises()
    await wrapper.vm.$nextTick()
    expect(slot().find('[data-test="nav-item-idle-bg-opacity"]').exists()).toBe(true)
    expect(slot().find('[data-test="nav-item-idle-bg"]').exists()).toBe(true)

    vm.form!.items[0].idleStyle = 'underline'
    await flushPromises()
    await wrapper.vm.$nextTick()
    expect(slot().find('[data-test="nav-item-idle-bg-opacity"]').exists()).toBe(true)
    expect(slot().find('[data-test="nav-item-idle-bg"]').exists()).toBe(true)

    vm.form!.items[0].idleStyle = 'none'
    await flushPromises()
    await wrapper.vm.$nextTick()
    expect(slot().find('[data-test="nav-item-idle-bg-opacity"]').exists()).toBe(false)
    expect(slot().find('[data-test="nav-item-idle-bg"]').exists()).toBe(false)
    expect(wrapper.findAll('.v2-nav-config__slot')[2]!.find('[data-test="nav-item-idle-style"]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('选中形状强度：胶囊显示底片/描边浓度，下划线显示粗细，切回 inherit 隐藏', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm

    vm.form!.items[0].activeStyle = 'pill'
    await flushPromises()
    await wrapper.vm.$nextTick()
    const slot = () => wrapper.findAll('.v2-nav-config__slot')[0]!
    expect(slot().find('[data-test="nav-item-active-bg-opacity"]').exists()).toBe(true)
    expect(slot().find('[data-test="nav-item-active-border-opacity"]').exists()).toBe(true)
    expect(slot().find('[data-test="nav-item-active-border-color"]').exists()).toBe(true)
    expect(slot().find('[data-test="nav-item-active-border-width"]').exists()).toBe(true)
    expect(slot().find('[data-test="nav-item-underline-width"]').exists()).toBe(false)

    vm.form!.items[0].activeStyle = 'underline'
    await flushPromises()
    await wrapper.vm.$nextTick()
    expect(slot().find('[data-test="nav-item-active-bg-opacity"]').exists()).toBe(false)
    expect(slot().find('[data-test="nav-item-underline-width"]').exists()).toBe(true)
    expect(slot().find('[data-test="nav-item-glow-opacity"]').exists()).toBe(false)

    vm.form!.items[0].activeStyle = 'glow'
    await flushPromises()
    await wrapper.vm.$nextTick()
    expect(slot().find('[data-test="nav-item-underline-width"]').exists()).toBe(false)
    expect(slot().find('[data-test="nav-item-glow-opacity"]').exists()).toBe(true)
    expect(slot().find('[data-test="nav-item-glow-radius"]').exists()).toBe(true)

    vm.form!.items[0].activeStyle = 'inherit'
    await flushPromises()
    await wrapper.vm.$nextTick()
    expect(slot().find('[data-test="nav-item-active-bg-opacity"]').exists()).toBe(false)
    expect(slot().find('[data-test="nav-item-underline-width"]').exists()).toBe(false)
    expect(slot().find('[data-test="nav-item-glow-opacity"]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('发布键槽隐藏无效的单槽文字/宽度/选中形状控件，只留形状色并指向共用参数', async () => {
    const wrapper = await mountPage()
    const slot = wrapper.findAll('.v2-nav-config__slot')[2]!
    expect(slot.find('[data-test="nav-item-active-style"]').exists()).toBe(false)
    expect(slot.find('[data-test="nav-item-active-bg"]').exists()).toBe(true)
    expect(slot.text()).toContain('发布键的宽度、圆角、底片浓度')
    wrapper.unmount()
  })

  it('未选中形状描边：读入/保存/重置全通，只在 idleStyle=pill 时出现控件', async () => {
    const body = configBody()
    // 用一个普通槽（非凸起发布键）承载未选中 pill 描边。
    body.items[1] = {
      ...body.items[1]!,
      idleStyle: 'pill',
      idleBgOpacity: 24,
      idleBgColor: '#00AA55',
      idleBorderColor: '#223344',
      idleBorderWidth: 4,
      idleBorderOpacity: 62,
    }
    mockAdminApi.getNavConfig.mockResolvedValue(body)
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    expect(vm.form?.items[1]?.idleBorderColor).toBe('#223344')
    expect(vm.form?.items[1]?.idleBorderWidth).toBe(4)
    expect(vm.form?.items[1]?.idleBorderOpacity).toBe(62)

    const slot = () => wrapper.findAll('.v2-nav-config__slot')[1]!
    await flushPromises()
    expect(slot().find('[data-test="nav-item-idle-border-color"]').exists()).toBe(true)
    expect(slot().find('[data-test="nav-item-idle-border-width"]').exists()).toBe(true)
    expect(slot().find('[data-test="nav-item-idle-border-opacity"]').exists()).toBe(true)

    // 只剩描边（无底板）时仍保留控件：运营会先设边框再调浓度。
    vm.form!.items[1]!.idleBgOpacity = 0
    vm.reason = '未选中描边上线'
    mockAdminApi.updateNavConfig.mockResolvedValue({ ...body, version: 5 })
    await vm.save()
    await flushPromises()
    const items = (mockAdminApi.updateNavConfig.mock.calls[0]?.[0] as Record<string, unknown>).items as Array<Record<string, unknown>>
    expect(items[1]?.idleBorderColor).toBe('#223344')
    expect(items[1]?.idleBorderWidth).toBe(4)
    expect(items[1]?.idleBorderOpacity).toBe(62)
    // 凸起发布键不发未选中描边：那边根本画不出 pill。
    expect(items[2]).not.toHaveProperty('idleBorderWidth')

    // 切回不画形状 → 控件消失，重置样式回到"无边框"。
    vm.form!.items[1]!.idleStyle = 'none'
    await flushPromises()
    await wrapper.vm.$nextTick()
    expect(slot().find('[data-test="nav-item-idle-border-width"]').exists()).toBe(false)
    vm.resetSlotStyle(1)
    await flushPromises()
    expect(vm.form?.items[1]?.idleBorderColor).toBe('')
    expect(vm.form?.items[1]?.idleBorderWidth).toBe(0)
    expect(vm.form?.items[1]?.idleBorderOpacity).toBe(36)
    wrapper.unmount()
  })
})
