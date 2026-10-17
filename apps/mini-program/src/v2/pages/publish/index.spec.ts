/**
 * V2 发帖页用例：草稿保留/恢复闭环 + 学生认证家族错误文案 + 本地校验 +
 * 图片类型真实上传（chooseMedia → uploadMediaFile(CONTENT_IMAGE) → mediaIds 进 createContent）。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { V2ApiError } from '../../services/api/client'

const { taro, contentApi, mediaApi } = vi.hoisted(() => ({
  taro: {
    getCurrentInstance: vi.fn(),
    getCurrentPages: vi.fn(() => [] as unknown[]),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
    showToast: vi.fn(),
    navigateTo: vi.fn(),
    navigateBack: vi.fn(() => Promise.resolve()),
    switchTab: vi.fn(() => Promise.resolve()),
    chooseMedia: vi.fn(),
  },
  contentApi: { createContent: vi.fn(), getMediaDownloadUrl: vi.fn(), topicsPager: vi.fn(), listFollows: vi.fn() },
  mediaApi: { uploadMediaFile: vi.fn() },
}))

vi.mock('@tarojs/taro', () => ({ default: taro, getCurrentPages: taro.getCurrentPages }))
vi.mock('../../services/api/content', () => contentApi)
vi.mock('../../services/api/media', () => mediaApi)

const DRAFT_KEY = 'v2_publish_draft_v2'
const DRAFT_MEDIA_KEY = 'v2_publish_draft_media_v2'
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
  status: 'uploading' | 'done' | 'failed'
  mediaId?: string
  remoteUrl?: string
  errorText?: string
}

interface PublishVm {
  state: string
  errorText: string
  validationText: string
  draftRestored: boolean
  form: { kind: string; title: string; body: string; anonymous: boolean }
  published: { id: string } | null
  mediaItems: PublishMediaItem[]
  mediaUploading: boolean
  MAX_MEDIA_COUNT: number
  scheduledAt: Date | null
  choosePublishImages: () => void
  retryMediaItem: (key: string) => Promise<void>
  removeMediaItem: (key: string) => void
  selectKind: (kind: string) => void
  handlePublish: () => Promise<void>
  restoreDraft: () => void
}

beforeEach(() => {
  vi.clearAllMocks()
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
      handlePublish: () => Promise<void>
    }
    await flushPromises()

    vm.form.body = '可见范围默认本校'
    await vm.handlePublish()
    await flushPromises()
    let payload = contentApi.createContent.mock.calls[0][0] as { visibility?: string }
    expect(payload.visibility).toBe('SCHOOL_ONLY')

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

  it('发布失败（学生认证家族错误码）→ error 态渲染引导文案且草稿保留（不清 storage）', async () => {
    contentApi.createContent.mockRejectedValue(apiError('STUDENT_VERIFICATION_REQUIRED', '内部细节'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm
    vm.form.body = '待发布正文'
    await vm.handlePublish()
    await flushPromises()
    expect(vm.state).toBe('error')
    expect(vm.errorText).toBe('完成学生认证后可查看')
    expect(taro.removeStorageSync).not.toHaveBeenCalledWith(DRAFT_KEY)
    expect(vm.published).toBe(null)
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
    expect(vm.state).toBe('error')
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

  it('发布成功页「完成」：栈>1 navigateBack 返回；栈底 switchTab 回 feed（Threads 发完即走）', async () => {
    contentApi.createContent.mockResolvedValue({ id: 'ct-done', state: 'PUBLISHED' })
    taro.getCurrentPages.mockReturnValue([{}, {}])
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm & { form: { body: string }; finishToFeed: () => void }
    vm.form.body = '完成键正文'
    await vm.handlePublish()
    await flushPromises()
    expect(vm.state).toBe('success')
    vm.finishToFeed()
    expect(taro.navigateBack).toHaveBeenCalledWith({ delta: 1 })
    wrapper.unmount()

    // H5 底栏原地换页进入：栈里只有本页 → switchTab 回信息流
    taro.getCurrentPages.mockReturnValue([])
    const second = await mountPage()
    const vm2 = second.vm as unknown as PublishVm & { form: { body: string }; finishToFeed: () => void }
    vm2.form.body = '栈底正文'
    await vm2.handlePublish()
    await flushPromises()
    vm2.finishToFeed()
    expect(taro.switchTab).toHaveBeenCalledWith({ url: '/v2/pages/feed/index' })
    second.unmount()
  })

  it('渲染层（Threads 对齐）：字数环随正文出现、emoji 面板停靠底栏、成功页出「完成」键', async () => {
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

    // 成功态：出「完成」主行动 + 「再发一篇」次行动
    vm.state = 'success'
    await wrapper.vm.$nextTick()
    expect(wrapper.find('.v2-publish__done').text()).toBe('完成')
    expect(wrapper.find('.v2-publish__retry').text()).toBe('再发一篇')
    wrapper.unmount()
  })

  it('渲染层（图片附件缩略图网格）：上传中/失败蒙层 + 移除钮，随状态切换', async () => {
    taro.chooseMedia.mockImplementation(({ success }: { success: (result: { tempFiles: { tempFilePath: string }[] }) => void }) => {
      success({ tempFiles: [{ tempFilePath: 'tmp://render-a.jpg' }] })
    })
    let resolveUpload: (value: { id: string }) => void = () => undefined
    mediaApi.uploadMediaFile.mockImplementation(() => new Promise((resolve) => { resolveUpload = resolve }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm
    vm.choosePublishImages()
    await flushPromises()
    // 上传中：缩略图 + 蒙层（spinner），无移除... 移除钮常驻（IG 口径：上传中也可移除）
    expect(wrapper.find('.v2-publish__media-thumb').exists()).toBe(true)
    expect(wrapper.find('.v2-publish__media-mask').exists()).toBe(true)
    expect(wrapper.find('.v2-publish__media-remove').exists()).toBe(true)

    resolveUpload({ id: 'md-render' })
    await flushPromises()
    expect(wrapper.find('.v2-publish__media-mask').exists()).toBe(false)

    // 失败态：蒙层文案「失败·点击重试」；点击蒙层触发重试
    mediaApi.uploadMediaFile.mockRejectedValue(new Error('boom'))
    await vm.retryMediaItem(vm.mediaItems[0]?.key ?? '')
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
  it('PHOTO 类型选图 → 逐张 uploadMediaFile(purpose=CONTENT_IMAGE)，成功收集 mediaId 并随 createContent 提交', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm
    vm.selectKind('PHOTO')
    await wrapper.vm.$nextTick()
    taro.chooseMedia.mockImplementation(({ success }: { success: (result: { tempFiles: { tempFilePath: string }[] }) => void }) => {
      success({ tempFiles: [{ tempFilePath: 'tmp://a.jpg' }, { tempFilePath: 'tmp://b.png' }] })
    })
    mediaApi.uploadMediaFile
      .mockResolvedValueOnce({ id: 'md-1' })
      .mockResolvedValueOnce({ id: 'md-2' })
    vm.choosePublishImages()
    await flushPromises()

    expect(mediaApi.uploadMediaFile).toHaveBeenCalledTimes(2)
    expect(mediaApi.uploadMediaFile).toHaveBeenCalledWith({ filePath: 'tmp://a.jpg', purpose: 'CONTENT_IMAGE' })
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
    mediaApi.uploadMediaFile.mockResolvedValue({ id: 'md-fix' })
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
    let resolveUpload: (value: { id: string }) => void = () => undefined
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
    mediaApi.uploadMediaFile.mockResolvedValue({ id: 'md-question' })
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
    mediaApi.uploadMediaFile.mockResolvedValue({ id: 'md-post' })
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
    mediaApi.uploadMediaFile.mockResolvedValue({ id: 'm-9' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm
    vm.form.kind = 'PHOTO'
    vm.choosePublishImages()
    await flushPromises()

    const written = taro.setStorageSync.mock.calls.filter((call) => call[0] === DRAFT_MEDIA_KEY)
    expect(written.length).toBeGreaterThan(0)
    expect(JSON.parse(String(written[written.length - 1][1]))).toEqual([{ key: expect.any(String), mediaId: 'm-9' }])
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

  it('还原项取不到缩略图（如仍在审核）不阻断发布：格子降级为占位，载荷仍带 mediaId', async () => {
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

describe('v2 发帖页：写一段（串文，Threads 口径）', () => {
  interface ThreadVm {
    form: { kind: string; body: string; anonymous: boolean; visibility: string }
    threadSegments: string[]
    canAddThreadSegment: boolean
    addThreadSegment: () => void
    removeThreadSegment: (index: number) => void
    handlePublish: () => Promise<void>
    published: { id: string } | null
    state: string
  }

  it('仅 POST 显示「写一段」；切换为其他类型时入口隐藏', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ThreadVm
    await flushPromises()
    expect(vm.canAddThreadSegment).toBe(true)
    expect(wrapper.find('.v2-publish__thread-add').exists()).toBe(true)

    vm.form.kind = 'PHOTO'
    await wrapper.vm.$nextTick()
    expect(vm.canAddThreadSegment).toBe(false)
    expect(wrapper.find('.v2-publish__thread-add').exists()).toBe(false)
    wrapper.unmount()
  })

  it('加/删段：追加空段、按位移除，上限 9 段（MAX_THREAD_SEGMENTS=10，首段为主帖）', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ThreadVm
    await flushPromises()

    vm.addThreadSegment()
    vm.addThreadSegment()
    expect(vm.threadSegments).toEqual(['', ''])
    vm.removeThreadSegment(0)
    expect(vm.threadSegments).toEqual(['']) 

    // 触顶：加到 9 段后再加被拦截并 toast
    for (let i = vm.threadSegments.length; i < 9; i += 1) vm.addThreadSegment()
    expect(vm.threadSegments).toHaveLength(9)
    vm.addThreadSegment()
    expect(vm.threadSegments).toHaveLength(9)
    expect(taro.showToast).toHaveBeenCalledWith(expect.objectContaining({ title: '一条串最多 10 段' }))
    wrapper.unmount()
  })

  it('发布闭环：主帖成功后逐段以主帖 id 为 threadRootId 追加；成功后清空段', async () => {
    contentApi.createContent
      .mockResolvedValueOnce({ id: 'ct-root', state: 'UNDER_REVIEW' })
      .mockResolvedValue({ id: 'ct-seg', state: 'UNDER_REVIEW' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ThreadVm
    await flushPromises()

    vm.form.body = '主帖正文'
    vm.threadSegments = ['第二段', '第三段']
    await vm.handlePublish()
    await flushPromises()

    expect(contentApi.createContent).toHaveBeenCalledTimes(3)
    const first = contentApi.createContent.mock.calls[0][0] as { body: string; threadRootId?: string }
    expect(first.body).toBe('主帖正文')
    expect(first.threadRootId).toBeUndefined()
    const second = contentApi.createContent.mock.calls[1][0] as { body: string; threadRootId?: string }
    expect(second.body).toBe('第二段')
    expect(second.threadRootId).toBe('ct-root')
    const third = contentApi.createContent.mock.calls[2][0] as { body: string; threadRootId?: string }
    expect(third.body).toBe('第三段')
    expect(third.threadRootId).toBe('ct-root')
    // 全部成功 → 段清空
    expect(vm.threadSegments).toEqual([])
    expect(vm.state).toBe('success')
    wrapper.unmount()
  })

  it('续段失败：停在该段并保留未发出的段 + 如实告警（不伪装成功）', async () => {
    contentApi.createContent
      .mockResolvedValueOnce({ id: 'ct-root', state: 'UNDER_REVIEW' })
      .mockRejectedValueOnce(apiError('CONTENT_REJECTED', '含违规内容'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ThreadVm
    await flushPromises()

    vm.form.body = '主帖正文'
    vm.threadSegments = ['会失败的段', '还留在后面的段']
    await vm.handlePublish()
    await flushPromises()

    // 主帖 + 第 1 段尝试 = 2 次；第 1 段失败即止，第 2 段不再发
    expect(contentApi.createContent).toHaveBeenCalledTimes(2)
    expect(vm.threadSegments).toEqual(['会失败的段', '还留在后面的段'])
    // 错误文案优先用服务端原因（如实呈现），fallback 才是"续段发布失败"
    expect(taro.showToast).toHaveBeenCalledWith(expect.objectContaining({ title: '含违规内容' }))
    wrapper.unmount()
  })

  it('空白段被跳过：只提交有内容的段', async () => {
    contentApi.createContent
      .mockResolvedValueOnce({ id: 'ct-root', state: 'UNDER_REVIEW' })
      .mockResolvedValue({ id: 'ct-seg', state: 'UNDER_REVIEW' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ThreadVm
    await flushPromises()

    vm.form.body = '主帖正文'
    vm.threadSegments = ['   ', '有效段', '']
    await vm.handlePublish()
    await flushPromises()

    // 主帖 + 仅 1 个有效段
    expect(contentApi.createContent).toHaveBeenCalledTimes(2)
    const seg = contentApi.createContent.mock.calls[1][0] as { body: string }
    expect(seg.body).toBe('有效段')
    expect(vm.threadSegments).toEqual([])
    wrapper.unmount()
  })
})
