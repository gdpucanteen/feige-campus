/**
 * Secondhand API (SecondhandController) + SecondHand Chat API (SecondHandChatController)
 *
 * P0修复:
 * - P0-6: pageSize→size, state→status 参数名对齐后端
 * - P0-8: chaterId→receiverId 修复聊天API契约
 * - P0-1: 新增 confirm(确认收货) 方法
 * - P0-4: 新增 purchased(买家订单) 方法
 */
import { request, type PageResult } from './core'
import type { SecondhandVO } from '@feige/shared-types'

export type { SecondhandVO }

/** 二手商品/订单响应 — 对齐后端 Secondhand 实体字段 */
export interface SecondhandOrderResult {
  id: string
  /** 支付订单号（下单后才有值） */
  orderPayNumber?: string
  orderCost: number
  orderTitle: string
  orderState: number
  orderImg?: string
  orderKind?: string
  orderContent?: string
  orderContact?: string
  /** 担保交易状态: 0=待确认, 1=已放款, 2=已退款, 3=退款申请中 */
  escrowState?: number
  /** P1: 成色 0=全新 1=几乎全新 2=轻微使用痕迹 3=明显使用痕迹 */
  conditionLevel?: number
  /** 买家ID */
  applicantId?: string
  /** 卖家ID */
  publisherId?: string
  /** 浏览量 */
  readNum?: number
  /** 退款原因 */
  appealReason?: string
  createTime?: string
  /** 托管完成/资金结算时间 */
  confirmTime?: string
  finishTime?: string
  // ---- 报告契约 §四.11/§四.4：后端扩展中，前端预留（后端未返回时渲染端隐藏对应区块） ----
  /** P1-2: 原价（划线价） */
  originalPrice?: number
  /** P1-2: 可议价 0/1 */
  negotiable?: number
  /** 想要人数（P0-3 发送商品卡片时 +1） */
  wantCount?: number
  /** 收藏数 */
  favCount?: number
  /** 宿舍区/校区位置 */
  schoolAreaName?: string
  updateTime?: string
  // ---- PM-二手 P1: 发货单号（V36 已补列 delivery_no/delivered_time，详情与订单列表透出） ----
  /** 卖家填写的发货/运单号（未发货时为空） */
  deliveryNo?: string
  /** 卖家标记发货时间 */
  deliveredTime?: string
}

/** 二手商品发布参数 */
export interface SecondhandPublishParams {
  orderTitle: string
  orderContent: string
  orderCost: number | string
  orderKind?: string
  /** P1: 成色 0=全新 1=几乎全新 2=轻微使用痕迹 3=明显使用痕迹 */
  conditionLevel?: number
  orderContact?: string
  orderImg?: string
  schoolId?: number
  /** P1-2: 原价（划线价，选填，契约 §四.11） */
  originalPrice?: number | string
  /** P1-2: 可小刀 0/1（契约 §四.11） */
  negotiable?: number
}

/** 二手聊天发送参数 — P0-8修复: chaterId → receiverId */
export interface SecondhandChatSendParams {
  receiverId: string
  messageContent: string
  /** P2-9.4: 3=图片消息（内容为图片 URL） */
  messageType?: number
}

/** P1: 退款请求参数 */
export interface SecondhandRefundParams {
  reason: string
}

/** 二手聊天消息 — 对齐后端 SecondHandChat 实体（双副本模式：userId=归属方，chatterId=对方） */
export interface SecondhandChatMessage {
  id: string
  senderId: string
  receiverId?: string
  /** 归属用户（消息副本属于谁） */
  userId?: string
  /** 会话对方 */
  chatterId?: string
  /** 1=文本 2=出价 10=商品卡片（内容为 itemId） */
  messageType?: number
  messageContent: string
  /** 0=未读 1=已读 */
  readState?: number
  state?: number
  /** V45: 议价处理状态，0=待处理，1=已接受 */
  offerState?: number
  createTime?: string
}

/** 二手列表查询参数 */
export interface SecondhandListParams {
  page?: number
  size?: number
  schoolId?: number
  keyword?: string
  orderKind?: string
  sort?: string
  /** P1: 价格区间 */
  minPrice?: number
  maxPrice?: number
  /** P1-3: 成色筛选（契约 §四.10，后端就绪前传参被忽略） */
  conditionLevel?: number
}

/** 我的订单查询参数 — P0-6修复: state → status；V3-R2-4: escrowState 为逗号分隔担保状态（如 "2,3,4"） */
export interface SecondhandMyParams {
  page?: number
  size?: number
  status?: number
  escrowState?: string
}

export const secondhandApi = {
  /** 二手商品列表 */
  list: (params: SecondhandListParams) =>
    request<PageResult<SecondhandOrderResult>>({ url: '/v1/secondhand', params: params as Record<string, string | number | boolean | undefined> }),
  /** 商品详情 */
  detail: (id: string) =>
    request<SecondhandOrderResult>({ url: `/v1/secondhand/${id}` }),
  /** 发布二手商品 */
  publish: (data: SecondhandPublishParams) =>
    request<SecondhandOrderResult>({ url: '/v1/secondhand', method: 'POST', data }),
  /** 更新订单状态（卖家操作：下架/上架等） */
  updateStatus: (id: string, status: number) =>
    request<void>({ url: `/v1/secondhand/${id}/status`, method: 'PUT', params: { status } }),
  /** P0-1: 买家确认收货 — 触发担保交易打款给卖家 */
  confirm: (id: string) =>
    request<void>({ url: `/v1/secondhand/${id}/confirm`, method: 'PUT' }),
  /** 我的订单（卖家视角：我发布的） */
  my: (params: SecondhandMyParams) =>
    request<PageResult<SecondhandOrderResult>>({ url: '/v1/secondhand/my', params: params as Record<string, string | number | boolean | undefined> }),
  /** P0-4: 我买到的订单（买家视角） */
  purchased: (params: SecondhandMyParams) =>
    request<PageResult<SecondhandOrderResult>>({ url: '/v1/secondhand/purchased', params: params as Record<string, string | number | boolean | undefined> }),
  /** 获取分类列表 */
  categories: () =>
    request<{ name: string; icon: string }[]>({ url: '/v1/secondhand/categories' }),
  /** 创建二手订单 — 仅传 itemId，金额/订单号由服务端产出 */
  createOrder: (itemId: string) =>
    request<SecondhandOrderResult>({ url: '/v1/secondhand/order', method: 'POST', data: { itemId } }),
  /** P1: 买家申请退款 */
  requestRefund: (id: string, reason: string) =>
    request<void>({ url: `/v1/secondhand/${id}/refund/request`, method: 'PUT', data: { reason } }),
  /** P1: 卖家同意退款 */
  approveRefund: (id: string) =>
    request<void>({ url: `/v1/secondhand/${id}/refund/approve`, method: 'PUT' }),
  /** P1: 卖家拒绝退款 */
  rejectRefund: (id: string, reason: string) =>
    request<void>({ url: `/v1/secondhand/${id}/refund/reject`, method: 'PUT', data: { reason } }),
  /** P1: 收藏/取消收藏 */
  toggleFavorite: (id: string) =>
    request<boolean>({ url: `/v1/secondhand/${id}/favorite`, method: 'POST' }),
  /** P1: 检查收藏状态 */
  checkFavorite: (id: string) =>
    request<boolean>({ url: `/v1/secondhand/${id}/favorite` }),
  /** P1: 我的收藏列表 */
  favorites: (params: SecondhandMyParams) =>
    request<PageResult<SecondhandOrderResult>>({ url: '/v1/secondhand/favorites', params: params as Record<string, string | number | boolean | undefined> }),

  // ==================== P2: 评价体系 ====================

  /** P2: 提交交易评价（P2-9.6 增 tags 交易标签，逗号分隔） */
  submitReview: (id: string, role: 'buyer' | 'seller', rating: number, comment?: string, tags?: string) =>
    request<void>({ url: `/v1/secondhand/${id}/review`, method: 'POST', data: { role, rating, comment, tags } }),
  /** P2: 获取商品评价列表 */
  getReviews: (id: string) =>
    request<Array<{ role: string; rating: number; comment: string; time: string }>>({ url: `/v1/secondhand/${id}/reviews` }),
  /** P2: 查询是否已评价 */
  hasReviewed: (id: string) =>
    request<boolean>({ url: `/v1/secondhand/${id}/reviewed` }),

  // ==================== P2: 卖家信用分 ====================

  /** P2: 获取卖家信用摘要 */
  getSellerCredit: (sellerId: string) =>
    request<{ totalDeals: number; goodRate: number; avgRating: number; ratedCount: number }>({ url: `/v1/secondhand/credit/${sellerId}` }),

  // ==================== P2: 举报/拉黑 ====================

  /** P2: 举报二手商品 */
  reportItem: (id: string, reason: string, description?: string) =>
    request<void>({ url: `/v1/secondhand/${id}/report`, method: 'POST', data: { reason, description } }),
  /** P2: 拉黑/取消拉黑用户 */
  toggleBlock: (targetId: string) =>
    request<boolean>({ url: `/v1/secondhand/block/${targetId}`, method: 'POST' }),
  /** P2: 检查是否已拉黑 */
  checkBlocked: (targetId: string) =>
    request<boolean>({ url: `/v1/secondhand/block/check/${targetId}` }),

  // ==================== P2: 一键转卖 ====================

  /** P2: 一键转卖（预填发布信息） */
  resell: (id: string) =>
    request<SecondhandPublishParams & { orderDeadline?: string }>({ url: `/v1/secondhand/${id}/resell` }),

  // ==================== P2: ES搜索 ====================

  /** P2: ES全文搜索 */
  search: (keyword: string, schoolId?: number, page?: number, size?: number) =>
    request<SecondhandOrderResult[]>({ url: '/v1/secondhand/search', params: { keyword, schoolId: schoolId ?? 0, page: page ?? 0, size: size ?? 10 } as Record<string, string | number | boolean | undefined> }),

  // ==================== P3: 校园鱼塘/配送/自提 ====================

  /** P3: 获取鱼塘列表 */
  getFishtanks: (schoolId?: number) =>
    request<Array<{ id: string; name: string; itemCount: number; type: string }>>({ url: '/v1/secondhand/fishtanks', params: { schoolId: schoolId ?? 0 } as Record<string, string | number | boolean | undefined> }),
  /** P3: 鱼塘内商品列表 */
  getFishtankItems: (fishtankId: string, page?: number, size?: number) =>
    request<PageResult<SecondhandOrderResult>>({ url: `/v1/secondhand/fishtanks/${fishtankId}/items`, params: { page: page ?? 1, size: size ?? 10 } as Record<string, string | number | boolean | undefined> }),
  /** P3: 创建跑腿配送 */
  createDelivery: (id: string, deliveryAddress: string, deliveryFee: number) =>
    request<Record<string, unknown>>({ url: `/v1/secondhand/${id}/delivery`, method: 'POST', data: { deliveryAddress, deliveryFee } }),
  /** P3: 获取自提点列表 */
  getPickupPoints: (schoolId?: number) =>
    request<Array<{ id: string; name: string; location: string; hours: string }>>({ url: '/v1/secondhand/pickup-points', params: { schoolId: schoolId ?? 0 } as Record<string, string | number | boolean | undefined> }),
  /** P3: 设置自提点 */
  setPickupPoint: (id: string, pickupPointId: string) =>
    request<void>({ url: `/v1/secondhand/${id}/pickup-point`, method: 'PUT', params: { pickupPointId } }),

  // ==================== P3: 智能定价/擦亮/推荐/资金 ====================

  /** P3: 智能定价建议 */
  getPriceSuggestion: (orderKind?: string, schoolId?: number) =>
    request<{ median: number; min: number; max: number; sampleSize: number; suggestedRange?: string }>({ url: '/v1/secondhand/price-suggestion', params: { orderKind, schoolId: schoolId ?? 0 } as Record<string, string | number | boolean | undefined> }),
  /** P3: 擦亮商品 */
  bump: (id: string) =>
    request<boolean>({ url: `/v1/secondhand/${id}/bump`, method: 'PUT' }),
  /** P3: 个性化推荐 */
  recommend: (schoolId?: number, size?: number) =>
    request<SecondhandOrderResult[]>({ url: '/v1/secondhand/recommend', params: { schoolId: schoolId ?? 0, size: size ?? 10 } as Record<string, string | number | boolean | undefined> }),

  // ==================== P0 升级：相似推荐/想要/卖家名片（契约 §四.1/§四.4/§四.5） ====================

  /** 相似推荐（看了又看）：同 orderKind、排除自身 */
  similar: (id: string, size?: number) =>
    request<SecondhandOrderResult[]>({ url: `/v1/secondhand/${id}/similar`, params: { size: size ?? 6 } as Record<string, string | number | boolean | undefined> }),
  /** 我想要（想要人数 +1），返回最新计数 */
  want: (id: string) =>
    request<{ wantCount: number }>({ url: `/v1/secondhand/${id}/want`, method: 'POST' }),
  /** 卖家名片：头像/昵称/信用摘要/在售数（P2-9.1 增 creditScore/creditLevel 信用分等级，P2 增响应率） */
  sellerProfile: (sellerId: string) =>
    request<{ userId: string; nickname: string; avatar: string; creditTotal: number; goodRate: number; avgRating: number; onSaleCount: number; registeredDays: number; creditScore?: number; creditLevel?: string; rate?: number; responded?: number; total?: number }>({ url: `/v1/secondhand/seller/${sellerId}/profile` }),
  /** 卖家在售商品（仅 orderState=0） */
  sellerItems: (sellerId: string, page?: number, size?: number) =>
    request<PageResult<SecondhandOrderResult>>({ url: `/v1/secondhand/seller/${sellerId}/items`, params: { page: page ?? 1, size: size ?? 10 } as Record<string, string | number | boolean | undefined> }),
  /** P3: 卖家收入明细 */
  income: (page?: number, size?: number) =>
    request<PageResult<SecondhandOrderResult>>({ url: '/v1/secondhand/income', params: { page: page ?? 1, size: size ?? 10 } as Record<string, string | number | boolean | undefined> }),
  /** P3: 买家支出明细 */
  spending: (page?: number, size?: number) =>
    request<PageResult<SecondhandOrderResult>>({ url: '/v1/secondhand/spending', params: { page: page ?? 1, size: size ?? 10 } as Record<string, string | number | boolean | undefined> }),
}

export const secondhandChatApi = {
  /** P0-8修复: 发送消息 — chaterId → receiverId */
  send: (data: SecondhandChatSendParams) =>
    request<SecondhandChatMessage>({ url: '/v1/secondhand-chat/send', method: 'POST', data }),
  /** 获取对话列表（带 chatterId 时返回与该对方的完整会话消息，按时间倒序）；实时会话禁用 GET 缓存 */
  list: (chaterId?: string) =>
    request<SecondhandChatMessage[]>({ url: '/v1/secondhand-chat/list', params: chaterId ? { chaterId } : undefined, skipCache: true }),
  /** 标记已读 */
  markRead: (chatId: string) =>
    request<void>({ url: `/v1/secondhand-chat/read/${chatId}`, method: 'PUT' }),
  /** 获取未读消息数 */
  unread: () =>
    request<number>({ url: '/v1/secondhand-chat/unread' }),

  // ==================== P2: 议价/砍价 ====================

  /**
   * P2: 发卖出价（V3-R2-1 接线）
   * content 由后端构造为出价 JSON（客户端传入的 note 仅作占位被忽略），
   * 返回落库后的出价消息（messageType=2），聊天页按出价卡片渲染
   */
  sendOffer: (receiverId: string, offerPrice: number, itemId: string, note?: string) =>
    request<SecondhandChatMessage>({ url: '/v1/secondhand-chat/offer', method: 'POST', data: { receiverId, messageContent: note || '', offerPrice, itemId } }),
  /** P2: 卖家接受出价并改价（走既有 PUT /{id}/price 的服务端校验，成功后后端向买家发送系统通知） */
  acceptOffer: (chatId: string, newPrice: number, itemId: string) =>
    request<void>({ url: `/v1/secondhand-chat/offer/accept/${chatId}`, method: 'PUT', params: { newPrice, itemId } }),
  /** P3: 发送商品卡片消息 */
  sendItemCard: (receiverId: string, itemId: string) =>
    request<Record<string, unknown>>({ url: '/v1/secondhand-chat/item-card', method: 'POST', params: { receiverId, itemId } }),
}

// ==================== P0 升级第二部分：履约操作台/订单中心扩展 API（文件末尾只追加，勿动上方既有契约） ====================

/** 退款请求参数 — P0-8: 后端 RefundRequestDTO 已支持凭证 evidenceUrls（≤6 张 OSS url，可空） */
export interface SecondhandRefundEvidenceParams {
  reason: string
  /** 退款凭证图片 URL（OSS，≤6 张，可空） */
  evidenceUrls?: string[]
}

/**
 * 履约操作台/订单中心扩展 API — 独立对象追加，避免与并行施工冲突
 * 后端契约: SecondhandController（refund 增强 / arbitrate / history / favorites / price）
 */
export const secondhandOpsApi = {
  /** 买家申请退款（支持凭证图片）— 后端 CAS escrowState 0→3 */
  requestRefund: (id: string, reason: string, evidenceUrls?: string[]) =>
    request<void>({ url: `/v1/secondhand/${id}/refund/request`, method: 'PUT', data: { reason, evidenceUrls } }),
  /** 申请客服介入（交易双方均可，退款申请中 CAS escrowState 3→4，仲裁期间暂停 3 天自动退款） */
  arbitrate: (id: string, reason: string) =>
    request<void>({ url: `/v1/secondhand/${id}/refund/arbitrate`, method: 'PUT', data: { reason } }),
  /** 我的浏览历史（按最近浏览时间倒序，user×item 去重） */
  viewHistory: (params: SecondhandMyParams) =>
    request<PageResult<SecondhandOrderResult>>({ url: '/v1/secondhand/history', params: params as Record<string, string | number | boolean | undefined>, skipCache: true }),
  /** 我的收藏列表（skipCache: 取消收藏后回列表需即时可见） */
  favorites: (params: SecondhandMyParams) =>
    request<PageResult<SecondhandOrderResult>>({ url: '/v1/secondhand/favorites', params: params as Record<string, string | number | boolean | undefined>, skipCache: true }),
  /**
   * 卖家降价改价 — 契约 §四.3（PUT /{id}/price body { orderCost }，后端已落地）
   * V3-R2-8: 原"端点未落地"注释已过期删除；服务端校验金额（>0、scale≤2、仅本人在售商品）
   */
  updatePrice: (id: string, orderCost: number) =>
    request<void>({ url: `/v1/secondhand/${id}/price`, method: 'PUT', data: { orderCost } }),
  /**
   * PM-二手 P1: 卖家填写发货单号 — PUT /{id}/delivery body { deliveryNo }
   * 后端校验: 卖家本人 + orderState=2 + escrowState=0（已付款待发货），单号非空 ≤64 字符；
   * 同单号重复提交幂等成功。写入后买家订单/详情可见 deliveryNo/deliveredTime。
   */
  markDelivered: (id: string, deliveryNo: string) =>
    request<void>({ url: `/v1/secondhand/${id}/delivery`, method: 'PUT', data: { deliveryNo } }),
}
