/**
 * 平台客服联系方式管控页用例（V137）。
 *
 * 钉子：
 *  - 读取：服务端载荷 → draft（mediaId/公告/版本就位），有 mediaId 时现签预览 URL；
 *  - 保存：理由 <2 字不发请求；载荷按"空值不下发该键"裁剪（清空 = 缺席）；409 重拉；
 *  - 上传：completeMediaUpload 返回非 AVAILABLE 一律拒收（fail-closed，不写进 draft），
 *    AVAILABLE 才收 mediaId 并现签预览；上传链路异常如实报错；
 *  - 清除二维码需确认（C 端唯一客服引导面，防手滑下线）。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { defineComponent } from 'vue'
import { createGlobalConfig } from '@/test/mount-helper'
import { V2ApiError } from '../../api/client'
import type { AdminContactConfig } from '../../api/admin'

const mockAdminApi = {
  getContactConfig: vi.fn(),
  updateContactConfig: vi.fn(),
  getAdminMediaDownloadUrl: vi.fn(),
  createMedia: vi.fn(),
  completeMediaUpload: vi.fn(),
}
vi.mock('../../api/admin', () => mockAdminApi)

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
const mockElMessageBox = { confirm: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage, ElMessageBox: mockElMessageBox }))

const MEDIA_ID = '019061d4-8a2f-7abc-9de0-112233445566'

function configBody(overrides: Partial<AdminContactConfig> = {}): AdminContactConfig {
  return {
    serviceQrMediaId: MEDIA_ID,
    announcement: '服务时间 9:00-18:00',
    version: 2,
    updatedBy: 'admin-1',
    updatedAt: '2026-11-01T08:00:00Z',
    ...overrides,
  }
}

async function mountPage() {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, createGlobalConfig())
  await flushPromises()
  return wrapper
}

type PageVm = {
  version: number
  reason: string
  draftServiceQrMediaId: string | null
  draftAnnouncement: string
  qrPreviewUrl: string
  loaded: AdminContactConfig | null
  load: () => Promise<void>
  save: () => Promise<void>
  clearQr: () => void
  onUploadFileChange: (event: Event) => Promise<void>
}

describe('v2 平台客服联系方式管控页', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockAdminApi.getContactConfig.mockResolvedValue(configBody())
    mockAdminApi.getAdminMediaDownloadUrl.mockResolvedValue({ mediaId: MEDIA_ID, url: 'https://signed/qr', expiresAt: '2026-11-01T09:00:00Z' })
    mockElMessageBox.confirm.mockResolvedValue(undefined)
  })

  it('读取：mediaId/公告/版本就位，现签短时效预览 URL（配置里只有 UUID，不落签名地址）', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    expect(vm.version).toBe(2)
    expect(vm.draftServiceQrMediaId).toBe(MEDIA_ID)
    expect(vm.draftAnnouncement).toBe('服务时间 9:00-18:00')
    expect(vm.qrPreviewUrl).toBe('https://signed/qr')
    expect(mockAdminApi.getAdminMediaDownloadUrl).toHaveBeenCalledWith(MEDIA_ID)
    wrapper.unmount()
  })

  it('未配置：两字段为 null，不触发换签；保存载荷按"空值不下发"裁剪（清空 = 键缺席）', async () => {
    mockAdminApi.getContactConfig.mockResolvedValue(configBody({ serviceQrMediaId: undefined, announcement: undefined, version: 0, updatedBy: undefined, updatedAt: undefined }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    expect(vm.draftServiceQrMediaId).toBeNull()
    expect(mockAdminApi.getAdminMediaDownloadUrl).not.toHaveBeenCalled()

    vm.reason = '首次配置'
    mockAdminApi.updateContactConfig.mockResolvedValue(configBody({ version: 1 }))
    await vm.save()
    expect(mockAdminApi.updateContactConfig).toHaveBeenCalledTimes(1)
    const payload = mockAdminApi.updateContactConfig.mock.calls[0]?.[0] as Record<string, unknown>
    expect(payload.expectedVersion).toBe(0)
    expect(payload.reason).toBe('首次配置')
    expect(payload).not.toHaveProperty('serviceQrMediaId')
    expect(payload).not.toHaveProperty('announcement')
    wrapper.unmount()
  })

  it('保存：理由 <2 字不发请求；409 冲突重新拉取并提示', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm

    vm.reason = 'x'
    await vm.save()
    expect(mockAdminApi.updateContactConfig).not.toHaveBeenCalled()

    vm.reason = '更换客服二维码'
    const conflict = Object.assign(new Error('conflict'), { httpStatus: 409, code: 'CONFLICT' })
    mockAdminApi.updateContactConfig.mockRejectedValueOnce(conflict)
    await vm.save()
    expect(mockElMessage.warning).toHaveBeenCalled()
    expect(mockAdminApi.getContactConfig).toHaveBeenCalledTimes(2) // 首次挂载 + 冲突重拉
    wrapper.unmount()
  })

  it('上传：complete 返回非 AVAILABLE 拒收（fail-closed 不写 draft）；AVAILABLE 才收并现签预览', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm

    // 从未配置态开始（beforeEach 的基线是已配置）：先清除，再走上传——拒收后维持"未配置"
    vm.clearQr()
    // jsdom 不带 crypto.subtle：stub 掉摘要步骤（校验和的真实性由后端 complete 复核，与本用例无关）；
    // 直传 PUT 指向对象存储签名地址——同样 stub，不发起真实网络请求
    vi.stubGlobal('crypto', { subtle: { digest: async () => new Uint8Array(32).buffer } })
    vi.stubGlobal('fetch', vi.fn(async () => ({ ok: true, status: 200 })))
    try {
      // 构造一个最小 File：页面走 file.arrayBuffer() 读字节
      const bytes = new Uint8Array([1, 2, 3]).buffer
      const file = { arrayBuffer: () => Promise.resolve(bytes), name: 'qr.png', type: 'image/png', size: 3 }
      const fakeInput = { files: [file], value: 'x' } as unknown as HTMLInputElement
      const event = { target: fakeInput } as unknown as Event

      mockAdminApi.createMedia.mockResolvedValue({ id: 'm1', uploadUrl: 'https://put/signed', state: 'UPLOADED' })
      mockAdminApi.completeMediaUpload.mockResolvedValueOnce({ id: 'm1', state: 'SCANNING' })
      await vm.onUploadFileChange(event)
      expect(vm.draftServiceQrMediaId).toBeNull()
      expect(mockElMessage.warning).toHaveBeenCalled()

      mockAdminApi.completeMediaUpload.mockResolvedValueOnce({ id: 'm1', state: 'AVAILABLE' })
      await vm.onUploadFileChange(event)
      expect(vm.draftServiceQrMediaId).toBe('m1')
      expect(mockAdminApi.getAdminMediaDownloadUrl).toHaveBeenCalledWith('m1')
    } finally {
      vi.unstubAllGlobals()
    }
    wrapper.unmount()
  })

  it('清除二维码：draft 置空；保存时因原配置有码而要求确认（防手滑下线 C 端入口）', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm

    vm.clearQr()
    expect(vm.draftServiceQrMediaId).toBeNull()
    expect(vm.qrPreviewUrl).toBe('')

    vm.reason = '下线客服入口'
    mockAdminApi.updateContactConfig.mockResolvedValue(configBody({ serviceQrMediaId: undefined, version: 3 }))
    await vm.save()
    expect(mockElMessageBox.confirm).toHaveBeenCalledTimes(1)
    const payload = mockAdminApi.updateContactConfig.mock.calls[0]?.[0] as Record<string, unknown>
    expect(payload).not.toHaveProperty('serviceQrMediaId')
    wrapper.unmount()
  })

  it('读取失败：报错不装死（fail-visible），draft 维持空', async () => {
    mockAdminApi.getContactConfig.mockRejectedValueOnce(new Error('down'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    expect(mockElMessage.error).toHaveBeenCalled()
    expect(vm.draftServiceQrMediaId).toBeNull()
    // 不能只弹一条 toast 就留页头空壳：要有可见错误块 + 重试
    expect(wrapper.find('[data-test="contact-config-loadfail"]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('读取失败（HTTP 502）：错误块显示状态码，重试成功后草稿就位', async () => {
    mockAdminApi.getContactConfig.mockRejectedValueOnce(new V2ApiError({
      code: 'UPSTREAM_UNAVAILABLE', number: 502, httpStatus: 502,
      message: 'bad gateway', traceId: 'trace-2', retryable: true,
      details: {}, envelope: false,
    }))
    const wrapper = await mountPage()
    const text = wrapper.find('[data-test="contact-config-loadfail"]').text()
    expect(text).toContain('502')
    mockAdminApi.getContactConfig.mockResolvedValue(configBody())
    const vm = wrapper.vm as unknown as PageVm & { load: () => Promise<void> }
    await vm.load()
    await flushPromises()
    expect(wrapper.find('[data-test="contact-config-loadfail"]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('上传在飞：保存按钮禁用且 save() 早退（半程状态不冒充完整配置发出去）', async () => {
    // 保存按钮在 el-card 的 #footer 里：通用桩不渲染 footer，这里换一个渲染 footer 的卡片桩
    const footerCard = defineComponent({
      name: 'ElCardWithFooter',
      template: '<div class="el-card"><slot name="header" /><slot /><slot name="footer" /></div>',
    })
    const mod = await import('./index.vue')
    const wrapper = mount(mod.default, createGlobalConfig({ stubs: { ElCard: footerCard } }))
    await flushPromises()
    const vm = wrapper.vm as unknown as PageVm & { uploading: boolean }
    vm.reason = '上传中不许保存'
    vm.uploading = true
    await flushPromises()
    await vm.save()
    expect(mockAdminApi.updateContactConfig).not.toHaveBeenCalled()
    const saveButton = wrapper.findAll('button').find((b) => b.text().includes('保存并发布'))
    expect(saveButton, 'footer 里应有保存按钮').toBeDefined()
    expect(saveButton?.attributes('disabled')).toBeDefined()
    vm.uploading = false
    await flushPromises()
    expect(saveButton?.attributes('disabled')).toBeUndefined()
    wrapper.unmount()
  })

  it('已配置但签名失败：显示"配置仍在"警示而非"未配置"占位；签名恢复后警示退场', async () => {
    mockAdminApi.getAdminMediaDownloadUrl.mockRejectedValue(new Error('对象存储不可用'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    // 配置仍在：mediaId 保留，只是预览 URL 签不出来
    expect(vm.draftServiceQrMediaId).toBe(MEDIA_ID)
    expect(vm.qrPreviewUrl).toBe('')
    const warn = wrapper.find('[data-test="contact-qr-sign-failed"]')
    expect(warn.exists()).toBe(true)
    expect(warn.text()).not.toBe('')

    // 未配置态不出现该警示
    mockAdminApi.getContactConfig.mockResolvedValue(configBody({ serviceQrMediaId: undefined }))
    mockAdminApi.getAdminMediaDownloadUrl.mockResolvedValue({ mediaId: MEDIA_ID, url: 'https://signed/qr' })
    await vm.load()
    await flushPromises()
    expect(wrapper.find('[data-test="contact-qr-sign-failed"]').exists()).toBe(false)

    // 签名恢复：警示退场
    mockAdminApi.getContactConfig.mockResolvedValue(configBody())
    await vm.load()
    await flushPromises()
    expect(vm.qrPreviewUrl).toBe('https://signed/qr')
    expect(wrapper.find('[data-test="contact-qr-sign-failed"]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('非 409 保存失败：失败原话透出（describeActionFailure），不再折叠成一句"保存失败"', async () => {
    mockAdminApi.updateContactConfig.mockRejectedValueOnce(new V2ApiError({
      code: 'RESOURCE_NOT_FOUND', number: 404, httpStatus: 404,
      message: '媒体不存在或已被清理', traceId: 'tr-404', retryable: false, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.reason = '引用失效媒体保存'
    await vm.save()
    await flushPromises()
    const errText = mockElMessage.error.mock.calls[0]?.[0] as string
    expect(errText).toContain('媒体不存在或已被清理')
    wrapper.unmount()
  })
})
