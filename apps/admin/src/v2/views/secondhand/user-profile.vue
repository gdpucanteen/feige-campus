<template>
  <div class="v2-sh-profile">
    <el-card>
      <template #header>
        <span class="v2-sh-profile__title">二手用户 360° 档案（查看即审计）</span>
      </template>

      <el-alert
        class="v2-sh-profile__note"
        type="warning"
        :closable="false"
        title="每次查看都会写入访问审计与操作审计；查看理由必填；不提供整档导出。"
      />

      <el-form inline>
        <el-form-item label="手机号">
          <el-input v-model="phone" placeholder="11 位手机号" style="width: 220px" maxlength="11" />
        </el-form-item>
        <el-form-item>
          <el-button :disabled="busy" @click="lookupByPhone">手机号定位</el-button>
        </el-form-item>
        <el-form-item label="用户 ID">
          <el-input v-model="userId" placeholder="UUIDv7" style="width: 340px" />
        </el-form-item>
        <el-form-item label="查看理由">
          <el-input v-model="reason" placeholder="至少 4 个字符" style="width: 320px" maxlength="200" />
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
        <h4>管理员可见真实身份</h4>
        <el-descriptions :column="3" border>
          <el-descriptions-item label="用户 ID">{{ profile.identity.userId }}</el-descriptions-item>
          <el-descriptions-item label="真实姓名">{{ profile.identity.displayName }}</el-descriptions-item>
          <el-descriptions-item label="手机号">{{ profile.identity.phone || '未登记' }}</el-descriptions-item>
          <el-descriptions-item label="学生认证">
            <el-tag :type="profile.verification === 'VERIFIED' ? 'success' : 'info'">
              {{ profile.verification }}
            </el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="查看时间">{{ profile.auditedAt }}</el-descriptions-item>
          <el-descriptions-item label="信用分">
            {{ profile.credit.sufficientData ? profile.credit.score : '暂无足够交易数据' }}
          </el-descriptions-item>
        </el-descriptions>

        <h4>商品统计</h4>
        <el-descriptions :column="5" border>
          <el-descriptions-item label="累计">{{ profile.listingStats.total }}</el-descriptions-item>
          <el-descriptions-item label="在售">{{ profile.listingStats.onSale }}</el-descriptions-item>
          <el-descriptions-item label="待审核">{{ profile.listingStats.reviewing }}</el-descriptions-item>
          <el-descriptions-item label="已驳回">{{ profile.listingStats.rejected }}</el-descriptions-item>
          <el-descriptions-item label="已售">{{ profile.listingStats.sold }}</el-descriptions-item>
        </el-descriptions>

        <h4>订单统计</h4>
        <el-descriptions :column="4" border>
          <el-descriptions-item label="买入累计">{{ profile.orderStats.buyerTotal }}</el-descriptions-item>
          <el-descriptions-item label="买入完成">{{ profile.orderStats.buyerCompleted }}</el-descriptions-item>
          <el-descriptions-item label="卖出累计">{{ profile.orderStats.sellerTotal }}</el-descriptions-item>
          <el-descriptions-item label="卖出完成">{{ profile.orderStats.sellerCompleted }}</el-descriptions-item>
        </el-descriptions>

        <h4>全部二手商品</h4>
        <el-table :data="profile.listings" size="small">
          <el-table-column prop="id" label="商品 ID" min-width="220" />
          <el-table-column prop="title" label="标题" min-width="200" />
          <el-table-column prop="state" label="状态" width="120" />
          <el-table-column prop="createdAt" label="发布时间" min-width="180" />
        </el-table>
        <el-empty v-if="profile.listings.length === 0" description="该用户没有发布过商品" />

        <h4>最近商品（最多 5 条）</h4>
        <el-table :data="profile.recentListings" size="small">
          <el-table-column prop="title" label="标题" min-width="200" />
          <el-table-column prop="state" label="状态" width="120" />
          <el-table-column prop="createdAt" label="发布时间" min-width="180" />
        </el-table>

        <h4>二手订单历史</h4>
        <el-table :data="profile.orders" size="small">
          <el-table-column prop="orderNo" label="订单号" width="160" />
          <el-table-column prop="role" label="角色" width="100" />
          <el-table-column prop="state" label="状态" width="140" />
          <el-table-column prop="amountMinor" label="金额（分）" width="120" />
          <el-table-column prop="pickupAddress" label="自取地点" min-width="180" />
          <el-table-column prop="carrierCode" label="承运方式" width="110" />
          <el-table-column prop="trackingNo" label="运单号" width="140" />
          <!-- 案号是管理端"订单处置"里裁决/执行的寻址键；案卷是密文列，订单列表下不了它，
               这里（授权档案视图）是它在页面内唯一的可发现来源，因此如实展示、方便复制 -->
          <el-table-column prop="arbitrationCaseId" label="仲裁案号（裁决寻址）" min-width="230" show-overflow-tooltip>
            <template #default="{ row }">{{ row.arbitrationCaseId || '—' }}</template>
          </el-table-column>
          <el-table-column prop="createdAt" label="创建时间" min-width="180" />
        </el-table>

        <h4>跑腿订单历史</h4>
        <el-table :data="profile.errandOrders" size="small">
          <el-table-column prop="id" label="订单 ID" min-width="220" />
          <el-table-column prop="role" label="角色" width="110" />
          <el-table-column prop="state" label="状态" width="150" />
          <el-table-column prop="itemType" label="物品类型" width="110" />
          <el-table-column prop="pickupPoint" label="取货点" min-width="160" />
          <el-table-column prop="deliverToPoint" label="送达点" min-width="160" />
          <el-table-column prop="itemValueMinor" label="价值声明（分）" width="130" />
          <el-table-column prop="createdAt" label="创建时间" min-width="180" />
        </el-table>

        <h4>商品关联论坛 IM（保留 90 天）</h4>
        <el-alert type="info" :closable="false" title="IM 与论坛共用 direct_message；已销毁消息不展示正文或附件标识，且不支持导出。" />
        <div v-for="conversation in profile.conversations" :key="conversation.conversationId" class="v2-sh-profile__conversation">
          <strong>商品：{{ conversation.listingId }}</strong>
          <el-table :data="conversation.messages" size="small">
            <el-table-column prop="sentAt" label="发送时间" width="190" />
            <el-table-column prop="readStatus" label="已读状态" width="100" />
            <el-table-column prop="readAt" label="已读时间" width="190" />
            <el-table-column prop="contentState" label="内容状态" width="110" />
            <el-table-column label="消息内容" min-width="260">
              <template #default="scope">
                <span v-if="scope.row.contentState === 'DESTROYED'">内容已按 90 天规则销毁</span>
                <span v-else-if="scope.row.contentState === 'REVOKED'">消息已撤回</span>
                <span v-else>{{ scope.row.body || '（无正文）' }}</span>
              </template>
            </el-table-column>
          </el-table>
        </div>
        <el-empty v-if="profile.conversations.length === 0" description="没有商品关联 IM 对话" />

        <h4>信用流水</h4>
        <el-table :data="profile.creditEvents" size="small">
          <el-table-column prop="delta" label="变动" width="80" />
          <el-table-column prop="reasonCode" label="原因" width="180" />
          <el-table-column prop="sourceRef" label="来源" min-width="180" />
          <el-table-column prop="occurredAt" label="发生时间" width="180" />
        </el-table>
        <el-empty v-if="profile.creditEvents.length === 0" description="暂无信用流水投影" />

        <h4>交易评价</h4>
        <el-empty v-if="!profile.ratings.available" description="评价投影暂不可用或暂无评价" />
        <el-table v-else :data="profile.ratings.items" size="small">
          <el-table-column prop="score" label="评分" width="80" />
          <el-table-column prop="role" label="角色" width="100" />
          <el-table-column prop="comment" label="评价内容" min-width="240" />
          <el-table-column prop="createdAt" label="评价时间" width="180" />
        </el-table>
      </template>
      <el-empty v-else-if="phase === 'ready'" description="输入用户 ID 或手机号，并填写查看理由" />
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import { getSecondhandUserProfile, lookupSecondhandUserByPhone } from '@/v2/api/admin'
import type { SecondhandUserProfile } from '@/v2/api/admin'
import { presentError } from '@/v2/views/shared/errors'

function errorTextOf(cause: unknown, fallback: string): string {
  return presentError(cause).text || fallback
}

const phase = ref<'ready' | 'loading' | 'error'>('ready')
const errorText = ref('')
const busy = ref(false)
const phone = ref('')
const userId = ref('')
const reason = ref('')
const profile = ref<SecondhandUserProfile | null>(null)

async function lookupByPhone(): Promise<void> {
  if (busy.value) return
  if (!/^\d{11}$/.test(phone.value.trim()) || reason.value.trim().length < 4) return
  busy.value = true
  phase.value = 'loading'
  errorText.value = ''
  try {
    const lookup = await lookupSecondhandUserByPhone(phone.value.trim(), reason.value.trim())
    userId.value = lookup.userId
    phase.value = 'ready'
  } catch (cause) {
    phase.value = 'error'
    errorText.value = errorTextOf(cause, '手机号定位失败，请检查输入或权限')
  } finally {
    busy.value = false
  }
}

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

defineExpose({ phase, errorText, phone, userId, reason, profile, load, lookupByPhone })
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
.v2-sh-profile__conversation {
  margin-top: 16px;
}
</style>
