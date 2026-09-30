<template>
  <div class="v2-sh-profile">
    <el-card>
      <template #header>
        <span class="v2-sh-profile__title">用户二手 360° 档案（查看即审计）</span>
      </template>

      <el-alert
        class="v2-sh-profile__note"
        type="warning"
        :closable="false"
        title="每次查看都会写入访问审计（谁、何时、看了谁、为什么）与操作审计；理由必填。不提供整档案导出。"
      />

      <el-form inline>
        <el-form-item label="用户 ID">
          <el-input v-model="userId" placeholder="UUIDv7" style="width: 340px" />
        </el-form-item>
        <el-form-item label="查看理由">
          <el-input v-model="reason" placeholder="例如：投诉处置核查（至少 4 字）" style="width: 320px" maxlength="200" />
        </el-form-item>
        <el-form-item>
          <el-button type="primary" :disabled="busy" @click="load">查看档案</el-button>
        </el-form-item>
      </el-form>

      <div v-if="phase === 'loading'" class="v2-sh-profile__phase">加载中…</div>
      <div v-else-if="phase === 'error'" class="v2-sh-profile__phase v2-sh-profile__phase--error">
        <p>{{ errorText }}</p>
      </div>
      <template v-else-if="profile">
        <el-descriptions :column="3" border>
          <el-descriptions-item label="用户">{{ profile.userId }}</el-descriptions-item>
          <el-descriptions-item label="认证状态">
            <el-tag :type="profile.verification === 'VERIFIED' ? 'success' : 'info'">
              {{ profile.verification }}
            </el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="查看时刻">{{ profile.auditedAt }}</el-descriptions-item>
          <el-descriptions-item label="信用分">
            {{ profile.credit.sufficientData ? profile.credit.score : '暂无足够交易数据' }}
          </el-descriptions-item>
        </el-descriptions>

        <h4>商品统计</h4>
        <el-descriptions :column="5" border>
          <el-descriptions-item label="累计">{{ profile.listingStats.total }}</el-descriptions-item>
          <el-descriptions-item label="在售">{{ profile.listingStats.onSale }}</el-descriptions-item>
          <el-descriptions-item label="待审核">{{ profile.listingStats.reviewing }}</el-descriptions-item>
          <el-descriptions-item label="被驳回">{{ profile.listingStats.rejected }}</el-descriptions-item>
          <el-descriptions-item label="已售">{{ profile.listingStats.sold }}</el-descriptions-item>
        </el-descriptions>

        <h4>订单统计</h4>
        <el-descriptions :column="4" border>
          <el-descriptions-item label="买入累计">{{ profile.orderStats.buyerTotal }}</el-descriptions-item>
          <el-descriptions-item label="买入完成">{{ profile.orderStats.buyerCompleted }}</el-descriptions-item>
          <el-descriptions-item label="卖出累计">{{ profile.orderStats.sellerTotal }}</el-descriptions-item>
          <el-descriptions-item label="卖出完成">{{ profile.orderStats.sellerCompleted }}</el-descriptions-item>
        </el-descriptions>

        <h4>最近商品（最多 5 条）</h4>
        <el-table :data="profile.recentListings" size="small">
          <el-table-column prop="title" label="标题" min-width="200" />
          <el-table-column prop="state" label="状态" width="120" />
          <el-table-column prop="createdAt" label="发布时间" min-width="160" />
        </el-table>
        <el-empty v-if="profile.recentListings.length === 0" description="该用户没有发布过商品" />
      </template>
      <el-empty v-else-if="phase === 'ready'" description="输入用户 ID 与理由后查看" />
    </el-card>
  </div>
</template>

<script setup lang="ts">
/**
 * 用户二手 360° 档案（GET /admin/secondhand/users/{id}/profile，V45）。
 * 查看即审计：reason 随访问审计（subject 维度）与操作审计（操作者维度）双轨落库。
 * 档案是聚合只读视图——认证快照、统计、信用分、最近商品全部服务端实时聚合。
 */
import { ref } from 'vue'
import { getSecondhandUserProfile } from '@/v2/api/admin'
import type { SecondhandUserProfile } from '@/v2/api/admin'
import { presentError } from '@/v2/views/shared/errors'

function errorTextOf(cause: unknown, fallback: string): string {
  return presentError(cause).text || fallback
}

const phase = ref<'ready' | 'loading' | 'error'>('ready')
const errorText = ref('')
const busy = ref(false)
const userId = ref('')
const reason = ref('')
const profile = ref<SecondhandUserProfile | null>(null)

async function load(): Promise<void> {
  if (busy.value) return
  if (!userId.value.trim() || reason.value.trim().length < 4) return
  busy.value = true
  phase.value = 'loading'
  errorText.value = ''
  try {
    profile.value = await getSecondhandUserProfile(userId.value.trim(), reason.value.trim())
    phase.value = 'ready'
  } catch (cause) {
    phase.value = 'error'
    errorText.value = errorTextOf(cause, '档案加载失败，请重试')
  } finally {
    busy.value = false
  }
}

defineExpose({ phase, errorText, userId, reason, profile, load })
</script>

<style scoped>
.v2-sh-profile__title {
  font-weight: 600;
}
.v2-sh-profile__note {
  margin-bottom: 16px;
}
.v2-sh-profile__phase {
  padding: 48px 0;
  text-align: center;
}
.v2-sh-profile__phase--error {
  color: #c0392b;
}
</style>
