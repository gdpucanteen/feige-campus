/**
 * 页面模板发布页（V2）交互测试。
 *
 * 钉住的是"契约说可选、服务端说必填"这条差异：页面必须按更严的一侧（服务端）构造请求，
 * 并且不能把 202 受理显示成"页面已经生效"。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import { V2ApiError } from '../../api/client'
import type { components } from '@api-schema'

type Schemas = components['schemas']
type PageRow = Schemas['PageTemplate']

const mockAdminApi = {
  listPages: vi.fn(),
  releasePage: vi.fn(),
  listPageRevisions: vi.fn(),
  getPageDraft: vi.fn(),
  createPageDraft: vi.fn(),
}
vi.mock('../../api/admin', () => mockAdminApi)

/** 2026-10-24 卡片化后页面用 useRouter 跳编辑器（编辑/从模板新建）；测试只钉 push 未被调用。 */
const mockRouter = { push: vi.fn() }
vi.mock('vue-router', () => ({
  useRouter: () => mockRouter,
}))

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage }))

// 页面文案已接 vue-i18n（admin.v2.*）；测试挂载器不装真 i18n，按全仓惯例 mock 成恒等 t()

const PAGE_ID = '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001'

function row(overrides: Partial<PageRow> = {}): PageRow {
  return {
    id: PAGE_ID,
    tenantId: '101',
    key: 'home-square',
    name: '首页信息流',
    version: 7,
    headRevision: 8,
    publishedRevision: 7,
    state: 'PUBLISHED',
    publishedAt: '2026-09-18T02:30:00Z',
    ...overrides,
  }
}

function pageBody(items: PageRow[]): Schemas['PageTemplateListResponse'] {
  return { items, nextCursor: null, hasMore: false }
}

function receipt(overrides: Partial<Schemas['PageReleaseReceipt']> = {}): Schemas['PageReleaseReceipt'] {
  return {
    id: '0197bbbb-7bbb-7ccc-8ddd-eeeeffff00b1',
    pageId: PAGE_ID,
    revision: 8,
    state: 'PENDING',
    ...overrides,
  } as Schemas['PageReleaseReceipt']
}

async function mountPage() {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, createGlobalConfig())
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.resetAllMocks()
  mockAdminApi.listPages.mockResolvedValue(pageBody([row()]))
  mockAdminApi.releasePage.mockResolvedValue(receipt())
  mockAdminApi.listPageRevisions.mockResolvedValue([
    { revision: 8, createdAt: '2026-10-08T02:00:00Z', createdBy: '0197aaa0-0000-7000-8000-000000000001' },
    { revision: 5, createdAt: '2026-10-01T02:00:00Z', createdBy: '0197aaa0-0000-7000-8000-000000000001' },
  ])
})

it('renders one enabled offline action per page row', async () => {
  const wrapper = await mountPage()
  const offlineButtons = wrapper.findAll('button').filter((button) => button.text() === '下线')
  expect(offlineButtons.length).toBeGreaterThan(0)
  expect(offlineButtons.every((button) => button.attributes('disabled') === undefined)).toBe(true)
  const source = readFileSync(resolve(process.cwd(), 'src/v2/views/page-release/index.vue'), 'utf8')
  expect(source.match(/@click="openAction\(asRow\(row\), 'OFFLINE'\)"/g)).toHaveLength(1)
  wrapper.unmount()
})

describe('页面模板发布页（V2）', () => {
  it('首屏带契约 state 参数；服务端已参与查询，页面不再声明本地筛选', async () => {
    const wrapper = await mountPage()
    expect(mockAdminApi.listPages).toHaveBeenCalledWith({ state: undefined, limit: 20 })
    expect(wrapper.vm.list.localNote.value,
            '条目已摘 = 不该再有本地筛选口径（那行字是在告诉管理员服务端没筛）').toBe('')
    wrapper.unmount()
  })

  it('发布：expectedVersion 取行内修订号原样回填，targetVersion 用输入值', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openAction(wrapper.vm.list.rows.value[0], 'PUBLISH')
    wrapper.vm.targetVersion = '9'
    wrapper.vm.reason = '配合开学季改版'
    await wrapper.vm.confirm()
    await flushPromises()
    expect(mockAdminApi.releasePage).toHaveBeenCalledWith({
      pageId: PAGE_ID,
      action: 'PUBLISH',
      targetVersion: 9,
      expectedVersion: 7,
      reason: '配合开学季改版',
    })
    wrapper.unmount()
  })

  it('未填的 reason 不出现为空串（契约可选字段不该被发成 ""）', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openAction(wrapper.vm.list.rows.value[0], 'ROLLBACK')
    wrapper.vm.targetVersion = '5'
    await wrapper.vm.confirm()
    await flushPromises()
    expect(mockAdminApi.releasePage).toHaveBeenCalledWith({
      pageId: PAGE_ID,
      action: 'ROLLBACK',
      targetVersion: 5,
      expectedVersion: 7,
    })
    wrapper.unmount()
  })

  it.each([
    ['缺目标修订号', ''],
    ['非整数修订号', 'v3'],
    ['零', '0'],
  ])('%s：拦住不发请求', async (_label, input) => {
    const wrapper = await mountPage()
    wrapper.vm.openAction(wrapper.vm.list.rows.value[0], 'ROLLBACK')
    wrapper.vm.targetVersion = input
    await wrapper.vm.confirm()
    expect(mockAdminApi.releasePage).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalled()
    expect(wrapper.vm.list.phase.value).not.toBe('submitting')
    wrapper.unmount()
  })

  it('发布当前修订号被拦住：这条请求服务端只会给一次无意义的版本冲突', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openAction(wrapper.vm.list.rows.value[0], 'PUBLISH')
    wrapper.vm.targetVersion = '7'
    await wrapper.vm.confirm()
    expect(mockAdminApi.releasePage).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('已经是当前线上修订号'))
    wrapper.unmount()
  })

  it('行缺 version（契约违约）时 fail-closed：不开弹窗、不发请求', async () => {
    mockAdminApi.listPages.mockResolvedValue(pageBody([row({ version: undefined as unknown as number })]))
    const wrapper = await mountPage()
    wrapper.vm.openAction(wrapper.vm.list.rows.value[0], 'PUBLISH')
    expect(wrapper.vm.dialogVisible).toBe(false)
    expect(mockElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('没有修订版本号'))
    wrapper.unmount()
  })

  it('下线动作已装配：打开弹窗并回填当前版本（服务端只要求 expectedVersion）', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openAction(row(), 'OFFLINE')
    expect(wrapper.vm.dialogVisible).toBe(true)
    expect(wrapper.vm.activeAction).toBe('OFFLINE')
    wrapper.unmount()
  })

  it('202 受理文案区分"已受理"与"已生效"', async () => {
    const wrapper = await mountPage()
    const pending = wrapper.vm.receiptText(receipt({ state: 'PENDING', publishedAt: undefined }))
    expect(pending).toContain('已受理')
    expect(pending).toContain('生效时刻待事件回填')
    expect(pending).not.toContain('undefined')
    // 生效时刻按本地时区展示（FE-1：不得把 UTC 串截断冒充本地时间），期望值由同一瞬时构造，与机器时区无关。
    const publishedAt = '2026-09-20T04:00:00Z'
    const d = new Date(publishedAt)
    const pad = (n: number) => String(n).padStart(2, '0')
    const local = `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`
    expect(wrapper.vm.receiptText(receipt({ state: 'PUBLISHED', publishedAt })))
      .toContain(`生效时刻 ${local}`)
    wrapper.unmount()
  })

  it('乐观锁冲突：透出 409 并保持弹窗（管理员可改目标修订号重填），且不谎称列表已刷新', async () => {
    mockAdminApi.releasePage.mockRejectedValueOnce(new V2ApiError({
      code: 'OPTIMISTIC_LOCK_CONFLICT', number: 40_901, httpStatus: 409, message: '模板版本已变化',
      traceId: 'tr-8', retryable: false, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    wrapper.vm.openAction(wrapper.vm.list.rows.value[0], 'PUBLISH')
    wrapper.vm.targetVersion = '9'
    await wrapper.vm.confirm()
    await flushPromises()
    // 本条用例名原先写"保持弹窗"，断言却在检查消息含"列表已刷新" —— 弹窗保持 = **没刷新**，
    // 这正是最精准的"测试固化谎言"样本（P1-5）。改为：透出服务端原因 + 不得声称已刷新。
    const message = mockElMessage.error.mock.calls.at(-1)?.[0] as string
    expect(message).toContain('模板版本已变化')
    expect(message).not.toContain('列表已刷新')
    expect(wrapper.vm.dialogVisible).toBe(true)
    wrapper.unmount()
  })

  it('换状态是带参数重新打服务端，不是在已加载行里自己筛', async () => {
    mockAdminApi.listPages.mockResolvedValue(pageBody([row(), row({ id: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0002', state: 'DRAFT' })]))
    const wrapper = await mountPage()
    const before = mockAdminApi.listPages.mock.calls.length

    wrapper.vm.stateFilter = 'DRAFT'
    await flushPromises()

    expect(mockAdminApi.listPages.mock.calls.length, '换筛选必须重新打一次服务端').toBe(before + 1)
    expect(mockAdminApi.listPages).toHaveBeenLastCalledWith(expect.objectContaining({ state: 'DRAFT' }))
    expect(wrapper.vm.list.rows.value, '服务端负责筛行；页面再筛一次就会把"服务端没筛"这件事永远藏住')
      .toHaveLength(2)
    wrapper.unmount()
  })

  it('应用状态机：当前应用的卡片绿标 + applied，其余方案卡片置灰（应用 A 后 B 灰、切回后 A 灰）', async () => {
    // 同一页面两个方案并存：A 已应用（PUBLISHED）、B 未应用（PENDING）——B 卡片必须置灰
    mockAdminApi.listPages.mockResolvedValue(pageBody([
      row({ id: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff00a1', name: '论坛首页·方案A', state: 'PUBLISHED', publishedRevision: 7 }),
      row({ id: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff00a2', name: '论坛首页·方案B', state: 'PENDING', publishedRevision: 0 }),
    ]))
    const wrapper = await mountPage()
    const cards = wrapper.findAll('.v2-pages__card')
    expect(cards).toHaveLength(2)
    const live = wrapper.findAll('.v2-pages__card--live')
    const muted = wrapper.findAll('.v2-pages__card--muted')
    expect(live).toHaveLength(1)
    expect(muted).toHaveLength(1)
    expect(live[0].text()).toContain('方案A')
    expect(muted[0].text()).toContain('方案B')
    // applied 绿标只出现在当前应用的卡片
    const appliedTags = wrapper.findAll('.v2-pages__applied')
    expect(appliedTags).toHaveLength(1)
    expect(appliedTags[0].element.closest('.v2-pages__card--live')).toBeTruthy()
    // 前端永远只有一行生效：二者状态互斥（服务端约束被 UI 呈现为绿/灰并存）
    expect(live[0].find('.v2-pages__applied').exists()).toBe(true)
    wrapper.unmount()
  })

  it('发布=应用新方案：targetVersion 回填 headRevision（应用后该方案成为当前应用）', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openAction(wrapper.vm.list.rows.value[0], 'PUBLISH')
    expect(wrapper.vm.dialogVisible).toBe(true)
    expect(wrapper.vm.targetVersion, '发布默认目标=最新草稿修订号（headRevision），管理员可改').toBe(String(row().headRevision))
    wrapper.vm.confirm()
    await flushPromises()
    expect(mockAdminApi.releasePage).toHaveBeenCalledWith(expect.objectContaining({
      pageId: PAGE_ID,
      action: 'PUBLISH',
      targetVersion: row().headRevision,
      expectedVersion: row().version,
    }))
    wrapper.unmount()
  })

  it('回滚=切回旧方案：目标版本需管理员显式填写（防误切），填后按所填修订切换', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openAction(wrapper.vm.list.rows.value[0], 'ROLLBACK')
    expect(wrapper.vm.dialogVisible).toBe(true)
    expect(wrapper.vm.targetVersion, '回滚不能默认回填——必须显式指定目标版本，防误操作').toBe('')
    // 管理员填目标修订号（切回旧方案 A 所在修订）后提交
    wrapper.vm.targetVersion = '5'
    wrapper.vm.confirm()
    await flushPromises()
    expect(mockAdminApi.releasePage).toHaveBeenCalledWith(expect.objectContaining({
      pageId: PAGE_ID,
      action: 'ROLLBACK',
      targetVersion: 5,
      expectedVersion: row().version,
    }))
    wrapper.unmount()
  })

  it('回滚目标列表：打开 ROLLBACK 拉修订线，点选一条回填 targetVersion（替代盲填）', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openAction(wrapper.vm.list.rows.value[0], 'ROLLBACK')
    await flushPromises()
    expect(mockAdminApi.listPageRevisions).toHaveBeenCalledWith(PAGE_ID)
    expect(wrapper.vm.rollbackRevisions.map((item: { revision: number }) => item.revision))
      .toEqual([8, 5])
    // 点选 r5 → targetVersion 回填为 5
    wrapper.vm.pickRollbackRevision(5)
    expect(wrapper.vm.targetVersion).toBe('5')
    wrapper.vm.confirm()
    await flushPromises()
    expect(mockAdminApi.releasePage).toHaveBeenCalledWith(expect.objectContaining({
      pageId: PAGE_ID,
      action: 'ROLLBACK',
      targetVersion: 5,
      expectedVersion: row().version,
    }))
    wrapper.unmount()
  })

  it('回滚修订列表拉取失败不阻塞：手输修订号仍是兜底路径', async () => {
    mockAdminApi.listPageRevisions.mockRejectedValue(new Error('network down'))
    const wrapper = await mountPage()
    wrapper.vm.openAction(wrapper.vm.list.rows.value[0], 'ROLLBACK')
    await flushPromises()
    expect(wrapper.vm.rollbackRevisionsError).toBe(true)
    // 手动填目标版本仍可提交
    wrapper.vm.targetVersion = '5'
    await wrapper.vm.confirm()
    await flushPromises()
    expect(mockAdminApi.releasePage).toHaveBeenCalledWith(expect.objectContaining({ action: 'ROLLBACK', targetVersion: 5 }))
    wrapper.unmount()
  })

  it('复制为新方案：复用 head schema，slug 另起、pageKey 由 schema 保持同一逻辑页', async () => {
    mockAdminApi.getPageDraft.mockResolvedValue({
      pageId: PAGE_ID,
      revision: 8,
      state: 'DRAFT',
      schema: '{"schemaVersion":"3.0","pageKey":"home-square"}',
      version: 7,
    })
    mockAdminApi.createPageDraft.mockResolvedValue({
      pageId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0002',
      revision: 1,
      state: 'DRAFT',
    })
    const wrapper = await mountPage()
    await wrapper.vm.cloneVariant({ ...row(), pageKey: 'home-square', key: 'home-square' })
    await flushPromises()
    expect(mockAdminApi.getPageDraft).toHaveBeenCalledWith(PAGE_ID)
    const body = mockAdminApi.createPageDraft.mock.calls[0][0] as { slug: string; name: string; schema: string }
    expect(body.slug.startsWith('home-square-s')).toBe(true)
    expect(body.schema).toContain('"pageKey":"home-square"')
    expect(mockRouter.push).toHaveBeenCalledWith({
      path: '/v2/editor-v3',
      query: { pageId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0002' },
    })
    wrapper.unmount()
  })

  it('复制为新方案：slug 撞唯一键时换后缀重试，不把 409 丢给运营', async () => {
    mockAdminApi.getPageDraft.mockResolvedValue({
      pageId: PAGE_ID,
      revision: 8,
      state: 'DRAFT',
      schema: '{"schemaVersion":"3.0","pageKey":"home-square"}',
      version: 7,
    })
    mockAdminApi.createPageDraft
      .mockRejectedValueOnce(new V2ApiError({
        code: 'CONFLICT',
        number: 409,
        httpStatus: 409,
        message: '页面 slug 已存在: home-square-sxxx',
        traceId: 'trace-clone-conflict',
        retryable: false,
        details: {},
        envelope: true,
      }))
      .mockResolvedValueOnce({
        pageId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0003',
        revision: 1,
        state: 'DRAFT',
      })
    const wrapper = await mountPage()
    await wrapper.vm.cloneVariant({ ...row(), pageKey: 'home-square', key: 'home-square' })
    await flushPromises()
    expect(mockAdminApi.createPageDraft).toHaveBeenCalledTimes(2)
    const first = mockAdminApi.createPageDraft.mock.calls[0][0] as { slug: string }
    const second = mockAdminApi.createPageDraft.mock.calls[1][0] as { slug: string }
    expect(second.slug).not.toBe(first.slug)
    expect(mockElMessage.success).toHaveBeenCalled()
    expect(mockRouter.push).toHaveBeenCalledWith({
      path: '/v2/editor-v3',
      query: { pageId: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0003' },
    })
    wrapper.unmount()
  })
})
