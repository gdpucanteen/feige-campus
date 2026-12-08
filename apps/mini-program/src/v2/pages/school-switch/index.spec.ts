/**
 * V2 学校切换页用例：五态流转 + 切校错误分支。
 * 不强求真实路由：Taro 组件以自定义元素渲染，交互通过 defineExpose 暴露的方法驱动。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { V2ApiError } from '../../services/api/client'

const { taro, identity, session, adminMode } = vi.hoisted(() => ({
  taro: {
    getCurrentInstance: vi.fn(),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
    showToast: vi.fn(),
    showModal: vi.fn(),
    navigateTo: vi.fn(),
    reLaunch: vi.fn(() => Promise.resolve()),
  },
  identity: {
    me: vi.fn(),
    switchSchool: vi.fn(),
  },
  session: {
    markViewer: vi.fn(),
  },
  adminMode: {
    resetAdminMode: vi.fn(),
  },
}))

vi.mock('@tarojs/taro', () => ({ default: taro }))
vi.mock('../../services/api/identity', () => identity)
vi.mock('../../stores/session', () => ({
  useSessionStore: () => ({ markViewer: session.markViewer }),
}))
vi.mock('../shared/admin-mode', () => ({
  resetAdminMode: (...args: unknown[]) => adminMode.resetAdminMode(...(args as [])),
}))

function apiError(code: string, message: string): V2ApiError {
  return new V2ApiError({
    code,
    number: 10_004,
    httpStatus: 403,
    message,
    traceId: 'trace-switch-1',
    retryable: false,
    details: {},
    envelope: true,
  })
}

async function mountPage(): Promise<VueWrapper<unknown>> {
  const mod = await import('./index.vue')
  const wrapper = mount(mod.default, {
    global: { config: { warnHandler: () => undefined } },
  })
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.clearAllMocks()
  taro.getCurrentInstance.mockReturnValue({ router: { params: {} } })
  taro.getStorageSync.mockReturnValue('')
  // M2：切校前二次确认（默认确认通过，取消分支单独用例覆盖）
  taro.showModal.mockResolvedValue({ confirm: true, cancel: false })
})

describe('v2 学校切换页', () => {
  it('未登录（me 401）→ error 态，展示契约信封 message', async () => {
    identity.me.mockRejectedValue(apiError('AUTH_TOKEN_INVALID', '登录态失效'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { state: string; errorText: string }
    expect(vm.state).toBe('error')
    expect(vm.errorText).toBe('登录态失效')
    wrapper.unmount()
  })

  it('已登录 → success 态并展示当前租户名', async () => {
    identity.me.mockResolvedValue({
      userId: 'u-0001',
      nickname: '同学A',
      role: 'STUDENT',
      verification: 'VERIFIED',
      tenantId: 't-1',
      tenantName: '肥哥大学',
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { state: string; currentUser: { tenantName?: string } | null }
    expect(vm.state).toBe('success')
    expect(vm.currentUser?.tenantName).toBe('肥哥大学')
    wrapper.unmount()
  })

  it('TENANT_SWITCH_NOT_ALLOWED → 专属文案，页面保持可交互（success 态）', async () => {
    identity.me.mockResolvedValue({
      userId: 'u-0001',
      nickname: '同学A',
      role: 'STUDENT',
      verification: 'VERIFIED',
      tenantId: 't-1',
    })
    identity.switchSchool.mockRejectedValue(apiError('TENANT_SWITCH_NOT_ALLOWED', '不允许切换'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      state: string
      targetTenantId: string
      feedback: string
      switchOk: boolean
      handleSwitch: () => Promise<void>
    }
    vm.targetTenantId = 't-2'
    await vm.handleSwitch()
    await flushPromises()
    expect(identity.switchSchool).toHaveBeenCalledWith({ targetTenantId: 't-2' }, expect.anything())
    expect(vm.state).toBe('success')
    expect(vm.switchOk).toBe(false)
    expect(vm.feedback).toBe('当前账号不允许切换到该学校')
    wrapper.unmount()
  })

  it('切换成功 → 重签 token 后重拉 me() 展示新租户事实', async () => {
    identity.me
      .mockResolvedValueOnce({
        userId: 'u-0001',
        nickname: '同学A',
        role: 'STUDENT',
        verification: 'VERIFIED',
        tenantId: 't-1',
        tenantName: '旧学校',
      })
      .mockResolvedValueOnce({
        userId: 'u-0001',
        nickname: '同学A',
        role: 'STUDENT',
        verification: 'VERIFIED',
        tenantId: 't-2',
        tenantName: '新学校',
      })
    identity.switchSchool.mockResolvedValue({
      accessToken: 'a',
      refreshToken: 'r',
      tokenType: 'Bearer',
      expiresInSeconds: 900,
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      state: string
      targetTenantId: string
      feedback: string
      switchOk: boolean
      currentUser: { tenantName?: string } | null
      handleSwitch: () => Promise<void>
    }
    vm.targetTenantId = 't-2'
    await vm.handleSwitch()
    await flushPromises()
    expect(identity.me).toHaveBeenCalledTimes(2)
    expect(vm.switchOk).toBe(true)
    expect(vm.currentUser?.tenantName).toBe('新学校')
    expect(session.markViewer).toHaveBeenCalledWith({ id: 'u-0001', tenantId: 't-2', nickname: '同学A' })
    expect(adminMode.resetAdminMode).toHaveBeenCalledTimes(1)
    expect(taro.showToast).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('切校二次确认：取消则不发切换请求；showModal 抛错按取消处理', async () => {
    identity.me.mockResolvedValue({
      userId: 'u-0001',
      nickname: '同学A',
      role: 'STUDENT',
      verification: 'VERIFIED',
      tenantId: 't-1',
      tenantName: '肥哥大学',
    })
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      state: string
      targetTenantId: string
      handleSwitch: () => Promise<void>
    }

    // 用户取消：不发请求，停留在 success 态
    taro.showModal.mockResolvedValueOnce({ confirm: false, cancel: true })
    vm.targetTenantId = 't-2'
    await vm.handleSwitch()
    expect(identity.switchSchool).not.toHaveBeenCalled()
    expect(vm.state).toBe('success')
    expect(taro.showModal).toHaveBeenCalledWith({
      title: '切换学校',
      content: '切换后当前页面数据将刷新，确定切换到该校？',
    })

    // showModal 异常：按未确认处理，不误切
    taro.showModal.mockRejectedValueOnce(new Error('modal unavailable'))
    await vm.handleSwitch()
    expect(identity.switchSchool).not.toHaveBeenCalled()
    expect(vm.state).toBe('success')

    // 未填目标校：直接返回，连弹窗都不发
    taro.showModal.mockClear()
    vm.targetTenantId = ''
    await vm.handleSwitch()
    expect(taro.showModal).not.toHaveBeenCalled()
    wrapper.unmount()
  })
})
