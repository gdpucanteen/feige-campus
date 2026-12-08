import { describe, expect, it, vi, beforeEach } from 'vitest'

// 与其它纯逻辑单测同口径：把 Taro 换成空壳，避免导入期拉进 @tarojs/runtime 的
// 编译期常量（ENABLE_INNER_HTML 未定义会直接让整个 suite 起不来）。
vi.mock('@tarojs/taro', () => ({ default: {} }))

import {
  __setNavGuardDeps,
  navigateWithGuard,
  pagePathOf,
  resolveNavKind,
  STACK_LIMIT,
  TAB_PAGE_PATHS,
} from './nav-guard'

/**
 * 跳转兜底的决策口径：tab 页 > 栈深 > 普通推入。
 * 这三条分别对应真机上「点了没反应」的三种原因（见 nav-guard.ts 文件头）。
 */
describe('pagePathOf', () => {
  it('剥掉 query 与 hash', () => {
    expect(pagePathOf('/v2/pages/feed/index')).toBe('/v2/pages/feed/index')
    expect(pagePathOf('/v2/pages/feed/index?tab=hot')).toBe('/v2/pages/feed/index')
    expect(pagePathOf('/v2/pages/feed/index?tab=hot#top')).toBe('/v2/pages/feed/index')
    expect(pagePathOf('')).toBe('')
  })
})

describe('resolveNavKind', () => {
  it('tab 页一律 switchTab（navigateTo 跳 tab 页必然 fail）', () => {
    for (const path of TAB_PAGE_PATHS) {
      expect(resolveNavKind(path, 1)).toBe('switchTab')
      expect(resolveNavKind(`${path}?x=1`, 1)).toBe('switchTab')
    }
  })

  it('页面栈到 STACK_LIMIT 时改走 redirectTo', () => {
    const normal = '/v2/pages/content-detail/index?id=c-1'
    expect(resolveNavKind(normal, STACK_LIMIT - 1)).toBe('navigateTo')
    expect(resolveNavKind(normal, STACK_LIMIT)).toBe('redirectTo')
    expect(resolveNavKind(normal, 10)).toBe('redirectTo')
  })

  it('栈深优先于普通推入，但 tab 页仍然先判 tab', () => {
    expect(resolveNavKind('/v2/pages/profile/index', 10)).toBe('switchTab')
  })
})

describe('navigateWithGuard', () => {
  const navigateTo = vi.fn()
  const redirectTo = vi.fn()
  const switchTab = vi.fn()
  const onFailure = vi.fn()
  const onStackFallback = vi.fn()
  let depth = 1

  beforeEach(() => {
    navigateTo.mockReset().mockResolvedValue(undefined)
    redirectTo.mockReset().mockResolvedValue(undefined)
    switchTab.mockReset().mockResolvedValue(undefined)
    onFailure.mockReset()
    onStackFallback.mockReset()
    depth = 1
    __setNavGuardDeps({
      getCurrentPages: () => Array.from({ length: depth }, () => ({ route: 'v2/pages/feed/index' })),
      navigateTo: navigateTo as never,
      redirectTo: redirectTo as never,
      switchTab: switchTab as never,
      onFailure,
      onStackFallback,
    })
  })

  it('空 url 不发请求', async () => {
    await navigateWithGuard('')
    expect(navigateTo).not.toHaveBeenCalled()
  })

  it('tab 页走 switchTab，且丢掉 query（switchTab 不接受参数）', async () => {
    await navigateWithGuard('/v2/pages/feed/index?tab=hot')
    expect(switchTab).toHaveBeenCalledWith({ url: '/v2/pages/feed/index' })
    expect(navigateTo).not.toHaveBeenCalled()
  })

  it('栈满走 redirectTo 并记一次降级', async () => {
    depth = STACK_LIMIT
    await navigateWithGuard('/v2/pages/content-detail/index?id=c-1')
    expect(redirectTo).toHaveBeenCalledWith({ url: '/v2/pages/content-detail/index?id=c-1' })
    expect(onStackFallback).toHaveBeenCalledWith('/v2/pages/content-detail/index?id=c-1')
    expect(navigateTo).not.toHaveBeenCalled()
  })

  it('普通推入保留 query，并把 fail 收口到 onFailure', async () => {
    await navigateWithGuard('/v2/pages/content-detail/index?id=c-1')
    const options = navigateTo.mock.calls[0]![0] as { url: string; fail: (e: unknown) => void }
    expect(options.url).toBe('/v2/pages/content-detail/index?id=c-1')
    options.fail('navigateTo:fail page not found')
    expect(onFailure).toHaveBeenCalledWith('navigateTo:fail page not found', '/v2/pages/content-detail/index?id=c-1')
  })
})
