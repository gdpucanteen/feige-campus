/**
 * 低代码数据源白名单注册表（阶段四，工程手册 §6.2）。
 *
 * - Schema 只能绑定登记的 sourceId 和字段路径，不允许写 URL；本注册表是唯一登记处；
 * - 字段白名单从真实 V2 契约 DTO 派生（UserActivity / SecondhandListing），不是自造形状；
 * - 提供方只允许 GET 的 /api/v2/** 端点；tenant 范围由服务端身份上下文决定，
 *   注册表不携带也不接受任何租户入参；
 * - validateSchemaDataSources 供发布前校验与模板自检复用。
 */
import type { components } from '../../generated/typescript/schema'
import type { LowcodeSchemaIssue } from './page-schema-v3'

type LowcodePageSchemaV3 = components['schemas']['LowcodePageSchemaV3']

export type LowcodeDataSourceFieldType = 'string' | 'number' | 'boolean' | 'array' | 'object'

export interface LowcodeDataSourceField {
  name: string
  type: LowcodeDataSourceFieldType
  description?: string
}

export interface LowcodeDataSourceContextParam {
  key: string
  pattern: string
  /** 后端契约路径占位符名；缺省 = key。与 key 解耦（运行时 query 名可不同于后端路径参数名）。 */
  pathParam?: string
  /**
   * 下发给提供方的 query 参数名；缺省 = key。
   * 用于「同一页面表单字段复用到多个契约参数名」的聚合搜索：表单只有 q，
   * 内容域发 q、用户域发 query、商品域发 keyword，前端不必摆三个输入框。
   */
  queryParam?: string
  /**
   * 上下文来源：route=路由参数（详情类默认），form=页面表单值（搜索框等用户输入）。
   * 表单值只在 source=form 时参与取数，避免任意输入字段误触数据源。
   */
  source?: 'route' | 'form'
  /** 传给提供方的方式：path=替换路径占位（默认），query=作为查询参数。 */
  in?: 'path' | 'query'
  /**
   * 是否必须存在。默认 true（详情页缺 ID 直接报错）；
   * 搜索类 query 参数设 false：空关键词返回空列表，不发请求也不报错。
   */
  required?: boolean
}

export interface LowcodeDataSourceRegistration {
  sourceId: string
  displayName: string
  /** 服务端提供方：仅允许 GET 的 /api/v2/** 端点；{key} 为上下文参数占位 */
  provider: { method: 'get'; path: string }
  /** 数据范围永远来自服务端身份上下文，此处只是事实标注 */
  scope: 'tenant'
  pagination: 'cursor' | 'none'
  cacheSeconds: number
  desensitization: 'public' | 'masked'
  supportedTargets: readonly ('h5' | 'mini-program')[]
  failureState: 'empty' | 'error'
  /**
   * 这些 HTTP 状态代表“资源尚不存在=合法空态”，取数器按空页返回，不记数据源错误。
   * 只允许服务端已文档化的语义（例如钱包在首笔资金事实前没有账户，GET 返回 404），
   * 不能把 401/403/5xx 也吞成空数据；否则真实故障会伪装成“没有数据”。
   */
  emptyOnHttpStatus?: readonly number[]
  /** 字段白名单：fieldMapping.from 必须精确命中或为其点分子路径 */
  fields: readonly LowcodeDataSourceField[]
  /** 上下文参数白名单（详情类数据源） */
  contextParams?: readonly LowcodeDataSourceContextParam[]
}

const ACTIVITY_FIELDS: readonly LowcodeDataSourceField[] = [
  { name: 'items', type: 'array', description: '游标信封数组字段（元素为 UserActivity）' },
  { name: 'id', type: 'string' },
  { name: 'tenantId', type: 'string' },
  { name: 'title', type: 'string' },
  { name: 'description', type: 'string' },
  { name: 'state', type: 'string' },
  { name: 'capacity', type: 'number' },
  { name: 'ticketAmountMinor', type: 'number' },
  { name: 'currency', type: 'string' },
  { name: 'startsAt', type: 'string' },
  { name: 'endsAt', type: 'string' },
]

const LISTING_FIELDS: readonly LowcodeDataSourceField[] = [
  { name: 'items', type: 'array', description: '游标信封数组字段（元素为 SecondhandListing）' },
  { name: 'id', type: 'string' },
  { name: 'title', type: 'string' },
  { name: 'description', type: 'string' },
  { name: 'conditionLevel', type: 'string' },
  { name: 'priceAmountMinor', type: 'number' },
  { name: 'currency', type: 'string' },
  { name: 'category', type: 'string' },
  { name: 'mediaIds', type: 'array' },
  { name: 'state', type: 'string' },
  { name: 'viewCount', type: 'number' },
  { name: 'wantCount', type: 'number' },
  { name: 'createdAt', type: 'string' },
  { name: 'anonymous', type: 'boolean' },
]

/**
 * 内容（帖子）字段：来自契约 Content。列表出口只下发摘要（title/excerpt），
 * 详情出口才带 body；此处按并集登记，列表实际不含 body 时投影天然缺席。
 */
const CONTENT_FIELDS: readonly LowcodeDataSourceField[] = [
  { name: 'items', type: 'array', description: '游标信封数组字段（元素为 Content）' },
  { name: 'id', type: 'string' },
  { name: 'kind', type: 'string' },
  { name: 'state', type: 'string' },
  { name: 'visibility', type: 'string' },
  { name: 'boardId', type: 'string' },
  { name: 'boardName', type: 'string' },
  { name: 'author', type: 'object', description: '作者快照（匿名内容为化名快照）' },
  { name: 'anonymous', type: 'boolean' },
  { name: 'ownedByViewer', type: 'boolean' },
  { name: 'title', type: 'string' },
  { name: 'body', type: 'string' },
  { name: 'excerpt', type: 'string' },
  { name: 'mediaIds', type: 'array' },
  { name: 'topics', type: 'array' },
  { name: 'stats', type: 'object' },
  { name: 'hotScore', type: 'number' },
  { name: 'createdAt', type: 'string' },
  { name: 'accessGranted', type: 'boolean' },
]

/** 评论字段：来自契约 Comment；仅投影展示所需，不暴露举报/审核内部字段。 */
const COMMENT_FIELDS: readonly LowcodeDataSourceField[] = [
  { name: 'items', type: 'array', description: '游标信封数组字段（元素为 Comment）' },
  { name: 'id', type: 'string' },
  { name: 'contentId', type: 'string' },
  { name: 'parentId', type: 'string' },
  { name: 'author', type: 'object' },
  { name: 'body', type: 'string' },
  { name: 'anonymous', type: 'boolean' },
  { name: 'reactionCount', type: 'number' },
  { name: 'replyCount', type: 'number' },
  { name: 'createdAt', type: 'string' },
]

/** 私信会话字段：来自契约 DmConversation；对端只给 handle，不给可反查身份的内部 ID 组合。 */
const DM_CONVERSATION_FIELDS: readonly LowcodeDataSourceField[] = [
  { name: 'items', type: 'array', description: '游标信封数组字段（元素为 DmConversation）' },
  { name: 'id', type: 'string' },
  { name: 'peerUserId', type: 'string' },
  { name: 'peerHandle', type: 'string' },
  { name: 'lastMessagePreview', type: 'string' },
  { name: 'lastMessageAt', type: 'string' },
  { name: 'unreadCount', type: 'number' },
  { name: 'pendingRequest', type: 'boolean' },
  { name: 'pinned', type: 'boolean' },
  { name: 'muted', type: 'boolean' },
  { name: 'blocked', type: 'boolean' },
]

/** 私信消息字段：来自契约 DmMessage；撤回消息以 recalled 标记 + 占位正文呈现。 */
const DM_MESSAGE_FIELDS: readonly LowcodeDataSourceField[] = [
  { name: 'items', type: 'array', description: '游标信封数组字段（元素为 DmMessage）' },
  { name: 'id', type: 'string' },
  { name: 'conversationId', type: 'string' },
  { name: 'kind', type: 'string' },
  { name: 'body', type: 'string' },
  { name: 'senderUserId', type: 'string' },
  { name: 'recalled', type: 'boolean' },
  { name: 'sentAt', type: 'string' },
  { name: 'readStatus', type: 'string' },
]

/** 通知字段：来自契约 Notification；不投影 actorIds（内部用户 ID 组合），只给展示用 actors。 */
const NOTIFICATION_FIELDS: readonly LowcodeDataSourceField[] = [
  { name: 'items', type: 'array', description: '游标信封数组字段（元素为 Notification）' },
  { name: 'id', type: 'string' },
  { name: 'category', type: 'string' },
  { name: 'title', type: 'string' },
  { name: 'read', type: 'boolean' },
  { name: 'actors', type: 'array' },
  { name: 'targetType', type: 'string' },
  { name: 'targetId', type: 'string' },
  { name: 'contentId', type: 'string' },
  { name: 'snippet', type: 'string' },
  { name: 'createdAt', type: 'string' },
  { name: 'unreadCount', type: 'number' },
]

/** 收藏夹字段：来自契约 FavoriteFolder；收藏夹条目本身仍走原生页管理。 */
const FAVORITE_FOLDER_FIELDS: readonly LowcodeDataSourceField[] = [
  { name: 'items', type: 'array', description: '游标信封数组字段（元素为 FavoriteFolder）' },
  { name: 'id', type: 'string' },
  { name: 'name', type: 'string' },
  { name: 'isDefault', type: 'boolean' },
  { name: 'visibility', type: 'string' },
  { name: 'itemCount', type: 'number' },
  { name: 'createdAt', type: 'string' },
]

/** 地址簿字段：来自契约 AddressBookEntry；电话只给服务端脱敏后的 phoneMasked，明文永不进入白名单。 */
const ADDRESS_FIELDS: readonly LowcodeDataSourceField[] = [
  { name: 'items', type: 'array', description: '地址列表（一次拉全，无游标）' },
  { name: 'id', type: 'string' },
  { name: 'pointName', type: 'string' },
  { name: 'doorDetail', type: 'string' },
  { name: 'contactName', type: 'string' },
  { name: 'phoneMasked', type: 'string' },
  { name: 'isDefault', type: 'boolean' },
  { name: 'lastUsedAt', type: 'string' },
  { name: 'createdAt', type: 'string' },
  { name: 'updatedAt', type: 'string' },
]

/** 话题字段：来自契约 TopicSummary；contentCount 仅展示计数，不是分页键。 */
const TOPIC_FIELDS: readonly LowcodeDataSourceField[] = [
  { name: 'items', type: 'array', description: '游标信封数组字段（元素为 TopicSummary）' },
  { name: 'id', type: 'string' },
  { name: 'name', type: 'string' },
  { name: 'contentCount', type: 'number' },
]

/** 公开用户资料：契约 PublicUserProfile；头像不在契约内，组件用昵称首字兜底。 */
const USER_PROFILE_FIELDS: readonly LowcodeDataSourceField[] = [
  { name: 'userId', type: 'string' },
  { name: 'handle', type: 'string' },
  { name: 'verification', type: 'string' },
  { name: 'verified', type: 'boolean' },
  { name: 'disabled', type: 'boolean' },
]

/** 本人隐私设置：契约 ProfilePrivacy，与服务端 GET /api/v2/profile-privacy 同形。 */
const PROFILE_PRIVACY_FIELDS: readonly LowcodeDataSourceField[] = [
  { name: 'directMessagePolicy', type: 'string', description: '私信策略：EVERYONE/VERIFIED_ONLY/FOLLOWERS_ONLY/NONE' },
  { name: 'showFollowingList', type: 'boolean' },
  { name: 'showFavoritesList', type: 'boolean' },
  { name: 'showWalletEntry', type: 'boolean' },
  { name: 'allowSearchIndexing', type: 'boolean' },
  { name: 'showCampusBadge', type: 'boolean' },
]

/** 用户搜索结果：契约 UserSummary，只有账号 ID 与昵称，不带认证态/学校等其它字段。 */
const USER_SUMMARY_FIELDS: readonly LowcodeDataSourceField[] = [
  { name: 'items', type: 'array', description: '游标信封数组字段（元素为 UserSummary）' },
  { name: 'userId', type: 'string' },
  { name: 'handle', type: 'string' },
  { name: 'nextCursor', type: 'string' },
  { name: 'hasMore', type: 'boolean' },
]

/** 我的钱包余额：契约 WalletAccount，金额全部是分单位整数，展示层不得自行猜小数位。 */
const WALLET_FIELDS: readonly LowcodeDataSourceField[] = [
  { name: 'accountId', type: 'string' },
  { name: 'currency', type: 'string' },
  { name: 'availableAmountMinor', type: 'number', description: '可用余额（分）' },
  { name: 'frozenAmountMinor', type: 'number', description: '冻结余额（分）' },
  { name: 'updatedAt', type: 'string' },
]

/** 自助提现能力：契约 WithdrawalCapability；disabled 是给 visibleWhen 用的反面布尔，避免端上自己做取反。 */
const WITHDRAWAL_CAPABILITY_FIELDS: readonly LowcodeDataSourceField[] = [
  { name: 'enabled', type: 'boolean', description: '自助提现是否可用' },
  { name: 'disabled', type: 'boolean', description: 'enabled 的反面；能力未开通时为 true' },
  { name: 'reason', type: 'string', description: '未开通时的机器可读原因（如 SELF_WITHDRAWAL_DISABLED）' },
]

/** 钱包账本：契约 LedgerEntryListResponse；direction 是 IN/OUT，balanceAfterMinor 可空。 */const WALLET_LEDGER_FIELDS: readonly LowcodeDataSourceField[] = [
  { name: 'items', type: 'array', description: '游标信封数组字段（元素为 LedgerEntry）' },
  { name: 'entryId', type: 'string' },
  { name: 'occurredAt', type: 'string' },
  { name: 'businessEventId', type: 'string' },
  { name: 'category', type: 'string', description: 'TOP_UP/PAYMENT/REFUND/SETTLEMENT/WITHDRAWAL/TIP/SCORE_REDEEM/AI_USAGE/AI_REFUND/ADJUSTMENT' },
  { name: 'direction', type: 'string', description: 'IN 收入 / OUT 支出' },
  { name: 'amountMinor', type: 'number' },
  { name: 'currency', type: 'string' },
  { name: 'balanceAfterMinor', type: 'number', description: '该笔后的账户余额（分）；服务端可空' },
  { name: 'relatedId', type: 'string' },
  { name: 'nextCursor', type: 'string' },
  { name: 'hasMore', type: 'boolean' },
]

/** 我的邀请成绩：契约 InviteSummary；tiers 是嵌套阶梯，平铺时用 tier.* 子路径读取。 */
const INVITE_SUMMARY_FIELDS: readonly LowcodeDataSourceField[] = [
  { name: 'code', type: 'object', description: 'InviteCode（可能为 null：尚未生成）' },
  { name: 'invitedCount', type: 'number' },
  { name: 'pointsEarned', type: 'number' },
  { name: 'tiers', type: 'array', description: 'InviteTierProgress[]' },
  { name: 'tier', type: 'number' },
  { name: 'threshold', type: 'number' },
  { name: 'bonusPoints', type: 'number' },
  { name: 'achieved', type: 'boolean' },
  { name: 'achievedAt', type: 'string' },
]

/** 我的反馈工单：契约 FeedbackListResponse；reply/repliedAt 是用户可见的管理员回复事实。 */
const FEEDBACK_FIELDS: readonly LowcodeDataSourceField[] = [
  { name: 'items', type: 'array', description: '游标信封数组字段（元素为 Feedback）' },
  { name: 'id', type: 'string' },
  { name: 'category', type: 'string', description: 'BUG/SUGGESTION/ABUSE/PAYMENT 等契约枚举' },
  { name: 'content', type: 'string' },
  { name: 'state', type: 'string', description: 'OPEN/HANDLING/CLOSED' },
  { name: 'outcome', type: 'string' },
  { name: 'reply', type: 'string' },
  { name: 'createdAt', type: 'string' },
  { name: 'repliedAt', type: 'string' },
  { name: 'nextCursor', type: 'string' },
  { name: 'hasMore', type: 'boolean' },
]

/**
 * 我的跑腿订单：契约 ErrandOrderListResponse / ErrandOrder（V4）。
 * state 是 11 值单值词表，不在客户端折叠；rider 未接单时整个省略。
 * 收件地址只在详情/履约上下文下发，列表里可能缺省（`/open` 更是永不下发）。
 */
const ERRAND_ORDER_FIELDS: readonly LowcodeDataSourceField[] = [
  { name: 'items', type: 'array', description: '游标信封数组字段（元素为 ErrandOrder）' },
  { name: 'id', type: 'string' },
  { name: 'state', type: 'string', description: 'UNPAID/PAID/ACCEPTED/PICKED_UP/DELIVERED_AWAITING_CONFIRMATION/COMPLETED_MANUAL/COMPLETED_AUTO/COMPLETED_ADMIN/CANCELLED/DISPUTED/POST_COMPLETION_DISPUTE' },
  { name: 'serviceType', type: 'string', description: 'PICKUP_PACKAGE/DELIVER_PACKAGE/BUY_ERRAND/QUEUE/OTHER' },
  { name: 'pickupLocation', type: 'string' },
  { name: 'dropoffLocation', type: 'string' },
  { name: 'itemType', type: 'string' },
  { name: 'itemDescription', type: 'string' },
  { name: 'itemValueMinor', type: 'number' },
  { name: 'rewardAmountMinor', type: 'number' },
  { name: 'riderEarningAmountMinor', type: 'number', description: '完成时固化的骑手收益金额' },
  { name: 'riderEarningSettlementState', type: 'string', description: '骑手收益结算状态' },
  { name: 'currency', type: 'string' },
  { name: 'expectedWindowEnd', type: 'string' },
  { name: 'autoCompleteDeadlineAt', type: 'string' },
  { name: 'autoCompletionBlockReason', type: 'string' },
  { name: 'riskLevel', type: 'string' },
  { name: 'closeKind', type: 'string' },
  { name: 'disputeStatus', type: 'string' },
  { name: 'createdAt', type: 'string' },
  { name: 'acceptedAt', type: 'string' },
  { name: 'pickedUpAt', type: 'string' },
  { name: 'deliveredAt', type: 'string' },
  { name: 'completedAt', type: 'string' },
  { name: 'cancelledAt', type: 'string' },
  { name: 'publisher.handle', type: 'string' },
  { name: 'rider.handle', type: 'string' },
  { name: 'source.kind', type: 'string' },
  { name: 'source.sourceOrderId', type: 'string' },
  { name: 'nextCursor', type: 'string' },
  { name: 'hasMore', type: 'boolean' },
]

/**
 * 我的二手订单：契约 SecondhandOrderPage / SecondhandOrder。
 * 只有 GET /api/v2/secondhand/orders 这一条读端点（role=BUYER|SELLER，state 可过滤）；
 * 支付、发货、退款、退货、完成放款、仲裁立案/举证全部是写动作，低代码不复制。
 */
const SECONDHAND_ORDER_FIELDS: readonly LowcodeDataSourceField[] = [
  { name: 'items', type: 'array', description: '游标信封数组字段（元素为 SecondhandOrder）' },
  { name: 'id', type: 'string' },
  { name: 'orderNo', type: 'string' },
  { name: 'listingId', type: 'string' },
  { name: 'listingTitle', type: 'string' },
  { name: 'coverMediaId', type: 'string' },
  { name: 'state', type: 'string', description: 'CREATED/AWAITING_PAYMENT/PAID/SHIPPED/CONFIRMED/REFUND_REQUESTED/REFUNDED/COMPLETED/CLOSED' },
  { name: 'amountMinor', type: 'number' },
  { name: 'refundAmountMinor', type: 'number' },
  { name: 'currency', type: 'string' },
  { name: 'escrowReleased', type: 'boolean' },
  { name: 'arbitrationState', type: 'string', description: 'NONE/OPEN/RESOLVED/REJECTED' },
  { name: 'arbitrationCaseId', type: 'string' },
  { name: 'evidenceDeadline', type: 'string', description: '仲裁举证截止（V183）：只在 arbitrationState=OPEN 时出现，服务端按后台配置在立案那一刻算死' },
  { name: 'payoutHoldUntil', type: 'string', description: '货款到账期截止（V179）：缺席=没有到账期（未放款/已解冻/未启用）' },
  { name: 'paymentDeadlineAt', type: 'string', description: '买方付款截止（V184）：只在待付款时出现；后台设成“不自动关单”时缺席' },
  { name: 'shipmentDeadlineAt', type: 'string', description: '卖家发货截止：只在“已付款未发货”时出现；后台设成 0 时缺席' },
  { name: 'autoReleaseDeadlineAt', type: 'string', description: '兜底放款截止（V183）：确认收货后钱仍压在担保里时出现，超过这一刻系统自动放款；已放款/退款在途缺席' },
  { name: 'deliveryMode', type: 'string', description: 'CAMPUS_PICKUP/EXPRESS/IN_PERSON/ERRAND（未发货时缺席）' },
  { name: 'trackingNo', type: 'string' },
  { name: 'remark', type: 'string' },
  { name: 'shipNote', type: 'string' },
  { name: 'pickupAddress', type: 'string' },
  { name: 'createdAt', type: 'string' },
  { name: 'paidAt', type: 'string' },
  { name: 'shippedAt', type: 'string' },
  { name: 'confirmedAt', type: 'string' },
  { name: 'completedAt', type: 'string' },
  { name: 'autoConfirmDeadlineAt', type: 'string' },
  { name: 'feeBreakdown.itemAmountMinor', type: 'number' },
  { name: 'feeBreakdown.buyerTotalMinor', type: 'number' },
  { name: 'feeBreakdown.sellerNetMinor', type: 'number' },
  { name: 'buyer.handle', type: 'string', description: '契约允许缺席（身份域无批量展示名出口）' },
  { name: 'seller.handle', type: 'string', description: '契约允许缺席（身份域无批量展示名出口）' },
  { name: 'errand.orderNo', type: 'string' },
  { name: 'nextCursor', type: 'string' },
  { name: 'hasMore', type: 'boolean' },
]

const RIDER_PROFILE_FIELDS: readonly LowcodeDataSourceField[] = [
  { name: 'userId', type: 'string' },
  { name: 'state', type: 'string' },
  { name: 'online', type: 'boolean' },
  { name: 'serviceAreas', type: 'array' },
  { name: 'vehicleType', type: 'string' },
  { name: 'completedCount', type: 'number' },
  { name: 'positiveRateBps', type: 'number' },
  { name: 'updatedAt', type: 'string' },
]

const RIDER_ELIGIBILITY_FIELDS: readonly LowcodeDataSourceField[] = [
  { name: 'eligible', type: 'boolean' },
  { name: 'denialCodes', type: 'array' },
  { name: 'reasons', type: 'array' },
  { name: 'requiredDocuments', type: 'array' },
  { name: 'submittedDocuments', type: 'array' },
  { name: 'acceptedTermsVersion', type: 'string' },
  { name: 'riderTermsVersion', type: 'string' },
  { name: 'deniedReason', type: 'string' },
  { name: 'evaluatedAt', type: 'string' },
]

const RIDER_EARNINGS_FIELDS: readonly LowcodeDataSourceField[] = [
  { name: 'today', type: 'object' },
  { name: 'week', type: 'object' },
  { name: 'month', type: 'object' },
  { name: 'lifetime', type: 'object' },
]

/** 数据源白名单（30 个，全部映射真实 V2 契约端点）。 */
export const LOWCODE_DATA_SOURCES: readonly LowcodeDataSourceRegistration[] = [
  {
    sourceId: 'ds-activity-list',
    displayName: '活动列表',
    provider: { method: 'get', path: '/api/v2/activities' },
    scope: 'tenant',
    pagination: 'cursor',
    cacheSeconds: 30,
    desensitization: 'public',
    supportedTargets: ['h5', 'mini-program'],
    failureState: 'error',
    fields: ACTIVITY_FIELDS,
  },
  {
    sourceId: 'ds-activity-detail',
    displayName: '活动详情',
    provider: { method: 'get', path: '/api/v2/activities/{activityId}' },
    scope: 'tenant',
    pagination: 'none',
    cacheSeconds: 30,
    desensitization: 'public',
    supportedTargets: ['h5', 'mini-program'],
    failureState: 'error',
    fields: ACTIVITY_FIELDS,
    contextParams: [{ key: 'activityId', pattern: '^[A-Za-z0-9-]{10,64}$' }],
  },
  {
    sourceId: 'ds-product-summary',
    displayName: '商品详情摘要',
    // 契约路径占位符为 {id}（openapi /api/v2/secondhand/listings/{id}）；运行时上下文键为 listingId，
    // 经 pathParam 显式解耦（契约参数名 ≠ 前端 query 参数名，改任一侧不互相打断）。
    provider: { method: 'get', path: '/api/v2/secondhand/listings/{id}' },
    scope: 'tenant',
    pagination: 'none',
    cacheSeconds: 30,
    desensitization: 'masked',
    supportedTargets: ['h5', 'mini-program'],
    failureState: 'error',
    fields: LISTING_FIELDS,
    contextParams: [{ key: 'listingId', pattern: '^[A-Za-z0-9-]{10,64}$', pathParam: 'id' }],
  },
  {
    sourceId: 'ds-product-list',
    displayName: '在售商品列表',
    provider: { method: 'get', path: '/api/v2/secondhand/listings' },
    scope: 'tenant',
    pagination: 'cursor',
    cacheSeconds: 30,
    desensitization: 'masked',
    supportedTargets: ['h5', 'mini-program'],
    failureState: 'error',
    fields: LISTING_FIELDS,
  },
  {
    sourceId: 'ds-content-feed',
    displayName: '内容信息流',
    provider: { method: 'get', path: '/api/v2/feed' },
    scope: 'tenant',
    pagination: 'cursor',
    cacheSeconds: 30,
    desensitization: 'masked',
    supportedTargets: ['h5', 'mini-program'],
    failureState: 'error',
    fields: CONTENT_FIELDS,
  },
  {
    sourceId: 'ds-search-contents',
    displayName: '内容搜索结果',
    // 与 /api/v2/search/contents 的 q（required、1~64）对齐：q 来自页面表单而不是路由，
    // 作为 query 参数下发；空关键词直接返回空页，不向服务端发一条必然 400 的请求。
    provider: { method: 'get', path: '/api/v2/search/contents' },
    scope: 'tenant',
    pagination: 'cursor',
    cacheSeconds: 10,
    desensitization: 'masked',
    supportedTargets: ['h5', 'mini-program'],
    failureState: 'empty',
    fields: CONTENT_FIELDS,
    contextParams: [{ key: 'q', pattern: '^.{1,64}$', source: 'form', in: 'query', required: false }],
  },
  {
    sourceId: 'ds-search-users',
    displayName: '用户搜索结果',
    // 全站聚合搜索：同一个页面表单只有 q，用户域契约参数名是 query，用 queryParam 转换；
    // 空关键词与内容域一样短路，不发一条必然 400 的请求。前缀匹配是契约事实，不在这里伪装成模糊搜索。
    provider: { method: 'get', path: '/api/v2/users' },
    scope: 'tenant',
    pagination: 'cursor',
    cacheSeconds: 10,
    desensitization: 'masked',
    supportedTargets: ['h5', 'mini-program'],
    failureState: 'empty',
    fields: USER_SUMMARY_FIELDS,
    contextParams: [{ key: 'q', queryParam: 'query', pattern: '^.{1,64}$', source: 'form', in: 'query', required: false }],
  },
  {
    sourceId: 'ds-search-goods',
    displayName: '闲置搜索结果',
    // 商品域契约参数名是 keyword（标题子串匹配，不比内容/用户域模糊）；同一 q 经 queryParam 下发。
    provider: { method: 'get', path: '/api/v2/secondhand/listings' },
    scope: 'tenant',
    pagination: 'cursor',
    cacheSeconds: 10,
    desensitization: 'masked',
    supportedTargets: ['h5', 'mini-program'],
    failureState: 'empty',
    fields: LISTING_FIELDS,
    contextParams: [{ key: 'q', queryParam: 'keyword', pattern: '^.{1,64}$', source: 'form', in: 'query', required: false }],
  },
  {
    sourceId: 'ds-content-detail',
    displayName: '内容详情',
    provider: { method: 'get', path: '/api/v2/contents/{id}' },
    scope: 'tenant',
    pagination: 'none',
    cacheSeconds: 30,
    desensitization: 'masked',
    supportedTargets: ['h5', 'mini-program'],
    failureState: 'error',
    fields: CONTENT_FIELDS,
    contextParams: [{ key: 'id', pattern: '^[A-Za-z0-9-]{10,64}$', pathParam: 'id' }],
  },
  {
    sourceId: 'ds-content-comments',
    displayName: '内容评论列表',
    provider: { method: 'get', path: '/api/v2/contents/{id}/comments' },
    scope: 'tenant',
    pagination: 'cursor',
    cacheSeconds: 30,
    desensitization: 'masked',
    supportedTargets: ['h5', 'mini-program'],
    failureState: 'empty',
    fields: COMMENT_FIELDS,
    contextParams: [{ key: 'id', pattern: '^[A-Za-z0-9-]{10,64}$', pathParam: 'id' }],
  },
  {
    sourceId: 'ds-dm-conversations',
    displayName: '私信会话列表',
    provider: { method: 'get', path: '/api/v2/dm/conversations' },
    scope: 'tenant',
    pagination: 'cursor',
    cacheSeconds: 30,
    desensitization: 'masked',
    supportedTargets: ['h5', 'mini-program'],
    failureState: 'empty',
    fields: DM_CONVERSATION_FIELDS,
  },
  {
    sourceId: 'ds-dm-messages',
    displayName: '会话消息列表',
    provider: { method: 'get', path: '/api/v2/dm/conversations/{id}/messages' },
    scope: 'tenant',
    pagination: 'cursor',
    cacheSeconds: 30,
    desensitization: 'masked',
    supportedTargets: ['h5', 'mini-program'],
    failureState: 'empty',
    fields: DM_MESSAGE_FIELDS,
    contextParams: [{ key: 'conversationId', pattern: '^[A-Za-z0-9-]{10,64}$', pathParam: 'id' }],
  },
  {
    sourceId: 'ds-notifications',
    displayName: '通知列表',
    provider: { method: 'get', path: '/api/v2/notifications' },
    scope: 'tenant',
    pagination: 'cursor',
    cacheSeconds: 30,
    desensitization: 'masked',
    supportedTargets: ['h5', 'mini-program'],
    failureState: 'empty',
    fields: NOTIFICATION_FIELDS,
  },
  {
    sourceId: 'ds-favorite-folders',
    displayName: '收藏夹列表',
    provider: { method: 'get', path: '/api/v2/favorites/folders' },
    scope: 'tenant',
    pagination: 'cursor',
    cacheSeconds: 30,
    desensitization: 'masked',
    supportedTargets: ['h5', 'mini-program'],
    failureState: 'empty',
    fields: FAVORITE_FOLDER_FIELDS,
  },
  {
    sourceId: 'ds-address-book',
    displayName: '我的地址簿',
    provider: { method: 'get', path: '/api/v2/addresses' },
    scope: 'tenant',
    pagination: 'none',
    cacheSeconds: 30,
    desensitization: 'masked',
    supportedTargets: ['h5', 'mini-program'],
    failureState: 'empty',
    fields: ADDRESS_FIELDS,
  },
  {
    sourceId: 'ds-topics',
    displayName: '话题广场',
    provider: { method: 'get', path: '/api/v2/topics' },
    scope: 'tenant',
    pagination: 'cursor',
    cacheSeconds: 30,
    desensitization: 'public',
    supportedTargets: ['h5', 'mini-program'],
    failureState: 'empty',
    fields: TOPIC_FIELDS,
  },
  {
    sourceId: 'ds-topic-feed',
    displayName: '话题内容流',
    provider: { method: 'get', path: '/api/v2/topics/{id}/contents' },
    scope: 'tenant',
    pagination: 'cursor',
    cacheSeconds: 30,
    desensitization: 'masked',
    supportedTargets: ['h5', 'mini-program'],
    failureState: 'empty',
    fields: CONTENT_FIELDS,
    contextParams: [{ key: 'topicId', pattern: '^[A-Za-z0-9-]{10,64}$', pathParam: 'id' }],
  },
  {
    sourceId: 'ds-user-profile',
    displayName: '用户公开资料',
    provider: { method: 'get', path: '/api/v2/users/{id}/profile' },
    scope: 'tenant',
    pagination: 'none',
    cacheSeconds: 30,
    desensitization: 'public',
    supportedTargets: ['h5', 'mini-program'],
    failureState: 'error',
    fields: USER_PROFILE_FIELDS,
    contextParams: [{ key: 'userId', pattern: '^[A-Za-z0-9-]{10,64}$', pathParam: 'id' }],
  },
  {
    sourceId: 'ds-user-contents',
    displayName: '用户主页内容',
    provider: { method: 'get', path: '/api/v2/users/{id}/contents' },
    scope: 'tenant',
    pagination: 'cursor',
    cacheSeconds: 30,
    desensitization: 'masked',
    supportedTargets: ['h5', 'mini-program'],
    failureState: 'empty',
    fields: CONTENT_FIELDS,
    contextParams: [{ key: 'userId', pattern: '^[A-Za-z0-9-]{10,64}$', pathParam: 'id' }],
  },
  {
    sourceId: 'ds-user-listings',
    displayName: '用户在售闲置',
    provider: { method: 'get', path: '/api/v2/users/{id}/listings' },
    scope: 'tenant',
    pagination: 'cursor',
    cacheSeconds: 30,
    desensitization: 'masked',
    supportedTargets: ['h5', 'mini-program'],
    failureState: 'empty',
    fields: LISTING_FIELDS,
    contextParams: [{ key: 'userId', pattern: '^[A-Za-z0-9-]{10,64}$', pathParam: 'id' }],
  },
  {
    sourceId: 'ds-wallet',
    displayName: '我的钱包余额',
    // 只读余额；充值/提现是资金写动作，仍回原生钱包页完成，不进低代码数据源。
    provider: { method: 'get', path: '/api/v2/wallet' },
    scope: 'tenant',
    pagination: 'none',
    cacheSeconds: 10,
    desensitization: 'masked',
    supportedTargets: ['h5', 'mini-program'],
    failureState: 'error',
    // 钱包读模型在首笔资金事实投影时才建档；未发生过资金动作的用户 GET 返回 404
    // （V2WalletController#getWallet 明确不在读路径顺手开户）。对这类用户 404 是
    // “余额为空”而不是取数失败，不能弹“部分内容加载失败”。
    emptyOnHttpStatus: [404],
    fields: WALLET_FIELDS,
  },
  {
    sourceId: 'ds-withdrawal-capability',
    displayName: '自助提现能力开关',
    // 只读能力位；提现写动作仍回原生页。低代码用 disabled + visibleWhen 做条件显隐：
    // 能力未开通时按钮不渲染，取数失败时按钮保持禁用（静态 disabled=true），不造假入口。
    provider: { method: 'get', path: '/api/v2/withdrawals/capability' },
    scope: 'tenant',
    pagination: 'none',
    cacheSeconds: 10,
    desensitization: 'masked',
    supportedTargets: ['h5', 'mini-program'],
    failureState: 'error',
    fields: WITHDRAWAL_CAPABILITY_FIELDS,
  },
  {
    sourceId: 'ds-wallet-ledger',
    displayName: '我的钱包账本',
    provider: { method: 'get', path: '/api/v2/wallet/ledger' },
    scope: 'tenant',
    pagination: 'cursor',
    cacheSeconds: 10,
    desensitization: 'masked',
    supportedTargets: ['h5', 'mini-program'],
    failureState: 'empty',
    fields: WALLET_LEDGER_FIELDS,
  },
  {
    sourceId: 'ds-invite-summary',
    displayName: '我的邀请成绩',
    // code 可能为 null（尚未生成）；写动作（生成码/兑换）仍回原生邀请页。
    provider: { method: 'get', path: '/api/v2/invites/me' },
    scope: 'tenant',
    pagination: 'none',
    cacheSeconds: 30,
    desensitization: 'masked',
    supportedTargets: ['h5', 'mini-program'],
    failureState: 'error',
    fields: INVITE_SUMMARY_FIELDS,
  },
  {
    sourceId: 'ds-feedback-list',
    displayName: '我的反馈工单',
    // 用户侧唯一读端点；提交（POST）没有低代码写动作，仍走原生反馈页。
    provider: { method: 'get', path: '/api/v2/feedback' },
    scope: 'tenant',
    pagination: 'cursor',
    cacheSeconds: 30,
    desensitization: 'masked',
    supportedTargets: ['h5', 'mini-program'],
    failureState: 'empty',
    fields: FEEDBACK_FIELDS,
  },
  {
    sourceId: 'ds-errand-orders',
    displayName: '我的跑腿订单',
    // 只有“我发布的/我接的”这一条读端点；接单广场 `/open` 需要骑手资格闸门，
    // 资格判断不在低代码里重做，入口回原生页。所有履约写动作也回原生页。
    provider: { method: 'get', path: '/api/v2/errand/orders' },
    scope: 'tenant',
    pagination: 'cursor',
    cacheSeconds: 15,
    desensitization: 'masked',
    supportedTargets: ['h5', 'mini-program'],
    failureState: 'empty',
    fields: ERRAND_ORDER_FIELDS,
    // role 缺省时服务端按 PUBLISHER；传真 RIDER 才看“我接的”。来自路由，不从表单取。
    contextParams: [{ key: 'role', pattern: '^(PUBLISHER|RIDER)$', in: 'query', required: false }],
  },
  {
    sourceId: 'ds-secondhand-orders',
    displayName: '我的二手订单',
    // 只有「我买的/我卖的」这一条读端点；支付/发货/退款/退货/放款/仲裁全部是写动作，
    // 低代码只读列表 + 回原生详情，不复制第二套交易状态机。
    provider: { method: 'get', path: '/api/v2/secondhand/orders' },
    scope: 'tenant',
    pagination: 'cursor',
    cacheSeconds: 15,
    desensitization: 'masked',
    supportedTargets: ['h5', 'mini-program'],
    failureState: 'empty',
    fields: SECONDHAND_ORDER_FIELDS,
    // role 缺省时服务端按 BUYER；state 是单值过滤。两键都来自路由，不从表单取。
    contextParams: [
      { key: 'role', pattern: '^(BUYER|SELLER)$', in: 'query', required: false },
      { key: 'state', pattern: '^(CREATED|AWAITING_PAYMENT|PAID|SHIPPED|CONFIRMED|REFUND_REQUESTED|REFUNDED|COMPLETED|CLOSED)$', in: 'query', required: false },
    ],
  },
  {
    sourceId: 'ds-rider-profile',
    displayName: '我的骑手档案',
    // GET /riders/me 的 404 = 还没有档案行（state=NONE 由路由表达，不在响应里伪造）。
    // failureState=empty：没有档案不是错误，页面应展示“去入驻”。
    provider: { method: 'get', path: '/api/v2/errand/riders/me' },
    scope: 'tenant',
    pagination: 'none',
    cacheSeconds: 15,
    desensitization: 'masked',
    supportedTargets: ['h5', 'mini-program'],
    failureState: 'empty',
    // 没有档案行时服务端返回 404；按空页交付，页面展示“去入驻”而不是数据源失败横幅。
    emptyOnHttpStatus: [404],
    fields: RIDER_PROFILE_FIELDS,
  },
  {
    sourceId: 'ds-rider-eligibility',
    displayName: '我的骑手资格',
    provider: { method: 'get', path: '/api/v2/errand/riders/me/eligibility' },
    scope: 'tenant',
    pagination: 'none',
    cacheSeconds: 15,
    desensitization: 'masked',
    supportedTargets: ['h5', 'mini-program'],
    failureState: 'error',
    fields: RIDER_ELIGIBILITY_FIELDS,
  },
  {
    sourceId: 'ds-rider-earnings',
    displayName: '我的骑手收益',
    provider: { method: 'get', path: '/api/v2/errand/riders/me/earnings' },
    scope: 'tenant',
    pagination: 'none',
    cacheSeconds: 15,
    desensitization: 'masked',
    supportedTargets: ['h5', 'mini-program'],
    failureState: 'empty',
    fields: RIDER_EARNINGS_FIELDS,
  },
  {
    sourceId: 'ds-profile-privacy',
    displayName: '我的隐私设置',
    provider: { method: 'get', path: '/api/v2/profile-privacy' },
    scope: 'tenant',
    pagination: 'none',
    cacheSeconds: 10,
    desensitization: 'masked',
    supportedTargets: ['h5', 'mini-program'],
    failureState: 'error',
    fields: PROFILE_PRIVACY_FIELDS,
  },
]

export function findDataSource(sourceId: string): LowcodeDataSourceRegistration | null {
  return LOWCODE_DATA_SOURCES.find((s) => s.sourceId === sourceId) ?? null
}

function fieldAllowed(registration: LowcodeDataSourceRegistration, from: string): boolean {
  return registration.fields.some((f) => from === f.name || from.startsWith(`${f.name}.`))
}

/** 发布前/模板自检：sourceId 必须已登记，fieldMapping.from 必须在字段白名单内。 */
export function validateSchemaDataSources(schema: LowcodePageSchemaV3): LowcodeSchemaIssue[] {
  const issues: LowcodeSchemaIssue[] = []
  for (const [index, binding] of (schema.dataBindings ?? []).entries()) {
    const p = `dataBindings[${index}]`
    const sourceId = String(binding.sourceId)
    const registration = findDataSource(sourceId)
    if (!registration) {
      issues.push({ code: 'DATA_SOURCE_NOT_REGISTERED', path: `${p}.sourceId`, message: `数据源 "${sourceId}" 未在白名单登记；Schema 不允许引用 URL 或未登记数据源`, messageKey: 'validationMsgs.dataSourceNotRegistered', messageParams: { source: sourceId }})
      continue
    }
    for (const [mi, mapping] of ((binding.fieldMapping ?? []) as readonly { from: string; to: string }[]).entries()) {
      if (!fieldAllowed(registration, String(mapping.from))) {
        issues.push({
          code: 'DATA_SOURCE_FIELD_FORBIDDEN',
          path: `${p}.fieldMapping[${mi}].from`,
          message: `字段 "${String(mapping.from)}" 不在数据源 ${sourceId} 白名单 [${registration.fields.map((f) => f.name).join(', ')}] 内`,
          messageKey: 'validationMsgs.dataSourceFieldForbidden',
          messageParams: { field: String(mapping.from), source: sourceId, fields: registration.fields.map((f) => f.name).join(', ') },
        })
      }
    }
  }
  return issues
}
