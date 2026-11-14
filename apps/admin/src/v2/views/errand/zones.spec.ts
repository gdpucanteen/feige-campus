/**
 * 校园区域配置交互测试——钉子钉在契约事实上：
 * 列表是游标页（campusId 可选服务端筛选，形状不对不发请求）、新建/更新共用 ErrandZoneUpsertRequest
 * （请求体没有 expectedVersion）、跨零点窗口（close < open）是合法形状不是错误、
 * 更新 409 时服务端自行 CAS（页面只是把列表与弹窗的版本号刷新到最新，再让管理员重试）。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import { V2ApiError } from '../../api/client'
import type { components } from '@api-schema'

type Schemas = components['schemas']
type ZoneRow = Schemas['ErrandZoneRow']

const mockAdminApi = {
  listErrandZones: vi.fn(),
  createErrandZone: vi.fn(),
  updateErrandZone: vi.fn(),
  getErrandCampus: vi.fn(),
}
vi.mock('../../api/admin', () => mockAdminApi)

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage, ElMessageBox: { confirm: vi.fn(), prompt: vi.fn() } }))

// 页面文案已接 vue-i18n（admin.v2.*）；测试挂载器不装真 i18n，按全仓惯例 mock 成恒等 t()
const ZONE_ID = '0198cccc-7bbb-7ccc-8ddd-eeeeffff0001'
const CAMPUS_ID = '0198cccc-7bbb-7ccc-8ddd-eeeeffff0002'

function zoneRow(overrides: Partial<ZoneRow> = {}): ZoneRow {
  return {
    id: ZONE_ID,
    campusId: CAMPUS_ID,
    name: '东区宿舍区',
    openMinute: 480,
    closeMinute: 1320,
    serviceable: true,
    createdBy: '0198cccc-7bbb-7ccc-8ddd-eeeeffff0003',
    createdAt: '2026-10-09T08:00:00Z',
    updatedAt: '2026-10-09T08:00:00Z',
    version: 2,
    ...overrides,
  }
}

function pageBody(items: ZoneRow[], extra: { nextCursor?: string | null; hasMore?: boolean } = {}) {
  return { items, nextCursor: extra.nextCursor ?? null, hasMore: extra.hasMore ?? false }
}

async function mountPage() {
  const mod = await import('./zones.vue')
  const wrapper = mount(mod.default, createGlobalConfig())
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.resetAllMocks()
  mockAdminApi.listErrandZones.mockResolvedValue(pageBody([zoneRow()]))
  // M2-2：本校校区由服务端下发，新建区域默认回填该标识
  mockAdminApi.getErrandCampus.mockResolvedValue({ campusId: CAMPUS_ID, name: '飞哥大学' })
})

describe('校园区域配置（V2）', () => {
  it('首屏游标拉区域列表；分钟口径与跨零点判定按契约（close < open 为跨零点）', async () => {
    const wrapper = await mountPage()
    expect(mockAdminApi.listErrandZones).toHaveBeenCalledTimes(1)
    expect(mockAdminApi.listErrandZones).toHaveBeenLastCalledWith(
      expect.objectContaining({ campusId: undefined, limit: 20 }))
    expect(wrapper.vm.list.phase.value).toBe('success')

    expect(wrapper.vm.minuteText(480)).toBe('08:00')
    expect(wrapper.vm.minuteText(1320)).toBe('22:00')
    expect(wrapper.vm.minuteText(180)).toBe('03:00')
    expect(wrapper.vm.windowText(zoneRow())).toBe('08:00 → 22:00')
    expect(wrapper.vm.crossesMidnight(zoneRow())).toBe(false)
    // 1320→180 即 22:00 至次日 03:00：跨零点窗口是合法形状
    expect(wrapper.vm.crossesMidnight(zoneRow({ openMinute: 1320, closeMinute: 180 }))).toBe(true)
    wrapper.unmount()
  })

  it('campusId 过滤：形状不对拦下不发请求并明说；合法 UUIDv7 才下发', async () => {
    const wrapper = await mountPage()
    mockAdminApi.listErrandZones.mockClear()

    wrapper.vm.campusIdFilter = 'not-a-uuid'
    await flushPromises()
    expect(mockAdminApi.listErrandZones).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('UUIDv7'))

    wrapper.vm.campusIdFilter = CAMPUS_ID
    await flushPromises()
    expect(mockAdminApi.listErrandZones).toHaveBeenLastCalledWith(expect.objectContaining({ campusId: CAMPUS_ID }))
    wrapper.unmount()
  })

  /* 7.补.62：本校校区是系统已知的值，不该让人抄 UUIDv7；锁只锁"本校那一行"，别人的行必须能改。 */
  it('新建弹窗默认锁定本校校区并把值带出来；点手动填写解锁且值保留；重开复位', async () => {
    const wrapper = await mountPage()
    expect(wrapper.vm.schoolCampusId).toBe(CAMPUS_ID)
    wrapper.vm.openCreateDialog()
    expect(wrapper.vm.createCampusLocked).toBe(true)
    expect(wrapper.vm.createCampusId).toBe(CAMPUS_ID)

    wrapper.vm.campusManualCreate = true
    await flushPromises()
    expect(wrapper.vm.createCampusLocked).toBe(false)
    /* 解锁不是为了让人重打：原值必须还在 */
    expect(wrapper.vm.createCampusId).toBe(CAMPUS_ID)

    wrapper.vm.createVisible = false
    wrapper.vm.openCreateDialog()
    await flushPromises()
    expect(wrapper.vm.campusManualCreate).toBe(false)
    expect(wrapper.vm.createCampusLocked).toBe(true)
    wrapper.unmount()
  })

  it('取不到本校校区时不锁定、不编造：直接退回手输并说明原因', async () => {
    mockAdminApi.getErrandCampus.mockRejectedValueOnce(new V2ApiError({
      code: 'INTERNAL_ERROR', number: 50_000, httpStatus: 502, message: '上游不可用',
      traceId: 'tr-z', retryable: true, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    expect(wrapper.vm.schoolCampusId).toBe('')
    wrapper.vm.openCreateDialog()
    await flushPromises()
    expect(wrapper.vm.createCampusLocked).toBe(false)
    expect(wrapper.vm.createCampusId).toBe('')
    wrapper.unmount()
  })

  it('编辑：本校校区的行锁定，别的校区的行留着可改（改校区等于把区域搬到别校）', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openEditDialog(zoneRow())
    await flushPromises()
    expect(wrapper.vm.editCampusLocked).toBe(true)
    expect(wrapper.vm.editCampusId).toBe(CAMPUS_ID)

    const otherCampus = '0198cccc-7bbb-7ccc-8ddd-eeeeffff0009'
    wrapper.vm.editVisible = false
    wrapper.vm.openEditDialog(zoneRow({ id: 'z-other', campusId: otherCampus }))
    await flushPromises()
    expect(wrapper.vm.editCampusLocked).toBe(false)
    expect(wrapper.vm.editCampusId).toBe(otherCampus)
    wrapper.unmount()
  })


  it('新建：campusId/名称形状不对不发请求；合法时按契约 body 提交（无 version 字段）并刷新', async () => {
    const wrapper = await mountPage()
    wrapper.vm.openCreateDialog()
    expect(wrapper.vm.createVisible).toBe(true)

    wrapper.vm.createCampusId = 'bad-id'
    wrapper.vm.createName = '西区食堂'
    await wrapper.vm.submitCreate()
    expect(mockAdminApi.createErrandZone).not.toHaveBeenCalled()

    wrapper.vm.createCampusId = CAMPUS_ID
    wrapper.vm.createName = '   '
    await wrapper.vm.submitCreate()
    expect(mockAdminApi.createErrandZone).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalledWith(expect.stringContaining('区域名'))

    wrapper.vm.createName = '西区食堂'
    wrapper.vm.createOpen = 480
    wrapper.vm.createClose = 1320
    wrapper.vm.createServiceable = true
    mockAdminApi.createErrandZone.mockResolvedValueOnce(zoneRow({ name: '西区食堂' }))
    await wrapper.vm.submitCreate()
    await flushPromises()

    expect(mockAdminApi.createErrandZone).toHaveBeenCalledWith({
      campusId: CAMPUS_ID,
      name: '西区食堂',
      openMinute: 480,
      closeMinute: 1320,
      serviceable: true,
    })
    const body = mockAdminApi.createErrandZone.mock.calls[0][0] as Record<string, unknown>
    expect('version' in body).toBe(false)
    expect('expectedVersion' in body).toBe(false)
    expect(mockElMessage.success).toHaveBeenCalledWith(expect.stringContaining('已创建'))
    expect(mockAdminApi.listErrandZones).toHaveBeenCalledTimes(2)
    expect(wrapper.vm.createVisible).toBe(false)
    wrapper.unmount()
  })

  it('新建对话框默认回填服务端下发的本校校区，不在页面上手抄 UUID', async () => {
    const wrapper = await mountPage()
    expect(mockAdminApi.getErrandCampus).toHaveBeenCalledTimes(1)
    wrapper.vm.openCreateDialog()
    expect(wrapper.vm.createCampusId).toBe(CAMPUS_ID)
    wrapper.unmount()
  })

  it('编辑：按行 id 提交同形状 body；成功后刷新并回填新版本', async () => {
    mockAdminApi.updateErrandZone.mockResolvedValue(zoneRow({ name: '东区宿舍区（扩）', version: 3 }))
    const wrapper = await mountPage()
    wrapper.vm.openEditDialog(zoneRow())
    expect(wrapper.vm.editVisible).toBe(true)
    expect(wrapper.vm.editName).toBe('东区宿舍区')

    wrapper.vm.editName = '东区宿舍区（扩）'
    wrapper.vm.editOpen = 540
    await wrapper.vm.submitEdit()
    await flushPromises()

    expect(mockAdminApi.updateErrandZone).toHaveBeenCalledWith(ZONE_ID, {
      campusId: CAMPUS_ID,
      name: '东区宿舍区（扩）',
      openMinute: 540,
      closeMinute: 1320,
      serviceable: true,
    })
    expect(mockElMessage.success).toHaveBeenCalledWith(expect.stringContaining('版本 3'))
    expect(mockAdminApi.listErrandZones).toHaveBeenCalledTimes(2)
    expect(wrapper.vm.editVisible).toBe(false)
    expect(wrapper.vm.submitting).toBe(false)
    wrapper.unmount()
  })

  it('编辑 409（服务端自行 CAS、请求体不带版本）：明说已被他人修改、刷新列表，并让弹窗的版本号跟上最新行', async () => {
    mockAdminApi.updateErrandZone.mockRejectedValueOnce(new V2ApiError({
      code: 'OPTIMISTIC_LOCK_CONFLICT', number: 10_000, httpStatus: 409, message: '区域已被并发修改',
      traceId: 'tr-zn', retryable: false, details: {}, envelope: true,
    }))
    // 刷新后列表里这一行已是新版本（v3）：弹窗头部的"当前版本"必须跟着变，否则显示在骗人。
    mockAdminApi.listErrandZones
      .mockResolvedValueOnce(pageBody([zoneRow()]))
      .mockResolvedValueOnce(pageBody([zoneRow({ version: 3 })]))
    const wrapper = await mountPage()
    wrapper.vm.openEditDialog(zoneRow())
    wrapper.vm.editName = '并发竞争'
    await wrapper.vm.submitEdit()
    await flushPromises()

    expect(mockElMessage.error).toHaveBeenCalledWith(expect.stringContaining('列表已刷新'))
    expect(mockAdminApi.listErrandZones).toHaveBeenCalledTimes(2)
    expect(wrapper.vm.editRow?.version).toBe(3)
    expect(wrapper.vm.submitting).toBe(false)
    wrapper.unmount()
  })

  it('列表读取失败进错误相位并带 traceId，可重试', async () => {
    mockAdminApi.listErrandZones.mockRejectedValueOnce(new V2ApiError({
      code: 'INTERNAL_ERROR', number: 10_000, httpStatus: 500, message: '服务内部错误',
      traceId: 'tr-zn2', retryable: false, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    expect(wrapper.vm.list.phase.value).toBe('error')
    expect(wrapper.vm.list.errorText.value).toContain('tr-zn2')

    mockAdminApi.listErrandZones.mockResolvedValueOnce(pageBody([zoneRow()]))
    wrapper.vm.refresh()
    await flushPromises()
    expect(wrapper.vm.list.phase.value).toBe('success')
    wrapper.unmount()
  })

  it('加载更多带游标并追加', async () => {
    mockAdminApi.listErrandZones
      .mockReset()
      .mockResolvedValueOnce(pageBody([zoneRow()], { nextCursor: 'cursor-zn', hasMore: true }))
      .mockResolvedValueOnce(pageBody([zoneRow({ id: '0198cccc-7bbb-7ccc-8ddd-eeeeffff0009' })]))
    const wrapper = await mountPage()
    await wrapper.vm.list.loadMore()
    expect(mockAdminApi.listErrandZones).toHaveBeenLastCalledWith(expect.objectContaining({ cursor: 'cursor-zn' }))
    expect(wrapper.vm.list.rows.value).toHaveLength(2)
    wrapper.unmount()
  })
})
