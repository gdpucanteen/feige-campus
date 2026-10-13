<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="lowcode-page">
    <view v-if="status === 'loading'" class="lowcode-page__state">
      <view class="feige-spinner" />
      <text class="lowcode-page__state-copy">加载中…</text>
    </view>

    <view v-else-if="status === 'fallback-safe'" class="lowcode-page__state lowcode-page__state--fallback">
      <text class="lowcode-page__state-title">页面暂时无法加载</text>
      <text class="lowcode-page__state-copy">请稍后下拉刷新重试</text>
    </view>

    <template v-else>
      <view v-if="status === 'fallback-stale'" class="lowcode-page__stale">
        新版本加载失败，当前展示最近一次有效版本
      </view>
      <view v-if="dataErrors.length > 0" class="lowcode-page__data-errors">
        <text v-for="error in dataErrors" :key="error" class="lowcode-page__data-error">{{ error }}</text>
      </view>

      <view
        v-for="region in regions"
        :key="region.id"
        class="lowcode-page__region"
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
        />
      </view>
    </template>
  </view>
</template>

<script setup lang="ts">
import { useFontScale } from '../../shared/theme'

/**
 * 低代码页面运行时宿主（阶段六，双端同构）。
 *
 * 路由：/v2/pages/lowcode/index?pageKey=home
 * 职责只有三件：取 pageKey、按生命周期刷新（§7.4 启动/回前台/进入页面）、
 * 把组合式产出的区域/节点/错误交给渲染层。业务逻辑全部在
 * src/v2/lowcode/render/use-lowcode-page（可测）。
 */
import { useDidShow, useRouter } from '@tarojs/taro'
import LowcodeNode from '../../lowcode/render/LowcodeNode.vue'
import { regionStyle } from '../../lowcode/render/region-style'
import { taroActionPlatform, taroDataSourceTransport, taroRuntimeTransport } from '../../lowcode/render/transports'
import { resolveLowcodeAsset } from '../../services/api/lowcode'
import { useLowcodePage } from '../../lowcode/render/use-lowcode-page'
import { LOWCODE_PAGE_ROUTES } from '../../../../../../packages/api-contract/src/lowcode/route-registry'

// weapp 无全局 DOM：字号令牌经 page-meta page-style 注入页面根节点（H5 由 theme.ts 写 documentElement）
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

const route = useRouter()

function resolvePageKey(routerPath: string, params: Record<string, string>): string {
  const queryPageKey = params.pageKey?.trim()
  if (queryPageKey) return queryPageKey

  const pathname = routerPath.split(/[?#]/, 1)[0] || ''
  const registration = LOWCODE_PAGE_ROUTES.find((item) => item.h5 === pathname)
  return registration?.pageKey ?? 'home'
}

const routeParams = route.params as Record<string, string>
const pageKey = resolvePageKey(route.path, routeParams)

const page = useLowcodePage(pageKey, {
  transport: taroRuntimeTransport(),
  dataTransport: taroDataSourceTransport(),
  platform: taroActionPlatform(),
  routeContext: route.params as Record<string, string>,
})

const { status, theme, regions, dataErrors } = page

// 对象存储 assetId → URL 的解析器未接线（阶段六登记项）：图片按组件声明的失败占位渲染
function resolveAsset(assetId: string): string | Promise<string> {
  return resolveLowcodeAsset(assetId)
}

function onAction(payload: { actionId: string }): void {
  page.runAction(payload.actionId)
}

function onRenderIssue(issue: { kind: string; message: string }): void {
  page.reportRenderIssue(issue)
}

useDidShow(() => {
  void page.refresh()
})
</script>

<style>
.lowcode-page {
  min-height: 100vh;
  padding: 28rpx;
  padding-bottom: calc(28rpx + env(safe-area-inset-bottom));
  background: var(--feige-bg);
  box-sizing: border-box;
}
.lowcode-page__state {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 20rpx;
  min-height: 40vh;
  text-align: center;
}
.lowcode-page__state-title {
  font-size: calc(31rpx * var(--feige-font-scale, 1));
  font-weight: 700;
  color: var(--feige-text);
}
.lowcode-page__state-copy {
  font-size: calc(25rpx * var(--feige-font-scale, 1));
  color: var(--feige-text-tertiary);
}
.lowcode-page__stale {
  padding: 14rpx 22rpx;
  border-radius: var(--feige-radius-md);
  background: var(--feige-warning-bg);
  color: var(--feige-warning);
  font-size: calc(24rpx * var(--feige-font-scale, 1));
  margin-bottom: 16rpx;
}
.lowcode-page__data-errors {
  padding: 14rpx 22rpx;
  border-radius: var(--feige-radius-md);
  background: var(--feige-danger-bg);
  color: var(--feige-danger);
  font-size: calc(24rpx * var(--feige-font-scale, 1));
  margin-bottom: 16rpx;
  display: flex;
  flex-direction: column;
  gap: 4rpx;
}
.lowcode-page__region {
  width: 100%;
}
</style>
