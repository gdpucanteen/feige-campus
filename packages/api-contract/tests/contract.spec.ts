/**
 * V2 契约门禁（主执行文档 附录B Task 5 交付物 B）。
 *
 * 这些用例不是为了"文档能解析"，而是把 7 条协议规则变成会失败的断言：
 *  (i)   路径全集与路由表一致（不多不少）
 *  (ii)  没有任何 path 含 /v1，一律 /api/v2 前缀
 *  (iii) 所有 2xx 列表响应都是 { items, nextCursor, hasMore }，且不存在 page/size/offset
 *  (iv)  任何 requestBody（含全部嵌套 schema）都不得出现 schoolId 属性
 *  (v)   金额字段一律 integer + 同级 currency；时间一律 RFC3339
 *  (vi)  每个写操作都声明 required 的 Idempotency-Key 头（唯一例外：供应商回调，且例外清单封闭）
 *  (vii) 所有 4xx/5xx 响应引用 $Error
 * 另加：错误码目录与 server-v2 ErrorCode 双向对齐、错误信封与 ApiErrorEnvelope 字段对齐、
 *       事件目录与 EventKind 双向对齐、X-Client-Version/角色/公开面声明齐备、TS 生成物覆盖路由表。
 */
import { existsSync, readFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { describe, expect, it } from 'vitest'
import { parse } from 'yaml'

type Json = Record<string, unknown>
type HttpMethod = 'get' | 'post' | 'put' | 'patch' | 'delete'

const HERE = dirname(fileURLToPath(import.meta.url))
const ROOT = join(HERE, '..')
const REPO = join(ROOT, '..', '..')

const doc = parse(readFileSync(join(ROOT, 'openapi.yaml'), 'utf8')) as Json

it('二手校区目录按服务端学校范围读写，更新要求版本和审计理由', () => {
  const paths = doc.paths as Json
  const admin = paths['/api/v2/admin/secondhand/campuses'] as Json
  const market = paths['/api/v2/secondhand/campuses'] as Json
  expect((admin.get as Json).operationId).toBe('adminGetSecondhandCampuses')
  expect((admin.put as Json).operationId).toBe('adminUpdateSecondhandCampuses')
  expect((market.get as Json).operationId).toBe('listSecondhandCampuses')
  const schemas = (doc.components as Json).schemas as Json
  const input = schemas.SecondhandCampusDirectoryUpdate as Json
  expect(input.required).toEqual(['expectedVersion', 'reason', 'campuses'])
  expect((input.properties as Json).campuses).toMatchObject({ maxItems: 32 })
})

it('二手商品校区兼容未归属存量，并可显式解除归属', () => {
  const schemas = (doc.components as Json).schemas as Record<string, { properties: Json; required?: string[] }>
  for (const schema of [schemas.SecondhandListing, schemas.SecondhandListingCreateRequest,
    schemas.SecondhandListingUpdateRequest]) {
    expect(schema.properties.campusId).toMatchObject({ $ref: '#/components/schemas/UuidV7' })
    expect(schema.required ?? []).not.toContain('campusId')
  }
  expect(schemas.SecondhandListingUpdateRequest.properties.clearCampus).toMatchObject({ type: 'boolean' })
  const operation = ((doc.paths as Json)['/api/v2/secondhand/listings'] as Json).get as Json
  expect(operation.parameters).toContainEqual(expect.objectContaining({ name: 'campusId', in: 'query' }))
})

it('二手渠道投诉策略的 channel 查询参数复用契约枚举', () => {
  const operation = ((doc.paths as Json)['/api/v2/admin/secondhand/channel-complaints/policy'] as Json).get as Json
  const parameters = operation.parameters as Json[]
  const channel = parameters.find((parameter) => parameter.name === 'channel')
  expect(channel).toBeDefined()
  expect(channel?.schema).toEqual({ $ref: '#/components/schemas/SecondhandChannelComplaintChannel' })
})

it('二手渠道投诉策略保存声明升级负责人失去权限时的 404', () => {
  const operation = ((doc.paths as Json)['/api/v2/admin/secondhand/channel-complaints/policy'] as Json).put as Json
  expect((operation.responses as Json)['404']).toEqual({ $ref: '#/components/responses/NotFound' })
})

it('成交记录兼容无快照的历史订单，原图仅提供可选的短时预览链接', () => {
  const schemas = (doc.components as Json).schemas as Record<string, { required: string[]; properties: Json }>
  const response = schemas.SecondhandOrderTermsResponse
  expect(response.required).toEqual(['terms'])
  expect(response.properties.listingSnapshot).toEqual({ $ref: '#/components/schemas/SecondhandOrderListingSnapshot' })
  expect(schemas.SecondhandOrderListingSnapshot.properties.images).toMatchObject({
    maxItems: 9,
    items: {
      additionalProperties: false,
      required: ['mediaId'],
      properties: { url: { type: 'string' }, expiresAt: { type: 'string', format: 'date-time' } },
    },
  })
})

it('订单风险只公开原因、层级、机器截止和受控回执状态', () => {
  const schemas = (doc.components as Json).schemas as Record<string, { properties: Json }>
  expect(schemas.AdminErrandOrderRow.properties.riskSignals).toMatchObject({
    type: 'array', items: { $ref: '#/components/schemas/AdminErrandRiskSignal' },
  })
  const signal = schemas.AdminErrandRiskSignal.properties
  expect(Object.keys(signal).sort()).toEqual(['factState', 'factUpdatedAt', 'kind', 'layer', 'machineDeadline'])
  expect(signal.factState).toMatchObject({ enum: [
    'COMMAND_MISSING', 'PENDING', 'APPLIED', 'REJECTED', 'SOURCE_FACTS_UNCONFIRMED', 'SOURCE_DISPUTE_OPEN', 'UNCONFIRMED',
  ] })
})

it('调度候选响应只允许公开身份和当次资格', () => {
  const schemas = (doc.components as Json).schemas as Json
  const row = schemas.AdminErrandRiderCandidate as Json
  expect(Object.keys(row.properties as Json).sort()).toEqual(['displayName', 'eligibilityReason', 'invitable', 'qualification', 'riderId'])
  expect(row.additionalProperties).toBe(false)
})

it('跑腿资金动作在订单管理入口独立授权，三个专用 POST 声明二次因子', () => {
  const paths = doc.paths as Json
  const parameters = (doc.components as Json).parameters as Json
  const generated = readFileSync(join(ROOT, 'generated/typescript/schema.d.ts'), 'utf8')
  const generatedAction = (name: unknown) => generated.split('    ' + name + ': {')[1]?.split('\n    };')[0]
  const schemas = (doc.components as Json).schemas as Json
  for (const name of ['ErrandDisputeResolveRequest', 'ErrandRiderDefaultRequest']) {
    expect.soft((schemas[name] as Json).required).toContain('approvalId')
    expect.soft(generated.split('        ' + name + ': {')[1]?.split('\n        };')[0]).toContain('approvalId:')
  }
  const disputeProperties = ((schemas.ErrandDisputeResolveRequest as Json).properties as Json)
  expect.soft((disputeProperties.upholdUser as Json).description).toContain('待确认期终止订单')
  expect.soft((schemas.AdminOrderActionRequest as Json).required).not.toContain('approvalId')
  const genericPath = paths['/api/v2/admin/orders'] as Json
  const generic = genericPath.post as Json
  expect.soft(genericPath.parameters).toContainEqual({ $ref: '#/components/parameters/MfaCode' })
  expect.soft(parameters.MfaCode).toMatchObject({ name: 'X-MFA-Code', in: 'header', required: false })
  expect.soft(generatedAction(generic.operationId)).toContain('"X-MFA-Code"?:')
  for (const key of ['refund', 'cancel', 'complete', 'retry-earnings']) {
    expect.soft(generic.description).toContain('errand.funds.' + key)
  }
  for (const [suffix, permission] of [
    ['dispute/resolve', 'resolve-dispute'], ['post-completion-dispute/resolve', 'resolve-dispute'],
    ['rider-default', 'rider-default'],
  ]) {
    const operation = (paths['/api/v2/admin/errand/orders/{id}/' + suffix] as Json).post as Json
    expect.soft(operation.description).toContain('errand.funds.' + permission)
    expect.soft(operation.parameters).toContainEqual({ $ref: '#/components/parameters/RequiredMfaCode' })
    expect.soft(parameters.RequiredMfaCode).toMatchObject({ name: 'X-MFA-Code', in: 'header', required: true })
    expect.soft(generatedAction(operation.operationId)).toContain('"X-MFA-Code":')
  }
})

it('学校发布工作区和认证开关使用独立输入，历史只读及本人动作限本人端点', () => {
  const schemas = (doc.components as Json).schemas as Json
  const request = schemas.SchoolAccessPolicyUpdateRequest as Json
  expect(request.required).toContain('expectedVersion')
  expect((request.properties as Json).studentVerificationEnabled).toMatchObject({type:'boolean'})
  const props = (schemas.SchoolPolicyWorkflowCommand as Json).properties as Json
  expect((props.operation as Json).enum).toEqual(['SAVE','PUBLISH','SCHEDULE','CANCEL','ROLLBACK'])
  expect((schemas.SchoolPolicyWorkflowCommand as Json).required).toEqual(expect.arrayContaining(['expectedVersion','expectedDraftVersion','reason']))
  const paths = doc.paths as Json
  expect(Object.keys(paths['/api/v2/auth/me/effective-actions'] as Json)).toContain('get')
  expect(paths['/api/v2/users/{id}/effective-actions']).toBeUndefined()
  const commands = paths['/api/v2/admin/schools/{id}/access-policy/workspace'] as Json
  expect((commands.post as Json)['x-roles']).toEqual(['SCHOOL_ADMIN','PLATFORM_ADMIN'])
})

it('论坛附件区分用途，受限的聚合分域和收藏条目保留可管理元数据', () => {
  const schemas = (doc.components as Json).schemas as Json
  const props = (schema: string) => (schemas[schema] as Json).properties as Json
  expect((props('MediaCreateRequest').purpose as Json).enum).toEqual(expect.arrayContaining(['FORUM_IMAGE', 'CONTENT_IMAGE', 'AVATAR', 'VERIFICATION_PROOF']))
  expect((props('AggregateSearchResponse').restrictions as Json).properties).toEqual({
    contents: { $ref: '#/components/schemas/SchoolActionDenialDetails' },
    users: { $ref: '#/components/schemas/SchoolActionDenialDetails' },
    goods: { $ref: '#/components/schemas/SchoolActionDenialDetails' },
  })
  const required = (schemas.FavoriteItem as Json).required
  expect(required).toEqual(expect.arrayContaining(['id', 'folderId', 'targetType']))
  expect(required).not.toContain('targetId')
})

it('AdminReport exposes the supported public report target types', () => {
  const schemas = (doc.components as Json).schemas as Json
  const properties = (schemas.AdminReport as Json).properties as Json
  expect((properties.targetType as Json).enum).toEqual(['CONTENT', 'COMMENT', 'USER', 'LISTING', 'DIRECT_MESSAGE'])
})

it('withdrawal status only exposes states backed by settlement facts', () => {
  const components = doc.components as Json
  const schemas = components.schemas as Json
  const status = schemas.WithdrawalStatus as Json
  expect(status.enum).toEqual(['REQUESTED', 'PAID', 'FAILED'])
})

it('ordinary errand request leaves the configurable fee floor to the current school policy', () => {
  const schemas = (doc.components as Json).schemas as Json
  const request = schemas.ErrandOrderCreateRequest as Json
  const fee = ((request.properties as Json).feeAmountMinor) as Json
  expect(fee.minimum).toBe(1)
  expect(String(fee.description)).toContain('minFeeMinor')
  expect(String(fee.description)).toContain('已付款的冻结运费')
  expect(String(fee.description)).toContain('卖家承担按当前重量档价')
  expect(String(fee.description)).not.toContain('按当前重量价目重新核定')
  expect(String(fee.description)).not.toContain('起送价 ¥2')
})

it('errand dispute terminal states expose the participant-visible ruling semantics', () => {
  const schemas = (doc.components as Json).schemas as Json
  const order = schemas.ErrandOrder as Json
  const status = ((order.properties as Json).disputeStatus) as Json

  expect(status.enum).toEqual(['NONE', 'OPEN', 'RESOLVED', 'REJECTED'])
  expect(String(status.description)).toContain('RESOLVED=支持用户')
  expect(String(status.description)).toContain('REJECTED=维持原判')
  expect(String(status.description)).toContain('不下发管理员处理理由')
})

it('ordinary errand create operation documents the dynamic fee range and platform cap', () => {
  const paths = doc.paths as Json
  const orders = paths['/api/v2/errand/orders'] as Json
  const create = orders.post as Json
  const description = String(create.description)

  expect(description).toContain('minFeeMinor~maxFeeMinor')
  expect(description).toContain('平台绝对上限 ¥100000')
  expect(description).toContain('已付款订单冻结运费')
  expect(description).toContain('当前重量档价')
  expect(description).not.toContain('必须落在起送价 ¥2')
})
const EVENTS_DIR = join(ROOT, 'events')
const ERROR_CODE_JAVA = join(REPO, 'server-v2', 'feige-kernel', 'src', 'main', 'java', 'com', 'feige', 'v2', 'kernel', 'error', 'ErrorCode.java')
const ENVELOPE_JAVA = join(REPO, 'server-v2', 'feige-contracts', 'src', 'main', 'java', 'com', 'feige', 'v2', 'contracts', 'api', 'ApiErrorEnvelope.java')
const EVENT_KIND_JAVA = join(REPO, 'server-v2', 'feige-contracts', 'src', 'main', 'java', 'com', 'feige', 'v2', 'contracts', 'event', 'EventKind.java')

/** 路由表 = 附录B 交给本契约的唯一权威清单，逐条手抄，不得由 openapi.yaml 反推。 */
const ROUTE_TABLE: Record<string, HttpMethod[]> = {
  '/api/v2/auth/register': ['post'],
  '/api/v2/auth/login': ['post'],
  // 2026-10-05 微信无感登陆（v1）：+post（weapp wx.login 无感直登；新客 409 NEED_PHONE 拉手机号授权）
  '/api/v2/auth/wechat/session': ['post'],
  '/api/v2/auth/refresh': ['post'],
  '/api/v2/auth/logout': ['post'],
  '/api/v2/auth/account': ['delete'],
  '/api/v2/auth/password': ['post'],
  '/api/v2/auth/mfa/enroll': ['post'],
  '/api/v2/auth/mfa/status': ['get'],
  '/api/v2/auth/mfa/verify': ['post'],
  '/api/v2/auth/sessions': ['get'],
  '/api/v2/auth/sessions/{id}': ['get', 'delete'],
  '/api/v2/auth/schools/switch': ['post'],
  '/api/v2/auth/me': ['get'],
  '/api/v2/verifications': ['post', 'get'],
  '/api/v2/verifications/me': ['get'],
  // 2026-09-29 批次：PENDING 认证的材料上传位重签（对象存储未装配 503）
  '/api/v2/verifications/{id}/evidence-upload-url': ['post'],
  // 2026-11-29 认证材料确认并冻结（POST，带 expectedVersion）
  '/api/v2/verifications/{id}/evidence/{evidenceVersion}/confirm': ['post'],
  // 2026-10-12 H5 同源代理写入认证材料（浏览器直传被页面 CSP 拦，服务端代写同一 evidenceRef）
  '/api/v2/verifications/{id}/evidence-bytes': ['post'],
  '/api/v2/admin/verifications': ['get'],
  '/api/v2/admin/verifications/{id}/approve': ['post'],
  '/api/v2/admin/verifications/{id}/reject': ['post'],
  '/api/v2/admin/verifications/{id}/revoke': ['post'],
  '/api/v2/admin/schools/{id}/access-policy': ['get', 'put'],
  '/api/v2/admin/schools/{id}/access-policy/workspace': ['get', 'post'],
  '/api/v2/admin/schools/{id}/access-policy/workspace/preview': ['post'],
  '/api/v2/auth/me/effective-actions': ['get'],
  '/api/v2/contents': ['post', 'get'],
  // 2026-10-31 作者中心：我的帖子（含审核中/驳回）+ 驳回后重新提交
  '/api/v2/contents/mine': ['get'],
  '/api/v2/contents/mine/{id}': ['get'],
  '/api/v2/contents/{id}/submit': ['post'],
  '/api/v2/contents/{id}': ['get', 'patch', 'delete'],
  '/api/v2/contents/{id}/repost': ['post'],
  // 2026-10-06 投票机制重建：+1 POST /contents/{id}/poll/vote（一人一票可改，V57 事实表）
  '/api/v2/contents/{id}/poll/vote': ['post'],
  // 2026-10-06 串文 v1：+1 GET /contents/{id}/thread（同作者线性追帖，V60 thread_root_id）
  '/api/v2/contents/{id}/thread': ['get'],
  '/api/v2/contents/{id}/reports': ['post'],
  '/api/v2/feed': ['get'],
  // 2026-10-06 批次：话题系统 v1 读路径（话题广场 + 话题内容流；后端 V2TopicController）
  '/api/v2/topics': ['get'],
  '/api/v2/topics/{id}/contents': ['get'],
  '/api/v2/users/{id}/profile': ['get'],
  '/api/v2/users/{id}/contents': ['get'],
  '/api/v2/contents/{id}/comments': ['post', 'get'],
  // 2026-11-30 论坛互动治理：真实/展示数修正与作者评论置顶；写操作均带幂等键。
  '/api/v2/contents/{contentId}/comments/{commentId}/pin': ['post'],
  '/api/v2/contents/{contentId}/comments/{commentId}/unpin': ['post'],
  '/api/v2/comments/{id}': ['delete'],
  '/api/v2/comments/{id}/context': ['get'],
  '/api/v2/comments/{id}/legacy-republish': ['post'],
  '/api/v2/comments/{id}/replies': ['post', 'get'],
  '/api/v2/comments/{id}/reports': ['post'],
  '/api/v2/reactions': ['post'],
  '/api/v2/reactions/{id}': ['delete'],
  '/api/v2/reactions/{targetType}/{targetId}/actors': ['get'],
  '/api/v2/favorites/folders': ['get', 'post'],
  '/api/v2/favorites/folders/{id}': ['patch', 'delete'],
  '/api/v2/favorites/folders/{id}/items': ['get', 'post'],
  '/api/v2/follows': ['get', 'post'],
  // 2026-10-08 批次：关系聚合读 + 新消息选人 + 陌生消息请求双轨（Threads requests 对齐）
  '/api/v2/users': ['get'],
  '/api/v2/users/notification-settings': ['get', 'put'],
  '/api/v2/users/{id}/relationship': ['get'],
  '/api/v2/users/{id}/reports': ['post'],
  '/api/v2/users/restricts': ['get', 'post'],
  '/api/v2/dm/conversations': ['post', 'get'],
  // 2026-11-29 会话详情读口（聊天页首屏拉 peer/请求门槛/商品上下文）与目标消息上下文（有界窗口）
  '/api/v2/dm/conversations/{id}': ['get'],
  '/api/v2/dm/conversations/{id}/messages/{messageId}/context': ['get'],
  // 2026-10-24 R-3 未读总览：tabBar 红点（totalUnread/pendingRequests 任一非零即亮）
  '/api/v2/dm/unread-summary': ['get'],
  '/api/v2/dm/conversations/{id}/request-accept': ['post'],
  '/api/v2/dm/conversations/{id}/request-hide': ['post'],
  '/api/v2/dm/conversations/{id}/request-unhide': ['post'],
  '/api/v2/dm/conversations/{id}/search': ['get'],
  '/api/v2/dm/conversations/{id}/messages': ['post', 'get'],
  // 2026-10-28 V125 会话参与方偏好：置顶/免打扰写口 + 已读聚合读口（偏好落参与方行，不碰消息正文）
  '/api/v2/dm/conversations/{id}/pin': ['post'],
  '/api/v2/dm/conversations/{id}/unpin': ['post'],
  '/api/v2/dm/conversations/{id}/mute': ['post'],
  '/api/v2/dm/conversations/{id}/unmute': ['post'],
  '/api/v2/dm/conversations/{id}/read-state': ['get'],
  '/api/v2/dm/messages/{id}/recall': ['post'],
  '/api/v2/dm/messages/{id}/read': ['put'],
  '/api/v2/dm/messages/{id}/reports': ['post'],
  '/api/v2/dm/messages/forward': ['post'],
  '/api/v2/page-skins': ['get'],
  '/api/v2/notifications': ['get'],
  // 2026-11-03 P2-10 未读数按类目（社交六类 + 平台四类合并，total 为两类合计）
  '/api/v2/notifications/unread-counts': ['get'],
  // 2026-10-31 平台通知收件箱（交易/审核/运营事实，与社交通知读模型分源）
  '/api/v2/notifications/platform': ['get'],
  '/api/v2/notifications/platform/read-all': ['put'],
  '/api/v2/notifications/platform/{id}/read': ['put'],
  '/api/v2/notifications/{id}/read': ['put'],
  '/api/v2/notifications/read-all': ['put'],
  '/api/v2/notifications/read-batch': ['put'],
  // 2026-10-31 M2-2 订阅模板配置：用户可读的微信模板（管理端配置下发，未配置的 kind 不出现）
  '/api/v2/notification-subscriptions': ['get'],
  '/api/v2/notification-preferences': ['get', 'put'],
  '/api/v2/profile-privacy': ['get', 'put'],
  // 2026-09-28 WIP 批次：C 端校园只读面 + 反馈提交（后端 V2CampusController / V2FeedbackController 已实现）
  '/api/v2/announcements': ['get'],
  '/api/v2/activities': ['get'],
  '/api/v2/activities/{activityId}': ['get'],
  // V94 活动报名闭环：报名/取消幂等于领域层（一人一活动一行；重复取消、已签到取消按状态机 409），
  // 因此不在端点级幂等键封闭清单里（UNIQUE_CONSTRAINT_IDEMPOTENCY_EXCEPTIONS）。
  '/api/v2/activities/{activityId}/signups': ['post'],
  '/api/v2/activities/{activityId}/signups/me': ['get', 'delete'],
  '/api/v2/activities/signups/mine': ['get'],
  '/api/v2/boards': ['get'],
  // V109 协议文档公开读：匿名可调（注册页/登录弹窗在拿令牌前要展示协议）
  '/api/v2/agreements': ['get'],
  '/api/v2/agreements/{docKey}': ['get'],
  '/api/v2/agreements/images/{imageId}/preview': ['get'],
  // V78 公开校区列表：注册页选校/就近检测，匿名可调（PUBLIC_OPERATIONS 成员）。
  '/api/v2/campuses': ['get'],
  // 2026-10-31 M2 残余 账号封禁申诉：公开写路径（封禁账号无法登录）
  '/api/v2/account-appeals': ['post'],
  '/api/v2/feedback': ['get', 'post'],
  '/api/v2/feedback/secondhand': ['post'],
  '/api/v2/feedback/{feedbackId}/follow-up': ['get', 'post'],
  // V120 客户端错误上报（登录态，202 静默）
  '/api/v2/client/errors': ['post'],
  // 课程与课程评价：课程是教务导入的只读面（学生端唯一的 courseId 来源）；
  // 一人一课一条评价（重复提交 409，改分先删再交）；删自己的评价走 DELETE /ratings/{ratingId}。
  '/api/v2/courses': ['get'],
  '/api/v2/courses/{courseId}': ['get'],
  '/api/v2/courses/{courseId}/ratings': ['get', 'post'],
  '/api/v2/ratings/{ratingId}': ['delete'],
  // 2026-10-31 举报结果页（M2）：本人举报状态与裁决理由
  '/api/v2/reports/mine': ['get'],
  // 2026-12-09 私信举报转客服工单，服务端按举报作用域做业务幂等。
  '/api/v2/reports/{reportId}/feedback': ['post'],
  '/api/v2/secondhand/listings': ['post', 'get'],
  '/api/v2/secondhand/listings/{id}': ['get', 'patch', 'delete'],
  '/api/v2/secondhand/listings/{id}/appeal': ['get', 'post'],
  // 2026-10-25 P2-4：REMOVED 不再是终态——卖家可重新上架；已下架商品可软删（同批次用户并行改动）
  '/api/v2/secondhand/listings/{id}/relist': ['post'],
  '/api/v2/secondhand/listings/{id}/price-drop-subscription': ['get', 'put'],
  // 2026-10-08 闲置对标批次：编辑/降价、想要、商品留言、卖家概览、公开橱窗
  '/api/v2/secondhand/listings/{id}/want': ['get', 'post', 'delete'],
  '/api/v2/secondhand/listings/{id}/restock-subscription': ['get', 'put'],
  '/api/v2/secondhand/listings/{id}/comments': ['get', 'post'],
  // 2026-10-28 商品举报用户入口（LISTING 目标；下架/跨校 404 与不存在同答、不落库）
  '/api/v2/secondhand/listings/{id}/reports': ['post'],
  '/api/v2/secondhand/listing-comments/{id}': ['delete'],
  '/api/v2/secondhand/sellers/{id}/summary': ['get'],
  '/api/v2/users/{id}/listings': ['get'],
  // 2026-10-25 二手卖家关注/浏览历史/询价/目录（新增批）：关注态读写、浏览历史清空、询价、公开分类/成色目录、管理端目录维护与纠纷列表
  '/api/v2/secondhand/sellers/{id}/follow': ['get', 'post', 'delete'],
  '/api/v2/users/me/followed-sellers': ['get'],
  // 2026-11-29 本人公开名片：GET 读取昵称/版本、PUT 仅改公开昵称。
  '/api/v2/users/me/public-profile': ['get', 'put'],
  '/api/v2/users/browse-history': ['get', 'delete'],
  // 2026-11-15 二手足迹单条删除：幂等 204，前端行内删除按钮同批接入。
  '/api/v2/users/browse-history/{listingId}': ['delete'],
  '/api/v2/secondhand/listings/{id}/inquire': ['post'],
  '/api/v2/secondhand/campaigns': ['get'],
  '/api/v2/secondhand/campaigns/subscribable': ['get'],
  '/api/v2/secondhand/campaigns/{key}': ['get'],
  '/api/v2/secondhand/campaigns/{key}/subscription': ['get', 'put', 'delete'],
  '/api/v2/secondhand/campuses': ['get'],
  '/api/v2/secondhand/categories': ['get'],
  '/api/v2/secondhand/category-disclosure-templates': ['get'],
  '/api/v2/secondhand/conditions': ['get'],
  '/api/v2/admin/secondhand/campaigns/preview': ['post'],
  '/api/v2/admin/secondhand/campuses': ['get', 'put'],
  '/api/v2/admin/secondhand/meeting-places': ['get', 'put'],
  '/api/v2/admin/secondhand/channel-complaints': ['get', 'post'],
  '/api/v2/admin/secondhand/channel-complaints/assignees': ['get'],
  '/api/v2/admin/secondhand/channel-complaints/policy': ['get', 'put'],
  '/api/v2/admin/secondhand/channel-complaints/{id}': ['get', 'put'],
  '/api/v2/admin/secondhand/categories': ['get', 'post'],
  '/api/v2/admin/secondhand/categories/{code}': ['put', 'delete'],
  '/api/v2/admin/secondhand/conditions': ['get', 'post'],
  '/api/v2/admin/secondhand/conditions/{code}': ['put', 'delete'],
  '/api/v2/admin/secondhand/disputes': ['get'],
  '/api/v2/admin/secondhand/disputes/{orderId}/ruling': ['post'],
  '/api/v2/admin/secondhand/disputes/{orderId}/cases/{caseId}/terms': ['get'],
  '/api/v2/secondhand/orders': ['post', 'get'],
  '/api/v2/secondhand/orders/quote': ['get'],
  '/api/v2/secondhand/orders/{id}': ['get'],
  '/api/v2/secondhand/orders/terms': ['get'],
  '/api/v2/secondhand/orders/{id}/terms': ['get'],
  '/api/v2/secondhand/orders/{id}/ship': ['post'],
  '/api/v2/secondhand/orders/{id}/confirm': ['post'],
  '/api/v2/secondhand/orders/{id}/handoff': ['get'],
  '/api/v2/secondhand/orders/{id}/handoff/issue': ['post'],
  '/api/v2/secondhand/orders/{id}/handoff/revoke': ['post'],
  '/api/v2/secondhand/orders/{id}/handoff/verify': ['post'],
  '/api/v2/secondhand/orders/{id}/meeting': ['get'],
  '/api/v2/secondhand/orders/{id}/meeting/decision': ['post'],
  '/api/v2/secondhand/orders/{id}/meeting/negotiations': ['get'],
  '/api/v2/secondhand/orders/{id}/meeting/proposals': ['post'],
  '/api/v2/secondhand/orders/{id}/refund': ['post'],
  // 2026-10-31 M2-1：卖家同意退款（工单/金额由服务端聚合事实给出）
  '/api/v2/secondhand/orders/{id}/refund/approve': ['post'],
  // 2026-10-31 M2-1：卖家拒绝（理由必填）/买家撤销，均把订单送回待发货
  '/api/v2/secondhand/orders/{id}/refund/reject': ['post'],
  '/api/v2/secondhand/orders/{id}/refund/withdraw': ['post'],
  '/api/v2/secondhand/orders/{id}/complete': ['post'],
  '/api/v2/secondhand/orders/{id}/arbitration': ['post'],
  // 2026-10-12 仲裁举证（§22 立案后的独立用例）：当事人双方提交证据，幂等**命令型**（新增证据行）
  '/api/v2/secondhand/orders/{id}/arbitration/{caseId}/evidence': ['post'],
  // 2026-09-29 批次：买家支付意图入口（渠道未装配 503 fail-closed）
  '/api/v2/secondhand/orders/{id}/pay': ['post'],
  // 2026-10-31 M3 切片：订单状态轨迹（当事人可见，脱敏；有界清单不翻页）
  '/api/v2/secondhand/orders/{id}/timeline': ['get'],
  // V131 二手议价：买家还价/双方查询/卖家接受拒绝/买家撤销
  '/api/v2/secondhand/listings/{id}/offers': ['post'],
  '/api/v2/secondhand/offers/mine': ['get'],
  '/api/v2/secondhand/offers/received': ['get'],
  '/api/v2/secondhand/offers/{id}/accept': ['post'],
  '/api/v2/secondhand/offers/{id}/reject': ['post'],
  '/api/v2/secondhand/offers/{id}/cancel': ['post'],
  '/api/v2/secondhand/orders/{id}/rating': ['get', 'post'],
  // 2026-09-29 二手批次（同分支先行改动）：我的发布列表、卖家自助下架、买家取消未支付订单
  '/api/v2/secondhand/listings/mine': ['get'],
  '/api/v2/secondhand/listings/{id}/remove': ['post'],
  '/api/v2/secondhand/listings/{id}/confirm-on-sale': ['post'],
  '/api/v2/secondhand/listings/{id}/sold-offline': ['post'],
  '/api/v2/secondhand/orders/{id}/cancel': ['post'],
  '/api/v2/secondhand/publish-policy': ['get'],
  '/api/v2/secondhand/membership': ['get'],
  '/api/v2/secondhand/membership/orders': ['post'],
  // 2026-09-30 到期处理预览（§8.8 提前通知）：会员到期/额度回落的影响清单
  '/api/v2/secondhand/membership/expiry-preview': ['get'],
  '/api/v2/admin/secondhand/comments/{id}/delete': ['post'],
  '/api/v2/admin/secondhand/settings': ['get', 'put'],
  '/api/v2/admin/secondhand/settings/seller-count-preview': ['get'],
  '/api/v2/admin/secondhand/settings/channel-fee-preview': ['post'],
  // 2026-11-12 V173 二手货款到账期：读当前生效 + 改配置（写操作带 Idempotency-Key，改口径即审计）
  '/api/v2/admin/secondhand/payout-hold': ['get', 'put'],
  '/api/v2/admin/secondhand/order-image-retention/settings': ['get', 'put'],
  '/api/v2/admin/secondhand/order-image-retention/orders/{orderId}': ['get'],
  '/api/v2/admin/secondhand/order-image-retention/orders/{orderId}/holds': ['post'],
  '/api/v2/admin/secondhand/order-image-retention/orders/{orderId}/holds/release': ['post'],
  // 2026-11-12 V182 二手议价时限：读当前生效 + 改配置（写操作带 Idempotency-Key，改口径即审计）
  '/api/v2/admin/secondhand/trade-timing': ['get', 'put'],
  // 2026-11-12 V183 交易节点时限：兜底放款等待 + 仲裁举证窗（读当前生效 + 改配置，写入即审计）
  '/api/v2/admin/secondhand/trade-nodes': ['get', 'put'],
  // 2026-09-30 二手闲置审核流：待审核队列（GET）+ 审核决策（POST）
  '/api/v2/admin/secondhand/listings': ['get'],
  '/api/v2/admin/secondhand/appeals': ['get'],
  '/api/v2/admin/secondhand/appeals/{id}': ['get'],
  '/api/v2/admin/secondhand/appeals/{id}/decision': ['post'],
  '/api/v2/admin/secondhand/listings/order': ['post'],
  '/api/v2/admin/secondhand/listings/{id}': ['get'],
  '/api/v2/admin/secondhand/listings/{id}/review': ['post'],
  '/api/v2/admin/secondhand/listings/{id}/takedown': ['post'],
  // 2026-10 二手治理：费用快照台账（GET）
  '/api/v2/admin/secondhand/fee-snapshots': ['get'],
  // 2026-09-30 二手 360° 档案：查看即审计（GET + reason 必填）
  '/api/v2/admin/secondhand/users/{id}/profile': ['get'],
  '/api/v2/admin/secondhand/users/lookup': ['get'],
  // 2026-10-05 跑腿发单：+post（发布跑腿单，ErrandOrderCreateRequest）
  '/api/v2/errand/quote': ['get'],
  // 2026-10-31 M2-2 本校跑腿校区事实（campusId 由租户派生，客户端不自报）
  '/api/v2/errand/campus': ['get'],
  '/api/v2/errand/orders': ['get', 'post'],
  // 2026-11-10 二手/跑腿计价分项（并行线在途）：发单前查当前生效的费用分项口径
  '/api/v2/errand/secondhand-fee': ['get'],
  // 2026-10-28 跑腿任务关键词检索（全局搜索跑腿域；游标分页）
  '/api/v2/errand/orders/search': ['get'],
  '/api/v2/errand/orders/{id}/rating': ['get', 'post'],
  '/api/v2/errand/orders/{id}/urge': ['post'],
  '/api/v2/errand/riders/{accountId}/rating-summary': ['get'],
  '/api/v2/errand/riders/me/earnings': ['get'],
  // 2026-09-29 批次：骑手接单广场（本校 OPEN 池）
  '/api/v2/errand/orders/open': ['get'],
  // 2026-09-29 跑腿 V4 批次：详情（GET {id}）+ location/receipt-code/dispute 三动作；
  // /{id}/complete 已删除（被 /receipt-code 取代）
  '/api/v2/errand/orders/{id}': ['get'],
  // 2026-10-05 跑腿去支付：+post（发布者为 UNPAID 单建支付意图，503 fail-closed 同二手口径）
  '/api/v2/errand/orders/{id}/pay': ['post'],
  // 2026-10-05 用户拉黑（DM 作用域 v1）：+get 清单 +post 状态设置（双向静默，65_006）
  '/api/v2/users/blocks': ['get', 'post'],
  '/api/v2/errand/orders/{id}/accept': ['post'],
  // 2026-10-14 P2-31 骑手放弃接单：+post（退回 PAID 池，不带任何资金动作）
  '/api/v2/errand/orders/{id}/release': ['post'],
  '/api/v2/errand/orders/{id}/pickup': ['post'],
  '/api/v2/errand/orders/{id}/deliver': ['post'],
  // get = 发布者查看当前生效收货码（V4 二批补齐，只读无副作用不带幂等键，getErrandReceiptCode）；
  // post = 骑手提交收货码完成订单（submitErrandReceiptCode）
  '/api/v2/errand/orders/{id}/receipt-code': ['get', 'post'],
  // 2026-09-29 跑腿 V4 第二批：联系方式视图与事件留痕、阶段证据清单、收货码重签
  //（regenerate 是「V4 动作均带请求体」的唯一显式无请求体例外，见 x-interpretation-notes）
  '/api/v2/errand/orders/{id}/contact': ['get'],
  '/api/v2/errand/orders/{id}/contact-events': ['post'],
  '/api/v2/errand/orders/{id}/evidence': ['get'],
  '/api/v2/errand/orders/{id}/receipt-code/regenerate': ['post'],
  '/api/v2/errand/orders/{id}/dispute': ['post'],
  '/api/v2/errand/orders/{id}/cancel': ['post'],
  // 2026-09-30 跑腿 V4 第五批（6.1）：骑手中转交接（要约/确认/撤回 + 当前交接读取）；
  // confirm 与 cancel 是无请求体动作的显式例外（与 receipt-code/regenerate 同形，见 x-interpretation-notes）
  '/api/v2/errand/orders/{id}/handoff': ['get', 'post'],
  '/api/v2/errand/orders/{id}/handoff/confirm': ['post'],
  '/api/v2/errand/orders/{id}/handoff/cancel': ['post'],
  '/api/v2/errand/riders/me': ['get', 'put'],
  '/api/v2/errand/riders/me/eligibility': ['get', 'put'],
  // 2026-10-17 补登（V91 骑手规则培训考试）：POST 提交作答；2026-11-29 补登 GET 当前版本/题序（服务端判分）。
  '/api/v2/errand/riders/me/training-pass': ['get', 'post'],
  // 发布者/管理员只读查看骑手位置摘要（GET 无副作用，不要求幂等键；上报走同路由 POST）
  '/api/v2/errand/orders/{id}/location': ['post', 'get'],
  // 2026-11-12 V175 骑手定向邀约（并行线在途）：待我回应的邀约（GET，上限 50 条有界清单）
  // 与拒绝（POST，状态机裁决——已拒绝/已过期/订单已被接走一律 409 ERRAND_INVITE_CLOSED，
  // 端点不消费 Idempotency-Key，登记进 UNIQUE_CONSTRAINT_IDEMPOTENCY_EXCEPTIONS）
  '/api/v2/errand/rider-invites': ['get'],
  '/api/v2/errand/rider-invites/{id}/decline': ['post'],
  '/api/v2/wallet/top-up': ['post'],
  '/api/v2/wallet': ['get'],
  '/api/v2/wallet/ledger': ['get'],
  '/api/v2/payments': ['get'],
  '/api/v2/payments/{id}': ['get'],
  '/api/v2/payments/{id}/refund': ['post'],
  '/api/v2/refunds/{id}': ['get'],
  '/api/v2/withdrawals': ['get', 'post'],
  // 2026-10-31 自助提现能力探测：渠道未配置时前端前置禁用入口（不再让用户填完表单才 503）
  '/api/v2/withdrawals/capability': ['get'],
  '/api/v2/withdrawals/{id}': ['get'],
  '/api/v2/callbacks/wechat/pay': ['post'],
  '/api/v2/callbacks/tianque/pay': ['post'],
  '/api/v2/search/contents': ['get'],
  // 2026-10-28 全局聚合搜索（内容/用户/商品三域分组游标）+ 热搜词榜（近 7 天 TOP N 有界清单）
  '/api/v2/search': ['get'],
  '/api/v2/search/hot': ['get'],
  // 2026-10-28 小程序码生成（海报/分享；未配置微信凭据 503 fail-closed）
  '/api/v2/mini-program/wxacode': ['get'],
  '/api/v2/media': ['post'],
  // V-20 同意闭环：注册页拉取必同意协议及当前 PUBLISHED 版本（免登录，有界清单）
  '/api/v2/agreements/consents-required': ['get'],
  // V-20 同意闭环：我的同意记录（举证）/ 版本升级后再同意（幂等靠 uk_user_consent）
  '/api/v2/account/consents': ['get'],
  '/api/v2/consents': ['post'],
  // 我的积分/签到（信用分已随 V115 下线，改为好评率 GET /users/{id}/rating）
  '/api/v2/me/points': ['get'],
  '/api/v2/me/points/log': ['get'],
  '/api/v2/me/sign-in': ['post'],
  // V133 邀请码：我的码/生成复用/兑换
  '/api/v2/invites/me': ['get'],
  '/api/v2/invites/me/code': ['post'],
  '/api/v2/invites/redeem': ['post'],
  // V137 被邀请人任务进度：推广者只读视图（invite 页进度区块消费）
  '/api/v2/invites/me/invitees': ['get'],
  // V140 邀请排行榜：本校成绩榜（invite 页榜单区块消费，只读）
  '/api/v2/invites/leaderboard': ['get'],
  // V134 每日任务：今日进度 / 领取奖励
  '/api/v2/tasks/today': ['get'],
  '/api/v2/tasks/{code}/claim': ['post'],
  // V135 积分兑换商城：目录 + 余额、我的兑换记录、扣分兑换（幂等键必带）
  '/api/v2/rewards': ['get'],
  '/api/v2/rewards/mine': ['get'],
  '/api/v2/rewards/{code}/redeem': ['post'],
  '/api/v2/me/rating': ['get'],
  '/api/v2/users/{id}/rating': ['get'],
  '/api/v2/media/{id}/status': ['get'],
  '/api/v2/media/{id}/complete': ['post'],
  // 2026-10-12 H5 同源代理上传：浏览器直传被页面 CSP(connect-src 'self') 拦，改由服务端代写
  '/api/v2/media/{id}/bytes': ['post'],
  '/api/v2/media/{id}/download-url': ['get'],
  '/api/v2/media/{id}/content': ['get'],
  '/api/v2/ai/conversations': ['post'],
  '/api/v2/ai/conversations/{id}/messages': ['post'],
  '/api/v2/ai/usage': ['get'],
  '/api/v2/admin/contents': ['get', 'post'],
  // 2026-10-06 话题管理：+2 GET/POST /admin/topics（幂等创建 + 全量列表）
  '/api/v2/admin/topics': ['get', 'post'],
  // 2026-10-24 话题治理：+2 PATCH/DELETE /admin/topics/{id}（改名 / 停用，理由必填落审计）
  '/api/v2/admin/topics/{topicId}': ['patch', 'delete'],
  // 2026-09-30 论坛审核台查看全文
  '/api/v2/admin/contents/{id}': ['get'],
  // 2026-10-30 审核台揭示匿名作者：治理视角原始内容 + 掩码学号，每次读取落 CONTENT_AUTHOR_REVEAL 审计
  '/api/v2/admin/contents/{id}/author-identity': ['get'],
  // 2026-10-30 交接收件箱：承接人（确认前不是订单参与方）发现「别人转给我」的唯一读入口
  '/api/v2/errand/handoffs/incoming': ['get'],
  // 2026-10-24 治理视角评论列表：审核台"查看全文"的评论区半区（不过滤状态、正文给原文）
  '/api/v2/admin/contents/{contentId}/comments': ['get'],
  // 2026-11-30 论坛互动治理：帖子与评论展示数修正快照（GET）和更新（PUT）。
  '/api/v2/admin/contents/{contentId}/reaction-adjustment': ['get', 'put'],
  '/api/v2/admin/comments/{commentId}/reaction-adjustment': ['get', 'put'],
  // 2026-11-30 管理员评论置顶/取消，与作者置顶使用独立来源槽。
  '/api/v2/admin/comments/{commentId}/pin': ['post'],
  '/api/v2/admin/comments/{commentId}/unpin': ['post'],
  // 管理端评论治理：GET 审核预览 + POST 删除（走 hideByModeration，理由必填落审计）
  '/api/v2/admin/comments/{id}': ['get', 'post'],
  // 内容批量治理：一次请求多 id 同动作，逐条成败回执（successCount + failedIds）
  '/api/v2/admin/content/batch-action': ['post'],
  '/api/v2/admin/users': ['get', 'post'],
  '/api/v2/admin/users/{id}/growth': ['get'],
  '/api/v2/admin/orders': ['get', 'post'],
  // 2026-10-31 M2 残余 订单工作台详情（五轴 + 费用快照 + trade_order_move 时间线）
  '/api/v2/admin/orders/{id}': ['get'],
  '/api/v2/admin/orders/{id}/reporting-classification': ['get', 'put'],
  // V129 审批中心：申请列表/发起、详情、复核（强操作的二次确认单，单次使用）
  '/api/v2/admin/approvals': ['get', 'post'],
  '/api/v2/admin/approvals/summary': ['get'],
  '/api/v2/admin/approvals/{id}': ['get'],
  '/api/v2/admin/approvals/{id}/decisions': ['post'],
  // V135 积分商城管理端：目录读写 + 兑换记录 + 核销 / 撤销
  '/api/v2/admin/rewards': ['get', 'post'],
  '/api/v2/admin/rewards/{id}': ['patch'],
  '/api/v2/admin/rewards/redemptions': ['get'],
  '/api/v2/admin/rewards/fulfillments': ['post'],
  '/api/v2/admin/rewards/redemptions/{id}/cancel': ['post'],
  // 2026-10-15 客诉/仲裁只读沟通记录（查看即审计，reason 必填）
  '/api/v2/admin/orders/{id}/conversation': ['get'],
  // 2026-09-29 跑腿 V4 第二批：管理端救援/争议台（队列、详情、收货码重置、敏感联系方式查看）
  '/api/v2/admin/errand/orders': ['get'],
  // 2026-11-10 二手跑腿计价分项管理端（并行线在途）：读当前分项 + 保存（后者强制 Idempotency-Key）
  '/api/v2/admin/errand/secondhand-pricing': ['get', 'post'],
  '/api/v2/admin/errand/orders/{id}': ['get'],
  '/api/v2/admin/errand/orders/{id}/action-preview': ['get'],
  '/api/v2/admin/errand/orders/{id}/receipt-code/reset': ['post'],
  '/api/v2/admin/errand/orders/{id}/rating': ['get'],
  '/api/v2/admin/errand/orders/{id}/contact': ['post'],
  '/api/v2/admin/errand/rescue-queue': ['get'],
  // 2026-09-29 跑腿 V4 第三批：用户跑腿档案（查看即审计）+ 履约配置中心（看板/草稿/发布/回滚）
  '/api/v2/admin/users/{id}/errand-profile': ['get'],
  // 2026-10-24 私信治理查看（查看即审计，reason 必填）：按用户查全部会话（含被隐藏请求）/
  // 按会话读正文（三重绑定：租户一致 + 会话存在 + 目标用户是参与者）。
  '/api/v2/admin/users/{accountId}/dm-conversations': ['get'],
  '/api/v2/admin/users/{accountId}/dm-messages': ['get'],
  // 用户治理闭环：详情（封禁/禁言标记）、行为时间线（posts/errand/secondhand 游标翻页）、
  // 禁言/解禁、拉黑/解封——理由必填落 operation_audit，OTP 二次确认（封禁/解封）。
  '/api/v2/admin/users/{id}': ['get'],
  '/api/v2/admin/users/{id}/timeline': ['get'],
  '/api/v2/admin/users/{id}/mute': ['post'],
  '/api/v2/admin/users/{subjectId}/sanctions': ['get', 'post'],
  '/api/v2/admin/users/{subjectId}/sanctions/preview': ['post'],
  '/api/v2/admin/users/{subjectId}/sanctions/{sanctionId}/revoke': ['post'],
  '/api/v2/admin/sanction-appeals': ['get'],
  '/api/v2/admin/sanction-appeals/{appealId}/decision': ['post'],
  '/api/v2/me/sanctions': ['get'],
  '/api/v2/me/sanctions/{sanctionId}/appeals': ['post'],
  '/api/v2/admin/users/{id}/unmute': ['post'],
  '/api/v2/admin/users/{id}/ban': ['post'],
  '/api/v2/admin/users/{id}/unban': ['post'],
  '/api/v2/admin/users/{id}/verification/grant': ['post'],
  '/api/v2/admin/errand/config': ['get'],
  '/api/v2/admin/errand/config/drafts': ['post'],
  '/api/v2/admin/errand/config/drafts/{id}/publish': ['post'],
  '/api/v2/admin/errand/config/rollback': ['post'],
  // 2026-10-23 V98 配置中心：定时生效撤销（SCHEDULED → SUPERSEDED）
  '/api/v2/admin/errand/config/scheduled/{id}/cancel': ['post'],
  // 2026-09-29 跑腿 V4 第四批（6.2/6.4）：SLA 救援任务三条 + 风险误判申诉三条
  '/api/v2/admin/errand/orders/{id}/sla-tasks': ['post'],
  // 2026-11-29 交接定位时段元数据（管理端只读，写管理审计；不返回坐标）
  '/api/v2/admin/errand/orders/{id}/handoff/history': ['get'],
  '/api/v2/admin/errand/orders/{id}/finance': ['get'],
  '/api/v2/admin/errand/orders/{id}/finance/facts': ['get'],
  '/api/v2/admin/errand/orders/{id}/finance/actions/{auditLogId}': ['get'],
  '/api/v2/admin/errand/sla-tasks': ['get'],
  '/api/v2/admin/errand/sla-tasks/{taskId}/claim': ['post'],
  '/api/v2/admin/errand/sla-tasks/{taskId}/transfer': ['post'],
  '/api/v2/admin/errand/sla-tasks/{taskId}/follow-up': ['post'],
  '/api/v2/admin/errand/sla-tasks/{taskId}/cancel': ['post'],
  '/api/v2/admin/errand/sla-tasks/{taskId}/history': ['get'],
  '/api/v2/admin/errand/sla-owner-candidates': ['get'],
  '/api/v2/admin/errand/sla-tasks/{taskId}/close': ['post'],
  '/api/v2/admin/errand/orders/{id}/risk-appeals': ['post'],
  '/api/v2/admin/errand/risk-appeals': ['get'],
  '/api/v2/admin/errand/risk-appeals/{appealId}/resolve': ['post'],
  // 2026-09-30 跑腿 V4 第五批（6.1）：校园取送区域管理（列表/新建/更新）
  '/api/v2/admin/errand/zones': ['get', 'post'],
  '/api/v2/admin/errand/zones/{id}': ['put'],
  // 2026-11-29 跑腿开关/时区策略：本校营业策略、保存策略、时区切换影响预览
  '/api/v2/admin/errand/policy': ['get', 'put'],
  '/api/v2/admin/errand/policy/timezone-preview': ['get'],
  '/api/v2/admin/boards': ['get', 'post'],
  '/api/v2/admin/boards/{boardId}': ['put'],
  '/api/v2/admin/announcements': ['get', 'post'],
  // 2026-10-31 M2 打磨 公告详情/编辑（草稿或已撤回；发布内容先撤回再改）
  '/api/v2/admin/announcements/{id}': ['get', 'put'],
  // 2026-10-31 M2 打磨 公告撤回（已发布 -> WITHDRAWN，读者列表立即消失）
  '/api/v2/admin/announcements/{id}/withdraw': ['post'],
  '/api/v2/admin/pages': ['get', 'post'],
  '/api/v2/admin/pages/agreement-references': ['get'],
  '/api/v2/admin/page-skins': ['get', 'put'],
  // 2026-09-29 批次：页面草稿 REST（新建 / 追加修订 / 读 head，修订号与发布版本同线）
  '/api/v2/admin/pages/drafts': ['post'],
  '/api/v2/admin/pages/{pageId}/drafts': ['get', 'put'],
  '/api/v2/admin/pages/{pageId}/revisions': ['get'],
  '/api/v2/admin/pages/{pageId}/revisions/{revision}': ['get'],
  '/api/v2/admin/pages/{pageId}/releases': ['get'],
  '/api/v2/admin/pages/releases': ['get'],
  '/api/v2/admin/media': ['get'],
  '/api/v2/admin/media/{mediaId}/download-url': ['get'],
  // 2026-11-20 管理端素材批量签发（admin 语义，审核队列缩略图一次一签）
  '/api/v2/admin/media/download-urls': ['post'],
  // 2026-10-08 管理端审核预览（产品拍板）：不限 APPROVED，签发写 media.audit-preview 审计
  '/api/v2/admin/media/{mediaId}/audit-url': ['get'],
  // 2026-10-08 批次：管理端骑手列表（本校全部骑手档案行）
  '/api/v2/admin/errand/riders': ['get'],
  // 2026-09-30 低代码平台（阶段五）：运行时按 pageKey 拉取当前 PUBLISHED 版本
  '/api/v2/lowcode/pages/{pageKey}/runtime': ['get'],
  '/api/v2/admin/activities': ['get', 'post'],
  '/api/v2/admin/activities/{activityId}': ['get', 'put'],
  '/api/v2/admin/activities/{activityId}/cancel': ['post'],
  // 2026-11-10 活动结算（并行线在途）：按报名事实结算一场活动
  '/api/v2/admin/activities/{activityId}/settle': ['post'],
  // V94 现场签到：名单（含已取消与候补行）+ 按 signupId 核销（重扫幂等于领域层）
  '/api/v2/admin/activities/{activityId}/signups': ['get'],
  '/api/v2/admin/activity-signups/{signupId}/check-in': ['post'],
  '/api/v2/admin/courses': ['get', 'post'],
  '/api/v2/admin/ratings': ['get', 'post'],
  // 2026-09-30 论坛治理闭环：举报裁决队列 + 裁决（折叠评论的唯一解封通道）
  '/api/v2/admin/reports': ['get'],
  '/api/v2/admin/reports/{id}/decision': ['post'],
  '/api/v2/admin/reports/{id}/dm-evidence': ['get'],
  // 2026-11-15 内容治理申诉（W2-I-P1-002 收口）：提交/我的列表 + 管理端队列/详情/裁决
  '/api/v2/appeals': ['post'],
  '/api/v2/appeals/mine': ['get'],
  '/api/v2/admin/appeals': ['get'],
  '/api/v2/admin/appeals/{id}': ['get'],
  '/api/v2/admin/appeals/{id}/decision': ['post'],
  // 2026-10-02 举报目标预览（B1.5 盲裁收口）：裁决前看被举报评论本体；CONTENT 目标走 /admin/contents/{id}
  // （POST 删除见上方 admin/comments 条目，同一路由）
  // 2026-10-02 论坛设置中心（B5）：管理端读写 + 小程序 client 键
  '/api/v2/admin/forum/settings': ['get', 'put'],
  // 2026-11-10 论坛设置变更历史（append-only 审计行，跨操作者可见；游标分页）
  '/api/v2/admin/forum/settings/history': ['get'],
  '/api/v2/forum-settings/client': ['get'],
  '/api/v2/admin/feedback': ['get', 'post'],
  // 2026-10-31 反馈详情（M2）：列表不解密正文，处置前按 id 取一次
  '/api/v2/admin/feedback/{feedbackId}': ['get'],
  '/api/v2/admin/feedback/{feedbackId}/follow-up': ['get'],
  '/api/v2/admin/feedback/assignees': ['get'],
  '/api/v2/admin/feedback/{feedbackId}/handling': ['get', 'post'],
  // V109 协议文档管理：游标清单 + 任意文章创建 + 详情/改写/发布/下线
  '/api/v2/admin/agreements': ['get', 'post'],
  '/api/v2/admin/agreements/{docKey}': ['get', 'put'],
  '/api/v2/admin/agreements/actions/{actionKey}': ['get', 'put'],
  '/api/v2/admin/agreements/{docKey}/publish': ['post'],
  '/api/v2/admin/agreements/{docKey}/schedule': ['get', 'post'],
  '/api/v2/admin/agreements/{docKey}/schedule/{scheduleId}/cancel': ['post'],
  '/api/v2/admin/agreements/{docKey}/revisions': ['get'],
  '/api/v2/admin/agreements/{docKey}/revisions/{revisionId}': ['get'],
  '/api/v2/admin/agreements/{docKey}/offline': ['post'],
  // V109 底部导航配置：管理端读写 + 小程序端读
  '/api/v2/admin/nav-config': ['get', 'put'],
  '/api/v2/nav-config': ['get'],
  // V137 平台客服联系方式：管理端读写 + 帮助页「微信客服」入口读（匿名可达，PUBLIC_OPERATIONS 成员）
  '/api/v2/admin/contact-config': ['get', 'put'],
  '/api/v2/contact-support': ['get'],
  // V111 通知渠道配置：管理端列表 + 按 kind 更新
  '/api/v2/admin/notification-channels': ['get'],
  '/api/v2/admin/notification-channels/{kind}': ['put'],
  // V126 运营推送（活动通知全校）：新建/预览 + 历史列表 + 详情统计
  '/api/v2/admin/push-tasks': ['get', 'post'],
  '/api/v2/admin/push-tasks/{id}': ['get'],
  // 2026-10-24 资金流水（本校全账本分录，只读）：finance.ledger 细粒度键，x-roles 同提现队列
  '/api/v2/admin/funds/ledger': ['get'],
  '/api/v2/admin/funds/compensation-cases': ['get'],
  '/api/v2/admin/funds/merchant-statements': ['get'],
  '/api/v2/admin/funds/merchant-statements/{channel}': ['get'],
  '/api/v2/admin/funds/merchant-statements/{channel}/policy': ['put'],
  '/api/v2/admin/funds/compensation-cases/{id}': ['get'],
  '/api/v2/admin/funds/compensation-cases/{id}/original-events': ['get'],
  '/api/v2/admin/funds/compensation-cases/{id}/resolve': ['post'],
  '/api/v2/admin/funds/compensation-cases/{id}/reverse': ['post'],
  '/api/v2/admin/funds/refunds/{id}/retry': ['post'],
  '/api/v2/admin/funds/refunds/{id}/release-reservation': ['post'],
  '/api/v2/admin/audit-logs': ['get'],
  // 2026-10-28 导出记录列表：listRecent 已闭环，补 GET（此前只有 POST 建任务）
  '/api/v2/admin/exports': ['get', 'post'],
  '/api/v2/admin/exports/{jobId}': ['get'],
  '/api/v2/admin/stats/overview': ['get'],
  '/api/v2/admin/stats/retention': ['get'],
  // 2026-11-10 跨校报表（W2-P-P1-001）：指标目录 + 按 [from,to]/学校/指标的派生明细 + 显式重算，
  // 只有 PLATFORM_ADMIN 可读（租户管理员一律 403）；重算写口强制 Idempotency-Key。
  '/api/v2/admin/stats/cross-tenant/metrics': ['get'],
  '/api/v2/admin/stats/cross-tenant': ['get'],
  '/api/v2/admin/stats/cross-tenant/refresh': ['post'],
  '/api/v2/ws/chat': ['get'],
  // 2026-10-09 地址簿（V70）：跑腿取送/二手自取共用的地址选择器事实（账号私有，列表有界一次拉全）
  '/api/v2/addresses': ['get', 'post'],
  '/api/v2/addresses/{id}': ['patch', 'delete'],
  '/api/v2/addresses/{id}/pin': ['post'],
  '/api/v2/addresses/{id}/use': ['post'],
  // 2026-10-09 工作树在途批次（V69/V71，登记既有契约事实）：校区管理 + 支付渠道配置 + 账号找回/验证码
  '/api/v2/admin/campuses': ['get', 'post'],
  '/api/v2/admin/campuses/{tenantId}': ['put'],
  '/api/v2/admin/settings/payment-channels': ['get'],
  // V119 凭据保险柜：运行时状态 + 保存凭据 + 启/停收款（写操作仅平台管理员）
  '/api/v2/admin/settings/payment-channels/runtime': ['get'],
  // V120 客户端错误监控：列表 + 标记已处理
  '/api/v2/admin/client-errors': ['get'],
  '/api/v2/admin/client-errors/{id}/resolve': ['patch'],
  '/api/v2/admin/settings/payment-channels/{channel}/config': ['put'],
  '/api/v2/admin/settings/payment-channels/{channel}/enable': ['post'],
  '/api/v2/admin/settings/payment-channels/{channel}/disable': ['post'],
  '/api/v2/admin/verifications/{id}/evidence-url': ['get'],
  '/api/v2/auth/captcha': ['get'],
  '/api/v2/auth/password-reset/challenge': ['post'],
  '/api/v2/auth/password-reset/confirm': ['post'],
  '/api/v2/auth/security-questions': ['get', 'put'],
  // 2026-10-10 审查补登（V72 RBAC / V77 提现队列 / 账号找回权限读口）：契约与两端实现都在，
  // 只有这张表漏了 9 条路径 12 个操作 ⇒ 「路径与 HTTP 方法与路由表完全一致」判红。
  '/api/v2/auth/permissions': ['get'],
  '/api/v2/admin/permissions': ['get'],
  '/api/v2/admin/roles': ['get', 'post'],
  '/api/v2/admin/roles/{roleId}': ['put', 'delete'],
  '/api/v2/admin/roles/{roleId}/members': ['get'],
  '/api/v2/admin/users/{accountId}/role': ['get', 'put'],
  '/api/v2/admin/withdrawals': ['get'],
  '/api/v2/admin/withdrawals/{id}/complete': ['post'],
  '/api/v2/admin/withdrawals/{id}/payout-failed': ['post'],
  '/api/v2/admin/withdrawals/{id}/payout-succeeded': ['post'],
  '/api/v2/admin/withdrawals/{id}/reject': ['post'],
  // 2026-10-13 审查补登（V69 骑手管理/纠纷裁决 + 媒体直链 + V73 二手退货登记）：
  // 契约与两端实现都在，只有这张表漏了 8 条路径 8 个操作。
  '/api/v2/admin/errand/orders/{id}/dispute/resolve': ['post'],
  '/api/v2/admin/errand/orders/{id}/post-completion-dispute/resolve': ['post'],
  '/api/v2/admin/errand/orders/{id}/rider-candidates': ['get'],
  '/api/v2/admin/errand/orders/{id}/rider-default': ['post'],
  '/api/v2/admin/errand/orders/{id}/risk': ['post'],
  // 2026-11-12 V175 定向邀约（并行线在途）：查该单已发的邀约（GET）+ 点名请某位骑手（POST，
  // 契约已声明 IdempotencyKey；只写邀约不改订单，故无第二人审批）
  '/api/v2/admin/errand/orders/{id}/rider-invites': ['get', 'post'],
  '/api/v2/admin/errand/riders/{id}/approve': ['post'],
  '/api/v2/admin/errand/riders/{id}/suspend': ['post'],
  '/api/v2/admin/errand/riders/{id}/deny': ['post'],
  // P1-13 骑手资质等级调整（qualification_level 生产链路唯一写入点，此前恒 BASIC）
  '/api/v2/admin/errand/riders/{id}/qualification': ['post'],
  // P3-29 骑手可服务时段 / 可服务区域（active_from/active_to 零写入口 ⇒ 死决策码；
  // allowed_zone 零写入口 + 零判定读者 ⇒ "骑手可服务校园"根本没实现）
  '/api/v2/admin/errand/riders/{id}/service-window': ['post'],
  '/api/v2/admin/errand/riders/{id}/service-zone': ['post'],
  // S1 骑手证件查看（审批不再盲审）：短时效签名 URL + 每次查看写 operation_audit
  '/api/v2/admin/errand/riders/{id}/documents': ['get'],
  // 2026-10-28 管理端骑手收益明细（对账/申诉取证按骑手电查）
  '/api/v2/admin/errand/riders/{id}/earnings': ['get'],
  '/api/v2/media/download-urls': ['post'],
  // 2026-11-27 管理端/小程序「最近一笔退款」只读投影（后端 V2PaymentController 已上线，
  // 契约此前补了这一条而本表漏登记 ⇒ 「路径与方法完全一致」判红）。
  '/api/v2/payments/{id}/refunds/latest': ['get'],
  '/api/v2/secondhand/orders/{id}/return-goods': ['post'],
  // 2026-10-13 P0-4 媒体审核台接入层收尾：此前队列写入与决策口都在、唯独没有 HTTP 入口，
  // 媒体恒停在 PENDING（证据策略 REQUIRED 时取货/送达 100% 阻断）。
  '/api/v2/admin/media/moderation-queue': ['get'],
  '/api/v2/admin/media/{mediaId}/moderation': ['post'],
  // 2026-10-14 补登（V82 敏感词库 + 审核推送流、V85 广告位、组局 v1）：契约与两端实现都在，
  // 只有这张表漏了 9 条路径 11 个操作 ⇒ 「路径与 HTTP 方法与路由表完全一致」判红。
  '/api/v2/admin/sensitive-words': ['get', 'post'],
  '/api/v2/admin/sensitive-words/{id}': ['delete'],
  '/api/v2/admin/sensitive-words/{id}/state': ['post'],
  '/api/v2/admin/review-notifications/stream': ['get'],
  '/api/v2/admin/ad-slots': ['get', 'post'],
  '/api/v2/admin/ad-slots/{id}/activate': ['post'],
  '/api/v2/admin/ad-slots/{id}/pause': ['post'],
  '/api/v2/contents/{id}/party/join': ['post'],
  '/api/v2/contents/{id}/party/quit': ['post'],
  '/api/v2/contents/{id}/party/close': ['post'],
  '/api/v2/contents/{id}/party/members': ['get'],
  // 2026-10-15 补登（V88 安全管控：登录日志 + 安全策略 + IP 白名单）：契约与两端实现都在，此表漏登记。
  '/api/v2/admin/security/login-logs': ['get'],
  '/api/v2/admin/security/policy': ['get', 'put'],
  '/api/v2/admin/security/ip-whitelist': ['get', 'post'],
  '/api/v2/admin/security/ip-whitelist/{id}': ['delete'],
  // 切换窗口判据：由发布台本消费（免鉴权 + 闸门豁免），不是应用客户端 API。
  // 登记在 CONTRACT_ONLY_WITH_REASON 里说明"前端不调用"的理由。
  '/api/v2/health/ready': ['get'],
  '/api/v2/health/migrations': ['get'],
  '/api/v2/admin/system/health': ['get'],
  // 2026-12-01 补登 6 条"契约与后端都在、此表漏登记"的路由（legacy 匿名历史内容治理 +
  // 工单私信证据 + 骑手资金视图）。补登不改口径：幂等键/租户上下文/游标分页这些审计规则
  // 打印到这里即同样生效，此前它们只是没被扫到。
  '/api/v2/admin/errand/riders/{id}/finance': ['get'],
  '/api/v2/admin/feedback/{feedbackId}/dm-evidence': ['post', 'get'],
  '/api/v2/admin/secondhand/legacy-anonymous-notice-policy': ['get', 'put'],
  // 2026-12-08 历史匿名策略审批（列表/申请/裁决）与逐条逾期处置审计：3 路径、4 操作。
  '/api/v2/admin/secondhand/legacy-anonymous-policy-approvals': ['get', 'post'],
  '/api/v2/admin/secondhand/legacy-anonymous-policy-approvals/{id}/decision': ['post'],
  '/api/v2/admin/secondhand/legacy-anonymous-overdue-audits': ['get'],
  '/api/v2/admin/secondhand/legacy-republish-consents': ['get'],
  '/api/v2/comments/me/legacy-anonymous': ['get'],
  '/api/v2/secondhand/me/legacy-anonymous-comments': ['get'],
  '/api/v2/secondhand/meeting-places': ['get'],
  '/api/v2/secondhand/meeting-places/{placeCode}/slots': ['get'],
}

const WRITE_METHODS: HttpMethod[] = ['post', 'put', 'patch', 'delete']
const HTTP_METHODS: HttpMethod[] = ['get', 'post', 'put', 'patch', 'delete']
const TABLE_OPERATIONS = Object.entries(ROUTE_TABLE).flatMap(([path, methods]) => methods.map((method) => ({ path, method })))
const TABLE_WRITE_COUNT = TABLE_OPERATIONS.filter((entry) => WRITE_METHODS.includes(entry.method)).length
const TABLE_ADMIN_COUNT = TABLE_OPERATIONS.filter((entry) => entry.path.startsWith('/api/v2/admin/')).length
/** 游标分页集合的数量（附录B 路由表中所有返回集合的读取口）。 */
// 2026-09-29：+2 接单广场（GET /errand/orders/open）+ 收藏夹条目（GET /favorites/folders/{id}/items）
// 2026-09-29 二手/跑腿 V4 批次：+1 我的发布列表（GET /secondhand/listings/mine）= 37
// 2026-09-29 跑腿 V4 第二批：+2 管理端队列（GET /admin/errand/orders、GET /admin/errand/rescue-queue）= 39
// 2026-09-30 跑腿 V4 第五批（6.1）：+1 校园区域列表（GET /admin/errand/zones）= 40
// 注意：GET /errand/orders/{id}/evidence 是按单聚合的有界清单（ErrandEvidenceListResponse），不翻页，不计入此分母。
// 2026-09-30：+1 listCommentReplies（楼中楼回复读取），41 → 42。
// 2026-09-30：+1 adminListReports（举报裁决队列），42 → 43。
// 2026-09-30 二手闲置审核流：+1 商品审核队列（GET /admin/secondhand/listings，state 默认 REVIEWING）= 44。
// 2026-10-04 互动明细读端（GET /reactions/{targetType}/{targetId}/actors）：45 个列表操作
// 2026-10-06 话题系统 v1 读路径：+2（GET /topics 话题广场 + GET /topics/{id}/contents 话题内容流）= 48
// 2026-10-06 串文 v1：+1 GET /contents/{id}/thread（串后续帖，叙事正序）= 49
// 2026-10-06 话题管理：+1 GET /admin/topics（管理端话题全集）= 50
// 2026-10-07 管理端素材库（GET /admin/media，本租户 APPROVED 元数据游标分页）：50 → 51
// 2026-10-08 批次：+1 GET /users（新消息选人搜索）；工作树在途批次带入 +2（二手 want 列表族）= 54
// 2026-10-10 补登 RBAC/提现队列：+3 游标列表口（GET /admin/withdrawals、GET /admin/roles/{roleId}/members、
// GET /admin/users/{accountId}/role 的候选成员翻页），56 → 59
// 2026-10-14 补登：+1 广告位投放队列（GET /admin/ad-slots，x-list: true），60 → 61。
// 2026-10-15 补登（V88）：+1 登录日志（GET /admin/security/login-logs，x-list: true），61 → 62。
// 2026-10-18 V94 活动报名：+2 列表读取（GET /activities/signups/mine、GET /admin/activities/{id}/signups），62 → 64。
// 2026-10-24 治理三连：+2（评论治理列表、私信会话列表——均 x-list 游标信封），64 → 66。
// 2026-10-29 资金补偿工单：+1 游标列表（GET /admin/funds/compensation-cases，x-list），74 → 75。
// 2026-10-31 作者中心我的帖子 + 平台通知收件箱：+2 游标列表（GET /contents/mine、GET /notifications/platform），75 → 77。
// 2026-10-31 V129 审批中心：+1 游标列表（GET /admin/approvals），77 → 78。
// 2026-10-31 V131 二手议价：+2 游标列表（我的还价 / 收到的还价），78 → 80。
// 2026-10-31 V135 积分商城：+2 游标列表（我的兑换记录 / 管理端兑换队列），80 → 82。
// 2026-11-15 内容治理申诉：+1 游标队列（GET /admin/appeals，x-list），82 → 83。
// 2026-12-01 legacy 匿名历史内容治理：+2 游标队列（GET /comments/me/legacy-anonymous、
//   GET /secondhand/me/legacy-anonymous-comments；管理端复投同意队列此前已计入），89 → 91。
// 2026-12-08 策略审批列表与逐条逾期处置审计各新增一个游标 GET：95 → 97。
const EXPECTED_LIST_OPERATIONS = 98
/** 幂等键由适配器从供应商通知 ID 派生的封闭例外清单（除此以外一律 required: true）。 */
const DERIVED_IDEMPOTENCY_OPERATIONS = ['wechatPayCallback', 'tianquePayCallback']
/**
 * Closed, endpoint-specific exception list: writes whose duplicate rejection lives in the
 * domain layer (transactional unique key or state-machine guard), so no request key is consumed.
 * Every entry must state why entry-level dedup is unnecessary — the default stays "declare the key".
 */
const UNIQUE_CONSTRAINT_IDEMPOTENCY_EXCEPTIONS = {
  adminUpdateSecondhandChannelComplaintPolicy: 'expectedVersion compare-and-set permits only one write for a policy version. A repeated request returns a conflict and the client reads back the current policy. The request key is validated but not stored.',
  rateSecondhandOrder: 'Database uniqueness on tenant, order, and rater returns 409 for duplicate submissions; this service does not consume request keys.',
  // V101 跑腿双向评价（2026-10-23）：一人一单一次由 (order_id, rater_account_id) 唯一键裁决——
  // 重复提交一律 409（不静默返回旧行），幂等键仅按契约 (vi) 声明，不消费。
  errandRateOrder: 'Database uniqueness on order and rater returns 409 for duplicate ratings; this service does not consume request keys.',
  // V102/P1 催单：重复触达由催单冷却 CAS（last_urge_at 冷却窗）裁决为 429，端点不消费请求键。
  errandUrgeOrder: 'Urge dedup is adjudicated by the per-order cooldown CAS (last_urge_at window returns 429); no request key consumed.',
  // 工单私信证据关联（2026-12-01）：工单 ↔ 私信举报的一对一由 (tenant, ticket) 唯一键裁决。
  // 重放同一 reportId 直接返回（replay-safe）；换一个 reportId 因"关联不可修改"被 409 拒绝。
  adminLinkFeedbackDmEvidence: 'One-to-one ticket/report link is arbitrated by the (tenant, ticket) unique key: replaying the same reportId is a no-op, a different one returns 409. No request key consumed.',
  // V94 活动报名族（2026-10-18）：三态的"拒重复"都在领域层，端点不读请求键——
  // 报名：一人一活动一行（tenant+activity+account 唯一），重放返回 200 + 既有行，仅首次插库 201；
  // 取消：状态机守卫，重复取消/已签到取消一律 409，不静默成功；
  // 签到：已签到重扫返回 200 现状（候补/已取消来签到才 409）——检票口重试不该卡住一个人。
  signUpForActivity: 'One signup row per tenant+activity+account (transactional unique key): replay returns 200 with the existing row, 201 only on first insert; no request key consumed.',
  cancelMyActivitySignup: 'Domain state guard rejects duplicate cancels with 409 (already cancelled or already checked in — never silently succeeds); no request key consumed.',
  adminCheckInActivitySignup: 'Repeat scans are idempotent in the domain (already CHECKED_IN returns current facts with 200); waitlisted or cancelled arrivals conflict with 409; no request key consumed.',
  // V133 邀请码族：建码由"同校一人一张 ACTIVE 码"生成列唯一键裁决（并发输家回读赢家），
  // 兑换由 uk_invite_invitee 终身一次 + 同码重放返回首次结果裁决；端点不消费请求键。
  ensureMyInviteCode: 'One ACTIVE code per tenant+inviter enforced by a generated-column unique key; concurrent calls return the winner code; no request key consumed.',
  redeemInviteCode: 'Lifetime one redemption per invitee enforced by uk_invite_invitee; replay of the same code returns the first result, a different code conflicts with 409; no request key consumed.',
  // V134 每日任务领取：uk_task_claim(account, task, claim_date) 兜底一天一次，重放返回首次奖励值。
  claimGrowthTaskReward: 'One claim per account+task+campus day enforced by uk_task_claim; replay returns the first reward without awarding again; no request key consumed.',
  // V-20 同意闭环：再同意由 uk_user_consent(account_id, doc_key, doc_version) 裁决——
  // 重复提交同一版本 200 回读已落的那一行（首次同意时刻不刷新），端点不消费请求键。
  recordConsent: 'Re-consent dedup is enforced by uk_user_consent (account, docKey, docVersion): replaying the same version returns the existing row with its original consentedAt; no request key consumed.',
  // V175 骑手定向邀约（2026-11-12，并行线在途）：拒绝是状态机动作——已拒绝/已过期/订单已被接走
  // 一律 409 ERRAND_INVITE_CLOSED，端点声明 Idempotency-Key 只是与全体写操作同形，不消费请求键
  // （控制器签名不带该头，见 V2ErrandRiderInviteController#decline）。
  declineErrandRiderInvite: 'Decline is adjudicated by the invite state machine (already declined / expired / order already taken all return 409 ERRAND_INVITE_CLOSED); the endpoint does not read the header.',
} as const
/**
 * 切换窗口的两条只读判据（封闭豁免清单，下面三处都做了**双向**断言，不许悄悄扩表或留过期豁免）。
 *
 * 三条豁免同源于一个实现事实：它们在 `V2GatewayProperties.gateExemptPaths` 的默认值里
 * （版本闸门与停写闸门都不作用于它们），而 `blue-green-deploy.ps1` 读判据用的 `Invoke-HttpGet`
 * **一个请求头都不发**（只有写探针 `Invoke-WriteProbe` 显式带 `X-Client-Version`，见该函数注释）。
 * 因此：
 *  - 不要求 `X-Client-Version` —— 写进契约成 required 就是假契约，还会诱导别人把判据改成
 *    "没带头就 426"；那正是停写窗口里最不该断的一条路（`docs/evidence/VC-175` 的 A13 变异量过这个坑）。
 *  - 5xx 仍回视图而不是 Error 信封 —— 探测端点"状态即载荷"，发布脚本要读 `failed` / `reason` 字段，
 *    换成信封就等于把"事实不可得"重新变成一个只能靠状态码猜的响应。
 */
const CUTOVER_PROBE_OPERATIONS = ['healthReady', 'healthMigrations']
const HEADERLESS_IMAGE_OPERATIONS = ['getPublicAgreementImage']
/** 不需要 bearer token 的封闭例外清单（含上面两条判据：免鉴权是它们能被发布机读到的前提）。
 *  listPublicCampuses（V78）：注册页拿到令牌前就要选校区、小程序登录前要做就近检测，
 *  响应只有校区 ID/名称/坐标，没有任何账号或业务数据；服务端缺省公开集见 V2GatewayProperties。 */
const PUBLIC_OPERATIONS = ['getPublishedAgreement', 'listPublishedAgreements', ...HEADERLESS_IMAGE_OPERATIONS,
  'authRegister', 'authLogin', 'authWechatSession', 'authRefresh', 'wechatPayCallback', 'tianquePayCallback',
    'listPublicCampuses', 'submitAccountAppeal',
    // V-20 同意闭环：注册页在拿到令牌前就要渲染协议勾选区并缓存版本（与 getPublishedAgreement 同因），
    // 响应只有协议键/版本/名称/正文页路径，没有任何账号或业务数据。
    'listConsentsRequired',
    // V137 平台客服联系方式：帮助页「微信客服」入口的引导性读口，匿名可达
    // （响应只有二维码媒体 UUID 与公告两项，没有任何账号或业务数据）。
    'getContactSupport',
    // V71 登录前置三件套：图形验证码签发、找回密码的挑战与确认都在「拿到令牌之前」使用，
    // 响应只有验证码图片/PNG 与题目键，不回显账号是否存在（枚举防线见 V2GatewayProperties 的匿名档位）。
    'authGetCaptcha', 'authPasswordResetChallenge', 'authPasswordResetConfirm',
    ...CUTOVER_PROBE_OPERATIONS]
const FORBIDDEN_PAGINATION_FIELDS = ['page', 'pageNum', 'pageSize', 'size', 'offset', 'total', 'pageToken', 'nextPageToken', 'currentPage']
/**
 * 响应 schema 侧的黑名单 = 查询参数黑名单去掉 `total`。
 *
 * P3-8 起 `FollowListResponse.total` 是**关系真实总数**：`items` 会因隐私不可见而少人，
 * 页长代表不了总数，所以响应必须能带一个计数字段。`total` 是**响应**字段而非分页入参，
 * 因此只在响应侧放行、且必须逐 schema 登记（见 TOTAL_COUNT_SCHEMA_EXEMPTIONS）；
 * 作为**查询参数**仍一律禁止——分页协议只有 `cursor` + `limit` 一条。
 */
const FORBIDDEN_SCHEMA_PAGINATION_FIELDS = FORBIDDEN_PAGINATION_FIELDS.filter((name) => name !== 'total')
/**
 * 允许在响应 schema 暴露 `total` 的封闭清单（`allObjectSchemas` 的组件全路径）。
 * 双向断言：清单外出现 `total` 即失败；清单内的 schema 一旦不再回 `total`，登记也必须一并删掉。
 */
const TOTAL_COUNT_SCHEMA_EXEMPTIONS = [
  'components/schemas/FollowListResponse',
  // 2026-11-03 P2-10 通知未读数聚合：total 是九个类目未读之和（全局计数，不是分页总条数），
  // 端点无游标、无翻页，客户端工具栏直接显示该值。
  'components/schemas/NotificationUnreadCounts',
]
const UUID_V7_PATTERN = '^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$'
const ERROR_ENVELOPE_FIELDS = ['code', 'details', 'httpStatus', 'message', 'number', 'retryable', 'traceId']
/** 供应商历史报文豁免 RFC3339 规则（原样接收，适配器负责转换）。 */
const LEGACY_PROVIDER_SCHEMAS = /CallbackPayload|ProviderCallbackAck/
/**
 * 非游标的「有界清单」信封（封闭清单，名字是 allObjectSchemas 的组件全路径）：
 * 按单个订单/单块看板聚合返回，条数天然有限、不翻页。2026-09-29 跑腿 V4 第二批：
 * ErrandEvidenceListResponse（按单聚合的阶段证据，参与方仅合格证据、管理员全量）。
 * 2026-09-29 跑腿 V4 第三批：ErrandConfigBoard（配置中心看板，固定字段集合 published/drafts/history，
 * 草稿与历史版本天然有界）。新成员必须先论证"为什么不翻页"，并在 openapi.yaml 的 schema description 里写明同因。
 */
const BOUNDED_ITEM_LIST_SCHEMAS = [
  'components/schemas/AdminMerchantStatementRouteList',
  'components/schemas/AdminMerchantStatementDayList',
  'components/schemas/ErrandEvidenceListResponse',
  'components/schemas/ErrandConfigBoard',
  'components/schemas/ErrandRiskAppealListResponse',
  // 2026-10-31 二手订单状态轨迹：一单的 trade_order_move 事实有界（maxItems 200），
  // 当事人一次拉全、按发生顺序渲染，不翻页。
  'components/schemas/SecondhandOrderTimelineResponse',
  // 运营每条专题最多精选 30 件，按固定编排顺序一次返回。
  'components/schemas/SecondhandCampaign',
  // 2026-11-29 目标消息上下文：items 是目标前后各 ≤20 条的有界窗口（maxItems 41），
  // 用 olderCursor/newerCursor 续读窗口外侧，不是 items+nextCursor+hasMore 的通用列表信封。
  'components/schemas/DmMessageContext',
  // 2026-10-30 交接收件箱：只含"给我的、仍 OFFERED"的交接，单账号同时可接要约以个位数计
  // （发起方同一订单同时只能有一条 OPEN，且交接是短时动作），maxItems 100，一次拉全不翻页。
  'components/schemas/ErrandIncomingHandoffList',
  // 2026-11-29 后台交接定位时段历史：一单交接次数以个位数计，有 errand.orders 权限，不返回坐标。
  'components/schemas/AdminErrandHandoffLocationHistory',
  // 2026-10-09 地址簿：每账号硬上限 50 条（服务端 QUOTA_EXCEEDED），列表一次拉全、不翻页。
  'components/schemas/AddressBookListResponse',
  // 2026-11-06 组局报名名册（P0-8）：items 有界（上限=容量 maxItems 500），一次拉全、不翻页。
  'components/schemas/PartyMembersView',
  // 2026-10-10 V72 权限目录分组：items 是 AdminPermissionCatalog 的固定词表（条数由代码封死，
  // 不随租户数据增长），角色编辑器一次拉全渲染勾选树，不翻页。
  'components/schemas/AdminPermissionGroup',
  // 2026-10-09 工作树在途批次（V69）：校区即租户全集（maxItems 200），管理端一次拉全、不翻页。
  'components/schemas/CampusListResponse',
  // V78 公开校区列表：同上——校区即租户全集（只出 ACTIVE，maxItems 200），学校行数以个位数计，
  // 注册页选校/就近检测一次拉全、不翻页（openapi schema description 写明同因）。
  'components/schemas/CampusPublicListResponse',
  // 2026-10-09 工作树在途批次（V69）：支付渠道固定两条（微信/天阙），逐渠道一行、一次拉全、不翻页。
  'components/schemas/PaymentChannelsView',
  // V82 敏感词库：单页有界 ≤200（x-list: false + limit 上限 200 + maxItems 200），管理端一次拉全、不翻页。
  'components/schemas/AdminSensitiveWordListResponse',
  // V82 敏感词批量新增回执：新增行 ≤ 请求 maxItems 200（外加重复跳过词清单），是命令回执而非分页列表。
  'components/schemas/AdminSensitiveWordAddResultResponse',
  // V88 安全策略：条目由服务端白名单封死（当前 9 键），一次拉全、不翻页。
  'components/schemas/AdminSecurityPolicyListResponse',
  // V88 IP 白名单：管理端维护的少量条目，一次拉全、不翻页。
  'components/schemas/AdminIpWhitelistListResponse',
  // 2026-10-24 私信治理：单会话单页有界 ≤200（x-list: false + limit 上限 200 + maxItems 200），
  // 与二手订单聊天查看（AdminOrderConversationView.messages）同口径——取证一次拉全，不翻页。
  'components/schemas/AdminDmMessagesResponse',
  // V109 底部导航配置体：槽位硬上限 5（maxItems 5），是配置对象不是数据列表。
  'components/schemas/NavConfigPayload',
  // 2026-10-31 M2-2 订阅模板配置：kind 词表由通知渠道配置封死（maxItems 32），一次拉全、不翻页。
  'components/schemas/NotificationSubscribeConfigResponse',
  // 2026-11-03 P0-05：红冲候选 = 单张工单差异主体在账本里落过的业务事件，以个位数计，
  // 是裁决表单的选项集而非数据列表；服务端 maxItems 50 兜底，一次拉全、不翻页。
  'components/schemas/AdminCompensationOriginalEventListResponse',
  // V109 底部导航客户端下发体：同上——配置下发（含短时效图标 URL 换发口径），槽位硬上限 5。
  'components/schemas/NavConfigClient',
  // V109 底部导航管理端视图：同一配置对象的管理端形态（含 audit 元数据），槽位硬上限 5。
  'components/schemas/AdminNavConfig',
  // V109 底部导航更新请求体：请求载荷不是响应信封（items 为配置槽位数组，≤5）。
  'components/schemas/AdminNavConfigUpdateRequest',
  // V119 渠道运行时状态：固定两行（WECHAT/TIANQUE），状态视图不是分页列表。
  'components/schemas/PaymentChannelRuntimeStatus',
  // 2026-10-25 私信转发回执：items 是按入参 targetConversationIds 顺序返回的新消息
  //（maxItems 20，命令回执而非分页列表——与批量新增回执同口径）。
  'components/schemas/DmMessageForwardResponse',
  // 2026-10-25 二手分类/成色目录：服务端词表封死（code+name+sortOrder 固定集），
  // 客户端拉取一次全量渲染筛选器，不翻页（公开目录列表）。
  'components/schemas/CatalogList',
  'components/schemas/AdminCatalogList',
  // 2026-10-28 全局搜索热搜词榜：近 7 天搜索次数 TOP N（limit 默认 10、上限由调用方封死），
  // 一次拉全渲染，不翻页（有界榜单，非游标流）。
  'components/schemas/HotWordsResponse',
  // 2026-10-28 导出记录列表：GET /admin/exports?limit=20 只回最近一页（listRecent 有界），
  // 业务页内嵌「导出记录」抽屉一次拉全、不翻页。
  'components/schemas/ExportJobListResponse',
  // V126 运营推送历史：与导出记录同口径——GET /admin/push-tasks?limit=20 只回最近一页
  //（listRecent 有界、创建量低频），管理后台"消息推送"页一次拉全、不翻页。
  'components/schemas/AdminPushTaskListResponse',
  'components/schemas/FeedbackAssigneeList',
  // 2026-11-10 跨校报表：窗口一次最多 366 天 × 4 指标 × 显式授权学校（校区即租户全集，maxItems 200），
  // 服务端按 rowCount 一次性算出整段明细给前端画表，没有更大的数据在后面等翻页——
  // 它是报表区间结果而不是游标流，openapi schema description 写明同因。
  'components/schemas/AdminCrossTenantStats',
  // 2026-11-12 V175 骑手定向邀约（并行线在途）：骑手端清单只含「给我的、仍 PENDING、未过期、
  // 且订单还没有骑手」的邀约，服务端上限 50 条，一次拉全不翻页；管理端清单按单查——一张单
  // 同一时刻的邀约对象以个位数计（后台是点名请人，不是批量群发）。
  // 两者都是「按人/按单少量」的有界清单，不是游标流。
  'components/schemas/RiderInvitePage',
  'components/schemas/AdminErrandRiderInvites',
  // 2026-11-29 评论详情上下文：以目标评论为中心的双向窗口（items 上限 41，另有 olderCursor/newerCursor
  // 与 hasOlder/hasNewer 表示前后还有没有），不是单向游标流；一次给根评论 + 窗口，避免详情页拼多次请求。
  'components/schemas/CommentContext',
]

// ==================== 小工具 ====================

function isObject(value: unknown): value is Json {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

function refTarget(ref: string): Json | undefined {
  if (!ref.startsWith('#/')) return undefined
  const walked = ref.slice(2).split('/').reduce<unknown>((node, token) => {
    const key = token.replace(/~1/g, '/').replace(/~0/g, '~')
    return isObject(node) ? node[key] : undefined
  }, doc)
  return isObject(walked) ? walked : undefined
}

/** 解 $ref 链（本契约无自引用环，深度上限只是保险）。 */
function deref(node: unknown): unknown {
  let current = node
  for (let depth = 0; depth < 8; depth += 1) {
    if (!isObject(current)) return current
    const ref = current.$ref
    if (typeof ref !== 'string') return current
    const target = refTarget(ref)
    if (!target) throw new Error(`无法解析的 $ref: ${ref}`)
    current = target
  }
  return current
}

function schemaType(node: unknown): string[] {
  const schema = deref(node)
  if (!isObject(schema)) return []
  const raw = schema.type
  if (typeof raw === 'string') return [raw]
  if (Array.isArray(raw)) return raw.filter((item): item is string => typeof item === 'string')
  return []
}

function propertiesOf(schema: Json | undefined): Record<string, unknown> {
  return isObject(schema) && isObject(schema.properties) ? (schema.properties as Record<string, unknown>) : {}
}

function isMoneyField(name: string): boolean {
  return /amount/i.test(name) || /minor$/i.test(name)
}

interface OperationView {
  path: string
  method: HttpMethod
  operationId: string
  operation: Json
  pathItem: Json
}

function operations(): OperationView[] {
  const result: OperationView[] = []
  const paths = doc.paths
  if (!isObject(paths)) throw new Error('openapi.yaml 缺少 paths')
  for (const [path, rawPathItem] of Object.entries(paths)) {
    if (!isObject(rawPathItem)) continue
    for (const method of HTTP_METHODS) {
      const operation = rawPathItem[method]
      if (!isObject(operation)) continue
      result.push({
        path,
        method,
        operationId: typeof operation.operationId === 'string' ? operation.operationId : `${method}-${path}`,
        operation,
        pathItem: rawPathItem,
      })
    }
  }
  return result
}

function mergedParameters(view: OperationView): Json[] {
  const collect = (raw: unknown): Json[] => (Array.isArray(raw) ? raw.filter(isObject) : [])
  return [...collect(view.pathItem.parameters), ...collect(view.operation.parameters)].map(
    (parameter) => deref(parameter) as Json,
  )
}

function responseEntries(operation: Json): Array<[string, Json]> {
  if (!isObject(operation.responses)) return []
  return Object.entries(operation.responses).filter((entry): entry is [string, Json] => isObject(entry[1]))
}

/** raw=true 返回未解引用的 schema（用于断言"确实写成 $ref"）。 */
function schemaOfResponse(response: Json, raw = false): Json | undefined {
  if (!isObject(response.content)) return undefined
  const media = response.content['application/json'] ?? response.content['text/event-stream']
  if (!isObject(media) || !isObject(media.schema)) return undefined
  return raw ? media.schema : (deref(media.schema) as Json)
}

/** 遍历文档中所有对象 schema（组件 + 请求/响应内联），供全局字段规则使用。 */
function* allObjectSchemas(): Generator<{ schema: Json; name: string }> {
  const components = isObject(doc.components) && isObject(doc.components.schemas)
    ? (doc.components.schemas as Record<string, unknown>)
    : {}
  for (const [name, value] of Object.entries(components)) {
    yield* descend(value, `components/schemas/${name}`, new Set<unknown>())
  }
  const paths = isObject(doc.paths) ? (doc.paths as Record<string, unknown>) : {}
  for (const [path, rawPathItem] of Object.entries(paths)) {
    if (!isObject(rawPathItem)) continue
    for (const method of HTTP_METHODS) {
      const operation = rawPathItem[method]
      if (!isObject(operation)) continue
      const body = isObject(operation.requestBody) ? operation.requestBody.content : undefined
      if (body !== undefined) yield* descend(body, `paths.${path}.${method}.requestBody`, new Set<unknown>())
      for (const [status, response] of responseEntries(operation)) {
        if (isObject(response.content)) yield* descend(response.content, `paths.${path}.${method}.${status}`, new Set<unknown>())
      }
    }
  }
}

function* descend(node: unknown, name: string, seen: Set<unknown>): Generator<{ schema: Json; name: string }> {
  if (Array.isArray(node)) {
    for (const item of node) yield* descend(item, name, seen)
    return
  }
  if (!isObject(node) || seen.has(node)) return
  seen.add(node)
  if (isObject(node.properties)) yield { schema: node, name }
  for (const key of ['properties', 'items', 'additionalProperties', 'allOf', 'oneOf', 'anyOf', 'not', 'patternProperties', 'content', 'schema']) {
    const child = node[key]
    if (isObject(child) || Array.isArray(child)) yield* descend(child, name, seen)
  }
}

/** 收集某个 schema 内的全部属性名（含 $ref 展开与 allOf/oneOf 分支）。 */
function propertyNamesIn(schema: unknown, out = new Set<string>(), seen = new Set<unknown>()): Set<string> {
  if (Array.isArray(schema)) {
    for (const item of schema) propertyNamesIn(item, out, seen)
    return out
  }
  const node = deref(schema)
  if (!isObject(node) || seen.has(node)) return out
  seen.add(node)
  for (const key of Object.keys(propertiesOf(node))) out.add(key)
  for (const key of ['properties', 'items', 'additionalProperties', 'allOf', 'oneOf', 'anyOf', 'not']) {
    if (node[key] !== undefined) propertyNamesIn(node[key], out, seen)
  }
  return out
}

// ==================== (i)(ii) 路由面 ====================

describe('V2 路由表', () => {
  it('路径与 HTTP 方法与路由表完全一致（不多不少）', () => {
    const actual = new Map<string, string[]>()
    for (const [path, rawPathItem] of Object.entries(doc.paths as Json)) {
      if (!isObject(rawPathItem)) continue
      actual.set(path, HTTP_METHODS.filter((method) => isObject(rawPathItem[method])).sort())
    }
    expect([...actual.keys()].sort()).toEqual(Object.keys(ROUTE_TABLE).sort())
    for (const [path, methods] of Object.entries(ROUTE_TABLE)) {
      expect(actual.get(path), `${path} 的方法集`).toEqual([...methods].sort())
    }
    expect(operations().length).toBe(TABLE_OPERATIONS.length)
    // 2026-09-23：+1 导出取件（adminGetExport）
    // 2026-09-28：+4 C 端校园（announcements/activities/boards/feedback）+1 二手列表口
    // （GET /secondhand/listings，契约早有、路由表漏抄），权威路由表共 120 条操作。
    // 2026-09-29：+7 支付意图（POST /secondhand/orders/{id}/pay）、接单广场（GET /errand/orders/open）、
    // 认证材料重签（POST /verifications/{id}/evidence-upload-url）、页面草稿三条
    // （POST /admin/pages/drafts、GET+PUT /admin/pages/{pageId}/drafts）、
    // 收藏夹条目读取（GET /favorites/folders/{id}/items，路由表补抄），共 127 条操作。
    // 2026-09-29 二手批次：+3 我的发布（GET /secondhand/listings/mine）、卖家下架
    // （POST /secondhand/listings/{id}/remove）、买家取消未支付订单（POST /secondhand/orders/{id}/cancel）。
    // 2026-09-29 跑腿 V4：+4 详情（GET /errand/orders/{id}）与 location/receipt-code/dispute，
    // -1 /errand/orders/{id}/complete（被 /receipt-code 取代），共 133 条操作。
    // 2026-09-29 跑腿 V4 第二批：+9 联系方式视图/事件留痕/证据清单/收货码重签（4 条公开）
    // 与管理端队列/详情/收货码重置/敏感联系方式查看/救援队列（5 条 admin），共 142 条操作。
    // 2026-09-29 跑腿 V4 第三批：+5 用户跑腿档案（GET /admin/users/{id}/errand-profile）
    // 与配置中心四条（GET /admin/errand/config、POST drafts、POST drafts/{id}/publish、
    // POST rollback），共 147 条操作。
    // 2026-09-30 跑腿 V4 第四批（6.2/6.4）：+6 SLA 救援任务（GET/POST /sla-tasks、
    // POST /sla-tasks/{taskId}/close）与风险误判申诉（GET/POST /risk-appeals、
    // POST /risk-appeals/{appealId}/resolve），共 153 条操作。
    // 2026-09-30 跑腿 V4 第五批（6.1）：+7 校园区域（GET/POST /admin/errand/zones、
    // PUT /admin/errand/zones/{id}）与骑手中转交接（GET/POST /errand/orders/{id}/handoff、
    // POST .../handoff/confirm、POST .../handoff/cancel），共 160 条操作。
    // 2026-09-30 二手闲置 V2 批次：+6 发布资格策略（GET /secondhand/publish-policy）、
    // 会员产品与权益（GET /secondhand/membership）、购买会员（POST /secondhand/membership/orders）、
    // 管理端全局设置（GET+PUT /admin/secondhand/settings）。信用分读取端点已按产品要求下线。
    // 2026-09-30 论坛 P0 止血：+1 楼中楼回复读取（GET /comments/{id}/replies，
    // 此前回复只有 POST、全端无法展开楼中楼），共 167 条操作。
    // 2026-09-30 论坛 Phase 1：+1 删除自己的评论（DELETE /comments/{id}，
    // 领域 delete 用例早已完备、此前无任何 REST 入口），共 168 条操作。
    // 2026-09-30 低代码平台（阶段五）：+1 运行时按 pageKey 拉取当前 PUBLISHED 版本
    // （GET /lowcode/pages/{pageKey}/runtime），共 169 条操作。
    // 2026-09-30 论坛治理闭环：+2 举报裁决队列（GET /admin/reports）与裁决
    // （POST /admin/reports/{id}/decision，折叠评论的唯一解封通道），共 171 条操作。
    // 2026-09-30 论坛 Phase 1 第四批：+3 收藏夹改名/删除（PATCH+DELETE /favorites/folders/{id}）
    // 与通知全部已读（PUT /notifications/read-all，服务 markAllRead 此前零调用），共 174 条操作。
    // 2026-09-30 二手闲置审核流：+2 商品审核队列（GET /admin/secondhand/listings）与
    // 审核决策（POST /admin/secondhand/listings/{id}/review），共 176 条操作。
    // 2026-09-30 二手 360° 档案：+1 查看即审计（GET /admin/secondhand/users/{id}/profile）
    // 2026-09-30 到期处理预览：+1 GET /secondhand/membership/expiry-preview，共 178 条操作。
    // 2026-10-02 低代码数据源背书：+1 GET /activities/{activityId}（ds-activity-detail 之前声明了无契约背书的端点），共 183 条操作。
    // 2026-10-02 举报目标预览：+1 GET /admin/comments/{id}（B1.5 盲裁收口），共 184 条操作。
    // 2026-10-02 论坛设置中心（B5）：+3 GET/PUT /admin/forum/settings + GET /forum-settings/client，共 187 条操作。
    // 2026-10-04 通知退订偏好（B9）：+2 GET/PUT /notification-preferences（设置页退订，服务端值域判定），共 189 条操作。
    // 2026-10-04 互动明细读端：+1 GET /reactions/{targetType}/{targetId}/actors（作者可见谁表态过），共 190 条操作。
    // 2026-10-05 跑腿发单：+1 POST /errand/orders（发布跑腿单，UNPAID 待支付），190 → 191。
    // 2026-10-05 跑腿去支付：+1 POST /errand/orders/{id}/pay（发布者支付意图），191 → 192。
    // 2026-10-05 用户拉黑：+2 GET/POST /users/blocks（清单 + 状态设置），192 → 194。
    // 2026-10-05 微信无感登陆：+1 POST /auth/wechat/session（weapp 专用），194 → 195
    // 2026-10-06 话题系统 v1：+2 GET /topics + GET /topics/{id}/contents（读路径，无写口），195 → 197
    // 2026-10-06 投票机制重建：+1 POST /contents/{id}/poll/vote（一人一票可改，V57 事实表），197 → 198
    // 2026-10-06 串文 v1：+1 GET /contents/{id}/thread（同作者线性追帖，V60 thread_root_id），198 → 199
    // 2026-10-06 话题管理：+2 GET/POST /admin/topics（幂等创建 + 全量列表），199 → 201
    // 2026-10-07 页面修订历史：+2 GET /admin/pages/{pageId}/revisions、GET .../revisions/{revision}
    // （草稿修订线元数据 + 按修订读取含 schema，append-only 修订线首次可读），201 → 203
    // 2026-10-07 管理端素材库：+1 GET /admin/media（本租户 APPROVED 元数据游标分页），203 → 204
    // 2026-10-07 素材预览签名地址：+1 GET /admin/media/{mediaId}/download-url，204 → 205
    // 2026-10-07 素材预览签名地址：+1 GET /admin/media/{mediaId}/download-url，205 → 206
    // 2026-10-08 在途批次（二手 want/评论/编辑）：+9；本批次（关系聚合/用户搜索/DM 请求）：+5，206 → 220
    // 2026-10-08 审核预览签名地址（产品拍板）：+1 GET /admin/media/{mediaId}/audit-url（不限 APPROVED，
    // 每次签发写 media.audit-preview 审计），220 → 221；并行批收笔补记：+2（dm/seller 概览等），221 → 224
    // 2026-10-08 二手闲置对标批次：+1 PATCH /secondhand/listings/{id}（编辑/降价），224 → 225
    // 2026-10-09 地址簿（V70）：+6 GET/POST /addresses、PATCH/DELETE /addresses/{id}、pin、use，225 → 231
    // 2026-10-09 工作树在途批次（V69/V71）：+10 校区 get/post、校区 PUT、支付渠道 GET、
    //   审核证据 GET、验证码 GET、找回 challenge/confirm、密保 get/put，231 → 241
    // 2026-10-10 补登 RBAC/提现队列/权限读口 12 个操作（241 → 254），与契约逐字对齐。
    // 2026-10-12 H5 同源代理上传：+2 POST /media/{id}/bytes 与 /verifications/{id}/evidence-bytes
    //（浏览器直传被 CSP 拦，服务端代写同源通道），254 → 256
    // 2026-10-12 仲裁举证登记：+1 POST /orders/{id}/arbitration/{caseId}/evidence，256 → 257
    // 2026-10-13 审查补登：+8（骑手 approve/suspend、两类纠纷裁决、默认骑手、风控登记、
    //   媒体直链、二手退货登记），257 → 265
    // P0-1 驳回骑手（POST /admin/errand/riders/{id}/deny）+1，265 → 266
    // P0-4 媒体审核台：+2（GET 队列、POST 决策），266 → 268
    // P2-31 骑手放弃接单：+1（POST release），268 → 269
    // P1-13 骑手资质等级调整：+1（POST qualification），269 → 270
    // 2026-10-14 补登（V82 敏感词库 4 + 审核推送流 1、V85 广告位 4、组局 v1 2）= 11 个操作，272 → 283。
    // 2026-10-15 补登：+1 GET /errand/orders/{id}/receipt-code（getErrandReceiptCode，发布者查收货码），283 → 284。
    // 2026-10-15 补登（V88 安全管控 6 个操作：登录日志 1 + 安全策略 2 + IP 白名单 3），284 → 290。
    // 2026-10-15 补登（客诉沟通记录）：+1 GET /admin/orders/{id}/conversation，290 → 291。
    // 2026-10-17 补登（S1 骑手证件查看）：+1 GET /admin/errand/riders/{id}/documents，291 → 292。
    // 2026-10-17 补登（V91 骑手规则培训考试）：+1 POST /errand/riders/me/training-pass，292 → 293。
    // 2026-10-18 补登（课程评价 + 用户治理 + 评论治理 + 批量操作），293 → 307：
    //   +5 用户侧课程面（GET /courses、GET /courses/{id}、GET+POST /courses/{id}/ratings、DELETE /ratings/{id}）；
    //   +6 管理端用户治理（GET 详情、GET timeline、禁言/解禁、拉黑/解封）；
    //   +1 管理端评论删除（POST /admin/comments/{id}）、+1 内容批量操作（POST /admin/content/batch-action）；
    //   另补登 2 处漏登方法：GET /errand/orders/{id}/location、POST /admin/comments/{id}。
    // 2026-10-18 V94 活动报名闭环再补：+6 操作（报名 POST、我的报名 GET+DELETE、我的列表 GET、
    //   管理端名单 GET、签到核销 POST），307 → 313。
    // 2026-10-23 V98 跑腿配置中心：+1 定时生效撤销（POST /admin/errand/config/scheduled/{id}/cancel），
    //   313 → 314。
    // 2026-10-23 V100 悬赏建议价：+1 GET /errand/quote（发布页参考价引导），314 → 315。
    // 2026-10-23 V101/P0-1 双向评价：+3（订单评价 GET+POST、骑手聚合分 GET、管理端评价读 GET），315 → 319。
    // 2026-10-23 V102/P1 催单：+1 POST /errand/orders/{id}/urge，319 → 320。
    // 2026-10-23 V102/P1 收益看板：+1 GET /errand/riders/me/earnings，320 → 321。
    // 2026-10-24 治理三连：+5（话题改名/停用、评论治理列表、私信会话列表/正文），321 → 326。
    // 2026-10-24 R-3 未读总览：+1 GET /dm/unread-summary（tabBar 红点事实源），326 → 327。
    // 2026-10-24 资金流水：+1 GET /admin/funds/ledger（本校全账本分录只读），327 → 328。
    // 2026-10-25 并行线新增路由同步：+6（DM 会话搜索 GET、私信转发 POST、二手下架 POST、
    // 费用快照 GET、通知渠道 GET、通知渠道按 kind PUT），346 → 352；再补 1 条并行新增
    // 记录后为 353（openapi 与路由表逐条一致由本文件上方双向断言保证）。
    // 2026-10-28 用户提现申请：+1 POST /withdrawals（fail-closed 503），381 → 382。
    // 2026-10-28 多线并行补登：+12（DM pin/unpin/mute/unmute/read-state 5、商品举报 POST 1、
    //   跑腿搜索 GET 1、聚合搜索 /search+/hot 2、小程序码 wxacode GET 1、骑手收益 admin GET 1、
    //   导出记录列表 GET /admin/exports 1），382 → 394。
    // V126 运营推送：+3（GET 历史列表、POST 创建/预览、GET 详情统计），394 → 397。
    // 2026-10-29 资金补偿工单：+6（列表 GET、详情 GET、裁决 POST、红冲 POST、退款重试 POST、释放 POST），
    // 397 → 403。
    // 2026-10-30 审核台揭示匿名作者：+1 GET /admin/contents/{id}/author-identity，403 → 404。
    // 2026-10-30 交接收件箱：+1 GET /errand/handoffs/incoming（承接人发现入口），404 → 405。
    // 2026-10-31 本批闭环：+7（作者中心 GET mine / POST submit、平台通知 GET platform / PUT 单条 /
    //   PUT 全部、提现能力 GET capability、反馈历史 GET /feedback），405 → 412。
    // 2026-10-31 M2-1 退款协商再 +2（卖家拒绝 POST、买家撤销 POST）：413 → 415。
    // 2026-10-31 M2-2 校园/订阅配置 +2（GET /errand/campus、GET /notification-subscriptions）：415 → 417。
    // 2026-10-31 M2 残余 举报结果页 +1（GET /reports/mine）：417 → 418。
    // 2026-10-31 M2 残余 反馈详情 +1（GET /admin/feedback/{id}）：418 → 419。
    // 2026-10-31 M2 残余 账号申诉 +1（POST /account-appeals）：419 → 420。
    // 2026-10-31 M2 残余 订单详情 +1（GET /admin/orders/{id}）：420 → 421。
    // 2026-10-31 M2 打磨 公告撤回 +1（POST /admin/announcements/{id}/withdraw）：421 → 422。
    // 2026-10-31 公告详情/编辑 +2（GET/PUT /admin/announcements/{id}）：422 → 424。
    // 2026-10-31 V129 审批中心 +4（GET/POST /admin/approvals、GET 详情、POST 复核）：424 → 428。
    // 2026-10-31 M3 订单状态轨迹 +1（GET /secondhand/orders/{id}/timeline）：428 → 429。
    // 2026-10-31 审批侧栏角标 +1（GET /admin/approvals/summary）：429 → 430。
    // 2026-10-31 V131 二手议价 +6（还价/我的/收到/接受/拒绝/撤销）：430 → 436。
    // 2026-10-31 V133 邀请码 +3、V134 每日任务 +2：436 → 441。
    // 2026-10-31 V135 积分商城 +9（C 端目录/我的兑换/兑换三口 + 管理端目录读写、兑换列表、核销、撤销）：441 → 450。
    // 2026-11-01 V137 平台客服联系方式 +3（admin GET/PUT contact-config + client GET contact-support）：450 → 453。
    // 2026-11-01 V137 被邀请人任务进度 +1（GET /invites/me/invitees，推广者只读视图）：453 → 454。
    // 2026-11-02 V140 邀请排行榜 +1（GET /invites/leaderboard，本校成绩榜）：454 → 455。
    // 2026-11-03 P0-04 出款受理收敛 +2（POST payout-succeeded / payout-failed）：455 → 457。
    // 2026-11-03 P0-05 红冲候选事件 +1（GET compensation-cases/{id}/original-events）：457 → 458。
    // V-20 同意闭环 +3（GET agreements/consents-required 免登录、GET account/consents、POST consents）：458 → 461。
    // 2026-11-03 P2-10 通知未读数按类目 +1（GET /notifications/unread-counts）：461 → 462。
    // 2026-11-07 治理摘要/学号核验补面 +2（GET admin/secondhand/listings/{id}、POST admin/users/{id}/verification/grant）：462 → 464。
    // 2026-11-08 二批深审 +1（GET /admin/users/{id}/errand-profile 等并入后累计）：464 → 465。
    // 2026-11-08 路由表补登 +2（上两条治理/核验路由此前漏进 ROUTE_TABLE）：465 → 467。
    // 2026-11-09 并行批：二手编排 + 板块描述 + 活动位置/取消 +4 路径 5 操作：467 → 472。
    // 2026-11-09 page-skin/费用共担端点 +5：472 → 477。
    // 2026-11-10 +8 操作 = 跨校报表 3（指标目录 GET、明细 GET、重算 POST）+ 并行线在途 5
    //   （二手/跑腿计价分项 2、价目表管理端 2〔改名自 errand/fee-sharing-config，净增 0〕、活动结算 1）
    //   + 论坛设置变更历史 1：477 → 485。
    // 2026-11-12 +8 操作（V175 定向邀约族 3 + V173 二手货款到账期 2 + 管理端邀约查询 1
    //   一并按现值计）：485 → 493；同日 V181 拆除风险准备金 GET/PUT 两条，493 → 491。
    // 2026-11-12 V182 议价时限 GET/PUT +2：491 → 493。
    // 2026-11-12 V183 交易节点时限 GET/PUT +2：493 → 495。
    // 2026-11-15 内容治理申诉 5（提交/我的列表 + 管理端队列/详情/裁决）：495 → 500。
    // 2026-11-15 二手足迹单条删除 DELETE /users/browse-history/{listingId}：500 → 501。
    // 2026-11-20 管理端素材批量签发 POST /admin/media/download-urls：501 → 502。
    // 2026-11-29 作者本人全文读取 +1，503 → 504。
    // 2026-11-29 骑手考试 GET /errand/riders/me/training-pass +1，页面发布历史 GET +1：504 → 506。
    // 2026-11-29 发布看板 GET /admin/pages/releases +1：506 → 507。
    // 2026-11-29 评论上下文 GET /comments/{id}/context +1、通知批量已读 POST /notifications/read-batch +1：507 → 509。
    // 本人媒体状态 GET /media/{id}/status。
    // 2026-11-29 聊天页会话详情 GET /dm/conversations/{id} + 目标消息上下文
    // GET /dm/conversations/{id}/messages/{messageId}/context：510 → 512。
    // 2026-11-29 认证材料确认冻结 POST /verifications/{id}/evidence/{evidenceVersion}/confirm：512 → 513。
    // 2026-11-29 交接定位时段历史只经后台 errand.orders 权限路径暴露：513 → 514。
    // 2026-11-29 跑腿开关/时区策略三条（GET/PUT policy、GET timezone-preview）：518 → 521。
    // 2026-11-29 本人公开名片 GET/PUT /users/me/public-profile：522 → 524。
    // 2026-11-29 管理端骑手候选列表 GET /admin/errand/orders/{id}/rider-candidates：524 → 525。
    // 2026-11-30 论坛互动治理新增 8 个操作，随后私信举报/证据读取新增 2 个操作。
    // 2026-12-03 公开规则中心增加有界目录：561 → 562。
    // 2026-12-03 历史匿名评论实名重发：+1 条操作，566 → 567。
    // 2026-12-04 规则预约发布 GET/POST 与取消 POST：567 → 570。
    // 2026-12-04 二手下单适用规则配置 GET/PUT：570 → 572。
    // 2026-12-05 二手品类披露模板公开读取 GET：584 → 585。
    // 校园专题 3 条，面交核验 4 条，公共地点 5 条，渠道投诉 4 条，降价提醒 2 条，地点协商 3 条。
    // 2026-12-07 商品审核申诉：卖家 GET/POST + 管理端队列/详情/裁决共 +5。
    // 2026-12-07 V270 campaign reminder routes (+3 methods) and V271 image retention (+5 methods): 611 → 620.
    // 2026-12-08 历史匿名策略审批 GET/POST、裁决 POST、逾期处置审计 GET：620 → 624。
    // 2026-12-08 渠道投诉负责人候选 GET：624 → 625。
    // V281 普通工单二手来源与补充说明 +4；V290 私信举报转工单 +1。
    expect(TABLE_OPERATIONS.length).toBe(642)
  })

  it('每个操作都有全局唯一且小驼峰的 operationId', () => {
    const ids = operations().map((view) => view.operationId)
    expect(new Set(ids).size).toBe(ids.length)
    for (const id of ids) expect(id).toMatch(/^[a-z][A-Za-z0-9]+$/)
  })

  it('不存在 /v1 或任何非 /api/v2 前缀的路由', () => {
    for (const path of Object.keys(doc.paths as Json)) {
      expect(path, `路径 ${path} 必须以 /api/v2/ 开头`).toMatch(/^\/api\/v2\/[^/]/)
      expect(path).not.toMatch(/\/v1(\/|$)/)
    }
    const raw = readFileSync(join(ROOT, 'openapi.yaml'), 'utf8')
    expect(raw).not.toMatch(/\/api\/v1\//)
    expect(raw).not.toMatch(/['"]\/v1\//)
  })

  it('servers 不指向任何 v1 网关', () => {
    expect(Array.isArray(doc.servers)).toBe(true)
    for (const server of doc.servers as Json[]) expect(String(server.url)).not.toMatch(/\/v1\/?$/)
  })

  it('文档声明了 7 条协议规则（x-protocol-rules 不得丢失）', () => {
    const rules = doc['x-protocol-rules']
    expect(isObject(rules)).toBe(true)
    const typed = rules as Json
    expect(typed.prefix).toBe('/api/v2')
    expect(typed.pagination).toBe('cursor')
    expect(typed.idempotencyHeader).toBe('Idempotency-Key')
    expect(typed.idempotencyPattern).toBe('^[A-Za-z0-9_-]{8,64}$')
    expect(typed.clientVersionHeader).toBe('X-Client-Version')
    expect(typed.forbiddenSecurityFields).toEqual(['schoolId'])
    expect(typed.moneyEncoding).toBe('amountMinor+currency')
  })
})

// ==================== (iii) 游标分页 ====================

describe('游标分页协议', () => {
  const listOperations = operations().filter((view) => view.operation['x-list'] === true)

  it('列表操作规模与路由表相符', () => {
    expect(listOperations.length).toBe(EXPECTED_LIST_OPERATIONS)
  })

  it('每个 2xx 列表响应都含 items/nextCursor/hasMore 且类型正确', () => {
    for (const view of listOperations) {
      const label = `${view.method.toUpperCase()} ${view.path}`
      const entries = responseEntries(view.operation).filter((status) => /^2\d\d$/.test(status[0]))
      expect(entries.length, `${label} 必须有 2xx`).toBeGreaterThan(0)
      for (const [status, response] of entries) {
        const schema = schemaOfResponse(response)
        expect(schema, `${label} ${status} 必须有 JSON 响应体`).toBeDefined()
        const props = propertiesOf(schema)
        expect(Object.keys(props), `${label} ${status} 游标信封不完整`)
          .toEqual(expect.arrayContaining(['items', 'nextCursor', 'hasMore']))
        expect(schemaType(props.items), `${label} ${status}.items 必须是数组`).toContain('array')
        expect(schemaType(props.hasMore), `${label} ${status}.hasMore 必须是 boolean`).toContain('boolean')
        expect(schemaType(props.nextCursor).length, `${label} ${status}.nextCursor 必须是可空字符串`).toBeGreaterThan(0)
        expect(schemaType(props.nextCursor)).toContain('string')
      }
    }
  })

  it('列表操作一律声明 cursor + limit，且不出现 page/size/offset', () => {
    for (const view of listOperations) {
      const label = `${view.method.toUpperCase()} ${view.path}`
      const query = mergedParameters(view).filter((parameter) => parameter.in === 'query').map((parameter) => String(parameter.name))
      expect(query, `${label} 必须带 cursor+limit`).toEqual(expect.arrayContaining(['cursor', 'limit']))
      for (const name of query) expect(FORBIDDEN_PAGINATION_FIELDS, `${label} 使用了 ${name}`).not.toContain(name)
    }
  })

  it('全文档 schema 属性与查询参数都不使用非法分页字段名', () => {
    for (const { schema, name } of allObjectSchemas()) {
      for (const key of Object.keys(propertiesOf(schema))) {
        expect(FORBIDDEN_SCHEMA_PAGINATION_FIELDS, `${name} 暴露分页字段 ${key}`).not.toContain(key)
        if (key === 'total') {
          // `total` 是唯一的"仅限登记"字段：只有封闭清单里的 schema 才准回它。
          expect(TOTAL_COUNT_SCHEMA_EXEMPTIONS, `${name} 暴露了未登记的 total 计数字段`).toContain(name)
        }
      }
    }
    for (const view of operations()) {
      for (const parameter of mergedParameters(view)) {
        expect(FORBIDDEN_PAGINATION_FIELDS, `${view.path} 的查询参数 ${String(parameter.name)}`).not.toContain(String(parameter.name))
      }
    }
    // 反向断言：登记为"允许 total"的 schema 必须真的还在回 total，否则例外就是过期的。
    for (const name of TOTAL_COUNT_SCHEMA_EXEMPTIONS) {
      const bareName = name.replace(/^components\/schemas\//, '')
      const schema = deref({ $ref: `#/components/schemas/${bareName}` }) as Json
      expect(isObject(schema), `${name} 不在契约里，例外登记指向了不存在的 schema`).toBe(true)
      expect(Object.keys(propertiesOf(schema)), `${name} 已不再回 total，这条例外登记该删掉`).toContain('total')
    }
  })

  it('任何带 items 属性的 schema 都是游标分页信封（有界清单例外须封闭登记）', () => {
    for (const { schema, name } of allObjectSchemas()) {
      const props = propertiesOf(schema)
      if (!('items' in props)) continue
      if (BOUNDED_ITEM_LIST_SCHEMAS.includes(name)) continue
      expect(Object.keys(props), `${name} 是列表信封但缺游标字段`).toEqual(expect.arrayContaining(['items', 'nextCursor', 'hasMore']))
    }
    // 反向断言：清单里的每一项必须真的还是"无游标的有界清单"——一旦改成游标分页信封，例外就该删掉。
    for (const name of BOUNDED_ITEM_LIST_SCHEMAS) {
      const bareName = name.replace(/^components\/schemas\//, '')
      const schema = deref({ $ref: `#/components/schemas/${bareName}` }) as Json
      expect(isObject(schema), `${name} 不在契约里，例外登记指向了不存在的 schema`).toBe(true)
      expect(propertiesOf(schema), `${name} 已改成游标分页信封，这条封闭例外该删掉`).not.toHaveProperty('nextCursor')
    }
  })
})

// ==================== (iv) 租户字段 ====================

describe('租户上下文只能由服务端从 access token 得出', () => {
  const requestBodies = operations()
    .filter((view) => isObject(view.operation.requestBody) && isObject((view.operation.requestBody as Json).content))
    .map((view) => ({ view, content: ((view.operation.requestBody as Json).content) as Json }))

  it('带请求体的操作规模正确', () => {
    // 2026-09-29：+2 页面草稿（PageDraftCreateRequest / PageDraftAppendRequest）
    // 2026-09-29 跑腿 V4：+4 接单携带定位同意、定位上报、收货码、异议
    //（原无请求体的 /errand/orders/{id}/complete 已随 /receipt-code 取代而删除）
    // 2026-09-29 跑腿 V4 第二批：+3 联系方式事件、管理端收货码重置、管理端敏感联系方式查看
    //（regenerate 是无请求体的显式例外，不计入此分母）
    // 2026-09-29 跑腿 V4 第三批：+3 配置草稿新建、草稿发布、配置回滚
    // 2026-09-30 跑腿 V4 第五批（6.1）：+3 区域新建/更新（共用 ErrandZoneUpsertRequest）、
    // 交接要约 ErrandHandoffOfferRequest（confirm/cancel 是无请求体的显式例外，不计入此分母）
    // 2026-09-30 二手闲置 V2 批次：+2 购买会员（SecondhandMembershipPurchaseRequest）、
    // 管理端全局设置（SecondhandGlobalSettingsUpdateRequest）
    // 2026-09-30 论坛治理闭环：+1 举报裁决（AdminReportDecisionRequest）
    // 2026-09-30 论坛 Phase 1 第四批：+1 收藏夹更新（FavoriteFolderUpdateRequest）
    // 2026-09-30 二手闲置审核流：+1 审核决策（SecondhandListingReviewRequest）
    // 2026-10-04 通知退订偏好（B9）：+1 退订集合全量替换（NotificationPreferenceUpdateRequest）
    // 2026-10-05 跑腿发单：+1 发布跑腿单（ErrandOrderCreateRequest）
    // 2026-10-05 用户拉黑：+1 状态设置（UserBlockRequest）
    // 2026-10-05 微信无感登陆：+1 AuthWechatSessionRequest
    // 2026-10-06 投票机制重建：+1 PollVoteRequest（POST /contents/{id}/poll/vote）
    // 2026-10-06 话题管理：+1 AdminTopicCreateRequest（POST /admin/topics 幂等创建）
    // 2026-10-08 批次：+2（二手 want 状态族在途批次 +1、SecondhandListingUpdateRequest +1，均工作树在途）
    // 2026-10-09 地址簿（V70）：+2 新增/编辑（AddressBookUpsertRequest 两个路由共用），92 → 94。
    // 2026-10-09 工作树在途批次（V69/V71）：+5 校区新建/更新、支付无感找回 challenge/confirm、密保登记，94 → 99。
    // 2026-10-10 补登带请求体的操作（RBAC 建/改角色、指派、提现裁决 ×2、99 → 104）。
    // 2026-10-12 H5 同源代理上传：+2 POST /media/{id}/bytes 与 /verifications/{id}/evidence-bytes
    //（均 application/octet-stream 二进制体），104 → 106。
    // 2026-10-12 仲裁举证登记：+1 ArbitrationEvidenceRequest（application/json），106 → 107。
    // 2026-10-13 审查补登：+7（骑手 approve/suspend、两类纠纷裁决、默认骑手、风控登记、媒体直链
    //   均带 JSON 请求体；二手退货登记无请求体不计入），107 → 114。
    // P0-1 驳回骑手（ErrandRiderDenyRequest 带 JSON 请求体）+1，114 → 115。
    // P0-4 媒体审核决策（AdminMediaModerationDecisionRequest 带 JSON 请求体）+1，115 → 116。
    // P2-31 放弃接单（OrderReleaseRequest 带 JSON 请求体，允许空对象）+1，116 → 117。
    // 2026-10-14 补登：+3 带请求体的写操作（广告位新建、敏感词批量新增、敏感词启停），120 → 123。
    // 2026-10-15 补登（V88）：+2（安全策略批量更新、IP 白名单新增），123 → 125。
    // 2026-10-17 补登（V91 骑手规则培训考试）：+1 RiderTrainingExamRequest（application/json），125 → 126。
    // 2026-10-18 补登：+7 带请求体操作（课程评价提交、禁言/解禁、拉黑/解封、评论删除、批量操作），126 → 133。
    // 2026-10-23 V101/P0-1 双向评价：+1 ErrandRatingSubmitRequest（星级+词表标签+可选文字），133 → 134。
    // 2026-10-24 话题治理：+1 AdminTopicUpdateRequest（PATCH /admin/topics/{id} 改名），134 → 135。
    // 2026-10-25 并行线新增带请求体操作：+3（私信转发 POST、二手下架 POST、通知渠道按 kind PUT），
    // 135 → 138；再补早前并行新增 3 条（含 DM 搜索/费用快照之外的在途登记）为 141 → 144。
    // 2026-10-28 用户提现申请 POST /withdrawals（WithdrawalCreateRequest）+1，149 → 150。
    // 2026-10-28 商品举报 POST /secondhand/listings/{id}/reports（ReportCreateRequest）+1，150 → 151。
    // V126 运营推送 POST /admin/push-tasks（AdminPushTaskCreateRequest）+1，151 → 152。
    // 2026-10-29 资金补偿工单 +3 带请求体写（裁决/红冲/退款释放），152 → 155。
    // 2026-10-31 卖家同意退款（可选 reason 体），155 → 156。
    // 2026-10-31 M2-1 卖家拒绝退款（必填 reason 体），156 → 157。
    // 2026-10-31 V129 审批中心 +2 带请求体写（AdminApprovalCreateRequest、AdminApprovalDecisionRequest）：
    //   实读 159 → 161（上一行注释的 157 是历史漂移，以本行实读数为准）。
    // 2026-10-31 V131 议价还价 +1（SecondhandOfferCreateRequest）：161 → 162。
    // 2026-10-31 V133 邀请码兑换 +1（InviteRedeemRequest）：162 → 163。
    // 2026-10-31 V135 积分商城管理端 +4（建目录/改目录/核销/撤销请求体；C 端兑换是无请求体的幂等动作）：163 → 167。
    // 2026-11-01 V137 平台客服联系方式 +1（PUT /admin/contact-config，AdminContactConfigUpdateRequest）：167 → 168。
    // 2026-11-03 P0-04 出款受理收敛 +2（确认到账/确认失败，均 AdminWithdrawalActionRequest）：168 → 170。
    // V-20 同意闭环 +1（POST /consents 版本升级后再同意，ConsentInput）：170 → 171。
    // 2026-11-08 学号核验补面 +1（POST admin/users/{id}/verification/grant 的 AdminGrantVerificationRequest）：173 → 174。
    // 2026-11-09 并行批：二手编排/板块/活动 +3 请求体：174 → 177。
    // 2026-11-09 page-skin PUT + 费用共担 POST +2 请求体：177 → 179。
    // 2026-11-10 跨校重算 POST /admin/stats/cross-tenant/refresh（AdminCrossTenantRefreshRequest）+1：
    //   179 → 180。（同日并行线把 admin/errand/fee-sharing-config 改名 secondhand-pricing，
    //   请求体仍是同一条，净增 0，本行只记跨校这一条。）
    // 2026-11-12 +3：二手 payout-hold PUT、管理端定向邀约 POST：180 → 182
    //   （同日 V181 拆除风险准备金，risk-reserve PUT 退场，183 → 182）。
    // 2026-11-12 V182 议价时限 PUT +1：182 → 183。
    // 2026-11-12 V183 交易节点时限 PUT +1：183 → 184。
    // 2026-11-15 内容治理申诉（W2-I-P1-002）：createAppeal POST + adminDecideAppeal POST +2：184 → 186。
    // 2026-11-20 二手目录/成色字典 +4 请求体（create/update × category/condition，契约此前漏登记）：
    //   186 → 190；同日管理端素材批量签发 +1（POST admin/media/download-urls）：190 → 191。
    // 2026-11-29 通知批量已读 POST /notifications/read-batch 带请求体：191 → 192。
    // 2026-11-29 工作树后续批次补计 3 个带请求体写口（含认证材料确认冻结）：192 → 195。
    // 2026-11-29 晚批再 +3（实读 198；上一行 197 为当时读数，新增口含校规工作流/证据版本等）。
    // 2026-11-29 跑腿策略 PUT /admin/errand/policy（ErrandSchoolPolicyUpdateRequest）+1：198 → 199。
    // 2026-11-29 本人公开名片 PUT /users/me/public-profile（MyPublicProfileUpdateRequest）+1：199 → 200。
    // 2026-11-30 论坛互动治理新增帖子/评论修正、管理员置顶/取消的 4 个 requestBody：209 → 213。
    // 2026-11-30 私信举报新增 reportDmMessage requestBody：213 → 214。
    // 2026-12-01 补登三处漏计请求体（工单私信证据关联 POST、二手匿名提示策略 PUT、
    //   以及此前只进契约未进统计的一处）：214 → 217。
    // 2026-12-04 二手下单适用条款配置 PUT 新增请求体，220 → 221。
    // 2026-12-05 人工渠道投诉登记与更新各新增一个 requestBody，233 → 235。
    // 2026-12-07 商品申诉提交与终局裁决各新增一个 requestBody，235 → 237。
    // 2026-12-07 V271 order image retention adds policy PUT and two hold request bodies: 237 → 240.
    // 2026-12-08 策略审批申请与裁决各新增一个必填 requestBody：240 → 242。
    // V281 关联工单创建和补充说明各新增一个请求体。
    // V290 商户账单配置 PUT +1。
    expect(requestBodies.length).toBe(248)
  })

  it('任何 requestBody 都不含 schoolId 属性（含嵌套与 allOf）', () => {
    let inspected = 0
    for (const { view, content } of requestBodies) {
      for (const media of Object.values(content)) {
        if (!isObject(media) || !isObject(media.schema)) continue
        inspected += 1
        const names = [...propertyNamesIn(media.schema)]
        const label = `${view.method.toUpperCase()} ${view.path}`
        for (const name of names) {
          expect(name.toLowerCase(), `${label} 请求体出现 ${name}`).not.toBe('schoolid')
          expect(name, `${label} 请求体出现 ${name}`).not.toMatch(/^(schoolId|school_id|targetSchoolId|currentSchoolId)$/)
        }
      }
    }
    expect(inspected).toBe(requestBodies.length)
  })

    /** TenantId 与资源 ID 的区别是刻意的：数值取值域，但走十进制字符串（见 openapi.yaml 注释）。 */
  function numericTenantId(raw: unknown) {
    const schema = raw as Json
    expect(schemaType(schema)).toContain('string')
    expect(String(schema.pattern)).toBe('^[0-9]{1,19}$')
  }

  it('跨校读取用显式命名并把 tenantId 作为响应字段', () => {
    const overview = (doc.paths as Json)['/api/v2/admin/stats/overview'] as Json
    const schema = schemaOfResponse((responseEntries(overview.get as Json)[0])[1])
    const props = propertiesOf(schema)
    expect(Object.keys(props)).toContain('tenantId')
    expect(String((props.tenantId as Json).$ref)).toBe('#/components/schemas/TenantId')
    numericTenantId(deref((props.tenantId as Json) as Json))
    const tenantStat = propertiesOf(deref({ $ref: '#/components/schemas/TenantStat' }) as Json)
    expect(String((tenantStat.tenantId as Json).$ref)).toBe('#/components/schemas/TenantId')
    numericTenantId(deref((tenantStat.tenantId as Json) as Json))
  })

  it('ID 统一 UUIDv7 字符串', () => {
    const uuid = deref({ $ref: '#/components/schemas/UuidV7' }) as Json
    expect(uuid.pattern).toBe(UUID_V7_PATTERN)
    expect(schemaType(uuid)).toContain('string')
    const props = propertiesOf(deref({ $ref: '#/components/schemas/Content' }) as Json)
    expect(String((props.id as Json).$ref)).toBe('#/components/schemas/UuidV7')
  })
})

// ==================== (v) 金额与时间编码 ====================

describe('金额一律 amountMinor + currency，时间一律 RFC3339', () => {
  it('渠道费接口兼容无补贴的试算，补贴结果完整区分收入和预算不足', () => {
    const schemas = (doc.components as Json).schemas as Record<string, Json>
    expect(propertiesOf(schemas.SecondhandChannelFeePreviewRequest).campaignSubsidy).toEqual({
      $ref: '#/components/schemas/SecondhandCampaignSubsidyPreviewRequest',
    })
    expect(schemas.SecondhandChannelFeePreviewRequest.required).not.toContain('campaignSubsidy')
    expect(propertiesOf(schemas.SecondhandChannelFeePreview).campaignSubsidy).toEqual({
      $ref: '#/components/schemas/SecondhandCampaignSubsidyPreview',
    })
    expect(schemas.SecondhandChannelFeePreview.required).not.toContain('campaignSubsidy')
    expect(schemas.SecondhandCampaignSubsidyPreview.required).toEqual(expect.arrayContaining([
      'currency', 'buyerChargeMinor', 'sellerReceivesMinor', 'platformNetMinor', 'belowMinimumMargin',
      'remainingBudgetMinor', 'confirmedRevenueShortfallMinor', 'committedBudgetShortfallMinor',
      'orderBudgetShortfallMinor',
    ]))
  })

  it('管理端订单可缺席专题补贴，一旦下发必须带齐核对金额和币种', () => {
    const schemas = (doc.components as Json).schemas as Record<string, Json>
    expect(propertiesOf(schemas.AdminOrderDetail).campaignSubsidy).toEqual({
      $ref: '#/components/schemas/AdminOrderCampaignSubsidy',
    })
    expect(schemas.AdminOrderDetail.required).not.toContain('campaignSubsidy')
    expect(schemas.AdminOrderCampaignSubsidy.required).toEqual(expect.arrayContaining([
      'campaignKey', 'currency', 'netConsumedMinor', 'sellerDisbursedMinor', 'refundReversedMinor',
      'pendingRestorationMinor', 'restoredMinor',
    ]))
  })

  it('契约内金额视图规模正确', () => {
    const moneySchemas = Object.entries((doc.components as Json).schemas as Json)
      .filter(([, schema]) => Object.keys(propertiesOf(schema as Json)).some(isMoneyField))
    expect(moneySchemas.length).toBeGreaterThanOrEqual(22)
    expect(moneySchemas.map(([name]) => name)).toEqual(
      expect.arrayContaining(['WalletAccount', 'PaymentOrder', 'RefundOrder', 'WithdrawalOrder', 'LedgerEntry', 'SecondhandOrder', 'ErrandOrder', 'StatMetrics']))
  })

  // 2026-10-08 二手互动批次：SecondhandListingUpdateRequest 是 PATCH 语义的部分更新，
  // 改价复用商品行的既有 currency（服务端以当前行币种裁决，客户端无权换币种），因此有意不带
  // currency。豁免清单封闭：新增豁免必须同批写明理由。
  // 2026-10-10 V74 物品事实：AdminErrandOrderDetail 的 itemValueMinor 复用基座
  // AdminErrandOrderRow.currency（跑腿单自身的币种），本层不重复声明；下面的判据会真的去基座里查。
  const CURRENCY_SIBLING_EXEMPT = new Set([
    'components/schemas/SecondhandListingUpdateRequest',
    'components/schemas/AdminErrandOrderDetail',
    // 2026-11-10 V164 二手跑腿价目表：落库只有 fee_minor（V164:27，表内无 currency 列），
    // 全表按单一币种口径（Money.CURRENCY 常量封死），因此写入体与读取体都不带币种字段；
    // 下面第三类成立方式要做"确实没有币种列"的登记，不是给了名字就放行。
    'components/schemas/SecondhandErrandPricingTierInput',
    'components/schemas/AdminSecondhandErrandPricingTier',
    // 2026-12-03 渠道合同费配置：领域模型以 Money.ofCnyMinor 固定 CNY，配置不接受外部币种。
    'components/schemas/SecondhandChannelFeeRule',
  ])
  /** 豁免的成立方式之一（封闭名单）：PATCH 部分更新复用行内既有币种，服务端按当前行币种裁决。 */
  const PATCH_REUSE_ROW_CURRENCY = new Set(['components/schemas/SecondhandListingUpdateRequest'])
  /** 豁免的成立方式之三（封闭名单）：整表单一币种口径——金额列在迁移里就没有 currency 伴列。 */
  const SINGLE_CURRENCY_TABLE_SCHEMAS = new Set([
    'components/schemas/SecondhandErrandPricingTierInput',
    'components/schemas/AdminSecondhandErrandPricingTier',
  ])
  /**
   * 豁免的成立方式之四（封闭名单）：配置对象的金额在领域模型中固定为 CNY，
   * 不接受外部币种，也没有可切换的币种列。该名单只允许明确标注 CNY 的配置 schema。
   */
  const FIXED_CURRENCY_CONFIG_SCHEMAS = new Set([
    'components/schemas/SecondhandChannelFeeRule',
  ])
  /** 豁免不是免检：组件 schema 必须能从自己的 allOf 基座继承到 currency，否则这条豁免在掩盖缺币种的出参。
   *  注意 allObjectSchemas 会钻进 allOf 成员，成员节点上没有 allOf 键，所以按组件名回文档现读。 */
  const currencyInheritedFromAllOf = (name: string): boolean => {
    const components = isObject(doc.components) && isObject(doc.components.schemas)
      ? (doc.components.schemas as Record<string, unknown>)
      : {}
    const component = components[name.replace(/^components\/schemas\//, '')]
    const bases = isObject(component) && Array.isArray(component.allOf) ? (component.allOf as Json[]) : []
    return bases.some((base) => Object.keys(propertiesOf(deref(base) as Json)).includes('currency'))
  }
  it('跑腿处置影响的可空金额对象保留分单位与币种', () => {
    const impact = propertiesOf(deref({ $ref: '#/components/schemas/AdminErrandActionImpact' }) as Json)
    for (const key of ['amount', 'posted']) {
      const variants = (impact[key] as Json).anyOf as Json[]
      expect(variants, `${key} 必须是可空 Money 对象`).toHaveLength(2)
      expect(variants.some((variant) => variant.type === 'null')).toBe(true)
      const money = variants.find((variant) => variant.$ref === '#/components/schemas/AdminErrandFinanceAmount')
      expect(money, `${key} 必须引用统一金额对象`).toBeDefined()
      const schema = deref(money) as Json
      expect(schema.required).toEqual(expect.arrayContaining(['minor', 'currency']))
      const props = propertiesOf(schema)
      expect(schemaType(props.minor)).toContain('integer')
      expect(schemaType(props.currency)).toContain('string')
    }
  })
  it('固定 CNY 的渠道费用配置明确标注金额币种', () => {
    const schema = ((doc.components as Json).schemas as Json).SecondhandChannelFeeRule as Json
    const props = propertiesOf(schema)
    for (const key of ['fixedCostMinor', 'minimumPlatformMarginMinor']) {
      expect(String((props[key] as Json).description), `${key} 必须声明固定 CNY 币种`).toContain('CNY')
    }
  })
  it('每个金额字段都是整数且同级存在 currency（豁免清单封闭，见 CURRENCY_SIBLING_EXEMPT）', () => {
    const visited: string[] = []
    for (const { schema, name } of allObjectSchemas()) {
      const props = propertiesOf(schema)
      // 该字段由上方的可空 Money 对象断言覆盖，其他金额仍走通用标量检查。
      const moneyKeys = Object.keys(props).filter((key) => isMoneyField(key)
        && !(name === 'components/schemas/AdminErrandActionImpact' && key === 'amount'))
      if (moneyKeys.length === 0) continue
      visited.push(name)
      for (const key of moneyKeys) {
        const types = schemaType(props[key])
        const label = `${name}.${key}`
        expect(types.length, `${label} 必须是标量`).toBeGreaterThan(0)
        expect(types, `${label} 金额必须是 integer，实际 ${types.join('|')}`).toContain('integer')
        expect(types, `${label} 不得是浮点`).not.toContain('number')
        expect(types, `${label} 不得是字符串小数`).not.toContain('string')
      }
      if (CURRENCY_SIBLING_EXEMPT.has(name)) {
        // 豁免必须落在四种成立方式之一，否则红：(a) 从 allOf 基座继承 currency；
        // (b) PATCH 复用行内币种；(c) 整表单一币种口径；(d) 固定 CNY 配置对象。
        if (currencyInheritedFromAllOf(name)) continue
        if (PATCH_REUSE_ROW_CURRENCY.has(name)) continue
        expect(SINGLE_CURRENCY_TABLE_SCHEMAS.has(name) || FIXED_CURRENCY_CONFIG_SCHEMAS.has(name),
          `${name} 被登记为缺 currency 的豁免，但既无同级 currency、非 PATCH 复用行币种、非单一币种表，也非固定币种配置对象`).toBe(true)
        continue
      }
      // 币种可以随字段名成对下发（feeMinor + feeCurrency、priceMinor + priceCurrency）：
      // 与"一个 currency 管全部金额"等价，只是同一信封里同时存在两种币种字段时更精确。
      // 2026-11-10 补：AdminTimelineItem 正是这种形态（跑腿费与商品价各带自己的币种）。
      const everyMoneyHasOwnCurrency = moneyKeys.every((key) => {
        const base = key.replace(/Minor$/, '').replace(/Amount$/, '')
        const companion = props[base + 'Currency']
        return companion !== undefined && schemaType(companion).includes('string')
      })
      if (everyMoneyHasOwnCurrency) continue
      expect(Object.keys(props), `${name} 含金额字段但缺同级 currency`).toContain('currency')
      expect(schemaType(props.currency), `${name}.currency 必须是字符串`).toContain('string')
    }
    expect(visited.length).toBeGreaterThanOrEqual(22)
  })

  it('时间字段一律 RFC3339 date-time（供应商历史报文除外）', () => {
    for (const { schema, name } of allObjectSchemas()) {
      if (LEGACY_PROVIDER_SCHEMAS.test(name)) continue
      for (const [key, value] of Object.entries(propertiesOf(schema))) {
        // timeZoneId / currentTimeZoneId 是 IANA 区域名（如 Asia/Shanghai），不是时刻；不能按 date-time 校验。
        // timeZonePreviewChecksum 是预览内容摘要（hex），同样不是时刻。
        if (/timezone/i.test(key)) continue
        if (!key.endsWith('At') && !/time/i.test(key) && key !== 'date') continue
        const resolved = deref(value) as Json
        const types = schemaType(value)
        if (types.includes('integer') || types.includes('number') || !types.includes('string')) continue
        const compliant = resolved.format === 'date-time' || resolved.format === 'date'
          || (typeof resolved.$ref === 'string' && /DateTimeRfc3339|DateOnly/.test(resolved.$ref))
        expect(compliant, `${name}.${key} 必须是 date-time/date 的 RFC3339 字符串`).toBe(true)
      }
    }
  })
})

// ==================== (vi) 幂等键 ====================

describe('写操作幂等键', () => {
  const writes = operations().filter((view) => WRITE_METHODS.includes(view.method))
  const readOnlyPosts = new Set(['adminPreviewUserSanction', 'previewSecondhandChannelFee'])

  it('处分预览和渠道费试算是无幂等键的只读 POST', () => {
    const previews = writes.filter((view) => readOnlyPosts.has(view.operationId))
    expect(previews.map((view) => [view.method, view.path])).toEqual(expect.arrayContaining([
      ['post', '/api/v2/admin/users/{subjectId}/sanctions/preview'],
      ['post', '/api/v2/admin/secondhand/settings/channel-fee-preview'],
    ]))
    for (const preview of previews) {
      expect(mergedParameters(preview).some((parameter) => parameter.name === 'Idempotency-Key')).toBe(false)
    }
  })

  it('写操作规模与路由表一致', () => {
    expect(writes.length).toBe(TABLE_WRITE_COUNT)
    // 2026-09-29：+4 支付意图、认证材料重签、页面草稿新建与追加
    // 2026-09-29 二手批次：+2 卖家下架、买家取消未支付订单。
    // 2026-09-29 跑腿 V4：+3 location/receipt-code/dispute，-1 /errand/orders/{id}/complete
    // 2026-09-29 跑腿 V4 第二批：+4 contact-events、receipt-code/regenerate（无请求体）、
    // admin receipt-code/reset、admin contact 敏感查看
    // 2026-09-29 跑腿 V4 第三批：+3 配置草稿新建、草稿发布、配置回滚（全部要求 Idempotency-Key）
    // 2026-09-30 V4 第四批：+4（SLA 开立/关闭、申诉登记/裁决）。
    // 2026-09-30 V4 第五批（6.1）：+5（区域新建/更新、交接要约/确认/撤回）。
    // 2026-09-30 二手闲置 V2 批次：+2 购买会员、管理端全局设置更新（均强制 Idempotency-Key）。
    // 2026-09-30 论坛 Phase 1：+1 deleteComment（删除自己的评论），92 → 93。
    // 2026-09-30 论坛治理闭环：+1 adminDecideReport（举报裁决，幂等键必带），93 → 94。
    // 2026-09-30 论坛 Phase 1 第四批：+3（收藏夹 PATCH/DELETE、通知全部已读），94 → 97。
  // 2026-09-30 二手闲置审核流：+1 审核决策（强制 Idempotency-Key）
  // 2026-10-04 通知退订偏好（B9）：+1 PUT /notification-preferences（全量替换 upsert，强制 Idempotency-Key）
  // 2026-10-05 跑腿发单：+1 POST /errand/orders（发布跑腿单，强制 Idempotency-Key），101 → 102。
  // 2026-10-05 跑腿去支付：+1 POST /errand/orders/{id}/pay（无请求体，强制 Idempotency-Key），102 → 103。
  // 2026-10-05 用户拉黑：+1 POST /users/blocks（状态设置 UserBlockRequest，强制 Idempotency-Key），103 → 104。
  // 2026-10-05 微信无感登陆：+1 POST /auth/wechat/session（AuthWechatSessionRequest，匿名可达 security:[]）
  // 2026-10-06 投票机制重建：+1 POST /contents/{id}/poll/vote（PollVoteRequest，一人一票可改），105 → 106
  // 2026-10-06 话题管理：+1 POST /admin/topics（AdminTopicCreateRequest，幂等创建），106 → 107
  // 2026-10-08 批次：+3 陌生消息请求（accept/hide/unhide，均强制 Idempotency-Key），108 → 111
  // 2026-10-08 在途批次（二手 want 族）：+2，111 → 113（want 二开 + 编辑更新）随在途迁移落位
  // 2026-10-09 地址簿（V70）：+5 新增/编辑/删除/置顶/触达（全部强制 Idempotency-Key），113 → 118。
  // 2026-10-09 工作树在途批次（V69/V71）：+5 校区新建（POST）/更新（PUT）、密码找回 challenge/confirm、
  //   密保登记（PUT security-questions），118 → 128。
  // 2026-10-10 补登 RBAC/提现队列写口：+6（建/改/删角色、指派、提现放行、提现驳回），128 → 134。
  // 2026-10-12 H5 同源代理上传：+2 POST /media/{id}/bytes 与 /verifications/{id}/evidence-bytes
  //（均强制 Idempotency-Key），134 → 136。
  // 2026-10-12 仲裁举证登记：+1 POST /orders/{id}/arbitration/{caseId}/evidence（强制 Idempotency-Key），136 → 137。
    // 2026-10-13 审查补登：+8（骑手 approve/suspend、纠纷/完单后纠纷裁决、默认骑手、风控登记、
    //   媒体直链、二手退货登记，全部强制 Idempotency-Key），137 → 145。
    // P0-1 驳回骑手（POST 强制 Idempotency-Key）+1，145 → 146。
    // P0-4 媒体审核决策（POST 强制 Idempotency-Key）+1，146 → 147。
    // P2-31 放弃接单（POST 强制 Idempotency-Key）+1，147 → 148。
    // 2026-10-14 补登：+8 写操作（广告位新建/上线/暂停、敏感词新增/启停/删除、组局报名/退出），151 → 159。
    // 2026-10-15 补登（V88）：+3（安全策略更新、IP 白名单新增/删除），159 → 162。
    // 2026-10-17 补登（V91 骑手规则培训考试）：+1 POST /errand/riders/me/training-pass（强制 Idempotency-Key），162 → 163。
    // 2026-10-18 补登：+8 写操作（课程评价 POST、删除自己评价 DELETE、禁言/解禁、拉黑/解封、
    //   管理端评论删除、内容批量操作），163 → 171。
    // 2026-10-18 V94 活动报名：+3 写操作（报名、取消、签到核销；拒重复都在领域层，
    //   端点不消费幂等键，已登记 UNIQUE_CONSTRAINT_IDEMPOTENCY_EXCEPTIONS），171 → …
    // 2026-10-23 V98 跑腿配置中心：+1 定时生效撤销（强制 Idempotency-Key），174 → 175。
    // 2026-10-23 V101/P0-1 双向评价：+1 评价提交（幂等键必带；重复由唯一键 409 裁决，已登记
    //   UNIQUE_CONSTRAINT_IDEMPOTENCY_EXCEPTIONS），175 → 176。
    // 2026-10-25 并行线新增写操作：+3（私信转发、二手下架、通知渠道按 kind 更新），176 → 179；
    // 再补早前并行新增 7 条为 186 → 189。
    // 2026-10-28 用户提现申请：+1 POST /withdrawals（WithdrawalCreateRequest，强制 Idempotency-Key；
    //   当前 fail-closed 503，未接通出款轨道），207 → 208。
    // 2026-10-28 会话参与方偏好四写口（pin/unpin/mute/unmute）+1 商品举报 POST，共 +5，208 → 213。
    // V126 运营推送 POST /admin/push-tasks（强制 Idempotency-Key）+1，213 → 214。
    // 2026-10-29 资金补偿工单 +4 写（裁决/红冲/退款重试/释放，全部强制 Idempotency-Key），214 → 218。
    // 2026-10-31 内容重新提交 +1、平台通知单条/全部已读 +2（均强制 Idempotency-Key），218 → 221。
    // 2026-10-31 M2-1 卖家同意 +1（221→222），卖家拒绝 +1、买家撤销 +1（222→224）。
    // 2026-10-31 M2 残余 账号申诉 +1（公开写）：224 → 225。
    // 2026-10-31 M2 打磨 公告撤回 +1：225 → 226。
    // 2026-10-31 公告编辑 +1（PUT）：226 → 227。
    // 2026-10-31 V129 审批中心 +2 写（申请 POST、复核 POST，均强制 Idempotency-Key）：227 → 229。
    // 2026-10-31 V131 二手议价 +4 写（还价/接受/拒绝/撤销）：229 → 233。
    // 2026-10-31 V133 邀请码 +2 写（生成复用/兑换）：233 → 235。
    // 2026-10-31 V134 每日任务 +1 写（领取）：235 → 236。
    // 2026-10-31 V135 积分商城 +5 写（兑换 / 建目录 / 改目录 PATCH / 核销 / 撤销，均强制 Idempotency-Key）：236 → 241。
    // 2026-11-01 V137 平台客服联系方式 +1 写（PUT /admin/contact-config，强制 Idempotency-Key）：241 → 242。
    // 2026-11-03 P0-04 出款受理收敛 +2 写（payout-succeeded / payout-failed，均强制 Idempotency-Key）：242 → 244。
    // V-20 同意闭环 +1 写（POST /consents 版本升级后再同意，幂等靠 uk_user_consent）：244 → 245。
    // 2026-11-09 并行批：+4 写操作（编排/板块/活动改/活动取消）：248 → 252。
    // 2026-11-09 +2 写操作：252 → 254。
    // 2026-11-10 +2 写操作：跨校重算 POST /admin/stats/cross-tenant/refresh（强制 Idempotency-Key）、
    //   活动结算 POST /admin/activities/{activityId}/settle（并行线在途）：254 → 256。
    // 2026-11-12 +4：payout-hold PUT、/errand/rider-invites/{id}/decline POST、
    //   管理端 rider-invites POST：256 → 259（V181 拆除 risk-reserve PUT，260 → 259）。
    // 2026-11-12 V182 议价时限 PUT +1：259 → 260。
    // 2026-11-12 V183 交易节点时限 PUT +1：260 → 261。
    // 2026-11-15 内容治理申诉：+2 写路由（提交申诉、管理端裁决），261 → 263。
    // 2026-11-15 二手足迹单条删除 DELETE /users/browse-history/{listingId}：263 → 264。
    // 2026-11-20 管理端素材批量签发 POST /admin/media/download-urls：264 → 265。
    // 2026-11-29 通知批量已读 POST /notifications/read-batch 计入写操作：265 → 266。
    // 2026-11-29 认证材料确认冻结 POST /verifications/{id}/evidence/{evidenceVersion}/confirm 计入：266 → 267。
    // 2026-11-29 跑腿策略 PUT /admin/errand/policy 计入：269 → 270。
    // 2026-11-29 本人公开名片 PUT /users/me/public-profile 计入：270 → 271。
    // 2026-11-30 论坛互动治理：两条修正 PUT、管理员 pin/unpin、作者 pin/unpin 共 +6：280 → 286。
    // 2026-11-30 私信举报 POST /dm/messages/{id}/reports：286 → 287。
    // 2026-12-01 补登 6 条路由自带 2 个写操作（工单私信证据 POST、匿名提示策略 PUT）：287 → 289。
    // 2026-12-03 历史匿名评论实名重发：+1 POST /comments/{id}/legacy-republish，291。
    // 2026-12-04 适用条款配置 PUT 新增管理端写操作，293 → 294。
    // 2026-12-05 人工渠道投诉登记和更新各新增一个有幂等键的管理写操作，307 → 309。
    // 2026-12-07 商品审核申诉新增卖家提交和管理员裁决两个写操作。
    // 2026-12-07 campaign reminder PUT/DELETE and V271 policy/hold writes add five: 311 → 316.
    // 2026-12-08 策略审批申请与裁决各新增一个强制 Idempotency-Key 的 POST：316 → 318。
    // 2026-12-09 私信举报转工单新增一个强制 Idempotency-Key 的 POST：324 → 325。
    expect(TABLE_WRITE_COUNT).toBe(325)
  })

  it('每个写操作都声明格式受约束的 Idempotency-Key 头', () => {
    for (const view of writes) {
      if (readOnlyPosts.has(view.operationId)) continue
      if (Object.hasOwn(UNIQUE_CONSTRAINT_IDEMPOTENCY_EXCEPTIONS, view.operationId)) continue
      const label = `${view.method.toUpperCase()} ${view.path}`
      const header = mergedParameters(view).find((parameter) => parameter.name === 'Idempotency-Key')
      expect(header, `${label} 缺少 Idempotency-Key 头`).toBeDefined()
      const schema = deref((header as Json).schema) as Json
      expect(schemaType(schema)).toContain('string')
      expect(String(schema.pattern), `${label} 幂等键格式必须是 [A-Za-z0-9_-]{8,64}`).toBe('^[A-Za-z0-9_-]{8,64}$')
    }
  })

  it('除供应商回调外一律 required: true，且例外清单封闭', () => {
    const derived = writes.filter((view) => typeof view.operation['x-idempotency-source'] === 'string')
    expect(derived.map((view) => view.operationId).sort()).toEqual([...DERIVED_IDEMPOTENCY_OPERATIONS].sort())
    expect(Object.keys(UNIQUE_CONSTRAINT_IDEMPOTENCY_EXCEPTIONS)).toEqual(
        ['adminUpdateSecondhandChannelComplaintPolicy', 'rateSecondhandOrder', 'errandRateOrder', 'errandUrgeOrder', 'adminLinkFeedbackDmEvidence', 'signUpForActivity', 'cancelMyActivitySignup', 'adminCheckInActivitySignup', 'ensureMyInviteCode', 'redeemInviteCode', 'claimGrowthTaskReward', 'recordConsent', 'declineErrandRiderInvite'])
    expect(UNIQUE_CONSTRAINT_IDEMPOTENCY_EXCEPTIONS.rateSecondhandOrder.trim().length).toBeGreaterThan(30)
    for (const view of writes) {
      if (readOnlyPosts.has(view.operationId)) continue
      if (Object.hasOwn(UNIQUE_CONSTRAINT_IDEMPOTENCY_EXCEPTIONS, view.operationId)) continue
      const label = `${view.method.toUpperCase()} ${view.path}`
      const header = mergedParameters(view).find((parameter) => parameter.name === 'Idempotency-Key') as Json
      if (DERIVED_IDEMPOTENCY_OPERATIONS.includes(view.operationId)) {
        expect(header.required, `${label} 派生幂等键应为可选`).toBeFalsy()
        continue
      }
      expect(header.required, `${label} 的 Idempotency-Key 必须 required`).toBe(true)
    }
  })

  it('供应商回调不要求业务鉴权但必须声明验签方式', () => {
    const callbacks = writes.filter((view) => view.path.startsWith('/api/v2/callbacks/'))
    expect(callbacks.length).toBe(2)
    for (const view of callbacks) {
      expect(view.operation.security).toEqual([])
      expect(typeof view.operation['x-provider-verification']).toBe('string')
    }
  })
})

// ==================== (vii) 错误信封 ====================

describe('错误协议', () => {
  it('提现路由暴露查询与 fail-closed 申请口', () => {
    const pathItem = (doc.paths as Json)['/api/v2/withdrawals'] as Json
    expect(pathItem.get).toBeDefined()
    // 申请口存在但当前 fail-closed：未接通出款轨道时一律 503，不产生挂起冻结。
    expect(pathItem.post).toBeDefined()
    const post = pathItem.post as Json
    expect(post.operationId).toBe('requestWithdrawal')
    expect((post.responses as Record<string, unknown>)['503']).toBeDefined()
  })

  it('$Error 与 ApiErrorEnvelope 字段一比一', () => {
    const error = deref({ $ref: '#/components/schemas/Error' }) as Json
    expect(Object.keys(propertiesOf(error)).sort()).toEqual([...ERROR_ENVELOPE_FIELDS].sort())
    expect((error.required as string[]).sort()).toEqual([...ERROR_ENVELOPE_FIELDS].sort())
    expect(error.additionalProperties).toBe(false)

    expect(existsSync(ENVELOPE_JAVA), `缺少 ${ENVELOPE_JAVA}`).toBe(true)
    const java = readFileSync(ENVELOPE_JAVA, 'utf8')
    const record = /record\s+ApiErrorEnvelope\s*\(([\s\S]*?)\)\s*\{/.exec(java)
    expect(record, 'ApiErrorEnvelope 记录头解析失败').not.toBeNull()
    const components = (record as RegExpExecArray)[1]
      .replace(/<[^>]*>/g, '')
      .split(',')
      .map((part) => part.trim().split(/\s+/).pop() ?? '')
      .filter(Boolean)
    expect(components.sort()).toEqual([...ERROR_ENVELOPE_FIELDS].sort())
  })

  it('所有 4xx/5xx 响应都通过 $ref 引用统一错误信封（例外只有切换判据，且必须是封闭清单）', () => {
    let checked = 0
    const offEnvelope: string[] = []
    for (const view of operations()) {
      for (const [status, response] of responseEntries(view.operation)) {
        if (!/^[45]\d\d$/.test(status)) continue
        const label = `${view.method.toUpperCase()} ${view.path} ${status}`
        const resolved = deref(response) as Json
        expect(typeof resolved.description, `${label} 缺少 description`).toBe('string')
        const schema = schemaOfResponse(resolved, true)
        expect(schema, `${label} 必须有 application/json 错误体`).toBeDefined()
        if (String((schema as Json).$ref) !== '#/components/schemas/Error') {
          offEnvelope.push(view.operationId)
          expect(CUTOVER_PROBE_OPERATIONS, `${label} 的 4xx/5xx 不是统一信封，也不在切换判据豁免清单里`).toContain(view.operationId)
          continue
        }
        checked += 1
      }
    }
    expect(checked).toBeGreaterThanOrEqual(300)
    // 反向断言：豁免清单里每一项都必须真的用到（判据将来改回信封，就要把名字删掉）
    for (const id of CUTOVER_PROBE_OPERATIONS) {
      expect(offEnvelope, `${id} 已不再返回非信封的 4xx/5xx，这条豁免该删掉`).toContain(id)
    }
  })

  it('错误码目录与 server-v2 ErrorCode 双向一致', () => {
    expect(existsSync(ERROR_CODE_JAVA), `缺少 ${ERROR_CODE_JAVA}`).toBe(true)
    const java = readFileSync(ERROR_CODE_JAVA, 'utf8')
    const fromJava = [...java.matchAll(/^\s*([A-Z][A-Z0-9_]+)\((\d[\d_]*)\s*,\s*(\d{3})\s*,\s*"([^"]*)"\s*,\s*(true|false)\)/gm)]
      .map((match) => ({
        code: match[1],
        number: Number(match[2].replace(/_/g, '')),
        httpStatus: Number(match[3]),
        message: match[4],
        retryable: match[5] === 'true',
      }))
    expect(fromJava.length).toBeGreaterThan(60)

    const catalog = doc['x-error-catalog']
    expect(Array.isArray(catalog)).toBe(true)
    const entries = catalog as Json[]
    expect(entries.length).toBe(fromJava.length)
    const byCode = new Map(entries.map((entry) => [String(entry.code), entry]))
    for (const item of fromJava) {
      const declared = byCode.get(item.code)
      expect(declared, `openapi 未登记错误码 ${item.code}`).toBeDefined()
      expect(Number((declared as Json).number), `${item.code}.number`).toBe(item.number)
      expect(Number((declared as Json).httpStatus), `${item.code}.httpStatus`).toBe(item.httpStatus)
      expect(Boolean((declared as Json).retryable), `${item.code}.retryable`).toBe(item.retryable)
      expect(String((declared as Json).message), `${item.code}.message`).toBe(item.message)
    }
    const javaCodes = new Set(fromJava.map((item) => item.code))
    for (const code of byCode.keys()) expect(javaCodes.has(code), `openapi 多登记了 ${code}`).toBe(true)

    const enumSchema = deref({ $ref: '#/components/schemas/ErrorCode' }) as Json
    expect((enumSchema.enum as string[]).slice().sort()).toEqual([...javaCodes].sort())
  })

  it('401 刷新 / 426 强更 / 503 冻结写 语义齐备', () => {
    const byCode = new Map((doc['x-error-catalog'] as Json[]).map((entry) => [String(entry.code), entry]))
    expect(Number(byCode.get('CLIENT_UPGRADE_REQUIRED')?.httpStatus)).toBe(426)
    expect(Boolean(byCode.get('CLIENT_UPGRADE_REQUIRED')?.retryable)).toBe(false)
    expect(Number(byCode.get('WRITE_FROZEN')?.httpStatus)).toBe(503)
    expect(Boolean(byCode.get('WRITE_FROZEN')?.retryable)).toBe(true)
    expect(Number(byCode.get('AUTH_TOKEN_EXPIRED')?.httpStatus)).toBe(401)
    expect(Boolean(byCode.get('AUTH_TOKEN_EXPIRED')?.retryable)).toBe(true)
    expect(Number(byCode.get('RATE_LIMITED')?.httpStatus)).toBe(429)
    expect(Boolean(byCode.get('RATE_LIMITED')?.retryable)).toBe(true)
    const responses = (doc.components as Json).responses as Json
    for (const key of ['Unauthorized', 'UpgradeRequired', 'ServiceUnavailable', 'RateLimited']) {
      expect(responses, `缺少横切响应 ${key}`).toHaveProperty(key)
      const resolved = deref(responses[key]) as Json
      expect(String((schemaOfResponse(resolved, true) as Json).$ref)).toBe('#/components/schemas/Error')
    }
  })
})

// ==================== 客户端版本头与安全面 ====================

describe('客户端版本与安全面', () => {
  it('每个操作都要求 X-Client-Version（426 判定依据），例外只有切换判据这一封闭清单', () => {
    const withoutHeader: string[] = []
    for (const view of operations()) {
      const header = mergedParameters(view).find((parameter) => parameter.name === 'X-Client-Version')
      if (!header) {
        withoutHeader.push(view.operationId)
        expect([...CUTOVER_PROBE_OPERATIONS, ...HEADERLESS_IMAGE_OPERATIONS],
          `${view.method.toUpperCase()} ${view.path} 缺 X-Client-Version，也不在切换判据豁免清单里`).toContain(view.operationId)
        continue
      }
      expect((header as Json).required).toBe(true)
      const schema = deref((header as Json).schema) as Json
      expect(schemaType(schema)).toContain('string')
    }
    // 反向：清单里的名字若其实带了头，说明豁免过期
    for (const id of [...CUTOVER_PROBE_OPERATIONS, ...HEADERLESS_IMAGE_OPERATIONS]) {
      expect(withoutHeader, `${id} 其实声明了 X-Client-Version，这条豁免该删掉`).toContain(id)
    }
  })

  it('除封闭例外清单外一律需要 bearer token', () => {
    for (const view of operations()) {
      const label = `${view.method.toUpperCase()} ${view.path}`
      const security = view.operation.security
      if (PUBLIC_OPERATIONS.includes(view.operationId)) {
        expect(security, `${label} 应为公开路由`).toEqual([])
        continue
      }
      expect(security ?? (doc.security as Json[]), `${label} 必须声明鉴权`)
        .toEqual(expect.arrayContaining([expect.objectContaining({ bearerAuth: [] })]))
    }
    const declared = operations().filter((view) => Array.isArray(view.operation.security) && (view.operation.security as unknown[]).length === 0)
    expect(declared.map((view) => view.operationId).sort()).toEqual([...PUBLIC_OPERATIONS].sort())
  })

  it('管理端操作必须声明角色，且角色取自 ActorRole 目录', () => {
    const roleSchema = deref({ $ref: '#/components/schemas/ActorRole' }) as Json
    const roles = new Set(roleSchema.enum as string[])
    let adminOps = 0
    for (const view of operations()) {
      if (!view.path.startsWith('/api/v2/admin/')) continue
      adminOps += 1
      const declared = view.operation['x-roles']
      expect(Array.isArray(declared), `${view.method.toUpperCase()} ${view.path} 缺少 x-roles`).toBe(true)
      for (const role of declared as string[]) expect(roles.has(role), `未知角色 ${role}`).toBe(true)
    }
    expect(adminOps).toBe(TABLE_ADMIN_COUNT)
    // 2026-09-23：新增 GET /api/v2/admin/exports/{jobId}（导出取件，adminGetExport）
    // 2026-09-29：+3 页面草稿（POST /admin/pages/drafts、GET+PUT /admin/pages/{pageId}/drafts）
    // 2026-09-29 跑腿 V4 第二批：+5 /admin/errand/**（队列、详情、收货码重置、敏感联系方式查看、救援队列）
    // 2026-09-29 跑腿 V4 第三批：+5 用户跑腿档案 + 配置中心四条（看板/草稿/发布/回滚）
    // 2026-09-30 跑腿 V4 第五批（6.1）：+3 校园区域（GET/POST /admin/errand/zones、PUT /admin/errand/zones/{id}）
    // 2026-09-30 二手闲置 V2 批次：+2 管理端全局设置（GET+PUT /admin/secondhand/settings）
    // 2026-09-30 论坛治理闭环：+2 举报队列与裁决（GET /admin/reports、POST .../decision）
    // 2026-09-30 二手闲置审核流：+2 审核队列（GET）与审核决策（POST）
    // 2026-12-05 二手人工渠道投诉：列表/登记/详情/跟进 +4，282 → 286。
    // 2026-09-30 二手 360° 档案：+1 档案查看（GET，reason 必填进审计）
    // 2026-10-06 话题管理：+2 GET/POST /admin/topics（幂等创建 + 全量列表），64 → 66
    // 2026-10-07 页面修订历史：+2 GET /admin/pages/{pageId}/revisions、GET .../revisions/{revision}，66 → 68
    // 2026-10-07 管理端素材库：+1 GET /admin/media（本租户 APPROVED 元数据游标分页），68 → 69
    // 2026-10-07 素材预览签名地址：+1 GET /admin/media/{mediaId}/download-url（编辑器素材预览），69 → 70
    // 2026-10-08 审核预览签名地址（产品拍板）：+1 GET /admin/media/{mediaId}/audit-url（不限 APPROVED，
    // 每次签发写 media.audit-preview 审计），70 → 71
    // 2026-10-08 批次：+1 GET /admin/errand/riders（本校全部骑手档案行），71 → 72
    // 2026-10-10：这条精确棘轮长期躲在 1044 行的相等断言后面（先红就先停在那里，读不到本行），
    // 补登 RBAC/提现队列与校区管理后按现读分母对齐：72 → 88（= 契约里 /api/v2/admin/** 操作数）。
    // 2026-10-13 审查补登：+6（骑手 approve/suspend、两类纠纷裁决、默认骑手、风控登记），88 → 94。
    // P0-1 驳回骑手 +1，94 → 95。
    // P0-4 媒体审核台 +2（GET 队列、POST 决策），95 → 97。
    // 2026-10-14 补登：+9 管理端操作（敏感词 4、审核推送流 1、广告位 4），100 → 109。
    // 2026-10-15 补登（V88）：+6（登录日志 1、安全策略 2、IP 白名单 3），109 → 115。
    // 2026-10-15 补登（客诉沟通记录）：+1 GET /admin/orders/{id}/conversation，115 → 116。
    // 2026-10-17 补登（S1 骑手证件查看）：+1 GET /admin/errand/riders/{id}/documents，116 → 117。
    // 2026-10-18 补登（用户治理闭环 + 评论治理 + 批量操作）：+8 管理端操作
    //   （GET /admin/users/{id} 详情、GET timeline、禁言/解禁、拉黑/解封、
    //     POST /admin/comments/{id} 删除、POST /admin/content/batch-action），117 → 125。
    // 2026-10-18 V94 活动现场签到：+2 管理端操作（报名名单 GET、签到核销 POST），125 → 127。
    // 2026-10-23 V98 跑腿配置中心：+1 定时生效撤销（POST /admin/errand/config/scheduled/{id}/cancel），
    //   127 → 128。
    // 2026-10-23 V101/P0-1 双向评价：+1 管理端评价读（GET /admin/errand/orders/{id}/rating），128 → 129。
    // 2026-10-24 治理三连：+5（话题改名/停用、评论治理列表、私信会话列表/正文），129 → 134。
    // 2026-10-24 资金流水：+1 管理端操作（GET /admin/funds/ledger，本校全账本分录只读），134 → 135。
    // 2026-10-25 并行线新增管理端操作：+4（通知渠道 GET、按 kind PUT、费用快照 GET、二手下架 POST），
    // 144 → 148。
    // 2026-10-28 导出记录列表 GET /admin/exports +1、骑手收益明细 GET /admin/errand/riders/{id}/earnings +1，
    // 164 → 166。
    // V126 运营推送 +3（历史列表 GET、创建/预览 POST、详情 GET，x-roles SCHOOL/PLATFORM_ADMIN），
    // 166 → 169。
    // 2026-10-29 资金补偿工单 +6 管理端操作，169 → 175。
    // 2026-10-30 审核台揭示匿名作者 +1 管理端操作，175 → 176。
    // 2026-10-31 反馈详情 GET /admin/feedback/{id} +1 管理端操作，176 → 177。
    // 2026-10-31 订单详情 GET /admin/orders/{id} +1 管理端操作，177 → 178。
    // 2026-10-31 公告撤回 POST /admin/announcements/{id}/withdraw +1，178 → 179。
    // 2026-10-31 公告详情/编辑 +2 管理端操作，179 → 181。
    // 2026-10-31 V129 审批中心 +4 管理端操作（申请列表/发起、详情、复核），181 → 185。
    // 2026-10-31 审批侧栏角标 +1（GET /admin/approvals/summary），185 → 186。
    // 2026-10-31 审批侧栏角标 +1（GET /admin/approvals/summary），185 → 186。
    // 2026-10-31 V135 积分商城管理端 +6（目录 GET/POST、目录 PATCH、兑换列表、核销、撤销），186 → 192。
    // 2026-11-01 V137 平台客服联系方式 +2 管理端操作（GET/PUT /admin/contact-config），192 → 194。
    // 2026-11-03 P0-04 出款受理收敛 +2 管理端操作（payout-succeeded / payout-failed），194 → 196。
    // 2026-11-03 P0-05 红冲候选事件 +1 管理端操作（original-events），196 → 197。
    // 2026-11-09 并行批：+5 管理端操作：200 → 205。
    // 2026-11-09 +4 管理端操作：205 → 209。
    // 2026-11-10 +5 管理端操作：跨校报表 3（指标目录 GET、明细 GET、重算 POST）、
    //   论坛设置变更历史 GET（并行线在途）、活动结算 POST（并行线在途）：209 → 214。
    // 2026-11-12 +6：二手 payout-hold GET/PUT、
    //   管理端 /errand/orders/{id}/rider-invites GET/POST：214 → 218
    //   （V181 拆除 risk-reserve GET/PUT，220 → 218）。
    // 2026-11-12 V182 议价时限 GET/PUT +2：218 → 220。
    // 2026-11-12 V183 交易节点时限 GET/PUT +2：220 → 222。
    // 2026-11-15 内容治理申诉：+3 管理端路由（队列/详情/裁决），222 → 225。
    // 2026-11-20 管理端素材批量签发 POST /admin/media/download-urls：225 → 226。
    // 2026-11-29 页面发布历史 GET /admin/pages/{pageId}/releases（失败原因/回滚关系）：226 → 227。
    // 2026-11-29 发布看板 GET /admin/pages/releases（本租户最近 N 条）：227 → 228。
    // 2026-11-29 交接定位时段历史 GET /admin/errand/orders/{id}/handoff/history（管理端只读）：228 → 229。
    // 2026-11-29 跑腿开关/时区策略三条（GET/PUT policy、GET timezone-preview）：232 → 235。
    // 2026-11-29 管理端骑手候选列表 GET 补登角色面：235 → 236。
    // 2026-11-30 论坛互动治理增加 6 个管理端操作：2 个修正 GET/PUT + 管理员置顶/取消：253 → 259。
    // 2026-11-30 管理端私信举报证据只读 GET /admin/reports/{id}/dm-evidence：259 → 260。
    // 2026-12-01 补登 6 条路由里 6 个 /admin 操作（骑手资金 GET、工单私信证据 POST/GET、
    //   匿名提示策略 GET/PUT、复投同意队列 GET）：260 → 266；另 2 个 /comments/me 与
    //   /secondhand/me 归用户端，不计入管理端面。
    // 2026-12-07 商品审核申诉的管理端队列/详情/裁决 +3。
    // 2026-12-08 策略审批列表/申请/裁决与逾期处置审计共新增四个管理端操作：294 → 298。
    expect(TABLE_ADMIN_COUNT).toBe(311)
  })
})

// ==================== 事件目录 ====================

interface JavaEvent {
  name: string
  eventType: string
  eventVersion: number
  aggregateType: string
  producer: string
  category: string
  priority: string
}

function parseJavaEvents(): JavaEvent[] {
  expect(existsSync(EVENT_KIND_JAVA), `缺少 ${EVENT_KIND_JAVA}`).toBe(true)
  const java = readFileSync(EVENT_KIND_JAVA, 'utf8')
  return [...java.matchAll(/^\s*([A-Z][A-Z0-9_]+)\("([a-zA-Z.]+)",\s*(\d+),\s*"([a-z0-9_]+)",\s*"([a-z]+)",\s*Category\.(\w+),\s*Priority\.(\w+)\)/gm)]
    .map((match) => ({
      name: match[1],
      eventType: match[2],
      eventVersion: Number(match[3]),
      aggregateType: match[4],
      producer: match[5],
      category: match[6],
      priority: match[7],
    }))
}

const EVENT_FILES = ['money.yaml', 'trade.yaml', 'content-access.yaml', 'notification.yaml', 'platform.yaml']

interface DeclaredEvent extends JavaEvent {
  file: string
  payload: Json
  channels: string[]
  delivery: string
}

function declaredEvents(): DeclaredEvent[] {
  const result: DeclaredEvent[] = []
  for (const file of EVENT_FILES) {
    const path = join(EVENTS_DIR, file)
    expect(existsSync(path), `缺少事件文件 ${file}`).toBe(true)
    const eventDoc = parse(readFileSync(path, 'utf8')) as Json
    const categories = Array.isArray(eventDoc.categories) ? (eventDoc.categories as string[]) : [String(eventDoc.category)]
    const channelNodes = Array.isArray(eventDoc.channels) ? (eventDoc.channels as Json[]) : [eventDoc.channel as Json]
    const channels = channelNodes.map((channel) => String(channel.name))
    const deliveries = channelNodes.map((channel) => String(channel.delivery))
    expect(isObject(eventDoc.events), `${file} 必须声明 events`).toBe(true)
    for (const [key, raw] of Object.entries(eventDoc.events as Json)) {
      expect(isObject(raw), `${file}#${key} 必须是对象`).toBe(true)
      const entry = raw as Json
      const payload = entry.payload
      expect(isObject(payload), `${file}#${key} 必须有 payload schema`).toBe(true)
      expect(Array.isArray((payload as Json).required), `${file}#${key} payload 必须声明 required`).toBe(true)
      expect(isObject((payload as Json).properties), `${file}#${key} payload 必须声明 properties`).toBe(true)
      expect((payload as Json).additionalProperties, `${file}#${key} payload 必须封闭字段`).toBe(false)
      result.push({
        name: key,
        eventType: String(entry.eventType),
        eventVersion: Number(entry.eventVersion),
        aggregateType: String(entry.aggregateType),
        producer: String(entry.producer),
        category: String(entry.category ?? categories[0]),
        priority: String(entry.priority),
        file,
        payload: payload as Json,
        channels,
        delivery: deliveries[0],
      })
    }
  }
  return result
}

describe('事件契约与 EventKind 对齐', () => {
  it('事件双向一致：不多登记、不漏登记、字段全等', () => {
    const fromJava = parseJavaEvents()
    const fromYaml = declaredEvents()
    // 2026-09-29 跑腿 V4：+6 autoCompleted / autoCompletionBlocked / disputeOpened /
    // receiptCodeLocked / evidenceRejected / locationStale
    // 2026-10-17 补登（S3 骑手审批通知）：+2 errand.riderApproved / errand.riderDenied，34 → 36。
    // 2026-10-31 内容审核结论通知：+1 content.reviewed，36 → 37。
    // 2026-11-01 管理动作通知：+1 content.moderated，37 → 38。
    // 2026-11-12 V175 定向邀约提醒：+1 errand.riderInvited，38 → 39。
    expect(fromJava.length).toBe(39)
    expect(fromYaml.length).toBe(fromJava.length)
    const index = new Map(fromYaml.map((item) => [`${item.eventType}@${item.eventVersion}`, item]))
    for (const java of fromJava) {
      const key = `${java.eventType}@${java.eventVersion}`
      const declared = index.get(key)
      expect(declared, `事件 ${key} 未在 events/ 登记`).toBeDefined()
      const typed = declared as DeclaredEvent
      expect(typed.aggregateType, `${key}.aggregateType`).toBe(java.aggregateType)
      expect(typed.producer, `${key}.producer`).toBe(java.producer)
      expect(typed.priority, `${key}.priority`).toBe(java.priority)
      expect(typed.category, `${key}.category`).toBe(java.category)
      const queue = `feige.v2.${java.category.toLowerCase()}.queue`
      expect(typed.channels, `${key} 未落在 EventKind.queueName() 的队列`).toContain(queue)
    }
    for (const declared of fromYaml) {
      expect(fromJava.some((java) => java.eventType === declared.eventType && java.eventVersion === declared.eventVersion),
        `events/ 登记了未入 EventKind 的事件 ${declared.eventType}@${declared.eventVersion}`).toBe(true)
      expect(declared.name).toBe(declared.eventType)
    }
  })

  it('资金与交易事件走独立队列且要求可靠投递，通知类可重建', () => {
    const money = parse(readFileSync(join(EVENTS_DIR, 'money.yaml'), 'utf8')) as Json
    const trade = parse(readFileSync(join(EVENTS_DIR, 'trade.yaml'), 'utf8')) as Json
    const notify = parse(readFileSync(join(EVENTS_DIR, 'notification.yaml'), 'utf8')) as Json
    expect((money.channel as Json).name).toBe('feige.v2.money.queue')
    expect((trade.channel as Json).name).toBe('feige.v2.trade.queue')
    expect((money.channel as Json).delivery).toBe('durable-required')
    expect((trade.channel as Json).delivery).toBe('durable-required')
    expect((money.channel as Json).ack).toBe('manual')
    expect((trade.channel as Json).ack).toBe('manual')
    expect((money.channel as Json).ttlMs, '资金队列不得有 TTL').toBeUndefined()
    expect((trade.channel as Json).ttlMs, '交易队列不得有 TTL').toBeUndefined()
    expect((notify.channel as Json).name).toBe('feige.v2.notify.queue')
    expect(Number((notify.channel as Json).ttlMs)).toBeGreaterThan(0)
  })

  it('事件信封与 DomainEventEnvelope 字段对齐', () => {
    const envelope = parse(readFileSync(join(EVENTS_DIR, 'envelope.yaml'), 'utf8')) as Json
    expect((envelope.required as string[]).sort()).toEqual(
      ['aggregateId', 'aggregateType', 'eventId', 'eventType', 'eventVersion', 'occurredAt', 'payload', 'producer', 'traceId'].sort())
    const props = propertiesOf(envelope)
    expect(String((props.eventId as Json).pattern)).toBe(UUID_V7_PATTERN)
    expect(props.tenantId).toBeDefined()
    expect(Object.keys(props)).not.toContain('schoolId')
    expect(envelope.additionalProperties).toBe(false)
  })

  it('事件载荷同样不得出现 schoolId 或浮点金额', () => {
    for (const declared of declaredEvents()) {
      const names = [...propertyNamesIn(declared.payload)]
      expect(names.filter((name) => name.toLowerCase() === 'schoolid'), `${declared.file}#${declared.name} 载荷出现 schoolId`).toEqual([])
      for (const [prop, value] of Object.entries(propertiesOf(declared.payload))) {
        if (!isMoneyField(prop)) continue
        expect(schemaType(value), `${declared.file}#${declared.name}.payload.${prop} 金额必须是整数`).toContain('integer')
      }
    }
  })
})

// ==================== 生成物 ====================

describe('TypeScript 生成物', () => {
  const generatedPath = join(ROOT, 'generated', 'typescript', 'schema.d.ts')

  it('生成物存在且覆盖本路由表', () => {
    expect(existsSync(generatedPath), '请先运行 pnpm -C packages/api-contract api:generate').toBe(true)
    const text = readFileSync(generatedPath, 'utf8')
    expect(text).toContain('This file was auto-generated by openapi-typescript')
    for (const path of Object.keys(ROUTE_TABLE)) expect(text, `生成物缺少 ${path}`).toContain(`"${path}"`)
    for (const operationId of ['authLogin', 'authRefresh', 'listContents', 'createComment', 'walletTopUp', 'adminStatsOverview', 'wechatPayCallback']) {
      expect(text, `生成物缺少 operation ${operationId}`).toContain(operationId)
    }
    // schoolId 在生成物里必须恒为 0：档案响应的当前租户口径用 tenantId 字段名（契约铁律无 schoolId）。
    expect([...text.matchAll(/\bschoolId[?]?:/g)].length).toBe(0)
  })
})
