/**
 * 虚拟列表 composable — 大量数据时只渲染可见区域的元素
 * 适用于：帖子列表、评论列表、消息列表等长列表场景
 */
import { ref, computed, type Ref } from 'vue'

export interface UseVirtualListOptions {
  /** 每项预估高度（rpx） */
  itemHeight: number
  /** 可视区域高度（rpx），不传则动态计算 */
  viewportHeight?: number
  /** 上下额外渲染的项数（overscan），默认 5 */
  overscan?: number
}

export interface VirtualListItem {
  index: number
  offsetTop: number
}

export function useVirtualList<T>(
  list: Ref<T[]>,
  options: UseVirtualListOptions,
) {
  const { itemHeight, viewportHeight, overscan = 5 } = options
  const scrollTop = ref(0)

  const totalHeight = computed(() => list.value.length * itemHeight)

  const startIndex = computed(() => {
    const idx = Math.floor(scrollTop.value / itemHeight) - overscan
    return Math.max(0, idx)
  })

  const endIndex = computed(() => {
    const vh = viewportHeight || 600
    const visibleCount = Math.ceil(vh / itemHeight)
    const idx = startIndex.value + visibleCount + overscan * 2
    return Math.min(list.value.length, idx)
  })

  const visibleItems = computed<VirtualListItem[]>(() => {
    const items: VirtualListItem[] = []
    for (let i = startIndex.value; i < endIndex.value; i++) {
      items.push({ index: i, offsetTop: i * itemHeight })
    }
    return items
  })

  const offsetY = computed(() => startIndex.value * itemHeight)

  const onScroll = (e: { detail: { scrollTop: number } }) => {
    scrollTop.value = e.detail.scrollTop
  }

  return {
    totalHeight,
    visibleItems,
    visibleData: computed(() =>
      visibleItems.value.map(item => ({
        ...item,
        data: list.value[item.index],
      })),
    ),
    offsetY,
    startIndex,
    endIndex,
    onScroll,
  }
}
