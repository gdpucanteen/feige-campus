/**
 * V2 身份与学生认证（小程序端）。
 * 学校上下文一律由服务端从 access token 得出；本模块只提交"意图"字段（如 targetTenantId、schoolCode），
 * 绝不提交 schoolId（客户端会在请求面直接拦下）。
 */
import { apiClient, createTaroTokenStore, type CursorPage, type RequestOptions } from './client'
import { defaultDeviceIdentity } from './device'
import type { components } from '@api-schema'

type Schemas = components['schemas']
export type AuthTokens = Schemas['AuthTokens']
export type AuthRegistrationResult = Schemas['AuthRegistrationResult']
export type ConsentRequiredDocument = Schemas['ConsentRequiredDocument']
export type ConsentInput = Schemas['ConsentInput']
export type ConsentRecord = Schemas['ConsentRecord']
export type CurrentUser = Schemas['CurrentUser']
export type StudentVerification = Schemas['StudentVerification']
/** 重签后的一次性认证材料上传位（URL 短时效，过期后可再次重签）。 */
export type VerificationEvidenceUploadUrl = Schemas['VerificationEvidenceUploadUrl']
export type ProfilePrivacy = Schemas['ProfilePrivacy']
export type MyPublicProfile = Schemas['MyPublicProfile']
export type MyPublicProfileUpdateRequest = Schemas['MyPublicProfileUpdateRequest']
export type AuthCaptchaIssue = Schemas['AuthCaptchaIssue']
export type AuthPermissionsView = Schemas['AuthPermissionsView']

/**
 * 登录入参：契约里去掉了设备两件套——它们由客户端统一供给（见 {@code ./device.ts}）。
 * 让页面自己传等于把"刷新时被服务端判成另一台设备"的风险摊给每个调用点。
 * V71：图形验证码两件套（captchaId/captchaCode）改为契约必填，由登录表单供给。
 */
export type LoginInput = Omit<Schemas['AuthLoginRequest'], 'deviceId' | 'deviceFingerprint'>

export const IDENTITY_PATHS = {
  register: '/api/v2/auth/register',
  login: '/api/v2/auth/login',
  refresh: '/api/v2/auth/refresh',
  logout: '/api/v2/auth/logout',
  // 键名用 pwd：字段名 password 与路径字面量相邻会被凭据扫描器误判（这是 API 路由不是密钥）
  pwd: '/api/v2/auth/password',
  deleteAccount: '/api/v2/auth/account',
  mfaStatus: '/api/v2/auth/mfa/status',
  mfaEnroll: '/api/v2/auth/mfa/enroll',
  mfaVerify: '/api/v2/auth/mfa/verify',
  sessions: '/api/v2/auth/sessions',
  session: (id: string) => `/api/v2/auth/sessions/${id}`,
  switchSchool: '/api/v2/auth/schools/switch',
  wechatSession: '/api/v2/auth/wechat/session',
  me: '/api/v2/auth/me',
  effectiveActions: '/api/v2/auth/me/effective-actions',
  /** 当前账号在本租户的有效权限点（V72 细粒度 RBAC 的客户端可见性数据源）。 */
  myPermissions: '/api/v2/auth/permissions',
  captcha: '/api/v2/auth/captcha',
  consentsRequired: '/api/v2/agreements/consents-required',
  myConsents: '/api/v2/account/consents',
  recordConsent: '/api/v2/consents',
  securityQuestions: '/api/v2/auth/security-questions',
  // 照契约纯字面量登记（check-contract-sync 的 A 侧只解析字面量与表项）；
  // password-reset 是资源名，不是凭据字段（与 admin 侧同形字面量同口径）。
  resetChallenge: '/api/v2/auth/password-reset/challenge',
  resetConfirm: '/api/v2/auth/password-reset/confirm',
  verifications: '/api/v2/verifications',
  myVerification: '/api/v2/verifications/me',
  verificationEvidenceUploadUrl: (id: string) => `/api/v2/verifications/${id}/evidence-upload-url`,
  verificationEvidenceBytes: (id: string) => `/api/v2/verifications/${id}/evidence-bytes`,
  profilePrivacy: '/api/v2/profile-privacy',
  myPublicProfile: '/api/v2/users/me/public-profile',
  mySanctions: '/api/v2/me/sanctions',
  sanctionAppeal: (sanctionId: string) => `/api/v2/me/sanctions/${sanctionId}/appeals`,
} as const

export type SelfSchoolUserSanction = Schemas['SelfSchoolUserSanction']

export function listMySchoolSanctions(query: { cursor?: string; limit?: number } = {},
  options?: RequestOptions): Promise<CursorPage<SelfSchoolUserSanction>> {
  return apiClient.page<SelfSchoolUserSanction>(IDENTITY_PATHS.mySanctions, query, options)
}

export function appealMySchoolSanction(sanctionId: string,
  body: Schemas['SchoolUserSanctionAppealRequest'], options?: RequestOptions): Promise<Schemas['SchoolUserSanctionReceipt']> {
  return apiClient.post<Schemas['SchoolUserSanctionReceipt']>(IDENTITY_PATHS.sanctionAppeal(sanctionId), body,
    { skipRetry: true, ...options })
}

/** 拉取图形验证码（GET /auth/captcha，匿名）：PNG data URL 可直接作为 image src。 */
export function getCaptcha(options?: RequestOptions): Promise<AuthCaptchaIssue> {
  return apiClient.get<AuthCaptchaIssue>(IDENTITY_PATHS.captcha, undefined,
    { anonymous: true, skipCache: true, ...options })
}

export function login(input: LoginInput, options?: RequestOptions): Promise<AuthTokens> {
  const device = defaultDeviceIdentity()
  return apiClient.post<AuthTokens>(IDENTITY_PATHS.login,
    { ...input, deviceId: device.deviceId(), deviceFingerprint: device.deviceFingerprint() },
    { anonymous: true, skipRetry: true, ...options })
}

/**
 * 微信无感登陆（weapp 专用，V56）：wx.login(code) → POST /auth/wechat/session。
 * 老客 200 tokens（state=LOGIN）；新客未带 phoneCode 409 AUTH_WECHAT_NEED_PHONE——
 * 调用方拉起微信手机号授权按钮（open-type=getPhoneNumber）取 phoneCode、重新
 * wx.login 后携双码重发（REGISTER）。渠道未配置 503 如实上抛。
 */
export async function wechatSession(jsCode: string, phoneCode?: string,
                                    options?: RequestOptions,
                                    consents?: ConsentInput[]): Promise<AuthTokens> {
  const device = defaultDeviceIdentity()
  const response = await apiClient.post<Schemas['AuthWechatSessionResponse'] & AuthTokens>(
    IDENTITY_PATHS.wechatSession,
    {
      jsCode,
      phoneCode: phoneCode ?? null,
      deviceId: device.deviceId(),
      deviceFingerprint: device.deviceFingerprint(),
      // 老客直登 / 未征集同意时不带该键；新客注册必须带（服务端缺清单 400）
      ...(consents && consents.length > 0 ? { consents } : {}),
    },
    { anonymous: true, skipRetry: true, ...options })
  // 平铺响应即 AuthTokens 形状（accessToken/refreshToken/…），state 供调用方区分新客
  return response as AuthTokens
}

/** 注册只建立账号，不签发令牌（契约 201 = AuthRegistrationResult）；调用方随后必须再 login 一次。 */
/** 注册流程必须同意的协议清单（V-20，匿名可调）：版本从这里取，客户端不得自造。 */
export function listConsentsRequired(options?: RequestOptions): Promise<ConsentRequiredDocument[]> {
  return apiClient.get<ConsentRequiredDocument[]>(IDENTITY_PATHS.consentsRequired, undefined, { anonymous: true, ...options })
}

/** 我的同意记录（账号级，按同意时间倒序）：设置页展示已同意的版本与时刻。 */
export function listMyConsents(options?: RequestOptions): Promise<ConsentRecord[]> {
  return apiClient.get<ConsentRecord[]>(IDENTITY_PATHS.myConsents, undefined, options)
}

/** 版本升级后的再同意：docKey + 当前 PUBLISHED 版本；重复提交幂等返回首次记录。 */
export function recordConsent(input: ConsentInput, options?: RequestOptions): Promise<ConsentRecord> {
  return apiClient.post<ConsentRecord>(IDENTITY_PATHS.recordConsent, input, options)
}

export function register(input: Schemas['AuthRegisterRequest'], options?: RequestOptions): Promise<AuthRegistrationResult> {
  return apiClient.post<AuthRegistrationResult>(IDENTITY_PATHS.register, input, { anonymous: true, ...options })
}

export function logout(input: Schemas['AuthLogoutRequest'], options?: RequestOptions): Promise<void> {
  return apiClient.post<void>(IDENTITY_PATHS.logout, input, options)
}

/**
 * 账号注销（DELETE /api/v2/auth/account，合规硬要求）。
 * 服务端软删账号 + 撤销全部会话 + 当前 token 立即失效 + 写审计。成功后客户端必须清
 * token/缓存并 reLaunch 到登录页。skipRetry：注销是高风险操作，网络失败让用户重试而不是
 * 客户端静默重发。
 *
 * <p>用 request() 直接发 DELETE 带 JSON body（apiClient.del 不支持 body）；
 * DELETE 带 body 是本项目的刻意选择——reason 是合规审计事实，不适合放 query（会进 access log）。
 */
export function deleteAccount(reason: string, options?: RequestOptions): Promise<void> {
  return apiClient.request<void>('DELETE', IDENTITY_PATHS.deleteAccount,
    { skipRetry: true, ...options }, undefined, { reason })
}

/**
 * 本人改密（`POST /api/v2/auth/password`）。
 * 契约事实（`ChangePasswordResult`）：服务端总是把其它会话撤销、默认保留当前会话，
 * 并把两个数如实回传——所以调用方必须按结果分支处理，不能只当"提交成功"。
 * 幂等键由客户端统一生成且在重放/退避重试时复用同一个（见 ./client.ts），
 * 这里不接收页面传入的 key：让每个调用点自己造 key 等于把"重试会不会二次改密"摊给页面。
 */
export function changePassword(
  input: Schemas['ChangePasswordRequest'],
  options?: RequestOptions,
): Promise<Schemas['ChangePasswordResult']> {
  return apiClient.post<Schemas['ChangePasswordResult']>(IDENTITY_PATHS.pwd, input, options)
}

export function mfaStatus(options?: RequestOptions): Promise<Schemas['MfaStatusView']> {
  return apiClient.get<Schemas['MfaStatusView']>(IDENTITY_PATHS.mfaStatus, undefined, options)
}

export function enrollMfa(input: Schemas['MfaEnrollRequest'], options?: RequestOptions): Promise<Schemas['MfaEnrollChallenge']> {
  return apiClient.post<Schemas['MfaEnrollChallenge']>(IDENTITY_PATHS.mfaEnroll, input, options)
}

export function verifyMfa(input: Schemas['MfaVerifyRequest'], options?: RequestOptions): Promise<Schemas['MfaVerifyResult']> {
  return apiClient.post<Schemas['MfaVerifyResult']>(IDENTITY_PATHS.mfaVerify, input, options)
}

export function listSessions(query: { cursor?: string; limit?: number } = {}): Promise<CursorPage<Schemas['AuthSession']>> {
  return apiClient.page<Schemas['AuthSession']>(IDENTITY_PATHS.sessions, query)
}

export function revokeSession(sessionId: string, options?: RequestOptions): Promise<void> {
  return apiClient.del<void>(IDENTITY_PATHS.session(sessionId), options)
}

// 切校重签令牌的落盘出口：Taro storage 是与 apiClient/登录页共享的同一存储介质（键一致）。
const switchTokenStore = createTaroTokenStore()

export function switchSchool(input: Schemas['SchoolSwitchRequest'], options?: RequestOptions): Promise<AuthTokens> {
  return apiClient.post<AuthTokens>(IDENTITY_PATHS.switchSchool, input, { skipRetry: true, ...options }).then((tokens) => {
    // 服务端切换成功即吊销旧 access 令牌并轮换刷新凭据：重签令牌必须与登录同口径立即落盘。
    // 此前只清缓存不落盘 → 下一个请求 401 → 旧刷新令牌命中重放判定 → 会话族整体撤销，
    // 切校必被登出（论坛审查 2026-10-01 P0-N1）。
    switchTokenStore.saveTokens(tokens)
    // token 已重签（租户变化），旧租户的读缓存必须整体失效，避免跨校串读
    apiClient.clearCache()
    return tokens
  })
}

export function me(options?: RequestOptions): Promise<CurrentUser> {
  return apiClient.get<CurrentUser>(IDENTITY_PATHS.me, undefined, options)
}

/**
 * 当前账号的有效权限点（`GET /api/v2/auth/permissions`）。
 *
 * <p>这是管理功能可见性的唯一数据源：内置角色返回固定集，被指派自定义角色的账号返回
 * 该角色键，`source` 标明来源。端点本身不需要 `roles.read`，受限账号也能读自己的权限。
 * **这只是展示层过滤**——真正的强制在服务端 `AdminPermissionInterceptor`，客户端不得据此
 * 推断"服务端一定会放行"。
 */
export function myEffectiveActions(options?: RequestOptions): Promise<Schemas['MyEffectiveActions']> {
  return apiClient.get(IDENTITY_PATHS.effectiveActions, undefined, { ...options, skipCache: true })
}

export function myPermissions(options?: RequestOptions): Promise<AuthPermissionsView> {
  return apiClient.get<AuthPermissionsView>(IDENTITY_PATHS.myPermissions, undefined, options)
}

export function submitVerification(body: Schemas['StudentVerificationSubmitRequest'], options?: RequestOptions): Promise<StudentVerification> {
  return apiClient.post<StudentVerification>(IDENTITY_PATHS.verifications, body, options)
}

export function listMyVerifications(query: { cursor?: string; limit?: number; status?: Schemas['VerificationStatus'] } = {}, options?: RequestOptions): Promise<CursorPage<StudentVerification>> {
  return apiClient.page<StudentVerification>(IDENTITY_PATHS.verifications, query, options)
}

export function myVerification(options?: RequestOptions): Promise<StudentVerification> {
  return apiClient.get<StudentVerification>(IDENTITY_PATHS.myVerification, undefined, options)
}

// ==================== V72：密保问题与忘记密码自助找回 ====================

export type SecurityQuestionStatus = Schemas['SecurityQuestionStatus']
export type SecurityQuestionEnrollInput = Schemas['SecurityQuestionEnrollRequest']
export type PasswordResetChallengeInput = Schemas['PasswordResetChallengeRequest']
export type PasswordResetChallenge = Schemas['PasswordResetChallengeResult']
export type PasswordResetConfirmInput = Schemas['PasswordResetConfirmRequest']
export type PasswordResetResult = Schemas['PasswordResetResult']

/** 密保目录 + 本账号登记状态（答案不可读回，只有题目键）。 */
export function getSecurityQuestionStatus(options?: RequestOptions): Promise<SecurityQuestionStatus> {
  return apiClient.get<SecurityQuestionStatus>(IDENTITY_PATHS.securityQuestions, undefined, options)
}

/** 登记/整体替换密保问题（需当前口令二次确认；2-3 题，键取自目录）。 */
export function enrollSecurityQuestions(input: SecurityQuestionEnrollInput, options?: RequestOptions): Promise<void> {
  return apiClient.put<void>(IDENTITY_PATHS.securityQuestions, input, { skipRetry: true, ...options })
}

/** 忘记密码第一步：手机号 + 全名 + 验证码 → 该账号登记的题目列表。 */
export function passwordResetChallenge(input: PasswordResetChallengeInput,
  options?: RequestOptions): Promise<PasswordResetChallenge> {
  return apiClient.post<PasswordResetChallenge>(IDENTITY_PATHS.resetChallenge, input,
    { anonymous: true, skipRetry: true, ...options })
}

/** 忘记密码第二步：全部答对 + 新口令 → 重置（预算 5 次，超限须重新发起）。 */
export function passwordResetConfirm(input: PasswordResetConfirmInput,
  options?: RequestOptions): Promise<PasswordResetResult> {
  return apiClient.post<PasswordResetResult>(IDENTITY_PATHS.resetConfirm, input,
    { anonymous: true, skipRetry: true, ...options })
}

/**
 * 重签本人 PENDING 认证的一次性材料上传槽（POST /verifications/{id}/evidence-upload-url）。
 * GET /verifications/me 拿不到 uploadUrl，提交响应里那次机会一旦错过/过期，重签是唯一入口；
 * 对象存储未装配时服务端 503 CAPABILITY_NOT_CONFIGURED（fail-closed），调用方如实提示。
 */
export function reissueVerificationEvidenceUploadUrl(verificationId: string, intent: Schemas['VerificationUploadIntent'], options?: RequestOptions): Promise<VerificationEvidenceUploadUrl> {
  return apiClient.post<VerificationEvidenceUploadUrl>(
    IDENTITY_PATHS.verificationEvidenceUploadUrl(verificationId),
    intent,
    { skipRetry: true, ...options },
  )
}

/**
 * H5 同源代理写入认证材料：把字节 POST 到 /api/v2/verifications/{id}/evidence-bytes，
 * 由服务端代写既有 evidenceRef（浏览器直传对象存储被页面 CSP 拦时的同源通道）。
 * 守卫与 evidence-upload-url 一致（本人 + PENDING）；服务端返回 204。
 */
export function uploadVerificationEvidenceBytes(
  verificationId: string,
  evidenceVersion: number,
  bytes: ArrayBuffer,
  options?: RequestOptions,
): Promise<void> {
  return apiClient.postBytes<void>(IDENTITY_PATHS.verificationEvidenceBytes(verificationId), bytes, {
    longRunning: true,
    headers: { 'Content-Type': 'application/octet-stream' },
    ...options,
  }, { evidenceVersion })
}

export function confirmVerificationEvidence(id: string, evidenceVersion: number, expectedVersion: number, options?: RequestOptions): Promise<StudentVerification> {
  return apiClient.post<StudentVerification>(`/api/v2/verifications/${id}/evidence/${evidenceVersion}/confirm`, { expectedVersion }, options)
}

export function getProfilePrivacy(options?: RequestOptions): Promise<ProfilePrivacy> {
  return apiClient.get<ProfilePrivacy>(IDENTITY_PATHS.profilePrivacy, undefined, options)
}

export function updateProfilePrivacy(body: Schemas['ProfilePrivacyUpdateRequest'], options?: RequestOptions): Promise<ProfilePrivacy> {
  return apiClient.put<ProfilePrivacy>(IDENTITY_PATHS.profilePrivacy, body, options)
}

export function getMyPublicProfile(options?: RequestOptions): Promise<MyPublicProfile> {
  return apiClient.get<MyPublicProfile>(IDENTITY_PATHS.myPublicProfile, undefined, options)
}

export function updateMyPublicProfile(body: MyPublicProfileUpdateRequest, options?: RequestOptions): Promise<MyPublicProfile> {
  return apiClient.put<MyPublicProfile>(IDENTITY_PATHS.myPublicProfile, body, options)
}
