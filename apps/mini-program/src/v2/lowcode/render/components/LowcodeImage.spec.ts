/**
 * LowcodeImage 用例：素材解析结果需过 scheme 收窄（2026-11-28）。
 * data:/blob: 等非 http(s) 地址按解析失败处理，渲染占位而不是把原串塞进 <image>。
 */
import { describe, expect, it } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import LowcodeImage from './LowcodeImage.vue'

const ASSET = { assetId: '01a21e66-e097-7000-a507-d76d55186259', alt: '封面' }

describe('LowcodeImage scheme 收窄', () => {
  it('https 地址正常渲染', async () => {
    const wrapper = mount(LowcodeImage, {
      props: { asset: ASSET, fit: 'cover', resolveAsset: async () => 'https://cdn.example.com/a.png' },
    })
    await flushPromises()
    expect(wrapper.find('.lowcode-image').attributes('src')).toBe('https://cdn.example.com/a.png')
    expect(wrapper.find('.lowcode-image__fallback').exists()).toBe(false)
  })

  it('data: 内联图按解析失败处理，不写入 src', async () => {
    const wrapper = mount(LowcodeImage, {
      props: { asset: ASSET, fit: 'cover', resolveAsset: async () => 'data:image/png;base64,AAAA' },
    })
    await flushPromises()
    expect(wrapper.find('.lowcode-image').exists()).toBe(false)
    expect(wrapper.find('.lowcode-image__fallback').exists()).toBe(true)
    expect(wrapper.emitted('asset-failed')).toHaveLength(1)
  })

  it('协议相对 //host 与空串同样按失败处理', async () => {
    const protocolRelative = mount(LowcodeImage, {
      props: { asset: ASSET, fit: 'cover', resolveAsset: async () => '//evil.example/pixel.gif' },
    })
    await flushPromises()
    expect(protocolRelative.find('.lowcode-image__fallback').exists()).toBe(true)

    const empty = mount(LowcodeImage, {
      props: { asset: ASSET, fit: 'cover', resolveAsset: async () => '' },
    })
    await flushPromises()
    expect(empty.find('.lowcode-image__fallback').exists()).toBe(true)
  })
})
