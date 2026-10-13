<template>
  <div class="v2-users">
    <el-card>
      <template #header>
        <div class="v2-users__bar">
          <span class="v2-users__title">{{ t('admin.v2.users.title') }}</span>
          <el-input v-model="keyword" class="v2-users__keyword" :placeholder="t('admin.v2.users.keywordPlaceholder')" clearable />
          <!-- 认证那一枚走服务端筛选（§70：它是 student_verification 的跨表推导值，六格恒有值）。 keyword 仍是本地筛，所以整页的"本地筛选"口径只剩那一条，说明文字在 list.localNote 里。 -->
          <el-select v-model="verificationFilter" class="v2-users__select">
            <el-option
              v-for="item in VERIFICATION_OPTIONS"
              :key="item.value"
              :label="item.label"
              :value="item.value"
            />
          </el-select>
          <el-button :disabled="list.busy.value" @click="list.reload()">{{ t('admin.v2.common.refresh') }}</el-button>
        </div>
      </template>

      <p v-if="list.localNote.value" class="v2-users__note">{{ list.localNote.value }}</p>
      <p class="v2-users__note">
        {{ t('admin.v2.users.viewScopeNote') }}
      </p>

      <div v-if="list.phase.value === 'loading'" class="v2-users__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="list.phase.value === 'error'" class="v2-users__phase v2-users__phase--error">
        <p>{{ list.errorText.value }}</p>
        <el-button @click="list.reload()">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <el-empty v-else-if="list.phase.value === 'empty'" :description="t('admin.v2.users.empty')" />

      <template v-else>
        <el-table :data="list.rows.value" class="v2-users__table">
          <el-table-column :label="t('admin.v2.users.colNickname')" min-width="130">
            <template #default="{ row }">{{ maskedOrDash(asRow(row).nickname) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colPhone')" min-width="130">
            <template #default="{ row }">{{ maskedOrDash(asRow(row).phone) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colRole')" width="120">
            <template #default="{ row }">{{ actorRoleText(asRow(row).role) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.users.colAccountStatus')" width="100">
            <template #default="{ row }">
              <el-tag :type="accountStatusTag(asRow(row).status)">{{ accountStatusText(asRow(row).status) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colVerification')" width="100">
            <!-- 这一格恒有值（契约 AdminUserRecord.verification 是必发项；网关那侧 coalesce 兜底），
                 所以未提交认证的人显示「未认证」而不是「未下发」——两者是不同的事实。 -->
            <template #default="{ row }">{{ verificationStatusText(asRow(row).verification) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colTenant')" min-width="100">
            <template #default="{ row }">{{ asRow(row).tenantId }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.users.colRegisteredAt')" min-width="140">
            <template #default="{ row }">{{ formatRfc3339(asRow(row).registeredAt) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.users.colLastActive')" min-width="140">
            <template #default="{ row }">
              <span v-if="asRow(row).lastActiveAt">{{ formatRfc3339(asRow(row).lastActiveAt) }}</span>
              <span v-else class="v2-users__absent">{{ t('admin.v2.common.notIssued') }}</span>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colActions')" width="330" fixed="right">
            <template #default="{ row }">
              <el-tooltip :content="SELF_NOTICE" :disabled="!isSelf(asRow(row))">
                <el-button
                  size="small"
                  :type="asRow(row).status === 'DISABLED' ? 'success' : 'danger'"
                  :disabled="list.busy.value || isSelf(asRow(row))"
                  @click="openAction(asRow(row), asRow(row).status === 'DISABLED' ? 'ENABLE' : 'DISABLE')"
                >{{ asRow(row).status === 'DISABLED' ? t('admin.v2.users.enable') : t('admin.v2.users.disable') }}</el-button>
              </el-tooltip>
              <!-- V72：指派入口按 roles.assign 显隐（无权用户按钮不可见，服务端拦截器兜底） -->
              <el-button
                v-if="canAssignRoles"
                size="small"
                type="primary"
                plain
                data-test="assign-role"
                :disabled="list.busy.value"
                @click="openRoleAssign(asRow(row))"
              >{{ t('admin.v2.security.rbac.assignRole') }}</el-button>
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
                :content="action.notice ?? t('admin.v2.users.notAssembled')"
              >
                <el-button size="small" disabled>{{ action.label }}</el-button>
              </el-tooltip>
            </template>
          </el-table-column>
        </el-table>

        <div v-if="list.hasMore.value" class="v2-users__more">
          <el-button :loading="list.loadingMore.value" @click="list.loadMore()">{{ t('admin.v2.common.loadMore') }}</el-button>
        </div>
      </template>
    </el-card>

    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="520px">
      <p class="v2-users__dialog-fact">
        {{ t('admin.v2.users.dialogAccount') }} {{ activeRow?.userId }} · {{ maskedOrDash(activeRow?.nickname) }} ·
        {{ t('admin.v2.common.colTenant') }} {{ activeRow?.tenantId ?? '—' }} · {{ t('admin.v2.ratings.dialogCurrent') }} {{ accountStatusText(activeRow?.status) }}
      </p>
      <el-alert
        v-if="activeNotice"
        class="v2-users__alert"
        type="warning"
        :closable="false"
        :title="activeNotice"
      />
      <el-form>
        <el-form-item :label="t('admin.v2.orders.labelReason')">
          <el-input v-model="reason" type="textarea" :rows="3" maxlength="500" :placeholder="t('admin.v2.users.reasonPlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.users.labelOtp')">
          <el-input v-model="otpCode" maxlength="16" :placeholder="t('admin.v2.users.otpPlaceholder')" />
        </el-form-item>
        <p class="v2-users__dialog-note">{{ MFA_NOTICE }}</p>
      </el-form>
      <p class="v2-users__dialog-note">
        {{ t('admin.v2.users.durationNote') }}
      </p>

      <template #footer>
        <el-button :disabled="list.busy.value" @click="dialogVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :disabled="list.busy.value" @click="confirm">{{ t('admin.v2.contentReview.confirmAction') }}</el-button>
      </template>
    </el-dialog>

    <!-- 分配角色（V72）：一人一自定义角色；解除指派即回退内置权限集。
         服务端强制：目标账号本校、角色 ACTIVE、防提权（角色键集 ⊆ 操作者有效权限）。 -->
    <el-dialog v-model="roleAssignVisible" :title="t('admin.v2.security.rbac.assignRole')" width="520px">
      <p class="v2-users__dialog-fact">
        {{ t('admin.v2.users.dialogAccount') }} {{ roleAssignTarget?.userId }} ·
        {{ maskedOrDash(roleAssignTarget?.nickname) }} · {{ t('admin.v2.common.colRole') }}
        {{ actorRoleText(roleAssignTarget?.role) }}
      </p>
      <p class="v2-users__dialog-note">{{ t('admin.v2.security.rbac.assignNote') }}</p>
      <p
        v-if="roleAssignCurrentName !== ''"
        class="v2-users__dialog-note"
      >{{ t('admin.v2.security.rbac.assignCurrent', { name: roleAssignCurrentName }) }}</p>
      <el-form>
        <el-form-item :label="t('admin.v2.security.rbac.colRole')">
          <el-select
            v-model="roleAssignPick"
            data-test="assign-role-select"
            :placeholder="t('admin.v2.security.rbac.assignPickPlaceholder')"
            :loading="roleAssignLoading"
            style="width: 100%"
          >
            <el-option
              :label="t('admin.v2.security.rbac.assignClearOption')"
              data-test="assign-role-clear"
              value=""
            />
            <el-option
              v-for="role in assignableRoles"
              :key="role.roleId"
              :label="role.name"
              :value="role.roleId"
            />
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="roleAssignSaving" @click="roleAssignVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button
          type="primary"
          :loading="roleAssignSaving"
          data-test="assign-role-submit"
          @click="confirmRoleAssign"
        >{{ t('admin.v2.security.rbac.assignSubmit') }}</el-button>
      </template>
    </el-dialog>

    <!-- 用户档案抽屉（V69）：内容审核台的作者链接落到这里；列表按页加载，
         本页没有按 userId 直查的服务端路由，所以档案数据只在当前已加载行里找，
         找不到就如实给出该 ID 与搜索提示，绝不编一份档案。 -->
    <el-drawer v-model="detailVisible" :title="t('admin.v2.users.drawerTitle')" size="560px">
      <template v-if="detailUser">
        <el-descriptions :column="1" border>
          <el-descriptions-item :label="t('admin.v2.users.colNickname')">{{ maskedOrDash(detailUser.nickname) }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.users.labelUserId')">{{ detailUser.userId }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.users.labelPhone')">{{ maskedOrDash(detailUser.phone) }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.common.colRole')">{{ actorRoleText(detailUser.role) }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.users.labelVerification')">{{ verificationStatusText(detailUser.verification) }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.common.colState')">
            <el-tag :type="accountStatusTag(detailUser.status)">{{ accountStatusText(detailUser.status) }}</el-tag>
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.users.colRegisteredAt')">{{ formatRfc3339(detailUser.registeredAt) }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.common.tenantShort')">{{ detailUser.tenantId }}</el-descriptions-item>
        </el-descriptions>

        <div class="v2-users__detail-actions">
          <el-tooltip :content="SELF_NOTICE" :disabled="!isSelf(detailUser)">
            <el-button
              size="small"
              :type="detailUser.status === 'DISABLED' ? 'success' : 'danger'"
              :disabled="list.busy.value || isSelf(detailUser)"
              @click="openAction(detailUser, detailUser.status === 'DISABLED' ? 'ENABLE' : 'DISABLE')"
            >{{ detailUser.status === 'DISABLED' ? t('admin.v2.users.enable') : t('admin.v2.users.disable') }}</el-button>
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
              @click="openAction(detailUser, action.action)"
            >{{ action.label }}</el-button>
          </el-tooltip>
        </div>
        <p class="v2-users__note">{{ t('admin.v2.users.detailActionsNote') }}</p>
      </template>
      <p v-else class="v2-users__note">
        {{ t('admin.v2.users.detailMissing', { userId: detailUserId }) }}
      </p>

      <el-divider />

      <h4 class="v2-users__posts-title">{{ t('admin.v2.users.authorPostsTitle') }}</h4>
      <p v-if="postsLoading" class="v2-users__note">{{ t('admin.v2.common.loading') }}</p>
      <p v-else-if="postsError" class="v2-users__phase--error">{{ postsError }}</p>
      <el-empty v-else-if="authorPosts.length === 0" :description="t('admin.v2.users.authorPostsEmpty')" />
      <el-table v-else :data="authorPosts" class="v2-users__posts-table">
        <el-table-column :label="t('admin.v2.common.colTitle')" min-width="140">
          <template #default="{ row }">{{ maskedOrDash(asPost(row).title) }}</template>
        </el-table-column>
        <el-table-column :label="t('admin.v2.users.colKind')" width="90">
          <template #default="{ row }">{{ contentKindText(asPost(row).kind) }}</template>
        </el-table-column>
        <el-table-column :label="t('admin.v2.common.colState')" width="100">
          <template #default="{ row }">
            <el-tag :type="contentStateTag(asPost(row).state)">{{ contentStateText(asPost(row).state) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column :label="t('admin.v2.users.colSubmittedAt')" min-width="130">
          <template #default="{ row }">{{ formatRfc3339(asPost(row).submittedAt) || '—' }}</template>
        </el-table-column>
        <el-table-column :label="t('admin.v2.users.colMachine')" width="100">
          <template #default="{ row }">
            <el-tag v-if="asPost(row).machineDecision" :type="postMachineTag(asPost(row).machineDecision)">
              {{ postMachineText(asPost(row).machineDecision) }}
            </el-tag>
            <span v-else class="v2-users__absent">—</span>
          </template>
        </el-table-column>
        <el-table-column :label="t('admin.v2.common.colActions')" width="160" fixed="right">
          <template #default="{ row }">
            <el-button size="small" :disabled="postBodyLoading" @click="openPostBody(asPost(row))">{{ t('admin.v2.users.viewBody') }}</el-button>
            <el-button size="small" type="primary" @click="goReviewQueue">{{ t('admin.v2.users.goReview') }}</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-drawer>

    <!-- 档案内的正文查看：与内容审核台同一 /admin/contents/{id} 详情，正文+媒体一并复核 -->
    <el-dialog v-model="postBodyVisible" :title="t('admin.v2.users.viewBody')" width="520px">
      <p v-if="postBodyLoading" class="v2-users__note">{{ t('admin.v2.common.loading') }}</p>
      <p v-else-if="postBodyError" class="v2-users__phase--error">{{ postBodyError }}</p>
      <template v-else>
        <h4 class="v2-users__post-title">{{ postBody?.title || t('admin.v2.contentReview.noTitle') }}</h4>
        <p class="v2-users__post-body">{{ postBody?.body }}</p>
        <div v-if="postBody?.media?.length" class="v2-users__media">
          <el-image v-for="item in postBody.media" :key="item.mediaId" :src="item.url" fit="cover" lazy
                    :preview-src-list="[item.url]" hide-on-click-modal class="v2-users__media-item" />
        </div>
      </template>
      <template #footer>
        <el-button :disabled="postBodyLoading" @click="postBodyVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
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
 *    五条服务端真执行并各落一行 operation_audit；RESET_CREDENTIAL **也已实现**
 *    （V2AdminModerationController#resetCredentialReceipt：临时密码经 SMS 投递、响应不回显），
 *    但它的可用性是**运行时**的——SMS 渠道未接线时在任何状态变更之前 503
 *    CAPABILITY_NOT_CONFIGURED，客户端无从预知，所以那一条按钮**渲染但禁用**并给出理由。
 *    藏起来管理员会以为功能丢了，放开则未接线环境每次点击都生产一条 5xx。
 *    （2026-10-12 审查修正：旧注写"没有向用户投递临时凭据的通道"，已被实现推翻。）
 *  - `durationMinutes` 服务端收下不用（BanCommand 无时长参数），所以本页不提供该输入框。
 *  - keyword 不参与服务端查询（账号表上只有 HMAC 索引与脱敏值，按掩码列 LIKE 等于把"猜完整手机号"
 *    变成一次可查询的枚举），只做本地筛选并显示筛选口径。
 *  - 行内的 verification 服务端**恒下发**（§70：本校最新一条 student_verification 的 status，
 *    没有记录折成 UNVERIFIED），下拉框因此走服务端筛选，改一下就重新拉一页。
 *  - lastActiveAt / contentCount 服务端不下发（无事实源），显示「未下发」而不是补一个值，
 *    避免把缺事实读成缺资格。
 * 动作请求体字段名以契约 AdminUserActionRequest 为准；幂等键由 V2 客户端生成并在重试中复用。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { actOnUser, getAdminContent, listAdminContents, listAdminUsers, assignAccountRole, getAccountRole, listAdminRoles, type AdminRoleViewRow } from '../../api/admin'
import type { AdminContentDetail } from '../../api/admin'
import { me } from '../../api/auth'
import { capabilityGap, capabilityNotice } from '../shared/capability'
import {
  VERIFICATION_STATUS_DOMAIN,
  accountStatusTag,
  accountStatusText,
  actorRoleText,
  contentKindText,
  contentStateTag,
  contentStateText,
  formatRfc3339,
  isUuidV7,
  maskedOrDash,
  verificationStatusText,
} from '../shared/format'
import type { TagType } from '../shared/format'
import { describeActionFailure } from '../shared/errors'
import { useCursorList } from '../shared/useCursorList'
import { usePermissions } from '../../shared/permissions'
import type { components } from '@api-schema'

type Schemas = components['schemas']
type UserRow = Schemas['AdminUserRecord']
type UserAction = Schemas['AdminUserActionRequest']['action']
type ContentRow = Schemas['AdminContentRecord']

const { t } = useI18n()

// V72：指派入口按有效权限显隐（roles.assign）。
const { has: hasPermission, reloadPermissions } = usePermissions()

const route = useRoute()
const router = useRouter()

const SELF_NOTICE = capabilityNotice('POST /api/v2/admin/users#DISABLE@SELF') ?? ''
/** 真进程复现：未绑定 MFA 的管理员执行封禁 → 403 AUTH_MFA_REQUIRED；码在同一个 30 秒步内只用一次。 */
const MFA_NOTICE = t('admin.v2.users.mfaGateIntro')
  + t('admin.v2.users.mfaGateBody')
const KEYWORD_GAP = 'GET /api/v2/admin/users#keyword'
/** 只剩 keyword 这一条在册：认证筛选已经落到服务端查询串里（§70），不再需要本地谓词。 */
const LOCAL_FILTER = capabilityGap(KEYWORD_GAP) !== undefined
/**
 * 认证那一枚的候选值仍来自契约枚举（VerificationStatus 六格），文案复用行内同一张表：
 * 两处不许各说一套。这一格现在恒有值、且按值筛走服务端，所以登记表里没有它——
 * 拿 capabilityGap 当开关的意义就在这里：§70 之前它按住，删掉登记条目它自动放开，页面不改逻辑。
 */
const VERIFICATION_OPTIONS: ReadonlyArray<{ value: '' | Schemas['VerificationStatus']; label: string }> = [
  { value: '', label: t('admin.v2.users.allVerifications') },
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
  { action: 'REVOKE_SESSIONS', label: t('admin.v2.users.actionRevokeSessions') },
  { action: 'GRANT_MODERATOR', label: t('admin.v2.users.actionGrantModerator'), platformOnly: true },
  { action: 'REVOKE_MODERATOR', label: t('admin.v2.users.actionRevokeModerator') },
]

const ROLE_GATE_NOTICE =
  t('admin.v2.users.grantRoleNote')
/** 取不到 /auth/me 时保持 false（按最小权限）：这一格的默认值必须是"按住"。 */
const canIssueRoles = ref(false)

const UNSUPPORTED_ACTIONS: Array<{ action: UserAction; label: string; notice: string | undefined }> = [
  { action: 'RESET_CREDENTIAL', label: t('admin.v2.users.actionResetPassword'), notice: capabilityNotice(`POST /api/v2/admin/users#RESET_CREDENTIAL`) },
]

const keyword = ref('')
/** 认证筛选的候选值取自契约枚举（VerificationStatus 六格）：值域不许随手编，即便服务端会 400。 */
const verificationFilter = ref<'' | Schemas['VerificationStatus']>('')

const list = useCursorList<UserRow, { verification?: Schemas['VerificationStatus'] }>({
  fetchPage: (query) => listAdminUsers(query),
  filter: () => ({
    verification: verificationFilter.value === '' ? undefined : verificationFilter.value,
  }),
  // 只有 keyword 落在浏览器里筛（服务端不参与）；verification 已由服务端筛掉，本地再比一次
  // 只会把"服务端筛错了"这件事藏起来，所以这里刻意不看它。
  local: LOCAL_FILTER
    ? (row, _filter) => {
        const needle = keyword.value.trim().toLowerCase()
        return needle === ''
          || (row.nickname ?? '').toLowerCase().includes(needle)
          || (row.phone ?? '').toLowerCase().includes(needle)
          || row.userId.toLowerCase().includes(needle)
      }
    : undefined,
  localLabel: LOCAL_FILTER ? t('admin.v2.users.localFilterNote') : undefined,
})

/** 认证那一枚走服务端：换值就重新拉一页，而不是在已加载的行里挑。 */
watch(verificationFilter, () => void list.reload())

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
  DISABLE: t('admin.v2.users.actionBan'),
  ENABLE: t('admin.v2.users.actionUnban'),
  RESET_CREDENTIAL: t('admin.v2.users.actionResetPassword'),
  REVOKE_SESSIONS: t('admin.v2.users.actionRevokeSessions'),
  GRANT_MODERATOR: t('admin.v2.users.actionGrantModerator'),
  REVOKE_MODERATOR: t('admin.v2.users.actionRevokeModerator'),
}

const dialogTitle = computed(() => `${activeAction.value ? ACTION_LABEL[activeAction.value] : ''}`)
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
    ElMessage.warning(t('admin.v2.users.actionNotAssembled', { blocked: blocked }))
    return
  }
  if (row.status === 'DELETED') {
    ElMessage.warning(t('admin.v2.users.closedNoActions'))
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
    ElMessage.warning(t('admin.v2.users.reasonTooShort'))
    return
  }
  if (trimmed.length > 500) {
    ElMessage.warning(t('admin.v2.users.reasonTooLong'))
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
  const auditPart = audit === '' ? t('admin.v2.users.auditNotBackfilled') : t('admin.v2.users.auditPrefix', { audit: audit })
  const statePart = receipt.state === 'PENDING_APPROVAL' ? t('admin.v2.users.pendingSecondApproval') : t('admin.v2.users.acceptedWithState', { state: receipt.state })
  return `${statePart}；${auditPart}`
}

// ---------- 用户档案抽屉（V69）：承接内容审核台的作者深链 ----------

const detailVisible = ref(false)
/** 档案锚定的 userId：detailUser 永远从已加载行里现查，列表刷新后档案自动跟上最新事实。 */
const detailUserId = ref('')
const detailUser = computed<UserRow | null>(() => {
  if (detailUserId.value === '') return null
  return list.loaded.value.find((user) => user.userId === detailUserId.value) ?? null
})

/** el-table 插槽行收窄（帖子小表），与主表 asRow 同一理由。 */
function asPost(row: unknown): ContentRow {
  return row as ContentRow
}

const POST_MACHINE_TEXT: Record<string, string> = {
  PASS: t('admin.v2.users.machineApproved'),
  RISKY: t('admin.v2.users.machineToHuman'),
  ERROR: t('admin.v2.users.machineDowngraded'),
}

function postMachineText(value: ContentRow['machineDecision']): string {
  return value ? POST_MACHINE_TEXT[value] ?? value : '—'
}

function postMachineTag(value: ContentRow['machineDecision']): TagType {
  if (value === 'PASS') return 'success'
  if (value === 'RISKY') return 'warning'
  if (value === 'ERROR') return 'info'
  return 'info'
}

// ---------- 他发布的帖子：listAdminContents 的契约 authorId 过滤直查服务端 ----------

const authorPosts = ref<ContentRow[]>([])
const postsLoading = ref(false)
const postsError = ref('')

async function loadAuthorPosts(userId: string): Promise<void> {
  postsLoading.value = true
  postsError.value = ''
  authorPosts.value = []
  try {
    const page = await listAdminContents({ authorId: userId, limit: 20 })
    authorPosts.value = page.items
  } catch (cause) {
    // 非法 userId 服务端 400；档案抽屉不因此关掉，错误就地呈现
    postsError.value = describeActionFailure(cause)
  } finally {
    postsLoading.value = false
  }
}

/** 打开档案：列表里有没有这一行都要开（帖子检索不依赖本地行），找不到时抽屉里如实提示。 */
function openDetail(userId: string): void {
  detailUserId.value = userId
  detailVisible.value = true
  postBodyVisible.value = false
  postBody.value = null
  if (!isUuidV7(userId)) {
    // 契约注明非法 UUIDv7 直接 400：形状不对就不发请求，把话说明白
    postsError.value = t('admin.v2.users.badUserIdSkipped')
    authorPosts.value = []
    postsLoading.value = false
    return
  }
  void loadAuthorPosts(userId)
}

/** 内容审核台/举报台深链入口：route.query.userId 在手即开档案。 */
function deepLinkUserId(): string {
  const raw = route.query.userId
  const value = Array.isArray(raw) ? raw[0] : raw
  return typeof value === 'string' ? value.trim() : ''
}

// ---------- 档案内的正文查看：与内容审核台同一详情端点 ----------

const postBodyVisible = ref(false)
const postBodyLoading = ref(false)
const postBodyError = ref('')
const postBody = ref<AdminContentDetail | null>(null)

async function openPostBody(row: ContentRow): Promise<void> {
  postBodyVisible.value = true
  postBodyLoading.value = true
  postBodyError.value = ''
  postBody.value = null
  try {
    postBody.value = await getAdminContent(row.contentId, { skipCache: true })
  } catch (cause) {
    postBodyError.value = describeActionFailure(cause)
  } finally {
    postBodyLoading.value = false
  }
}

/** 从档案直达审核台：处置动作仍在队列页做，档案只负责把人送到现场。 */
function goReviewQueue(): void {
  void router.push('/v2/contents')
}

// ── 分配角色（V72）──────────────────────────────────────────
const roleAssignVisible = ref(false)
const roleAssignLoading = ref(false)
const roleAssignSaving = ref(false)
const roleAssignTarget = ref<{ userId: string; nickname?: string; role?: string } | null>(null)
const roleAssignPick = ref('')
const roleAssignCurrentName = ref('')
const assignableRoles = ref<AdminRoleViewRow[]>([])
/** 指派入口显隐：未加载/拉取失败时 fail-open（同 permissions store 口径），服务端兜底。 */
const canAssignRoles = ref(true)

async function openRoleAssign(row: { userId: string; nickname?: string; role?: string }): Promise<void> {
  roleAssignTarget.value = row
  roleAssignPick.value = ''
  roleAssignCurrentName.value = ''
  roleAssignVisible.value = true
  roleAssignLoading.value = true
  try {
    // 回显与可选项并行取：当前指派决定预选（未指派 = 空选项，生效内置权限集）。
    const [page, current] = await Promise.all([
      listAdminRoles({ skipCache: true }),
      getAccountRole(row.userId),
    ])
    assignableRoles.value = page.items.filter(role => !role.builtIn)
    if (current.roleId !== undefined && current.roleId !== null) {
      roleAssignPick.value = current.roleId
      roleAssignCurrentName.value = current.roleName ?? ''
    }
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  } finally {
    roleAssignLoading.value = false
  }
}

async function confirmRoleAssign(): Promise<void> {
  const target = roleAssignTarget.value
  if (target === null || roleAssignSaving.value) return
  roleAssignSaving.value = true
  try {
    await assignAccountRole(target.userId, { roleId: roleAssignPick.value === '' ? null : roleAssignPick.value })
    ElMessage.success(t('admin.v2.security.rbac.assignSuccess'))
    roleAssignVisible.value = false
  } catch (cause) {
    // 403 防提权 / 404 角色不属于目标学校：原样透出。
    ElMessage.error(describeActionFailure(cause))
  } finally {
    roleAssignSaving.value = false
  }
}

defineExpose({
  openRoleAssign,
  confirmRoleAssign,
  roleAssignVisible,
  roleAssignPick,
  assignableRoles,
  list,
  LOCAL_FILTER,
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
  detailVisible,
  detailUserId,
  detailUser,
  openDetail,
  deepLinkUserId,
  authorPosts,
  postsLoading,
  postsError,
  loadAuthorPosts,
  openPostBody,
  postBodyVisible,
  postBody,
  goReviewQueue,
})

onMounted(() => {
  // 先把首页拿到手再解深链：档案是否"在当前页"只有在列表落地后才有答案
  void (async () => {
    await list.reload()
    const userId = deepLinkUserId()
    if (userId !== '') openDetail(userId)
  })()
  // 两个用途：把"自己那一行"的按钮按住；把"只有平台管理员能做"的版主动作按住。
  // 失败不阻塞列表，但角色闸必须退回最小心（canIssueRoles 保持 false）。
  me().then((user) => {
    selfId.value = user.userId
    canIssueRoles.value = user.role === 'PLATFORM_ADMIN'
    // V72：指派按钮按有效权限键显隐（持有 roles.assign 才可见；服务端拦截器兜底）。
    void reloadPermissions().then(() => {
      canAssignRoles.value = hasPermission('roles.assign')
    })
  }).catch(() => {
    selfId.value = ''
    canIssueRoles.value = false
    canAssignRoles.value = false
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
.v2-users__detail-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 12px;
}
.v2-users__posts-title {
  margin: 0 0 8px;
  font-size: 15px;
}
.v2-users__posts-table {
  margin-top: 4px;
}
.v2-users__post-title {
  margin: 0 0 8px;
  font-size: 15px;
}
.v2-users__post-body {
  white-space: pre-wrap;
  word-break: break-word;
  line-height: 1.7;
}
.v2-users__media {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 12px;
}
.v2-users__media-item {
  width: 140px;
  height: 140px;
  border-radius: 8px;
}
</style>
