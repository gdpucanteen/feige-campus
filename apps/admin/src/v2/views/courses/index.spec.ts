/**
 * 课程导入交互测试——钉子钉在两类契约/行为事实上：
 * ① `parseRows` 本地校验器（形状不对就没必要打服务端：导入是写库动作，试算也占批次键）；
 * ② keyword 是**服务端**筛选：Enter 与清除（×）都是"应用筛选"入口，清空不重拉会让
 *    框与行脱同步，且清空后"加载更多"会拿旧游标配新筛选混条件（代次守卫防不住这一种）。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import { V2ApiError } from '../../api/client'

const mockAdminApi = {
  listCourses: vi.fn(),
  importCourses: vi.fn(),
}
vi.mock('../../api/admin', () => mockAdminApi)

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage }))
vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (s: string) => s }) }))

function row(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    courseCode: 'CS101',
    courseName: '计算机导论',
    credit: 3,
    weekday: 1,
    startSlot: 1,
    endSlot: 2,
    weekParity: 'ALL',
    ...overrides,
  }
}

async function mountPage() {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, createGlobalConfig())
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.resetAllMocks()
  mockAdminApi.listCourses.mockResolvedValue({ items: [], nextCursor: null, hasMore: false })
})

describe('课程列表与批量导入（V2）', () => {
  it('首屏拉课程清单（服务端分页）', async () => {
    const wrapper = await mountPage()
    expect(mockAdminApi.listCourses).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('keyword 是服务端筛选：Enter 应用、**清除也应用**（清空不重拉会让框与行脱同步）', async () => {
    const wrapper = await mountPage()
    mockAdminApi.listCourses.mockClear()

    wrapper.vm.keyword = 'CS'
    await flushPromises()
    // 输入本身不打请求（防抖是 zones 的可选项，本页是 Enter 应用式）
    expect(mockAdminApi.listCourses).not.toHaveBeenCalled()

    // Enter：应用
    await wrapper.find('.v2-courses__keyword').trigger('keyup.enter')
    await flushPromises()
    expect(mockAdminApi.listCourses).toHaveBeenLastCalledWith(
      expect.objectContaining({ keyword: 'CS' }),
    )

    // 清除（×）：也必须应用——这是本轮修复的核心。
    // 注意 stub 的 ElInput 不会同步 v-model（真实组件点 × 时先清空 modelValue 再 emit clear），
    // 所以这里按真实顺序手工还原：先清空 keyword，再派发 clear。
    mockAdminApi.listCourses.mockClear()
    wrapper.vm.keyword = ''
    await wrapper.find('.v2-courses__keyword').trigger('clear')
    await flushPromises()
    expect(mockAdminApi.listCourses).toHaveBeenLastCalledWith(
      expect.objectContaining({ keyword: undefined }),
    )
    wrapper.unmount()
  })

  describe('parseRows 本地校验器', () => {
    it('接受合法行数组；credit 可缺省；weekParity 可缺省', async () => {
      const wrapper = await mountPage()
      const parsed = wrapper.vm.parseRows(JSON.stringify([row(), row({ credit: undefined, weekParity: undefined })]))
      expect(parsed.ok).toBe(true)
      wrapper.unmount()
    })

    it.each([
      ['不是合法 JSON', '{"courseCode":', '行数组不是合法 JSON'],
      ['不是数组', '{"courseCode":"CS101"}', '行数组必须是 JSON 数组'],
      ['空数组', '[]', '至少一行课程'],
      ['缺 courseCode', JSON.stringify([row({ courseCode: '' })]), '缺 courseCode'],
      ['缺 courseName', JSON.stringify([row({ courseName: '   ' })]), '缺 courseName'],
      ['credit 为负', JSON.stringify([row({ credit: -1 })]), 'credit 必须是非负数字'],
      ['credit 非数字', JSON.stringify([row({ credit: '3' })]), 'credit 必须是非负数字'],
      ['weekParity 非法', JSON.stringify([row({ weekParity: 'WEEKLY' })]), 'weekParity 只支持 ALL/ODD/EVEN'],
      ['行不是对象', JSON.stringify([42]), '第 1 行不是对象'],
    ])('拒绝：%s', async (_label, raw, expected) => {
      const wrapper = await mountPage()
      const parsed = wrapper.vm.parseRows(raw)
      expect(parsed.ok).toBe(false)
      if (!parsed.ok) expect(parsed.error).toContain(expected)
      wrapper.unmount()
    })

    it('超过 2000 行上限：拒绝并说明上限', async () => {
      const wrapper = await mountPage()
      const many = JSON.stringify(Array.from({ length: 2001 }, () => row()))
      const parsed = wrapper.vm.parseRows(many)
      expect(parsed.ok).toBe(false)
      if (!parsed.ok) expect(parsed.error).toContain('2000')
      wrapper.unmount()
    })
  })

  it('导入成功：dryRun 文案不谎称"已导入"，回执弹窗如实展示，成功后刷新列表', async () => {
    mockAdminApi.importCourses.mockResolvedValue({
      jobId: 'batch-2026-10',
      state: 'RUNNING',
      totalRows: 2,
      importedRows: null,
      failedRows: null,
      errorReportUrl: null,
    })
    const wrapper = await mountPage()

    wrapper.vm.openImport()
    wrapper.vm.importForm.semesterCode = '2026-1'
    wrapper.vm.importForm.rowsJson = JSON.stringify([row()])
    wrapper.vm.importForm.dryRun = true
    await wrapper.vm.submitImport()
    await flushPromises()

    expect(mockAdminApi.importCourses).toHaveBeenCalledWith(expect.objectContaining({
      semesterCode: '2026-1',
      format: 'JSON',
      dryRun: true,
      rows: [expect.objectContaining({ courseCode: 'CS101' })],
    }))
    expect(mockElMessage.success).toHaveBeenCalledWith(expect.stringContaining('试算'))
    expect(mockElMessage.success).not.toHaveBeenCalledWith(expect.stringContaining('已受理'))
    expect(wrapper.vm.receiptVisible).toBe(true)
    expect(mockAdminApi.listCourses).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('导入失败：错误原话透出，不弹回执', async () => {
    mockAdminApi.importCourses.mockRejectedValueOnce(new V2ApiError({
      code: 'VALIDATION_FAILED', number: 10_000, httpStatus: 400, message: '第 2 行 courseCode 重复',
      traceId: 'tr-course', retryable: false, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()

    wrapper.vm.openImport()
    wrapper.vm.importForm.semesterCode = '2026-1'
    wrapper.vm.importForm.rowsJson = JSON.stringify([row()])
    await wrapper.vm.submitImport()
    await flushPromises()

    expect(mockElMessage.error).toHaveBeenCalledWith(expect.stringContaining('courseCode 重复'))
    expect(wrapper.vm.receiptVisible).toBe(false)
    wrapper.unmount()
  })

  it('导入本地校验先行：学期代码缺失不发请求', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openImport()
    wrapper.vm.importForm.rowsJson = JSON.stringify([row()])
    await wrapper.vm.submitImport()
    await flushPromises()
    expect(mockAdminApi.importCourses).not.toHaveBeenCalled()
    expect(wrapper.vm.importError).toContain('学期代码')
    wrapper.unmount()
  })
})
