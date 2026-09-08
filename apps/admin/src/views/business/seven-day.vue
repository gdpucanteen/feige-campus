<template>
  <div>
    <div class="page-header">
      <h2>{{ t('七日情侣') }}</h2>
    </div>

    <!-- BUG-25修复: 原实现用邀请码抽奖的用户级接口冒充七日情侣数据，
         所有列（性别/学历/心动数等）无数据来源，性别恒"女"，已移除假数据区。
         待主控处理: 后端补充管理端接口（按批次分页返回报名名单，
         字段对齐 sex/education 等报名参数）后再对接 socialFeatureApi.sevenDayInfo(batchNum)。 -->
    <el-alert type="warning" :closable="false">
      <template #title>
        {{ t('七日情侣管理端接口待后端补充。当前用户端 socialFeatureApi 接口仅支持按批次查询个人报名信息，无法作为全量数据源展示，已隐藏无数据来源的列表。') }}
      </template>
    </el-alert>
    <el-empty :description="t('暂无可用数据')" />
  </div>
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
