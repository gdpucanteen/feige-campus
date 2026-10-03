/**
 * V2 隐私设置页用例：加载回填、全量 upsert 保存、保存失败文案、五态、字号五档本地即时生效。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { VueWrapper } from '@vue/test-utils'
import { NetworkError, V2ApiError } from '../../services/api/client'

const { taro, identityApi } = vi.hoisted(() => ({
  taro: {
    getCurrentInstance: vi.fn(),
    getStorageSync: vi.fn(),
    setStorageSync: vi.fn(),
    removeStorageSync: vi.fn(),
    showToast: vi.fn(),
    navigateTo: vi.fn(),
  },
  identityApi: {
    getProfilePrivacy: vi.fn(),
    updateProfilePrivacy: vi.fn(),
  },
}))

vi.mock('@tarojs/taro', () => ({ default: taro }))
vi.mock('../../services/api/identity', () => identityApi)

function serverPrivacy(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    directMessagePolicy: 'VERIFIED_ONLY',
    showFollowingList: false,
    showFavoritesList: true,
    showWalletEntry: false,
    allowSearchIndexing: true,
    showCampusBadge: false,
    updatedAt: '2026-09-19T08:00:00Z',
    ...overrides,
  }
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
  taro.getStorageSync.mockReturnValue('')
  identityApi.getProfilePrivacy.mockResolvedValue(serverPrivacy())
  identityApi.updateProfilePrivacy.mockImplementation(async (body: Record<string, unknown>) => ({
    ...body,
    updatedAt: '2026-09-20T09:30:00Z',
  }))
})

describe('v2 隐私设置页', () => {
  it('加载成功回填服务端事实（含 NONE 提示文案如实渲染）', async () => {
    identityApi.getProfilePrivacy.mockResolvedValueOnce(serverPrivacy({ directMessagePolicy: 'NONE' }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { state: string; form: { directMessagePolicy: string; showFollowingList: boolean } }
    expect(vm.state).toBe('success')
    expect(vm.form.directMessagePolicy).toBe('NONE')
    expect(vm.form.showFollowingList).toBe(false)
    expect(wrapper.text()).toContain('已存在的会话也会停止投递')
    wrapper.unmount()
  })

  it('保存提交完整表单（全量 upsert）并回显保存时间', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      state: string
      saveError: string
      savedAt: string
      form: { directMessagePolicy: string; showFollowingList: boolean }
      save: () => Promise<void>
    }
    vm.form.directMessagePolicy = 'FOLLOWERS_ONLY'
    vm.form.showFollowingList = true
    await vm.save()
    expect(identityApi.updateProfilePrivacy).toHaveBeenCalledWith({
      directMessagePolicy: 'FOLLOWERS_ONLY',
      showFollowingList: true,
      showFavoritesList: true,
      showWalletEntry: false,
      allowSearchIndexing: true,
      showCampusBadge: false,
    })
    expect(vm.saveError).toBe('')
    expect(vm.savedAt).toBe('2026-09-20T09:30:00Z')
    expect(vm.state).toBe('success')
    wrapper.unmount()
  })

  it('保存失败 → 表单保持可重试，页面不整页翻红', async () => {
    identityApi.updateProfilePrivacy.mockRejectedValueOnce(new NetworkError('弱网'))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { state: string; saveError: string; save: () => Promise<void> }
    await vm.save()
    expect(vm.saveError).toBe('网络不稳定，请检查网络后重试')
    expect(vm.state).toBe('success')
    wrapper.unmount()
  })

  it('加载失败（信封错误）→ error 态展示服务端 message', async () => {
    identityApi.getProfilePrivacy.mockRejectedValueOnce(new V2ApiError({
      code: 'AUTH_TOKEN_EXPIRED', number: 10_001, httpStatus: 401,
      message: '登录已过期', traceId: 't', retryable: false, details: {}, envelope: true,
    }))
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as { state: string; errorText: string }
    expect(vm.state).toBe('error')
    expect(vm.errorText).toBe('登录已过期')
    wrapper.unmount()
  })

  it('字号五档：默认标准档，点击档位立即持久化且不改隐私表单', async () => {
    const wrapper = await mountPage()
    const vm = wrapper.vm as unknown as {
      state: string
      fontScale: string
      chooseFont: (value: string) => void
      form: Record<string, unknown>
    }
    expect(vm.state).toBe('success')
    expect(vm.fontScale).toBe('md')
    vm.chooseFont('lg')
    expect(vm.fontScale).toBe('lg')
    expect(taro.setStorageSync).toHaveBeenCalledWith('feige-font-scale', 'lg')
    // 字号是本地展示偏好：不得混入服务端隐私 upsert
    expect(identityApi.updateProfilePrivacy).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('字号档位从本地存储回读（持久化跨会话）', async () => {
    taro.getStorageSync.mockImplementation((key: string) => (key === 'feige-font-scale' ? 'xxl' : ''))
    // theme.ts 是模块级单例：重置模块后重新初始化，才能验证「新会话从存储回读」
    vi.resetModules()
    const mod = await import('./index.vue')
    const wrapper = mount(mod.default, { global: { config: { warnHandler: () => undefined } } })
    await flushPromises()
    const vm = wrapper.vm as unknown as { fontScale: string }
    expect(vm.fontScale).toBe('xxl')
    expect(wrapper.text()).toContain('超大')
    wrapper.unmount()
  })
})
