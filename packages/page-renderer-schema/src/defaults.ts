/**
 * 各组件类型的默认 props 值
 * 以 "设计单位" 为基准 (1 设计单位 = Admin 1px = Mini 2rpx)
 * Admin 画布 375px 宽度，Mini 标准 750rpx 宽度
 */

import type { BlockType } from './types'

/** 各组件的数值型默认值（设计单位） */
export const BLOCK_DEFAULTS: Record<BlockType, Record<string, number | string | boolean>> = {
  'text': {
    fontSize: 14,
    color: '#333',
    fontWeight: 'normal',
    textAlign: 'left',
    lineHeight: 1.6,
    letterSpacing: 0,
  },
  'title': {
    fontSize: 20,
    textAlign: 'left',
  },
  'button': {
    fontSize: 14,
    round: false,
    fullWidth: false,
    bold: false,
  },
  'rich-text': {
    fontSize: 14,
  },
  'image': {
    height: 120,
    borderRadius: 8,
    mode: 'aspectFill',
  },
  'carousel': {
    height: 160,
    borderRadius: 12,
    interval: 3000,
    indicatorDots: true,
    circular: true,
  },
  'video': {
    height: 200,
    borderRadius: 8,
  },
  'image-group': {
    columns: 3,
    gap: 8,
    height: 100,
    borderRadius: 8,
    layout: 'grid',
  },
  'grid': {
    columns: 4,
    iconSize: 28,
    textSize: 12,
    textColor: '#333',
    bgColor: '#fff',
  },
  'divider': {
    height: 1,
    color: '#e8e8e8',
    margin: 8,
    dashed: false,
  },
  'spacer': {
    height: 16,
    bgColor: '#f5f5f5',
  },
  'tabs': {
    bgColor: '#fff',
  },
  'card': {
    borderRadius: 12,
    bodyPadding: 12,
    shadow: false,
    bgColor: '#fff',
  },
  'flex': {
    direction: 'row',
    gap: 8,
  },
  'notice': {
    bgColor: '#fff7e6',
    textColor: '#fa8c16',
    icon: '📢',
  },
  'search-bar': {
    bgColor: '#f5f5f5',
    textColor: '#999',
    shape: 'round',
  },
  'post-list': {
    pageSize: 10,
    showAuthor: true,
    showImage: true,
    showStats: true,
  },
  'product-card': {
    columns: 2,
    showPrice: true,
    showTag: true,
  },
  'user-card': {
    avatarSize: 48,
    showAvatar: true,
    showNickname: true,
    showScore: true,
    showLevel: true,
    level: 1,
    bgColor: '#fff',
  },
  'countdown': {
    fontSize: 16,
    bgColor: '#4f46e5',
    textColor: '#fff',
  },
  'coupon': {
    borderRadius: 8,
    bgColor: '#ff4d4f',
    textColor: '#fff',
    expired: false,
  },
  'ranking': {
    limit: 5,
    showAvatar: true,
    showScore: true,
    bgColor: '#fff',
    borderRadius: 12,
  },
  'activity-card': {
    bgColor: '#fff',
    borderRadius: 12,
  },
  'float-button': {
    size: 48,
    icon: '➕',
    bgColor: '#4f46e5',
    textColor: '#fff',
    position: 'bottom-right',
  },
  'html': {},
  'ad-banner': {
    height: 80,
    borderRadius: 12,
  },
  'step-guide': {
    activeColor: '#4f46e5',
    bgColor: '#fff',
    borderRadius: 12,
  },
  'data-stats': {
    columns: 3,
    bgColor: '#fff',
    borderRadius: 12,
  },
}

/**
 * 获取指定组件类型的默认值
 */
export function getBlockDefaults(type: BlockType): Record<string, number | string | boolean> {
  return BLOCK_DEFAULTS[type] || {}
}

/**
 * 获取 prop 值，如果未定义则返回默认值
 */
export function getProp<T>(props: Record<string, unknown>, key: string, type: BlockType): T {
  const val = props[key]
  if (val !== undefined && val !== null && val !== '') return val as T
  return getBlockDefaults(type)[key] as T
}
