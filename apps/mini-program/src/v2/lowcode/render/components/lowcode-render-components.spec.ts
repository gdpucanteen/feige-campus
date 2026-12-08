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
import LowcodeImage from './LowcodeImage.vue'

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
    // 状态文字走 info-text、价格走 danger-text 档（非文字档 --feige-info/--feige-danger 对比度不达）
    expect(wrapper.find('.lowcode-order-card__status').attributes('style')).toContain('--feige-info-text')
    expect(wrapper.find('.lowcode-order-card__price').attributes('style')).toContain('--feige-danger-text')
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

  it('LowcodeProductInfo：titleSize/titleColor 行内覆盖（标题自定义真生效）', () => {
    const wrapper = mount(LowcodeProductInfo, {
      global,
      props: { title: '保温杯', titleSize: 40, titleColor: '#ff4d4f' },
    })
    const title = wrapper.find('.lowcode-product-info__title')
    expect(title.attributes('style')).toContain('calc(40 * var(--feige-rpx))')
    expect(title.attributes('style')).toContain('rgb(255, 77, 79)')
    wrapper.unmount()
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
    // 现价与符号走 danger-text 档（--feige-danger 非文字档白/浅底对比度不达）
    expect(wrapper.find('.lowcode-price-tag__price').attributes('style')).toContain('--feige-danger-text')
    expect(wrapper.find('.lowcode-price-tag__symbol').attributes('style')).toContain('--feige-danger-text')
    wrapper.unmount()
  })

  it('LowcodeStatusPill：语义色类（合法 tone 与回退 neutral 两条路径）', () => {
    const ok = mount(LowcodeStatusPill, { global, props: { text: '已完成', tone: 'success' } })
    expect(ok.text()).toContain('已完成')
    expect(ok.classes()).toContain('lowcode-status-pill--success')
    // 文字一律走 -text 档；success/danger/info 非文字档对比度不达标签正文
    expect(ok.attributes('style')).toContain('--feige-success-text')
    ok.unmount()

    const danger = mount(LowcodeStatusPill, { global, props: { text: '已取消', tone: 'danger' } })
    expect(danger.attributes('style')).toContain('--feige-danger-text')
    danger.unmount()

    const info = mount(LowcodeStatusPill, { global, props: { text: '处理中', tone: 'info' } })
    expect(info.attributes('style')).toContain('--feige-info-text')
    info.unmount()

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

  it('LowcodeTopicChip：fontSize/textColor 行内覆盖 class 固定值（改字号真生效，非假能力）', () => {
    const wrapper = mount(LowcodeTopicChip, {
      global,
      props: { name: '热门', count: 128, fontSize: 32, textColor: '#ff4d4f' },
    })
    const name = wrapper.find('.lowcode-topic-chip__name')
    expect(name.attributes('style')).toContain('calc(32 * var(--feige-rpx)')
    const chip = wrapper.find('.lowcode-topic-chip')
    expect(chip.attributes('style')).toContain('rgb(255, 77, 79)')
    const count = wrapper.find('.lowcode-topic-chip__count')
    expect(count.attributes('style')).toContain('var(--feige-rpx)')
    wrapper.unmount()
  })

  it('LowcodeImage：radius prop 作用于图片本体裁剪（borderRadius + overflow hidden）', () => {
    const wrapper = mount(LowcodeImage, {
      global,
      props: { asset: { assetId: 'a1' }, fit: 'cover', radius: 24, resolveAsset: async () => 'https://cdn.example/a1.png' },
    })
    return wrapper.vm.$nextTick().then(() => {
      const img = wrapper.find('image')
      expect(img.exists()).toBe(true)
      expect(img.attributes('style')).toContain('calc(24 * var(--feige-rpx))')
      expect(img.attributes('style')).toContain('hidden')
      wrapper.unmount()
    })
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

    // 空态文案可配：搜索页不能对用户说“暂无数据”，要说“输入关键词开始搜索”。
    const custom = mount(LowcodeDataList, { global, props: { items: [], emptyText: '输入关键词开始搜索' } })
    expect(custom.text()).toContain('输入关键词开始搜索')
    expect(custom.text()).not.toContain('暂无数据')
    custom.unmount()
  })

  it('LowcodeDataList：通知/地址字段走真实契约键（snippet / pointName / doorDetail）', () => {
    const wrapper = mount(LowcodeDataList, {
      global,
      props: {
        items: [
          { id: 'n1', title: '有人回复了你', snippet: '这条评论说得很在理', createdAt: '2026-11-09T00:00:00Z' },
          { id: 'a1', pointName: '第三教学楼', doorDetail: 'A 座 302', phoneMasked: '138****5678', isDefault: true },
        ],
      },
    })
    expect(wrapper.text()).toContain('有人回复了你')
    expect(wrapper.text()).toContain('这条评论说得很在理')
    expect(wrapper.text()).toContain('第三教学楼')
    expect(wrapper.text()).toContain('A 座 302')
    wrapper.unmount()
  })

  it('LowcodeDataList：点击行上抛该行原始数据（只有 clickable 时整行可点）', async () => {
    const items = [{ id: 'listing-1', title: '台灯' }, { id: 'listing-2', title: '教材' }]
    const wrapper = mount(LowcodeDataList, { global, props: { items } })
    expect(wrapper.findAll('.lowcode-data-list__item--tappable')).toHaveLength(0)
    await wrapper.findAll('.lowcode-data-list__item')[0].trigger('tap')
    expect(wrapper.emitted('item-tap')).toBeUndefined()

    const clickable = mount(LowcodeDataList, { global, props: { items, clickable: true } })
    expect(clickable.findAll('.lowcode-data-list__item--tappable')).toHaveLength(2)
    await clickable.findAll('.lowcode-data-list__item')[1].trigger('tap')
    expect(clickable.emitted('item-tap')?.[0]).toEqual([items[1]])
  })

  it('LowcodeDataList：契约价格字段 priceAmountMinor 渲染为 ¥x.xx，conditionLevel 走 i18n 成色文案，样式 props 全量注入', () => {
    const wrapper = mount(LowcodeDataList, {
      global,
      props: {
        items: [
          { id: '1', title: '机械键盘', description: '95 新', priceAmountMinor: 12900, conditionLevel: 'LIKE_NEW' },
          { id: '2', title: '教科书', price: 15, conditionLevel: 'GOOD' },
        ],
        itemLayout: 'card',
        titleSize: 32,
        titleColor: '#333',
        titleWeight: 800,
        descriptionSize: 24,
        descriptionColor: '#888',
        priceSize: 36,
        priceColor: '#ff4d4f',
        priceWeight: 700,
        statusSize: 22,
        statusColor: '#52c41a',
        cardRadius: 16,
        cardPadding: 20,
        cardBackground: '#fff',
      },
    })
    expect(wrapper.text()).toContain('¥129.00')
    expect(wrapper.text()).toContain('¥15.00')
    expect(wrapper.text()).toContain('几乎全新')
    expect(wrapper.text()).toContain('良好')
    const price = wrapper.find('.lowcode-data-list__price')
    expect(price.exists()).toBe(true)
    expect(price.attributes('style')).toContain('calc(36 * var(--feige-rpx)')
    expect(price.attributes('style')).toContain('rgb(255, 77, 79)')
    expect(price.attributes('style')).toContain('700')
    const card = wrapper.find('.lowcode-data-list__item--card')
    expect(card.attributes('style')).toContain('calc(16 * var(--feige-rpx))')
    expect(card.attributes('style')).toContain('rgb(255, 255, 255)')
    wrapper.unmount()
  })

  it('LowcodeDataList：无价格/成色字段时价格行与状态行不渲染', () => {
    const wrapper = mount(LowcodeDataList, {
      global,
      props: { items: [{ id: '1', title: '普通条目', description: '无价格' }] },
    })
    expect(wrapper.find('.lowcode-data-list__price').exists()).toBe(false)
    expect(wrapper.find('.lowcode-data-list__status').exists()).toBe(false)
    wrapper.unmount()
  })
})

describe('低代码渲染组件 · 页面壳族 / 运营位', () => {
  it('LowcodeNoticeBar：文案 + 图标 + 滚动分支，tap 上抛', async () => {
    const scroll = mount(LowcodeNoticeBar, {
      global,
      props: { text: '系统维护通知', icon: '🔔', scrollable: true },
    })
    expect(scroll.text()).toContain('系统维护通知')
    // 物料传入自定义图标字符时原样保留（text 分支）
    expect(scroll.find('.lowcode-notice-bar__icon').text()).toContain('🔔')
    expect(scroll.find('.lowcode-notice-bar__text--scroll').exists()).toBe(true)
    await scroll.find('.lowcode-notice-bar').trigger('tap')
    expect(scroll.emitted('tap')).toHaveLength(1)
    scroll.unmount()

    const plain = mount(LowcodeNoticeBar, { global, props: { text: '普通公告', scrollable: false } })
    // 缺省喇叭走线性 feige-i 图标族（不再用 emoji）
    expect(plain.find('.feige-i-notice-gray').exists()).toBe(true)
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

  it('LowcodeQuickEntryGrid：每格合法 link 独立上抛 entry-tap，不再触发整块 tap', async () => {
    const wrapper = mount(LowcodeQuickEntryGrid, {
      global,
      props: { entries: [
        { icon: '🏠', label: '首页', link: '/v2/pages/feed/index' },
        { icon: '📚', label: '图书馆' },
      ] },
    })
    const items = wrapper.findAll('.lowcode-quick-grid__item')
    await items[0]!.trigger('tap')
    expect(wrapper.emitted('entry-tap')?.[0]).toEqual([{ icon: '🏠', label: '首页', link: '/v2/pages/feed/index' }])
    expect(wrapper.emitted('tap')).toBeUndefined()
    await items[1]!.trigger('tap')
    expect(wrapper.emitted('tap')).toHaveLength(1)
    wrapper.unmount()
  })

  it('LowcodeQuickEntryGrid：外链 link 被收窄，回落整块 tap 动作', async () => {
    const wrapper = mount(LowcodeQuickEntryGrid, {
      global,
      props: { entries: [{ icon: '🌐', label: '外链', link: 'https://evil.example/x' }] },
    })
    await wrapper.find('.lowcode-quick-grid__item').trigger('tap')
    expect(wrapper.emitted('entry-tap')).toBeUndefined()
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
