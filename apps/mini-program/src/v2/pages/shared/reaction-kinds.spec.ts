/**
 * 表态档位设置用例：未加载返回全默认、服务端 CSV 过滤未知档位（保序）、
 * primaryKind 不在可见面板时落到首个可见档、端点失败全默认降级、会话内缓存单飞。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'

const { contentApi } = vi.hoisted(() => ({
  contentApi: { getForumSettingsClient: vi.fn() },
}))
vi.mock('../../services/api/content', () => contentApi)

import {
  DEFAULT_PUBLIC_KINDS,
  loadReactionKindSettings,
  reactionKindSettings,
  resetReactionKindSettings,
} from './reaction-kinds'

beforeEach(() => {
  vi.clearAllMocks()
  resetReactionKindSettings()
})

describe('reaction-kinds 档位设置', () => {
  it('未加载完成时返回全默认（渲染永不等待配置）', () => {
    const settings = reactionKindSettings()
    expect(settings.publicKinds).toEqual([...DEFAULT_PUBLIC_KINDS])
    expect(settings.primaryKind).toBe('LIKE')
  })

  it('服务端 CSV 过滤未知档位并保序；primaryKind 不在面板时落到首个可见档', async () => {
    contentApi.getForumSettingsClient.mockResolvedValue({
      values: { 'reaction.publicKinds': ' LIKE , NOT_A_KIND , SAD ', 'reaction.primaryKind': 'LIKE' },
    })
    const settings = await loadReactionKindSettings()
    expect(settings.publicKinds).toEqual(['LIKE', 'SAD'])
    expect(settings.primaryKind).toBe('LIKE')
    expect(reactionKindSettings()).toBe(settings)
  })

  it('primaryKind 缺失或不可见时回落首个可见档', async () => {
    contentApi.getForumSettingsClient.mockResolvedValue({
      values: { 'reaction.publicKinds': 'SAD,FUNNY', 'reaction.primaryKind': 'LIKE' },
    })
    const settings = await loadReactionKindSettings()
    expect(settings.publicKinds).toEqual(['SAD', 'FUNNY'])
    expect(settings.primaryKind).toBe('SAD')
  })

  it('端点失败按全默认降级，面板与主按钮照常工作', async () => {
    contentApi.getForumSettingsClient.mockRejectedValue(new Error('offline'))
    const settings = await loadReactionKindSettings()
    expect(settings.publicKinds).toEqual([...DEFAULT_PUBLIC_KINDS])
    expect(settings.primaryKind).toBe('LIKE')
    expect(reactionKindSettings().primaryKind).toBe('LIKE')
  })

  it('空 publicKinds（全被过滤）时回落全默认档位集', async () => {
    contentApi.getForumSettingsClient.mockResolvedValue({
      values: { 'reaction.publicKinds': 'GONE,ALSO_GONE', 'reaction.primaryKind': '' },
    })
    const settings = await loadReactionKindSettings()
    expect(settings.publicKinds).toEqual([...DEFAULT_PUBLIC_KINDS])
    expect(settings.primaryKind).toBe('LIKE')
  })

  it('端点失败不写缓存：下一次调用会重试并采用真实配置（论坛审查 2026-10-12 P3-7）', async () => {
    contentApi.getForumSettingsClient.mockRejectedValueOnce(new Error('offline'))
    await loadReactionKindSettings()
    expect(reactionKindSettings().primaryKind).toBe('LIKE') // 本次故障按默认降级，渲染不受影响

    contentApi.getForumSettingsClient.mockResolvedValue({
      values: { 'reaction.publicKinds': 'SAD,FUNNY', 'reaction.primaryKind': 'SAD' },
    })
    const retried = await loadReactionKindSettings()
    expect(contentApi.getForumSettingsClient).toHaveBeenCalledTimes(2)
    expect(retried.publicKinds).toEqual(['SAD', 'FUNNY'])
    expect(retried.primaryKind).toBe('SAD')
  })
})
