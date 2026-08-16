// @feige/shared-types — 前后端共享类型定义

// ========== 统一响应格式 ==========
export interface CommonResult<T = unknown> {
  code: number
  message: string
  data: T
  timestamp: number
}

// ========== 分页结果 ==========
export interface PageResult<T> {
  list: T[]
  total: number
  page: number
  pageSize: number
  hasMore: boolean
}

// ========== 用户相关 ==========
export interface UserVO {
  id: string
  nickname: string
  nickName?: string
  avatarUrl: string | null
  headimgUrl?: string
  gender: 0 | 1 | 2
  sex?: number
  city: string | null
  introduction: string | null
  score: number
  state: UserState
  schoolId: number | null
  schoolName: string | null
  isVip: boolean
  vipExpireAt: string | null
  createdAt: string
  homepageView?: number
  stuNum?: string
}

export enum UserState {
  NORMAL = 0,
  MUTED = 1,
  BANNED = 2,
}

export interface AuthResult {
  user: UserVO
  accessToken: string
  refreshToken: string
  expiresIn: number
}

// ========== 帖子相关 ==========
export interface ContentVO {
  id: string
  userId: string
  userNickname: string
  userAvatar: string | null
  plateId: number
  plateName: string
  schoolId: number
  schoolName: string
  title: string
  text: string
  images: string[]
  type: ContentType
  state: ContentState
  visibleRange: VisibleRange
  upNum: number
  commentNum: number
  collectNum: number
  shareNum: number
  isLiked: boolean
  isCollected: boolean
  isAnonymous: boolean
  location: string | null
  createdAt: string
  updatedAt: string
}

export interface ContentDetailVO extends ContentVO {
  comments: CommentVO[]
  authorInfo: UserVO
  relatedContents: ContentVO[]
}

export enum ContentType {
  NORMAL = 0,
  VOTE = 1,
  VIDEO = 2,
  ANONYMOUS = 3,
}

export enum ContentState {
  NORMAL = 0,
  FOLDED = 1,
  PENDING_REVIEW = 2,
  TAKEN_DOWN = 3,
}

export enum VisibleRange {
  ALL = 0,
  SCHOOL_ONLY = 1,
  FRIENDS_ONLY = 2,
}

// ========== 评论相关 ==========
export interface CommentVO {
  id: string
  contentId: string
  userId: string
  userNickname: string
  userAvatar: string | null
  parentId: string | null
  text: string
  images: string[]
  upNum: number
  replyNum: number
  isLiked: boolean
  floor: number
  createdAt: string
  replies?: CommentVO[]
}

// ========== 消息相关 ==========
export interface MessageVO {
  id: string
  type: MessageType
  fromUserId: string
  fromUserNickname: string
  fromUserAvatar: string | null
  toUserId: string
  title: string
  content: string
  isRead: boolean
  createdAt: string
}

export enum MessageType {
  SYSTEM = 0,
  COMMENT = 1,
  LIKE = 2,
  FOLLOW = 3,
  ERRAND = 4,
  PAYMENT = 5,
}

// ========== 跑腿相关 ==========
export interface ErrandVO {
  id: string
  userId: string
  userNickname: string
  userAvatar: string | null
  schoolId: number
  schoolName: string
  title: string
  description: string
  fee: number
  status: ErrandStatus
  type: ErrandType
  pickupLocation: string
  deliveryLocation: string
  riderId: string | null
  riderNickname: string | null
  createdAt: string
  acceptedAt: string | null
  completedAt: string | null
}

// S13修复: 与Java端 ErrandOrderState 枚举值对齐
export enum ErrandStatus {
  PENDING = 0,
  ACCEPTED = 2,
  FINISHED = 5,
  APPEALING = 7,
  CANCELLED = 10,
}

export enum ErrandType {
  DELIVERY = 0,
  PURCHASE = 1,
  OTHER = 2,
}

// ========== 二手交易 ==========
export interface SecondhandVO {
  id: string
  userId: string
  userNickname: string
  userAvatar: string | null
  schoolId: number
  schoolName: string
  title: string
  description: string
  price: number
  originalPrice: number | null
  images: string[]
  category: string
  condition: string
  status: SecondhandStatus
  createdAt: string
}

export enum SecondhandStatus {
  ON_SALE = 0,
  RESERVED = 1,
  SOLD = 2,
  REMOVED = 3,
}

// ========== 支付相关 ==========
export interface PaymentOrderVO {
  id: string
  orderNo: string
  userId: string
  type: PaymentType
  amount: number
  status: PaymentStatus
  channel: PaymentChannel
  createdAt: string
  paidAt: string | null
  description: string
}

export enum PaymentType {
  RECHARGE = 0,
  VIP = 1,
  ERRAND = 2,
  SECONDHAND = 3,
  WITHDRAW = 4,
}

export enum PaymentStatus {
  PENDING = 0,
  PAID = 1,
  FAILED = 2,
  REFUNDED = 3,
  CANCELLED = 4,
}

export enum PaymentChannel {
  WECHAT = 0,
  TIANQUE = 1,
}

// ========== AI 相关 ==========
export interface AiChatVO {
  id: string
  role: 'user' | 'assistant'
  content: string
  createdAt: string
}

export interface AiSearchResult {
  query: string
  results: ContentVO[]
  answer: string
  sources: { title: string; url: string; snippet: string }[]
}

// ========== 学校配置 ==========
export interface SchoolVO {
  id: number
  name: string
  logo: string
  province: string
  city: string
  isCertified: boolean
  studentCount: number
  themeColor: string
}

// ========== API 请求参数 ==========
export interface ContentQuery {
  plateId?: number
  schoolId?: number
  type?: ContentType
  keyword?: string
  sort?: 'latest' | 'hottest' | 'essence'
  page: number
  pageSize: number
}

export interface PublishContentDTO {
  plateId: number
  schoolId: number
  title: string
  text: string
  images: string[]
  type: ContentType
  visibleRange: VisibleRange
  isAnonymous: boolean
  location?: string
}
