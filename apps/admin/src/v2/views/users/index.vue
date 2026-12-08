<template>
  <div class="v2-users">
    <el-card>
      <template #header>
        <div class="v2-users__bar">
          <span class="v2-users__title">{{ t('admin.v2.users.title') }}</span>
          <el-input v-model="keyword" class="v2-users__keyword" :maxlength="64" :placeholder="t('admin.v2.users.keywordPlaceholder')" clearable
                    @keyup.enter="list.reload()" @clear="list.reload()" />
          <!-- 认证那一枚走服务端筛选（§70：它是 student_verification 的跨表推导值，六格恒有值）；keyword 自 §32 起
               也走服务端，只搜 display_name 明文（手机号是 HMAC 掩码列，不参与 LIKE），回车/清空重新拉一页。 -->
          <el-select v-model="verificationFilter" class="v2-users__select"
                     :placeholder="t('admin.v2.users.allVerifications')">
            <el-option
              v-for="item in VERIFICATION_OPTIONS"
              :key="item.value"
              :label="item.label"
              :value="item.value"
            />
          </el-select>
          <!-- 账号状态 / 注册时间范围（2026-10-17 增强）：值域取自契约 status 三格；
               参数已随查询串发出，契约补列前靠本地谓词筛已加载行，localNote 如实说明。 -->
          <el-select v-model="accountStatusFilter" class="v2-users__select" :placeholder="t('admin.v2.users.allAccountStatus')" clearable>
            <el-option
              v-for="item in ACCOUNT_STATUS_OPTIONS"
              :key="item.value"
              :label="item.label"
              :value="item.value"
            />
          </el-select>
          <el-date-picker
            v-model="registeredRange"
            class="v2-users__range"
            type="daterange"
            value-format="YYYY-MM-DD"
            range-separator="~"
            :start-placeholder="t('admin.v2.users.registeredFrom')"
            :end-placeholder="t('admin.v2.users.registeredTo')"
          />
          <el-button :disabled="list.busy.value" @click="list.reload()">{{ t('admin.v2.common.refresh') }}</el-button>
          <el-button type="primary" :loading="excel.busy.value" @click="excel.start('USERS')">{{ t('admin.v2.users.exportExcelFull') }}</el-button>
          <el-button plain @click="openExportDrawer">{{ t('admin.v2.users.exportRecords') }}</el-button>
        </div>
      </template>

      <p v-if="list.localNote.value" class="v2-users__note">{{ list.localNote.value }}</p>
      <p class="v2-users__note">
        {{ t('admin.v2.users.viewScopeNote') }}
      </p>

      <div v-if="list.phase.value === 'loading' && list.loaded.value.length === 0" class="v2-users__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="list.phase.value === 'error' && list.loaded.value.length === 0" class="v2-users__phase v2-users__phase--error">
        <p>{{ list.errorText.value }}</p>
        <el-button @click="list.reload()">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <el-empty v-else-if="list.phase.value === 'empty'" :description="t('admin.v2.users.empty')" />

      <template v-else>
        <el-table v-loading="list.phase.value === 'loading'" :data="list.rows.value" class="v2-users__table">
          <!-- 头像（2026-10-17）：契约不下发 avatarUrl，按昵称首字渲染色块；后端随治理视图下发 URL 后 :src 自动接管。 -->
          <el-table-column width="64" align="center">
            <template #default="{ row }">
              <el-avatar :size="30" :src="asExt(asRow(row)).avatarUrl">{{ avatarInitial(asRow(row)) }}</el-avatar>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.users.colNickname')" min-width="104">
            <template #default="{ row }">{{ maskedOrDash(asRow(row).nickname) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colPhone')" min-width="120">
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
          <el-table-column :label="t('admin.v2.common.colTenant')" min-width="135">
            <template #default="{ row }">{{ asRow(row).tenantId }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.users.colRegisteredAt')" min-width="137">
            <template #default="{ row }">{{ formatRfc3339(asRow(row).registeredAt) }}</template>
          </el-table-column>
          <!-- 2026-11-13：删除「最近活跃」列。服务端没有 lastActiveAt 事实源（契约不下发、页面恒显示
               「未下发」），留着只是占 130px；档案抽屉仍按字段存在与否展示，不伪造数据。 -->
          <el-table-column :label="t('admin.v2.common.colActions')" width="200" fixed="right"
                           class-name="v2-users__actions-col">
            <template #default="{ row }">
              <div class="v2-users__row-actions">
              <el-button size="small" type="primary" plain @click="openDetail(asRow(row).userId)">{{ t('admin.v2.users.viewProfile') }}</el-button>
              <el-tooltip :content="SELF_NOTICE" :disabled="!isSelf(asRow(row))">
                <el-button
                  size="small"
                  :type="asRow(row).status === 'DISABLED' ? 'success' : 'danger'"
                  :disabled="list.busy.value || isSelf(asRow(row))"
                  @click="openAction(asRow(row), asRow(row).status === 'DISABLED' ? 'ENABLE' : 'DISABLE')"
                >{{ asRow(row).status === 'DISABLED' ? t('admin.v2.users.enable') : t('admin.v2.users.disable') }}</el-button>
              </el-tooltip>
              <!-- 低频动作收进「更多操作」：成长画像只读、角色指派、会话/版主治理、未接入的密码重置。
                   封禁/解封留在面上，因为它是这一页唯一的状态切换。 -->
              <el-dropdown
                trigger="click"
                :disabled="list.busy.value"
                @command="(command: string) => rowCommand(asRow(row), command)"
              >
                <el-button size="small" class="v2-users__more-btn">{{ t('admin.v2.common.moreActions') }}</el-button>
                <template #dropdown>
                  <el-dropdown-menu>
                    <el-dropdown-item command="GROWTH">{{ t('admin.v2.users.growth') }}</el-dropdown-item>
                    <el-dropdown-item v-if="canAssignRoles" command="ASSIGN_ROLE" :disabled="list.busy.value" data-test="assign-role">
                      {{ t('admin.v2.security.rbac.assignRole') }}
                    </el-dropdown-item>
                    <el-dropdown-item
                      v-for="action in LIVE_ACTIONS"
                      :key="action.action"
                      :command="action.action"
                      :disabled="securityDisabled(action.action)"
                      :title="action.platformOnly && !canIssueRoles ? ROLE_GATE_NOTICE : undefined"
                    >{{ action.label }}</el-dropdown-item>
                    <el-dropdown-item
                      v-for="action in UNSUPPORTED_ACTIONS"
                      :key="action.action"
                      :command="action.action"
                      disabled
                      divided
                    >{{ action.label }}</el-dropdown-item>
                  </el-dropdown-menu>
                </template>
              </el-dropdown>
              </div>
            </template>
          </el-table-column>
        </el-table>

        <div v-if="list.hasMore.value" class="v2-users__more">
          <el-button :loading="list.loadingMore.value" @click="list.loadMore()">{{ t('admin.v2.common.loadMore') }}</el-button>
        </div>
      </template>
    </el-card>

    <el-drawer v-model="exportDrawerVisible" :title="t('admin.v2.users.exportRecords')" size="480px">
      <el-table v-if="exportDrawerVisible" :data="excel.records.value" size="small">
        <el-table-column :label="t('admin.v2.exportDrawer.resource')" prop="resource" width="100" />
        <el-table-column :label="t('admin.v2.exportDrawer.format')" width="70">
          <template #default="{ row }">{{ row.format }}</template>
        </el-table-column>
        <el-table-column :label="t('admin.v2.exportDrawer.state')" width="100">
          <template #default="{ row }">
            <el-tag size="small" :type="row.state === 'SUCCEEDED' ? 'success' : row.state === 'FAILED' ? 'danger' : 'info'">
              {{ exportStateText(row.state) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column align="right" :label="t('admin.v2.exportDrawer.rowCount')" prop="rowCount" width="70" />
        <el-table-column :label="t('admin.v2.exportDrawer.action')" width="80">
          <template #default="{ row }">
            <el-button v-if="row.state === 'SUCCEEDED'" size="small" @click="excel.pickUp(row.jobId)">{{ t('admin.v2.users.download') }}</el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-empty v-if="excel.records.value.length === 0" :description="t('admin.v2.exportDrawer.empty')" :image-size="60" />
    </el-drawer>

    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="560px">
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

    <!-- 禁言 / 拉黑对话框（2026-10-17 起接真）：动作直连用户处置端点，可带 OTP 过管理端高风险闸。 -->
    <el-dialog v-model="sanctionVisible" :title="sanctionDialogTitle" width="560px">
      <p class="v2-users__dialog-fact">
        {{ t('admin.v2.users.dialogAccount') }} {{ sanctionTarget?.userId }} · {{ maskedOrDash(sanctionTarget?.nickname) }} ·
        {{ t('admin.v2.common.colState') }} {{ accountStatusText(sanctionTarget?.status) }}
      </p>
      <el-form>
        <el-form-item v-if="sanctionKind === 'MUTE'" :label="t('admin.v2.users.labelDuration')">
          <el-input-number v-model="sanctionDurationMinutes" :min="5" :max="10080" :step="30" />
          <span class="v2-users__dialog-note">{{ t('admin.v2.users.durationMinutesUnit') }}</span>
        </el-form-item>
        <el-form-item v-else-if="sanctionKind === 'BLACKLIST'" :label="t('admin.v2.users.labelDuration')">
          <el-input-number v-model="sanctionDurationMinutes" :min="0" :max="5256000" :step="1440" />
          <span class="v2-users__dialog-note">{{ t('admin.v2.users.banDurationHint') }}</span>
        </el-form-item>
        <el-form-item :label="t('admin.v2.orders.labelReason')">
          <el-input v-model="sanctionReason" type="textarea" :rows="3" maxlength="500" :placeholder="t('admin.v2.users.reasonPlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.users.labelOtp')">
          <el-input v-model="sanctionOtpCode" maxlength="16" :placeholder="t('admin.v2.users.otpPlaceholder')" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="list.busy.value" @click="sanctionVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="warning" :disabled="list.busy.value" @click="confirmSanction">{{ t('admin.v2.contentReview.confirmAction') }}</el-button>
      </template>
    </el-dialog>

    <!-- 手动认证（线下窗口核验）：给从未提交过申请的账号直接落一条已通过的 OFFLINE_COUNTER。
         与自助认证同闸：校级管理员 + MFA + 同校；已生效记录/学号冲突一律 409 如实提示。 -->
    <el-dialog v-model="verifyVisible" :title="t('admin.v2.users.grantVerifyTitle')" width="560px">
      <p v-if="verifyTarget" class="v2-users__dialog-fact">
        {{ t('admin.v2.users.dialogAccount') }} {{ verifyTarget.userId }} · {{ maskedOrDash(verifyTarget.nickname) }} ·
        {{ t('admin.v2.users.labelVerification') }} {{ verificationStatusText(verifyTarget.verification) }}
      </p>
      <el-form>
        <el-form-item :label="t('admin.v2.users.labelStudentNumber')">
          <el-input v-model="verifyStudentNumber" maxlength="32" :placeholder="t('admin.v2.users.studentNumberPlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.orders.labelReason')">
          <el-input v-model="verifyReason" type="textarea" :rows="3" maxlength="512" :placeholder="t('admin.v2.users.grantVerifyReasonPlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.users.grantVerifyExpiresAt')">
          <el-date-picker v-model="verifyExpiresAt" type="date" value-format="YYYY-MM-DD"
            :placeholder="t('admin.v2.users.grantVerifyExpiresAtPlaceholder')" clearable />
        </el-form-item>
        <el-form-item :label="t('admin.v2.users.labelOtp')">
          <el-input v-model="verifyOtpCode" maxlength="16" :placeholder="t('admin.v2.users.otpPlaceholder')" />
        </el-form-item>
      </el-form>
      <p class="v2-users__dialog-note">{{ t('admin.v2.users.grantVerifyNote') }}</p>
      <template #footer>
        <el-button :disabled="verifySubmitting" @click="verifyVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :loading="verifySubmitting" @click="confirmGrantVerify">{{ t('admin.v2.users.actionGrantVerify') }}</el-button>
      </template>
    </el-dialog>

    <!-- V112 成长画像只读弹窗：积分/等级/好评率/近期签到记录。 -->
    <el-dialog v-model="growthVisible" :title="t('admin.v2.users.growth')" width="560px">
      <p v-if="growthTarget" class="v2-users__dialog-fact">
        {{ maskedOrDash(growthTarget.nickname) }} · {{ t('admin.v2.growth.levelLabel') }} {{ growthData?.levelLabel ?? '—' }}
      </p>
      <div v-if="growthLoading" class="v2-users__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="growthError" class="v2-users__phase v2-users__phase--error">{{ growthError }}</div>
      <el-descriptions v-else-if="growthData" :column="2" border>
        <el-descriptions-item :label="t('admin.v2.growth.totalPoints')">{{ growthData.totalPoints }}</el-descriptions-item>
        <el-descriptions-item :label="t('admin.v2.growth.ratingLabel')">{{ growthRatingText }}</el-descriptions-item>
        <el-descriptions-item :label="t('admin.v2.growth.recentSignIns')">
          <span v-if="!growthData.recentSignIns?.length">—</span>
          <ul v-else class="v2-users__growth-list">
            <li v-for="s in growthData.recentSignIns" :key="s.signDate">
              {{ s.signDate }} · {{ t('admin.v2.growth.streak', { n: s.streakDays }) }} · +{{ s.pointsEarned }}
            </li>
          </ul>
        </el-descriptions-item>
      </el-descriptions>
    </el-dialog>

    <!-- 分配角色（V72）：一人一自定义角色；解除指派即回退内置权限集。
         服务端强制：目标账号本校、角色 ACTIVE、防提权（角色键集 ⊆ 操作者有效权限）。 -->
    <el-dialog v-model="roleAssignVisible" :title="t('admin.v2.security.rbac.assignRole')" width="560px">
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

    <!-- 用户档案抽屉（V69）：内容审核台的作者链接落到这里。
         档案行有两源：当前已加载列表行优先（字段最全），深链且本页没有该行时由
         GET /admin/users/{id} 合成（昵称/角色/认证/注册时间/账号状态）。
         两源都拿不到才提示"档案读取失败"，不再把深链做成死链。 -->
    <el-drawer v-model="detailVisible" :title="t('admin.v2.users.drawerTitle')" size="min(880px, 92vw)">
      <template v-if="detailUser">
        <!-- 顶部档案卡（2026-10-17）：头像 + 昵称/ID + 注册年限；禁言/拉黑横幅只在扩展字段下发时出现，不下发就不渲染。 -->
        <div class="v2-users__profile">
          <el-avatar :size="48" :src="asExt(detailUser).avatarUrl">{{ avatarInitial(detailUser) }}</el-avatar>
          <div class="v2-users__profile-meta">
            <div class="v2-users__profile-name">
              {{ maskedOrDash(detailUser.nickname) }}
              <el-tag size="small" :type="accountStatusTag(detailUser.status)">{{ accountStatusText(detailUser.status) }}</el-tag>
            </div>
            <div class="v2-users__profile-sub">
              {{ detailUser.userId }} · {{ t('admin.v2.users.registeredYearsLabel', { years: registeredYears(detailUser) }) }}
            </div>
          </div>
        </div>
        <el-alert
          v-if="userDetail?.muteReason || userDetail?.mutedUntil"
          class="v2-users__alert"
          type="warning"
          :closable="false"
          :title="t('admin.v2.users.muteBanner', { reason: userDetail?.muteReason || t('admin.v2.common.notIssued'), until: formatRfc3339(userDetail?.mutedUntil ?? undefined) || t('admin.v2.common.notIssued') })"
        />
        <el-alert
          v-if="userDetail?.banned || userDetail?.banReason"
          class="v2-users__alert"
          type="error"
          :closable="false"
          :title="t('admin.v2.users.blacklistBanner', { reason: userDetail?.banReason || t('admin.v2.common.notIssued'), until: userDetail?.bannedUntil ? formatRfc3339(userDetail.bannedUntil) : t('admin.v2.users.banPermanent') })"
        />

        <el-descriptions :column="1" border class="v2-users__profile-desc">
          <el-descriptions-item :label="t('admin.v2.users.labelPhone')">{{ maskedOrDash(detailUser.phone) }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.common.colRole')">{{ actorRoleText(detailUser.role) }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.users.labelVerification')">
            {{ verificationStatusText(detailUser.verification) }}
            <!-- 未认证才给入口；已认证的账号走"撤销认证"（verification-review 页），不在这里重复放行。 -->
            <el-button
              v-if="canGrantVerification && detailUser.verification !== 'VERIFIED'"
              size="small" type="primary" link :disabled="list.busy.value"
              @click="openGrantVerify(detailUser)"
            >{{ t('admin.v2.users.actionGrantVerify') }}</el-button>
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
          <!-- 禁言 / 拉黑（2026-10-17 起接真，可带 OTP 过二次因子闸）。 -->
          <el-button size="small" type="warning" plain :disabled="list.busy.value || isSelf(detailUser)" @click="openSanction(detailUser, 'MUTE')">{{ t('admin.v2.users.actionMute') }}</el-button>
          <el-button size="small" type="warning" plain :disabled="list.busy.value || isSelf(detailUser)" @click="openSanction(detailUser, 'UNMUTE')">{{ t('admin.v2.users.actionUnmute') }}</el-button>
          <el-button size="small" type="danger" plain :disabled="list.busy.value || isSelf(detailUser)" @click="openSanction(detailUser, 'BLACKLIST')">{{ t('admin.v2.users.actionBlacklist') }}</el-button>
          <el-button size="small" type="danger" plain :disabled="list.busy.value || isSelf(detailUser)" @click="openSanction(detailUser, 'UNBLACKLIST')">{{ t('admin.v2.users.actionUnblacklist') }}</el-button>
          <!-- 追责链路（2026-10-24）：TA 在后台干过什么 → 操作审计（按操作者预筛）；TA 从哪登录
               → 登录日志（按脱敏标识自行检索）。深链到页内的筛选框，不再让管理员自己抄 ID。 -->
          <el-button size="small" plain type="primary" @click="goAuditLogs(detailUser)">{{ t('admin.v2.users.goAuditLogs') }}</el-button>
          <el-button v-if="permissionsLoaded && hasPermission('users.sanctions.read')" size="small"
            :loading="sanctionDirectoryLoading" @click="openSchoolSanctions(detailUser)">{{ t('admin.schoolSanctions.title') }}</el-button>
          <el-button size="small" plain @click="goLoginLogs">{{ t('admin.v2.users.goLoginLogs') }}</el-button>
        </div>
        <p class="v2-users__note">{{ t('admin.v2.users.detailActionsNote') }}</p>
      </template>
      <p v-else-if="detailLoading" class="v2-users__note">{{ t('admin.v2.common.loading') }}</p>
      <p v-else class="v2-users__note">
        {{ t('admin.v2.users.detailMissing', { userId: detailUserId }) }}
      </p>

      <el-divider />

      <!-- 行为时间线（2026-10-17 起接真）：论坛/评论/跑腿/二手四个页签都走服务端时间线。 -->
      <el-tabs v-model="activeTimelineTab" @tab-change="onTimelineTabChange">
        <el-tab-pane :label="t('admin.v2.users.timelineTabForum')" name="forum">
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
        </el-tab-pane>
        <el-tab-pane :label="t('admin.v2.users.timelineTabErrand')" name="errand">
          <p v-if="errandLoading" class="v2-users__note">{{ t('admin.v2.common.loading') }}</p>
          <p v-else-if="errandError" class="v2-users__phase--error">{{ errandError }}</p>
          <el-empty v-else-if="errandRows.length === 0" :description="t('admin.v2.users.timelineErrandEmpty')" />
          <el-table v-else :data="errandRows" class="v2-users__posts-table">
            <el-table-column :label="t('admin.v2.users.timelineDesc')" min-width="200">
              <template #default="{ row }">{{ maskedOrDash(asTimeline(row).description ?? asTimeline(row).excerpt) }}</template>
            </el-table-column>
            <el-table-column :label="t('admin.v2.users.timelineRole')" width="110">
              <template #default="{ row }">{{ errandRoleText(asTimeline(row).role) }}</template>
            </el-table-column>
            <el-table-column :label="t('admin.v2.users.timelineFee')" width="110" align="right">
              <template #default="{ row }">{{ amountText(asTimeline(row).feeMinor, asTimeline(row).feeCurrency) }}</template>
            </el-table-column>
            <el-table-column :label="t('admin.v2.common.colState')" width="130">
              <template #default="{ row }">{{ timelineStateText('errand', asTimeline(row).status) }}</template>
            </el-table-column>
            <el-table-column :label="t('admin.v2.users.colSubmittedAt')" min-width="130">
              <template #default="{ row }">{{ formatRfc3339(asTimeline(row).createdAt) || '—' }}</template>
            </el-table-column>
            <el-table-column :label="t('admin.v2.common.colActions')" width="120" fixed="right">
              <template #default="{ row }">
                <el-button size="small" :disabled="timelineDetailLoading"
                           @click="openErrandDetail(asTimeline(row))">{{ t('admin.v2.users.timelineViewOrder') }}</el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>
        <el-tab-pane :label="t('admin.v2.users.timelineTabSecondhand')" name="secondhand">
          <p v-if="secondhandLoading" class="v2-users__note">{{ t('admin.v2.common.loading') }}</p>
          <p v-else-if="secondhandError" class="v2-users__phase--error">{{ secondhandError }}</p>
          <el-empty v-else-if="secondhandRows.length === 0" :description="t('admin.v2.users.timelineSecondhandEmpty')" />
          <el-table v-else :data="secondhandRows" class="v2-users__posts-table">
            <el-table-column :label="t('admin.v2.common.colTitle')" min-width="200">
              <template #default="{ row }">{{ maskedOrDash(asTimeline(row).title ?? asTimeline(row).excerpt) }}</template>
            </el-table-column>
            <el-table-column :label="t('admin.v2.users.timelineRole')" width="110">
              <template #default="{ row }">{{ secondhandRoleText(asTimeline(row).role) }}</template>
            </el-table-column>
            <el-table-column :label="t('admin.v2.users.timelinePrice')" width="110" align="right">
              <template #default="{ row }">{{ amountText(asTimeline(row).priceMinor, asTimeline(row).priceCurrency) }}</template>
            </el-table-column>
            <el-table-column :label="t('admin.v2.common.colState')" width="130">
              <template #default="{ row }">{{ timelineStateText('secondhand', asTimeline(row).status) }}</template>
            </el-table-column>
            <el-table-column :label="t('admin.v2.users.colSubmittedAt')" min-width="130">
              <template #default="{ row }">{{ formatRfc3339(asTimeline(row).createdAt) || '—' }}</template>
            </el-table-column>
            <el-table-column :label="t('admin.v2.common.colActions')" width="120" fixed="right">
              <template #default="{ row }">
                <!-- 买过的行 id 是订单号，可直接打开订单工作台详情；卖出的行 id 是商品号，
                     服务端目前没有商品详情读端点，这里不给一个点了必然 404 的假按钮。 -->
                <el-button v-if="asTimeline(row).role === 'BUYER'" size="small"
                           :disabled="timelineDetailLoading"
                           @click="openSecondhandOrderDetail(asTimeline(row))">{{ t('admin.v2.users.timelineViewOrder') }}</el-button>
                <span v-else class="v2-users__absent">—</span>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>
        <el-tab-pane :label="t('admin.v2.users.timelineTabComments')" name="comments">
          <p v-if="commentsLoading" class="v2-users__note">{{ t('admin.v2.common.loading') }}</p>
          <p v-else-if="commentsError" class="v2-users__phase--error">{{ commentsError }}</p>
          <el-empty v-else-if="commentsRows.length === 0" :description="t('admin.v2.users.timelineCommentsEmpty')" />
          <el-table v-else :data="commentsRows" class="v2-users__posts-table">
            <el-table-column :label="t('admin.v2.users.timelineCommentsBody')" min-width="220">
              <template #default="{ row }">{{ maskedOrDash(asTimeline(row).excerpt) }}</template>
            </el-table-column>
            <el-table-column :label="t('admin.v2.common.colState')" width="110">
              <template #default="{ row }">
                <el-tag :type="contentStateTag(asTimeline(row).state)">{{ contentStateText(asTimeline(row).state) }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column :label="t('admin.v2.users.colSubmittedAt')" min-width="130">
              <template #default="{ row }">{{ formatRfc3339(asTimeline(row).createdAt) || '—' }}</template>
            </el-table-column>
            <el-table-column :label="t('admin.v2.common.colActions')" width="140" fixed="right">
              <template #default="{ row }">
                <el-button size="small" :disabled="postBodyLoading || !asTimeline(row).refId"
                           @click="openTimelineContent(asTimeline(row))">{{ t('admin.v2.users.timelineViewSource') }}</el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>
        <el-tab-pane :label="t('admin.v2.users.timelineTabReports')" name="reports">
          <p v-if="reportsLoading" class="v2-users__note">{{ t('admin.v2.common.loading') }}</p>
          <p v-else-if="reportsError" class="v2-users__phase--error">{{ reportsError }}</p>
          <el-empty v-else-if="reportsRows.length === 0" :description="t('admin.v2.users.timelineReportsEmpty')" />
          <el-table v-else :data="reportsRows" class="v2-users__posts-table">
            <el-table-column :label="t('admin.v2.users.timelineReportsDetail')" min-width="200">
              <template #default="{ row }">{{ maskedOrDash(asTimeline(row).excerpt) }}</template>
            </el-table-column>
            <el-table-column :label="t('admin.v2.users.timelineReportsTarget')" width="150">
              <template #default="{ row }">{{ reportTargetText(asTimeline(row).role) }}</template>
            </el-table-column>
            <el-table-column :label="t('admin.v2.common.colState')" width="110">
              <template #default="{ row }">{{ reportStateText(asTimeline(row).state) }}</template>
            </el-table-column>
            <el-table-column :label="t('admin.v2.users.colSubmittedAt')" min-width="130">
              <template #default="{ row }">{{ formatRfc3339(asTimeline(row).createdAt) || '—' }}</template>
            </el-table-column>
            <el-table-column :label="t('admin.v2.common.colActions')" width="140" fixed="right">
              <template #default="{ row }">
                <!-- 目标不是内容（用户等）时没有正文可读：refId 承载 targetId，只有
                     targetType=CONTENT 才把它当内容号打开，别的一律禁用按钮。 -->
                <el-button size="small" :disabled="postBodyLoading || asTimeline(row).role !== 'CONTENT'"
                           @click="openTimelineContent(asTimeline(row))">{{ t('admin.v2.users.timelineViewSource') }}</el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>
        <el-tab-pane :label="t('admin.v2.users.timelineTabPoints')" name="points">
          <p v-if="pointsLoading" class="v2-users__note">{{ t('admin.v2.common.loading') }}</p>
          <p v-else-if="pointsError" class="v2-users__phase--error">{{ pointsError }}</p>
          <el-empty v-else-if="pointsRows.length === 0" :description="t('admin.v2.users.timelinePointsEmpty')" />
          <el-table v-else :data="pointsRows" class="v2-users__posts-table">
            <el-table-column :label="t('admin.v2.users.timelinePointsDelta')" width="110" align="right">
              <template #default="{ row }">{{ pointsDeltaText(asTimeline(row).excerpt) }}</template>
            </el-table-column>
            <el-table-column :label="t('admin.v2.users.timelinePointsReason')" min-width="160">
              <template #default="{ row }">{{ pointsReasonText(asTimeline(row).excerpt) }}</template>
            </el-table-column>
            <el-table-column :label="t('admin.v2.users.colSubmittedAt')" min-width="130">
              <template #default="{ row }">{{ formatRfc3339(asTimeline(row).createdAt) || '—' }}</template>
            </el-table-column>
          </el-table>
        </el-tab-pane>
        <!-- 私信正文只允许从具体举报案件进入，用户档案不提供账号级会话浏览。 -->
        <el-tab-pane v-if="canViewDm" :label="t('admin.v2.users.dmTab')" name="dm" lazy>
          <p class="v2-users__note">{{ t('admin.v2.users.dmCaseOnly') }}</p>
        </el-tab-pane>
      </el-tabs>
    </el-drawer>

    <!-- 档案内的正文查看（2026-11-28 增强）：与内容审核台同一 /admin/contents/{id} 详情，
         正文+媒体+治理评论区一并复核，抽屉内可直接处置（动作集按 moderationState 同一张状态表）。
         720=弹窗三档门禁的"宽内容"档；destroy-on-close 保证关闭后不留残影（关闭闪动修复）。 -->
    <el-dialog v-model="postBodyVisible" :title="t('admin.v2.users.viewBody')" width="720px" destroy-on-close>
      <p v-if="postBodyLoading" class="v2-users__note">{{ t('admin.v2.common.loading') }}</p>
      <p v-else-if="postBodyError" class="v2-users__phase--error">{{ postBodyError }}</p>
      <template v-else>
        <p class="v2-users__dialog-fact">
          {{ t('admin.v2.contentReview.dialogContent') }} {{ postBody?.id }} ·
          <el-tag :type="contentStateTag(postBody?.moderationState ?? 'DRAFT')">{{ contentStateText(postBody?.moderationState ?? 'DRAFT') }}</el-tag>
        </p>
        <div v-if="postModerationActions.length > 0" class="v2-users__post-actions" data-test="profile-post-actions">
          <el-button v-for="action in postModerationActions" :key="action"
                     size="small" :type="postActionButtonType(action)"
                     :disabled="postModerating" @click="openPostAction(action)">{{ postActionLabel(action) }}</el-button>
        </div>
        <h4 class="v2-users__post-title">{{ postBody?.title || t('admin.v2.contentReview.noTitle') }}</h4>
        <p class="v2-users__post-body">{{ postBody?.body }}</p>
        <div v-if="postBody?.media?.length" class="v2-users__media">
          <el-image v-for="item in postBody.media" :key="item.mediaId" :src="item.url" fit="cover" lazy
                    :preview-src-list="[item.url]" hide-on-click-modal class="v2-users__media-item">
            <template #error>
              <div class="v2-users__media-error">{{ t('admin.v2.contentReview.mediaLoadFailed') }}</div>
            </template>
          </el-image>
        </div>
        <div class="v2-users__post-comments">
          <div class="v2-users__comments-head">
            <h4 class="v2-users__posts-title">{{ t('admin.v2.contentReview.commentsTitle') }}</h4>
            <el-tag v-if="!postCommentsLoading && !postCommentsError" size="small" type="info">
              {{ t('admin.v2.contentReview.commentsCount', { n: postComments.length }) }}
            </el-tag>
          </div>
          <p v-if="postCommentsLoading" class="v2-users__note">{{ t('admin.v2.common.loading') }}</p>
          <p v-else-if="postCommentsError" class="v2-users__phase--error">{{ postCommentsError }}</p>
          <el-empty v-else-if="postComments.length === 0" :description="t('admin.v2.contentReview.commentsEmpty')" :image-size="48" />
          <template v-else>
            <div v-for="item in postComments" :key="item.commentId"
                 class="v2-users__post-comment" :class="{ 'v2-users__post-comment--reply': item.parentId }">
              <div class="v2-users__post-comment-meta">
                <span class="v2-users__post-comment-author">
                  <template v-if="isAnonAuthor(item)">
                    <img v-if="anonAvatarOf(item)" :src="anonAvatarOf(item) ?? undefined" class="v2-users__anon-avatar" alt="" />
                    <span v-if="anonNameOr(item, '') !== ''" class="v2-users__anon-name">{{ anonNameOr(item, '') }}</span>
                  </template>
                  {{ t('admin.v2.contentReview.commentAuthor', { id: item.authorId.slice(0, 8) }) }}
                  <el-link type="primary" :underline="false" :title="item.authorId"
                           @click="goCommentAuthor(item.authorId)">{{ t('admin.v2.contentReview.commentAuthorProfile') }}</el-link>
                  <el-tag v-if="item.anonymous" size="small" type="info">{{ t('admin.v2.contentReview.commentAnonymous') }}</el-tag>
                </span>
                <el-tag size="small" :type="commentStateTag(item.status)">{{ commentStateText(item.status) }}</el-tag>
                <span>{{ formatRfc3339(item.createdAt) || '—' }}</span>
              </div>
              <p class="v2-users__post-comment-body">{{ item.body }}</p>
              <div v-if="item.status === 'VISIBLE'" class="v2-users__post-comment-actions">
                <el-button size="small" type="danger" plain :loading="deletingPostCommentId === item.commentId"
                           @click="onDeletePostComment(item)">{{ t('admin.v2.contentReview.commentDelete') }}</el-button>
              </div>
            </div>
            <div v-if="postCommentsHasMore" class="v2-users__comments-more">
              <el-button size="small" :loading="postCommentsLoading" @click="loadMorePostComments">{{ t('admin.v2.common.loadMore') }}</el-button>
            </div>
          </template>
        </div>
      </template>
      <template #footer>
        <el-button :disabled="postBodyLoading" @click="postBodyVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
      </template>
    </el-dialog>

    <!-- 档案内帖子处置弹窗（2026-11-28）：与内容审核台同一套动作/理由闸，提交走同一 moderateContent。 -->
    <el-dialog v-model="postActionVisible" :close-on-click-modal="false" :title="postActionTitle" width="560px"
               append-to-body @closed="postActionFocus.restore()">
      <p class="v2-users__dialog-fact">
        {{ t('admin.v2.contentReview.dialogContent') }} {{ postActionRow?.contentId }} ·
        {{ contentStateText(postActionRow?.state ?? 'DRAFT') }}
      </p>
      <el-form>
        <el-form-item :label="t('admin.v2.contentReview.labelReason')">
          <el-input v-model="postActionReason" type="textarea" :rows="3" maxlength="500"
                    :placeholder="t('admin.v2.contentReview.reasonPlaceholder')" />
        </el-form-item>
        <el-form-item v-if="postActionIsReview" :label="t('admin.v2.contentReview.labelNotifyAuthor')">
          <el-switch v-model="postActionNotifyAuthor" />
        </el-form-item>
      </el-form>
      <p v-if="postActionAction === 'DELETE'" class="v2-users__dialog-note">{{ t('admin.v2.contentReview.deleteIrreversible') }}</p>
      <template #footer>
        <el-button :disabled="postModerating" @click="postActionVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :loading="postModerating" @click="confirmPostAction">{{ t('admin.v2.contentReview.confirmAction') }}</el-button>
      </template>
    </el-dialog>

    <!-- 档案内的订单/任务详情：跑腿任务与二手买家订单都走管理端订单工作台的同一详情端点，
         不另拼一份"看起来像详情"的摘要。卖家商品行没有商品详情读端点，故不提供按钮。 -->
    <el-dialog v-model="timelineDetailVisible" :title="timelineDetailTitle" width="560px">
      <p v-if="timelineDetailLoading" class="v2-users__note">{{ t('admin.v2.common.loading') }}</p>
      <p v-else-if="timelineDetailError" class="v2-users__phase--error">{{ timelineDetailError }}</p>
      <template v-else>
        <el-descriptions :column="1" border>
          <el-descriptions-item v-for="fact in timelineDetailFacts" :key="fact.label" :label="fact.label">
            {{ fact.value }}
          </el-descriptions-item>
        </el-descriptions>
        <template v-if="timelineDetailMoves.length > 0">
          <h4 class="v2-users__posts-title">{{ t('admin.v2.users.timelineMovesTitle') }}</h4>
          <el-timeline>
            <el-timeline-item v-for="(move, index) in timelineDetailMoves" :key="`${move.at}-${index}`"
                              :timestamp="formatRfc3339(move.at) || '—'">
              {{ move.text }}
            </el-timeline-item>
          </el-timeline>
        </template>
      </template>
      <template #footer>
        <el-button :disabled="timelineDetailLoading" @click="timelineDetailVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
      </template>
    </el-dialog>
    <el-dialog :model-value="Boolean(sanctionPanelSubject)" :title="t('admin.schoolSanctions.title')"
      width="720px" destroy-on-close @closed="sanctionFocus.restore()" @update:model-value="sanctionPanelSubject = ''">
      <p v-if="sanctionDirectoryError" role="alert">{{ sanctionDirectoryError }}</p>
      <SchoolSanctionPanel v-if="sanctionPanelSubject && permissionsLoaded && hasPermission('users.sanctions.read')"
        :key="sanctionPanelSubject" :subject-id="sanctionPanelSubject"
        :can-manage="hasPermission('users.sanctions.manage')" :action-options="sanctionActions" />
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
 *  - `durationMinutes` 封禁与禁言都真生效：0=永久，>0=到期自动解除（读路径即时放行，批量任务只补状态）。\n *    拉黑弹窗因此提供时长输入，列表与档案横幅显示"封禁至"。
 *  - keyword 自 §32 起参与服务端查询：只搜 account.display_name 这一列明文（手机号是 HMAC 掩码列，
 *    绝不让它进 LIKE），按回车/清空才重打服务端，避免每敲一个字打一次列表。
 *  - 行内的 verification 服务端**恒下发**（§70：本校最新一条 student_verification 的 status，
 *    没有记录折成 UNVERIFIED），下拉框因此走服务端筛选，改一下就重新拉一页。
 *  - lastActiveAt / contentCount 服务端不下发（无事实源），显示「未下发」而不是补一个值，
 *    避免把缺事实读成缺资格。
 * 动作请求体字段名以契约 AdminUserActionRequest 为准；幂等键由 V2 客户端生成并在重试中复用。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { actOnUser, getAdminContent, getAdminOrderDetail, getAdminErrandOrder, listAdminContents, listAdminUsers, assignAccountRole, getAccountRole, listAdminRoles, type AdminRoleViewRow, muteUser, unmuteUser, blacklistUser, unblacklistUser, getAdminUserDetail, grantAdminUserVerification, listUserTimeline, type AdminTimelineItem, type AdminUserDetailView, getAdminUserGrowth, getUserRating, moderateContent, listAdminContentComments, adminDeleteComment, listUserSanctions } from '../../api/admin'
import type { AdminContentDetail, AdminCommentRow, AdminErrandOrderDetail } from '../../api/admin'
import { me } from '../../api/auth'
import { capabilityNotice } from '../shared/capability'
import {
  VERIFICATION_STATUS_DOMAIN,
  accountStatusTag,
  accountStatusText,
  actionReceiptStateText,
  actorRoleText,
  contentKindText,
  contentStateTag,
  contentStateText,
  formatMoneyMinor,
  formatRfc3339,
  isUuidV7,
  maskedOrDash,
  orderStateText,
  verificationStatusText,
  exportStateText,
} from '../shared/format'
import type { TagType } from '../shared/format'
import { describeActionFailure } from '../shared/errors'
import { anonNameOr, anonymousAvatarSrc, isAnonAuthor } from '../shared/anonymous-display'
import type { AnonAuthorLike } from '../shared/anonymous-display'
import { useDialogFocusReturn } from '../../shared/dialog-focus'
import { useCursorList } from '../shared/useCursorList'
import { useExportJob } from '../shared/useExportJob'
import { usePermissions } from '../../shared/permissions'
import SchoolSanctionPanel from './SchoolSanctionPanel.vue'
import type { components } from '@api-schema'

type Schemas = components['schemas']
type UserRow = Schemas['AdminUserRecord']
type UserAction = Schemas['AdminUserActionRequest']['action']
type ContentRow = Schemas['AdminContentRecord']

/**
 * 用户档案扩展投影（2026-10-17 用户管理增强）：
 * avatarUrl / muteReason / mutedUntil / blacklistReason 是后端治理视图**待下发**的字段
 * （契约 AdminUserRecord 现无这些列）。前端按可选字段消费——下发了就显示，没下发就不渲染，
 * 绝不编造禁言/拉黑事实。后端契约补列后，这里的扩展类型可整体收窄回 AdminUserRecord。
 */
type UserRowExt = UserRow & {
  avatarUrl?: string
  muteReason?: string
  mutedUntil?: string
  blacklistReason?: string
}

const { t } = useI18n()

// V72：指派入口按有效权限显隐（roles.assign）。
const { has: hasPermission, loaded: permissionsLoaded, reloadPermissions } = usePermissions()
const sanctionPanelSubject = ref('')
const sanctionFocus = useDialogFocusReturn()
const sanctionDirectoryError = ref('')
const sanctionDirectoryLoading = ref(false)
const sanctionActions = ref<Array<{ key: string; label: string; requirements: string; baseline: string; authorized: boolean }>>([])
let sanctionDirectorySequence = 0

async function openSchoolSanctions(user: UserRow): Promise<void> {
  sanctionFocus.remember()
  const sequence = ++sanctionDirectorySequence
  sanctionPanelSubject.value = user.userId
  sanctionActions.value = []
  sanctionDirectoryError.value = ''
  sanctionDirectoryLoading.value = true
  try {
    const history = await listUserSanctions(user.userId, { limit: 1 }, { skipCache: true })
    if (sequence !== sanctionDirectorySequence) return
    sanctionActions.value = history.actions.map(action => ({
      key: action.key,
      label: action.label,
      requirements: action.requirements,
      baseline: `${action.unverified} / ${action.verified}`,
      authorized: hasPermission(`users.sanction.${action.key}`),
    }))
  } catch (cause) {
    if (sequence !== sanctionDirectorySequence) return
    sanctionDirectoryError.value = describeActionFailure(cause)
  } finally {
    if (sequence === sanctionDirectorySequence) sanctionDirectoryLoading.value = false
  }
}

const route = useRoute()
const router = useRouter()

const SELF_NOTICE = capabilityNotice('POST /api/v2/admin/users#DISABLE@SELF') ?? ''
/** 真进程复现：未绑定 MFA 的管理员执行封禁 → 403 AUTH_MFA_REQUIRED；码在同一个 30 秒步内只用一次。 */
const MFA_NOTICE = t('admin.v2.users.mfaGateIntro')
  + t('admin.v2.users.mfaGateBody')
/** keyword 与认证筛选都走服务端查询（§32 / §70）；本页不再挂本地谓词，也不需要"本地筛选"说明。 */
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
 * 账号状态筛选候选（2026-10-17）：值域 = 契约 status 三格，文案复用行内同一张 domain 表，
 * 两处不许各说一套。禁言/拉黑不在契约里，不做成筛选项——档案抽屉按扩展可选字段展示。
 */
const ACCOUNT_STATUS_OPTIONS: ReadonlyArray<{ value: '' | 'ACTIVE' | 'DISABLED' | 'DELETED'; label: string }> = [
  { value: '', label: t('admin.v2.users.allAccountStatus') },
  { value: 'ACTIVE', label: accountStatusText('ACTIVE') },
  { value: 'DISABLED', label: accountStatusText('DISABLED') },
  { value: 'DELETED', label: accountStatusText('DELETED') },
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

/** 安全动作的按住口径：请求进行中一律按住；`GRANT_MODERATOR` 另受平台角色闸门。
 *  下拉项与原有按钮共用这一处判断，避免"菜单里看似可点、点下去 403"。 */
function securityDisabled(action: UserAction): boolean {
  return list.busy.value || (action === 'GRANT_MODERATOR' && !canIssueRoles.value)
}

/** 更多操作的分发口：未知命令直接返回，不误开任何弹窗、也不发请求。 */
function rowCommand(row: UserRow, command: string): void {
  if (command === 'GROWTH') {
    if (!list.busy.value) openGrowth(row)
    return
  }
  if (command === 'ASSIGN_ROLE') {
    if (canAssignRoles.value && !list.busy.value) openRoleAssign(row)
    return
  }
  const action = LIVE_ACTIONS.find((item) => item.action === command)
  if (!action || securityDisabled(action.action)) return
  openAction(row, action.action)
}

const keyword = ref('')
/** 认证筛选的候选值取自契约枚举（VerificationStatus 六格）：值域不许随手编，即便服务端会 400。 */
const verificationFilter = ref<'' | Schemas['VerificationStatus']>('')

/**
 * 账号状态筛选（2026-10-17 增强）：值域取自契约 status 三格（ACTIVE/DISABLED/DELETED），
 * 不自造"禁言/拉黑"选项——那两枚状态契约里还不存在，档案抽屉里按扩展可选字段如实展示。
 */
const accountStatusFilter = ref<'' | 'ACTIVE' | 'DISABLED' | 'DELETED'>('')

/** 注册时间范围筛选：el-date-picker daterange，value-format 取本地日期串。 */
const registeredRange = ref<[string, string] | null>(null)

/**
 * 注册范围 → RFC3339 查询串。选择器给的是本地日历日，边界必须按本地时区换算成 UTC 再发，
 * 否则东八区会把"10-01 当天"错成前一天 16:00 起算。
 */
function registeredFromToQuery(): { registeredFrom?: string; registeredTo?: string } {
  if (!registeredRange.value || registeredRange.value.length !== 2) return {}
  const [from, to] = registeredRange.value
  const start = new Date(`${from}T00:00:00`)
  const end = new Date(`${to}T23:59:59.999`)
  if (Number.isNaN(start.getTime()) || Number.isNaN(end.getTime())) return {}
  return { registeredFrom: start.toISOString(), registeredTo: end.toISOString() }
}

/** 全量 Excel 异步导出（USERS）+ 导出记录抽屉。 */
const excel = useExportJob()
const exportDrawerVisible = ref(false)
function openExportDrawer(): void {
  exportDrawerVisible.value = true
  void excel.refreshRecords()
}

/**
 * 本地谓词口径（2026-10-17 增强，§32 调整）：keyword 已改走服务端（只搜 display_name 明文），
 * accountStatus 与 registeredFrom/registeredTo 仍只在已加载行上筛——契约 AdminUserListQuery
 * 补这两枚参数并由服务端下推后，再把它们从 local 谓词里删掉；localLabel 因此只提这两枚，
 * 别让管理员以为关键字也在浏览器里筛。
 */
/** RFC3339 → 浏览器本地日历日（YYYY-MM-DD）；无法解析时返回空串（不命中任何范围）。 */
function localDayOf(value: string | undefined): string {
  if (!value) return ''
  const parsed = new Date(value)
  if (Number.isNaN(parsed.getTime())) return ''
  const pad = (n: number): string => String(n).padStart(2, '0')
  return `${parsed.getFullYear()}-${pad(parsed.getMonth() + 1)}-${pad(parsed.getDate())}`
}

const list = useCursorList<UserRow, {
  keyword?: string
  verification?: Schemas['VerificationStatus']
  status?: string
  registeredFrom?: string
  registeredTo?: string
}>({
  fetchPage: (query) => listAdminUsers(query),
  filter: () => ({
    keyword: keyword.value.trim() || undefined,
    verification: verificationFilter.value === '' ? undefined : verificationFilter.value,
    status: accountStatusFilter.value === '' ? undefined : accountStatusFilter.value,
    ...registeredFromToQuery(),
  }),
  local: (row, filter) => {
    const byStatus = !filter.status || row.status === filter.status
    // 选择器给的是本地日历日，行上的 RFC3339 是 UTC：按 UTC 切片会在东八区把
    // 本地 00:00–08:00 注册的行算成前一天（列表显示 10-01、筛选却按 09-30 比）。
    const registeredDay = localDayOf(row.registeredAt)
    const byRange = (!filter.registeredFrom || registeredDay >= filter.registeredFrom.slice(0, 10))
      && (!filter.registeredTo || registeredDay <= filter.registeredTo.slice(0, 10))
    return byStatus && byRange
  },
  localLabel: t('admin.v2.users.localFilterNote'),
})

/** 认证那一枚走服务端：换值就重新拉一页，而不是在已加载的行里挑。 */
watch(verificationFilter, () => void list.reload())
/** 账号状态 / 注册范围换值同样重拉：游标是在旧条件下排出来的，不能拿旧游标配新条件翻页。 */
watch([accountStatusFilter, registeredRange], () => void list.reload())

/** el-table 的插槽作用域把行标成 DefaultRow（Element Plus 不泛型化插槽），在这一处收窄。 */
function asRow(row: unknown): UserRow {
  return row as UserRow
}

/** 档案扩展投影收窄：运行时可能多带 avatarUrl / mute* / blacklist* 可选字段（见 UserRowExt 注释）。 */
function asExt(row: UserRow): UserRowExt {
  return row as UserRowExt
}

/** 头像首字兜底：契约不下发 avatarUrl 时按昵称首字符渲染色块，不猜图也不拼默认头像地址。 */
function avatarInitial(row: UserRow): string {
  const name = (row.nickname ?? '').trim()
  return name === '' ? '?' : name.slice(0, 1).toUpperCase()
}

/**
 * 注册年限：纯前端按行上的 registeredAt 算（事实在本行，不编造）；
 * 不满一年按月数显示。注册时间缺发就如实显示「未下发」。
 */
function registeredYears(row: UserRow): string {
  if (!row.registeredAt) return t('admin.v2.common.notIssued')
  const registered = Date.parse(row.registeredAt)
  if (!Number.isFinite(registered)) return '—'
  const months = Math.max(0, (Date.now() - registered) / (30.44 * 86400_000))
  if (months < 12) return t('admin.v2.users.registeredMonths', { n: Math.floor(months) })
  return t('admin.v2.users.registeredYears', { n: Math.floor(months / 12) })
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
  const statePart = receipt.state === 'PENDING_APPROVAL' ? t('admin.v2.users.pendingSecondApproval') : t('admin.v2.users.acceptedWithState', { state: actionReceiptStateText(receipt.state) })
  return `${statePart}；${auditPart}`
}

// ---------- 禁言 / 拉黑（2026-10-17 起接真，2026-10-30 注释校正） ----------
// 四个动作已由契约 AdminUserActionRequest 承载并落审计；每次提交可带 OTP（MFA 高风险动作闸）。

type SanctionKind = 'MUTE' | 'UNMUTE' | 'BLACKLIST' | 'UNBLACKLIST'

const sanctionVisible = ref(false)
const sanctionTarget = ref<UserRow | null>(null)
const sanctionKind = ref<SanctionKind>('MUTE')
const sanctionDurationMinutes = ref(60)
const sanctionReason = ref('')
const sanctionOtpCode = ref('')

const SANCTION_LABEL: Record<SanctionKind, string> = {
  MUTE: t('admin.v2.users.actionMute'),
  UNMUTE: t('admin.v2.users.actionUnmute'),
  BLACKLIST: t('admin.v2.users.actionBlacklist'),
  UNBLACKLIST: t('admin.v2.users.actionUnblacklist'),
}

const sanctionDialogTitle = computed(() => SANCTION_LABEL[sanctionKind.value] ?? '')

function openSanction(row: UserRow, kind: SanctionKind): void {
  if (row.status === 'DELETED') {
    ElMessage.warning(t('admin.v2.users.closedNoActions'))
    return
  }
  if (isSelf(row)) {
    ElMessage.warning(SELF_NOTICE)
    return
  }
  sanctionTarget.value = row
  sanctionKind.value = kind
  sanctionReason.value = ''
  sanctionOtpCode.value = ''
  sanctionDurationMinutes.value = kind === 'BLACKLIST' ? 0 : 60
  sanctionVisible.value = true
}

// ---------- V112 成长画像只读弹窗：积分/等级/好评率/近期签到 ----------

const growthVisible = ref(false)
const growthTarget = ref<UserRow | null>(null)
const growthData = ref<Schemas['AdminUserGrowth'] | null>(null)
const growthLoading = ref(false)
const growthError = ref('')

/** 好评率来自用户域聚合（V115）：AdminUserGrowth 本身只有积分/等级/签到三格。 */
const growthRating = ref<Schemas['UserRating'] | null>(null)
const growthRatingText = computed(() => {
  if (!growthData.value) return '—'
  const rating = growthRating.value
  // 取不到就如实显示"未下发"，不能把"没有这格数据"说成"该用户没有好评"。
  if (!rating) return '—'
  if (rating.totalCount <= 0) return t('admin.v2.growth.noRating')
  return t('admin.v2.growth.ratingValue', { rate: Math.round(rating.rate * 100), n: rating.totalCount })
})

async function openGrowth(row: UserRow): Promise<void> {
  growthTarget.value = row
  growthData.value = null
  growthRating.value = null
  growthError.value = ''
  growthVisible.value = true
  growthLoading.value = true
  try {
    const [growth, rating] = await Promise.all([
      getAdminUserGrowth(row.userId),
      getUserRating(row.userId).catch(() => null),
    ])
    growthData.value = growth
    growthRating.value = rating
  } catch (cause) {
    growthError.value = describeActionFailure(cause)
  } finally {
    growthLoading.value = false
  }
}

async function confirmSanction(): Promise<void> {
  const target = sanctionTarget.value
  if (!target || list.phase.value === 'submitting') return

  const text = sanctionReason.value.trim()
  if (text.length < 2) {
    ElMessage.warning(t('admin.v2.users.reasonTooShort'))
    return
  }
  if (text.length > 500) {
    ElMessage.warning(t('admin.v2.users.reasonTooLong'))
    return
  }

  const otpCodeValue = sanctionOtpCode.value.trim()
  const body = { reason: text, ...(otpCodeValue !== '' ? { otpCode: otpCodeValue } : {}) }
  // 四条动作都已接真端点（禁止在客户端假装成功）：失败按服务端错误码如实提示。
  const call = sanctionKind.value === 'MUTE'
    ? () => muteUser(target.userId, { durationMinutes: sanctionDurationMinutes.value, ...body })
    : sanctionKind.value === 'UNMUTE'
      ? () => unmuteUser(target.userId, body)
      : sanctionKind.value === 'BLACKLIST'
        ? () => blacklistUser(target.userId, { durationMinutes: sanctionDurationMinutes.value, ...body })
        : () => unblacklistUser(target.userId, body)

  const result = await list.runAction(call)
  if (!result.ok) {
    ElMessage.warning(describeActionFailure(result.cause))
    return
  }
  sanctionVisible.value = false
  sanctionTarget.value = null
  ElMessage.success(receiptText(result.value))
  await list.reload()
  // 处置成功后刷新档案详情，让禁言/拉黑横幅立刻反映最新状态。
  if (detailUserId.value !== '') await loadUserDetail(detailUserId.value)
}

// ---------- 管理员手动认证（线下窗口核验） ----------

const verifyVisible = ref(false)
const verifyTarget = ref<UserRow | null>(null)
const verifyStudentNumber = ref('')
const verifyReason = ref('')
const verifyOtpCode = ref('')
/** 认证有效期（YYYY-MM-DD，可选）：留空走学校默认有效期；填写也只允许缩短。 */
const verifyExpiresAt = ref('')
const verifySubmitting = ref(false)
/** 入口显隐：只有校级/平台管理员能手动认证（服务端同一谓词 schoolAdministrator()），
 *  权限未知时保持 false——不给一个点了必然 403 的按钮。 */
const canGrantVerification = ref(false)

function openGrantVerify(row: UserRow): void {
  verifyTarget.value = row
  verifyStudentNumber.value = ''
  verifyReason.value = ''
  verifyOtpCode.value = ''
  verifyExpiresAt.value = ''
  verifyVisible.value = true
}

async function confirmGrantVerify(): Promise<void> {
  const target = verifyTarget.value
  if (!target || verifySubmitting.value) return
  const studentNumber = verifyStudentNumber.value.trim()
  if (studentNumber.length < 4) {
    ElMessage.warning(t('admin.v2.users.studentNumberTooShort'))
    return
  }
  const reason = verifyReason.value.trim()
  if (reason.length < 2) {
    ElMessage.warning(t('admin.v2.users.reasonTooShort'))
    return
  }
  if (reason.length > 512) {
    ElMessage.warning(t('admin.v2.users.reasonTooLong'))
    return
  }
  verifySubmitting.value = true
  try {
    const otp = verifyOtpCode.value.trim()
    const expiresAt = verifyExpiresAt.value
    await grantAdminUserVerification(target.userId,
      { studentNumber, reason, ...(otp !== '' ? { otpCode: otp } : {}),
        ...(expiresAt !== '' ? { expiresAt } : {}) })
    verifyVisible.value = false
    verifyTarget.value = null
    ElMessage.success(t('admin.v2.users.grantVerifyDone'))
    await list.reload()
    if (detailUserId.value !== '') await loadUserDetail(detailUserId.value)
  } catch (cause) {
    // 409 = 已有生效记录或学号被占；403 = 角色/MFA 不足。都按服务端原文提示，不吞成"成功"。
    ElMessage.warning(describeActionFailure(cause))
  } finally {
    verifySubmitting.value = false
  }
}

// ---------- 用户档案抽屉（V69）：承接内容审核台的作者深链 ----------

const detailVisible = ref(false)
/** 档案锚定的 userId：行存在时行是首选事实源，行不存在的深链由 GET /admin/users/{id} 兜底。 */
const detailUserId = ref('')
/**
 * 档案行。两个事实源、一条优先级：
 * 1. 当前已加载的用户列表行（字段最全：手机号/内容数/角色）；
 * 2. 深链进来、列表里没有这一行时，用服务端 {@code GET /admin/users/{id}} 的档案详情合成
 *    一行（昵称/角色/认证状态/注册时间/账号状态）。此前这里只认列表行，从内容审核台
 *    作者链接进来几乎必然落到"档案未加载"——那等于把深链做成了死链。
 * 合成行没有手机号与内容数：那是列表投影独有的字段，界面如实显示"—"，不编造。
 */
const detailUser = computed<UserRow | null>(() => {
  const id = detailUserId.value
  if (id === '') return null
  const row = list.loaded.value.find((user) => user.userId === id)
  const d = userDetail.value
  if (row) {
    return {
      ...row,
      role: (d?.role as UserRow['role'] | undefined) ?? row.role,
      verification: (d?.verification as UserRow['verification'] | undefined) ?? row.verification,
    }
  }
  if (!d) return null
  return {
    userId: d.userId,
    tenantId: d.tenantId,
    nickname: d.displayName,
    role: (d.role ?? 'STUDENT') as UserRow['role'],
    verification: (d.verification ?? 'UNVERIFIED') as UserRow['verification'],
    status: d.banned ? 'DISABLED' : 'ACTIVE',
    registeredAt: d.registeredAt,
    lastActiveAt: d.lastActiveAt ?? undefined,
  } as UserRow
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

/** 帖子列表的过期响应闸（与 useCursorList 的 generation 同思路）：抽屉可快速连续切换目标，
 *  先发出的慢响应若在目标切换后落地，不得覆盖新目标的帖子/错误态。 */
let postsSeq = 0

async function loadAuthorPosts(userId: string): Promise<void> {
  const seq = ++postsSeq
  postsLoading.value = true
  postsError.value = ''
  authorPosts.value = []
  try {
    const page = await listAdminContents({ authorId: userId, limit: 20 })
    if (seq !== postsSeq) return // 过期响应：目标已切换，丢弃
    authorPosts.value = page.items
  } catch (cause) {
    if (seq !== postsSeq) return
    // 非法 userId 服务端 400；档案抽屉不因此关掉，错误就地呈现
    postsError.value = describeActionFailure(cause)
  } finally {
    if (seq === postsSeq) postsLoading.value = false
  }
}

// ---------- 用户档案详情（GET /admin/users/{id}） ----------
// 抽屉打开时拉取：封禁/禁言横幅的事实源。拉取失败不阻断抽屉，横幅不渲染（不编造禁言事实）。

const userDetail = ref<AdminUserDetailView | null>(null)
/** 档案详情读取中：区分"还没读回来"与"读回来也没有这个人"，避免深链一开就闪一屏"未找到"。 */
const detailLoading = ref(false)
/** 详情的过期响应闸（与 useCursorList 的 generation 同思路）：目标切换后迟到的旧档案响应不得覆盖。 */
let detailSeq = 0

async function loadUserDetail(userId: string): Promise<void> {
  const seq = ++detailSeq
  detailLoading.value = true
  try {
    const detail = await getAdminUserDetail(userId, { skipCache: true })
    if (seq !== detailSeq) return // 过期响应：档案已切到别的用户，丢弃
    userDetail.value = detail
  } catch {
    if (seq !== detailSeq) return
    userDetail.value = null
  } finally {
    if (detailUserId.value === userId) detailLoading.value = false
  }
}

// ---------- 行为时间线 tab（GET /admin/users/{id}/timeline） ----------
// 「论坛行为」tab 的帖子部分走 listAdminContents(authorId) 的富视图（上面既有逻辑）；
// 跑腿 / 二手 tab 切到时拉 listUserTimeline(type)。后端时间线无"评论"类型，故不再渲染评论子段。

const activeTimelineTab = ref('forum')

const errandRows = ref<AdminTimelineItem[]>([])
const errandLoading = ref(false)
const errandError = ref('')

const secondhandRows = ref<AdminTimelineItem[]>([])
const secondhandLoading = ref(false)
const secondhandError = ref('')

const commentsRows = ref<AdminTimelineItem[]>([])
const commentsLoading = ref(false)
const commentsError = ref('')

const reportsRows = ref<AdminTimelineItem[]>([])
const reportsLoading = ref(false)
const reportsError = ref('')

const pointsRows = ref<AdminTimelineItem[]>([])
const pointsLoading = ref(false)
const pointsError = ref('')

/** el-table 插槽行收窄为时间线条目。 */
function asTimeline(row: unknown): AdminTimelineItem {
  return row as AdminTimelineItem
}

/** 金额字段后端是分（整数）+ 币种；缺失显示 —。 */
function amountText(minor: number | null | undefined, currency: string | null | undefined): string {
  if (typeof minor !== 'number') return '—'
  return formatMoneyMinor(minor, currency ?? undefined)
}

function errandRoleText(role: string | undefined): string {
  if (role === 'PUBLISHER') return t('admin.v2.users.errandRolePublisher')
  if (role === 'RIDER') return t('admin.v2.users.errandRoleRider')
  return role || '—'
}

/** 举报状态中文映射：举报裁决队列同值域。 */
const REPORT_STATE_KEY: Record<string, string> = {
  PENDING: 'reportStatePending',
  FOLDED: 'reportStateFolded',
  OPEN: 'reportStateOpen',
  UPHELD: 'reportStateUpheld',
  REJECTED: 'reportStateRejected',
}

/** 举报目标类型中文映射（ReactionTargetType）。 */
const REPORT_TARGET_KEY: Record<string, string> = {
  COMMENT: 'reportTargetComment',
  CONTENT: 'reportTargetContent',
  MEDIA: 'reportTargetMedia',
}

function reportStateText(state: string | undefined): string {
  if (!state) return '—'
  const key = REPORT_STATE_KEY[state]
  return key ? t(`admin.v2.users.${key}`) : state
}

function reportTargetText(target: string | undefined): string {
  if (!target) return '—'
  const key = REPORT_TARGET_KEY[target]
  return key ? t(`admin.v2.users.${key}`) : target
}

/** 积分流水行摘要格式 "+5 POST"：拆出分值与事由两列。 */
function pointsDeltaText(excerpt: string | undefined): string {
  if (!excerpt) return '—'
  const spaceAt = excerpt.indexOf(' ')
  return spaceAt > 0 ? excerpt.slice(0, spaceAt) : excerpt
}

function pointsReasonText(excerpt: string | undefined): string {
  if (!excerpt) return '—'
  const spaceAt = excerpt.indexOf(' ')
  return spaceAt > 0 ? excerpt.slice(spaceAt + 1) : '—'
}

function secondhandRoleText(role: string | undefined): string {
  if (role === 'SELLER') return t('admin.v2.users.secondhandRoleSeller')
  if (role === 'BUYER') return t('admin.v2.users.secondhandRoleBuyer')
  return role || '—'
}

/** 跑腿订单状态中文映射（2026-10-24）：此前英文枚举直出，时间线表格里一列大写英文。 */
const ERRAND_STATE_KEY: Record<string, string> = {
  UNPAID: 'stateUnpaid',
  PAID: 'statePaid',
  ACCEPTED: 'stateAccepted',
  PICKED_UP: 'statePickedUp',
  DELIVERED_AWAITING_CONFIRMATION: 'stateDeliveredAwaiting',
  COMPLETED_MANUAL: 'stateCompletedManual',
  COMPLETED_AUTO: 'stateCompletedAuto',
  COMPLETED_ADMIN: 'stateCompletedAdmin',
  CANCELLED: 'stateCancelled',
  DISPUTED: 'stateDisputed',
  POST_COMPLETION_DISPUTE: 'statePostCompletionDispute',
}

const SECONDHAND_STATE_KEY: Record<string, string> = {
  DRAFT: 'shStateDraft',
  REVIEWING: 'shStateReviewing',
  ON_SALE: 'shStateOnSale',
  LOCKED: 'shStateLocked',
  SOLD: 'shStateSold',
  REMOVED: 'shStateRemoved',
  REJECTED: 'shStateRejected',
}

function timelineStateText(domain: 'errand' | 'secondhand', state: string | undefined): string {
  if (!state) return '—'
  const key = domain === 'errand' ? ERRAND_STATE_KEY[state] : SECONDHAND_STATE_KEY[state]
  return key ? t(`admin.v2.users.${key}`) : state
}

async function loadTimelineTab(tab: string, userId: string): Promise<void> {
  if (tab === 'errand') {
    errandLoading.value = true
    errandError.value = ''
    errandRows.value = []
    try {
      const page = await listUserTimeline(userId, 'errand', { limit: 20 })
      errandRows.value = page.items ?? []
    } catch (cause) {
      errandError.value = describeActionFailure(cause)
    } finally {
      errandLoading.value = false
    }
  } else if (tab === 'secondhand') {
    secondhandLoading.value = true
    secondhandError.value = ''
    secondhandRows.value = []
    try {
      const page = await listUserTimeline(userId, 'secondhand', { limit: 20 })
      secondhandRows.value = page.items ?? []
    } catch (cause) {
      secondhandError.value = describeActionFailure(cause)
    } finally {
      secondhandLoading.value = false
    }
  } else if (tab === 'comments') {
    commentsLoading.value = true
    commentsError.value = ''
    commentsRows.value = []
    try {
      const page = await listUserTimeline(userId, 'comments', { limit: 20 })
      commentsRows.value = page.items ?? []
    } catch (cause) {
      commentsError.value = describeActionFailure(cause)
    } finally {
      commentsLoading.value = false
    }
  } else if (tab === 'reports') {
    reportsLoading.value = true
    reportsError.value = ''
    reportsRows.value = []
    try {
      const page = await listUserTimeline(userId, 'reports', { limit: 20 })
      reportsRows.value = page.items ?? []
    } catch (cause) {
      reportsError.value = describeActionFailure(cause)
    } finally {
      reportsLoading.value = false
    }
  } else if (tab === 'points') {
    pointsLoading.value = true
    pointsError.value = ''
    pointsRows.value = []
    try {
      const page = await listUserTimeline(userId, 'points', { limit: 20 })
      pointsRows.value = page.items ?? []
    } catch (cause) {
      pointsError.value = describeActionFailure(cause)
    } finally {
      pointsLoading.value = false
    }
  }
}

function onTimelineTabChange(name: string | number): void {
  const tab = String(name)
  activeTimelineTab.value = tab
  if (detailUserId.value !== '') void loadTimelineTab(tab, detailUserId.value)
}

// ── 私信正文只从具体举报案件读取 ─────────────────────────────
const canViewDm = ref(false)

// ── 追责链路深链（2026-10-24）────────────────────────────────

function goAuditLogs(user: UserRow): void {
  void router.push({ path: '/v2/audit-logs', query: { actorId: user.userId } })
}

function goLoginLogs(): void {
  // 登录日志的检索键是脱敏后的登录名（不是账号 ID），深链只送人到页内，检索由管理员完成。
  void router.push('/v2/security/login-logs')
}

/** 打开档案：列表里有没有这一行都要开（帖子检索不依赖本地行），找不到时抽屉里如实提示。 */
function openDetail(userId: string): void {
  detailUserId.value = userId
  detailVisible.value = true
  postBodyVisible.value = false
  postBody.value = null
  userDetail.value = null
  detailLoading.value = false
  // 每次开档案都回到「论坛行为」tab 并清空其它 tab 的加载状态，
  // 避免上一个用户的跑腿/二手结果残留到下一个档案里。
  activeTimelineTab.value = 'forum'
  errandRows.value = []; errandError.value = ''
  secondhandRows.value = []; secondhandError.value = ''
  if (!isUuidV7(userId)) {
    // 契约注明非法 UUIDv7 直接 400：形状不对就不发请求，把话说明白
    postsError.value = t('admin.v2.users.badUserIdSkipped')
    authorPosts.value = []
    postsLoading.value = false
    return
  }
  void loadAuthorPosts(userId)
  void loadUserDetail(userId)
}

/** 内容审核台/举报台深链入口：route.query.userId 在手即开档案。 */
function deepLinkUserId(): string {
  const raw = route.query.userId
  const value = Array.isArray(raw) ? raw[0] : raw
  return typeof value === 'string' ? value.trim() : ''
}

// keep-alive（2026-10-24）下本页实例被缓存，onMounted 只在首挂执行一次；
// 审核台的作者链接第二次跳回来不会重跑挂载钩子——深链改由路由 watcher 承接，
// 否则"点第二个作者"会停留在上一个作者的档案上。
watch(() => route.query.userId, () => {
  const userId = deepLinkUserId()
  if (userId !== '') openDetail(userId)
})

// ---------- 档案内的正文查看：与内容审核台同一详情端点 ----------

const postBodyVisible = ref(false)
const postBodyLoading = ref(false)
const postBodyError = ref('')
const postBody = ref<AdminContentDetail | null>(null)

async function loadContentBody(contentId: string): Promise<void> {
  postBodyVisible.value = true
  postBodyLoading.value = true
  postBodyError.value = ''
  postBody.value = null
  try {
    postBody.value = await getAdminContent(contentId, { skipCache: true })
  } catch (cause) {
    postBodyError.value = describeActionFailure(cause)
  } finally {
    postBodyLoading.value = false
  }
}

async function openPostBody(row: ContentRow): Promise<void> {
  await loadContentBody(row.contentId)
  void loadPostComments(row.contentId)
}

/** 评论/举报时间线行 → 原帖正文：refId 是评论所属内容号（举报行是 CONTENT 目标号）。 */
async function openTimelineContent(row: AdminTimelineItem): Promise<void> {
  const contentId = row.refId
  if (!contentId || !isUuidV7(contentId)) return
  await loadContentBody(contentId)
  void loadPostComments(contentId)
}

// ---------- 档案内帖子处置（2026-11-28）：动作集与内容审核台同一张状态表 ----------

type PostAction = Schemas['AdminContentModerationRequest']['action']

/** 状态 → 可执行动作：与内容审核台 ACTION_BY_STATE 同口径（服务端仍是终审）。 */
const POST_ACTION_BY_STATE: Record<string, readonly PostAction[]> = {
  DRAFT: [],
  UNDER_REVIEW: ['APPROVE', 'REJECT', 'DELETE'],
  PUBLISHED: ['DELETE', 'FOLD', 'UNFOLD', 'TOP', 'UNTOP'],
  HIDDEN: ['RESTORE'],
  DELETED: [],
  ARCHIVED: [],
}

const POST_ACTION_LABEL_KEY: Record<PostAction, string> = {
  APPROVE: 'admin.v2.contentReview.approve',
  REJECT: 'admin.v2.contentReview.reject',
  FOLD: 'admin.v2.contentReview.action.fold',
  UNFOLD: 'admin.v2.contentReview.action.unfold',
  TOP: 'admin.v2.contentReview.action.top',
  UNTOP: 'admin.v2.contentReview.action.untop',
  FEATURED: 'admin.v2.contentReview.action.featured',
  UNFEATURED: 'admin.v2.contentReview.action.unfeatured',
  DELETE: 'admin.v2.contentReview.action.delete',
  RESTORE: 'admin.v2.contentReview.action.restore',
}

function postActionLabel(action: PostAction): string {
  return t(POST_ACTION_LABEL_KEY[action])
}

function postActionButtonType(action: PostAction): 'primary' | 'success' | 'warning' | 'danger' | 'info' {
  if (action === 'APPROVE' || action === 'RESTORE') return 'success'
  if (action === 'REJECT' || action === 'UNFOLD' || action === 'UNTOP') return 'warning'
  if (action === 'DELETE') return 'danger'
  return 'primary'
}

const postModerationActions = computed<readonly PostAction[]>(() => {
  const detail = postBody.value
  if (!detail) return []
  const stateful = POST_ACTION_BY_STATE[detail.moderationState] ?? []
  if (detail.moderationState !== 'PUBLISHED') return stateful
  // 已发布：删除 + 按标志位二选一的折叠/置顶（与内容审核台 actionsFor 同口径）
  return ['DELETE', detail.collapsed ? 'UNFOLD' : 'FOLD', detail.pinned ? 'UNTOP' : 'TOP']
})

const postActionVisible = ref(false)
const postActionRow = ref<{ contentId: string; state: string } | null>(null)
const postActionAction = ref<PostAction>('DELETE')
const postActionReason = ref('')
const postActionNotifyAuthor = ref(true)
const postModerating = ref(false)
const postActionIsReview = computed(() => postActionAction.value === 'APPROVE' || postActionAction.value === 'REJECT')
const postActionTitle = computed(() => postActionLabel(postActionAction.value))
/** 焦点归还：处置弹窗从档案抽屉里的动作按钮打开，关掉后焦点回到那颗按钮。 */
const postActionFocus = useDialogFocusReturn()

function openPostAction(action: PostAction): void {
  const detail = postBody.value
  if (!detail) return
  postActionFocus.remember()
  postActionRow.value = { contentId: detail.id, state: detail.moderationState }
  postActionAction.value = action
  postActionReason.value = ''
  postActionNotifyAuthor.value = true
  postActionVisible.value = true
}

async function confirmPostAction(): Promise<void> {
  const target = postActionRow.value
  const action = postActionAction.value
  if (!target || postModerating.value) return
  const text = postActionReason.value.trim()
  if (text.length < 2) {
    ElMessage.warning(t('admin.v2.contentReview.reasonTooShort'))
    return
  }
  if (text.length > 500) {
    ElMessage.warning(t('admin.v2.contentReview.reasonTooLong'))
    return
  }
  postModerating.value = true
  try {
    const receipt = await moderateContent({
      contentId: target.contentId,
      action,
      reason: text,
      notifyAuthor: postActionIsReview.value ? postActionNotifyAuthor.value : true,
    })
    postActionVisible.value = false
    ElMessage.success(actionReceiptStateText(receipt.state))
    // 处置成功：重读详情（状态/标志位变了 → 动作集随之变），时间线的帖子列表也刷新。
    await loadContentBody(target.contentId)
    void loadPostComments(target.contentId)
    if (detailUserId.value) void loadAuthorPosts(detailUserId.value)
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  } finally {
    postModerating.value = false
  }
}

// ---------- 档案内帖子的治理评论区（2026-11-28）：与内容审核台同一 adminThread 端点 ----------

const postComments = ref<AdminCommentRow[]>([])
const postCommentsLoading = ref(false)
const postCommentsError = ref('')
const postCommentsHasMore = ref(false)
const postCommentsNextCursor = ref('')
const deletingPostCommentId = ref('')
let postCommentsRequestSeq = 0

async function loadPostComments(contentId: string, cursor?: string): Promise<void> {
  const seq = ++postCommentsRequestSeq
  postCommentsLoading.value = true
  if (cursor === undefined) postCommentsError.value = ''
  try {
    const page = await listAdminContentComments(contentId,
      { ...(cursor ? { cursor } : {}), limit: 20 }, { skipCache: true })
    if (seq !== postCommentsRequestSeq) return
    postComments.value = cursor ? [...postComments.value, ...page.items] : page.items
    postCommentsHasMore.value = page.hasMore
    postCommentsNextCursor.value = page.nextCursor ?? ''
  } catch (cause) {
    if (seq !== postCommentsRequestSeq) return
    postCommentsError.value = describeActionFailure(cause)
  } finally {
    if (seq === postCommentsRequestSeq) postCommentsLoading.value = false
  }
}

function loadMorePostComments(): void {
  const contentId = postBody.value?.id
  if (!contentId || !postCommentsHasMore.value) return
  void loadPostComments(contentId, postCommentsNextCursor.value)
}

async function onDeletePostComment(row: AdminCommentRow): Promise<void> {
  if (deletingPostCommentId.value) return
  let trimmed: string
  try {
    const result = await ElMessageBox.prompt(
      t('admin.v2.contentReview.commentDeleteReason'),
      t('admin.v2.contentReview.commentDelete'),
      {
        confirmButtonText: t('admin.v2.common.confirm'),
        cancelButtonText: t('admin.v2.common.cancel'),
        inputPattern: /^[\s\S]{2,500}$/,
        inputErrorMessage: t('admin.v2.contentReview.commentDeleteReasonBounds'),
      },
    )
    trimmed = String(result.value ?? '').trim()
  } catch {
    return
  }
  deletingPostCommentId.value = row.commentId
  try {
    await adminDeleteComment(row.commentId, trimmed)
    row.status = 'DELETED'
    row.body = t('admin.v2.contentReview.commentBodyDeleted')
    ElMessage.success(t('admin.v2.contentReview.commentDeleteDone'))
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  } finally {
    deletingPostCommentId.value = ''
  }
}

const COMMENT_STATE_KEY: Record<string, string> = {
  VISIBLE: 'commentStateVisible',
  DELETED: 'commentStateDeleted',
  HIDDEN_BY_REPORT: 'commentStateHidden',
}

function commentStateText(status: string): string {
  const key = COMMENT_STATE_KEY[status]
  return key ? t(`admin.v2.contentReview.${key}`) : status
}

function commentStateTag(status: string): TagType {
  if (status === 'VISIBLE') return 'success'
  if (status === 'HIDDEN_BY_REPORT') return 'warning'
  return 'info'
}

/** 匿名 persona 展示与内容审核台同一张表（shared/anonymous-display）。 */
function anonAvatarOf(author: AnonAuthorLike | null | undefined): string | null {
  return anonymousAvatarSrc(author?.anonymousAvatar)
}

/** 评论区点作者 → 原地切换档案（抽屉重开为那个人），治理动线"从楼层点人"不断链。 */
function goCommentAuthor(authorId: string): void {
  if (!authorId) return
  postBodyVisible.value = false
  openDetail(authorId)
}

// ---------- 档案内的订单/任务详情 ----------

const timelineDetailVisible = ref(false)
const timelineDetailLoading = ref(false)
const timelineDetailError = ref('')
const timelineDetailTitle = ref('')
const timelineDetailFacts = ref<Array<{ label: string; value: string }>>([])
const timelineDetailMoves = ref<Array<{ at: string; text: string }>>([])

function resetTimelineDetail(): void {
  timelineDetailFacts.value = []
  timelineDetailMoves.value = []
  timelineDetailError.value = ''
}

function fact(label: string, value: string | undefined | null): { label: string; value: string } | null {
  return value === undefined || value === null || value === '' ? null : { label, value }
}

/** 二手买家订单：事实来自 GET /admin/orders/{id}（订单工作台同一投影）。 */
async function openSecondhandOrderDetail(row: AdminTimelineItem): Promise<void> {
  if (!isUuidV7(row.id)) return
  timelineDetailVisible.value = true
  timelineDetailLoading.value = true
  timelineDetailTitle.value = t('admin.v2.users.timelineSecondhandOrderTitle')
  resetTimelineDetail()
  try {
    const detail = await getAdminOrderDetail(row.id, { skipCache: true })
    const facts = [
      fact(t('admin.v2.users.timelineOrderNo'), detail.orderNo),
      fact(t('admin.v2.users.timelineListingTitle'), detail.listingTitle),
      fact(t('admin.v2.common.colState'), orderStateText(detail.orderState)),
      fact(t('admin.v2.users.timelinePaymentState'), detail.paymentState),
      fact(t('admin.v2.users.timelineEscrowState'), detail.escrowState),
      fact(t('admin.v2.users.timelineSettlementState'), detail.settlementState),
      fact(t('admin.v2.users.timelinePrice'), formatMoneyMinor(detail.priceMinor, detail.currency)),
      fact(t('admin.v2.users.timelinePaid'), formatMoneyMinor(detail.paidMinor, detail.currency)),
      fact(t('admin.v2.users.timelineRefunded'), formatMoneyMinor(detail.refundedMinor, detail.currency)),
      fact(t('admin.v2.users.timelineBuyer'), detail.buyerId),
      fact(t('admin.v2.users.timelineSeller'), detail.sellerId),
      fact(t('admin.v2.common.colCreatedAt'), formatRfc3339(detail.createdAt)),
      fact(t('admin.v2.users.timelinePaidAt'), formatRfc3339(detail.paidAt)),
      fact(t('admin.v2.users.timelineShippedAt'), formatRfc3339(detail.shippedAt)),
      fact(t('admin.v2.users.timelineReceivedAt'), formatRfc3339(detail.receivedAt)),
      fact(t('admin.v2.users.timelineCompletedAt'), formatRfc3339(detail.completedAt)),
    ].filter((item): item is { label: string; value: string } => item !== null)
    timelineDetailFacts.value = facts
    timelineDetailMoves.value = (detail.timeline ?? []).map((move) => ({
      at: move.movedAt,
      text: `${move.action} · ${move.orderStateFrom} → ${move.orderStateTo}`,
    }))
  } catch (cause) {
    timelineDetailError.value = describeActionFailure(cause)
  } finally {
    timelineDetailLoading.value = false
  }
}

/** 跑腿任务：事实来自 GET /admin/errand/orders/{id}（处置详情，含证据/争议/轨迹）。 */
async function openErrandDetail(row: AdminTimelineItem): Promise<void> {
  if (!isUuidV7(row.id)) return
  timelineDetailVisible.value = true
  timelineDetailLoading.value = true
  timelineDetailTitle.value = t('admin.v2.users.timelineErrandOrderTitle')
  resetTimelineDetail()
  try {
    const detail: AdminErrandOrderDetail = await getAdminErrandOrder(row.id, { skipCache: true })
    const facts = [
      fact(t('admin.v2.users.timelineOrderNo'), detail.orderNo),
      fact(t('admin.v2.users.timelineDesc'), detail.itemDescription),
      fact(t('admin.v2.users.timelineItemType'), detail.itemType),
      fact(t('admin.v2.users.timelinePickup'), detail.pickupPoint),
      fact(t('admin.v2.users.timelineDeliverTo'), detail.deliverToPoint),
      fact(t('admin.v2.common.colState'), timelineStateText('errand', detail.state)),
      fact(t('admin.v2.users.timelineFee'), formatMoneyMinor(detail.rewardAmountMinor, detail.currency)),
      fact(t('admin.v2.users.timelinePublisher'), detail.publisherId),
      fact(t('admin.v2.users.timelineRider'), detail.riderId),
      fact(t('admin.v2.users.timelineDispute'), detail.dispute.status
        + (detail.dispute.category ? ` · ${detail.dispute.category}` : '')),
      fact(t('admin.v2.users.timelineDisputeDetail'), detail.dispute.description),
      fact(t('admin.v2.users.timelineLocation'), detail.location && (detail.location.status
        + (detail.location.anomalyReason ? ` · ${detail.location.anomalyReason}` : ''))),
      fact(t('admin.v2.users.timelineEvidence'), detail.evidence && String(detail.evidence.length)),
      fact(t('admin.v2.common.colCreatedAt'), formatRfc3339(detail.createdAt)),
      fact(t('admin.v2.users.timelineDeliveredAt'), formatRfc3339(detail.deliveredAt)),
      fact(t('admin.v2.users.timelineCompletedAt'), formatRfc3339(detail.completedAt)),
    ].filter((item): item is { label: string; value: string } => item !== null)
    timelineDetailFacts.value = facts
  } catch (cause) {
    timelineDetailError.value = describeActionFailure(cause)
  } finally {
    timelineDetailLoading.value = false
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
/** 指派入口显隐：默认 false（最小权限），仅在 /auth/me 与权限加载成功且持有 roles.assign 时才放开；
 *  拉取失败保持 false——服务端拦截器兜底，未授权管理员连按钮都看不到，而不是看到一个必然 403 的按钮。 */
const canAssignRoles = ref(false)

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
    // 角色列是列表投影：不重拉会让管理员看到旧角色，误以为没生效而重复提交。
    await list.reload()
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
  rowCommand,
  securityDisabled,
  roleAssignVisible,
  roleAssignPick,
  assignableRoles,
  list,
  VERIFICATION_OPTIONS,
  keyword,
  verificationFilter,
  accountStatusFilter,
  registeredRange,
  ACCOUNT_STATUS_OPTIONS,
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
  canAssignRoles,
  verifyVisible,
  verifyTarget,
  verifyStudentNumber,
  verifyReason,
  verifyOtpCode,
  verifySubmitting,
  canGrantVerification,
  openGrantVerify,
  confirmGrantVerify,
  openTimelineContent,
  timelineDetailVisible,
  timelineDetailTitle,
  timelineDetailLoading,
  timelineDetailError,
  timelineDetailFacts,
  timelineDetailMoves,
  openSecondhandOrderDetail,
  openErrandDetail,
  detailVisible,
  detailUserId,
  detailUser,
  userDetail,
  loadUserDetail,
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
  asExt,
  avatarInitial,
  registeredYears,
  sanctionVisible,
  sanctionTarget,
  sanctionKind,
  sanctionDurationMinutes,
  sanctionReason,
  sanctionOtpCode,
  openSanction,
  confirmSanction,
  canViewDm,
  goAuditLogs,
  goLoginLogs,
  activeTimelineTab,
  onTimelineTabChange,
  errandRows,
  errandLoading,
  errandError,
  secondhandRows,
  secondhandLoading,
  secondhandError,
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
    // 手动认证是校级管理员的动作（服务端 schoolAdministrator()）；前台只做显隐，
    // 平台管理员在校外也能给本校账号认证（服务端按目标校 viewScope 判定）。
    canGrantVerification.value = user.role === 'SCHOOL_ADMIN' || user.role === 'PLATFORM_ADMIN'
    // V72：指派按钮按有效权限键显隐（持有 roles.assign 才可见；服务端拦截器兜底）。
    void reloadPermissions().then(() => {
      // fail-closed：/auth/permissions 拉取失败时 loaded=false，而 has() 对侧边栏是 fail-open
      // （宁多点一次 403 也不藏菜单）。这里是页面内的动作/页签闸，权限未确认前一律按 false，
      // 服务端始终是强制方。
      canAssignRoles.value = permissionsLoaded.value && hasPermission('roles.assign')
      // 私信治理 tab 同口径（users.dm-view；无权用户看不到入口，服务端拦截器兜底）。
      canViewDm.value = permissionsLoaded.value && hasPermission('users.dm-view')
    })
  }).catch(() => {
    selfId.value = ''
    canIssueRoles.value = false
    canAssignRoles.value = false
    canGrantVerification.value = false
  })
})
</script>

<style scoped>
.v2-users__bar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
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
.v2-users__range {
  width: 280px;
}
.v2-users__profile {
  display: flex;
  gap: 12px;
  align-items: center;
  margin-bottom: 12px;
}
.v2-users__profile-meta {
  flex: 1;
  min-width: 0;
}
.v2-users__profile-name {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 16px;
  font-weight: 600;
}
.v2-users__profile-sub {
  margin-top: 4px;
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-users__profile-desc {
  margin-bottom: 12px;
}
.v2-users__note {
  margin: 0 0 8px;
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-users__phase {
  padding: 48px 0;
  text-align: center;
  color: var(--feige-text-secondary);
}
.v2-users__phase--error {
  color: var(--feige-danger-text);
}
.v2-users__absent {
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-users__more {
  display: flex;
  justify-content: center;
  padding-top: 12px;
}
/* 行内操作：9 颗胶囊按钮原本横铺 430px、撑出两行，把表格挤到横向滚动。
   改成紧凑文字按钮（无底色、无边框），8 颗在 340px 内两行排完，行高回落。 */
.v2-users__row-actions {
  display: flex;
  flex-wrap: nowrap;
  align-items: center;
  gap: 0;
}
.v2-users__table :deep(.v2-users__actions-col .cell) {
  white-space: nowrap;
  padding: 6px 8px;
}
.v2-users__more-btn {
  font-weight: 500;
}
.v2-users__row-actions :deep(.el-button) {
  height: 24px;
  margin: 0;
  padding: 0 7px;
  font-size: 12px;
  font-weight: 500;
  border-color: transparent;
  background: transparent;
  /* 行内八颗按钮若全用主色，整列会变成"蓝色链接汤"；
     默认走次级字色，hover 才提亮到主色。 */
  color: var(--feige-text-secondary);
}
.v2-users__row-actions :deep(.el-button:hover:not(.is-disabled)) {
  background: var(--feige-primary);
  color: var(--feige-text-inverse);
  border-color: transparent;
}
.v2-users__row-actions :deep(.el-button--danger:not(.is-disabled)) {
  color: var(--feige-danger-text);
}
.v2-users__row-actions :deep(.el-button--danger:hover:not(.is-disabled)) {
  background: var(--feige-primary);
  color: var(--feige-text-inverse);
}
.v2-users__row-actions :deep(.el-button--success:not(.is-disabled)) {
  color: var(--feige-success-text);
}
.v2-users__row-actions :deep(.el-button--success:hover:not(.is-disabled)) {
  background: var(--feige-primary);
  color: var(--feige-text-inverse);
}
.v2-users__row-actions :deep(.el-button.is-disabled) {
  background: transparent;
  color: var(--feige-text-placeholder);
}
.v2-users__dialog-fact {
  margin: 0 0 12px;
  color: var(--feige-text-secondary);
  font-size: 13px;
}
.v2-users__dialog-note {
  margin: 8px 0 0;
  color: var(--feige-text-secondary);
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
.v2-users__dm-gate {
  display: flex;
  flex-direction: column;
  gap: 8px;
  max-width: 480px;
}
.v2-users__dm-messages {
  max-height: 60vh;
  overflow-y: auto;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.v2-users__dm-message {
  padding: 8px 12px;
  border-radius: 6px;
  background: var(--feige-surface-2);
}
.v2-users__dm-message--destroyed {
  background: var(--feige-surface-2);
  border: 1px dashed var(--feige-border-color-strong);
}
.v2-users__dm-message-meta {
  display: flex;
  gap: 8px;
  align-items: center;
  font-size: 12px;
  color: var(--feige-text-secondary);
}
.v2-users__dm-message-body {
  margin: 4px 0 0;
  white-space: pre-wrap;
  word-break: break-word;
  font-size: 13px;
  line-height: 1.6;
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
.v2-users__media-error {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 100%;
  height: 100%;
  padding: 8px;
  text-align: center;
  color: var(--el-text-color-secondary);
  font-size: 12px;
}
/* 档案内帖子处置条（2026-11-28）：动作随 moderationState 下发，条形排列贴在状态行下。 */
.v2-users__post-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin: 8px 0 4px;
}
/* 治理评论区：楼中楼缩进 + 匿名 persona 头像，口径与内容审核台一致。 */
.v2-users__post-comments {
  margin-top: 16px;
}
.v2-users__comments-head {
  display: flex;
  align-items: center;
  gap: 8px;
}
.v2-users__post-comment {
  padding: 8px 0;
  border-bottom: 1px solid var(--el-border-color-lighter);
}
.v2-users__post-comment--reply {
  margin-left: 24px;
  border-left: 2px solid var(--el-border-color-lighter);
  padding-left: 12px;
}
.v2-users__post-comment-meta {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  color: var(--el-text-color-secondary);
  font-size: 12px;
}
.v2-users__post-comment-author {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
.v2-users__post-comment-body {
  margin: 4px 0;
  white-space: pre-wrap;
  word-break: break-word;
  line-height: 1.6;
}
.v2-users__post-comment-actions {
  display: flex;
  gap: 8px;
}
.v2-users__anon-avatar {
  width: 18px;
  height: 18px;
  border-radius: 50%;
  vertical-align: -4px;
}
.v2-users__comments-more {
  margin-top: 8px;
  text-align: center;
}
</style>
