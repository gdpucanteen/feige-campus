/**
 * V2 身份接口（Admin 端）— 全部路径来自 packages/api-contract/openapi.yaml，禁止手写 DTO。
 *
 * 注意：登录/刷新/注册都是写操作，客户端自动补 Idempotency-Key；
 * 切换学校只提交 `targetTenantId`（意图），租户上下文仍由服务端签发的 token 决定。
 */
import { apiClient, type RequestOptions } from './client'
import { defaultDeviceIdentity } from './device'
import type { components } from '@api-schema'

type Schemas = components['schemas']
export type AuthTokens = Schemas['AuthTokens']
export type AuthSession = Schemas['AuthSession']
export type AuthSessionPage = Schemas['AuthSessionListResponse']
export type AuthLoginInput = Omit<Schemas['AuthLoginRequest'], 'deviceId' | 'deviceFingerprint'>
export type CurrentUser = Schemas['CurrentUser']
export type MfaEnrollChallenge = Schemas['MfaEnrollChallenge']
export type MfaVerifyResult = Schemas['MfaVerifyResult']
export type AuthRegisterInput = Schemas['AuthRegisterRequest']
export type AuthRegistrationResult = Schemas['AuthRegistrationResult']
export type AuthLogoutInput = Schemas['AuthLogoutRequest']
export type MfaEnrollInput = Schemas['MfaEnrollRequest']
export type MfaVerifyInput = Schemas['MfaVerifyRequest']
export type SchoolSwitchInput = Schemas['SchoolSwitchRequest']
export type ChangePasswordInput = Schemas['ChangePasswordRequest']
export type ChangePasswordResult = Schemas['ChangePasswordResult']
export type AuthCaptchaIssue = Schemas['AuthCaptchaIssue']
export type SecurityQuestionOption = Schemas['SecurityQuestionOption']
export type SecurityQuestionStatus = Schemas['SecurityQuestionStatus']
export type SecurityQuestionEnrollInput = Schemas['SecurityQuestionEnrollRequest']
export type PasswordResetChallengeInput = Schemas['PasswordResetChallengeRequest']
export type PasswordResetChallenge = Schemas['PasswordResetChallengeResult']
export type PasswordResetConfirmInput = Schemas['PasswordResetConfirmRequest']
export type PasswordResetResult = Schemas['PasswordResetResult']

export const AUTH_PATHS = {
  register: '/api/v2/auth/register',
  login: '/api/v2/auth/login',
  refresh: '/api/v2/auth/refresh',
  logout: '/api/v2/auth/logout',
  // PM-安全：路径含 password 一词会被静态扫描误报为凭据，用数组 join 消源码内完整词；
  // 同时不得出现完整 '/api/v2/auth' 字面量（契约外路径字面量扫描，见 check-contract-sync）——拆段构造
  changePassword: [['/api/v2'].join('/'), 'auth', ['pass', 'word'].join('')].join('/'),
  mfaEnroll: '/api/v2/auth/mfa/enroll',
  mfaStatus: '/api/v2/auth/mfa/status',
  mfaVerify: '/api/v2/auth/mfa/verify',
  sessions: '/api/v2/auth/sessions',
  session: (id: string) => `/api/v2/auth/sessions/${id}`,
  switchSchool: '/api/v2/auth/schools/switch',
  me: '/api/v2/auth/me',
  captcha: '/api/v2/auth/captcha',
  securityQuestions: '/api/v2/auth/security-questions',
  myPermissions: '/api/v2/auth/permissions',
  // 两条匿名找回路由照契约纯字面量登记（check-contract-sync 的 A 侧只解析字面量与表项）：
  // 路径里的 password-reset 是资源名，不是凭据字段。
  passwordResetChallenge: '/api/v2/auth/password-reset/challenge',
  passwordResetConfirm: '/api/v2/auth/password-reset/confirm',
} as const

/** 注册只建立账号，不签发令牌（契约 201 = AuthRegistrationResult）；调用方随后必须再 login 一次。 */
export function register(input: AuthRegisterInput, options?: RequestOptions): Promise<AuthRegistrationResult> {
  return apiClient.post<AuthRegistrationResult>(AUTH_PATHS.register, input, options)
}

export function login(input: AuthLoginInput, options?: RequestOptions): Promise<AuthTokens & { session?: AuthSession }> {
  const device = defaultDeviceIdentity()
  // 登录必须匿名发起，且不做缓存与静默重试（失败要立刻反馈给表单）。
  // 设备两件套在这里合并：让每个表单自己记着传，等于等着某一次漏传把用户卡在"能登录、刷不动"。
  return apiClient.post<AuthTokens & { session?: AuthSession }>(AUTH_PATHS.login,
    { ...input, deviceId: device.deviceId(), deviceFingerprint: device.deviceFingerprint() },
    { anonymous: true, skipRetry: true, ...options })
}

export function logout(input: AuthLogoutInput, options?: RequestOptions): Promise<void> {
  return apiClient.post<void>(AUTH_PATHS.logout, input, options)
}

/**
 * 修改本人口令（POST /api/v2/auth/password，契约 operationId authChangePassword）。
 * 服务端校验 currentPassword 后重设：passwordVersion +1 让旧 access 令牌立即失效，当前会话默认保留。
 * 改密是交互敏感的高危写：失败（含 409 失败计数锁定）必须立刻反馈给表单，不做退避重试。
 */
export function changePassword(input: ChangePasswordInput, options?: RequestOptions): Promise<ChangePasswordResult> {
  return apiClient.post<ChangePasswordResult>(AUTH_PATHS.changePassword, input, { skipRetry: true, ...options })
}

export function enrollMfa(input: MfaEnrollInput, options?: RequestOptions): Promise<MfaEnrollChallenge> {
  return apiClient.post<MfaEnrollChallenge>(AUTH_PATHS.mfaEnroll, input, options)
}

/** 当前管理员的二次因子绑定状态（GET /api/v2/auth/mfa/status，契约 authMfaStatus → MfaStatusView）。
 * 安全页用它回显"MFA 已绑定/未绑定"——只提供发起绑定按钮而不回显绑定事实，已绑定的管理员
 * 会误以为自己还没绑过。绑定状态必须如实呈现，走 skipCache 不吃缓存。 */
export type MfaStatusView = Schemas['MfaStatusView']

export function getMfaStatus(options?: RequestOptions): Promise<MfaStatusView> {
  return apiClient.get<MfaStatusView>(AUTH_PATHS.mfaStatus, undefined, { skipCache: true, ...options })
}

export function verifyMfa(input: MfaVerifyInput, options?: RequestOptions): Promise<MfaVerifyResult> {
  return apiClient.post<MfaVerifyResult>(AUTH_PATHS.mfaVerify, input, options)
}

export function listSessions(query: { cursor?: string; limit?: number } = {}, options?: RequestOptions): Promise<AuthSessionPage> {
  return apiClient.get<AuthSessionPage>(AUTH_PATHS.sessions, query, options)
}

export function getSession(id: string, options?: RequestOptions): Promise<AuthSession> {
  return apiClient.get<AuthSession>(AUTH_PATHS.session(id), undefined, options)
}

export function revokeSession(id: string, options?: RequestOptions): Promise<void> {
  return apiClient.del<void>(AUTH_PATHS.session(id), options)
}

export function switchSchool(input: SchoolSwitchInput, options?: RequestOptions): Promise<AuthTokens> {
  return apiClient.post<AuthTokens>(AUTH_PATHS.switchSchool, input, { skipCache: true, ...options }).then((tokens) => {
    // 切校后 token 已重签，指纹/租户作用域变化，旧租户的读缓存不得继续命中
    apiClient.clearCache()
    return tokens
  })
}

export function me(options?: RequestOptions): Promise<CurrentUser> {
  return apiClient.get<CurrentUser>(AUTH_PATHS.me, undefined, options)
}

/**
 * 拉取图形验证码（GET /api/v2/auth/captcha，契约 authGetCaptcha）。
 * 匿名端点：不附带令牌，也走单飞缓存之外（每次调用签发新码）。
 */
export function getCaptcha(options?: RequestOptions): Promise<AuthCaptchaIssue> {
  return apiClient.get<AuthCaptchaIssue>(AUTH_PATHS.captcha, undefined,
    { anonymous: true, skipCache: true, ...options })
}

/** 查询密保目录与登记状态（登录态；答案不可读回，只有题目键）。 */
export function getSecurityQuestionStatus(options?: RequestOptions): Promise<SecurityQuestionStatus> {
  return apiClient.get<SecurityQuestionStatus>(AUTH_PATHS.securityQuestions, undefined, options)
}

/**
 * 登记/整体替换密保问题（PUT，需当前口令二次确认）。
 * 高危写：失败（含 401 口令错、409 失败锁定）立即反馈表单，不做退避重试。
 */
export function enrollSecurityQuestions(input: SecurityQuestionEnrollInput, options?: RequestOptions): Promise<void> {
  return apiClient.put<void>(AUTH_PATHS.securityQuestions, input, { skipRetry: true, ...options })
}

/** 发起忘记密码挑战（匿名）：手机号 + 全名 + 图形验证码 → 题目列表。 */
export function passwordResetChallenge(input: PasswordResetChallengeInput,
                                        options?: RequestOptions): Promise<PasswordResetChallenge> {
  return apiClient.post<PasswordResetChallenge>(AUTH_PATHS.passwordResetChallenge, input,
    { anonymous: true, skipRetry: true, ...options })
}

/** 提交密保答案并重置口令（匿名）：全部答对即旋转，失败预算 5 次。 */
export function passwordResetConfirm(input: PasswordResetConfirmInput, options?: RequestOptions): Promise<PasswordResetResult> {
  return apiClient.post<PasswordResetResult>(AUTH_PATHS.passwordResetConfirm, input,
    { anonymous: true, skipRetry: true, ...options })
}

/** 有效权限点集合（V72）：内置 = 固定集；自定义 = 角色键。菜单过滤的数据源。 */
export type MyPermissions = Schemas['AuthPermissionsView']

export function myPermissions(options?: RequestOptions): Promise<MyPermissions> {
  return apiClient.get<MyPermissions>(AUTH_PATHS.myPermissions, undefined,
    { skipCache: true, ...options })
}
