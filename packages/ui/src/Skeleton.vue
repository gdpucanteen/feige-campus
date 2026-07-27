<template>
  <div class="skeleton-container" :class="{ animated }">
    <div v-if="avatar" class="skeleton-avatar" />
    <div class="skeleton-content">
      <div
        v-for="i in rows"
        :key="i"
        class="skeleton-line"
        :style="{
          width: i === rows ? '60%' : typeof width === 'number' ? `${width}px` : width,
        }"
      />
    </div>
  </div>
</template>

<script setup lang="ts">
import type { SkeletonProps } from './types'

withDefaults(defineProps<SkeletonProps>(), {
  rows: 3,
  avatar: false,
  animated: true,
  width: '100%',
})
</script>

<style scoped>
.skeleton-container {
  display: flex;
  gap: 12px;
  padding: 16px;
}
.skeleton-avatar {
  width: 40px;
  height: 40px;
  border-radius: 50%;
  background: #e5e7eb;
  flex-shrink: 0;
}
.skeleton-content {
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.skeleton-line {
  height: 14px;
  border-radius: 4px;
  background: #e5e7eb;
}
.animated .skeleton-avatar,
.animated .skeleton-line {
  background: linear-gradient(90deg, #e5e7eb 25%, #f3f4f6 50%, #e5e7eb 75%);
  background-size: 200% 100%;
  animation: skeleton-loading 1.5s infinite;
}
@keyframes skeleton-loading {
  0% { background-position: 200% 0; }
  100% { background-position: -200% 0; }
}
</style>
