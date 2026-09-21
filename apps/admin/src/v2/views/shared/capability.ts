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
  // C4 切片一已把公告/页面/活动/评价/反馈五条 state 筛选接进 SQL（AdminReadGateway.AdminFilter），
  // 对应条目按本文件的规矩整条删除；contents、orders、users、courses 四条还在下面，
  // 因为它们的参数不止 state 一个（reviewOnly / bizType / verification / keyword）。
  {
    // 台账 §41：会话吊销与版主授予/回收已装配（各落一行 operation_audit），三条登记同步摘掉。
    key: 'POST /api/v2/admin/users#RESET_CREDENTIAL',
    kind: 'action',
    notice: '唯一的改密入口是本人自助 changePassword（要求当前密码）；'
      + '服务端没有向用户投递临时凭据的出站通道，管理员设一个新密码等于造一个没人能登录的账号',
    evidence: 'V2AdminModerationController#actOnUser',
  },
  {
    key: 'POST /api/v2/admin/users#durationMinutes',
    kind: 'field',
    notice: '封禁时长服务端不参与裁决（BanCommand 只有 reason/otpCode），一律按永久封禁处理',
    evidence: 'V2AdminModerationController#actOnUser → IdentityApplicationService.BanCommand',
  },
  {
    key: 'POST /api/v2/admin/orders#FORCE_RELEASE_ESCROW@ERRAND',
    kind: 'action',
    notice: '跑腿没有独立放款入口：骑手收入随完成动作自动投递结算命令',
    evidence: 'V2AdminOrderController#errand',
  },
  {
    key: 'POST /api/v2/admin/users#DISABLE@SELF',
    kind: 'action',
    notice: '服务端拒绝对自己的账号执行封禁/解封（403），本页对本人那一行不放按钮',
    evidence: 'IdentityApplicationService#ban（self 谓词）',
  },
  {
    key: 'POST /api/v2/admin/boards',
    kind: 'action',
    notice: '板块管理用例尚未装配（BoardApplicationService 未落地），新建恒 503',
    evidence: 'V2AdminOperationController#createBoard',
  },
  {
    key: 'GET /api/v2/admin/boards',
    kind: 'action',
    notice: '板块列表在服务端必然 500：投影引用 board.created_at，而 V1~V23 迁移里 board 表没有这一列（真进程复现，trace 见台账）',
    evidence: 'JooqAdminReadGateway#fetch(BAD_SQL) → V2AdminReadController#boards',
  },
  {
    key: 'POST /api/v2/admin/activities',
    kind: 'action',
    notice: '活动管理用例尚未装配（活动目前是内容域的一种展示形态），新建恒 503',
    evidence: 'V2AdminOperationController#createActivity',
  },
  {
    key: 'GET /api/v2/admin/activities',
    kind: 'action',
    notice: '活动列表在服务端必然 500：投影引用 activity.created_at，而 V1~V23 迁移里 activity 表没有这一列（真进程复现，trace 见台账）',
    evidence: 'JooqAdminReadGateway#fetch(BAD_SQL) → V2AdminReadController#activities',
  },
  {
    key: 'POST /api/v2/admin/pages#OFFLINE',
    kind: 'action',
    notice: '页面下线走渲染 worker 回收，没有同步用例入口',
    evidence: 'V2AdminOperationController#releasePage',
  },
  {
    key: 'POST /api/v2/admin/courses#CSV',
    kind: 'action',
    notice: 'CSV 解析器尚未装配，请使用 JSON 行数组导入',
    evidence: 'V2AdminOrderController#importCourses',
  },
  {
    key: 'POST /api/v2/admin/ratings#EDITED',
    kind: 'action',
    notice: '评价正文不可由管理员改写，仅支持隐藏/恢复',
    evidence: 'V2AdminModerationController#moderateRating',
  },
  {
    key: 'POST /api/v2/admin/contents#notifyAuthor',
    kind: 'field',
    notice: 'notifyAuthor 服务端收下但不参与裁决（内容处置不据此发通知），一律按契约缺省 true 发送',
    evidence: 'V2AdminModerationController#ContentModerationRequest（全仓无读取方）',
  },
  {
    key: 'POST /api/v2/admin/feedback#reply',
    kind: 'field',
    notice: '回复正文当前没有落点（FeedbackTicket 无回复列），服务端只推进处理状态',
    evidence: 'V2AdminOperationController#replyFeedback',
  },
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
    key: 'GET /api/v2/admin/users#verification',
    kind: 'filter',
    notice: '认证状态筛选服务端不参与查询（无事实源列），本页只做本地筛选',
    evidence: 'V2AdminReadController#users → AdminQueryService.listWithinTenant',
  },
  {
    key: 'GET /api/v2/admin/users#keyword',
    kind: 'filter',
    notice: '关键字筛选服务端不参与查询，本页只做本地筛选',
    evidence: 'V2AdminReadController#users → AdminQueryService.listWithinTenant',
  },
  {
    key: 'GET /api/v2/admin/contents#state',
    kind: 'filter',
    notice: '内容状态/仅看待审两个参数服务端当前不参与查询，本页只做本地筛选',
    evidence: 'V2AdminReadController#contents → AdminQueryService.listWithinTenant',
  },
  {
    key: 'GET /api/v2/admin/courses#keyword',
    kind: 'filter',
    notice: '课程关键字筛选服务端不参与查询，本页只做本地筛选',
    evidence: 'V2AdminReadController#courses → coursesView(不带 keyword)',
  },
  {
    key: 'GET /api/v2/admin/orders#bizType',
    kind: 'filter',
    notice: '业务类型与订单状态两个参数服务端当前不参与查询，本页只做本地筛选',
    evidence: 'V2AdminReadController#orders → AdminQueryService.listWithinTenant',
  },
  {
    key: 'POST /api/v2/admin/exports#PAYMENTS',
    kind: 'action',
    notice: '支付流水没有管理端读主体（只有对账视图，不能按导出所需的游标分页），服务端 503',
    evidence: 'V2AdminOperationController.ExportResource#PAYMENTS → JooqAdminReadGateway#subjectTypes',
  },
  {
    key: 'POST /api/v2/admin/exports#LEDGER',
    kind: 'action',
    notice: '总账分录未登记为可按学校收窄的可分页主体，服务端 503',
    evidence: 'V2AdminOperationController.ExportResource#LEDGER → JooqAdminReadGateway#subjectTypes',
  },
  {
    key: 'POST /api/v2/admin/exports#VERIFICATIONS',
    kind: 'action',
    notice: '认证队列走 V2AdminVerificationController 的专用列表，没有接进通用导出的游标口径，服务端 503',
    evidence: 'V2AdminOperationController.ExportResource#VERIFICATIONS',
  },
  {
    key: 'POST /api/v2/admin/exports#AUDIT_LOGS',
    kind: 'action',
    notice: '审计行由 OperationAuditGateway 读，没有接进通用导出的游标口径，服务端 503（本页的查询/筛选不受影响）',
    evidence: 'V2AdminOperationController.ExportResource#AUDIT_LOGS',
  },
  {
    key: 'POST /api/v2/admin/exports#downloadUrl',
    kind: 'field',
    notice: '任务受理只回 QUEUED：服务端没有导出 worker（runExportJob 无生产调用方），契约也没有任何取件路由，'
      + '所以 downloadUrl 今天恒为空——按"事后能取到件"理解就会等一个不会来的文件',
    evidence: 'AdminQueryService#runExportJob（全仓仅测试调用）+ openapi.yaml 只有 POST /admin/exports',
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
]

const BY_KEY = new Map(GAPS.map((gap) => [gap.key, gap]))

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
  return [...GAPS].sort((left, right) => (left.key < right.key ? -1 : left.key > right.key ? 1 : 0))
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
