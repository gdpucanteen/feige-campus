/**
 * V2 发帖页深层补测（覆盖率棘轮第二轮）：
 *  - POLL 选项本地校验：数量越界（<2 / >4）、选项重复；
 *  - PARTY 组局本地校验：时间未选 / 时间已过 / 地点空 / 地点超长 / 人数越界；
 *  - selectKind 已带媒体时切到 POLL/PARTY → 确认清空媒体；取消则保留原 kind。
 * 不改变业务行为，只补未覆盖分支。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'

const { taro, contentApi, mediaApi } = vi.hoisted(() => ({
  taro: {
    getCurrentInstance: vi.fn(),
    getCurrentPages: vi.fn(() => []),
    useUnload: vi.fn(),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
    showToast: vi.fn(),
    showModal: vi.fn(),
    navigateTo: vi.fn(),
    navigateBack: vi.fn(() => Promise.resolve()),
    switchTab: vi.fn(() => Promise.resolve()),
    chooseMedia: vi.fn(),
    vibrateShort: vi.fn(),
  },
  contentApi: { createContent: vi.fn(), getMediaDownloadUrl: vi.fn(), topicsPager: vi.fn(), listFollows: vi.fn() },
  mediaApi: { uploadMediaFile: vi.fn() },
}))

vi.mock('../shared/PrivacyAuthorizationSheet.vue', () => ({ default: { name: 'PrivacyAuthorizationSheetStub', render: () => null } }))
const sessionClaims = vi.hoisted(() => ({ sub: 'user-a', tnl: 'school-a', sid: 'session-a' }))
vi.mock('../../services/api/client', async (load) => ({
  ...await load<typeof import('../../services/api/client')>(),
  currentAccessToken: () => `test.${btoa(JSON.stringify(sessionClaims))}.test`,
}))
vi.mock('@tarojs/taro', () => ({ default: taro, getCurrentPages: taro.getCurrentPages, useDidShow: vi.fn(), useUnload: taro.useUnload }))
vi.mock('../../services/api/content', () => contentApi)
vi.mock('../../services/api/media', () => mediaApi)

async function mountPage(): Promise<VueWrapper<unknown>> {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, { global: { config: { warnHandler: () => undefined } } })
  await flushPromises()
  return wrapper
}

interface PublishVm {
  state: string
  validationText: string
  form: { kind: string; body: string }
  mediaItems: Array<{ key: string; filePath: string; status: string }>
  pollOptionInputs: string[]
  partyDate: string
  partyTime: string
  partyLocation: string
  partyCapacity: number
  partyAt: Date | null
  selectKind: (kind: string) => void
  handlePublish: () => Promise<void>
}

beforeEach(() => {
  vi.clearAllMocks()
  taro.getCurrentInstance.mockReturnValue({ router: { params: {} } })
  taro.getStorageSync.mockReturnValue('')
  taro.showModal.mockResolvedValue({ confirm: true })
  contentApi.topicsPager.mockReturnValue({ next: () => Promise.resolve({ items: [], hasMore: false }) })
  contentApi.createContent.mockResolvedValue({ id: 'ct-ok', state: 'UNDER_REVIEW' })
})

describe('v2 发帖深层 · POLL 选项本地校验', () => {
  it('只有 1 个有效选项 → validationText 投票需要 2~4 个选项', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm
    vm.form.kind = 'POLL'
    vm.form.body = '中午吃什么'
    vm.pollOptionInputs.splice(0, vm.pollOptionInputs.length, '麻辣烫', '  ')
    await vm.handlePublish()
    await flushPromises()
    expect(vm.validationText).toBe('投票需要 2~4 个选项')
    expect(contentApi.createContent).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('>4 个有效选项（push 到 5 个）→ 同样触发数量校验', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm
    vm.form.kind = 'POLL'
    vm.form.body = '选项数越界'
    vm.pollOptionInputs.splice(0, vm.pollOptionInputs.length, 'a', 'b', 'c', 'd', 'e')
    await vm.handlePublish()
    await flushPromises()
    expect(vm.validationText).toBe('投票需要 2~4 个选项')
    wrapper.unmount()
  })

  it('2 个选项内容重复 → "投票选项不能重复"', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm
    vm.form.kind = 'POLL'
    vm.form.body = '重复选项'
    vm.pollOptionInputs.splice(0, vm.pollOptionInputs.length, '麻辣香锅', '麻辣香锅')
    await vm.handlePublish()
    await flushPromises()
    expect(vm.validationText).toBe('投票选项不能重复')
    wrapper.unmount()
  })
})

describe('v2 发帖深层 · PARTY 组局本地校验', () => {
  it('未填活动时间 → "请选择活动时间"', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm
    vm.form.kind = 'PARTY'
    vm.form.body = '周末爬山局'
    vm.partyLocation = '旗峰公园南门'
    await vm.handlePublish()
    await flushPromises()
    expect(vm.validationText).toBe('请选择活动时间')
    expect(contentApi.createContent).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('活动时间已过 → "活动时间必须晚于当前时刻"', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm
    vm.form.kind = 'PARTY'
    vm.form.body = '时间已过'
    vm.partyDate = '2020-01-01'
    vm.partyTime = '08:00'
    vm.partyLocation = '旗峰公园南门'
    expect(vm.partyAt).not.toBeNull()
    await vm.handlePublish()
    await flushPromises()
    expect(vm.validationText).toBe('活动时间必须晚于当前时刻')
    wrapper.unmount()
  })

  it('地点为空 → "请填写活动地点"；地点 129 字符 → "地点不超过 128 个字符"', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm
    vm.form.kind = 'PARTY'
    vm.form.body = '地点校验'
    // 未来时间
    const future = new Date(Date.now() + 86_400_000 * 7)
    vm.partyDate = `${future.getFullYear()}-${String(future.getMonth() + 1).padStart(2, '0')}-${String(future.getDate()).padStart(2, '0')}`
    vm.partyTime = '10:00'

    vm.partyLocation = '   '
    await vm.handlePublish()
    await flushPromises()
    expect(vm.validationText).toBe('请填写活动地点')

    vm.partyLocation = '地'.repeat(129)
    await vm.handlePublish()
    await flushPromises()
    expect(vm.validationText).toBe('地点不超过 128 个字符')
    wrapper.unmount()
  })

  it('人数上限 1 或 600 → "人数上限须在 2~500 之间"', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm
    vm.form.kind = 'PARTY'
    vm.form.body = '人数校验'
    const future = new Date(Date.now() + 86_400_000 * 7)
    vm.partyDate = `${future.getFullYear()}-${String(future.getMonth() + 1).padStart(2, '0')}-${String(future.getDate()).padStart(2, '0')}`
    vm.partyTime = '10:00'
    vm.partyLocation = '旗峰公园南门'
    vm.partyCapacity = 1
    await vm.handlePublish()
    await flushPromises()
    expect(vm.validationText).toBe('人数上限须在 2~500 之间')

    vm.partyCapacity = 600
    await vm.handlePublish()
    await flushPromises()
    expect(vm.validationText).toBe('人数上限须在 2~500 之间')
    wrapper.unmount()
  })
})

describe('v2 发帖深层 · selectKind 带媒体确认流', () => {
  it('已有媒体时切到 POLL → 确认清空媒体并切 kind；取消 → kind 不变', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm
    // 造一张已上传媒体
    vm.mediaItems.push({ key: 'm1', filePath: 'local://a.jpg', status: 'done' })
    expect(vm.mediaItems.length).toBe(1)

    taro.showModal.mockResolvedValue({ confirm: true })
    vm.selectKind('POLL')
    await flushPromises()
    expect(vm.form.kind).toBe('POLL')
    expect(vm.mediaItems.length).toBe(0)
    wrapper.unmount()
  })

  it('取消确认 → kind 保持 POST 不切', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm
    vm.mediaItems.push({ key: 'm1', filePath: 'local://a.jpg', status: 'done' })
    taro.showModal.mockResolvedValue({ confirm: false })
    vm.selectKind('PARTY')
    await flushPromises()
    expect(vm.form.kind).toBe('POST')
    expect(vm.mediaItems.length).toBe(1)
    wrapper.unmount()
  })
})
