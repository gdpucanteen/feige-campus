<template>
  <div class="page-header">
    <h2>{{ t('七日情侣') }}</h2>
  </div>
  <el-empty :description="t('功能暂未上线，后端管理接口待实现')" :image-size="120">
    <template #description>
      <p>{{ t('功能暂未上线') }}</p>
      <p style="font-size: 13px; color: #909399;">{{ t('后端 SocialFeatureController 仅有用户端接口，管理端列表接口待后续迭代补充。') }}</p>
    </template>
  </el-empty>
</template>

<script setup lang="ts">
import { useI18n } from 'vue-i18n'
const { t } = useI18n()
</script>

<style scoped>
.page-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 16px;
}
.page-header h2 {
  font-size: 20px;
  font-weight: 600;
}
</style>
