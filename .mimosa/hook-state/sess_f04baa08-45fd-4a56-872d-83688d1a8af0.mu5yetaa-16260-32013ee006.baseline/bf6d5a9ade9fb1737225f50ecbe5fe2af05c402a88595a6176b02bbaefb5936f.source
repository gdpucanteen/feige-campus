import type { BlockData } from '@/api'
import type { ComponentConfig } from './types'
import { basicComponents } from './basic-components'
import { mediaComponents } from './media-components'
import { layoutComponents } from './layout-components'
import { businessComponents } from './business-components'
import { advancedComponents } from './advanced-components'
import { utilityComponents } from './utility-components'

// ============ 合并所有组件 ============

export const componentRegistry: ComponentConfig[] = [
  ...basicComponents,
  ...mediaComponents,
  ...layoutComponents,
  ...businessComponents,
  ...advancedComponents,
  ...utilityComponents,
]

// ============ 工具函数 ============

export const getCategoryName = (cat: string) =>
  ({ basic: '基础组件', media: '媒体组件', layout: '布局组件', business: '业务组件', advanced: '高级组件', utility: '实用工具' }[cat] || cat)

export const getComponentByType = (type: string) =>
  componentRegistry.find(c => c.type === type)

export const createDefaultBlock = (type: string): BlockData | null => {
  const config = getComponentByType(type)
  if (!config) return null
  return {
    id: `block_${Date.now()}_${Math.random().toString(36).slice(2, 8)}`,
    type,
    props: JSON.parse(JSON.stringify(config.defaultProps)),
  }
}

/** 页面模板预设 */
export const pageTemplates: { name: string; icon: string; blocks: () => (BlockData | null)[] }[] = [
  { name: '空白页面', icon: 'Document', blocks: () => [] },
  {
    name: '首页模板', icon: 'HomeFilled',
    blocks: () => [createDefaultBlock('carousel'), createDefaultBlock('grid'), createDefaultBlock('notice'), createDefaultBlock('post-list'), createDefaultBlock('float-button')].filter(Boolean),
  },
  {
    name: '活动页模板', icon: 'Flag',
    blocks: () => [createDefaultBlock('image'), createDefaultBlock('countdown'), createDefaultBlock('activity-card'), createDefaultBlock('step-guide'), createDefaultBlock('button')].filter(Boolean),
  },
  {
    name: '个人中心模板', icon: 'User',
    blocks: () => [createDefaultBlock('user-card'), createDefaultBlock('data-stats'), createDefaultBlock('grid'), createDefaultBlock('card'), createDefaultBlock('button')].filter(Boolean),
  },
  {
    name: '商城模板', icon: 'ShoppingBag',
    blocks: () => [createDefaultBlock('search-bar'), createDefaultBlock('carousel'), createDefaultBlock('notice'), createDefaultBlock('product-card'), createDefaultBlock('product-card')].filter(Boolean),
  },
  {
    name: '食堂模板', icon: 'Flag',
    blocks: () => [createDefaultBlock('gradient-header'), createDefaultBlock('weather'), createDefaultBlock('notice'), createDefaultBlock('icon-list'), createDefaultBlock('stat-card'), createDefaultBlock('contact-card')].filter(Boolean),
  },
]

// Re-export types
export type { PropType, ListItemField, ComponentPropConfig, ComponentConfig } from './types'
