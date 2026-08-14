<template>
  <view>
    <view :style="{ display: 'flex', flexWrap: 'wrap' }">
      <view v-for="(item, i) in parseList(props.products)" :key="i"
        :style="{ width: (100 / (props.columns || 2)) + '%', padding: '8rpx', boxSizing: 'border-box' }"
        @tap="navigateTo(item.url)">
        <view style="background:#fff;border-radius:16rpx;overflow:hidden;box-shadow:0 2rpx 8rpx rgba(0,0,0,0.06)">
          <view :style="{ height: '240rpx', background: '#f5f5f5', display: 'flex', alignItems: 'center', justifyContent: 'center' }">
            <image v-if="item.image" :src="item.image" mode="aspectFill" style="width:100%;height:100%" />
            <text v-else style="font-size: 48rpx">📦</text>
          </view>
          <view style="padding: 16rpx">
            <text style="font-size: 26rpx; font-weight: 600; display: block; overflow: hidden; text-overflow: ellipsis; white-space: nowrap">{{ item.title }}</text>
            <view style="display: flex; align-items: center; justify-content: space-between; margin-top: 8rpx">
              <text v-if="props.showPrice" style="font-size: 30rpx; color: #ff4d4f; font-weight: bold">¥{{ item.price }}</text>
              <text v-if="props.showTag && item.tag" style="font-size: 20rpx; color: #ff4d4f; border: 1rpx solid #ff4d4f; padding: 2rpx 8rpx; border-radius: 4rpx">{{ item.tag }}</text>
            </view>
          </view>
        </view>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { parseList, navigateTo } from './composables'
// eslint-disable-next-line @typescript-eslint/no-explicit-any
const props = defineProps<{ block: any; props: Record<string, any> }>()
</script>
