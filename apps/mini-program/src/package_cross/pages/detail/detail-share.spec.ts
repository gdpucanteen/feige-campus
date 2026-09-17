/**
 * 跨校帖子详情页转发接线测试 — P1-11
 * 转发按钮 = button[open-type=share] 触发原生分享卡；tap 同时调
 * POST /v1/content/{contentId}/forward（ContentController P3-19），成功后本地 forwardNum +1。
 * useShareAppMessage 提供分享卡：标题=帖文截断、落地主站内容详情页、首图作封面。
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'

// ============ Mock Taro ============
const mockTaro = {
  navigateTo: vi.fn(),
  showToast: vi.fn(),
  previewImage: vi.fn(),
}
const taroHooks: { load: Array<(options?: Record<string, string>) => void>; share: Array<() => Record<string, string>> } = {
  load: [],
  share: [],
}
vi.mock('@tarojs/taro', () => ({
  default: mockTaro,
  useLoad: (cb: (options?: Record<string, string>) => void) => { taroHooks.load.push(cb) },
  useShareAppMessage: (cb: () => Record<string, string>) => { taroHooks.share.push(cb) },
}))

// ============ Mock vue-i18n ============
vi.mock('vue-i18n', () => ({
  useI18n: () => ({ t: (key: string) => key }),
}))

// ============ Mock API ============
const mockGetDetail = vi.fn()
const mockForward = vi.fn()
const mockLike = vi.fn()
vi.mock('@/services/api', () => ({
  contentApi: { getDetail: mockGetDetail, forward: mockForward, like: mockLike },
  userApi: { getProfile: vi.fn().mockResolvedValue({}), checkFollow: vi.fn().mockResolvedValue(false), follow: vi.fn() },
}))

vi.mock('@/components/CustomNavBar.vue', () => ({
  default: { template: '<div class="nav-bar-stub" />' },
}))

const mountPage = async () => {
  const mod = await import('./index.vue')
  return mount(mod.default)
}

const CONTENT_ID = 'c1'
const detailFixture = {
  contentId: CONTENT_ID,
  title: '出一辆九成新自行车',
  contentText: '校内自提，可小刀',
  mediaUrls: JSON.stringify(['https://cdn/a.jpg', 'https://cdn/b.jpg']),
  createTime: '2026-01-01 10:00:00',
  commentNum: 2,
  liked: false,
  upNum: 5,
  forwardNum: 2,
  userId: 'u1',
}

const getShareInfo = () => taroHooks.share[taroHooks.share.length - 1]

describe('package_cross/detail 转发接线', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    taroHooks.load = []
    taroHooks.share = []
    mockGetDetail.mockResolvedValue({ ...detailFixture })
    mockForward.mockResolvedValue(undefined)
  })

  const mountLoaded = async () => {
    const wrapper = await mountPage()
    taroHooks.load.forEach((cb) => cb({ id: CONTENT_ID }))
    await flushPromises()
    return wrapper
  }

  it('转发按钮渲染 forwardNum 计数并以 open-type=share 触发原生分享', async () => {
    const wrapper = await mountLoaded()
    const btn = wrapper.find('.cross-detail-page__share-btn')
    expect(btn.exists()).toBe(true)
    expect(btn.attributes('open-type')).toBe('share')
    expect(btn.text()).toContain('2')
    wrapper.unmount()
  })

  it('tap 转发按钮 → 调 /v1/content/{id}/forward 且本地计数 +1', async () => {
    const wrapper = await mountLoaded()
    await wrapper.find('.cross-detail-page__share-btn').trigger('tap')
    await flushPromises()

    expect(mockForward).toHaveBeenCalledTimes(1)
    expect(mockForward).toHaveBeenCalledWith(CONTENT_ID)
    const count = wrapper.find('.cross-detail-page__share-btn .cross-detail-page__action-count')
    expect(count.text()).toBe('3')
    wrapper.unmount()
  })

  it('转发计数接口失败 → 计数保持不变，不抛错', async () => {
    mockForward.mockRejectedValueOnce(new Error('network'))
    const wrapper = await mountLoaded()
    await wrapper.find('.cross-detail-page__share-btn').trigger('tap')
    await flushPromises()

    expect(mockForward).toHaveBeenCalledWith(CONTENT_ID)
    const count = wrapper.find('.cross-detail-page__share-btn .cross-detail-page__action-count')
    expect(count.text()).toBe('2')
    wrapper.unmount()
  })

  it('useShareAppMessage: 标题截断、落地主站详情页深链、首图作封面', async () => {
    const wrapper = await mountLoaded()
    const share = getShareInfo()
    expect(share).toBeDefined()
    expect(share!().path).toBe(`/pages/content-detail/index?id=${CONTENT_ID}`)
    expect(share!().imageUrl).toBe('https://cdn/a.jpg')
    expect(share!().title).toBe('出一辆九成新自行车')
    wrapper.unmount()
  })

  it('无标题时分享标题回退正文截断（40 字上限）', async () => {
    mockGetDetail.mockResolvedValue({ ...detailFixture, title: undefined, contentText: '正'.repeat(60) })
    const wrapper = await mountLoaded()
    const share = getShareInfo()
    const title = share!().title
    expect(title.startsWith('正正正')).toBe(true)
    expect(title.endsWith('…')).toBe(true)
    expect(title.length).toBe(41) // 40 字 + 省略号
    wrapper.unmount()
  })
})
