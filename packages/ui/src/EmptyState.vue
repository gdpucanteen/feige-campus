<template>
  <div class="empty-state">
    <div class="empty-icon">
      <span v-if="icon === 'empty'">📭</span>
      <span v-else-if="icon === 'error'">❌</span>
      <span v-else-if="icon === 'network'">🌐</span>
      <span v-else-if="icon === 'search'">🔍</span>
      <span v-else>📭</span>
    </div>
    <p class="empty-description">{{ description }}</p>
    <button v-if="actionText" class="empty-action" @click="$emit('action')">
      {{ actionText }}
    </button>
  </div>
</template>

<script setup lang="ts">
import type { EmptyStateProps } from './types'

withDefaults(defineProps<EmptyStateProps>(), {
  description: '暂无数据',
  icon: 'empty',
  actionText: '',
})

defineEmits<{ action: [] }>()
</script>

<style scoped>
.empty-state {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  padding: 48px 16px;
}
.empty-icon {
  font-size: 48px;
  margin-bottom: 16px;
}
.empty-description {
  color: #9ca3af;
  font-size: 14px;
  margin-bottom: 16px;
}
.empty-action {
  padding: 8px 20px;
  background: var(--feige-primary, #2563eb);
  color: #fff;
  border: none;
  border-radius: 6px;
  cursor: pointer;
  font-size: 14px;
}
.empty-action:hover {
  background: #4338ca;
}
</style>
