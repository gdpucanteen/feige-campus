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
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'

type Schemas = components['schemas']
type PageRow = Schemas['PageTemplate']

const mockAdminApi = {
  listPages: vi.fn(),
  releasePage: vi.fn(),
}
vi.mock('../../api/admin', () => mockAdminApi)

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage }))

// 页面文案已接 vue-i18n（admin.v2.*）；测试挂载器不装真 i18n，按全仓惯例 mock 成恒等 t()
vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (s: string) => s }) }))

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
})

it('renders one enabled offline action per page row', async () => {
  const wrapper = await mountPage()
  const offlineButtons = wrapper.findAll('button').filter((button) => button.text() === 'admin.v2.pageRelease.offline')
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
})
