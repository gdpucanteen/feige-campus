<template>
  <div class="v2-sh-profile">
    <el-card>
      <template #header>
        <span class="v2-sh-profile__title">{{ t('admin.v2.secondhand.userProfile.title') }}</span>
      </template>

      <el-alert
        class="v2-sh-profile__note"
        type="warning"
        :closable="false"
        :title="t('admin.v2.secondhand.userProfile.note')"
      />

      <el-form inline>
        <el-form-item :label="t('admin.v2.secondhand.userProfile.phoneLabel')">
          <el-input v-model="phone" :placeholder="t('admin.v2.secondhand.userProfile.phonePlaceholder')" style="width: 220px" maxlength="11" />
        </el-form-item>
        <el-form-item>
          <el-button :disabled="busy" @click="lookupByPhone">{{ t('admin.v2.secondhand.userProfile.lookupByPhone') }}</el-button>
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhand.userProfile.userIdLabel')">
          <el-input v-model="userId" :placeholder="t('admin.v2.secondhand.userProfile.userIdPlaceholder')" style="width: 340px" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhand.userProfile.reasonLabel')">
          <el-input v-model="reason" :placeholder="t('admin.v2.secondhand.userProfile.reasonPlaceholder')" style="width: 320px" maxlength="200" />
        </el-form-item>
        <el-form-item>
          <el-button type="primary" :disabled="busy" @click="load">{{ t('admin.v2.secondhand.userProfile.viewProfile') }}</el-button>
        </el-form-item>
      </el-form>

      <div v-if="phase === 'loading'" class="v2-sh-profile__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="phase === 'error'" class="v2-sh-profile__phase v2-sh-profile__phase--error">
        <p>{{ errorText }}</p>
      </div>
      <template v-else-if="profile">
        <h4>{{ t('admin.v2.secondhand.userProfile.hIdentity') }}</h4>
        <el-descriptions :column="3" border>
          <el-descriptions-item :label="t('admin.v2.secondhand.userProfile.userIdLabel')">{{ profile.identity.userId }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhand.userProfile.realName')">{{ profile.identity.displayName }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhand.userProfile.phoneLabel')">{{ profile.identity.phone || t('admin.v2.secondhand.userProfile.phoneUnregistered') }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhand.userProfile.studentVerification')">
            <el-tag :type="profile.verification === 'VERIFIED' ? 'success' : 'info'">
              {{ profile.verification }}
            </el-tag>
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhand.userProfile.viewedAt')">{{ profile.auditedAt }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhand.userProfile.creditScore')">
            {{ profile.credit.sufficientData ? profile.credit.score : t('admin.v2.secondhand.userProfile.noEnoughData') }}
          </el-descriptions-item>
        </el-descriptions>

        <h4>{{ t('admin.v2.secondhand.userProfile.hListingStats') }}</h4>
        <el-descriptions :column="5" border>
          <el-descriptions-item :label="t('admin.v2.secondhand.userProfile.total')">{{ profile.listingStats.total }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhand.userProfile.onSale')">{{ profile.listingStats.onSale }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhand.userProfile.reviewing')">{{ profile.listingStats.reviewing }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhand.userProfile.rejected')">{{ profile.listingStats.rejected }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhand.userProfile.sold')">{{ profile.listingStats.sold }}</el-descriptions-item>
        </el-descriptions>

        <h4>{{ t('admin.v2.secondhand.userProfile.hOrderStats') }}</h4>
        <el-descriptions :column="4" border>
          <el-descriptions-item :label="t('admin.v2.secondhand.userProfile.buyerTotal')">{{ profile.orderStats.buyerTotal }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhand.userProfile.buyerCompleted')">{{ profile.orderStats.buyerCompleted }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhand.userProfile.sellerTotal')">{{ profile.orderStats.sellerTotal }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhand.userProfile.sellerCompleted')">{{ profile.orderStats.sellerCompleted }}</el-descriptions-item>
        </el-descriptions>

        <h4>{{ t('admin.v2.secondhand.userProfile.hAllListings') }}</h4>
        <el-table :data="profile.listings" size="small">
          <el-table-column prop="id" :label="t('admin.v2.secondhand.userProfile.listingId')" min-width="220" />
          <el-table-column prop="title" :label="t('admin.v2.secondhand.userProfile.colTitle')" min-width="200" />
          <el-table-column prop="state" :label="t('admin.v2.common.colState')" width="120" />
          <el-table-column prop="createdAt" :label="t('admin.v2.secondhand.userProfile.publishedAt')" min-width="180" />
        </el-table>
        <el-empty v-if="profile.listings.length === 0" :description="t('admin.v2.secondhand.userProfile.noListings')" />

        <h4>{{ t('admin.v2.secondhand.userProfile.hRecentListings') }}</h4>
        <el-table :data="profile.recentListings" size="small">
          <el-table-column prop="title" :label="t('admin.v2.secondhand.userProfile.colTitle')" min-width="200" />
          <el-table-column prop="state" :label="t('admin.v2.common.colState')" width="120" />
          <el-table-column prop="createdAt" :label="t('admin.v2.secondhand.userProfile.publishedAt')" min-width="180" />
        </el-table>

        <h4>{{ t('admin.v2.secondhand.userProfile.hOrderHistory') }}</h4>
        <el-table :data="profile.orders" size="small">
          <el-table-column prop="orderNo" :label="t('admin.v2.secondhand.userProfile.orderNo')" width="160" />
          <el-table-column prop="role" :label="t('admin.v2.secondhand.userProfile.role')" width="100" />
          <el-table-column prop="state" :label="t('admin.v2.common.colState')" width="140" />
          <el-table-column prop="amountMinor" :label="t('admin.v2.secondhand.userProfile.amountMinor')" width="120" />
          <el-table-column prop="pickupAddress" :label="t('admin.v2.secondhand.userProfile.pickupAddress')" min-width="180" />
          <el-table-column prop="carrierCode" :label="t('admin.v2.secondhand.userProfile.carrierMethod')" width="110" />
          <el-table-column prop="trackingNo" :label="t('admin.v2.secondhand.userProfile.trackingNo')" width="140" />
          <el-table-column prop="createdAt" :label="t('admin.v2.common.colCreatedAt')" min-width="180" />
        </el-table>

        <h4>{{ t('admin.v2.secondhand.userProfile.hErrandHistory') }}</h4>
        <el-table :data="profile.errandOrders" size="small">
          <el-table-column prop="id" :label="t('admin.v2.secondhand.userProfile.listingId')" min-width="220" />
          <el-table-column prop="role" :label="t('admin.v2.secondhand.userProfile.role')" width="110" />
          <el-table-column prop="state" :label="t('admin.v2.common.colState')" width="150" />
          <el-table-column prop="itemType" :label="t('admin.v2.secondhand.userProfile.itemType')" width="110" />
          <el-table-column prop="pickupPoint" :label="t('admin.v2.secondhand.userProfile.pickupPoint')" min-width="160" />
          <el-table-column prop="deliverToPoint" :label="t('admin.v2.secondhand.userProfile.deliverToPoint')" min-width="160" />
          <el-table-column prop="itemValueMinor" :label="t('admin.v2.secondhand.userProfile.itemValueMinor')" width="130" />
          <el-table-column prop="createdAt" :label="t('admin.v2.common.colCreatedAt')" min-width="180" />
        </el-table>

        <h4>{{ t('admin.v2.secondhand.userProfile.hConversations') }}</h4>
        <el-alert type="info" :closable="false" :title="t('admin.v2.secondhand.userProfile.conversationNote')" />
        <div v-for="conversation in profile.conversations" :key="conversation.conversationId" class="v2-sh-profile__conversation">
          <strong>{{ t('admin.v2.secondhand.userProfile.listingLabel') }}{{ conversation.listingId }}</strong>
          <el-table :data="conversation.messages" size="small">
            <el-table-column prop="sentAt" :label="t('admin.v2.secondhand.userProfile.sentAt')" width="190" />
            <el-table-column prop="readStatus" :label="t('admin.v2.secondhand.userProfile.readStatus')" width="100" />
            <el-table-column prop="readAt" :label="t('admin.v2.secondhand.userProfile.readAt')" width="190" />
            <el-table-column prop="contentState" :label="t('admin.v2.secondhand.userProfile.contentState')" width="110" />
            <el-table-column :label="t('admin.v2.secondhand.userProfile.messageContent')" min-width="260">
              <template #default="scope">
                <span v-if="scope.row.contentState === 'DESTROYED'">{{ t('admin.v2.secondhand.userProfile.destroyed') }}</span>
                <span v-else-if="scope.row.contentState === 'REVOKED'">{{ t('admin.v2.secondhand.userProfile.revoked') }}</span>
                <span v-else>{{ scope.row.body || t('admin.v2.secondhand.userProfile.noBody') }}</span>
              </template>
            </el-table-column>
          </el-table>
        </div>
        <el-empty v-if="profile.conversations.length === 0" :description="t('admin.v2.secondhand.userProfile.noConversations')" />

        <h4>{{ t('admin.v2.secondhand.userProfile.hCreditEvents') }}</h4>
        <el-table :data="profile.creditEvents" size="small">
          <el-table-column prop="delta" :label="t('admin.v2.secondhand.userProfile.delta')" width="80" />
          <el-table-column prop="reasonCode" :label="t('admin.v2.secondhand.userProfile.reasonCode')" width="180" />
          <el-table-column prop="sourceRef" :label="t('admin.v2.secondhand.userProfile.sourceRef')" min-width="180" />
          <el-table-column prop="occurredAt" :label="t('admin.v2.secondhand.userProfile.occurredAt')" width="180" />
        </el-table>
        <el-empty v-if="profile.creditEvents.length === 0" :description="t('admin.v2.secondhand.userProfile.noCreditEvents')" />

        <h4>{{ t('admin.v2.secondhand.userProfile.hRatings') }}</h4>
        <el-empty v-if="!profile.ratings.available" :description="t('admin.v2.secondhand.userProfile.ratingsUnavailable')" />
        <el-table v-else :data="profile.ratings.items" size="small">
          <el-table-column prop="score" :label="t('admin.v2.secondhand.userProfile.score')" width="80" />
          <el-table-column prop="role" :label="t('admin.v2.secondhand.userProfile.role')" width="100" />
          <el-table-column prop="comment" :label="t('admin.v2.secondhand.userProfile.comment')" min-width="240" />
          <el-table-column prop="createdAt" :label="t('admin.v2.secondhand.userProfile.ratingTime')" width="180" />
        </el-table>
      </template>
      <el-empty v-else-if="phase === 'ready'" :description="t('admin.v2.secondhand.userProfile.emptyHint')" />
    </el-card>
  </div>
</template>

<script setup lang="ts">
/**
 * 二手用户 360° 档案（查看即审计）。
 * i18n：模板文本/静态属性走 t()（admin.v2.secondhand.userProfile.* + admin.v2.common.*）。
 */
import { ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { getSecondhandUserProfile, lookupSecondhandUserByPhone } from '@/v2/api/admin'
import type { SecondhandUserProfile } from '@/v2/api/admin'
import { presentError } from '@/v2/views/shared/errors'

const { t } = useI18n()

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
