import { describe, it, expect } from 'vitest'
import { basicComponents } from './basic-components'
import { mediaComponents } from './media-components'
import { layoutComponents } from './layout-components'
import { businessComponents } from './business-components'
import { advancedComponents } from './advanced-components'
import { utilityComponents } from './utility-components'
import { commonAdvancedProps } from './common-props'
import { componentRegistry, getCategoryName, getComponentByType, createDefaultBlock, pageTemplates } from './index'

// ============ common-props ============
describe('common-props', () => {
  it('应有10个通用属性', () => {
    expect(commonAdvancedProps).toHaveLength(10)
  })

  it('每个属性应有 key/label/type/default/group/advanced', () => {
    commonAdvancedProps.forEach(p => {
      expect(p.key).toBeTruthy()
      expect(p.label).toBeTruthy()
      expect(p.type).toBeTruthy()
      expect(p.group).toBeTruthy()
      expect(p.advanced).toBe(true)
    })
  })

  it('应包含 marginTop/marginBottom/paddingTop/borderRadius/bgColor', () => {
    const keys = commonAdvancedProps.map(p => p.key)
    expect(keys).toContain('marginTop')
    expect(keys).contain('marginBottom')
    expect(keys).contain('paddingTop')
    expect(keys).contain('borderRadius')
    expect(keys).contain('bgColor')
  })
})

// ============ basic-components ============
describe('basic-components', () => {
  it('应包含4个基础组件', () => {
    expect(basicComponents).toHaveLength(4)
  })

  it('所有组件应有正确的 category', () => {
    basicComponents.forEach(c => {
      expect(c.category).toBe('basic')
    })
  })

  it('应包含 text/title/button/rich-text 类型', () => {
    const types = basicComponents.map(c => c.type)
    expect(types).toContain('text')
    expect(types).toContain('title')
    expect(types).toContain('button')
    expect(types).toContain('rich-text')
  })

  it('每个组件应有 defaultProps 和 propsConfig', () => {
    basicComponents.forEach(c => {
      expect(c.defaultProps).toBeDefined()
      expect(c.propsConfig).toBeDefined()
      expect(c.propsConfig.length).toBeGreaterThan(0)
      // 最后一个应为 commonAdvancedProps
      expect(c.propsConfig[c.propsConfig.length - 1].key).toBe('borderWidth')
    })
  })

  it('text 组件应有 content/fontSize/color 属性', () => {
    const text = basicComponents.find(c => c.type === 'text')!
    expect(text.defaultProps.content).toBe('这是一段文本')
    expect(text.defaultProps.fontSize).toBe(14)
    expect(text.defaultProps.color).toBe('#333333')
  })

  it('button 组件应有 actionType 默认 navigate', () => {
    const btn = basicComponents.find(c => c.type === 'button')!
    expect(btn.defaultProps.actionType).toBe('navigate')
  })

  it('title 组件应有 subTitle 和 showDivider', () => {
    const title = basicComponents.find(c => c.type === 'title')!
    expect(title.defaultProps.subTitle).toBe('')
    expect(title.defaultProps.showDivider).toBe(false)
  })
})

// ============ media-components ============
describe('media-components', () => {
  it('应包含4个媒体组件', () => {
    expect(mediaComponents).toHaveLength(4)
  })

  it('应包含 image/carousel/video/image-group 类型', () => {
    const types = mediaComponents.map(c => c.type)
    expect(types).toContain('image')
    expect(types).toContain('carousel')
    expect(types).toContain('video')
    expect(types).toContain('image-group')
  })

  it('carousel 组件应有 images 数组', () => {
    const carousel = mediaComponents.find(c => c.type === 'carousel')!
    expect(Array.isArray(carousel.defaultProps.images)).toBe(true)
    expect(carousel.defaultProps.images).toHaveLength(2)
  })

  it('image 组件应有 width/height/mode', () => {
    const img = mediaComponents.find(c => c.type === 'image')!
    expect(img.defaultProps.width).toBe('100%')
    expect(img.defaultProps.height).toBe(120)
    expect(img.defaultProps.mode).toBe('aspectFill')
  })

  it('video 组件应有 autoplay=false/controls=true', () => {
    const vid = mediaComponents.find(c => c.type === 'video')!
    expect(vid.defaultProps.autoplay).toBe(false)
    expect(vid.defaultProps.controls).toBe(true)
  })

  it('image-group 组件应有 columns=3/gap=8', () => {
    const group = mediaComponents.find(c => c.type === 'image-group')!
    expect(group.defaultProps.columns).toBe(3)
    expect(group.defaultProps.gap).toBe(8)
  })
})

// ============ layout-components ============
describe('layout-components', () => {
  it('应包含6个布局组件', () => {
    expect(layoutComponents).toHaveLength(6)
  })

  it('应包含 grid/divider/spacer/tabs/card/flex', () => {
    const types = layoutComponents.map(c => c.type)
    expect(types).toContain('grid')
    expect(types).toContain('divider')
    expect(types).toContain('spacer')
    expect(types).toContain('tabs')
    expect(types).toContain('card')
    expect(types).toContain('flex')
  })

  it('grid 组件应有 items 数组和 columns=4', () => {
    const grid = layoutComponents.find(c => c.type === 'grid')!
    expect(grid.defaultProps.columns).toBe(4)
    expect(Array.isArray(grid.defaultProps.items)).toBe(true)
    expect(grid.defaultProps.items.length).toBe(8)
  })

  it('flex 组件应有 direction/justify/align', () => {
    const flex = layoutComponents.find(c => c.type === 'flex')!
    expect(flex.defaultProps.direction).toBe('row')
    expect(flex.defaultProps.justify).toBe('space-between')
    expect(flex.defaultProps.align).toBe('center')
  })

  it('divider 组件应有 dashed=false', () => {
    const div = layoutComponents.find(c => c.type === 'divider')!
    expect(div.defaultProps.dashed).toBe(false)
  })

  it('spacer 组件应有 height=16', () => {
    const spacer = layoutComponents.find(c => c.type === 'spacer')!
    expect(spacer.defaultProps.height).toBe(16)
  })

  it('tabs 组件应有 tabs 数组', () => {
    const tabs = layoutComponents.find(c => c.type === 'tabs')!
    expect(Array.isArray(tabs.defaultProps.tabs)).toBe(true)
    expect(tabs.defaultProps.tabs.length).toBe(3)
  })
})

// ============ business-components ============
describe('business-components', () => {
  it('应包含足够数量的业务组件', () => {
    expect(businessComponents.length).toBeGreaterThanOrEqual(20)
  })

  it('应包含 notice/search-bar/post-list/product-card 等核心类型', () => {
    const types = businessComponents.map(c => c.type)
    expect(types).toContain('notice')
    expect(types).toContain('search-bar')
    expect(types).toContain('post-list')
    expect(types).toContain('product-card')
    expect(types).toContain('user-card')
    expect(types).toContain('countdown')
    expect(types).toContain('coupon')
    expect(types).toContain('ranking')
    expect(types).toContain('activity-card')
  })

  it('notice 组件应有 scrollable=true 和 speed=60', () => {
    const notice = businessComponents.find(c => c.type === 'notice')!
    expect(notice.defaultProps.scrollable).toBe(true)
    expect(notice.defaultProps.speed).toBe(60)
  })

  it('post-list 组件应有 pageSize=10 和 layout=list', () => {
    const pl = businessComponents.find(c => c.type === 'post-list')!
    expect(pl.defaultProps.pageSize).toBe(10)
    expect(pl.defaultProps.layout).toBe('list')
  })

  it('ranking 组件应有 type=user 和 limit=10', () => {
    const rank = businessComponents.find(c => c.type === 'ranking')!
    expect(rank.defaultProps.type).toBe('user')
    expect(rank.defaultProps.limit).toBe(10)
  })

  it('所有组件 category 应为 business', () => {
    businessComponents.forEach(c => {
      expect(c.category).toBe('business')
    })
  })

  it('应包含新增的组件类型 (errand-list, lottery-wheel 等)', () => {
    const types = businessComponents.map(c => c.type)
    expect(types).toContain('errand-list')
    expect(types).toContain('lottery-wheel')
    expect(types).toContain('clock-in-calendar')
    expect(types).toContain('rating-card')
    expect(types).toContain('reward-list')
    expect(types).toContain('exchange-grid')
    expect(types).toContain('wallet-card')
    expect(types).toContain('sign-calendar')
    expect(types).toContain('seven-day-entry')
    expect(types).toContain('vip-card')
    expect(types).toContain('invite-poster')
    expect(types).toContain('schedule-table')
    expect(types).toContain('plate-grid')
    expect(types).toContain('chat-entry')
    expect(types).toContain('ai-chat-entry')
    expect(types).toContain('rider-ranking')
    expect(types).toContain('secondhand-list')
    expect(types).toContain('party-list')
    expect(types).toContain('activity-signup-list')
  })
})

// ============ advanced-components ============
describe('advanced-components', () => {
  it('应包含5个高级组件', () => {
    expect(advancedComponents).toHaveLength(5)
  })

  it('应包含 float-button/html/ad-banner/step-guide/data-stats', () => {
    const types = advancedComponents.map(c => c.type)
    expect(types).toContain('float-button')
    expect(types).toContain('html')
    expect(types).toContain('ad-banner')
    expect(types).toContain('step-guide')
    expect(types).toContain('data-stats')
  })

  it('float-button 组件应有 position=bottom-right', () => {
    const fb = advancedComponents.find(c => c.type === 'float-button')!
    expect(fb.defaultProps.position).toBe('bottom-right')
  })

  it('step-guide 组件应有 steps 数组', () => {
    const sg = advancedComponents.find(c => c.type === 'step-guide')!
    expect(Array.isArray(sg.defaultProps.steps)).toBe(true)
    expect(sg.defaultProps.steps.length).toBe(3)
  })

  it('data-stats 组件应有 stats 数组和 columns=3', () => {
    const ds = advancedComponents.find(c => c.type === 'data-stats')!
    expect(Array.isArray(ds.defaultProps.stats)).toBe(true)
    expect(ds.defaultProps.columns).toBe(3)
  })
})

// ============ utility-components ============
describe('utility-components', () => {
  it('应包含足够数量的工具组件', () => {
    expect(utilityComponents.length).toBeGreaterThanOrEqual(8)
  })

  it('应包含 weather/progress-bar/progress-ring/stat-card 等', () => {
    const types = utilityComponents.map(c => c.type)
    expect(types).toContain('weather')
    expect(types).toContain('progress-bar')
    expect(types).toContain('progress-ring')
    expect(types).toContain('stat-card')
    expect(types).toContain('icon-list')
    expect(types).toContain('contact-card')
    expect(types).toContain('tag-cloud')
    expect(types).toContain('gradient-header')
    expect(types).toContain('qrcode-display')
  })

  it('weather 组件应有 city/temp/variant', () => {
    const w = utilityComponents.find(c => c.type === 'weather')!
    expect(w.defaultProps.city).toBe('广州')
    expect(w.defaultProps.temp).toBe('26')
    expect(w.defaultProps.variant).toBe('horizontal')
  })

  it('progress-bar 组件应有 value=60 和 max=100', () => {
    const pb = utilityComponents.find(c => c.type === 'progress-bar')!
    expect(pb.defaultProps.value).toBe(60)
    expect(pb.defaultProps.max).toBe(100)
  })

  it('gradient-header 组件应有 title/subtitle/gradientFrom', () => {
    const gh = utilityComponents.find(c => c.type === 'gradient-header')!
    expect(gh.defaultProps.title).toBe('肥哥食堂')
    expect(gh.defaultProps.gradientFrom).toBe('#667eea')
  })
})

// ============ registry index 工具函数 ============
describe('registry index', () => {
  it('componentRegistry 应包含所有组件', () => {
    const total = basicComponents.length + mediaComponents.length + layoutComponents.length +
      businessComponents.length + advancedComponents.length + utilityComponents.length
    expect(componentRegistry.length).toBe(total)
  })

  it('getCategoryName 应返回正确的分类名', () => {
    expect(getCategoryName('basic')).toBe('基础组件')
    expect(getCategoryName('media')).toBe('媒体组件')
    expect(getCategoryName('layout')).toBe('布局组件')
    expect(getCategoryName('business')).toBe('业务组件')
    expect(getCategoryName('advanced')).toBe('高级组件')
    expect(getCategoryName('utility')).toBe('实用工具')
  })

  it('getCategoryName 传入未知分类应返回原值', () => {
    expect(getCategoryName('unknown')).toBe('unknown')
  })

  it('getCategoryName 支持 i18n 函数', () => {
    const t = (s: string) => `[i18n]${s}`
    expect(getCategoryName('basic', t)).toBe('[i18n]基础组件')
  })

  it('getComponentByType 应返回正确的组件配置', () => {
    const text = getComponentByType('text')
    expect(text).toBeDefined()
    expect(text!.name).toBe('文本')
  })

  it('getComponentByType 传入不存在的类型应返回 undefined', () => {
    expect(getComponentByType('nonexistent-type')).toBeUndefined()
  })

  it('createDefaultBlock 应创建带 id/type/props 的块', () => {
    const block = createDefaultBlock('text')
    expect(block).not.toBeNull()
    expect(block!.id).toMatch(/^block_/)
    expect(block!.type).toBe('text')
    expect(block!.props).toBeDefined()
    expect(block!.props.content).toBe('这是一段文本')
  })

  it('createDefaultBlock 传入不存在的类型应返回 null', () => {
    expect(createDefaultBlock('nonexistent')).toBeNull()
  })

  it('createDefaultBlock 每次应生成不同 id', () => {
    const b1 = createDefaultBlock('text')
    const b2 = createDefaultBlock('text')
    expect(b1!.id).not.toBe(b2!.id)
  })

  it('createDefaultBlock 应深拷贝 defaultProps', () => {
    const block = createDefaultBlock('carousel')
    expect(block!.props.images).not.toBe(
      getComponentByType('carousel')!.defaultProps.images
    )
    // 但值应相同
    expect(block!.props.images).toEqual(
      getComponentByType('carousel')!.defaultProps.images
    )
  })

  it('pageTemplates 应包含至少5个模板', () => {
    expect(pageTemplates.length).toBeGreaterThanOrEqual(5)
  })

  it('空白页面模板应返回空数组', () => {
    const blank = pageTemplates.find(t => t.name === '空白页面')
    expect(blank).toBeDefined()
    expect(blank!.blocks()).toEqual([])
  })

  it('首页模板应返回非空块数组', () => {
    const home = pageTemplates.find(t => t.name === '首页模板')
    expect(home).toBeDefined()
    const blocks = home!.blocks()
    expect(blocks.length).toBeGreaterThan(0)
    blocks.forEach(b => {
      expect(b).not.toBeNull()
      expect(b!.type).toBeTruthy()
    })
  })

  it('所有模板 blocks() 应返回 BlockData 或 null', () => {
    pageTemplates.forEach(tpl => {
      const blocks = tpl.blocks()
      blocks.forEach(b => {
        if (b !== null) {
          expect(b.id).toBeTruthy()
          expect(b.type).toBeTruthy()
          expect(b.props).toBeDefined()
        }
      })
    })
  })
})
