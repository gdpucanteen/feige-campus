<template>
  <FeigeBottomSheet :visible="visible" :title="t('mini.favoriteSheet.title')" @close="emit('close')">
    <view class="ff-sheet">
      <view v-if="loading" class="ff-sheet__hint">{{ t('mini.favoriteSheet.loading') }}</view>
      <template v-else>
        <view v-if="error" class="ff-sheet__error">{{ error }}</view>
        <view v-if="!folders.length && !creating" class="ff-sheet__hint">{{ t('mini.favoriteSheet.empty') }}</view>
        <view
          v-for="folder in folders"
          :key="folder.id"
          class="ff-sheet__row feige-press"
          @tap="pick(folder.id, folder.name)"
        >
          <text class="ff-sheet__name">{{ folder.name }}</text>
          <text class="ff-sheet__count">{{ folder.itemCount }}</text>
        </view>
        <view v-if="!creating" class="ff-sheet__row ff-sheet__row--action feige-press" @tap="creating = true">
          <text class="ff-sheet__name">{{ t('mini.favoriteSheet.createNew') }}</text>
        </view>
        <view v-else class="ff-sheet__create">
          <input v-model="newName" placeholder-class="feige-ph"
            cursor-spacing="20"
            class="ff-sheet__input"
            type="text"
            :maxlength="32"
            :placeholder="t('mini.favoriteSheet.namePlaceholder')"
          />
          <view class="ff-sheet__create-actions">
            <view class="ff-sheet__btn feige-press" @tap="cancelCreate">{{ t('mini.common.cancel') }}</view>
            <view
              class="ff-sheet__btn ff-sheet__btn--primary feige-press"
              :class="{ 'ff-sheet__btn--disabled': submitting || !newName.trim() }"
              @tap="confirmCreate"
            >
              {{ t('mini.tpl.create-and-save') }}
            </view>
          </view>
        </view>
      </template>
    </view>
  </FeigeBottomSheet>
</template>

<script setup lang="ts">
/**
 * 收藏夹选择面板（审计 P3-5）：此前「收藏」直接落进第一个收藏夹、无选夹入口，
 * 多收藏夹用户看到的是静默的错误落点。本面板在收藏前显式让用户选夹或新建。
 *
 * <p>纯展示 + 取数：不直接发起「加入收藏」，由调用方在 {@code select} 回调里执行，
 * 这样两个入口（feed 卡片 / 内容详情）能复用同一面板而各自持有自己的目标 id 与统计更新。
 */
import { ref, watch } from 'vue'
import FeigeBottomSheet from './FeigeBottomSheet.vue'
import { createFavoriteFolder, listFavoriteFolders } from '../../services/api/content'
import { errorTextOf } from './page-utils'
import { useMiniI18n } from '../../i18n'

const { t } = useMiniI18n()

interface Folder { id: string; name: string; itemCount: number; isDefault?: boolean }

const props = defineProps<{ visible: boolean }>()
const emit = defineEmits<{ close: []; select: [folderId: string, folderName: string] }>()

const loading = ref(false)
const error = ref('')
const folders = ref<Folder[]>([])
const creating = ref(false)
const newName = ref('')
const submitting = ref(false)

async function reload(): Promise<void> {
  loading.value = true
  error.value = ''
  try {
    const page = await listFavoriteFolders({ limit: 50 })
    folders.value = page.items as Folder[]
  } catch (cause) {
    error.value = errorTextOf(cause, t('mini.tpl.failed-to-load-folders'))
  } finally {
    loading.value = false
  }
}

watch(
  () => props.visible,
  (nowVisible) => {
    if (!nowVisible) return
    creating.value = false
    newName.value = ''
    void reload()
  },
)

function pick(folderId: string, folderName: string): void {
  if (submitting.value) return
  emit('select', folderId, folderName)
}

function cancelCreate(): void {
  creating.value = false
  newName.value = ''
}

async function confirmCreate(): Promise<void> {
  const name = newName.value.trim()
  if (!name || submitting.value) return
  submitting.value = true
  error.value = ''
  try {
    const folder = await createFavoriteFolder({ name })
    emit('select', folder.id, folder.name)
    creating.value = false
    newName.value = ''
  } catch (cause) {
    error.value = errorTextOf(cause, t('mini.tpl.failed-to-create-folder'))
  } finally {
    submitting.value = false
  }
}

defineExpose({ loading, error, folders, creating, newName, submitting, reload, pick, confirmCreate, cancelCreate })
</script>

<style lang="scss">
.ff-sheet { display: flex; flex-direction: column; gap: 8rpx; padding-top: 8rpx; }
.ff-sheet__hint { padding: 24rpx 8rpx; color: var(--feige-text-tertiary); font-size: calc(26rpx * var(--feige-font-scale, 1)); }
.ff-sheet__error { padding: 16rpx 8rpx; color: var(--feige-danger-text); font-size: calc(26rpx * var(--feige-font-scale, 1)); }
.ff-sheet__row {
  display: flex; align-items: center; justify-content: space-between;
  padding: 26rpx 12rpx; border-bottom: var(--feige-divider-width) solid var(--feige-divider-color);
  &:active { background: var(--feige-surface-muted); }
}
.ff-sheet__row--action .ff-sheet__name { color: var(--feige-primary); font-weight: 600; }
.ff-sheet__name { font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-text); }
.ff-sheet__count { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.ff-sheet__create { display: flex; flex-direction: column; gap: 16rpx; padding: 8rpx 12rpx 4rpx; }
.ff-sheet__input {
  height: 88rpx; padding: 0 24rpx; border-radius: var(--feige-radius-md);
  background: var(--feige-field-bg); color: var(--feige-text);
  font-size: calc(28rpx * var(--feige-font-scale, 1));
}
.ff-sheet__create-actions { display: flex; gap: 16rpx; }
.ff-sheet__btn {
  flex: 1; text-align: center; padding: 26rpx 0; border-radius: var(--feige-radius-full);
  background: var(--feige-surface-muted); color: var(--feige-text);
  font-size: calc(28rpx * var(--feige-font-scale, 1));
}
.ff-sheet__btn--primary { background: var(--feige-cta); color: var(--feige-on-cta); font-weight: 600; }
.ff-sheet__btn--disabled { opacity: 0.5; }
</style>
