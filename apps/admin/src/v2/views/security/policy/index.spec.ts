/**
 * 安全中心 · 安全策略设置页：钉住两条"不静默覆盖"的防线。
 *
 * 旧行为缺陷：
 *  1) GET 失败只弹 toast，页面继续渲染前端默认值且保存按钮可点——管理员点一次保存，
 *     线上安全策略（登录锁定/密码强度等 11 个键）就被整包覆盖成前端默认值；
 *  2) 保存固定整包 PUT 所有键，两个管理员同时编辑不同分区时后保存者静默覆盖前者。
 *  3) "新设备/新 IP 连续 N 次阈值"是可编辑控件但后端键未开通，保存成功、刷新回弹（伪功能）。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { nextTick } from 'vue'
import { createGlobalConfig } from '@/test/mount-helper'

const mockAdminApi = {
  getSecurityPolicy: vi.fn(),
  updateSecurityPolicy: vi.fn(),
  listSecurityIpWhitelist: vi.fn(),
  createSecurityIpWhitelistEntry: vi.fn(),
  deleteSecurityIpWhitelistEntry: vi.fn(),
}
vi.mock('../../../api/admin', () => mockAdminApi)

// P1-07：页面按权限键分段加载；测试里用可控键集替代真实 /auth/permissions。
const permissionState = vi.hoisted(() => ({ keys: new Set<string>() }))
vi.mock('../../../shared/permissions', () => ({
  usePermissions: () => ({
    has: (permission?: string | readonly string[]) => {
      if (permission === undefined) return true
      if (Array.isArray(permission)) return permission.some(key => permissionState.keys.has(key))
      return permissionState.keys.has(permission)
    },
    reloadPermissions: () => Promise.resolve(),
  }),
}))

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
vi.mock('element-plus', () => ({ ElMessage: mockElMessage, ElMessageBox: { confirm: vi.fn() } }))

function policyItems(overrides: Record<string, string> = {}) {
  const defaults: Record<string, string> = {
    login_max_failed_attempts: '5',
    login_lock_duration_minutes: '15',
    password_min_length: '8',
    password_require_uppercase: 'true',
    password_require_lowercase: 'true',
    password_require_digit: 'true',
    password_require_special_char: 'false',
    alert_on_new_device: 'true',
    alert_on_new_ip: 'true',
    alert_abnormal_order_threshold: '50',
    alert_dispute_rate_threshold: '5',
    ...overrides,
  }
  return {
    items: Object.entries(defaults).map(([key, value]) => ({ key, value, description: key })),
  }
}

async function mountPage() {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, createGlobalConfig())
  await flushPromises()
  return wrapper
}

type PolicyVm = {
  form: Record<string, unknown>
  skeleton: Record<string, unknown>
  loadError: string
  hasDirty: boolean
  onSave: () => Promise<void>
}

beforeEach(() => {
  vi.resetAllMocks()
  permissionState.keys.clear()
  permissionState.keys.add('security.policy')
  permissionState.keys.add('security.ip-whitelist')
  mockAdminApi.getSecurityPolicy.mockResolvedValue(policyItems())
  mockAdminApi.listSecurityIpWhitelist.mockResolvedValue({ items: [] })
  mockAdminApi.updateSecurityPolicy.mockResolvedValue({ items: [] })
})

describe('安全中心 · 安全策略设置', () => {
  it('GET 失败：渲染错误态、保存入口不可达，onSave 不发 PUT（默认值绝不回写线上）', async () => {
    mockAdminApi.getSecurityPolicy.mockRejectedValue(new Error('gateway timeout'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PolicyVm
    expect(vm.loadError).not.toBe('')
    expect(wrapper.find('[data-test="policy-load-error"]').exists()).toBe(true)
    expect(vm.hasDirty).toBe(false)
    // 表单整块未渲染：保存按钮不在 DOM 里
    expect(wrapper.find('.v2-security-policy__save-bar').exists()).toBe(false)

    await vm.onSave()
    expect(mockAdminApi.updateSecurityPolicy).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('只提交 dirty 键：改一个字段只 PUT 那一个键（不再整包 11 键）', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PolicyVm
    expect(vm.hasDirty).toBe(false)

    vm.form.maxFailedAttempts = 7
    await nextTick()
    await flushPromises()
    expect(vm.hasDirty).toBe(true)
    await vm.onSave()

    expect(mockAdminApi.updateSecurityPolicy).toHaveBeenCalledTimes(1)
    // 2026-10-24 页面新增 MFA 码输入（高风险动作走 X-MFA-Code 头）：第二参是 MFA 码，空串=未填。
    expect(mockAdminApi.updateSecurityPolicy).toHaveBeenCalledWith({
      values: { login_max_failed_attempts: '7' },
    }, '')
    // 保存成功后基线更新：不再算脏，按钮回禁用
    expect(vm.hasDirty).toBe(false)
    wrapper.unmount()
  })

  it('业务阈值变更也只提交对应键，布尔值按服务端字符串承载', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PolicyVm
    vm.form.notifyNewIp = false
    vm.skeleton.disputeRateAlertThreshold = 6.5
    await nextTick()
    await vm.onSave()
    expect(mockAdminApi.updateSecurityPolicy).toHaveBeenCalledWith({
      values: {
        alert_on_new_ip: 'false',
        alert_dispute_rate_threshold: '6.5',
      },
    }, '')
    wrapper.unmount()
  })

  it('未修改时不发任何 PUT（按钮禁用 + onSave 二次守卫）', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PolicyVm
    await vm.onSave()
    expect(mockAdminApi.updateSecurityPolicy).not.toHaveBeenCalled()

    const saveButton = wrapper.find('.v2-security-policy__save-bar button')
    expect(saveButton.exists()).toBe(true)
    expect(saveButton.attributes('disabled')).toBeDefined()
    wrapper.unmount()
  })

  it('未开通的"新设备/新 IP 连续 N 次阈值"伪控件已移除（不再展示不可持久化的设置）', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as PolicyVm
    expect(vm.skeleton.newDeviceAlertThreshold).toBeUndefined()
    expect(vm.skeleton.newIpAlertThreshold).toBeUndefined()
    wrapper.unmount()
  })

  it('P1-07：只授 IP 白名单键时只加载/渲染 IP 段，不请求策略接口', async () => {
    permissionState.keys.clear()
    permissionState.keys.add('security.ip-whitelist')
    const wrapper = await mountPage()
    expect(mockAdminApi.getSecurityPolicy).not.toHaveBeenCalled()
    expect(mockAdminApi.listSecurityIpWhitelist).toHaveBeenCalled()
    expect(wrapper.find('.v2-security-policy__save-bar').exists()).toBe(false)
    expect(wrapper.text()).toContain('IP 白名单')
    wrapper.unmount()
  })

  it('P1-07：只授策略键时不请求/不渲染 IP 白名单段', async () => {
    permissionState.keys.clear()
    permissionState.keys.add('security.policy')
    const wrapper = await mountPage()
    expect(mockAdminApi.getSecurityPolicy).toHaveBeenCalled()
    expect(mockAdminApi.listSecurityIpWhitelist).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('登录安全')
    expect(wrapper.text()).not.toContain('IP 白名单')
    wrapper.unmount()
  })
})
