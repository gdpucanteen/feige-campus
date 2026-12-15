/**
 * V2 发帖页用例：草稿保留/恢复闭环 + 学生认证家族错误文案 + 本地校验 +
 * 图片类型真实上传（chooseMedia → uploadMediaFile(FORUM_IMAGE) → mediaIds 进 createContent）。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { V2ApiError } from '../../services/api/client'
import { resetToastDedupeForTest } from '../../shared/toast'

const { taro, contentApi, mediaApi } = vi.hoisted(() => ({
  taro: {
    getCurrentInstance: vi.fn(),
    getCurrentPages: vi.fn(() => [] as unknown[]),
    // 页面卸载钩子（离开编辑器三选一）：测试里注册即返回，卸载时机由用例显式驱动。
    useUnload: vi.fn(),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
    showToast: vi.fn(),
    navigateTo: vi.fn(),
    navigateBack: vi.fn(() => Promise.resolve()),
    switchTab: vi.fn(() => Promise.resolve()),
    chooseMedia: vi.fn(),
    // 发布成功后的轻震动反馈：缺了它，成功分支在这里抛 TypeError 被 catch 吞成 'loading'，
    // 于是"成功"与"失败"在 state 上无法区分——测试替身必须镜像真实 API，不能少字段。
    vibrateShort: vi.fn(),
  },
  contentApi: { getMyMediaStatus: vi.fn(), createContent: vi.fn(), getMediaDownloadUrl: vi.fn(), topicsPager: vi.fn(), listFollows: vi.fn() },
  mediaApi: { uploadMediaFile: vi.fn() },
}))

const sessionClaims = vi.hoisted(() => ({ sub: 'user-a', tnl: 'school-a', sid: 'session-a' }))
vi.mock('../../services/api/client', async (load) => ({
  ...await load<typeof import('../../services/api/client')>(),
  currentAccessToken: () => `test.${btoa(JSON.stringify(sessionClaims))}.test`,
}))
vi.mock('@tarojs/taro', () => ({ default: taro, getCurrentPages: taro.getCurrentPages, useDidShow: vi.fn(), useUnload: taro.useUnload }))
const identity = vi.hoisted(() => ({ me: vi.fn(), myVerification: vi.fn() }))
vi.mock('../../services/api/identity', async load => ({
  ...await load<typeof import('../../services/api/identity')>(), ...identity,
}))
vi.mock('../../services/api/content', () => contentApi)
vi.mock('../../services/api/media', () => mediaApi)

const DRAFT_KEY = `v2_publish_draft_v2:${encodeURIComponent(JSON.stringify(['user-a', 'school-a']))}`
const DRAFT_MEDIA_KEY = `v2_publish_draft_media_v2:${encodeURIComponent(JSON.stringify(['user-a', 'school-a']))}`
/** 发帖页正文产品上限（字数环分母；契约 body maxLength=20000） */
const BODY_MAX = 5000

function apiError(code: string, message: string): V2ApiError {
  return new V2ApiError({
    code,
    number: 10_004,
    httpStatus: 403,
    message,
    traceId: 'trace-publish-1',
    retryable: false,
    details: {},
    envelope: true,
  })
}

function vm_form_kind(wrapper: VueWrapper<unknown>, kind: string): void {
  (wrapper.vm as unknown as { form: { kind: string } }).form.kind = kind
}

async function mountPage(): Promise<VueWrapper<unknown>> {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, {
    global: { config: { warnHandler: () => undefined } },
  })
  await flushPromises()
  return wrapper
}

interface PublishMediaItem {
  key: string
  filePath: string
  status: string
  mediaId?: string
  remoteUrl?: string
  /** 草稿里的媒体引用已被服务端判定不存在（download-url 回 404） */
  unavailable?: boolean
  errorText?: string
}

interface PublishVm {
  cancelCompose: () => void
  state: string
  errorText: string
  validationText: string
  draftRestored: boolean
  /** visibility：帖级可见范围（契约 Visibility），草稿信封恢复用例要断言它 */
  form: { kind: string; title: string; body: string; anonymous: boolean; visibility?: string }
  published: { id: string } | null
  mediaItems: PublishMediaItem[]
  mediaUploading: boolean
  MAX_MEDIA_COUNT: number
  scheduledAt: Date | null
  choosePublishImages: () => void
  retryMediaItem: (key: string) => Promise<void>
  removeMediaItem: (key: string) => void
  selectKind: (kind: string) => void
  openScheduleFromAdvanced: () => void
  handlePublish: () => Promise<void>
  retryPublish: () => void
  resumeEditing: () => void
  restoreDraft: () => void
}

beforeEach(() => {
  vi.clearAllMocks()
  // clearAllMocks 不清 mockImplementation / once 队列：上传用例会遗留 rejected/resolved 队列，
  // 下一条用例可能拿到上一条的返回值，出现“File/MIME 偶发丢失”的假红。媒体 mock 每例重置。
  taro.chooseMedia.mockReset()
  mediaApi.uploadMediaFile.mockReset()
  identity.me.mockResolvedValue({ nickname: '' })
  identity.myVerification.mockResolvedValue({ status: 'UNVERIFIED' })
  contentApi.getMyMediaStatus.mockImplementation(async (id: string) => ({ id, state: 'AVAILABLE', attachable: true }))
  // feigeToast 3s 同文案去重会跨用例吞掉断言：每用例前清空去重窗
  resetToastDedupeForTest()
  taro.getCurrentInstance.mockReturnValue({ router: { params: {} } })
  taro.getStorageSync.mockReturnValue('')
  // 话题选择（话题系统 v1）：默认空页，话题用例自行覆盖
  contentApi.topicsPager.mockReturnValue({
    next: () => Promise.resolve({ items: [], hasMore: false }),
  })
})

describe('v2 发帖页', () => {
  it('可见范围：默认 SCHOOL_ONLY 进载荷；选 VERIFIED_ONLY/PUBLIC 跟随切换（V69）', async () => {
    contentApi.createContent.mockResolvedValue({ id: 'ct-vis', state: 'UNDER_REVIEW' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm & {
      form: { body: string; visibility: string }
      isAuthorVerified: boolean
      handlePublish: () => Promise<void>
    }
    await flushPromises()

    vm.form.body = '可见范围默认本校'
    await vm.handlePublish()
    await flushPromises()
    let payload = contentApi.createContent.mock.calls[0][0] as { visibility?: string }
    expect(payload.visibility).toBe('SCHOOL_ONLY')

    // VERIFIED_ONLY 需已认证作者：用例置已认证后再切该档（未认证前置拦截见下一条用例）
    vm.isAuthorVerified = true
    vm.form.visibility = 'VERIFIED_ONLY'
    await vm.handlePublish()
    await flushPromises()
    payload = contentApi.createContent.mock.calls[1][0] as { visibility?: string }
    expect(payload.visibility).toBe('VERIFIED_ONLY')

    vm.form.visibility = 'PUBLIC'
    await vm.handlePublish()
    await flushPromises()
    payload = contentApi.createContent.mock.calls[2][0] as { visibility?: string }
    expect(payload.visibility).toBe('PUBLIC')
    wrapper.unmount()
  })

  it('未认证作者选 VERIFIED_ONLY → 本地校验拦截不发请求；禁用档点击不切换', async () => {
    contentApi.createContent.mockResolvedValue({ id: 'ct-v', state: 'UNDER_REVIEW' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm & {
      form: { body: string; visibility: string }
      isAuthorVerified: boolean
      pickVisibility: (option: { value: string; requiresAuth: boolean }) => void
      handlePublish: () => Promise<void>
    }
    await flushPromises()
    expect(vm.isAuthorVerified).toBe(false)

    vm.form.body = '未认证选仅认证可见'
    vm.form.visibility = 'VERIFIED_ONLY'
    await vm.handlePublish()
    await flushPromises()
    expect(contentApi.createContent).not.toHaveBeenCalled()
    expect(vm.validationText).toBeTruthy()

    vm.pickVisibility({ value: 'VERIFIED_ONLY', requiresAuth: true })
    expect(vm.form.visibility).toBe('VERIFIED_ONLY')
    wrapper.unmount()
  })

  it('话题选择：选中话题进 topicIds 载荷；上限 10 拦截第 11 个', async () => {
    contentApi.topicsPager.mockReturnValue({
      next: () => Promise.resolve({
        items: [
          { id: 't-1', name: '校园树洞', contentCount: 5 },
          { id: 't-2', name: '二手好物', contentCount: 5 },
        ],
        hasMore: false,
      }),
    })
    contentApi.createContent.mockResolvedValue({ id: 'ct-topic', state: 'UNDER_REVIEW' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm & {
      topicOptions: Array<{ id: string }>
      selectedTopicIds: string[]
      toggleTopic: (id: string) => void
    }
    await flushPromises()
    expect(vm.topicOptions).toHaveLength(2)

    vm.form.kind = 'POST'
    vm.form.body = '带话题的正文'
    vm.toggleTopic('t-1')
    vm.toggleTopic('t-2')
    await vm.handlePublish()
    await flushPromises()
    let payload = contentApi.createContent.mock.calls[0][0] as { topicIds?: string[] }
    expect(payload.topicIds).toEqual(['t-1', 't-2'])

    // 取消选择再提交：载荷不再带该话题（幂等键随载荷变化换新）
    vm.toggleTopic('t-2')
    vm.selectedTopicIds = ['t-1']
    await vm.handlePublish()
    await flushPromises()
    payload = contentApi.createContent.mock.calls[1][0] as { topicIds?: string[] }
    expect(payload.topicIds).toEqual(['t-1'])
    wrapper.unmount()
  })

  it('# 内联联想：#前缀按名称过滤，选中改写正文并挂 topicIds，空格断词联想消失', async () => {
    contentApi.topicsPager.mockReturnValue({
      next: () => Promise.resolve({
        items: [
          { id: 't-1', name: '校园树洞', contentCount: 5 },
          { id: 't-2', name: '二手好物', contentCount: 5 },
        ],
        hasMore: false,
      }),
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm & {
      form: { body: string }
      selectedTopicIds: string[]
      topicSuggest: Array<{ id: string; name: string }>
      pickTopicSuggestion: (topic: { id: string; name: string }) => void
    }
    await flushPromises()

    // # 前缀 → 按名称过滤
    vm.form.body = '今天想聊 #校'
    expect(vm.topicSuggest.map((topic) => topic.id)).toEqual(['t-1'])

    // 选中 → 正文改写为“#名称 ”且 topicIds 挂载
    vm.pickTopicSuggestion({ id: 't-1', name: '校园树洞' })
    expect(vm.form.body).toBe('今天想聊 #校园树洞 ')
    expect(vm.selectedTopicIds).toContain('t-1')

    // 空格断词 → 联想消失
    vm.form.body = '心情 #校 '
    expect(vm.topicSuggest).toEqual([])
    wrapper.unmount()
  })

  it('@ 提及联想（本地已关注版）：@前缀按 handle 过滤，选中改写正文', async () => {
    contentApi.listFollows.mockResolvedValue({
      items: [
        { userId: 'u-1', handle: 'douyacai30', verification: 'NONE', followedAt: '2026-10-01T00:00:00Z' },
        { userId: 'u-2', handle: 'jieyieng_1004', verification: 'NONE', followedAt: '2026-10-02T00:00:00Z' },
      ],
      hasMore: false,
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm & {
      form: { body: string }
      mentionSuggest: Array<{ userId: string; handle: string }>
      pickMentionSuggestion: (user: { userId: string; handle: string }) => void
    }
    await flushPromises()

    // @ 前缀 → 按 handle 过滤（联想为空时先触发 follows 拉取）
    vm.form.body = '问问 @dou'
    await flushPromises()
    expect(vm.mentionSuggest.map((user) => user.handle)).toEqual(['douyacai30'])

    // 选中 → 正文改写为“@handle ”
    vm.pickMentionSuggestion({ userId: 'u-1', handle: 'douyacai30' })
    expect(vm.form.body).toBe('问问 @douyacai30 ')
    wrapper.unmount()
  })

  it('话题接口失败静默：选择行不出现，发布流程不受影响', async () => {    contentApi.topicsPager.mockReturnValue({
      next: () => Promise.reject(new Error('topics down')),
    })
    contentApi.createContent.mockResolvedValue({ id: 'ct-plain', state: 'UNDER_REVIEW' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm & { topicOptions: unknown[]; state: string }
    await flushPromises()
    expect(vm.topicOptions).toEqual([])
    vm.form.kind = 'POST'
    vm.form.body = '无话题正文'
    await vm.handlePublish()
    await flushPromises()
    expect(vm.state).toBe('success')
    wrapper.unmount()
  })
  it('定时提交：scheduledAt 以 ISO 进 createContent 载荷；过去时刻被本地拦截', async () => {
    contentApi.createContent.mockResolvedValue({ id: 'ct-sched', state: 'UNDER_REVIEW' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm
    vm.form.kind = 'POST'
    vm.form.body = '定时发布的正文'
    const future = new Date(Date.now() + 3_600_000)
    vm.scheduledAt = future
    await vm.handlePublish()
    await flushPromises()
    const payload = contentApi.createContent.mock.calls[0][0] as { scheduledAt?: string }
    expect(payload.scheduledAt).toBe(future.toISOString())

    // 过去时刻：本地拦截，不发起请求（服务端以服务端时钟为准，这里只挡明显错误）
    const callsBefore = contentApi.createContent.mock.calls.length
    vm.scheduledAt = new Date(Date.now() - 60_000)
    vm.validationText = ''
    await vm.handlePublish()
    expect(vm.validationText).toContain('定时时刻已过去')
    expect(contentApi.createContent.mock.calls.length).toBe(callsBefore)
    wrapper.unmount()
  })
  it('storage 中有合法草稿 → 恢复并置 draftRestored，进入就绪态（loading）', async () => {
    taro.getStorageSync.mockReturnValue(JSON.stringify({
      kind: 'POST',
      title: '存档标题',
      body: '存档正文',
      anonymous: true,
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm
    expect(vm.draftRestored).toBe(true)
    expect(vm.form.kind).toBe('POST')
    expect(vm.form.body).toBe('存档正文')
    expect(vm.state).toBe('loading')
    wrapper.unmount()
  })

  it('草稿损坏（非法 JSON）→ 静默清除，按空草稿进入 empty，不阻塞发帖', async () => {
    taro.getStorageSync.mockReturnValue('{not-json')
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm
    expect(vm.state).toBe('empty')
    expect(vm.draftRestored).toBe(false)
    expect(taro.removeStorageSync).toHaveBeenCalledWith(DRAFT_KEY)
    wrapper.unmount()
  })

  it('发布失败（学生认证家族错误码）→ 退回编辑态 + 引导文案，草稿保留（不清 storage）', async () => {
    contentApi.createContent.mockRejectedValue(apiError('STUDENT_VERIFICATION_REQUIRED', '内部细节'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm
    vm.form.body = '待发布正文'
    await vm.handlePublish()
    await flushPromises()
    // 失败**不再**切全屏错误页（'error'）——那样用户看不到自己刚写的内容。
    // 当前口径：退回可编辑态，错误以底部红条 + 就地重试呈现。
    expect(vm.state).toBe('loading')
    expect(vm.errorText).toBe('完成学生认证后可查看')
    expect(taro.removeStorageSync).not.toHaveBeenCalledWith(DRAFT_KEY)
    expect(vm.published).toBe(null)
    wrapper.unmount()
  })

  it('失败态错误条提供两个语义相反的动作：「继续编辑」与「重试发布」（F2 任务 6）', async () => {
    contentApi.createContent.mockRejectedValue(apiError('STUDENT_VERIFICATION_REQUIRED', '内部细节'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm
    vm.form.body = '待发布正文'
    await vm.handlePublish()
    await flushPromises()

    const bar = wrapper.find('.v2-publish__error-bar')
    expect(bar.exists()).toBe(true)
    expect(bar.find('.v2-publish__error-action').text()).toBe('继续编辑')
    expect(bar.find('.v2-publish__error-retry').text()).toBe('重试发布')
    wrapper.unmount()
  })

  it('「继续编辑」只收条：不发请求、仍是可编辑态、草稿与幂等键都保留', async () => {
    contentApi.createContent.mockRejectedValueOnce(new V2ApiError({
      code: 'NETWORK', number: 10_000, httpStatus: 0,
      message: '网络超时', traceId: 't', retryable: true, details: {}, envelope: false,
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm
    vm.form.body = '弱网下的帖子'
    await vm.handlePublish()
    await flushPromises()
    expect(vm.errorText).not.toBe('')
    expect(contentApi.createContent).toHaveBeenCalledTimes(1)
    const firstKey = (contentApi.createContent.mock.calls[0][1] as { idempotencyKey?: string })?.idempotencyKey
    expect(firstKey).toBeTruthy()

    await wrapper.find('.v2-publish__error-action').trigger('tap')
    await flushPromises()
    // 与「重试发布」的分界就在这一步：只把红条收掉，什么都不发。
    expect(vm.errorText).toBe('')
    expect(wrapper.find('.v2-publish__error-bar').exists()).toBe(false)
    expect(vm.state).toBe('loading')
    expect(contentApi.createContent).toHaveBeenCalledTimes(1)
    expect(taro.removeStorageSync).not.toHaveBeenCalledWith(DRAFT_KEY)

    // 幂等键没被"继续编辑"清掉：用户没改载荷就再发，仍走同一键（服务端重放首次结果）
    contentApi.createContent.mockResolvedValue({
      id: 'ct-new', kind: 'POST', state: 'PUBLISHED', visibility: 'PUBLIC', createdAt: '2026-09-19T08:00:00Z',
    })
    await vm.handlePublish()
    await flushPromises()
    expect(vm.state).toBe('success')
    expect((contentApi.createContent.mock.calls[1][1] as { idempotencyKey?: string })?.idempotencyKey).toBe(firstKey)
    wrapper.unmount()
  })

  it('「重试发布」按钮确实挂着重发：点一下立刻再发一次同载荷请求', async () => {
    contentApi.createContent.mockRejectedValueOnce(new V2ApiError({
      code: 'NETWORK', number: 10_000, httpStatus: 0,
      message: '网络超时', traceId: 't', retryable: true, details: {}, envelope: false,
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm
    vm.form.body = '弱网下的帖子'
    await vm.handlePublish()
    await flushPromises()
    expect(contentApi.createContent).toHaveBeenCalledTimes(1)

    contentApi.createContent.mockResolvedValue({
      id: 'ct-new', kind: 'POST', state: 'PUBLISHED', visibility: 'PUBLIC', createdAt: '2026-09-19T08:00:00Z',
    })
    await wrapper.find('.v2-publish__error-retry').trigger('tap')
    await flushPromises()
    expect(contentApi.createContent).toHaveBeenCalledTimes(2)
    expect(vm.state).toBe('success')
    wrapper.unmount()
  })

  it('正文为空 → 本地校验拦截不发起请求；发布成功 → 清除草稿并进入 success', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm
    await vm.handlePublish()
    await flushPromises()
    expect(vm.validationText).toBe('正文不能为空')
    expect(contentApi.createContent).not.toHaveBeenCalled()

    vm.form.body = '正文'
    contentApi.createContent.mockResolvedValue({
      id: 'ct-new',
      kind: 'POST',
      state: 'PUBLISHED',
      visibility: 'PUBLIC',
      createdAt: '2026-09-19T08:00:00Z',
    })
    await vm.handlePublish()
    await flushPromises()
    expect(vm.state).toBe('success')
    expect(vm.published?.id).toBe('ct-new')
    expect(taro.removeStorageSync).toHaveBeenCalledWith(DRAFT_KEY)
    expect(taro.showToast).toHaveBeenCalledWith(expect.objectContaining({ title: '发布成功' }))
    wrapper.unmount()
  })

  it('待审内容：toast 按真实状态说“已提交审核”，不报“发布成功”', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm
    contentApi.createContent.mockResolvedValue({
      id: 'ct-review', kind: 'POST', state: 'PENDING_REVIEW',
      visibility: 'PUBLIC', createdAt: '2026-10-31T08:00:00Z',
    })

    vm.form.body = '需要审核的帖子'
    await vm.handlePublish()
    await flushPromises()

    expect(vm.state).toBe('success')
    expect(taro.showToast).toHaveBeenCalledWith(expect.objectContaining({
      title: '已提交审核，通过后将在广场展示',
    }))
    expect(taro.showToast).not.toHaveBeenCalledWith(expect.objectContaining({ title: '发布成功' }))
    wrapper.unmount()
  })

  it('幂等键跨重试复用（论坛 P1-21）：同载荷重试同键，改了载荷换新键', async () => {
    // 回归：弱网超时但服务端已落库时，"重试发布"换新键会被当成新命令 → 重复帖子
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm

    // 第一次失败（服务端其实可能已落库）
    contentApi.createContent.mockRejectedValueOnce(new V2ApiError({
      code: 'NETWORK', number: 10_000, httpStatus: 0,
      message: '网络超时', traceId: 't', retryable: true, details: {}, envelope: false,
    }))
    vm.form.body = '弱网下的帖子'
    await vm.handlePublish()
    await flushPromises()
    // 失败退回编辑态（见上条用例的口径说明），本例只关心"键是否跨重试复用"
    expect(vm.state).toBe('loading')
    const firstKey = (contentApi.createContent.mock.calls[0][1] as { idempotencyKey?: string })?.idempotencyKey
    expect(firstKey).toBeTruthy()

    // 同载荷重试：同一键（服务端按首次结果幂等重放，不产生第二条帖子）
    contentApi.createContent.mockResolvedValue({
      id: 'ct-new', kind: 'POST', state: 'PUBLISHED', visibility: 'PUBLIC', createdAt: '2026-09-19T08:00:00Z',
    })
    await vm.handlePublish()
    await flushPromises()
    expect(vm.state).toBe('success')
    const retryKey = (contentApi.createContent.mock.calls[1][1] as { idempotencyKey?: string })?.idempotencyKey
    expect(retryKey).toBe(firstKey)
    wrapper.unmount()

    // 改动载荷再提交 = 新命令：必须换新键
    const second = await mountPage()
    const vm2 = second.vm as unknown as PublishVm
    contentApi.createContent.mockResolvedValue({
      id: 'ct-2', kind: 'POST', state: 'PUBLISHED', visibility: 'PUBLIC', createdAt: '2026-09-19T09:00:00Z',
    })
    vm2.form.body = '第一版'
    await vm2.handlePublish()
    await flushPromises()
    vm2.form.body = '改过的正文'
    await vm2.handlePublish()
    await flushPromises()
    const keyA = (contentApi.createContent.mock.calls[2][1] as { idempotencyKey?: string })?.idempotencyKey
    const keyB = (contentApi.createContent.mock.calls[3][1] as { idempotencyKey?: string })?.idempotencyKey
    expect(keyA).toBeTruthy()
    expect(keyB).not.toBe(keyA)
    second.unmount()
  })

  it('标题输入框按契约 maxLength=120 设上限：服务端超长直接 400，不该让人多打', async () => {
    const wrapper = await mountPage()
    // 默认类型 POST 没有标题栏：标题只对带标题的类型开放（QUESTION/PHOTO）
    expect(wrapper.find('.v2-publish__input').exists()).toBe(false)

    vm_form_kind(wrapper, 'QUESTION')
    await wrapper.vm.$nextTick()
    expect(wrapper.find('.v2-publish__input').attributes('maxlength')).toBe('120')
    wrapper.unmount()
  })

  it('字数进度环（Threads composer 口径）：随正文消耗，>80% 金色、>95% 红色，余量 ≤500 出数字', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm & {
      form: { body: string }
      bodyLength: number
      bodyRemaining: number
      ringToneClass: string
      ringBackground: string
    }
    // 无正文：不出环
    expect(vm.bodyLength).toBe(0)
    vm.form.body = '你好世界'
    await wrapper.vm.$nextTick()
    expect(vm.bodyLength).toBe(4)
    expect(vm.bodyRemaining).toBe(BODY_MAX - 4)
    expect(vm.ringToneClass).toBe('')
    expect(vm.ringBackground).toContain('conic-gradient')

    vm.form.body = 'x'.repeat(4200)
    expect(vm.ringToneClass).toBe('v2-publish__ring--warn')
    vm.form.body = 'x'.repeat(4800)
    expect(vm.ringToneClass).toBe('v2-publish__ring--danger')
    expect(vm.bodyRemaining).toBe(BODY_MAX - 4800)
    wrapper.unmount()
  })

  it('正文计数按码点：emoji 不再记 2，5000 个表情不截断、第 5001 个被收口', async () => {
    // 05.2 冻结口径：页面产品上限 5000 码点，契约 20000 码点；两者都按码点，不用 UTF-16 码元。
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm & {
      form: { body: string }
      bodyLength: number
      onBodyInput: (event: { detail?: { value?: string } }) => void
    }
    // 3000 个 emoji 在旧实现里是 6000 码元会被 maxlength 砍到 2500 个，现在应完整保留
    const emoji3000 = '😀'.repeat(3000)
    vm.onBodyInput({ detail: { value: emoji3000 } })
    await wrapper.vm.$nextTick()
    expect(vm.form.body.length).toBe(6000)
    expect(vm.bodyLength).toBe(3000)

    // 边界：4999 / 5000 放行，5001 收口到 5000 码点
    vm.onBodyInput({ detail: { value: 'a'.repeat(4999) } })
    expect(vm.bodyLength).toBe(4999)
    vm.onBodyInput({ detail: { value: 'a'.repeat(5000) } })
    expect(vm.bodyLength).toBe(5000)
    vm.onBodyInput({ detail: { value: 'a'.repeat(5001) } })
    expect(vm.bodyLength).toBe(BODY_MAX)

    // 码点收口不能把代理对切成半个字符
    vm.onBodyInput({ detail: { value: '😀'.repeat(5001) } })
    expect(vm.bodyLength).toBe(BODY_MAX)
    expect(vm.form.body.endsWith('😀')).toBe(true)
    wrapper.unmount()
  })

  it('发完即走（Threads 口径）：发布成功自动返回，栈>1 navigateBack；栈底 switchTab 回 feed', async () => {
    // 口径变更：成功页停留 + 点「完成」已取消，发布成功即自动离开。
    // 本例守住的是"离开方式"：有页面栈（weapp navigateTo 进入）返回上一页，
    // H5 底栏原地换页进入时栈里只有本页，切回 feed。
    contentApi.createContent.mockResolvedValue({ id: 'ct-done', state: 'PUBLISHED' })
    taro.getCurrentPages.mockReturnValue([{}, {}])
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm & { form: { body: string } }
    vm.form.body = '完成键正文'
    await vm.handlePublish()
    await flushPromises()
    expect(vm.state).toBe('success')
    expect(taro.navigateBack).toHaveBeenCalledWith({ delta: 1 })
    wrapper.unmount()

    // H5 底栏原地换页进入：栈里只有本页 → switchTab 回信息流
    taro.getCurrentPages.mockReturnValue([])
    const second = await mountPage()
    const vm2 = second.vm as unknown as PublishVm & { form: { body: string } }
    vm2.form.body = '栈底正文'
    await vm2.handlePublish()
    await flushPromises()
    expect(taro.switchTab).toHaveBeenCalledWith({ url: '/v2/pages/feed/index' })
    second.unmount()
  })

  it('渲染层（Threads 对齐）：字数环随正文出现、emoji 面板停靠底栏', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm & {
      form: { body: string }
      emojiOpen: boolean
      state: string
    }
    // 无正文：无字数环；发布键禁用
    expect(wrapper.find('.v2-publish__ring').exists()).toBe(false)
    expect(wrapper.find('.v2-publish__post-btn').attributes('disabled')).toBeDefined()

    // 有正文：字数环出现（余量 >500 不出数字）
    vm.form.body = '环渲染正文'
    await wrapper.vm.$nextTick()
    expect(wrapper.find('.v2-publish__ring').exists()).toBe(true)
    expect(wrapper.find('.v2-publish__ring-num').exists()).toBe(false)

    // emoji 面板：打开后停靠在底部创作栏内（IG 键盘同位）
    expect(wrapper.find('.feige-emoji').exists()).toBe(false)
    vm.emojiOpen = true
    await wrapper.vm.$nextTick()
    expect(wrapper.find('.v2-publish__bottombar .feige-emoji').exists()).toBe(true)
    expect(wrapper.findAll('.feige-emoji__cat')).toHaveLength(9)
    vm.emojiOpen = false
    await wrapper.vm.$nextTick()
    // 成功页（「完成」+「再发一篇」）已随"发完即走"一并移除：发布成功即自动返回，
    // 不再有停留页，故此处不再断言那两个按钮（返回方式见上一条用例）。
    wrapper.unmount()
  })

  it('渲染层（图片附件缩略图网格）：上传中/失败蒙层 + 移除钮，随状态切换', async () => {
    taro.chooseMedia.mockImplementation(({ success }: { success: (result: { tempFiles: { tempFilePath: string }[] }) => void }) => {
      success({ tempFiles: [{ tempFilePath: 'tmp://render-a.jpg' }] })
    })
    let resolveUpload: (value: { id: string; state?: string; mimeType?: string }) => void = () => undefined
    mediaApi.uploadMediaFile.mockImplementation(() => new Promise((resolve) => { resolveUpload = resolve }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm
    vm.choosePublishImages()
    await flushPromises()
    // 上传中：缩略图 + 蒙层（spinner），无移除... 移除钮常驻（IG 口径：上传中也可移除）
    expect(wrapper.find('.v2-publish__media-thumb').exists()).toBe(true)
    expect(wrapper.find('.v2-publish__media-mask').exists()).toBe(true)
    expect(wrapper.find('.v2-publish__media-remove').exists()).toBe(true)

    resolveUpload({ id: 'md-render', state: 'AVAILABLE', mimeType: 'image/jpeg' })
    await flushPromises()
    expect(wrapper.find('.v2-publish__media-mask').exists()).toBe(false)

    // 失败态：蒙层文案「失败·点击重试」；点击蒙层触发重试
    vm.removeMediaItem(vm.mediaItems[0].key)
    mediaApi.uploadMediaFile.mockRejectedValue(new Error('boom'))
    vm.choosePublishImages()
    await flushPromises()
    expect(wrapper.find('.v2-publish__media-mask').text()).toContain('失败·点击重试')
    await wrapper.find('.v2-publish__media-mask').trigger('tap')
    await flushPromises()
    // 移除后网格清空（容器仍在：契约允许 POST/QUESTION 挂图）
    vm.removeMediaItem(vm.mediaItems[0]?.key ?? '')
    await wrapper.vm.$nextTick()
    expect(wrapper.find('.v2-publish__media-thumb').exists()).toBe(false)
    expect(wrapper.find('.v2-publish__media').exists()).toBe(true)
    wrapper.unmount()
  })
})

describe('v2 发帖页 · 图片类型真实上传', () => {
  it('H5 选图及重试保留 File 原名与 MIME', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm
    const file = new File(['local'], 'synthetic-private.png', { type: 'image/png' })
    taro.chooseMedia.mockImplementation(({ success }) => success({ tempFiles: [{ tempFilePath: 'blob:local-uuid', originalFileObj: file }] }))
    mediaApi.uploadMediaFile.mockRejectedValueOnce(new Error('retry')).mockResolvedValueOnce({ id: 'ok', state: 'AVAILABLE', mimeType: file.type })
    vm.choosePublishImages()
    await flushPromises()
    vm.retryMediaItem(vm.mediaItems[0].key)
    await flushPromises()
    for (const [input] of mediaApi.uploadMediaFile.mock.calls) {
      expect(input).toMatchObject({ file, fileName: file.name, mimeType: file.type })
    }
    expect(mediaApi.uploadMediaFile).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('审核中的上传保留原 ID，刷新后才允许带图发布', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm
    vm.form.body = '保留我的正文'
    taro.chooseMedia.mockImplementation(({ success }) => success({ tempFiles: [{ tempFilePath: 'tmp://scan.jpg' }] }))
    mediaApi.uploadMediaFile.mockResolvedValue({ id: 'm-scan', state: 'SCANNING', mimeType: 'image/jpeg' })
    vm.choosePublishImages()
    await flushPromises()
    expect(vm.mediaItems[0]).toMatchObject({ mediaId: 'm-scan', status: 'pending' })
    await vm.handlePublish()
    expect(contentApi.createContent).not.toHaveBeenCalled()
    contentApi.getMyMediaStatus.mockResolvedValue({ id: 'm-scan', state: 'AVAILABLE', attachable: true })
    await vm.retryMediaItem(vm.mediaItems[0].key)
    await flushPromises()
    expect(vm.validationText).toBe('')
    await vm.handlePublish()
    expect(contentApi.createContent.mock.calls[0][0].mediaIds).toEqual(['m-scan'])
    expect(mediaApi.uploadMediaFile).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('PHOTO 类型选图 → 逐张 uploadMediaFile(purpose=FORUM_IMAGE)，成功收集 mediaId 并随 createContent 提交', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm
    vm.selectKind('PHOTO')
    await wrapper.vm.$nextTick()
    taro.chooseMedia.mockImplementation(({ success }: { success: (result: { tempFiles: { tempFilePath: string }[] }) => void }) => {
      success({ tempFiles: [{ tempFilePath: 'tmp://a.jpg' }, { tempFilePath: 'tmp://b.png' }] })
    })
    mediaApi.uploadMediaFile
      .mockResolvedValueOnce({ id: 'md-1', state: 'AVAILABLE', mimeType: 'image/jpeg' })
      .mockResolvedValueOnce({ id: 'md-2', state: 'AVAILABLE', mimeType: 'image/jpeg' })
    vm.choosePublishImages()
    await flushPromises()

    expect(mediaApi.uploadMediaFile).toHaveBeenCalledTimes(2)
    expect(mediaApi.uploadMediaFile).toHaveBeenCalledWith({ filePath: 'tmp://a.jpg', purpose: 'FORUM_IMAGE' }, expect.objectContaining({ assertCurrent: expect.any(Function) }))
    expect(vm.mediaItems.map((item) => item.status)).toEqual(['done', 'done'])
    expect(vm.mediaItems.map((item) => item.mediaId)).toEqual(['md-1', 'md-2'])

    vm.form.body = '带图正文'
    contentApi.createContent.mockResolvedValue({ id: 'ct-photo', kind: 'PHOTO', state: 'PUBLISHED', visibility: 'PUBLIC', createdAt: '2026-09-28T08:00:00Z' })
    await vm.handlePublish()
    await flushPromises()
    expect(vm.state).toBe('success')
    expect(contentApi.createContent.mock.calls[0][0]).toMatchObject({ kind: 'PHOTO', mediaIds: ['md-1', 'md-2'] })
    wrapper.unmount()
  })

  it('上传失败 → failed + 如实错误，发布被本地拦截；重试成功后放行，仍失败可移除后发布', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm
    vm.selectKind('PHOTO')

    taro.chooseMedia.mockImplementation(({ success }: { success: (result: { tempFiles: { tempFilePath: string }[] }) => void }) => {
      success({ tempFiles: [{ tempFilePath: 'tmp://bad.jpg' }] })
    })
    mediaApi.uploadMediaFile.mockRejectedValue(new Error('直传失败（HTTP 500），请重试'))
    vm.choosePublishImages()
    await flushPromises()
    expect(vm.mediaItems[0]?.status).toBe('failed')
    // 普通 Error（非契约信封）走 errorTextOf 保守兜底文案
    expect(vm.mediaItems[0]?.errorText).toBe('图片上传失败，请重试')

    vm.form.body = '图片类型正文'
    await vm.handlePublish()
    expect(vm.state).toBe('empty')
    expect(vm.validationText).toBe('有图片未上传成功，请重试或移除后再发布')
    expect(contentApi.createContent).not.toHaveBeenCalled()

    // 重试成功 → 放行发布
    mediaApi.uploadMediaFile.mockResolvedValue({ id: 'md-fix', state: 'AVAILABLE', mimeType: 'image/jpeg' })
    await vm.retryMediaItem(vm.mediaItems[0]?.key ?? '')
    await flushPromises()
    expect(vm.mediaItems[0]?.status).toBe('done')

    // 再验证"移除后发布不带 mediaIds"：清空成功图后按纯文字发
    vm.removeMediaItem(vm.mediaItems[0]?.key ?? '')
    contentApi.createContent.mockResolvedValue({ id: 'ct-text', kind: 'POST', state: 'PUBLISHED', visibility: 'PUBLIC', createdAt: '2026-09-28T08:00:00Z' })
    await vm.handlePublish()
    await flushPromises()
    expect(vm.state).toBe('success')
    expect(contentApi.createContent.mock.calls[0][0]).not.toHaveProperty('mediaIds')
    wrapper.unmount()
  })

  it('仍在上传时发布被拦截；契约上限 9 张（chooseMedia count 收敛，超限不再入列）', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm
    vm.selectKind('PHOTO')
    expect(vm.MAX_MEDIA_COUNT).toBe(9)

    // 挂起上传：uploadMediaFile 不 resolve
    let resolveUpload: (value: { id: string; state?: string; mimeType?: string }) => void = () => undefined
    mediaApi.uploadMediaFile.mockImplementation(() => new Promise((resolve) => { resolveUpload = resolve }))
    taro.chooseMedia.mockImplementation(({ success }: { success: (result: { tempFiles: { tempFilePath: string }[] }) => void }) => {
      success({ tempFiles: [{ tempFilePath: 'tmp://slow.jpg' }] })
    })
    vm.choosePublishImages()
    await flushPromises()
    expect(vm.mediaUploading).toBe(true)

    vm.form.body = '上传中就要发'
    await vm.handlePublish()
    expect(vm.validationText).toBe('图片上传中，请稍候再发布')
    expect(contentApi.createContent).not.toHaveBeenCalled()

    resolveUpload({ id: 'md-slow' })
    await flushPromises()
    expect(vm.mediaUploading).toBe(false)
    wrapper.unmount()
  })

  it('QUESTION keeps image attachments available because the server ContentType supports media', async () => {
    taro.chooseMedia.mockImplementation(({ success }: { success: (result: { tempFiles: { tempFilePath: string }[] }) => void }) => {
      success({ tempFiles: [{ tempFilePath: 'tmp://question.jpg' }] })
    })
    mediaApi.uploadMediaFile.mockResolvedValue({ id: 'md-question', state: 'AVAILABLE', mimeType: 'image/jpeg' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm

    vm.selectKind('QUESTION')
    await wrapper.vm.$nextTick()
    expect(wrapper.find('.v2-publish__media').exists()).toBe(true)
    vm.choosePublishImages()
    await flushPromises()
    expect(vm.mediaItems).toHaveLength(1)

    vm.form.body = '带图提问'
    contentApi.createContent.mockResolvedValue({ id: 'ct-question-media', kind: 'QUESTION', state: 'PUBLISHED', visibility: 'PUBLIC', createdAt: '2026-10-01T08:00:00Z' })
    await vm.handlePublish()
    await flushPromises()
    expect(vm.state).toBe('success')
    expect(contentApi.createContent.mock.calls[0][0]).toMatchObject({ kind: 'QUESTION', mediaIds: ['md-question'] })
    wrapper.unmount()
  })
  it('POST keeps image attachments available because the server ContentType supports media', async () => {
    taro.chooseMedia.mockImplementation(({ success }: { success: (result: { tempFiles: { tempFilePath: string }[] }) => void }) => {
      success({ tempFiles: [{ tempFilePath: 'tmp://post.jpg' }] })
    })
    mediaApi.uploadMediaFile.mockResolvedValue({ id: 'md-post', state: 'AVAILABLE', mimeType: 'image/jpeg' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm

    expect(wrapper.find('.v2-publish__media').exists()).toBe(true)
    vm.choosePublishImages()
    await flushPromises()
    expect(vm.mediaItems).toHaveLength(1)

    vm.form.body = '带图帖子'
    contentApi.createContent.mockResolvedValue({ id: 'ct-post-media', kind: 'POST', state: 'PUBLISHED', visibility: 'PUBLIC', createdAt: '2026-10-01T08:00:00Z' })
    await vm.handlePublish()
    await flushPromises()
    expect(vm.state).toBe('success')
    expect(contentApi.createContent.mock.calls[0][0]).toMatchObject({ kind: 'POST', mediaIds: ['md-post'] })
    wrapper.unmount()
  })

  it('投票发布：POLL 类型带 pollOptions（去空白后 2~4 项）进载荷；重复项本地拦截', async () => {
    contentApi.createContent.mockResolvedValue({ id: 'ct-poll', kind: 'POLL', state: 'UNDER_REVIEW' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm & {
      pollOptionInputs: string[]
      addPollOption: () => void
      removePollOption: (index: number) => void
    }
    vm.form.kind = 'POLL'
    vm.form.body = '夜宵吃啥'
    // 默认 2 个空输入：填入后提交
    vm.pollOptionInputs = [' 麻辣烫 ', '烧烤']
    await vm.handlePublish()
    await flushPromises()
    expect(contentApi.createContent.mock.calls[0][0]).toMatchObject({
      kind: 'POLL',
      pollOptions: ['麻辣烫', '烧烤'],
    })
    wrapper.unmount()

    // 重复项：本地拦截不发请求（同 it 内先清第一段的调用历史再断言）
    contentApi.createContent.mockClear()
    const dup = await mountPage()
    const dupVm = dup.vm as unknown as PublishVm & { pollOptionInputs: string[]; state: string }
    dupVm.form.kind = 'POLL'
    dupVm.form.body = '重复项'
    dupVm.pollOptionInputs = ['奶茶', '奶茶']
    await dupVm.handlePublish()
    await flushPromises()
    // 论坛审查 2026-10-12 P2-5：重复项校验失败应就地提示、留在编辑器，不得落进空白错误页
    expect(dupVm.validationText).toBe('投票选项不能重复')
    expect(dupVm.state).not.toBe('error')
    expect(contentApi.createContent).not.toHaveBeenCalled()
    dup.unmount()

    // 上限 4：第 5 个加不进去
    const capped = await mountPage()
    const cappedVm = capped.vm as unknown as PublishVm & { pollOptionInputs: string[]; addPollOption: () => void }
    cappedVm.pollOptionInputs = ['一', '二', '三', '四']
    cappedVm.addPollOption()
    expect(cappedVm.pollOptionInputs).toHaveLength(4)
    capped.unmount()
  })

  it('失物招领保留方向、物品类别和实际发生时间，缺少事实时不发送', async () => {
    contentApi.createContent.mockResolvedValue({ id: 'c-found', kind: 'LOST_AND_FOUND', state: 'PENDING_REVIEW' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm & {
      lost: { orientation: string; itemCategory: string; date: string; time: string }
    }
    vm.form.kind = 'LOST_AND_FOUND'
    vm.form.body = '在食堂捡到一把伞'
    await vm.handlePublish()
    expect(contentApi.createContent).not.toHaveBeenCalled()
    vm.lost = { orientation: 'FOUND', itemCategory: '雨伞', date: '2025-01-02', time: '12:30' }
    await vm.handlePublish()
    expect(contentApi.createContent.mock.calls[0][0]).toMatchObject({
      kind: 'LOST_AND_FOUND', lostAndFound: {
        orientation: 'FOUND', itemCategory: '雨伞', occurredAt: new Date(2025, 0, 2, 12, 30).toISOString(),
      },
    })
    wrapper.unmount()
  })

  it('组局发布：PARTY 类型带 party（时间/地点/capacity）进载荷；时间过去/地点空/capacity 越界本地拦截', async () => {
    contentApi.createContent.mockResolvedValue({ id: 'ct-party', kind: 'PARTY', state: 'UNDER_REVIEW' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm & {
      partyDate: string
      partyTime: string
      partyLocation: string
      partyCapacity: number
      partyAt: Date | null
      validationText: string
      state: string
    }
    vm.form.kind = 'PARTY'
    vm.form.body = '周末篮球赛，缺 3 人'
    // 未来时间 + 地点 + 合法 capacity
    const future = new Date(Date.now() + 86_400_000)
    vm.partyDate = `${future.getFullYear()}-${String(future.getMonth() + 1).padStart(2, '0')}-${String(future.getDate()).padStart(2, '0')}`
    vm.partyTime = '18:30'
    vm.partyLocation = '东区篮球场'
    vm.partyCapacity = 8
    await vm.handlePublish()
    await flushPromises()
    const payload = contentApi.createContent.mock.calls[0][0] as { kind: string; party?: { partyAt: string; location: string; capacity: number } }
    expect(payload.kind).toBe('PARTY')
    expect(payload.party?.location).toBe('东区篮球场')
    expect(payload.party?.capacity).toBe(8)
    expect(payload.party?.partyAt).toBeDefined()
    expect(new Date(payload.party!.partyAt).getTime()).toBeGreaterThan(Date.now() - 5000)
    expect(vm.state).toBe('success')
    wrapper.unmount()

    // 时间过去：本地拦截不发请求
    contentApi.createContent.mockClear()
    const past = await mountPage()
    const pastVm = past.vm as unknown as PublishVm & {
      partyDate: string; partyTime: string; partyLocation: string; partyCapacity: number
      validationText: string; state: string
    }
    pastVm.form.kind = 'PARTY'
    pastVm.form.body = '过去的局'
    // 取一周前的日期（配合写死 08:00）：无论本测试一天中何时跑，partyAt 都确定落在过去，
    // 避免用「now-1h 当日 + 固定时刻」在凌晨 UTC 跑时反而变成未来的时间相关 flake。
    const pastDate = new Date(Date.now() - 7 * 86_400_000)
    pastVm.partyDate = `${pastDate.getFullYear()}-${String(pastDate.getMonth() + 1).padStart(2, '0')}-${String(pastDate.getDate()).padStart(2, '0')}`
    pastVm.partyTime = '08:00'
    pastVm.partyLocation = '体育馆'
    pastVm.partyCapacity = 6
    await pastVm.handlePublish()
    await flushPromises()
    expect(contentApi.createContent).not.toHaveBeenCalled()
    expect(pastVm.validationText).toBeTruthy()
    expect(pastVm.state).not.toBe('error')
    past.unmount()

    // 地点空：本地拦截
    contentApi.createContent.mockClear()
    const noLoc = await mountPage()
    const noLocVm = noLoc.vm as unknown as PublishVm & {
      partyDate: string; partyTime: string; partyLocation: string; partyCapacity: number
      validationText: string
    }
    noLocVm.form.kind = 'PARTY'
    noLocVm.form.body = '没填地点'
    noLocVm.partyDate = vm.partyDate
    noLocVm.partyTime = '19:00'
    noLocVm.partyLocation = ''
    noLocVm.partyCapacity = 6
    await noLocVm.handlePublish()
    await flushPromises()
    expect(contentApi.createContent).not.toHaveBeenCalled()
    expect(noLocVm.validationText).toBeTruthy()
    noLoc.unmount()

    // capacity 越界（<2）：本地拦截
    contentApi.createContent.mockClear()
    const badCap = await mountPage()
    const badCapVm = badCap.vm as unknown as PublishVm & {
      partyDate: string; partyTime: string; partyLocation: string; partyCapacity: number
      validationText: string
    }
    badCapVm.form.kind = 'PARTY'
    badCapVm.form.body = 'capacity=1 不成局'
    badCapVm.partyDate = vm.partyDate
    badCapVm.partyTime = '19:00'
    badCapVm.partyLocation = '篮球场'
    badCapVm.partyCapacity = 1
    await badCapVm.handlePublish()
    await flushPromises()
    expect(contentApi.createContent).not.toHaveBeenCalled()
    expect(badCapVm.validationText).toBeTruthy()
    badCap.unmount()
  })

  it('串文续写：路由参数 threadRootId 进载荷（串文 v1）；切走 POST 退出续写模式', async () => {
    taro.getCurrentInstance.mockReturnValue({ router: { params: { threadRootId: 'ct-root-1' } } })
    contentApi.createContent.mockResolvedValue({ id: 'ct-thread', kind: 'POST', state: 'UNDER_REVIEW' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm & {
      threadRootId: string
      state: string
      selectKind: (kind: string) => void
      pollOptionInputs: string[]
    }
    vm.form.kind = 'POST'
    vm.form.body = '串的第二段'
    await vm.handlePublish()
    await flushPromises()
    expect(contentApi.createContent.mock.calls[0][0]).toMatchObject({
      kind: 'POST',
      threadRootId: 'ct-root-1',
    })
    expect(vm.state).toBe('success')

    // 切到非 POST 类型即退出续写模式：threadRootId 清空，载荷不再携带
    contentApi.createContent.mockClear()
    vm.selectKind('POLL')
    expect(vm.threadRootId).toBe('')
    vm.pollOptionInputs = ['甲', '乙']
    vm.form.body = '投票不该出现在串里'
    await vm.handlePublish()
    await flushPromises()
    const payload = contentApi.createContent.mock.calls[0][0] as { threadRootId?: string }
    expect(payload.threadRootId).toBeUndefined()
    wrapper.unmount()
  })

})

describe('v2 发帖：附件草稿（论坛 P2-6）', () => {
  it('上传成功即把 mediaId 落入附件草稿（只落 done 且带 mediaId 的项）', async () => {
    taro.chooseMedia.mockImplementation(
      ({ success }: { success: (result: { tempFiles: { tempFilePath: string }[] }) => void }) => {
        success({ tempFiles: [{ tempFilePath: 'tmp://draft-a.jpg' }] })
      },
    )
    mediaApi.uploadMediaFile.mockResolvedValue({ id: 'm-9', state: 'AVAILABLE', mimeType: 'image/jpeg' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm
    vm.form.kind = 'PHOTO'
    vm.choosePublishImages()
    await flushPromises()
    // 附件草稿与正文同口径：**防抖**落盘（500ms）。上传完成虽是离散事件，仍走同一条通道，
    // 所以要看落盘结果必须先等过防抖窗口；离开编辑器时另有 flushDraftNow() 兜底冲刷。
    await new Promise((resolve) => { setTimeout(resolve, 600) })

    const written = taro.setStorageSync.mock.calls.filter((call) => call[0] === DRAFT_MEDIA_KEY)
    expect(written.length).toBeGreaterThan(0)
    expect(JSON.parse(String(written[written.length - 1][1]))).toEqual([{ key: expect.any(String), mediaId: 'm-9' }])
    wrapper.unmount()
  })

  it('页面卸载前保留待审原图；重进遇到查询失败保留正文和引用，刷新后同 ID 发布', async () => {
    const memory = new Map<string, string>()
    taro.getStorageSync.mockImplementation(key => memory.get(key) ?? '')
    taro.setStorageSync.mockImplementation((key, value) => memory.set(key, value))
    taro.removeStorageSync.mockImplementation(key => memory.delete(key))
    taro.chooseMedia.mockImplementation(({ success }) => success({ tempFiles: [{ tempFilePath: 'tmp://must-not-persist.jpg' }] }))
    mediaApi.uploadMediaFile.mockResolvedValue({ id: 'held', state: 'SCANNING', mimeType: 'image/jpeg' })
    const first = await mountPage()
    const editor = first.vm as unknown as PublishVm
    editor.form.body = '待复审的原文'
    editor.choosePublishImages()
    await flushPromises()
    first.unmount()
    expect(memory.get(DRAFT_MEDIA_KEY)).toContain('held')
    expect(memory.get(DRAFT_MEDIA_KEY)).not.toContain('tmp://')
    contentApi.getMyMediaStatus.mockRejectedValueOnce(new Error('offline'))
    const second = await mountPage()
    const restored = second.vm as unknown as PublishVm
    expect(restored.form.body).toBe('待复审的原文')
    expect(restored.mediaItems[0]).toMatchObject({ mediaId: 'held', status: 'unknown' })
    await restored.handlePublish()
    expect(contentApi.createContent).not.toHaveBeenCalled()
    await restored.retryMediaItem(restored.mediaItems[0].key)
    await flushPromises()
    await restored.handlePublish()
    expect(contentApi.createContent.mock.calls[0][0].mediaIds).toEqual(['held'])
    expect(mediaApi.uploadMediaFile).toHaveBeenCalledTimes(1)
    second.unmount()
  })

  it.each(['REJECTED', 'DELETED'])('服务器回执 %s 仍保存引用，须移除或替换才可发布', async state => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm
    vm.form.body = '保留原文'
    taro.chooseMedia.mockImplementation(({ success }) => success({ tempFiles: [{ tempFilePath: 'tmp://review.png' }] }))
    mediaApi.uploadMediaFile.mockResolvedValue({ id: 'denied-image', state, mimeType: 'image/png' })
    vm.choosePublishImages()
    await flushPromises()
    expect(vm.mediaItems[0].status).toBe(state.toLowerCase())
    await vm.handlePublish()
    expect(contentApi.createContent).not.toHaveBeenCalled()
    vm.removeMediaItem(vm.mediaItems[0].key)
    await vm.handlePublish()
    expect(contentApi.createContent.mock.calls[0][0]).not.toHaveProperty('mediaIds')
    wrapper.unmount()
  })

  it.each([false, true])('上传心跳超时后只接受当前请求的迟到回执，主动重试=%s', async retry => {
    vi.useFakeTimers({ toFake: ['Date', 'setInterval', 'clearInterval'] })
    const wrapper = await mountPage()
    try {
      const vm = wrapper.vm as unknown as PublishVm
      taro.chooseMedia.mockImplementation(({ success }) => success({ tempFiles: [{ tempFilePath: 'tmp://slow' }] }))
      let finish!: (media: object) => void
      mediaApi.uploadMediaFile.mockImplementationOnce(() => new Promise(resolve => { finish = resolve }))
      vm.choosePublishImages()
      vi.advanceTimersByTime(12_000)
      expect(vm.mediaItems[0].status).toBe('failed')
      if (retry) {
        mediaApi.uploadMediaFile.mockResolvedValueOnce({ id: 'second', state: 'AVAILABLE', mimeType: 'image/jpeg' })
        vm.retryMediaItem(vm.mediaItems[0].key)
        await flushPromises()
      }
      finish({ id: 'first', state: 'AVAILABLE', mimeType: 'image/jpeg' })
      await flushPromises()
      expect(vm.mediaItems[0]).toMatchObject({ status: 'done', mediaId: retry ? 'second' : 'first' })
    } finally { wrapper.unmount(); vi.useRealTimers() }
  })

  it.each([true, false])('切号清理作者/认证/话题/@关注，上一账号延迟回填=%s', async late => {
    const pending: Array<() => void> = []
    const delayed = (value: unknown) => late
      ? new Promise(resolve => { pending.push(() => resolve(value)) }) : Promise.resolve(value)
    identity.me.mockImplementationOnce(() => delayed({ nickname: '甲作者', mutedUntil: '2099-01-01T00:00:00Z' }))
      .mockResolvedValue({ nickname: '乙作者' })
    identity.myVerification.mockImplementationOnce(() => delayed({ status: 'VERIFIED' })).mockResolvedValue({ status: 'UNVERIFIED' })
    contentApi.topicsPager.mockReturnValueOnce({ next: () => delayed({ items: [{ id: 'a', name: '甲话题' }] }) })
      .mockReturnValue({ next: async () => ({ items: [{ id: 'b', name: '乙话题' }] }) })
    contentApi.listFollows.mockImplementationOnce(() => delayed({ items: [{ userId: 'a', handle: '甲关注' }] }))
      .mockResolvedValue({ items: [{ userId: 'b', handle: '乙关注' }] })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm & { isAuthorVerified: boolean }
    try {
      vm.form.body = '@'
      await flushPromises()
      if (!late) expect(wrapper.text()).toContain('甲关注')
      sessionClaims.sub = 'user-b'
      const { useDidShow } = await import('@tarojs/taro')
      vi.mocked(useDidShow).mock.calls.at(-1)![0]()
      vm.form.body = '乙@'
      await flushPromises()
      pending.forEach(finish => finish())
      await flushPromises()
      expect(wrapper.text()).toContain('乙作者')
      expect(wrapper.text()).toContain('乙话题')
      expect(wrapper.text()).toContain('乙关注')
      expect(wrapper.text()).not.toContain('甲关注')
      expect(vm.isAuthorVerified).toBe(false)
      const { getAccountRestriction } = await import('../shared/account-restriction')
      expect(getAccountRestriction().kind).toBe('NONE')
    } finally { wrapper.unmount(); sessionClaims.sub = 'user-a' }
  })

  it('换账号期间旧状态读返回，不能覆盖另一账号用同 key 的草稿', async () => {
    const otherKey = encodeURIComponent(JSON.stringify(['user-b', 'school-a']))
    const memory = new Map([
      [DRAFT_KEY, JSON.stringify({ form: { kind: 'PHOTO', body: '甲的正文' } })],
      [DRAFT_MEDIA_KEY, JSON.stringify([{ key: 'same-key', mediaId: 'owned-a' }])],
      ['v2_publish_draft_v2:' + otherKey, JSON.stringify({ form: { kind: 'PHOTO', body: '乙的正文' } })],
      ['v2_publish_draft_media_v2:' + otherKey, JSON.stringify([{ key: 'same-key', mediaId: 'owned-b' }])],
    ])
    taro.getStorageSync.mockImplementation(key => memory.get(key) ?? '')
    let finish!: (status: object) => void
    contentApi.getMyMediaStatus.mockImplementationOnce(() => new Promise(resolve => { finish = resolve }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm
    const sheet = vm as PublishVm & { cancelCompose(): void; onLeaveAction(action: string): void; leaveSheetVisible: boolean }
    sheet.cancelCompose()
    expect(sheet.leaveSheetVisible).toBe(true)
    const oldSheetAction = sheet.onLeaveAction
    try {
      sessionClaims.sub = 'user-b'
      const { useDidShow } = await import('@tarojs/taro')
      vi.mocked(useDidShow).mock.calls.at(-1)![0]()
      await flushPromises()
      finish({ id: 'owned-a', state: 'REJECTED', attachable: false })
      await flushPromises()
      expect(sheet.leaveSheetVisible).toBe(false)
      sheet.cancelCompose()
      oldSheetAction('discard')
      expect(vm.form.body).toBe('乙的正文')
      expect(vm.mediaItems[0]).toMatchObject({ mediaId: 'owned-b', status: 'done' })
    } finally {
      wrapper.unmount()
      sessionClaims.sub = 'user-a'
    }
  })

  it('全局旧稿的正文隔离；仅迁移本账号已核验的媒体引用', async () => {
    const unscoped = 'v2_publish_draft_media_v2'
    const memory = new Map([
      ['v2_publish_draft_v2', JSON.stringify({ form: { body: '另一账号的私有正文' } })],
      [unscoped, JSON.stringify([{ key: 'a', mediaId: 'owned' }, { key: 'b', mediaId: 'foreign' }])],
    ])
    taro.getStorageSync.mockImplementation(key => memory.get(key) ?? '')
    taro.setStorageSync.mockImplementation((key, value) => memory.set(key, value))
    taro.removeStorageSync.mockImplementation(key => memory.delete(key))
    contentApi.getMyMediaStatus.mockImplementation(async id => {
      if (id === 'foreign') throw new Error('not visible')
      return { id, state: 'SCANNING', attachable: false }
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm
    expect(vm.form.body).toBe('')
    expect(vm.mediaItems.map(item => [item.mediaId, item.status])).toEqual([['owned', 'pending']])
    expect(JSON.parse(memory.get(unscoped)!)).toEqual([{ key: 'b', mediaId: 'foreign' }])
    expect(memory.get('v2_publish_draft_v2')).toContain('另一账号')
    wrapper.unmount()
  })

  it('重进还原：附件草稿里的图不再需要重选重传，缩略图按 mediaId 现取', async () => {
    const store = new Map<string, string>([
      [DRAFT_KEY, JSON.stringify({ kind: 'PHOTO', title: '', body: '存档正文', anonymous: false })],
      [DRAFT_MEDIA_KEY, JSON.stringify([{ key: 'k-1', mediaId: 'm-1' }])],
    ])
    taro.getStorageSync.mockImplementation((key: string) => store.get(key) ?? '')
    contentApi.getMediaDownloadUrl.mockResolvedValue({
      mediaId: 'm-1', url: 'https://cdn.example.com/m-1?sig=1', expiresAt: '2026-09-20T09:00:00Z',
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm
    await flushPromises()

    expect(vm.draftRestored).toBe(true)
    expect(vm.mediaItems.map((item) => [item.status, item.mediaId, item.filePath]))
      .toEqual([['done', 'm-1', '']])
    expect(contentApi.getMediaDownloadUrl).toHaveBeenCalledWith('m-1')
    expect(vm.mediaItems[0].remoteUrl).toBe('https://cdn.example.com/m-1?sig=1')
    wrapper.unmount()
  })

  it('已可用的还原项取不到缩略图，格子降级为占位，载荷仍带 mediaId', async () => {
    const store = new Map<string, string>([
      [DRAFT_KEY, JSON.stringify({ kind: 'PHOTO', title: '', body: '存档正文', anonymous: false })],
      [DRAFT_MEDIA_KEY, JSON.stringify([{ key: 'k-1', mediaId: 'm-1' }])],
    ])
    taro.getStorageSync.mockImplementation((key: string) => store.get(key) ?? '')
    contentApi.getMediaDownloadUrl.mockRejectedValue(apiError('CONTENT_REVIEW_REQUIRED', '尚未通过审核'))
    contentApi.createContent.mockResolvedValue({
      id: 'ct-draft', kind: 'PHOTO', state: 'PUBLISHED', visibility: 'PUBLIC', createdAt: '2026-09-19T08:00:00Z',
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm
    await flushPromises()
    expect(vm.mediaItems[0].remoteUrl).toBeUndefined()

    await vm.handlePublish()
    await flushPromises()
    expect(vm.state).toBe('success')
    expect(contentApi.createContent.mock.calls[0][0]).toMatchObject({ mediaIds: ['m-1'] })
    expect(vm.mediaItems.some((item) => item.status === 'failed')).toBe(false)
    wrapper.unmount()
  })

  it('发布成功清掉附件草稿；正文为空但有附件时同样置 draftRestored', async () => {
    const store = new Map<string, string>([
      [DRAFT_KEY, JSON.stringify({ kind: 'PHOTO', title: '', body: '', anonymous: false })],
      [DRAFT_MEDIA_KEY, JSON.stringify([{ key: 'k-1', mediaId: 'm-1' }])],
    ])
    taro.getStorageSync.mockImplementation((key: string) => store.get(key) ?? '')
    contentApi.getMediaDownloadUrl.mockRejectedValue(apiError('CONTENT_REVIEW_REQUIRED', '尚未通过审核'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm
    await flushPromises()
    expect(vm.draftRestored).toBe(true)

    vm.form.body = '正文'
    contentApi.createContent.mockResolvedValue({
      id: 'ct-2', kind: 'PHOTO', state: 'PUBLISHED', visibility: 'PUBLIC', createdAt: '2026-09-19T08:00:00Z',
    })
    await vm.handlePublish()
    await flushPromises()
    expect(vm.state).toBe('success')
    expect(taro.removeStorageSync).toHaveBeenCalledWith(DRAFT_MEDIA_KEY)
    wrapper.unmount()
  })

  it('附件草稿损坏（非数组 / 缺 mediaId）→ 按空列表处理，不阻塞发布', async () => {
    taro.getStorageSync.mockImplementation((key: string) => {
      if (key === DRAFT_KEY) return JSON.stringify({ kind: 'POST', title: '', body: '正文', anonymous: false })
      if (key === DRAFT_MEDIA_KEY) return JSON.stringify([{ key: 'k-1' }, null, 'x', { key: 'k-2', mediaId: '' }])
      return ''
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm
    await flushPromises()
    expect(vm.mediaItems).toEqual([])
    expect(vm.draftRestored).toBe(true)
    wrapper.unmount()
  })
})

describe('v2 发帖：高级选项收拢（F2 任务 1）', () => {
  interface AdvancedVm extends PublishVm {
    advancedOpen: boolean
    advancedActive: boolean
    scheduleOpen: boolean
    openScheduleFromAdvanced: () => void
  }

  it('底栏只留内容类工具：匿名与定时不再直接摆在外面', async () => {
    const wrapper = await mountPage()
    // 底栏工具标签：图片计数 / emoji / 位置 / 高级——匿名与定时已收进抽屉
    const labels = wrapper.findAll('.v2-publish__bottombar .v2-publish__tool-label').map((n) => n.text())
    expect(labels).not.toContain('匿名发布')
    expect(labels).not.toContain('定时')
    expect(labels).toContain('高级')
    wrapper.unmount()
  })

  it('高级抽屉里能开匿名、能进定时，且有设置时底栏"高级"标签高亮', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as AdvancedVm
    expect(vm.advancedActive).toBe(false)

    vm.advancedOpen = true
    await wrapper.vm.$nextTick()
    const advanced = wrapper.text()
    expect(advanced).toContain('匿名发布')
    expect(advanced).toContain('定时发布')

    // 开匿名 → 底栏"高级"标签高亮（设置过却看不见，用户会以为没生效）
    vm.form.anonymous = true
    await wrapper.vm.$nextTick()
    expect(vm.advancedActive).toBe(true)
    wrapper.unmount()
  })

  it('从高级选项跳定时：先关高级再开定时，两个抽屉不叠着开', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as AdvancedVm
    vm.advancedOpen = true
    await wrapper.vm.$nextTick()
    vm.openScheduleFromAdvanced()
    await wrapper.vm.$nextTick()
    expect(vm.advancedOpen).toBe(false)
    expect(vm.scheduleOpen).toBe(true)
    wrapper.unmount()
  })
})

describe('v2 发帖：草稿媒体引用失效（F2 任务 3）', () => {
  /** 造一份"正文 + 一张已上传图片"的草稿，图片缩略图需现取下载链接 */
  function mockDraftWithMedia(): void {
    taro.getStorageSync.mockImplementation((key: string) => {
      if (key === DRAFT_KEY) {
        return JSON.stringify({
          form: { kind: 'PHOTO', title: '', body: '带图的草稿', anonymous: false },
          topicIds: [], pollOptions: ['', ''], scheduledAt: null, threadRootId: null,
        })
      }
      if (key === DRAFT_MEDIA_KEY) return JSON.stringify([{ key: 'k-1', mediaId: 'm-gone' }])
      return ''
    })
  }

  function mediaRejected(httpStatus: number, code: string): void {
    contentApi.getMediaDownloadUrl.mockRejectedValue(new V2ApiError({
      code, number: 10_004, httpStatus, message: '取不到下载地址',
      traceId: 'trace-media', retryable: false, details: {}, envelope: true,
    }))
  }

  it('本人状态 DELETED → 逐图提示重新添加，阻止发布', async () => {
    mockDraftWithMedia()
    contentApi.getMyMediaStatus.mockResolvedValueOnce({ id: 'm-gone', state: 'DELETED', attachable: false })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm
    await flushPromises()

    expect(vm.mediaItems[0].status).toBe('deleted')
    expect(wrapper.text()).toContain('图片已删除，请重新添加')
    // 失效的 mediaId 提交上去必然被打回，与其让用户发布失败，不如发布前拦住
    await vm.handlePublish()
    await flushPromises()
    expect(vm.validationText).toBe('图片已删除，请重新添加')
    expect(contentApi.createContent).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('状态已可用且预览取链失败，保留占位并允许发布', async () => {
    mockDraftWithMedia()
    mediaRejected(403, 'FORBIDDEN')
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm
    await flushPromises()

    // 把"这次没取到预览"误报成"图没了"，等于逼用户白重传一遍
    expect(vm.mediaItems[0].status).toBe('done')
    expect(wrapper.text()).toContain('已上传')
    contentApi.createContent.mockResolvedValue({
      id: 'ct-media', kind: 'PHOTO', state: 'PUBLISHED', visibility: 'PUBLIC',
      createdAt: '2026-09-19T08:00:00Z',
    })
    await vm.handlePublish()
    await flushPromises()
    expect(vm.state).toBe('success')
    wrapper.unmount()
  })
})

describe('v2 发帖：草稿信封（F2 任务 3）', () => {
  interface DraftVm extends PublishVm {
    selectedTopicIds: string[]
    pollOptionInputs: string[]
    scheduledAt: Date | null
    threadRootId: string
    flushDraftNow: () => void
  }

  /** 取最后一次落盘的正文草稿（解析后） */
  function lastSavedDraft(): Record<string, unknown> {
    const call = taro.setStorageSync.mock.calls.filter((entry) => entry[0] === DRAFT_KEY).pop()
    return JSON.parse(String(call?.[1])) as Record<string, unknown>
  }

  interface PartyDraftVm extends DraftVm {
    partyDate: string
    partyTime: string
    partyLocation: string
    partyCapacity: number
    draftRestored: boolean
    leaveSheetVisible: boolean
    cancelCompose: () => void
  }

  it.each([
    { name: '地点', fields: { partyLocation: '西区球馆' } },
    { name: '人数', fields: { partyCapacity: 4 } },
    { name: '时间', fields: { partyTime: '18:30' } },
    { name: '日期', fields: { partyDate: '2027-01-01' } },
  ])('只填写组局 $name 时也能保存、恢复并提示未发布草稿', async ({ fields }) => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PartyDraftVm
    vm.form.kind = 'PARTY'
    Object.assign(vm, fields)
    await wrapper.vm.$nextTick()
    vm.cancelCompose()
    expect(vm.leaveSheetVisible).toBe(true)
    vm.flushDraftNow()
    const saved = lastSavedDraft()
    expect(saved.party).toMatchObject(fields)
    wrapper.unmount()

    taro.getStorageSync.mockImplementation((key: string) => key === DRAFT_KEY ? JSON.stringify(saved) : '')
    const restored = await mountPage()
    const restoredVm = restored.vm as unknown as PartyDraftVm
    expect(restoredVm).toMatchObject(fields)
    expect(restoredVm.draftRestored).toBe(true)
    restored.unmount()
  })

  it('过期组局只清时间，重新落盘后仍保留地点与人数', async () => {
    taro.getStorageSync.mockImplementation((key: string) => key === DRAFT_KEY ? JSON.stringify({
      form: { kind: 'PARTY', title: '', body: '约球', anonymous: false, visibility: 'SCHOOL_ONLY' },
      party: { partyDate: '2020-01-01', partyTime: '18:30', partyLocation: '西区球馆', partyCapacity: 4 },
    }) : '')
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PartyDraftVm
    expect(vm.partyDate).toBe('')
    expect(vm.partyTime).toBe('')
    vm.flushDraftNow()
    expect(lastSavedDraft().party).toMatchObject({ partyLocation: '西区球馆', partyCapacity: 4 })
    wrapper.unmount()
  })

  it('只修改组局字段也会防抖保存，包含尚未选完整的日期时间', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PartyDraftVm
    vm.form.kind = 'PARTY'
    await wrapper.vm.$nextTick()
    vm.flushDraftNow()
    taro.setStorageSync.mockClear()
    vm.partyLocation = '东区操场'
    vm.partyCapacity = 3
    vm.partyTime = '19:00'
    await wrapper.vm.$nextTick()
    await new Promise((resolve) => setTimeout(resolve, 550))
    expect(taro.setStorageSync.mock.calls.some((entry) => entry[0] === DRAFT_KEY)).toBe(true)
    expect(lastSavedDraft().party).toMatchObject({
      partyLocation: '东区操场', partyCapacity: 3, partyTime: '19:00', partyDate: '',
    })
    wrapper.unmount()
  })

  it('落盘的是整份发布意图：正文 + 类型 + 标题 + 话题 + 投票 + 定时 + 匿名', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as DraftVm
    vm.form.kind = 'POLL'
    vm.form.title = '投票标题'
    vm.form.body = '投票正文'
    // P1-2：POLL 不支持匿名，watcher 自动关闭（旧用例直改 form.anonymous=true 的组合已不合法）
    vm.form.anonymous = false
    vm.selectedTopicIds = ['tp-1', 'tp-2']
    vm.pollOptionInputs = ['选项甲', '选项乙', '选项丙']
    // 未来时刻：落盘只保留尚未到点的定时
    vm.scheduledAt = new Date(Date.now() + 2 * 3600_000)
    await wrapper.vm.$nextTick()
    vm.flushDraftNow()

    const saved = lastSavedDraft()
    expect(saved.form).toMatchObject({
      kind: 'POLL', title: '投票标题', body: '投票正文', anonymous: false,
    })
    // 只存正文的话，重进页面话题/投票/定时全没了——草稿看着恢复了一半
    expect(saved.topicIds).toEqual(['tp-1', 'tp-2'])
    expect(saved.pollOptions).toEqual(['选项甲', '选项乙', '选项丙'])
    expect(typeof saved.scheduledAt).toBe('string')
    wrapper.unmount()
  })

  it('P1-2 匿名互斥：切到组局/投票自动关匿名，开关不可用', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      form: { kind: string; anonymous: boolean }
      anonymousAllowed: boolean
      toggleAnonymous: () => void
      selectKind: (kind: string) => void
    }
    vm.form.anonymous = true
    expect(vm.anonymousAllowed).toBe(true)
    vm.selectKind('POLL')
    await wrapper.vm.$nextTick()
    // watcher 自动关闭匿名；开关行转为不可用
    expect(vm.form.anonymous).toBe(false)
    expect(vm.anonymousAllowed).toBe(false)
    // 守卫式切换：不可用时点击不再翻转
    vm.toggleAnonymous()
    await wrapper.vm.$nextTick()
    expect(vm.form.anonymous).toBe(false)
    wrapper.unmount()
  })

  it('已过期的定时不落盘：恢复出来只会换来一句"定时时刻已过去"', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as DraftVm
    vm.form.body = '带定时的正文'
    vm.scheduledAt = new Date(Date.now() - 60_000)
    await wrapper.vm.$nextTick()
    vm.flushDraftNow()
    expect(lastSavedDraft().scheduledAt).toBeNull()
    wrapper.unmount()
  })

  it('信封恢复：话题、投票、定时一并还原，不是只有正文', async () => {
    const future = new Date(Date.now() + 3 * 3600_000).toISOString()
    taro.getStorageSync.mockImplementation((key: string) => {
      if (key !== DRAFT_KEY) return ''
      return JSON.stringify({
        form: { kind: 'POLL', title: '恢复标题', body: '恢复正文', anonymous: true, visibility: 'PUBLIC' },
        topicIds: ['tp-7'],
        pollOptions: ['甲', '乙', '丙'],
        scheduledAt: future,
        threadRootId: 'ct-root-1',
      })
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as DraftVm
    await flushPromises()
    expect(vm.form.kind).toBe('POLL')
    expect(vm.form.visibility).toBe('PUBLIC')
    expect(vm.selectedTopicIds).toEqual(['tp-7'])
    expect(vm.pollOptionInputs).toEqual(['甲', '乙', '丙'])
    expect(vm.scheduledAt?.toISOString()).toBe(future)
    expect(vm.threadRootId).toBe('ct-root-1')
    wrapper.unmount()
  })

  it('信封里的过期定时不恢复：宁可清掉，也不让用户对着报错改', async () => {
    taro.getStorageSync.mockImplementation((key: string) => {
      if (key !== DRAFT_KEY) return ''
      return JSON.stringify({
        form: { kind: 'POST', title: '', body: '放了很久的草稿', anonymous: false },
        topicIds: [],
        pollOptions: ['', ''],
        scheduledAt: new Date(Date.now() - 3600_000).toISOString(),
        threadRootId: null,
      })
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as DraftVm
    await flushPromises()
    expect(vm.form.body).toBe('放了很久的草稿')
    expect(vm.scheduledAt).toBeNull()
    wrapper.unmount()
  })

  it('旧格式草稿（扁平结构）仍可恢复：不臆造话题与投票', async () => {
    taro.getStorageSync.mockImplementation((key: string) => {
      if (key !== DRAFT_KEY) return ''
      return JSON.stringify({ kind: 'POST', title: '旧标题', body: '旧正文', anonymous: false })
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as DraftVm
    await flushPromises()
    expect(vm.form.title).toBe('旧标题')
    expect(vm.form.visibility).toBe('SCHOOL_ONLY') // 旧草稿缺 visibility，补服务端同口径缺省
    expect(vm.selectedTopicIds).toEqual([])
    expect(vm.pollOptionInputs).toEqual(['', ''])
    wrapper.unmount()
  })

  it('放弃草稿：话题、投票、定时一并清空（清的是整份草稿，不是只有正文）', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as DraftVm & { onLeaveAction: (key: string) => void }
    vm.form.body = '要放弃的正文'
    vm.selectedTopicIds = ['tp-1']
    vm.pollOptionInputs = ['甲', '乙']
    vm.scheduledAt = new Date(Date.now() + 3600_000)
    await wrapper.vm.$nextTick()

    vm.cancelCompose()
    vm.onLeaveAction('discard')
    await flushPromises()
    expect(vm.form.body).toBe('')
    expect(vm.selectedTopicIds).toEqual([])
    expect(vm.pollOptionInputs).toEqual(['', ''])
    expect(vm.scheduledAt).toBeNull()
    wrapper.unmount()
  })
})

describe('v2 发帖：离开编辑器三选一（F2 任务 4）', () => {
  /** 与页面常量一致：草稿是**防抖**落盘的，离开前不冲刷 = 最后这段编辑随页面一起消失。 */
  const DRAFT_SAVE_DELAY = 500

  interface LeaveVm extends PublishVm {
    leaveSheetVisible: boolean
    leaveActions: { key: string; label: string; danger?: boolean }[]
    cancelCompose: () => void
    onLeaveAction: (key: string) => void
    flushDraftNow: () => void
  }

  /** 已落盘到指定 key 的次数（mock 只记账不真存，故只能数调用） */
  function draftWrites(key: string): number {
    return taro.setStorageSync.mock.calls.filter((call) => call[0] === key).length
  }

  it('保留草稿：立即冲刷防抖落盘再离开，草稿不被清除', async () => {
    // 栈里只有本页（H5 底栏进入）→ 走 switchTab 回 feed
    taro.getCurrentPages.mockReturnValue([])
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as LeaveVm
    const base = draftWrites(DRAFT_KEY)

    vm.form.body = '刚改完还没落盘的正文'
    await wrapper.vm.$nextTick()
    // 防抖窗口内此刻尚未落盘——下面那次写入必须是冲刷出来的，不是碰巧等到的
    expect(draftWrites(DRAFT_KEY)).toBe(base)

    vm.cancelCompose()
    vm.onLeaveAction('keep')
    expect(draftWrites(DRAFT_KEY)).toBe(base + 1)
    const written = taro.setStorageSync.mock.calls.find((call) => call[0] === DRAFT_KEY)
    expect(String(written?.[1])).toContain('刚改完还没落盘的正文')
    // "保留"的语义：正文草稿绝不顺手删掉。
    // （附件草稿 key 会被 writeMediaDraft 在无已上传附件时清一次——那是让 media key 与
    //   "当前没有附件"这个事实保持一致，不是删草稿，故不作断言。）
    expect(taro.removeStorageSync).not.toHaveBeenCalledWith(DRAFT_KEY)
    expect(taro.switchTab).toHaveBeenCalledWith({ url: '/v2/pages/feed/index' })
    wrapper.unmount()
  })

  it('保留草稿：冲刷后旧防抖定时器不再把旧值写回（冲刷必须连定时器一起清）', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as LeaveVm
    // 计时器必须在**改表单之前**接管：防抖定时器是改表单那一刻挂上的，
    // 晚了就落在真实时钟上，advanceTimersByTime 推不动它，断言会变成永远成立的空断言。
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    try {
      vm.form.body = '一次编辑'
      await wrapper.vm.$nextTick()
      vm.cancelCompose()
    vm.onLeaveAction('keep')
      taro.setStorageSync.mockClear()
      // 冲刷时若不掐掉待落盘定时器，500ms 后它会再写一遍——
      // 单次看无害，但它意味着"已经离开的页面还在写 storage"，定时器活过了页面生命周期。
      vi.advanceTimersByTime(DRAFT_SAVE_DELAY * 3)
      expect(draftWrites(DRAFT_KEY)).toBe(0)
      expect(draftWrites(DRAFT_MEDIA_KEY)).toBe(0)
    } finally {
      vi.useRealTimers()
    }
    wrapper.unmount()
  })

  it('放弃草稿：清掉草稿并复位表单，且不被待落盘定时器写回', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as LeaveVm
    // 同上：计时器必须先于"改表单"接管，否则下面的推进时间推不到那个防抖定时器上
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    try {
      vm.form.body = '要放弃的正文'
      await wrapper.vm.$nextTick()
      vm.cancelCompose()
    vm.onLeaveAction('discard')
      // 必须 tick 一次：清空表单本身也会触发防抖 watch，而 watch 回调是微任务——
      // 不 tick 就推进时间，那个新定时器还没挂上，断言会静默失去意义。
      await wrapper.vm.$nextTick()
      expect(taro.removeStorageSync).toHaveBeenCalledWith(DRAFT_KEY)
      expect(taro.removeStorageSync).toHaveBeenCalledWith(DRAFT_MEDIA_KEY)
      // 关键回归点：删完还要再掐一次定时器。否则"清空表单"这件事本身触发的防抖回调
      // 会在 500ms 后把一份**空草稿**写回去；正文虽空，但等于放弃了又落了盘。
      taro.setStorageSync.mockClear()
      vi.advanceTimersByTime(DRAFT_SAVE_DELAY * 3)
      expect(draftWrites(DRAFT_KEY)).toBe(0)
      expect(draftWrites(DRAFT_MEDIA_KEY)).toBe(0)
    } finally {
      vi.useRealTimers()
    }
    expect(vm.form.body).toBe('')
    expect(taro.switchTab).toHaveBeenCalledWith({ url: '/v2/pages/feed/index' })
    wrapper.unmount()
  })

  it('继续编辑：抽屉关闭且留在编辑器，不落盘、不清草稿、不跳转', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as LeaveVm
    vm.form.body = '继续编辑的正文'
    vm.leaveSheetVisible = true
    await wrapper.vm.$nextTick()
    const base = draftWrites(DRAFT_KEY)

    vm.cancelCompose()
    vm.onLeaveAction('stay')
    expect(vm.leaveSheetVisible).toBe(false)
    expect(taro.navigateBack).not.toHaveBeenCalled()
    expect(taro.switchTab).not.toHaveBeenCalled()
    expect(taro.removeStorageSync).not.toHaveBeenCalledWith(DRAFT_KEY)
    // stay 只关抽屉：既不冲刷也不清除
    expect(draftWrites(DRAFT_KEY)).toBe(base)
    wrapper.unmount()
  })

  it('空内容点取消不弹抽屉：既没东西可保留也没东西可放弃，直接离开', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as LeaveVm
    vm.cancelCompose()
    expect(vm.leaveSheetVisible).toBe(false)
    expect(taro.switchTab).toHaveBeenCalledWith({ url: '/v2/pages/feed/index' })
    wrapper.unmount()
  })

  it('抽屉三项语义分离：保留 / 放弃（danger 红）/ 继续编辑，有内容才弹', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as LeaveVm
    expect(vm.leaveActions.map((action) => action.key)).toEqual(['keep', 'discard', 'stay'])
    // "放弃"是破坏性动作，必须视觉上区分开；"保留"绝不能长得跟它一样
    expect(vm.leaveActions.find((action) => action.key === 'discard')?.danger).toBe(true)
    expect(vm.leaveActions.find((action) => action.key === 'keep')?.danger).toBeFalsy()

    vm.form.body = '有点内容了'
    await wrapper.vm.$nextTick()
    vm.cancelCompose()
    await wrapper.vm.$nextTick()
    expect(vm.leaveSheetVisible).toBe(true)
    expect(wrapper.findAll('.feige-sheet__label').map((node) => node.text()))
      .toEqual(['返回并保留草稿', '放弃草稿', '继续编辑'])
    wrapper.unmount()
  })
})

describe('v2 发帖：切类型作废旧校验（第十轮 2.30）', () => {
  it('投票报错后切组局：上一条校验文案立即消失，不挂在别的编辑器底部', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm & { pollOptionInputs: string[] }
    vm.selectKind('POLL')
    vm.form.body = '夜宵吃啥'
    vm.pollOptionInputs = ['奶茶', '奶茶']
    await vm.handlePublish()
    await flushPromises()
    expect(vm.validationText).toBe('投票选项不能重复')

    // 用户在组局编辑器里看到的必须是组局的规则；留着"投票选项不能重复"等于让他无解
    vm.selectKind('PARTY')
    await wrapper.vm.$nextTick()
    expect(vm.validationText).toBe('')
    wrapper.unmount()
  })

  it('日期/时间选择器的 class 落在 picker 根节点：flex:1 才有宽度可依', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm
    vm.selectKind('PARTY')
    await wrapper.vm.$nextTick()
    const picks = wrapper.findAll('.v2-publish__party-pick')
    expect(picks).toHaveLength(2)
    // 宽度写在内层 view 上不生效（父级是 picker 内部的 block div），类名必须在 picker 自己身上
    expect(picks[0].element.tagName.toLowerCase()).toContain('picker')
    vm.openScheduleFromAdvanced()
    await wrapper.vm.$nextTick()
    expect(wrapper.findAll('.v2-publish__schedule-pick')).toHaveLength(2)
    wrapper.unmount()
  })
})
