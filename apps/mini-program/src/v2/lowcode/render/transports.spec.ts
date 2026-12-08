/**
 * 低代码 Taro 平台适配器用例：运行时页面/数据源取数传输、导航与登录跳转的失败降级、
 * currentPath 口径、登录态读取的异常兜底、showModal、剪贴板降级（非安全上下文）、
 * 拨号、外链降级复制、分享提示、埋点（reportEvent 存在/缺失两路）。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'

const { taro, clipboard, lowcodeApi, apiClient } = vi.hoisted(() => ({
  taro: {
    navigateTo: vi.fn(),
    navigateBack: vi.fn(),
    showToast: vi.fn(),
    getStorageSync: vi.fn(),
    showModal: vi.fn(),
    makePhoneCall: vi.fn(),
    getCurrentPages: vi.fn(),
    reportEvent: undefined as undefined | ((event: string, data: unknown) => void),
  },
  clipboard: {
    copyText: vi.fn(),
    copyFailureHint: vi.fn(),
  },
  lowcodeApi: {
    fetchLowcodeRuntimePage: vi.fn(),
  },
  apiClient: {
    get: vi.fn(),
    put: vi.fn(),
  },
}))

vi.mock('@tarojs/taro', () => ({ default: taro }))
vi.mock('../../shared/clipboard', () => clipboard)
vi.mock('../../services/api/lowcode', () => lowcodeApi)
vi.mock('../../services/api/client', () => ({ apiClient }))

async function loadTransports() {
  return import('./transports')
}

beforeEach(() => {
  vi.clearAllMocks()
  taro.navigateTo.mockResolvedValue(undefined)
  taro.makePhoneCall.mockResolvedValue(undefined)
  taro.reportEvent = undefined
  taro.getCurrentPages.mockReturnValue([])
  taro.getStorageSync.mockReturnValue('')
  clipboard.copyText.mockResolvedValue({ copied: true })
  clipboard.copyFailureHint.mockReturnValue('复制失败；请长按选择文本后复制')
})

describe('taroRuntimeTransport', () => {
  it('按 pageKey 走 V2 client 拉取运行时页面', async () => {
    const { taroRuntimeTransport } = await loadTransports()
    lowcodeApi.fetchLowcodeRuntimePage.mockResolvedValue({ pageKey: 'home', nodes: [] })
    const page = await taroRuntimeTransport().getRuntimePage('home')
    expect(lowcodeApi.fetchLowcodeRuntimePage).toHaveBeenCalledWith('home')
    expect(page).toEqual({ pageKey: 'home', nodes: [] })
  })
})

describe('taroDataSourceTransport', () => {
  it('get 只允许 GET：路径与 query 透传 apiClient.get', async () => {
    const { taroDataSourceTransport } = await loadTransports()
    apiClient.get.mockResolvedValue({ ok: true })
    const data = await taroDataSourceTransport().get('/api/v2/contents', { keyword: '书', limit: 10 })
    expect(apiClient.get).toHaveBeenCalledWith('/api/v2/contents', { keyword: '书', limit: 10 })
    expect(data).toEqual({ ok: true })
  })

  it('query 可省略', async () => {
    const { taroDataSourceTransport } = await loadTransports()
    apiClient.get.mockResolvedValue(null)
    await taroDataSourceTransport().get('/api/v2/tags')
    expect(apiClient.get).toHaveBeenCalledWith('/api/v2/tags', undefined)
  })
})

describe('taroActionPlatform', () => {
  it('navigateTo 成功：无 toast；失败：降级提示"页面打开失败"', async () => {
    const { taroActionPlatform } = await loadTransports()
    const platform = taroActionPlatform()
    platform.navigateTo('/v2/pages/x/index')
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/x/index' })
    expect(taro.showToast).not.toHaveBeenCalled()

    taro.navigateTo.mockRejectedValueOnce(new Error('nope'))
    platform.navigateTo('/v2/pages/y/index')
    await vi.waitFor(() => {
      expect(taro.showToast).toHaveBeenCalledWith({ title: '页面打开失败', icon: 'none' })
    })
  })

  it('currentPath：末页 route 前缀 "/"，无页面时空串', async () => {
    const { taroActionPlatform } = await loadTransports()
    const platform = taroActionPlatform()
    taro.getCurrentPages.mockReturnValue([
      { route: 'pages/a/index' },
      { route: 'pages/b/index' },
    ])
    expect(platform.currentPath()).toBe('/pages/b/index')
    taro.getCurrentPages.mockReturnValue([])
    expect(platform.currentPath()).toBe('')
  })

  it('navigateToLogin 成功无 toast；失败提示"请先登录"', async () => {
    const { taroActionPlatform } = await loadTransports()
    const platform = taroActionPlatform()
    platform.navigateToLogin('/pages/a/index')
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/auth/index' })
    expect(taro.showToast).not.toHaveBeenCalled()

    taro.navigateTo.mockRejectedValueOnce(new Error('nope'))
    platform.navigateToLogin('/pages/a/index')
    await vi.waitFor(() => {
      expect(taro.showToast).toHaveBeenCalledWith({ title: '请先登录', icon: 'none' })
    })
  })

  it('isAuthenticated：非空 token 为真，空串为假，读取抛错兜底 false', async () => {
    const { taroActionPlatform } = await loadTransports()
    const platform = taroActionPlatform()
    taro.getStorageSync.mockReturnValue('tkn-1')
    expect(platform.isAuthenticated()).toBe(true)
    taro.getStorageSync.mockReturnValue('')
    expect(platform.isAuthenticated()).toBe(false)
    taro.getStorageSync.mockImplementationOnce(() => { throw new Error('storage blocked') })
    expect(platform.isAuthenticated()).toBe(false)
  })

  it('showModal：confirm 为 true 才放行', async () => {
    const { taroActionPlatform } = await loadTransports()
    const platform = taroActionPlatform()
    taro.showModal.mockResolvedValueOnce({ confirm: true, cancel: false })
    expect(await platform.showModal('确认拨款？', '资金将直接进入对方账户')).toBe(true)
    expect(taro.showModal).toHaveBeenCalledWith({ title: '确认拨款？', content: '资金将直接进入对方账户' })

    taro.showModal.mockResolvedValueOnce({ confirm: false, cancel: true })
    expect(await platform.showModal('确认删除？', '删除后不可恢复')).toBe(false)
  })

  it('setClipboard：成功"已复制"，失败给可执行指引', async () => {
    const { taroActionPlatform } = await loadTransports()
    const platform = taroActionPlatform()
    clipboard.copyText.mockResolvedValueOnce({ copied: true })
    await platform.setClipboard('暗号 520')
    expect(clipboard.copyText).toHaveBeenCalledWith('暗号 520')
    expect(taro.showToast).toHaveBeenCalledWith({ title: '已复制', icon: 'none' })

    taro.showToast.mockClear()
    clipboard.copyText.mockResolvedValueOnce({ copied: false, reason: 'insecure-context' })
    clipboard.copyFailureHint.mockReturnValueOnce('当前不是加密连接，无法自动复制；请长按选择文本后复制')
    await platform.setClipboard('暗号 520')
    expect(taro.showToast).toHaveBeenCalledWith({
      title: '当前不是加密连接，无法自动复制；请长按选择文本后复制',
      icon: 'none',
    })
  })

  it('callPhone 成功无 toast；失败提示"拨号失败"', async () => {
    const { taroActionPlatform } = await loadTransports()
    const platform = taroActionPlatform()
    platform.callPhone('10086')
    expect(taro.makePhoneCall).toHaveBeenCalledWith({ phoneNumber: '10086' })
    expect(taro.showToast).not.toHaveBeenCalled()

    taro.makePhoneCall.mockRejectedValueOnce(new Error('nope'))
    platform.callPhone('10086')
    await vi.waitFor(() => {
      expect(taro.showToast).toHaveBeenCalledWith({ title: '拨号失败', icon: 'none' })
    })
  })

  it('openExternal：weapp 降级复制链接，成功/失败各给如实提示', async () => {
    const { taroActionPlatform } = await loadTransports()
    const platform = taroActionPlatform()
    clipboard.copyText.mockResolvedValueOnce({ copied: true })
    await platform.openExternal('https://example.com/doc')
    expect(clipboard.copyText).toHaveBeenCalledWith('https://example.com/doc')
    expect(taro.showToast).toHaveBeenCalledWith({ title: '链接已复制，请在浏览器打开', icon: 'none' })

    taro.showToast.mockClear()
    clipboard.copyText.mockResolvedValueOnce({ copied: false, reason: 'rejected' })
    clipboard.copyFailureHint.mockReturnValueOnce('复制失败；请长按选择文本后复制')
    await platform.openExternal('https://example.com/doc')
    expect(taro.showToast).toHaveBeenCalledWith({ title: '复制失败；请长按选择文本后复制', icon: 'none' })
  })

  it('sharePage：提示用右上角菜单分享', async () => {
    const { taroActionPlatform } = await loadTransports()
    const platform = taroActionPlatform()
    platform.sharePage('失物招领')
    expect(taro.showToast).toHaveBeenCalledWith({ title: '请使用右上角菜单分享「失物招领」', icon: 'none' })
  })

  it('track：reportEvent 可用时上报，缺失时落 warn', async () => {
    const warnSpy = vi.spyOn(console, 'warn').mockImplementation(() => undefined)
    const { taroActionPlatform } = await loadTransports()
    const platform = taroActionPlatform()
    const reporter = vi.fn()
    taro.reportEvent = reporter
    platform.track('banner_click', { nodeId: 'n-1' })
    expect(reporter).toHaveBeenCalledWith('banner_click', { nodeId: 'n-1' })

    // 无 params 时上报空对象兜底
    platform.track('page_view')
    expect(reporter).toHaveBeenLastCalledWith('page_view', {})

    taro.reportEvent = undefined
    platform.track('banner_click', { nodeId: 'n-2' })
    expect(warnSpy).toHaveBeenCalledWith('[lowcode.track]', 'banner_click', { nodeId: 'n-2' })
    platform.track('page_view')
    expect(warnSpy).toHaveBeenLastCalledWith('[lowcode.track]', 'page_view', {})
    warnSpy.mockRestore()
  })

  it('track：空/空白事件名不上报只 warn；上报器抛错不外溢到调用方（W-8）', async () => {
    const warnSpy = vi.spyOn(console, 'warn').mockImplementation(() => undefined)
    const { taroActionPlatform } = await loadTransports()
    const platform = taroActionPlatform()

    const reporter = vi.fn()
    taro.reportEvent = reporter
    platform.track('   ')
    platform.track('')
    expect(reporter).not.toHaveBeenCalled()
    expect(warnSpy).toHaveBeenCalledWith('[lowcode.track] 空事件名，已丢弃')

    // 上报器同步抛错：只落 warn，不把异常抛给业务调用方
    taro.reportEvent = (() => { throw new Error('reporter boom') }) as never
    expect(() => platform.track('banner_click', { nodeId: 'n-3' })).not.toThrow()
    expect(warnSpy).toHaveBeenCalledWith('[lowcode.track] 上报失败', 'banner_click', expect.any(Error))

    taro.reportEvent = undefined
    warnSpy.mockRestore()
  })

  it('toast：直出 showToast', async () => {
    const { taroActionPlatform } = await loadTransports()
    const platform = taroActionPlatform()
    platform.toast('已收藏')
    expect(taro.showToast).toHaveBeenCalledWith({ title: '已收藏', icon: 'none' })
  })

  it('saveSettings：按登记操作发 PUT；未登记操作不发请求', async () => {
    const { taroActionPlatform } = await loadTransports()
    const platform = taroActionPlatform()
    apiClient.put.mockResolvedValue({ ok: true })
    const saved = await platform.saveSettings!('profile-privacy', {
      directMessagePolicy: 'EVERYONE',
      showFollowingList: true,
    })
    expect(saved).toEqual({ ok: true })
    expect(apiClient.put).toHaveBeenCalledWith('/api/v2/profile-privacy', {
      directMessagePolicy: 'EVERYONE',
      showFollowingList: true,
    })

    const unknown = await platform.saveSettings!('admin-tenant-config', {})
    expect(unknown).toEqual(expect.objectContaining({ ok: false, code: 'SETTINGS_OPERATION_UNKNOWN' }))
    expect(apiClient.put).toHaveBeenCalledTimes(1)
  })

  it('saveSettings：服务端异常转成可提示的失败结果，不抛出', async () => {
    const { taroActionPlatform } = await loadTransports()
    const platform = taroActionPlatform()
    apiClient.put.mockRejectedValue(new Error('网络超时'))
    const result = await platform.saveSettings!('profile-privacy', {})
    expect(result.ok).toBe(false)
    expect(result.code).toBe('SETTINGS_SAVE_FAILED')
    expect(result.message).toContain('网络超时')
  })
})
