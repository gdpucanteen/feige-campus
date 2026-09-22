/**
 * block-renderers.vue 覆盖补齐测试
 * 覆盖: 轮播图空占位/自动轮播、图片组缺图占位、分割线/间距、通知非滚动、
 *       商品卡缺图、活动卡缺图、进度条内部标签、倒计时(无/非法/过期/正常)、
 *       标签页点击、搜索栏导航点击、轮播重置、二维码生成失败
 */
import { describe, expect, it, vi, beforeEach, afterEach } from 'vitest'
import { mount, type VueWrapper } from '@vue/test-utils'
import BlockRenderers from './block-renderers.vue'
import { createGlobalConfig } from '@/test/mount-helper'

vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (key: string) => key }) }))
vi.mock('qrcode', () => ({ default: { toDataURL: vi.fn() } }))

import QRCode from 'qrcode'

const render = (type: string, data: Record<string, unknown> = {}, preview = false) =>
  mount(BlockRenderers, { ...createGlobalConfig(), props: { type, data, preview } })

/** P0-8 拆分后，内部状态在各子渲染器上（defineExpose） */
const childOf = (wrapper: ReturnType<typeof mount>, name: string) =>
  wrapper.findComponent({ name }).vm as unknown as Record<string, unknown>

describe('BlockRenderers 覆盖补齐', () => {
  const wrappers: VueWrapper[] = []

  beforeEach(() => {
    ;(QRCode.toDataURL as unknown as ReturnType<typeof vi.fn>).mockResolvedValue('data:image/png;base64,QR')
  })

  afterEach(() => {
    wrappers.splice(0).forEach((w) => w.unmount())
    vi.useRealTimers()
  })

  it('轮播图无图片时应展示空占位文案', () => {
    const w = render('carousel', { images: JSON.stringify([]), height: 120 })
    wrappers.push(w)
    expect(w.text()).toContain('请添加轮播图')
  })

  it('多图轮播且非预览时每 3 秒自动切换', () => {
    vi.useFakeTimers()
    const w = render('carousel', { images: JSON.stringify([{ src: 'a.png' }, { src: 'b.png' }]), height: 120 }, false)
    wrappers.push(w)
    const vm = childOf(w, 'CarouselBlock') as unknown as { carouselIndex: number }
    expect(vm.carouselIndex).toBe(0)
    vi.advanceTimersByTime(3000)
    expect(vm.carouselIndex).toBe(1)
    vi.advanceTimersByTime(3000)
    expect(vm.carouselIndex).toBe(0)
  })

  it('图片组中缺图项应展示占位序号', () => {
    const w = render('image-group', { images: [{}, { src: 'b.png' }], layout: 'grid', columns: 2 })
    wrappers.push(w)
    // 恒等 t() 下渲染 key；ImageGroupBlock 占位文案 = blocks.image + 序号（zh-CN 文案「图片1」）
    expect(w.text()).toContain('image1')
  })

  it('分割线与间距块应渲染对应样式结构', () => {
    const divider = render('divider', { height: 2, color: '#eee', margin: 10, dashed: true })
    wrappers.push(divider)
    expect(divider.find('.block-renderer').exists()).toBe(true)
    const spacer = render('spacer', { height: 24, bgColor: '#fff' })
    wrappers.push(spacer)
    expect(spacer.find('.block-renderer').exists()).toBe(true)
  })

  it('通知非滚动模式应渲染省略号样式文本', () => {
    const w = render('notice', { text: '公告内容', scrollable: false, textColor: '#fa8c16' })
    wrappers.push(w)
    expect(w.text()).toContain('公告内容')
  })

  it('商品卡缺图项应展示占位图标', () => {
    const w = render('product-card', { products: JSON.stringify([{ title: '无图商品', price: 9.9 }]) })
    wrappers.push(w)
    expect(w.text()).toContain('无图商品')
    expect(w.find('img').exists()).toBe(false)
  })

  it('活动卡缺图应展示占位', () => {
    const w = render('activity-card', { title: '活动', activityDesc: '描述' })
    wrappers.push(w)
    expect(w.find('img').exists()).toBe(false)
    expect(w.text()).toContain('活动')
  })

  it('进度条 labelPosition=inside 应渲染内部标签', () => {
    const w = render('progress-bar', { value: 60, showLabel: true, labelPosition: 'inside', labelText: '内部' })
    wrappers.push(w)
    expect(w.text()).toContain('内部')
  })

  it('倒计时无/非法/过期/正常 endTime 分别计算', () => {
    const noTime = render('countdown', {})
    wrappers.push(noTime)
    expect((childOf(noTime, 'CountdownBlock') as unknown as { countdownTime: { days: number } }).countdownTime.days).toBe(0)

    const bad = render('countdown', { endTime: 'not-a-date' })
    wrappers.push(bad)
    expect((childOf(bad, 'CountdownBlock') as unknown as { countdownTime: { days: number } }).countdownTime.days).toBe(0)

    const expired = render('countdown', { endTime: '2020-01-01T00:00:00' })
    wrappers.push(expired)
    expect((childOf(expired, 'CountdownBlock') as unknown as { countdownTime: { days: number } }).countdownTime.days).toBe(0)

    const future = render('countdown', { endTime: '2099-01-01T00:00:00' })
    wrappers.push(future)
    expect((childOf(future, 'CountdownBlock') as unknown as { countdownTime: { days: number } }).countdownTime.days).toBeGreaterThan(0)
  })

  it('非预览模式下点击标签页应切换 activeTab', async () => {
    const w = render('tabs', { tabs: JSON.stringify([{ title: 'A' }, { title: 'B' }]) }, false)
    wrappers.push(w)
    const vm = childOf(w, 'TabsBlock') as unknown as { activeTab: number; handleTabClick: (i: number) => void }
    vm.handleTabClick(1)
    expect(vm.activeTab).toBe(1)
  })

  it('非预览模式搜索栏点击导航应输出日志', async () => {
    const warnSpy = vi.spyOn(console, 'warn').mockImplementation(() => undefined)
    const w = render('search-bar', { actionType: 'navigate', actionUrl: '/pages/index' }, false)
    wrappers.push(w)
    const vm = childOf(w, 'SearchBarBlock') as unknown as { handleSearchClick: () => void }
    vm.handleSearchClick()
    expect(warnSpy).toHaveBeenCalledWith('[search-bar] navigate to:', '/pages/index')
  })

  it('预览模式搜索栏点击不输出日志', async () => {
    const warnSpy = vi.spyOn(console, 'warn').mockImplementation(() => undefined)
    const w = render('search-bar', { actionType: 'navigate', actionUrl: '/pages/index' }, true)
    wrappers.push(w)
    const vm = childOf(w, 'SearchBarBlock') as unknown as { handleSearchClick: () => void }
    vm.handleSearchClick()
    expect(warnSpy).not.toHaveBeenCalled()
  })

  it('轮播图索引越界且图片变化时应重置为 0', async () => {
    const w = render('carousel', { images: JSON.stringify([{ src: 'a.png' }, { src: 'b.png' }]), height: 120 }, false)
    wrappers.push(w)
    const vm = childOf(w, 'CarouselBlock') as unknown as { carouselIndex: number }
    vm.carouselIndex = 5
    // 更新图片触发 parsedImages watch → 越界索引重置
    await w.setProps({ data: { images: JSON.stringify([{ src: 'c.png' }]), height: 120 } })
    expect((childOf(w, 'CarouselBlock') as unknown as { carouselIndex: number }).carouselIndex).toBe(0)
  })

  it('二维码生成失败应清空 dataUrl', async () => {
    ;(QRCode.toDataURL as unknown as ReturnType<typeof vi.fn>).mockRejectedValue(new Error('qr fail'))
    const w = render('qrcode-display', { qrContent: 'https://example.test' })
    wrappers.push(w)
    await Promise.resolve()
    await Promise.resolve()
    expect((childOf(w, 'QrcodeDisplayBlock') as unknown as { qrCodeDataUrl: string }).qrCodeDataUrl).toBe('')
  })

  it('二维码生成成功应写入 dataUrl', async () => {
    const w = render('qrcode-display', { qrContent: 'https://example.test' })
    wrappers.push(w)
    await Promise.resolve()
    await Promise.resolve()
    expect((childOf(w, 'QrcodeDisplayBlock') as unknown as { qrCodeDataUrl: string }).qrCodeDataUrl).toContain('data:image/png')
  })
})
