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
  <view v-if="active" class="feige-lowcode-shell">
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
      />
    </view>
  </view>
  <slot v-else />
</template>

<script setup lang="ts">
import { computed, defineAsyncComponent } from 'vue'
import Taro from '@tarojs/taro'
import { regionStyle } from './region-style'
import { taroActionPlatform, taroDataSourceTransport, taroRuntimeTransport } from './transports'
import { useLowcodePage } from './use-lowcode-page'
import { resolveLowcodeAsset } from '../../services/api/lowcode'
import { isNativeBypass } from '../native-bypass'

const props = defineProps<{ pageKey: string }>()

const LowcodeNode = defineAsyncComponent(() => import('./LowcodeNode.vue'))

const page = useLowcodePage(props.pageKey, {
  transport: taroRuntimeTransport(),
  dataTransport: taroDataSourceTransport(),
  platform: taroActionPlatform(),
})
const regions = page.regions
const theme = page.theme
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
function onAction(payload: { actionId: string; item?: Record<string, unknown> }): void {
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
</script>

<style scoped>
.feige-lowcode-shell,
.feige-lowcode-shell__region {
  display: block;
  width: 100%;
  box-sizing: border-box;
}
</style>
