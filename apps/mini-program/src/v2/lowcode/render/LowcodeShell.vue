<!--
  低代码"分区壳"容器（feed 模式的通用版）
  ─────────────────────────────────────────────────────────────
  用法：把页面里天然分层的壳（顶栏/运营位/底部条）包进来，业务芯保持硬编码。

    <LowcodeShell page-key="publish-shell">
      <view class="v2-publish__topbar">…硬编码默认实现…</view>
    </LowcodeShell>

  行为契约：
  - 编辑侧为该 pageKey 发布了区块且通过校验 → 渲染低代码区块，默认实现不渲染；
  - 未发布 / 拉取失败 / 校验未过 → 渲染默认插槽，页面与接线前逐像素一致，绝不白屏；
  - LowcodeNode（32 个块组件）走 defineAsyncComponent：只有真要渲染低代码时才下载，
    首屏不因接线多付体积。
-->
<template>
  <view v-if="active" class="feige-lowcode-shell" :data-page-key="pageKey" :style="shellStyle">
    <view
      v-for="region in regions"
      :key="region.id"
      class="feige-lowcode-shell__region"
      :style="regionStyle(region.layout)"
    >
      <lowcode-node
        v-for="bound in region.nodes"
        :key="bound.node.id"
        :node="bound.node"
        :theme="theme"
        :resolve-asset="resolveAsset"
        @action="onAction"
        @render-issue="onRenderIssue"
        @form-field="onFormField"
        @load-more="onLoadMore"
        @navigate="onNavigate"
      />
    </view>
  </view>
  <slot v-else />
</template>

<script setup lang="ts">
import { computed, defineAsyncComponent, onMounted, provide } from 'vue'
import Taro from '@tarojs/taro'
import { regionStyle } from './region-style'
import { pageSurfaceStyle } from './theme'
import { taroActionPlatform, taroDataSourceTransport, taroRuntimeTransport } from './transports'
import { LOWCODE_PENDING_ACTIONS_KEY } from './pending-actions'
import { useLowcodePage } from './use-lowcode-page'
import { resolveLowcodeAsset } from '../../services/api/lowcode'
import { isNativeBypass } from '../native-bypass'
import { useMiniI18n } from '../../i18n'
import { confirmAction } from './confirm-action'
import { reportRenderError } from '../../shared/error-reporter'

const props = defineProps<{ pageKey: string }>()

const LowcodeNode = defineAsyncComponent(() => import('./LowcodeNode.vue'))
const { t } = useMiniI18n()
const platform = taroActionPlatform()

const page = useLowcodePage(props.pageKey, {
  transport: taroRuntimeTransport(),
  dataTransport: taroDataSourceTransport(),
  platform,
  onRenderIssue: (issue, context) => reportRenderError(context.pageKey, context.releaseId, issue),
})
const regions = page.regions
const theme = page.theme
/**
 * 原生页里的壳必须自己取一次数。
 *
 * 2026-11-29 实测：feed/topics/收藏/通知/会员/反馈/跑腿订单 7 个原生页底部槽
 * 发布后 runtime 一次都没请求、壳体停在空态——LowcodeShell 之前只在整页宿主
 * `pages/lowcode/index.vue` 里被 useDidShow 驱动，嵌在原生页的这个组件自己没有
 * 任何取数入口。这里在挂载时拉当前线上版本；未发布/失败仍走默认插槽，不白屏。
 * 不用 useDidShow：原生页本身已注册页面生命周期，壳再注册会打乱页面钩子的顺序。
 */
onMounted(() => {
  void page.refresh()
})
// 进行中动作集合（settings-save 等）注入给递归节点，按钮层用 loading/aria-busy 反馈；
// 不逐层 prop 透传，否则每次新增容器都要记得补一个参数，漏传即“点了没反应”。
provide(LOWCODE_PENDING_ACTIONS_KEY, page.pendingActionIds)
/**
 * 页面底色优先级：运营手填 pageBackground > 主题 background。
 * 主题变量（卡片/输入/正文）始终落下；手填底色只覆盖根背景，不改变主题语义。
 */
const shellStyle = computed(() => pageSurfaceStyle(
  theme.value,
  page.page.value?.pageMeta?.pageBackground,
))
/**
 * 整页低代码的“回原生写”必须带 `__lc=native`。
 * 没有这个旁路，钱包/反馈等整页方案发布后，模板里的“打开原生页”会跳回
 * 同一个原生路由，又被本宿主接管，形成死循环。
 */
function nativeBypassRequested(): boolean {
  try {
    return isNativeBypass(Taro.useRouter?.().params ?? {})
  } catch {
    return false
  }
}
const nativeBypass = nativeBypassRequested()
const active = computed(() => !nativeBypass && regions.value.length > 0)

function resolveAsset(assetId: string): string | Promise<string> {
  return resolveLowcodeAsset(assetId)
}
async function onAction(payload: { actionId: string; item?: Record<string, unknown>; confirmText?: string }): Promise<void> {
  if (payload.confirmText) {
    // 二次确认失败（弹窗异常）按“未确认”处理：宁可不执行，也不能绕过确认直接跑动作。
    const confirmed = await confirmAction(platform, t('mini.common.confirmActionTitle'), payload.confirmText)
    if (!confirmed) return
  }
  if (payload.item === undefined) page.runAction(payload.actionId)
  else page.runAction(payload.actionId, payload.item)
}
function onRenderIssue(issue: { kind: string; message: string }): void {
  page.reportRenderIssue(issue)
}
function onFormField(payload: { key: string; value: string }): void {
  page.setFormField(payload.key, payload.value)
}
function onLoadMore(payload: { sourceId: string }): void {
  page.loadMore(payload.sourceId)
}
/** 快捷宫格每格链接：组件层只上抛，真实跳转收敛在宿主，保证渲染层可脱离 Taro 单测。 */
function onNavigate(payload: { url: string }): void {
  void Taro.navigateTo({ url: payload.url })
}
</script>

<style scoped>
.feige-lowcode-shell,
.feige-lowcode-shell__region {
  display: block;
  width: 100%;
  box-sizing: border-box;
}
/* 原生页底部第二运营位：内容落在文档流末尾，H5/小程序底栏是固定层，
   不预留高度会被整条盖住（2026-11-29 feed 实测 top=760/844）。 */
.feige-lowcode-shell[data-page-key$='-bottom-slot'] {
  padding-bottom: calc(var(--h5-bottomnav-h, 0px) + 12px + env(safe-area-inset-bottom));
}
</style>
