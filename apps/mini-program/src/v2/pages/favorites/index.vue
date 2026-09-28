<template>
  <view class="v2-fav">
    <view v-if="state === 'loading'" class="v2-fav__phase">加载中…</view>

    <view v-else-if="state === 'error'" class="v2-fav__phase v2-fav__phase--error">
      <text>{{ errorText }}</text>
      <button class="v2-fav__retry" @tap="load">重试</button>
    </view>

    <view v-else class="v2-fav__body">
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
          </view>
          <text class="v2-fav__folder-count">{{ folder.itemCount }} 条内容</text>
          <text class="v2-fav__folder-time">{{ formatDateTime(folder.createdAt) }}</text>
        </view>
      </view>

      <!-- 条目列表：item = FavoriteItem（targetType/targetId/createdAt，契约无目标摘要字段） -->
      <view v-if="selectedFolder" class="v2-fav__items">
        <view class="v2-fav__items-head">
          <text class="v2-fav__items-title">{{ selectedFolder.name }} 的条目</text>
          <text class="v2-fav__items-back" @tap="closeFolder">返回收藏夹</text>
        </view>
        <view v-if="folderItemsLoading" class="v2-fav__more">条目加载中…</view>
        <view v-else-if="folderItemsError" class="v2-fav__more v2-fav__more--error" @tap="openFolder(selectedFolder)">{{ folderItemsError }} · 点击重试</view>
        <view v-else-if="folderItems.length === 0" class="v2-fav__empty">该收藏夹还没有条目</view>
        <view v-else class="v2-fav__item-list">
          <view v-for="item in folderItems" :key="item.id" class="v2-fav__item">
            <text class="v2-fav__item-type">{{ TARGET_TYPE_LABELS[item.targetType] ?? item.targetType }}</text>
            <text class="v2-fav__item-id">目标：{{ item.targetId }}</text>
            <text class="v2-fav__item-time">收藏于 {{ formatDateTime(item.createdAt) }}</text>
          </view>
        </view>
        <view v-if="folderItemsLoadingMore" class="v2-fav__more">正在加载更多条目…</view>
        <view v-else-if="folderItemsHasMore" class="v2-fav__more" @tap="loadMoreItems">加载更多条目</view>
      </view>

      <view v-if="loadingMore" class="v2-fav__more">正在加载更多…</view>
      <view v-else-if="moreError" class="v2-fav__more v2-fav__more--error" @tap="loadMore">{{ moreError }} · 点击重试</view>
      <view v-else-if="hasMore" class="v2-fav__more" @tap="loadMore">加载更多</view>
      <view v-else-if="folders.length > 0" class="v2-fav__more v2-fav__more--end">没有更多收藏夹了</view>
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：我的收藏（收藏夹 + 夹内条目）。
 * 契约事实：/api/v2/favorites/folders 列表/新建；/favorites/folders/{id}/items 已有
 * 列出（GET，游标分页，仅自己的夹）与加入（POST）。item 形状 = FavoriteItem
 * （targetType: CONTENT|COMMENT|LISTING|COURSE / targetId / createdAt），契约没有目标
 * 摘要字段，页面只渲染类型/ID/时间，不发明摘要；空夹与加载失败都如实展示。
 */
import { onMounted, ref } from 'vue'
import { createFavoriteFolder, listFavoriteFolders, listFavoriteItems } from '../../services/api/content'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'
import { errorTextOf, formatDateTime, type PagePhase } from '../shared/page-utils'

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
    errorText.value = errorTextOf(cause, '收藏夹加载失败')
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
  try {
    const page = await listFavoriteItems(folder.id, { limit: 20 })
    folderItems.value = page.items
    folderItemsCursor.value = page.nextCursor
    folderItemsHasMore.value = page.hasMore && page.nextCursor !== null
  } catch (cause) {
    folderItemsError.value = errorTextOf(cause, '收藏条目加载失败')
  } finally {
    folderItemsLoading.value = false
  }
}

async function loadMoreItems(): Promise<void> {
  const folder = selectedFolder.value
  if (!folder || !folderItemsCursor.value || folderItemsLoadingMore.value) return
  folderItemsLoadingMore.value = true
  folderItemsError.value = ''
  try {
    const page = await listFavoriteItems(folder.id, { limit: 20, cursor: folderItemsCursor.value })
    folderItems.value = [...folderItems.value, ...page.items]
    folderItemsCursor.value = page.nextCursor
    folderItemsHasMore.value = page.hasMore && page.nextCursor !== null
  } catch (cause) {
    folderItemsError.value = errorTextOf(cause, '加载更多条目失败')
  } finally {
    folderItemsLoadingMore.value = false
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
  background: #f5f6fa;
  padding: 32rpx;
  box-sizing: border-box;

  &__phase {
    padding: 120rpx 0; text-align: center; color: #666;
    display: flex; flex-direction: column; gap: 24rpx; align-items: center;
    &--error { color: #d03050; }
  }
  &__body { display: flex; flex-direction: column; gap: 20rpx; }
  &__create { display: flex; gap: 16rpx; }
  &__create-input {
    flex: 1; height: 76rpx; padding: 0 24rpx;
    border: 2rpx solid #e5e6eb; border-radius: 12rpx; font-size: 28rpx; box-sizing: border-box;
    background: #fff;
  }
  &__create-btn {
    width: 200rpx; height: 76rpx; line-height: 76rpx; padding: 0;
    background: #4f46e5; color: #fff; border-radius: 12rpx; font-size: 26rpx;
    &[disabled] { opacity: 0.5; }
  }
  &__create-error { font-size: 24rpx; color: #d03050; }
  &__list { display: flex; flex-direction: column; gap: 16rpx; }
  &__items { display: flex; flex-direction: column; gap: 16rpx; }
  &__items-head { display: flex; justify-content: space-between; align-items: center; gap: 16rpx; }
  &__items-title { font-size: 30rpx; font-weight: 600; color: #1f2329; }
  &__items-back { font-size: 24rpx; color: #4f46e5; }
  &__item-list { display: flex; flex-direction: column; gap: 12rpx; }
  &__item { background: #fff; border-radius: 12rpx; padding: 20rpx 24rpx; display: flex; flex-direction: column; gap: 8rpx; }
  &__item-type { font-size: 22rpx; color: #4f46e5; }
  &__item-id { font-size: 28rpx; color: #1f2329; }
  &__item-time { font-size: 22rpx; color: #8f959e; }
  &__folder {
    background: #fff; border-radius: 16rpx; padding: 28rpx 32rpx;
    display: flex; align-items: center; gap: 16rpx;
  }
  &__folder-main { flex: 1; display: flex; align-items: center; gap: 12rpx; min-width: 0; }
  &__folder-name { font-size: 30rpx; font-weight: 600; color: #1f2329; }
  &__folder-badge {
    font-size: 20rpx; color: #4f46e5; background: #eef0ff;
    padding: 2rpx 12rpx; border-radius: 14rpx;
  }
  &__folder-count { font-size: 24rpx; color: #8f959e; }
  &__folder-time { font-size: 22rpx; color: #c9cdd4; }
  &__empty { text-align: center; color: #8f959e; font-size: 26rpx; padding: 48rpx 0; background: #fff; border-radius: 16rpx; }
  &__more { padding: 24rpx 0; text-align: center; color: #8f959e; font-size: 24rpx;
    &--error { color: #d03050; }
    &--end { color: #c9cdd4; }
  }
  &__retry { margin: 0 48rpx; background: #4f46e5; color: #fff; border-radius: 12rpx; font-size: 28rpx; }
}
</style>
