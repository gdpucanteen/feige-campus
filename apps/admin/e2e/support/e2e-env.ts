/**
 * 14.3 后台浏览器验收的环境与数据准备底座。
 *
 * 测试目标固定为「本机隔离 Compose（8082）+ 预览站（3100）」，数据只用合成账号：
 *  - 账号通过正式 `POST /api/v2/auth/register` 链路创建（BCrypt 摘要由服务端写入）；
 *  - 角色提升与登录验证码行通过隔离库夹具写入（真实登录接口仍会校验 BCrypt 摘要）；
 *  - 每次运行生成独立 `runId`，账号与批量用户的昵称/手机号都带后缀，避免相互串数据。
 *
 * 不在任何日志、报告或失败信息里回显口令、令牌、库口令或验证码摘要。
 */
import { randomBytes, randomInt } from 'node:crypto'
import { readFileSync } from 'node:fs'
import { spawnSync } from 'node:child_process'
import { tmpdir } from 'node:os'
import { dirname, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

/** `apps/admin/e2e/support` → 仓库根。 */
export const REPO_ROOT = resolve(dirname(fileURLToPath(import.meta.url)), '../../../..')
export const ADMIN_DIR = resolve(REPO_ROOT, 'apps/admin')
export const DOCKER_ENV_FILE = resolve(REPO_ROOT, 'docker-v2/.env')

/** 契约当前最低客户端版本；同时是 apps/admin/package.json 的版本号（preflight 断言两者一致）。 */
export const API_VERSION = '2.0.0'
export const E2E_PASSWORD = 'E2ePassw0rd!2026'
export const CAPTCHA_CODE = 'ABCD'
/** BCrypt("ABCD", cost=10, $2b$)。登录接口会拿它和测试输入的验证码做真实比对。 */
const CAPTCHA_CODE_HASH = '$2b$10$tbozhO873iyz1TjThkqTZ.q7ch5.qFQUYl0d5VRddTOs.z9XgQKi2'

export const API_BASE = (process.env.V2_ADMIN_PROXY_TARGET ?? 'http://127.0.0.1:8082').replace(/\/$/, '')
export const PREVIEW_ORIGIN = (process.env.E2E_PREVIEW_ORIGIN ?? 'http://localhost:3100').replace(/\/$/, '')
export const DB_CONTAINER = process.env.E2E_MYSQL_CONTAINER ?? 'feige-v2-mysql'
export const DB_NAME = process.env.E2E_MYSQL_DATABASE ?? 'feige_campus_v2'
export const DB_USER = process.env.E2E_MYSQL_USER ?? 'feige_v2_app'
export const STATE_FILE = resolve(tmpdir(), 'feige-admin-e2e-state.json')

export interface E2eAccount {
  key: 'adminA' | 'studentA' | 'adminB' | 'approver' | 'approver2' | 'platformAdmin'
  phone: string
  accountId: string
  nickname: string
  tenantId: string
  role: 'SCHOOL_ADMIN' | 'STUDENT' | 'PLATFORM_ADMIN'
}

export interface E2eTokens {
  accessToken: string
  refreshToken: string
  tenantId: string
}

export interface E2eAccountState extends E2eAccount, E2eTokens {}

export interface E2eState {
  runId: string
  accounts: Record<E2eAccount['key'], E2eAccountState>
  bulkKeyword: string
  bulkCount: number
  bulkNicknames: string[]
}

export interface AdminUserRow {
  userId: string
  tenantId: string
  nickname: string
  role: string
  status: string
}

export interface CursorPage<T> {
  items: T[]
  nextCursor?: string | null
  hasMore: boolean
}

function envFileValue(key: string): string {
  const text = readFileSync(DOCKER_ENV_FILE, 'utf8')
  for (const line of text.split(/\r?\n/)) {
    const trimmed = line.trim()
    if (trimmed.startsWith(`${key}=`)) {
      return trimmed.slice(key.length + 1).replace(/\r$/, '')
    }
  }
  throw new Error(`docker-v2/.env 缺少 ${key}：14.3 夹具需要隔离库口令，不能猜默认值`)
}

/**
 * 对隔离库执行一条 SQL；只用于合成夹具（账号角色、验证码行、数据清理），
 * 不参与业务断言。口令经环境变量传给容器内客户端，不落命令行可见参数？——容器 exec 的
 * `-e MYSQL_PWD=...` 只在本地进程参数里出现，不进日志/报告；失败信息只保留 SQL 前 80 字。
 */
export function mysqlExec(sql: string): string {
  const password = envFileValue('FEIGE_APP_PASSWORD')
  const result = spawnSync(
    'docker',
    ['exec', '-e', `MYSQL_PWD=${password}`, DB_CONTAINER, 'mysql', `-u${DB_USER}`, '-N', '-B', '-e', sql, DB_NAME],
    { encoding: 'utf8', timeout: 60_000, maxBuffer: 8 * 1024 * 1024 },
  )
  if (result.error !== undefined) {
    throw new Error(`隔离库夹具不可用（docker exec 失败）：${result.error.message}`)
  }
  if (result.status !== 0) {
    throw new Error(`隔离库夹具 SQL 失败：${(result.stderr ?? '').trim().slice(0, 400)}；sql=${sql.slice(0, 80)}`)
  }
  return (result.stdout ?? '').trim()
}

/** UUIDv7（与服务端 PublicId 要求的版本一致）：48 位毫秒时间戳 + 版本 + 变体 + 随机尾段。 */
export function uuidv7(): string {
  const bytes = randomBytes(16)
  let time = BigInt(Date.now())
  for (let i = 5; i >= 0; i--) {
    bytes[i] = Number(time & 0xffn)
    time >>= 8n
  }
  bytes[6] = (bytes[6]! & 0x0f) | 0x70
  bytes[8] = (bytes[8]! & 0x3f) | 0x80
  const hex = [...bytes].map(byte => byte.toString(16).padStart(2, '0')).join('')
  return hex.replace(/^(.{8})(.{4})(.{4})(.{4})(.{12})$/, '$1-$2-$3-$4-$5')
}

export function randomPhone(): string {
  return `139${randomInt(10_000_000, 99_999_999)}`
}

/** 插入一张已知答案的图形验证码行（有效 5 分钟、未被消费）。 */
export function insertCaptchaRow(captchaId: string, ttlMinutes = 5): void {
  if (!/^[0-9a-f-]{36}$/.test(captchaId)) {
    throw new Error('captchaId 必须是 UUIDv7 文本')
  }
  const sql = [
    'INSERT INTO auth_captcha (id, purpose, code_hash, created_at, expires_at, consumed_at)',
    `VALUES (UUID_TO_BIN('${captchaId}', 0), 'AUTH', '${CAPTCHA_CODE_HASH}',`,
    `UTC_TIMESTAMP(6), DATE_ADD(UTC_TIMESTAMP(6), INTERVAL ${ttlMinutes} MINUTE), NULL);`,
  ].join(' ')
  mysqlExec(sql)
}

export async function fetchConsents(): Promise<Array<{ docKey: string; version: string }>> {
  const response = await fetch(`${API_BASE}/api/v2/agreements/consents-required`, {
    headers: { 'X-Client-Version': API_VERSION },
  })
  if (!response.ok) {
    throw new Error(`读取注册所需协议版本失败：HTTP ${response.status}`)
  }
  const rows = (await response.json()) as Array<{ docKey: string; version: string }>
  if (!Array.isArray(rows) || rows.length === 0) {
    throw new Error('consents-required 返回空列表，无法走正式注册链路')
  }
  return rows.map(row => ({ docKey: row.docKey, version: row.version }))
}

export async function registerAccount(input: {
  phone: string
  nickname: string
  tenantId: string
}): Promise<{ accountId: string; nickname: string; tenantId: string }> {
  const consents = await fetchConsents()
  const response = await fetch(`${API_BASE}/api/v2/auth/register`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', 'X-Client-Version': API_VERSION },
    body: JSON.stringify({
      phone: input.phone,
      nickname: input.nickname,
      credential: E2E_PASSWORD,
      homeSchoolId: input.tenantId,
      consents,
    }),
  })
  if (response.status !== 201) {
    throw new Error(`注册合成账号失败（${input.nickname}）：HTTP ${response.status} ${(await response.text()).slice(0, 200)}`)
  }
  const body = (await response.json()) as { accountId: string; nickname: string; tenantId: string }
  if (!/^[0-9a-f-]{36}$/.test(body.accountId)) {
    throw new Error('注册响应缺少合法 accountId')
  }
  return body
}

const PROMOTABLE_ROLES = new Set(['SCHOOL_ADMIN', 'PLATFORM_ADMIN'])

/** 把指定账号在指定学校的成员关系提升为指定内置角色（只对合成账号使用）。 */
export function promoteRole(accountId: string, tenantId: string, role: 'SCHOOL_ADMIN' | 'PLATFORM_ADMIN'): void {
  if (!PROMOTABLE_ROLES.has(role)) throw new Error(`不可提升的角色：${role}`)
  const affected = mysqlExec(
    `UPDATE tenant_membership SET role='${role}' WHERE account_id=UUID_TO_BIN('${accountId}', 0) `
    + `AND tenant_id=${Number(tenantId)} AND revoked_at IS NULL; SELECT ROW_COUNT();`,
  )
  if (affected !== '1') {
    throw new Error(`角色提升未命中唯一成员关系行（${accountId}@${tenantId}），实际 rows=${affected}`)
  }
}

/** 14.3 早期夹具的别名（只用于校管提升）。 */
export function promoteToSchoolAdmin(accountId: string, tenantId: string): void {
  promoteRole(accountId, tenantId, 'SCHOOL_ADMIN')
}

export async function apiLogin(identifier: string, deviceSuffix = 'e2e'): Promise<E2eTokens> {
  // 测试夹具在数秒内会连续登录多个合成账号，login 桶容量 5/分钟且补充 5/分钟。
  // 429 是桶的正常反馈：按服务端 Retry-After（或桶补充节奏）等待后重试，不绕过限流。
  for (let attempt = 1; attempt <= 3; attempt++) {
    const captchaId = uuidv7()
    insertCaptchaRow(captchaId)
    const deviceId = `${deviceSuffix}-${uuidv7().slice(0, 18)}`
    const response = await fetch(`${API_BASE}/api/v2/auth/login`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'X-Client-Version': API_VERSION },
      body: JSON.stringify({
        identifier,
        credential: E2E_PASSWORD,
        deviceId,
        deviceFingerprint: `${deviceId}-fp`,
        deviceName: 'admin-e2e',
        captchaId,
        captchaCode: CAPTCHA_CODE,
      }),
    })
    if (response.status === 429 && attempt < 3) {
      const retryAfter = Number(response.headers.get('retry-after') ?? '12')
      const waitSeconds = Number.isFinite(retryAfter) && retryAfter > 0 ? Math.min(30, Math.ceil(retryAfter) + 1) : 12
      await new Promise(resolve => setTimeout(resolve, waitSeconds * 1000))
      continue
    }
    if (response.status !== 200) {
      throw new Error(`合成账号登录失败（${identifier}）：HTTP ${response.status} ${(await response.text()).slice(0, 200)}`)
    }
    const tokens = (await response.json()) as E2eTokens
    if (!tokens.accessToken || !tokens.refreshToken) {
      throw new Error('登录响应缺少令牌')
    }
    return { accessToken: tokens.accessToken, refreshToken: tokens.refreshToken, tenantId: tokens.tenantId }
  }
  throw new Error(`合成账号登录重试后仍受限（${identifier}）`)
}

export async function apiGet<T>(
  path: string,
  options: { token?: string; headers?: Record<string, string> } = {},
): Promise<{ status: number; body: T }> {
  const headers: Record<string, string> = {
    'X-Client-Version': API_VERSION,
    ...(options.headers ?? {}),
  }
  if (options.token) headers.Authorization = `Bearer ${options.token}`
  const response = await fetch(`${API_BASE}${path}`, { headers })
  const text = await response.text()
  let body: unknown = text
  try {
    body = text === '' ? null : JSON.parse(text)
  } catch {
    // 非 JSON 响应保留原文，让断言在状态码/文本上失败。
  }
  return { status: response.status, body: body as T }
}

/** 以真实接口完成 e2e 用例的前置写入（发帖/审核/举报等）；调用方负责断言状态码。 */
export async function apiSend<T>(
  method: 'POST' | 'PUT' | 'DELETE',
  path: string,
  options: { token: string; body?: unknown; idempotencyKey?: string },
): Promise<{ status: number; body: T }> {
  const headers: Record<string, string> = {
    'Content-Type': 'application/json',
    'X-Client-Version': API_VERSION,
    Authorization: `Bearer ${options.token}`,
    ...(options.idempotencyKey ? { 'Idempotency-Key': options.idempotencyKey } : {}),
  }
  const response = await fetch(`${API_BASE}${path}`, {
    method,
    headers,
    body: options.body === undefined ? undefined : JSON.stringify(options.body),
  })
  const text = await response.text()
  let body: unknown = text
  try {
    body = text === '' ? null : JSON.parse(text)
  } catch {
    // 保留原文，让断言在状态码/文本上失败。
  }
  return { status: response.status, body: body as T }
}

export function readState(): E2eState {
  return JSON.parse(readFileSync(STATE_FILE, 'utf8')) as E2eState
}

function partsOf(iso: string): Record<string, string> {
  const formatter = new Intl.DateTimeFormat('en-GB', {
    timeZone: 'Asia/Shanghai',
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    hourCycle: 'h23',
  })
  return Object.fromEntries(formatter.formatToParts(new Date(iso)).map(part => [part.type, part.value]))
}

/**
 * PM10：在 UTC 执行器上验证上海 00:00 与 08:00 的业务换日口径。
 * 这里只断言 JS/浏览器时区运行环境（Playwright use.timezoneId=Asia/Shanghai），
 * 业务日界逻辑本身由后端单测/IT 覆盖；两者分开记账。
 */
export const SHANGHAI_BOUNDARY_INPUTS = {
  midnight: '2026-12-15T16:00:00Z',
  morning: '2026-12-16T00:00:00Z',
} as const

export function shanghaiDateAndHourOf(iso: string): { date: string; time: string } {
  const parts = partsOf(iso)
  return {
    date: `${parts.year}-${parts.month}-${parts.day}`,
    time: `${parts.hour}:${parts.minute}`,
  }
}

export { CAPTCHA_CODE_HASH }
