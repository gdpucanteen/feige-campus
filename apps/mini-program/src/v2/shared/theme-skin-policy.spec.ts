/**
 * 生效皮肤合成：后台默认只兜底"没选过"的用户，用户显式选择优先；
 * 强制统一才覆盖所有人，解除强制后回到用户本地偏好。这条语义错位会让后台默认形同虚设。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'

const { taro, storage } = vi.hoisted(() => {
  const store = new Map<string, unknown>()
  return {
    storage: store,
    taro: {
      getStorageSync: vi.fn((key: string) => (store.has(key) ? store.get(key) : '')),
      setStorageSync: vi.fn((key: string, value: unknown) => void store.set(key, value)),
      setNavigationBarColor: vi.fn(),
    },
  }
})
vi.mock('@tarojs/taro', () => ({ default: taro }))

async function loadTheme() {
  vi.resetModules()
  return import('./theme')
}

beforeEach(() => {
  storage.clear()
  vi.clearAllMocks()
})

describe('皮肤策略合成', () => {
  it('没选过的用户吃后台默认皮肤', async () => {
    storage.set('feige_nav_config_v1', {
      items: [],
      skinPolicy: { skin: 'sunny', policy: 'USER_CHOICE', tabBarFollowSkin: false },
    })
    const { useTheme } = await loadTheme()
    expect(useTheme().skinId.value).toBe('sunny')
    expect(useTheme().skinLocked.value).toBe(false)
  })

  it('用户选过就以后台默认不影响；强制统一才覆盖', async () => {
    storage.set('feige-ui-skin', 'mint')
    storage.set('feige_nav_config_v1', {
      items: [],
      skinPolicy: { skin: 'sunny', policy: 'USER_CHOICE', tabBarFollowSkin: false },
    })
    const { useTheme } = await loadTheme()
    const theme = useTheme()
    expect(theme.skinId.value).toBe('mint')

    theme.applySkinPolicy({ skin: 'ocean', policy: 'FORCED', tabBarFollowSkin: true })
    expect(theme.skinId.value).toBe('ocean')
    expect(theme.skinLocked.value).toBe(true)

    theme.applySkinPolicy({ skin: 'sunny', policy: 'USER_CHOICE', tabBarFollowSkin: false })
    expect(theme.skinId.value).toBe('mint')
    expect(theme.skinLocked.value).toBe(false)
  })
})
