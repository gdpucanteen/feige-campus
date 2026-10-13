<template>
  <view class="lowcode-divider" :class="`lowcode-divider--${orientation}`" />
</template>

<script setup lang="ts">
defineProps<{
  orientation: string
}>()
</script>

<style>
.lowcode-divider--horizontal {
  width: 100%;
  height: 1rpx;
  background: var(--feige-border);
}
.lowcode-divider--vertical {
  width: 1rpx;
  height: 100%;
  background: var(--feige-border);
}
</style>
