<template>
  <text class="lowcode-badge" :class="`lowcode-badge--${tone}`">{{ text }}</text>
</template>

<script setup lang="ts">
defineProps<{
  text: string
  tone: string
}>()
</script>

<style>
.lowcode-badge {
  display: inline-flex;
  align-items: center;
  padding: 2rpx 12rpx;
  border-radius: 8rpx;
  font-size: calc(22rpx * var(--feige-font-scale, 1));
  line-height: 1.5;
}
.lowcode-badge--neutral {
  background: #f0f2f5;
  color: #606266;
}
.lowcode-badge--primary {
  background: rgba(22, 119, 255, 0.12);
  color: #1677ff;
}
.lowcode-badge--success {
  background: rgba(82, 196, 26, 0.12);
  color: #52c41a;
}
.lowcode-badge--warning {
  background: rgba(250, 173, 20, 0.14);
  color: #d48806;
}
.lowcode-badge--danger {
  background: rgba(255, 77, 79, 0.12);
  color: #ff4d4f;
}
</style>
