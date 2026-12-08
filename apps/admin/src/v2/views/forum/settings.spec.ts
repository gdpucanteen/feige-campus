/**
 * 论坛设置中心用例（论坛执行计划 B5）。
 *
 * 钉子：
 *  - 读取：getForumSettings 拉全量键，draft 按 ALL_KEYS 初始化（服务端新键不炸）；
 *  - 保存：理由 <2 字不发请求；dirty 检查只提交变更键；成功后版本/视图刷新；
 *  - 冲突：409 走 describeActionFailure 展示服务端文案。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { defineComponent, h, ref, watch } from 'vue'
import { createGlobalConfig } from '@/test/mount-helper'
import { V2ApiError } from '../../api/client'
import type { AdminForumSettings } from '../../api/admin'

const ID_VERSION = 3

const mockAdminApi = {
  getForumSettings: vi.fn(),
  updateForumSettings: vi.fn(),
  getForumSettingChanges: vi.fn(),
}
vi.mock('../../api/admin', () => mockAdminApi)

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage }))

function settingsBody(): AdminForumSettings {
  return {
    values: {
      'social.commentPageSize': 20,
      'social.replyPageSize': 10,
      'social.reportFoldThreshold': 5,
      'social.revokeWindowMinutes': 2,
      'social.undeliveredFlushBatch': 50,
      'social.maxFoldersPerUser': 20,
      'content.defaultPageSize': 20,
      'content.maxPageSize': 50,
      'content.cacheTtlMinutes': 5,
      'content.listCacheTtlMinutes': 2,
      'content.searchExcerptCodePoints': 120,
      'content.defaultShareTtlDays': 7,
      'content.commentPageSize': 20,
    },
    version: ID_VERSION,
    updatedAt: '2026-10-02T08:00:00Z',
  }
}

async function mountPage() {
  const mod = await import('./settings.vue')
  const wrapper = mount(mod.default, createGlobalConfig())
  await flushPromises()
  return wrapper
}

type Change = { id: string; actorId: string; actorRole?: string; reason: string; before: string; after: string; occurredAt: string }

type PageVm = {
  values: Record<string, number> | null
  draft: Record<string, number>
  version: number
  reason: string
  dirty: boolean
  load: () => Promise<void>
  save: () => Promise<void>
  openHistory: () => Promise<void>
  loadHistory: (append: boolean) => Promise<void>
  historyItems: Change[]
  historyHasMore: boolean
  profileMenuDesignerOpen: boolean
  historyCursor: string | null
}

describe('v2 论坛设置中心', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockAdminApi.getForumSettings.mockResolvedValue(settingsBody())
  })

  it('读取：全量键进 draft，版本与视图就位', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    expect(vm.version).toBe(ID_VERSION)
    expect(vm.values?.['social.reportFoldThreshold']).toBe(5)
    expect(vm.draft['social.reportFoldThreshold']).toBe(5)
    expect(vm.draft['content.commentPageSize']).toBe(20)
    wrapper.unmount()
  })

  it('允许匿名发布（匿名功能 D11）：注册表未下发该键时按默认开（1）展示、不算脏；关掉它才进 overrides 提交', async () => {
    const wrapper = await mountPage()
    // settingsBody() 不含 content.anonymousPostingEnabled：服务端注册表（WP-B4）落地前的形状
    const vm = wrapper.vm as unknown as PageVm & { binaryDraft: Record<string, boolean> }
    expect(vm.binaryDraft['content.anonymousPostingEnabled']).toBe(true)

    vm.reason = '关闭本校匿名发布'
    vm.binaryDraft['content.anonymousPostingEnabled'] = false
    mockAdminApi.updateForumSettings.mockResolvedValue({
      ...settingsBody(),
      values: { ...settingsBody().values, 'content.anonymousPostingEnabled': 0 },
      version: ID_VERSION + 1,
    })
    await vm.save()
    await flushPromises()
    expect(mockAdminApi.updateForumSettings).toHaveBeenCalledWith({
      expectedVersion: ID_VERSION,
      reason: '关闭本校匿名发布',
      overrides: { 'content.anonymousPostingEnabled': 0 },
    })
    expect(vm.binaryDraft['content.anonymousPostingEnabled']).toBe(false)
    wrapper.unmount()
  })

  it('保存：理由 <2 字不发请求；只提交变更键，成功后版本刷新', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.reason = ' '
    vm.draft['social.reportFoldThreshold'] = 6
    await vm.save()
    expect(mockAdminApi.updateForumSettings).not.toHaveBeenCalled()

    vm.reason = '开学季提高折叠阈值'
    mockAdminApi.updateForumSettings.mockResolvedValue({
      ...settingsBody(),
      values: { ...settingsBody().values, 'social.reportFoldThreshold': 6 },
      version: ID_VERSION + 1,
    })
    await vm.save()
    await flushPromises()
    expect(mockAdminApi.updateForumSettings).toHaveBeenCalledWith(
      { expectedVersion: ID_VERSION, reason: '开学季提高折叠阈值', overrides: { 'social.reportFoldThreshold': 6 } },
    )
    expect(vm.version).toBe(ID_VERSION + 1)
    wrapper.unmount()
  })

  it('无变更保存：提示且不发请求', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.reason = '没有实际改动'
    await vm.save()
    expect(mockAdminApi.updateForumSettings).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('数字框被清空（null）不算改动、也不进 overrides：min>=1 的键不再把 0 当合法值发给服务端', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm & { draft: Record<string, number | null> }
    // 模拟 el-input-number 清空：v-model 收到 null。social.replyPageSize 注册表 min=1、现值 10，
    // Number(null)=0 会造成"改成了 0"的假 dirty → 一保存就 400。
    vm.draft['social.replyPageSize'] = null
    expect(vm.dirty).toBe(false)

    vm.reason = '只调折叠阈值'
    await vm.save()
    expect(mockAdminApi.updateForumSettings).not.toHaveBeenCalled() // 只清空 = 无变更，不发请求

    vm.draft['social.reportFoldThreshold'] = 6
    expect(vm.dirty).toBe(true)
    mockAdminApi.updateForumSettings.mockResolvedValue({
      ...settingsBody(),
      values: { ...settingsBody().values, 'social.reportFoldThreshold': 6 },
      version: ID_VERSION + 1,
    })
    await vm.save()
    await flushPromises()
    expect(mockAdminApi.updateForumSettings).toHaveBeenCalledWith({
      expectedVersion: ID_VERSION,
      reason: '只调折叠阈值',
      overrides: { 'social.reportFoldThreshold': 6 }, // 被清空的 replyPageSize 必须缺席
    })
    wrapper.unmount()
  })

  it('变更记录时间戳走共享 formatRfc3339（YYYY-MM-DD HH:mm），不再各自 toLocaleString', async () => {
    // 通用 ElTable stub 渲染的是固定假行（occurredAt 为空串），格式化结果上不了屏；
    // 这条用例换成"表把 data 行写进共享 ref、列按行渲染"的一对透传 stub，
    // 让真实行走进列作用域插槽（不依赖 provide/inject：插槽内容的注入上下文归声明方所有）。
    const stubRows = ref<unknown[]>([])
    const TableWithData = defineComponent({
      props: ['data'],
      setup(props) {
        watch(() => props.data, (value) => { stubRows.value = Array.isArray(value) ? value : [] }, { immediate: true })
        return {}
      },
      template: '<div class="el-table"><slot /></div>',
    })
    const ColumnWithRows = defineComponent({
      setup(_, { slots }) {
        return () => stubRows.value.map((row, index) => h('div', { class: 'el-table-column' }, slots.default?.({ row, index })))
      },
    })
    mockAdminApi.getForumSettingChanges.mockResolvedValueOnce({
      items: [{
        id: 'c-fmt', actorId: 'actor-1', reason: '格式钉子',
        before: 'a=1', after: 'a=2', occurredAt: '2026-11-10T04:05:00Z',
      }],
      nextCursor: null, hasMore: false,
    })
    const mod = await import('./settings.vue')
    const wrapper = mount(mod.default, createGlobalConfig({ stubs: { ElTable: TableWithData, ElTableColumn: ColumnWithRows } }))
    await flushPromises()
    const vm = wrapper.vm as unknown as PageVm
    await vm.openHistory()
    await flushPromises()
    const text = wrapper.text()
    const at = new Date('2026-11-10T04:05:00Z')
    const pad = (n: number) => String(n).padStart(2, '0')
    const expected = `${at.getFullYear()}-${pad(at.getMonth() + 1)}-${pad(at.getDate())} ${pad(at.getHours())}:${pad(at.getMinutes())}`
    expect(text).toContain(expected)
    expect(text).not.toContain('2026-11-10T04:05:00Z') // 解析失败才原样回退；正常路径必须已格式化
    wrapper.unmount()
  })

  it('表态档位：字符串键读入草稿；收窄档位时按 CSV + 主档两次写回（原写入口只吃整数，改不动）', async () => {
    mockAdminApi.getForumSettings.mockResolvedValue({
      ...settingsBody(),
      values: {
        ...settingsBody().values,
        'reaction.publicKinds': 'LIKE,AGREE,INSIGHTFUL,FUNNY,SAD',
        'reaction.primaryKind': 'LIKE',
      },
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm & {
      publicKindsDraft: string[]
      primaryKindDraft: string
      dirty: boolean
    }
    expect(vm.publicKindsDraft).toEqual(['LIKE', 'AGREE', 'INSIGHTFUL', 'FUNNY', 'SAD'])
    expect(vm.primaryKindDraft).toBe('LIKE')
    expect(vm.dirty).toBe(false)

    // 运营只保留「赞 / 认同」，主按钮切到「认同」
    vm.publicKindsDraft = ['LIKE', 'AGREE']
    vm.primaryKindDraft = 'AGREE'
    expect(vm.dirty).toBe(true)
    vm.reason = '精简表态面板'
    mockAdminApi.updateForumSettings.mockResolvedValue({
      ...settingsBody(),
      values: {
        ...settingsBody().values,
        'reaction.publicKinds': 'LIKE,AGREE',
        'reaction.primaryKind': 'AGREE',
      },
      version: ID_VERSION + 1,
    })
    await vm.save()
    await flushPromises()
    expect(mockAdminApi.updateForumSettings).toHaveBeenCalledWith({
      expectedVersion: ID_VERSION,
      reason: '精简表态面板',
      overrides: { 'reaction.publicKinds': 'LIKE,AGREE', 'reaction.primaryKind': 'AGREE' },
    })
    expect(vm.version).toBe(ID_VERSION + 1)
    wrapper.unmount()
  })

  it('表态档位：一档不剩时本地拦住（服务端也会 400，没必要发请求）', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm & { publicKindsDraft: string[] }
    vm.publicKindsDraft = []
    vm.reason = '清空档位'
    await vm.save()
    expect(mockAdminApi.updateForumSettings).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('至少'))
    wrapper.unmount()
  })

  it('表态档位：主档不在可见集合内时本地拦住（否则 tap 主按钮点了没反应）', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm & { publicKindsDraft: string[]; primaryKindDraft: string }
    vm.publicKindsDraft = ['LIKE', 'AGREE']
    vm.primaryKindDraft = 'SAD'
    vm.reason = '改主档'
    await vm.save()
    expect(mockAdminApi.updateForumSettings).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('乐观锁冲突：409 后刷新基线（保留草稿）并提示重试', async () => {
    mockAdminApi.updateForumSettings.mockRejectedValue(new V2ApiError({
      code: 'CONFLICT', number: 10_005, httpStatus:  409,
      message: '并发保存冲突', traceId: 't', retryable: false, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.reason = '调整阈值'
    vm.draft['social.reportFoldThreshold'] = 8
    await vm.save()
    await flushPromises()
    // 基线刷新：mount 一次 + 冲突刷新一次；草稿保留（8 仍是待提交值）
    expect(mockAdminApi.getForumSettings).toHaveBeenCalledTimes(2)
    expect(mockElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('基线已刷新'))
    expect(vm.draft['social.reportFoldThreshold']).toBe(8)
    wrapper.unmount()
  })

  it('变更记录：抽屉打开即拉第一页；“加载更多”沿游标追加而不是覆盖（W2-T-P1-001）', async () => {
    const first: Change = {
      id: 'c-1', actorId: 'actor-1', actorRole: 'PLATFORM_ADMIN', reason: '调整评论页大小',
      before: 'social.commentPageSize=20', after: 'social.commentPageSize=30;version=4',
      occurredAt: '2026-11-10T04:00:00Z',
    }
    const second: Change = { ...first, id: 'c-2', actorId: 'actor-2', reason: '回滚阈值' }
    mockAdminApi.getForumSettingChanges.mockResolvedValueOnce({ items: [first], nextCursor: 'cur-1', hasMore: true })
      .mockResolvedValueOnce({ items: [second], nextCursor: null, hasMore: false })

    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    await vm.openHistory()
    await flushPromises()
    expect(mockAdminApi.getForumSettingChanges).toHaveBeenCalledWith({ cursor: undefined, limit: 20 })
    expect(vm.historyItems).toHaveLength(1)
    expect(vm.historyHasMore).toBe(true)

    await vm.loadHistory(true)
    await flushPromises()
    expect(mockAdminApi.getForumSettingChanges).toHaveBeenLastCalledWith({ cursor: 'cur-1', limit: 20 })
    expect(vm.historyItems.map((item) => item.id)).toEqual(['c-1', 'c-2'])
    expect(vm.historyHasMore).toBe(false)
    wrapper.unmount()
  })

  it('变更记录：读取失败上屏原话，不把半页当完整历史', async () => {
    mockAdminApi.getForumSettingChanges.mockRejectedValue(new V2ApiError({
      code: 'INTERNAL_ERROR', number: 10_000, httpStatus: 500,
      message: '审计查询不可用', traceId: 't', retryable: true, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    await vm.openHistory()
    await flushPromises()
    expect(vm.historyItems).toEqual([])
    expect(mockElMessage.error).toHaveBeenCalledWith(expect.stringContaining('审计查询不可用'))
    wrapper.unmount()
  })
})

/**
 * 2026-11-22：通知中心类目入口版式（notifications.layoutMode）。
 * 注册表未下发该键时按默认宫格 1 展示、不算脏；选中别的档才进 overrides。
 */
describe('通知中心版式设置', () => {
  it('默认宫格、不误报脏；切到 2×4 卡片只提交这一枚键', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    expect(vm.draft['notifications.layoutMode']).toBe(1)
    expect(vm.dirty).toBe(false)

    vm.reason = '通知页换横向卡片'
    vm.draft['notifications.layoutMode'] = 2
    mockAdminApi.updateForumSettings.mockResolvedValue({
      ...settingsBody(),
      values: { ...settingsBody().values, 'notifications.layoutMode': 2 },
      version: ID_VERSION + 1,
    })
    await vm.save()
    await flushPromises()
    expect(mockAdminApi.updateForumSettings).toHaveBeenCalledWith({
      expectedVersion: ID_VERSION,
      reason: '通知页换横向卡片',
      overrides: { 'notifications.layoutMode': 2 },
    })
    expect(vm.draft['notifications.layoutMode']).toBe(2)
    wrapper.unmount()
  })
})

describe('个人中心入口版式设置', () => {
  it('默认分组宫格、不误报脏；切到 2 列横卡只提交 profile.menuLayout', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    expect(vm.draft['profile.menuLayout']).toBe(1)
    expect(vm.dirty).toBe(false)

    vm.reason = '我的页入口改横卡'
    vm.draft['profile.menuLayout'] = 2
    mockAdminApi.updateForumSettings.mockResolvedValue({
      ...settingsBody(),
      values: { ...settingsBody().values, 'profile.menuLayout': 2 },
      version: ID_VERSION + 1,
    })
    await vm.save()
    await flushPromises()
    expect(mockAdminApi.updateForumSettings).toHaveBeenCalledWith({
      expectedVersion: ID_VERSION,
      reason: '我的页入口改横卡',
      overrides: { 'profile.menuLayout': 2 },
    })
    expect(vm.draft['profile.menuLayout']).toBe(2)
    wrapper.unmount()
  })

  it('设置中心与低代码编辑器共用入口编排：按钮可打开、状态可驱动', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    const openButton = wrapper.find('[data-test="open-profile-menu-designer"]')
    expect(openButton.exists()).toBe(true)
    await openButton.trigger('click')
    expect(vm.profileMenuDesignerOpen).toBe(true)
    wrapper.unmount()
  })
})
