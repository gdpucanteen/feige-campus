/**
 * 低代码核心组件补测（最终轮，2026-10-25）。
 *
 * 覆盖此前零测试的 7 个核心组件：AddressPicker（跑腿模板取送地址）、Button（节点级
 * overrideStyle 双通道）、Container（布局外壳）、ControlledEntry（actionKey 事件链）、
 * Divider（thickness/inset）、RichText（markdown 分块 + 双通道）、Icon（字形映射）。
 * 钉住"样式双通道兜底 + 事件上抛 + 核心渲染"，防假能力回归。
 *
 * 断言口径与既有组件 spec 一致：事件用 trigger('tap')；样式用 attributes('style')
 * 字符串包含断言。jsdom 约束：hex 颜色归一化为 rgb()；padding/margin/height/width/
 * border-width/border 简写等含 rpx 的长度声明会被整条丢弃（border-radius/min-height/
 * font-size calc() 存活）——故 rpx 长度断言只覆盖存活属性，丢弃项改断言存活的
 * 相邻属性证明分支已执行（如 border-width>0 → border-style: solid）。
 */
import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import LowcodeAddressPicker from './LowcodeAddressPicker.vue'
import LowcodeButton from './LowcodeButton.vue'
import LowcodeContainer from './LowcodeContainer.vue'
import LowcodeControlledEntry from './LowcodeControlledEntry.vue'
import LowcodeDivider from './LowcodeDivider.vue'
import LowcodeIcon from './LowcodeIcon.vue'
import LowcodeRichText from './LowcodeRichText.vue'

const global = { config: { warnHandler: () => undefined } }

describe('低代码核心组件 · 地址选择器（跑腿模板取送地址）', () => {
  it('label/占位/选中值渲染；边框/圆角/高度/字号样式注入', () => {
    const wrapper = mount(LowcodeAddressPicker, {
      props: {
        label: '取件地址', placeholder: '请选择取件地址', value: 'dorm-a',
        options: [{ value: 'dorm-a', label: '宿舍楼 A 栋' }, { value: 'lib', label: '图书馆' }],
        borderColor: '#1677ff', borderWidth: 2, radius: 16, height: 96, fontSize: 32,
      },
      global,
    })
    expect(wrapper.text()).toContain('取件地址')
    expect(wrapper.text()).toContain('宿舍楼 A 栋')
    const style = wrapper.find('.lowcode-address-picker').attributes('style') ?? ''
    // jsdom：hex→rgb；border-width/height 的 rpx 长度被丢弃，用存活的 border-style 证明描边分支已执行
    expect(style).toContain('border-color: rgb(22, 119, 255)')
    expect(style).toContain('border-style: solid')
    expect(style).toContain('border-radius: calc(16 * var(--feige-rpx))')
    // fontSize 作用于 label 样式（非根容器）
    const labelStyle = wrapper.find('.lowcode-address-picker__label').attributes('style') ?? ''
    expect(labelStyle).toContain('font-size: calc(calc(32 * var(--feige-rpx)) * var(--feige-font-scale, 1))')
    wrapper.unmount()
  })

  it('未配置配色时回落到 --feige-field-*，不出现白底灰块（暗色页一致）', () => {
    const wrapper = mount(LowcodeAddressPicker, { props: { options: [] }, global })
    const style = wrapper.find('.lowcode-address-picker').attributes('style') ?? ''
    expect(style).toContain('background-color: var(--feige-field-bg)')
    expect(style).toContain('border-color: var(--feige-field-border)')
    expect(style).not.toContain('rgb(255, 255, 255)')
    wrapper.unmount()
  })

  it('change 事件：选择第 2 项上抛 value/label，且本地选中态立即显示（不等父层回写）', async () => {
    const wrapper = mount(LowcodeAddressPicker, {
      props: {
        label: '送货地址',
        placeholder: '请选择',
        options: [{ value: 'dorm-b', label: '宿舍楼 B 栋' }, { value: 'canteen', label: '第一食堂' }],
      },
      global,
    })
    // 直接触发组件 onPick：选择索引 1 → canteen/第一食堂
    const anyVm = wrapper.vm as unknown as { onPick: (e: { detail: { value: string | number } }) => void }
    anyVm.onPick({ detail: { value: 1 } })
    expect(wrapper.emitted('change')?.[0]).toEqual(['canteen', '第一食堂'])
    await wrapper.vm.$nextTick()
    expect(wrapper.text()).toContain('第一食堂')
    expect(wrapper.text()).not.toContain('请选择')
    wrapper.unmount()
  })
})

describe('低代码核心组件 · 按钮（节点级 overrideStyle 双通道）', () => {
  it('label 渲染；tap 上抛 actionId；disabled 不抛', async () => {
    const wrapper = mount(LowcodeButton, { props: { label: '立即下单', size: 'md', tone: 'primary', actionId: 'act-1' }, global })
    expect(wrapper.text()).toContain('立即下单')
    await wrapper.find('.lowcode-button').trigger('tap')
    expect(wrapper.emitted('press')?.[0]).toEqual(['act-1'])
    wrapper.unmount()

    const disabled = mount(LowcodeButton, { props: { label: 'x', size: 'md', tone: 'primary', actionId: 'act-2', disabled: true }, global })
    await disabled.find('.lowcode-button').trigger('tap')
    expect(disabled.emitted('press')).toBeUndefined()
    disabled.unmount()
  })

  it('overrideStyle：fontSize/fontWeight/textColor/textAlign 行内注入（编辑器改了真生效）', () => {
    const wrapper = mount(LowcodeButton, {
      props: { label: 'x', size: 'md', tone: 'primary', fontSize: 40, fontWeight: '700', textColor: '#ff4d4f', textAlign: 'left' },
      global,
    })
    const style = wrapper.find('.lowcode-button').attributes('style') ?? ''
    expect(style).toContain('font-size: calc(40 * var(--feige-rpx) * var(--feige-font-scale, 1))')
    expect(style).toContain('font-weight: 700')
    expect(style).toContain('color: rgb(255, 77, 79)')
    expect(style).toContain('text-align: left')
    wrapper.unmount()
  })

  it('多样化：前置图标只认受限字形、block 通栏、success 语义色', () => {
    const wrapper = mount(LowcodeButton, {
      props: { label: '提交', size: 'md', tone: 'success', iconKey: 'star', block: true },
      global,
    })
    expect(wrapper.find('.lowcode-button__icon').text()).toBe('★')
    expect(wrapper.find('.lowcode-button').classes()).toContain('lowcode-button--block')
    expect(wrapper.find('.lowcode-button').classes()).toContain('lowcode-button--success')
    wrapper.unmount()

    // 未登记 key 不渲染方块/问号，只留文案
    const unknown = mount(LowcodeButton, { props: { label: '提交', size: 'md', tone: 'primary', iconKey: 'not-registered' }, global })
    expect(unknown.find('.lowcode-button__icon').exists()).toBe(false)
    unknown.unmount()
  })
})

describe('低代码核心组件 · 容器（布局外壳样式注入）', () => {
  it('direction 类 + padding/margin/bg/radius/border/minHeight 注入；未配置不注入', () => {
    const wrapper = mount(LowcodeContainer, {
      props: { direction: 'horizontal', padding: '24rpx', margin: '12rpx', bgColor: '#f5f6fa', radius: 16, borderWidth: 1, borderColor: '#d9d9d9', minHeight: 120 },
      global,
    })
    const root = wrapper.find('.lowcode-layout--container')
    expect(root.classes()).toContain('lowcode-layout--horizontal')
    const style = root.attributes('style') ?? ''
    // jsdom：hex→rgb；padding/margin/border 简写（含 rpx）被丢弃，断言存活属性证明注入
    expect(style).toContain('background: rgb(245, 246, 250)')
    expect(style).toContain('border-radius: calc(16 * var(--feige-rpx))')
    expect(style).toContain('min-height: calc(120 * var(--feige-rpx))')
    wrapper.unmount()

    const bare = mount(LowcodeContainer, { global })
    expect(bare.find('.lowcode-layout--container').attributes('style')).toBeUndefined()
    bare.unmount()
  })

  it('布局表达力：gap/align/justify/wrap 注入；未配置不改变默认布局', () => {
    const wrapper = mount(LowcodeContainer, {
      props: { direction: 'horizontal', gap: 16, align: 'center', justify: 'between', wrap: true },
      global,
    })
    const style = wrapper.find('.lowcode-layout--container').attributes('style') ?? ''
    expect(style).toContain('align-items: center')
    expect(style).toContain('justify-content: space-between')
    expect(style).toContain('flex-wrap: wrap')
    wrapper.unmount()

    const bare = mount(LowcodeContainer, { props: { direction: 'horizontal' }, global })
    expect(bare.find('.lowcode-layout--container').attributes('style')).toBeUndefined()
    bare.unmount()
  })
})

describe('低代码核心组件 · 受控入口（actionKey 事件链 + 实名角标）', () => {
  it('variant 类 + label/hint 渲染；tap 上抛 actionKey；requireVerified 显示角标', async () => {
    const wrapper = mount(LowcodeControlledEntry, {
      props: { variant: 'login', label: '登录', hint: '登录后可用', actionKey: 'auth:login:start', requireVerified: true },
      global,
    })
    expect(wrapper.text()).toContain('登录')
    expect(wrapper.text()).toContain('登录后可用')
    expect(wrapper.find('.lowcode-controlled-entry__verify').exists()).toBe(true)
    await wrapper.find('.lowcode-controlled-entry').trigger('tap')
    expect(wrapper.emitted('press')?.[0]).toEqual(['auth:login:start'])
    wrapper.unmount()

    const noVerify = mount(LowcodeControlledEntry, { props: { variant: 'purchase', label: '立即购买' }, global })
    expect(noVerify.find('.lowcode-controlled-entry__verify').exists()).toBe(false)
    noVerify.unmount()
  })
})

describe('低代码核心组件 · 分割线（thickness/dashed/inset）', () => {
  it('horizontal/vertical 类分支；默认无视觉配置不注入内联（回退 CSS 类）', () => {
    const h = mount(LowcodeDivider, { props: { orientation: 'horizontal' }, global })
    expect(h.find('.lowcode-divider').classes()).toContain('lowcode-divider--horizontal')
    expect(h.find('.lowcode-divider').attributes('style')).toBeUndefined()
    h.unmount()

    const v = mount(LowcodeDivider, { props: { orientation: 'vertical' }, global })
    expect(v.find('.lowcode-divider').classes()).toContain('lowcode-divider--vertical')
    v.unmount()
  })

  it('视觉配置分支执行：margin 配置注入（jsdom 丢弃含 rpx 的 border-top/margin 长度，用无 rpx 的 margin 证明 computed 生效；border 组合由 normalize-style.spec 钉）', () => {
    const wrapper = mount(LowcodeDivider, {
      props: { orientation: 'horizontal', thickness: 3, color: '#1677ff', dashed: true, margin: '0 auto' },
      global,
    })
    const style = wrapper.find('.lowcode-divider').attributes('style') ?? ''
    expect(style).toContain('margin: 0px auto')
    wrapper.unmount()
  })
})

describe('低代码核心组件 · 富文本（受限 markdown + 双通道样式）', () => {
  it('markdown 分块：# 标题 / - 列表 / 段落', () => {
    const wrapper = mount(LowcodeRichText, { props: { markdown: '# 标题\n- 条目\n正文' }, global })
    const texts = wrapper.findAll('.lowcode-rich-text__heading, .lowcode-rich-text__bullet, .lowcode-rich-text__paragraph').map((n) => n.text())
    expect(texts).toEqual(['标题', '• 条目', '正文'])
    wrapper.unmount()
  })

  it('fontSize/textColor 注入块级；lineHeight/textAlign 注入根容器', () => {
    const wrapper = mount(LowcodeRichText, {
      props: { markdown: '正文', fontSize: 30, textColor: '#ff4d4f', lineHeight: 1.6, textAlign: 'center' },
      global,
    })
    const rootStyle = wrapper.find('.lowcode-rich-text').attributes('style') ?? ''
    expect(rootStyle).toContain('line-height: 1.6')
    expect(rootStyle).toContain('text-align: center')
    const blockStyle = wrapper.find('.lowcode-rich-text__paragraph').attributes('style') ?? ''
    expect(blockStyle).toContain('font-size: calc(calc(30 * var(--feige-rpx)) * var(--feige-font-scale, 1))')
    expect(blockStyle).toContain('color: rgb(255, 77, 79)')
    wrapper.unmount()
  })
})

describe('低代码核心组件 · 图标（受限字形映射 + 尺寸）', () => {
  it('已知 key 渲染字形；未知 key 空字形；size 注入字号（jsdom 丢 rpx font-size，断言 line-height 存活证明注入）', () => {
    const wrapper = mount(LowcodeIcon, { props: { iconKey: 'arrow-right', size: 48 }, global })
    expect(wrapper.find('.lowcode-icon').text()).toBe('›')
    const style = wrapper.find('.lowcode-icon').attributes('style') ?? ''
    expect(style).toContain('line-height: 1')
    wrapper.unmount()

    const unknown = mount(LowcodeIcon, { props: { iconKey: 'not-a-key', size: 32 }, global })
    expect(unknown.find('.lowcode-icon').text()).toBe('')
    unknown.unmount()
  })
})
