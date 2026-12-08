/**
 * 低代码轮播 Banner 用例：URL 直出渲染、缺省尺寸/圆角/间隔口径、自动播放/指示点开关、
 * change 事件同步当前索引、点击上抛 tap。
 *
 * 注：@vue/test-utils 对 Boolean props 未显式传值时按 false 装配（VTU 既定行为），
 * 故"开/关"两态一律显式传值断言；rpx 单位的 height 会被 jsdom CSS 丢弃，用非 rpx 属性断言。
 */
import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import { nextTick } from 'vue'
import LowcodeBannerCarousel from './LowcodeBannerCarousel.vue'

const IMAGES = [
  { url: 'https://img.example/a.png', link: '/pages/a' },
  { url: 'https://img.example/b.png' },
]

describe('LowcodeBannerCarousel', () => {
  it('开启态：图片 URL 直出、自动播放 + 3000ms 缺省间隔、指示点与图片同数且首张激活', () => {
    const wrapper = mount(LowcodeBannerCarousel, { props: { images: IMAGES, autoPlay: true, showDots: true } })
    const imgs = wrapper.findAll('.lowcode-banner-carousel__img')
    expect(imgs).toHaveLength(2)
    expect(imgs[0]!.attributes('src')).toBe('https://img.example/a.png')
    // showDots 开且多于 1 张 → 圆点与图片同数，首张激活
    const dots = wrapper.findAll('.lowcode-banner-carousel__dot')
    expect(dots).toHaveLength(2)
    expect(dots[0]!.classes()).toContain('is-active')
    expect(dots[1]!.classes()).not.toContain('is-active')
    // 缺省 radius=16 圆角写进根节点与 swiper 内联样式（rpx 单位 height 会被 jsdom 丢弃，不断言）
    expect(wrapper.attributes('style')).toContain('border-radius: calc(16 * var(--feige-rpx))')
    expect(wrapper.find('.lowcode-banner-carousel__swiper').attributes('style')).toContain('border-radius: calc(16 * var(--feige-rpx))')
    expect(wrapper.find('.lowcode-banner-carousel__swiper').attributes('interval')).toBe('3000')
  })

  it('images 缺省/空数组/单张：无图无点，不渲染空 dot 行', () => {
    const none = mount(LowcodeBannerCarousel, { props: { autoPlay: true, showDots: true } })
    expect(none.findAll('.lowcode-banner-carousel__img')).toHaveLength(0)
    expect(none.find('.lowcode-banner-carousel__dots').exists()).toBe(false)

    const single = mount(LowcodeBannerCarousel, { props: { images: [IMAGES[0]!], autoPlay: true, showDots: true } })
    expect(single.findAll('.lowcode-banner-carousel__dot')).toHaveLength(0)
  })

  it('关闭态：autoPlay=false / showDots=false / 自定义 interval 与 radius', () => {
    const wrapper = mount(LowcodeBannerCarousel, {
      props: { images: IMAGES, autoPlay: false, showDots: false, interval: 5000, radius: 0 },
    })
    expect(wrapper.attributes('style')).toContain('border-radius: calc(0 * var(--feige-rpx))')
    expect(wrapper.find('.lowcode-banner-carousel__dots').exists()).toBe(false)
    expect(wrapper.find('.lowcode-banner-carousel__swiper').attributes('interval')).toBe('5000')
  })

  it('自定义 height/radius 写入内联样式', () => {
    const wrapper = mount(LowcodeBannerCarousel, {
      props: { images: IMAGES, autoPlay: true, showDots: true, height: 200, radius: 24 },
    })
    expect(wrapper.find('.lowcode-banner-carousel__swiper').attributes('style')).toContain('border-radius: calc(24 * var(--feige-rpx))')
    expect(wrapper.attributes('style')).toContain('border-radius: calc(24 * var(--feige-rpx))')
  })

  it('change 事件：detail.current 为数字时同步激活点；非数字忽略', async () => {
    const wrapper = mount(LowcodeBannerCarousel, { props: { images: IMAGES, autoPlay: true, showDots: true } })
    const swiper = wrapper.find('.lowcode-banner-carousel__swiper').element
    // jsdom 的 event.detail 是只读访问器，trigger 赋值会被吞；用原生 CustomEvent 派发
    swiper.dispatchEvent(new CustomEvent('change', { detail: { current: 1 } }))
    await nextTick()
    const dots = wrapper.findAll('.lowcode-banner-carousel__dot')
    expect(dots[0]!.classes()).not.toContain('is-active')
    expect(dots[1]!.classes()).toContain('is-active')

    // 非法 current（非数字/缺失）：保持当前索引不动
    swiper.dispatchEvent(new CustomEvent('change', { detail: { current: 'x' } }))
    await nextTick()
    expect(wrapper.findAll('.lowcode-banner-carousel__dot')[1]!.classes()).toContain('is-active')
    swiper.dispatchEvent(new CustomEvent('change', { detail: {} }))
    await nextTick()
    expect(wrapper.findAll('.lowcode-banner-carousel__dot')[1]!.classes()).toContain('is-active')
  })

  it('点击图片上抛 tap', () => {
    const wrapper = mount(LowcodeBannerCarousel, { props: { images: IMAGES, autoPlay: true, showDots: true } })
    wrapper.find('.lowcode-banner-carousel__swiper').find('swiper-item').trigger('tap')
    expect(wrapper.emitted('tap')).toHaveLength(1)
  })

  it('非法 scheme 的 slide 整张剔除，不渲染空 src', () => {
    const wrapper = mount(LowcodeBannerCarousel, {
      props: {
        images: [
          { url: 'https://img.example/ok.png' },
          { url: 'data:image/png;base64,AAAA' },
          { url: '//evil.example/pixel.gif' },
        ],
        autoPlay: true,
        showDots: true,
      },
    })
    const imgs = wrapper.findAll('.lowcode-banner-carousel__img')
    expect(imgs).toHaveLength(1)
    expect(imgs[0]!.attributes('src')).toBe('https://img.example/ok.png')
    // 只剩一张 → 不再显示指示点
    expect(wrapper.find('.lowcode-banner-carousel__dots').exists()).toBe(false)
  })
})
