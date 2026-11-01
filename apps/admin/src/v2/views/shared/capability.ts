/**
 * 服务端能力登记表（客户端侧的唯一事实源）。
 *
 * 为什么要有这个文件：V2 管理端有相当一部分路由"契约声明了、服务端也接了请求，但那条用例
 * 没有装配"，或者"字段收得下但没有任何落点"。页面如果照常渲染这些按钮/输入框，
 * 管理员看到的就是假成功——点下去要么 503、要么填的内容被丢掉。
 *
 * 每条都写着**读到的服务端代码位置**（不是推测）。服务端补齐用例后，删除对应条目即可，
 * 页面会立刻把控件放开；不删就会继续禁用，宁可少给一个按钮也不给一个假按钮。
 *
 * `filter` 类条目是列表页本地筛选的唯一开关：页面用 `capabilityGap(key) !== undefined`
 * 决定要不要挂本地谓词和"本地筛选"说明，所以删条目 = 谓词与说明一起撤掉，
 * 不会留下"看起来在筛"的空壳。一条登记代表 notice 里列出的**那组参数**（如
 * `orders#bizType` 的 notice 同时写 bizType 与 state），要切回服务端筛选就得整条删。
 * 唯一例外是 boards 的名称过滤：契约里根本没有这个查询参数，它是纯客户端便利筛选，
 * 不属于"服务端该过滤而没过滤"，因此不挂在这套开关上。
 */
export type GapKind =
  /** 动作有枚举、服务端显式抛 CAPABILITY_NOT_CONFIGURED */
  | 'action'
  /** 契约字段服务端收下但不消费（无列/无用例） */
  | 'field'
  /** 查询参数服务端不参与过滤 */
  | 'filter'

export interface CapabilityGap {
  /** `METHOD /path#SUBJECT` —— 由页面按同一约定拼出来，避免各处自造字符串 */
  readonly key: string
  readonly kind: GapKind
  /** 面向管理员的一句话说明（直接显示在禁用控件旁） */
  readonly notice: string
  /** 服务端事实出处：类#方法 */
  readonly evidence: string
}

const GAPS: CapabilityGap[] = [
  // C4 切片一接了公告/页面/活动/评价/反馈五条 state，切片三接了 contents(state+reviewOnly)、
  // orders(bizType+state)、courses(keyword)，并按列把六张下拉的取值域钉成契约枚举
  // （台账 §69：那五条里四条的旧选项值根本写不进被筛的列）。切片四（§70）给 users 的认证
  // 补上事实源并摘掉那条登记；filter 类今天剩两条：users#keyword（决定长期留在本地筛）
  // 与 stats/overview#topN（数据看板页已建并消费 totals/tenants，但这枚参数本身服务端仍不
  // 消费——登记的是参数，不是页面，见下面的登记与 local-filter-gating.spec 的认领清单）。
  {
    // 台账 §41：会话吊销与版主授予/回收已装配（各落一行 operation_audit），三条登记同步摘掉。
    //
    // RESET_CREDENTIAL：本动作**已完整实现**（V2AdminModerationController#resetCredentialReceipt
    // → identity.adminResetCredential，含 HighRiskAction.CREDENTIAL_RESET 的 MFA，临时密码经
    // SMS 网关投递、响应绝不回显）。留登记的原因**不是"没做"**，而是它按**运行时**渠道能力
    // fail-closed：SMS 未接线时在任何状态变更之前抛 CAPABILITY_NOT_CONFIGURED（identity 用例
    // 零调用），客户端无从预知接线情况，所以按钮按住、文案说明真实原因。
    // 旧的文案写过"没有出站通道""设了新密码等于造僵尸账号"——**两句都已被实现推翻**，
    // 属负向误导（劝退一个可用动作），2026-10-12 全维度审查时校正。
    key: 'POST /api/v2/admin/users#RESET_CREDENTIAL',
    kind: 'action',
    notice: '一次性临时密码只经短信投递，需要 SMS 渠道已接线：通道未装配时服务端在任何状态变更之前'
      + '返回 503 CAPABILITY_NOT_CONFIGURED（不会旋转凭据，也不会造出无人能登录的账号）；'
      + '目标账号未绑定手机号则 400 且重置不执行',
    evidence: 'V2AdminModerationController#resetCredentialReceipt → requireWiredSmsChannel'
      + '（NotificationChannelGateway#externallyWired 运行时判定）',
  },
  {
    key: 'POST /api/v2/admin/users#durationMinutes',
    kind: 'field',
    notice: '封禁时长服务端不参与裁决（BanCommand 只有 reason/otpCode），一律按永久封禁处理',
    evidence: 'V2AdminModerationController#actOnUser → IdentityApplicationService.BanCommand',
  },
  {
    key: 'GET /api/v2/admin/contents#anonymousAvatar',
    kind: 'field',
    notice: '治理列表行不带匿名 persona 头像（行 author 快照走真实身份口径；persona 在内容审核详情/揭示面板并排展示）',
    evidence: 'V2AdminReadController#authorSnapshot → 真实 account 行；persona 见 ContentOutletService 投影与揭示面板',
  },
  {
    key: 'GET /api/v2/admin/secondhand/listings#anonymousAvatar',
    kind: 'field',
    notice: '治理列表行不带匿名 persona 头像（同 /admin/contents 行口径）',
    evidence: 'V2AdminSecondhandReviewController#queue → JooqAdminReadGateway#fetch（动态字段袋）',
  },
  {
    key: 'POST /api/v2/admin/secondhand/listings/{id}/review#anonymousAvatar',
    kind: 'field',
    notice: '治理写回执不带匿名 persona 头像（同列表行口径）',
    evidence: 'V2AdminSecondhandReviewController#review 回执投影',
  },
  {
    key: 'POST /api/v2/admin/secondhand/listings/{id}/takedown#anonymousAvatar',
    kind: 'field',
    notice: '治理写回执不带匿名 persona 头像（同列表行口径）',
    evidence: 'V2AdminSecondhandReviewController#takedown 回执投影',
  },
  {
    key: 'POST /api/v2/admin/users#DISABLE@SELF',
    kind: 'action',
    notice: '服务端拒绝对自己的账号执行封禁/解封（403），本页对本人那一行不放按钮',
    evidence: 'IdentityApplicationService#ban（self 谓词）',
  },
  {
    key: 'POST /api/v2/admin/contents#notifyAuthor',
    kind: 'field',
    notice: 'notifyAuthor 由服务端裁决：false 时只落审核流水、不发审核结果通知；本页不提供关闭开关，恒按契约缺省 true 发送',
    evidence: 'V2AdminModerationController#moderateContent → Review.notifyAuthor → ContentApplicationService.reviewInTx',
  },
  // feedback#reply 整条摘除（2026-10-12 全维度审查）：V36 已给 feedback_ticket 补
  // reply / replied_at / idempotency_key 三格，replyFeedback 把 body.reply() 传进
  // startHandlingFeedback / closeFeedback，FeedbackView 也下发 reply 与 repliedAt。
  // 原先"回复没有落点、只推进处理状态"的登记已不成立，页面据此显示的"处置说明当前不落库"
  // 是反向误导（管理员可能因此不填回复，而回复其实入库了）。
  {
    key: 'POST /api/v2/admin/feedback#state',
    kind: 'field',
    notice: '服务端把 RESOLVED 与 REJECTED 都收敛到同一个关单动作，结单原因当前不进入事实',
    evidence: 'V2AdminOperationController#replyFeedback',
  },
  {
    key: 'POST /api/v2/admin/announcements#audience',
    kind: 'field',
    notice: '受众（VERIFIED_ONLY/BOARD_ONLY）与 boardId 当前没有投递落点，服务端只按标题/正文发布',
    evidence: 'V2AdminOperationController#publishAnnouncement',
  },
  {
    // verification 一条已注销（§70）：它现在是网关 user subject 登记的可筛分量
    // （student_verification 的跨表推导值，六格恒有值），下拉走服务端筛选。
    key: 'GET /api/v2/admin/users#keyword',
    kind: 'filter',
    notice: '关键字筛选服务端不参与查询，本页只做本地筛选。这不是"还没来得及接"：账号表上手机号'
      + '只有 HMAC 索引与脱敏值，按掩码/密文列 LIKE 会把"猜完整手机号"变成一次可查询的枚举，'
      + '网关对这条是响亮拒绝（AdminFilter.hasKeyword 时直接 400），所以这一格长期留在浏览器里做',
    evidence: 'V2AdminReadController#users（AdminFilter 的 keyword 分量恒为 null）'
      + ' + JooqAdminReadGateway#filterPredicate 对未登记可搜列的拒绝分支',
  },
  {
    // 台账 §72：门禁 G 段扫出来的第一条真缺口——契约声明了这枚参数，处理器收了却没有任何分量用它。
    // 数据看板页（views/dashboard）已经建立并消费**响应里的** totals 七项与 tenants 行，
    // 但这枚查询参数本身依旧没被消费：登记的是"参数不参与查询"，不是"没有页面"。
    key: 'GET /api/v2/admin/stats/overview#topN',
    kind: 'filter',
    notice: 'topN 不参与查询：本路由只回本校口径（tenants 恒一行、truncated 恒 false）。数据看板页消费的是 '
      + 'totals 与 tenants 行本身；这枚"跨校明细条数上限"没有可截断的集合，传与不传返回完全一样，'
      + '页面因此不提供该控件。跨校明细必须显式走 '
      + 'CrossTenantReadGateway（要求给定学校集合，并落 CROSS_TENANT_READ 审计），'
      + '而"平台管理员在这条路由上该看到哪几所学校"是未决口径——所以这一格留在服务端之外，'
      + '等到口径定了再接，届时门禁会要求删掉本条',
    evidence: 'V2AdminReadController#statsOverview（参数表收了 topN，方法体的七个指标与 StatMetrics 里'
      + '没有任何分量用它）+ AdminQueryService#crossTenantStats（跨校读要求显式学校集合 + 落审计）',
  },
  {
    key: 'POST /api/v2/admin/exports#downloadUrl',
    kind: 'field',
    notice: '建单受理只回 QUEUED，downloadUrl 为空是事实：导出 worker 已装配（CSV 产物进对象存储、'
      + '签名地址带 30 分钟 TTL、过期任务自动转 EXPIRED），但契约只有 POST /admin/exports 一条路由，'
      + '没有任何取件路由能把已完成任务的签名地址交还客户端——取件路由属于契约侧（Agent A）的缺口',
    evidence: 'AdminExportJobWorker#download（已装配，待路由接线）+ openapi.yaml 只有 POST /admin/exports',
  },
  {
    key: 'POST /api/v2/admin/boards#description',
    kind: 'field',
    notice: '板块描述没有落点（board 表 V7 起就没有 description 列）：服务端对非空值 400 响亮拒绝，'
      + '建单表单因此不提供该输入框，而不是让管理员以为描述已保存',
    evidence: 'BoardApplicationService#create（非空 description → VALIDATION_FAILED）+ JooqBoardRepository#insert（无该列）',
  },
  {
    key: 'POST /api/v2/admin/activities#location',
    kind: 'field',
    notice: '活动地点没有落点（activity 表没有 location 列）：服务端对非空值 400 响亮拒绝，'
      + '建单表单因此不提供该输入框',
    evidence: 'ActivityApplicationService#create（非空 location → VALIDATION_FAILED）+ V7 迁移 activity 列集',
  },
  {
    key: 'POST /api/v2/admin/activities#coverMediaId',
    kind: 'field',
    notice: '活动封面没有落点（activity 表没有封面列）：服务端对非空值 400 响亮拒绝，'
      + '建单表单因此不提供该输入框',
    evidence: 'ActivityApplicationService#create（非空 coverMediaId → VALIDATION_FAILED）+ V7 迁移 activity 列集',
  },
  {
    key: 'POST /api/v2/admin/announcements#Idempotency-Key',
    kind: 'field',
    notice: '公告写操作服务端不按 Idempotency-Key 去重：同一个键提交两次会落两条公告事实，客户端的键复用在这里没有防重效果',
    evidence: 'V2AdminOperationController#publishAnnouncement（真进程复现：同键两次 201，列表两行）',
  },
  {
    key: 'POST /api/v2/admin/verifications/approve#expiresAt',
    kind: 'field',
    notice: '管理员填的认证有效期在 Web 边界就被丢弃（ReviewCommand 只有 note/expectedVersion/otpCode 三样业务分量），'
      + '通过一律落服务端默认有效期 ⇒ 弹窗不提供该输入框，而不是让管理员以为日期生效了',
    evidence: 'V2AdminVerificationController#approve → StudentVerificationApplicationService.ReviewCommand'
      + '（真进程复现：请求体带 "expiresAt":"2027-06-30"，落库 expires_at = verified_at + 1 年）',
  },
  {
    // §74 出参对账抓出来的两格：契约声明了、服务端从来不发。与上面那条 POST#audience 是同一件事的
    // 两侧（写侧收下不落，读侧因此没有可发的事实），这里单独占一个键是因为门禁按 GET 的坐标追问。
    key: 'GET /api/v2/admin/announcements#audience',
    kind: 'field',
    notice: '公告列表不下发 audience：受众既没有落库列也没有投递落点（写侧那条 POST#audience 就是原因），'
      + '页面因此不提供"受众"这一列——它不是一格"暂时为空的值"，而是服务端根本没有这个事实',
    evidence: 'V2AdminReadController#announcementView（视图记录里没有 audience 分量）'
      + ' + V2AdminOperationController#publishAnnouncement（写侧收下 audience 但不落列）',
  },
  {
    key: 'GET /api/v2/admin/ratings#appealState',
    kind: 'field',
    notice: '评价列表不下发 appealState：课程评价这一列没有申诉事实源（OPEN/UPHELD 那套词汇属于内容举报单 '
      + 'content_report，不是 course_rating 的列），页面不提供"申诉中/申诉成立"筛选或标签。'
      + '注意契约里那格的历史大小写是 UPHeld（不是 UPHELD），真要接上时必须按契约拼',
    evidence: 'V2AdminReadController#ratingsView + V2AdminModerationController#toView'
      + '（两处视图记录都没有 appealState 分量）；对照 JooqContentReportRepository 的 OPEN→UPHELD/REJECTED（另一张表）',
  },
  // 订单处置的仲裁两格对**跑腿**行不可用：跑腿域没有仲裁用例（ErrandApplicationService 无任何
  // arbitration 方法），V2AdminOrderController 对该 bizType 直接 VALIDATION_FAILED 400。二手行可用。
  {
    key: 'POST /api/v2/admin/orders#RULE_ARBITRATION@ERRAND',
    kind: 'action',
    notice: '跑腿订单没有仲裁用例（骑手收入随完成动作自动投递结算，不存在可裁决的争议案）：'
      + '服务端对该 bizType 直接 400，本页对跑腿行不放「仲裁裁决」按钮',
    evidence: 'V2AdminOrderController#orderAction 的 case RULE_ARBITRATION, EXECUTE_ARBITRATION '
      + '→ ErrorCode.VALIDATION_FAILED（ErrandApplicationService 无任何 arbitration 方法）',
  },
  {
    key: 'POST /api/v2/admin/orders#EXECUTE_ARBITRATION@ERRAND',
    kind: 'action',
    notice: '跑腿订单没有仲裁用例：服务端对该 bizType 直接 400，本页对跑腿行不放「执行裁决」按钮',
    evidence: 'V2AdminOrderController#orderAction 的 case RULE_ARBITRATION, EXECUTE_ARBITRATION '
      + '→ ErrorCode.VALIDATION_FAILED（ErrandApplicationService 无任何 arbitration 方法）',
  },
]

// Export retrieval is implemented by GET /api/v2/admin/exports/{jobId}; keep
// the historical key out of the active capability surface even if an older
// generated copy of this registry still contains the record.
const RETIRED_KEYS = new Set(['POST /api/v2/admin/exports#downloadUrl'])
const ACTIVE_GAPS = GAPS.filter((gap) => !RETIRED_KEYS.has(gap.key))
const BY_KEY = new Map(ACTIVE_GAPS.map((gap) => [gap.key, gap]))

export function capabilityGap(key: string): CapabilityGap | undefined {
  return BY_KEY.get(key)
}

/** 禁用控件用：有缺口 = 给出文案；没有 = undefined（控件照常可用）。 */
export function capabilityNotice(key: string): string | undefined {
  return BY_KEY.get(key)?.notice
}

export function isBlockedAction(key: string): boolean {
  const gap = BY_KEY.get(key)
  return gap !== undefined && gap.kind === 'action'
}

/** 登记表本身要能被审计：全量条目按 key 稳定排序输出，供"能力缺口"面板与巡检脚本消费。 */
export function allCapabilityGaps(): readonly CapabilityGap[] {
  return [...ACTIVE_GAPS].sort((left, right) => (left.key < right.key ? -1 : left.key > right.key ? 1 : 0))
}

/** 管理动作的键：`POST /api/v2/admin/users#DISABLE`。 */
export function userActionKey(action: string): string {
  return `POST /api/v2/admin/users#${action}`
}

export function orderActionKey(action: string, bizType: string): string {
  const base = `POST /api/v2/admin/orders#${action}`
  return bizType === 'ERRAND' ? `${base}@ERRAND` : base
}

export function pageActionKey(action: string): string {
  return `POST /api/v2/admin/pages#${action}`
}
