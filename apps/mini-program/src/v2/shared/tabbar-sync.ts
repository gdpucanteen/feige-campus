import Taro from '@tarojs/taro'

/**
 * 自定义底栏（weapp）同步：激活槽位 + 重算色板。
 *
 * 为什么不能只写 `active`：底栏底色/选中色/未选中色吃的是 storage 里 `feige-ui-skin-chrome`
 * 的皮肤色板（见 custom-tab-bar/index.js 的 refreshFromConfig），而组件只在 attached 与
 * 系统深浅切换时算一次。tab 页实例在小程序里是常驻的——用户在设置页换皮肤/配色后返回 tab，
 * 底栏会停在旧色，直到小程序重启（2026-12-01 实测发现，H5 侧因监听 `feige:skin-changed`
 * 事件没有这个问题）。tab 页 onShow 时顺带 initConfig() 一次即可，读两个 storage 键，成本可忽略。
 */
type TabBarLike = {
  setData?: (data: Record<string, unknown>) => void
  initConfig?: () => void
}

export function syncTabBar(active: string): void {
  const page = Taro.getCurrentInstance()?.page as unknown as
    | { getTabBar?: () => TabBarLike | undefined }
    | undefined
  const bar = page?.getTabBar?.()
  if (!bar) return
  bar.setData?.({ active })
  bar.initConfig?.()
}
