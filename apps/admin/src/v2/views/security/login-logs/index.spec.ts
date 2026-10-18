/**
 * 安全中心 · 登录日志页：钉住"结果三态显式传 success"。
 *
 * 旧行为缺陷：页面从不发送 success，而服务端当时把缺省当 false（只看失败）——
 * 管理员打开"登录日志"永远看不到成功登录，安全审计的事实被静默截断。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import type { components } from '@api-schema'

type Schemas = components['schemas']
type Row = Schemas['AdminLoginLogView']

const mockAdminApi = {
  listAdminLoginLogs: vi.fn(),
}
vi.mock('../../../api/admin', () => mockAdminApi)

function page(items: Row[]): { items: Row[]; nextCursor: null; hasMore: boolean } {
  return { items, nextCursor: null, hasMore: false }
}

function row(overrides: Partial<Row> = {}): Row {
  return {
    id: '0197aaaa-7bbb-7ccc-8ddd-eeeeffff0001',
    identifier: '138****1234',
    success: true,
    anomaly: false,
    occurredAt: '2026-10-18T01:00:00Z',
    ...overrides,
  }
}

async function mountPage() {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, createGlobalConfig())
  await flushPromises()
  return wrapper
}

function lastQuery(): Record<string, unknown> {
  const calls = mockAdminApi.listAdminLoginLogs.mock.calls
  return calls[calls.length - 1]?.[0] as Record<string, unknown>
}

beforeEach(() => {
  vi.resetAllMocks()
  mockAdminApi.listAdminLoginLogs.mockResolvedValue(page([row()]))
})

describe('安全中心 · 登录日志', () => {
  it('默认"全部"：不传 success（服务端 null=全部），页面同时渲染三态选项', async () => {
    const wrapper = await mountPage()
    expect(mockAdminApi.listAdminLoginLogs).toHaveBeenCalledTimes(1)
    expect(lastQuery().success).toBeUndefined()
    expect(wrapper.text()).toContain('全部')
    expect(wrapper.text()).toContain('成功')
    expect(wrapper.text()).toContain('失败')
    wrapper.unmount()
  })

  it('成功 / 失败 / 全部三态切换时显式传 success 布尔值', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      resultFilter: string
      runQuery: () => void
    }

    vm.resultFilter = 'success'
    vm.runQuery()
    await flushPromises()
    expect(lastQuery().success).toBe(true)

    vm.resultFilter = 'failed'
    vm.runQuery()
    await flushPromises()
    expect(lastQuery().success).toBe(false)

    vm.resultFilter = 'all'
    vm.runQuery()
    await flushPromises()
    expect(lastQuery().success).toBeUndefined()
    wrapper.unmount()
  })

  it('异常筛选与结果筛选叠加：两个参数同时进查询串', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      anomalyOnly: boolean
      resultFilter: string
      runQuery: () => void
    }
    vm.resultFilter = 'failed'
    vm.anomalyOnly = true
    vm.runQuery()
    await flushPromises()
    expect(lastQuery()).toMatchObject({ success: false, anomalyOnly: true })
    wrapper.unmount()
  })

  it('行数据取自契约字段：identifier / ipPrefix / success 原样进入列表状态', async () => {
    mockAdminApi.listAdminLoginLogs.mockResolvedValue(page([
      row({ id: 'a1', identifier: 'u@example.com', success: false, anomaly: true, ipPrefix: '10.1.' }),
    ]))
    const wrapper = await mountPage()
    const list = (wrapper.vm as unknown as {
      list: { rows: { value: Row[] }; phase: { value: string } }
    }).list
    expect(list.phase.value).toBe('success')
    expect(list.rows.value).toHaveLength(1)
    expect(list.rows.value[0]).toMatchObject({ identifier: 'u@example.com', ipPrefix: '10.1.', success: false })
    wrapper.unmount()
  })
})
