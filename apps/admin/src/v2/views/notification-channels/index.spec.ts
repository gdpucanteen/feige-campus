/**
 * 通知渠道配置页（V111）交互测试——钉子钉在契约事实上：
 * 挂载即拉配置清单（fail-closed 口径：模板 ID 空 = 未配置，投递降级仅站内信）；
 * 未配置模板的行如实显示降级态；保存按 kind 走 update 且携带完整四渠道配置。
 * 表格族喂本页形状的行（kind/subscribe/official 字段，通用 stub 行没有）。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import type { components } from '@api-schema'

type Schemas = components['schemas']
type ChannelRow = Schemas['AdminNotificationChannelConfig']

const ElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage }))

const api = {
  listNotificationChannels: vi.fn(),
  updateNotificationChannel: vi.fn(),
}
vi.mock('../../api/notificationChannels', () => api)

let stubRow: ChannelRow

function row(overrides: Partial<ChannelRow> = {}): ChannelRow {
  return {
    kind: 'TRADE_ORDER',
    subscribeTemplateId: 'sub-tpl-1',
    officialTemplateId: null,
    routeTemplate: '',
    subscribe: true,
    official: false,
    inApp: true,
    titleField: 'thing1',
    bodyField: 'thing2',
    ...overrides,
  } as ChannelRow
}

async function mountPage() {
  const mod = (await import('./index.vue')).default
  const config = createGlobalConfig()
  config.stubs = {
    ...config.stubs,
    ElTable: { template: '<div class="el-table"><slot /></div>' },
    ElTableColumn: {
      methods: { stubRow: () => stubRow },
      template: '<div class="el-table-column"><slot :row="stubRow()" :index="0" /></div>',
    },
  }
  return mount(mod, { global: config })
}

describe('通知渠道配置页（V111）', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    stubRow = row()
    api.listNotificationChannels.mockResolvedValue({
      items: [
        row(),
        row({ kind: 'ERRAND_ACCEPTED', subscribeTemplateId: null, officialTemplateId: null }),
      ],
    })
    api.updateNotificationChannel.mockImplementation((_kind: string) =>
      Promise.resolve({ kind: _kind, subscribeTemplateId: 'x', officialTemplateId: null,
        inApp: true, titleField: 't', bodyField: 'b' }))
  })

  it('挂载即拉配置清单：kind 与模板 ID 原样渲染，未配置渠道显示降级口径', async () => {
    stubRow = row({ kind: 'ERRAND_ACCEPTED', subscribeTemplateId: null, officialTemplateId: null })
    const wrapper = await mountPage()
    await flushPromises()
    expect(api.listNotificationChannels).toHaveBeenCalledTimes(1)
    // stub 单行喂未配置渠道：降级口径（模板 ID 空）如实渲染，kind 键可见
    expect(wrapper.text()).toContain('ERRAND_ACCEPTED')
    expect(wrapper.text()).toContain('未配置')
    // 行集完整性（含已配置渠道）断言 list.rows
    expect((wrapper.vm as unknown as { list: { rows: { value: ChannelRow[] } } })
      .list.rows.value).toHaveLength(2)
    wrapper.unmount()
  })

  it('保存按 kind 走 update；成功后刷新清单', async () => {
    const wrapper = await mountPage()
    await flushPromises()
    api.updateNotificationChannel.mockClear()
    const vm = wrapper.vm as unknown as {
      openEdit: (r: ChannelRow) => void
      form: Record<string, unknown>
      save: () => Promise<void>
    }
    vm.openEdit(row({ kind: 'TRADE_ORDER' }))
    await flushPromises()
    vm.form.subscribeTemplateId = 'new-tpl-9'
    await vm.save()
    await flushPromises()

    expect(api.updateNotificationChannel).toHaveBeenCalledWith('TRADE_ORDER',
      expect.objectContaining({ subscribeTemplateId: 'new-tpl-9' }))
    expect(ElMessage.success).toHaveBeenCalled()
    expect(api.listNotificationChannels).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('编辑表单预填当前行值：未配置渠道打开时模板 ID 为空串而非 null', async () => {
    stubRow = row({ kind: 'ERRAND_ACCEPTED', subscribeTemplateId: null, officialTemplateId: null })
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      openEdit: (r: ChannelRow) => void
      form: Record<string, unknown>
    }
    vm.openEdit(stubRow)
    await flushPromises()
    expect(vm.form.subscribeTemplateId).toBe('')
    wrapper.unmount()
  })

  it('保存载荷按契约形状组装：channelFlags/fieldMapping JSON 串 + 模板 ID trim；失败透出错误', async () => {
    const wrapper = await mountPage()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      openEdit: (r: ChannelRow) => void
      form: Record<string, unknown>
      save: () => Promise<void>
    }
    // 失败路径：V2ApiError.message 原样透出，弹窗不关、清单不刷
    api.updateNotificationChannel.mockRejectedValueOnce(
      Object.assign(new Error('模板 ID 不存在'), { name: 'V2ApiError' }))
    vm.openEdit(row({ kind: 'TRADE_ORDER', subscribeTemplateId: '  tpl-x  ' }))
    await flushPromises()
    vm.form.subscribeTemplateId = '  tpl-x  '
    await vm.save()
    await flushPromises()
    const [kind, payload] = api.updateNotificationChannel.mock.calls.at(-1) as [string,
      Record<string, string>]
    expect(kind).toBe('TRADE_ORDER')
    expect(payload.subscribeTemplateId).toBe('tpl-x')
    // flags/mapping 是 JSON 串形状（契约 @Pattern ^{.*}$），解析回对象核对键集
    const flags = JSON.parse(payload.channelFlagsJson) as Record<string, unknown>
    expect(flags).toHaveProperty('inApp')
    const mapping = JSON.parse(payload.fieldMappingJson) as Record<string, unknown>
    expect(mapping).toHaveProperty('title')
    expect(ElMessage.error).toHaveBeenCalled()

    // 成功路径：清单刷新
    api.updateNotificationChannel.mockResolvedValueOnce({ kind: 'TRADE_ORDER' })
    await vm.save()
    await flushPromises()
    expect(api.listNotificationChannels).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('按收件对象分「用户通知 / 管理人员通知」两组，管理人员类型不被混到用户组', async () => {
    api.listNotificationChannels.mockResolvedValue({
      items: [
        row({ kind: 'TRADE_ORDER' }),
        row({ kind: 'SECURITY_ALERT', subscribeTemplateId: null }),
        row({ kind: 'REMINDER_APPROVAL', subscribeTemplateId: null }),
      ],
    })
    const wrapper = await mountPage()
    await flushPromises()
    const userGroup = wrapper.find('[data-test="notification-group-USER"]')
    const adminGroup = wrapper.find('[data-test="notification-group-ADMIN"]')
    expect(userGroup.exists()).toBe(true)
    expect(adminGroup.exists()).toBe(true)
    expect(userGroup.text()).toContain('订单状态')
    expect(userGroup.text()).not.toContain('审批待复核提醒')
    expect(adminGroup.text()).toContain('安全告警')
    expect(adminGroup.text()).toContain('审批待复核提醒')
    expect(adminGroup.text()).toContain('小程序订阅')
    expect(adminGroup.text()).toContain('服务号')
    expect(adminGroup.text()).toContain('必达，始终开启')
    wrapper.unmount()
  })

  it('卡片内直接拨订阅开关：走 update 且保留其它字段，成功后刷新', async () => {
    const wrapper = await mountPage()
    await flushPromises()
    api.updateNotificationChannel.mockClear()
    api.listNotificationChannels.mockClear()
    const vm = wrapper.vm as unknown as {
      quickToggle: (r: ChannelRow, channel: 'subscribe' | 'official', next: boolean) => Promise<void>
    }
    await vm.quickToggle(row({
      kind: 'TRADE_ORDER', subscribe: true, official: false,
      subscribeTemplateId: 'sub-tpl-1', titleField: 'thing1', bodyField: 'thing2',
    }), 'subscribe', false)
    await flushPromises()
    expect(api.updateNotificationChannel).toHaveBeenCalledWith('TRADE_ORDER',
      expect.objectContaining({ subscribeTemplateId: 'sub-tpl-1', officialTemplateId: '', routeTemplate: '' }))
    const payload = api.updateNotificationChannel.mock.calls[0][1] as Record<string, string>
    expect(JSON.parse(payload.channelFlagsJson)).toEqual({ subscribe: false, official: false, inApp: true })
    expect(JSON.parse(payload.fieldMappingJson)).toEqual({ title: 'thing1', body: 'thing2' })
    expect(ElMessage.success).toHaveBeenCalled()
    expect(api.listNotificationChannels).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })
})
