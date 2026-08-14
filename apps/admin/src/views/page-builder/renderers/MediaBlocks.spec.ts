/**
 * MediaBlocks.vue 渲染器组件测试
 * 覆盖: image/carousel/video/image-group/ad-banner
 */
import { describe, it, expect, vi } from 'vitest'
import { mount } from '@vue/test-utils'
import MediaBlocks from './MediaBlocks.vue'

vi.mock('vue-i18n', () => ({
  useI18n: () => ({ t: (key: string) => key }),
}))

describe('MediaBlocks 渲染器', () => {
  describe('image 类型', () => {
    it('有 src 时应渲染 img', () => {
      const wrapper = mount(MediaBlocks, {
        props: { type: 'image', data: { src: 'https://example.com/p.jpg' } },
      })
      const img = wrapper.find('img')
      expect(img.exists()).toBe(true)
      expect(img.attributes('src')).toBe('https://example.com/p.jpg')
    })

    it('无 src 时应显示上传提示', () => {
      const wrapper = mount(MediaBlocks, {
        props: { type: 'image', data: {} },
      })
      expect(wrapper.text()).toContain('请上传图片')
    })

    it('应应用自定义宽高', () => {
      const wrapper = mount(MediaBlocks, {
        props: { type: 'image', data: { src: 'test.jpg', width: '200px', height: 150 } },
      })
      const img = wrapper.find('img')
      expect(img.element.style.width).toBe('200px')
      expect(img.element.style.height).toBe('150px')
    })
  })

  describe('carousel 类型', () => {
    it('有图片时应渲染第一张', () => {
      const images = JSON.stringify([{ src: 'a.jpg' }, { src: 'b.jpg' }])
      const wrapper = mount(MediaBlocks, {
        props: { type: 'carousel', data: { images, height: 200 } },
      })
      const img = wrapper.find('img')
      expect(img.exists()).toBe(true)
      expect(img.attributes('src')).toBe('a.jpg')
    })

    it('无图片时应显示提示', () => {
      const wrapper = mount(MediaBlocks, {
        props: { type: 'carousel', data: {} },
      })
      expect(wrapper.text()).toContain('请添加轮播图')
    })
  })

  describe('video 类型', () => {
    it('有 src 时应渲染 video', () => {
      const wrapper = mount(MediaBlocks, {
        props: { type: 'video', data: { src: 'test.mp4' } },
      })
      const video = wrapper.find('video')
      expect(video.exists()).toBe(true)
      expect(video.attributes('src')).toBe('test.mp4')
    })

    it('无 src 时应显示提示', () => {
      const wrapper = mount(MediaBlocks, {
        props: { type: 'video', data: {} },
      })
      expect(wrapper.text()).toContain('请输入视频地址')
    })
  })

  describe('image-group 类型', () => {
    it('grid 布局应渲染网格', () => {
      const images = JSON.stringify([{ src: 'a.jpg' }, { src: 'b.jpg' }])
      const wrapper = mount(MediaBlocks, {
        props: { type: 'image-group', data: { images, layout: 'grid', columns: 2 } },
      })
      const imgs = wrapper.findAll('img')
      expect(imgs).toHaveLength(2)
    })

    it('无图片时 grid 应显示占位', () => {
      const wrapper = mount(MediaBlocks, {
        props: { type: 'image-group', data: { images: '[]', layout: 'grid', columns: 3 } },
      })
      // 空数组不应渲染 img
      const imgs = wrapper.findAll('img')
      expect(imgs).toHaveLength(0)
    })

    it('grid 布局中无 src 的项应显示占位文字', () => {
      const images = JSON.stringify([{ src: '' }, { src: 'b.jpg' }])
      const wrapper = mount(MediaBlocks, {
        props: { type: 'image-group', data: { images, layout: 'grid', columns: 2 } },
      })
      expect(wrapper.text()).toContain('图片1')
      const imgs = wrapper.findAll('img')
      expect(imgs).toHaveLength(1)
    })

    it('scroll 布局应渲染横向滚动', () => {
      const images = JSON.stringify([{ src: 'a.jpg' }, { src: 'b.jpg' }])
      const wrapper = mount(MediaBlocks, {
        props: { type: 'image-group', data: { images, layout: 'scroll' } },
      })
      const imgs = wrapper.findAll('img')
      expect(imgs).toHaveLength(2)
    })

    it('默认布局应为 scroll', () => {
      const images = JSON.stringify([{ src: 'a.jpg' }])
      const wrapper = mount(MediaBlocks, {
        props: { type: 'image-group', data: { images } },
      })
      const imgs = wrapper.findAll('img')
      expect(imgs).toHaveLength(1)
    })
  })

  describe('ad-banner 类型', () => {
    it('有 src 时应渲染广告图片', () => {
      const wrapper = mount(MediaBlocks, {
        props: { type: 'ad-banner', data: { src: 'ad.jpg', height: 100 } },
      })
      const img = wrapper.find('img')
      expect(img.exists()).toBe(true)
    })

    it('无 src 时应显示广告位占位', () => {
      const wrapper = mount(MediaBlocks, {
        props: { type: 'ad-banner', data: {} },
      })
      expect(wrapper.text()).toContain('广告位')
    })
  })
})
