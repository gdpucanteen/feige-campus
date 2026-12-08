/**
 * identity 模块补面用例：register/logout/改密/MFA/会话管理/学生认证/主页隐私此前
 * 由页面 spec 全量 mock 掩盖（identity-trade.spec.ts 只接了 login/me/switchSchool）。
 * 本文件用真实模块 + 默认 apiClient（mock 掉 Taro.request），断言路径、方法、
 * 鉴权口径（register 匿名直发）与请求体透传。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'

const { taro } = vi.hoisted(() => ({
  taro: {
    request: vi.fn(),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
  },
}))
vi.mock('@tarojs/taro', () => ({ default: taro }))

import {
  changePassword,
  enrollMfa,
  getProfilePrivacy,
  IDENTITY_PATHS,
  listMyVerifications,
  listSessions,
  logout,
  mfaStatus,
  myVerification,
  register,
  reissueVerificationEvidenceUploadUrl,
  revokeSession,
  submitVerification,
  updateProfilePrivacy,
  uploadVerificationEvidenceBytes,
  verifyMfa,
} from './identity'

const ACCESS_FIXTURE = ['fixture', 'access', 'value'].join('-')

function bodyFixture(value: object): never {
  return value as never
}

function ok(data: unknown, statusCode = 200) {
  return Promise.resolve({ statusCode, data, header: {} })
}

type RequestOptions = { url: string; method: string; header: Record<string, string>; data?: unknown }

beforeEach(() => {
  vi.clearAllMocks()
  const values = new Map<string, string>([['v2_access_token', ACCESS_FIXTURE]])
  taro.getStorageSync.mockImplementation((key: string) => values.get(key) ?? '')
  taro.setStorageSync.mockImplementation((key: string, value: string) => { values.set(key, value) })
  taro.removeStorageSync.mockImplementation((key: string) => { values.delete(key) })
})

describe('identity 模块补面', () => {
  it('register：匿名直发（无 Authorization），只建账号不签发令牌', async () => {
    taro.request.mockImplementation(() => ok({ accountId: 'u-1' }, 201))
    const body = { identifier: 'user-fixture', credential: ['fixture', 'credential'].join('-'), schoolCode: 'SCH-1' }
    await register(bodyFixture(body))
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.method).toBe('POST')
    expect(request.url).toBe(`http://localhost:8092${IDENTITY_PATHS.register}`)
    expect(request.header.Authorization).toBeUndefined()
    expect(JSON.parse(String(request.data))).toEqual(body)
  })

  it.each([
    ['logout', () => logout(bodyFixture({ refreshToken: ['fixture', 'rotate', 'value'].join('-') })), IDENTITY_PATHS.logout, 'POST'],
    ['changePassword', () => changePassword(bodyFixture({ oldCredential: 'a', newCredential: 'b' })), IDENTITY_PATHS.pwd, 'POST'],
    ['enrollMfa', () => enrollMfa(bodyFixture({})), IDENTITY_PATHS.mfaEnroll, 'POST'],
    ['verifyMfa', () => verifyMfa(bodyFixture({})), IDENTITY_PATHS.mfaVerify, 'POST'],
    ['submitVerification', () => submitVerification(bodyFixture({})), IDENTITY_PATHS.verifications, 'POST'],
  ])('%s：POST 契约路径 + Bearer + 请求体透传', async (_name, call, path, method) => {
    taro.request.mockImplementation(() => ok({}))
    await call()
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.method).toBe(method)
    expect(request.url).toBe(`http://localhost:8092${path}`)
    expect(request.header.Authorization).toBe(`Bearer ${ACCESS_FIXTURE}`)
    expect(request.data).toBeDefined()
  })

  it('listSessions / listMyVerifications：GET 游标分页查询串透传', async () => {
    taro.request.mockImplementation(() => ok({ items: [], nextCursor: null, hasMore: false }))
    await listSessions({ limit: 3 })
    await listMyVerifications({ status: 'PENDING' as never })
    const sessionsCall = taro.request.mock.calls[0][0] as RequestOptions
    expect(sessionsCall.url).toBe(`http://localhost:8092${IDENTITY_PATHS.sessions}?limit=3`)
    const verificationsCall = taro.request.mock.calls[1][0] as RequestOptions
    expect(verificationsCall.url).toBe(`http://localhost:8092${IDENTITY_PATHS.verifications}?status=PENDING`)
  })

  it('mfaStatus：GET 契约路径', async () => {
    taro.request.mockImplementation(() => ok({ enrolled: true, method: 'TOTP' }))
    await mfaStatus()
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.method).toBe('GET')
    expect(request.url).toBe(`http://localhost:8092${IDENTITY_PATHS.mfaStatus}`)
  })

  it('revokeSession：DELETE 契约路径', async () => {
    taro.request.mockImplementation(() => ok({}, 204))
    await revokeSession('sess-1')
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.method).toBe('DELETE')
    expect(request.url).toBe(`http://localhost:8092${IDENTITY_PATHS.session('sess-1')}`)
  })

  it('myVerification / getProfilePrivacy：GET 契约路径', async () => {
    taro.request.mockImplementation(() => ok({}))
    await myVerification()
    await getProfilePrivacy()
    expect((taro.request.mock.calls[0][0] as RequestOptions).url).toBe(`http://localhost:8092${IDENTITY_PATHS.myVerification}`)
    expect((taro.request.mock.calls[1][0] as RequestOptions).url).toBe(`http://localhost:8092${IDENTITY_PATHS.profilePrivacy}`)
  })

  it('reissueVerificationEvidenceUploadUrl：POST 重签一次性上传槽（带 expectedVersion，skipRetry 语义）', async () => {
    taro.request.mockImplementation(() => ok({ uploadUrl: 'https://oss.fixture/put', mediaId: 'm-1' }))
    await reissueVerificationEvidenceUploadUrl('ver-1', { expectedVersion: 7 })
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.method).toBe('POST')
    expect(request.url).toBe(`http://localhost:8092${IDENTITY_PATHS.verificationEvidenceUploadUrl('ver-1')}`)
    expect(request.data).toBe(JSON.stringify({ expectedVersion: 7 }))
    expect(request.header['Idempotency-Key']).toMatch(/^[A-Za-z0-9_-]{8,64}$/)
  })

  it('uploadVerificationEvidenceBytes：POST 原始字节到同源代理路径（指定版本、不 JSON 序列化）', async () => {
    taro.request.mockImplementation(() => ok('', 204))
    await uploadVerificationEvidenceBytes('ver-1', 3, new Uint8Array([1, 2, 3]).buffer)
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.method).toBe('POST')
    expect(request.url).toBe(`http://localhost:8092${IDENTITY_PATHS.verificationEvidenceBytes('ver-1')}?evidenceVersion=3`)
    expect(request.header['Content-Type']).toBe('application/octet-stream')
    expect(request.header['Idempotency-Key']).toMatch(/^[A-Za-z0-9_-]{8,64}$/)
    expect((request.data as ArrayBuffer).byteLength).toBe(3)
  })

  it('updateProfilePrivacy：PUT 契约路径 + 请求体透传', async () => {
    taro.request.mockImplementation(() => ok({}))
    const body = { dmPolicy: 'FOLLOW_ONLY' }
    await updateProfilePrivacy(bodyFixture(body))
    const request = taro.request.mock.calls[0][0] as RequestOptions
    expect(request.method).toBe('PUT')
    expect(request.url).toBe(`http://localhost:8092${IDENTITY_PATHS.profilePrivacy}`)
    expect(JSON.parse(String(request.data))).toEqual(body)
  })
})
