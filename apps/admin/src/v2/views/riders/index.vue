<template>
  <div class="v2-riders">
    <el-card>
      <template #header>
        <div class="v2-riders__bar">
          <span class="v2-riders__title">{{ t('admin.v2.riders.title') }}</span>
          <el-select
            v-model="stateFilter"
            class="v2-riders__filter"
            clearable
            :disabled="list.busy.value"
            :placeholder="t('admin.v2.common.allStates')"
          >
            <el-option
              v-for="s in RIDER_STATE_DOMAIN"
              :key="s"
              :label="stateText(s)"
              :value="s"
            />
          </el-select>
          <el-button
            :disabled="list.busy.value"
            @click="list.reload()"
          >
            {{ t('admin.v2.common.refresh') }}
          </el-button>
        </div>
      </template>

      <el-alert
        class="v2-riders__note"
        type="info"
        :closable="false"
        :title="t('admin.v2.riders.note')"
      />

      <div v-if="list.phase.value === 'loading'" class="v2-riders__phase">
        {{ t('admin.v2.common.loading') }}
      </div>
      <div v-else-if="list.phase.value === 'error'" class="v2-riders__phase v2-riders__phase--error">
        <p>{{ list.errorText.value }}</p>
        <el-button @click="list.reload()">
          {{ t('admin.v2.common.retry') }}
        </el-button>
      </div>
      <el-empty
        v-else-if="list.rows.value.length === 0"
        :description="t('admin.v2.riders.empty')"
      />
      <template v-else>
        <el-table
          :data="list.rows.value"
          class="v2-riders__table"
        >
          <el-table-column
            :label="t('admin.v2.riders.colRider')"
            min-width="220"
          >
            <template #default="{ row }">
              <div class="v2-riders__identity">
                <span class="v2-riders__handle">{{ (row as RiderRow).handle || (row as RiderRow).userId }}</span>
                <span class="v2-riders__uid">{{ (row as RiderRow).userId }}</span>
              </div>
            </template>
          </el-table-column>
          <el-table-column
            :label="t('admin.v2.riders.colState')"
            min-width="110"
          >
            <template #default="{ row }">
              <el-tag
                size="small"
                :type="stateTag((row as RiderRow).state)"
              >
                {{ stateText((row as RiderRow).state) }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column
            :label="t('admin.v2.riders.colQualification')"
            min-width="110"
          >
            <template #default="{ row }">
              {{ (row as RiderRow).qualificationLevel || '—' }}
            </template>
          </el-table-column>
          <el-table-column
            :label="t('admin.v2.riders.colBalance')"
            min-width="140"
          >
            <template #default="{ row }">
              <span
                v-if="(row as RiderRow).walletAvailableMinor !== undefined"
                class="v2-riders__balance"
              >
                {{ formatMoneyMinor((row as RiderRow).walletAvailableMinor as number, (row as RiderRow).currency) }}
              </span>
              <span
                v-else
                class="v2-riders__absent"
              >{{ t('admin.v2.riders.noWallet') }}</span>
            </template>
          </el-table-column>
          <el-table-column
            :label="t('admin.v2.common.colActions')"
            min-width="160"
          >
            <template #default="{ row }">
              <el-button
                size="small"
                @click="openProfile((row as RiderRow).userId)"
              >
                {{ t('admin.v2.riders.viewProfile') }}
              </el-button>
            </template>
          </el-table-column>
        </el-table>
        <div class="v2-riders__more">
          <el-button
            v-if="list.hasMore.value"
            :disabled="list.busy.value"
            @click="list.loadMore()"
          >
            {{ t('admin.v2.common.loadMore') }}
          </el-button>
        </div>
      </template>
    </el-card>

    <!-- 查看即审计：跑腿档案弹窗（理由必填，进审计） -->
    <el-dialog
      v-model="profileOpen"
      :title="t('admin.v2.riders.profileTitle')"
      width="560px"
    >
      <div v-if="profilePhase === 'reason'">
        <p class="v2-riders__profile-reason-hint">{{ t('admin.v2.riders.profileReasonHint') }}</p>
        <el-input
          v-model="profileReason"
          type="textarea"
          :rows="3"
          maxlength="200"
          :placeholder="t('admin.v2.riders.profileReasonPlaceholder')"
        />
        <div class="v2-riders__profile-actions">
          <el-button @click="profileOpen = false">
            {{ t('admin.v2.common.cancel') }}
          </el-button>
          <el-button
            type="primary"
            :disabled="profileReason.trim().length < 2"
            @click="loadProfile"
          >
            {{ t('admin.v2.riders.profileOpen') }}
          </el-button>
        </div>
      </div>
      <div v-else-if="profilePhase === 'loading'" class="v2-riders__phase">
        {{ t('admin.v2.common.loading') }}
      </div>
      <div v-else-if="profilePhase === 'error'" class="v2-riders__phase v2-riders__phase--error">
        <p>{{ profileError }}</p>
      </div>
      <template v-else>
        <el-descriptions
          :column="1"
          border
        >
          <el-descriptions-item :label="t('admin.v2.riders.profileRider')">
            {{ profileHandle }}（{{ profileUserId }}）
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.riders.profilePhone')">
            {{ profile?.maskedPhone || '—' }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.riders.colState')">
            {{ profile?.rider ? stateText(profile.rider.state) : '—' }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.riders.colQualification')">
            {{ profile?.rider?.qualificationLevel || '—' }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.riders.profileStats')">
            {{ t('admin.v2.riders.profileStatsValue', {
              published: profile?.errandStats.publishedCount,
              ridden: profile?.errandStats.riddenCount,
              completedRider: profile?.errandStats.completedAsRider,
              completedPublisher: profile?.errandStats.completedAsPublisher,
              disputes: profile?.errandStats.disputesOpened,
            }) }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.riders.profileAudited')">
            {{ formatRfc3339(profile?.auditedAt) }}
          </el-descriptions-item>
        </el-descriptions>
        <p class="v2-riders__profile-recent-hint">{{ t('admin.v2.riders.profileRecentHint') }}</p>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
/**
 * 骑手列表：本校全部骑手档案行（派生生命周期 + 资质 + 钱包可用余额）。
 *
 * 数据口径（契约 GET /api/v2/admin/errand/riders）：
 *  - 余额两列在无钱包读模型时缺省（首笔资金事实才建档）——显示为「未开通」，不是 0；
 *  - 点击身份查完整跑腿档案走 GET /admin/users/{id}/errand-profile（查看即审计：
 *    每次调用写 ERRAND_PROFILE_VIEW 审计且理由必填），弹窗里如实回显审计时刻。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { listAdminRiders, getAdminUserErrandProfile } from '../../api/admin'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'
import { useCursorList } from '../shared/useCursorList'
import { formatMoneyMinor, formatRfc3339, RIDER_STATE_DOMAIN } from '../shared/format'

type Schemas = components['schemas']
type RiderRow = Schemas['AdminRiderRow']
type AdminRiderState = Schemas['AdminRiderState']
type ErrandUserProfile = Schemas['AdminErrandUserProfile']

const { t } = useI18n()

const stateFilter = ref<AdminRiderState | undefined>(undefined)

const list = useCursorList<RiderRow, { state?: AdminRiderState }>({
  fetchPage: (query) => listAdminRiders(query),
  filter: () => ({ state: stateFilter.value || undefined }),
})

const RIDER_STATE_TEXT: Record<string, string> = {
  PENDING: '待审',
  ACTIVE: '可接单',
  SUSPENDED: '停用',
}

function stateText(state: string | undefined): string {
  return state ? (RIDER_STATE_TEXT[state] ?? state) : '—'
}

function stateTag(state: string | undefined): 'success' | 'warning' | 'danger' | 'info' {
  switch (state) {
    case 'ACTIVE': return 'success'
    case 'SUSPENDED': return 'danger'
    case 'PENDING': return 'warning'
    default: return 'info'
  }
}

// 筛选变更即刷新（与刷新按钮同一条读路径）
watch(stateFilter, () => void list.reload())

// ------------------------------------------------------------------ 查看即审计的跑腿档案

const profileOpen = ref(false)
const profilePhase = ref<'reason' | 'loading' | 'error' | 'done'>('reason')
const profileReason = ref('')
const profileError = ref('')
const profileUserId = ref('')
const profileHandle = ref('')
const profile = ref<ErrandUserProfile | null>(null)

function openProfile(userId: string): void {
  profileUserId.value = userId
  profileHandle.value = list.rows.value.find(r => r.userId === userId)?.handle || ''
  profileReason.value = ''
  profilePhase.value = 'reason'
  profileOpen.value = true
}

async function loadProfile(): Promise<void> {
  // 与确认按钮的禁用条件同口径：理由不足 2 字不发起（服务端契约最小长度同样是 2）
  if (profileReason.value.trim().length < 2) return
  profilePhase.value = 'loading'
  try {
    profile.value = await getAdminUserErrandProfile(profileUserId.value, {
      reason: profileReason.value.trim(),
    })
    profilePhase.value = 'done'
  } catch (cause) {
    profileError.value = cause instanceof Error ? cause.message : String(cause)
    profilePhase.value = 'error'
  }
}

const profileLoading = computed(() => profilePhase.value === 'loading')

defineExpose({ list, stateFilter, profileOpen, profilePhase, profileReason, loadProfile, openProfile, profileLoading, RIDER_STATE_TEXT })

onMounted(() => {
  void list.reload()
})
</script>

<style scoped>
.v2-riders__bar {
  display: flex;
  align-items: center;
  gap: 12px;
}
.v2-riders__title {
  font-weight: 600;
}
.v2-riders__filter {
  width: 150px;
}
.v2-riders__note {
  margin-bottom: 12px;
}
.v2-riders__phase {
  padding: 40px 0;
  text-align: center;
  color: var(--feige-text-secondary, #646a73);
}
.v2-riders__phase--error {
  color: var(--el-color-danger, #d03050);
}
.v2-riders__table {
  width: 100%;
}
.v2-riders__identity {
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.v2-riders__handle {
  font-size: 13px;
  font-weight: 600;
  color: var(--feige-text-primary, #1f2329);
}
.v2-riders__uid {
  font-size: 11px;
  color: var(--feige-text-secondary, #a8abb2);
  word-break: break-all;
}
.v2-riders__balance {
  font-variant-numeric: tabular-nums;
  font-weight: 600;
}
.v2-riders__absent {
  color: var(--feige-text-secondary, #a8abb2);
  font-size: 12px;
}
.v2-riders__more {
  margin-top: 12px;
  text-align: center;
}
.v2-riders__profile-reason-hint,
.v2-riders__profile-recent-hint {
  margin: 0 0 12px;
  font-size: 12px;
  color: var(--feige-text-secondary, #646a73);
  line-height: 1.7;
}
.v2-riders__profile-actions {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
}
</style>
