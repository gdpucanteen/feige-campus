/**
 * 积分商城管理页（V135）交互测试。
 *
 * 钉子钉在三类事实上：
 * ① 「缺席 ≠ 0」：不限量库存在契约里是字段缺席，页面必须显示"不限量"而不是 0/0；
 * ② 按钮与状态机同源：只有待核销（REDEEMED）行给撤销入口——已核销的东西已经给出去了，
 *    放一个必然 409 的按钮等于骗管理员；这条用真实渲染的 DOM 断，而不是只调谓词；
 * ③ 写动作的理由必填 + 幂等：本地先拦的是"必然 400/必然审计失败"的那一类，
 *    连点按住（busy 先置位再 await）只发一次核销。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { defineComponent } from 'vue'
import { createGlobalConfig } from '@/test/mount-helper'
import { V2ApiError } from '../../api/client'

const mockAdminApi = {
  listRewards: vi.fn(),
  createReward: vi.fn(),
  updateReward: vi.fn(),
  listRewardRedemptions: vi.fn(),
  fulfillReward: vi.fn(),
  cancelRewardRedemption: vi.fn(),
}
vi.mock('../../api/admin', () => mockAdminApi)

// P1-08：目录/核销两个 tab 按独立权限键显隐；用可控键集替代真实 /auth/permissions。
const permissionState = vi.hoisted(() => ({ keys: new Set<string>() }))
vi.mock('../../shared/permissions', () => ({
  usePermissions: () => ({
    has: (permission?: string | readonly string[]) => {
      if (permission === undefined) return true
      if (Array.isArray(permission)) return permission.some(key => permissionState.keys.has(key))
      return permissionState.keys.has(permission)
    },
    reloadPermissions: () => Promise.resolve(),
  }),
}))

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
const mockElMessageBox = { prompt: vi.fn(), confirm: vi.fn(), alert: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage, ElMessageBox: mockElMessageBox }))

const REWARD_ID = '0198bbbb-1111-7aaa-8ccc-dddddddddddd'
const REDEMPTION_ID = '0198cccc-2222-7bbb-8ccc-dddddddddddd'

function reward(overrides: Record<string, unknown> = {}) {
  return {
    id: REWARD_ID, code: 'MUG', name: '马克杯', costPoints: 400, stockTotal: 10, stockUsed: 2,
    perAccountLimit: 3, state: 'ACTIVE', startsAt: '2026-10-01T00:00:00Z',
    expiresAt: '2026-12-31T00:00:00Z', createdAt: '2026-10-01T00:00:00Z',
    updatedAt: '2026-10-30T00:00:00Z', version: 2, ...overrides,
  }
}

function redemption(overrides: Record<string, unknown> = {}) {
  return {
    id: REDEMPTION_ID, accountId: '0198dddd-3333-7ccc-8ccc-dddddddddddd', rewardCode: 'MUG',
    rewardName: '马克杯', costPoints: 400, claimCode: 'ABCDEFGH', state: 'REDEEMED',
    createdAt: '2026-10-31T08:00:00Z', ...overrides,
  }
}

function page(items: Record<string, unknown>[], nextCursor: string | null = null, hasMore = false) {
  return { items, nextCursor, hasMore }
}

/**
 * 表格列的 stub 行：把列插槽真的渲染出来，v-if 才会被求值。
 * 共享 stub 行不含积分商城字段，所以这里按用例注入形状（只影响本次 mount）。
 */
async function mountPage(row: Record<string, unknown>) {
  const mod = await import('./index.vue')
  const ElTableColumn = defineComponent({
    data: () => ({ row }),
    template: '<div class="el-table-column"><slot :row="row" :index="0" /></div>',
  })
  const wrapper = mount(mod.default, createGlobalConfig({ stubs: { ElTableColumn } }))
  await flushPromises()
  return wrapper
}

function apiError(message: string, code = 'VALIDATION_FAILED') {
  return new V2ApiError({
    code, number: 10_000, httpStatus: 400, message, traceId: 'tr-reward',
    retryable: false, details: {}, envelope: true,
  })
}

beforeEach(() => {
  vi.resetAllMocks()
  permissionState.keys.clear()
  permissionState.keys.add('growth.rewards')
  permissionState.keys.add('growth.redemptions')
  mockAdminApi.listRewards.mockResolvedValue({ rewards: [reward()] })
  mockAdminApi.listRewardRedemptions.mockResolvedValue(page([redemption()]))
  mockAdminApi.createReward.mockResolvedValue(reward())
  mockAdminApi.updateReward.mockResolvedValue(reward({ state: 'CLOSED' }))
  mockAdminApi.fulfillReward.mockResolvedValue(redemption({ state: 'FULFILLED', fulfilledAt: '2026-11-01T02:00:00Z' }))
  mockAdminApi.cancelRewardRedemption.mockResolvedValue(redemption({ state: 'CANCELLED' }))
})

describe('积分商城管理页（V135）', () => {
  it('首屏两路都打服务端：目录一次拉全，队列带 limit', async () => {
    const wrapper = await mountPage(reward())
    expect(mockAdminApi.listRewards).toHaveBeenCalledTimes(1)
    expect(mockAdminApi.listRewards).toHaveBeenLastCalledWith(undefined)
    expect(mockAdminApi.listRewardRedemptions).toHaveBeenLastCalledWith(expect.objectContaining({ limit: 20 }))
    expect(wrapper.vm.catalogRows).toHaveLength(1)
    wrapper.unmount()
  })

  it('目录状态筛选是服务端筛选：改条件就重打（不是本地响应式摆设）', async () => {
    const wrapper = await mountPage(reward())
    mockAdminApi.listRewards.mockClear()
    wrapper.vm.catalogState = 'CLOSED'
    await wrapper.vm.loadCatalog()
    await flushPromises()
    expect(mockAdminApi.listRewards).toHaveBeenLastCalledWith('CLOSED')
    wrapper.unmount()
  })

  it('目录响应缺 rewards 字段：按空目录处理，不把整页渲染打崩', async () => {
    const wrapper = await mountPage(reward())
    // 解包少一个键（网关截断、灰度期字段未上线）时，旧实现把 undefined 塞进 catalogRows，
    // 模板里的 catalogRows.length 直接 TypeError → 整页"页面出错了"。这里必须退化成空态。
    mockAdminApi.listRewards.mockResolvedValueOnce({} as never)
    await wrapper.vm.loadCatalog()
    await flushPromises()
    expect(wrapper.vm.catalogRows).toEqual([])
    expect(wrapper.vm.catalogError).toBe('')
    expect(wrapper.text()).not.toContain('页面出错了')
    wrapper.unmount()
  })

  it('目录读失败：行清空 + 错误原话透出（留着上一批行会让管理员改错对象）', async () => {
    const wrapper = await mountPage(reward())
    mockAdminApi.listRewards.mockRejectedValueOnce(apiError('无权访问该学校目录', 'ACCESS_DENIED'))
    await wrapper.vm.loadCatalog()
    await flushPromises()
    expect(wrapper.vm.catalogRows).toHaveLength(0)
    expect(wrapper.vm.catalogError).toContain('无权访问该学校目录')
    wrapper.unmount()
  })

  it('不限量=字段缺席：显示「不限量」，绝不显示 0/0', async () => {
    const wrapper = await mountPage({ ...reward(), stockTotal: undefined })
    expect(wrapper.find('[data-testid="reward-stock-unlimited"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="reward-stock-count"]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('soldOut 只在有上限时有意义：缺席=不限量永不售罄，用满才亮色', async () => {
    const wrapper = await mountPage(reward())
    expect(wrapper.vm.soldOut({ ...reward(), stockTotal: undefined } as never)).toBe(false)
    expect(wrapper.vm.soldOut({ ...reward(), stockTotal: 10, stockUsed: 10 } as never)).toBe(true)
    expect(wrapper.vm.soldOut({ ...reward(), stockTotal: 10, stockUsed: 2 } as never)).toBe(false)
    expect(wrapper.vm.rewardStateText('ACTIVE')).toBe('上架中')
    expect(wrapper.vm.rewardStateText('CLOSED')).toBe('已下架')
    expect(wrapper.vm.redemptionStateText('REDEEMED')).toBe('待核销')
    expect(wrapper.vm.redemptionStateText('FULFILLED')).toBe('已核销')
    expect(wrapper.vm.redemptionStateText('CANCELLED')).toBe('已撤销')
    wrapper.unmount()
  })

  it('时间窗三态都说得清：长期/立即开始/不过期', async () => {
    const wrapper = await mountPage(reward())
    expect(wrapper.vm.windowText({ ...reward(), startsAt: undefined, expiresAt: undefined } as never)).toBe('长期有效')
    expect(wrapper.vm.windowText({ ...reward(), startsAt: undefined, expiresAt: '2026-12-31T00:00:00Z' } as never))
      .toContain('立即开始')
    expect(wrapper.vm.windowText({ ...reward(), startsAt: '2026-10-01T00:00:00Z', expiresAt: undefined } as never))
      .toContain('不过期')
    expect(wrapper.vm.windowText(reward() as never)).toContain('→')
    // 每人限兑的渲染走 i18n 插值，不是把数字裸拼在页面上
    expect(wrapper.text()).toContain('每人 3 次')
    wrapper.unmount()
  })

  it('只有待核销行给撤销入口：已核销/已撤销行渲染后 DOM 里不许有这个按钮', async () => {
    const fulfilled = await mountPage(redemption({ state: 'FULFILLED' }))
    fulfilled.vm.tab = 'redemptions'
    await flushPromises()
    expect(fulfilled.find('[data-testid="redemption-cancel"]').exists()).toBe(false)
    fulfilled.unmount()

    const cancelled = await mountPage(redemption({ state: 'CANCELLED' }))
    cancelled.vm.tab = 'redemptions'
    await flushPromises()
    expect(cancelled.find('[data-testid="redemption-cancel"]').exists()).toBe(false)
    cancelled.unmount()

    const pending = await mountPage(redemption({ state: 'REDEEMED' }))
    pending.vm.tab = 'redemptions'
    await flushPromises()
    expect(pending.find('[data-testid="redemption-cancel"]').exists()).toBe(true)
    pending.unmount()
  })

  describe('新建校验链：本地只拦必然失败的那一类', () => {
    it.each([
      ['编码为空', { code: '' }, '请填写奖励编码'],
      ['名称为空', { name: '' }, '请填写奖励名称'],
      ['积分非法', { costPoints: 'abc' }, '所需积分'],
      ['零/负积分', { costPoints: '0' }, '所需积分'],
      ['理由为空', { reason: '  ' }, '请填写操作理由'],
    ])('拒绝：%s', async (_label, patch, expected) => {
      const wrapper = await mountPage(reward())
      wrapper.vm.openCreate()
      Object.assign(wrapper.vm.form, { code: 'MUG', name: '马克杯', costPoints: '400', reason: '新生礼包上架' }, patch)
      await wrapper.vm.submitForm()
      await flushPromises()
      expect(mockAdminApi.createReward).not.toHaveBeenCalled()
      expect(wrapper.vm.formError).toContain(expected)
      expect(wrapper.vm.formVisible).toBe(true)
      wrapper.unmount()
    })
  })

  it('新建成功：编码转大写、说明留空即缺席、成功后关窗重拉', async () => {
    const wrapper = await mountPage(reward())
    wrapper.vm.openCreate()
    Object.assign(wrapper.vm.form, {
      code: ' mug ', name: ' 马克杯 ', description: '  ', costPoints: '400', stockTotal: '10',
      perAccountLimit: '3', startsAt: '2026-11-01T00:00:00Z', expiresAt: '2026-12-31T00:00:00Z',
      state: '' as const, reason: ' 新生礼包上架 ',
    })
    await wrapper.vm.submitForm()
    await flushPromises()

    expect(mockAdminApi.createReward).toHaveBeenCalledTimes(1)
    const body = mockAdminApi.createReward.mock.calls[0][0] as Record<string, unknown>
    expect(body).toMatchObject({ code: 'MUG', name: '马克杯', costPoints: 400, stockTotal: 10,
      perAccountLimit: 3, reason: '新生礼包上架' })
    // 上线形状（JSON 序列化后）里这些键必须真的缺席：服务端把空串当"改写为空"、把 '' 当非法枚举
    const wire = JSON.parse(JSON.stringify(body)) as Record<string, unknown>
    expect('description' in wire).toBe(false)
    expect('state' in wire).toBe(false)
    expect(mockElMessage.success).toHaveBeenCalledWith('已新建奖励')
    expect(wrapper.vm.formVisible).toBe(false)
    expect(mockAdminApi.listRewards).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('新建窗口时间：带本地偏移的选择器值先还原绝对时刻，再转 UTC ISO，不把本地墙钟标成 Z', async () => {
    const wrapper = await mountPage(reward())
    wrapper.vm.openCreate()
    Object.assign(wrapper.vm.form, {
      code: 'MUG', name: '马克杯', costPoints: '400', stockTotal: '10', perAccountLimit: '3',
      startsAt: '2026-11-01T09:00:00+08:00', expiresAt: '2026-12-31T23:59:59+08:00',
      state: '' as const, reason: '新生礼包上架',
    })
    await wrapper.vm.submitForm()
    await flushPromises()
    const body = mockAdminApi.createReward.mock.calls[0][0] as Record<string, unknown>
    expect(body.startsAt).toBe('2026-11-01T01:00:00Z')
    expect(body.expiresAt).toBe('2026-12-31T15:59:59Z')
    wrapper.unmount()
  })

  it('新建勾选不限量：库存字段缺席（而不是 0）', async () => {
    const wrapper = await mountPage(reward())
    wrapper.vm.openCreate()
    Object.assign(wrapper.vm.form, { code: 'MUG', name: '马克杯', costPoints: '400', stockTotal: '',
      stockUnlimited: true, perAccountLimit: '1', reason: '长期供应' })
    await wrapper.vm.submitForm()
    await flushPromises()
    const body = mockAdminApi.createReward.mock.calls[0][0] as Record<string, unknown>
    expect('stockTotal' in JSON.parse(JSON.stringify(body))).toBe(false)
    wrapper.unmount()
  })

  it('库存 0 是真 0（一件都不给），不许静默变成不限量；乱填文本被本地拦下', async () => {
    const wrapper = await mountPage(reward())
    wrapper.vm.openCreate()
    Object.assign(wrapper.vm.form, { code: 'MUG', name: '马克杯', costPoints: '400', stockTotal: '0',
      stockUnlimited: false, perAccountLimit: '1', reason: '样品先挂不卖' })
    await wrapper.vm.submitForm()
    await flushPromises()
    const body = mockAdminApi.createReward.mock.calls[0][0] as Record<string, unknown>
    expect(body.stockTotal).toBe(0)

    mockAdminApi.createReward.mockClear()
    wrapper.vm.form.stockTotal = 'abc'
    await wrapper.vm.submitForm()
    await flushPromises()
    expect(mockAdminApi.createReward).not.toHaveBeenCalled()
    expect(wrapper.vm.formError).toContain('库存')
    wrapper.unmount()
  })

  it('编辑：预填回填库存上限与不限量勾选，清空库存要以 stockUnlimited=true 明说', async () => {
    const wrapper = await mountPage(reward())
    wrapper.vm.openEdit(reward({ stockTotal: null, stockUsed: 7 }) as never)
    expect(wrapper.vm.formMode).toBe('edit')
    expect(wrapper.vm.form.stockUnlimited).toBe(true)
    expect(wrapper.vm.form.state).toBe('ACTIVE')

    Object.assign(wrapper.vm.form, { stockTotal: '', stockUnlimited: true, state: 'CLOSED',
      reason: '门店暂停自取' })
    await wrapper.vm.submitForm()
    await flushPromises()

    expect(mockAdminApi.updateReward).toHaveBeenCalledTimes(1)
    const [id, body] = mockAdminApi.updateReward.mock.calls[0] as [string, Record<string, unknown>]
    expect(id).toBe(REWARD_ID)
    expect(body).toMatchObject({ stockUnlimited: true, state: 'CLOSED', reason: '门店暂停自取' })
    const wire = JSON.parse(JSON.stringify(body)) as Record<string, unknown>
    expect('stockTotal' in wire).toBe(false)
    // 编辑不改编码：code 是目录身份，改了等于新建一行
    expect('code' in wire).toBe(false)
    expect(mockElMessage.success).toHaveBeenCalledWith('已保存')
    wrapper.unmount()
  })

  it('上下架要理由：管理员在确认框里放弃就不发请求', async () => {
    mockElMessageBox.prompt.mockRejectedValueOnce(new Error('cancel'))
    const wrapper = await mountPage(reward())
    await wrapper.vm.toggleShelf(reward() as never, 'CLOSED')
    await flushPromises()
    expect(mockAdminApi.updateReward).not.toHaveBeenCalled()

    mockElMessageBox.prompt.mockResolvedValueOnce({ value: ' 奖品到货前暂停 ' })
    await wrapper.vm.toggleShelf(reward() as never, 'CLOSED')
    await flushPromises()
    expect(mockAdminApi.updateReward).toHaveBeenLastCalledWith(REWARD_ID,
      { state: 'CLOSED', reason: '奖品到货前暂停' })
    wrapper.unmount()
  })

  describe('到店核销', () => {
    it('信息不全不发请求：核销码与理由都是必填', async () => {
      const wrapper = await mountPage(redemption())
      wrapper.vm.tab = 'redemptions'
      Object.assign(wrapper.vm.fulfillForm, { claimCode: 'ABC', reason: '' })
      await wrapper.vm.fulfill()
      await flushPromises()
      expect(mockAdminApi.fulfillReward).not.toHaveBeenCalled()
      expect(mockElMessage.error).toHaveBeenCalledWith('请填写完整核销码和操作理由')

      Object.assign(wrapper.vm.fulfillForm, { claimCode: 'ABCDEFGH', reason: 'x' })
      await wrapper.vm.fulfill()
      await flushPromises()
      expect(mockAdminApi.fulfillReward).not.toHaveBeenCalled()
      wrapper.unmount()
    })

    it('成功：码转大写进用例、表单清空、队列重拉；连点只发一次', async () => {
      const wrapper = await mountPage(redemption())
      wrapper.vm.tab = 'redemptions'
      Object.assign(wrapper.vm.fulfillForm, { claimCode: ' abcd1234 ', reason: '本人到店自取' })

      const first = wrapper.vm.fulfill()
      const second = wrapper.vm.fulfill()
      await Promise.all([first, second])
      await flushPromises()

      expect(mockAdminApi.fulfillReward).toHaveBeenCalledTimes(1)
      expect(mockAdminApi.fulfillReward).toHaveBeenCalledWith(
        { claimCode: 'ABCD1234', reason: '本人到店自取' })
      expect(mockElMessage.success).toHaveBeenCalledWith(expect.stringContaining('马克杯'))
      expect(wrapper.vm.fulfillForm.claimCode).toBe('')
      expect(wrapper.vm.fulfillBusy).toBe(false)
      expect(mockAdminApi.listRewardRedemptions).toHaveBeenCalledTimes(2)
      wrapper.unmount()
    })

    it('失败：服务端原话透出，表单不清空、不误报成功', async () => {
      mockAdminApi.fulfillReward.mockRejectedValueOnce(apiError('核销码不属于本校', 'RESOURCE_NOT_FOUND'))
      const wrapper = await mountPage(redemption())
      Object.assign(wrapper.vm.fulfillForm, { claimCode: 'ABCDEFGH', reason: '到店自取' })
      await wrapper.vm.fulfill()
      await flushPromises()
      expect(mockElMessage.error).toHaveBeenCalledWith(expect.stringContaining('核销码不属于本校'))
      expect(mockElMessage.success).not.toHaveBeenCalled()
      expect(wrapper.vm.fulfillForm.claimCode).toBe('ABCDEFGH')
      wrapper.unmount()
    })
  })

  it('撤销：成功后如实报退还的积分，失败透出', async () => {
    const wrapper = await mountPage(redemption())
    mockElMessageBox.prompt.mockResolvedValueOnce({ value: '门店临时缺货，已电话告知' })
    await wrapper.vm.cancel(redemption() as never)
    await flushPromises()
    expect(mockAdminApi.cancelRewardRedemption).toHaveBeenCalledWith(REDEMPTION_ID,
      { reason: '门店临时缺货，已电话告知' })
    expect(mockElMessage.success).toHaveBeenCalledWith(expect.stringContaining('400'))

    mockElMessageBox.prompt.mockResolvedValueOnce({ value: '再次撤销' })
    mockAdminApi.cancelRewardRedemption.mockRejectedValueOnce(apiError('该兑换已核销，无法撤销', 'CONFLICT'))
    mockElMessage.error.mockClear()
    await wrapper.vm.cancel(redemption() as never)
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith(expect.stringContaining('该兑换已核销，无法撤销'))
    wrapper.unmount()
  })

  it('翻页：加载更多带上一次游标，条件与游标同时下发', async () => {
    mockAdminApi.listRewardRedemptions.mockResolvedValueOnce(page([redemption()], '0198eeee-4444-7ddd-8ccc-dddddddddddd', true))
    const wrapper = await mountPage(redemption())
    wrapper.vm.tab = 'redemptions'
    await flushPromises()
    expect(wrapper.vm.list.hasMore.value).toBe(true)

    mockAdminApi.listRewardRedemptions.mockResolvedValueOnce(page([redemption({ id: REDEMPTION_ID })]))
    await wrapper.vm.list.loadMore()
    await flushPromises()
    expect(mockAdminApi.listRewardRedemptions).toHaveBeenLastCalledWith(expect.objectContaining({
      cursor: '0198eeee-4444-7ddd-8ccc-dddddddddddd', limit: 20,
    }))
    wrapper.unmount()
  })

  it('P1-08：只授目录键时核销 tab 不可见且不请求兑换队列', async () => {
    permissionState.keys.clear()
    permissionState.keys.add('growth.rewards')
    const wrapper = await mountPage(reward())
    expect(wrapper.vm.canCatalog).toBe(true)
    expect(wrapper.vm.canRedemptions).toBe(false)
    expect(mockAdminApi.listRewards).toHaveBeenCalled()
    expect(mockAdminApi.listRewardRedemptions).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('奖励目录')
    expect(wrapper.text()).not.toContain('兑换与核销')
    wrapper.unmount()
  })

  it('P1-08：只授核销键时默认核销 tab，目录接口不请求', async () => {
    permissionState.keys.clear()
    permissionState.keys.add('growth.redemptions')
    const wrapper = await mountPage(redemption())
    expect(wrapper.vm.canCatalog).toBe(false)
    expect(wrapper.vm.canRedemptions).toBe(true)
    expect(wrapper.vm.tab).toBe('redemptions')
    expect(mockAdminApi.listRewards).not.toHaveBeenCalled()
    expect(mockAdminApi.listRewardRedemptions).toHaveBeenCalled()
    expect(wrapper.text()).not.toContain('奖励目录')
    wrapper.unmount()
  })
})
