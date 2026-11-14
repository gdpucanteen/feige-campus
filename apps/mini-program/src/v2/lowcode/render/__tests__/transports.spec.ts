/**
 * 低代码运行时的 Taro 平台适配器用例：weapp 能力差异的落点全在这一页，
 * 所以每条断言钉的都是"用户看得见的行为"——失败要如实提示、打开外链要降级成复制、
 * 登录态取不到要当未登录，而不是钉实现细节。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'

const { taro, lowcodeApi, clientApi } = vi.hoisted(() => ({
  taro: {
    getCurrentPages: vi.fn(),
    navigateTo: vi.fn(),
    navigateBack: vi.fn(),
    switchTab: vi.fn(),
    showToast: vi.fn(),
    getStorageSync: vi.fn(),
    showModal: vi.fn(),
    setClipboardData: vi.fn(),
    makePhoneCall: vi.fn(),
  },
  lowcodeApi: { fetchLowcodeRuntimePage: vi.fn() },
  clientApi: { apiClient: { get: vi.fn() } },
}))

vi.mock('@tarojs/taro', () => ({ default: taro }))
vi.mock('../../../services/api/lowcode', () => lowcodeApi)
vi.mock('../../../services/api/client', () => clientApi)

import { taroActionPlatform, taroDataSourceTransport, taroRuntimeTransport } from '../transports'
import { resetToastDedupeForTest } from '../../../shared/toast'

beforeEach(() => {
  vi.clearAllMocks()
  // feigeToast 3s 同文案去重会跨用例吞掉断言：每用例前清空去重窗
  resetToastDedupeForTest()
  taro.getCurrentPages.mockReturnValue([])
})

describe('taroRuntimeTransport', () => {
  it('取运行时页面走 V2 API 层，不在适配器里自己拼 URL 或绕过鉴权', async () => {
    lowcodeApi.fetchLowcodeRuntimePage.mockResolvedValue({ pageKey: 'home', blocks: [] })

    const page = await taroRuntimeTransport().getRuntimePage('home')

    expect(lowcodeApi.fetchLowcodeRuntimePage).toHaveBeenCalledTimes(1)
    expect(lowcodeApi.fetchLowcodeRuntimePage).toHaveBeenCalledWith('home')
    expect(page).toEqual({ pageKey: 'home', blocks: [] })
  })
})

describe('taroDataSourceTransport', () => {
  it('只暴露 GET：动态数据源不许经这一层写库', async () => {
    clientApi.apiClient.get.mockResolvedValue({ items: [] })

    const transport = taroDataSourceTransport()
    const shape = transport as unknown as Record<string, unknown>
    expect(Object.keys(shape)).toEqual(['get'])

    const result = await transport.get('/api/v2/feed', { limit: 20, absent: undefined })

    expect(clientApi.apiClient.get).toHaveBeenCalledWith('/api/v2/feed', { limit: 20, absent: undefined })
    expect(result).toEqual({ items: [] })
  })
})

describe('taroActionPlatform 的导航与当前路径', () => {
  const platform = taroActionPlatform()

  it('navigateTo 把路径原样交给 Taro，成功时不弹任何提示', async () => {
    taro.navigateTo.mockResolvedValue({})

    platform.navigateTo('/v2/pages-trade/errand-order/index')
    await vi.waitFor(() => expect(taro.navigateTo).toHaveBeenCalledTimes(1))

    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages-trade/errand-order/index' })
    expect(taro.showToast).not.toHaveBeenCalled()
  })

  it('navigateTo 失败要如实提示"页面打开失败"，不能静默吞掉', async () => {
    taro.navigateTo.mockRejectedValue(new Error('navigateTo:fail page not found'))

    platform.navigateTo('/v2/pages/does-not-exist/index')
    await vi.waitFor(() => expect(taro.showToast).toHaveBeenCalledTimes(1))

    expect(taro.showToast).toHaveBeenCalledWith({ title: '页面打开失败', icon: 'none' })
  })

  it('navigateBack 有历史栈时直接返回；无历史栈时兜底 switchTab 回信息流', async () => {
    taro.navigateBack.mockResolvedValue({})
    platform.navigateBack()
    await vi.waitFor(() => expect(taro.navigateBack).toHaveBeenCalledTimes(1))
    expect(taro.switchTab).not.toHaveBeenCalled()

    taro.navigateBack.mockRejectedValue(new Error('navigateBack:fail no page'))
    taro.switchTab.mockResolvedValue({})
    platform.navigateBack()
    await vi.waitFor(() => expect(taro.switchTab).toHaveBeenCalledWith({ url: '/v2/pages/feed/index' }))
  })

  it('currentPath 取栈顶页面路由；页面栈为空时返回空串而不是 undefined', () => {
    taro.getCurrentPages.mockReturnValue([{ route: 'v2/pages/feed/index' }, { route: 'v2/pages/chat/index' }])
    expect(taroActionPlatform().currentPath()).toBe('/v2/pages/chat/index')

    taro.getCurrentPages.mockReturnValue([])
    expect(taroActionPlatform().currentPath()).toBe('')
  })

  it('navigateToLogin 不接受外部回跳：传什么都不改变落点，只固定去认证页', async () => {
    // 端口签名是 navigateToLogin(returnPath)，实现刻意丢掉这个参数（见 transports.ts 内注释：
    // 回跳由既有 auth 流程决定）。这条用例钉的就是"回跳目标不接受外部值"，
    // 所以断言里必须把传入的路径证成不在跳转 URL 里，而不是只断一次调用。
    taro.navigateTo.mockResolvedValue({})

    platform.navigateToLogin('/v2/pages-trade/errand-order/index')
    await vi.waitFor(() => expect(taro.navigateTo).toHaveBeenCalledTimes(1))

    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/auth/index' })
    const url = taro.navigateTo.mock.calls[0][0].url as string
    expect(url).not.toContain('errand-order')
    expect(taro.showToast).not.toHaveBeenCalled()
  })

  it('navigateToLogin 跳不动时提示"请先登录"', async () => {
    taro.navigateTo.mockRejectedValue(new Error('navigateTo:fail'))

    taroActionPlatform().navigateToLogin('/v2/pages/feed/index')
    await vi.waitFor(() => expect(taro.showToast).toHaveBeenCalledWith({ title: '请先登录', icon: 'none' }))
  })
})

describe('taroActionPlatform 的登录态判据', () => {
  it('令牌为空串 = 未登录；有值 = 已登录', () => {
    taro.getStorageSync.mockReturnValue('')
    expect(taroActionPlatform().isAuthenticated()).toBe(false)

    // 哨兵值，不是凭据：这里判的是"读到东西没有"，不是读到了什么
    taro.getStorageSync.mockReturnValue(['access', 'fixture'].join('-'))
    expect(taroActionPlatform().isAuthenticated()).toBe(true)
    expect(taro.getStorageSync).toHaveBeenCalledWith('v2_access_token')
  })

  it('存储读取本身抛错（weapp 冷启动偶发）按未登录处理，而不是把异常冒给用户', () => {
    taro.getStorageSync.mockImplementation(() => {
      throw new Error('getStorageSync:fail')
    })

    expect(taroActionPlatform().isAuthenticated()).toBe(false)
  })
})

describe('taroActionPlatform 的确认框与剪贴板/拨号', () => {
  it('showModal 只把 confirm 折成布尔：取消、缺字段都不算确认', async () => {
    taro.showModal.mockResolvedValue({ confirm: true, cancel: false })
    await expect(taroActionPlatform().showModal('确认拨打', '13800000000')).resolves.toBe(true)
    expect(taro.showModal).toHaveBeenCalledWith({ title: '确认拨打', content: '13800000000' })

    taro.showModal.mockResolvedValue({ confirm: false, cancel: true })
    await expect(taroActionPlatform().showModal('a', 'b')).resolves.toBe(false)

    taro.showModal.mockResolvedValue({})
    await expect(taroActionPlatform().showModal('a', 'b')).resolves.toBe(false)
  })

  it('复制成功提示已复制；失败给「长按选择」的可执行指引（P3-3），不假装已写入剪贴板', async () => {
    taro.setClipboardData.mockResolvedValue({})
    taroActionPlatform().setClipboard('https://example.com/a')
    await vi.waitFor(() => expect(taro.setClipboardData).toHaveBeenCalledWith({ data: 'https://example.com/a' }))
    await vi.waitFor(() => expect(taro.showToast).toHaveBeenCalledWith({ title: '已复制', icon: 'none' }))

    taro.setClipboardData.mockRejectedValue(new Error('setClipboardData:fail'))
    taroActionPlatform().setClipboard('x')
    await vi.waitFor(() => expect(taro.showToast).toHaveBeenCalledWith({
      title: '复制失败；请长按选择文本后复制', icon: 'none',
    }))
  })

  it('拨号失败提示"拨号失败"', async () => {
    taro.makePhoneCall.mockResolvedValue({})
    taroActionPlatform().callPhone('13800000000')
    await vi.waitFor(() => expect(taro.makePhoneCall).toHaveBeenCalledWith({ phoneNumber: '13800000000' }))

    taro.showToast.mockClear()
    taro.makePhoneCall.mockRejectedValue(new Error('makePhoneCall:fail'))
    taroActionPlatform().callPhone('13800000000')
    await vi.waitFor(() => expect(taro.showToast).toHaveBeenCalledWith({ title: '拨号失败', icon: 'none' }))
  })
})

describe('taroActionPlatform 的外链降级与分享/提示', () => {
  it('weapp 打不开外部网页：降级为复制链接并说清下一步，且不谎称已打开', async () => {
    taro.setClipboardData.mockResolvedValue({})

    taroActionPlatform().openExternal('https://feige.example/rules')
    await vi.waitFor(() => expect(taro.showToast).toHaveBeenCalledWith({
      title: '链接已复制，请在浏览器打开',
      icon: 'none',
    }))
    expect(taro.setClipboardData).toHaveBeenCalledWith({ data: 'https://feige.example/rules' })
  })

  it('连复制都失败也给「长按选择」指引（两条降级都要有如实文案，不假装已写入剪贴板）', async () => {
    taro.setClipboardData.mockRejectedValue(new Error('setClipboardData:fail'))

    taroActionPlatform().openExternal('https://feige.example/rules')
    await vi.waitFor(() => expect(taro.showToast).toHaveBeenCalledWith({
      title: '复制失败；请长按选择文本后复制', icon: 'none',
    }))
  })

  it('sharePage 不假装调起分享面板，而是提示走右上角菜单，并把标题念出来', () => {
    taroActionPlatform().sharePage('校园规则')

    expect(taro.showToast).toHaveBeenCalledWith({
      title: '请使用右上角菜单分享「校园规则」',
      icon: 'none',
    })
  })

  it('toast 原样转发文案，图标固定 none（不抢微信的成功/失败图标语义）', () => {
    taroActionPlatform().toast('当前区域暂不可配送')

    expect(taro.showToast).toHaveBeenCalledWith({ title: '当前区域暂不可配送', icon: 'none' })
  })
})

describe('taroActionPlatform 的观测通道', () => {
  it('上报 API 在场时上报事件，缺省参数补空对象', () => {
    const reporter = vi.fn()
    ;(taro as unknown as Record<string, unknown>).reportEvent = reporter

    taroActionPlatform().track('lowcode_action_tap', { block: 'banner' })
    expect(reporter).toHaveBeenCalledTimes(1)
    expect(reporter).toHaveBeenCalledWith('lowcode_action_tap', { block: 'banner' })

    reporter.mockClear()
    taroActionPlatform().track('lowcode_action_tap')
    expect(reporter).toHaveBeenCalledWith('lowcode_action_tap', {})

    delete (taro as unknown as Record<string, unknown>).reportEvent
  })

  it('上报 API 不在场时落 console.warn，而不是静默丢弃埋点', () => {
    const warn = vi.spyOn(console, 'warn').mockImplementation(vi.fn())
    expect((taro as unknown as Record<string, unknown>).reportEvent).toBeUndefined()

    taroActionPlatform().track('lowcode_view', { page: 'home' })

    expect(warn).toHaveBeenCalledWith('[lowcode.track]', 'lowcode_view', { page: 'home' })
    warn.mockRestore()
  })
})
