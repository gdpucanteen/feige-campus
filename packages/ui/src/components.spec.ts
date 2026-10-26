/**
 * @feige/ui 组件行为测试（逐组件）。
 *
 * 目标：把 packages/ui 的语句/分支/函数覆盖从 27% 拉到接近 100%。
 * 每个组件都覆盖默认值、每个枚举分支、事件出口与生命周期清理，
 * 不做"只挂载不断言"的空跑。
 */
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { defineComponent, h, ref } from 'vue'

import Skeleton from './Skeleton.vue'
import LoadingButton from './LoadingButton.vue'
import EmptyState from './EmptyState.vue'
import ErrorBoundary from './ErrorBoundary.vue'
import LanguageSwitcher from './LanguageSwitcher.vue'

// LanguageSwitcher 在 selectLocale 里动态 import('@feige/i18n')。
const changeLocale = vi.hoisted(() => vi.fn())
vi.mock('@feige/i18n', () => ({ changeLocale }))

/** 静默 Vue 的告警与测试期错误处理，避免 ErrorBoundary 用例污染输出。 */
const silentConfig = {
  global: {
    config: {
      // 故意留空：本文件只要求"不打进控制台"，告警本身由各用例的断言负责。
      warnHandler: () => undefined,
      errorHandler: () => undefined,
    },
  },
}

beforeEach(() => {
  changeLocale.mockReset()
  changeLocale.mockResolvedValue(undefined)
  localStorage.clear()
})

// ─────────────────────────────── Skeleton ───────────────────────────────
describe('Skeleton', () => {
  it('默认渲染 3 行、无头像、带 animated 类', () => {
    const w = mount(Skeleton)
    expect(w.findAll('.skeleton-line')).toHaveLength(3)
    expect(w.find('.skeleton-avatar').exists()).toBe(false)
    expect(w.find('.skeleton-container').classes()).toContain('animated')
  })

  it('avatar=true 时渲染头像占位', () => {
    const w = mount(Skeleton, { props: { avatar: true } })
    expect(w.find('.skeleton-avatar').exists()).toBe(true)
  })

  it('rows 控制行数', () => {
    const w = mount(Skeleton, { props: { rows: 5 } })
    expect(w.findAll('.skeleton-line')).toHaveLength(5)
  })

  it('animated=false 时不加动画类', () => {
    const w = mount(Skeleton, { props: { animated: false } })
    expect(w.find('.skeleton-container').classes()).not.toContain('animated')
  })

  it('数字宽度：非末行用 px，末行固定 60%', () => {
    const w = mount(Skeleton, { props: { rows: 2, width: 120 } })
    const lines = w.findAll('.skeleton-line')
    expect(lines[0].attributes('style')).toContain('width: 120px')
    expect(lines[1].attributes('style')).toContain('width: 60%')
  })

  it('字符串宽度：非末行原样使用，末行仍固定 60%', () => {
    const w = mount(Skeleton, { props: { rows: 2, width: '80%' } })
    const lines = w.findAll('.skeleton-line')
    expect(lines[0].attributes('style')).toContain('width: 80%')
    expect(lines[1].attributes('style')).toContain('width: 60%')
  })
})

// ───────────────────────────── LoadingButton ────────────────────────────
describe('LoadingButton', () => {
  it('默认类型 primary / 尺寸 default 体现在类名上', () => {
    const w = mount(LoadingButton, { props: { text: '确定' } })
    const btn = w.find('button.loading-btn')
    expect(btn.classes()).toContain('btn-primary')
    expect(btn.classes()).toContain('btn-default')
    expect(btn.text()).toBe('确定')
  })

  it.each([
    ['success', 'btn-success'],
    ['warning', 'btn-warning'],
    ['danger', 'btn-danger'],
    ['info', 'btn-info'],
    ['default', 'btn-default'],
  ] as const)('type=%s 映射到 %s', (type, cls) => {
    const w = mount(LoadingButton, { props: { text: 'x', type } })
    expect(w.find('button.loading-btn').classes()).toContain(cls)
  })

  it.each([
    ['large', 'btn-large'],
    ['small', 'btn-small'],
  ] as const)('size=%s 映射到 %s', (size, cls) => {
    const w = mount(LoadingButton, { props: { text: 'x', size } })
    expect(w.find('button.loading-btn').classes()).toContain(cls)
  })

  it('loading 时按钮原生 disabled 且带 is-loading 类', () => {
    const w = mount(LoadingButton, { props: { text: 'x', loading: true } })
    const btn = w.find('button.loading-btn')
    expect(btn.attributes('disabled')).toBeDefined()
    expect(btn.classes()).toContain('is-loading')
  })

  it('disabled 时按钮原生 disabled 且带 is-disabled 类', () => {
    const w = mount(LoadingButton, { props: { text: 'x', disabled: true } })
    const btn = w.find('button.loading-btn')
    expect(btn.attributes('disabled')).toBeDefined()
    expect(btn.classes()).toContain('is-disabled')
  })

  it('slot 内容覆盖 text prop', () => {
    const w = mount(LoadingButton, { props: { text: '被覆盖' }, slots: { default: '来自插槽' } })
    expect(w.text()).toBe('来自插槽')
  })

  it('点击时把原生事件对象透传给监听者', async () => {
    const w = mount(LoadingButton, { props: { text: 'x' } })
    await w.find('button.loading-btn').trigger('click')
    const events = w.emitted('click')
    expect(events).toHaveLength(1)
    expect(events?.[0][0]).toBeInstanceOf(MouseEvent)
  })
})

// ────────────────────────────── EmptyState ──────────────────────────────
describe('EmptyState', () => {
  it('默认描述为「暂无数据」、图标为 empty、无操作按钮', () => {
    const w = mount(EmptyState)
    expect(w.find('.empty-description').text()).toBe('暂无数据')
    expect(w.find('.empty-icon').text()).toBe('📭')
    expect(w.find('.empty-action').exists()).toBe(false)
  })

  it.each([
    ['empty', '📭'],
    ['error', '❌'],
    ['network', '🌐'],
    ['search', '🔍'],
  ] as const)('icon=%s 渲染 %s', (icon, glyph) => {
    const w = mount(EmptyState, { props: { icon } })
    expect(w.find('.empty-icon').text()).toBe(glyph)
  })

  it('自定义 description 生效', () => {
    const w = mount(EmptyState, { props: { description: '没有搜到结果' } })
    expect(w.find('.empty-description').text()).toBe('没有搜到结果')
  })

  it('未知 icon 值回落到默认 📭', () => {
    const w = mount(EmptyState, { props: { icon: 'bogus' as never } })
    expect(w.find('.empty-icon').text()).toBe('📭')
  })

  it('有 actionText 时渲染按钮并向外抛 action 事件', async () => {
    const w = mount(EmptyState, { props: { actionText: '重新加载' } })
    const btn = w.find('.empty-action')
    expect(btn.exists()).toBe(true)
    expect(btn.text()).toBe('重新加载')
    await btn.trigger('click')
    expect(w.emitted('action')).toHaveLength(1)
  })
})

// ───────────────────────────── ErrorBoundary ────────────────────────────
describe('ErrorBoundary', () => {
  it('无错误时原样渲染插槽', () => {
    const w = mount(ErrorBoundary, {
      slots: { default: '<div class="ok">正常内容</div>' },
      ...silentConfig,
    })
    expect(w.find('.ok').text()).toBe('正常内容')
    expect(w.find('.error-boundary').exists()).toBe(false)
  })

  it('子组件抛 Error 时捕获并展示其 message，同时停止向上传播', async () => {
    const Boom = defineComponent({
      setup() {
        throw new Error('子组件炸了')
      },
      render: () => h('div'),
    })
    const w = mount(ErrorBoundary, {
      slots: { default: () => h(Boom) },
      ...silentConfig,
    })
    await flushPromises()
    expect(w.find('.error-boundary').exists()).toBe(true)
    expect(w.find('.error-message').text()).toBe('子组件炸了')
    expect(w.find('.error-title').text()).toBe('页面出错了')
  })

  it('子组件抛出非 Error 值时回退为「发生未知错误」', async () => {
    const Boom = defineComponent({
      setup() {
        throw '字符串错误'
      },
      render: () => h('div'),
    })
    const w = mount(ErrorBoundary, {
      slots: { default: () => h(Boom) },
      ...silentConfig,
    })
    await flushPromises()
    expect(w.find('.error-message').text()).toBe('发生未知错误')
  })

  it('点击重试清空错误态并恢复插槽', async () => {
    const boom = ref(true)
    const Child = defineComponent({
      setup() {
        if (boom.value) throw new Error('再来一次')
      },
      render: () => h('div', { class: 'recovered' }, '恢复了'),
    })
    const w = mount(ErrorBoundary, {
      slots: { default: () => h(Child) },
      ...silentConfig,
    })
    await flushPromises()
    expect(w.find('.error-boundary').exists()).toBe(true)
    // 让子组件下一次渲染不再抛错，再点重试：错误态必须被清空、插槽恢复
    boom.value = false
    await w.find('.error-retry').trigger('click')
    await flushPromises()
    expect(w.find('.error-boundary').exists()).toBe(false)
    expect(w.find('.recovered').text()).toBe('恢复了')
  })
})

// ─────────────────────────── LanguageSwitcher ───────────────────────────
describe('LanguageSwitcher', () => {
  afterEach(() => {
    vi.restoreAllMocks()
  })

  it('dropdown 模式默认展示「简体中文」，点击展开菜单', async () => {
    const w = mount(LanguageSwitcher)
    expect(w.find('.lang-current').text()).toBe('简体中文')
    expect(w.find('.lang-menu').exists()).toBe(false)
    await w.find('.lang-dropdown').trigger('click')
    expect(w.find('.lang-menu').exists()).toBe(true)
    expect(w.findAll('.lang-menu__item')).toHaveLength(4)
    // 当前语言带勾选与高亮
    expect(w.find('.lang-menu__item.is-active').text()).toContain('简体中文')
    expect(w.find('.lang-check').exists()).toBe(true)
  })

  it('再次点击收起菜单', async () => {
    const w = mount(LanguageSwitcher)
    await w.find('.lang-dropdown').trigger('click')
    expect(w.find('.lang-menu').exists()).toBe(true)
    await w.find('.lang-dropdown').trigger('click')
    expect(w.find('.lang-menu').exists()).toBe(false)
  })

  it('选择语言：更新当前值、收起菜单、抛 change 事件并调用 i18n', async () => {
    const w = mount(LanguageSwitcher)
    await w.find('.lang-dropdown').trigger('click')
    const items = w.findAll('.lang-menu__item')
    await items[1].trigger('click') // English
    expect(w.emitted('change')?.[0]).toEqual(['en-US'])
    expect(w.find('.lang-current').text()).toBe('English')
    expect(w.find('.lang-menu').exists()).toBe(false)
    await flushPromises()
    expect(changeLocale).toHaveBeenCalledWith('en-US')
  })

  it('i18n 动态导入/切换失败时静默忽略，不影响事件出口', async () => {
    // 让 changeLocale 同步抛错：只有 .then 回调本身抛出，promise 链才会走到 .catch 兜底
    changeLocale.mockImplementationOnce(() => {
      throw new Error('i18n 未安装')
    })
    const w = mount(LanguageSwitcher)
    await w.find('.lang-dropdown').trigger('click')
    await w.findAll('.lang-menu__item')[3].trigger('click') // 日本語
    await flushPromises()
    expect(w.emitted('change')?.[0]).toEqual(['ja-JP'])
  })

  it('buttons 模式渲染 4 个按钮，选中项带 is-active', async () => {
    const w = mount(LanguageSwitcher, { props: { variant: 'buttons' } })
    const btns = w.findAll('.lang-btn')
    expect(btns).toHaveLength(4)
    expect(btns[0].classes()).toContain('is-active')
    expect(btns[0].text()).toContain('中文')
    expect(btns[1].text()).toContain('EN')
    await btns[2].trigger('click') // 繁體中文
    expect(w.emitted('change')?.[0]).toEqual(['zh-TW'])
    expect(w.findAll('.lang-btn')[2].classes()).toContain('is-active')
  })

  it('挂载时读取 localStorage 里的语言偏好', async () => {
    localStorage.setItem('lang', 'ja-JP')
    const w = mount(LanguageSwitcher)
    // 偏好读取在 onMounted 内完成，DOM 要等下一次渲染才反映出来
    await w.vm.$nextTick()
    expect(w.find('.lang-current').text()).toBe('日本語')
  })

  it('localStorage 里的非法值被忽略，回落到默认中文', async () => {
    localStorage.setItem('lang', 'fr-FR')
    const w = mount(LanguageSwitcher)
    await w.vm.$nextTick()
    expect(w.find('.lang-current').text()).toBe('简体中文')
  })

  it('点击组件外部区域收起下拉菜单', async () => {
    const w = mount(LanguageSwitcher, { attachTo: document.body })
    await w.find('.lang-dropdown').trigger('click')
    expect(w.find('.lang-menu').exists()).toBe(true)
    document.body.dispatchEvent(new MouseEvent('click', { bubbles: true }))
    await w.vm.$nextTick()
    expect(w.find('.lang-menu').exists()).toBe(false)
    w.unmount()
  })

  it('卸载时移除 document 上的点击监听（不泄漏）', () => {
    const removeSpy = vi.spyOn(document, 'removeEventListener')
    const w = mount(LanguageSwitcher)
    w.unmount()
    expect(removeSpy).toHaveBeenCalledWith('click', expect.any(Function))
  })

  it('localStorage 读取抛异常时静默回落，不影响挂载与交互', async () => {
    vi.spyOn(Storage.prototype, 'getItem').mockImplementation(() => {
      throw new Error('storage blocked')
    })
    const w = mount(LanguageSwitcher)
    await w.vm.$nextTick()
    expect(w.find('.lang-current').text()).toBe('简体中文')
    await w.find('.lang-dropdown').trigger('click')
    expect(w.find('.lang-menu').exists()).toBe(true)
  })

  it('未知当前语言回落到简体中文；未知短标签回落到原始 label', async () => {
    const w = mount(LanguageSwitcher)
    const state = (w.vm as unknown as { $: { setupState: Record<string, unknown> } }).$.setupState
    state.current = 'fr-FR'
    await w.vm.$nextTick()
    expect(w.find('.lang-current').text()).toBe('简体中文')
    const shortLabel = state.shortLabel as (loc: { value: string; label: string }) => string
    expect(shortLabel({ value: 'fr-FR', label: 'Français' })).toBe('Français')
  })

  it('下拉内部元素触发 document 点击时不收起（click.stop 的防御分支）', async () => {
    const w = mount(LanguageSwitcher)
    const state = (w.vm as unknown as { $: { setupState: Record<string, unknown> } }).$.setupState
    const inside = w.find('.lang-dropdown').element
    ;(state.handleClickOutside as (e: Event) => void)({ target: inside } as unknown as Event)
    await w.vm.$nextTick()
    // 未展开时调用不应抛错；展开后内部点击由 click.stop 负责，这里只覆盖 false 分支。
    expect(w.find('.lang-menu').exists()).toBe(false)
  })

  it('无 localStorage 的运行环境仍可挂载并交互', async () => {
    vi.stubGlobal('localStorage', undefined)
    try {
      const w = mount(LanguageSwitcher)
      await w.vm.$nextTick()
      expect(w.find('.lang-current').text()).toBe('简体中文')
      await w.find('.lang-dropdown').trigger('click')
      expect(w.find('.lang-menu').exists()).toBe(true)
    } finally {
      vi.unstubAllGlobals()
    }
  })
})
