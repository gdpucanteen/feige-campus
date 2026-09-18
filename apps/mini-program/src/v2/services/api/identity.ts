/**
 * V2 身份与学生认证（小程序端）。
 * 学校上下文一律由服务端从 access token 得出；本模块只提交"意图"字段（如 targetTenantId、schoolCode），
 * 绝不提交 schoolId（客户端会在请求面直接拦下）。
 */
import { apiClient, type CursorPage, type RequestOptions } from './client'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'

type Schemas = components['schemas']
export type AuthTokens = Schemas['AuthTokens']
export type CurrentUser = Schemas['CurrentUser']
export type StudentVerification = Schemas['StudentVerification']
export type ProfilePrivacy = Schemas['ProfilePrivacy']

export const IDENTITY_PATHS = {
  register: '/api/v2/auth/register',
  login: '/api/v2/auth/login',
  refresh: '/api/v2/auth/refresh',
  logout: '/api/v2/auth/logout',
  mfaEnroll: '/api/v2/auth/mfa/enroll',
  mfaVerify: '/api/v2/auth/mfa/verify',
  sessions: '/api/v2/auth/sessions',
  session: (id: string) => `/api/v2/auth/sessions/${id}`,
  switchSchool: '/api/v2/auth/schools/switch',
  me: '/api/v2/auth/me',
  verifications: '/api/v2/verifications',
  myVerification: '/api/v2/verifications/me',
  profilePrivacy: '/api/v2/profile-privacy',
} as const

export function login(input: Schemas['AuthLoginRequest'], options?: RequestOptions): Promise<AuthTokens> {
  return apiClient.post<AuthTokens>(IDENTITY_PATHS.login, input, { anonymous: true, skipRetry: true, ...options })
}

export function register(input: Schemas['AuthRegisterRequest'], options?: RequestOptions): Promise<AuthTokens> {
  return apiClient.post<AuthTokens>(IDENTITY_PATHS.register, input, { anonymous: true, ...options })
}

export function logout(input: Schemas['AuthLogoutRequest'], options?: RequestOptions): Promise<void> {
  return apiClient.post<void>(IDENTITY_PATHS.logout, input, options)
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

export function switchSchool(input: Schemas['SchoolSwitchRequest'], options?: RequestOptions): Promise<AuthTokens> {
  return apiClient.post<AuthTokens>(IDENTITY_PATHS.switchSchool, input, { skipRetry: true, ...options }).then((tokens) => {
    // token 已重签（租户变化），旧租户的读缓存必须整体失效，避免跨校串读
    apiClient.clearCache()
    return tokens
  })
}

export function me(options?: RequestOptions): Promise<CurrentUser> {
  return apiClient.get<CurrentUser>(IDENTITY_PATHS.me, undefined, options)
}

export function submitVerification(body: Schemas['StudentVerificationSubmitRequest'], options?: RequestOptions): Promise<StudentVerification> {
  return apiClient.post<StudentVerification>(IDENTITY_PATHS.verifications, body, options)
}

export function listMyVerifications(query: { cursor?: string; limit?: number; status?: string } = {}): Promise<CursorPage<StudentVerification>> {
  return apiClient.page<StudentVerification>(IDENTITY_PATHS.verifications, query)
}

export function myVerification(options?: RequestOptions): Promise<StudentVerification> {
  return apiClient.get<StudentVerification>(IDENTITY_PATHS.myVerification, undefined, options)
}

export function getProfilePrivacy(options?: RequestOptions): Promise<ProfilePrivacy> {
  return apiClient.get<ProfilePrivacy>(IDENTITY_PATHS.profilePrivacy, undefined, options)
}

export function updateProfilePrivacy(body: Schemas['ProfilePrivacyUpdateRequest'], options?: RequestOptions): Promise<ProfilePrivacy> {
  return apiClient.put<ProfilePrivacy>(IDENTITY_PATHS.profilePrivacy, body, options)
}
