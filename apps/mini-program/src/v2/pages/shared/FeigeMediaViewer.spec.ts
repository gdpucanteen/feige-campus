/**
 * 全屏媒体查看器用例（Threads 实测口径）：
 * 可见性、单图无导航、多图双箭头、首尾边界禁用（不循环）、✕ 关闭、无计数器。
 */
import { describe, expect, it, vi } from 'vitest'
import { mount } from '@vue/test-utils'

// 组件读 Taro.getSystemInfoSync 取视口宽：隔离环境里 mock 掉（否则拉起 Taro 运行时）
vi.mock('@tarojs/taro', () => ({
  default: { getSystemInfoSync: () => ({ windowWidth: 390 }) },
}))

import FeigeMediaViewer from './FeigeMediaViewer.vue'

const URLS = ['https://cdn.example.com/a.jpg', 'https://cdn.example.com/b.jpg', 'https://cdn.example.com/c.jpg']

function mountViewer(props: Partial<{ visible: boolean; urls: string[]; startIndex: number }> = {}) {
  return mount(FeigeMediaViewer, {
    props: { visible: true, urls: URLS, ...props },
    global: { config: { warnHandler: () => undefined } },
  })
}

describe('FeigeMediaViewer', () => {
  it('visible=false 时不渲染查看器', () => {
    const wrapper = mountViewer({ visible: false })
    expect(wrapper.find('.feige-mv').exists()).toBe(false)
  })

  it('单图：只渲染一格 + ✕，不渲染任何导航箭头（无计数器）', () => {
    const wrapper = mountViewer({ urls: [URLS[0]!] })
    expect(wrapper.findAll('.feige-mv__cell')).toHaveLength(1)
    expect(wrapper.find('.feige-mv__close').exists()).toBe(true)
    expect(wrapper.findAll('.feige-mv__nav')).toHaveLength(0)
    // Threads 口径：查看器内不显示计数器
    expect(wrapper.find('.feige-mv__counter').exists()).toBe(false)
    expect(wrapper.text()).not.toMatch(/\d+\s*\/\s*\d+/)
  })

  it('多图：渲染左右箭头；首图左箭头禁用、末图右箭头禁用（边界禁用不循环）', async () => {
    const wrapper = mountViewer({ startIndex: 0 })
    const navs = wrapper.findAll('.feige-mv__nav')
    expect(navs).toHaveLength(2)
    expect(navs[0]!.classes()).toContain('feige-mv__nav--disabled')
    expect(navs[1]!.classes()).not.toContain('feige-mv__nav--disabled')

    // 末图：右箭头禁用、左箭头可用
    const last = mountViewer({ startIndex: URLS.length - 1 })
    const lastNavs = last.findAll('.feige-mv__nav')
    expect(lastNavs[0]!.classes()).not.toContain('feige-mv__nav--disabled')
    expect(lastNavs[1]!.classes()).toContain('feige-mv__nav--disabled')
  })

  it('step：中点箭头前进/后退；越界不动（不循环）', async () => {
    const wrapper = mountViewer({ startIndex: 0 })
    const vm = wrapper.vm as unknown as { current: number; step: (delta: number) => void }
    expect(vm.current).toBe(0)
    // 起点向前越界：不动
    vm.step(-1)
    expect(vm.current).toBe(0)
    vm.step(1)
    expect(vm.current).toBe(1)
    vm.step(1)
    expect(vm.current).toBe(2)
    // 末点再向前越界：不动
    vm.step(1)
    expect(vm.current).toBe(2)
  })

  it('startIndex 越界自动收敛到合法范围', () => {
    const high = mountViewer({ startIndex: 99 })
    expect((high.vm as unknown as { current: number }).current).toBe(URLS.length - 1)
    const low = mountViewer({ startIndex: -5 })
    expect((low.vm as unknown as { current: number }).current).toBe(0)
  })

  it('点 ✕：emit close（点图不关闭）', async () => {
    const wrapper = mountViewer()
    await wrapper.find('.feige-mv__cell').trigger('tap')
    expect(wrapper.emitted('close')).toBeUndefined()
    await wrapper.find('.feige-mv__close').trigger('tap')
    expect(wrapper.emitted('close')).toHaveLength(1)
  })

  it('onScroll：按视口宽反推当前下标并同步', async () => {
    const wrapper = mountViewer()
    await wrapper.vm.$nextTick()
    const vm = wrapper.vm as unknown as { current: number; onScroll: (e: unknown) => void }
    // 视口宽 390：滑到第 3 格（scrollLeft=780）→ 下标 2
    vm.onScroll({ detail: { scrollLeft: 780 } })
    expect(vm.current).toBe(2)
    vm.onScroll({ detail: { scrollLeft: 0 } })
    expect(vm.current).toBe(0)
    // 越界 scrollLeft 不产生非法下标
    vm.onScroll({ detail: { scrollLeft: 9999 } })
    expect(vm.current).toBeLessThan(URLS.length)
  })
})
