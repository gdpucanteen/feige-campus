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

    <!-- 管理端参与名单: GET /v1/admin/invite-code/{lotteryId}/participants（对齐 InviteCodeParticipant 实体） -->
    <el-table v-loading="participantsLoading" :data="participants" stripe border>
      <el-table-column prop="userId" :label="t('用户ID')" width="160" show-overflow-tooltip />
      <el-table-column prop="invitationCode" :label="t('专属邀请码')" width="140" show-overflow-tooltip />
      <el-table-column prop="tokenCount" :label="t('抽奖码数')" width="100" />
      <el-table-column prop="haveInvited" :label="t('已填邀请码')" width="110">
        <template #default="{ row }">
          <el-tag :type="Number(row.haveInvited) === 1 ? 'success' : 'info'" size="small">
            {{ Number(row.haveInvited) === 1 ? t('是') : t('否') }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="inviterUserId" :label="t('邀请人')" width="160" show-overflow-tooltip>
        <template #default="{ row }">{{ row.inviterUserId || '-' }}</template>
      </el-table-column>
      <el-table-column prop="isWinner" :label="t('中奖状态')" width="100">
        <template #default="{ row }">
          <el-tag :type="Number(row.isWinner) === 1 ? 'warning' : 'info'" size="small">
            {{ Number(row.isWinner) === 1 ? t('中奖') : t('未中奖') }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="createTime" :label="t('参与时间')" width="180" show-overflow-tooltip />
    </el-table>
    <el-empty v-if="!participantsLoading && participants.length === 0" :description="t('暂无参与者记录')" />
    <el-pagination
      v-model:current-page="page"
      v-model:page-size="pageSize"
      :total="total"
      :page-sizes="[10, 20, 50]"
      layout="total, sizes, prev, pager, next"
      style="margin-top: 16px; justify-content: flex-end"
      @size-change="handleFilter"
      @current-change="loadParticipants"
    />
  </div>
</template>

<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { Refresh } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { lotteryApi, socialFeatureApi } from '@/api'
import type { TableRecord } from '@/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const loading = ref(false)
const lottery = ref<TableRecord>({})

// 管理端参与名单（InviteCodeParticipant 分页）
const participantsLoading = ref(false)
const participants = ref<TableRecord[]>([])
const page = ref(1)
const pageSize = ref(20)
const total = ref(0)

// BUG-28修复: 请求序号守卫，防止慢响应覆盖新响应
let requestSeq = 0
let participantSeq = 0

const loadParticipants = async () => {
  const lotteryId = lottery.value.id
  if (!lotteryId) {
    participants.value = []
    total.value = 0
    return
  }
  const currentSeq = ++participantSeq
  participantsLoading.value = true
  try {
    const res = await lotteryApi.adminInviteParticipants(String(lotteryId), { page: page.value, pageSize: pageSize.value })
    if (currentSeq !== participantSeq) return
    participants.value = (res?.list || []) as TableRecord[]
    total.value = Number(res?.total) || 0
  } catch {
    if (currentSeq !== participantSeq) return
    ElMessage.error(t('加载失败'))
    participants.value = []
    total.value = 0
  } finally {
    if (currentSeq === participantSeq) participantsLoading.value = false
  }
}

// 筛选/页大小变化时重置到第一页
const handleFilter = () => {
  page.value = 1
  loadParticipants()
}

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
  // 活动信息加载完成后拉取管理端参与名单
  page.value = 1
  await loadParticipants()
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
  font-size: 24px;
  font-weight: 700;
  letter-spacing: -0.5px;
}
</style>
