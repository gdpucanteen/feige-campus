/**
 * 页面编辑器 — 组件注册表类型定义
 */

export type PropType =
  | 'text' | 'textarea' | 'number' | 'color' | 'select' | 'switch'
  | 'image' | 'slider' | 'list' | 'icon-picker' | 'link-picker' | 'rich-text'

export interface ListItemField {
  key: string
  label: string
  type: 'text' | 'image' | 'link-picker' | 'icon-picker' | 'color' | 'switch' | 'number' | 'select'
  // eslint-disable-next-line @typescript-eslint/no-explicit-any
  options?: { label: string; value: any }[]
}

export interface ComponentPropConfig {
  key: string
  label: string
  type: PropType
  // eslint-disable-next-line @typescript-eslint/no-explicit-any
  options?: { label: string; value: any }[]
  min?: number
  max?: number
  step?: number
  // eslint-disable-next-line @typescript-eslint/no-explicit-any
  default: any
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
  // eslint-disable-next-line @typescript-eslint/no-explicit-any
  defaultProps: Record<string, any>
  propsConfig: ComponentPropConfig[]
}
