/**
 * 管理端话题管理页用例：挂载即拉列表（游标分页，首屏不带游标）、加载更多携带 nextCursor、
 * 创建走幂等回执（created 两种文案）、失败报错不打断页面；治理动作（2026-10-24）：
 * 改名走 PATCH、停用强制理由（ElMessageBox.prompt 拦截空理由，不发请求）。
 *
 * 分页用例是论坛审查 2026-10-12 P2-9 的回归钉子：此前本页写死 limit:100 且无游标/加载更多，
 * 第 100 条之后的话题在治理台不可达，且旧断言把该行为锁死。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'

const { adminApi, elMessage, elMessageBox } = vi.hoisted(() => ({
  adminApi: {
    listAdminTopics: vi.fn(),
    createAdminTopic: vi.fn(),
    updateAdminTopic: vi.fn(),
    deleteAdminTopic: vi.fn(),
  },
  elMessage: { success: vi.fn(), error: vi.fn(), warning: vi.fn() },
  elMessageBox: { prompt: vi.fn() },
}))

vi.mock('@/v2/api/admin', () => adminApi)
vi.mock('element-plus', () => ({ ElMessage: elMessage, ElMessageBox: elMessageBox }))
vi.mock('../shared/errors', () => ({ describeActionFailure: (cause: unknown) => `失败:${String(cause)}` }))
interface ListVm {
  list: {
    rows: { value: Array<{ id: string; name: string; contentCount: number }> }
    loadMore: () => Promise<void>
  }
  name: string
  creating: boolean
  submit: () => Promise<void>
  renameVisible: { value: boolean }
  renameName: { value: string }
  openRename: (row: { id: string; name: string; contentCount: number }) => void
  confirmRename: () => Promise<void>
  archive: (row: { id: string; name: string; contentCount: number }) => Promise<void>
}

async function mountPage(): Promise<ReturnType<typeof mount>> {
  const mod = await import('./index.vue')
  // createGlobalConfig 注册 ElTable/ElTableColumn/ElCard/ElDialog… 的通用 stub：
  // 本页操作列带作用域插槽（#default="{ row }}"），裸挂载时未知组件会把 undefined 传进插槽
  // 直接抛 destructure 错（板块列表 spec 同款处理）。
  const wrapper = mount(mod.default, createGlobalConfig())
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.clearAllMocks()
  adminApi.listAdminTopics.mockResolvedValue({
    items: [{ id: 't-1', name: '校园树洞', contentCount: 5 }],
    nextCursor: null,
    hasMore: false,
  })
})

describe('v2 管理端话题管理页', () => {
  it('挂载即拉列表并填充行数据（首屏不带游标）', async () => {
    const wrapper = await mountPage()
    expect(adminApi.listAdminTopics).toHaveBeenCalledWith({ limit: 20 })
    const vm = wrapper.vm as unknown as ListVm
    expect(vm.list.rows.value).toEqual([{ id: 't-1', name: '校园树洞', contentCount: 5 }])
    wrapper.unmount()
  })

  it('加载更多：携带服务端返回的 nextCursor 并追加新页', async () => {
    adminApi.listAdminTopics
      .mockResolvedValueOnce({ items: [{ id: 't-1', name: '校园树洞', contentCount: 5 }], nextCursor: 'cur-2', hasMore: true })
      .mockResolvedValueOnce({ items: [{ id: 't-2', name: '考研互助', contentCount: 1 }], nextCursor: null, hasMore: false })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ListVm
    await vm.list.loadMore()
    await flushPromises()
    expect(adminApi.listAdminTopics).toHaveBeenLastCalledWith({ limit: 20, cursor: 'cur-2' })
    expect(vm.list.rows.value.map((item) => item.id)).toEqual(['t-1', 't-2'])
    wrapper.unmount()
  })

  it('创建：回执 created=true 提示已创建并刷新列表', async () => {
    adminApi.createAdminTopic.mockResolvedValue({
      topic: { id: 't-2', name: '考研互助', contentCount: 0 },
      created: true,
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ListVm
    vm.name = '考研互助'
    await vm.submit()
    await flushPromises()
    expect(adminApi.createAdminTopic).toHaveBeenCalledWith('考研互助')
    expect(elMessage.success).toHaveBeenCalledWith('已创建「考研互助」')
    // 创建后刷新列表（第二次调用）
    expect(adminApi.listAdminTopics.mock.calls.length).toBeGreaterThanOrEqual(2)
    wrapper.unmount()
  })

  it('幂等重放：created=false 提示已存在（非错误）', async () => {
    adminApi.createAdminTopic.mockResolvedValue({
      topic: { id: 't-1', name: '校园树洞', contentCount: 5 },
      created: false,
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ListVm
    vm.name = '校园树洞'
    await vm.submit()
    await flushPromises()
    expect(elMessage.success).toHaveBeenCalledWith('「校园树洞」已存在（幂等）')
    expect(elMessage.error).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('创建失败：报错文案且不清空输入', async () => {
    adminApi.createAdminTopic.mockRejectedValue(new Error('boom'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ListVm
    vm.name = '会失败的'
    await vm.submit()
    await flushPromises()
    expect(elMessage.error).toHaveBeenCalledWith('失败:Error: boom')
    expect(vm.name).toBe('会失败的')
    wrapper.unmount()
  })

  it('改名：PATCH 携带新名，成功后刷新列表', async () => {
    adminApi.updateAdminTopic.mockResolvedValue({ topic: { id: 't-1', name: '校园树洞2', contentCount: 5 } })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ListVm
    vm.openRename({ id: 't-1', name: '校园树洞', contentCount: 5 })
    vm.renameName = '校园树洞2'
    await vm.confirmRename()
    await flushPromises()
    expect(adminApi.updateAdminTopic).toHaveBeenCalledWith('t-1', '校园树洞2')
    expect(elMessage.success).toHaveBeenCalled()
    expect(adminApi.listAdminTopics.mock.calls.length).toBeGreaterThanOrEqual(2)
    expect(vm.renameVisible).toBe(false)
    wrapper.unmount()
  })

  it('改名：改成现名是幂等空操作，不发请求', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ListVm
    vm.openRename({ id: 't-1', name: '校园树洞', contentCount: 5 })
    vm.renameName = '校园树洞'
    await vm.confirmRename()
    await flushPromises()
    expect(adminApi.updateAdminTopic).not.toHaveBeenCalled()
    expect(vm.renameVisible).toBe(false)
    wrapper.unmount()
  })

  it('停用：理由必填（prompt 取消/理由过短不发请求），带理由走 DELETE 并刷新', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ListVm
    const row = { id: 't-1', name: '校园树洞', contentCount: 5 }
    // 取消：prompt reject → 不发请求
    elMessageBox.prompt.mockRejectedValueOnce(new Error('cancel'))
    await vm.archive(row)
    expect(adminApi.deleteAdminTopic).not.toHaveBeenCalled()
    // 理由过短：prompt resolve 空串 → 不发请求
    elMessageBox.prompt.mockResolvedValueOnce({ value: ' ' })
    await vm.archive(row)
    expect(adminApi.deleteAdminTopic).not.toHaveBeenCalled()
    // 正常停用
    elMessageBox.prompt.mockResolvedValueOnce({ value: ' 话题已重复 ' })
    adminApi.deleteAdminTopic.mockResolvedValueOnce({ topic: row, archived: true })
    await vm.archive(row)
    expect(adminApi.deleteAdminTopic).toHaveBeenCalledWith('t-1', '话题已重复')
    expect(elMessage.success).toHaveBeenCalled()
    expect(adminApi.listAdminTopics.mock.calls.length).toBeGreaterThanOrEqual(2)
    wrapper.unmount()
  })

  it('停用理由校验同时钉住契约上下限：512 字放行，513 字拦住', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as ListVm
    const row = { id: 't-max', name: '校园树洞', contentCount: 0 }
    elMessageBox.prompt.mockResolvedValueOnce({ value: 'x' })
    await vm.archive(row)
    const options = elMessageBox.prompt.mock.calls.at(-1)?.[2] as { inputValidator: (v: string) => true | string }
    expect(typeof options.inputValidator).toBe('function')
    expect(options.inputValidator('ab')).toBe(true)
    expect(options.inputValidator('a'.repeat(512))).toBe(true)
    expect(options.inputValidator('a'.repeat(513))).toBe('停用理由至少 2 个字')
    expect(options.inputValidator('')).not.toBe(true)
    wrapper.unmount()
  })
})
