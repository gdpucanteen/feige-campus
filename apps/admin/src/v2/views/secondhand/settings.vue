<template>
  <div class="v2-sh-settings">
    <el-card>
      <template #header>
        <div class="v2-sh-settings__bar">
          <span class="v2-sh-settings__title">二手闲置全局设置</span>
          <div>
            <el-tag class="v2-sh-settings__version">当前版本 v{{ version }}</el-tag>
            <el-button :disabled="busy" @click="reload">刷新</el-button>
          </div>
        </div>
      </template>

      <el-alert
        class="v2-sh-settings__note"
        type="info"
        :closable="false"
        title="额度、会员、毕业季与 IM 保留口径全部由本页配置驱动；保存即生效（版本 +1 并落操作审计）。权限/收费/删除类操作在配置读取失败时会安全拒绝（fail-closed）。"
      />

      <div v-if="phase === 'loading'" class="v2-sh-settings__phase">加载中…</div>
      <div v-else-if="phase === 'error'" class="v2-sh-settings__phase v2-sh-settings__phase--error">
        <p>{{ errorText }}</p>
        <el-button @click="reload">重试</el-button>
      </div>
      <template v-else>
        <h4>发布额度</h4>
        <el-form label-width="190px">
          <el-form-item label="免费在线商品数">
            <el-input-number v-model="form.freeListingQuota" :min="0" :max="999" />
            <span class="v2-sh-settings__hint">0 = 免费不限制；文档默认 4</span>
          </el-form-item>
          <el-form-item label="免费不限制开关">
            <el-switch v-model="form.freeUnlimited" />
          </el-form-item>
          <el-form-item label="超额触发会员引导">
            <el-switch v-model="form.membershipTriggerEnabled" />
            <span class="v2-sh-settings__hint">关闭后超额直接拒绝发布，不引导购买会员</span>
          </el-form-item>
        </el-form>

        <h4>会员产品</h4>
        <el-table :data="form.plans" size="small">
          <el-table-column label="周期" width="140">
            <template #default="{ row }">
              <el-select v-model="row.planCode" size="small" style="width: 110px">
                <el-option v-for="code in PLAN_CODES" :key="code" :value="code" :label="PLAN_LABELS[code]" />
              </el-select>
            </template>
          </el-table-column>
          <el-table-column label="启用" width="80">
            <template #default="{ row }">
              <el-switch v-model="row.enabled" />
            </template>
          </el-table-column>
          <el-table-column label="价格（分）" width="160">
            <template #default="{ row }">
              <el-input-number v-model="row.priceAmountMinor" :min="1" :max="9999999" size="small" />
            </template>
          </el-table-column>
          <el-table-column label="加成额度（件）" width="150">
            <template #default="{ row }">
              <el-input-number v-model="row.bonusQuota" :min="0" :max="999" size="small" />
            </template>
          </el-table-column>
          <el-table-column label="时长（天）" width="150">
            <template #default="{ row }">
              <el-input-number v-model="row.durationDays" :min="1" :max="3650" size="small" />
            </template>
          </el-table-column>
          <el-table-column label="操作" width="90">
            <template #default="{ $index }">
              <el-button size="small" text type="danger" @click="removePlan($index)">删除</el-button>
            </template>
          </el-table-column>
        </el-table>
        <el-button class="v2-sh-settings__add" size="small" :disabled="form.plans.length >= 4" @click="addPlan">
          添加周期
        </el-button>

        <h4>交易服务费与会员折扣</h4>
        <el-alert class="v2-sh-settings__note" type="info" :closable="false"
                  title="费率单位为基点：100 = 1%，10000 = 100%。买家服务费加在商品价上；卖家佣金从商品价中扣除；会员折扣按比例减免对应费用。默认均为 0。" />
        <el-form label-width="210px">
          <el-form-item label="买家服务费（基点）">
            <el-input-number v-model="form.feePolicy.buyerServiceFeeBps" :min="0" :max="10000" />
          </el-form-item>
          <el-form-item label="卖家成交佣金（基点）">
            <el-input-number v-model="form.feePolicy.sellerCommissionBps" :min="0" :max="10000" />
          </el-form-item>
          <el-form-item label="会员买家服务费折扣（基点）">
            <el-input-number v-model="form.feePolicy.memberServiceFeeDiscountBps" :min="0" :max="10000" />
            <span class="v2-sh-settings__hint">10000 = 会员免买家服务费</span>
          </el-form-item>
          <el-form-item label="会员卖家佣金折扣（基点）">
            <el-input-number v-model="form.feePolicy.memberCommissionDiscountBps" :min="0" :max="10000" />
            <span class="v2-sh-settings__hint">10000 = 会员免卖家佣金</span>
          </el-form-item>
        </el-form>

        <h4>毕业季活动</h4>
        <el-form label-width="190px">
          <el-form-item label="启用">
            <el-switch v-model="form.graduationEnabled" />
          </el-form-item>
          <el-form-item label="开始时间">
            <el-date-picker v-model="form.graduationStartsAt" type="datetime" value-format="YYYY-MM-DDTHH:mm:ssZ" />
          </el-form-item>
          <el-form-item label="结束时间">
            <el-date-picker v-model="form.graduationEndsAt" type="datetime" value-format="YYYY-MM-DDTHH:mm:ssZ" />
          </el-form-item>
          <el-form-item label="活动免费额度">
            <el-input-number v-model="form.graduationQuota" :min="0" :max="999" />
            <span class="v2-sh-settings__hint">窗口内覆盖普通额度（例如 20 件）</span>
          </el-form-item>
          <el-form-item label="活动免费不限制">
            <el-switch v-model="form.graduationUnlimited" />
          </el-form-item>
          <el-form-item label="活动标题">
            <el-input v-model="form.graduationTitle" maxlength="64" style="width: 320px" />
          </el-form-item>
          <el-form-item label="活动公告">
            <el-input v-model="form.graduationAnnouncement" type="textarea" maxlength="500" :rows="3" style="width: 480px" />
          </el-form-item>
        </el-form>

        <h4>发布审核</h4>
        <el-form label-width="190px">
          <el-form-item label="商品发布审核">
            <el-switch v-model="form.reviewEnabled" />
            <span class="v2-sh-settings__hint">开启后新发布进入"二手商品审核"队列，管理员通过才上架；关闭=发布即上架</span>
          </el-form-item>
        </el-form>

        <h4>到期超额处理</h4>
        <el-form label-width="190px">
          <el-form-item label="超额处理策略">
            <el-select v-model="form.overQuotaStrategy" style="width: 260px">
              <el-option value="KEEP_ALL" label="全部保留豁免（默认）" />
              <el-option value="DELIST_OLDEST" label="从旧到新自动下架" />
            </el-select>
            <span class="v2-sh-settings__hint">会员到期/毕业季结束使额度回落时的超额商品处理；不会静默删除</span>
          </el-form-item>
          <el-form-item label="额外保留最近 N 件">
            <el-input-number v-model="form.keepRecentN" :min="0" :max="99" />
            <span class="v2-sh-settings__hint">仅"从旧到新自动下架"策略生效；LOCKED 交易占用永不触碰</span>
          </el-form-item>
        </el-form>

        <h4>通知模板覆盖</h4>
        <el-alert class="v2-sh-settings__note" type="info" :closable="false"
                  title="按模板键覆盖二手通知的标题/正文（支持 {orderId}/{amount}/{trackingNo} 占位符）；空列表=全部走内置文案。只改文案，不改触发规则与收件人。" />
        <el-table :data="form.templates" size="small">
          <el-table-column label="模板键" min-width="200">
            <template #default="{ row }">
              <el-input v-model="row.templateKey" size="small" maxlength="40" placeholder="secondhand.order.shipped" />
            </template>
          </el-table-column>
          <el-table-column label="覆盖标题" min-width="220">
            <template #default="{ row }">
              <el-input v-model="row.title" size="small" maxlength="120" />
            </template>
          </el-table-column>
          <el-table-column label="覆盖正文（可空）" min-width="260">
            <template #default="{ row }">
              <el-input v-model="row.body" size="small" maxlength="300" />
            </template>
          </el-table-column>
          <el-table-column label="操作" width="90">
            <template #default="{ $index }">
              <el-button size="small" text type="danger" @click="form.templates.splice($index, 1)">删除</el-button>
            </template>
          </el-table-column>
        </el-table>
        <el-button class="v2-sh-settings__add" size="small" :disabled="form.templates.length >= 8"
                   @click="form.templates.push({ templateKey: 'secondhand.order.', title: '', body: '' })">
          添加覆盖
        </el-button>

        <h4>IM 保留与销毁</h4>
        <div class="v2-sh-settings__im-policy" role="status" aria-label="IM 固定保留策略">
          <el-tag type="info">保留 90 天</el-tag>
          <el-tag type="success">到期自动销毁</el-tag>
          <el-tag type="warning">不支持导出</el-tag>
          <span class="v2-sh-settings__hint">该策略由平台安全规则固定，不能在后台关闭或修改。</span>
        </div>

        <h4>保存</h4>
        <el-form label-width="190px">
          <el-form-item label="变更理由（必填）">
            <el-input v-model="reason" type="textarea" maxlength="200" :rows="2" style="width: 480px"
                      placeholder="例如：毕业季前将免费额度调整为 6 件" />
          </el-form-item>
        </el-form>
        <div class="v2-sh-settings__actions">
          <el-button type="primary" :disabled="busy" @click="save">保存并生效</el-button>
        </div>
      </template>
    </el-card>
  </div>
</template>

<script setup lang="ts">
/**
 * 二手闲置全局设置中心（GET/PUT /api/v2/admin/secondhand/settings）。
 * 乐观锁：保存带 expectedVersion（并发 409 时提示刷新）；每次成功保存版本 +1 并落操作审计，
 * 变更理由必填。会员周期/价格不在客户端写死——本页就是那个"配置"。
 */
import { onMounted, ref } from 'vue'
import { ElMessageBox } from 'element-plus'
import { getSecondhandGlobalSettings, updateSecondhandGlobalSettings } from '@/v2/api/admin'
import type { SecondhandGlobalSettings, SecondhandGlobalSettingsUpdateRequest } from '@/v2/api/admin'
import { presentError } from '@/v2/views/shared/errors'

/** 统一错误文案：信封 message 优先，兜底按错误类别。 */
function errorTextOf(cause: unknown, fallback: string): string {
  const presented = presentError(cause)
  return presented.text || fallback
}

type PlanRow = { planCode: string; enabled: boolean; priceAmountMinor: number; bonusQuota: number; durationDays: number }

const PLAN_CODES = ['MONTHLY', 'QUARTERLY', 'SEMESTER', 'YEARLY'] as const
const PLAN_LABELS: Record<string, string> = {
  MONTHLY: '月度', QUARTERLY: '季度', SEMESTER: '学期', YEARLY: '年度',
}

const phase = ref<'loading' | 'ready' | 'error'>('loading')
const errorText = ref('')
const busy = ref(false)
const version = ref(0)
const reason = ref('')

const FIXED_IM_RETENTION = Object.freeze({
  retentionDays: 90,
  destroyEnabled: true,
})

const form = ref({
  freeListingQuota: 4,
  freeUnlimited: false,
  membershipTriggerEnabled: true,
  plans: [] as PlanRow[],
  feePolicy: {
    buyerServiceFeeBps: 0,
    sellerCommissionBps: 0,
    memberServiceFeeDiscountBps: 0,
    memberCommissionDiscountBps: 0,
  },
  graduationEnabled: false,
  graduationStartsAt: '' as string | null,
  graduationEndsAt: '' as string | null,
  graduationQuota: 20,
  graduationUnlimited: false,
  graduationTitle: '',
  graduationAnnouncement: '',
  retentionDays: 90,
  destroyEnabled: true,
  reviewEnabled: false,
  overQuotaStrategy: 'KEEP_ALL',
  keepRecentN: 0,
  templates: [] as { templateKey: string; title: string; body?: string }[],
})

function applyView(view: SecondhandGlobalSettings): void {
  version.value = view.version
  form.value.freeListingQuota = view.quota.freeListingQuota
  form.value.freeUnlimited = view.quota.freeUnlimited
  form.value.membershipTriggerEnabled = view.quota.membershipTriggerEnabled
  form.value.plans = view.membership.plans.map((plan) => ({
    planCode: plan.planCode, enabled: plan.enabled, priceAmountMinor: plan.priceAmountMinor,
    bonusQuota: plan.bonusQuota, durationDays: plan.durationDays,
  }))
  form.value.feePolicy = { ...view.feePolicy }
  form.value.graduationEnabled = view.graduationSeason.enabled
  form.value.graduationStartsAt = view.graduationSeason.startsAt ?? null
  form.value.graduationEndsAt = view.graduationSeason.endsAt ?? null
  form.value.graduationQuota = view.graduationSeason.quota
  form.value.graduationUnlimited = view.graduationSeason.unlimited
  form.value.graduationTitle = view.graduationSeason.title
  form.value.graduationAnnouncement = view.graduationSeason.announcement
  form.value.retentionDays = FIXED_IM_RETENTION.retentionDays
  form.value.destroyEnabled = FIXED_IM_RETENTION.destroyEnabled
  form.value.reviewEnabled = view.moderation.reviewEnabled
  form.value.overQuotaStrategy = view.expiryHandling.overQuotaStrategy
  form.value.keepRecentN = view.expiryHandling.keepRecentN
  form.value.templates = (view.notificationTemplates ?? []).map((o) => ({ ...o }))
}

async function reload(): Promise<void> {
  phase.value = 'loading'
  errorText.value = ''
  try {
    applyView(await getSecondhandGlobalSettings())
    phase.value = 'ready'
  } catch (cause) {
    phase.value = 'error'
    errorText.value = errorTextOf(cause, '设置加载失败，请重试')
  }
}

function addPlan(): void {
  form.value.plans.push({ planCode: 'MONTHLY', enabled: true, priceAmountMinor: 800, bonusQuota: 10, durationDays: 30 })
}

function removePlan(index: number): void {
  form.value.plans.splice(index, 1)
}

async function save(): Promise<void> {
  if (busy.value) return
  if (reason.value.trim().length < 4) {
    await ElMessageBox.alert('请填写至少 4 个字的变更理由（随操作审计落库）。', '缺少变更理由')
    return
  }
  // 取消必须走 .catch(() => false)：裸 await 的话 ElMessageBox 取消即 reject，
  // 成为一个未处理的 Promise 拒绝（本仓范式见 security/roles 两页与 errand 的 boxConfirm）。
  const confirmed = await ElMessageBox.confirm(
    `保存后配置版本将从 v${version.value} 变为 v${version.value + 1} 并立即生效；额度/收费口径的变更会直接影响学生发布与会员购买。确认保存？`,
    '确认变更', { type: 'warning' },
  ).then(() => true).catch(() => false)
  if (!confirmed) return
  busy.value = true
  try {
    const body: SecondhandGlobalSettingsUpdateRequest = {
      expectedVersion: version.value,
      reason: reason.value.trim(),
      quota: {
        freeListingQuota: form.value.freeListingQuota,
        freeUnlimited: form.value.freeUnlimited,
        membershipTriggerEnabled: form.value.membershipTriggerEnabled,
      },
      membership: {
        plans: form.value.plans.map((plan) => ({
          planCode: plan.planCode as 'MONTHLY' | 'QUARTERLY' | 'SEMESTER' | 'YEARLY',
          enabled: plan.enabled,
          priceAmountMinor: plan.priceAmountMinor,
          currency: 'CNY',
          bonusQuota: plan.bonusQuota,
          durationDays: plan.durationDays,
        })),
      },
      feePolicy: { ...form.value.feePolicy },
      graduationSeason: {
        enabled: form.value.graduationEnabled,
        ...(form.value.graduationStartsAt ? { startsAt: form.value.graduationStartsAt } : {}),
        ...(form.value.graduationEndsAt ? { endsAt: form.value.graduationEndsAt } : {}),
        quota: form.value.graduationQuota,
        unlimited: form.value.graduationUnlimited,
        title: form.value.graduationTitle,
        announcement: form.value.graduationAnnouncement,
      },
      imRetention: { ...FIXED_IM_RETENTION },
      moderation: {
        reviewEnabled: form.value.reviewEnabled,
      },
      expiryHandling: {
        overQuotaStrategy: form.value.overQuotaStrategy as 'KEEP_ALL' | 'DELIST_OLDEST',
        keepRecentN: form.value.keepRecentN,
      },
      notificationTemplates: form.value.templates,
    }
    applyView(await updateSecondhandGlobalSettings(body))
    reason.value = ''
    await ElMessageBox.alert(`已保存，当前版本 v${version.value}。`, '保存成功')
  } catch (cause) {
    await ElMessageBox.alert(errorTextOf(cause, '保存失败，请重试'), '保存失败')
  } finally {
    busy.value = false
  }
}

onMounted(() => { void reload() })

defineExpose({ phase, errorText, version, form, reason, reload, save, addPlan, removePlan })
</script>

<style scoped>
.v2-sh-settings__bar {
  display: flex;
  justify-content: space-between;
  align-items: center;
}
.v2-sh-settings__title {
  font-weight: 600;
}
.v2-sh-settings__version {
  margin-right: 12px;
}
.v2-sh-settings__note {
  margin-bottom: 16px;
}
.v2-sh-settings__phase {
  padding: 48px 0;
  text-align: center;
}
.v2-sh-settings__phase--error {
  color: #c0392b;
}
.v2-sh-settings__im-policy {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  min-height: 32px;
}
.v2-sh-settings__hint {
  margin-left: 12px;
  color: #888;
  font-size: 12px;
}
.v2-sh-settings__add {
  margin-top: 8px;
}
.v2-sh-settings__actions {
  margin-top: 8px;
}
</style>
