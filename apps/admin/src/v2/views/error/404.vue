<template>
  <div class="v2-404">
    <p class="v2-404__code">404</p>
    <p class="v2-404__text">{{ t('admin.v2.notFound.text') }}</p>
    <el-button type="primary" @click="back">{{ t('admin.v2.notFound.back') }}</el-button>
  </div>
</template>

<script setup lang="ts">
// V2-only 404 兜底：v1 的 /views/error/404.vue 随 V1 清除移除，
// 路由表仍需要一个真实组件兜底，避免未知路径渲染成空白。
import { useI18n } from 'vue-i18n'
import { useRouter } from 'vue-router'

const router = useRouter()
const { t } = useI18n()

function back() {
  void router.push('/v2/dashboard')
}
</script>

<style scoped>
.v2-404 {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 12px;
  padding: 96px 0;
}
.v2-404__code {
  font-size: 64px;
  font-weight: 700;
  color: var(--el-color-info);
  margin: 0;
}
.v2-404__text {
  color: var(--el-text-color-secondary);
  margin: 0;
}
</style>
