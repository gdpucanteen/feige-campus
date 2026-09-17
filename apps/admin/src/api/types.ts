/**
 * API 响应类型定义
 * 消除 as any / unknown 类型逃逸，为所有 API 提供强类型契约
 */

// ============ 通用类型 ============

export interface BaseEntity {
  id: string
  createTime?: string
  updateTime?: string
}

// ============ 用户相关 ============

export interface User extends BaseEntity {
  userId: string
  nickName: string
  avatarUrl?: string
  sex?: number
  scores?: number
  userState?: number
  userType?: number
  schoolId?: number
  phone?: string
  openId?: string
  plateNum?: number
  homepageView?: number
  lastLoginTime?: string
}

export interface AdminUser extends BaseEntity {
  userId: string
  username: string
  nickname: string
  avatarUrl?: string
  role?: string
  schoolId?: number
  userState?: number
}

// ============ 内容相关 ============

export interface Content extends BaseEntity {
  contentId: string
  title: string
  content: string
  nickName?: string
  userId?: string
  plateId?: string
  schoolId?: number
  contentType?: number
  contentState?: number
  readNum?: number
  likeNum?: number
  commentNum?: number
  informNum?: number
  imgs?: string
  video?: string
}

export interface Comment extends BaseEntity {
  commentId: string
  contentId: string
  userId: string
  nickName?: string
  avatarUrl?: string
  content: string
  parentId?: string
  likeNum?: number
  isLike?: boolean
}

export interface Plate extends BaseEntity {
  plateId: string
  plateName: string
  plateIcon?: string
  plateDesc?: string
  schoolId?: number
  cateId?: number
  postNum?: number
  joined?: boolean
}

// ============ 跑腿/二手/组局 ============

export interface ErrandOrder extends BaseEntity {
  id: string
  orderTitle: string
  orderContent: string
  orderCost?: number
  orderState?: number
  orderKind?: string
  orderStartPlace?: string
  orderEndPlace?: string
  orderImg?: string
  publisherId?: string
  applicantId?: string
  schoolId?: number
}

export interface Secondhand extends BaseEntity {
  id: string
  orderTitle: string
  orderContent: string
  orderCost?: number
  orderState?: number
  orderKind?: string
  orderImg?: string
  publisherId?: string
  schoolId?: number
}

export interface Party extends BaseEntity {
  id: string
  partyTitle: string
  partyContent: string
  partyKind?: string
  partyState?: number
  maxNum?: number
  joinNum?: number
  publisherId?: string
  schoolId?: number
}

// ============ 支付相关 ============

export interface PayRecord extends BaseEntity {
  id: string
  userId: string
  orderNum: string
  amount?: number
  payType?: string
  payState?: number
  payKind?: string
  transactionId?: string
  refundAmount?: number
  refundNum?: string
}

// ============ 页面装修 ============

export interface PageTemplate extends BaseEntity {
  id: string
  pageName: string
  pageKey: string
  pageType: number
  schema?: string
  schoolId?: number
  status?: number
  version?: number
  draftVersionId?: string
  publishedVersionId?: string
  publishedAt?: string
}

export interface PageTemplateRevision extends BaseEntity {
  templateId: string
  revisionNo: number
  schema: string
  schemaHash: string
  source: 'SAVE' | 'ROLLBACK' | 'MIGRATION' | string
  validationState: 'VALID' | 'UNVERIFIED' | 'INVALID' | string
  createdBy?: string
  createdAt?: string
}

/** 云端模板库模板（pm-editor P1-6，bbs_page_builder_template） */
export interface PageBuilderTemplate extends BaseEntity {
  id: string
  name: string
  description?: string
  /** 已通过服务端 canonicalSchema 校验的完整 schema JSON */
  schema: string
  thumbUrl?: string
  creatorId?: string
  schoolId?: number
  isOfficial?: number
}

/** 真机预览 schema（pm-editor P1-7） */
export interface PagePreviewSchema {
  pageId: string
  pageName?: string
  pageKey?: string
  source: 'draft' | 'published' | 'legacy' | string
  revisionId?: string
  schema: string
}

export interface PageTemplateDraftResult {
  template: PageTemplate
  revision: PageTemplateRevision
}

export interface PageTemplateReleaseResult {
  releaseId: string
  templateId: string
  revisionId: string
  version: number
  state: 'PENDING' | 'SUCCEEDED' | 'FAILED' | string
}

// ============ 报名活动 ============

export interface SignUpActivity extends BaseEntity {
  activityId: string
  activityName: string
  activityDesc?: string
  ownerId: string
  kind?: number
  state?: number
  schoolId?: number
  alumniOnly?: number
  maxNum?: number
  joinNum?: number
  startTime?: string
  endTime?: string
  location?: string
}

// ============ 题库管理 ============

export interface ExamineQuestion {
  id?: string | number
  schoolId?: number
  question: string
  options: string
  correctAnswer?: string
  isActive?: number
  createTime?: string
}

// ============ 拉黑记录 ============

export interface BlockRecord {
  id: string
  userId: string
  targetId: string
  targetState: number
  createTime?: string
  updateTime?: string
}

// ============ 信息卡片 ============

export interface InfoCard {
  id?: string | number
  schoolId?: number
  title: string
  content?: string
  kind?: number
  imageUrl?: string
  linkUrl?: string
  sort?: number
  state?: number
  createTime?: string
}

// ============ VIP 会员 ============

export interface VipRecord {
  id: string
  userId: string
  vipType?: number
  startTime?: string
  expireTime?: string
  state?: number
  createTime?: string
  updateTime?: string
}

// ============ 活动管理 ============

export interface Activity {
  activityId?: string
  activityName?: string
  activityDesc?: string
  ownerId?: string
  ownerName?: string
  kind?: number
  state?: number
  schoolId?: number
  alumniOnly?: number
  maxNum?: number
  joinNum?: number
  startTime?: string
  endTime?: string
  location?: string
}

// ============ 广告管理 ============

export interface AdRecord {
  id?: string | number
  schoolId?: number
  title: string
  imageUrl?: string
  linkUrl?: string
  showPosition?: string
  sort?: number
  state?: number
  startTime?: string
  endTime?: string
}

// ============ 通用表格/响应类型（替代 any） ============

/**
 * 通用表格行类型 — 用于管理后台 CRUD 列表/表单场景。
 * 值类型使用 any 以兼容 Element Plus v-model 双向绑定（el-input/el-select/el-switch 等），
 * 否则联合类型 string|number|boolean|null 在 vue-tsc 严格模式下会导致数百个类型错误。
 * 在需要类型安全的关键路径（API 返回值）应使用具体接口替代。
 */
// eslint-disable-next-line @typescript-eslint/no-explicit-any
export type TableRecord = Record<string, any>

/**
 * CRUD 视图行类型 — 用于管理后台 CRUD 列表页。
 * 兼容 Element Plus v-model 绑定和 PageResult 断言场景。
 * 值类型放宽为 string | number | boolean | null | unknown[] | object，
 * 覆盖实际运行时可能出现的所有数据形态。
 */
export interface CrudRow {
  [key: string]: string | number | boolean | null | unknown[] | object
}

/** 页面编辑器 Block 数据类型 */
export interface BlockData {
  id: string
  type: string
  props: TableRecord
}

// ============ 管理端新增接口 VO 类型（对齐后端实体/Map 字段） ============

/** 管理端积分流水行 — 对齐后端 ScoreRecord 实体（AdminScoreController GET /v1/admin/score/records） */
export interface AdminScoreRecord {
  id: number
  userId: string
  /** 事件类型，对齐后端 SCORE_RULES（1发帖/2评论/3被赞/4每日活跃/5被关注/6签到/8支付返积分/9邀请新用户） */
  actionType: number
  relatedId?: string
  /** 积分变动值（正为加分为扣） */
  changeNum: number
  /** 变动后积分 */
  newScore?: number
  createTime?: string
  updateTime?: string
}

/** 邀请码抽奖参与者 — 对齐后端 InviteCodeParticipant 实体（AdminInviteCodeController GET /v1/admin/invite-code/{lotteryId}/participants） */
export interface InviteCodeParticipant {
  id: string
  lotteryId: string
  userId: string
  /** 用户专属邀请码 */
  invitationCode?: string
  /** 是否已输入过邀请码: 0=否, 1=是 */
  haveInvited?: number
  inviterUserId?: string
  /** 拥有的抽奖码数量 */
  tokenCount?: number
  /** 0=未中奖, 1=中奖 */
  isWinner?: number
  createTime?: string
  updateTime?: string
}

/** 七日情侣配对 — 对齐后端 SevenDayCouple 实体（AdminSevenDayController GET /v1/admin/seven-day/couples） */
export interface SevenDayCouple {
  id: string
  schoolId?: number
  batchNum?: string
  boyUserId?: string
  boyNickname?: string
  girlUserId?: string
  girlNickname?: string
  /** 空或 1（提前配对标记） */
  coupleName?: string
  /** 1=心动广场配对, null=系统配对 */
  squarePair?: number
  createTime?: string
  updateTime?: string
}

/** AI Token 按用户用量行 — AdminMonitorController GET /v1/admin/ai-token/usage 返回的 Map 字段 */
export interface AITokenUsageRow {
  userId: string
  nickname?: string
  /** 当前余额（后端 tokenNum） */
  balance?: number
  /** 累计充值（BigDecimal 序列化后可能为字符串） */
  totalRecharge?: number | string
  /** 累计消费 */
  totalConsume?: number | string
  updateTime?: string
}
