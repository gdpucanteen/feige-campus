/** Exchange API (ExchangeController - 兑换中心) */
import { request, type PageResult } from './core'

// Bug修复: 字段名与后端 ExchangeItem 实体对齐
// - description (非 introduction)
// - itemType (新增字段)
export interface ExchangeItem {
  id: number
  name: string
  description?: string   // 后端字段名为 description (非 introduction)
  imageUrl?: string
  pointsRequired: number
  stock: number
  limitPerUser: number
  itemType?: string
  isActive: number
  createTime?: string
  updateTime?: string
}

export interface ExchangeRecord {
  id: number
  userId: string
  itemId: number
  pointsSpent: number
  status: string
  createTime: string
}

export const exchangeApi = {
  /** 商品列表 */
  items: (page = 1, pageSize = 10) =>
    request<PageResult<ExchangeItem>>({ url: '/v1/exchange/items', params: { page, pageSize } }),
  /** 兑换商品 */
  redeem: (itemId: number) =>
    request<ExchangeRecord>({ url: `/v1/exchange/${itemId}/redeem`, method: 'POST' }),
  /** 我的兑换记录 */
  records: (page = 1, pageSize = 10) =>
    request<PageResult<ExchangeRecord>>({ url: '/v1/exchange/records', params: { page, pageSize } }),
}
