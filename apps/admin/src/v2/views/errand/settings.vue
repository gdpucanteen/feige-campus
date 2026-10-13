<template>
  <div class="v2-errand-config">
    <el-card>
      <template #header>
        <div class="v2-errand-config__bar">
          <span class="v2-errand-config__title">跑腿履约配置中心</span>
          <el-button :disabled="busy" @click="reload">刷新</el-button>
        </div>
      </template>

      <p class="v2-errand-config__note">
        发布生成新版本且旧版本退位保留；"回滚"以历史 payload 发布新版本，不改写任何历史行。
        已创建订单使用其自身的策略快照——本页的变更只影响之后的新订单。
      </p>

      <div v-if="phase === 'loading'" class="v2-errand-config__phase">加载中…</div>
      <div v-else-if="phase === 'error'" class="v2-errand-config__phase v2-errand-config__phase--error">
        <p>{{ errorText }}</p>
        <el-button @click="reload">重试</el-button>
      </div>
      <template v-else>
        <h4>当前发布版本</h4>
        <el-descriptions v-if="published" :column="3" border>
          <el-descriptions-item label="版本">v{{ published.version }}</el-descriptions-item>
          <el-descriptions-item label="发布时刻">{{ published.publishedAt || '—' }}</el-descriptions-item>
          <el-descriptions-item label="校验和">{{ published.checksum || '—' }}</el-descriptions-item>
          <el-descriptions-item label="取货照片">
            {{ evidenceText(published.payload.pickupEvidenceReq, published.payload.pickupEvidenceMin,
              published.payload.pickupEvidenceMax) }}
          </el-descriptions-item>
          <el-descriptions-item label="送达照片">
            {{ evidenceText(published.payload.deliveryEvidenceReq, published.payload.deliveryEvidenceMin,
              published.payload.deliveryEvidenceMax) }}
          </el-descriptions-item>
          <el-descriptions-item label="手机号窗口">
            {{ published.payload.phoneVisibleMinutes }} 分钟
          </el-descriptions-item>
          <el-descriptions-item label="自动完结">{{ published.payload.autoCompleteHours }} 小时</el-descriptions-item>
          <el-descriptions-item label="收货码错误上限">
            {{ published.payload.receiptCodeMaxAttempts }} 次
          </el-descriptions-item>
          <el-descriptions-item label="售后窗口">{{ published.payload.postSaleWindowDays }} 天
            ｜证据保留 {{ published.payload.evidenceRetentionDays }} 天
            ｜风险豁免 {{ published.payload.riskExempt ? '是' : '否' }}
          </el-descriptions-item>
        </el-descriptions>
        <el-empty v-else description="尚无发布版本：新订单将使用系统内置缺省口径" />

        <h4>草稿</h4>
        <el-table v-if="drafts.length" :data="drafts">
          <el-table-column label="版本" width="80">
            <template #default>草稿</template>
          </el-table-column>
          <el-table-column prop="changeReason" label="变更理由" min-width="180" />
          <el-table-column prop="createdAt" label="创建时刻" min-width="160" />
          <el-table-column label="操作" width="120">
            <template #default="{ row }">
              <el-button size="small" type="primary" @click="openPublish(row as ConfigView)">发布</el-button>
            </template>
          </el-table-column>
        </el-table>
        <el-empty v-else description="没有待发布的草稿" />

        <h4>版本历史</h4>
        <el-table v-if="history.length" :data="history">
          <el-table-column label="版本" width="80">
            <template #default="{ row }">v{{ row.version }}</template>
          </el-table-column>
          <el-table-column label="状态" width="110">
            <template #default="{ row }">
              <el-tag :type="row.status === 'PUBLISHED' ? 'success' : 'info'">{{ row.status }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="changeReason" label="变更理由" min-width="180" />
          <el-table-column prop="publishedAt" label="发布时刻" min-width="160" />
          <el-table-column label="操作" width="120">
            <template #default="{ row }">
              <el-button size="small" :disabled="row.status !== 'PUBLISHED' && row.status !== 'SUPERSEDED'"
                         @click="openRollback(row as ConfigView)">回滚到此版</el-button>
            </template>
          </el-table-column>
        </el-table>
        <el-empty v-else description="还没有版本历史" />

        <div class="v2-errand-config__actions">
          <el-button type="primary" @click="draftOpen = true">新建草稿</el-button>
        </div>
      </template>
    </el-card>

    <!-- 新建草稿：十二个开关 + 理由；依赖违规 422 时按服务端 message 提示 -->
    <el-dialog v-model="draftOpen" title="新建履约配置草稿" width="560px">
      <el-form label-width="150px">
        <el-form-item label="取货照片">
          <el-select v-model="draftForm.pickupEvidenceReq" style="width: 140px">
            <el-option v-for="value in EVIDENCE_REQ_OPTIONS" :key="value" :value="value" :label="value" />
          </el-select>
          <el-input-number v-model="draftForm.pickupEvidenceMin" :min="0" :max="9" />
          <el-input-number v-model="draftForm.pickupEvidenceMax" :min="0" :max="9" />
        </el-form-item>
        <el-form-item label="送达照片">
          <el-select v-model="draftForm.deliveryEvidenceReq" style="width: 140px">
            <el-option v-for="value in EVIDENCE_REQ_OPTIONS" :key="value" :value="value" :label="value" />
          </el-select>
          <el-input-number v-model="draftForm.deliveryEvidenceMin" :min="0" :max="9" />
          <el-input-number v-model="draftForm.deliveryEvidenceMax" :min="0" :max="9" />
        </el-form-item>
        <el-form-item label="手机号窗口（分）">
          <el-input-number v-model="draftForm.phoneVisibleMinutes" :min="0" :max="1440" />
        </el-form-item>
        <el-form-item label="自动完结（小时）">
          <el-input-number v-model="draftForm.autoCompleteHours" :min="1" :max="720" />
        </el-form-item>
        <el-form-item label="收货码错误上限">
          <el-input-number v-model="draftForm.receiptCodeMaxAttempts" :min="3" :max="10" />
        </el-form-item>
        <el-form-item label="证据保留（天）">
          <el-input-number v-model="draftForm.evidenceRetentionDays" :min="1" :max="3650" />
        </el-form-item>
        <el-form-item label="售后窗口（天）">
          <el-input-number v-model="draftForm.postSaleWindowDays" :min="0" :max="30" />
        </el-form-item>
        <el-form-item label="风险豁免">
          <el-switch v-model="draftForm.riskExempt" />
        </el-form-item>
        <el-form-item label="变更理由">
          <el-input v-model="draftForm.changeReason" type="textarea" :rows="2" maxlength="500" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="draftOpen = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="submitDraft">保存草稿</el-button>
      </template>
    </el-dialog>

    <!-- 发布 / 回滚：approvalId + 二次确认；回滚另收一条独立理由（写入审计，不复用草稿弹窗的输入） -->
    <el-dialog v-model="approvalOpen" :title="approvalTitle" width="420px">
      <p>{{ approvalHint }}</p>
      <el-form label-width="88px">
        <el-form-item v-if="rollbackMode" label="回滚理由" required>
          <el-input v-model="approvalReasonInput" type="textarea" :rows="2" maxlength="500"
                    show-word-limit placeholder="写明回滚动机（2~500 字，原样写入审计）" />
        </el-form-item>
        <el-form-item label="审批单 ID">
          <el-input v-model="approvalIdInput" placeholder="审批单 ID（UUIDv7）" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="approvalOpen = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="submitApproval">确认</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessageBox } from 'element-plus'
import {
  createErrandConfigDraft,
  getErrandConfig,
  publishErrandConfig,
  rollbackErrandConfig,
} from '@/v2/api/admin'
import { describeActionFailure, describeLoadFailure } from '../shared/errors'
import { isUuidV7 } from '../shared/format'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'

type Schemas = components['schemas']
type EvidenceReq = Schemas['ErrandFulfillmentConfigPayload']['pickupEvidenceReq']
type ConfigView = Schemas['ErrandFulfillmentConfigView']
type ConfigBoard = Schemas['ErrandConfigBoard']

const EVIDENCE_REQ_OPTIONS = ['REQUIRED', 'OPTIONAL', 'DISABLED'] as const

const phase = ref<'loading' | 'error' | 'ready'>('loading')
const errorText = ref('')
const busy = computed(() => phase.value === 'loading' || submitting.value)
const submitting = ref(false)

const published = ref<ConfigView | null>(null)
const drafts = ref<ConfigView[]>([])
const history = ref<ConfigView[]>([])

const draftOpen = ref(false)
const draftForm = ref({
  pickupEvidenceReq: 'REQUIRED' as EvidenceReq,
  pickupEvidenceMin: 1,
  pickupEvidenceMax: 3,
  deliveryEvidenceReq: 'REQUIRED' as EvidenceReq,
  deliveryEvidenceMin: 1,
  deliveryEvidenceMax: 3,
  phoneVisibleMinutes: 30,
  autoCompleteHours: 48,
  receiptCodeMaxAttempts: 5,
  evidenceRetentionDays: 180,
  postSaleWindowDays: 7,
  riskExempt: false,
  changeReason: '',
})

const approvalOpen = ref(false)
const approvalTitle = ref('')
const approvalHint = ref('')
const approvalIdInput = ref('')
// 回滚专用理由：与「新建草稿」的 draftForm.changeReason 彼此独立。
// 早期实现直接在回滚时取 draftForm.changeReason，一旦为空就退兜底串「回滚到 vN」：
// 既会污染审计（把草稿的动机记到回滚流水上），又会在理由 <2 字时被服务端
// ErrandConfigRollbackRequest.changeReason @NotBlank @Size(min=2,max=500) 判 400。
const approvalReasonInput = ref('')
const pendingPublishDraftId = ref<string | null>(null)
const pendingRollbackVersion = ref<number | null>(null)
const rollbackMode = computed(() => pendingRollbackVersion.value !== null)

function evidenceText(req: string, min: number, max: number): string {
  return req === 'DISABLED' ? '关闭' : `${req}（${min}–${max} 张）`
}

async function reload() {
  phase.value = 'loading'
  try {
    const board: ConfigBoard = await getErrandConfig()
    published.value = board.published ?? null
    drafts.value = board.drafts ?? []
    history.value = board.history ?? []
    phase.value = 'ready'
  } catch (error) {
    // 走 describeLoadFailure：带上契约 code 与 traceId，别把 Error.message 原文直接甩给管理员
    // （P2-19：原先 `error instanceof Error ? error.message : String(error)`，丢了 code/trace，
    // 422 依赖违规时管理员拿着一句中文无法与日志对不上）
    errorText.value = describeLoadFailure(error)
    phase.value = 'error'
  }
}

onMounted(reload)

async function submitDraft() {
  if (draftForm.value.changeReason.trim().length < 2) {
    ElMessageBox.alert('变更理由至少 2 个字符', '校验未通过')
    return
  }
  submitting.value = true
  try {
    await createErrandConfigDraft({ ...draftForm.value, changeReason: draftForm.value.changeReason.trim() })
    draftOpen.value = false
    await reload()
  } catch (error) {
    ElMessageBox.alert(describeActionFailure(error), '草稿未保存（依赖校验未通过时请调整开关）')
  } finally {
    submitting.value = false
  }
}

function openPublish(row: ConfigView) {
  pendingPublishDraftId.value = row.id
  pendingRollbackVersion.value = null
  approvalTitle.value = '发布配置草稿'
  approvalHint.value = '发布将分配新版本号并使旧发布版本退位保留；新订单即刻按新版本冻结快照。'
  approvalIdInput.value = ''
  approvalReasonInput.value = ''
  approvalOpen.value = true
}

function openRollback(row: ConfigView) {
  pendingPublishDraftId.value = null
  pendingRollbackVersion.value = row.version
  approvalTitle.value = `回滚到 v${row.version}`
  approvalHint.value =
    '回滚会以该历史版本的配置发布一个新版本；历史行不会被改写，已创建订单不受影响。回滚理由将原样写入审计。'
  approvalIdInput.value = ''
  approvalReasonInput.value = ''
  approvalOpen.value = true
}

async function submitApproval() {
  // P2-21：契约 approvalId 是 UuidV7（`PublicId` 同形），原先只查 `length < 8`
  // ⇒ 形状非法的串照样发出去，换回服务端 400。仓里已有 `isUuidV7`
  // （shared/format，audit-logs / zones / sla-tasks 四页在用），这里复用同一把尺。
  const approvalId = approvalIdInput.value.trim()
  if (!isUuidV7(approvalId)) {
    ElMessageBox.alert('请填写审批单 ID（UUIDv7，形如 018f0000-0000-7000-8000-000000000001）', '缺少审批')
    return
  }
  const reason = approvalReasonInput.value.trim()
  if (rollbackMode.value && reason.length < 2) {
    ElMessageBox.alert('请填写回滚理由（至少 2 个字符，原样写入审计）', '缺少回滚理由')
    return
  }
  submitting.value = true
  try {
    if (pendingPublishDraftId.value) {
      await publishErrandConfig(pendingPublishDraftId.value, { approvalId })
    } else if (pendingRollbackVersion.value !== null) {
      // 不造兜底理由：审计字段必须来自操作者本次的真实输入
      await rollbackErrandConfig({
        toVersion: pendingRollbackVersion.value,
        changeReason: reason.slice(0, 500),
        approvalId,
      })
    }
    approvalOpen.value = false
    await reload()
  } catch (error) {
    ElMessageBox.alert(describeActionFailure(error), '操作未完成')
  } finally {
    submitting.value = false
  }
}

defineExpose({
  phase, published, drafts, history, draftForm, approvalOpen, approvalTitle,
  approvalIdInput, approvalReasonInput, rollbackMode, pendingPublishDraftId, pendingRollbackVersion,
  submitting, reload, submitDraft, openPublish, openRollback, submitApproval, evidenceText,
})
</script>

<style scoped>
.v2-errand-config__bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.v2-errand-config__title {
  font-weight: 600;
}
.v2-errand-config__note {
  color: var(--el-text-color-secondary);
  margin: 0 0 12px;
}
.v2-errand-config__phase {
  padding: 24px 0;
  text-align: center;
}
.v2-errand-config__phase--error {
  color: var(--el-color-danger);
}
.v2-errand-config__actions {
  margin-top: 16px;
}
h4 {
  margin: 16px 0 8px;
}
</style>
