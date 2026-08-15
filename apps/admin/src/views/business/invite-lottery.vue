<template>
  <div>
    <div class="page-header">
      <h2>{{ t('邀请码抽奖管理') }}</h2>
      <el-button :icon="Refresh" @click="loadData">{{ t('刷新') }}</el-button>
    </div>

    <el-card shadow="never" style="margin-bottom: 16px">
      <template #header>{{ t('活动信息') }}</template>
      <el-descriptions :column="3" border>
        <el-descriptions-item :label="t('活动状态')">
          <el-tag :type="infoData.state === 1 ? 'success' : 'info'">
            {{ infoData.state === 1 ? t('进行中') : t('已结束') }}
          </el-tag>
        </el-descriptions-item>
        <el-descriptions-item :label="t('参与人数')">{{ infoData.participantCount ?? 0 }}</el-descriptions-item>
        <el-descriptions-item :label="t('中奖人数')">{{ infoData.winnerCount ?? 0 }}</el-descriptions-item>
      </el-descriptions>
    </el-card>

    <el-table v-loading="loading" :data="tableData" stripe border>
      <el-table-column prop="userId" :label="t('用户ID')" width="140" show-overflow-tooltip />
      <el-table-column prop="nickName" :label="t('昵称')" min-width="140" show-overflow-tooltip />
      <el-table-column prop="inviteCode" :label="t('邀请码')" width="140" />
      <el-table-column prop="isWinner" :label="t('是否中奖')" width="100">
        <template #default="{ row }">
          <el-tag :type="row.isWinner ? 'success' : 'info'">
            {{ row.isWinner ? t('中奖') : t('未中奖') }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="enterTime" :label="t('参与时间')" width="180" show-overflow-tooltip />
      <el-table-column prop="drawTime" :label="t('抽奖时间')" width="180" show-overflow-tooltip />
    </el-table>

    <el-pagination
      v-model:current-page="page"
      v-model:page-size="pageSize"
      :total="total"
      :page-sizes="[10, 20, 50]"
      layout="total, sizes, prev, pager, next"
      style="margin-top: 16px; justify-content: flex-end"
      @size-change="handleFilter"
      @current-change="loadData"
    />
    <el-empty v-if="!loading && tableData.length === 0" :description="t('暂无参与记录')" />
  </div>
</template>

<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { Refresh } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { socialFeatureApi } from '@/api'
import type { TableRecord } from '@/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const loading = ref(false)
const tableData = ref<TableRecord[]>([])
const infoData = ref<TableRecord>({})
const page = ref(1)
const pageSize = ref(20)
const total = ref(0)

// P1修复: 筛选/页大小变化时重置到第一页
const handleFilter = () => { page.value = 1; loadData() }

const loadData = async () => {
  loading.value = true
  try {
    // 获取邀请码抽奖活动信息
    const info = await socialFeatureApi.inviteCodeInfo() as TableRecord
    infoData.value = info || {}

    // 参与者列表（后端暂无管理端列表接口，从 info 中提取 participants）
    const participants = (info?.participants || info?.list || []) as TableRecord[]
    const start = (page.value - 1) * pageSize.value
    const end = start + pageSize.value
    tableData.value = participants.slice(start, end)
    total.value = participants.length
  } catch {
    ElMessage.error(t('加载失败'))
    tableData.value = []
    infoData.value = {}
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
