/**
 * 地址簿选择器用例：打开即拉取并按响应顺序渲染（默认徽标/脱敏电话/门牌副行）、
 * 搜索过滤、点选 emit select 且触达 lastUsedAt、左滑置顶/删除、
 * 表单校验（地点必填）、"保存并使用"流（create 后即选中）、编辑留空电话 = 保留原号。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import FeigeAddressPicker from './FeigeAddressPicker.vue'

const { taro, tradeApi } = vi.hoisted(() => ({
  taro: { showToast: vi.fn(), navigateTo: vi.fn(), showModal: vi.fn(async () => ({ confirm: true })) },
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
    code, number: 70_002, httpStatus, message, traceId: 'trace-picker',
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

async function mountOpened(): Promise<VueWrapper<any>> {
  const wrapper = mount(FeigeAddressPicker, { props: { visible: false } })
  await wrapper.setProps({ visible: true })
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.clearAllMocks()
  tradeApi.listAddresses.mockResolvedValue({ items: ENTRIES })
  tradeApi.useAddress.mockResolvedValue(ENTRIES[0])
  tradeApi.deleteAddress.mockResolvedValue(undefined)
})

describe('FeigeAddressPicker', () => {
  it('打开即拉取地址簿：按响应顺序渲染、默认行带徽标、副行含联系人+脱敏电话+门牌', async () => {
    const wrapper = await mountOpened()
    expect(tradeApi.listAddresses).toHaveBeenCalledTimes(1)
    const rows = wrapper.findAll('.v2-addr__row')
    expect(rows).toHaveLength(2)
    expect(rows[0]!.text()).toContain('海伦堡·青云台8栋')
    expect(rows[0]!.find('.v2-addr__default').text()).toBe('默认')
    expect(rows[0]!.find('.v2-addr__sub').text()).toContain('183****9196')
    expect(rows[0]!.find('.v2-addr__sub').text()).toContain('2单元1302')
    expect(rows[0]!.find('.v2-addr__avatar').text()).toBe('何')
    expect(rows[1]!.find('.v2-addr__default').exists()).toBe(false)
  })

  it('搜索按地点过滤；点选行 emit select 并触发 useAddress 触达', async () => {
    const wrapper = await mountOpened()
    await wrapper.find('.v2-addr__search-input').setValue('菜鸟驿站')
    const rows = wrapper.findAll('.v2-addr__row')
    expect(rows).toHaveLength(1)
    expect(rows[0]!.text()).toContain('一号宿舍楼菜鸟驿站')

    await wrapper.find('.v2-addr__search-input').setValue('')
    await wrapper.findAll('.v2-addr__row')[0]!.trigger('tap')
    expect(wrapper.emitted('select')).toEqual([[entryOf('addr-default')]])
    expect(tradeApi.useAddress).toHaveBeenCalledWith('addr-default')
  })

  it('管理地址入口：收起弹层（emit close）并跳独立管理页', async () => {
    const wrapper = await mountOpened()
    await wrapper.find('.v2-addr__manage').trigger('tap')
    expect(wrapper.emitted('close')).toHaveLength(1)
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages-trade/address-book/index' })
  })

  it('左滑展开行内动作：置顶调用 pin 且清掉其余行的默认位', async () => {
    const wrapper = await mountOpened()
    tradeApi.pinAddress.mockResolvedValue({ ...entryOf('addr-2'), isDefault: true })
    // 动作按钮是 .v2-addr__row 的兄弟节点（绝对定位垫在行后），挂在 .v2-addr__item 层级
    const item = wrapper.findAll('.v2-addr__item')[1]!
    await item.find('.v2-addr__row').trigger('touchstart', { touches: [{ clientX: 300, clientY: 120 }] })
    await item.find('.v2-addr__row').trigger('touchmove', { touches: [{ clientX: 200, clientY: 122 }] })
    await item.find('.v2-addr__row').trigger('touchend')
    // touchend 翻转 swipedId 会重渲染，旧 wrapper 失效：重新查询再点动作
    const opened = wrapper.findAll('.v2-addr__item')[1]!
    expect(opened.find('.v2-addr__row').classes()).toContain('v2-addr__row--open')

    await opened.find('.v2-addr__action--pin').trigger('tap')
    expect(tradeApi.pinAddress).toHaveBeenCalledWith('addr-2')
    await flushPromises()
    const items = wrapper.findAll('.v2-addr__item')
    expect(items[1]!.find('.v2-addr__default').exists()).toBe(true)
    expect(items[0]!.find('.v2-addr__default').exists()).toBe(false)
  })

  it('删除：调用软删接口并移除该行；纵向滚动手势不劫持为左滑', async () => {
    const wrapper = await mountOpened()
    const item = wrapper.findAll('.v2-addr__item')[1]!
    const row = item.find('.v2-addr__row')
    await row.trigger('touchstart', { touches: [{ clientX: 200, clientY: 100 }] })
    await row.trigger('touchmove', { touches: [{ clientX: 198, clientY: 220 }] })
    await row.trigger('touchend')
    expect(wrapper.findAll('.v2-addr__item')[1]!.find('.v2-addr__row').classes())
      .not.toContain('v2-addr__row--open')

    await wrapper.findAll('.v2-addr__item')[1]!.find('.v2-addr__row')
      .trigger('touchstart', { touches: [{ clientX: 300, clientY: 100 }] })
    await wrapper.findAll('.v2-addr__item')[1]!.find('.v2-addr__row')
      .trigger('touchmove', { touches: [{ clientX: 220, clientY: 102 }] })
    await wrapper.findAll('.v2-addr__item')[1]!.find('.v2-addr__row').trigger('touchend')
    // 重渲染后重新查询条目，再点删除
    const opened = wrapper.findAll('.v2-addr__item')[1]!
    await opened.find('.v2-addr__action--del').trigger('tap')
    expect(tradeApi.deleteAddress).toHaveBeenCalledWith('addr-2')
    await flushPromises()
    expect(wrapper.findAll('.v2-addr__row')).toHaveLength(1)
  })

  it('新增：地点必填；"保存并使用"创建后直接 emit select', async () => {
    const wrapper = await mountOpened()
    await wrapper.find('.v2-addr__add').trigger('tap')
    expect(wrapper.find('.v2-addr-form').exists()).toBe(true)

    await wrapper.find('.v2-addr-form__save').trigger('tap')
    expect(wrapper.find('.v2-addr-form__error').text()).toBe('请填写地点名称')
    expect(tradeApi.createAddress).not.toHaveBeenCalled()

    await wrapper.find('.v2-addr-form__input').setValue('图书馆二楼自习区')
    tradeApi.createAddress.mockResolvedValue({ id: 'addr-new', pointName: '图书馆二楼自习区', isDefault: false })
    await wrapper.find('.v2-addr-form__save').trigger('tap')
    await flushPromises()
    expect(tradeApi.createAddress).toHaveBeenCalledWith({
      pointName: '图书馆二楼自习区',
      isDefault: false,
    })
    expect(wrapper.emitted('select')).toEqual([[{ id: 'addr-new', pointName: '图书馆二楼自习区', isDefault: false }]])
  })

  it('编辑：电话不回填明文，留空保存 = 请求体不带 phone（保留原号语义）', async () => {
    const wrapper = await mountOpened()
    await wrapper.findAll('.v2-addr__edit')[0]!.trigger('tap')
    const inputs = wrapper.findAll('.v2-addr-form__input')
    expect((inputs[0]!.element as HTMLInputElement).value).toBe('海伦堡·青云台8栋')
    expect((inputs[3]!.element as HTMLInputElement).value).toBe('')

    tradeApi.updateAddress.mockResolvedValue({ ...entryOf('addr-default') })
    await wrapper.find('.v2-addr-form__save').trigger('tap')
    await flushPromises()
    const body = tradeApi.updateAddress.mock.calls[0]![1] as Record<string, unknown>
    expect(tradeApi.updateAddress).toHaveBeenCalledWith('addr-default', expect.anything())
    expect(body).not.toHaveProperty('phone')
    expect(body.pointName).toBe('海伦堡·青云台8栋')
  })

  it('新增配额超限：按 QUOTA_EXCEEDED 码展示上限提示，不回落服务端文案', async () => {
    const wrapper = await mountOpened()
    await wrapper.find('.v2-addr__add').trigger('tap')
    await wrapper.find('.v2-addr-form__input').setValue('图书馆二楼自习区')
    tradeApi.createAddress.mockRejectedValueOnce(apiError('QUOTA_EXCEEDED', '配额已用尽'))
    await wrapper.find('.v2-addr-form__save').trigger('tap')
    await flushPromises()
    expect(wrapper.find('.v2-addr-form__error').text()).toContain('50 条')
  })

  it('编辑冲突：按 CONFLICT 码展示回列表重试提示，不按 message 文本匹配', async () => {
    const wrapper = await mountOpened()
    await wrapper.findAll('.v2-addr__edit')[0]!.trigger('tap')
    tradeApi.updateAddress.mockRejectedValueOnce(apiError('CONFLICT', '地址已被修改，请刷新后重试'))
    await wrapper.find('.v2-addr-form__save').trigger('tap')
    await flushPromises()
    expect(wrapper.find('.v2-addr-form__error').text()).toContain('返回列表后重试')
  })

  it('非冲突/配额码：文案含码串也不命中专用分支，走通用兜底', async () => {
    const wrapper = await mountOpened()
    await wrapper.find('.v2-addr__add').trigger('tap')
    await wrapper.find('.v2-addr-form__input').setValue('图书馆二楼自习区')
    tradeApi.createAddress.mockRejectedValueOnce(apiError('VALIDATION_FAILED', 'CONFLICT 字样仅在文案里', 400))
    await wrapper.find('.v2-addr-form__save').trigger('tap')
    await flushPromises()
    const text = wrapper.find('.v2-addr-form__error').text()
    expect(text).not.toContain('返回列表后重试')
    expect(text).not.toContain('50 条')
  })
})
