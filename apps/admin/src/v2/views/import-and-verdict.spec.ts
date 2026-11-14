/**
 * 课程导入与评价裁决两页的测试。
 *
 * 课程导入是写库动作，所以钉子全在"发出去之前先把形状校验做完"：
 * 行数组非合法 JSON 数组不许发、试算与真导入的文案分开（CSV 503 已随服务端装配摘除：format 只是来源声明，线上载体恒为行数组）。
 * 评价裁决三条出口：隐藏/恢复/改写（EDITED 必带 newComment，空正文不发请求）。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import { V2ApiError } from '../api/client'
import type { components } from '@api-schema'

type Schemas = components['schemas']
type CourseRow = Schemas['Course']
type RatingRow = Schemas['Rating']

const mockAdminApi = {
  listCourses: vi.fn(),
  importCourses: vi.fn(),
  listRatings: vi.fn(),
  moderateRating: vi.fn(),
}
vi.mock('../api/admin', () => mockAdminApi)

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage }))

// 页面文案已接 vue-i18n（admin.v2.*）；测试挂载器不装真 i18n，按全仓惯例 mock 成恒等 t()
const ID = '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001'

function course(overrides: Partial<CourseRow> = {}): CourseRow {
  return { id: ID, tenantId: '101', code: 'CS101', name: '计算机导论', creditBps: 300, ...overrides } as CourseRow
}

function rating(overrides: Partial<RatingRow> = {}): RatingRow {
  return {
    id: ID, tenantId: '101', targetType: 'COURSE', targetId: ID, scoreBps: 4500,
    comment: '讲得清楚', state: 'PUBLISHED', createdAt: '2026-09-18T02:30:00Z', ...overrides,
  } as RatingRow
}

async function mountPage(path: './courses/index.vue' | './ratings/index.vue') {
  const mod = path === './courses/index.vue' ? await import('./courses/index.vue') : await import('./ratings/index.vue')
  const wrapper = mount(mod.default, createGlobalConfig())
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.resetAllMocks()
  mockAdminApi.listCourses.mockResolvedValue({ items: [course()], nextCursor: null, hasMore: false })
  mockAdminApi.importCourses.mockResolvedValue({
    jobId: 'batch-2026-1', state: 'SUCCEEDED', totalRows: 1, importedRows: 1, failedRows: 0,
  })
  mockAdminApi.listRatings.mockResolvedValue({ items: [rating()], nextCursor: null, hasMore: false })
  // 管理员隐藏裁决落在 course_rating.state 的真值 HIDDEN 上（这一列没有 REMOVED 那一格）
  mockAdminApi.moderateRating.mockResolvedValue(rating({ state: 'HIDDEN' }))
})

describe('课程列表与导入页（V2）', () => {
  it('首屏带 keyword 参数；服务端已参与查询，页面不再声明本地筛选；学分口径由纯函数负责', async () => {
    const wrapper = await mountPage('./courses/index.vue')
    expect(mockAdminApi.listCourses).toHaveBeenCalledWith({ keyword: undefined, limit: 20 })
    expect(wrapper.vm.list.localNote.value,
            '条目已摘 = 不该再有本地筛选口径（那行字是在告诉管理员服务端没筛）').toBe('')
    expect(wrapper.vm.LOCAL_FILTER, '本地谓词开关已随登记条目一起撤掉').toBeUndefined()
    // 关键字是真的查询条件：填了就得带参重打服务端（回车触发，不逐字符打）
    mockAdminApi.listCourses.mockClear()
    wrapper.vm.keyword = '高等数学'
    await wrapper.vm.list.reload()
    await flushPromises()
    expect(mockAdminApi.listCourses).toHaveBeenLastCalledWith({ keyword: '高等数学', limit: 20 })
    expect(wrapper.vm.optional(undefined)).toBe('未下发')
    // 注：createGlobalConfig 的 ElTable 桩用自己的假行渲染插槽，DOM 里永远看不到真数据，
    // 所以列内容只能在 vm 上断言（×100 学分的换算口径由 shared/format.spec.ts 直接钉）。
    expect(wrapper.vm.list.rows.value[0].creditBps).toBe(300)
    wrapper.unmount()
  })

  it('试算：dryRun 原样发送，回执文案不谎称已导入', async () => {
    const wrapper = await mountPage('./courses/index.vue')
    wrapper.vm.openImport()
    wrapper.vm.importForm.semesterCode = '2026-2027-1'
    wrapper.vm.importForm.dryRun = true
    wrapper.vm.importForm.rowsJson = '[{"courseCode":"CS101","courseName":"计算机导论","credit":3}]'
    await wrapper.vm.submitImport()
    await flushPromises()
    expect(mockAdminApi.importCourses).toHaveBeenCalledWith({
      semesterCode: '2026-2027-1',
      format: 'JSON',
      rows: [{ courseCode: 'CS101', courseName: '计算机导论', credit: 3 }],
      dryRun: true,
      // 批次键是导入幂等键，页面在打开导入框时就预填（见 courses/index.vue genBatchKey），
      // 只在用户清空后才不下发；这条断言反过来钉住"幂等键默认一定带"，
      // 免得哪天模板把它删了而服务端仍按幂等键去重、运营以为重跑是同一批。
      batchKey: expect.stringMatching(/^import-\d{8}-\d{6}$/),
    })
    expect(mockElMessage.success).toHaveBeenCalledWith('试算完成（未写库）')
    expect(wrapper.vm.receiptVisible).toBe(true)
    wrapper.unmount()
  })

  it.each([
    ['非 JSON', 'not json'],
    ['不是数组', '{"courseCode":"CS101"}'],
    ['空数组', '[]'],
    ['缺 courseCode', '[{"courseName":"x"}]'],
    ['缺 courseName', '[{"courseCode":"x"}]'],
    ['credit 为负', '[{"courseCode":"a","courseName":"b","credit":-1}]'],
    ['weekParity 非法', '[{"courseCode":"a","courseName":"b","weekParity":"WEEKDAY"}]'],
  ])('行数组非法（%s）：本地拦住，不发请求', async (_label, raw) => {
    const wrapper = await mountPage('./courses/index.vue')
    wrapper.vm.openImport()
    wrapper.vm.importForm.semesterCode = '2026-1'
    wrapper.vm.importForm.rowsJson = raw
    await wrapper.vm.submitImport()
    expect(mockAdminApi.importCourses).not.toHaveBeenCalled()
    expect(wrapper.vm.importError).not.toBe('')
    wrapper.unmount()
  })

  it('学期代码为空 / 学期起点格式错：都不发请求', async () => {
    const wrapper = await mountPage('./courses/index.vue')
    wrapper.vm.openImport()
    wrapper.vm.importForm.rowsJson = '[{"courseCode":"a","courseName":"b"}]'
    await wrapper.vm.submitImport()
    expect(mockAdminApi.importCourses).not.toHaveBeenCalled()
    expect(wrapper.vm.importError).toContain('学期代码')

    wrapper.vm.importForm.semesterCode = '2026-1'
    wrapper.vm.importForm.semesterStartDate = '2026/09/01'
    await wrapper.vm.submitImport()
    expect(mockAdminApi.importCourses).not.toHaveBeenCalled()
    expect(wrapper.vm.importError).toContain('YYYY-MM-DD')
    wrapper.unmount()
  })

  it('显式批次键与学期起点都会进入请求体（重放同批要能钉住同一把键）', async () => {
    const wrapper = await mountPage('./courses/index.vue')
    wrapper.vm.openImport()
    wrapper.vm.importForm.semesterCode = '2026-1'
    wrapper.vm.importForm.batchKey = ' import-2026-09-20 '
    wrapper.vm.importForm.dryRun = false
    wrapper.vm.importForm.rowsJson = '[{"courseCode":"a","courseName":"b"}]'
    await wrapper.vm.submitImport()
    await flushPromises()
    expect(mockAdminApi.importCourses).toHaveBeenCalledWith(expect.objectContaining({
      batchKey: 'import-2026-09-20', dryRun: false,
    }))
    wrapper.unmount()
  })
})

describe('评价申诉裁决页（V2）', () => {
  it('首屏带 state 参数；服务端已参与查询，页面不再声明本地筛选', async () => {
    const wrapper = await mountPage('./ratings/index.vue')
    expect(mockAdminApi.listRatings).toHaveBeenCalledWith({ state: undefined, limit: 20 })
    expect(wrapper.vm.list.localNote.value,
            '条目已摘 = 不该再有本地筛选口径（那行字是在告诉管理员服务端没筛）').toBe('')
    wrapper.unmount()
  })

  it('隐藏裁决：verdict=REMOVED + 依据进请求，成功后按服务端回读的状态显示', async () => {
    const wrapper = await mountPage('./ratings/index.vue')
    wrapper.vm.openVerdict(wrapper.vm.list.rows.value[0], 'REMOVED')
    wrapper.vm.reason = '  与订单事实不符，申诉成立  '
    await wrapper.vm.confirm()
    await flushPromises()
    expect(mockAdminApi.moderateRating).toHaveBeenCalledWith({
      ratingId: ID, verdict: 'REMOVED', reason: '与订单事实不符，申诉成立',
    })
    expect(mockElMessage.success).toHaveBeenCalledWith('裁决已生效：已隐藏')
    wrapper.unmount()
  })

  it('依据不足 2 字符不发请求，相位不留在 submitting', async () => {
    const wrapper = await mountPage('./ratings/index.vue')
    wrapper.vm.openVerdict(wrapper.vm.list.rows.value[0], 'UPHELD')
    wrapper.vm.reason = '短'
    await wrapper.vm.confirm()
    expect(mockAdminApi.moderateRating).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalledWith('裁决依据至少 2 个字符（进审计）')
    expect(wrapper.vm.list.phase.value).not.toBe('submitting')
    wrapper.unmount()
  })

  it('改写裁决：verdict=EDITED 必带 newComment（trim 后非空才发请求），回执走改写文案', async () => {
    const wrapper = await mountPage('./ratings/index.vue')
    wrapper.vm.openVerdict(wrapper.vm.list.rows.value[0], 'EDITED')
    wrapper.vm.reason = '正文含联系方式，按申诉改写'
    wrapper.vm.newComment = '   '
    await wrapper.vm.confirm()
    expect(mockAdminApi.moderateRating).not.toHaveBeenCalled()
    expect(wrapper.vm.list.phase.value).not.toBe('submitting')

    mockElMessage.warning.mockClear()
    wrapper.vm.newComment = '  改写后的正文  '
    await wrapper.vm.confirm()
    await flushPromises()
    expect(mockAdminApi.moderateRating).toHaveBeenCalledWith({
      ratingId: ID, verdict: 'EDITED', reason: '正文含联系方式，按申诉改写', newComment: '改写后的正文',
    })
    expect(wrapper.vm.dialogVisible).toBe(false)
    wrapper.unmount()
  })

  it('RESOURCE_NOT_FOUND：他校评价不可见时如实呈现', async () => {
    mockAdminApi.moderateRating.mockRejectedValueOnce(new V2ApiError({
      code: 'RESOURCE_NOT_FOUND', number: 40_400, httpStatus: 404, message: '评价不在当前学校可见范围',
      traceId: 'tr-9', retryable: false, details: {}, envelope: true,
    }))
    const wrapper = await mountPage('./ratings/index.vue')
    wrapper.vm.openVerdict(wrapper.vm.list.rows.value[0], 'UPHELD')
    wrapper.vm.reason = '体验与记录一致'
    await wrapper.vm.confirm()
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith(expect.stringContaining('不在当前学校可见范围'))
    expect(wrapper.vm.list.phase.value).toBe('success')
    wrapper.unmount()
  })
})
