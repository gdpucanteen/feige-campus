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
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
    showToast: vi.fn(),
    navigateTo: vi.fn(),
    navigateBack: vi.fn(),
    chooseMedia: vi.fn(),
  },
  contentApi: { createContent: vi.fn() },
  mediaApi: { uploadMediaFile: vi.fn() },
}))

vi.mock('@tarojs/taro', () => ({ default: taro }))
vi.mock('../../services/api/content', () => contentApi)
vi.mock('../../services/api/media', () => mediaApi)

const DRAFT_KEY = 'v2_publish_draft_v2'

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
})

describe('v2 发帖页', () => {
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
    // 标题栏现在常驻（媒体/类型收敛后 POST 也带标题）
    expect(wrapper.find('.v2-publish__input').attributes('maxlength')).toBe('120')
    wrapper.unmount()
  })
})

describe('v2 发帖页 · 图片类型真实上传', () => {
  it('POST 选图 → 逐张 uploadMediaFile(purpose=CONTENT_IMAGE)，成功收集 mediaId 并随 createContent 提交（论坛 P1-17：图片作为 POST 附件）', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm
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
    contentApi.createContent.mockResolvedValue({ id: 'ct-photo', kind: 'POST', state: 'PUBLISHED', visibility: 'PUBLIC', createdAt: '2026-09-28T08:00:00Z' })
    await vm.handlePublish()
    await flushPromises()
    expect(vm.state).toBe('success')
    expect(contentApi.createContent.mock.calls[0][0]).toMatchObject({ kind: 'POST', mediaIds: ['md-1', 'md-2'] })
    wrapper.unmount()
  })

  it('上传失败 → failed + 如实错误，发布被本地拦截；重试成功后放行，仍失败可移除后发布', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm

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

  it('媒体区常驻（论坛 P1-17）：POST 也可带图；不带图发布时载荷不含 mediaIds', async () => {
    taro.chooseMedia.mockImplementation(({ success }: { success: (result: { tempFiles: { tempFilePath: string }[] }) => void }) => {
      success({ tempFiles: [{ tempFilePath: 'tmp://c.jpg' }] })
    })
    mediaApi.uploadMediaFile.mockResolvedValue({ id: 'md-3' })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm

    // 媒体区常驻（ContentType#supportsMedia=true，图片是 POST 的附件而非独立类型）
    expect(wrapper.find('.v2-publish__media').exists()).toBe(true)

    vm.form.body = '纯文字'
    contentApi.createContent.mockResolvedValue({ id: 'ct-post', kind: 'POST', state: 'PUBLISHED', visibility: 'PUBLIC', createdAt: '2026-09-28T08:00:00Z' })
    await vm.handlePublish()
    await flushPromises()
    expect(contentApi.createContent.mock.calls[0][0]).not.toHaveProperty('mediaIds')
    wrapper.unmount()
  })
})

describe('v2 发帖页 · 离开确认（存为草稿？）', () => {
  // Threads 规格 §14：正文非空才问；三枚整宽纵排 保存/不保存/取消；子层取消不许穿透
  it('取消（正文非空）→ 弹三按钮确认，内容不清、不退页', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm
    vm.form.body = '还没发的正文'
    await flushPromises()

    await wrapper.find('.v2-publish__cancel').trigger('tap')
    await flushPromises()

    expect(wrapper.find('.v2-publish__leave').exists()).toBe(true)
    const labels = wrapper.findAll('.v2-publish__leave-btn').map((node) => node.text())
    expect(labels).toEqual(['保存', '不保存', '取消'])
    expect(vm.form.body).toBe('还没发的正文')
    expect(taro.navigateBack).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('「保存」→ 草稿留在 storage 且退回上一页（清表单的隐式写不许覆盖它）', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm
    vm.form.body = '要留的正文'
    await flushPromises()
    taro.setStorageSync.mockClear()

    await wrapper.find('.v2-publish__cancel').trigger('tap')
    await flushPromises()
    await wrapper.findAll('.v2-publish__leave-btn')[0].trigger('tap')
    await flushPromises()

    expect(taro.navigateBack).toHaveBeenCalledTimes(1)
    expect(wrapper.find('.v2-publish__leave').exists()).toBe(false)
    // 确认之后的每一次写入都必须仍是"有正文"的草稿—— watcher 若在重置时补写空草稿，这里就红
    for (const call of taro.setStorageSync.mock.calls) {
      expect(String(call[1])).toContain('要留的正文')
    }
    wrapper.unmount()
  })

  it('「不保存」→ 清 storage 与表单后退回，且不再有补写', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm
    vm.form.body = '不要的正文'
    await flushPromises()
    taro.setStorageSync.mockClear()

    await wrapper.find('.v2-publish__cancel').trigger('tap')
    await flushPromises()
    await wrapper.findAll('.v2-publish__leave-btn')[1].trigger('tap')
    await flushPromises()

    expect(taro.removeStorageSync).toHaveBeenCalledWith(DRAFT_KEY)
    expect(vm.form.body).toBe('')
    expect(taro.navigateBack).toHaveBeenCalledTimes(1)
    // 清空表单会让 watcher 再落一次盘：那一次必须是空草稿，"不保存"不许留下任何正文
    for (const call of taro.setStorageSync.mock.calls) {
      const written = JSON.parse(String(call[1])) as { body?: string }
      expect(written.body ?? '').toBe('')
    }
    wrapper.unmount()
  })

  it('sheet 里的「取消」只收面板：不穿透成页面取消，草稿原样留着', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm
    vm.form.body = '继续编辑'
    await flushPromises()
    taro.removeStorageSync.mockClear()
    taro.navigateBack.mockClear()

    await wrapper.find('.v2-publish__cancel').trigger('tap')
    await flushPromises()
    await wrapper.findAll('.v2-publish__leave-btn')[2].trigger('tap')
    await flushPromises()

    expect(wrapper.find('.v2-publish__leave').exists()).toBe(false)
    expect(vm.form.body).toBe('继续编辑')
    expect(taro.removeStorageSync).not.toHaveBeenCalled()
    expect(taro.navigateBack).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('点遮罩 = 留在面板（层级取消不穿透）', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm
    vm.form.body = '遮罩测试'
    await flushPromises()

    await wrapper.find('.v2-publish__cancel').trigger('tap')
    await flushPromises()
    await wrapper.find('.v2-publish__leave-mask').trigger('tap')
    await flushPromises()

    expect(wrapper.find('.v2-publish__leave').exists()).toBe(false)
    expect(vm.form.body).toBe('遮罩测试')
    expect(taro.navigateBack).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('空正文时取消不问，直接退页', async () => {
    const wrapper = await mountPage()
    await wrapper.find('.v2-publish__cancel').trigger('tap')
    await flushPromises()

    expect(wrapper.find('.v2-publish__leave').exists()).toBe(false)
    expect(taro.navigateBack).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('navigateBack 失败（直进本页无历史）→ 留在原地且已保存的草稿不被抹掉', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm
    vm.form.body = '首屏就要离开'
    await flushPromises()

    await wrapper.find('.v2-publish__cancel').trigger('tap')
    await flushPromises()
    await wrapper.findAll('.v2-publish__leave-btn')[0].trigger('tap')
    await flushPromises()

    // 不假定 navigateBack 一定成功：把回调真的打一次，验"失败也没把内容清掉"
    const options = taro.navigateBack.mock.calls[0][0] as { fail?: (error: unknown) => void }
    expect(typeof options.fail).toBe('function')
    options.fail?.({ errMsg: 'navigateBack:fail cannot navigate back at first page' })
    await flushPromises()

    expect(vm.form.body).toBe('首屏就要离开')
    const lastWrite = taro.setStorageSync.mock.calls.at(-1)
    expect(lastWrite?.[0]).toBe(DRAFT_KEY)
    expect(String(lastWrite?.[1])).toContain('首屏就要离开')
    wrapper.unmount()
  })
})
