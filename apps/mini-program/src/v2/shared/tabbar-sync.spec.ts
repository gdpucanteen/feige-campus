import Taro from '@tarojs/taro'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { syncTabBar } from './tabbar-sync'

vi.mock('@tarojs/taro', () => ({
  default: { getCurrentInstance: vi.fn() },
}))

const taro = Taro as unknown as { getCurrentInstance: ReturnType<typeof vi.fn> }

describe('syncTabBar', () => {
  beforeEach(() => {
    taro.getCurrentInstance.mockReset()
  })

  it('写激活槽位并重算色板（换皮肤后底栏不是旧色）', () => {
    const setData = vi.fn()
    const initConfig = vi.fn()
    taro.getCurrentInstance.mockReturnValue({ page: { getTabBar: () => ({ setData, initConfig }) } })

    syncTabBar('home')

    expect(setData).toHaveBeenCalledWith({ active: 'home' })
    expect(initConfig).toHaveBeenCalledTimes(1)
  })

  it('底栏组件没有 initConfig 时只写激活态，不抛错', () => {
    const setData = vi.fn()
    taro.getCurrentInstance.mockReturnValue({ page: { getTabBar: () => ({ setData }) } })

    expect(() => syncTabBar('dm')).not.toThrow()
    expect(setData).toHaveBeenCalledWith({ active: 'dm' })
  })

  it('非 tab 页（拿不到 tabBar）静默返回', () => {
    taro.getCurrentInstance.mockReturnValue({ page: {} })
    expect(() => syncTabBar('profile')).not.toThrow()
  })
})
