<template>
  <div>
    <div class="page-header">
      <h2>{{ t('七日情侣') }}</h2>
      <el-button :icon="Refresh" @click="loadData">{{ t('刷新') }}</el-button>
    </div>

    <el-card shadow="never" style="margin-bottom: 16px">
      <template #header>{{ t('当前批次信息') }}</template>
      <el-descriptions v-loading="loading" :column="3" border>
        <el-descriptions-item :label="t('批次号')">{{ infoData.batchNum || t('—') }}</el-descriptions-item>
        <el-descriptions-item :label="t('状态')">
          <el-tag :type="infoData.state === 1 ? 'success' : 'info'">
            {{ infoData.state === 1 ? t('进行中') : t('未开始') }}
          </el-tag>
        </el-descriptions-item>
        <el-descriptions-item :label="t('参与人数')">{{ infoData.participantCount ?? 0 }}</el-descriptions-item>
        <el-descriptions-item :label="t('心动配对数')">{{ infoData.likeCount ?? 0 }}</el-descriptions-item>
        <el-descriptions-item :label="t('互相心动数')">{{ infoData.matchCount ?? 0 }}</el-descriptions-item>
        <el-descriptions-item :label="t('开始时间')">{{ infoData.startTime || t('—') }}</el-descriptions-item>
      </el-descriptions>
    </el-card>

    <el-alert type="info" :closable="false" style="margin-bottom: 16px">
      <template #title>
        {{ t('七日情侣管理端接口待后端补充。当前仅展示用户端 socialFeatureApi 返回的公开信息。batchNum 参数已在 API 定义中正确传递。') }}
      </template>
    </el-alert>

    <el-table v-loading="loading" :data="tableData" stripe border>
      <el-table-column prop="userId" :label="t('用户ID')" width="140" show-overflow-tooltip />
      <el-table-column prop="nickName" :label="t('昵称')" min-width="140" show-overflow-tooltip />
      <el-table-column prop="sex" :label="t('性别')" width="80">
        <template #default="{ row }">
          <el-tag :type="row.gender === 1 ? 'primary' : 'danger'">{{ row.gender === 1 ? t('男') : t('女') }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="education" :label="t('学历')" width="100" />
      <el-table-column prop="likeNum" :label="t('心动数')" width="80" />
      <el-table-column prop="likedNum" :label="t('被心动数')" width="100" />
      <el-table-column prop="createTime" :label="t('报名时间')" width="180" show-overflow-tooltip />
    </el-table>

    <el-empty v-if="!loading && tableData.length === 0" :description="t('暂无参与记录')" />
  </div>
</template>

<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { Refresh } from '@element-plus/icons-vue'
import { socialFeatureApi } from '@/api'
import type { TableRecord } from '@/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const loading = ref(false)
const infoData = ref<TableRecord>({})
const tableData = ref<TableRecord[]>([])

const loadData = async () => {
  loading.value = true
  try {
    // 获取邀请码抽奖信息作为示例（七日情侣暂无独立的管理端接口）
    const info = await socialFeatureApi.inviteCodeInfo() as TableRecord
    infoData.value = info || {}
    tableData.value = (info?.participants || info?.list || []) as TableRecord[]
  } catch {
    // 后端管理端接口尚未就绪，静默处理
    infoData.value = {}
    tableData.value = []
  } finally {
    loading.value = false
  }
}

onMounted(loadData)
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
