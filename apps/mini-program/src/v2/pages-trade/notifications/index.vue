<template>
  <!-- ══════ 顶部壳（低代码可配区） start ══════ -->
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <!-- ══════ 顶部壳 end ══════ -->
  <!-- 独立通知页：仅补底部安全区；列表 UI 全部来自共享 NotificationsPanel（与消息 tab 同构） -->
  <view class="v2-notify-page">
    <!-- 顶部运营位槽 notifications-slot：未发布时为空，不改动原生标题栏/列表。 -->
    <LowcodeShell page-key="notifications-slot" />
    <!-- 独立页需要自己的标题栏：此页在 H5 属底栏目的地（chromeless，全局栏退让），
         此前进入后既无标题也无返回，错误态下看不出自己在哪一页（390 实测 y=0 贴顶）。
         底栏是唯一出口，因此不出返回箭头，只补 46px 标题栏。 -->
    <FeigeTopbar v-if="!feigeWeappRuntime" :title="t('mini.common.notificationsCenter')" :show-back="false" inset />
    <!-- ══════ 业务芯（硬编码） start ══════ -->
    <NotificationsPanel ref="panel" :layout="previewLayout ?? undefined" />
    <!-- ══════ 业务芯 end ══════ -->
    <LowcodeShell page-key="notifications-bottom-slot" />
  </view>
</template>

<script setup lang="ts">
/**
 * V2 通知中心页 = NotificationsPanel 薄壳（2026-10-08 起）。
 * 通知面板同时嵌入 消息 tab（dm-list 的「通知」页签）与本独立页（广场/我的入口进），
 * 列表逻辑全部在 panel 内；本页只保留页面级能力：
 *  - page-meta 字号缩放注入（weapp）
 *  - useReachBottom / usePullDownRefresh 转发给 panel（Taro 页面钩子只能在页面组件注册）
 * defineExpose 以 getter 透传 panel 状态、方法原样转发，保持既有用例（index.spec.ts）
 * 锁定的页面级行为契约不变。
 */
import { ref } from 'vue'
import Taro, { usePullDownRefresh, useReachBottom } from '@tarojs/taro'
import { useFontScale } from '../../shared/theme'
import { useMiniI18n } from '../../i18n'
import LowcodeShell from '../../lowcode/render/LowcodeShell.vue'
import { usePageTitle } from '../../shared/use-page-title'
import NotificationsPanel from '../../pages/shared/NotificationsPanel.vue'
import FeigeTopbar from '../../pages/shared/FeigeTopbar.vue'
import type { Notification } from '../../services/api/content'
import type { PagePhase } from '../../pages/shared/page-utils'
import { parseNotifyLayout } from '../../pages/shared/notify-layout'

// weapp 无全局 DOM：字号令牌经 page-meta page-style 注入页面根节点（H5 由 theme.ts 写 documentElement）
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()
const { t } = useMiniI18n()
usePageTitle('mini.common.notificationsCenter')

/** panel 的暴露形状（运行时经模板 ref 绑定；此处只做转发层的最小结构声明）。 */
type PanelExposed = {
  state: PagePhase
  errorText: string
  items: Notification[]
  unreadOnly: boolean
  unreadCount: number
  serverUnreadCount: number | null
  hasMore: boolean
  loadingMore: boolean
  moreError: string
  markingAll: boolean
  load: (options?: { silent?: boolean }) => Promise<void>
  loadMore: () => Promise<void>
  markRead: (item: Notification) => Promise<void>
  openNotification: (item: Notification) => void
  markAll: () => Promise<void>
  toggleUnreadOnly: () => Promise<void>
  toggleFollow: (item: Notification) => Promise<void>
  switchCategory: (category: Notification['category']) => void
  categoryLabel: (category: Notification['category']) => string
}

const panel = ref<PanelExposed | null>(null)
/** 独立页调试/预览：?notifyLayout=chips|grid|bento|dock；无值则跟随后台设置。 */
const previewLayout = parseNotifyLayout(Taro.getCurrentInstance?.()?.router?.params?.notifyLayout)

useReachBottom(() => {
  void panel.value?.loadMore()
})

usePullDownRefresh(() => {
  const task = panel.value?.load() ?? Promise.resolve()
  void task.finally(() => {
    void Taro.stopPullDownRefresh()
  })
})

defineExpose({
  get state() { return panel.value?.state },
  get errorText() { return panel.value?.errorText },
  get items() { return panel.value?.items },
  get unreadOnly() { return panel.value?.unreadOnly },
  get unreadCount() { return panel.value?.unreadCount },
  get serverUnreadCount() { return panel.value?.serverUnreadCount },
  get hasMore() { return panel.value?.hasMore },
  get loadingMore() { return panel.value?.loadingMore },
  get moreError() { return panel.value?.moreError },
  get markingAll() { return panel.value?.markingAll },
  load: (options?: { silent?: boolean }) => panel.value?.load(options) ?? Promise.resolve(),
  loadMore: () => panel.value?.loadMore() ?? Promise.resolve(),
  markRead: (item: Notification) => panel.value?.markRead(item) ?? Promise.resolve(),
  openNotification: (item: Notification) => panel.value?.openNotification(item),
  markAll: () => panel.value?.markAll() ?? Promise.resolve(),
  toggleUnreadOnly: () => panel.value?.toggleUnreadOnly() ?? Promise.resolve(),
  toggleFollow: (item: Notification) => panel.value?.toggleFollow(item) ?? Promise.resolve(),
  switchCategory: (category: Notification['category']) => panel.value?.switchCategory(category),
  categoryLabel: (category: Notification['category']) => panel.value?.categoryLabel(category) ?? category,
})
</script>

<style lang="scss">
.v2-notify-page {
  min-height: 100vh;
  min-height: 100dvh;
  background: var(--feige-bg);
  box-sizing: border-box;
  padding-bottom: env(safe-area-inset-bottom);
}
</style>
