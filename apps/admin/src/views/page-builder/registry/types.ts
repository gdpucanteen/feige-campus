/**
 * 页面编辑器 — 组件注册表类型定义
 */

export type PropType =
  | 'text' | 'textarea' | 'number' | 'color' | 'select' | 'switch'
  | 'image' | 'slider' | 'list' | 'icon-picker' | 'link-picker' | 'rich-text'
  | 'datetime-picker'

export interface ListItemField {
  key: string
  label: string
  type: 'text' | 'image' | 'link-picker' | 'icon-picker' | 'color' | 'switch' | 'number' | 'select'
  options?: { label: string; value: string | number | boolean }[]
  default?: string | number | boolean
}

export interface ComponentPropConfig {
  key: string
  label: string
  type: PropType
  options?: { label: string; value: string | number | boolean }[]
  min?: number
  max?: number
  step?: number
  default: string | number | boolean | unknown
  /** list 类型的子字段定义 */
  itemFields?: ListItemField[]
  /** 分组标签，用于属性面板折叠 */
  group?: string
  /** 是否高级设置（默认折叠） */
  advanced?: boolean
}

export interface ComponentConfig {
  type: string
  name: string
  icon: string
  category: 'basic' | 'media' | 'layout' | 'business' | 'advanced' | 'utility'
  description?: string
  defaultProps: Record<string, unknown>
  propsConfig: ComponentPropConfig[]
}
