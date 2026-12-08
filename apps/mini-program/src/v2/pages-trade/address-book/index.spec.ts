/**
 * 地址簿管理页用例（独立页，与 FeigeAddressPicker 同一套服务端口径）：
 * 打开即加载（默认在前）、搜索过滤、点行进编辑（电话不回填明文）、
 * 左滑删除移行、表单校验与保存回列表。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'

const { taro, tradeApi } = vi.hoisted(() => ({
  taro: {
    showToast: vi.fn(),
    showLoading: vi.fn(),
    hideLoading: vi.fn(),
    navigateTo: vi.fn(),
    showModal: vi.fn(async () => ({ confirm: true })),
  },
  tradeApi: {
    listAddresses: vi.fn(),
    createAddress: vi.fn(),
    updateAddress: vi.fn(),
    deleteAddress: vi.fn(),
    pinAddress: vi.fn(),
    useAddress: vi.fn(),
  },
}))

vi.mock('@tarojs/taro', () => ({ default: taro }))
vi.mock('../../services/api/trade', () => tradeApi)

import { V2ApiError } from '../../services/api/client'

function apiError(code: string, message: string, httpStatus = 409): V2ApiError {
  return new V2ApiError({
    code, number: 70_002, httpStatus, message, traceId: 'trace-abk',
    retryable: false, details: {}, envelope: true,
  })
}

type Entry = Record<string, unknown>

const ENTRIES: Entry[] = [
  { id: 'addr-default', pointName: '海伦堡·青云台8栋', doorDetail: '2单元1302', contactName: '何同学',
    phoneMasked: '183****9196', isDefault: true, createdAt: '2026-10-09T02:00:00Z', updatedAt: '2026-10-09T02:00:00Z' },
  { id: 'addr-2', pointName: '一号宿舍楼菜鸟驿站', contactName: '何同学', phoneMasked: '183****9196',
    isDefault: false, createdAt: '2026-10-09T01:00:00Z', updatedAt: '2026-10-09T01:00:00Z' },
]

function entryOf(id: string): Entry {
  return ENTRIES.find((entry) => entry.id === id)!
}

async function mountPage(): Promise<VueWrapper<unknown>> {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, {
    global: { config: { warnHandler: () => undefined } },
  })
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.clearAllMocks()
  tradeApi.listAddresses.mockResolvedValue({ items: ENTRIES })
  tradeApi.deleteAddress.mockResolvedValue(undefined)
})

describe('地址簿管理页', () => {
  it('打开即加载：按响应顺序渲染、默认徽标、头像取联系人首字', async () => {
    const wrapper = await mountPage()
    expect(tradeApi.listAddresses).toHaveBeenCalledTimes(1)
    const rows = wrapper.findAll('.v2-abk__row')
    expect(rows).toHaveLength(2)
    expect(rows[0]!.text()).toContain('海伦堡·青云台8栋')
    expect(rows[0]!.find('.v2-abk__default').text()).toBe('默认')
    expect(rows[0]!.find('.v2-abk__avatar').text()).toBe('何')
  })

  it('搜索按地点过滤', async () => {
    const wrapper = await mountPage()
    await wrapper.find('.v2-abk__search-input').setValue('菜鸟驿站')
    const rows = wrapper.findAll('.v2-abk__row')
    expect(rows).toHaveLength(1)
    expect(rows[0]!.text()).toContain('一号宿舍楼菜鸟驿站')
  })

  it('点行进编辑：回填地点/门牌，电话不回填明文（留空 = 保留原号）', async () => {
    const wrapper = await mountPage()
    await wrapper.findAll('.v2-abk__row')[0]!.trigger('tap')
    const inputs = wrapper.findAll('.v2-abk-form__input')
    expect((inputs[0]!.element as HTMLInputElement).value).toBe('海伦堡·青云台8栋')
    expect((inputs[3]!.element as HTMLInputElement).value).toBe('')

    tradeApi.updateAddress.mockResolvedValue({ ...entryOf('addr-default'), doorDetail: '3单元' })
    await wrapper.find('.v2-abk-form__save').trigger('tap')
    await flushPromises()
    const body = tradeApi.updateAddress.mock.calls[0]![1] as Record<string, unknown>
    expect(tradeApi.updateAddress).toHaveBeenCalledWith('addr-default', expect.anything())
    expect(body).not.toHaveProperty('phone')
  })

  it('左滑删除：调用软删并移除该行', async () => {
    const wrapper = await mountPage()
    const row = wrapper.findAll('.v2-abk__row')[1]!
    await row.trigger('touchstart', { touches: [{ clientX: 300, clientY: 100 }] })
    await row.trigger('touchmove', { touches: [{ clientX: 220, clientY: 102 }] })
    await row.trigger('touchend')
    const item = wrapper.findAll('.v2-abk__item')[1]!
    await item.find('.v2-abk__action--del').trigger('tap')
    expect(tradeApi.deleteAddress).toHaveBeenCalledWith('addr-2')
    await flushPromises()
    expect(wrapper.findAll('.v2-abk__row')).toHaveLength(1)
  })

  it('新增：地点必填；保存走 create 并刷新列表', async () => {
    const wrapper = await mountPage()
    await wrapper.find('.v2-abk__add').trigger('tap')
    await wrapper.find('.v2-abk-form__save').trigger('tap')
    expect(wrapper.find('.v2-abk-form__error').text()).toBe('请填写地点名称')

    await wrapper.findAll('.v2-abk-form__input')[0]!.setValue('图书馆二楼')
    tradeApi.createAddress.mockResolvedValue({ id: 'addr-new', pointName: '图书馆二楼', isDefault: false })
    await wrapper.find('.v2-abk-form__save').trigger('tap')
    await flushPromises()
    // withSubmitFeedback 引入一层 async 边界：backToList 的导航落在下一微任务拍，补一拍 flush
    await flushPromises()
    expect(tradeApi.createAddress).toHaveBeenCalledWith({
      pointName: '图书馆二楼',
      isDefault: false,
    })
    expect(wrapper.find('.v2-abk-form').exists()).toBe(false)
  })

  it('保存期间 showLoading(mask) 且失败路径也 hideLoading 兜底（提交反馈统一通道）', async () => {
    const wrapper = await mountPage()
    await wrapper.find('.v2-abk__add').trigger('tap')
    await wrapper.findAll('.v2-abk-form__input')[0]!.setValue('图书馆二楼')
    tradeApi.createAddress.mockRejectedValueOnce(new Error('保存失败'))
    await wrapper.find('.v2-abk-form__save').trigger('tap')
    await flushPromises()
    // 失败路径同样走 finally 收口：showLoading(mask) 开启 → hideLoading 兜底
    expect(taro.showLoading).toHaveBeenCalledTimes(1)
    expect(taro.showLoading).toHaveBeenCalledWith({ title: '', mask: true })
    expect(taro.hideLoading).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('配额超限：按错误码 QUOTA_EXCEEDED 展示专用上限提示，不回落服务端文案', async () => {
    const wrapper = await mountPage()
    await wrapper.find('.v2-abk__add').trigger('tap')
    await wrapper.findAll('.v2-abk-form__input')[0]!.setValue('图书馆二楼')
    tradeApi.createAddress.mockRejectedValueOnce(apiError('QUOTA_EXCEEDED', '配额已用尽'))
    await wrapper.find('.v2-abk-form__save').trigger('tap')
    await flushPromises()
    expect(wrapper.find('.v2-abk-form__error').text()).toContain('50 条')
    wrapper.unmount()
  })

  it('编辑冲突：按错误码 CONFLICT 展示回列表重试提示，不按 message 文本匹配', async () => {
    const wrapper = await mountPage()
    await wrapper.findAll('.v2-abk__row')[0]!.trigger('tap')
    tradeApi.updateAddress.mockRejectedValueOnce(apiError('CONFLICT', '地址已被修改，请刷新后重试'))
    await wrapper.find('.v2-abk-form__save').trigger('tap')
    await flushPromises()
    expect(wrapper.find('.v2-abk-form__error').text()).toContain('返回列表后重试')
    wrapper.unmount()
  })

  it('非冲突/配额码：即便 message 含码串也不命中专用分支，走通用兜底', async () => {
    const wrapper = await mountPage()
    await wrapper.find('.v2-abk__add').trigger('tap')
    await wrapper.findAll('.v2-abk-form__input')[0]!.setValue('图书馆二楼')
    tradeApi.createAddress.mockRejectedValueOnce(apiError('VALIDATION_FAILED', 'CONFLICT 字样仅出现在文案里', 400))
    await wrapper.find('.v2-abk-form__save').trigger('tap')
    await flushPromises()
    const errorText = wrapper.find('.v2-abk-form__error').text()
    expect(errorText).not.toContain('返回列表后重试')
    expect(errorText).not.toContain('50 条')
    wrapper.unmount()
  })
})
