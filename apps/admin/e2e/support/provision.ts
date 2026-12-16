/**
 * 14.3 独立合成数据准备（globalSetup 调用一次）。
 *
 * 产物写进系统临时目录（`STATE_FILE`），不入库也不进报告：
 *  - adminA：甲校（tenant 1）SCHOOL_ADMIN
 *  - studentA：甲校（tenant 1）STUDENT
 *  - adminB：乙校（tenant 2）SCHOOL_ADMIN（跨校隔离对照）
 *  - approver：甲校（tenant 1）SCHOOL_ADMIN（审批中心复核人，与 adminA 构成四眼）
 *  - bulkCount 个甲校普通用户，昵称统一带本次 runId 关键字（搜索/分页对照）
 */
import { randomBytes } from 'node:crypto'
import { writeFileSync } from 'node:fs'
import {
  apiLogin,
  promoteToSchoolAdmin,
  randomPhone,
  registerAccount,
  STATE_FILE,
  type E2eAccountState,
  type E2eState,
} from './e2e-env'

export const BULK_COUNT = 22

export async function provisionE2eState(): Promise<E2eState> {
  const runId = `${Date.now().toString(36)}${randomBytes(2).toString('hex')}`
  const prefix = `E2E${runId}`

  async function createAccount(
    key: E2eAccountState['key'],
    nickname: string,
    tenantId: string,
    role: 'SCHOOL_ADMIN' | 'STUDENT',
  ): Promise<E2eAccountState> {
    const phone = randomPhone()
    const registered = await registerAccount({ phone, nickname, tenantId })
    if (role === 'SCHOOL_ADMIN') {
      promoteToSchoolAdmin(registered.accountId, tenantId)
    }
    // 角色在登录时签发进令牌，所以提升后必须重新走登录。
    const tokens = await apiLogin(phone, `${key}-${runId}`)
    return {
      key,
      phone,
      accountId: registered.accountId,
      nickname,
      role,
      ...tokens,
    }
  }

  const adminA = await createAccount('adminA', `${prefix}-AdminA`, '1', 'SCHOOL_ADMIN')
  const studentA = await createAccount('studentA', `${prefix}-StudentA`, '1', 'STUDENT')
  const adminB = await createAccount('adminB', `${prefix}-AdminB`, '2', 'SCHOOL_ADMIN')
  // 同校第二位校管：审批中心四眼复核需要“申请人之外的另一位同校校管”。
  const approver = await createAccount('approver', `${prefix}-Approver`, '1', 'SCHOOL_ADMIN')

  const bulkKeyword = `E2EBulk${runId}`
  const bulkNicknames: string[] = []
  for (let i = 1; i <= BULK_COUNT; i++) {
    const nickname = `${bulkKeyword}-${String(i).padStart(2, '0')}`
    const registered = await registerAccount({
      phone: randomPhone(),
      nickname,
      tenantId: '1',
    })
    if (!registered.accountId) throw new Error(`批量用户注册未返回 accountId：${nickname}`)
    bulkNicknames.push(nickname)
  }

  const state: E2eState = {
    runId,
    accounts: { adminA, studentA, adminB, approver },
    bulkKeyword,
    bulkCount: BULK_COUNT,
    bulkNicknames,
  }
  writeFileSync(STATE_FILE, JSON.stringify(state, null, 2), { encoding: 'utf8', mode: 0o600 })
  return state
}
