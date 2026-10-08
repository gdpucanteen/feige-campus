<template>
  <div class="v2-roles">
    <el-alert
      type="info"
      :closable="false"
      show-icon
      class="v2-roles__alert"
      :title="tr('alert', FALLBACK.alert)"
    />

    <!-- 角色词表 -->
    <section class="v2-roles__section">
      <h3 class="v2-roles__section-title">{{ tr('sectionVocab', FALLBACK.sectionVocab) }}</h3>
      <div class="v2-roles__cards">
        <div
          v-for="role in ROLE_CARDS"
          :key="role.value"
          class="v2-roles__card"
          :class="{ 'v2-roles__card--admin': role.admin }"
        >
          <span class="v2-roles__card-name">{{ tr(role.labelKey, role.label) }}</span>
          <code class="v2-roles__card-value">{{ role.value }}</code>
          <p class="v2-roles__card-desc">{{ tr(role.descKey, role.desc) }}</p>
        </div>
      </div>
      <p class="v2-roles__note">
        {{ tr('yourRole', FALLBACK.yourRole) }}
        <el-tag
          size="small"
          type="primary"
        >{{ currentRoleText }}</el-tag>
        {{ tr('roleActionHint', FALLBACK.roleActionHint) }}
      </p>
      <el-button
        type="primary"
        @click="goUsers"
      >
        {{ tr('gotoUsers', FALLBACK.gotoUsers) }}
      </el-button>
    </section>

    <!-- 权限矩阵：照契约 x-roles 汇总（packages/api-contract/openapi.yaml），服务端按令牌角色裁决 -->
    <section class="v2-roles__section">
      <h3 class="v2-roles__section-title">{{ tr('sectionMatrix', FALLBACK.sectionMatrix) }}</h3>
      <p class="v2-roles__note">{{ tr('matrixNote', FALLBACK.matrixNote) }}</p>
      <el-table
        :data="MATRIX"
        class="v2-roles__table"
      >
        <el-table-column
          prop="domainKey"
          :label="tr('colDomain', FALLBACK.colDomain)"
          min-width="200"
        >
          <template #default="{ row }">{{ tr((row as MatrixRow).domainKey, DOMAIN_FALLBACK[(row as MatrixRow).domainKey] ?? '') }}</template>
        </el-table-column>
        <el-table-column
          :label="tr('colPaths', FALLBACK.colPaths)"
          min-width="280"
        >
          <template #default="{ row }">
            <code class="v2-roles__code">{{ (row as MatrixRow).paths }}</code>
          </template>
        </el-table-column>
        <el-table-column
          :label="tr('colMinRole', FALLBACK.colMinRole)"
          min-width="220"
        >
          <template #default="{ row }">
            <el-tag
              v-for="r in (row as MatrixRow).roles"
              :key="r"
              size="small"
              :type="r === 'MODERATOR' ? 'warning' : r === 'FINANCE_OPERATOR' ? 'danger' : 'info'"
              class="v2-roles__tag"
            >
              {{ tr(`role_${r}`, ROLE_TEXT[r] ?? r) }}
            </el-tag>
          </template>
        </el-table-column>
      </el-table>
    </section>

    <!-- 能力边界 -->
    <section class="v2-roles__section">
      <h3 class="v2-roles__section-title">{{ tr('sectionBounds', FALLBACK.sectionBounds) }}</h3>
      <ul class="v2-roles__list">
        <li>{{ tr('boundAccount', FALLBACK.boundAccount) }}</li>
        <li>{{ tr('boundAdmin', FALLBACK.boundAdmin) }}</li>
        <li>{{ tr('boundRole', FALLBACK.boundRole) }}</li>
        <li>{{ tr('boundCredential', FALLBACK.boundCredential) }}</li>
      </ul>
    </section>
  </div>
</template>

<script setup lang="ts">
/**
 * 角色与权限中心（文档 + 入口页，不是表单）。
 *
 * 为什么不做"角色管理表单"：契约（openapi.yaml）里管理端对账号只有六格动作
 * （DISABLE / ENABLE / RESET_CREDENTIAL / REVOKE_SESSIONS / GRANT_MODERATOR / REVOKE_MODERATOR），
 * 角色词表固定、建号端点不存在。本页把词表、真实权限矩阵（x-roles 摘要）与能力边界
 * 讲清楚，并把可执行的动作深链到用户管理页——宁可少一个按钮也不给一个假按钮。
 *
 * 文案走 admin.v2.roles.* i18n 键；tr() 在键缺译时回退中文（DOMAIN_FALLBACK / 字面量），
 * 与侧边栏菜单同一套回退口径——绝不把键名裸奔到界面上。
 */
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRouter } from 'vue-router'
import { me } from '../../api/auth'
import { actorRoleText } from '../shared/format'

interface MatrixRow {
  domainKey: string
  paths: string
  roles: string[]
}

const ROLE_CARDS = [
  { value: 'PLATFORM_ADMIN', label: '平台管理员', labelKey: 'role_PLATFORM_ADMIN', admin: true, desc: '跨校视野（跨校只读需显式范围并落审计）；管理角色签发的源头。', descKey: 'roleDesc_PLATFORM_ADMIN' },
  { value: 'SCHOOL_ADMIN', label: '校方管理员', labelKey: 'role_SCHOOL_ADMIN', admin: true, desc: '本校全部运营：内容、认证、交易、页面、配置与审计。', descKey: 'roleDesc_SCHOOL_ADMIN' },
  { value: 'MODERATOR', label: '版主', labelKey: 'role_MODERATOR', admin: true, desc: '论坛治理：内容审核、举报裁决、评论与板块。', descKey: 'roleDesc_MODERATOR' },
  { value: 'FINANCE_OPERATOR', label: '财务操作员', labelKey: 'role_FINANCE_OPERATOR', admin: true, desc: '资金域：订单处置、跑腿财务、导出。', descKey: 'roleDesc_FINANCE_OPERATOR' },
  { value: 'STUDENT', label: '学生（C 端）', labelKey: 'role_STUDENT', admin: false, desc: '小程序普通角色；以学生身份打开管理端只会收到 403。', descKey: 'roleDesc_STUDENT' },
] as const

const ROLE_TEXT: Record<string, string> = {
  PLATFORM_ADMIN: '平台管理员',
  SCHOOL_ADMIN: '校方管理员',
  MODERATOR: '版主',
  FINANCE_OPERATOR: '财务操作员',
}

/** 矩阵域名的中文回退（i18n 键缺译时显示）。 */
const DOMAIN_FALLBACK: Record<string, string> = {
  dom_contents: '内容治理（审核 / 举报 / 评论 / 板块）',
  dom_topics: '话题与论坛设置',
  dom_verifications: '学生认证审核',
  dom_users: '用户与账号动作',
  dom_access: '访问策略（跨校/脱敏）',
  dom_pages: '小程序页面（装修 / 发布）',
  dom_ops: '公告 / 活动 / 课程',
  dom_secondhand: '二手闲置（审核 / 设置 / 档案）',
  dom_orders: '订单与交易处置',
  dom_errand: '跑腿工作台与配置',
  dom_exports: '数据导出',
  dom_common: '评价 / 反馈 / 数据看板 / 操作审计',
}

/** 中文回退文案（tr 的第二参数源）。 */
const FALLBACK = {
  alert: '角色是服务端固定词表（平台管理员 / 校方管理员 / 版主 / 财务操作员 / 学生），不支持在后台自定义新角色；账号由小程序端注册与微信登录产生，管理后台不提供「新建账号」。要扩展角色或账号管理能力，必须走契约与服务端演进，本页如实呈现现状。',
  sectionVocab: '角色词表（服务端 Vocabulary）',
  sectionMatrix: '后台功能 × 最低角色（契约 x-roles 摘要）',
  sectionBounds: '当前做不到的事（诚实边界）',
  yourRole: '你的当前角色：',
  roleActionHint: '授予/回收版主等角色动作在「用户管理」页的行内动作里（会落操作审计；封号/重置口令/撤销会话属于危险动作，服务端可能要求二次因子）。',
  gotoUsers: '前往用户管理执行角色与账号动作',
  matrixNote: '授权由服务端裁决（401/403），前端只做呈现：无权页面照样可点，进去看到的是服务端的拒绝原文。矩阵按管理域归并，同域内读写要求可能更细（如强制退款需要审批单）。',
  colDomain: '功能域',
  colPaths: '契约路径（/api/v2/admin/**）',
  colMinRole: '最低角色',
  boundAccount: '「新增用户」：契约没有管理端建号端点——账号只能从小程序端注册（POST /api/v2/auth/register）或微信登录产生；管理后台只对既有账号做动作。',
  boundAdmin: '「新增管理员」：仅支持对既有账号授予/回收「版主」（GRANT_MODERATOR / REVOKE_MODERATOR）；校级/平台/财务角色由平台管理员在服务端签发，网页端没有入口。',
  boundRole: '「新增角色」：角色词表写死在服务端（STUDENT / MODERATOR / SCHOOL_ADMIN / PLATFORM_ADMIN / FINANCE_OPERATOR），自定义角色需要契约 + 服务端 + 迁移一并演进。',
  boundCredential: '「重置用户密码」：能力登记表在册——服务端没有向用户投递临时凭据的出站通道，管理员设新密码等于造一个没人能登录的账号，因此该动作在界面上被显式禁用。',
}

/** 照 openapi.yaml 各 admin 路由的 x-roles 归并（2026-10-08 提取）；服务端演进后需同步本表。 */
const MATRIX: MatrixRow[] = [
  { domainKey: 'dom_contents', paths: 'contents · comments · reports · boards', roles: ['MODERATOR', 'SCHOOL_ADMIN', 'PLATFORM_ADMIN'] },
  { domainKey: 'dom_topics', paths: 'topics · forum', roles: ['SCHOOL_ADMIN', 'PLATFORM_ADMIN'] },
  { domainKey: 'dom_verifications', paths: 'verifications', roles: ['SCHOOL_ADMIN', 'PLATFORM_ADMIN'] },
  { domainKey: 'dom_users', paths: 'users', roles: ['SCHOOL_ADMIN', 'PLATFORM_ADMIN'] },
  { domainKey: 'dom_access', paths: 'schools/{id}/access-policy', roles: ['SCHOOL_ADMIN', 'PLATFORM_ADMIN'] },
  { domainKey: 'dom_pages', paths: 'pages · media', roles: ['SCHOOL_ADMIN', 'PLATFORM_ADMIN'] },
  { domainKey: 'dom_ops', paths: 'announcements · activities · courses', roles: ['SCHOOL_ADMIN', 'PLATFORM_ADMIN'] },
  { domainKey: 'dom_secondhand', paths: 'secondhand', roles: ['SCHOOL_ADMIN', 'PLATFORM_ADMIN'] },
  { domainKey: 'dom_orders', paths: 'orders', roles: ['FINANCE_OPERATOR', 'SCHOOL_ADMIN', 'PLATFORM_ADMIN'] },
  { domainKey: 'dom_errand', paths: 'errand', roles: ['FINANCE_OPERATOR', 'SCHOOL_ADMIN', 'PLATFORM_ADMIN'] },
  { domainKey: 'dom_exports', paths: 'exports', roles: ['FINANCE_OPERATOR', 'SCHOOL_ADMIN', 'PLATFORM_ADMIN'] },
  { domainKey: 'dom_common', paths: 'ratings · feedback · stats · audit-logs', roles: ['SCHOOL_ADMIN', 'PLATFORM_ADMIN'] },
]

const { t: tRoles } = useI18n()
const router = useRouter()
const currentRoleText = ref('—')
const currentRoleRaw = computed(() => currentRoleText.value)

/** 缺译回退：键没有译文（t 返回键名本身）时退回中文 fallback，绝不把键名裸奔到界面。 */
function tr(key: string, fallback: string): string {
  const label = tRoles(`admin.v2.roles.${key}`)
  return label === `admin.v2.roles.${key}` ? fallback : label
}

function goUsers(): void {
  void router.push('/v2/users')
}

defineExpose({ ROLE_CARDS, MATRIX, currentRoleText, currentRoleRaw, goUsers })

onMounted(async () => {
  try {
    const user = await me({ skipCache: true })
    currentRoleText.value = actorRoleText(user.role)
  } catch {
    currentRoleText.value = '—'
  }
})
</script>

<style scoped>
.v2-roles {
  display: flex;
  flex-direction: column;
  gap: var(--feige-space-6, 24px);
}

.v2-roles__alert {
  margin-bottom: 4px;
}

.v2-roles__section {
  display: flex;
  flex-direction: column;
  gap: var(--feige-space-3, 12px);
}

.v2-roles__section-title {
  margin: 0;
  font-size: 15px;
  font-weight: 600;
  color: var(--feige-text-primary, #1f2329);
}

.v2-roles__cards {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(240px, 1fr));
  gap: var(--feige-space-3, 12px);
}

.v2-roles__card {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: var(--feige-space-4, 16px);
  border: 1px solid var(--feige-glass-border-subtle, rgba(0, 0, 0, 0.08));
  border-radius: var(--feige-radius-xl, 16px);
  background: var(--feige-glass-bg, #fff);
}

.v2-roles__card--admin {
  border-color: rgba(var(--feige-primary-rgb), 0.35);
}

.v2-roles__card-name {
  font-size: 14px;
  font-weight: 600;
  color: var(--feige-text-primary, #1f2329);
}

.v2-roles__card-value {
  font-size: 11px;
  color: var(--feige-text-secondary, #646a73);
  width: fit-content;
}

.v2-roles__card-desc {
  margin: 0;
  font-size: 12px;
  line-height: 1.6;
  color: var(--feige-text-secondary, #646a73);
}

.v2-roles__note {
  margin: 0;
  font-size: 12px;
  line-height: 1.7;
  color: var(--feige-text-secondary, #646a73);
}

.v2-roles__table {
  width: 100%;
}

.v2-roles__code {
  font-size: 12px;
  word-break: break-all;
}

.v2-roles__tag {
  margin-right: 6px;
}

.v2-roles__list {
  margin: 0;
  padding-left: 20px;
  display: flex;
  flex-direction: column;
  gap: 8px;
  font-size: 13px;
  line-height: 1.7;
  color: var(--feige-text-regular, #4e5969);
}

/* ── 暗色适配 ── */
html.dark .v2-roles__card {
  background: rgba(255, 255, 255, 0.03);
  border-color: rgba(255, 255, 255, 0.06);
}

html.dark .v2-roles__section-title,
html.dark .v2-roles__card-name {
  color: #f0f1f3;
}
</style>
