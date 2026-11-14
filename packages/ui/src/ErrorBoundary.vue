<template>
  <slot v-if="!hasError" />
  <div v-else class="error-boundary">
    <div class="error-content">
      <div class="error-icon">⚠️</div>
      <h3 class="error-title">页面出错了</h3>
      <p class="error-message">{{ errorMessage }}</p>
      <button class="error-retry" @click="retry">重试</button>
    </div>
  </div>
</template>

<script setup lang="ts">
import { ref, onErrorCaptured } from 'vue'

const hasError = ref(false)
const errorMessage = ref('发生未知错误')

onErrorCaptured((err: unknown) => {
  hasError.value = true
  errorMessage.value = err instanceof Error ? err.message : '发生未知错误'
  // 阻止错误继续向上传播
  return false
})

function retry() {
  hasError.value = false
  errorMessage.value = ''
}
</script>

<style scoped>
.error-boundary {
  display: flex;
  align-items: center;
  justify-content: center;
  min-height: 300px;
}
.error-content {
  text-align: center;
}
.error-icon {
  font-size: 48px;
  margin-bottom: 16px;
}
.error-title {
  font-size: 18px;
  font-weight: 600;
  color: #1f2937;
  margin-bottom: 8px;
}
.error-message {
  color: #6b7280;
  font-size: 14px;
  margin-bottom: 16px;
}
.error-retry {
  padding: 8px 24px;
  background: var(--feige-primary, #2563eb);
  color: #fff;
  border: none;
  border-radius: 6px;
  cursor: pointer;
  font-size: 14px;
}
.error-retry:hover {
  background: #4338ca;
}
</style>
