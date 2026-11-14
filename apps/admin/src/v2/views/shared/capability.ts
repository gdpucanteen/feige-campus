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
  // 补上事实源并摘掉那条登记；§32 又把 users 的 keyword 接到 account.display_name（只搜明文昵称，
  // 手机号 HMAC 列不参与 LIKE）。§33 把 stats/overview 的 topN 从契约与控制器整条删除：
  // 它从未参与查询，留着就是一枚"传了也没用"的假参数；今天没有 filter 类在册缺口。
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
  // 二手三条 anonymousAvatar 已摘除（第二十八节）：管理端队列/详情/审核回执的 seller 快照
  // 已带 anonymous=true + anonymousName/anonymousAvatar，persona 由与公开侧同一枚
  // (卖家, 学校) pseudonymId 确定性派生，不依赖 secondhand_listing 的 persona 列。
  {
    key: 'POST /api/v2/admin/users#DISABLE@SELF',
    kind: 'action',
    notice: '服务端拒绝对自己的账号执行封禁/解封（403），本页对本人那一行不放按钮',
    evidence: 'IdentityApplicationService#ban（self 谓词）',
  },
  // contents#notifyAuthor 已摘除（第二十五节）：通过/拒绝对话框提供「通知作者」开关，
  // false 时服务端只落审核流水、不发审核结果通知（ContentApplicationService#reviewInTx 的 if 分支）。
  // feedback#reply / feedback#state 两条都已摘除：
  //  - reply 自 V36 起有落点（feedback_ticket.reply_ciphertext + replied_at）；
  //  - 结单结论自 V166 起落到 feedback_ticket.outcome（RESOLVED/REJECTED），
  //    两个动作不再被服务端收敛成同一个无差别 CLOSED，Feedback.outcome 也回显给两端。
  // 页面因此可以同时给出「结单（已解决）」与「驳回」两个按钮，各自传真实 state。
  // users#keyword 已摘除（第三十二节）：服务端 `GET /admin/users` 真把 keyword 穿进查询，
  // 只搜 account.display_name 这一列明文；phone_hmac_index 是 HMAC 掩码列，可搜列里永远没有它。
  {
    key: 'POST /api/v2/admin/exports#downloadUrl',
    kind: 'field',
    notice: '建单受理只回 QUEUED，downloadUrl 为空是事实：导出 worker 已装配（CSV 产物进对象存储、'
      + '签名地址带 30 分钟 TTL、过期任务自动转 EXPIRED），但契约只有 POST /admin/exports 一条路由，'
      + '没有任何取件路由能把已完成任务的签名地址交还客户端——取件路由属于契约侧（Agent A）的缺口',
    evidence: 'AdminExportJobWorker#download（已装配，待路由接线）+ openapi.yaml 只有 POST /admin/exports',
  },
  {
    key: 'POST /api/v2/admin/activities#coverMediaId',
    kind: 'field',
    notice: '活动封面没有落点（activity 表没有封面列）：服务端对非空值 400 响亮拒绝，'
      + '建单表单因此不提供该输入框',
    evidence: 'ActivityApplicationService#create（非空 coverMediaId → VALIDATION_FAILED）+ V7 迁移 activity 列集',
  },
  // announcements#Idempotency-Key 已摘除（第二十六节）：创建公告在服务端按
  // 操作者 + 本校 + announcements.create + 键值落幂等记录，同键同体重放返回首次公告、
  // 同键不同体 409 IDEMPOTENT_KEY_REUSED；创建/发布/完成标记同事务提交。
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
const RETIRED_KEYS = new Set([
  'POST /api/v2/admin/exports#downloadUrl',
  // V161 已补：activity.cover_media_id 真列 + 媒体门禁 + 管理端三步上传/换图/清空 + 用户端现签渲染。
  'POST /api/v2/admin/activities#coverMediaId',
])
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
