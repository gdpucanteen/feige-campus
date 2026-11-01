<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="lowcode-page" :style="pageRootStyle">
    <view v-if="status === 'loading'" class="lowcode-page__state">
      <view class="feige-spinner" />
      <text class="lowcode-page__state-copy">{{ t('mini.common.loading') }}</text>
    </view>

    <view v-else-if="status === 'fallback-safe'" class="lowcode-page__state lowcode-page__state--fallback">
      <text class="lowcode-page__state-title">{{ t('mini.lowcodePage.errorTitle') }}</text>
      <text class="lowcode-page__state-copy">{{ t('mini.lowcodePage.errorCopy') }}</text>
    </view>

    <template v-else>
      <view v-if="status === 'fallback-stale'" class="lowcode-page__stale">
        {{ t('mini.lowcodePage.staleNotice') }}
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
          @form-field="onFormField"
        />
      </view>
    </template>
  </view>
</template>

<script setup lang="ts">
import { computed, watch } from 'vue'
import { useMiniI18n } from '../../i18n'
import { useFontScale } from '../../shared/theme'

/**
 * 低代码页面运行时宿主（阶段六，双端同构）。
 *
 * 路由：/v2/pages/lowcode/index?pageKey=home
 * 职责只有三件：取 pageKey、按生命周期刷新（§7.4 启动/回前台/进入页面）、
 * 把组合式产出的区域/节点/错误交给渲染层。业务逻辑全部在
 * src/v2/lowcode/render/use-lowcode-page（可测）。
 */
import { useDidShow, useRouter, useShareAppMessage } from '@tarojs/taro'
import Taro from '@tarojs/taro'
import LowcodeNode from '../../lowcode/render/LowcodeNode.vue'
import { regionStyle } from '../../lowcode/render/region-style'
import { taroActionPlatform, taroDataSourceTransport, taroRuntimeTransport } from '../../lowcode/render/transports'
import { resolveLowcodeAsset } from '../../services/api/lowcode'
import { useLowcodePage } from '../../lowcode/render/use-lowcode-page'
import { LOWCODE_PAGE_ROUTES } from '../../../../../../packages/api-contract/src/lowcode/route-registry'

// weapp 无全局 DOM：字号令牌经 page-meta page-style 注入页面根节点（H5 由 theme.ts 写 documentElement）
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { t } = useMiniI18n()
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

const { status, theme, regions, dataErrors, page: schema } = page

/**
 * 页面根主题：背景 + 正文色。
 *
 * 修复的是「假能力」：根容器原先固定用全局 `--feige-bg`，编辑器里选了主题、端侧仍是白底——
 * 运营以为改了，用户看到没变。这里把 theme.background / theme.text 落到根容器上。
 *
 * 优先级：pageMeta.pageBackground（运营手填的页面背景）> theme.background（主题）> CSS 兜底。
 * 手填值排在主题之前，因为运营填它就是为了"这一页不跟随主题"。
 *
 * 为什么只改根容器、不去覆盖全局 CSS 变量：全局变量同时决定所有卡片底色，而卡片文字色由
 * 各自组件决定，暗色底 + 深色字会连带把未设色的卡片变成不可读。根容器继承是安全边界——
 * 显式设色的节点仍以自身样式为准（内联样式优先于继承）。
 */
const pageRootStyle = computed<Record<string, string> | undefined>(() => {
  const tokens = theme.value
  const meta = schema.value?.pageMeta
  const background = meta?.pageBackground || tokens?.background
  const text = tokens?.text
  if (!background && !text) return undefined
  const style: Record<string, string> = {}
  if (background) style.background = background
  if (text) style.color = text
  return style
})

/**
 * 导航栏：只有运营显式配了 navigation 才动。
 *
 * 只用 Taro 的运行时配色 API，不去改 navigationStyle——那需要页面配置在构建期声明，
 * 运行时改不了；声称"能切自绘导航栏"会是又一次假能力。所以 style='custom' 的语义是
 * "用下面的配色"，不是"换成自绘导航栏"（面板文案也照此写）。
 *
 * H5 下这些 API 无实现会 reject：统一 catch 掉，导航栏是锦上添花，失败不该打断页面渲染。
 */
function applyNavigationBar(): void {
  const navigation = schema.value?.pageMeta?.navigation
  if (!navigation || navigation.style !== 'custom') return
  if (process.env.TARO_ENV !== 'weapp') return
  void Taro.setNavigationBarColor({
    // 契约层已把 textColor 收窄为纯黑/纯白；这里再兜一次默认，避免 undefined 传给平台
    frontColor: navigation.textColor === '#ffffff' ? '#ffffff' : '#000000',
    backgroundColor: navigation.backgroundColor ?? '#ffffff',
  }).catch(() => undefined)
  if (navigation.title) {
    void Taro.setNavigationBarTitle({ title: navigation.title }).catch(() => undefined)
  }
}

/**
 * 分享卡片：小程序转发用 pageMeta.share，缺省回落到页面标题。
 *
 * 分享图只接受素材 ID（契约层已限制为 UUIDv7，不接受任意 URL）——外链图会被平台审核拒，
 * 也会把第三方域名带进分享卡片。assetId 解析不出同步 URL 时就不带图，让平台用默认截图。
 */
useShareAppMessage(() => {
  const meta = schema.value?.pageMeta
  const title = meta?.share?.title || meta?.title || pageKey
  const assetId = meta?.share?.imageAssetId
  let imageUrl: string | undefined
  if (assetId) {
    const resolved = resolveLowcodeAsset(assetId)
    if (typeof resolved === 'string') imageUrl = resolved
  }
  return {
    title,
    path: `/v2/pages/lowcode/index?pageKey=${pageKey}`,
    ...(imageUrl ? { imageUrl } : {}),
  }
})

// 对象存储 assetId → URL 的解析器未接线（阶段六登记项）：图片按组件声明的失败占位渲染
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

useDidShow(() => {
  void page.refresh()
})

// 导航栏配置随 schema 到达/更新才生效：首次渲染时 schema 还没拉到，只能等它落地。
watch(() => schema.value?.pageMeta?.navigation, () => applyNavigationBar(), { deep: true })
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
