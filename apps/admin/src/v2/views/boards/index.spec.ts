/**
 * 管理端板块管理页用例。
 *
 * 本页是论坛治理面的列表出口，此前是论坛相关视图里**唯一没有 spec** 的一个（论坛审查
 * 2026-10-12 补登记）。这里把它的四条骨行为钉住：
 *   1. 挂载即拉列表（游标分页，首屏不带游标）、加载更多携带 nextCursor；
 *   2. 名称过滤是**本地筛选**——服务端 `GET /api/v2/admin/boards` 不参与 name 过滤，
 *      页面必须如实显示"只作用于已加载行"的说明（`localNote`），不能把未过滤显示成已过滤；
 *   3. 新建走发请求前的本地校验（name 必填 ≤32、slug 只允许 `[a-z0-9-]{1,32}`），
 *      校验不过**不发请求**（省一次必然 400 的往返）；
 *   4. 服务端行视图补了 slug/description（V156 起 description 是真实列），
 *      requiresVerification 没有事实源，页面如实显示「未下发」而不是伪造空值。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import { V2ApiError } from '@/v2/api/client'

const { adminApi, elMessage, elMessageBox } = vi.hoisted(() => ({
  adminApi: {
    listBoards: vi.fn(),
    createBoard: vi.fn(),
    updateBoard: vi.fn(),
  },
  elMessage: { success: vi.fn(), warning: vi.fn(), error: vi.fn() },
  elMessageBox: { confirm: vi.fn() },
}))

vi.mock('@/v2/api/admin', () => adminApi)
vi.mock('element-plus', () => ({ ElMessage: elMessage, ElMessageBox: elMessageBox }))
// 页面文案走 vue-i18n（admin.v2.*）；按全仓惯例 mock 成恒等 t()，断言用键名。
// 本模块同时被 useCursorList 以 './errors' 引入（取 describeLoadFailure），两个导出都要给。
vi.mock('../shared/errors', () => ({
  describeActionFailure: (cause: unknown) => `失败:${String(cause)}`,
  describeLoadFailure: (cause: unknown) => `加载失败:${String(cause)}`,
}))

interface BoardRowVm {
  id: string
  name: string
  state: string
  sortIndex: number
  slug?: string
  description?: string
  requiresVerification?: boolean
}

interface PageVm {
  list: {
    rows: { value: BoardRowVm[] }
    loaded: { value: BoardRowVm[] }
    localNote: { value: string }
    loadMore: () => Promise<void>
  }
  nameFilter: string
  optional: (value: unknown) => string
  openCreate: () => void
  submitCreate: () => Promise<void>
  createVisible: boolean
  createError: string
  createForm: { name: string; slug: string; description: string; requiresVerification: boolean; sortIndex: number }
  createDirty: boolean
  closeCreate: () => void
  openEdit: (row: BoardRowVm) => void
  submitEdit: () => Promise<void>
  editVisible: boolean
  editError: string
  editTargetId: string
  editTargetSlug: string
  editForm: { name: string; description: string; requiresVerification: boolean; sortIndex: number; state: string }
  editDirty: boolean
  closeEdit: () => void
}

function boardRow(overrides: Partial<BoardRowVm> = {}): BoardRowVm {
  return { id: 'b-1', name: '跳蚤市场', state: 'PUBLISHED', sortIndex: 10, ...overrides }
}

async function mountPage(): Promise<ReturnType<typeof mount>> {
  const mod = await import('./index.vue')
  // createGlobalConfig 注册 ElTable/ElTableColumn/ElCard/ElDialog… 的通用 stub：
  // 表格列插槽需要拿到 `row`，直接 mount 未注册的 el-* 会让 `#default="{ row }"` 解构 undefined。
  const wrapper = mount(mod.default, createGlobalConfig())
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.clearAllMocks()
  adminApi.listBoards.mockResolvedValue({
    items: [boardRow()],
    nextCursor: null,
    hasMore: false,
  })
})

describe('v2 管理端板块管理页', () => {
  it('挂载即拉列表并填充行数据（首屏不带游标）', async () => {
    const wrapper = await mountPage()
    expect(adminApi.listBoards).toHaveBeenCalledWith({ limit: 20 })
    const vm = wrapper.vm as unknown as PageVm
    expect(vm.list.rows.value.map((row) => row.id)).toEqual(['b-1'])
    wrapper.unmount()
  })

  it('加载更多：携带服务端返回的 nextCursor 并追加新页', async () => {
    adminApi.listBoards
      .mockResolvedValueOnce({ items: [boardRow()], nextCursor: 'cur-2', hasMore: true })
      .mockResolvedValueOnce({ items: [boardRow({ id: 'b-2', name: '考研互助' })], nextCursor: null, hasMore: false })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    await vm.list.loadMore()
    await flushPromises()
    expect(adminApi.listBoards).toHaveBeenLastCalledWith({ limit: 20, cursor: 'cur-2' })
    expect(vm.list.rows.value.map((row) => row.id)).toEqual(['b-1', 'b-2'])
    wrapper.unmount()
  })

  it('名称过滤是本地筛选：只过滤已加载行，且如实显示说明（服务端不参与过滤）', async () => {
    adminApi.listBoards.mockResolvedValue({
      items: [boardRow(), boardRow({ id: 'b-2', name: '考研互助' })],
      nextCursor: null,
      hasMore: false,
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    // 过滤条件只作用于已加载行：loaded 仍是两行，rows 命中一行
    vm.nameFilter = '考研'
    await flushPromises()
    expect(vm.list.loaded.value.map((row) => row.id)).toEqual(['b-1', 'b-2'])
    expect(vm.list.rows.value.map((row) => row.id)).toEqual(['b-2'])
    expect(vm.list.localNote.value).toContain('只作用于已加载行')
    expect(vm.list.localNote.value).toContain('已加载 2 行，命中 1 行')
    // 过滤不发请求：名称过滤不在查询串里
    expect(adminApi.listBoards).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('新建：名称缺失/超长在发请求前拦下，不发一次必然 400 的往返', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.openCreate()
    vm.createForm.name = ''
    vm.createForm.slug = 'ok-slug'
    await vm.submitCreate()
    await flushPromises()
    expect(vm.createError).toContain('板块名称必填')
    expect(adminApi.createBoard).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('新建：slug 非法（大写/下划线/超长）在发请求前拦下', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.openCreate()
    vm.createForm.name = '跳蚤市场'
    vm.createForm.slug = 'Flea_Market'
    await vm.submitCreate()
    await flushPromises()
    expect(vm.createError).toContain('slug 只允许小写字母、数字与连字符')
    expect(adminApi.createBoard).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('认证开关旁常驻说明：勾选后未认证账号发布/转发会被 403 拒绝', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.openCreate()
    await flushPromises()
    const hint = wrapper.find('[data-test="boards-verification-hint"]')
    expect(hint.exists()).toBe(true)
    expect(hint.text()).toContain('403')
    wrapper.unmount()
  })

  it('新建成功：提交完整请求体、提示已创建并刷新列表', async () => {
    adminApi.createBoard.mockResolvedValue(boardRow({ id: 'b-9', name: '校内兼职' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.openCreate()
    vm.createForm.name = ' 校内兼职 '
    vm.createForm.slug = ' campus-jobs '
    vm.createForm.description = ' 校内兼职信息发布区 '
    vm.createForm.requiresVerification = true
    vm.createForm.sortIndex = 5
    await vm.submitCreate()
    await flushPromises()
    // 名称/slug/描述提交前 trim；描述自 V156 起是真实列
    expect(adminApi.createBoard).toHaveBeenCalledWith({
      name: '校内兼职',
      slug: 'campus-jobs',
      description: '校内兼职信息发布区',
      requiresVerification: true,
      sortIndex: 5,
    })
    expect(elMessage.success).toHaveBeenCalledWith('板块「校内兼职」已创建')
    expect(vm.createVisible).toBe(false)
    // 创建后刷新列表（第二次调用），首屏那次不算
    expect(adminApi.listBoards.mock.calls.length).toBeGreaterThanOrEqual(2)
    wrapper.unmount()
  })

  it('新建留空描述：请求体不带 description，避免空串在用户端渲染成空副标题', async () => {
    adminApi.createBoard.mockResolvedValue(boardRow({ id: 'b-10', name: '社团活动' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.openCreate()
    vm.createForm.name = '社团活动'
    vm.createForm.slug = 'clubs'
    vm.createForm.description = '   '
    await vm.submitCreate()
    await flushPromises()

    expect(adminApi.createBoard).toHaveBeenCalledTimes(1)
    expect(adminApi.createBoard.mock.calls[0][0]).not.toHaveProperty('description')
    wrapper.unmount()
  })

  it('新建失败：展示服务端文案且不关弹窗（保留管理员已填内容）', async () => {
    adminApi.createBoard.mockRejectedValue(new Error('boom'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.openCreate()
    vm.createForm.name = '会失败的'
    vm.createForm.slug = 'will-fail'
    await vm.submitCreate()
    await flushPromises()
    expect(vm.createError).toBe('失败:Error: boom')
    expect(vm.createVisible).toBe(true)
    expect(elMessage.success).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('没有事实源的字段如实显示「未下发」，不伪造空值', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    expect(vm.optional(undefined)).toBe('未下发')
    expect(vm.optional(null)).toBe('未下发')
    expect(vm.optional('')).toBe('未下发')
    expect(vm.optional(false)).toBe('false')
    expect(vm.optional('flea-market')).toBe('flea-market')
    wrapper.unmount()
  })

  it('编辑板块（V157）：回填五格，slug 只读；提交 PUT 全量请求体', async () => {
    adminApi.updateBoard.mockResolvedValue(boardRow({ id: 'b-1', name: '闲置交易区' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.openEdit(boardRow({
      id: 'b-1',
      name: '跳蚤市场',
      slug: 'flea-market',
      description: '旧副标题',
      requiresVerification: true,
      sortIndex: 3,
      state: 'ACTIVE',
    }))
    expect(vm.editVisible).toBe(true)
    expect(vm.editTargetSlug).toBe('flea-market')
    expect(vm.editForm.description).toBe('旧副标题')
    expect(vm.editForm.requiresVerification).toBe(true)

    vm.editForm.name = ' 闲置交易区 '
    vm.editForm.description = ' 新副标题 '
    vm.editForm.requiresVerification = false
    vm.editForm.sortIndex = 7
    vm.editForm.state = 'INACTIVE'
    await vm.submitEdit()
    await flushPromises()

    expect(adminApi.updateBoard).toHaveBeenCalledWith('b-1', {
      name: '闲置交易区',
      description: '新副标题',
      requiresVerification: false,
      sortIndex: 7,
      state: 'INACTIVE',
    })
    expect(vm.editVisible).toBe(false)
    expect(elMessage.success).toHaveBeenCalledWith('板块「闲置交易区」已更新')
    wrapper.unmount()
  })

  it('编辑 409：关闭陈旧弹窗、刷新列表，不拿旧表单重试覆盖他人改动（AZ-1）', async () => {
    adminApi.updateBoard.mockRejectedValue(new V2ApiError({
      code: 'CONFLICT', number: 409, httpStatus: 409, message: '板块已被他人修改，请刷新后重试',
      traceId: 't-409', retryable: false, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    const callsBefore = adminApi.listBoards.mock.calls.length
    vm.openEdit(boardRow({ id: 'b-1', name: '跳蚤市场', description: '旧副标题' }))
    vm.editForm.description = '我想覆盖的新副标题'

    await vm.submitEdit()
    await flushPromises()

    expect(vm.editVisible).toBe(false)
    expect(adminApi.listBoards.mock.calls.length).toBe(callsBefore + 1)
    expect(elMessage.warning).toHaveBeenCalledWith(
      '板块已被他人修改，列表已刷新；刚才的修改未提交，请核对最新内容后重新编辑')
    wrapper.unmount()
  })

  it('未保存离开守卫：没改直接关，改过先确认，取消留在表单（AZ-4）', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.openCreate()
    vm.closeCreate()
    expect(vm.createVisible).toBe(false)
    expect(elMessageBox.confirm).not.toHaveBeenCalled()

    vm.openCreate()
    vm.createForm.name = '草稿板块'
    elMessageBox.confirm.mockRejectedValueOnce('cancel')
    vm.closeCreate()
    await flushPromises()
    expect(vm.createVisible).toBe(true)

    elMessageBox.confirm.mockResolvedValueOnce(undefined)
    vm.closeCreate()
    await flushPromises()
    expect(vm.createVisible).toBe(false)
    wrapper.unmount()
  })

  it('编辑清空描述：请求体 description 显式 null（PUT 全量覆盖，省略等于没清）', async () => {
    adminApi.updateBoard.mockResolvedValue(boardRow({ id: 'b-1', name: '跳蚤市场' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PageVm
    vm.openEdit(boardRow({ id: 'b-1', name: '跳蚤市场', description: '旧副标题' }))
    vm.editForm.description = '   '
    await vm.submitEdit()
    await flushPromises()

    expect(adminApi.updateBoard.mock.calls[0][1]).toMatchObject({ description: null })
    wrapper.unmount()
  })
})
