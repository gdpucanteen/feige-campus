<template>
  <!-- 游标分页的页码式翻页条（2026-11-28 运营反馈）：
       底层是游标分页（契约禁页码分页），这里给运营的是"每页条数 + 上一页/下一页"的
       页码体验：向后翻越过已加载末端才续拉（useCursorList.setPage 自带续拉与护栏），
       向前翻纯内存切片，刷新后的位置恢复由页面用 URL 查询串承接。 -->
  <div class="v2-cursor-pager">
    <span class="v2-cursor-pager__size">
      <span class="v2-cursor-pager__label">{{ t('admin.v2.common.pageSizeLabel') }}</span>
      <el-select :model-value="limit" size="small" :disabled="disabled" class="v2-cursor-pager__select"
                 @update:model-value="emit('update:limit', Number($event))">
        <el-option v-for="size in PAGE_SIZES" :key="size" :value="size" :label="String(size)" />
      </el-select>
    </span>
    <el-button size="small" :disabled="disabled || page <= 1" @click="emit('update:page', page - 1)">
      {{ t('admin.v2.common.prevPage') }}
    </el-button>
    <el-button size="small" :disabled="disabled || !hasNext" @click="emit('update:page', page + 1)">
      {{ t('admin.v2.common.nextPage') }}
    </el-button>
    <span class="v2-cursor-pager__meta">{{ rangeText }}</span>
  </div>
</template>

<script setup lang="ts">
/**
 * 列表翻页条：每页 10/15/20/30/50/100 + 上一页/下一页 + 已加载进度。
 * 与 useCursorList 的 page/limit/pagedRows 三件套配套；不接它的页面不受影响。
 */
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'

const PAGE_SIZES = [10, 15, 20, 30, 50, 100] as const

const props = defineProps<{
  page: number
  limit: number
  loadedCount: number
  hasMore: boolean
  loading?: boolean
}>()

const emit = defineEmits<{
  'update:page': [next: number]
  'update:limit': [next: number]
}>()

const { t } = useI18n()

const disabled = computed(() => props.loading === true)

/** 是否还有下一页：已加载行数还没填满当前页的余量，或服务端明确说还有更多。 */
const hasNext = computed(() => props.page * props.limit < props.loadedCount || props.hasMore)

const rangeText = computed(() => {
  const start = props.loadedCount === 0 ? 0 : (props.page - 1) * props.limit + 1
  const end = Math.min(props.page * props.limit, props.loadedCount)
  const base = t('admin.v2.common.pageRange', { start, end, total: props.loadedCount })
  return props.hasMore ? `${base} · ${t('admin.v2.common.hasMoreBehind')}` : base
})
</script>

<style scoped>
.v2-cursor-pager {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  justify-content: flex-end;
  padding-top: 12px;
}
.v2-cursor-pager__size {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
.v2-cursor-pager__label {
  color: var(--el-text-color-secondary);
  font-size: 12px;
}
.v2-cursor-pager__select {
  width: 72px;
}
.v2-cursor-pager__meta {
  color: var(--el-text-color-secondary);
  font-size: 12px;
}
</style>
