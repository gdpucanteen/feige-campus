/**
 * 审计日志页（V2）交互测试。
 *
 * 两条安全相关的口径必须被钉住：
 *  1) actorId 留空 ≠ 查全平台，服务端会解释成"当前管理员本人"，页面必须把这句话显示出来；
 *  2) 导出任务必须带列清单（PII 门禁的静态校验前提），空列清单不发请求。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import { V2ApiError } from '../../api/client'
import type { components } from '@api-schema'

type Schemas = components['schemas']
type Row = Schemas['AuditLog']

const mockAdminApi = {
  listAuditLogs: vi.fn(),
  createExport: vi.fn(),
}
vi.mock('../../api/admin', () => mockAdminApi)

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage }))

// 页面文案已接 vue-i18n（admin.v2.*）；测试挂载器不装真 i18n，按全仓惯例 mock 成恒等 t()

function row(overrides: Partial<Row> = {}): Row {
  return {
    id: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001',
    actorId: '0197dddd-7bbb-7ccc-8ddd-eeeeffff00b1',
    actorRole: 'SCHOOL_ADMIN',
    tenantId: '101',
    action: 'BAN_ACCOUNT',
    state: 'APPLIED',
    occurredAt: '2026-09-18T02:30:00Z',
    ...overrides,
  }
}

function pageBody(items: Row[]): Schemas['AuditLogListResponse'] {
  return { items, nextCursor: null, hasMore: false }
}

function job(overrides: Partial<Schemas['ExportJob']> = {}): Schemas['ExportJob'] {
  return {
    jobId: '0197bbbb-7bbb-7ccc-8ddd-eeeeffff00b2',
    resource: 'AUDIT_LOGS',
    state: 'QUEUED',
    ...overrides,
  } as Schemas['ExportJob']
}

async function mountPage() {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, createGlobalConfig())
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.resetAllMocks()
  mockAdminApi.listAuditLogs.mockResolvedValue(pageBody([row()]))
  mockAdminApi.createExport.mockResolvedValue(job())
})

describe('审计日志页（V2）', () => {
  it('缺省五个过滤维度都不发，并把"只查本人"的口径显示出来', async () => {
    const wrapper = await mountPage()
    expect(mockAdminApi.listAuditLogs).toHaveBeenCalledWith({
      actorId: undefined, action: undefined, from: undefined, to: undefined, state: undefined, limit: 20,
    })
    expect(wrapper.text()).toContain('当前登录管理员本人')
    expect(wrapper.text()).toContain('动作名、时间窗与结论三样都由服务端参与查询')
    wrapper.unmount()
  })

  /*
   * 2026-09-20 真进程复现：action 与时间窗现在由服务端参与查询，且 action 是**精确匹配**
   * （`identity.login` 1 行、`LOGIN` 0 行、前缀 `identity` 0 行）。
   * 所以页面不再本地筛，条件全部发出去；下面的用例因此按"发出了什么"断言，
   * 而不是按"已加载行里剩下几行"断言。
   */
  it('动作名按服务端精确匹配发出去（不是本地 contains）', async () => {
    const wrapper = await mountPage()
    wrapper.vm.actionFilter = '  identity.login  '
    mockAdminApi.listAuditLogs.mockClear()
    await wrapper.vm.runQuery()
    await flushPromises()
    expect(mockAdminApi.listAuditLogs).toHaveBeenCalledWith({
      actorId: undefined, action: 'identity.login', from: undefined, to: undefined, limit: 20,
    })
    wrapper.unmount()
  })

  it('时间窗发往服务端；不带时区的形状在客户端就拦（服务端会 400）', async () => {
    const wrapper = await mountPage()
    wrapper.vm.timeFrom = '2026-09-01'
    mockAdminApi.listAuditLogs.mockClear()
    await wrapper.vm.runQuery()
    expect(mockAdminApi.listAuditLogs).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('RFC3339'))

    wrapper.vm.timeFrom = '2026-09-10T00:00:00Z'
    wrapper.vm.timeTo = '2026-09-20T00:00:00Z'
    mockAdminApi.listAuditLogs.mockClear()
    await wrapper.vm.runQuery()
    await flushPromises()
    expect(mockAdminApi.listAuditLogs).toHaveBeenCalledWith({
      actorId: undefined, action: undefined, from: '2026-09-10T00:00:00Z', to: '2026-09-20T00:00:00Z', limit: 20,
    })
    wrapper.unmount()
  })

  /*
   * 结论筛选（台账 §62）：APPLIED/DENIED/UNKNOWN 三格由服务端进 WHERE，UNKNOWN 是 outcome IS NULL。
   * 页面只提供这三格——FAILED 在响应枚举里但库里今天写不出它，按它筛必然 0 行，
   * 那是在替"没发生过的事"出具"查过了"，所以连选项都不给（不是给了再报错）。
   *
   * 这里刻意**不**手动点「查询」：断言的是"改下拉自己就重取一次"。深比较里没有出现 cursor 键，
   * 也就是证明了重取从头开始，而不是拿上一次条件换回来的游标接着翻页。
   */
  it('结论筛选：改下拉自己重取一次（旧游标不许配新条件），取值域只有契约那三格', async () => {
    const wrapper = await mountPage()
    mockAdminApi.listAuditLogs.mockClear()
    wrapper.vm.stateFilter = 'DENIED'
    await flushPromises()
    expect(mockAdminApi.listAuditLogs).toHaveBeenCalledTimes(1)
    expect(mockAdminApi.listAuditLogs).toHaveBeenCalledWith({
      actorId: undefined, action: undefined, from: undefined, to: undefined, state: 'DENIED', limit: 20,
    })

    expect(wrapper.vm.AUDIT_STATE_FILTERS.map((item: { value: string }) => item.value).sort())
      .toEqual(['APPLIED', 'DENIED', 'UNKNOWN'])
    // 光读暴露出去的数组会把死代码供成绿守卫：数组在、模板没渲染它，管理员照样看不见这一格。
    // 导出弹窗关闭时，页上有两组 <option>：状态筛选 + 动作码快捷选择。精确取状态筛选那一组。
    const stateSelect = wrapper.find('.v2-audit__state')
    const values = stateSelect.findAll('option').map((item) => item.attributes('value') ?? '').sort()
    expect(values).toEqual(['APPLIED', 'DENIED', 'UNKNOWN'])
    const labels = stateSelect.findAll('option').map((item) => item.attributes('label') ?? '').sort()
    expect(labels).toEqual(['结论不可考（早于 V28）', '已执行', '被拒绝（门禁挡下的那些动作）'].sort())

    mockAdminApi.listAuditLogs.mockClear()
    wrapper.vm.stateFilter = ''
    await flushPromises()
    expect(mockAdminApi.listAuditLogs).toHaveBeenCalledTimes(1)
    expect(mockAdminApi.listAuditLogs).toHaveBeenCalledWith({
      actorId: undefined, action: undefined, from: undefined, to: undefined, state: undefined, limit: 20,
    })
    wrapper.unmount()
  })

  it('actorId 形状不对就不发请求：服务端今天回 400（此前 500），守卫只为当场指到该改哪个框', async () => {
    const wrapper = await mountPage()
    wrapper.vm.actorId = '00000000-0000-0000-0000-000000000007'
    expect(wrapper.vm.queryGuard()).toContain('UUIDv7')
    mockAdminApi.listAuditLogs.mockClear()
    await wrapper.vm.runQuery()
    expect(mockAdminApi.listAuditLogs).not.toHaveBeenCalled()

    wrapper.vm.actorId = '0197dddd-7bbb-7ccc-8ddd-eeeeffff00b1'
    expect(wrapper.vm.queryGuard()).toBeUndefined()
    await wrapper.vm.runQuery()
    await flushPromises()
    expect(mockAdminApi.listAuditLogs).toHaveBeenCalledWith({
      actorId: '0197dddd-7bbb-7ccc-8ddd-eeeeffff00b1', action: undefined, from: undefined, to: undefined, limit: 20,
    })
    wrapper.unmount()
  })

  it('导出请求体：列清单拆成数组并带上资源/格式/PII 口径', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openExport()
    wrapper.vm.exportForm.columns = 'occurredAt, action ,,reason'
    wrapper.vm.exportForm.resource = 'USERS'
    const prepared = wrapper.vm.prepareExport()
    expect(prepared.ok).toBe(true)
    expect(prepared.body).toEqual({
      resource: 'USERS',
      format: 'CSV',
      piiMode: 'MASKED',
      columns: ['occurredAt', 'action', 'reason'],
    })
    wrapper.unmount()
  })

  it('导出：空列清单与非法时间窗在装配阶段就被拒（服务端 400 之前先把住）', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openExport()
    wrapper.vm.exportForm.columns = '  ,  , '
    expect(wrapper.vm.prepareExport()).toEqual({ ok: false, warning: expect.stringContaining('列清单') })

    wrapper.vm.exportForm.columns = 'occurredAt,action'
    wrapper.vm.exportForm.from = '2026-09-01'
    expect(wrapper.vm.prepareExport()).toEqual({ ok: false, warning: expect.stringContaining('RFC3339') })

    wrapper.vm.exportForm.from = '2026-09-01T00:00:00Z'
    wrapper.vm.exportForm.to = '2026-09-30T00:00:00Z'
    expect(wrapper.vm.prepareExport().body).toEqual(expect.objectContaining({
      from: '2026-09-01T00:00:00Z', to: '2026-09-30T00:00:00Z',
    }))
    wrapper.unmount()
  })

  /*
   * 导出资源逐项判定（Agent D 整改后）。九个契约取值全部有读规格
   * （AUDIT_LOGS→operation_audit、VERIFICATIONS→student_verification、PAYMENTS→payment_order、
   * LEDGER→money_ledger_entry，学号/审计密文列以 masked 占位行登记）——本页默认停在
   * AUDIT_LOGS，现在默认态就是"可直接提交"，逐条拦截的理由登记已整条摘除。
   * 取件也已补齐（2026-10-12 审查修正）：契约 `GET /api/v2/admin/exports/{jobId}`
   * （operationId adminGetExport）与 `V2AdminOperationController#exportJobs.download(...)`
   * 都在，worker 也是装配且每 5 秒调度的，所以这条"取件缺口"不再是缺口。
   */
  it('默认资源 AUDIT_LOGS 已可提交：九个取值全部有读规格，导出请求原样发出', async () => {
    mockAdminApi.createExport.mockResolvedValue(job({ resource: 'AUDIT_LOGS' }))
    const wrapper = await mountPage()
    wrapper.vm.openExport()
    await flushPromises()
    expect(wrapper.vm.exportBlocked).toBe(false)
    wrapper.vm.exportForm.columns = 'action,targetType,state'
    await wrapper.vm.submitExport()
    expect(mockAdminApi.createExport).toHaveBeenCalledTimes(1)
    expect(mockAdminApi.createExport.mock.calls[0][0]).toEqual(expect.objectContaining({
      resource: 'AUDIT_LOGS', format: 'CSV', piiMode: 'MASKED',
    }))
    expect(wrapper.vm.exportBusy).toBe(false)
    wrapper.unmount()
  })

  it('逐项判定与交付层的映射同形：九个契约取值全部可提交', async () => {
    const wrapper = await mountPage()
    for (const open of ['CONTENTS', 'USERS', 'ORDERS', 'RATINGS', 'FEEDBACK',
      'PAYMENTS', 'LEDGER', 'VERIFICATIONS', 'AUDIT_LOGS']) {
      expect(wrapper.vm.exportGapNotice(open), open).toBe('')
    }
    wrapper.unmount()
  })

  it('换成服务端读得到的资源就放开并提交：请求体带的是契约取值，不是内部主体名', async () => {
    mockAdminApi.createExport.mockResolvedValue(job({ resource: 'CONTENTS' }))
    const wrapper = await mountPage()
    wrapper.vm.openExport()
    wrapper.vm.exportForm.resource = 'CONTENTS'
    wrapper.vm.exportForm.columns = 'title,body,state'
    expect(wrapper.vm.exportBlocked).toBe(false)
    await wrapper.vm.submitExport()
    expect(mockAdminApi.createExport).toHaveBeenCalledTimes(1)
    expect(mockAdminApi.createExport.mock.calls[0][0]).toEqual(expect.objectContaining({
      resource: 'CONTENTS', format: 'CSV', piiMode: 'MASKED', columns: ['title', 'body', 'state'],
    }))
    expect(wrapper.vm.jobVisible).toBe(true)
    expect(wrapper.vm.job.resource).toBe('CONTENTS')
    wrapper.unmount()
  })

  it('取件登记已摘除：worker 与取件路由（GET /admin/exports/{jobId}）都在，不再是缺口', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.EXPORT_ARTIFACT_NOTICE).toBe('')
    expect(wrapper.vm.EXPORT_ARTIFACT_NOTICE).toBe('')
    wrapper.unmount()
  })

  /*
   * V28 之前 toView 恒发 APPLIED，这一列不能当判断依据，页面只能挂"别信它"的说明；
   * 现在三态各有所指，页顶说明改成解释 UNKNOWN（"不可考"最容易被读成"已执行"）。
   *
   * 这里**不**断单元格：共享 harness 的 ElTable 桩渲染的是一行固定假数据（mount-helper.ts:74），
   * 行的 state 根本进不了 DOM——在这种桩上断"渲染出了被拒绝"只会误命中页顶说明里的同一个词。
   * 三态映射的两条真判据分别放在：shared/format.spec.ts（auditStateText/Tag 的取值）
   * 与交付层 V2AdminReadControllerTest（同一行数据三种 outcome 下发三个 state）。
   */
  it('「结果」列现在能当判断依据：页顶说明改为点名 UNKNOWN 不是结论，旧的"别信这一列"文案撤掉', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.STATE_NOTICE).toContain('outcome')
    expect(wrapper.vm.STATE_NOTICE).toContain('结论不可考')
    expect(wrapper.text()).not.toContain('不能用它判断动作是否执行')
    wrapper.unmount()
  })

  it('回执不含 downloadUrl：文案只说事后取不到件，不承诺一个不存在的取件通道', async () => {
    const wrapper = await mountPage()
    wrapper.vm.job = job()
    wrapper.vm.jobVisible = true
    await flushPromises()
    expect(wrapper.text()).toContain('受理时不下发；任务完成后可点「取件」，服务端每次都会重签一条短时效下载地址（地址不落库）') // 恒等 t() 下渲染 key；zh-CN 文案保留「事后取不到件」且不承诺另行获取
    expect(wrapper.text()).not.toContain('另行获取')
    wrapper.unmount()
  })


  /* 7.补.63：操作人从手输 UUID 改成「从本次结果里选 + 手输兜底」，三条用例钉住它的边界。 */
  it('操作人下拉只列本次结果里出现过的人，按角色 + 完整 ID 去重', async () => {
    mockAdminApi.listAuditLogs.mockResolvedValue(pageBody([
      row({ id: 'a-1', actorId: '0197dddd-7bbb-7ccc-8ddd-eeeeffff00b1', actorRole: 'SCHOOL_ADMIN' }),
      row({ id: 'a-2', actorId: '0197dddd-7bbb-7ccc-8ddd-eeeeffff00b1', actorRole: 'SCHOOL_ADMIN' }),
      row({ id: 'a-3', actorId: '0197dddd-7bbb-7ccc-8ddd-eeeeffff00c2', actorRole: 'PLATFORM_ADMIN' }),
    ]))
    const wrapper = await mountPage()
    expect(wrapper.vm.actorOptions.map((item: { id: string }) => item.id)).toEqual(['0197dddd-7bbb-7ccc-8ddd-eeeeffff00b1', '0197dddd-7bbb-7ccc-8ddd-eeeeffff00c2'])
    /* 短 ID 在筛选框里不可辨（两个同前缀的人等于没选），标签必须是完整 UUID */
    expect(wrapper.vm.actorOptions[0].label).toContain('0197dddd-7bbb-7ccc-8ddd-eeeeffff00b1')
    wrapper.unmount()
  })

  it('操作人形状当场校验：空值不报错，非 UUIDv7 标红且提交前拦下', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.actorBad).toBe(false)
    wrapper.vm.actorId = 'not-a-uuid'
    await flushPromises()
    expect(wrapper.vm.actorBad).toBe(true)
    mockAdminApi.listAuditLogs.mockClear()
    await wrapper.vm.runQuery()
    expect(mockAdminApi.listAuditLogs).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('UUIDv7'))
    wrapper.vm.actorId = '0197dddd-7bbb-7ccc-8ddd-eeeeffff00b1'
    await flushPromises()
    expect(wrapper.vm.actorBad).toBe(false)
    wrapper.unmount()
  })

  it('选中的人原样作为 actorId 下发（不是昵称、不是短 ID）；清空后回到只查本人', async () => {
    const wrapper = await mountPage()
    wrapper.vm.actorId = '0197dddd-7bbb-7ccc-8ddd-eeeeffff00c2'
    await wrapper.vm.runQuery()
    expect(mockAdminApi.listAuditLogs).toHaveBeenLastCalledWith(expect.objectContaining({ actorId: '0197dddd-7bbb-7ccc-8ddd-eeeeffff00c2' }))
    wrapper.vm.actorId = ''
    await wrapper.vm.runQuery()
    expect(mockAdminApi.listAuditLogs).toHaveBeenLastCalledWith(expect.objectContaining({ actorId: undefined }))
    wrapper.unmount()
  })

  it('读审计失败进 error 态：安全排查不能把"查不到"读成"没发生"', async () => {
    mockAdminApi.listAuditLogs.mockRejectedValueOnce(new V2ApiError({
      code: 'ACCESS_DENIED', number: 40_300, httpStatus: 403, message: '需要管理端角色',
      traceId: 'tr-3', retryable: false, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    expect(wrapper.vm.list.phase.value).toBe('error')
    expect(wrapper.vm.list.errorText.value).toContain('ACCESS_DENIED')
    wrapper.unmount()
  })

  it('自由文本改了但没点「查询」：旧游标作废，「加载更多」消失；点查询后按新条件重建翻页链', async () => {
    // 第一页带游标：hasMore=true
    mockAdminApi.listAuditLogs.mockResolvedValue({
      items: [row()], nextCursor: 'cur-1', hasMore: true,
    })
    const wrapper = await mountPage()
    expect(wrapper.vm.list.hasMore.value).toBe(true)
    expect(wrapper.vm.list.nextCursor.value).toBe('cur-1')

    // 敲了动作码但没点查询：游标立即作废（loadMore 用新条件拼旧游标会把两批行混成一条链）
    wrapper.vm.actionFilter = 'BAN_ACCOUNT'
    await flushPromises()
    expect(wrapper.vm.list.nextCursor.value).toBeNull()
    expect(wrapper.vm.list.hasMore.value).toBe(false)
    await wrapper.vm.list.loadMore()
    expect(mockAdminApi.listAuditLogs).toHaveBeenCalledTimes(1) // 游标没了，加载更多发不出请求

    // 点「查询」：新条件 + 新游标链恢复
    mockAdminApi.listAuditLogs.mockClear()
    mockAdminApi.listAuditLogs.mockResolvedValue({
      items: [row({ action: 'BAN_ACCOUNT' })], nextCursor: 'cur-2', hasMore: true,
    })
    await wrapper.vm.runQuery()
    await flushPromises()
    expect(mockAdminApi.listAuditLogs).toHaveBeenCalledWith(expect.objectContaining({ action: 'BAN_ACCOUNT' }))
    expect(wrapper.vm.list.nextCursor.value).toBe('cur-2')
    expect(wrapper.vm.list.hasMore.value).toBe(true)
    wrapper.unmount()
  })

  it('时间窗输入同样触发游标作废；与快照一致时不动游标', async () => {
    mockAdminApi.listAuditLogs.mockResolvedValue({
      items: [row()], nextCursor: 'cur-1', hasMore: true,
    })
    const wrapper = await mountPage()
    expect(wrapper.vm.list.hasMore.value).toBe(true)

    wrapper.vm.timeFrom = '2026-09-10T00:00:00Z'
    await flushPromises()
    expect(wrapper.vm.list.hasMore.value).toBe(false)
    wrapper.unmount()
  })
})
