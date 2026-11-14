/**
 * usePageTitle 用例：挂载写标题、宏任务兜底对抗 H5 路由器的晚写覆盖、
 * 卸载后兜底放弃、语言切换重设。
 *
 * 背景（2026-11-15 真实浏览器冒烟抓到的 bug）：Taro H5 路由器在页面渲染完成后
 * 会把 config 的静态标题重写 document.title，晚于本钩子的 onMounted 写入——
 * 英文下 reload 后标题被顶回中文 config 值。单测 mock 掉 Taro 路由器时不会暴露，
 * 必须用"模拟晚写覆盖 + 宏任务兜底"的用例钉住。
 */
import { beforeEach, describe, expect, it } from 'vitest'
import { defineComponent, h } from 'vue'
import { mount } from '@vue/test-utils'
import { usePageTitle } from './use-page-title'

describe('usePageTitle', () => {
  beforeEach(() => {
    document.title = ''
  })

  it('挂载即写语言包标题（H5 document.title 路径）', () => {
    const Comp = defineComponent({ setup: () => { usePageTitle('mini.tpl.square') }, render: () => h('div') })
    const wrapper = mount(Comp)
    expect(document.title).toBe('广场')
    wrapper.unmount()
    document.title = ''
  })

  it('宏任务兜底再写一次：晚写覆盖（Taro 路由器 config 标题）会被纠正', async () => {
    const Comp = defineComponent({ setup: () => { usePageTitle('mini.tpl.square') }, render: () => h('div') })
    const wrapper = mount(Comp)
    // 模拟 Taro H5 路由器的晚写覆盖：晚于 onMounted、早于宏任务兜底
    document.title = '肥哥校园·config 静态标题'
    expect(document.title).toBe('肥哥校园·config 静态标题')
    await new Promise((resolve) => { setTimeout(resolve, 0) })
    // 兜底写生效：标题纠正回语言包值
    expect(document.title).toBe('广场')
    wrapper.unmount()
    document.title = ''
  })

  it('卸载后宏任务兜底放弃（防后台页标题串写当前页）', async () => {
    const Comp = defineComponent({ setup: () => { usePageTitle('mini.tpl.square') }, render: () => h('div') })
    const wrapper = mount(Comp)
    wrapper.unmount()
    document.title = '别串写'
    await new Promise((resolve) => { setTimeout(resolve, 0) })
    expect(document.title).toBe('别串写')
    document.title = ''
  })

  it('语言切换重设标题（watch locale）', async () => {
    const Comp = defineComponent({ setup: () => { usePageTitle('mini.tpl.square') }, render: () => h('div') })
    const wrapper = mount(Comp)
    const { setLocale } = await import('../i18n')
    setLocale('en-US')
    await wrapper.vm.$nextTick()
    expect(document.title).toBe('Square')
    setLocale('zh-CN')
    await wrapper.vm.$nextTick()
    expect(document.title).toBe('广场')
    wrapper.unmount()
    document.title = ''
  })

  it('宏任务兜底同样跟随语言切换后的值（切换发生在挂载与兜底之间）', async () => {
    const Comp = defineComponent({ setup: () => { usePageTitle('mini.tpl.square') }, render: () => h('div') })
    const wrapper = mount(Comp)
    const { setLocale } = await import('../i18n')
    setLocale('en-US')
    document.title = 'config 覆盖值'
    await new Promise((resolve) => { setTimeout(resolve, 0) })
    expect(document.title).toBe('Square')
    setLocale('zh-CN')
    wrapper.unmount()
    document.title = ''
  })
})