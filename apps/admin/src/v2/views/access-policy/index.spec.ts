/**
 * 学校访问策略页（V2）交互测试 —— 2026-10-12 补：本页此前**一条测试都没有**。
 *
 * 钉住三件事（都是这次实读服务端才暴露的）：

 *  1) `reason` 必填：交付层 `AccessPolicyUpdateRequest.reason` 是 `@NotBlank @Size(max=512)`，
 *     空理由 = 请求根本不成立（400）。页面必须拦在前端，而不是把必然的 400 当待办发出去；
 *  2) **没有装饰开关**：`anonymousPublishAllowed` / `externalViewerAllowed` 在身份域
 *     `SchoolAccessPolicy` 记录里根本不存在，请求体收下后无人读取、响应侧永不下发。
 *     页面若给出这两个开关，就是"点得动、提交 200、什么都没变"——本用例把它钉成结构性断言，
 *     防止有人照着旧契约把它们加回来；
 *  3) 理由与口令是一次性输入：变更成功后必须清空，否则下一次变更会把上一条理由记进审计
 *     （同类缺陷在跑腿配置回滚上真实存在过）。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createGlobalConfig } from '@/test/mount-helper'
import { V2ApiError } from '../../api/client'

const mockAdminApi = {
  getAccessPolicy: vi.fn(),
  updateAccessPolicy: vi.fn(),
}
vi.mock('../../api/admin', () => mockAdminApi)

const mockAuthApi = { me: vi.fn() }
vi.mock('../../api/auth', () => mockAuthApi)

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage }))

vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (s: string) => s }) }))

const TENANT = '101'

const policyView = {
  tenantId: TENANT,
  mode: 'VERIFIED_ONLY' as const,
  studentVerificationEnabled: true,
  policyVersion: 3,
  updatedBy: '018f0000-0000-7000-8000-0000000000b1',
  updatedAt: '2026-10-01T08:00:00Z',
}

async function mountPage() {
  const Page = (await import('./index.vue')).default
  const wrapper = mount(Page, createGlobalConfig())
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.clearAllMocks()
  mockAuthApi.me.mockResolvedValue({ tenantId: TENANT, tenantName: '示例大学' })
  mockAdminApi.getAccessPolicy.mockResolvedValue({ ...policyView })
})

describe('学校访问策略（V2）', () => {
  it('按 /auth/me 预填租户并自动加载；加载后 mode 回填进表单', async () => {
    const wrapper = await mountPage()
    expect(mockAdminApi.getAccessPolicy).toHaveBeenCalledWith(TENANT)
    expect(wrapper.vm.policy?.policyVersion).toBe(3)
    expect(wrapper.vm.form.mode).toBe('VERIFIED_ONLY')
    expect(wrapper.vm.loadError).toBe('')
  })

  it('拿不到租户上下文就留空，不猜一个学校（也就不会发出请求）', async () => {
    mockAuthApi.me.mockRejectedValue(new Error('会话失效'))
    const wrapper = await mountPage()
    expect(wrapper.vm.schoolId).toBe('')
    expect(mockAdminApi.getAccessPolicy).not.toHaveBeenCalled()
  })

  it('加载失败进错误相位并原样展示服务端话术，不伪装成空策略', async () => {
    mockAdminApi.getAccessPolicy.mockRejectedValue(new Error('越权读取该学校策略'))
    const wrapper = await mountPage()
    expect(wrapper.vm.policy).toBeNull()
    expect(wrapper.vm.loadError).toContain('越权读取该学校策略')
  })

  it('表单只有 mode 一格真输入：两个幽灵开关不再出现（结构性防回归）', async () => {
    const wrapper = await mountPage()
    expect(Object.keys(wrapper.vm.form)).toEqual(['mode'])
    const html = wrapper.html()
    expect(html).not.toContain('anonymousPublishAllowed')
    expect(html).not.toContain('externalViewerAllowed')
    expect(html).not.toContain('el-switch')
  })

  it('理由为空不发请求（服务端 @NotBlank 必然 400，别把必然失败当待办）', async () => {
    const wrapper = await mountPage()
    wrapper.vm.reason = '   '
    await wrapper.vm.save()
    expect(mockAdminApi.updateAccessPolicy).not.toHaveBeenCalled()
    expect(mockElMessage.warning).toHaveBeenCalledWith('admin.v2.accessPolicy.reasonRequired')
  })

  it('保存请求体：mode + reason + expectedVersion；未填口令就不带 otpCode 这一格', async () => {
    const wrapper = await mountPage()
    wrapper.vm.form.mode = 'VERIFIED_SAME_SCHOOL'
    wrapper.vm.reason = '  收紧为同校可见  '
    mockAdminApi.updateAccessPolicy.mockResolvedValue({ ...policyView, mode: 'VERIFIED_SAME_SCHOOL', policyVersion: 4 })
    await wrapper.vm.save()
    expect(mockAdminApi.updateAccessPolicy).toHaveBeenCalledWith(TENANT, {
      mode: 'VERIFIED_SAME_SCHOOL',
      expectedVersion: 3,
      reason: '收紧为同校可见',
    })
    expect(mockElMessage.success).toHaveBeenCalled()
    expect(wrapper.vm.policy?.policyVersion).toBe(4)
  })

  it('填了口令才带 otpCode（空串等于递给服务端一个「口令错误」的判定依据）', async () => {
    const wrapper = await mountPage()
    wrapper.vm.reason = '管理员开了 MFA，需带口令'
    wrapper.vm.otpCode = ' 123456 '
    mockAdminApi.updateAccessPolicy.mockResolvedValue({ ...policyView, policyVersion: 4 })
    await wrapper.vm.save()
    expect(mockAdminApi.updateAccessPolicy).toHaveBeenCalledWith(
      TENANT, expect.objectContaining({ otpCode: '123456' }),
    )
  })

  it('成功后清空理由与口令：下一次变更不许把上一条理由当成本次动机记进审计', async () => {
    const wrapper = await mountPage()
    wrapper.vm.reason = '第一次变更的动机'
    wrapper.vm.otpCode = '123456'
    mockAdminApi.updateAccessPolicy.mockResolvedValue({ ...policyView, policyVersion: 4 })
    await wrapper.vm.save()
    expect(wrapper.vm.reason).toBe('')
    expect(wrapper.vm.otpCode).toBe('')
  })

  it('乐观锁冲突：提示原文 + 自动重读最新版本（本地这份已过期，不再拿旧版本反复撞 409）', async () => {
    const wrapper = await mountPage()
    wrapper.vm.reason = '与并发写入撞车'
    // 必须是真的 V2ApiError：presentError 只对信封错误判码，裸 Error 一律算 UNKNOWN（不重读）
    mockAdminApi.updateAccessPolicy.mockRejectedValue(new V2ApiError({
      code: 'OPTIMISTIC_LOCK_CONFLICT', number: 409, httpStatus: 409,
      message: '策略已被他人修改', traceId: 'trace-1', retryable: true,
      details: {}, envelope: true, retryAfterSeconds: null,
    }))
    await wrapper.vm.save()
    expect(mockElMessage.error).toHaveBeenCalledWith(
      expect.stringContaining('策略已被他人修改'),
    )
    // 首屏 1 次 + 冲突后重读 1 次
    expect(mockAdminApi.getAccessPolicy).toHaveBeenCalledTimes(2)
    // 失败不清空理由：管理员通常要基于同一动机在新版本上重提
    expect(wrapper.vm.reason).toBe('与并发写入撞车')
  })

  it('非乐观锁的冲突（如幂等键复用）不触发重读：重拉解决不了"键用过一次"', async () => {
    const wrapper = await mountPage()
    wrapper.vm.reason = '同一把幂等键连点两次'
    mockAdminApi.updateAccessPolicy.mockRejectedValue(new V2ApiError({
      code: 'IDEMPOTENT_KEY_REUSED', number: 409, httpStatus: 409,
      message: '幂等键已用于另一次请求', traceId: 'trace-2', retryable: false,
      details: {}, envelope: true, retryAfterSeconds: null,
    }))
    await wrapper.vm.save()
    expect(mockElMessage.error).toHaveBeenCalled()
    expect(mockAdminApi.getAccessPolicy).toHaveBeenCalledTimes(1)
  })

  it('resetForm 把表单与理由都退回已加载行的事实（不留下未提交的草稿）', async () => {
    const wrapper = await mountPage()
    wrapper.vm.form.mode = 'OFF'
    wrapper.vm.reason = '写了但没提交'
    wrapper.vm.otpCode = '999999'
    wrapper.vm.resetForm()
    expect(wrapper.vm.form.mode).toBe('VERIFIED_ONLY')
    expect(wrapper.vm.reason).toBe('')
    expect(wrapper.vm.otpCode).toBe('')
  })
})
