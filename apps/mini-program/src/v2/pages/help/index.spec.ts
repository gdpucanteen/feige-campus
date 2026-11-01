/**
 * 帮助与客服页（M2-3）：FAQ 检索/类目过滤/展开、带问题进工单（category+body 预填）。
 * 答案只写产品里真实存在的动作；封禁账号的答案如实指向学校管理员，不编造客服电话。
 * V137 微信客服：入口只在服务端返回 serviceQrMediaId 时渲染（fail-closed），
 * 点击弹自绘底部弹层（FeigeBottomSheet）展示二维码与引导文案。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'

const { taro } = vi.hoisted(() => ({
  taro: {
    navigateTo: vi.fn(),
    previewImage: vi.fn(),
    useRouter: vi.fn(() => ({ params: {} })),
  },
}))
vi.mock('@tarojs/taro', () => ({ default: taro }))

const { supportApi, contentApi } = vi.hoisted(() => ({
  supportApi: { getContactSupport: vi.fn() },
  contentApi: { getMediaDownloadUrls: vi.fn() },
}))
vi.mock('../../services/api/support', () => supportApi)
vi.mock('../../services/api/content', () => contentApi)

const MEDIA_ID = '019061d4-8a2f-7abc-9de0-112233445566'

function contactBody(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return { serviceQrMediaId: MEDIA_ID, announcement: '服务时间 9:00-18:00', ...overrides }
}

function signedBody(): Record<string, unknown> {
  return { urls: { [MEDIA_ID]: { mediaId: MEDIA_ID, url: 'https://signed/qr', expiresAt: '2026-11-01T09:00:00Z' } }, rejected: {} }
}

async function mountPage(): Promise<VueWrapper<unknown>> {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, { global: { config: { warnHandler: () => undefined } } })
  await flushPromises()
  return wrapper
}

type HelpVm = {
  keyword: string
  category: string
  expanded: Record<string, boolean>
  filtered: Array<{ key: string; question: string; answer: string; category: string }>
  toggle: (key: string) => void
  askAbout: (item: { key: string; category: string; question: string }) => void
  contactQrUrl: string
  contactAnnouncement: string
  contactVisible: boolean
  openContactSheet: () => void
  loadContactSupport: () => Promise<void>
}

describe('帮助与客服页', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    // 默认已配置客服二维码：既有 FAQ 用例不受影响；客服用例再按需覆写
    supportApi.getContactSupport.mockResolvedValue(contactBody())
    contentApi.getMediaDownloadUrls.mockResolvedValue(signedBody())
  })

  it('默认展示全部 FAQ；封禁答案指向登录页申诉入口而不是编造客服电话', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as HelpVm
    expect(vm.filtered).toHaveLength(12)
    const ban = vm.filtered.find((item) => item.key === 'account-ban')
    expect(ban?.answer).toContain('账号申诉')
    expect(ban?.answer).not.toContain('400')
    wrapper.unmount()
  })

  it('关键词与类目过滤：搜"退款"只剩支付/交易条目，切类目继续收窄', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as HelpVm

    vm.keyword = '退款'
    await flushPromises()
    expect(vm.filtered.length).toBeGreaterThan(0)
    expect(vm.filtered.length).toBeLessThan(12)
    expect(vm.filtered.every((item) => `${item.question}${item.answer}`.includes('退款'))).toBe(true)

    vm.keyword = ''
    vm.category = 'TRADE'
    await flushPromises()
    expect(vm.filtered.every((item) => item.category === 'TRADE')).toBe(true)
    wrapper.unmount()
  })

  it('展开答案后点"就这个问题提问"：带问题预填跳反馈页（category 映射 + body 前缀）', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as HelpVm
    const ban = vm.filtered.find((item) => item.key === 'account-ban')
    expect(ban).toBeDefined()
    vm.toggle('account-ban')
    expect(vm.expanded['account-ban']).toBe(true)

    vm.askAbout(ban!)
    expect(taro.navigateTo).toHaveBeenCalledTimes(1)
    const url = String((taro.navigateTo.mock.calls[0]?.[0] as { url?: string })?.url ?? '')
    expect(url).toContain('/v2/pages/feedback/index?category=OTHER&body=')
    expect(decodeURIComponent(url)).toContain('账号被封禁')
    wrapper.unmount()
  })

  it('微信客服（V137）：已配置时入口渲染并换签短时效 URL，点击弹出二维码弹层', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as HelpVm
    expect(supportApi.getContactSupport).toHaveBeenCalledTimes(1)
    expect(contentApi.getMediaDownloadUrls).toHaveBeenCalledWith([MEDIA_ID])
    expect(vm.contactQrUrl).toBe('https://signed/qr')
    expect(vm.contactAnnouncement).toBe('服务时间 9:00-18:00')
    // 入口按钮在联系卡里真实渲染（fail-open 只发生在服务端确实配置了 mediaId 时）
    const entry = wrapper.find('.v2-help__contact .v2-help__primary')
    expect(entry.exists()).toBe(true)
    expect(entry.text()).toContain('微信客服')

    expect(vm.contactVisible).toBe(false)
    vm.openContactSheet()
    await flushPromises()
    expect(vm.contactVisible).toBe(true)
    // 弹层内容：二维码图 + 长按识别 + 描述问题引导
    expect(wrapper.find('.v2-help__sheet-qr').exists()).toBe(true)
    const hints = wrapper.findAll('.v2-help__sheet-hint').map((n) => n.text())
    expect(hints.join('\n')).toContain('长按识别')
    expect(hints.join('\n')).toContain('描述你的问题')
    wrapper.unmount()
  })

  it('微信客服：未配置（mediaId 缺席）时入口不渲染（fail-closed），弹层不出现', async () => {
    supportApi.getContactSupport.mockResolvedValue(contactBody({ serviceQrMediaId: null, announcement: null }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as HelpVm
    expect(contentApi.getMediaDownloadUrls).not.toHaveBeenCalled()
    expect(vm.contactQrUrl).toBe('')
    expect(wrapper.find('.v2-help__contact .v2-help__primary').exists()).toBe(false)
    wrapper.unmount()
  })

  it('微信客服：换签失败（媒体被清理/rejected）与接口异常同样隐藏入口，不打断帮助页', async () => {
    // rejected 空 urls：互斥且穷尽语义下"不在 urls 即失败"，不猜 URL
    contentApi.getMediaDownloadUrls.mockResolvedValueOnce({ urls: {}, rejected: { [MEDIA_ID]: { mediaId: MEDIA_ID, errorCode: 'MEDIA_NOT_FOUND' } } })
    let wrapper = await mountPage()
    let vm = wrapper.vm as unknown as HelpVm
    expect(vm.contactQrUrl).toBe('')
    expect(wrapper.find('.v2-help__contact .v2-help__primary').exists()).toBe(false)
    wrapper.unmount()

    // 接口整体异常：静默维持隐藏，FAQ 主体照常
    supportApi.getContactSupport.mockRejectedValueOnce(new Error('down'))
    wrapper = await mountPage()
    vm = wrapper.vm as unknown as HelpVm
    expect(vm.contactQrUrl).toBe('')
    expect(vm.filtered).toHaveLength(12)
    wrapper.unmount()
  })
})
