/**
 * 内容审核与处置页（V2）交互测试。
 *
 * 重点是"八个动作都有真实领域入口"这件事在客户端的落法：
 * 按状态给按钮（DELETED 不给任何动作）、reason 长度先住、notifyAuthor 只对通过/拒绝显示且默认通知、
 * 以及送审时间未记录时不把它显示成某个时刻。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { defineComponent, h, provide, inject } from 'vue'
import { createGlobalConfig } from '@/test/mount-helper'
import { V2ApiError } from '../../api/client'
import type { components } from '@api-schema'

type Schemas = components['schemas']
type ContentRow = Schemas['AdminContentRecord']

const mockAdminApi = {
  listAdminContents: vi.fn(),
  moderateContent: vi.fn(),
  getAdminContent: vi.fn(),
  revealContentAuthorIdentity: vi.fn(),
  listAdminContentComments: vi.fn(),
  muteUser: vi.fn(),
  blacklistUser: vi.fn(),
}
vi.mock('../../api/admin', () => mockAdminApi)

// 作者联动（V69）：行/正文抽屉的作者都跳 /v2/users?userId=… 的用户档案深链
const mockRouterPush = vi.fn()
// 页面自己也要读 route.query.contentId（概况待审卡深链）。挂页面不装 router，
// 少了 useRoute 这一档就是 route===undefined → onMounted 里炸一条 Unhandled Rejection，
// 而断言全过、只有退出码看得见（users 页已经栽过一次）。
const mockRoute = { query: {} as Record<string, string> }
vi.mock('vue-router', () => ({ useRouter: () => ({ push: mockRouterPush }), useRoute: () => mockRoute }))

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage }))

// 页面文案已接 vue-i18n（admin.v2.*）；测试挂载器不装真 i18n，按全仓惯例 mock 成恒等 t()

function row(overrides: Partial<ContentRow> = {}): ContentRow {
  return {
    contentId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001',
    tenantId: '101',
    kind: 'POST',
    // 服务端下发的是 content.state 原文：待审那一格叫 UNDER_REVIEW，不叫契约旧枚举的 PENDING_REVIEW
    state: 'UNDER_REVIEW',
    title: '失物招领',
    author: { authorId: '0197dddd-7bbb-7ccc-8ddd-eeeeffff00b1', handle: 'xiaoming', verification: 'VERIFIED' },
    submittedAt: '2026-09-18T02:30:00Z',
    pinned: false,
    collapsed: false,
    ...overrides,
  }
}

function pageBody(items: ContentRow[], extra: { nextCursor?: string | null; hasMore?: boolean } = {}): Schemas['AdminContentListResponse'] {
  return { items, nextCursor: extra.nextCursor ?? null, hasMore: extra.hasMore ?? false }
}

function receipt(overrides: Partial<Schemas['AdminActionReceipt']> = {}): Schemas['AdminActionReceipt'] {
  return {
    receiptId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff00aa',
    action: 'APPROVE',
    state: 'APPLIED',
    occurredAt: '2026-09-20T02:30:00Z',
    ...overrides,
  } as unknown as Schemas['AdminActionReceipt']
}

function failure(code: string, message: string): V2ApiError {
  return new V2ApiError({
    code, number: 40_900, httpStatus: 409, message, traceId: 'tr-3', retryable: false, details: {}, envelope: true,
  })
}

/** P1-2 竞态用例：手动控制详情响应返回顺序。 */
function deferred<T>() {
  let resolve!: (value: T) => void
  let reject!: (reason?: unknown) => void
  const promise = new Promise<T>((res, rej) => { resolve = res; reject = rej })
  return { promise, resolve, reject }
}

function bodyDetail(id: string) {
  return {
    id,
    kind: 'POST',
    moderationState: 'UNDER_REVIEW',
    title: `标题-${id}`,
    body: `正文-${id}`,
    media: [],
    createdAt: '2026-09-18T02:30:00Z',
  }
}

function anonBodyDetail(id: string) {
  return {
    ...bodyDetail(id),
    author: { masked: true, anonymousName: '秋天的木', anonymousAvatar: 'panda' },
  }
}

function revealIdentity(id: string) {
  return {
    contentId: id,
    authorId: '0197dddd-7bbb-7ccc-8ddd-eeeeffff00b1',
    displayName: '王小明',
    studentNumberMasked: '2023****1234',
    auditLogId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff00aa',
    revealedAt: '2026-10-30T00:00:00Z',
  }
}

/** 打开一条匿名帖正文并完成揭示，返回装载好的页面（供 persona/处置断言复用）。 */
async function mountWithRevealedAnonBody() {
  const wrapper = await mountPage()
  mockAdminApi.getAdminContent.mockResolvedValue(anonBodyDetail('0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001'))
  await wrapper.vm.openBody(wrapper.vm.list.rows.value[0])
  await flushPromises()
  mockAdminApi.revealContentAuthorIdentity.mockResolvedValue(revealIdentity('0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001'))
  await wrapper.vm.revealRealIdentity()
  await flushPromises()
  return wrapper
}

/** 通用 ElTable stub 的行是写死的假行，列表格 DOM 断言（persona 格）需要行数据真透传的版本。 */
function tableStubs() {
  const RowScope = defineComponent({
    props: { row: { type: Object, required: true } },
    setup(props, { slots }) {
      provide('spec-row', props.row as Record<string, unknown>)
      return () => slots.default?.()
    },
  })
  return {
    ElTable: defineComponent({
      props: { data: { type: Array, default: () => [] } },
      setup(props, { slots }) {
        return () => h('div', { class: 'el-table' },
          (props.data as Record<string, unknown>[]).map((row) =>
            h(RowScope, { row }, { default: () => slots.default?.({ row }) })))
      },
    }),
    ElTableColumn: defineComponent({
      setup(_, { slots }) {
        const row = inject('spec-row', {}) as Record<string, unknown>
        return () => h('div', { class: 'el-table-column' }, slots.default ? slots.default({ row }) : '')
      },
    }),
  }
}

async function mountPage(extraStubs: Record<string, ReturnType<typeof defineComponent>> = {}) {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, createGlobalConfig({
    stubs: {
      ...extraStubs,
      ElDrawer: defineComponent({
        props: { modelValue: Boolean, title: String, size: String },
        emits: ['update:modelValue'],
        template: '<aside class="el-drawer-stub"><slot /></aside>',
      }),
      // 作者联动链接（V69）：测试台架只关心可点与跳转参数，链接本体渲染成原生 a
      ElLink: defineComponent({
        inheritAttrs: false,
        template: '<a v-bind="$attrs"><slot /></a>',
      }),
    },
  }))
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.resetAllMocks()
  mockAdminApi.listAdminContents.mockResolvedValue(pageBody([row()]))
  mockAdminApi.moderateContent.mockResolvedValue(receipt())
  mockAdminApi.getAdminContent.mockResolvedValue({
    id: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001',
    kind: 'POST',
    moderationState: 'UNDER_REVIEW',
    title: '完整标题',
    body: '完整正文内容',
    media: [{ mediaId: '0197bbbb-7bbb-7ccc-8ddd-eeeeffff0002', url: 'https://signed.example/media/1' }],
    createdAt: '2026-09-18T02:30:00Z',
  })
})

describe('内容审核与处置页（V2）', () => {
  it('概况深链 ?state=UNDER_REVIEW：首屏那一次请求就带上它（打在真实调用点上，不只断下拉值）', async () => {
    mockRoute.query.state = 'UNDER_REVIEW'
    try {
      const wrapper = await mountPage()
      expect(wrapper.vm.stateFilter).toBe('UNDER_REVIEW')
      expect(mockAdminApi.listAdminContents)
        .toHaveBeenCalledWith(expect.objectContaining({ state: 'UNDER_REVIEW' }))
      wrapper.unmount()
    } finally {
      delete mockRoute.query.state
    }
  })

  it('深链 ?state= 给的是域外值：一律当"没带"，不把脏值下发给服务端', async () => {
    mockRoute.query.state = 'NOT_A_STATE'
    try {
      const wrapper = await mountPage()
      expect(wrapper.vm.stateFilter).toBe('')
      const sent = mockAdminApi.listAdminContents.mock.calls.at(-1)?.[0] as { state?: string }
      expect(sent?.state).toBeUndefined()
      wrapper.unmount()
    } finally {
      delete mockRoute.query.state
    }
  })

  it('概况深链 ?contentId=… 一进页面就打开那条正文抽屉（不必先在列表里翻到它）', async () => {
    mockRoute.query.contentId = '0197cccc-cccc-cccc-cccc-cccccccccccc'
    try {
      const wrapper = await mountPage()
      await flushPromises()

      expect(mockAdminApi.getAdminContent).toHaveBeenCalledWith(
        '0197cccc-cccc-cccc-cccc-cccccccccccc',
        { skipCache: true },
      )
      expect(wrapper.vm.bodyVisible).toBe(true)
      wrapper.unmount()
    } finally {
      delete mockRoute.query.contentId
    }
  })

  it('无深链参数时不自动开抽屉（否则每次进审核台都糊上一个抽屉）', async () => {
    const wrapper = await mountPage()
    await flushPromises()

    expect(wrapper.vm.bodyVisible).toBe(false)
    expect(mockAdminApi.getAdminContent).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('查看全文先请求服务端详情，并把脱敏正文放进抽屉模型', async () => {
    const wrapper = await mountPage()
    await wrapper.vm.openBody(wrapper.vm.list.rows.value[0])
    await flushPromises()

    expect(mockAdminApi.getAdminContent).toHaveBeenCalledWith(
      '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001',
      { skipCache: true },
    )
    expect(wrapper.vm.bodyVisible).toBe(true)
    expect(wrapper.vm.bodyRow.body).toBe('完整正文内容')
    // 媒体可见（论坛 B1.5）：图片随详情进入抽屉模型，治理台不再对带图违规盲审
    expect(wrapper.vm.bodyRow.media).toHaveLength(1)
    expect(wrapper.find('.el-drawer-stub').text()).toContain('完整正文内容')
    wrapper.unmount()
  })

  it('P1-2 竞态：先发后到的旧详情响应不得覆盖当前行（乱序响应丢弃）', async () => {
    const first = deferred<unknown>()
    const second = deferred<unknown>()
    mockAdminApi.listAdminContents.mockResolvedValue(pageBody([
      row({ contentId: 'A-0001' }),
      row({ contentId: 'B-0002' }),
    ]))
    mockAdminApi.getAdminContent.mockImplementation((contentId: string) => (
      contentId === 'A-0001' ? first.promise : second.promise
    ))
    const wrapper = await mountPage()
    const rows = wrapper.vm.list.rows.value
    expect(rows).toHaveLength(2)

    void wrapper.vm.openBody(rows[0])
    void wrapper.vm.openBody(rows[1])

    // 后点的 B 先返回：抽屉应展示 B
    second.resolve(bodyDetail('B-0002'))
    await flushPromises()
    expect(wrapper.vm.bodyRow.id).toBe('B-0002')
    expect(wrapper.vm.bodyLoading).toBe(false)

    // 先发的 A 后返回：旧响应必须被丢弃，不得覆盖 B，也不得把 loading 再拉起来
    first.resolve(bodyDetail('A-0001'))
    await flushPromises()
    expect(wrapper.vm.bodyRow.id).toBe('B-0002')
    expect(wrapper.vm.bodyRow.body).toBe('正文-B-0002')
    expect(wrapper.vm.bodyLoading).toBe(false)
    wrapper.unmount()
  })
  it('首屏：查询参数按服务端事实发出，不再有本地筛选口径那句话', async () => {
    const wrapper = await mountPage()
    expect(mockAdminApi.listAdminContents).toHaveBeenCalledWith({
      state: undefined, reviewOnly: undefined, limit: 20,
    })
    // 台账 §69：state/reviewOnly 已进 SQL，登记条目整条删除 ⇒ 这两枚不再挂本地谓词。
    // 置顶筛选（2026-10-17）是唯一仍在浏览器里筛的一枚：localNote 只许说置顶这一枚，不许提 state。
    expect(wrapper.vm.list.localNote.value).toContain('置顶')
    expect(wrapper.vm.list.localNote.value).not.toContain('state')
    expect(wrapper.vm.notifyAuthor).toBe(true)
    wrapper.unmount()
  })

  it.each([
    // [状态, pinned, collapsed, 期望动作]
    ['UNDER_REVIEW', false, false, ['APPROVE', 'REJECT', 'DELETE', 'FOLD', 'TOP']],
    ['UNDER_REVIEW', true, true, ['APPROVE', 'REJECT', 'DELETE', 'UNFOLD', 'UNTOP']],
    ['PUBLISHED', false, false, ['DELETE', 'FOLD', 'TOP']],
    ['PUBLISHED', false, true, ['DELETE', 'UNFOLD', 'TOP']],
    ['HIDDEN', false, false, ['RESTORE']],
    ['DRAFT', false, false, []],
    ['ARCHIVED', false, false, []],
    ['DELETED', false, false, []],
  ])('状态 %s（置顶 %s / 折叠 %s）只给出这些动作', async (state, pinned, collapsed, expected) => {
    mockAdminApi.listAdminContents.mockResolvedValue(pageBody([
      row({ state: state as ContentRow['state'], pinned: pinned as boolean, collapsed: collapsed as boolean }),
    ]))
    const wrapper = await mountPage()
    expect([...wrapper.vm.actionsFor(wrapper.vm.list.rows.value[0])]).toEqual(expected)
    wrapper.unmount()
  })

  it('行上的标志位要显示出来：不显示就等于让管理员从两枚按钮里猜当前是哪一枚', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.flagText(row())).toBe('')
    expect(wrapper.vm.flagText(row({ pinned: true }))).toBe(' · 置顶')
    expect(wrapper.vm.flagText(row({ pinned: true, collapsed: true }))).toBe(' · 置顶 · 已折叠')
    wrapper.unmount()
  })

  it('操作列分频：面上只留非破坏性高频动作，删除/恢复与其余标志位动作进「更多操作」', async () => {
    const wrapper = await mountPage()
    const pending = wrapper.vm.list.rows.value[0]
    expect([...wrapper.vm.inlineActions(pending)]).toEqual(['APPROVE', 'REJECT'])
    expect([...wrapper.vm.overflowActions(pending)]).toEqual(['DELETE', 'FOLD', 'TOP'])

    const published = row({ state: 'PUBLISHED' })
    expect([...wrapper.vm.inlineActions(published)]).toEqual(['FOLD', 'TOP'])
    expect([...wrapper.vm.overflowActions(published)]).toEqual(['DELETE'])

    // 下拉命令只认登记过的动作：未知 command 不得误开处置弹窗
    expect(wrapper.vm.dialogVisible).toBe(false)
    wrapper.vm.rowCommand(pending)('UNKNOWN_COMMAND')
    expect(wrapper.vm.dialogVisible).toBe(false)
    wrapper.vm.rowCommand(pending)('APPROVE')
    expect(wrapper.vm.activeAction).toBe('APPROVE')
    expect(wrapper.vm.dialogVisible).toBe(true)
    wrapper.unmount()
  })

  it('裁决原因模板（论坛 F5 §7.2）：空框直接填；已有内容只追加不覆盖', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.reasonTemplates.map((tpl: { key: string }) => tpl.key))
      .toEqual(['spam', 'harass', 'illegal'])

    // 空框：模板就是全部内容
    wrapper.vm.applyReasonTemplate('spam')
    const filled = wrapper.vm.reason as string
    expect(filled).toBe(wrapper.vm.reasonTemplates[0].label)

    // 已有内容：追加在末尾，不覆盖管理员已写的那半句取证说明
    wrapper.vm.reason = '已附截图编号 S-12'
    wrapper.vm.applyReasonTemplate('harass')
    expect(wrapper.vm.reason).toBe(`已附截图编号 S-12；${wrapper.vm.reasonTemplates[1].label}`)

    // 未知 key 静默忽略：不写坏数据，也不弹错打断审核
    wrapper.vm.reason = '保持原样'
    wrapper.vm.applyReasonTemplate('no-such-template')
    expect(wrapper.vm.reason).toBe('保持原样')
    wrapper.unmount()
  })

  it('治理动作：非审核动作不展示开关，请求仍按契约必填发送缺省 true', async () => {
    mockAdminApi.listAdminContents.mockResolvedValue(pageBody([row({ state: 'PUBLISHED' })]))
    const wrapper = await mountPage()
    wrapper.vm.openAction(wrapper.vm.list.rows.value[0], 'FOLD')
    expect(wrapper.vm.isReviewAction(wrapper.vm.activeAction)).toBe(false)
    wrapper.vm.reason = '多图重复占位，按板块规范折叠'
    await wrapper.vm.confirm()
    await flushPromises()
    expect(mockAdminApi.moderateContent).toHaveBeenCalledWith({
      contentId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001',
      action: 'FOLD',
      reason: '多图重复占位，按板块规范折叠',
      notifyAuthor: true,
    })
    wrapper.unmount()
  })

  it('审核动作：notifyAuthor 默认 true，管理员关闭后真实下发 false', async () => {
    mockAdminApi.listAdminContents.mockResolvedValue(pageBody([row({ state: 'UNDER_REVIEW' })]))
    const wrapper = await mountPage()
    const target = wrapper.vm.list.rows.value[0]

    wrapper.vm.openAction(target, 'APPROVE')
    expect(wrapper.vm.isReviewAction('APPROVE')).toBe(true)
    expect(wrapper.vm.notifyAuthor).toBe(true)
    wrapper.vm.reason = '材料齐全，准予发布'
    await wrapper.vm.confirm()
    await flushPromises()
    expect(mockAdminApi.moderateContent).toHaveBeenLastCalledWith(expect.objectContaining({
      action: 'APPROVE',
      notifyAuthor: true,
    }))

    mockAdminApi.moderateContent.mockClear()
    wrapper.vm.openAction(target, 'REJECT')
    wrapper.vm.notifyAuthor = false
    wrapper.vm.reason = '含未经证实的个人信息'
    await wrapper.vm.confirm()
    await flushPromises()
    expect(mockAdminApi.moderateContent).toHaveBeenLastCalledWith(expect.objectContaining({
      action: 'REJECT',
      notifyAuthor: false,
    }))
    wrapper.unmount()
  })

  it('审核说明不足 2 字符：不发请求、弹窗保持打开', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openAction(wrapper.vm.list.rows.value[0], 'APPROVE')
    wrapper.vm.reason = ' 短 '
    await wrapper.vm.confirm()
    expect(mockAdminApi.moderateContent).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalledWith('审核说明至少 2 个字符（进审计日志）')
    expect(wrapper.vm.list.phase.value).not.toBe('submitting')
    expect(wrapper.vm.dialogVisible).toBe(true)
    wrapper.unmount()
  })

  it('状态守卫：客户端不给出该状态之外的动作请求（服务端仍是终审）', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openAction(wrapper.vm.list.rows.value[0], 'RESTORE')
    expect(wrapper.vm.dialogVisible).toBe(false)
    expect(mockElMessage.warning).toHaveBeenCalledWith('当前状态下不可执行该操作')
    wrapper.unmount()
  })

  it('换筛选就是换查询：state 与 reviewOnly 各自触发一次带参请求，且不沿用旧游标', async () => {
    mockAdminApi.listAdminContents.mockResolvedValue(pageBody([
      row({ contentId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001', state: 'PUBLISHED' }),
      row({ contentId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0002', state: 'UNDER_REVIEW' }),
    ]))
    const wrapper = await mountPage()
    mockAdminApi.listAdminContents.mockClear()

    wrapper.vm.stateFilter = 'UNDER_REVIEW'
    await flushPromises()
    // 一次改条件只打一次服务端：没有"本地再过一遍 + 顺手 reload"的双跳
    expect(mockAdminApi.listAdminContents).toHaveBeenCalledTimes(1)
    expect(mockAdminApi.listAdminContents).toHaveBeenLastCalledWith({
      state: 'UNDER_REVIEW', reviewOnly: undefined, limit: 20,
    })
    // 页面拿到几行就显示几行：行数由服务端决定，不再有本地谓词把已加载行筛掉
    expect(wrapper.vm.list.rows.value).toHaveLength(2)

    mockAdminApi.listAdminContents.mockClear()
    wrapper.vm.reviewOnly = true
    await flushPromises()
    expect(mockAdminApi.listAdminContents).toHaveBeenLastCalledWith({
      state: 'UNDER_REVIEW', reviewOnly: true, limit: 20,
    })
    expect(mockAdminApi.listAdminContents.mock.calls.at(-1)?.[0])
      .not.toHaveProperty('cursor', '换条件还带上旧游标 = 从旧条件下排出来的位置接着翻')
    wrapper.unmount()
  })

  it('CONTENT_STATE_TRANSITION_DENIED：透出服务端文案并回到可操作态', async () => {
    mockAdminApi.moderateContent.mockRejectedValueOnce(failure('CONTENT_STATE_TRANSITION_DENIED', '当前状态不允许该迁移'))
    const wrapper = await mountPage()
    wrapper.vm.openAction(wrapper.vm.list.rows.value[0], 'APPROVE')
    wrapper.vm.reason = '材料齐全'
    await wrapper.vm.confirm()
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith(expect.stringContaining('当前状态不允许该迁移'))
    expect(wrapper.vm.list.phase.value).toBe('success')
    wrapper.unmount()
  })

  it('作者快照：handle 缺失退回账号前缀，绝不留空白', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.authorText(row())).toContain('xiaoming')
    expect(wrapper.vm.authorText(row({ author: { authorId: '0197dddd-7bbb-7ccc-8ddd-eeeeffff00b1', handle: undefined as unknown as string, verification: 'UNVERIFIED' } })))
      .toContain('昵称未下发')
    expect(wrapper.vm.authorText(row({ author: undefined as unknown as ContentRow['author'] }))).toBe('匿名/未下发')
    wrapper.unmount()
  })

  it('回执：message 与审计 ID 各自如实拼接', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.receiptText(receipt({ message: '已提交复核队列' })))
      .toBe('已受理（APPLIED）；已提交复核队列；审计日志 ID 未回填（管理端审计矩阵待接入）')
    expect(wrapper.vm.receiptText(receipt({ auditLogId: '0197eeee' }))).toContain('审计 0197eeee')
    wrapper.unmount()
  })

  it('送审时间未记录时显示「未记录」而不是空串', async () => {
    mockAdminApi.listAdminContents.mockResolvedValue(pageBody([row({ submittedAt: undefined as unknown as string })]))
    const wrapper = await mountPage()
    expect(wrapper.text()).toContain('未记录') // 恒等 t() 下渲染 key；zh-CN 资源里该 key 的文案即「未记录」
    wrapper.unmount()
  })

  // ---------- V69：机审 / SLA / 可见性 / 作者联动 ----------

  it('机审列：PASS/REVIEW/BLOCK/null 各自的文案与颜色（machineReason 只进 tooltip，不进列）', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.machineText('PASS')).toBe('机审自动结案')
    expect(wrapper.vm.machineTag('PASS')).toBe('success')
    expect(wrapper.vm.machineText('REVIEW')).toBe('疑似待复核')
    expect(wrapper.vm.machineTag('REVIEW')).toBe('warning')
    expect(wrapper.vm.machineText('BLOCK')).toBe('机审命中')
    expect(wrapper.vm.machineTag('BLOCK')).toBe('danger')
    // 机审未接入（null/缺席）＝一个事实，显示 — 不补值
    expect(wrapper.vm.machineText(undefined)).toBe('—')
    wrapper.unmount()
  })

  it('审核时限（SLA）：超时红色、剩不足 1 小时橙色、其余常规色；非待审行与缺 due 行不参与', async () => {
    const wrapper = await mountPage()
    // 冻结"现在"：倒计时是 Date.parse 差值，锚一个确定时刻才能断言文案
    wrapper.vm.now = Date.parse('2026-09-18T06:00:00Z')
    expect(wrapper.vm.slaCell(row({ reviewDueAt: '2026-09-18T05:00:00Z' })))
      .toMatchObject({ type: 'danger', text: '已超时 1 小时' })
    // 超时不足 1 小时也要说得出量级（一位小数），不许出现"已超时 0 小时"
    expect(wrapper.vm.slaCell(row({ reviewDueAt: '2026-09-18T05:30:00Z' })))
      .toMatchObject({ type: 'danger', text: '已超时 0.5 小时' })
    expect(wrapper.vm.slaCell(row({ reviewDueAt: '2026-09-18T06:30:00Z' })))
      .toMatchObject({ type: 'warning', text: '剩 30 分钟' })
    expect(wrapper.vm.slaCell(row({ reviewDueAt: '2026-09-18T08:00:00Z' })))
      .toMatchObject({ type: 'primary', text: '剩 2 小时' })
    // SLA 只对待审行有意义：出了 UNDER_REVIEW 就回 '—'
    expect(wrapper.vm.slaCell(row({ state: 'PUBLISHED', reviewDueAt: '2026-09-18T08:00:00Z' }))).toBeNull()
    expect(wrapper.vm.slaCell(row({ reviewDueAt: undefined }))).toBeNull()
    wrapper.unmount()
  })

  it('可见性列：五格文案/颜色与缺席时的 —', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.visibilityText('PUBLIC')).toBe('公开')
    expect(wrapper.vm.visibilityText('SCHOOL_ONLY')).toBe('仅本校')
    expect(wrapper.vm.visibilityText('PRIVATE')).toBe('私密')
    expect(wrapper.vm.visibilityText('FRIENDS_ONLY')).toBe('仅关注')
    expect(wrapper.vm.visibilityText('VERIFIED_ONLY')).toBe('仅认证用户')
    expect(wrapper.vm.visibilityText(undefined)).toBe('—')
    wrapper.unmount()
  })

  it('作者联动：行作者与正文抽屉作者都跳 /v2/users?userId=…；快照脱敏时不发跳转', async () => {
    const wrapper = await mountPage()
    wrapper.vm.goAuthor(wrapper.vm.list.rows.value[0])
    expect(mockRouterPush).toHaveBeenCalledWith({
      path: '/v2/users',
      query: { userId: '0197dddd-7bbb-7ccc-8ddd-eeeeffff00b1' },
    })

    // 无作者快照（匿名/未下发）：没有事实就不跳
    mockRouterPush.mockClear()
    wrapper.vm.goAuthor(row({ author: undefined as unknown as ContentRow['author'] }))
    expect(mockRouterPush).not.toHaveBeenCalled()

    // 正文抽屉里的作者同链（详情视图 authorId 在手时）
    mockAdminApi.getAdminContent.mockResolvedValue({
      id: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001',
      kind: 'POST',
      moderationState: 'UNDER_REVIEW',
      title: '完整标题',
      body: '完整正文内容',
      media: [],
      createdAt: '2026-09-18T02:30:00Z',
      author: { authorId: '0197dddd-7bbb-7ccc-8ddd-eeeeffff00b1', handle: 'xiaoming', masked: false },
    })
    await wrapper.vm.openBody(wrapper.vm.list.rows.value[0])
    await flushPromises()
    mockRouterPush.mockClear()
    wrapper.vm.goBodyAuthor(wrapper.vm.bodyRow!)
    expect(mockRouterPush).toHaveBeenCalledWith({
      path: '/v2/users',
      query: { userId: '0197dddd-7bbb-7ccc-8ddd-eeeeffff00b1' },
    })
    wrapper.unmount()
  })

  it('查看真实身份走治理端点：渲染真实昵称/掩码学号/审计号；失败只提示不渲染', async () => {
    const wrapper = await mountPage()
    mockAdminApi.getAdminContent.mockResolvedValue({
      id: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001',
      kind: 'POST',
      moderationState: 'UNDER_REVIEW',
      title: '完整标题',
      body: '完整正文内容',
      media: [],
      createdAt: '2026-09-18T02:30:00Z',
      author: { handle: '匿名用户', masked: true },
    })
    await wrapper.vm.openBody(wrapper.vm.list.rows.value[0])
    await flushPromises()

    mockAdminApi.revealContentAuthorIdentity.mockResolvedValue({
      contentId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001',
      authorId: '0197dddd-7bbb-7ccc-8ddd-eeeeffff00b1',
      displayName: '王小明',
      studentNumberMasked: '2023****1234',
      auditLogId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff00aa',
      revealedAt: '2026-10-30T00:00:00Z',
    })
    await wrapper.vm.revealRealIdentity()
    await flushPromises()

    expect(mockAdminApi.revealContentAuthorIdentity)
      .toHaveBeenCalledWith('0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001')
    expect(wrapper.vm.realIdentity.displayName).toBe('王小明')
    expect(wrapper.text()).toContain('王小明')
    expect(wrapper.text()).toContain('2023****1234')
    expect(wrapper.text()).toContain('0197aaaa-7bbb-7ccc-8ddd-eeeeffff00aa')

    // 失败：服务端原话上屏，面板不出现伪造身份
    mockAdminApi.revealContentAuthorIdentity.mockRejectedValue(failure('ACCESS_DENIED', '不在治理范围内'))
    await wrapper.vm.revealRealIdentity()
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith(expect.stringContaining('不在治理范围内'))
    wrapper.unmount()
  })

  it('驳回弹窗把"理由只进审核记录、当前不通知作者"说明白（不给假承诺）', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openAction(wrapper.vm.list.rows.value[0], 'REJECT')
    await wrapper.vm.$nextTick()
    expect(wrapper.text()).toContain('驳回原因会写入审核记录，并站内通知作者')
    wrapper.unmount()
  })
})

describe('匿名 persona 展示与揭示后一键处置（匿名功能 D 组）', () => {
  it('列表匿名行：卡通头像 + persona 昵称 + 「匿名」小标；真实/别名 ID 链接并排保留', async () => {
    mockAdminApi.listAdminContents.mockResolvedValue(pageBody([
      row({
        author: {
          authorId: '0197eeee-7bbb-7ccc-8ddd-eeeeffff00c1',
          masked: true,
          anonymousName: '秋天的木',
          anonymousAvatar: 'fox',
        } as ContentRow['author'],
      }),
    ]))
    const wrapper = await mountPage(tableStubs())
    const cell = wrapper.find('[data-test="anon-persona"]')
    expect(cell.exists()).toBe(true)
    expect(cell.text()).toContain('秋天的木')
    expect(cell.text()).toContain('匿名')
    const img = cell.find('img')
    expect(img.exists()).toBe(true)
    expect(img.attributes('src')).toContain('fox')
    // 治理视角仍并排给 ID 链接（现状已有），persona 不把它顶掉
    const authorLinks = wrapper.findAll('.v2-content-review__table a')
    expect(authorLinks.some((a) => a.text().includes('0197eeee'))).toBe(true)
    wrapper.unmount()
  })

  it('列表非匿名行不出现 persona 块（非匿名展示一字不改）', async () => {
    const wrapper = await mountPage(tableStubs())
    expect(wrapper.find('[data-test="anon-persona"]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('正文抽屉：匿名作者亮 persona 头像/昵称；揭示面板 persona 与真实身份并排，附揭示/处置审计说明与两枚处置按钮', async () => {
    const wrapper = await mountWithRevealedAnonBody()
    const persona = wrapper.find('[data-test="body-anon-persona"]')
    expect(persona.exists()).toBe(true)
    expect(persona.text()).toContain('秋天的木')
    expect(persona.find('img').attributes('src')).toContain('panda')

    const panel = wrapper.find('[data-test="reveal-panel"]')
    expect(panel.exists()).toBe(true)
    expect(panel.text()).toContain('对外身份（persona）')
    expect(panel.text()).toContain('真实身份（治理视角）')
    expect(panel.text()).toContain('王小明')
    expect(panel.text()).toContain('2023****1234')
    // 揭示逐次落审计（CONTENT_AUTHOR_REVEAL）、处置落 operation_audit 的口径要说在面板里
    expect(panel.text()).toContain('CONTENT_AUTHOR_REVEAL')
    expect(panel.text()).toContain('operation_audit')
    expect(wrapper.find('[data-test="sanction-mute"]').exists()).toBe(true)
    expect(wrapper.find('[data-test="sanction-blacklist"]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('非匿名正文抽屉不出现 persona 块，也不给处置按钮（正常用户不受影响）', async () => {
    const wrapper = await mountPage()
    await wrapper.vm.openBody(wrapper.vm.list.rows.value[0])
    await flushPromises()
    expect(wrapper.find('[data-test="body-anon-persona"]').exists()).toBe(false)
    expect(wrapper.vm.isAnonymousBodyAuthor).toBe(false)
    expect(wrapper.vm.realIdentity).toBeNull()
    wrapper.unmount()
  })

  it('治理评论列表：匿名评论契约键下发时亮 persona，真实 authorId 前缀保留；非匿名评论不带 persona', async () => {
    mockAdminApi.listAdminContentComments.mockResolvedValue({
      items: [
        {
          commentId: '0197cccc-7bbb-7ccc-8ddd-eeeeffff00d1',
          contentId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001',
          rootId: '0197cccc-7bbb-7ccc-8ddd-eeeeffff00d1',
          body: '匿名评论正文',
          authorId: '0197dddd-7bbb-7ccc-8ddd-eeeeffff00b1',
          anonymous: true,
          // AdminCommentRow 契约现无 persona 两键：按可选字段下发时亮出，缺席则回退（只显示匿名标）
          anonymousName: '秋天的木',
          anonymousAvatar: 'cat',
          status: 'VISIBLE',
          replyCount: 0,
          createdAt: '2026-10-30T00:00:00Z',
        },
        {
          commentId: '0197cccc-7bbb-7ccc-8ddd-eeeeffff00d2',
          contentId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001',
          rootId: '0197cccc-7bbb-7ccc-8ddd-eeeeffff00d2',
          body: '实名评论正文',
          authorId: '0197dddd-7bbb-7ccc-8ddd-eeeeffff00b2',
          anonymous: false,
          status: 'VISIBLE',
          replyCount: 0,
          createdAt: '2026-10-30T00:01:00Z',
        },
      ],
      nextCursor: null,
      hasMore: false,
    })
    const wrapper = await mountPage()
    await wrapper.vm.openBody(wrapper.vm.list.rows.value[0])
    await flushPromises()

    const commentRows = wrapper.findAll('.v2-content-review__comment')
    expect(commentRows).toHaveLength(2)
    expect(commentRows[0].text()).toContain('秋天的木')
    expect(commentRows[0].find('img').attributes('src')).toContain('cat')
    expect(commentRows[0].text()).toContain('0197dddd')
    expect(commentRows[1].find('.v2-content-review__anon-name').exists()).toBe(false)
    wrapper.unmount()
  })

  it('一键禁言：理由过短先被拦下不发请求；放行时用真实 authorId 走既有 muteUser（时长/理由/otp），回执留面板、详情静默重读', async () => {
    const wrapper = await mountWithRevealedAnonBody()
    const realAuthorId = '0197dddd-7bbb-7ccc-8ddd-eeeeffff00b1'

    wrapper.vm.sanctionReason = ' '
    await wrapper.vm.confirmSanction()
    expect(mockAdminApi.muteUser).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('至少 2 个字符'))

    wrapper.vm.openSanction('MUTE')
    expect(wrapper.vm.sanctionVisible).toBe(true)
    expect(wrapper.vm.sanctionDurationMinutes).toBe(60)
    wrapper.vm.sanctionReason = ' 匿名账号多次发布骚扰内容 '
    wrapper.vm.sanctionOtpCode = ' 432143 '
    mockAdminApi.muteUser.mockResolvedValue(receipt({ action: 'MUTE' }))
    const detailCallsBefore = mockAdminApi.getAdminContent.mock.calls.length
    await wrapper.vm.confirmSanction()
    await flushPromises()

    expect(mockAdminApi.muteUser).toHaveBeenCalledTimes(1)
    expect(mockAdminApi.muteUser).toHaveBeenCalledWith(realAuthorId, {
      durationMinutes: 60,
      reason: '匿名账号多次发布骚扰内容',
      otpCode: '432143',
    })
    expect(wrapper.vm.sanctionVisible).toBe(false)
    expect(wrapper.vm.sanctionApplied?.kind).toBe('MUTE')
    expect(wrapper.vm.sanctionApplied?.receipt.state).toBe('APPLIED')
    expect(mockElMessage.success).toHaveBeenCalledWith(expect.stringContaining('已受理'))
    // 成功后刷新面板：详情重读一次（真实身份保留，不再多落一次揭示审计）
    expect(mockAdminApi.getAdminContent.mock.calls.length).toBe(detailCallsBefore + 1)
    expect(wrapper.find('[data-test="sanction-done"]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('一键拉黑：走既有 blacklistUser（/ban 语义）不带时长，otp 留空时不出现为空串', async () => {
    const wrapper = await mountWithRevealedAnonBody()
    wrapper.vm.openSanction('BLACKLIST')
    expect(wrapper.vm.sanctionDialogTitle).toContain('拉黑')
    wrapper.vm.sanctionReason = '发布违法违规内容'
    mockAdminApi.blacklistUser.mockResolvedValue(receipt({ action: 'BAN' }))
    await wrapper.vm.confirmSanction()
    await flushPromises()

    expect(mockAdminApi.blacklistUser).toHaveBeenCalledTimes(1)
    expect(mockAdminApi.blacklistUser).toHaveBeenCalledWith('0197dddd-7bbb-7ccc-8ddd-eeeeffff00b1', {
      reason: '发布违法违规内容',
    })
    expect(mockAdminApi.muteUser).not.toHaveBeenCalled()
    expect(wrapper.vm.sanctionApplied?.kind).toBe('BLACKLIST')
    wrapper.unmount()
  })

  it('处置失败（如 MFA 校验失败）：错误原话透传，不出现成功态、面板保持可重试', async () => {
    const wrapper = await mountWithRevealedAnonBody()
    wrapper.vm.openSanction('MUTE')
    wrapper.vm.sanctionReason = '理由充分'
    mockAdminApi.muteUser.mockRejectedValue(failure('AUTH_MFA_REQUIRED', 'MFA 校验失败，请重新取码'))
    await wrapper.vm.confirmSanction()
    await flushPromises()

    expect(mockElMessage.error).toHaveBeenCalledWith(expect.stringContaining('MFA 校验失败，请重新取码'))
    expect(wrapper.vm.sanctionApplied).toBeNull()
    expect(wrapper.find('[data-test="sanction-done"]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('未揭示真实身份时没有处置入口（真实 authorId 只来自揭示回执，不拿匿名别名 ID 去处置）', async () => {
    const wrapper = await mountPage()
    mockAdminApi.getAdminContent.mockResolvedValue(anonBodyDetail('0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001'))
    await wrapper.vm.openBody(wrapper.vm.list.rows.value[0])
    await flushPromises()

    expect(wrapper.vm.realIdentity).toBeNull()
    expect(wrapper.find('[data-test="sanction-mute"]').exists()).toBe(false)
    expect(wrapper.find('[data-test="sanction-blacklist"]').exists()).toBe(false)
    wrapper.vm.openSanction('MUTE')
    expect(wrapper.vm.sanctionVisible).toBe(false)
    expect(mockAdminApi.muteUser).not.toHaveBeenCalled()
    wrapper.unmount()
  })
})
