/**
 * useVirtualList composable 单元测试
 * 覆盖虚拟列表索引计算、滚动处理、overscan
 */
import { describe, it, expect } from 'vitest'
import { ref } from 'vue'
import { useVirtualList } from './useVirtualList'

describe('useVirtualList', () => {
  it('totalHeight 应等于列表长度 * itemHeight', () => {
    const list = ref([1, 2, 3, 4, 5])
    const { totalHeight } = useVirtualList(list, { itemHeight: 100 })
    expect(totalHeight.value).toBe(500)
  })

  it('初始 startIndex 应为 0（含 overscan 但不小于 0）', () => {
    const list = ref(Array(100).fill(0))
    const { startIndex } = useVirtualList(list, { itemHeight: 50, overscan: 5 })
    expect(startIndex.value).toBe(0)
  })

  it('onScroll 应更新 scrollTop 并重算 startIndex', () => {
    const list = ref(Array(100).fill(0))
    const { startIndex, onScroll } = useVirtualList(list, { itemHeight: 50, overscan: 0 })
    onScroll({ detail: { scrollTop: 250 } })
    // 250 / 50 = 5, overscan=0, 所以 startIndex = 5
    expect(startIndex.value).toBe(5)
  })

  it('startIndex 不应为负数', () => {
    const list = ref(Array(100).fill(0))
    const { startIndex, onScroll } = useVirtualList(list, { itemHeight: 50, overscan: 10 })
    onScroll({ detail: { scrollTop: 100 } })
    // 100/50 = 2, 2 - 10 = -8, max(0, -8) = 0
    expect(startIndex.value).toBe(0)
  })

  it('endIndex 不应超过列表长度', () => {
    const list = ref(Array(10).fill(0))
    const { endIndex } = useVirtualList(list, { itemHeight: 50, viewportHeight: 600, overscan: 5 })
    expect(endIndex.value).toBeLessThanOrEqual(10)
  })

  it('visibleItems 应包含 index 和 offsetTop', () => {
    const list = ref(Array(20).fill(0))
    const { visibleItems } = useVirtualList(list, { itemHeight: 50, viewportHeight: 200, overscan: 0 })
    expect(visibleItems.value.length).toBeGreaterThan(0)
    expect(visibleItems.value[0].index).toBe(0)
    expect(visibleItems.value[0].offsetTop).toBe(0)
  })

  it('visibleData 应包含原始数据', () => {
    const list = ref(['a', 'b', 'c', 'd', 'e'])
    const { visibleData } = useVirtualList(list, { itemHeight: 100, viewportHeight: 200, overscan: 0 })
    expect(visibleData.value[0].data).toBe('a')
  })

  it('offsetY 应等于 startIndex * itemHeight', () => {
    const list = ref(Array(100).fill(0))
    const { offsetY, onScroll } = useVirtualList(list, { itemHeight: 50, overscan: 0 })
    onScroll({ detail: { scrollTop: 200 } })
    // startIndex = 4, offsetY = 4 * 50 = 200
    expect(offsetY.value).toBe(200)
  })

  it('overscan 应增加渲染的项数', () => {
    const list = ref(Array(100).fill(0))
    const { visibleItems: withOverscan } = useVirtualList(list, { itemHeight: 50, viewportHeight: 200, overscan: 5 })
    const { visibleItems: noOverscan } = useVirtualList(list, { itemHeight: 50, viewportHeight: 200, overscan: 0 })
    expect(withOverscan.value.length).toBeGreaterThan(noOverscan.value.length)
  })
})
