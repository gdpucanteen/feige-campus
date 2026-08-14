<template>
  <view>
    <view v-if="props.layout === 'grid'" :style="{ display: 'flex', flexWrap: 'wrap' }">
      <view v-for="(item, i) in parseList(props.images)" :key="i"
        :style="{ width: (100 / (props.columns || 3)) + '%', padding: (props.gap||8) + 'rpx', boxSizing: 'border-box' }"
        @tap="navigateTo(item.url)">
        <image v-if="item.src" :src="item.src" :mode="props.mode || 'aspectFill'"
          :style="{ width: '100%', height: (props.height || 100) * 2 + 'rpx', borderRadius: (props.borderRadius || 8) * 2 + 'rpx' }" />
      </view>
    </view>
    <scroll-view v-else scroll-x :style="{ whiteSpace: 'nowrap' }">
      <view v-for="(item, i) in parseList(props.images)" :key="i"
        :style="{ display: 'inline-block', width: (props.height || 100) * 2 + 'rpx', height: (props.height || 100) * 2 + 'rpx', marginRight: (props.gap||8) * 2 + 'rpx' }"
        @tap="navigateTo(item.url)">
        <image v-if="item.src" :src="item.src" mode="aspectFill" style="width:100%;height:100%;border-radius:16rpx" />
      </view>
    </scroll-view>
  </view>
</template>

<script setup lang="ts">
import { parseList, navigateTo } from './composables'
// eslint-disable-next-line @typescript-eslint/no-explicit-any
const props = defineProps<{ block: any; props: Record<string, any> }>()
</script>
