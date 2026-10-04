<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-fav feige-page">
    <view v-if="state === 'loading'" class="feige-phase"><view class="feige-spinner" /><text>加载中…</text></view>

    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="load" />

    <view v-else class="v2-fav__body">
      <!-- 撤销横幅（规格 §15 三件套）：常驻、不自动消失、只在用户明确处置后收起；失败就地把错误讲在这条上 -->
      <view v-if="undo" class="v2-fav__undo">
        <text class="v2-fav__undo-text">
          {{ undoError ? `撤销失败：${undoError}` : `已从「${undo.folderName}」移除一条收藏` }}
        </text>
        <text class="v2-fav__undo-action" :class="{ 'v2-fav__undo-action--busy': undoing }" @tap="undoRemove">
          {{ undoing ? '恢复中…' : '撤销' }}
        </text>
        <text class="v2-fav__undo-close" @tap="dismissUndo">×</text>
      </view>

      <!-- 新建收藏夹 -->
      <view class="v2-fav__create">
        <input
          v-model="newFolderName"
          class="v2-fav__create-input"
          placeholder="新收藏夹名称"
          :disabled="creating"
          @confirm="createFolder"
        />
        <button
          class="v2-fav__create-btn"
          :disabled="creating || !newFolderName.trim()"
          @tap="createFolder"
        >{{ creating ? '创建中…' : '新建收藏夹' }}</button>
      </view>
      <text v-if="createError" class="v2-fav__create-error">{{ createError }}</text>

      <!-- 文件夹维度列表：点文件夹进入条目列表（GET /favorites/folders/{id}/items，游标分页） -->
      <view v-if="folders.length === 0" class="v2-fav__empty">还没有收藏夹，先建一个吧</view>
      <view v-else class="v2-fav__list">
        <view v-for="folder in folders" :key="folder.id" class="v2-fav__folder" @tap="openFolder(folder)">
          <view class="v2-fav__folder-main">
            <text class="v2-fav__folder-name">{{ folder.name }}</text>
            <text v-if="folder.isDefault" class="v2-fav__folder-badge">默认</text>
            <text v-if="folder.visibility === 'PUBLIC'" class="v2-fav__folder-badge">公开</text>
          </view>
          <text class="v2-fav__folder-count">{{ folder.itemCount }} 条内容</text>
          <text class="v2-fav__folder-time">{{ formatDateTime(folder.createdAt) }}</text>
          <text class="v2-fav__folder-manage" @tap.stop="manageFolder(folder)">管理</text>
        </view>
      </view>

      <!-- 条目列表：item = FavoriteItem（targetType/targetId/createdAt，契约无目标摘要字段） -->
      <view v-if="selectedFolder" class="v2-fav__items">
        <view class="v2-fav__items-head">
          <text class="v2-fav__items-title">{{ selectedFolder.name }} 的条目</text>
          <text class="v2-fav__items-back" @tap="closeFolder">返回收藏夹</text>
        </view>
        <view v-if="folderItemsLoading" class="feige-more">条目加载中…</view>
        <view v-else-if="folderItemsError" class="feige-more feige-more--error" @tap="openFolder(selectedFolder)">{{ folderItemsError }} · 点击重试</view>
        <view v-else-if="folderItems.length === 0" class="v2-fav__empty">该收藏夹还没有条目</view>
        <view v-else class="v2-fav__item-list">
          <view v-for="item in folderItems" :key="item.id" class="v2-fav__item">
            <view class="v2-fav__item-main" @tap="openItem(item)">
              <text class="v2-fav__item-type">{{ TARGET_TYPE_LABELS[item.targetType] ?? item.targetType }}</text>
              <text class="v2-fav__item-id">目标：{{ item.targetId }}</text>
              <text class="v2-fav__item-time">收藏于 {{ formatDateTime(item.createdAt) }}</text>
            </view>
            <text class="v2-fav__item-remove" @tap="removeItem(item)">取消收藏</text>
          </view>
        </view>
        <view v-if="folderItemsLoadingMore" class="feige-more">正在加载更多条目…</view>
        <view v-else-if="folderItemsHasMore" class="feige-more" @tap="loadMoreItems">加载更多条目</view>
      </view>

      <view v-if="loadingMore" class="feige-more">正在加载更多…</view>
      <view v-else-if="moreError" class="feige-more feige-more--error" @tap="loadMore">{{ moreError }} · 点击重试</view>
      <view v-else-if="hasMore" class="feige-more" @tap="loadMore">加载更多</view>
      <view v-else-if="folders.length > 0" class="feige-more feige-more--end">没有更多收藏夹了</view>
    </view>
  </view>
</template>

<script setup lang="ts">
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
import { addFavoriteItem, createFavoriteFolder, deleteFavoriteFolder, listFavoriteFolders, listFavoriteItems, removeReaction, updateFavoriteFolder } from '../../services/api/content'
import { generateIdempotencyKey } from '../../services/api/client'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'
import { errorTextOf, formatDateTime, describePageError, type PageErrorKind, type PagePhase } from '../shared/page-utils'
import FeigeErrorPhase from '../shared/FeigeErrorPhase.vue'

// weapp 无全局 DOM：字号令牌经 page-meta page-style 注入页面根节点（H5 由 theme.ts 写 documentElement）
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

type FavoriteFolder = components['schemas']['FavoriteFolder']
type FavoriteItem = components['schemas']['FavoriteItem']

/** FavoriteItem.targetType 契约枚举的展示名（未识别值原样展示）。 */
const TARGET_TYPE_LABELS: Record<string, string> = {
  CONTENT: '内容',
  COMMENT: '评论',
  LISTING: '商品',
  COURSE: '课程',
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
/** 请求代数守卫（论坛 P1-5）：快速切换文件夹时旧响应不得覆盖新文件夹的列表 */
const folderGeneration = ref(0)
const removingItemId = ref('')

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
    const info = describePageError(cause, '收藏夹加载失败')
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
    moreError.value = errorTextOf(cause, '加载更多失败')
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
  folderItemsLoading.value = true
  const generation = ++folderGeneration.value
  try {
    const page = await listFavoriteItems(folder.id, { limit: 20 })
    if (generation !== folderGeneration.value) return
    folderItems.value = page.items
    folderItemsCursor.value = page.nextCursor
    folderItemsHasMore.value = page.hasMore && page.nextCursor !== null
  } catch (cause) {
    if (generation !== folderGeneration.value) return
    folderItemsError.value = errorTextOf(cause, '收藏条目加载失败')
  } finally {
    if (generation === folderGeneration.value) folderItemsLoading.value = false
  }
}

async function loadMoreItems(): Promise<void> {
  const folder = selectedFolder.value
  if (!folder || !folderItemsCursor.value || folderItemsLoadingMore.value) return
  folderItemsLoadingMore.value = true
  folderItemsError.value = ''
  const generation = folderGeneration.value
  try {
    const page = await listFavoriteItems(folder.id, { limit: 20, cursor: folderItemsCursor.value })
    if (generation !== folderGeneration.value) return
    folderItems.value = [...folderItems.value, ...page.items]
    folderItemsCursor.value = page.nextCursor
    folderItemsHasMore.value = page.hasMore && page.nextCursor !== null
  } catch (cause) {
    if (generation !== folderGeneration.value) return
    folderItemsError.value = errorTextOf(cause, '加载更多条目失败')
  } finally {
    if (generation === folderGeneration.value) folderItemsLoadingMore.value = false
  }
}

/** 条目跳转：收藏夹条目当前只有内容类（favorite_item 只登记 CONTENT），直接进详情页。 */
function openItem(item: FavoriteItem): void {
  if (item.targetType !== 'CONTENT') return
  void Taro.navigateTo?.({ url: `/v2/pages/content-detail/index?id=${item.targetId}` })
}

/**
 * 收藏夹管理（论坛 Phase 1：改名/可见性/删除此前只有领域用例、没有任何入口）。
 * 改名用可编辑弹窗；可见性直接切换；删除二次确认后回列表。成功后就地更新。
 */
async function manageFolder(folder: FavoriteFolder): Promise<void> {
  const isPublic = folder.visibility === 'PUBLIC'
  const choice = await Taro.showActionSheet({
    itemList: ['重命名', isPublic ? '设为私密' : '设为公开', '删除收藏夹'],
  })
  if (choice.tapIndex === 0) {
    // editable/placeholderText 是微信端支持的扩展字段，当前 @tarojs/taro 的 Option 类型未收录：
    // 传参处收窄断言，读取处按返回结构取 content——不改运行时行为，只补类型口径
    const edited = await Taro.showModal({
      title: '重命名收藏夹', editable: true, placeholderText: folder.name,
    } as Taro.showModal.Option)
    const name = (edited as { content?: string }).content?.trim()
    if (!edited.confirm || !name || name === folder.name) return
    try {
      const updated = await updateFavoriteFolder(folder.id, { name })
      folders.value = folders.value.map((entry) => (entry.id === folder.id ? updated : entry))
      if (selectedFolder.value?.id === folder.id) selectedFolder.value = updated
    } catch (cause) {
      Taro.showToast({ title: errorTextOf(cause, '重命名失败'), icon: 'none' })
    }
    return
  }
  if (choice.tapIndex === 1) {
    try {
      const updated = await updateFavoriteFolder(folder.id, { visibility: isPublic ? 'PRIVATE' : 'PUBLIC' })
      folders.value = folders.value.map((entry) => (entry.id === folder.id ? updated : entry))
      if (selectedFolder.value?.id === folder.id) selectedFolder.value = updated
    } catch (cause) {
      Taro.showToast({ title: errorTextOf(cause, '可见性修改失败'), icon: 'none' })
    }
    return
  }
  if (choice.tapIndex === 2) {
    const confirmed = await Taro.showModal({
      title: '删除收藏夹',
      content: `「${folder.name}」及其中 ${folder.itemCount} 条收藏将被移除`,
    })
    if (!confirmed.confirm) return
    try {
      await deleteFavoriteFolder(folder.id)
      folders.value = folders.value.filter((entry) => entry.id !== folder.id)
      if (selectedFolder.value?.id === folder.id) {
        selectedFolder.value = null
        folderItems.value = []
      }
      Taro.showToast({ title: '已删除', icon: 'none' })
    } catch (cause) {
      Taro.showToast({ title: errorTextOf(cause, '删除失败'), icon: 'none' })
    }
  }
}

/**
 * 取消收藏：FavoriteItem.id 就是收藏反应事实 ID，走既有 DELETE /reactions/{id}
 * （幂等撤回 + 条目表同步删除）。成功后就地移除并回扣夹计数。
 *
 * <p>形状按规格 §15/§18.4：**即时生效 + 常驻可撤销横幅**，不再弹确认框。代价小、反向通道现成
 * （同夹 POST /favorites/folders/{id}/items 重放，复活路径会补登记条目——论坛 P1-N4①），
 * 所以不该让用户为一次可逆动作多点一下。撤销失败必须如实留着横幅，不许说"已恢复"。
 */
const undo = ref<{ folderId: string; folderName: string; targetType: FavoriteItem['targetType']; targetId: string } | null>(null)
const undoing = ref(false)
const undoError = ref('')

async function removeItem(item: FavoriteItem): Promise<void> {
  const folder = selectedFolder.value
  if (removingItemId.value || !folder) return
  removingItemId.value = item.id
  try {
    await removeReaction(item.id)
    folderItems.value = folderItems.value.filter((candidate) => candidate.id !== item.id)
    selectedFolder.value = { ...folder, itemCount: Math.max(0, (folder.itemCount ?? 1) - 1) }
    folders.value = folders.value.map((entry) =>
      entry.id === folder.id ? { ...entry, itemCount: Math.max(0, (entry.itemCount ?? 1) - 1) } : entry)
    // 目标夹记在横幅上而不是"当前视图"：用户可能先退回夹列表再点撤销
    undo.value = { folderId: folder.id, folderName: folder.name, targetType: item.targetType, targetId: item.targetId }
    undoError.value = ''
  } catch (cause) {
    // 没做成的事不给"撤销"：条目仍在列表里，只报错误
    Taro.showToast({ title: errorTextOf(cause, '取消收藏失败'), icon: 'none' })
  } finally {
    removingItemId.value = ''
  }
}

async function undoRemove(): Promise<void> {
  const pending = undo.value
  if (!pending || undoing.value) return
  undoing.value = true
  undoError.value = ''
  try {
    await addFavoriteItem(pending.folderId, { targetType: pending.targetType, targetId: pending.targetId },
      { idempotencyKey: generateIdempotencyKey() })
    folders.value = folders.value.map((entry) =>
      entry.id === pending.folderId ? { ...entry, itemCount: (entry.itemCount ?? 0) + 1 } : entry)
    if (selectedFolder.value?.id === pending.folderId) {
      // 条目顺序由服务端定，客户端不猜插位：直接重取这一夹
      await openFolder(selectedFolder.value)
    }
    undo.value = null
  } catch (cause) {
    undoError.value = errorTextOf(cause, '恢复收藏失败')
  } finally {
    undoing.value = false
  }
}

function dismissUndo(): void {
  undo.value = null
  undoError.value = ''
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
    createError.value = errorTextOf(cause, '收藏夹创建失败')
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
  TARGET_TYPE_LABELS,
  undo,
  undoing,
  undoError,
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
  background: var(--feige-bg);
  padding: 28rpx;
  box-sizing: border-box;

  &__retry { margin: 8rpx auto 0; width: 240rpx; }
  &__body { display: flex; flex-direction: column; gap: 22rpx; }
  &__create { display: flex; gap: 16rpx; }
  &__create-input {
    flex: 1; height: 80rpx; padding: 0 28rpx;
    background: var(--feige-surface);
    border: 1rpx solid var(--feige-border); border-radius: var(--feige-radius-md);
    font-size: calc(27rpx * var(--feige-font-scale, 1)); box-sizing: border-box; color: var(--feige-text);
  }
  &__create-btn {
    width: 220rpx; height: 80rpx; line-height: 80rpx; padding: 0;
    background: var(--feige-primary-grad); color: #fff;
    border: 0; border-radius: var(--feige-radius-md); font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600;
    &::after { border: 0; }
    &[disabled] { opacity: 0.45; }
  }
  &__create-error { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-danger); }
  &__undo {
    display: flex; align-items: center; gap: 18rpx;
    padding: 18rpx 24rpx; margin-bottom: 20rpx;
    background: var(--feige-surface); border: 1rpx solid var(--feige-border-strong);
    border-radius: var(--feige-radius-md);
  }
  &__undo-text { flex: 1; font-size: calc(25rpx * var(--feige-font-scale, 1)); color: var(--feige-text); }
  &__undo-action {
    font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-primary);
    &--busy { opacity: 0.55; }
  }
  &__undo-close { font-size: calc(30rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); padding: 0 8rpx; }
  &__list { display: flex; flex-direction: column; gap: 16rpx; }
  &__items { display: flex; flex-direction: column; gap: 16rpx; }
  &__items-head { display: flex; justify-content: space-between; align-items: center; gap: 16rpx; }
  &__items-title { font-size: calc(30rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__items-back { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-primary); font-weight: 600; }
  &__item-list { display: flex; flex-direction: column; gap: 12rpx; }
  &__item {
    background: var(--feige-surface);
    border: 1rpx solid var(--feige-border);
    border-radius: var(--feige-radius-md);
    padding: 22rpx 26rpx;
    display: flex; align-items: center; gap: 16rpx;
  }
  &__item-main { flex: 1; display: flex; flex-direction: column; gap: 8rpx; min-width: 0; }
  &__item-remove { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-danger); padding: 8rpx 0 8rpx 16rpx; flex-shrink: 0; }
  &__item-type { font-size: calc(22rpx * var(--feige-font-scale, 1)); color: var(--feige-primary); font-weight: 600; }
  &__item-id { font-size: calc(27rpx * var(--feige-font-scale, 1)); color: var(--feige-text); word-break: break-all; }
  &__item-time { font-size: calc(22rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__folder {
    background: var(--feige-surface);
    border: 1rpx solid var(--feige-border);
    border-radius: var(--feige-radius-lg);
    box-shadow: var(--feige-shadow-soft);
    padding: 30rpx;
    display: flex; align-items: center; gap: 16rpx;
    transition: transform 120ms ease;
    &:active { transform: scale(0.99); }
  }
  &__folder-main { flex: 1; display: flex; align-items: center; gap: 12rpx; min-width: 0; flex-wrap: wrap; }
  &__folder-name { font-size: calc(30rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__folder-badge {
    font-size: calc(20rpx * var(--feige-font-scale, 1)); font-weight: 600;
    color: var(--feige-primary); background: var(--feige-primary-soft);
    padding: 4rpx 16rpx; border-radius: var(--feige-radius-full);
  }
  &__folder-count { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__folder-time { font-size: calc(22rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); opacity: 0.8; }
  &__folder-manage { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-primary); font-weight: 600; padding: 8rpx 0 8rpx 12rpx; flex-shrink: 0; }
  &__empty {
    text-align: center; color: var(--feige-text-tertiary); font-size: calc(26rpx * var(--feige-font-scale, 1));
    padding: 56rpx 0; background: var(--feige-surface);
    border: 1rpx dashed var(--feige-border-strong); border-radius: var(--feige-radius-lg);
  }
}
</style>
