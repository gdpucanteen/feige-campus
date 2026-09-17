/**
 * @feige/ui 共享 UI 组件库单元测试
 * 验证组件导出和基本渲染
 */
import { describe, it, expect } from 'vitest'
import { mount } from '@vue/test-utils'
import { Skeleton, LoadingButton, EmptyState, ErrorBoundary, LanguageSwitcher } from './index'

describe('@feige/ui 组件导出', () => {
  it('Skeleton 应被正确导出', () => {
    expect(Skeleton).toBeDefined()
    expect(typeof Skeleton).toBe('object')
  })

  it('LoadingButton 应被正确导出', () => {
    expect(LoadingButton).toBeDefined()
    expect(typeof LoadingButton).toBe('object')
  })

  it('EmptyState 应被正确导出', () => {
    expect(EmptyState).toBeDefined()
    expect(typeof EmptyState).toBe('object')
  })

  it('ErrorBoundary 应被正确导出', () => {
    expect(ErrorBoundary).toBeDefined()
    expect(typeof ErrorBoundary).toBe('object')
  })

  it('LanguageSwitcher 应被正确导出', () => {
    expect(LanguageSwitcher).toBeDefined()
    expect(typeof LanguageSwitcher).toBe('object')
  })
})

describe('LoadingButton 图标渲染', () => {
  it('应渲染声明的 icon prop', () => {
    const wrapper = mount(LoadingButton, { props: { icon: '🚀', text: '提交' } })
    expect(wrapper.find('.btn-icon').exists()).toBe(true)
    expect(wrapper.find('.btn-icon').text()).toBe('🚀')
    expect(wrapper.text()).toContain('提交')
  })

  it('loading 时应隐藏 icon 并显示 spinner', () => {
    const wrapper = mount(LoadingButton, { props: { icon: '🚀', text: '提交', loading: true } })
    expect(wrapper.find('.btn-icon').exists()).toBe(false)
    expect(wrapper.find('.btn-spinner').exists()).toBe(true)
  })

  it('未传 icon 时不应渲染图标节点', () => {
    const wrapper = mount(LoadingButton, { props: { text: '提交' } })
    expect(wrapper.find('.btn-icon').exists()).toBe(false)
  })

  it('可点击时应向外抛出 click 事件', async () => {
    const wrapper = mount(LoadingButton, { props: { text: '提交' } })
    await wrapper.trigger('click')
    expect(wrapper.emitted('click')).toHaveLength(1)
  })

  it('loading 或 disabled 时点击不应向外抛出事件', async () => {
    const loading = mount(LoadingButton, { props: { text: '提交', loading: true } })
    await loading.trigger('click')
    expect(loading.emitted('click')).toBeUndefined()

    const disabled = mount(LoadingButton, { props: { text: '提交', disabled: true } })
    // jsdom 会吞掉 disabled 按钮的 trigger('click')，改为直接派发原生事件
    disabled.element.dispatchEvent(new MouseEvent('click', { bubbles: true }))
    await disabled.vm.$nextTick()
    expect(disabled.emitted('click')).toBeUndefined()
  })
})
