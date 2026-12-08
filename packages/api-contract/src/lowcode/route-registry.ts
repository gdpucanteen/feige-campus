/**
 * 低代码路由注册表与导航校验（阶段四，工程手册 §6.3）。
 *
 * - 站内跳转只能指向登记页面；H5/小程序路由都必须是登记路由（精确匹配）；
 * - 外链域名必须在平台白名单（feige.com 及其子域）；
 * - 导航参数键必须在目标页 allowedParams 白名单内；租户上下文字段永不放行；
 * - login-gate 继续链不允许成环、不允许把登录后的用户带去外链（开放重定向）。
 */
import type { components } from '../../generated/typescript/schema'
import type { LowcodeSchemaIssue } from './page-schema-v3'
import { findLowcodeNativeAction } from './native-actions'

type LowcodePageSchemaV3 = components['schemas']['LowcodePageSchemaV3']

export interface LowcodePageRouteRegistration {
  pageKey: string
  h5?: string
  miniProgram?: string
  /** 导航参数键白名单；未声明表示不允许任何参数 */
  allowedParams?: readonly string[]
  requiresAuth?: boolean
}

/**
 * 首期登记路由：3 个低代码页面 + 动作可到达的原生页（页面纳管清单批次 C 的受控入口）。
 * 扩展登记必须同步《页面纳管清单》，不允许只在这里加。
 */
export const LOWCODE_PAGE_ROUTES: readonly LowcodePageRouteRegistration[] = [
  { pageKey: 'home', h5: '/home', miniProgram: '/v2/pages/lowcode/index' },
  {
    pageKey: 'activity-detail',
    h5: '/activity',
    miniProgram: '/v2/pages/lowcode/index',
    allowedParams: ['activityId', 'from'],
  },
  {
    pageKey: 'product-detail',
    h5: '/product',
    miniProgram: '/v2/pages/lowcode/index',
    allowedParams: ['listingId', 'from'],
  },
  // 登录页读 ?invite=（H5 海报二维码 / weapp 分享卡片），先落 pending 再兑换；
  // 白名单为空会让邀请链接的低代码入口被拦在登录页外。
  { pageKey: 'auth', h5: '/auth', miniProgram: '/v2/pages/auth/index', requiresAuth: false, allowedParams: ['invite'] },
  { pageKey: 'agreement', h5: '/v2/pages/agreement/index', miniProgram: '/v2/pages/agreement/index', requiresAuth: false, allowedParams: ['docKey', 'category'] },
  { pageKey: 'campus', h5: '/campus', miniProgram: '/v2/pages-trade/campus/index', allowedParams: ['activityId'] },
  /**
   * 原生发布页真实消费五个参数：`threadRootId`（楼中楼根）、`replyTo` + `replyToHandle` +
   * `replyToExcerpt`（回复预填）、`kind=PARTY|POST`（预选类型）。白名单必须与页面读取一致，
   * 否则低代码“回复/发帖/组局”三个入口会在校验期被 NAV_PARAM_NOT_ALLOWED 拦掉。
   */
  { pageKey: 'publish', h5: '/publish', miniProgram: '/v2/pages/publish/index', requiresAuth: true, allowedParams: ['threadRootId', 'replyTo', 'replyToHandle', 'replyToExcerpt', 'kind'] },
  {
    pageKey: 'chat',
    miniProgram: '/v2/pages/chat/index',
    requiresAuth: true,
    // 原生聊天页读 ?id=（已有会话）、?targetUserId=（新建会话）、?orderId=（订单沟通），
    // 以及二手商品上下文 ?listingId=&listingTitle=。
    allowedParams: ['id', 'targetUserId', 'listingId', 'listingTitle', 'orderId'],
  },
  {
    pageKey: 'secondhand-order',
    h5: '/trade/secondhand',
    miniProgram: '/v2/pages-trade/secondhand-order/index',
    requiresAuth: true,
    // 原生页读 ?listingId=（商品视图）、?id=（订单详情兜底）、?tab=BUYER|SELLER|DISCOVER|MINE。
    // 旧白名单里的 mode 页面从未读取，已删除；模板同步不再下发。
    allowedParams: ['listingId', 'id', 'tab'],
  },
  {
    pageKey: 'secondhand-list',
    h5: '/secondhand',
    miniProgram: '/v2/pages/lowcode/index',
    allowedParams: ['keyword', 'category', 'page'],
  },
  {
    pageKey: 'secondhand-campaign',
    h5: '/v2/pages-trade/secondhand-campaign/index',
    miniProgram: '/v2/pages-trade/secondhand-campaign/index',
    requiresAuth: true,
    allowedParams: ['campaignKey'],
  },
  { pageKey: 'forum-home', h5: '/forum', miniProgram: '/v2/pages/lowcode/index' },
  { pageKey: 'errand-publish', h5: '/errand', miniProgram: '/v2/pages/lowcode/index' },
  { pageKey: 'feed', h5: '/feed', miniProgram: '/v2/pages/feed/index' },
  /** 内容信息流低代码版：与原生 feed 并存，运营可按需把入口切到低代码宿主。 */
  { pageKey: 'feed-lowcode', h5: '/feed-lowcode', miniProgram: '/v2/pages/lowcode/index' },
  /** 发布入口低代码版：只做发布引导，真实发布仍在原生发布器完成。 */
  { pageKey: 'publish-lowcode', h5: '/publish-lowcode', miniProgram: '/v2/pages/lowcode/index', requiresAuth: true, allowedParams: [] },
  /** 帖子详情低代码版：路由参数沿用原生详情页的 `id`。 */
  { pageKey: 'content-detail-lowcode', h5: '/content-detail-lowcode', miniProgram: '/v2/pages/lowcode/index', allowedParams: ['id'] },
  /** 私信列表低代码版。 */
  { pageKey: 'dm-list-lowcode', h5: '/dm-list-lowcode', miniProgram: '/v2/pages/lowcode/index', requiresAuth: true, allowedParams: [] },
  /** 会话记录低代码版：conversationId 拉消息，targetUserId 供"去回复"回到原生聊天页。 */
  { pageKey: 'chat-lowcode', h5: '/chat-lowcode', miniProgram: '/v2/pages/lowcode/index', requiresAuth: true, allowedParams: ['conversationId', 'targetUserId'] },
  /** P1 页面低代码版：读写兜底交回原生页，低代码只负责可配置的展示层。 */
  { pageKey: 'search-lowcode', h5: '/search-lowcode', miniProgram: '/v2/pages/lowcode/index', requiresAuth: true, allowedParams: [] },
  { pageKey: 'search-all-lowcode', h5: '/search-all-lowcode', miniProgram: '/v2/pages/lowcode/index', requiresAuth: true, allowedParams: [] },
  { pageKey: 'notifications-lowcode', h5: '/notifications-lowcode', miniProgram: '/v2/pages/lowcode/index', requiresAuth: true, allowedParams: [] },
  { pageKey: 'settings-lowcode', h5: '/settings-lowcode', miniProgram: '/v2/pages/lowcode/index', requiresAuth: true, allowedParams: [] },
  { pageKey: 'favorites-lowcode', h5: '/favorites-lowcode', miniProgram: '/v2/pages/lowcode/index', requiresAuth: true, allowedParams: [] },
  { pageKey: 'address-book-lowcode', h5: '/address-book-lowcode', miniProgram: '/v2/pages/lowcode/index', requiresAuth: true, allowedParams: [] },
  { pageKey: 'topics-lowcode', h5: '/topics-lowcode', miniProgram: '/v2/pages/lowcode/index', allowedParams: [] },
  { pageKey: 'topic-feed-lowcode', h5: '/topic-feed-lowcode', miniProgram: '/v2/pages/lowcode/index', allowedParams: ['topicId'] },
  { pageKey: 'profile', h5: '/profile', miniProgram: '/v2/pages/lowcode/index', requiresAuth: true, allowedParams: [] },
  { pageKey: 'activity-list', h5: '/list', miniProgram: '/v2/pages/lowcode/index', allowedParams: ['page'] },
  { pageKey: 'article', h5: '/article', miniProgram: '/v2/pages/lowcode/index', allowedParams: ['articleId'] },
  {
    pageKey: 'listing-publish',
    h5: '/trade/publish',
    miniProgram: '/v2/pages-trade/listing-publish/index',
    requiresAuth: true,
    // 编辑已有商品：页面读 ?listingId= 后进入编辑态；白名单为空会把编辑入口挡在门外。
    allowedParams: ['listingId', 'mode'],
  },
  { pageKey: 'wallet', h5: '/wallet', miniProgram: '/v2/pages-trade/wallet/index', requiresAuth: true, allowedParams: [] },
  { pageKey: 'wallet-withdraw', h5: '/wallet/withdraw', miniProgram: '/v2/pages-trade/wallet-withdraw/index', requiresAuth: true, allowedParams: [] },
  { pageKey: 'wallet-withdrawals', h5: '/wallet/withdrawals', miniProgram: '/v2/pages-trade/withdrawals/index', requiresAuth: true, allowedParams: [] },
  { pageKey: 'wallet-payments', h5: '/wallet/payments', miniProgram: '/v2/pages-trade/payments/index', requiresAuth: true, allowedParams: [] },
  { pageKey: 'address-book', h5: '/address-book', miniProgram: '/v2/pages-trade/address-book/index', requiresAuth: true, allowedParams: [] },
  { pageKey: 'favorites', h5: '/favorites', miniProgram: '/v2/pages-trade/favorites/index', requiresAuth: true, allowedParams: [] },
  { pageKey: 'membership', h5: '/membership', miniProgram: '/v2/pages-trade/membership/index', requiresAuth: true, allowedParams: [] },
  // notifyLayout 只用于独立页版式预览（?notifyLayout=grid|bento|dock|chips），不影响业务参数。
  { pageKey: 'notifications', h5: '/notifications', miniProgram: '/v2/pages-trade/notifications/index', requiresAuth: true, allowedParams: ['notifyLayout'] },
  { pageKey: 'search', h5: '/search', miniProgram: '/v2/pages-trade/search/index', requiresAuth: true, allowedParams: ['scope'] },
  { pageKey: 'security', h5: '/security', miniProgram: '/v2/pages-trade/security/index', requiresAuth: true, allowedParams: [] },
  { pageKey: 'settings', h5: '/settings', miniProgram: '/v2/pages/settings/index', requiresAuth: true, allowedParams: [] },
  { pageKey: 'topics', h5: '/topics', miniProgram: '/v2/pages/topics/index' },
  {
    pageKey: 'topic-feed',
    h5: '/topic',
    miniProgram: '/v2/pages/topic-feed/index',
    // 原生页读 ?id=（话题 ID）与 ?name=（分享标题，decodeURIComponent 后展示）；
    // 旧的 topicId/page 从未被页面读取，属于“白名单有、端上无效果”。
    allowedParams: ['id', 'name'],
  },
  // 原生页读 ?id=、评论锚点 ?commentId=，以及赞/表态通知直达 ?focus=actors（打开互动名单）。
  { pageKey: 'content-detail', h5: '/content', miniProgram: '/v2/pages/content-detail/index', allowedParams: ['id', 'commentId', 'focus', 'rootCommentId'] },
  { pageKey: 'user-profile', h5: '/user', miniProgram: '/v2/pages/user-profile/index', allowedParams: ['userId', 'source'] },
  { pageKey: 'user-profile-lowcode', h5: '/user-profile-lowcode', miniProgram: '/v2/pages/lowcode/index', allowedParams: ['userId'] },
  // 原生页详情读 ?id=、tab 直达 ?tab=PUBLISHER|RIDER|OPEN（接单广场）；列表角色由页面内切换。
  { pageKey: 'errand-order', h5: '/errand/orders', miniProgram: '/v2/pages-trade/errand-order/index', requiresAuth: true, allowedParams: ['id', 'tab'] },
  // 从二手订单发起跑腿代取：原生发布页读 ?sourceOrderId=（来源单号，费用与商品信息由该单裁决），
  // 以及跑腿表单预填六键 ?pickupPoint=&deliverToPoint=&itemType=&itemDescription=&
  // itemValueYuanText=&tipYuanText=（低代码“已填好再确认”入口会带）。七个键均经页面
  // `prefill(key)` 真实消费，缺任何一个都会在动作校验期被 NAV_PARAM_NOT_ALLOWED 拒掉。
  { pageKey: 'errand-publish-native', h5: '/errand-publish-native', miniProgram: '/v2/pages-trade/errand-publish/index', requiresAuth: true, allowedParams: ['sourceOrderId', 'pickupPoint', 'deliverToPoint', 'itemType', 'itemDescription', 'itemValueYuanText', 'tipYuanText'] },
  // 原生反馈页支持 category/body 与来源事实 sourceType/sourceId 预填；帮助工单可从订单详情恢复归属，
  // 页面读取哪些键必须与直达参数白名单逐项一致。
  { pageKey: 'feedback', h5: '/feedback', miniProgram: '/v2/pages/feedback/index', requiresAuth: true, allowedParams: ['category', 'body', 'sourceType', 'sourceId'] },
  /**
   * 整页低代码入口（2026-11-11）：与原生页的 key 分开登记，原生入口不受影响；
   * 发布对应整页模板后，可从后台/直达链接访问低代码版，回滚仍回原生页。
   */
  { pageKey: 'wallet-lowcode', h5: '/wallet-lowcode', miniProgram: '/v2/pages/lowcode/index', requiresAuth: true, allowedParams: [] },
  { pageKey: 'invite-lowcode', h5: '/invite-lowcode', miniProgram: '/v2/pages/lowcode/index', requiresAuth: true, allowedParams: [] },
  { pageKey: 'feedback-lowcode', h5: '/feedback-lowcode', miniProgram: '/v2/pages/lowcode/index', requiresAuth: true, allowedParams: [] },
  { pageKey: 'help-lowcode', h5: '/help-lowcode', miniProgram: '/v2/pages/lowcode/index', allowedParams: [] },
  // 跑腿订单：低代码页只读“我发布的/我接的”，role 决定列表轴（缺省 PUBLISHER）；
  // 接单广场与全部履约写动作回原生页，不在低代码里造第二套状态机。
  { pageKey: 'errand-order-lowcode', h5: '/errand-order-lowcode', miniProgram: '/v2/pages/lowcode/index', requiresAuth: true, allowedParams: ['pageKey', 'role'] },
  // 二手订单：低代码页只读“我买的/我卖的”，role 决定列表轴（缺省 BUYER），state 可过滤；
  // 支付/发货/退款/退货/放款/仲裁全部回原生页，不在低代码里造第二套交易状态机。
  { pageKey: 'secondhand-order-lowcode', h5: '/secondhand-order-lowcode', miniProgram: '/v2/pages/lowcode/index', requiresAuth: true, allowedParams: ['pageKey', 'role', 'state'] },
  // 骑手入驻：低代码页只读资格/档案/收益；材料上传、培训考试、条款勾选、档案编辑全部回原生页。
  { pageKey: 'rider-onboarding-lowcode', h5: '/rider-onboarding-lowcode', miniProgram: '/v2/pages/lowcode/index', requiresAuth: true, allowedParams: ['pageKey'] },
  /**
   * 壳页（page shell，2026-11-10 补齐）：原生页里挂 `LowcodeShell` 时用的 pageKey。
   *
   * 这些 key 此前只写在端侧模板的 `page-key=` 属性里，注册表零登记。后果不是报错，而是
   * "安静地不生效"：后台编辑器下拉里没有它们 ⇒ 运营选不到、配好的 Schema 永远渲染不出去，
   * 壳一直走默认插槽（不白屏、不报错，最难排查的一种）。
   * miniProgram 指向各自宿主页，因此同时满足"登记路由必须真实存在"的断言。
   * 不登记 h5：壳只在原生页内使用，H5 入口沿用宿主页那条登记，避免同一路由两条登记。
   *
   * 参数白名单必须与宿主页真实读取保持一致（2026-11-11 校准）。壳是导航目标，
   * 白名单错了不会报“参数无效”，而是 NAV_PARAM_NOT_ALLOWED 直接把整次跳转拒掉。
   */
  { pageKey: 'publish-shell', miniProgram: '/v2/pages/publish/index', requiresAuth: true, allowedParams: ['threadRootId', 'replyTo', 'replyToHandle', 'replyToExcerpt', 'kind'] },
  { pageKey: 'chat-shell', miniProgram: '/v2/pages/chat/index', requiresAuth: true, allowedParams: ['id', 'targetUserId', 'listingId', 'listingTitle', 'orderId'] },
  { pageKey: 'content-detail-shell', miniProgram: '/v2/pages/content-detail/index', allowedParams: ['id', 'commentId', 'focus', 'rootCommentId'] },
  { pageKey: 'dm-list-shell', miniProgram: '/v2/pages/dm-list/index', requiresAuth: true, allowedParams: [] },
  { pageKey: 'user-profile-shell', miniProgram: '/v2/pages/user-profile/index', allowedParams: ['userId', 'source'] },
  { pageKey: 'search-shell', miniProgram: '/v2/pages-trade/search/index', requiresAuth: true, allowedParams: ['scope'] },
  /**
   * P2 原生页的顶部运营位壳（2026-11-10）：钱包 / 邀请 / 反馈 / 帮助 / 跑腿订单 /
   * 二手订单 / 骑手入驻。业务芯（余额、订单状态、工单、审核）仍由原生页承载，
   * 壳只负责顶部公告/提示；不登记 h5，避免与既有 h5 入口重复。
   */
  { pageKey: 'wallet-shell', miniProgram: '/v2/pages-trade/wallet/index', requiresAuth: true, allowedParams: [] },
  { pageKey: 'invite-shell', miniProgram: '/v2/pages-trade/invite/index', requiresAuth: true, allowedParams: [] },
  { pageKey: 'feedback-shell', miniProgram: '/v2/pages/feedback/index', requiresAuth: true, allowedParams: ['category', 'body', 'sourceType', 'sourceId'] },
  { pageKey: 'help-shell', miniProgram: '/v2/pages/help/index', requiresAuth: true, allowedParams: [] },
  { pageKey: 'errand-order-shell', miniProgram: '/v2/pages-trade/errand-order/index', requiresAuth: true, allowedParams: ['id', 'tab'] },
  { pageKey: 'secondhand-order-shell', miniProgram: '/v2/pages-trade/secondhand-order/index', requiresAuth: true, allowedParams: ['listingId', 'id', 'tab'] },
  { pageKey: 'rider-onboarding-shell', miniProgram: '/v2/pages-trade/rider-onboarding/index', requiresAuth: true, allowedParams: [] },
  { pageKey: 'rider-invites-shell', miniProgram: '/v2/pages-trade/rider-invites/index', requiresAuth: true, allowedParams: [] },
  // 3.4 增量纳管（2026-11-28）：原生页顶部"运营位"槽。原生业务不动，低代码只接管
  // 页面顶部的可配区；未发布时槽位为空，页面与原实现逐像素一致。先覆盖四个高频页，
  // 其余页按同一模式滚动接入（见 audit-findings/2026-11-28-lowcode-coverage-wave2.md）。
  { pageKey: 'favorites-slot', miniProgram: '/v2/pages-trade/favorites/index', requiresAuth: true, allowedParams: [] },
  { pageKey: 'notifications-slot', miniProgram: '/v2/pages-trade/notifications/index', requiresAuth: true, allowedParams: [] },
  { pageKey: 'membership-slot', miniProgram: '/v2/pages-trade/membership/index', requiresAuth: true, allowedParams: [] },
  { pageKey: 'topics-slot', miniProgram: '/v2/pages/topics/index', allowedParams: [] },
  { pageKey: 'topic-feed-slot', miniProgram: '/v2/pages/topic-feed/index', allowedParams: [] },
  { pageKey: 'listing-publish-slot', miniProgram: '/v2/pages-trade/listing-publish/index', requiresAuth: true, allowedParams: [] },
  { pageKey: 'errand-publish-slot', miniProgram: '/v2/pages-trade/errand-publish/index', requiresAuth: true, allowedParams: [] },
  // 信息流顶部运营位：feed 原生页只把顶部壳交给低代码，分页/缓存/审核仍走原生。
  // 之前 feed 页用了未登记的 feed-shell，runtime 404、编辑器也发不出去；改用 -slot 语义登记。
  { pageKey: 'feed-slot', miniProgram: '/v2/pages/feed/index', allowedParams: [] },
  // 3.5 第二运营位（2026-11-29）：同一原生页的**底部**可配区，与顶部壳/槽独立发布、独立回滚。
  // 只放内容型页面（不含发布/交易/资金/账户/安全），避免把写路径或资金面塞进装修层。
  { pageKey: 'feed-bottom-slot', miniProgram: '/v2/pages/feed/index', allowedParams: [] },
  { pageKey: 'topics-bottom-slot', miniProgram: '/v2/pages/topics/index', allowedParams: [] },
  { pageKey: 'topic-feed-bottom-slot', miniProgram: '/v2/pages/topic-feed/index', allowedParams: [] },
  { pageKey: 'favorites-bottom-slot', miniProgram: '/v2/pages-trade/favorites/index', requiresAuth: true, allowedParams: [] },
  { pageKey: 'notifications-bottom-slot', miniProgram: '/v2/pages-trade/notifications/index', requiresAuth: true, allowedParams: [] },
  { pageKey: 'membership-bottom-slot', miniProgram: '/v2/pages-trade/membership/index', requiresAuth: true, allowedParams: [] },
  { pageKey: 'content-detail-bottom-slot', miniProgram: '/v2/pages/content-detail/index', allowedParams: [] },
  { pageKey: 'user-profile-bottom-slot', miniProgram: '/v2/pages/user-profile/index', allowedParams: [] },
  { pageKey: 'search-bottom-slot', miniProgram: '/v2/pages-trade/search/index', requiresAuth: true, allowedParams: [] },
  { pageKey: 'chat-bottom-slot', miniProgram: '/v2/pages/chat/index', requiresAuth: true, allowedParams: [] },
  { pageKey: 'feedback-bottom-slot', miniProgram: '/v2/pages/feedback/index', requiresAuth: true, allowedParams: [] },
  { pageKey: 'errand-order-bottom-slot', miniProgram: '/v2/pages-trade/errand-order/index', requiresAuth: true, allowedParams: [] },
]

/** 平台外链域名白名单：精确域或其子域。 */
export const LOWCODE_EXTERNAL_LINK_HOSTS: readonly string[] = ['feige.com']

/**
 * 真正挂了低代码槽位的原生页 key（2026-11-28）。
 *
 * <p>注册表里有一批"原生-only"的 pageKey：它们只是导航目标，原生页从未消费
 * 对应 schema。编辑器把整张注册表都塞进 pageKey 下拉，运营选了 `wallet` 发布后
 * 页面毫无变化——不报错、不白屏，是最难排查的一种"静默不生效"。
 * 这里把"端上确实有宿主"的 key 显式列出，编辑器据此只让新建/改绑到可渲染 key；
 * 清单必须与 `apps/mini-program/src/v2/lowcode/shell-slots.spec.ts` 的槽位断言同步。
 */
export const MOUNTED_LOWCODE_PAGE_KEYS: readonly string[] = [
  'publish-shell',
  'chat-shell',
  'content-detail-shell',
  'dm-list-shell',
  'user-profile-shell',
  'search-shell',
  'wallet-shell',
  'invite-shell',
  'feedback-shell',
  'help-shell',
  'errand-order-shell',
  'secondhand-order-shell',
  'rider-onboarding-shell',
  'rider-invites-shell',
  'settings-lowcode',
  // 2026-11-28 第二批：原生页顶部运营位（只接管顶部可配区，业务芯保持硬编码）。
  'favorites-slot',
  'notifications-slot',
  'membership-slot',
  'topics-slot',
  'topic-feed-slot',
  'listing-publish-slot',
  'errand-publish-slot',
  'feed-slot',
  // 2026-11-29 第二运营位（底部）：12 个独立 pageKey，均绑定真实宿主，未发布为空。
  'feed-bottom-slot',
  'topics-bottom-slot',
  'topic-feed-bottom-slot',
  'favorites-bottom-slot',
  'notifications-bottom-slot',
  'membership-bottom-slot',
  'content-detail-bottom-slot',
  'user-profile-bottom-slot',
  'search-bottom-slot',
  'chat-bottom-slot',
  'feedback-bottom-slot',
  'errand-order-bottom-slot',
  // 2026-11-28：campus 页自绘整页低代码分支（非 lowcode/index 宿主），此前用了未登记的 campus-index，
  // 发布预检必然拒收 → 整页试点永远无法上线。改用已登记 key，并纳入可渲染集合。
  'campus',
]

/** 该 pageKey 发布后是否真的会被某个宿主渲染（整页低代码路由 / 已挂槽位 / 已挂壳）。 */
export function isRenderablePageKey(pageKey: string): boolean {
  if (MOUNTED_LOWCODE_PAGE_KEYS.includes(pageKey)) return true
  const registration = findPageRoute(pageKey)
  return registration?.miniProgram?.endsWith('/lowcode/index') === true
}

/**
 * 页面装修策略（2026-11-28 十项路线 Phase 0）：
 * - full：整页交给低代码（含自绘 campus 与壳页）
 * - slot：只接管原生页顶部一条可配区，业务芯保持原生
 * - native-exempt：明确不接管，必须写理由；不能靠口头知识判断
 */
export type LowcodeDecorationPolicy = 'full' | 'slot' | 'native-exempt'

export interface LowcodeDecorationDecision {
  pageKey: string
  policy: LowcodeDecorationPolicy
  reason?: string
}

/**
 * 不接管装修的原生页理由。新增 native-exempt 必须在这里登记理由，
 * 否则 `route-registry.spec.ts` 的装修策略用例会失败——避免"这个页面到底能不能配"变成口头知识。
 */
const NATIVE_EXEMPT_REASONS: Readonly<Record<string, string>> = {
  auth: '登录/邀请码兑换是认证写路径，装修不能插入可执行内容',
  agreement: '协议与规则正文以服务端已发布版本为准，装修层只配置跳转入口',
  publish: '原生发布器承担内容状态机与风控，低代码只做入口',
  chat: '即时通讯会话有独立消息状态与鉴权，装修不改写路径',
  'secondhand-order': '交易订单状态机与资金/仲裁绑定，保持原生',
  'secondhand-campaign': '校园专题正文读取有效排期与库存，装修层配置导航入口',
  feed: '原生信息流有分页/缓存与内容审核状态，避免双读模型',
  'listing-publish': '商品发布表单含价格/库存/图片校验，保持原生',
  wallet: '钱包余额与资金安全，禁止装修层覆盖',
  'wallet-withdraw': '提现是资金写路径，禁止装修层覆盖',
  'wallet-withdrawals': '提现记录涉及账户隐私，保持原生',
  'wallet-payments': '支付记录涉及账户隐私，保持原生',
  'address-book': '地址簿是隐私数据写路径，保持原生',
  favorites: '收藏状态与账号绑定，保持原生',
  membership: '会员权益与订单绑定，保持原生',
  notifications: '通知已读状态与账号绑定，保持原生',
  search: '搜索涉及索引与租户过滤，保持原生',
  security: '安全设置是账户写路径，禁止装修层覆盖',
  settings: '设置项有服务端消费契约，保持原生',
  topics: '话题聚合有审核与排序状态，保持原生',
  'topic-feed': '话题详情有分页与审核状态，保持原生',
  'content-detail': '内容详情有评论树与审核状态，保持原生',
  'user-profile': '用户主页涉及隐私与关系链，保持原生',
  'errand-order': '跑腿订单状态机与骑手履约绑定，保持原生',
  'errand-publish-native': '跑腿发布表单含地址/价格校验，保持原生',
  'rider-invites': '邀约接受和拒绝会改变履约状态，操作保留原生；仅展示提示可配置',
  feedback: '反馈提交是写路径，保持原生',
}

export function decorationPolicyOf(pageKey: string): LowcodeDecorationDecision {
  if (!findPageRoute(pageKey)) throw new Error(`未登记的 pageKey：${pageKey}`)
  if (pageKey.endsWith('-slot')) return { pageKey, policy: 'slot' }
  if (isRenderablePageKey(pageKey)) return { pageKey, policy: 'full' }
  const reason = NATIVE_EXEMPT_REASONS[pageKey]
  return reason
    ? { pageKey, policy: 'native-exempt', reason }
    : { pageKey, policy: 'native-exempt' }
}

/**
 * 原生业务页的“装修落点”：路由 pageKey 仍表示导航目标，编辑器发布时必须落到真实宿主槽位，
 * 否则发布成功但页面毫无反应。16 个内容型原生页都有顶部壳/槽位，**不再计入无装修面豁免**。
 */
const NATIVE_ROUTE_DECORATION_SURFACES: Readonly<Record<string, string>> = {
  publish: 'publish-shell',
  chat: 'chat-shell',
  'secondhand-order': 'secondhand-order-shell',
  'listing-publish': 'listing-publish-slot',
  favorites: 'favorites-slot',
  membership: 'membership-slot',
  notifications: 'notifications-slot',
  search: 'search-shell',
  topics: 'topics-slot',
  'topic-feed': 'topic-feed-slot',
  'content-detail': 'content-detail-shell',
  'user-profile': 'user-profile-shell',
  'errand-order': 'errand-order-shell',
  'rider-invites': 'rider-invites-shell',
  'errand-publish-native': 'errand-publish-slot',
  feedback: 'feedback-shell',
  feed: 'feed-slot',
}

/** 原生阅读/认证/资金/账户安全页不开放装修正文；低代码仍可导航到这些页。 */
const NO_DECORATION_SURFACE_KEYS = [
  'auth',
  'agreement',
  'secondhand-campaign',
  'wallet',
  'wallet-withdraw',
  'wallet-withdrawals',
  'wallet-payments',
  'address-book',
  'security',
  'settings',
] as const

export function decorationSurfaceOf(pageKey: string): string | null {
  return NATIVE_ROUTE_DECORATION_SURFACES[pageKey] ?? null
}

export function noDecorationSurfaceKeys(): readonly string[] {
  return NO_DECORATION_SURFACE_KEYS
}

/** 全量装修策略矩阵；76 条登记每条都必须有且只有一个策略。 */
export function lowcodeDecorationMatrix(): readonly LowcodeDecorationDecision[] {
  return LOWCODE_PAGE_ROUTES.map((registration) => decorationPolicyOf(registration.pageKey))
}

/** 编辑器 pageKey 下拉只应列出的路由；导航目标仍用全量注册表。 */
export function renderablePageRoutes(): readonly LowcodePageRouteRegistration[] {
  return LOWCODE_PAGE_ROUTES.filter((registration) => isRenderablePageKey(registration.pageKey))
}

/** 登录上下文永远不能触碰的参数键（与页面参数禁列同源口径）。 */
const FORBIDDEN_NAV_PARAM_KEYS: readonly string[] = ['tenantId', 'schoolId', 'school_id', 'targetSchoolId']

export function findPageRoute(pageKey: string): LowcodePageRouteRegistration | null {
  return LOWCODE_PAGE_ROUTES.find((r) => r.pageKey === pageKey) ?? null
}

const EXTERNAL_URL_SHAPE = /^https:\/\/([a-zA-Z0-9.-]+)(:\d+)?(\/|$)/

/** https 外链且 host 命中白名单（精确或子域）才放行。 */
export function isAllowedExternalUrl(rawUrl: string): boolean {
  if (!rawUrl.startsWith('https://')) return false
  const match = rawUrl.match(EXTERNAL_URL_SHAPE)
  if (!match) return false
  const host = match[1].toLowerCase()
  return LOWCODE_EXTERNAL_LINK_HOSTS.some((allowed) => host === allowed || host.endsWith('.' + allowed))
}

interface NavigateActionView {
  id: string
  actionType: string
  config: {
    target?: string
    pageKey?: string
    route?: string
    externalUrl?: string
    continueActionId?: string
    nativeActionKey?: string
    fieldMapping?: Record<string, string>
    params?: Record<string, { type: string; value: string }>
  }
}

function checkParamKeys(
  params: Record<string, unknown> | undefined,
  allowedParams: readonly string[] | undefined,
  path: string,
  issues: LowcodeSchemaIssue[],
): void {
  for (const key of Object.keys(params ?? {})) {
    if (FORBIDDEN_NAV_PARAM_KEYS.includes(key)) {
      issues.push({ code: 'NAV_PARAM_FORBIDDEN', path: path + '.' + key, message: '导航参数 "' + key + '" 属于租户上下文，永不允许通过页面参数传递' })
      continue
    }
    if (allowedParams !== undefined && !allowedParams.includes(key)) {
      issues.push({ code: 'NAV_PARAM_NOT_ALLOWED', path: path + '.' + key, message: '目标页面不接受参数 "' + key + '"（白名单：' + (allowedParams.join(', ') || '无') + '）' })
    }
  }
}

function checkNavigateParams(
  action: NavigateActionView,
  path: string,
  registration: LowcodePageRouteRegistration | null,
  issues: LowcodeSchemaIssue[],
): void {
  checkParamKeys(action.config.params as Record<string, unknown> | undefined, registration?.allowedParams, path + '.config.params', issues)
}

/**
 * 原生动作目标校验：key 必须在注册表内，参数键必须在目标原生页的 allowedParams 内。
 * 未登记的 key 或白名单外参数在发布前就拒绝——端侧运行时再拦一次是纵深，不是唯一闸门。
 */
function checkNativeAction(action: NavigateActionView, path: string, issues: LowcodeSchemaIssue[]): void {
  const key = String(action.config.nativeActionKey ?? '')
  const registration = findLowcodeNativeAction(key)
  if (!registration) {
    issues.push({ code: 'NATIVE_ACTION_NOT_REGISTERED', path: path + '.config.nativeActionKey', message: '原生动作 "' + key + '" 未在注册表登记' })
    return
  }
  checkParamKeys(action.config.params as Record<string, unknown> | undefined, registration.allowedParams, path + '.config.params', issues)
}

function checkFormSubmit(action: NavigateActionView, path: string, issues: LowcodeSchemaIssue[]): void {
  const key = String(action.config.nativeActionKey ?? '')
  const registration = findLowcodeNativeAction(key)
  if (!registration) {
    issues.push({ code: 'NATIVE_ACTION_NOT_REGISTERED', path: path + '.config.nativeActionKey', message: 'form-submit 引用的原生动作 "' + key + '" 未在注册表登记' })
    return
  }
  const mapping = action.config.fieldMapping
  if (typeof mapping !== 'object' || mapping === null || Array.isArray(mapping)) {
    issues.push({ code: 'ACTION_CONFIG_INVALID', path: path + '.config.fieldMapping', message: 'fieldMapping 必须是 { 参数名: 表单字段 key } 对象' })
    return
  }
  for (const paramKey of Object.keys(mapping)) {
    if (FORBIDDEN_NAV_PARAM_KEYS.includes(paramKey)) {
      issues.push({ code: 'NAV_PARAM_FORBIDDEN', path: path + '.config.fieldMapping.' + paramKey, message: '表单映射参数 "' + paramKey + '" 属于租户上下文，永不允许传递' })
      continue
    }
    if (!registration.allowedParams.includes(paramKey)) {
      issues.push({ code: 'NAV_PARAM_NOT_ALLOWED', path: path + '.config.fieldMapping.' + paramKey, message: '原生动作 ' + key + ' 不接受参数 "' + paramKey + '"（白名单：' + (registration.allowedParams.join(', ') || '无') + '）' })
    }
  }
}

function routeRegistrationFor(target: string, route: string): LowcodePageRouteRegistration | null {
  return LOWCODE_PAGE_ROUTES.find((r) => (target === 'h5-route' ? r.h5 === route : r.miniProgram === route)) ?? null
}

function checkNavigate(action: NavigateActionView, path: string, issues: LowcodeSchemaIssue[]): void {
  const target = action.config.target
  if (target === 'internal-page') {
    const registration = findPageRoute(String(action.config.pageKey))
    if (!registration) {
      issues.push({ code: 'PAGE_KEY_NOT_REGISTERED', path: path + '.config.pageKey', message: 'pageKey "' + String(action.config.pageKey) + '" 未在路由注册表登记' })
      return
    }
    checkNavigateParams(action, path, registration, issues)
    return
  }
  if (target === 'mini-program-route' || target === 'h5-route') {
    const route = String(action.config.route ?? '')
    const registration = routeRegistrationFor(target, route)
    if (!registration) {
      issues.push({ code: 'ROUTE_NOT_REGISTERED', path: path + '.config.route', message: '路由 "' + route + '" 不是登记路由（目标端 ' + target + '）' })
      return
    }
    checkNavigateParams(action, path, registration, issues)
    return
  }
  if (target === 'external-link') {
    if (!isAllowedExternalUrl(String(action.config.externalUrl ?? ''))) {
      issues.push({ code: 'EXTERNAL_HOST_FORBIDDEN', path: path + '.config.externalUrl', message: '外链域名不在平台白名单 [' + LOWCODE_EXTERNAL_LINK_HOSTS.join(', ') + '] 内' })
    }
  }
}

/**
 * login-gate 继续链检查：成环 → LOGIN_CHAIN_CYCLE；
 * 链上任何一步到达 navigate(external-link) → LOGIN_CHAIN_OPEN_REDIRECT（登录后不得被带去外站）。
 */
function checkLoginChains(actions: readonly NavigateActionView[], issues: LowcodeSchemaIssue[]): void {
  const byId = new Map(actions.map((a) => [a.id, a]))
  for (const action of actions) {
    if (action.actionType !== 'login-gate') continue
    const visited = new Set<string>([action.id])
    let cursor = byId.get(String(action.config.continueActionId))
    let depth = 0
    while (cursor && depth <= 8) {
      if (visited.has(cursor.id)) {
        issues.push({ code: 'LOGIN_CHAIN_CYCLE', path: 'actions.' + action.id, message: 'login-gate 继续链在 "' + cursor.id + '" 成环' })
        return
      }
      visited.add(cursor.id)
      if (cursor.actionType === 'navigate' && cursor.config.target === 'external-link') {
        issues.push({ code: 'LOGIN_CHAIN_OPEN_REDIRECT', path: 'actions.' + action.id, message: '登录后继续链经过外链动作 "' + cursor.id + '"——禁止把登录回跳导向外站（开放重定向）' })
        return
      }
      if (cursor.actionType !== 'login-gate') break
      cursor = byId.get(String(cursor.config.continueActionId))
      depth += 1
    }
  }
}

/** 发布前路由校验（§6.3）：动作导航、外链白名单、参数白名单、原生动作、登录链安全。 */
export function validateSchemaRoutes(schema: LowcodePageSchemaV3): LowcodeSchemaIssue[] {
  const issues: LowcodeSchemaIssue[] = []
  const actions = (schema.actions ?? []) as unknown as readonly NavigateActionView[]
  for (const [index, action] of actions.entries()) {
    if (action.actionType === 'navigate') {
      checkNavigate(action, 'actions[' + index + ']', issues)
    } else if (action.actionType === 'native-business-action') {
      checkNativeAction(action, 'actions[' + index + ']', issues)
    } else if (action.actionType === 'form-submit') {
      checkFormSubmit(action, 'actions[' + index + ']', issues)
    }
  }
  checkLoginChains(actions, issues)
  return issues
}
