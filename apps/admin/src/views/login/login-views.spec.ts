/**
 * login/index.vue 深度交互测试
 * 覆盖公钥加载、表单校验、登录成功/失败、loading 状态等
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { nextTick } from 'vue'
import { createGlobalConfig, createIconMock } from '@/test/mount-helper'

// ── Mock auth store ──
const mockAuthStore = {
  publicKey: 'mock-public-key',
  loadPublicKey: vi.fn(),
  login: vi.fn(),
  isLoggedIn: false,
  role: '',
  schoolId: 0,
  username: '',
  avatar: '',
  logout: vi.fn(),
}
vi.mock('@/stores', () => ({
  useAuthStore: () => mockAuthStore,
  useAppStore: () => ({ darkMode: false, toggleDarkMode: vi.fn(), initTheme: vi.fn() }),
}))

const mockRouterPush = vi.fn()
vi.mock('vue-router', () => ({
  useRouter: () => ({ push: mockRouterPush }),
  useRoute: () => ({ params: {}, query: {} }),
}))

const mockElMessage = { success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }
vi.mock('element-plus', () => ({
  ElMessage: mockElMessage,
  ElMessageBox: { confirm: vi.fn().mockResolvedValue('confirm'), alert: vi.fn().mockResolvedValue('ok') },
}))
vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (s: string) => s }) }))
vi.mock('@element-plus/icons-vue', () => createIconMock())

describe('login/index.vue 深度交互测试', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockAuthStore.publicKey = 'mock-public-key'
    mockAuthStore.loadPublicKey.mockResolvedValue(undefined)
    mockAuthStore.login.mockResolvedValue(undefined)
  })

  async function mountLogin() {
    const mod = await import('./index.vue')
    const w = mount(mod.default, createGlobalConfig())
    await flushPromises()
    return w
  }

  // ============ 公钥加载 ============

  it('应成功挂载并加载公钥', async () => {
    const w = await mountLogin()
    expect(mockAuthStore.loadPublicKey).toHaveBeenCalled()
    expect(w.vm.keyLoaded).toBe(true)
    w.unmount()
  })

  it('公钥加载失败时应显示警告且禁用登录按钮', async () => {
    mockAuthStore.publicKey = ''
    const w = await mountLogin()
    expect(mockElMessage.warning).toHaveBeenCalled()
    expect(w.vm.keyLoaded).toBe(false)
    w.unmount()
  })

  // ============ 登录流程 ============

  it('handleLogin 成功时应跳转到 dashboard', async () => {
    const w = await mountLogin()
    w.vm.form.username = 'admin'
    w.vm.form.password = '123456'
    // Mock formRef.validate
    w.vm.formRef = { validate: vi.fn().mockResolvedValue(true) } as any
    await w.vm.handleLogin()
    await flushPromises()
    expect(mockAuthStore.login).toHaveBeenCalledWith('admin', '123456')
    expect(mockElMessage.success).toHaveBeenCalled()
    expect(mockRouterPush).toHaveBeenCalledWith('/dashboard')
    expect(w.vm.loading).toBe(false)
    w.unmount()
  })

  it('handleLogin 表单校验失败时应直接返回', async () => {
    const w = await mountLogin()
    w.vm.formRef = { validate: vi.fn().mockRejectedValue(new Error('validation fail')) } as any
    await w.vm.handleLogin()
    expect(mockAuthStore.login).not.toHaveBeenCalled()
    expect(w.vm.loading).toBe(false)
    w.unmount()
  })

  it('handleLogin formRef 不存在时应直接返回', async () => {
    const w = await mountLogin()
    w.vm.formRef = undefined as any
    await w.vm.handleLogin()
    expect(mockAuthStore.login).not.toHaveBeenCalled()
    w.unmount()
  })

  it('handleLogin 登录失败时应显示错误消息', async () => {
    mockAuthStore.login.mockRejectedValue(new Error('密码错误'))
    const w = await mountLogin()
    w.vm.form.username = 'admin'
    w.vm.form.password = 'wrong'
    w.vm.formRef = { validate: vi.fn().mockResolvedValue(true) } as any
    await w.vm.handleLogin()
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalledWith('密码错误')
    expect(w.vm.loading).toBe(false)
    w.unmount()
  })

  it('handleLogin 登录异常无 message 时应显示默认错误', async () => {
    mockAuthStore.login.mockRejectedValue({})
    const w = await mountLogin()
    w.vm.form.username = 'admin'
    w.vm.form.password = 'wrong'
    w.vm.formRef = { validate: vi.fn().mockResolvedValue(true) } as any
    await w.vm.handleLogin()
    await flushPromises()
    expect(mockElMessage.error).toHaveBeenCalled()
    w.unmount()
  })

  // ============ 表单和规则 ============

  it('form 应初始化为空', async () => {
    const w = await mountLogin()
    expect(w.vm.form.username).toBe('')
    expect(w.vm.form.password).toBe('')
    w.unmount()
  })

  it('rules 应包含 username 和 password 的 required 规则', async () => {
    const w = await mountLogin()
    expect(w.vm.rules.username).toBeDefined()
    expect(w.vm.rules.password).toBeDefined()
    expect((w.vm.rules.username as any[])[0].required).toBe(true)
    expect((w.vm.rules.password as any[])[0].required).toBe(true)
    w.unmount()
  })

  it('loading 状态在登录过程中应为 true', async () => {
    let resolveLogin: () => void
    mockAuthStore.login.mockReturnValueOnce(new Promise(resolve => { resolveLogin = resolve }))
    const w = await mountLogin()
    w.vm.form.username = 'admin'
    w.vm.form.password = '123456'
    w.vm.formRef = { validate: vi.fn().mockResolvedValue(true) } as any
    // 同步调用 handleLogin，validate 是 mock 立即 resolve，
    // 但 authStore.login 返回未 resolve 的 promise，所以 loading 应为 true
    const promise = w.vm.handleLogin()
    await nextTick() // 让 microtask 执行到 await authStore.login
    expect(w.vm.loading).toBe(true)
    resolveLogin!()
    await promise
    await flushPromises()
    expect(w.vm.loading).toBe(false)
    w.unmount()
  })
})
