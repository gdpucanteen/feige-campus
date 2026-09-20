<template>
  <view class="cf-page">
    <CustomNavBar :title="t('收藏夹')" show-back />

    <!-- 文件夹列表视图 -->
    <view v-if="!currentFolder">
      <!-- 新建 -->
      <view class="cf-page__create">
        <input v-model="newName" class="cf-page__create-input" :placeholder="t('新建收藏夹名称')" :maxlength="50" />
        <text class="cf-page__create-btn t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="handleCreate">{{ t('新建') }}</text>
      </view>

      <view v-if="loading" class="cf-page__loading">
        <Skeleton :loading="true" type="default" :count="3" />
      </view>
      <view v-else-if="folders.length === 0" class="cf-page__empty">
        <view class="medal"><view class="fi fi--xl fi-grid" /></view>
        <text class="cf-page__empty-text">{{ t('还没有收藏夹，创建一个吧') }}</text>
      </view>
      <view v-else class="cf-page__list">
        <view v-for="f in folders" :key="f.id" class="cf-page__folder t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="openFolder(f)">
          <view class="cf-page__folder-info">
            <view class="cf-page__folder-name u-inline-row"><view class="fi fi--xs fi-folder" /><text>{{ f.name }}</text></view>
            <text class="cf-page__folder-count">{{ f.count }} {{ t('篇内容') }}</text>
          </view>
          <view class="cf-page__folder-actions">
            <text class="cf-page__folder-action t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap.stop="handleRename(f)">✏️</text>
            <text class="cf-page__folder-action t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap.stop="handleDelete(f)">🗑️</text>
          </view>
        </view>
      </view>
    </view>

    <!-- 夹内内容视图 -->
    <view v-else>
      <view class="cf-page__folder-head">
        <text class="cf-page__folder-back t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="closeFolder">‹ {{ t('返回') }}</text>
        <text class="cf-page__folder-title">{{ currentFolder.name }}</text>
      </view>
      <view v-if="loadingItems" class="cf-page__loading">
        <Skeleton :loading="true" type="post-list" :count="3" />
      </view>
      <view v-else-if="items.length === 0" class="cf-page__empty">
        <view class="medal"><view class="fi fi--xl fi-inbox" /></view>
        <text class="cf-page__empty-text">{{ t('文件夹还是空的') }}</text>
      </view>
      <view v-else class="cf-page__items">
        <view v-for="post in items" :key="post.contentId" class="cf-page__item">
          <view class="cf-page__item-body t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="goDetail(post.contentId)">
            <text class="cf-page__item-title">{{ post.title || post.contentText?.slice(0, 30) }}</text>
            <text class="cf-page__item-meta">👍 {{ post.upNum || 0 }} · 💬 {{ post.commentNum || 0 }}</text>
          </view>
          <text class="cf-page__item-remove t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap.stop="handleRemoveItem(post.contentId)">移除</text>
        </view>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import Taro, { useDidShow } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import Skeleton from '@/components/Skeleton.vue'
import { collectFolderApi } from '@/services/api'
import type { CollectFolderRow } from '@/services/api/collectFolder'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const auth = useAuthStore()

const folders = ref<CollectFolderRow[]>([])
const loading = ref(false)
const newName = ref('')

// 夹内内容态
const currentFolder = ref<CollectFolderRow | null>(null)
const items = ref<Array<{ contentId: string; title?: string; contentText?: string; upNum?: number; commentNum?: number }>>([])
const loadingItems = ref(false)

useDidShow(() => {
  if (!auth.isAuthenticated) {
    Taro.showToast({ title: t('请先登录'), icon: 'none' })
    setTimeout(() => Taro.navigateBack(), 800)
    return
  }
  loadFolders()
})

const loadFolders = async () => {
  loading.value = true
  try {
    folders.value = (await collectFolderApi.list()) || []
  } catch {
    Taro.showToast({ title: t('加载失败'), icon: 'none' })
  } finally {
    loading.value = false
  }
}

const handleCreate = async () => {
  const name = newName.value.trim()
  if (!name) { Taro.showToast({ title: t('请输入名称'), icon: 'none' }); return }
  try {
    await collectFolderApi.create(name)
    newName.value = ''
    loadFolders()
    Taro.showToast({ title: t('创建成功'), icon: 'success', duration: 800 })
  } catch (e) {
    Taro.showToast({ title: (e as Error)?.message || t('创建失败'), icon: 'none' })
  }
}

const handleRename = (f: CollectFolderRow) => {
  // 小程序基础库支持 showModal editable 输入，但 Taro 类型定义未暴露，此处断言
  Taro.showModal({
    title: t('重命名收藏夹'),
    editable: true,
    placeholderText: f.name,
    success: async (res) => {
      const { confirm, content } = res as unknown as { confirm: boolean; content?: string }
      if (!confirm || !content?.trim()) return
      try {
        await collectFolderApi.rename(f.id, content.trim())
        loadFolders()
      } catch (e) {
        Taro.showToast({ title: (e as Error)?.message || t('操作失败'), icon: 'none' })
      }
    },
  } as Taro.showModal.Option)
}

const handleDelete = (f: CollectFolderRow) => {
  Taro.showModal({
    title: t('删除收藏夹'),
    content: t('确定删除该收藏夹吗？夹内收藏将一并移除'),
    success: async (res) => {
      if (!res.confirm) return
      try {
        await collectFolderApi.delete(f.id)
        loadFolders()
      } catch (e) {
        Taro.showToast({ title: (e as Error)?.message || t('操作失败'), icon: 'none' })
      }
    },
  })
}

const openFolder = (f: CollectFolderRow) => {
  currentFolder.value = f
  loadItems()
}

const closeFolder = () => {
  currentFolder.value = null
  items.value = []
}

const loadItems = async () => {
  if (!currentFolder.value) return
  loadingItems.value = true
  try {
    const res = await collectFolderApi.contents(currentFolder.value.id, 1, 50) as unknown as { list?: typeof items.value }
    items.value = res?.list || []
  } catch {
    items.value = []
  } finally {
    loadingItems.value = false
  }
}

const handleRemoveItem = async (contentId: string) => {
  if (!currentFolder.value) return
  try {
    await collectFolderApi.removeItem(currentFolder.value.id, contentId)
    items.value = items.value.filter(i => i.contentId !== contentId)
  } catch {
    Taro.showToast({ title: t('操作失败'), icon: 'none' })
  }
}

const goDetail = (contentId: string) => {
  if (contentId) Taro.navigateTo({ url: `/pages/content-detail/index?id=${contentId}` })
}
</script>

<style lang="scss">
.cf-page { min-height: 100vh; background: var(--bg-primary); padding-bottom: 40rpx; }

.cf-page__create { display: flex; align-items: center; gap: 16rpx; padding: 16rpx 24rpx; }
.cf-page__create-input { flex: 1; height: 72rpx; background: var(--bg-card); border-radius: 12rpx; padding: 0 24rpx; font-size: var(--fs-28); }
.cf-page__create-btn { color: var(--accent); font-size: var(--fs-28); font-weight: 600; padding: 8rpx 12rpx; }

.cf-page__loading { padding: 16rpx; }
.cf-page__list, .cf-page__items { padding: 8rpx 24rpx; }

.cf-page__folder {
  display: flex; align-items: center; justify-content: space-between;
  background: var(--bg-card); border-radius: 16rpx; padding: 28rpx 24rpx; margin-bottom: 12rpx;
}
.cf-page__folder-info { display: flex; flex-direction: column; gap: 6rpx; }
.cf-page__folder-name { font-size: var(--fs-30); font-weight: 600; color: var(--text-primary); }
.cf-page__folder-count { font-size: var(--fs-22); color: var(--text-tertiary); }
.cf-page__folder-actions { display: flex; gap: 20rpx; }
.cf-page__folder-action { font-size: var(--fs-30); padding: 8rpx; }

.cf-page__folder-head { display: flex; align-items: center; gap: 16rpx; padding: 20rpx 24rpx; }
.cf-page__folder-back { font-size: var(--fs-28); color: var(--accent); }
.cf-page__folder-title { font-size: var(--fs-30); font-weight: 600; color: var(--text-primary); }

.cf-page__item {
  display: flex; align-items: center; justify-content: space-between;
  background: var(--bg-card); border-radius: 12rpx; padding: 24rpx; margin-bottom: 12rpx;
}
.cf-page__item-body { flex: 1; display: flex; flex-direction: column; gap: 6rpx; }
.cf-page__item-title { font-size: var(--fs-28); color: var(--text-primary); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.cf-page__item-meta { font-size: var(--fs-22); color: var(--text-tertiary); }
.cf-page__item-remove { font-size: var(--fs-24); color: var(--danger); padding: 8rpx 16rpx; }

.cf-page__empty {
  display: flex; flex-direction: column; align-items: center;
  padding: 120rpx 0;
}
.cf-page__empty-text { font-size: var(--fs-26); color: var(--text-tertiary); margin-top: 16rpx; }

/* 暗色不再单列覆盖块：基样式已令牌化，由 app.scss 的 :root/.theme-dark 双通道切换。 */
</style>
