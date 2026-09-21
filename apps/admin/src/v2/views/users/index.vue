<template>
  <div class="v2-users">
    <el-card>
      <template #header>
        <div class="v2-users__bar">
          <span class="v2-users__title">用户管理（V2）</span>
          <el-input v-model="keyword" class="v2-users__keyword" placeholder="昵称 / 脱敏手机号 / 用户 ID" clearable />
          <!-- 认证那一格两头都没有事实源（登记表 users#verification 写着出处）：
               能选却永远筛不出东西，比按住更糟，所以整枚按住并说明。 -->
          <el-select
            v-model="verificationFilter"
            class="v2-users__select"
            :disabled="VERIFICATION_HELD"
            :title="VERIFICATION_HELD ? VERIFICATION_NOTICE : undefined"
          >
            <el-option
              v-for="item in VERIFICATION_OPTIONS"
              :key="item.value"
              :label="item.label"
              :value="item.value"
            />
          </el-select>
          <el-button :disabled="list.busy.value" @click="list.reload()">刷新</el-button>
        </div>
      </template>

      <p v-if="list.localNote.value" class="v2-users__note">{{ list.localNote.value }}</p>
      <p v-if="VERIFICATION_HELD" class="v2-users__note">{{ VERIFICATION_NOTICE }}</p>
      <p class="v2-users__note">
        跨校可见性由服务端 viewScope 决定，本页不下发任何租户入参；列表只呈现服务端回传的 tenantId。
      </p>

      <div v-if="list.phase.value === 'loading'" class="v2-users__phase">加载中…</div>
      <div v-else-if="list.phase.value === 'error'" class="v2-users__phase v2-users__phase--error">
        <p>{{ list.errorText.value }}</p>
        <el-button @click="list.reload()">重试</el-button>
      </div>
      <el-empty v-else-if="list.phase.value === 'empty'" description="当前学校可见范围内没有账号" />

      <template v-else>
        <el-table :data="list.rows.value" class="v2-users__table">
          <el-table-column label="昵称" min-width="130">
            <template #default="{ row }">{{ maskedOrDash(asRow(row).nickname) }}</template>
          </el-table-column>
          <el-table-column label="手机号（脱敏）" min-width="130">
            <template #default="{ row }">{{ maskedOrDash(asRow(row).phone) }}</template>
          </el-table-column>
          <el-table-column label="角色" width="120">
            <template #default="{ row }">{{ actorRoleText(asRow(row).role) }}</template>
          </el-table-column>
          <el-table-column label="账号状态" width="100">
            <template #default="{ row }">
              <el-tag :type="accountStatusTag(asRow(row).status)">{{ accountStatusText(asRow(row).status) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="认证状态" width="100">
            <!-- 契约里 verification 是可选字段：服务端无事实源时不下发，这里就显示「未下发」而不是「未认证」 -->
            <template #default="{ row }">
              <span v-if="asRow(row).verification">{{ verificationStatusText(asRow(row).verification) }}</span>
              <span v-else class="v2-users__absent">未下发</span>
            </template>
          </el-table-column>
          <el-table-column label="学校（租户）" min-width="100">
            <template #default="{ row }">{{ asRow(row).tenantId }}</template>
          </el-table-column>
          <el-table-column label="注册时间" min-width="140">
            <template #default="{ row }">{{ formatRfc3339(asRow(row).registeredAt) }}</template>
          </el-table-column>
          <el-table-column label="最近活跃" min-width="140">
            <template #default="{ row }">
              <span v-if="asRow(row).lastActiveAt">{{ formatRfc3339(asRow(row).lastActiveAt) }}</span>
              <span v-else class="v2-users__absent">未下发</span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="260" fixed="right">
            <template #default="{ row }">
              <el-tooltip :content="SELF_NOTICE" :disabled="!isSelf(asRow(row))">
                <el-button
                  size="small"
                  :type="asRow(row).status === 'DISABLED' ? 'success' : 'danger'"
                  :disabled="list.busy.value || isSelf(asRow(row))"
                  @click="openAction(asRow(row), asRow(row).status === 'DISABLED' ? 'ENABLE' : 'DISABLE')"
                >{{ asRow(row).status === 'DISABLED' ? '解封' : '封禁' }}</el-button>
              </el-tooltip>
              <el-tooltip
                v-for="action in LIVE_ACTIONS"
                :key="action.action"
                :content="ROLE_GATE_NOTICE"
                :disabled="!action.platformOnly || canIssueRoles"
              >
                <el-button
                  size="small"
                  :disabled="list.busy.value || (action.platformOnly && !canIssueRoles)"
                  @click="openAction(asRow(row), action.action)"
                >{{ action.label }}</el-button>
              </el-tooltip>
              <el-tooltip
                v-for="action in UNSUPPORTED_ACTIONS"
                :key="action.action"
                :content="action.notice ?? '服务端未装配'"
              >
                <el-button size="small" disabled>{{ action.label }}</el-button>
              </el-tooltip>
            </template>
          </el-table-column>
        </el-table>

        <div v-if="list.hasMore.value" class="v2-users__more">
          <el-button :loading="list.loadingMore.value" @click="list.loadMore()">加载更多</el-button>
        </div>
      </template>
    </el-card>

    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="520px">
      <p class="v2-users__dialog-fact">
        账号 {{ activeRow?.userId }} · {{ maskedOrDash(activeRow?.nickname) }} ·
        学校 {{ activeRow?.tenantId ?? '—' }} · 当前 {{ accountStatusText(activeRow?.status) }}
      </p>
      <el-alert
        v-if="activeNotice"
        class="v2-users__alert"
        type="warning"
        :closable="false"
        :title="activeNotice"
      />
      <el-form>
        <el-form-item label="操作理由（必填，进审计）">
          <el-input v-model="reason" type="textarea" :rows="3" maxlength="500" placeholder="2~500 字符，说明依据；审计事实不允许空泛措辞" />
        </el-form-item>
        <el-form-item label="MFA 校验码">
          <el-input v-model="otpCode" maxlength="16" placeholder="本页五条已装配的动作都属高风险：必须已绑定 MFA 并填码，否则 403 AUTH_MFA_REQUIRED" />
        </el-form-item>
        <p class="v2-users__dialog-note">{{ MFA_NOTICE }}</p>
      </el-form>
      <p class="v2-users__dialog-note">
        契约的「封禁时长」字段当前服务端不参与裁决，本页不显示该输入框——封禁一律按永久处理，解除用「解封」。
      </p>

      <template #footer>
        <el-button :disabled="list.busy.value" @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :disabled="list.busy.value" @click="confirm">确认执行</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：用户管理（Admin 端）。
 *
 * 服务端事实（逐条读码核对，出处见 shared/capability.ts）：
 *  - 账号动作里 DISABLE / ENABLE / REVOKE_SESSIONS / GRANT_MODERATOR / REVOKE_MODERATOR
 *    五条服务端真执行并各落一行 operation_audit；只有 RESET_CREDENTIAL 仍 503
 *    CAPABILITY_NOT_CONFIGURED（没有向用户投递临时凭据的通道）。那一条按钮**渲染但禁用**
 *    并给出理由——藏起来管理员会以为功能丢了，放开则每次点击都生产一条 5xx。
 *  - `durationMinutes` 服务端收下不用（BanCommand 无时长参数），所以本页不提供该输入框。
 *  - keyword 不参与服务端查询，只做本地筛选并显示筛选口径（掩码列不许 LIKE，见登记表出处）。
 *  - 行内的 verification / lastActiveAt / contentCount 服务端不下发（无事实源），
 *    显示「未下发」而不是补一个"未认证"，避免把缺事实读成缺资格。
 *    所以认证那一枚下拉**整枚按住**：以前它能选、能改，但谓词拿一个不存在的字段比，
 *    任何取值都只能筛出空集 —— 那是比"本地筛"更糟的假可用（§70 给它事实源后自动放开）。
 * 动作请求体字段名以契约 AdminUserActionRequest 为准；幂等键由 V2 客户端生成并在重试中复用。
 */
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { actOnUser, listAdminUsers } from '../../api/admin'
import { me } from '../../api/auth'
import { capabilityGap, capabilityNotice } from '../shared/capability'
import {
  VERIFICATION_STATUS_DOMAIN,
  accountStatusTag,
  accountStatusText,
  actorRoleText,
  formatRfc3339,
  maskedOrDash,
  verificationStatusText,
} from '../shared/format'
import { describeActionFailure } from '../shared/errors'
import { useCursorList } from '../shared/useCursorList'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'

type Schemas = components['schemas']
type UserRow = Schemas['AdminUserRecord']
type UserAction = Schemas['AdminUserActionRequest']['action']

const SELF_NOTICE = capabilityNotice('POST /api/v2/admin/users#DISABLE@SELF') ?? ''
/** 真进程复现：未绑定 MFA 的管理员执行封禁 → 403 AUTH_MFA_REQUIRED；码在同一个 30 秒步内只用一次。 */
const MFA_NOTICE = '页面上五条已装配的动作都过同一道二次因子闸（AdminMfaService.requireSecondFactor）：'
  + '管理员必须先绑定 MFA（否则 403 AUTH_MFA_REQUIRED），且同一个校验码在 30 秒窗口内只能用一次——连续两次处置需要等新码。'
const KEYWORD_GAP = 'GET /api/v2/admin/users#keyword'
const VERIFICATION_GAP = 'GET /api/v2/admin/users#verification'
/** 只要有一个过滤参数没落到服务端查询里，整页筛选就按"本地筛选"处理并显示口径（登记表是唯一开关）。 */
const LOCAL_FILTER = capabilityGap(KEYWORD_GAP) !== undefined || capabilityGap(VERIFICATION_GAP) !== undefined
/**
 * 认证那一枚单独按住：它不是"筛得动但只在本地筛"，而是**行里根本没有这个字段**——
 * 谓词拿 undefined 去比，任何取值都只能给出空集。登记表条目删掉（= §70 给它一列事实源）
 * 就自动放开，与 LOCAL_FILTER 共用同一套开关，不另立一份硬编码布尔。
 */
const VERIFICATION_NOTICE = capabilityNotice(VERIFICATION_GAP) ?? ''
const VERIFICATION_HELD = capabilityGap(VERIFICATION_GAP) !== undefined
/** 候选值整排来自契约枚举（VerificationStatus 六格），文案复用行内同一张表：两处不许各说一套。 */
const VERIFICATION_OPTIONS: ReadonlyArray<{ value: '' | Schemas['VerificationStatus']; label: string }> = [
  { value: '', label: '全部认证状态' },
  ...VERIFICATION_STATUS_DOMAIN.map((value) => ({ value, label: verificationStatusText(value) })),
]

/**
 * 服务端真执行、各落一行 operation_audit 的三条动作（封禁/解封是那颗状态切换按钮，不在此列）。
 *
 * <p>`platformOnly` 只标在**授予**上：领域规则（`TenantApplicationService#grantMembership`）是
 * "校级管理员只能授予 STUDENT，管理角色须平台管理员签发"，真进程 E2E（§53）实测校级管理员点这里
 * 拿到的就是 403 ACCESS_DENIED。以前这句话只写在注释里、按钮照旧点得动；现在按住它并说明原因——
 * 一个对当前角色必然失败的按钮，和 §45 那个"点了没反应的下拉框"是同一种缺陷。
 *
 * <p>**回收**不加这个闸：同一条 E2E 证明本校管理员回收版主是走得通的（`revokeRole` 按角色精确命中，
 * 只有跨校和"自剪"才被挡）。把它一起按住等于替运营制造一个做不了的事——按"能不能执行"标，
 * 不按"名字像不像提权"标。
 */
const LIVE_ACTIONS: Array<{ action: UserAction; label: string; platformOnly?: boolean }> = [
  { action: 'REVOKE_SESSIONS', label: '撤销会话' },
  { action: 'GRANT_MODERATOR', label: '授予版主', platformOnly: true },
  { action: 'REVOKE_MODERATOR', label: '回收版主' },
]

const ROLE_GATE_NOTICE =
  '授予管理角色只有平台管理员可执行（校级管理员执行必然 403 ACCESS_DENIED：校级只能授予 STUDENT）。'
/** 取不到 /auth/me 时保持 false（按最小权限）：这一格的默认值必须是"按住"。 */
const canIssueRoles = ref(false)

const UNSUPPORTED_ACTIONS: Array<{ action: UserAction; label: string; notice: string | undefined }> = [
  { action: 'RESET_CREDENTIAL', label: '重置密码', notice: capabilityNotice(`POST /api/v2/admin/users#RESET_CREDENTIAL`) },
]

const keyword = ref('')
/** 认证筛选的候选值取自契约枚举：这一格今天还是本地筛（两条 gap 在册），但值域不许随手编。 */
const verificationFilter = ref<'' | Schemas['VerificationStatus']>('')

const list = useCursorList<UserRow, { keyword?: string; verification?: Schemas['VerificationStatus'] }>({
  fetchPage: (query) => listAdminUsers(query),
  filter: () => ({
    keyword: keyword.value.trim() || undefined,
    verification: verificationFilter.value === '' ? undefined : verificationFilter.value,
  }),
  // 服务端不参与过滤（两条 gap 在册），所以命中判定在浏览器做，并把口径显示出来。
  local: LOCAL_FILTER
    ? (row, filter) => {
        const needle = (filter.keyword ?? '').toLowerCase()
        const matchesKeyword = needle === ''
          || (row.nickname ?? '').toLowerCase().includes(needle)
          || (row.phone ?? '').toLowerCase().includes(needle)
          || row.userId.toLowerCase().includes(needle)
        const matchesVerification = !filter.verification || row.verification === filter.verification
        return matchesKeyword && matchesVerification
      }
    : undefined,
  localLabel: LOCAL_FILTER ? '本地筛选（服务端不按 keyword/verification 过滤，只作用于已加载行）' : undefined,
})

/** el-table 的插槽作用域把行标成 DefaultRow（Element Plus 不泛型化插槽），在这一处收窄。 */
function asRow(row: unknown): UserRow {
  return row as UserRow
}

const dialogVisible = ref(false)
const activeRow = ref<UserRow | null>(null)
const activeAction = ref<UserAction | null>(null)
const reason = ref('')
const otpCode = ref('')
/** 本人账号 ID：服务端拒绝对自己封禁/解封（403），取不到就留空，按钮照旧可用，闸门仍在服务端。 */
const selfId = ref('')

const ACTION_LABEL: Record<UserAction, string> = {
  DISABLE: '封禁账号',
  ENABLE: '解除封禁',
  RESET_CREDENTIAL: '重置密码',
  REVOKE_SESSIONS: '撤销会话',
  GRANT_MODERATOR: '授予版主',
  REVOKE_MODERATOR: '回收版主',
}

const dialogTitle = computed(() => `${activeAction.value ? ACTION_LABEL[activeAction.value] : ''}（V2）`)
const activeNotice = computed(() => {
  const action = activeAction.value
  if (!action) return ''
  return capabilityNotice(`POST /api/v2/admin/users#${action}`) ?? ''
})

function isSelf(row: UserRow): boolean {
  return selfId.value !== '' && row.userId === selfId.value
}

function openAction(row: UserRow, action: UserAction): void {
  const blocked = capabilityNotice(`POST /api/v2/admin/users#${action}`)
  if (blocked) {
    ElMessage.warning(`该操作服务端未装配：${blocked}`)
    return
  }
  if (row.status === 'DELETED') {
    ElMessage.warning('已注销账号不再提供处置入口')
    return
  }
  if (isSelf(row)) {
    ElMessage.warning(SELF_NOTICE)
    return
  }
  activeRow.value = row
  activeAction.value = action
  reason.value = ''
  otpCode.value = ''
  dialogVisible.value = true
}

async function confirm(): Promise<void> {
  const row = activeRow.value
  const action = activeAction.value
  if (!row || !action || list.phase.value === 'submitting') return

  const trimmed = reason.value.trim()
  // 契约 reason 必填、服务端 @Size(min=2,max=500)：这条闸门在发请求前把住，
  // 而不是让一次明显非法的写请求去打审计日志。
  if (trimmed.length < 2) {
    ElMessage.warning('操作理由至少 2 个字符（进审计日志）')
    return
  }
  if (trimmed.length > 500) {
    ElMessage.warning('操作理由最长 500 个字符')
    return
  }

  const otp = otpCode.value.trim()
  const body: Schemas['AdminUserActionRequest'] = {
    userId: row.userId,
    action,
    reason: trimmed,
    ...(otp !== '' ? { otpCode: otp } : {}),
  }

  const result = await list.runAction(() => actOnUser(body))
  if (!result.ok) {
    ElMessage.error(describeActionFailure(result.cause))
    return
  }
  dialogVisible.value = false
  activeRow.value = null
  activeAction.value = null
  ElMessage.success(receiptText(result.value))
  await list.reload()
}

/**
 * 回执文案只写服务端确实给了的东西。
 * `auditLogId` 现在服务端会回填（W1 §27.3.3；2026-09-20 真进程复现：DISABLE/APPROVE 回执都带
 * 审计行 ID 与同一时刻的 occurredAt），但字段仍按可缺失处理——老回执与缺列时文案要说"未回填"，
 * 不能拼出一个 undefined。
 */
function receiptText(receipt: Schemas['AdminActionReceipt']): string {
  const audit = receipt.auditLogId ?? ''
  const auditPart = audit === '' ? '审计日志 ID 未回填（管理端审计矩阵待接入）' : `审计 ${audit}`
  const statePart = receipt.state === 'PENDING_APPROVAL' ? '已登记待二次审批' : `已受理（${receipt.state}）`
  return `${statePart}；${auditPart}`
}

defineExpose({
  list,
  LOCAL_FILTER,
  VERIFICATION_HELD,
  VERIFICATION_NOTICE,
  VERIFICATION_OPTIONS,
  keyword,
  verificationFilter,
  dialogVisible,
  activeRow,
  activeAction,
  reason,
  otpCode,
  isSelf,
  selfId,
  openAction,
  confirm,
  receiptText,
  SELF_NOTICE,
  MFA_NOTICE,
  LIVE_ACTIONS,
  ROLE_GATE_NOTICE,
  canIssueRoles,
})

onMounted(() => {
  void list.reload()
  // 两个用途：把"自己那一行"的按钮按住；把"只有平台管理员能做"的版主动作按住。
  // 失败不阻塞列表，但角色闸必须退回最小心（canIssueRoles 保持 false）。
  me().then((user) => {
    selfId.value = user.userId
    canIssueRoles.value = user.role === 'PLATFORM_ADMIN'
  }).catch(() => {
    selfId.value = ''
    canIssueRoles.value = false
  })
})
</script>

<style scoped>
.v2-users__bar {
  display: flex;
  align-items: center;
  gap: 12px;
}
.v2-users__title {
  font-weight: 600;
}
.v2-users__keyword {
  width: 240px;
}
.v2-users__select {
  width: 160px;
}
.v2-users__note {
  margin: 0 0 8px;
  color: #646a73;
  font-size: 12px;
}
.v2-users__phase {
  padding: 48px 0;
  text-align: center;
  color: #646a73;
}
.v2-users__phase--error {
  color: #d03050;
}
.v2-users__absent {
  color: #a8abb2;
  font-size: 12px;
}
.v2-users__more {
  display: flex;
  justify-content: center;
  padding-top: 12px;
}
.v2-users__dialog-fact {
  margin: 0 0 12px;
  color: #646a73;
  font-size: 13px;
}
.v2-users__dialog-note {
  margin: 8px 0 0;
  color: #a8abb2;
  font-size: 12px;
}
.v2-users__alert {
  margin-bottom: 12px;
}
</style>
