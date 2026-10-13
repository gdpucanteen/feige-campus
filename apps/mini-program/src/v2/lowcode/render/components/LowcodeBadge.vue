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
  border-radius: var(--feige-radius-full);
  font-size: calc(22rpx * var(--feige-font-scale, 1));
  line-height: 1.5;
}
.lowcode-badge--neutral {
  background: var(--feige-surface-muted);
  color: var(--feige-text-secondary);
}
.lowcode-badge--primary {
  background: var(--feige-primary-soft);
  color: var(--feige-primary);
}
.lowcode-badge--success {
  background: var(--feige-success-bg);
  color: var(--feige-success);
}
.lowcode-badge--warning {
  background: var(--feige-warning-bg);
  color: var(--feige-warning);
}
.lowcode-badge--danger {
  background: var(--feige-danger-bg);
  color: var(--feige-danger);
}
</style>
