/**
 * 通知中心类目入口版式（2026-11-22）。
 *
 * 覆盖：服务端 0~3 档映射、未知值/拉取失败回退默认宫格、查询串预览值白名单。
 * 版式只影响展示，拉不到配置不能把用户永久打回旧横滚。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'
import {
  DEFAULT_NOTIFY_LAYOUT,
  loadNotifyLayout,
  notifyLayout,
  parseNotifyLayout,
  resetNotifyLayout,
} from './notify-layout'

const { getForumSettingsClient } = vi.hoisted(() => ({ getForumSettingsClient: vi.fn() }))
vi.mock('../../services/api/content', () => ({ getForumSettingsClient }))

beforeEach(() => {
  resetNotifyLayout()
  vi.clearAllMocks()
})

describe('通知中心版式设置', () => {
  it('未加载时同步读取为默认宫格', () => {
    expect(notifyLayout()).toBe(DEFAULT_NOTIFY_LAYOUT)
    expect(DEFAULT_NOTIFY_LAYOUT).toBe('grid')
  })

  it.each([
    [0, 'chips'],
    [1, 'grid'],
    [2, 'bento'],
    [3, 'dock'],
  ])('服务端档位 %i → %s', async (mode, expected) => {
    getForumSettingsClient.mockResolvedValue({ values: { 'notifications.layoutMode': mode } })
    expect(await loadNotifyLayout()).toBe(expected)
    expect(notifyLayout()).toBe(expected)
    // 命中缓存后不再重复请求
    await loadNotifyLayout()
    expect(getForumSettingsClient).toHaveBeenCalledTimes(1)
  })

  it('未知档位回退默认宫格', async () => {
    getForumSettingsClient.mockResolvedValue({ values: { 'notifications.layoutMode': 9 } })
    expect(await loadNotifyLayout()).toBe('grid')
  })

  it('拉取失败只对本次降级，不写缓存，下一次会重试', async () => {
    getForumSettingsClient.mockRejectedValueOnce(new Error('network down'))
    expect(await loadNotifyLayout()).toBe('grid')
    expect(notifyLayout()).toBe('grid')
    getForumSettingsClient.mockResolvedValueOnce({ values: { 'notifications.layoutMode': 2 } })
    expect(await loadNotifyLayout()).toBe('bento')
    expect(getForumSettingsClient).toHaveBeenCalledTimes(2)
  })

  it('查询串只接受合法版式，非法值交回服务端设置', () => {
    expect(parseNotifyLayout('bento')).toBe('bento')
    expect(parseNotifyLayout(' chips ')).toBe('chips')
    expect(parseNotifyLayout('card')).toBeNull()
    expect(parseNotifyLayout(undefined)).toBeNull()
  })
})
