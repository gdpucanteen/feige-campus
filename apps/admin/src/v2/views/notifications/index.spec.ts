/**
 * 管理端平台通知收件箱页用例。
 *
 * <b>为什么本规格自带表格 stub</b>：`src/test/mount-helper.ts` 的通用 ElTable/ElTableColumn stub
 * 渲染的是一行**合成数据**（字段取各页列插槽的并集），完全忽略页面传进去的 `data`。
 * 于是"表格里能看到这条标题""route 没有外露"这类 DOM 断言在它上面恒真——那是假绿。
 * 这里把两个 stub 换成真按 `props.data` 逐行求值列插槽的实现，并让 ElButton 绑上 `disabled`
 * （通用 stub 连 disabled 都不透传，"已读行的按钮不可点"就没有可判之处）。
 * 只改本规格的 stub，不动全局那份（另外 90+ 个文件按那份的语义写）。
 *
 * 钉住这页容易被糊过去的七件事：
 *   1. 首屏不带游标、`limit=20`，在途时画加载态而不是空表；
 *   2. 未读角标取的是**信封里的 unreadCount**（不是已加载行数），信封没带时保留上一次读数；
 *   3. category / unreadOnly 是服务端筛选：改条件自己重拉一页、条件写进查询串，页面不出现本地筛选说明；
 *   4. 加载更多带 nextCursor 并追加；
 *   5. 单条标记已读打到那条自己的端点，已读行的按钮 disabled；
 *   6. 「全部标记已读」先确认：取消 ⇒ 一个请求都不发；确认 ⇒ 按 markedCount 如实回报；
 *      失败 ⇒ 只说失败，绝不补一句"已标记"；
 *   7. 词表外的类目原样回显（不兜底成"系统"），行的 route 不在控制台外露成死链。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { defineComponent, h, inject, provide, type PropType } from 'vue'
import { createGlobalConfig } from '@/test/mount-helper'

const { inboxApi, elMessage, elMessageBox } = vi.hoisted(() => ({
  inboxApi: {
    listPlatformNotifications: vi.fn(),
    markPlatformNotificationRead: vi.fn(),
    markAllPlatformNotificationsRead: vi.fn(),
    PLATFORM_NOTIFICATION_CATEGORIES: ['TRADE', 'SYSTEM', 'VERIFICATION', 'REMINDER'],
  },
  elMessage: { success: vi.fn(), error: vi.fn() },
  elMessageBox: { confirm: vi.fn() },
}))

vi.mock('@/v2/api/platformNotifications', () => inboxApi)
vi.mock('element-plus', () => ({ ElMessage: elMessage, ElMessageBox: elMessageBox }))
vi.mock('../shared/errors', () => ({
  describeActionFailure: (cause: unknown) => `失败:${String(cause)}`,
  describeLoadFailure: (cause: unknown) => `加载失败:${String(cause)}`,
}))

const ROWS = Symbol('inbox-rows')

/** 真按 data 逐行渲染：列插槽拿到的是页面自己传进去的那一行，而不是合成行。 */
const TableStub = defineComponent({
  name: 'ElTable',
  props: { data: { type: Array as PropType<unknown[]>, default: () => [] } },
  setup(props, { slots }) {
    provide(ROWS, () => props.data)
    return () => h('div', { class: 'el-table' }, slots.default?.())
  },
})

const ColumnStub = defineComponent({
  name: 'ElTableColumn',
  setup(_props, { slots }) {
    const rows = inject(ROWS, () => [] as unknown[])
    return () => h('div', { class: 'el-table-column' }, rows().map((row, index) => slots.default?.({ row, index })))
  },
})

interface NotificationRow {
  id: string
  category: string
  title: string
  read: boolean
  createdAt: string
  snippet?: string
  route?: string
}

interface PageVm {
  list: {
    rows: { value: NotificationRow[] }
    loaded: { value: NotificationRow[] }
    localNote: { value: string }
    phase: { value: string }
    errorText: { value: string }
    busy: { value: boolean }
    hasMore: { value: boolean }
    reload: () => Promise<void>
    loadMore: () => Promise<void>
  }
  category: string
  unreadOnly: boolean
  unreadCount: number | null
  markOneRead: (row: NotificationRow) => Promise<void>
  markAllRead: () => Promise<void>
  categoryText: (value: string | undefined) => string
  orNotIssued: (value: string | undefined) => string
}

function row(overrides: Partial<NotificationRow> = {}): NotificationRow {
  return {
    id: '01970000-0000-7000-8000-000000000001',
    category: 'SYSTEM',
    title: '检测到异常登录尝试',
    read: false,
    createdAt: '2026-11-02T03:00:00Z',
    ...overrides,
  }
}

function envelope(items: NotificationRow[], overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return { items, nextCursor: null, hasMore: false, unreadCount: 12, ...overrides }
}

/** ElButton 用 render + 原生 onClick 触发组件自身的 click 事件，模板里的 @click 才收得到。 */
const ClickableButton = defineComponent({
  name: 'ElButton',
  props: { disabled: { type: Boolean, default: false } },
  emits: ['click'],
  setup(props, { slots, emit }) {
    return () => h('button', {
      disabled: props.disabled,
      onClick: () => emit('click'),
    }, slots.default?.())
  },
})

function globalConfig() {
  return createGlobalConfig({ stubs: { ElTable: TableStub, ElTableColumn: ColumnStub, ElButton: ClickableButton } })
}

async function mountPage(): Promise<ReturnType<typeof mount>> {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, globalConfig())
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.clearAllMocks()
  inboxApi.listPlatformNotifications.mockResolvedValue(envelope([row()]))
  elMessageBox.confirm.mockResolvedValue(undefined)
})

describe('v2 管理端平台通知收件箱', () => {
  it('挂载即拉首屏：不带游标、limit=20，未读角标用信封里的 unreadCount', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm

    expect(inboxApi.listPlatformNotifications).toHaveBeenCalledWith(
      { category: undefined, unreadOnly: false, limit: 20 })
    expect(vm.list.rows.value).toHaveLength(1)
    expect(vm.unreadCount).toBe(12)
    expect(wrapper.text()).toContain('未读 12 条')
    // 真数据进表：标题来自页面传进去的那一行，而不是合成行
    expect(wrapper.text()).toContain('检测到异常登录尝试')
    wrapper.unmount()
  })

  it('首屏在途时画加载态（不是先画一张空表）', async () => {
    let release: ((value: Record<string, unknown>) => void) | undefined
    inboxApi.listPlatformNotifications.mockImplementationOnce(
      () => new Promise((resolve) => { release = resolve }))
    const mod = await import('./index.vue')
    const wrapper = mount(mod.default, globalConfig())
    await flushPromises()

    expect(wrapper.text()).toContain('加载中…')
    expect(wrapper.text()).not.toContain('检测到异常登录尝试')

    release?.(envelope([row()]))
    await flushPromises()
    expect(wrapper.text()).toContain('检测到异常登录尝试')
    wrapper.unmount()
  })

  it('类目与未读是服务端筛选：改一次条件就自己重拉一页，条件写进查询串且不出现本地筛选说明', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    inboxApi.listPlatformNotifications.mockClear()

    // 不手动调 reload()：下拉/勾选自己必须打得出一发请求，否则它只是一件没消费端的摆设
    // （useCursorList 只在发请求时读 filter() 快照，页面不 watch 就得等管理员点「刷新」）。
    vm.category = 'TRADE'
    vm.unreadOnly = true
    await flushPromises()

    expect(inboxApi.listPlatformNotifications).toHaveBeenCalledTimes(1)
    expect(inboxApi.listPlatformNotifications).toHaveBeenCalledWith(
      { category: 'TRADE', unreadOnly: true, limit: 20 })
    expect(vm.list.localNote.value).toBe('')

    // 回到"全部类目"时上送的是不带 category，而不是空串（空串会被服务端 400 拒掉）
    inboxApi.listPlatformNotifications.mockClear()
    vm.category = ''
    await flushPromises()
    expect(inboxApi.listPlatformNotifications).toHaveBeenCalledWith(
      { category: undefined, unreadOnly: true, limit: 20 })

    // 单独动勾选框也要自己打得出一发：只 watch category 的实现在这一步会漏
    inboxApi.listPlatformNotifications.mockClear()
    vm.unreadOnly = false
    await flushPromises()
    expect(inboxApi.listPlatformNotifications).toHaveBeenCalledTimes(1)
    expect(inboxApi.listPlatformNotifications).toHaveBeenCalledWith(
      { category: undefined, unreadOnly: false, limit: 20 })
    wrapper.unmount()
  })

  it('加载更多：带服务端返回的 nextCursor 并追加行', async () => {
    inboxApi.listPlatformNotifications
      .mockResolvedValueOnce(envelope([row()], { nextCursor: 'cur-2', hasMore: true }))
      .mockResolvedValueOnce(envelope([row({ id: '01970000-0000-7000-8000-000000000002', title: '审批已通过' })]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm

    await vm.list.loadMore()
    await flushPromises()

    expect(inboxApi.listPlatformNotifications).toHaveBeenLastCalledWith(
      { category: undefined, unreadOnly: false, limit: 20, cursor: 'cur-2' })
    expect(vm.list.rows.value.map((item) => item.title)).toEqual(['检测到异常登录尝试', '审批已通过'])
    wrapper.unmount()
  })

  it('摘要没有事实源的行如实显示未下发，不拿空串冒充"正文为空"', async () => {
    inboxApi.listPlatformNotifications.mockResolvedValue(
      envelope([row({ snippet: '订单已退款' }), row({ id: '01970000-0000-7000-8000-000000000002' })]))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm

    expect(vm.orNotIssued(undefined)).toBe('未下发')
    expect(vm.orNotIssued('正文摘要')).toBe('正文摘要')
    // 同一张表里两行各有其值：有摘要的行显示摘要，没有的行显示"未下发"——
    // 只有列插槽真的拿到 props.data 的每一行才可能同时出现这两个词。
    expect(wrapper.text()).toContain('订单已退款')
    expect(wrapper.text()).toContain('未下发')
    wrapper.unmount()
  })

  it('已读行的"标记已读"按钮是 disabled（未读行可点）', async () => {
    inboxApi.listPlatformNotifications.mockResolvedValue(
      envelope([row({ read: true }), row({ id: '01970000-0000-7000-8000-000000000002', read: false })]))
    const wrapper = await mountPage()

    const buttons = wrapper.findAll('.el-table-column button')
    expect(buttons).toHaveLength(2)
    expect(buttons[0]!.attributes('disabled')).toBeDefined()
    expect(buttons[1]!.attributes('disabled')).toBeUndefined()
    wrapper.unmount()
  })

  it('标记单条已读打到该条自己的端点并随后重拉列表', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    inboxApi.markPlatformNotificationRead.mockResolvedValue(row({ read: true }))
    inboxApi.listPlatformNotifications.mockClear()

    await vm.markOneRead(row())
    await flushPromises()

    expect(inboxApi.markPlatformNotificationRead).toHaveBeenCalledWith(
      '01970000-0000-7000-8000-000000000001')
    expect(inboxApi.listPlatformNotifications).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('全部标记已读：取消确认框一个请求都不发；确认后按 markedCount 如实回报', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    // 兜底值先给上：万一取消分支漏了 return，这里红的是"请求不该发出"这条断言本身，
    // 而不是后面 result.value.markedCount 的空指针——前者才说得出人话。
    inboxApi.markAllPlatformNotificationsRead.mockResolvedValue({ markedCount: 0 })

    elMessageBox.confirm.mockRejectedValueOnce(new Error('cancel'))
    await vm.markAllRead()
    await flushPromises()
    expect(inboxApi.markAllPlatformNotificationsRead).not.toHaveBeenCalled()
    expect(elMessage.success).not.toHaveBeenCalled()

    inboxApi.markAllPlatformNotificationsRead.mockResolvedValueOnce({ markedCount: 7 })
    await vm.markAllRead()
    await flushPromises()
    expect(inboxApi.markAllPlatformNotificationsRead).toHaveBeenCalledTimes(1)
    expect(elMessage.success).toHaveBeenCalledWith('已标记 7 条为已读')
    wrapper.unmount()
  })

  it('全部标记已读失败：只说失败，绝不补一句"已标记"', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    inboxApi.markAllPlatformNotificationsRead.mockRejectedValue(new Error('network'))

    await vm.markAllRead()
    await flushPromises()

    expect(elMessage.error).toHaveBeenCalledWith('失败:Error: network')
    expect(elMessage.success).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('加载失败落 error 相位并给重试；重试重新发首屏请求', async () => {
    inboxApi.listPlatformNotifications.mockRejectedValueOnce(new Error('network'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm

    expect(vm.list.phase.value).toBe('error')
    expect(wrapper.text()).toContain('加载失败:Error: network')

    inboxApi.listPlatformNotifications.mockClear()
    await vm.list.reload()
    await flushPromises()
    expect(vm.list.phase.value).toBe('success')
    expect(inboxApi.listPlatformNotifications).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('收件箱为空落 empty 相位（el-empty 的 stub 不渲染文案，所以判相位不判文本）', async () => {
    inboxApi.listPlatformNotifications.mockResolvedValue(envelope([], { unreadCount: 0 }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm

    expect(vm.list.phase.value).toBe('empty')
    expect(vm.unreadCount).toBe(0)
    wrapper.unmount()
  })

  it('信封没带 unreadCount 时保留上一次读数，不伪造成"未读 0 条"', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    expect(vm.unreadCount).toBe(12)

    inboxApi.listPlatformNotifications.mockResolvedValue({ items: [row()], nextCursor: null, hasMore: false })
    await vm.list.reload()
    await flushPromises()

    // 降级响应把角标刷成 0 会让管理员以为没有待办：宁可留着上一次的读数。
    expect(vm.unreadCount).toBe(12)
    wrapper.unmount()
  })

  it('词表外的类目原样回显，不兜底成"系统"（防止看起来正常的错标签）', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm

    expect(vm.categoryText('TRADE')).toBe('交易')
    expect(vm.categoryText('PAYOUT')).toBe('PAYOUT')
    expect(vm.categoryText(undefined)).toBe('')
    wrapper.unmount()
  })

  it('行的 route 指向小程序页面：控制台不画链接，也不把路径文本外露', async () => {
    inboxApi.listPlatformNotifications.mockResolvedValue(
      envelope([row({ route: '/v2/pages-trade/orders/index' })]))
    const wrapper = await mountPage()

    expect(wrapper.text()).not.toContain('/v2/pages-trade/orders/index')
    expect(wrapper.findAll('a')).toHaveLength(0)
    wrapper.unmount()
  })
})
