<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-fav feige-page">
    <!-- ══════ 顶部壳（低代码可配区） start ══════ -->
    <!-- 本页无独立顶栏/头部：页面级头部（标题/返回）后续低代码化时在此注入。
         2026-11-28 起改为顶部运营位槽 favorites-slot：未发布时槽位为空，页面与原实现一致。 -->
    <LowcodeShell page-key="favorites-slot" />
    <!-- ══════ 顶部壳 end ══════ -->

    <!-- ══════ 业务芯（硬编码） start ══════ -->
    <FeigeSkeleton v-if="state === 'loading'" />

    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="load" />

    <view v-else class="v2-fav__body">
      <!-- 新建收藏夹 -->
      <view class="v2-fav__create">
        <input v-model="newFolderName" placeholder-class="feige-ph"
          cursor-spacing="20"
          class="v2-fav__create-input"
          :placeholder="t('mini.favorites.newFolderPlaceholder')"
          :disabled="creating"
          @confirm="createFolder"
        />
        <button
          class="v2-fav__create-btn feige-press"
          :disabled="creating || !newFolderName.trim()"
          @tap="createFolder"
        >{{ creating ? t('mini.tpl.creating') : t('mini.tpl.new-folder') }}</button>
      </view>
      <text v-if="createError" class="v2-fav__create-error">{{ createError }}</text>

      <!-- 文件夹维度列表：点文件夹进入条目列表（GET /favorites/folders/{id}/items，游标分页） -->
      <FeigeEmpty
        v-if="folders.length === 0"
        icon="feige-i-star-gray"
        :title="t('mini.favorites.emptyFoldersTitle')"
        :copy="t('mini.favorites.emptyFoldersCopy')"
      />
      <view v-else class="v2-fav__list">
        <view v-for="folder in folders" :key="folder.id" class="v2-fav__folder feige-press" @tap="openFolder(folder)">
          <view class="v2-fav__folder-main">
            <text class="v2-fav__folder-name">{{ folder.name }}</text>
            <text v-if="folder.isDefault" class="v2-fav__folder-badge">{{ t('mini.common.default') }}</text>
            <text v-if="folder.visibility === 'PUBLIC'" class="v2-fav__folder-badge">{{ t('mini.common.public') }}</text>
          </view>
          <text class="v2-fav__folder-count">{{ folder.itemCount }} {{ t('mini.tpl.items') }}</text>
          <text class="v2-fav__folder-time">{{ formatDateTime(folder.createdAt) }}</text>
          <text class="v2-fav__folder-manage feige-press" @tap.stop="manageFolder(folder)">{{ t('mini.common.manage') }}</text>
        </view>
      </view>

      <!-- 条目列表：item = FavoriteItem（targetType/targetId/createdAt，契约无目标摘要字段） -->
      <view v-if="selectedFolder" class="v2-fav__items">
        <view class="v2-fav__items-head">
          <text class="v2-fav__items-title">{{ selectedFolder.name }} {{ t('mini.tpl.items-2') }}</text>
          <text class="v2-fav__items-back feige-press" @tap="closeFolder">{{ t('mini.favorites.backToFolders') }}</text>
        </view>
        <view v-if="folderItemsLoading" class="feige-more">{{ t('mini.favorites.itemsLoading') }}</view>
        <view v-else-if="folderItemsError" class="feige-more feige-more--error" @tap="openFolder(selectedFolder)">{{ folderItemsError }} {{ t('mini.tpl.tap-to-retry') }}</view>
        <FeigeEmpty
          v-else-if="folderItems.length === 0"
          icon="feige-i-star-gray"
          :title="t('mini.favorites.folderEmptyTitle')"
          :copy="t('mini.favorites.folderEmptyCopy')"
        />
        <view v-else class="v2-fav__item-list">
          <view v-for="item in folderItems" :key="item.id" class="v2-fav__item">
            <view class="v2-fav__item-main feige-press" @tap="openItem(item)">
              <text v-if="!item.targetId" class="v2-fav__item-title">{{ t('mini.shared.forbiddenTitle') }}</text>
              <text v-else-if="titlesMap[item.targetId]" class="v2-fav__item-title">{{ titlesMap[item.targetId] }}</text>
              <template v-else>
                <text class="v2-fav__item-type">{{ TARGET_TYPE_LABELS[item.targetType] ?? item.targetType }}</text>
                <text class="v2-fav__item-id">{{ t('mini.tpl.target') }}{{ item.targetId }}</text>
              </template>
              <text class="v2-fav__item-time">{{ t('mini.tpl.saved-at') }} {{ formatDateTime(item.createdAt) }}</text>
            </view>
            <text class="v2-fav__item-remove feige-press" @tap="removeItem(item)">{{ t('mini.tpl.remove-from-favorites') }}</text>
          </view>
        </view>
        <view v-if="folderItemsLoadingMore" class="feige-more">{{ t('mini.tpl.loading-more-items') }}</view>
        <view v-else-if="folderItemsMoreError" class="feige-more feige-more--error" @tap="loadMoreItems">{{ folderItemsMoreError }} {{ t('mini.tpl.tap-to-retry') }}</view>
        <view v-else-if="folderItemsHasMore" class="feige-more" @tap="loadMoreItems">{{ t('mini.tpl.load-more-items') }}</view>
      </view>

      <view v-if="loadingMore" class="feige-more">{{ t('mini.tpl.loading-more') }}</view>
      <view v-else-if="moreError" class="feige-more feige-more--error" @tap="loadMore">{{ moreError }} {{ t('mini.tpl.tap-to-retry') }}</view>
      <view v-else-if="hasMore" class="feige-more" @tap="loadMore">{{ t('mini.tpl.load-more') }}</view>
      <view v-else-if="folders.length > 0" class="feige-more feige-more--end">{{ t('mini.tpl.no-more-folders') }}</view>
    </view>
    <!-- ══════ 业务芯 end ══════ -->
    <LowcodeShell page-key="favorites-bottom-slot" />
  </view>
</template>

<script setup lang="ts">
import { useMiniI18n } from '../../i18n'
import { usePageTitle } from '../../shared/use-page-title'
import { useFontScale } from '../../shared/theme'

/**
 * V2 平行实现：我的收藏（收藏夹 + 夹内条目）。
 * 契约事实：/api/v2/favorites/folders 列表/新建；/favorites/folders/{id}/items 已有
 * 列出（GET，游标分页，仅自己的夹）与加入（POST）。item 形状 = FavoriteItem
 * （targetType: CONTENT|COMMENT|LISTING|COURSE / targetId / createdAt），契约没有目标
 * 摘要字段，页面只渲染类型/ID/时间，不发明摘要；空夹与加载失败都如实展示。
 */
import { onMounted, ref } from 'vue'
import Taro from '@tarojs/taro'
import { feigeToast } from '../../shared/toast'
import { createFavoriteFolder, deleteFavoriteFolder, getContent, listFavoriteFolders, listFavoriteItems, removeReaction, updateFavoriteFolder } from '../../services/api/content'
import { getListing } from '../../services/api/trade'
import type { components } from '@api-schema'
import { errorTextOf, formatDateTime, describePageError, type PageErrorKind, type PagePhase } from '../../pages/shared/page-utils'
import FeigeErrorPhase from '../../pages/shared/FeigeErrorPhase.vue'
import FeigeEmpty from '../../pages/shared/FeigeEmpty.vue'
import FeigeSkeleton from '../../pages/shared/FeigeSkeleton.vue'
import { contentDetailPath } from '../../pages/shared/content-status'
import LowcodeShell from '../../lowcode/render/LowcodeShell.vue'

// weapp 无全局 DOM：字号令牌经 page-meta page-style 注入页面根节点（H5 由 theme.ts 写 documentElement）
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { t } = useMiniI18n()
usePageTitle('mini.lcTpl.favorites.title')
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

type FavoriteFolder = components['schemas']['FavoriteFolder']
type FavoriteItem = components['schemas']['FavoriteItem']

/** FavoriteItem.targetType 契约枚举的展示名（未识别值原样展示）。 */
const TARGET_TYPE_LABELS: Record<string, string> = {
  get CONTENT() { return t('mini.enums.data.content') },
  get COMMENT() { return t('mini.enums.data.comment') },
  get LISTING() { return t('mini.enums.data.item') },
  get COURSE() { return t('mini.enums.data.course') },
}

const state = ref<PagePhase>('loading')
const errorText = ref('')
const errorKind = ref<PageErrorKind>('error')
const folders = ref<FavoriteFolder[]>([])
const nextCursor = ref<string | null>(null)
const hasMore = ref(false)
const loadingMore = ref(false)
const moreError = ref('')
const newFolderName = ref('')
const creating = ref(false)
const createError = ref('')
const selectedFolder = ref<FavoriteFolder | null>(null)
const folderItems = ref<FavoriteItem[]>([])
const folderItemsCursor = ref<string | null>(null)
const folderItemsHasMore = ref(false)
const folderItemsLoading = ref(false)
const folderItemsLoadingMore = ref(false)
const folderItemsError = ref('')
/** 翻页错误与首屏错误分离：翻页失败不能让 v-else-if 把已加载的条目整片换掉（论坛审查 P1）。 */
const folderItemsMoreError = ref('')
/** 请求代数守卫（论坛 P1-5）：快速切换文件夹时旧响应不得覆盖新文件夹的列表 */
const folderGeneration = ref(0)
const removingItemId = ref('')
/** CONTENT 类型条目的目标标题回填（targetId → 标题）；回不来的留空，模板退化为类型标签 */
const titlesMap = ref<Record<string, string>>({})

/**
 * 对 CONTENT / LISTING 类型条目批量回查目标标题：收藏条目本身不带目标摘要字段（契约如此），
 * 不回查就只能给用户看 UUID，不知道收藏了什么。单条失败静默跳过（那条仍显示类型标签）。
 * 2026-11-15 补 LISTING：此前只回查 CONTENT——收藏二手商品的用户只见"闲置 + 一串 ULID"。
 */
async function backfillContentTitles(items: FavoriteItem[]): Promise<void> {
  const contents = items
    .flatMap(item => item.targetType === 'CONTENT' && item.targetId && !titlesMap.value[item.targetId] ? [item.targetId] : [])
  const listings = items
    .flatMap(item => item.targetType === 'LISTING' && item.targetId && !titlesMap.value[item.targetId] ? [item.targetId] : [])
  if (contents.length === 0 && listings.length === 0) return
  await Promise.allSettled([
    ...contents.map(async (targetId) => {
      try {
        const detail = await getContent(targetId, { skipCache: true })
        const title = detail.title || detail.excerpt || detail.body || ''
        if (title) titlesMap.value[targetId] = title.length > 40 ? `${title.slice(0, 40)}…` : title
      } catch {
        // 单条回查失败：保持无标题，模板退化为类型标签
      }
    }),
    ...listings.map(async (targetId) => {
      try {
        const detail = await getListing(targetId, { skipCache: true })
        const title = detail.title || ''
        if (title) titlesMap.value[targetId] = title.length > 40 ? `${title.slice(0, 40)}…` : title
      } catch {
        // 商品已删除/不可见：保持无标题
      }
    }),
  ])
}

async function load(): Promise<void> {
  state.value = 'loading'
  errorText.value = ''
  try {
    const page = await listFavoriteFolders({ limit: 20 })
    folders.value = page.items
    nextCursor.value = page.nextCursor
    hasMore.value = page.hasMore && page.nextCursor !== null
    state.value = folders.value.length > 0 ? 'success' : 'empty'
  } catch (cause) {
    const info = describePageError(cause, t('mini.tpl.failed-to-load-folders'))
    errorText.value = info.text
    errorKind.value = info.kind
    state.value = 'error'
  }
}

async function loadMore(): Promise<void> {
  if (!nextCursor.value || loadingMore.value) return
  loadingMore.value = true
  moreError.value = ''
  try {
    const page = await listFavoriteFolders({ limit: 20, cursor: nextCursor.value })
    folders.value = [...folders.value, ...page.items]
    nextCursor.value = page.nextCursor
    hasMore.value = page.hasMore && page.nextCursor !== null
  } catch (cause) {
    moreError.value = errorTextOf(cause, t('mini.common.loadMoreFailed'))
  } finally {
    loadingMore.value = false
  }
}

async function openFolder(folder: FavoriteFolder): Promise<void> {
  // 同一个夹加载中不重复拉取（点击重试路径加载已结束时放行）
  if (selectedFolder.value?.id === folder.id && folderItemsLoading.value) return
  selectedFolder.value = folder
  folderItems.value = []
  folderItemsCursor.value = null
  folderItemsHasMore.value = false
  folderItemsError.value = ''
  folderItemsMoreError.value = ''
  folderItemsLoading.value = true
  titlesMap.value = {}
  const generation = ++folderGeneration.value
  try {
    const page = await listFavoriteItems(folder.id, { limit: 20 })
    if (generation !== folderGeneration.value) return
    folderItems.value = page.items
    folderItemsCursor.value = page.nextCursor
    folderItemsHasMore.value = page.hasMore && page.nextCursor !== null
    await backfillContentTitles(page.items)
  } catch (cause) {
    if (generation !== folderGeneration.value) return
    folderItemsError.value = errorTextOf(cause, t('mini.tpl.failed-to-load-favorite-items'))
  } finally {
    if (generation === folderGeneration.value) folderItemsLoading.value = false
  }
}

async function loadMoreItems(): Promise<void> {
  const folder = selectedFolder.value
  if (!folder || !folderItemsCursor.value || folderItemsLoadingMore.value) return
  folderItemsLoadingMore.value = true
  folderItemsMoreError.value = ''
  const generation = folderGeneration.value
  try {
    const page = await listFavoriteItems(folder.id, { limit: 20, cursor: folderItemsCursor.value })
    if (generation !== folderGeneration.value) return
    // 按 id 去重：游标漂移或并发翻页时同一目标可能重复返回，重复 key 会破坏列表渲染。
    const known = new Set(folderItems.value.map((existing) => existing.id))
    const appended = page.items.filter((incoming) => !known.has(incoming.id))
    folderItems.value = [...folderItems.value, ...appended]
    folderItemsCursor.value = page.nextCursor
    folderItemsHasMore.value = page.hasMore && page.nextCursor !== null
    await backfillContentTitles(appended)
  } catch (cause) {
    if (generation !== folderGeneration.value) return
    // 翻页错误单独承载：已加载条目保持可见，只在"加载更多"行提示可重试。
    folderItemsMoreError.value = errorTextOf(cause, t('mini.tpl.failed-to-load-more-items'))
  } finally {
    if (generation === folderGeneration.value) folderItemsLoadingMore.value = false
  }
}

/**
 * 条目跳转：CONTENT 进内容详情；LISTING 进二手交易页的商品视图（?listingId= 直达）；
 * COURSE 进课程详情页（与校园页课程卡同参 ?id=，课程页 router.params.id 消费）。
 * 其余类型仍无消费出口，保持点击无动作（不假装跳转）。
 */
function openItem(item: FavoriteItem): void {
  if (!item.targetId) return
  if (item.targetType === 'CONTENT') {
    void Taro.navigateTo?.({ url: contentDetailPath(item.targetId) })
    return
  }
  if (item.targetType === 'LISTING') {
    void Taro.navigateTo?.({ url: `/v2/pages-trade/secondhand-order/index?listingId=${item.targetId}` })
    return
  }
  if (item.targetType === 'COURSE') {
    void Taro.navigateTo?.({ url: `/v2/pages-trade/course/index?id=${item.targetId}` })
  }
}

/**
 * 收藏夹管理（论坛 Phase 1：改名/可见性/删除此前只有领域用例、没有任何入口）。
 * 改名用可编辑弹窗；可见性直接切换；删除二次确认后回列表。成功后就地更新。
 */
async function manageFolder(folder: FavoriteFolder): Promise<void> {
  const isPublic = folder.visibility === 'PUBLIC'
  const choice = await Taro.showActionSheet({
    itemList: [t('mini.tpl.rename'), isPublic ? t('mini.tpl.make-private') : t('mini.tpl.make-public'), t('mini.tpl.delete-folder')],
  })
  if (choice.tapIndex === 0) {
    // editable/placeholderText 是微信端支持的扩展字段，当前 @tarojs/taro 的 Option 类型未收录：
    // 传参处收窄断言，读取处按返回结构取 content——不改运行时行为，只补类型口径
    const edited = await Taro.showModal({
      title: t('mini.tpl.rename-folder'), editable: true, placeholderText: folder.name,
    } as Taro.showModal.Option)
    const name = (edited as { content?: string }).content?.trim()
    if (!edited.confirm || !name || name === folder.name) return
    try {
      const updated = await updateFavoriteFolder(folder.id, { name })
      folders.value = folders.value.map((entry) => (entry.id === folder.id ? updated : entry))
      if (selectedFolder.value?.id === folder.id) selectedFolder.value = updated
    } catch (cause) {
      feigeToast(errorTextOf(cause, t('mini.tpl.rename-failed')))
    }
    return
  }
  if (choice.tapIndex === 1) {
    try {
      const updated = await updateFavoriteFolder(folder.id, { visibility: isPublic ? 'PRIVATE' : 'PUBLIC' })
      folders.value = folders.value.map((entry) => (entry.id === folder.id ? updated : entry))
      if (selectedFolder.value?.id === folder.id) selectedFolder.value = updated
    } catch (cause) {
      feigeToast(errorTextOf(cause, t('mini.tpl.failed-to-change-visibility')))
    }
    return
  }
  if (choice.tapIndex === 2) {
    const confirmed = await Taro.showModal({
      get title() { return t('mini.enums.data.delete-folder') },
      content: t('mini.tpl.p1-and-its-p2-favorites-will-be-removed', { p1: (folder.name), p2: (folder.itemCount) }),
    })
    if (!confirmed.confirm) return
    try {
      await deleteFavoriteFolder(folder.id)
      folders.value = folders.value.filter((entry) => entry.id !== folder.id)
      if (selectedFolder.value?.id === folder.id) {
        selectedFolder.value = null
        folderItems.value = []
      }
      feigeToast(t('mini.common.deleted'))
    } catch (cause) {
      feigeToast(errorTextOf(cause, t('mini.common.deleteFailed')))
    }
  }
}

/**
 * 取消收藏：FavoriteItem.id 就是收藏反应事实 ID，走既有 DELETE /reactions/{id}
 * （幂等撤回 + 条目表同步删除）。成功后就地移除并回扣夹计数。
 */
async function removeItem(item: FavoriteItem): Promise<void> {
  if (removingItemId.value) return
  const confirmed = await Taro.showModal({ title: t('mini.tpl.remove-from-favorites'), content: t('mini.tpl.this-item-will-be-removed-from-the-folder') })
  if (!confirmed.confirm) return
  removingItemId.value = item.id
  try {
    await removeReaction(item.id)
    folderItems.value = folderItems.value.filter((candidate) => candidate.id !== item.id)
    const folder = selectedFolder.value
    if (folder) {
      selectedFolder.value = { ...folder, itemCount: Math.max(0, (folder.itemCount ?? 1) - 1) }
      folders.value = folders.value.map((entry) =>
        entry.id === folder.id ? { ...entry, itemCount: Math.max(0, (entry.itemCount ?? 1) - 1) } : entry)
    }
    feigeToast(t('mini.tpl.removed-from-favorites'))
  } catch (cause) {
    feigeToast(errorTextOf(cause, t('mini.tpl.failed-to-remove-favorite')))
  } finally {
    removingItemId.value = ''
  }
}

function closeFolder(): void {
  selectedFolder.value = null
  folderItems.value = []
}

async function createFolder(): Promise<void> {
  const name = newFolderName.value.trim()
  if (!name || creating.value) return
  creating.value = true
  createError.value = ''
  try {
    await createFavoriteFolder({ name })
    newFolderName.value = ''
    await load()
  } catch (cause) {
    createError.value = errorTextOf(cause, t('mini.tpl.failed-to-create-folder-2'))
  } finally {
    creating.value = false
  }
}

defineExpose({
  state,
  errorText,
  folders,
  hasMore,
  loadingMore,
  moreError,
  newFolderName,
  createError,
  selectedFolder,
  folderItems,
  folderItemsHasMore,
  folderItemsLoading,
  folderItemsLoadingMore,
  folderItemsError,
  folderItemsMoreError,
  TARGET_TYPE_LABELS,
  openFolder,
  loadMoreItems,
  closeFolder,
  load,
  loadMore,
  createFolder,
})

onMounted(() => {
  void load()
})
</script>

<style lang="scss">
.v2-fav {
  min-height: 100vh;
  min-height: 100dvh;
  background: var(--feige-bg);
  color: var(--feige-text);
  padding: 28rpx 28rpx calc(48rpx + env(safe-area-inset-bottom));
  box-sizing: border-box;

  &__empty-glyph { width: 48rpx; height: 48rpx; opacity: 0.8; }
  &__body { display: flex; flex-direction: column; gap: 22rpx; }
  /* 新建收藏夹：胶囊输入框 + CTA 蓝主按钮 */
  &__create { display: flex; gap: 16rpx; align-items: center; padding: 8rpx 0 12rpx; }
  &__create-input {
    flex: 1; height: 76rpx; padding: 0 28rpx;
    background: var(--feige-field-bg);
    border: 0; border-radius: var(--feige-radius-full);
    font-size: calc(28rpx * var(--feige-font-scale, 1)); box-sizing: border-box; color: var(--feige-text);
  }
  &__create-btn {
    flex-shrink: 0; width: 200rpx; height: 76rpx; line-height: 76rpx; padding: 0; margin: 0;
    background: var(--feige-cta); color: var(--feige-on-cta);
    border: 0; border-radius: var(--feige-radius-full);
    font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600;
    &::after { border: 0; }
    &[disabled] { opacity: 0.45; }
  }
  &__create-error { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-danger-text); }
  /* Threads 通栏列表：发丝线分隔，无卡片描边/阴影 */
  &__list { display: flex; flex-direction: column; }
  &__items { display: flex; flex-direction: column; gap: 16rpx; }
  &__items-head { display: flex; justify-content: space-between; align-items: center; gap: 16rpx; padding: 8rpx 0; }
  &__items-title { font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__items-back { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-primary); font-weight: 600; }
  &__item-list { display: flex; flex-direction: column; }
  &__item {
    padding: 24rpx 8rpx;
    display: flex; align-items: center; gap: 16rpx;
    border-bottom: var(--feige-divider-width) solid var(--feige-divider-color);
    &:last-child { border-bottom: 0; }
  }
  &__item-main { flex: 1; display: flex; flex-direction: column; gap: 8rpx; min-width: 0; }
  &__item-remove { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-danger-text); padding: 8rpx 0 8rpx 16rpx; flex-shrink: 0; }
  &__item-type { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-primary); font-weight: 600; }
  &__item-title { font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-text); font-weight: 600; line-height: 1.4; }
  &__item-id { font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-text); word-break: break-all; }
  &__item-time { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__folder {
    padding: 26rpx 8rpx;
    display: flex; align-items: center; gap: 16rpx;
    border-bottom: var(--feige-divider-width) solid var(--feige-divider-color);
    &:last-child { border-bottom: 0; }
  }
  &__folder-main { flex: 1; display: flex; align-items: center; gap: 12rpx; min-width: 0; flex-wrap: wrap; }
  &__folder-name { font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__folder-badge {
    font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600;
    color: var(--feige-primary); background: var(--feige-primary-soft);
    padding: 4rpx 16rpx; border-radius: var(--feige-radius-full);
  }
  &__folder-count { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__folder-time { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); opacity: 0.8; }
  &__folder-manage { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-primary); font-weight: 600; padding: 8rpx 0 8rpx 12rpx; flex-shrink: 0; }
}
</style>
