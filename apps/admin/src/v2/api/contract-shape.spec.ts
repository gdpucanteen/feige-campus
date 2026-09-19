/**
 * 契约形状的类型级钉子：管理端危险操作少了乐观锁版本、认证少了设备两件套，必须<b>编译失败</b>。
 *
 * <p>为什么用类型而不是运行时断言：这三类字段的缺失不会让请求"报错"，而是让服务端要么拒绝、
 * 要么把并发写覆盖掉（乐观锁失去意义），而前端页面只在点下去的那一刻才知道。
 * `@ts-expect-error` 是双向的：现在缺字段必须编译不过，将来有人把契约改成可选，
 * 这一行会变成"多余的 expect-error"从而在 `pnpm type-check` 上炸出来。
 *
 * <p>另一端（`check-contract-sync` 的 D/E 段）保证的是"契约与服务端记录同名同形"，
 * 本文件保证的是"客户端确实按契约的必填性在用"。两条各管一半，缺一半都会漏。
 */
import { describe, expect, it } from 'vitest'
import type { components } from '../../../../../packages/api-contract/generated/typescript/schema'

type Schemas = components['schemas']

describe('契约必填性在客户端生效', () => {
  it('审核/拒绝/撤销学生认证都必须带 expectedVersion', () => {
    const approve: Schemas['AdminReviewRequest'] = { note: '材料清晰', expectedVersion: 7 }
    const reject: Schemas['AdminRejectRequest'] = { reason: 'MATERIAL_UNCLEAR', expectedVersion: 7 }
    const revoke: Schemas['AdminRevokeRequest'] = { reason: 'GRADUATED', expectedVersion: 7 }

    // @ts-expect-error 缺 expectedVersion 的审核请求不合法（乐观锁不许被静默跳过）
    const approveWithoutVersion: Schemas['AdminReviewRequest'] = { note: '材料清晰' }
    // @ts-expect-error 缺 expectedVersion 的拒绝请求不合法
    const rejectWithoutVersion: Schemas['AdminRejectRequest'] = { reason: 'MATERIAL_UNCLEAR' }
    // @ts-expect-error 缺 expectedVersion 的撤销请求不合法
    const revokeWithoutVersion: Schemas['AdminRevokeRequest'] = { reason: 'GRADUATED' }

    expect([approve, reject, revoke, approveWithoutVersion, rejectWithoutVersion, revokeWithoutVersion].length).toBe(6)
  })

  it('otpCode 是可选的（只有开启 MFA 的角色需要填），但填了必须是字符串', () => {
    const withOtp: Schemas['AdminReviewRequest'] = { note: '材料清晰', expectedVersion: 7, otpCode: '123456' }
    // @ts-expect-error 口令不是数字：不能把一次性口令当 int 传
    const numericOtp: Schemas['AdminReviewRequest'] = { note: 'a', expectedVersion: 7, otpCode: 123456 }

    expect(withOtp.otpCode).toBe('123456')
    expect(numericOtp.note).toBe('a')
  })

  it('改学校访问策略必须带 expectedVersion 与 reason，目标学校只发意图不发 schoolId', () => {
    const update: Schemas['SchoolAccessPolicyUpdateRequest'] = {
      mode: 'VERIFIED_SAME_SCHOOL', expectedVersion: 3, reason: '按学期策略收紧',
    }
    // @ts-expect-error 缺 expectedVersion 的策略覆盖会吞掉并发改动
    const withoutVersion: Schemas['SchoolAccessPolicyUpdateRequest'] = { mode: 'OFF', reason: 'x' }
    const switchBody: Schemas['SchoolSwitchRequest'] = { targetTenantId: '101' }
    // @ts-expect-error 切换目标是 TenantId 线格式（十进制字符串），不是 number
    const numericTenant: Schemas['SchoolSwitchRequest'] = { targetTenantId: 101 }

    expect(update.reason).toBe('按学期策略收紧')
    expect(withoutVersion.mode).toBe('OFF')
    expect(switchBody.targetTenantId).toBe('101')
    expect(numericTenant.targetTenantId).toBe(101)
  })

  it('登录/刷新必须带设备两件套，注册必须带 homeSchoolId（字符串），且没有 trustDevice 这个开关', () => {
    const login: Schemas['AuthLoginRequest'] = {
      identifier: '+8613800001111', credential: 'Passw0rd-2026', deviceId: 'dev-abc', deviceFingerprint: 'fp-abc',
    }
    const refresh: Schemas['AuthRefreshRequest'] = { refreshToken: 'r'.repeat(20), deviceId: 'dev-abc', deviceFingerprint: 'fp-abc' }
    const register: Schemas['AuthRegisterRequest'] = {
      phone: '+8613800001111', nickname: '小明', credential: 'Passw0rd-2026', homeSchoolId: '101',
    }
    // @ts-expect-error 缺设备两件套的登录请求不合法（服务端 sameDevice 无从判定）
    const loginWithoutDevice: Schemas['AuthLoginRequest'] = { identifier: 'u', credential: 'Passw0rd-2026' }
    // @ts-expect-error trustDevice 已从契约删除：V2 没有设备信任判定，留着等于让客户端以为填了会生效
    const withTrust: Schemas['AuthLoginRequest'] = {
      identifier: 'u', credential: 'Passw0rd-2026', deviceId: 'd', deviceFingerprint: 'f', trustDevice: true,
    }
    // @ts-expect-error homeSchoolId 是 TenantId 线格式，不是 number
    const numericSchool: Schemas['AuthRegisterRequest'] = {
      phone: '+8613800001111', nickname: '小明', credential: 'Passw0rd-2026', homeSchoolId: 101,
    }

    expect(login.deviceId).toBe('dev-abc')
    expect(refresh.deviceId).toBe('dev-abc')
    expect(register.homeSchoolId).toBe('101')
    expect(loginWithoutDevice.identifier).toBe('u')
    expect((withTrust as { trustDevice?: boolean }).trustDevice).toBe(true)
    expect(numericSchool.nickname).toBe('小明')
  })

  it('审核页要能把列表返回的 version 原样回填，所以它必须出现在响应类型里', () => {
    const row: Schemas['StudentVerification'] = {
      id: '01a0b9cf-eea2-72e9-bb11-6ae3b1adb206', status: 'PENDING', submittedAt: '2026-03-01T00:00:00Z',
      version: 7, revokeReason: 'GRADUATED',
    }

    // 编译期成立即为断言全部：version 缺失时这一行就不再是 number，回填 expectedVersion 的写法会编译失败。
    const version: number = row.version
    const body: Schemas['AdminRevokeRequest'] = { reason: 'GRADUATED', expectedVersion: version }

    expect(body.expectedVersion).toBe(7)
    expect(row.revokeReason).toBe('GRADUATED')
  })
})
