/**
 * 协议/政策文档管控页（V109）交互测试——钉子钉在契约事实上：
 * 挂载即拉有界列表（doc_key 词表封死、一次拉全）；openEdit 拉详情填编辑表单；
 * save 走 update 且理由随行；发布/下线经 promptReason 理由闸（取消不发请求）。
 * wangEditor 以 stub 替身挂载（编辑器初始化属第三方行为，单测只钉 API 编排）。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import type { components } from '@api-schema'

type Schemas = components['schemas']
type Summary = Schemas['AgreementDocumentSummary']
type Document_ = Schemas['AgreementDocument']

const ElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
const promptMock = vi.fn()
vi.mock('element-plus', () => ({
  ElMessage,
  ElMessageBox: { prompt: (...args: unknown[]) => promptMock(...args) },
}))

const api = {
  listAgreements: vi.fn(),
  getAgreement: vi.fn(),
  updateAgreement: vi.fn(),
  publishAgreement: vi.fn(),
  offlineAgreement: vi.fn(),
}
vi.mock('../../api/agreements', () => api)

function summary(overrides: Partial<Summary> = {}): Summary {
  return {
    docKey: 'USER_AGREEMENT',
    title: '用户协议',
    version: 'v1',
    status: 'PUBLISHED',
    operator: 'admin-1',
    updatedAt: '2026-10-25T00:00:00Z',
    ...overrides,
  }
}

function document_(overrides: Partial<Document_> = {}): Document_ {
  return {
    docKey: 'USER_AGREEMENT',
    title: '用户协议',
    content: '<p>条款正文</p>',
    version: 'v1',
    status: 'PUBLISHED',
    updatedBy: 'admin-1',
    updatedAt: '2026-10-25T00:00:00Z',
    createdAt: '2026-10-20T00:00:00Z',
    ...overrides,
  }
}

let stubRow: Summary

async function mountPage() {
  const mod = (await import('./index.vue')).default
  const config = createGlobalConfig()
  // wangEditor 三方组件 stub：编辑器实例化不属本页职责；
  // 表格族喂本页形状的行（mount-helper 的通用行缺 status，i18n 取 undefined 键会炸渲染）。
  config.stubs = {
    ...config.stubs,
    Toolbar: { template: '<div class="toolbar-stub" />' },
    Editor: {
      props: ['modelValue', 'defaultConfig'],
      emits: ['update:modelValue', 'onCreated'],
      template: '<div class="editor-stub" />',
    },
    ElTable: { template: '<div class="el-table"><slot /></div>' },
    ElTableColumn: {
      methods: { stubRow: () => stubRow },
      template: '<div class="el-table-column"><slot :row="stubRow()" :index="0" /></div>',
    },
  }
  return mount(mod, { global: config })
}

describe('协议/政策文档管控页（V109）', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    stubRow = summary()
    promptMock.mockReset()
    api.listAgreements.mockResolvedValue({
      items: [
        summary(),
        summary({ docKey: 'PRIVACY_POLICY', title: '隐私政策', status: 'DRAFT', version: 'v2' }),
      ],
    })
    api.getAgreement.mockResolvedValue(document_())
  })

  it('挂载即拉有界列表：列表请求发出且行数据进入列表状态', async () => {
    // 表格族 stub 单行喂值：DOM 断言只验第一行形状，行集完整性断言 list.rows
    const wrapper = await mountPage()
    await flushPromises()
    expect(api.listAgreements).toHaveBeenCalledTimes(1)
    expect(wrapper.text()).toContain('USER_AGREEMENT')
    expect(wrapper.text()).toContain('用户协议')
    expect((wrapper.vm as unknown as { list: { rows: { value: Summary[] } } })
      .list.rows.value).toHaveLength(2)
    wrapper.unmount()
  })

  it('openEdit 拉详情：getAgreement 以 docKey 调用，正文/标题进表单', async () => {
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      openEdit: (s: Summary) => Promise<void>
      form: { title: string; content: string; version: string }
    }
    await vm.openEdit(summary())
    await flushPromises()
    expect(api.getAgreement).toHaveBeenCalledWith('USER_AGREEMENT')
    expect(vm.form.content).toContain('条款正文')
    expect(vm.form.title).toBe('用户协议')
    wrapper.unmount()
  })

  it('save 走 update 且理由随行；成功后刷新列表', async () => {
    api.updateAgreement.mockResolvedValue(document_({ status: 'DRAFT', version: 'v3' }))
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      openEdit: (s: Summary) => Promise<void>
      form: { title: string; content: string; version: string; reason: string }
      save: () => Promise<void>
    }
    await vm.openEdit(summary({ status: 'DRAFT' }))
    vm.form.content = '<p>新正文</p>'
    vm.form.reason = '年度条款更新'
    await vm.save()
    await flushPromises()

    expect(api.updateAgreement).toHaveBeenCalledWith('USER_AGREEMENT',
      expect.objectContaining({ reason: '年度条款更新' }))
    expect(ElMessage.success).toHaveBeenCalled()
    expect(api.listAgreements).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('onPublish 经理由 prompt：取消（null）不发请求，带理由发 publish', async () => {
    api.publishAgreement.mockResolvedValue(document_({ status: 'PUBLISHED' }))
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      onPublish: (s: Summary) => Promise<void>
    }
    // 取消：promptReason 返回 null → 不发请求
    promptMock.mockRejectedValueOnce(new Error('cancelled'))
    await vm.onPublish(summary({ status: 'DRAFT' }))
    expect(api.publishAgreement).not.toHaveBeenCalled()

    // 带理由：发 publish 且 reason 随行
    promptMock.mockResolvedValue({ value: '条款生效' })
    await vm.onPublish(summary({ status: 'DRAFT' }))
    expect(api.publishAgreement).toHaveBeenCalledWith('USER_AGREEMENT', { reason: '条款生效' })
    wrapper.unmount()
  })

  it('onOffline 经同一理由闸发 offline', async () => {
    api.offlineAgreement.mockResolvedValue(document_({ status: 'OFFLINE' }))
    const wrapper = await mountPage()
    await flushPromises()
    promptMock.mockResolvedValue({ value: '旧版下线' })
    const vm = wrapper.vm as unknown as { onOffline: (s: Summary) => Promise<void> }
    await vm.onOffline(summary({ status: 'PUBLISHED' }))
    expect(api.offlineAgreement).toHaveBeenCalledWith('USER_AGREEMENT', { reason: '旧版下线' })
    wrapper.unmount()
  })
})
