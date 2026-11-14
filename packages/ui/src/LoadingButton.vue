<template>
  <button
    class="loading-btn"
    :class="[`btn-${type}`, `btn-${size}`, { 'is-loading': loading, 'is-disabled': disabled }]"
    :disabled="loading || disabled"
    @click="handleClick"
  >
    <span v-if="icon && !loading" class="btn-icon">{{ icon }}</span>
    <span v-if="loading" class="btn-spinner" />
    <slot>{{ text }}</slot>
  </button>
</template>

<script setup lang="ts">
import type { LoadingButtonProps } from './types'

const props = withDefaults(defineProps<LoadingButtonProps & { loading?: boolean }>(), {
  type: 'primary',
  size: 'default',
  text: '',
  icon: '',
  loading: false,
  disabled: false,
})

const emit = defineEmits<{ click: [e: MouseEvent] }>()

function handleClick(e: MouseEvent) {
  if (props.loading || props.disabled) return
  emit('click', e)
}
</script>

<style scoped>
.loading-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  border: none;
  border-radius: 6px;
  cursor: pointer;
  font-weight: 500;
  transition: all 0.2s;
}
.btn-primary { background: var(--feige-primary, #2563eb); color: #fff; }
.btn-primary:hover { background: #4338ca; }
.btn-success { background: #10b981; color: #fff; }
.btn-success:hover { background: #059669; }
.btn-warning { background: #f59e0b; color: #fff; }
.btn-warning:hover { background: #d97706; }
.btn-danger { background: #ef4444; color: #fff; }
.btn-danger:hover { background: #dc2626; }
.btn-info { background: #6b7280; color: #fff; }
.btn-info:hover { background: #4b5563; }
.btn-default { background: #f3f4f6; color: #374151; }
.btn-default:hover { background: #e5e7eb; }

.btn-large { padding: 12px 24px; font-size: 16px; }
.btn-default { padding: 8px 16px; font-size: 14px; }
.btn-small { padding: 6px 12px; font-size: 12px; }

.is-loading, .is-disabled {
  opacity: 0.6;
  cursor: not-allowed;
}
.btn-spinner {
  width: 14px;
  height: 14px;
  border: 2px solid currentColor;
  border-top-color: transparent;
  border-radius: 50%;
  animation: spin 0.6s linear infinite;
}
@keyframes spin {
  to { transform: rotate(360deg); }
}
</style>
