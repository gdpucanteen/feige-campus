/**
 * V2 发帖页用例：草稿保留/恢复闭环 + 学生认证家族错误文案 + 本地校验。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { V2ApiError } from '../../services/api/client'

const { taro, contentApi } = vi.hoisted(() => ({
  taro: {
    getCurrentInstance: vi.fn(),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
    showToast: vi.fn(),
    navigateTo: vi.fn(),
  },
  contentApi: { createContent: vi.fn() },
}))

vi.mock('@tarojs/taro', () => ({ default: taro }))
vi.mock('../../services/api/content', () => contentApi)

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

interface PublishVm {
  state: string
  errorText: string
  validationText: string
  draftRestored: boolean
  form: { kind: string; title: string; body: string; anonymous: boolean }
  published: { id: string } | null
  handlePublish: () => Promise<void>
}

beforeEach(() => {
  vi.clearAllMocks()
  taro.getCurrentInstance.mockReturnValue({ router: { params: {} } })
  taro.getStorageSync.mockReturnValue('')
})

describe('v2 发帖页', () => {
  it('storage 中有合法草稿 → 恢复并置 draftRestored，进入就绪态（loading）', async () => {
    taro.getStorageSync.mockReturnValue(JSON.stringify({
      kind: 'QUESTION',
      title: '存档标题',
      body: '存档正文',
      anonymous: true,
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm
    expect(vm.draftRestored).toBe(true)
    expect(vm.form.kind).toBe('QUESTION')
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

  it('标题输入框按契约 maxLength=120 设上限：服务端超长直接 400，不该让人多打', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PublishVm
    // 默认类型 POST 没有标题栏：标题只对带标题的类型开放
    expect(wrapper.find('.v2-publish__input').exists()).toBe(false)

    vm.form.kind = 'QUESTION'
    await wrapper.vm.$nextTick()
    expect(wrapper.find('.v2-publish__input').attributes('maxlength')).toBe('120')
    wrapper.unmount()
  })
})
