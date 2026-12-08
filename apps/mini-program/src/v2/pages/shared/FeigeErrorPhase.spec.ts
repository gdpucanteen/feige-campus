/**
 * 统一错误相位组件用例：认证类错误（kind=auth）→ 锁图标 + "去登录"引导；
 * 其余错误 → 警示图标 + "重新加载" 并回抛 retry。
 */
import { describe, expect, it, vi } from 'vitest'
import { mount } from '@vue/test-utils'
import FeigeErrorPhase from './FeigeErrorPhase.vue'

const taro = vi.hoisted(() => ({
  getCurrentInstance: vi.fn(),
  getStorageSync: vi.fn(),
  navigateTo: vi.fn(),
}))

vi.mock('@tarojs/taro', () => ({ default: taro }))

describe('FeigeErrorPhase', () => {
  it('认证类错误：标题"需要登录"，按钮跳登录页，不 emit retry', async () => {
    const wrapper = mount(FeigeErrorPhase, { props: { text: '缺少访问令牌', kind: 'auth' } })
    expect(wrapper.text()).toContain('需要登录')
    expect(wrapper.text()).toContain('缺少访问令牌')
    expect(wrapper.find('.feige-i-lock-gray').exists()).toBe(true)
    const button = wrapper.find('button')
    expect(button.text()).toBe('去登录')
    await button.trigger('tap')
    expect(taro.navigateTo).toHaveBeenCalledWith(expect.objectContaining({ url: '/v2/pages/auth/index' }))
    expect(wrapper.emitted('retry')).toBeUndefined()
  })

  it('非认证错误：标题"加载失败了"，按钮 emit retry', async () => {
    const wrapper = mount(FeigeErrorPhase, { props: { text: '服务异常' } })
    expect(wrapper.text()).toContain('加载失败了')
    expect(wrapper.find('.feige-i-warn-red').exists()).toBe(true)
    const button = wrapper.find('button')
    expect(button.text()).toBe('重新加载')
    await button.trigger('tap')
    expect(taro.navigateTo).not.toHaveBeenCalled()
    expect(wrapper.emitted('retry')).toHaveLength(1)
  })

  it('校级处分拒绝：按钮跳转本人处分回执页', async () => {
    const wrapper = mount(FeigeErrorPhase, { props: { text: '当前操作受校级个人处分限制', kind: 'schoolSanctions' } })
    const button = wrapper.find('button')
    expect(button.text()).toBe('查看处分回执')
    await button.trigger('tap')
    expect(taro.navigateTo).toHaveBeenCalledWith({ url: '/v2/pages/sanctions/index' })
  })
})
