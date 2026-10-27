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

      <div v-if="list.phase.value === 'loading' && list.loaded.value.length === 0" class="v2-riders__phase">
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
          <!-- P3-29 平台半区两列：写入口开了（service-window / service-zone），
               这里必须让运维看得见当前配置——“骑手接不了单”在管理端要能核对现状。 -->
          <el-table-column
            :label="t('admin.v2.riders.colServiceWindow')"
            min-width="150"
          >
            <template #default="{ row }">
              <span :class="(row as RiderRow).serviceWindowFromMinute === undefined ? 'v2-riders__absent' : ''">
                {{ serviceWindowText(row as RiderRow) }}
              </span>
            </template>
          </el-table-column>
          <el-table-column
            :label="t('admin.v2.riders.colAllowedZone')"
            min-width="120"
          >
            <template #default="{ row }">
              <span :class="(row as RiderRow).allowedZone ? '' : 'v2-riders__absent'">
                {{ (row as RiderRow).allowedZone || t('admin.v2.riders.unrestricted') }}
              </span>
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
            min-width="280"
          >
            <template #default="{ row }">
              <div class="v2-riders__actions">
                <el-button
                  size="small"
                  @click="openProfile((row as RiderRow).userId)"
                >
                  {{ t('admin.v2.riders.viewProfile') }}
                </el-button>
                <!-- P0-1：审批只在待审态可用（已审批由服务端 409 兜底，这里先挡住必然失败的请求） -->
                <el-button
                  size="small"
                  type="primary"
                  :disabled="busy || (row as RiderRow).state !== 'PENDING'"
                  @click="openApprove(row as RiderRow)"
                >
                  {{ t('admin.v2.riders.approve') }}
                </el-button>
                <el-button
                  size="small"
                  :type="(row as RiderRow).state === 'SUSPENDED' ? 'success' : 'warning'"
                  :disabled="busy || (row as RiderRow).state === 'PENDING'"
                  @click="openSuspend(row as RiderRow)"
                >
                  {{ (row as RiderRow).state === 'SUSPENDED' ? t('admin.v2.riders.suspendLiftAction') : t('admin.v2.riders.suspendAction') }}
                </el-button>
                <!-- P0-1：驳回只在待审态可用（已审批请改用停用，已驳回由骑手补件后重新进入审核；
                     服务端 setDenial 谓词 approved_at IS NULL AND denied_at IS NULL 兜底 409） -->
                <el-button
                  size="small"
                  type="danger"
                  :disabled="busy || (row as RiderRow).state !== 'PENDING'"
                  @click="openDeny(row as RiderRow)"
                >
                  {{ t('admin.v2.riders.deny') }}
                </el-button>
                <!-- P1-13：资质等级调整（此前 qualification_level 只有建档一个写入点且恒 BASIC，
                     requiredRiderTier>=2 的订单永久无人可接）。只作用于已审批档案（ACTIVE/SUSPENDED）——
                     待审/已驳回档案服务端 409 提示先审批，本页先挡住这种必然失败的请求。 -->
                <el-button
                  size="small"
                  :disabled="busy || !qualifiable((row as RiderRow).state)"
                  @click="openQualify(row as RiderRow)"
                >
                  {{ t('admin.v2.riders.qualify') }}
                </el-button>
                <!-- P3-29 可服务时段 / 可服务区域：同样只作用于已审批档案
                     （待审/已驳回档案服务端 409 提示先审批，本页先挡）。 -->
                <el-button
                  size="small"
                  :disabled="busy || !qualifiable((row as RiderRow).state)"
                  @click="openServiceWindow(row as RiderRow)"
                >
                  {{ t('admin.v2.riders.serviceWindow') }}
                </el-button>
                <el-button
                  size="small"
                  :disabled="busy || !qualifiable((row as RiderRow).state)"
                  @click="openServiceZone(row as RiderRow)"
                >
                  {{ t('admin.v2.riders.serviceZone') }}
                </el-button>
              </div>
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

    <!-- P0-1 骑手审批（敏感写操作：理由 + 审批引用进 operation_audit） -->
    <el-dialog
      v-model="approveOpen"
      :title="t('admin.v2.riders.approveTitle')"
      width="520px"
      :close-on-click-modal="false"
    >
      <p class="v2-riders__fact">
        {{ t('admin.v2.riders.factState', { handle: approveTarget.handle || approveTarget.userId, state: stateText(approveTarget.state) }) }}
      </p>
      <p class="v2-riders__hint">
        {{ t('admin.v2.riders.approveHint') }}
      </p>
      <el-form>
        <el-form-item :label="t('admin.v2.riders.labelApprovalId')">
          <el-input v-model="approveApprovalId" :placeholder="t('admin.v2.riders.approveApprovalPlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.riders.labelApproveReason')">
          <el-input
            v-model="approveReason"
            type="textarea"
            :rows="3"
            maxlength="500"
            show-word-limit
            :placeholder="t('admin.v2.riders.reasonPlaceholder')"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="busy" @click="approveOpen = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :disabled="busy" @click="confirmApprove">{{ t('admin.v2.riders.confirmApprove') }}</el-button>
      </template>
    </el-dialog>

    <!-- P0-1 停用 / 解除停用 -->
    <el-dialog
      v-model="suspendOpen"
      :title="suspendLifting ? t('admin.v2.riders.liftSuspendTitle') : t('admin.v2.riders.suspendTitle')"
      width="520px"
      :close-on-click-modal="false"
    >
      <p class="v2-riders__fact">
        {{ t('admin.v2.riders.factState', { handle: suspendTarget.handle || suspendTarget.userId, state: stateText(suspendTarget.state) }) }}
      </p>
      <el-form>
        <el-form-item v-if="!suspendLifting" :label="t('admin.v2.riders.labelSuspendUntil')">
          <el-input v-model="suspendUntil" :placeholder="t('admin.v2.riders.suspendUntilPlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.riders.labelApprovalId')">
          <el-input v-model="suspendApprovalId" :placeholder="t('admin.v2.riders.suspendApprovalPlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.riders.labelReason')">
          <el-input
            v-model="suspendReason"
            type="textarea"
            :rows="3"
            maxlength="500"
            show-word-limit
            :placeholder="t('admin.v2.riders.reasonPlaceholder')"
          />
        </el-form-item>
      </el-form>
      <p class="v2-riders__hint">
        {{ suspendLifting ? t('admin.v2.riders.suspendLiftHint') : t('admin.v2.riders.suspendHint') }}
        {{ t('admin.v2.riders.suspendHintSuffix') }}
      </p>
      <template #footer>
        <el-button :disabled="busy" @click="suspendOpen = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :disabled="busy" @click="confirmSuspend">
          {{ suspendLifting ? t('admin.v2.riders.confirmSuspendLift') : t('admin.v2.riders.confirmSuspend') }}
        </el-button>
      </template>
    </el-dialog>

    <!-- P0-1 驳回骑手（敏感写操作：理由 + 审批引用进 operation_audit；仅待审态） -->
    <el-dialog
      v-model="denyOpen"
      :title="t('admin.v2.riders.denyTitle')"
      width="520px"
      :close-on-click-modal="false"
    >
      <p class="v2-riders__fact">
        {{ t('admin.v2.riders.factState', { handle: denyTarget.handle || denyTarget.userId, state: stateText(denyTarget.state) }) }}
      </p>
      <p class="v2-riders__hint">
        {{ t('admin.v2.riders.denyHint') }}
      </p>
      <el-form>
        <el-form-item :label="t('admin.v2.riders.labelApprovalId')">
          <el-input v-model="denyApprovalId" :placeholder="t('admin.v2.riders.denyApprovalPlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.riders.labelDenyReason')">
          <el-input
            v-model="denyReason"
            type="textarea"
            :rows="3"
            maxlength="500"
            show-word-limit
            :placeholder="t('admin.v2.riders.denyReasonPlaceholder')"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="busy" @click="denyOpen = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="danger" :disabled="busy" @click="confirmDeny">{{ t('admin.v2.riders.confirmDeny') }}</el-button>
      </template>
    </el-dialog>

    <!-- P1-13 调整资质等级（敏感写操作：理由 + 审批引用进 operation_audit；降级同径） -->
    <el-dialog
      v-model="qualifyOpen"
      :title="t('admin.v2.riders.qualifyTitle')"
      width="520px"
      :close-on-click-modal="false"
    >
      <p class="v2-riders__fact">
        {{ t('admin.v2.riders.factState', { handle: qualifyTarget.handle || qualifyTarget.userId, state: stateText(qualifyTarget.state) }) }}
      </p>
      <p class="v2-riders__hint">
        {{ t('admin.v2.riders.qualifyHint') }}
      </p>
      <el-form>
        <el-form-item :label="t('admin.v2.riders.labelQualificationLevel')">
          <el-select v-model="qualifyLevel" style="width: 100%">
            <el-option
              v-for="level in QUALIFICATION_LEVEL_DOMAIN"
              :key="level"
              :label="qualificationLevelText(level)"
              :value="level"
            />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('admin.v2.riders.labelApprovalId')">
          <el-input v-model="qualifyApprovalId" :placeholder="t('admin.v2.riders.qualifyApprovalPlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.riders.labelQualifyReason')">
          <el-input
            v-model="qualifyReason"
            type="textarea"
            :rows="3"
            maxlength="500"
            show-word-limit
            :placeholder="t('admin.v2.riders.qualifyReasonPlaceholder')"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="busy" @click="qualifyOpen = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :disabled="busy" @click="confirmQualify">{{ t('admin.v2.riders.confirmQualify') }}</el-button>
      </template>
    </el-dialog>

    <!-- P3-29 配置可服务时段（当日分钟窗口；与校园区域闸同一把尺子） -->
    <el-dialog
      v-model="serviceWindowOpen"
      :title="t('admin.v2.riders.serviceWindowTitle')"
      width="520px"
      :close-on-click-modal="false"
    >
      <p class="v2-riders__fact">
        {{ t('admin.v2.riders.factState', { handle: serviceWindowTarget.handle || serviceWindowTarget.userId, state: stateText(serviceWindowTarget.state) }) }}
      </p>
      <p class="v2-riders__hint">
        {{ t('admin.v2.riders.serviceWindowHint') }}
      </p>
      <el-form>
        <el-form-item :label="t('admin.v2.riders.labelServiceWindowFrom')">
          <el-select v-model="serviceWindowFrom" style="width: 100%" filterable clearable>
            <el-option
              v-for="minute in MINUTE_OPTIONS"
              :key="minute"
              :label="minuteText(minute)"
              :value="minute"
            />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('admin.v2.riders.labelServiceWindowTo')">
          <el-select v-model="serviceWindowTo" style="width: 100%" filterable clearable>
            <el-option
              v-for="minute in MINUTE_OPTIONS"
              :key="minute"
              :label="minuteText(minute)"
              :value="minute"
            />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('admin.v2.riders.labelApprovalId')">
          <el-input v-model="serviceWindowApprovalId" :placeholder="t('admin.v2.riders.qualifyApprovalPlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.riders.labelQualifyReason')">
          <el-input
            v-model="serviceWindowReason"
            type="textarea"
            :rows="3"
            maxlength="500"
            show-word-limit
            :placeholder="t('admin.v2.riders.qualifyReasonPlaceholder')"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="busy" @click="serviceWindowOpen = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :disabled="busy" @click="confirmServiceWindow">{{ t('admin.v2.riders.confirmServiceWindow') }}</el-button>
      </template>
    </el-dialog>

    <!-- P3-29 配置可服务校园区域（空 = 取消限制） -->
    <el-dialog
      v-model="serviceZoneOpen"
      :title="t('admin.v2.riders.serviceZoneTitle')"
      width="520px"
      :close-on-click-modal="false"
    >
      <p class="v2-riders__fact">
        {{ t('admin.v2.riders.factState', { handle: serviceZoneTarget.handle || serviceZoneTarget.userId, state: stateText(serviceZoneTarget.state) }) }}
      </p>
      <p class="v2-riders__hint">
        {{ t('admin.v2.riders.serviceZoneHint') }}
      </p>
      <el-form>
        <el-form-item :label="t('admin.v2.riders.labelAllowedZone')">
          <el-input v-model="serviceZoneName" maxlength="64" show-word-limit :placeholder="t('admin.v2.riders.allowedZonePlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.riders.labelApprovalId')">
          <el-input v-model="serviceZoneApprovalId" :placeholder="t('admin.v2.riders.qualifyApprovalPlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.riders.labelQualifyReason')">
          <el-input
            v-model="serviceZoneReason"
            type="textarea"
            :rows="3"
            maxlength="500"
            show-word-limit
            :placeholder="t('admin.v2.riders.qualifyReasonPlaceholder')"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="busy" @click="serviceZoneOpen = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :disabled="busy" @click="confirmServiceZone">{{ t('admin.v2.riders.confirmServiceZone') }}</el-button>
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
import { ElMessage } from 'element-plus'
import { approveErrandRider, denyErrandRider, listAdminRiders, getAdminUserErrandProfile, setErrandRiderQualification, setErrandRiderServiceWindow, setErrandRiderServiceZone, suspendErrandRider } from '../../api/admin'
import type { components } from '@api-schema'
import { useCursorList } from '../shared/useCursorList'
import { formatMoneyMinor, formatRfc3339, RIDER_QUALIFICATION_LEVEL_DOMAIN, RIDER_STATE_DOMAIN } from '../shared/format'
import { describeActionFailure } from '../shared/errors'

type Schemas = components['schemas']
type RiderRow = Schemas['AdminRiderRow']
type AdminRiderState = Schemas['AdminRiderState']
type ErrandUserProfile = Schemas['AdminErrandUserProfile']
type QualificationLevel = NonNullable<RiderRow['qualificationLevel']>
const QUALIFICATION_LEVEL_DOMAIN = RIDER_QUALIFICATION_LEVEL_DOMAIN as readonly QualificationLevel[]

const { t } = useI18n()

// 状态/资质展示文案走 i18n（admin.v2.riders.state* / level*）：在 setup 时按当前 locale
// 构建一次展示表（保持与原静态常量同形，单测仍按其中文值断言）；管理端运行期不切语言。
const QUALIFICATION_LEVEL_TEXT: Record<QualificationLevel, string> = {
  BASIC: t('admin.v2.riders.levelBasic'),
  VERIFIED: t('admin.v2.riders.levelVerified'),
  PRO: t('admin.v2.riders.levelPro'),
}

function qualificationLevelText(level: string | undefined): string {
  return level ? (QUALIFICATION_LEVEL_TEXT[level as QualificationLevel] ?? level) : '—'
}

const stateFilter = ref<AdminRiderState | undefined>(undefined)

const list = useCursorList<RiderRow, { state?: AdminRiderState }>({
  fetchPage: (query) => listAdminRiders(query),
  filter: () => ({ state: stateFilter.value || undefined }),
})

const RIDER_STATE_TEXT: Record<string, string> = {
  PENDING: t('admin.v2.riders.statePending'),
  ACTIVE: t('admin.v2.riders.stateActive'),
  SUSPENDED: t('admin.v2.riders.stateSuspended'),
  DENIED: t('admin.v2.riders.stateDenied'),
}

function stateText(state: string | undefined): string {
  return state ? (RIDER_STATE_TEXT[state] ?? state) : '—'
}

function stateTag(state: string | undefined): 'success' | 'warning' | 'danger' | 'info' {
  switch (state) {
    case 'ACTIVE': return 'success'
    case 'SUSPENDED': return 'danger'
    case 'PENDING': return 'warning'
    case 'DENIED': return 'danger'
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
    profileError.value = describeActionFailure(cause)
    profilePhase.value = 'error'
  }
}

const profileLoading = computed(() => profilePhase.value === 'loading')

// ------------------------------------------------------------------ P0-1 审批 / 停用

const busy = ref(false)
const EMPTY_ROW: RiderRow = { userId: '' } as RiderRow

// 审批
const approveOpen = ref(false)
const approveTarget = ref<RiderRow>(EMPTY_ROW)
const approveApprovalId = ref('')
const approveReason = ref('')

function openApprove(row: RiderRow): void {
  approveTarget.value = row
  approveApprovalId.value = ''
  approveReason.value = ''
  approveOpen.value = true
}

function prepareApprove(): { ok: true; body: Schemas['ErrandRiderApproveRequest'] } | { ok: false; warning: string } {
  if (approveTarget.value.state !== 'PENDING') {
    return { ok: false as const, warning: '仅待审骑手可审批（服务端同样会 409，本页不发这种请求）' }
  }
  const approval = approveApprovalId.value.trim()
  if (approval === '') return { ok: false as const, warning: '审批必须携带审批单 approvalId（服务端缺位即 409）' }
  const reason = approveReason.value.trim()
  if (reason.length < 2 || reason.length > 500) return { ok: false as const, warning: '审批理由需 2~500 字' }
  return { ok: true as const, body: { approvalId: approval, reason } }
}

async function confirmApprove(): Promise<void> {
  const prepared = prepareApprove()
  if (!prepared.ok) {
    ElMessage.warning(prepared.warning)
    return
  }
  busy.value = true
  try {
    await approveErrandRider(approveTarget.value.userId, prepared.body)
    approveOpen.value = false
    ElMessage.success('骑手已审批，可接单')
    await list.reload()
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  } finally {
    busy.value = false
  }
}

// 停用 / 解除停用（suspendedUntil 缺席即解除）
const suspendOpen = ref(false)
const suspendTarget = ref<RiderRow>(EMPTY_ROW)
const suspendLifting = ref(false)
const suspendUntil = ref('')
const suspendApprovalId = ref('')
const suspendReason = ref('')

function openSuspend(row: RiderRow): void {
  suspendTarget.value = row
  suspendLifting.value = row.state === 'SUSPENDED'
  suspendUntil.value = ''
  suspendApprovalId.value = ''
  suspendReason.value = ''
  suspendOpen.value = true
}

function prepareSuspend(): { ok: true; body: Schemas['ErrandRiderSuspendRequest'] } | { ok: false; warning: string } {
  if (suspendTarget.value.state === 'PENDING') {
    return { ok: false as const, warning: '待审档案不可停用，请先审批' }
  }
  const approval = suspendApprovalId.value.trim()
  if (approval === '') return { ok: false as const, warning: '停用必须携带审批单 approvalId（服务端缺位即 409）' }
  const reason = suspendReason.value.trim()
  if (reason.length < 2 || reason.length > 500) return { ok: false as const, warning: '操作理由需 2~500 字' }
  const raw = suspendUntil.value.trim()
  if (!suspendLifting.value && raw === '') {
    return { ok: false as const, warning: '停用须填写截止时刻（RFC3339）；解除停用请用「解除停用」按钮' }
  }
  if (!suspendLifting.value) {
    const at = Date.parse(raw)
    if (Number.isNaN(at)) return { ok: false as const, warning: '停用截止不是合法 RFC3339 时刻' }
    if (at <= Date.now()) return { ok: false as const, warning: '停用截止必须晚于当前时刻（服务端同样会 400）' }
  }
  const body: Schemas['ErrandRiderSuspendRequest'] = { approvalId: approval, reason }
  if (!suspendLifting.value) body.suspendedUntil = raw
  return { ok: true as const, body }
}

async function confirmSuspend(): Promise<void> {
  const prepared = prepareSuspend()
  if (!prepared.ok) {
    ElMessage.warning(prepared.warning)
    return
  }
  busy.value = true
  try {
    await suspendErrandRider(suspendTarget.value.userId, prepared.body)
    suspendOpen.value = false
    ElMessage.success(suspendLifting.value ? '已解除停用' : '已停用')
    await list.reload()
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  } finally {
    busy.value = false
  }
}

// 驳回（仅待审态；驳回理由进审计且骑手端可见，骑手补件后重新进入审核）
const denyOpen = ref(false)
const denyTarget = ref<RiderRow>(EMPTY_ROW)
const denyApprovalId = ref('')
const denyReason = ref('')

function openDeny(row: RiderRow): void {
  denyTarget.value = row
  denyApprovalId.value = ''
  denyReason.value = ''
  denyOpen.value = true
}

function prepareDeny(): { ok: true; body: Schemas['ErrandRiderDenyRequest'] } | { ok: false; warning: string } {
  if (denyTarget.value.state !== 'PENDING') {
    return { ok: false as const, warning: '仅待审骑手可驳回（已审批请改用停用；服务端同样会 409，本页不发这种请求）' }
  }
  const approval = denyApprovalId.value.trim()
  if (approval === '') return { ok: false as const, warning: '驳回必须携带审批单 approvalId（服务端缺位即 409）' }
  const reason = denyReason.value.trim()
  if (reason.length < 2 || reason.length > 500) return { ok: false as const, warning: '驳回理由需 2~500 字' }
  return { ok: true as const, body: { approvalId: approval, reason } }
}

async function confirmDeny(): Promise<void> {
  const prepared = prepareDeny()
  if (!prepared.ok) {
    ElMessage.warning(prepared.warning)
    return
  }
  busy.value = true
  try {
    await denyErrandRider(denyTarget.value.userId, prepared.body)
    denyOpen.value = false
    ElMessage.success('已驳回，骑手可补件后重新提交审核')
    await list.reload()
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  } finally {
    busy.value = false
  }
}

// P1-13 资质等级调整（此前 qualification_level 恒 BASIC ⇒ requiredRiderTier>=2 的订单永久无人可接）
const qualifyOpen = ref(false)
const qualifyTarget = ref<RiderRow>(EMPTY_ROW)
const qualifyLevel = ref<QualificationLevel>('BASIC')
const qualifyApprovalId = ref('')
const qualifyReason = ref('')

/** 只有已审批档案可调等级：ACTIVE / SUSPENDED。待审/已驳回档案服务端 409，本页先挡。 */
function qualifiable(state: string | undefined): boolean {
  return state === 'ACTIVE' || state === 'SUSPENDED'
}

function openQualify(row: RiderRow): void {
  qualifyTarget.value = row
  qualifyLevel.value = (row.qualificationLevel as QualificationLevel) || 'BASIC'
  qualifyApprovalId.value = ''
  qualifyReason.value = ''
  qualifyOpen.value = true
}

function prepareQualify(): { ok: true; body: Schemas['ErrandRiderQualificationRequest'] } | { ok: false; warning: string } {
  if (!qualifiable(qualifyTarget.value.state)) {
    return { ok: false as const, warning: '仅已审批档案可调整资质等级，请先审批（服务端同样会 409，本页不发这种请求）' }
  }
  const approval = qualifyApprovalId.value.trim()
  if (approval === '') return { ok: false as const, warning: '调整必须携带审批单 approvalId（服务端缺位即 409）' }
  const reason = qualifyReason.value.trim()
  if (reason.length < 2 || reason.length > 500) return { ok: false as const, warning: '调整理由需 2~500 字' }
  return { ok: true as const, body: { level: qualifyLevel.value, approvalId: approval, reason } }
}

async function confirmQualify(): Promise<void> {
  const prepared = prepareQualify()
  if (!prepared.ok) {
    ElMessage.warning(prepared.warning)
    return
  }
  busy.value = true
  try {
    await setErrandRiderQualification(qualifyTarget.value.userId, prepared.body)
    qualifyOpen.value = false
    ElMessage.success(`资质等级已调整为 ${qualificationLevelText(qualifyLevel.value)}`)
    await list.reload()
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  } finally {
    busy.value = false
  }
}

// P3-29 可服务时段 / 可服务区域
//
// 两个字段在此前零写入口（active_from/active_to 恒 NULL ⇒ 时段判定恒真、
// OUT_OF_SERVICE_WINDOW 是死决策码；allowed_zone 零写入口 + 零判定读者）。
// 单位取当日分钟（0~1439），与校园区域配置同一把尺子。
const MINUTE_OPTIONS: number[] = Array.from({ length: 96 }, (_unused, index) => index * 15)

function minuteText(minute: number): string {
  const h = String(Math.floor(minute / 60)).padStart(2, '0')
  const m = String(minute % 60).padStart(2, '0')
  return `${h}:${m}`
}

/** 行内回显当前时段：两端皆空 = 不限制（历史行即此）；from > to 会标出跳零点。 */
function serviceWindowText(row: RiderRow): string {
  const from = row.serviceWindowFromMinute
  const to = row.serviceWindowToMinute
  if (from === undefined && to === undefined) return t('admin.v2.riders.unrestricted')
  const fromText = from === undefined ? '00:00' : minuteText(from)
  const toText = to === undefined ? '24:00' : minuteText(to)
  const crossMidnight = from !== undefined && to !== undefined && from > to
  return `${fromText}–${toText}${crossMidnight ? t('admin.v2.riders.crossMidnight') : ''}`
}

const serviceWindowOpen = ref(false)
const serviceWindowTarget = ref<RiderRow>(EMPTY_ROW)
const serviceWindowFrom = ref<number | undefined>(undefined)
const serviceWindowTo = ref<number | undefined>(undefined)
const serviceWindowApprovalId = ref('')
const serviceWindowReason = ref('')

const serviceZoneOpen = ref(false)
const serviceZoneTarget = ref<RiderRow>(EMPTY_ROW)
const serviceZoneName = ref('')
const serviceZoneApprovalId = ref('')
const serviceZoneReason = ref('')

function openServiceWindow(row: RiderRow): void {
  serviceWindowTarget.value = row
  serviceWindowFrom.value = row.serviceWindowFromMinute
  serviceWindowTo.value = row.serviceWindowToMinute
  serviceWindowApprovalId.value = ''
  serviceWindowReason.value = ''
  serviceWindowOpen.value = true
}

function prepareServiceWindow(): { ok: true; body: Schemas['ErrandRiderServiceWindowRequest'] } | { ok: false; warning: string } {
  if (!qualifiable(serviceWindowTarget.value.state)) {
    return { ok: false as const, warning: '仅已审批档案可配置可服务时段，请先审批（服务端同样会 409，本页不发这种请求）' }
  }
  const from = serviceWindowFrom.value
  const to = serviceWindowTo.value
  // 零宽窗口（from == to）等价于“永关”，而骑手侧只会看到“此刻不在可服务时段内”——无法自证，故前端先挡。
  if (from !== undefined && to !== undefined && from === to) {
    return { ok: false as const, warning: '起止时刻相同是零宽窗口（等于永关）；不限制请两个都清空' }
  }
  const approval = serviceWindowApprovalId.value.trim()
  if (approval === '') return { ok: false as const, warning: '配置必须携带审批单 approvalId（服务端缺位即 409）' }
  const reason = serviceWindowReason.value.trim()
  if (reason.length < 2 || reason.length > 500) return { ok: false as const, warning: '配置理由需 2~500 字' }
  return {
    ok: true as const,
    body: {
      activeFromMinute: from,
      activeToMinute: to,
      approvalId: approval,
      reason,
    },
  }
}

async function confirmServiceWindow(): Promise<void> {
  const prepared = prepareServiceWindow()
  if (!prepared.ok) {
    ElMessage.warning(prepared.warning)
    return
  }
  busy.value = true
  try {
    await setErrandRiderServiceWindow(serviceWindowTarget.value.userId, prepared.body)
    serviceWindowOpen.value = false
    ElMessage.success(`可服务时段已更新：${serviceWindowText(serviceWindowTarget.value)}`)
    await list.reload()
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  } finally {
    busy.value = false
  }
}

function openServiceZone(row: RiderRow): void {
  serviceZoneTarget.value = row
  serviceZoneName.value = row.allowedZone ?? ''
  serviceZoneApprovalId.value = ''
  serviceZoneReason.value = ''
  serviceZoneOpen.value = true
}

function prepareServiceZone(): { ok: true; body: Schemas['ErrandRiderServiceZoneRequest'] } | { ok: false; warning: string } {
  if (!qualifiable(serviceZoneTarget.value.state)) {
    return { ok: false as const, warning: '仅已审批档案可配置可服务区域，请先审批（服务端同样会 409，本页不发这种请求）' }
  }
  const zone = serviceZoneName.value.trim()
  if (zone.length > 64) return { ok: false as const, warning: '区域名长度必须落在 1~64' }
  const approval = serviceZoneApprovalId.value.trim()
  if (approval === '') return { ok: false as const, warning: '配置必须携带审批单 approvalId（服务端缺位即 409）' }
  const reason = serviceZoneReason.value.trim()
  if (reason.length < 2 || reason.length > 500) return { ok: false as const, warning: '配置理由需 2~500 字' }
  return {
    ok: true as const,
    body: {
      allowedZone: zone === '' ? undefined : zone,
      approvalId: approval,
      reason,
    },
  }
}

async function confirmServiceZone(): Promise<void> {
  const prepared = prepareServiceZone()
  if (!prepared.ok) {
    ElMessage.warning(prepared.warning)
    return
  }
  busy.value = true
  try {
    await setErrandRiderServiceZone(serviceZoneTarget.value.userId, prepared.body)
    serviceZoneOpen.value = false
    ElMessage.success(`可服务区域已更新：${serviceZoneName.value.trim() || t('admin.v2.riders.unrestricted')}`)
    await list.reload()
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  } finally {
    busy.value = false
  }
}

defineExpose({
  list, stateFilter, profileOpen, profilePhase, profileReason, loadProfile, openProfile, profileLoading, RIDER_STATE_TEXT,
  busy,
  approveOpen, approveTarget, approveApprovalId, approveReason, openApprove, prepareApprove, confirmApprove,
  suspendOpen, suspendTarget, suspendLifting, suspendUntil, suspendApprovalId, suspendReason, openSuspend, prepareSuspend, confirmSuspend,
  denyOpen, denyTarget, denyApprovalId, denyReason, openDeny, prepareDeny, confirmDeny,
  qualifyOpen, qualifyTarget, qualifyLevel, qualifyApprovalId, qualifyReason, qualifiable, openQualify, prepareQualify, confirmQualify, qualificationLevelText, QUALIFICATION_LEVEL_TEXT,
  serviceWindowOpen, serviceWindowTarget, serviceWindowFrom, serviceWindowTo, serviceWindowApprovalId, serviceWindowReason,
  openServiceWindow, prepareServiceWindow, confirmServiceWindow, serviceWindowText, minuteText, MINUTE_OPTIONS,
  serviceZoneOpen, serviceZoneTarget, serviceZoneName, serviceZoneApprovalId, serviceZoneReason,
  openServiceZone, prepareServiceZone, confirmServiceZone,
})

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
.v2-riders__actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.v2-riders__fact {
  margin: 0 0 12px;
  color: #646a73;
  font-size: 13px;
}
.v2-riders__hint {
  margin: 8px 0 0;
  color: #a8abb2;
  font-size: 12px;
  line-height: 1.6;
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
