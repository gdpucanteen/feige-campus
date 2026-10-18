/**
 * 低代码业务渲染组件汇总测试（覆盖率补强）。
 *
 * 这些组件此前仅由分发器 LowcodeNode 在运行时按需渲染，但没有任何用例显式挂载，
 * 导致全量覆盖率被拉低（静态 import 但从未执行渲染路径）。本文件逐一挂载并断言
 * 关键渲染与交互（tap / press / asset-failed / 空态 / 兜底分支），把它们的语句与
 * 函数覆盖率补齐到可执行上限。
 */
import { flushPromises, mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import LowcodeOrderCard from './LowcodeOrderCard.vue'
import LowcodeProductInfo from './LowcodeProductInfo.vue'
import LowcodePriceTag from './LowcodePriceTag.vue'
import LowcodeStatusPill from './LowcodeStatusPill.vue'
import LowcodeNoticeBar from './LowcodeNoticeBar.vue'
import LowcodeOperationSlot from './LowcodeOperationSlot.vue'
import LowcodePageFooter from './LowcodePageFooter.vue'
import LowcodeQuickEntryGrid from './LowcodeQuickEntryGrid.vue'
import LowcodeSpacer from './LowcodeSpacer.vue'
import LowcodeSwiperBanner from './LowcodeSwiperBanner.vue'
import LowcodeProductGallery from './LowcodeProductGallery.vue'
import LowcodeTopicChip from './LowcodeTopicChip.vue'
import LowcodeDataList from './LowcodeDataList.vue'

const global = { config: { warnHandler: () => undefined } }

describe('低代码渲染组件 · 业务展示族', () => {
  it('LowcodeOrderCard：订单号/状态/标题/价格渲染，tap 上抛', async () => {
    const wrapper = mount(LowcodeOrderCard, {
      global,
      props: { orderNo: 'NO-2026', status: '已付款', productTitle: '二手吉他', price: 199 },
    })
    expect(wrapper.text()).toContain('NO-2026')
    expect(wrapper.text()).toContain('已付款')
    expect(wrapper.text()).toContain('二手吉他')
    expect(wrapper.text()).toContain('¥199')
    await wrapper.find('.lowcode-order-card').trigger('tap')
    expect(wrapper.emitted('tap')).toHaveLength(1)
    wrapper.unmount()
  })

  it('LowcodeProductInfo：标题 + 卖点（开/关两条路径）', () => {
    const on = mount(LowcodeProductInfo, {
      global,
      props: { title: '保温杯', sellingPoints: ['保暖', '防漏'], showSellingPoints: true },
    })
    expect(on.text()).toContain('保温杯')
    expect(on.text()).toContain('保暖')
    expect(on.text()).toContain('防漏')
    on.unmount()

    const off = mount(LowcodeProductInfo, {
      global,
      props: { title: '保温杯', sellingPoints: ['保暖'], showSellingPoints: false },
    })
    expect(off.findAll('.lowcode-product-info__point')).toHaveLength(0)
    off.unmount()
  })

  it('LowcodePriceTag：现价 + 划线价 + 单位', () => {
    const wrapper = mount(LowcodePriceTag, {
      global,
      props: { price: 99, originalPrice: 199, unit: '件' },
    })
    expect(wrapper.text()).toContain('99')
    expect(wrapper.text()).toContain('199')
    expect(wrapper.text()).toContain('件')
    expect(wrapper.text()).toContain('¥')
    wrapper.unmount()
  })

  it('LowcodeStatusPill：语义色类（合法 tone 与回退 neutral 两条路径）', () => {
    const ok = mount(LowcodeStatusPill, { global, props: { text: '已完成', tone: 'success' } })
    expect(ok.text()).toContain('已完成')
    expect(ok.classes()).toContain('lowcode-status-pill--success')
    ok.unmount()

    const fallback = mount(LowcodeStatusPill, { global, props: { text: '未知', tone: 'bogus-tone' } })
    expect(fallback.classes()).toContain('lowcode-status-pill--neutral')
    fallback.unmount()
  })

  it('LowcodeTopicChip：话题名 + 计数，tap 上抛', async () => {
    const wrapper = mount(LowcodeTopicChip, { global, props: { name: '校园美食', count: 12 } })
    expect(wrapper.text()).toContain('校园美食')
    expect(wrapper.text()).toContain('12')
    await wrapper.find('.lowcode-topic-chip').trigger('tap')
    expect(wrapper.emitted('tap')).toHaveLength(1)
    wrapper.unmount()
  })

  it('LowcodeDataList：条目（标题/描述/状态）+ 卡片/分隔样式 + 空态', () => {
    const wrapper = mount(LowcodeDataList, {
      global,
      props: {
        items: [
          { id: '1', title: '活动一', description: '详情', status: '进行中' },
          { id: '2', name: '活动二' },
        ],
        showDivider: true,
        itemLayout: 'card',
      },
    })
    expect(wrapper.findAll('.lowcode-data-list__item')).toHaveLength(2)
    expect(wrapper.text()).toContain('活动一')
    expect(wrapper.text()).toContain('详情')
    expect(wrapper.text()).toContain('进行中')
    expect(wrapper.text()).toContain('活动二')
    expect(wrapper.find('.lowcode-data-list__item--card').exists()).toBe(true)
    expect(wrapper.find('.lowcode-data-list__item--divider').exists()).toBe(true)
    wrapper.unmount()

    const empty = mount(LowcodeDataList, { global, props: { items: [] } })
    expect(empty.text()).toContain('暂无数据')
    empty.unmount()
  })
})

describe('低代码渲染组件 · 页面壳族 / 运营位', () => {
  it('LowcodeNoticeBar：文案 + 图标 + 滚动分支，tap 上抛', async () => {
    const scroll = mount(LowcodeNoticeBar, {
      global,
      props: { text: '系统维护通知', icon: '🔔', scrollable: true },
    })
    expect(scroll.text()).toContain('系统维护通知')
    expect(scroll.find('.lowcode-notice-bar__text--scroll').exists()).toBe(true)
    await scroll.find('.lowcode-notice-bar').trigger('tap')
    expect(scroll.emitted('tap')).toHaveLength(1)
    scroll.unmount()

    const plain = mount(LowcodeNoticeBar, { global, props: { text: '普通公告', scrollable: false } })
    expect(plain.find('.lowcode-notice-bar__text--scroll').exists()).toBe(false)
    plain.unmount()
  })

  it('LowcodeOperationSlot：标题 + 副标题，tap 上抛', async () => {
    const wrapper = mount(LowcodeOperationSlot, {
      global,
      props: { title: '查看详情', subtitle: '点击进入', link: '/x' },
    })
    expect(wrapper.text()).toContain('查看详情')
    expect(wrapper.text()).toContain('点击进入')
    await wrapper.find('.lowcode-operation-slot').trigger('tap')
    expect(wrapper.emitted('tap')).toHaveLength(1)
    wrapper.unmount()
  })

  it('LowcodePageFooter：多按钮渲染与按压上抛 actionId（primary/secondary）+ 安全区', async () => {
    const wrapper = mount(LowcodePageFooter, {
      global,
      props: {
        buttons: [
          { label: '确定', type: 'primary', actionId: 'confirm' },
          { label: '取消', type: 'secondary', actionId: 'cancel' },
        ],
        showSafeArea: true,
      },
    })
    const btns = wrapper.findAll('.lowcode-page-footer__button')
    expect(btns).toHaveLength(2)
    expect(wrapper.classes()).toContain('lowcode-page-footer--safe')
    await btns[0]!.trigger('tap')
    expect(wrapper.emitted('press')).toEqual([['confirm']])
    await btns[1]!.trigger('tap')
    expect(wrapper.emitted('press')).toEqual([['confirm'], ['cancel']])
    wrapper.unmount()
  })

  it('LowcodeQuickEntryGrid：入口项渲染与 tap 上抛', async () => {
    const wrapper = mount(LowcodeQuickEntryGrid, {
      global,
      props: { entries: [{ icon: '🏠', label: '首页' }, { icon: '📚', label: '图书馆' }], columns: 3 },
    })
    expect(wrapper.findAll('.lowcode-quick-grid__item')).toHaveLength(2)
    expect(wrapper.text()).toContain('首页')
    await wrapper.find('.lowcode-quick-grid__item').trigger('tap')
    expect(wrapper.emitted('tap')).toHaveLength(1)
    wrapper.unmount()
  })

  it('LowcodeSpacer：纯占位节点渲染', () => {
    const wrapper = mount(LowcodeSpacer, { global })
    expect(wrapper.find('.lowcode-spacer').exists()).toBe(true)
    wrapper.unmount()
  })
})

describe('低代码渲染组件 · 图集 / 轮播（含 asset-failed 透传）', () => {
  it('LowcodeProductGallery：多图渲染 + 空态 + 子图加载失败透传 asset-failed', async () => {
    const wrapper = mount(LowcodeProductGallery, {
      global,
      props: {
        images: [{ assetId: 'a', alt: '图一' }, { assetId: 'b' }],
        resolveAsset: (id: string) => `https://cdn/${id}`,
      },
    })
    expect(wrapper.findAll('.lowcode-product-gallery__item')).toHaveLength(2)
    await flushPromises()
    await wrapper.find('image').trigger('error')
    expect(wrapper.emitted('asset-failed')).toHaveLength(1)
    wrapper.unmount()

    const empty = mount(LowcodeProductGallery, { global, props: { images: [] } })
    expect(empty.text()).toContain('暂无商品图片')
    empty.unmount()
  })

  it('LowcodeSwiperBanner：多帧渲染 + 子图加载失败透传 asset-failed', async () => {
    const wrapper = mount(LowcodeSwiperBanner, {
      global,
      props: {
        slides: [{ assetId: 's1' }, { assetId: 's2' }],
        resolveAsset: (id: string) => `https://cdn/${id}`,
      },
    })
    expect(wrapper.findAll('swiper-item')).toHaveLength(2)
    await flushPromises()
    await wrapper.find('image').trigger('error')
    expect(wrapper.emitted('asset-failed')).toHaveLength(1)
    wrapper.unmount()
  })
})
