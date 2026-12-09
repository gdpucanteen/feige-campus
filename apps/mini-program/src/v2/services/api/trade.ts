/**
 * V2 交易接口（小程序端）：二手商品/订单 + 跑腿订单 + 骑手档案。
 *
 * 状态机动作端点即使没有请求体也必须带 Idempotency-Key：
 * 重复提交由服务端按 key 去重，而不是靠前端禁用按钮（弱网下按钮根本禁不住）。
 */
import { apiClient, generateIdempotencyKey, type CursorPage, type CursorPager, type QueryParams, type RequestOptions } from './client'
import type { components, operations } from '@api-schema'

type Schemas = components['schemas']
export type SecondhandListing = Schemas['SecondhandListing']
export type SecondhandCampus = Schemas['SecondhandCampus']
export type SecondhandOrder = Schemas['SecondhandOrder']
export type SecondhandOrderAgreementTerm = Schemas['SecondhandOrderAgreementTerm']
export type SecondhandOrderTermsResponse = Schemas['SecondhandOrderTermsResponse']
export type SecondhandOffer = Schemas['SecondhandOffer']
export type SecondhandOfferState = Schemas['SecondhandOfferState']
export type SecondhandOfferCreateRequest = Schemas['SecondhandOfferCreateRequest']
/** 订单状态轨迹（M3）：当事人可见的脱敏迁移事实，reason/approvalRef/operatorId/traceId 不下发。 */
export type SecondhandOrderTimelineEntry = Schemas['SecondhandOrderTimelineEntry']
export type SecondhandOrderTimelineResponse = Schemas['SecondhandOrderTimelineResponse']
export type SecondhandTransactionRating = Schemas['SecondhandTransactionRating']
export type SecondhandTransactionRatingRequest = Schemas['SecondhandTransactionRatingRequest']
/** 支付意图视图：POST /secondhand/orders/{id}/pay 返回 PaymentOrder（契约无独立 Payment schema）。 */
export type PaymentOrder = Schemas['PaymentOrder']
export type ErrandOrder = Schemas['ErrandOrder']
/** 悬赏建议价（V100）：发布页参考价引导，结果已夹在本校费用区间内，币种恒 CNY。 */
export type ErrandQuoteView = Schemas['ErrandQuoteView']
export type SecondhandErrandFeeEstimate = Schemas['SecondhandErrandFeeEstimate']
export type ErrandRatingSubmitRequest = Schemas['ErrandRatingSubmitRequest']
export type ErrandRatingSideView = Schemas['ErrandRatingSideView']
export type ErrandRatingOrderView = Schemas['ErrandRatingOrderView']
export type ErrandRatingSummary = Schemas['ErrandRatingSummary']
export type ErrandUrgeView = Schemas['ErrandUrgeView']
export type ErrandRiderEarningsView = Schemas['ErrandRiderEarningsView']
export type RiderProfile = Schemas['RiderProfile']
export type RiderEligibility = Schemas['RiderEligibility']
/** 培训考试提交结果：由服务端按考试版本与逐题作答核分。 */
export type RiderTrainingExamView = Schemas['RiderTrainingExamView']
export type RiderTrainingExamCatalog = Schemas['RiderTrainingExamCatalog']
/** 联系方式视图（V4 二批）：phone 缺席=不可见；masked=服务端已脱敏；hidden=窗口关闭或策略隐藏。 */
export type ErrandContactView = Schemas['ErrandContactView']
export type ErrandContactParty = Schemas['ErrandContactParty']
export type ErrandContactAction = Schemas['ErrandContactAction']
export type ErrandContactEventReceipt = Schemas['ErrandContactEventReceipt']
/** 阶段证据（V4 二批）：参与方仅返回 ACCEPTED；照片本体查看端点未上线，mediaId 只作展示。 */
export type ErrandEvidenceItem = Schemas['ErrandEvidenceItem']
export type ErrandEvidenceListResponse = Schemas['ErrandEvidenceListResponse']
/** 收货码签发回执（V4 二批）：新明文仅下单用户本人可见且只在响应出现一次。 */
export type ErrandReceiptCodeIssued = Schemas['ErrandReceiptCodeIssued']
/** 发布资格策略（V41）：certification/quota/canPublish 全部服务端口径，前端不得自行推导额度。 */
export type SecondhandPublishPolicy = Schemas['SecondhandPublishPolicy']
/** 会员产品与当前权益（V41）：周期/价格配置驱动。 */
export type SecondhandMembershipView = Schemas['SecondhandMembershipView']
export type SecondhandMembershipPlan = Schemas['SecondhandMembershipPlan']
export type SecondhandMembershipPurchaseRequest = Schemas['SecondhandMembershipPurchaseRequest']
/**
 * 用户好评率聚合（二手/跑腿通用外显）= 契约 Schemas['UserRating']（V115 起替代信用分）。
 * 对齐后端 V2UserRatingController.RatingView：positiveCount/totalCount/rate/rating。
 * totalCount=0 时 rate=0、rating="暂无评价"，前端显示空态，不把 0% 当事实。
 * 注：openapi 把 rate 注释成 0~1 是文档误差；后端 UserReputationApplicationService#ratingOf
 * 实际按 positive/total*100 计算（如 9/10 → 90.0），消费端 Math.round(rate) 即整百分数。
 */
export type UserRatingSummary = Schemas['UserRating']
export type SecondhandExpiryPreview = Schemas['SecondhandExpiryPreview']
/** 想要状态（#1 想要）：wanted=当前查看者视角，wantCount=公开计数。 */
export type SecondhandWantState = Schemas['SecondhandWantState']
/** 卖家公开概览只包含完成卖单数。 */
export type SecondhandSellerSummary = Schemas['SecondhandSellerSummary']
/** 商品留言（#6）：一級平铺，作者快照按查看者脱敏口径下发。 */
export type SecondhandListingComment = Schemas['SecondhandListingComment']
export type SecondhandListingCommentCreateRequest = Schemas['SecondhandListingCommentCreateRequest']
/** 仲裁举证：fileReference 是已上传的本人媒体 ID，description 说明这份材料证明什么。 */
export type ArbitrationEvidenceRequest = Schemas['ArbitrationEvidenceRequest']
/** 商品编辑（#2）：全字段可选，至少一个；priceAmountMinor 变更即改价。 */
export type SecondhandListingUpdateRequest = Schemas['SecondhandListingUpdateRequest']
/** 地址簿（V70）：跑腿取送与二手自取共用的地址选择器事实；phoneMasked 是服务端脱敏产出。 */
export type AddressBookEntry = Schemas['AddressBookEntry']
export type AddressBookUpsertRequest = Schemas['AddressBookUpsertRequest']
export type AddressBookListResponse = Schemas['AddressBookListResponse']
/** 卖家关注状态（P2-1）：GET/POST/DELETE /secondhand/sellers/{id}/follow 同口径返回。 */
export type SellerFollowState = Schemas['SellerFollowState']
/** 我的关注卖家列表项（P2-1）：仅 sellerId + followedAt，展示昵称需另行取用户资料。 */
export type FollowedSellerList = Schemas['FollowedSellerList']
/** 浏览足迹（P2-2）：仅 listingId + 首/末浏览时刻，商品卡片需按 id 回查。 */
export type BrowseHistoryList = Schemas['BrowseHistoryList']
/** 「我想要」咨询（P2-6）：inquire 生成/复用的卖家会话，前端凭 conversationId 跳进聊天。 */
export type WantChatResponse = Schemas['WantChatResponse']
/** 公开类目/成色目录（P2-5）：只回 enabled=1；code 为枚举/编码，name 为展示名。 */
export type CatalogList = Schemas['CatalogList']
export type SecondhandPublicCategoryDisclosureTemplates = Schemas['SecondhandPublicCategoryDisclosureTemplates']
/**
 * 列表排序（P1）：LATEST 默认最新、PRICE_ASC/DESC 价格、RATING_DESC 卖家好评率。
 * CURATED（P2-3，V153）：管理员在小程序里拖拽出来的人工次序，未编排的排在已编排之后。
 */
export type SecondhandSort = 'LATEST' | 'PRICE_ASC' | 'PRICE_DESC' | 'RATING_DESC' | 'CURATED'

export const TRADE_PATHS = {
  listings: '/api/v2/secondhand/listings',
  // P2-3：人工编排在售商品次序（管理员拖拽排序落库，V153）。读侧仍是 listings?sort=CURATED。
  adminListingOrder: '/api/v2/admin/secondhand/listings/order',
  // 二手发布资格和会员由服务端统一解释，前端只渲染。
  publishPolicy: '/api/v2/secondhand/publish-policy',
  membership: '/api/v2/secondhand/membership',
  membershipOrders: '/api/v2/secondhand/membership/orders',
  // 好评率聚合：后端 V2UserRatingController 暴露 GET /api/v2/me/rating 与 /api/v2/users/{id}/rating。
  myRating: '/api/v2/me/rating',
  userRating: (id: string) => `/api/v2/users/${id}/rating`,
  expiryPreview: '/api/v2/secondhand/membership/expiry-preview',
  myListings: '/api/v2/secondhand/listings/mine',
  listing: (id: string) => `/api/v2/secondhand/listings/${id}`,
  listingRemove: (id: string) => `/api/v2/secondhand/listings/${id}/remove`,
  // P2-4：REMOVED 商品可重新上架（POST /{id}/relist）或软删（DELETE /{id}，复用 listing 路径）。
  listingRelist: (id: string) => `/api/v2/secondhand/listings/${id}/relist`,
  // P2-6：「我想要」拉起与卖家的一对一私聊并绑定商品卡片。
  listingInquire: (id: string) => `/api/v2/secondhand/listings/${id}/inquire`,
  // P2-1：卖家关注（/secondhand/sellers/{id}/follow）+ 我的关注卖家列表（/users/me/followed-sellers）。
  sellerFollow: (id: string) => `/api/v2/secondhand/sellers/${id}/follow`,
  followedSellers: '/api/v2/users/me/followed-sellers',
  // P2-2：我的浏览足迹（按 lastAt 倒序）+ 一键清空 + 单条删除（2026-11-15 补）。
  browseHistory: '/api/v2/users/browse-history',
  browseHistoryItem: (id: string) => `/api/v2/users/browse-history/${id}`,
  // P2-5：发布页动态类目/成色（只回 enabled=1）。
  categories: '/api/v2/secondhand/categories',
  categoryDisclosureTemplates: '/api/v2/secondhand/category-disclosure-templates',
  conditions: '/api/v2/secondhand/conditions',
  listingWant: (id: string) => `/api/v2/secondhand/listings/${id}/want`,
  // 商品举报（POST /secondhand/listings/{id}/reports）：受理/重复去重/阈值折叠全在举报领域，
  // 可见性闸与收藏夹 LISTING 条目同一事实源；写动作幂等键由 apiClient 自动生成。
  listingReport: (id: string) => `/api/v2/secondhand/listings/${id}/reports`,
  listingComments: (id: string) => `/api/v2/secondhand/listings/${id}/comments`,
  listingConfirmOnSale: (id: string) => `/api/v2/secondhand/listings/${id}/confirm-on-sale`,
  listingSoldOffline: (id: string) => `/api/v2/secondhand/listings/${id}/sold-offline`,
  listingRestockSubscription: (id: string) => `/api/v2/secondhand/listings/${id}/restock-subscription`,
  listingPriceDropSubscription: (id: string) => `/api/v2/secondhand/listings/${id}/price-drop-subscription`,
  myLegacyAnonymousComments: '/api/v2/secondhand/me/legacy-anonymous-comments',
  listingComment: (id: string) => `/api/v2/secondhand/listing-comments/${id}`,
  sellerSummary: (id: string) => `/api/v2/secondhand/sellers/${id}/summary`,
  userListings: (id: string) => `/api/v2/users/${id}/listings`,
  secondhandOrders: '/api/v2/secondhand/orders',
  secondhandOrder: (id: string) => `/api/v2/secondhand/orders/${id}`,
  secondhandOrderCurrentTerms: '/api/v2/secondhand/orders/terms',
  secondhandOrderTerms: (id: string) => `/api/v2/secondhand/orders/${id}/terms`,
  secondhandCheckoutQuote: '/api/v2/secondhand/orders/quote',
  createOffer: (listingId: string) => `/api/v2/secondhand/listings/${listingId}/offers`,
  myOffers: '/api/v2/secondhand/offers/mine',
  receivedOffers: '/api/v2/secondhand/offers/received',
  offerAccept: (id: string) => `/api/v2/secondhand/offers/${id}/accept`,
  offerReject: (id: string) => `/api/v2/secondhand/offers/${id}/reject`,
  offerCancel: (id: string) => `/api/v2/secondhand/offers/${id}/cancel`,
  orderTimeline: (id: string) => `/api/v2/secondhand/orders/${id}/timeline`,
  ship: (id: string) => `/api/v2/secondhand/orders/${id}/ship`,
  confirm: (id: string) => `/api/v2/secondhand/orders/${id}/confirm`,
  returnGoods: (id: string) => `/api/v2/secondhand/orders/${id}/return-goods`,
  orderRefund: (id: string) => `/api/v2/secondhand/orders/${id}/refund`,
  orderRefundApprove: (id: string) => `/api/v2/secondhand/orders/${id}/refund/approve`,
  orderRefundReject: (id: string) => `/api/v2/secondhand/orders/${id}/refund/reject`,
  orderRefundWithdraw: (id: string) => `/api/v2/secondhand/orders/${id}/refund/withdraw`,
  orderComplete: (id: string) => `/api/v2/secondhand/orders/${id}/complete`,
  orderCancel: (id: string) => `/api/v2/secondhand/orders/${id}/cancel`,
  secondhandOrderPay: (id: string) => `/api/v2/secondhand/orders/${id}/pay`,
  orderRating: (id: string) => `/api/v2/secondhand/orders/${id}/rating`,
  arbitration: (id: string) => `/api/v2/secondhand/orders/${id}/arbitration`,
  arbitrationEvidence: (id: string, caseId: string) =>
    `/api/v2/secondhand/orders/${id}/arbitration/${caseId}/evidence`,
  pay: (id: string) => `/api/v2/secondhand/orders/${id}/pay`,
  errandOrders: '/api/v2/errand/orders',
  errandCampus: '/api/v2/errand/campus',
  errandQuote: '/api/v2/errand/quote',
  secondhandErrandFee: '/api/v2/errand/secondhand-fee',
  errandOrder: (id: string) => `/api/v2/errand/orders/${id}`,
  errandOrderRating: (id: string) => `/api/v2/errand/orders/${id}/rating`,
  errandOrderUrge: (id: string) => `/api/v2/errand/orders/${id}/urge`,
  riderEarnings: '/api/v2/errand/riders/me/earnings',
  errandRatingSummary: (accountId: string) => `/api/v2/errand/riders/${accountId}/rating-summary`,
  errandOrderPay: (id: string) => `/api/v2/errand/orders/${id}/pay`,
  errandOpenOrders: '/api/v2/errand/orders/open',
  errandSearch: '/api/v2/errand/orders/search',
  errandAccept: (id: string) => `/api/v2/errand/orders/${id}/accept`,
  errandRelease: (id: string) => `/api/v2/errand/orders/${id}/release`,
  errandHandoff: (id: string) => `/api/v2/errand/orders/${id}/handoff`,
  errandHandoffConfirm: (id: string) => `/api/v2/errand/orders/${id}/handoff/confirm`,
  errandHandoffCancel: (id: string) => `/api/v2/errand/orders/${id}/handoff/cancel`,
  errandIncomingHandoffs: '/api/v2/errand/handoffs/incoming',
  // V175 定向邀约：骑手端的"待我回应"列表与"这次不接"。接单仍在 errandAccept。
  errandRiderInvites: '/api/v2/errand/rider-invites',
  errandRiderInviteDecline: (id: string) => `/api/v2/errand/rider-invites/${id}/decline`,
  errandLocation: (id: string) => `/api/v2/errand/orders/${id}/location`,
  errandPickup: (id: string) => `/api/v2/errand/orders/${id}/pickup`,
  errandDeliver: (id: string) => `/api/v2/errand/orders/${id}/deliver`,
  errandReceiptCode: (id: string) => `/api/v2/errand/orders/${id}/receipt-code`,
  errandReceiptCodeRegenerate: (id: string) => `/api/v2/errand/orders/${id}/receipt-code/regenerate`,
  errandContact: (id: string) => `/api/v2/errand/orders/${id}/contact`,
  errandContactEvents: (id: string) => `/api/v2/errand/orders/${id}/contact-events`,
  errandEvidence: (id: string) => `/api/v2/errand/orders/${id}/evidence`,
  errandDispute: (id: string) => `/api/v2/errand/orders/${id}/dispute`,
  errandCancel: (id: string) => `/api/v2/errand/orders/${id}/cancel`,
  riderProfile: '/api/v2/errand/riders/me',
  riderEligibility: '/api/v2/errand/riders/me/eligibility',
  riderTrainingPass: '/api/v2/errand/riders/me/training-pass',
  // 地址簿（V70）：跑腿取送/二手自取的地址选择器事实源
  addresses: '/api/v2/addresses',
  address: (id: string) => `/api/v2/addresses/${id}`,
  addressPin: (id: string) => `/api/v2/addresses/${id}/pin`,
  addressUse: (id: string) => `/api/v2/addresses/${id}/use`,
} as const

// ---------- 二手 ----------

/**
 * 发布资格策略（GET /secondhand/publish-policy）：弹认证引导 / 额度弹窗的唯一依据。
 * 未认证也能取到（canPublish=false + reasonCode=NOT_CERTIFIED），配置读取失败服务端 503，
 * 前端按失败态提示重试而不是放行。
 */
export function getPublishPolicy(options?: RequestOptions): Promise<SecondhandPublishPolicy> {
  return apiClient.get<SecondhandPublishPolicy>(TRADE_PATHS.publishPolicy, undefined, options)
}

/** 会员产品与当前权益（GET /secondhand/membership）。 */
export function getMembership(options?: RequestOptions): Promise<SecondhandMembershipView> {
  return apiClient.get<SecondhandMembershipView>(TRADE_PATHS.membership, undefined, options)
}

/**
 * 购买会员（POST /secondhand/membership/orders，201 返回 PaymentOrder 支付意图）：
 * 是否生效由渠道回调决定，本请求成功不等于已开通；重复回调服务端幂等。
 */
export function purchaseMembership(body: SecondhandMembershipPurchaseRequest,
                                   options?: RequestOptions): Promise<PaymentOrder> {
  return apiClient.post<PaymentOrder>(TRADE_PATHS.membershipOrders, body, options)
}

/**
 * 我的好评率聚合（二手会员页展示；好评数/评价总数）。
 * 与二手信用分是两套事实：好评率来自评价，信用分来自交易完成/仲裁事件。
 */
export function getMyRating(options?: RequestOptions): Promise<UserRatingSummary> {
  return apiClient.get<UserRatingSummary>(TRADE_PATHS.myRating, undefined, options)
}

/** 公开用户好评率（用户主页外显；无评价时 totalCount=0、rating="暂无评价"）。 */
export function getUserRating(userId: string, options?: RequestOptions): Promise<UserRatingSummary> {
  return apiClient.get<UserRatingSummary>(TRADE_PATHS.userRating(userId), undefined, options)
}

/** 到期影响预览（§8.8 提前通知）：只读，不做处理动作。 */
export function getExpiryPreview(options?: RequestOptions): Promise<SecondhandExpiryPreview> {
  return apiClient.get<SecondhandExpiryPreview>(TRADE_PATHS.expiryPreview, undefined, options)
}

/**
 * 校内在售商品列表（服务端按 token 租户过滤本校，只回 ON_SALE 且未软删）。
 * 契约类型是 SecondhandListing（无独立 Listing schema），响应为 SecondhandListingListResponse 游标分页；
 * keyword 按标题子串匹配，category 子串、conditionLevel 精确、价格区间为可选交集筛选，超过 64 字符服务端 400。
 */
export function listListings(query: { cursor?: string; limit?: number; keyword?: string; home?: boolean;
  category?: string; campusId?: string; conditionLevel?: Schemas['SecondhandListing']['conditionLevel'];
  minPriceMinor?: number; maxPriceMinor?: number; sort?: SecondhandSort } = {}): Promise<CursorPage<SecondhandListing>> {
  return apiClient.page<SecondhandListing>(TRADE_PATHS.listings, query as QueryParams,
    query.keyword?.trim() || query.home ? { skipCache: true } : undefined)
}

export function listSecondhandCampuses(): Promise<Schemas['SecondhandCampusDirectory']> {
  return apiClient.get('/api/v2/secondhand/campuses', undefined, { skipCache: true })
}

export function listingsPager(query: { cursor?: string; limit?: number; keyword?: string;
  category?: string; conditionLevel?: Schemas['SecondhandListing']['conditionLevel'];
  minPriceMinor?: number; maxPriceMinor?: number; sort?: SecondhandSort } = {}): CursorPager<SecondhandListing> {
  return apiClient.pager<SecondhandListing>(TRADE_PATHS.listings, query as QueryParams,
    query.keyword?.trim() ? { skipCache: true } : undefined)
}

/**
 * 人工编排在售商品次序（P2-3，V153）：`orderedIds` 是**最终次序**（不是相对移动），
 * 服务端按步长生成 rank；只影响本校 ON_SALE 且未软删的商品，因此 `applied` 可能小于 `requested`。
 * 失败不重试：拖拽是一次性交互，重试会把「用户已经看到的那次失败」变成另一次无声的重排。
 */
export type AdminListingOrderResponse = Schemas['AdminSecondhandListingOrderResponse']

export function adminReorderListings(orderedIds: string[], reason: string,
  options?: RequestOptions): Promise<AdminListingOrderResponse> {
  return apiClient.post<AdminListingOrderResponse>(TRADE_PATHS.adminListingOrder,
    { orderedIds, reason }, { ...options, skipRetry: true })
}

export function listSecondhandOrders(query: { cursor?: string; limit?: number; role?: 'BUYER' | 'SELLER'; state?: Schemas['SecondhandOrderListState'] } = {}): Promise<CursorPage<SecondhandOrder>> {
  return apiClient.page<SecondhandOrder>(TRADE_PATHS.secondhandOrders, query as QueryParams)
}

export function secondhandOrdersPager(query: { cursor?: string; limit?: number; role?: 'BUYER' | 'SELLER'; state?: Schemas['SecondhandOrderListState'] } = {}): CursorPager<SecondhandOrder> {
  return apiClient.pager<SecondhandOrder>(TRADE_PATHS.secondhandOrders, query as QueryParams)
}

export function createListing(body: Schemas['SecondhandListingCreateRequest'], options?: RequestOptions): Promise<SecondhandListing> {
  return apiClient.post<SecondhandListing>(TRADE_PATHS.listings, body, options)
}

export function getListing(listingId: string, options?: RequestOptions): Promise<SecondhandListing> {
  return apiClient.get<SecondhandListing>(TRADE_PATHS.listing(listingId), undefined, options)
}

/**
 * 我发布的商品（GET /secondhand/listings/mine）：卖家身份取自 token，含 REMOVED/SOLD 终态——
 * 卖家管理在售与追溯历史需要全量，不是只有 ON_SALE 的浏览口径。
 */
type MyListingQuery = NonNullable<operations['listMySecondhandListings']['parameters']['query']>
export type MyListingState = NonNullable<MyListingQuery['state']>

export function listMyListings(query: { cursor?: string; limit?: number; state?: MyListingState } = {}): Promise<CursorPage<SecondhandListing>> {
  return apiClient.page<SecondhandListing>(TRADE_PATHS.myListings, query as QueryParams)
}

export function confirmSecondhandListingOnSale(listingId: string): Promise<Schemas['SecondhandSaleConfirmation']> {
  return apiClient.post<Schemas['SecondhandSaleConfirmation']>(TRADE_PATHS.listingConfirmOnSale(listingId))
}

export function markSecondhandListingSoldOffline(listingId: string, listingVersion: number): Promise<Schemas['SecondhandOfflineSale']> {
  const body: Schemas['SecondhandOfflineSaleRequest'] = { listingVersion }
  return apiClient.post<Schemas['SecondhandOfflineSale']>(TRADE_PATHS.listingSoldOffline(listingId), body)
}

/** 卖家下架自己的商品。重复下架返回 409。 */
export function removeSecondhandListing(listingId: string, options?: RequestOptions): Promise<SecondhandListing> {
  return apiClient.post<SecondhandListing>(TRADE_PATHS.listingRemove(listingId), undefined,
    { skipRetry: true, ...options })
}

// P2-4：REMOVED 商品重新上架（POST /{id}/relist）——与下架相反，复活为 ON_SALE。
export function relistSecondhandListing(listingId: string, consentToPublicIdentity = false,
                                        options?: RequestOptions,
                                        revision?: Omit<Schemas['SecondhandListingRelistRequest'], 'consentToPublicIdentity'>,
): Promise<SecondhandListing> {
  const body = consentToPublicIdentity ? { ...revision, consentToPublicIdentity: true as const } : revision
  return apiClient.post<SecondhandListing>(TRADE_PATHS.listingRelist(listingId), body,
    { skipRetry: true, ...options })
}

// P2-4：删除商品（DELETE /{id}）——与 remove（下架到 REMOVED）不同，删除后从我的列表彻底消失。
export function deleteSecondhandListing(listingId: string, options?: RequestOptions): Promise<void> {
  return apiClient.del(TRADE_PATHS.listing(listingId), { skipRetry: true, ...options })
}

// P2-6：「我想要」——生成/复用与卖家的一对一私聊并绑定商品卡片，返回会话 id 供前端跳进聊天。
export function inquireSellerListing(listingId: string, options?: RequestOptions): Promise<WantChatResponse> {
  return apiClient.post<WantChatResponse>(TRADE_PATHS.listingInquire(listingId), undefined,
    { skipRetry: true, ...options })
}

// P2-1：卖家关注状态查询；关注/取关同一路径幂等（POST→已关注、DELETE→未关注）。
export function getSellerFollowState(sellerId: string): Promise<SellerFollowState> {
  return apiClient.get<SellerFollowState>(TRADE_PATHS.sellerFollow(sellerId))
}
export function followSeller(sellerId: string): Promise<SellerFollowState> {
  return apiClient.post<SellerFollowState>(TRADE_PATHS.sellerFollow(sellerId))
}
export function unfollowSeller(sellerId: string): Promise<SellerFollowState> {
  return apiClient.del<SellerFollowState>(TRADE_PATHS.sellerFollow(sellerId))
}
export function listFollowedSellers(query: { cursor?: string; limit?: number } = {}): Promise<CursorPage<FollowedSellerList['items'][number]>> {
  return apiClient.page<FollowedSellerList['items'][number]>(TRADE_PATHS.followedSellers, query as QueryParams)
}

// P2-2：浏览足迹（按 lastAt 倒序）+ 一键清空 + 单条删除（2026-11-15 补齐）。
export function listBrowseHistory(query: { cursor?: string; limit?: number } = {}): Promise<CursorPage<BrowseHistoryList['items'][number]>> {
  return apiClient.page<BrowseHistoryList['items'][number]>(TRADE_PATHS.browseHistory, query as QueryParams)
}
export function clearBrowseHistory(): Promise<void> {
  return apiClient.del(TRADE_PATHS.browseHistory)
}
/** 删除单条足迹（幂等：行不存在同样 204）。写动作不允许静默重试换新 key。 */
export function deleteBrowseHistoryItem(listingId: string, options?: RequestOptions): Promise<void> {
  return apiClient.del(TRADE_PATHS.browseHistoryItem(listingId), { skipRetry: true, ...options })
}

// P2-5：发布页动态类目/成色（只回 enabled=1；失败由调用方降级本地枚举）。
export function listPublicCategories(): Promise<CatalogList> {
  return apiClient.get<CatalogList>(TRADE_PATHS.categories)
}
export function listPublicConditions(): Promise<CatalogList> {
  return apiClient.get<CatalogList>(TRADE_PATHS.conditions)
}

export function getSecondhandCategoryDisclosureTemplates(
  options?: RequestOptions,
): Promise<SecondhandPublicCategoryDisclosureTemplates> {
  return apiClient.get<SecondhandPublicCategoryDisclosureTemplates>(
    TRADE_PATHS.categoryDisclosureTemplates, undefined, options,
  )
}

export function createSecondhandOrder(body: Schemas['SecondhandOrderCreateRequest'], options?: RequestOptions): Promise<SecondhandOrder> {
  // 下单是资金相关写操作：不允许静默重试换新 key，失败即反馈给用户
  return apiClient.post<SecondhandOrder>(TRADE_PATHS.secondhandOrders, body, { skipRetry: true, ...options })
}

/**
 * 买家为 AWAITING_PAYMENT 订单创建支付意图（POST /secondhand/orders/{id}/pay，契约 201 = PaymentOrder）。
 * 支付渠道未装配时服务端 503 CAPABILITY_NOT_CONFIGURED（fail-closed，绝不伪装成功）；
 * Idempotency-Key 必填且不允许静默重试换新 key——重复发起由服务端按 key 去重。
 */
export function paySecondhandOrder(orderId: string, options?: RequestOptions): Promise<PaymentOrder> {
  return apiClient.post<PaymentOrder>(TRADE_PATHS.secondhandOrderPay(orderId), undefined, { skipRetry: true, ...options })
}

export function getSecondhandOrder(orderId: string, options?: RequestOptions): Promise<SecondhandOrder> {
  return apiClient.get<SecondhandOrder>(TRADE_PATHS.secondhandOrder(orderId), undefined, options)
}

export function getSecondhandCheckoutQuote(listingId: string, offerId?: string): Promise<Schemas['SecondhandCheckoutQuote']> {
  return apiClient.get<Schemas['SecondhandCheckoutQuote']>(TRADE_PATHS.secondhandCheckoutQuote,
    { listingId, offerId }, { skipCache: true })
}

export type SecondhandRestockSubscription = Schemas['SecondhandRestockSubscription']

export function getSecondhandRestockSubscription(listingId: string): Promise<SecondhandRestockSubscription> {
  return apiClient.get<SecondhandRestockSubscription>(
    TRADE_PATHS.listingRestockSubscription(encodeURIComponent(listingId)), undefined, { skipCache: true })
}

export function setSecondhandRestockSubscription(listingId: string, subscribed: boolean): Promise<SecondhandRestockSubscription> {
  return apiClient.put<SecondhandRestockSubscription>(
    TRADE_PATHS.listingRestockSubscription(encodeURIComponent(listingId)), { subscribed })
}

export type SecondhandPriceDropSubscription = Schemas['SecondhandPriceDropSubscription']

export function getSecondhandPriceDropSubscription(listingId: string): Promise<SecondhandPriceDropSubscription> {
  return apiClient.get<SecondhandPriceDropSubscription>(
    TRADE_PATHS.listingPriceDropSubscription(encodeURIComponent(listingId)), undefined, { skipCache: true })
}

export function setSecondhandPriceDropSubscription(listingId: string, subscribed: boolean): Promise<SecondhandPriceDropSubscription> {
  return apiClient.put<SecondhandPriceDropSubscription>(
    TRADE_PATHS.listingPriceDropSubscription(encodeURIComponent(listingId)), { subscribed })
}

export function getCurrentSecondhandOrderTerms(): Promise<Schemas['SecondhandOrderTermsResponse']> {
  return apiClient.get<Schemas['SecondhandOrderTermsResponse']>(TRADE_PATHS.secondhandOrderCurrentTerms,
    undefined, { skipCache: true })
}

export function getSecondhandOrderTerms(orderId: string): Promise<Schemas['SecondhandOrderTermsResponse']> {
  return apiClient.get<Schemas['SecondhandOrderTermsResponse']>(TRADE_PATHS.secondhandOrderTerms(orderId),
    undefined, { skipCache: true })
}

// ------------------------------------------------------------------ 二手议价（V131）

export function createSecondhandOffer(listingId: string, body: SecondhandOfferCreateRequest,
                                      options?: RequestOptions): Promise<SecondhandOffer> {
  return apiClient.post<SecondhandOffer>(TRADE_PATHS.createOffer(listingId), body,
    { skipRetry: true, ...options })
}

export function listMySecondhandOffers(query: { state?: SecondhandOfferState; cursor?: string; limit?: number; listingId?: string } = {}): Promise<CursorPage<SecondhandOffer>> {
  return apiClient.page<SecondhandOffer>(TRADE_PATHS.myOffers, query as QueryParams,
    query.listingId ? { skipCache: true } : undefined)
}

export function listReceivedSecondhandOffers(query: { state?: SecondhandOfferState; cursor?: string; limit?: number } = {}): Promise<CursorPage<SecondhandOffer>> {
  return apiClient.page<SecondhandOffer>(TRADE_PATHS.receivedOffers, query as QueryParams)
}

export function acceptSecondhandOffer(offerId: string, options?: RequestOptions): Promise<SecondhandOffer> {
  return apiClient.post<SecondhandOffer>(TRADE_PATHS.offerAccept(offerId), undefined,
    { skipRetry: true, ...options })
}

export function rejectSecondhandOffer(offerId: string, options?: RequestOptions): Promise<SecondhandOffer> {
  return apiClient.post<SecondhandOffer>(TRADE_PATHS.offerReject(offerId), undefined,
    { skipRetry: true, ...options })
}

export function cancelSecondhandOffer(offerId: string, options?: RequestOptions): Promise<SecondhandOffer> {
  return apiClient.post<SecondhandOffer>(TRADE_PATHS.offerCancel(offerId), undefined,
    { skipRetry: true, ...options })
}

/** 订单状态轨迹（M3）：有界清单，按发生顺序返回；当事人/同校管理角色可见。 */
export function getSecondhandOrderTimeline(orderId: string,
                                           options?: RequestOptions): Promise<SecondhandOrderTimelineResponse> {
  return apiClient.get<SecondhandOrderTimelineResponse>(TRADE_PATHS.orderTimeline(orderId), undefined, options)
}

export function rateSecondhandOrder(orderId: string, body: SecondhandTransactionRatingRequest, options?: RequestOptions): Promise<SecondhandTransactionRating> {
  return apiClient.post<SecondhandTransactionRating>(TRADE_PATHS.orderRating(orderId), body, { skipRetry: true, ...options })
}

export function listSecondhandOrderRatings(orderId: string, options?: RequestOptions): Promise<SecondhandTransactionRating[]> {
  return apiClient.get<SecondhandTransactionRating[]>(TRADE_PATHS.orderRating(orderId), undefined, options)
}

export function shipSecondhandOrder(orderId: string, body: Schemas['SecondhandShipRequest'], options?: RequestOptions): Promise<SecondhandOrder> {
  return apiClient.post<SecondhandOrder>(TRADE_PATHS.ship(orderId), body, options)
}

export function confirmSecondhandOrder(orderId: string, options?: RequestOptions): Promise<SecondhandOrder> {
  return apiClient.post<SecondhandOrder>(TRADE_PATHS.confirm(orderId), undefined, options)
}

export function requestSecondhandRefund(orderId: string, body: Schemas['SecondhandRefundRequest'], options?: RequestOptions): Promise<SecondhandOrder> {
  return apiClient.post<SecondhandOrder>(TRADE_PATHS.orderRefund(orderId), body, { skipRetry: true, ...options })
}

/** 卖家同意买家退款（POST /secondhand/orders/{id}/refund/approve）：工单/金额由服务端聚合事实给出。 */
export function approveSecondhandRefund(orderId: string, body: Schemas['SecondhandRefundApproveRequest'] = {},
                                        options?: RequestOptions): Promise<SecondhandOrder> {
  return apiClient.post<SecondhandOrder>(TRADE_PATHS.orderRefundApprove(orderId), body,
      { skipRetry: true, ...options })
}

/**
 * 卖家拒绝退款申请（POST /secondhand/orders/{id}/refund/reject）：理由必填，订单回到待发货。
 * 状态迁移型幂等：重复请求在订单已回到 PAID 后服务端 409，不伪装成功。
 */
export function rejectSecondhandRefund(orderId: string, body: Schemas['SecondhandRefundRejectRequest'],
                                       options?: RequestOptions): Promise<SecondhandOrder> {
  return apiClient.post<SecondhandOrder>(TRADE_PATHS.orderRefundReject(orderId), body,
      { skipRetry: true, ...options })
}

/** 买家撤销退款申请（POST /secondhand/orders/{id}/refund/withdraw）：回到待发货，不产生退款命令。 */
export function withdrawSecondhandRefund(orderId: string, options?: RequestOptions): Promise<SecondhandOrder> {
  return apiClient.post<SecondhandOrder>(TRADE_PATHS.orderRefundWithdraw(orderId), undefined,
      { skipRetry: true, ...options })
}

export function completeSecondhandOrder(orderId: string, options?: RequestOptions): Promise<SecondhandOrder> {
  return apiClient.post<SecondhandOrder>(TRADE_PATHS.orderComplete(orderId), undefined, options)
}

/**
 * 买家取消未支付订单（POST /secondhand/orders/{id}/cancel）：仅限本人 + 未支付，
 * 取消即关闭并立即释放库存预占；已支付订单服务端 409（退出路径是退款），不产生退款工单。
 */
export function cancelSecondhandOrder(orderId: string, options?: RequestOptions): Promise<SecondhandOrder> {
  return apiClient.post<SecondhandOrder>(TRADE_PATHS.orderCancel(orderId), undefined, options)
}

/**
 * 卖家登记退货（POST /secondhand/orders/{id}/return-goods）：无请求体。
 *
 * 这是**裁决全额退款在生产里的唯一放行条件**——领域要求货先回到卖家手里才退全款，
 * 而把发货轴推到 RETURNED 的只有这一步。此前契约与实现都没有这一格，管理员点"执行裁决"
 * 只会反复拿到 409 且无处补救，整条全额退款分支是死路（第十九轮补的面）。
 *
 * 只有卖家本人可调用（买家/第三人 403）；未发货或已终态订单 409。
 * 幂等语义：**状态迁移型**——重放返回 409，不返回首次结果。
 */
export function returnSecondhandGoods(orderId: string, options?: RequestOptions): Promise<SecondhandOrder> {
  return apiClient.post<SecondhandOrder>(TRADE_PATHS.returnGoods(orderId), undefined, options)
}

export function openSecondhandArbitration(orderId: string, body: Schemas['ArbitrationRequest'], options?: RequestOptions): Promise<SecondhandOrder> {
  return apiClient.post<SecondhandOrder>(TRADE_PATHS.arbitration(orderId), body, options)
}

/**
 * 提交仲裁证据（POST /secondhand/orders/{id}/arbitration/{caseId}/evidence，201）。
 *
 * 案号取自订单视图的 `arbitrationCaseId`：立案之后才有，缺省即"无可举证"（入口随之不出现）。
 * 语义是**命令型**——每提交一次就是新增一条证据行，同一 Idempotency-Key 重放返回首次结果；
 * 举证窗口随案卷 `evidenceClosed` 收敛，窗口关闭后一律 409（前端如实播报，不假装已收下）。
 * 只有本案当事人可提交：第三方 403、案号不属于本单 404。
 */
export function submitSecondhandArbitrationEvidence(orderId: string, caseId: string,
    body: ArbitrationEvidenceRequest, options?: RequestOptions): Promise<SecondhandOrder> {
  return apiClient.post<SecondhandOrder>(TRADE_PATHS.arbitrationEvidence(orderId, caseId), body, options)
}

// ---------- 二手互动层（#1 想要 / #2 编辑降价 / #4 卖家概览 / #6 留言 / #3 橱窗） ----------

/**
 * 卖家编辑在售商品（PATCH /secondhand/listings/{id}）：仅 ON_SALE、仅本人；
 * 编辑不伪装成功——400/403/409 直接反馈。开启审核的租户编辑后回 REVIEWING（契约语义）。
 */
export function updateListing(listingId: string, body: SecondhandListingUpdateRequest, options?: RequestOptions): Promise<SecondhandListing> {
  return apiClient.patch<SecondhandListing>(TRADE_PATHS.listing(listingId), body, { skipRetry: true, ...options })
}

/** 查询当前用户对某商品的"想要"状态（含公开计数）。 */
export function getWantState(listingId: string, options?: RequestOptions): Promise<SecondhandWantState> {
  return apiClient.get<SecondhandWantState>(TRADE_PATHS.listingWant(listingId), undefined, options)
}

/**
 * 想要（POST）：重复想要幂等返回当前状态；对自己的商品 403、非在售 409。
 * 写动作不允许静默重试换新 key。
 */
export function wantListing(listingId: string, options?: RequestOptions): Promise<SecondhandWantState> {
  return apiClient.post<SecondhandWantState>(TRADE_PATHS.listingWant(listingId), undefined, { skipRetry: true, ...options })
}

/** 取消想要（DELETE，幂等）：未想要时取消同样 200 返回当前状态，前端 Toggle 无需先查后删。 */
export function unwantListing(listingId: string, options?: RequestOptions): Promise<SecondhandWantState> {
  return apiClient.del<SecondhandWantState>(TRADE_PATHS.listingWant(listingId), { skipRetry: true, ...options })
}

/**
 * 举报商品（POST /secondhand/listings/{id}/reports，契约 ReportCreateRequest/ReportReceipt）：
 * 与帖子/评论举报同表理由词表；已下架/跨校/不存在的商品服务端 404，弱网重试由幂等键去重。
 */
export function reportListing(listingId: string, body: Schemas['ReportCreateRequest'], options?: RequestOptions): Promise<Schemas['ReportReceipt']> {
  return apiClient.post<Schemas['ReportReceipt']>(TRADE_PATHS.listingReport(listingId), body, options)
}

export type SecondhandListingAppeal = Schemas['SecondhandListingAppeal']

export function getMySecondhandListingAppeal(listingId: string, options?: RequestOptions): Promise<SecondhandListingAppeal> {
  return apiClient.get<SecondhandListingAppeal>(
    `/api/v2/secondhand/listings/${encodeURIComponent(listingId)}/appeal`, undefined, { ...options, skipCache: true },
  )
}

export function submitSecondhandListingAppeal(
  listingId: string,
  body: Schemas['SecondhandListingAppealSubmitRequest'],
  options?: RequestOptions,
): Promise<SecondhandListingAppeal> {
  return apiClient.post<SecondhandListingAppeal>(
    `/api/v2/secondhand/listings/${encodeURIComponent(listingId)}/appeal`, body,
    { ...options, skipRetry: true, idempotencyKey: options?.idempotencyKey ?? generateIdempotencyKey() },
  )
}

/** 商品留言列表（游标分页；按 ID 升序 = 时间正序旧→新，与服务端仓储端口口径一致）。 */
export function listListingComments(listingId: string, query: { cursor?: string; limit?: number } = {}): Promise<CursorPage<SecondhandListingComment>> {
  return apiClient.page<SecondhandListingComment>(TRADE_PATHS.listingComments(listingId), query as QueryParams)
}

/** 本人仍发布的历史匿名商品留言；新匿名留言已禁用，只能查看并按需删除旧记录。 */
export function listMyLegacyAnonymousComments(query: { cursor?: string; limit?: number } = {}): Promise<CursorPage<SecondhandListingComment>> {
  return apiClient.page<SecondhandListingComment>(TRADE_PATHS.myLegacyAnonymousComments, query as QueryParams)
}

/** 发表商品留言（仅 ON_SALE；卖家可答自己商品的留言）。 */
export function createListingComment(listingId: string, body: SecondhandListingCommentCreateRequest, options?: RequestOptions): Promise<SecondhandListingComment> {
  return apiClient.post<SecondhandListingComment>(TRADE_PATHS.listingComments(listingId), body, { skipRetry: true, ...options })
}

/** 删除自己的商品留言（软删；重复删除 204 幂等）。 */
export function deleteListingComment(commentId: string, options?: RequestOptions): Promise<void> {
  return apiClient.del<void>(TRADE_PATHS.listingComment(commentId), { skipRetry: true, ...options })
}

/** 卖家完成卖单数（公开口径）。 */
export function getSellerSummary(sellerUserId: string, options?: RequestOptions): Promise<SecondhandSellerSummary> {
  return apiClient.get<SecondhandSellerSummary>(TRADE_PATHS.sellerSummary(sellerUserId), undefined, options)
}

/** 用户主页在售商品橱窗（公开口径：只回该用户本校 ON_SALE 且非匿名商品）。 */
export function listUserListings(userId: string, query: { cursor?: string; limit?: number } = {}): Promise<CursorPage<SecondhandListing>> {
  return apiClient.page<SecondhandListing>(TRADE_PATHS.userListings(userId), query as QueryParams)
}

// ---------- 跑腿（V4 履约契约） ----------

export function errandOrdersPager(query: { cursor?: string; limit?: number; role?: 'PUBLISHER' | 'RIDER'; state?: Schemas['ErrandOrderState'] } = {}): CursorPager<ErrandOrder> {
  return apiClient.pager<ErrandOrder>(TRADE_PATHS.errandOrders, query as QueryParams)
}

export function listErrandOrders(query: { cursor?: string; limit?: number; role?: 'PUBLISHER' | 'RIDER'; state?: Schemas['ErrandOrderState'] } = {}): Promise<CursorPage<ErrandOrder>> {
  return apiClient.page<ErrandOrder>(TRADE_PATHS.errandOrders, query as QueryParams)
}

/**
 * 骑手接单广场（GET /errand/orders/open）：本校 state=PAID（已支付且尚无骑手）的待接单池，
 * 游标分页，items 复用 ErrandOrder 视图；任何登录用户可读，接单资格在 accept 时裁决。
 * 视图不含收件人联系字段（订单聚合未落 contactPhone 事实）。
 */
export function listOpenErrandOrders(query: { cursor?: string; limit?: number } = {}): Promise<CursorPage<ErrandOrder>> {
  return apiClient.page<ErrandOrder>(TRADE_PATHS.errandOpenOrders, query as QueryParams)
}

export function openErrandOrdersPager(query: { cursor?: string; limit?: number } = {}): CursorPager<ErrandOrder> {
  return apiClient.pager<ErrandOrder>(TRADE_PATHS.errandOpenOrders, query as QueryParams)
}

/**
 * 跑腿任务关键词搜索（GET /errand/orders/search?q=）：本校"可接单+进行中"任务池的模糊搜索，
 * q 对取货点与物品描述做大小写不敏感 LIKE；游标分页，视图同接单广场（不含联系字段）。
 */
export function searchErrandOrders(query: { q: string; cursor?: string; limit?: number }): Promise<CursorPage<ErrandOrder>> {
  return apiClient.page<ErrandOrder>(TRADE_PATHS.errandSearch, query as QueryParams)
}

/**
 * 悬赏建议价（GET /errand/quote，V100）：发布页参考价引导。结果已夹在本校费用区间内，
 * 仅展示不代填——悬赏自主定价不破坏；未发布策略时服务端 503，调用方静默隐藏引导位。
 */
export function getErrandQuote(distanceMeters: number, options?: RequestOptions): Promise<ErrandQuoteView> {
  return apiClient.get<ErrandQuoteView>(TRADE_PATHS.errandQuote, { distanceMeters } as QueryParams,
    { skipCache: true, ...options })
}


/**
 * 二手闲置智能估算运费（GET /errand/secondhand-fee，V164）：发布商品时按后台价目表投影"这一趟多少钱"。
 * 卖家只需要选"包邮（我承担）/ 买家承担"，价格不手填。超重/未开启都是 200 + priceable=false，
 * 页面照着显示"超出可服务重量、联系客服人工报价"，不要当错误处理；priceable=false 时 feeMinor 缺席。
 */
export function getSecondhandErrandFee(weightGrams?: number,
                                       options?: RequestOptions): Promise<SecondhandErrandFeeEstimate> {
  const query = weightGrams === undefined ? undefined : ({ weightGrams } as QueryParams)
  return apiClient.get<SecondhandErrandFeeEstimate>(TRADE_PATHS.secondhandErrandFee, query,
    { skipCache: true, ...options })
}
/**
 * 本校跑腿校区事实（GET /errand/campus，M2-2）：校区 ID 由服务端按租户派生，
 * 发单页只用于显示校区名；发单请求省略 campusId 由服务端回填。
 */
export function getErrandCampus(options?: RequestOptions): Promise<Schemas['ErrandCampusView']> {
  return apiClient.get<Schemas['ErrandCampusView']>(TRADE_PATHS.errandCampus, undefined, options)
}

/**
 * 提交订单双向评价（P0-1）：完结后 7 天内、一人一单一次；重复/越窗 409。
 * 星级 1-5 + 词表标签 + 可选文字（服务端过敏感词）。
 */
export function submitErrandRating(orderId: string, body: ErrandRatingSubmitRequest,
                                   options?: RequestOptions): Promise<ErrandRatingSideView> {
  return apiClient.post<ErrandRatingSideView>(TRADE_PATHS.errandOrderRating(orderId), body,
    { skipRetry: true, ...options })
}

/** 参与方读订单评价：mine 恒可见，counterpart 受互不可见策略（hidden 时缺席）。 */
export function getErrandOrderRating(orderId: string,
                                     options?: RequestOptions): Promise<ErrandRatingOrderView> {
  return apiClient.get<ErrandRatingOrderView>(TRADE_PATHS.errandOrderRating(orderId), undefined,
    { skipCache: true, ...options })
}

/** 评价聚合分（条数 + 平均星级万分比）：抢单广场展示与排序数据源。 */
export function getErrandRatingSummary(accountId: string,
                                       options?: RequestOptions): Promise<ErrandRatingSummary> {
  return apiClient.get<ErrandRatingSummary>(TRADE_PATHS.errandRatingSummary(accountId), undefined,
    { skipCache: true, ...options })
}

/**
 * 催单（P1）：发单人对履约中订单催骑手加快。调用方可传入持久化幂等键恢复未知结果；
 * 服务端对同键回放首次成功回执，冷却仍按本校配置及订单 CAS 裁决。
 */
export function urgeErrandOrder(orderId: string, options?: RequestOptions): Promise<ErrandUrgeView> {
  return apiClient.post<ErrandUrgeView>(TRADE_PATHS.errandOrderUrge(orderId), undefined,
    { skipRetry: true, ...options })
}

/**
 * 骑手收益看板（P1）：今日/近7天/近30天的完结单量与收入合计（结算口径，未结算单计 0）。
 * 本人视角；无骑手档案回零值桶。
 */
export function getMyRiderEarnings(options?: RequestOptions): Promise<ErrandRiderEarningsView> {
  return apiClient.get<ErrandRiderEarningsView>(TRADE_PATHS.riderEarnings, undefined,
    { skipCache: true, ...options })
}

/** 单订单聚合视图（GET /errand/orders/{id}）：参与方与管理员可读，非参与方 403、不存在 404。 */
export function getErrandOrder(orderId: string, options?: RequestOptions): Promise<ErrandOrder> {
  return apiClient.get<ErrandOrder>(TRADE_PATHS.errandOrder(orderId), undefined, options)
}

/**
 * 发布跑腿单（POST /errand/orders，契约 201 = UNPAID 待支付）。
 * 币种锁 CNY（feeAmountMinor 为分且必须为正）；履约策略快照/租户/发布者全部服务端裁决，
 * 本校未发布履约策略时 503 CAPABILITY_NOT_CONFIGURED（fail-closed，如实向用户呈现）。
 * Idempotency-Key 必填且不允许静默重试换新 key：同一键重放返回同一订单。
 */
export function createErrandOrder(body: Schemas['ErrandOrderCreateRequest'], options?: RequestOptions): Promise<ErrandOrder> {
  return apiClient.post<ErrandOrder>(TRADE_PATHS.errandOrders, body, { skipRetry: true, ...options })
}

/**
 * 发布者为 UNPAID 跑腿单发起支付（POST /errand/orders/{id}/pay，契约 201 = PaymentOrder）。
 * 与二手同口径：渠道未装配时服务端 503 CAPABILITY_NOT_CONFIGURED（fail-closed，如实呈现）；
 * Idempotency-Key 必填且不允许静默重试换新键——同一键重放返回首次支付单。
 */
export function payErrandOrder(orderId: string, options?: RequestOptions): Promise<Schemas['PaymentOrder']> {
  return apiClient.post<Schemas['PaymentOrder']>(TRADE_PATHS.errandOrderPay(orderId), undefined,
    { skipRetry: true, ...options })
}

export type ErrandAcceptInput = {
  orderId: string
  consentVersion: number
  consentTextVersion: string
  latitude: number
  longitude: number
  accuracyMeters: number
  capturedAt: string
}

/**
 * 骑手接单（POST /errand/orders/{id}/accept）：V4 起必须随请求携带定位同意
 * （consentVersion + consentTextVersion，同意事实与接单同事务落库）与首个有效定位点，
 * 缺 body / 缺同意 422（ERRAND_LOCATION_CONSENT_REQUIRED、ERRAND_LOCATION_FIRST_POINT_REQUIRED）。
 * 并发抢单由服务端 CAS 裁决 409（ERRAND_ALREADY_TAKEN）；不允许静默重试换新 key。
 */
export function acceptErrandOrder(payload: ErrandAcceptInput, options?: RequestOptions): Promise<ErrandOrder> {
  const { orderId, ...body } = payload
  return apiClient.post<ErrandOrder>(TRADE_PATHS.errandAccept(orderId), body satisfies Schemas['ErrandAcceptRequest'],
    { skipRetry: true, ...options })
}

/**
 * 骑手放弃接单（POST /errand/orders/{id}/release）：误接之后的出口——订单从 ACCEPTED 退回 PAID
 * 接单广场，`riderId` 置空、发布者不需要重新下单付款、**不产生任何资金流水**（要退款得走管理员的
 * 取消/违约回退）。只有接单骑手本人可执行（管理员 403），只在 ACCEPTED 可执行（已取货 409：
 * 货在骑手手上，放回池子会让同一单被两位骑手同时持有，那一程走中转交接）。本单定位轨迹整行作废。
 * `note` 只让审计行更可读，不影响成立与否。不允许静默重试换新 key。
 */
export function releaseErrandOrder(orderId: string, body: Schemas['OrderReleaseRequest'], options?: RequestOptions): Promise<ErrandOrder> {
  return apiClient.post<ErrandOrder>(TRADE_PATHS.errandRelease(orderId), body, { skipRetry: true, ...options })
}

/** 中转交接视图（6.1）：发起即发起方确认，承接方 confirm 后才换人。 */
export type ErrandHandoff = Schemas['ErrandHandoffView']

/** 读取订单当前进行中的交接（参与方含被指定承接人；无 OPEN 行 404）。 */
export function getErrandHandoff(orderId: string, options?: RequestOptions): Promise<ErrandHandoff> {
  return apiClient.get<ErrandHandoff>(TRADE_PATHS.errandHandoff(orderId), undefined, options)
}

/** 发起中转交接（当前承接骑手 → toRider）：同键重放返回首次结果，已有 OPEN 409。 */
export function offerErrandHandoff(orderId: string, toRider: string,
                                   options?: RequestOptions): Promise<ErrandHandoff> {
  return apiClient.post<ErrandHandoff>(TRADE_PATHS.errandHandoff(orderId),
    { toRider } satisfies Schemas['ErrandHandoffOfferRequest'], { skipRetry: true, ...options })
}

/** 承接骑手确认交接（token 身份必须等于 toRider）。 */
export type ErrandHandoffLocationConsentInput = Omit<ErrandAcceptInput, 'orderId'>

export function confirmErrandHandoff(orderId: string, consent: ErrandHandoffLocationConsentInput,
                                     options?: RequestOptions): Promise<ErrandHandoff> {
  return apiClient.post<ErrandHandoff>(TRADE_PATHS.errandHandoffConfirm(orderId),
    consent satisfies Schemas['ErrandAcceptRequest'],
    { skipRetry: true, ...options })
}

/** 发起骑手撤回交接（只有 fromRider 可撤回）。 */
export function cancelErrandHandoff(orderId: string, options?: RequestOptions): Promise<ErrandHandoff> {
  return apiClient.post<ErrandHandoff>(TRADE_PATHS.errandHandoffCancel(orderId), undefined,
    { skipRetry: true, ...options })
}

/** 给我的交接要约（仅 OFFERED，按发起时间升序）：承接人的发现入口。 */
export function listIncomingErrandHandoffs(options?: RequestOptions): Promise<ErrandHandoff[]> {
  return apiClient.get<Schemas['ErrandIncomingHandoffList']>(TRADE_PATHS.errandIncomingHandoffs, undefined,
    options).then((page) => page.items)
}

export type ErrandLocationReportInput = {
  orderId: string
  latitude: number
  longitude: number
  accuracyMeters: number
  capturedAt: string
  providerEventId: string
  networkUnavailable?: boolean
}

/**
 * 履约期定位上报（POST /errand/orders/{id}/location）：providerEventId 是请求体幂等键，
 * 同一事件重放返回当前轨迹、不追加第二个点；响应如实携带轨迹状态（含异常值，不得静默吞掉）。
 */
export function reportErrandLocation(payload: ErrandLocationReportInput, options?: RequestOptions): Promise<Schemas['ErrandLocationReportResponse']> {
  const { orderId, ...body } = payload
  return apiClient.post<Schemas['ErrandLocationReportResponse']>(TRADE_PATHS.errandLocation(orderId),
    body satisfies Schemas['ErrandLocationReportRequest'], { skipRetry: true, ...options })
}

/**
 * 发布者只读查看骑手位置摘要（GET /errand/orders/{id}/location）：坐标已按展示精度取整（约 110m 网格），
 * 精确坐标不下发；骑手未同意定位时 consented=false 且坐标缺席。仅参与方/管理员可读（非参与方 403）。
 * 用于发布者在订单详情看到"骑手当前位置 + 最近更新时间"，不要求幂等键。
 */
export function getErrandLocation(orderId: string, options?: RequestOptions): Promise<Schemas['ErrandLocationSummary']> {
  return apiClient.get<Schemas['ErrandLocationSummary']>(TRADE_PATHS.errandLocation(orderId), undefined, options)
}

export type ErrandStageEvidenceInput = {
  orderId: string
  mediaIds: string[]
  capturedAt?: string
  note?: string
}

/** 取货/送达共用的阶段证据快照：mediaIds 为空数组时整体省略 evidence 字段（策略 OPTIONAL 才允许成功）。 */
function errandStageEvidenceBody(payload: Omit<ErrandStageEvidenceInput, 'orderId'>): Schemas['ErrandStageEvidenceRequest'] {
  const { mediaIds, capturedAt, note } = payload
  return {
    ...(mediaIds.length > 0 ? { evidence: { mediaIds, ...(capturedAt ? { capturedAt } : {}) } } : {}),
    ...(note ? { note } : {}),
  }
}

/**
 * 骑手取货（POST /errand/orders/{id}/pickup）：V4 起不再提交 pickupCode，改提交统一阶段证据快照；
 * 证据是否必交由订单快照策略裁决（REQUIRED 缺证据 422 ERRAND_EVIDENCE_POLICY_VIOLATED）。
 */
export function pickupErrandOrder(payload: ErrandStageEvidenceInput, options?: RequestOptions): Promise<ErrandOrder> {
  const { orderId, ...rest } = payload
  return apiClient.post<ErrandOrder>(TRADE_PATHS.errandPickup(orderId), errandStageEvidenceBody(rest),
    { skipRetry: true, ...options })
}

/**
 * 骑手送达（POST /errand/orders/{id}/deliver）：送达成功订单进入 DELIVERED_AWAITING_CONFIRMATION
 * （生成收货码、停止实时定位采集、计算自动完结截止 autoCompleteDeadlineAt）。
 */
export function deliverErrandOrder(payload: ErrandStageEvidenceInput, options?: RequestOptions): Promise<ErrandOrder> {
  const { orderId, ...rest } = payload
  return apiClient.post<ErrandOrder>(TRADE_PATHS.errandDeliver(orderId), errandStageEvidenceBody(rest),
    { skipRetry: true, ...options })
}

export type ErrandReceiptCodeInput = { orderId: string; code: string }

/**
 * 骑手提交四位收货码（POST /errand/orders/{id}/receipt-code）：V4 起取代已删除的 /complete，
 * 成功即 COMPLETED_MANUAL。码值正确性只在服务端裁决：错误 422（ERRAND_RECEIPT_CODE_INVALID）、
 * 连续失败锁定 429（ERRAND_RECEIPT_CODE_LOCKED），客户端不做任何本地码校验放行。
 */
export function submitErrandReceiptCode(payload: ErrandReceiptCodeInput, options?: RequestOptions): Promise<ErrandOrder> {
  const { orderId, code } = payload
  return apiClient.post<ErrandOrder>(TRADE_PATHS.errandReceiptCode(orderId), { code } satisfies Schemas['ErrandReceiptCodeRequest'],
    { skipRetry: true, ...options })
}

export type ErrandDisputeInput = { orderId: string; category: string; description: string }

/**
 * 用户异议（POST /errand/orders/{id}/dispute）：待确认期提交 → DISPUTED（阻断自动完结）；
 * 完成态提交 → POST_COMPLETION_DISPUTE（售后期争议，不改写完成事实）。已有打开异议 409。
 */
export function openErrandDispute(payload: ErrandDisputeInput, options?: RequestOptions): Promise<ErrandOrder> {
  const { orderId, ...body } = payload
  return apiClient.post<ErrandOrder>(TRADE_PATHS.errandDispute(orderId), body satisfies Schemas['ErrandDisputeRequest'],
    { skipRetry: true, ...options })
}

// ---------- 跑腿（V4 第二批：联系窗口 / 证据墙 / 收货码重签） ----------

/**
 * 读取订单联系方式视图（GET /errand/orders/{id}/contact，只读无副作用）。
 * phone 缺席 = 当前不可见（窗口未开/已关闭/事实缺失）；masked=true 是服务端脱敏口径，
 * 前端不得二次拼接或尝试还原；hidden=true 时 phone 必然缺席；hasPhone 只描述事实存在与否。
 * party 缺省时服务端取"对方"（发布者看骑手、骑手看发布者）；非参与方 403、订单不存在 404。
 */
export function getErrandOrderContact(orderId: string, party?: ErrandContactParty, options?: RequestOptions): Promise<ErrandContactView> {
  return apiClient.get<ErrandContactView>(TRADE_PATHS.errandContact(orderId), party ? { party } : undefined, options)
}

/**
 * 上报联系方式使用事件（POST /errand/orders/{id}/contact-events）：COPY=复制、CALL=拨打，
 * 只记录事实、不改订单状态。Idempotency-Key 由客户端自动生成，且写动作不允许静默重试换新 key。
 */
export function recordErrandContactEvent(orderId: string, action: ErrandContactAction, party: ErrandContactParty, options?: RequestOptions): Promise<ErrandContactEventReceipt> {
  return apiClient.post<ErrandContactEventReceipt>(TRADE_PATHS.errandContactEvents(orderId),
    { action, party } satisfies Schemas['ErrandContactEventRequest'], { skipRetry: true, ...options })
}

/**
 * 读取订单阶段证据清单（GET /errand/orders/{id}/evidence）：参与方仅返回合格（ACCEPTED）证据，
 * 按单聚合天然有界、不分页。照片本体查看端点未上线，mediaId 只作展示凭据，不得伪造图片。
 */
export function getErrandOrderEvidence(orderId: string, options?: RequestOptions): Promise<ErrandEvidenceListResponse> {
  return apiClient.get<ErrandEvidenceListResponse>(TRADE_PATHS.errandEvidence(orderId), undefined, options)
}

/**
 * 发布者查看当前四位收货码（GET /errand/orders/{id}/receipt-code，只读无副作用）：
 * 仅订单发布者本人、待确认/完成/争议态可读；明文只在本响应出现，用于待确认卡片直接展示，
 * 发布者不必先点"换一个码"。骑手/非参与方 403，不在待确认窗口的订单 409。
 */
export function getErrandReceiptCode(orderId: string, options?: RequestOptions): Promise<ErrandReceiptCodeIssued> {
  return apiClient.get<ErrandReceiptCodeIssued>(TRADE_PATHS.errandReceiptCode(orderId), undefined, options)
}

/**
 * 发布者重签四位收货码（POST /errand/orders/{id}/receipt-code/regenerate，无请求体）：
 * 仅发布者、仅 DELIVERED_AWAITING_CONFIRMATION 态（否则 409）；冷却期内 429 RATE_LIMITED。
 * 新明文只在本次响应出现一次（旧码立即失效），不允许静默重试换新 key。
 */
export function regenerateErrandReceiptCode(orderId: string, options?: RequestOptions): Promise<ErrandReceiptCodeIssued> {
  return apiClient.post<ErrandReceiptCodeIssued>(TRADE_PATHS.errandReceiptCodeRegenerate(orderId), undefined,
    { skipRetry: true, ...options })
}

/**
 * 取消跑腿订单（POST /errand/orders/{id}/cancel）：已取货后取消需走退款链路，由服务端裁决。
 */
export function cancelErrandOrder(orderId: string, body: Schemas['OrderCancelRequest'], options?: RequestOptions): Promise<ErrandOrder> {
  return apiClient.post<ErrandOrder>(TRADE_PATHS.errandCancel(orderId), body, { skipRetry: true, ...options })
}

export function getMyRiderProfile(options?: RequestOptions): Promise<RiderProfile> {
  return apiClient.get<RiderProfile>(TRADE_PATHS.riderProfile, undefined, options)
}

export function updateMyRiderProfile(body: Schemas['RiderProfileUpdateRequest'], options?: RequestOptions): Promise<RiderProfile> {
  return apiClient.put<RiderProfile>(TRADE_PATHS.riderProfile, body, options)
}

export function getMyRiderEligibility(options?: RequestOptions): Promise<RiderEligibility> {
  return apiClient.get<RiderEligibility>(TRADE_PATHS.riderEligibility, undefined, options)
}

export function submitMyRiderEligibility(body: Schemas['RiderEligibilitySubmitRequest'], options?: RequestOptions): Promise<RiderEligibility> {
  return apiClient.put<RiderEligibility>(TRADE_PATHS.riderEligibility, body, options)
}

/** 当前服务端考试版本与题目 ID 顺序；端上题面须与此版本相符。 */
export function getMyRiderTrainingExam(options?: RequestOptions): Promise<RiderTrainingExamCatalog> {
  return apiClient.get<RiderTrainingExamCatalog>(TRADE_PATHS.riderTrainingPass, undefined, options)
}

/** 提交考试版本与逐题作答，分数由服务端核验；training_passed_at 是资质提交的最终闸门。 */
export function submitMyRiderTrainingExam(body: Schemas['RiderTrainingExamRequest'], options?: RequestOptions): Promise<RiderTrainingExamView> {
  return apiClient.post<RiderTrainingExamView>(TRADE_PATHS.riderTrainingPass, body, options)
}

// ---------- 地址簿（V70：跑腿取送/二手自取共用的地址选择器） ----------

/**
 * 我的地址簿（GET /addresses）：每账号上限 50 条，一次拉全、无游标。
 * 排序是服务端口径（默认在前、最近使用在前），前端只渲染不重排。
 */
export function listAddresses(options?: RequestOptions): Promise<AddressBookListResponse> {
  return apiClient.get<AddressBookListResponse>(TRADE_PATHS.addresses, undefined, options)
}

/**
 * 新增地址（POST /addresses，201）：首条自动成为默认；超 50 条 409 QUOTA_EXCEEDED。
 * phone 可选（5~20 位数字），服务端加密存储、只回 phoneMasked——明文不会出现在任何响应里。
 * Idempotency-Key 必填且不允许静默重试换新 key。
 */
export function createAddress(body: AddressBookUpsertRequest, options?: RequestOptions): Promise<AddressBookEntry> {
  return apiClient.post<AddressBookEntry>(TRADE_PATHS.addresses, body, { skipRetry: true, ...options })
}

/**
 * 编辑地址（PATCH /addresses/{id}）：phone 留空 = 保留原号码（客户端只有脱敏形态可显示）；
 * 并发编辑后到者 409，提示用户刷新。
 */
export function updateAddress(id: string, body: AddressBookUpsertRequest, options?: RequestOptions): Promise<AddressBookEntry> {
  return apiClient.patch<AddressBookEntry>(TRADE_PATHS.address(id), body, { skipRetry: true, ...options })
}

/** 删除地址（DELETE /addresses/{id}，204）：软删且幂等，重复删同样成功。 */
export function deleteAddress(id: string, options?: RequestOptions): Promise<void> {
  return apiClient.del<void>(TRADE_PATHS.address(id), options)
}

/** 置顶地址（POST /addresses/{id}/pin）：设为默认地址，其余条目默认位清场。 */
export function pinAddress(id: string, options?: RequestOptions): Promise<AddressBookEntry> {
  return apiClient.post<AddressBookEntry>(TRADE_PATHS.addressPin(id), undefined, { skipRetry: true, ...options })
}

/**
 * 标记已使用（POST /addresses/{id}/use）：选择器选中即触达，常用地址自然浮前。
 * 排序事实而已：失败静默吞掉（void），不打断选择主流程。
 */
export function useAddress(id: string, options?: RequestOptions): Promise<AddressBookEntry> {
  return apiClient.post<AddressBookEntry>(TRADE_PATHS.addressUse(id), undefined, { skipRetry: true, ...options })
}

/**
 * 待我回应的跑腿定向邀约（GET /errand/rider-invites，V175）。
 *
 * 只有"还没被别人接走"的邀约在这里：订单一旦有骑手，邀约就从收件箱消失——接单事实只写在订单上。
 * 返回面**不含手机号与详细地址**，那两样仍走下单后的联系方式窗口。
 */
export type RiderInviteRow = Schemas['RiderInviteRow']
export type RiderInvitePage = Schemas['RiderInvitePage']
export type RiderInviteDeclined = Schemas['RiderInviteDeclined']

export function listMyErrandRiderInvites(options?: RequestOptions): Promise<RiderInvitePage> {
  return apiClient.get<RiderInvitePage>(TRADE_PATHS.errandRiderInvites, undefined, options)
}

/**
 * 这次不接（POST /errand/rider-invites/{id}/decline）：只改邀约状态，不动订单、不动钱。
 * 已过期/已被接走 → 409 ERRAND_INVITE_CLOSED；不是自己的邀约 → 404（不区分"没有"与"不是你的"）。
 */
export function declineErrandRiderInvite(inviteId: string, options?: RequestOptions): Promise<RiderInviteDeclined> {
  return apiClient.post<RiderInviteDeclined>(TRADE_PATHS.errandRiderInviteDecline(inviteId), undefined,
    { skipRetry: true, ...options })
}
