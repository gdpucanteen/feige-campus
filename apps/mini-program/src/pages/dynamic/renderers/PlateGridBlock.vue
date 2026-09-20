<template>
  <view :style="getWrapperStyle(p)">
    <view class="plate-grid" :style="{ gridTemplateColumns: `repeat(${toPositiveInt(p.columns, 3, 6)}, 1fr)` }">
      <view
        v-for="item in list"
        :key="item.plateId || item.id"
        class="plate-grid__item t-press"
        hover-class="h-card" :hover-start-time="0" :hover-stay-time="90" @tap="goPlate(item.plateId || item.id)">
        <view class="plate-grid__icon" :style="{ background: item.iconColor || '#4f46e5' }">
          <text>{{ item.icon || '📝' }}</text>
        </view>
        <text class="plate-grid__name">{{ item.plateName || item.name || '板块' }}</text>
        <text v-if="p.showPostNum" class="plate-grid__count">{{ item.postCount || 0 }}帖</text>
        <text
          v-if="p.showJoinBtn"
          class="plate-grid__join t-press"
          :class="{ 'plate-grid__join--joined': item.joined }"
          hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap.stop="toggleJoin(item)">{{ item.joined ? '已关注' : '关注' }}</text>
      </view>
    </view>
    <view v-if="!list.length" class="plate-empty">
      <text>暂无板块</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, onMounted, computed } from 'vue'
import Taro from '@tarojs/taro'
import { contentApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { getWrapperStyle, toPositiveInt } from './composables'

interface PlateItem {
  plateId?: string
  id?: string
  plateName?: string
  name?: string
  icon?: string
  iconColor?: string
  postCount?: number
  joined?: boolean
}

const props = defineProps<{ block: { id: string; type: string; props: Record<string, unknown> }; props: Record<string, unknown> }>()
const p = computed(() => props.props || props.block?.props || {})
const list = ref<PlateItem[]>([])
const auth = useAuthStore()

const goPlate = (id?: string) => {
  if (id && /^[a-zA-Z0-9\-_]+$/.test(id)) {
    Taro.navigateTo({ url: `/pages/choose-plate/index?plateId=${id}` })
  }
}

const toggleJoin = async (item: PlateItem) => {
  const id = item.plateId || item.id
  if (!id) return
  try {
    // BUG-30修复: 后端为 toggle 语义并返回 boolean（操作后的真实加入状态），
    // 此前忽略返回值、本地取反 item.joined（初始恒 undefined），已加入用户点击后显示状态完全相反
    item.joined = await contentApi.toggleJoinPlate(id)
  } catch {
    Taro.showToast({ title: '操作失败', icon: 'none' })
  }
}

onMounted(async () => {
  try {
    const res = await contentApi.getPlates(auth.schoolId)
    list.value = (res as PlateItem[]) || []
  } catch {
    list.value = []
  }
})
</script>

<style scoped>
.plate-grid { display: grid; gap: 16rpx; }
.plate-grid__item { background: var(--bg-card); border-radius: 16rpx; padding: 24rpx 16rpx; text-align: center; }
.plate-grid__icon { width: 80rpx; height: 80rpx; border-radius: 50%; display: flex; align-items: center; justify-content: center; margin: 0 auto 12rpx; font-size: var(--fs-40); }
.plate-grid__name { font-size: var(--fs-26); color: var(--text-primary); display: block; font-weight: 600; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.plate-grid__count { font-size: var(--fs-22); color: var(--text-tertiary); display: block; margin-top: 4rpx; }
.plate-grid__join { font-size: var(--fs-22); color: var(--accent); border: 2rpx solid var(--accent); border-radius: 20rpx; padding: 4rpx 16rpx; display: inline-block; margin-top: 8rpx; }
.plate-grid__join--joined { color: var(--text-tertiary); border-color: var(--separator); }
.plate-empty { text-align: center; padding: 40rpx; color: var(--text-disabled); font-size: var(--fs-26); }
</style>
