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
      <button class="feige-button feige-button--soft lowcode-page__retry" @tap="onRetry">{{ t('mini.common.retry') }}</button>
    </view>

    <template v-else>
      <view v-if="isEmpty" class="lowcode-page__state">
        <text class="lowcode-page__state-title">{{ t('mini.lowcodePage.emptyTitle') }}</text>
        <text class="lowcode-page__state-copy">{{ t('mini.lowcodePage.emptyCopy') }}</text>
      </view>
      <template v-else>
        <view v-if="status === 'fallback-stale'" class="lowcode-page__stale">
          {{ t('mini.lowcodePage.staleNotice') }}
        </view>
        <view v-if="dataErrors.length > 0" class="lowcode-page__data-errors" role="status">
          <!-- 原始错误含 sourceId/租户与用户 ID，只进遥测与 console；界面只给可读提示。 -->
          <text class="lowcode-page__data-error">{{ t('mini.lowcodePage.dataErrorNotice') }}</text>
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
            @load-more="onLoadMore"
            @navigate="onNavigate"
          />
        </view>
      </template>
    </template>
  </view>
</template>

<script setup lang="ts">
import { computed, watch } from 'vue'
import { useMiniI18n, locale } from '../../i18n'
import { usePageTitle } from '../../shared/use-page-title'
import { useFontScale } from '../../shared/theme'
import { pageSurfaceStyle } from '../../lowcode/render/theme'

/**
 * 低代码页面运行时宿主（阶段六，双端同构）。
 *
 * 路由：/v2/pages/lowcode/index?pageKey=home
 * 职责只有三件：取 pageKey、按生命周期刷新（§7.4 启动/回前台/进入页面）、
 * 把组合式产出的区域/节点/错误交给渲染层。业务逻辑全部在
 * src/v2/lowcode/render/use-lowcode-page（可测）。
 */
import { provide } from 'vue'
import { useDidShow, useRouter, useShareAppMessage } from '@tarojs/taro'
import Taro from '@tarojs/taro'
import LowcodeNode from '../../lowcode/render/LowcodeNode.vue'
import { regionStyle } from '../../lowcode/render/region-style'
import { taroActionPlatform, taroDataSourceTransport, taroRuntimeTransport } from '../../lowcode/render/transports'
import { resolveLowcodeAsset } from '../../services/api/lowcode'
import { LOWCODE_PENDING_ACTIONS_KEY } from '../../lowcode/render/pending-actions'
import { useLowcodePage } from '../../lowcode/render/use-lowcode-page'
import { reportRenderError } from '../../shared/error-reporter'
import { LOWCODE_PAGE_ROUTES } from '../../../../../../packages/api-contract/src/lowcode/route-registry'

// weapp 无全局 DOM：字号令牌经 page-meta page-style 注入页面根节点（H5 由 theme.ts 写 documentElement）
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { t } = useMiniI18n()
// 运行时标题兜底：无 custom navigation 配置的低代码页跟随界面语言；
// 配了 custom navigation 的页面由 applyNavigationBar 在其后覆盖（watcher 创建序保证）。
usePageTitle('mini.page.lowcode')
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
  onRenderIssue: (issue, context) => reportRenderError(context.pageKey, context.releaseId, issue),
})
// 运行时宿主直接渲染 LowcodeNode（不经过 LowcodeShell）；不在这里 provide，
// settings-save 的 pending 集合就没有消费方，真实 H5/小程序按钮的 loading/aria-busy 全是死的。
provide(LOWCODE_PENDING_ACTIONS_KEY, page.pendingActionIds)

const { status, theme, regions, dataErrors, page: schema, refresh } = page

/** 加载成功但没有任何可渲染节点：契约层已拦零节点发布，这里是防御纵深兜底，避免裸空白。 */
const isEmpty = computed(() => status.value === 'loaded' && regions.value.length === 0)

/** 兜底态重试：重新拉取当前 pageKey（首拉失败进入 fallback-safe 后的唯一主动出口）。 */
function onRetry(): void {
  void refresh()
}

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
  const style = pageSurfaceStyle(tokens, meta?.pageBackground)
  return Object.keys(style).length > 0 ? style : undefined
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
/**
 * 页面外壳文案取词：语言键命中当前语言时用译文，缺键/空串回退字面值。
 * 与 LowcodeNode 的 localizedText 同口径——页面标题/导航/分享不因为不在组件 props 里就失去多语言。
 */
function localizedMetaText(literal: string | undefined, i18nKey: string | undefined): string | undefined {
  const key = i18nKey?.trim()
  if (key) {
    const translated = t(key)
    if (translated && translated !== key) return translated
  }
  return literal
}

function applyNavigationBar(): void {
  const meta = schema.value?.pageMeta
  const navigation = meta?.navigation
  if (!navigation || navigation.style !== 'custom') return
  if (process.env.TARO_ENV !== 'weapp') return
  void Taro.setNavigationBarColor({
    // 契约层已把 textColor 收窄为纯黑/纯白；这里再兜一次默认，避免 undefined 传给平台
    frontColor: navigation.textColor === '#ffffff' ? '#ffffff' : '#000000',
    backgroundColor: navigation.backgroundColor ?? '#ffffff',
  }).catch(() => undefined)
  const title = localizedMetaText(navigation.title, navigation.titleI18nKey)
    ?? localizedMetaText(meta?.title, meta?.titleI18nKey)
  if (title) {
    void Taro.setNavigationBarTitle({ title }).catch(() => undefined)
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
  const title = localizedMetaText(meta?.share?.title, meta?.share?.titleI18nKey)
    ?? localizedMetaText(meta?.title, meta?.titleI18nKey)
    ?? pageKey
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
function onLoadMore(payload: { sourceId: string }): void {
  void page.loadMore(payload.sourceId)
}
function onNavigate(payload: { url: string }): void {
  void Taro.navigateTo({ url: payload.url })
}

useDidShow(() => {
  void page.refresh()
})

// 导航栏配置随 schema 到达/更新才生效：首次渲染时 schema 还没拉到，只能等它落地。
// 标题取词依赖 pageMeta.title*，所以不能只盯 navigation——自定义导航栏没填 title 时，
// 改页面标题也必须重新下发，否则运营改了标题看不到变化。
// watch 源再补 locale：标题经 localizedMetaText 取词，切语言后 custom navigation
// 标题要重新下发（晚于 usePageTitle 的兜底写入执行，watcher 创建序保证覆盖它）。
watch(
  [
    locale,
    () => schema.value?.pageMeta?.navigation,
    () => schema.value?.pageMeta?.title,
    () => schema.value?.pageMeta?.titleI18nKey,
  ],
  () => applyNavigationBar(),
  { deep: true },
)
</script>

<style>
.lowcode-page {
  min-height: 100vh;
  min-height: 100dvh;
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
  font-size: calc(32rpx * var(--feige-font-scale, 1));
  font-weight: 700;
  color: var(--feige-text);
}
.lowcode-page__state-copy {
  font-size: calc(26rpx * var(--feige-font-scale, 1));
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
  color: var(--feige-danger-text);
  font-size: calc(24rpx * var(--feige-font-scale, 1));
  margin-bottom: 16rpx;
  display: flex;
  flex-direction: column;
  gap: 4rpx;
}
.lowcode-page__region {
  width: 100%;
}
.lowcode-page__retry {
  margin-top: 12rpx;
  min-width: 260rpx;
}
</style>
