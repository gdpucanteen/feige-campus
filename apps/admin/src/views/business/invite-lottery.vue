<template>
  <div>
    <div class="page-header">
      <h2>{{ t('邀请码抽奖管理') }}</h2>
      <el-button :icon="Refresh" @click="loadData">{{ t('刷新') }}</el-button>
    </div>

    <el-card shadow="never" style="margin-bottom: 16px">
      <template #header>{{ t('当前活动信息') }}</template>
      <el-descriptions v-loading="loading" :column="3" border>
        <template v-if="lottery.title">
          <el-descriptions-item :label="t('活动标题')">{{ lottery.title }}</el-descriptions-item>
          <el-descriptions-item :label="t('活动状态')">
            <el-tag :type="Number(lottery.state) === 1 ? 'success' : 'info'">
              {{ Number(lottery.state) === 1 ? t('进行中') : t('已结束') }}
            </el-tag>
          </el-descriptions-item>
          <el-descriptions-item :label="t('开奖时间')">{{ lottery.drawTime || t('未开奖') }}</el-descriptions-item>
          <el-descriptions-item :label="t('活动描述')" :span="3">{{ lottery.description || t('无描述') }}</el-descriptions-item>
        </template>
        <template v-else>
          <el-descriptions-item :span="3">{{ t('暂无进行中的邀请码抽奖活动') }}</el-descriptions-item>
        </template>
      </el-descriptions>
    </el-card>

    <!-- BUG-10修复: /v1/social/invite-code/info 为用户端接口（仅返回管理员本人的参与记录），
         后端不存在管理端参与名单接口，移除将个人数据冒充全量名单的假表格与假统计。
         待主控处理: 后端补充 GET /v1/admin/invite-code/list（按 lotteryId 分页返回全部参与者及中奖标记）。 -->
    <el-alert type="warning" :closable="false">
      <template #title>
        {{ t('参与名单/中奖名单需要后端管理端接口支持，当前接口仅能查询管理员本人的参与记录，已隐藏无数据来源的列表。') }}
      </template>
    </el-alert>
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
const lottery = ref<TableRecord>({})

// BUG-28修复: 请求序号守卫，防止慢响应覆盖新响应
let requestSeq = 0

const loadData = async () => {
  const currentSeq = ++requestSeq
  loading.value = true
  try {
    // 用户端接口返回 { hasLottery, message, lottery, participant }
    const info = await socialFeatureApi.inviteCodeInfo() as TableRecord
    if (currentSeq !== requestSeq) return
    lottery.value = (info?.lottery || {}) as TableRecord
  } catch {
    if (currentSeq !== requestSeq) return
    ElMessage.error(t('加载失败'))
    lottery.value = {}
  } finally {
    if (currentSeq === requestSeq) loading.value = false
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
