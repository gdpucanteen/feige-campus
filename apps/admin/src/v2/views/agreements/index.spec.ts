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
const permissionState = vi.hoisted(() => ({ canPublish: true }))
vi.mock('../../shared/permissions', () => ({
  usePermissions: () => ({ has: (key: string) => key !== 'miniapp.agreements.publish' || permissionState.canPublish }),
}))
vi.mock('element-plus', () => ({
  ElMessage,
  ElMessageBox: { prompt: (...args: unknown[]) => promptMock(...args) },
}))

const api = {
  listAgreements: vi.fn(),
  listAgreementPageReferences: vi.fn(),
  getAgreement: vi.fn(),
  listAgreementRevisions: vi.fn(),
  getAgreementRevision: vi.fn(),
  getAgreementActionPolicy: vi.fn(),
  updateAgreementActionPolicy: vi.fn(),
  createAgreement: vi.fn(),
  updateAgreement: vi.fn(),
  publishAgreement: vi.fn(),
  offlineAgreement: vi.fn(),
  getAgreementSchedule: vi.fn(),
  scheduleAgreement: vi.fn(),
  cancelAgreementSchedule: vi.fn(),
}
vi.mock('../../api/agreements', () => api)
const mediaApi = {
  createMedia: vi.fn(),
  completeMediaUpload: vi.fn(),
  getAdminMediaDownloadUrlsBatch: vi.fn(),
}
vi.mock('../../api/admin', () => mediaApi)

function summary(overrides: Partial<Summary> = {}): Summary {
  return {
    docKey: 'USER_AGREEMENT',
    title: '用户协议',
    version: 'v1',
    status: 'PUBLISHED',
    operator: 'admin-1',
    updatedAt: '2026-10-25T00:00:00Z',
    editRevision: 0,
    hasDraft: false,
    ...overrides,
  }
}

function document_(overrides: Partial<Document_> = {}): Document_ {
  return {
    docKey: 'USER_AGREEMENT',
    title: '用户协议',
    content: '<p>条款正文</p>',
    version: 'v1',
    editRevision: 0,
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
    RouterLink: { props: ['to'], template: '<a :data-page-id="to.query.pageId"><slot /></a>' },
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
    permissionState.canPublish = true
    stubRow = summary()
    promptMock.mockReset()
    mediaApi.getAdminMediaDownloadUrlsBatch.mockResolvedValue({ urls: {}, rejected: [] })
    api.listAgreements.mockResolvedValue({
      items: [
        summary(),
        summary({ docKey: 'PRIVACY_POLICY', title: '隐私政策', status: 'DRAFT', version: 'v2' }),
      ],
    })
    api.listAgreementPageReferences.mockReset().mockResolvedValue({ items: [], hasMore: false })
    api.getAgreement.mockResolvedValue(document_())
    api.getAgreementSchedule.mockResolvedValue({ schedule: null })
    api.getAgreementActionPolicy.mockResolvedValue({
      actionKey: 'SECONDHAND_ORDER_CREATE', editRevision: 1,
      clauses: [{ docKey: 'USER_AGREEMENT', explicitConsentRequired: true }],
      updatedBy: 'admin-1', updatedAt: '2026-12-04T00:00:00Z',
    })
    api.updateAgreementActionPolicy.mockResolvedValue({
      actionKey: 'SECONDHAND_ORDER_CREATE', editRevision: 2,
      clauses: [{ docKey: 'USER_AGREEMENT', explicitConsentRequired: true }],
      updatedBy: 'admin-1', updatedAt: '2026-12-04T00:00:00Z',
    })
    api.listAgreementRevisions.mockResolvedValue({ items: [], hasMore: false })
    api.getAgreementRevision.mockResolvedValue({
      revisionId: '018d359e-7825-7000-8000-000000000001',
      title: '旧版', version: 'v1', content: '<p>旧正文</p>',
      publishedAt: '2026-10-25T00:00:00Z',
    })
    api.createAgreement.mockResolvedValue(document_({ docKey: 'ARTICLE_018D359E-7825-7000-8000-000000000001', status: 'DRAFT' }))
  })

  it('用短时地址预览草稿中的托管图，保存时只提交稳定引用', async () => {
    const id = '018d359e-7825-7000-8000-000000000001'
    const stable = `/api/v2/agreements/images/${id}/preview`
    const signed = 'https://media.example.test/rule.png?token=test&expires=10'
    api.getAgreement.mockResolvedValue(document_({
      status: 'DRAFT',
      content: `<p><img src="${stable}" alt="交易流程"></p>`,
    }))
    mediaApi.getAdminMediaDownloadUrlsBatch.mockResolvedValue({
      urls: { [id]: { url: signed, expiresAt: '2026-12-04T00:15:00Z' } }, rejected: [],
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      openEdit: (row: Summary) => Promise<void>
      form: { content: string; reason: string }
      save: () => Promise<void>
    }
    await vm.openEdit(summary({ status: 'DRAFT' }))
    expect(mediaApi.getAdminMediaDownloadUrlsBatch).toHaveBeenCalledWith([id], { skipCache: true })
    expect(vm.form.content).toContain('token=test')
    vm.form.reason = '保存配图'
    await vm.save()
    expect(api.updateAgreement).toHaveBeenCalledWith('USER_AGREEMENT', expect.objectContaining({
      content: `<p><img src="${stable}" alt="交易流程"></p>`,
    }))
    wrapper.unmount()
  })

  it('配置订单适用规则时只显示已发布文章并按当前修订号保存明确同意选项', async () => {
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      openActionPolicy: () => void
      saveActionPolicy: () => Promise<void>
      actionPolicySelectedKeys: string[]
      actionPolicyConsent: Record<string, boolean>
      actionPolicyReason: string
      publishedOptions: Summary[]
    }
    vm.openActionPolicy()
    await flushPromises()
    expect(api.getAgreementActionPolicy).toHaveBeenCalledWith('SECONDHAND_ORDER_CREATE', { skipCache: true })
    expect(vm.publishedOptions.map((row) => row.docKey)).toEqual(['USER_AGREEMENT'])
    vm.actionPolicySelectedKeys = ['USER_AGREEMENT']
    vm.actionPolicyConsent.USER_AGREEMENT = true
    vm.actionPolicyReason = '下单时要求确认'
    await vm.saveActionPolicy()
    expect(api.updateAgreementActionPolicy).toHaveBeenCalledWith('SECONDHAND_ORDER_CREATE', {
      editRevision: 1,
      clauses: [{ docKey: 'USER_AGREEMENT', explicitConsentRequired: true }],
      reason: '下单时要求确认',
    })
    wrapper.unmount()
  })

  it('卖家发布策略允许清空适用条款以关闭发布前确认', async () => {
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      selectedPolicyAction: string
      loadActionPolicy: () => Promise<void>
      saveActionPolicy: () => Promise<void>
      actionPolicySelectedKeys: string[]
      actionPolicyReason: string
    }
    vm.selectedPolicyAction = 'SECONDHAND_LISTING_PUBLISH'
    api.getAgreementActionPolicy.mockResolvedValueOnce({
      actionKey: 'SECONDHAND_LISTING_PUBLISH', editRevision: 3,
      clauses: [{ docKey: 'USER_AGREEMENT', explicitConsentRequired: true }],
      updatedBy: 'admin-1', updatedAt: '2026-12-04T00:00:00Z',
    })
    await vm.loadActionPolicy()
    expect(vm.actionPolicySelectedKeys).toEqual(['USER_AGREEMENT'])

    vm.actionPolicySelectedKeys = []
    vm.actionPolicyReason = '暂时关闭发布确认'
    api.updateAgreementActionPolicy.mockResolvedValueOnce({
      actionKey: 'SECONDHAND_LISTING_PUBLISH', editRevision: 4,
      clauses: [], updatedBy: 'admin-1', updatedAt: '2026-12-04T00:00:00Z',
    })
    await vm.saveActionPolicy()

    expect(api.updateAgreementActionPolicy).toHaveBeenCalledWith('SECONDHAND_LISTING_PUBLISH', {
      editRevision: 3, clauses: [], reason: '暂时关闭发布确认',
    })
    wrapper.unmount()
  })

  it('预约前复核草稿修订号并显示当前排期，取消只作用于指定排期', async () => {
    api.getAgreement.mockResolvedValue(document_({ status: 'DRAFT', editRevision: 6,
      title: '待生效草稿标题', version: 'v2' }))
    api.scheduleAgreement.mockResolvedValue({ schedule: { status: 'SCHEDULED' } })
    api.cancelAgreementSchedule.mockResolvedValue({ schedule: { status: 'CANCELLED' } })
    promptMock.mockResolvedValue({ value: '撤销排期' })
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      openSchedule: (row: Summary) => Promise<void>
      submitSchedule: () => Promise<void>
      cancelSchedule: () => Promise<void>
      scheduleForm: { effectiveAt: string; reason: string }
      scheduleCurrent: Schemas['AgreementPublicationSchedule'] | null
    }
    const row = summary({ hasDraft: true, draftEditRevision: 6 })
    await vm.openSchedule(row)
    expect(api.getAgreementSchedule).toHaveBeenCalledWith('USER_AGREEMENT', { skipCache: true })
    expect(wrapper.text()).toContain('待生效草稿标题')
    expect(wrapper.text()).toContain('v2')
    expect(wrapper.text()).toContain('6')
    vm.scheduleForm.effectiveAt = '2099-01-01T10:00:00'
    vm.scheduleForm.reason = '学期更新'
    await vm.submitSchedule()
    expect(api.scheduleAgreement).toHaveBeenCalledWith('USER_AGREEMENT', {
      editRevision: 6, effectiveAt: new Date('2099-01-01T10:00:00').toISOString(), reason: '学期更新',
    })
    vm.scheduleCurrent = {
      id: '01a3261d-e000-7000-8000-000000000001', docKey: 'USER_AGREEMENT', draftEditRevision: 6,
      effectiveAt: '2099-01-01T10:00:00Z', status: 'SCHEDULED', scheduledBy: 'admin-1',
      reason: '学期更新', createdAt: '2026-12-04T00:00:00Z',
    }
    await vm.cancelSchedule()
    expect(api.cancelAgreementSchedule).toHaveBeenCalledWith('USER_AGREEMENT',
      '01a3261d-e000-7000-8000-000000000001', { reason: '撤销排期' })
    wrapper.unmount()
  })

  it('历史列表不带正文，点选修订后再请求原文', async () => {
    api.listAgreementRevisions.mockResolvedValue({ items: [{
      revisionId: '018d359e-7825-7000-8000-000000000001',
      title: '旧版', version: 'v1', publishedAt: '2026-10-25T00:00:00Z',
    }], hasMore: false })
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      openHistory: (row: Summary) => void
      openRevision: (row: Schemas['AgreementRevisionSummary']) => Promise<void>
      selectedRevision: Schemas['AgreementRevision'] | null
    }
    vm.openHistory(summary())
    await flushPromises()
    expect(api.listAgreementRevisions).toHaveBeenCalledWith('USER_AGREEMENT', undefined, { skipCache: true })
    expect(api.getAgreementRevision).not.toHaveBeenCalled()
    await vm.openRevision({ revisionId: '018d359e-7825-7000-8000-000000000001',
      title: '旧版', version: 'v1', publishedAt: '2026-10-25T00:00:00Z' })
    expect(api.getAgreementRevision).toHaveBeenCalledWith('USER_AGREEMENT',
      '018d359e-7825-7000-8000-000000000001', { skipCache: true })
    expect(vm.selectedRevision?.content).toBe('<p>旧正文</p>')
    wrapper.unmount()
  })

  it('切换文档时丢弃上一文档尚未返回的历史正文', async () => {
    let resolveOld: ((value: unknown) => void) | undefined
    api.getAgreementRevision.mockReturnValueOnce(new Promise((resolve) => { resolveOld = resolve }))
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      openHistory: (row: Summary) => void
      openRevision: (row: Schemas['AgreementRevisionSummary']) => Promise<void>
      selectedRevision: Schemas['AgreementRevision'] | null
    }
    const row = { revisionId: '018d359e-7825-7000-8000-000000000001',
      title: '旧版', version: 'v1', publishedAt: '2026-10-25T00:00:00Z' }
    vm.openHistory(summary())
    const pending = vm.openRevision(row)
    vm.openHistory(summary({ docKey: 'PRIVACY_POLICY' }))
    resolveOld?.({ ...row, content: '<p>前一个文档</p>' })
    await pending
    expect(vm.selectedRevision).toBeNull()
    wrapper.unmount()
  })

  it('历史版本按游标续页并保留已加载的版本', async () => {
    const first = { revisionId: '018d359e-7825-7000-8000-000000000002',
      title: '新版', version: 'v2', publishedAt: '2026-10-26T00:00:00Z' }
    const second = { ...first, revisionId: '018d359e-7825-7000-8000-000000000001', version: 'v1' }
    api.listAgreementRevisions.mockResolvedValueOnce({ items: [first], nextCursor: first.revisionId, hasMore: true })
      .mockResolvedValueOnce({ items: [second], nextCursor: null, hasMore: false })
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      openHistory: (row: Summary) => void
      loadMoreHistory: () => Promise<void>
      historyRows: Schemas['AgreementRevisionSummary'][]
    }
    vm.openHistory(summary())
    await flushPromises()
    await vm.loadMoreHistory()
    expect(api.listAgreementRevisions).toHaveBeenLastCalledWith('USER_AGREEMENT', first.revisionId,
      { skipCache: true })
    expect(vm.historyRows.map((row) => row.version)).toEqual(['v2', 'v1'])
    wrapper.unmount()
  })

  it('下线文档可将历史原文带入新草稿，必须填写新版本号后才保存', async () => {
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      openHistory: (row: Summary) => void
      prepareRestore: () => Promise<void>
      selectedRevision: Schemas['AgreementRevision'] | null
      form: { title: string; content: string; version: string; reason: string }
      editingRevision: number | null
      editVisible: boolean
    }
    api.getAgreement.mockResolvedValueOnce(document_({ status: 'OFFLINE', editRevision: 7 }))
    vm.openHistory(summary({ status: 'OFFLINE' }))
    vm.selectedRevision = { revisionId: '018d359e-7825-7000-8000-000000000001',
      title: '历史标题', version: 'v1', content: '<p>历史正文</p>',
      publishedAt: '2026-10-25T00:00:00Z' }
    await vm.prepareRestore()
    expect(vm.form).toMatchObject({ title: '历史标题', content: '<p>历史正文</p>', version: '', reason: '' })
    expect(vm.editingRevision).toBe(7)
    expect(vm.editVisible).toBe(true)
    expect(api.updateAgreement).not.toHaveBeenCalled()
    vm.form.version = 'v3'
    vm.form.reason = '恢复经法务复核'
    api.updateAgreement.mockResolvedValueOnce(document_({ status: 'OFFLINE', editRevision: 8 }))
    await (vm as typeof vm & { save: () => Promise<void> }).save()
    expect(api.updateAgreement).toHaveBeenCalledWith('USER_AGREEMENT',
      expect.objectContaining({ content: '<p>历史正文</p>', version: 'v3', editRevision: 7,
        reason: '恢复经法务复核' }))
    wrapper.unmount()
  })

  it('已发布状态可将历史正文预填为下一版草稿，线上正文暂不改变', async () => {
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      openHistory: (row: Summary) => void
      prepareRestore: () => Promise<void>
      selectedRevision: Schemas['AgreementRevision'] | null
      editVisible: boolean
    }
    api.getAgreement.mockResolvedValueOnce(document_({ status: 'PUBLISHED', editRevision: 8 }))
    vm.openHistory(summary({ status: 'OFFLINE' }))
    vm.selectedRevision = { revisionId: '018d359e-7825-7000-8000-000000000001',
      title: '历史标题', version: 'v1', content: '<p>历史正文</p>',
      publishedAt: '2026-10-25T00:00:00Z' }
    await vm.prepareRestore()
    expect(vm.editVisible).toBe(true)
    expect((vm as typeof vm & { form: { content: string; version: string } }).form)
      .toMatchObject({ content: '<p>历史正文</p>', version: '' })
    expect(api.updateAgreement).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('无全局协议写权限时不显示编辑、发布和下线操作', async () => {
    permissionState.canPublish = false
    stubRow = summary({ status: 'DRAFT' })
    const wrapper = await mountPage()
    await flushPromises()
    expect(wrapper.text()).not.toContain('编辑')
    expect(wrapper.text()).not.toContain('发布')
    expect(wrapper.text()).not.toContain('下线')
    expect(wrapper.html()).toContain('data-test="agreements-no-publish-permission"')
    wrapper.unmount()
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
    expect(api.getAgreement).toHaveBeenCalledWith('USER_AGREEMENT', { skipCache: true })
    expect(vm.form.content).toContain('条款正文')
    expect(vm.form.title).toBe('用户协议')
    wrapper.unmount()
  })

  it('首次编辑线上版清空旧版号，继续编辑已有草稿保留草稿版号', async () => {
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      openEdit: (s: Summary) => Promise<void>
      form: { version: string }
    }
    await vm.openEdit(summary({ status: 'PUBLISHED', version: 'v1', hasDraft: false }))
    expect(vm.form.version).toBe('')
    api.getAgreement.mockResolvedValueOnce(document_({ status: 'DRAFT', version: 'v2', editRevision: 2 }))
    await vm.openEdit(summary({ status: 'PUBLISHED', version: 'v1', hasDraft: true }))
    expect(vm.form.version).toBe('v2')
    wrapper.unmount()
  })

  it('发布前发现列表所示草稿已经消失时刷新列表并停止提交', async () => {
    promptMock.mockResolvedValue({ value: '条款生效' })
    api.getAgreement.mockResolvedValueOnce(document_({ status: 'PUBLISHED', editRevision: 5 }))
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as { onPublish: (s: Summary) => Promise<void> }
    await vm.onPublish(summary({ hasDraft: true }))
    expect(api.publishAgreement).not.toHaveBeenCalled()
    expect(api.listAgreements).toHaveBeenCalledTimes(2)
    expect(ElMessage.error).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('发布前草稿被另一管理员改写时拒绝发布新正文', async () => {
    promptMock.mockResolvedValue({ value: '条款生效' })
    api.getAgreement.mockResolvedValueOnce(document_({ status: 'DRAFT', editRevision: 7, version: 'v3' }))
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as { onPublish: (s: Summary) => Promise<void> }
    await vm.onPublish(summary({ hasDraft: true, draftEditRevision: 6 }))
    expect(api.publishAgreement).not.toHaveBeenCalled()
    expect(api.listAgreements).toHaveBeenCalledTimes(2)
    expect(ElMessage.error).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('save 走 update 且理由随行；成功后刷新列表', async () => {
    api.updateAgreement.mockResolvedValue(document_({ status: 'DRAFT', version: 'v3' }))
    api.getAgreement.mockResolvedValueOnce(document_({ status: 'DRAFT' }))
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
      expect.objectContaining({ reason: '年度条款更新', editRevision: 0 }))
    expect(ElMessage.success).toHaveBeenCalled()
    expect(api.listAgreements).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('平台管理员可创建由服务端分配 docKey 的规则文章草稿', async () => {
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      openCreate: () => void
      form: { title: string; content: string; version: string; reason: string }
      editingDocKey: string
      save: () => Promise<void>
    }
    vm.openCreate()
    expect(vm.editingDocKey).toBe('')
    vm.form.title = '校园闲置交易规则'
    vm.form.content = '<p>交易规则正文</p>'
    vm.form.version = 'v1.0'
    vm.form.reason = '新增平台规则'
    await vm.save()
    expect(api.createAgreement).toHaveBeenCalledWith({
      title: '校园闲置交易规则', content: '<p>交易规则正文</p>', version: 'v1.0', reason: '新增平台规则',
    })
    expect(api.updateAgreement).not.toHaveBeenCalled()
    expect(api.listAgreements).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('编辑草稿时同时提交变更后的目录属性', async () => {
    const directory = { summary: '旧摘要', category: '校园规则', displayOrder: 1000, pinned: false, listed: true }
    api.getAgreement.mockResolvedValueOnce(document_({ status: 'DRAFT', directory }))
    api.updateAgreement.mockResolvedValueOnce(document_({ status: 'DRAFT' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      openEdit: (row: Summary) => Promise<void>
      form: { reason: string; directory: typeof directory }
      save: () => Promise<void>
    }
    await vm.openEdit(summary({ status: 'DRAFT' }))
    expect(vm.form.directory).toEqual(directory)
    vm.form.directory = { summary: ' 新摘要 ', category: '校园交易', displayOrder: 10, pinned: true, listed: false }
    vm.form.reason = '调整目录信息'
    await vm.save()
    expect(api.updateAgreement).toHaveBeenCalledWith('USER_AGREEMENT', expect.objectContaining({
      directory: { summary: '新摘要', category: '校园交易', displayOrder: 10, pinned: true, listed: false },
    }))
    wrapper.unmount()
  })

  it('详情缺少行修订号时拒绝保存并保留当前编辑弹窗', async () => {
    api.getAgreement.mockResolvedValueOnce({ ...document_({ status: 'DRAFT' }), editRevision: undefined })
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      openEdit: (s: Summary) => Promise<void>
      form: { reason: string }
      save: () => Promise<void>
      editVisible: boolean
    }
    await vm.openEdit(summary({ status: 'DRAFT' }))
    vm.form.reason = '年度条款更新'
    await vm.save()
    expect(api.updateAgreement).not.toHaveBeenCalled()
    expect(ElMessage.error).toHaveBeenCalled()
    expect(vm.editVisible).toBe(true)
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
    expect(api.publishAgreement).toHaveBeenCalledWith('USER_AGREEMENT', { reason: '条款生效', editRevision: 0 })
    wrapper.unmount()
  })

  it('线上草稿发布使用草稿修订号，旧版仍可单独下线', async () => {
    api.getAgreement.mockResolvedValue(document_({ status: 'DRAFT', version: 'v2', editRevision: 6 }))
    api.publishAgreement.mockResolvedValue(document_({ status: 'PUBLISHED', version: 'v2' }))
    promptMock.mockResolvedValue({ value: '新版已复核' })
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as { onPublish: (s: Summary) => Promise<void> }
    await vm.onPublish(summary({ status: 'PUBLISHED', editRevision: 5, hasDraft: true, draftEditRevision: 6 }))
    expect(api.getAgreement).toHaveBeenCalledWith('USER_AGREEMENT', { skipCache: true })
    expect(String(promptMock.mock.calls[0]?.[0])).toContain('v2')
    expect(api.publishAgreement).toHaveBeenCalledWith('USER_AGREEMENT',
      { reason: '新版已复核', editRevision: 6 })
    wrapper.unmount()
  })

  it('下线时只列出其他已发布文章并提交选中的替代文档', async () => {
    api.offlineAgreement.mockResolvedValue(document_({ status: 'OFFLINE' }))
    const wrapper = await mountPage()
    await flushPromises()
    api.listAgreements.mockResolvedValueOnce({ items: [
      summary({ status: 'PUBLISHED' }),
      summary({ docKey: 'TRADING_RULES', title: '教材规则', status: 'PUBLISHED', directory: {
        summary: '', category: '', displayOrder: 1000, pinned: false, listed: false,
      } }),
      summary({ docKey: 'DISPUTE_RULES', status: 'DRAFT' }),
    ], hasMore: false })
    const vm = wrapper.vm as unknown as {
      onOffline: (s: Summary) => Promise<void>; submitOffline: () => Promise<void>
      offlineOptions: Summary[]; offlineReason: string; offlineReplacement: string
    }
    await vm.onOffline(summary({ status: 'PUBLISHED' }))
    expect(vm.offlineOptions.map(item => item.docKey)).toEqual(['TRADING_RULES'])
    vm.offlineReason = '旧版下线'
    vm.offlineReplacement = 'TRADING_RULES'
    await vm.submitOffline()
    expect(api.offlineAgreement).toHaveBeenCalledWith('USER_AGREEMENT',
      { reason: '旧版下线', editRevision: 0, replacementDocKey: 'TRADING_RULES' })
    wrapper.unmount()
  })

  it('下线时继续扫描空的影响分页，失败时可重试并显示装修链接', async () => {
    const wrapper = await mountPage()
    await flushPromises()
    api.listAgreementPageReferences
      .mockResolvedValueOnce({ items: [], nextCursor: 'scheme-20', hasMore: true })
      .mockRejectedValueOnce(new Error('network'))
      .mockResolvedValueOnce({ items: [{
        pageId: 'page-25', slug: 'trade-home', pageKey: 'secondhand', name: '交易首页', revision: 4,
        actionIds: ['open-rule'],
      }], hasMore: false })
    const vm = wrapper.vm as unknown as {
      onOffline: (row: Summary) => Promise<void>
      loadOfflineReferences: () => Promise<void>
      offlineReferencesCursor?: string
      offlineReferencesError: boolean
    }
    await vm.onOffline(summary({ docKey: 'TRADING_RULES' }))
    expect(vm.offlineReferencesCursor).toBe('scheme-20')
    await vm.loadOfflineReferences()
    expect(vm.offlineReferencesError).toBe(true)
    await vm.loadOfflineReferences()
    expect(vm.offlineReferencesError).toBe(false)
    expect(vm.offlineReferencesCursor).toBeUndefined()
    expect(api.listAgreementPageReferences).toHaveBeenNthCalledWith(2, 'TRADING_RULES', 'scheme-20')
    expect(api.listAgreementPageReferences).toHaveBeenNthCalledWith(3, 'TRADING_RULES', 'scheme-20')
    expect(wrapper.get('[data-page-id="page-25"]').text()).toBe('交易首页')
    expect(wrapper.text()).toContain('open-rule')
    wrapper.unmount()
  })

  it('发布和下线携带列表所见修订号，避免过期确认操作改变新正文', async () => {
    api.publishAgreement.mockResolvedValue(document_({ status: 'PUBLISHED' }))
    api.offlineAgreement.mockResolvedValue(document_({ status: 'OFFLINE' }))
    promptMock.mockResolvedValue({ value: '版本复核完成' })
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      onPublish: (s: Summary) => Promise<void>
      onOffline: (s: Summary) => Promise<void>
      submitOffline: () => Promise<void>
      offlineReason: string
    }
    await vm.onPublish(Object.assign(summary({ status: 'DRAFT' }), { editRevision: 4 }))
    await vm.onOffline(Object.assign(summary({ status: 'PUBLISHED' }), { editRevision: 5 }))
    vm.offlineReason = '版本复核完成'
    await vm.submitOffline()
    expect(api.publishAgreement).toHaveBeenCalledWith('USER_AGREEMENT',
      { reason: '版本复核完成', editRevision: 4 })
    expect(api.offlineAgreement).toHaveBeenCalledWith('USER_AGREEMENT',
      { reason: '版本复核完成', editRevision: 5 })
    wrapper.unmount()
  })

  it('发布理由 prompt 的校验钉住 2-200：200 字放行、201 字拦住、1 字拦住', async () => {
    const wrapper = await mountPage()
    await flushPromises()
    promptMock.mockResolvedValue({ value: 'x' })
    const vm = wrapper.vm as unknown as { onPublish: (s: Summary) => Promise<void> }
    await vm.onPublish(summary({ status: 'DRAFT' }))
    const options = promptMock.mock.calls.at(-1)?.[2] as {
      inputValidator: (input: string) => boolean | string
    }
    expect(typeof options.inputValidator).toBe('function')
    expect(options.inputValidator('ab')).toBe(true)
    expect(options.inputValidator('条'.repeat(200))).toBe(true)
    expect(options.inputValidator('条'.repeat(201)), '契约上限 200，超长必须被 validator 拦下').not.toBe(true)
    expect(options.inputValidator('a')).not.toBe(true)
    wrapper.unmount()
  })

  it('openEdit 慢响应赛跑：改点另一行后，先前那行的详情不回填当前弹窗', async () => {
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      openEdit: (s: Summary) => Promise<void>
      form: { title: string; content: string; version: string }
      editingDocKey: string
    }
    let resolveFirst: (value: Document_) => void = () => undefined
    api.getAgreement.mockImplementationOnce(
      () => new Promise<Document_>((resolve) => { resolveFirst = resolve }))
    const first = vm.openEdit(summary({ docKey: 'USER_AGREEMENT', title: '用户协议' }))
    // 第一条详情未回来就改点第二行：弹窗已归属 PRIVACY_POLICY
    api.getAgreement.mockResolvedValueOnce(
      document_({ docKey: 'PRIVACY_POLICY', title: '隐私政策', content: '<p>隐私正文</p>' }))
    const second = vm.openEdit(summary({ docKey: 'PRIVACY_POLICY', title: '隐私政策' }))
    await flushPromises()
    resolveFirst(document_({ content: '<p>过期的用户协议正文</p>' }))
    await Promise.all([first, second])
    await flushPromises()
    expect(vm.editingDocKey).toBe('PRIVACY_POLICY')
    expect(vm.form.content).toBe('<p>隐私正文</p>')
    expect(vm.form.content).not.toContain('过期的用户协议正文')
    wrapper.unmount()
  })

  it('发布在途时 acting 锁生效：重入直接返回，不叠发 prompt/请求；完成后恢复', async () => {
    let resolvePublish: (value: Document_) => void = () => undefined
    api.publishAgreement.mockImplementationOnce(
      () => new Promise<Document_>((resolve) => { resolvePublish = resolve }))
    promptMock.mockResolvedValue({ value: '条款生效' })
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      acting: boolean
      onPublish: (s: Summary) => Promise<void>
    }
    const pending = vm.onPublish(summary({ status: 'DRAFT' }))
    await flushPromises()
    expect(vm.acting).toBe(true)
    await vm.onPublish(summary({ status: 'DRAFT' })) // 在途重入：直接 return
    expect(promptMock).toHaveBeenCalledTimes(1)
    expect(api.publishAgreement).toHaveBeenCalledTimes(1)
    resolvePublish(document_({ status: 'PUBLISHED' }))
    await pending
    await flushPromises()
    expect(vm.acting).toBe(false)
    expect(ElMessage.success).toHaveBeenCalled()
    wrapper.unmount()
  })
})
