<template>
  <div class="not-found">
    <div class="not-found__content">
      <div class="not-found__code">404</div>
      <p class="not-found__title">{{ t('抱歉，您访问的页面不存在') }}</p>
      <p class="not-found__desc">{{ t('请检查 URL 是否正确，或返回首页') }}</p>
      <el-button
        type="primary"
        size="large"
        class="not-found__btn"
        @click="goHome"
      >
        {{ t('返回首页') }}
      </el-button>
    </div>
  </div>
</template>

<script setup lang="ts">
import { useRouter } from 'vue-router'
import { useI18n } from 'vue-i18n'

const router = useRouter()
const { t } = useI18n()

const goHome = () => router.push('/dashboard')
</script>

<style scoped>
.not-found {
  display: flex;
  align-items: center;
  justify-content: center;
  min-height: 60vh;
}

.not-found__content {
  text-align: center;
}

.not-found__code {
  font-size: 120px;
  font-weight: 800;
  background: linear-gradient(135deg, var(--feige-primary) 0%, var(--feige-primary-lighter) 50%, var(--feige-info) 100%);
  -webkit-background-clip: text;
  -webkit-text-fill-color: transparent;
  background-clip: text;
  line-height: 1;
  margin-bottom: var(--feige-space-6);
  animation: float 4s ease-in-out infinite;
}

@keyframes float {
  0%, 100% { transform: translateY(0); }
  50% { transform: translateY(-8px); }
}

.not-found__title {
  font-size: 20px;
  font-weight: 600;
  color: var(--feige-text-primary);
  margin-bottom: var(--feige-space-2);
}

.not-found__desc {
  font-size: 14px;
  color: var(--feige-text-secondary);
  margin-bottom: var(--feige-space-8);
}

.not-found__btn {
  border-radius: var(--feige-radius-lg);
  padding: 0 var(--feige-space-8);
  height: 44px;
  font-size: 15px;
  font-weight: 600;
  box-shadow: 0 4px 16px rgba(var(--feige-primary-rgb), 0.30);
  transition: all var(--feige-duration-normal) var(--feige-ease-default);
}

.not-found__btn:hover {
  transform: translateY(-1px);
  box-shadow: 0 8px 24px rgba(var(--feige-primary-rgb), 0.40);
}

.not-found__btn:active {
  transform: scale(0.98);
}

/* ─── 暗色适配 ──────────────────────────────────────── */
html.dark .not-found__title {
  color: #f0f1f3;
}

html.dark .not-found__desc {
  color: #8b95a5;
}
</style>
