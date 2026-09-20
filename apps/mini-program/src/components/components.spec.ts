/**
 * 组件挂载测试 — 覆盖多个简单组件
 * Skeleton, EmptyState, ErrorState, ShareButton, Transition, PullRefresh, ToastContainer,
 * CustomNavBar, OnboardingOverlay, PrivacyPopup
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount } from '@vue/test-utils'

// ============ Mock Taro ============
const mockTaro = {
  getSystemInfoSync: vi.fn(() => ({
    statusBarHeight: 44,
    theme: 'light',
  })),
  navigateBack: vi.fn(),
  getStorageSync: vi.fn(() => ''),
  setStorageSync: vi.fn(),
  removeStorageSync: vi.fn(),
  vibrateShort: vi.fn(),
  showToast: vi.fn(),
  navigateTo: vi.fn(),
  eventCenter: { on: vi.fn(), trigger: vi.fn() },
}
vi.mock('@tarojs/taro', () => ({ default: mockTaro }))

// ============ Mock vue-i18n ============
const mockT = vi.fn((key: string) => key)
vi.mock('vue-i18n', () => ({
  useI18n: () => ({ t: mockT }),
}))

// ============ Mock composables ============
vi.mock('@/composables/useAnimation', () => ({
  useAnimation: () => ({
    state: { value: 'idle' },
    isVisible: { value: false },
    enter: vi.fn(),
    leave: vi.fn(),
  }),
}))

vi.mock('@/composables/useToast', () => ({
  useToast: () => ({
    toasts: { value: [] },
    typeIcons: { success: '✓', error: '✗', warning: '⚠', info: 'ℹ' },
    typeColors: { success: '#52c41a', error: '#ff4d4f', warning: '#faad14', info: '#1890ff' },
    remove: vi.fn(),
  }),
}))

vi.mock('@/composables/useFormValidation', () => ({
  useFormValidation: () => ({
    errors: { value: {} },
    validating: { value: false },
    validate: vi.fn(() => true),
  }),
}))

// ============ Stub for Taro native components ============
const stubComponents = {
  'scroll-view': { template: '<div class="scroll-view"><slot /></div>' },
}

// ============ Tests ============

describe('Skeleton 组件', () => {
  beforeEach(() => { vi.clearAllMocks() })

  it('loading=true 时应渲染骨架屏', async () => {
    const Skeleton = (await import('./Skeleton.vue')).default
    const wrapper = mount(Skeleton, {
      props: { loading: true, type: 'default', count: 3 },
      global: { stubs: stubComponents },
    })
    expect(wrapper.find('.skeleton').exists()).toBe(true)
    expect(wrapper.findAll('.skeleton__line')).toHaveLength(3)
  })

  it('loading=false 时不应渲染', async () => {
    const Skeleton = (await import('./Skeleton.vue')).default
    const wrapper = mount(Skeleton, {
      props: { loading: false },
      global: { stubs: stubComponents },
    })
    expect(wrapper.find('.skeleton').exists()).toBe(false)
  })

  it('type=post-list 应渲染帖子卡片骨架', async () => {
    const Skeleton = (await import('./Skeleton.vue')).default
    const wrapper = mount(Skeleton, {
      props: { loading: true, type: 'post-list', count: 2 },
      global: { stubs: stubComponents },
    })
    expect(wrapper.findAll('.skeleton__card')).toHaveLength(2)
    expect(wrapper.find('.skeleton__line--avatar').exists()).toBe(true)
  })

  it('type=user-list 应渲染用户列表骨架（头像 + 两行文本）', async () => {
    const Skeleton = (await import('./Skeleton.vue')).default
    const wrapper = mount(Skeleton, {
      props: { loading: true, type: 'user-list', count: 4 },
      global: { stubs: stubComponents },
    })
    expect(wrapper.findAll('.skeleton__user-card')).toHaveLength(4)
    expect(wrapper.find('.skeleton__line--name').exists()).toBe(true)
    expect(wrapper.find('.skeleton__line--intro').exists()).toBe(true)
  })
})

describe('ErrorState 组件', () => {
  beforeEach(() => { vi.clearAllMocks() })

  it('应渲染默认错误态与默认重试按钮', async () => {
    const ErrorState = (await import('./ErrorState.vue')).default
    const wrapper = mount(ErrorState, {
      global: { stubs: stubComponents },
    })
    expect(wrapper.find('.error-state').exists()).toBe(true)
    expect(wrapper.find('.error-state__medallion .fi-alert').exists()).toBe(true)
    expect(wrapper.find('.error-state__retry').exists()).toBe(true)
    expect(wrapper.find('.error-state__retry-text').text()).toBe('重试')
  })

  it('应显示自定义错误文案、提示与重试文案', async () => {
    const ErrorState = (await import('./ErrorState.vue')).default
    const wrapper = mount(ErrorState, {
      props: { text: '通知加载失败', hint: '请检查网络', retryText: '重新加载' },
      global: { stubs: stubComponents },
    })
    expect(wrapper.find('.error-state__text').text()).toBe('通知加载失败')
    expect(wrapper.find('.error-state__hint').text()).toBe('请检查网络')
    expect(wrapper.find('.error-state__retry-text').text()).toBe('重新加载')
  })

  it('点击重试按钮应触发 retry 事件', async () => {
    const ErrorState = (await import('./ErrorState.vue')).default
    const wrapper = mount(ErrorState, {
      global: { stubs: stubComponents },
    })
    await wrapper.find('.error-state__retry').trigger('tap')
    expect(wrapper.emitted('retry')).toBeTruthy()
  })

  it('size=small 应添加 small 样式', async () => {
    const ErrorState = (await import('./ErrorState.vue')).default
    const wrapper = mount(ErrorState, {
      props: { size: 'small' },
      global: { stubs: stubComponents },
    })
    expect(wrapper.find('.error-state--small').exists()).toBe(true)
  })
})

describe('EmptyState 组件', () => {
  beforeEach(() => { vi.clearAllMocks() })

  it('应渲染默认空状态', async () => {
    const EmptyState = (await import('./EmptyState.vue')).default
    const wrapper = mount(EmptyState, {
      global: { stubs: stubComponents },
    })
    expect(wrapper.find('.empty-state').exists()).toBe(true)
    expect(wrapper.find('.empty-state__medallion .fi-inbox').exists()).toBe(true)
  })

  it('type=post 应显示发帖矢量图标', async () => {
    const EmptyState = (await import('./EmptyState.vue')).default
    const wrapper = mount(EmptyState, {
      props: { type: 'post' },
      global: { stubs: stubComponents },
    })
    expect(wrapper.find('.empty-state__medallion .fi-pen').exists()).toBe(true)
  })

  it('应显示自定义文本和提示', async () => {
    const EmptyState = (await import('./EmptyState.vue')).default
    const wrapper = mount(EmptyState, {
      props: { text: '没有帖子', hint: '试试刷新看看', icon: '🔍' },
      global: { stubs: stubComponents },
    })
    expect(wrapper.find('.empty-state__text').text()).toBe('没有帖子')
    expect(wrapper.find('.empty-state__hint').text()).toBe('试试刷新看看')
    expect(wrapper.find('.empty-state__icon').text()).toBe('🔍')
  })

  it('actionText 存在时应显示操作按钮并触发 action 事件', async () => {
    const EmptyState = (await import('./EmptyState.vue')).default
    const wrapper = mount(EmptyState, {
      props: { actionText: '刷新' },
      global: { stubs: stubComponents },
    })
    expect(wrapper.find('.empty-state__action').exists()).toBe(true)
    await wrapper.find('.empty-state__action').trigger('tap')
    expect(wrapper.emitted('action')).toBeTruthy()
  })

  it('size=small 应添加 small 样式', async () => {
    const EmptyState = (await import('./EmptyState.vue')).default
    const wrapper = mount(EmptyState, {
      props: { size: 'small' },
      global: { stubs: stubComponents },
    })
    expect(wrapper.find('.empty-state--small').exists()).toBe(true)
  })
})

describe('ShareButton 组件', () => {
  beforeEach(() => { vi.clearAllMocks() })

  it('默认类型应渲染按钮带文字', async () => {
    const ShareButton = (await import('./ShareButton.vue')).default
    const wrapper = mount(ShareButton, {
      global: { stubs: stubComponents },
    })
    expect(wrapper.find('.share-btn--default').exists()).toBe(true)
    expect(wrapper.find('.share-btn__text').text()).toBe('分享')
  })

  it('type=icon 应仅渲染图标', async () => {
    const ShareButton = (await import('./ShareButton.vue')).default
    const wrapper = mount(ShareButton, {
      props: { type: 'icon' },
      global: { stubs: stubComponents },
    })
    expect(wrapper.find('.share-btn--icon').exists()).toBe(true)
    expect(wrapper.find('.share-btn__text').exists()).toBe(false)
  })

  it('type=card 应渲染卡片式', async () => {
    const ShareButton = (await import('./ShareButton.vue')).default
    const wrapper = mount(ShareButton, {
      props: { type: 'card', title: '分享标题' },
      global: { stubs: stubComponents },
    })
    expect(wrapper.find('.share-btn--card').exists()).toBe(true)
    expect(wrapper.find('.share-btn__card-title').text()).toBe('分享标题')
  })

  it('disabled 应设置 disabled 属性', async () => {
    const ShareButton = (await import('./ShareButton.vue')).default
    const wrapper = mount(ShareButton, {
      props: { disabled: true },
      global: { stubs: stubComponents },
    })
    expect(wrapper.find('button').attributes('disabled')).toBeDefined()
  })
})

describe('ToastContainer 组件', () => {
  beforeEach(() => { vi.clearAllMocks() })

  it('应渲染 toast 容器（空状态）', async () => {
    const ToastContainer = (await import('./ToastContainer/index.vue')).default
    const wrapper = mount(ToastContainer, {
      global: { stubs: stubComponents },
    })
    expect(wrapper.find('.toast-container').exists()).toBe(true)
  })
})

describe('CustomNavBar 组件', () => {
  beforeEach(() => { vi.clearAllMocks() })

  it('应渲染导航栏标题', async () => {
    const CustomNavBar = (await import('./CustomNavBar.vue')).default
    const wrapper = mount(CustomNavBar, {
      props: { title: '首页' },
      global: { stubs: stubComponents },
    })
    expect(wrapper.find('.custom-navbar').exists()).toBe(true)
    expect(wrapper.find('.custom-navbar__title').text()).toBe('首页')
  })

  it('showBack=true 应显示返回按钮', async () => {
    const CustomNavBar = (await import('./CustomNavBar.vue')).default
    const wrapper = mount(CustomNavBar, {
      props: { title: '页面', showBack: true },
      global: { stubs: stubComponents },
    })
    expect(wrapper.find('.custom-navbar__back').exists()).toBe(true)
    await wrapper.find('.custom-navbar__back').trigger('tap')
    expect(mockTaro.navigateBack).toHaveBeenCalledWith({ delta: 1 })
  })

  it('transparent=true 应添加透明样式', async () => {
    const CustomNavBar = (await import('./CustomNavBar.vue')).default
    const wrapper = mount(CustomNavBar, {
      props: { title: '透明', transparent: true },
      global: { stubs: stubComponents },
    })
    expect(wrapper.find('.custom-navbar--transparent').exists()).toBe(true)
  })

  it('暗色样式经由全局 token 生效，组件不再维护独立 dark 分支', async () => {
    // UI 升级 2026-09: 暗色改为 :root/.theme-dark CSS 变量通道自动适配
    // （同时修复了旧实现不响应手动暗色切换的问题），组件移除 isDark/--dark 分支
    mockTaro.getSystemInfoSync.mockReturnValue({ statusBarHeight: 44, theme: 'dark' })
    const CustomNavBar = (await import('./CustomNavBar.vue')).default
    const wrapper = mount(CustomNavBar, {
      props: { title: '暗色' },
      global: { stubs: stubComponents },
    })
    const classes = wrapper.find('.custom-navbar').classes()
    expect(classes).not.toContain('custom-navbar--dark')
    expect(classes).toContain('custom-navbar')
    // 恢复默认
    mockTaro.getSystemInfoSync.mockReturnValue({ statusBarHeight: 44, theme: 'light' })
  })
})

describe('OnboardingOverlay 组件', () => {
  beforeEach(() => { vi.clearAllMocks() })

  it('forceShow=true 应显示引导', async () => {
    const OnboardingOverlay = (await import('./OnboardingOverlay.vue')).default
    const wrapper = mount(OnboardingOverlay, {
      props: { forceShow: true },
      global: { stubs: stubComponents },
    })
    expect(wrapper.find('.onboarding').exists()).toBe(true)
  })

  it('点击跳过应隐藏并触发 skip 事件', async () => {
    const OnboardingOverlay = (await import('./OnboardingOverlay.vue')).default
    const wrapper = mount(OnboardingOverlay, {
      props: { forceShow: true },
      global: { stubs: stubComponents },
    })
    await wrapper.find('.onboarding__skip').trigger('tap')
    expect(wrapper.find('.onboarding').exists()).toBe(false)
    expect(wrapper.emitted('skip')).toBeTruthy()
    expect(mockTaro.setStorageSync).toHaveBeenCalled()
  })

  it('点击下一步应递增步骤', async () => {
    const OnboardingOverlay = (await import('./OnboardingOverlay.vue')).default
    const wrapper = mount(OnboardingOverlay, {
      props: { forceShow: true },
      global: { stubs: stubComponents },
    })
    expect(wrapper.find('.onboarding__next').exists()).toBe(true)
    await wrapper.find('.onboarding__next').trigger('tap')
    expect(mockTaro.vibrateShort).toHaveBeenCalledWith({ type: 'light' })
  })

  it('最后一步应显示开始体验按钮', async () => {
    const OnboardingOverlay = (await import('./OnboardingOverlay.vue')).default
    const wrapper = mount(OnboardingOverlay, {
      props: { forceShow: true },
      global: { stubs: stubComponents },
    })
    // 点击下一步4次到达最后一步
    for (let i = 0; i < 4; i++) {
      await wrapper.find('.onboarding__next').trigger('tap')
    }
    expect(wrapper.find('.onboarding__start').exists()).toBe(true)
    await wrapper.find('.onboarding__start').trigger('tap')
    expect(wrapper.find('.onboarding').exists()).toBe(false)
    expect(wrapper.emitted('finish')).toBeTruthy()
  })
})

describe('PrivacyPopup 组件', () => {
  beforeEach(() => { vi.clearAllMocks() })

  it('visible=true 应显示隐私弹窗', async () => {
    const PrivacyPopup = (await import('./PrivacyPopup.vue')).default
    const wrapper = mount(PrivacyPopup, {
      props: { visible: true },
      global: { stubs: stubComponents },
    })
    expect(wrapper.find('.privacy-overlay').exists()).toBe(true)
  })

  it('visible=false 不应显示', async () => {
    const PrivacyPopup = (await import('./PrivacyPopup.vue')).default
    const wrapper = mount(PrivacyPopup, {
      props: { visible: false },
      global: { stubs: stubComponents },
    })
    expect(wrapper.find('.privacy-overlay').exists()).toBe(false)
  })

  it('点击同意应触发 agree 事件', async () => {
    const PrivacyPopup = (await import('./PrivacyPopup.vue')).default
    const wrapper = mount(PrivacyPopup, {
      props: { visible: true },
      global: { stubs: stubComponents },
    })
    await wrapper.find('.privacy-modal__btn--agree').trigger('tap')
    expect(wrapper.emitted('agree')).toBeTruthy()
  })

  it('点击拒绝应触发 refuse 事件', async () => {
    const PrivacyPopup = (await import('./PrivacyPopup.vue')).default
    const wrapper = mount(PrivacyPopup, {
      props: { visible: true },
      global: { stubs: stubComponents },
    })
    await wrapper.find('.privacy-modal__btn--refuse').trigger('tap')
    expect(wrapper.emitted('refuse')).toBeTruthy()
  })
})
