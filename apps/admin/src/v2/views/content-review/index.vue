<template>
  <div class="v2-content-review v2-content-review--wide">
    <el-card>
      <template #header>
        <div class="v2-content-review__bar">
          <span class="v2-content-review__title">{{ t('admin.v2.contentReview.title') }}</span>
          <el-button :disabled="list.busy.value" @click="list.reload()">{{ t('admin.v2.common.refresh') }}</el-button>
        </div>
        <!-- 状态筛选改按钮排（2026-11-28 运营反馈）：下拉框要两次点击才换一个状态，
             运营在待审/已删之间来回跳时按钮一击直达。state 是服务端参数，点击即查；
             reviewOnly 复选框退役——它与「待审核」语义完全重合（契约注：reviewOnly ≡ state=UNDER_REVIEW），
             两套入口等于两处口径。 -->
        <div class="v2-content-review__filters" data-test="state-filter-row">
          <el-radio-group v-model="stateFilter" size="small">
            <el-radio-button value="">{{ t('admin.v2.common.allStates') }}</el-radio-button>
            <el-radio-button v-for="value in CONTENT_STATE_DOMAIN" :key="value" :value="value"
                             :data-test="`state-${value}`">{{ contentStateText(value) }}</el-radio-button>
          </el-radio-group>
        </div>
        <!-- 2026-12-20 运营反馈：审核台需要按具体日期/关键词/置顶/类型/机审/作者筛选；
             这些维度全部由服务端下推 SQL（管理端不再只筛当前已加载的几行），翻页与改每页仍生效。 -->
        <div class="v2-content-review__filter-panel">
          <div class="v2-content-review__filters" data-test="date-filter-row">
            <span class="v2-content-review__filters-label">{{ t('admin.v2.contentReview.dateFilterLabel') }}</span>
            <el-radio-group v-model="datePreset" size="small" @change="onDatePresetChange">
              <el-radio-button value="all">{{ t('admin.v2.contentReview.dateAll') }}</el-radio-button>
              <el-radio-button value="today">{{ t('admin.v2.contentReview.dateToday') }}</el-radio-button>
              <el-radio-button value="yesterday">{{ t('admin.v2.contentReview.dateYesterday') }}</el-radio-button>
              <el-radio-button value="last7">{{ t('admin.v2.contentReview.dateLast7') }}</el-radio-button>
              <el-radio-button value="last30">{{ t('admin.v2.contentReview.dateLast30') }}</el-radio-button>
              <el-radio-button value="custom">{{ t('admin.v2.contentReview.dateCustom') }}</el-radio-button>
            </el-radio-group>
            <el-date-picker
              v-model="dateRange"
              class="v2-content-review__date-picker"
              type="daterange"
              size="small"
              value-format="YYYY-MM-DD"
              :start-placeholder="t('admin.v2.contentReview.dateStartPlaceholder')"
              :end-placeholder="t('admin.v2.contentReview.dateEndPlaceholder')"
              :clearable="true"
              @change="onDateRangeChange"
            />
          </div>
          <div class="v2-content-review__filters" data-test="keyword-filter-row">
            <span class="v2-content-review__filters-label">{{ t('admin.v2.contentReview.keywordFilterLabel') }}</span>
            <el-input
              v-model="keywordFilter"
              class="v2-content-review__keyword-input"
              size="small"
              maxlength="64"
              clearable
              :placeholder="t('admin.v2.contentReview.keywordFilterPlaceholder')"
              @keyup.enter="applyKeywordFilter"
            />
            <el-button size="small" :disabled="list.busy.value" @click="applyKeywordFilter">
              {{ t('admin.v2.common.confirm') }}
            </el-button>
            <el-button v-if="appliedKeywordFilter !== ''" size="small" link type="primary" @click="clearKeywordFilter">
              {{ t('admin.v2.common.clear') }}
            </el-button>
          </div>
          <div class="v2-content-review__filters" data-test="pinned-filter-row">
            <span class="v2-content-review__filters-label">{{ t('admin.v2.contentReview.allPinned') }}</span>
            <el-radio-group v-model="pinnedFilter" size="small">
              <el-radio-button value="">{{ t('admin.v2.common.all') }}</el-radio-button>
              <el-radio-button value="pinned">{{ t('admin.v2.contentReview.pinnedOnly') }}</el-radio-button>
              <el-radio-button value="unpinned">{{ t('admin.v2.contentReview.unpinnedOnly') }}</el-radio-button>
            </el-radio-group>
          </div>
          <div class="v2-content-review__filters" data-test="kind-filter-row">
            <span class="v2-content-review__filters-label">{{ t('admin.v2.contentReview.kindLabel') }}</span>
            <el-radio-group v-model="kindFilter" size="small">
              <el-radio-button value="">{{ t('admin.v2.common.all') }}</el-radio-button>
              <el-radio-button v-for="value in ADMIN_CONTENT_KIND_DOMAIN" :key="value" :value="value">
                {{ contentKindText(value) }}
              </el-radio-button>
            </el-radio-group>
          </div>
          <div class="v2-content-review__filters" data-test="machine-filter-row">
            <span class="v2-content-review__filters-label">{{ t('admin.v2.contentReview.machineLabel') }}</span>
            <el-radio-group v-model="machineFilter" size="small">
              <el-radio-button value="">{{ t('admin.v2.common.all') }}</el-radio-button>
              <el-radio-button value="RISKY">{{ t('admin.v2.contentReview.machineRisky') }}</el-radio-button>
              <el-radio-button value="ERROR">{{ t('admin.v2.contentReview.machineError') }}</el-radio-button>
              <el-radio-button value="PASS">{{ t('admin.v2.contentReview.machinePass') }}</el-radio-button>
              <el-radio-button value="NONE">{{ t('admin.v2.contentReview.machineNone') }}</el-radio-button>
            </el-radio-group>
          </div>
          <div class="v2-content-review__filters" data-test="author-filter-row">
            <span class="v2-content-review__filters-label">{{ t('admin.v2.contentReview.authorFilterLabel') }}</span>
            <el-input v-model="authorFilter" class="v2-content-review__author-input" size="small"
                      :placeholder="t('admin.v2.contentReview.authorFilterPlaceholder')" clearable
                      @keyup.enter="applyAuthorFilter" />
            <el-button size="small" :disabled="list.busy.value" @click="applyAuthorFilter">
              {{ t('admin.v2.common.confirm') }}
            </el-button>
            <el-button v-if="appliedAuthorFilter !== ''" size="small" link type="primary" @click="clearAuthorFilter">
              {{ t('admin.v2.common.clear') }}
            </el-button>
          </div>
          <div class="v2-content-review__filter-actions">
            <el-button v-if="hasActiveFilters" size="small" plain @click="resetAllFilters">
              {{ t('admin.v2.contentReview.resetFilters') }}
            </el-button>
          </div>
        </div>
      </template>

      <p class="v2-content-review__note">{{ t('admin.v2.contentReview.serverFilterNote') }}</p>
      <p class="v2-content-review__note">
        {{ t('admin.v2.contentReview.tenantNote') }}
      </p>

      <div v-if="list.phase.value === 'loading' && list.loaded.value.length === 0" class="v2-content-review__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="list.phase.value === 'error'" class="v2-content-review__phase v2-content-review__phase--error">
        <p>{{ list.errorText.value }}</p>
        <el-button @click="list.reload()">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <el-empty v-else-if="list.phase.value === 'empty'" :description="t('admin.v2.contentReview.empty')" />

      <template v-else>
        <!-- 批量处置工具栏（2026-10-17）：勾选后出现；2026-10 起直连 content/batch-action 端点。 -->
        <div v-if="selectedRows.length > 0" class="v2-content-review__batch-bar">
          <span class="v2-content-review__batch-count">{{ t('admin.v2.contentReview.selectedCount', { n: selectedRows.length }) }}</span>
          <el-button
            v-for="action in BATCH_ACTIONS"
            :key="action.action"
            size="small"
            :type="action.type"
            :disabled="list.busy.value"
            @click="openBatchDialog(action.action)"
          >{{ action.label }}</el-button>
        </div>
        <el-table :data="list.pagedRows.value" :fit="true" class="v2-content-review__table" @selection-change="onSelectionChange">
          <!-- 2026-11-13：15 列最小合计 1996 对 1082，1440 屏横滚近 900px，作者/机审/SLA/租户/时间全被推出视口。
               按「一条内容要看的四组事实」合并成 8 列：内容、状态、作者/租户、机审/SLA、可见/举报、送审/创建。
               合并只改排版不删事实：类型、短 ID、认证、举报数、创建时间仍在行内，完整值挂 title/tooltip。 -->
          <el-table-column type="selection" width="46" />
          <el-table-column :label="t('admin.v2.contentReview.colContent')" width="208">
            <template #default="{ row }">
              <div class="v2-content-review__title" :title="asRow(row).title ?? ''">{{ maskedOrDash(asRow(row).title) }}</div>
              <div class="v2-content-review__sub">
                {{ contentKindText(asRow(row).kind) }} · <code :title="asRow(row).contentId">{{ shortId(asRow(row).contentId) }}</code>
              </div>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colState')" width="116" class-name="v2-content-review__state-col">
            <template #default="{ row }">
              <el-tag :type="contentStateTag(asRow(row).state)">{{ contentStateText(asRow(row).state) }}</el-tag>
              <!-- 置顶/折叠是标志位不是状态：不显示出来的话，「折叠」与「取消折叠」两枚按钮摆在一起就是猜。 -->
              <span class="v2-content-review__flags">{{ flagText(asRow(row)) }}</span>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.contentReview.colAuthorTenant')" width="145">
            <template #default="{ row }">
              <span v-if="isAnonAuthor(asRow(row).author)" class="v2-content-review__anon" data-test="anon-persona">
                <img v-if="anonAvatarOf(asRow(row).author)" :src="anonAvatarOf(asRow(row).author) ?? undefined"
                     class="v2-content-review__anon-avatar" alt="" />
                <span class="v2-content-review__anon-name">{{ anonNameOr(asRow(row).author, t('admin.v2.contentReview.authorAnonymous')) }}</span>
                <el-tag size="small" type="info">{{ t('admin.v2.contentReview.commentAnonymous') }}</el-tag>
              </span>
              <span v-else class="v2-content-review__author-line" :title="authorText(asRow(row))">
                <el-link v-if="asRow(row).author" type="primary" :underline="false"
                         class="v2-content-review__author-link"
                         @click="goAuthor(asRow(row))">{{ authorName(asRow(row)) }}</el-link>
                <span v-else>{{ authorName(asRow(row)) }}</span>
              </span>
              <!-- 匿名行第一行给 persona，第二行仍保留真实账号链接 + 租户/认证，治理追溯不丢。 -->
              <div class="v2-content-review__sub" :title="`${authorText(asRow(row))} · ${authorMeta(asRow(row))}`">
                <el-link v-if="isAnonAuthor(asRow(row).author) && asRow(row).author" type="primary" :underline="false"
                         class="v2-content-review__author-link"
                         @click="goAuthor(asRow(row))">{{ authorName(asRow(row)) }}</el-link>
                <template v-if="isAnonAuthor(asRow(row).author) && asRow(row).author"> · </template>{{ authorMeta(asRow(row)) }}
              </div>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.contentReview.colMachineSla')" width="125">
            <template #default="{ row }">
              <el-tooltip :disabled="!asRow(row).machineReason" :content="asRow(row).machineReason ?? ''" placement="top">
                <el-tag v-if="asRow(row).machineDecision" :type="machineTag(asRow(row).machineDecision)">
                  {{ machineText(asRow(row).machineDecision) }}
                </el-tag>
                <span v-else class="v2-content-review__noop">—</span>
              </el-tooltip>
              <br />
              <el-tag v-if="slaCell(asRow(row))" :type="slaCell(asRow(row))?.type ?? 'info'">
                {{ slaCell(asRow(row))?.text ?? '—' }}
              </el-tag>
              <span v-else class="v2-content-review__noop">—</span>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.contentReview.colRisk')" width="97">
            <template #default="{ row }">
              <el-tag v-if="asRow(row).visibility" :type="visibilityTag(asRow(row).visibility)">
                {{ visibilityText(asRow(row).visibility) }}
              </el-tag>
              <span v-else class="v2-content-review__noop">—</span>
              <div class="v2-content-review__sub">
                {{ t('admin.v2.contentReview.colReported') }} {{ asRow(row).reportedCount ?? t('admin.v2.common.notIssued') }}
              </div>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.contentReview.colReviewTime')" width="155">
            <template #default="{ row }">
              <div class="v2-content-review__time">
                <span :title="formatRfc3339(asRow(row).submittedAt)">{{ t('admin.v2.contentReview.timePrefixSubmit') }} {{ formatRfc3339(asRow(row).submittedAt) || t('admin.v2.common.notRecorded') }}</span>
                <span class="v2-content-review__time-sub" :title="formatRfc3339(asRow(row).createdAt)">{{ t('admin.v2.contentReview.timePrefixCreate') }} {{ formatRfc3339(asRow(row).createdAt) || '—' }}</span>
              </div>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colActions')" width="190" fixed="right"
                           class-name="v2-content-review__actions-col">
            <template #default="{ row }">
              <el-button link size="small" :disabled="list.busy.value"
                         @click="openBody(asRow(row))">{{ t('admin.v2.contentReview.viewBodyShort') }}</el-button>
              <el-button
                v-for="action in inlineActions(asRow(row))"
                :key="action"
                link
                size="small"
                :type="buttonType(action)"
                :disabled="list.busy.value"
                @click="openAction(asRow(row), action)"
              >{{ actionLabel(action) }}</el-button>
              <!-- 破坏性动作（强制删除/恢复）与其余标志位动作收进下拉：
                   面上只留「查看正文 + 通过/驳回」这类高频处置，避免固定列盖住中间事实列。 -->
              <el-dropdown
                v-if="overflowActions(asRow(row)).length > 0 || asRow(row).state === 'PUBLISHED'"
                trigger="click"
                :disabled="list.busy.value"
                @command="(command: string) => rowCommand(asRow(row))(command)"
              >
                <el-button link size="small">{{ t('admin.v2.common.moreActions') }}</el-button>
                <template #dropdown>
                  <el-dropdown-menu>
                    <el-dropdown-item
                      v-for="action in overflowActions(asRow(row))"
                      :key="action"
                      :command="action"
                      :class="{ 'v2-content-review__dropdown-danger': action === 'DELETE' }"
                    >{{ actionLabel(action) }}</el-dropdown-item>
                    <el-dropdown-item v-if="asRow(row).state === 'PUBLISHED'" command="__ENGAGEMENT_ADJUST">
                      {{ t('admin.v2.comments.adjustCount') }}
                    </el-dropdown-item>
                  </el-dropdown-menu>
                </template>
              </el-dropdown>
              <span v-if="actionsFor(asRow(row)).length === 0" class="v2-content-review__noop v2-content-review__noop--actions">—</span>
            </template>
          </el-table-column>
        </el-table>

        <!-- 页码式翻页条（2026-11-28）：每页条数 10~100 + 上一页/下一页；越过已加载末端自动续拉。
             page/limit 同步进 URL 查询串，浏览器刷新后回到原页（运营反馈：刷新不许跳回第一页）。 -->
        <CursorPager
          :page="list.page.value"
          :limit="list.limit.value"
          :loaded-count="list.loadedCount.value"
          :has-more="list.hasMore.value"
          :loading="list.busy.value"
          @update:page="onPageChange"
          @update:limit="onLimitChange"
        />
      </template>
    </el-card>

    <el-dialog v-model="dialogVisible" :close-on-click-modal="false" :title="dialogTitle" width="560px">
      <p class="v2-content-review__dialog-fact">
        {{ t('admin.v2.contentReview.dialogContent') }} {{ activeRow?.contentId }} · {{ contentStateText(activeRow?.state) }} ·
        {{ t('admin.v2.contentReview.dialogSubmitted') }} {{ formatRfc3339(activeRow?.submittedAt) || t('admin.v2.common.notRecorded') }}
      </p>
      <el-form>
        <el-form-item :label="t('admin.v2.contentReview.labelReason')">
          <el-input v-model="reason" type="textarea" :rows="3" maxlength="500" :placeholder="t('admin.v2.contentReview.reasonPlaceholder')" />
        </el-form-item>
        <!-- 裁决原因模板（论坛 F5 §7.2 第 2 条）：同类裁决的理由高度重复，
             逐个手打既慢又让措辞漂移。点选只**追加**，不覆盖管理员已写的内容。 -->
        <div class="v2-content-review__reason-templates">
          <span class="v2-content-review__reason-templates-label">{{ t('admin.v2.contentReview.reasonTemplates') }}</span>
          <el-tag
            v-for="tpl in reasonTemplates"
            :key="tpl.key"
            class="v2-content-review__reason-tpl"
            @click="applyReasonTemplate(tpl.key)"
          >{{ tpl.label }}</el-tag>
        </div>
        <el-form-item v-if="isReviewAction(activeAction)" :label="t('admin.v2.contentReview.labelNotifyAuthor')">
          <el-switch v-model="notifyAuthor" />
          <span class="v2-content-review__dialog-note">{{ t('admin.v2.contentReview.notifyAuthorHint') }}</span>
        </el-form-item>
      </el-form>
      <!-- 驳回是唯一会把理由送达作者的处置：提交前把这句话明说，别让管理员以为 reason 只进审计 -->
      <p v-if="activeAction === 'REJECT' && notifyAuthor" class="v2-content-review__dialog-note">
        {{ t('admin.v2.contentReview.rejectNotify') }}
      </p>
      <p v-if="activeAction === 'REJECT' && !notifyAuthor" class="v2-content-review__dialog-note">
        {{ t('admin.v2.contentReview.rejectNotifySuppressed') }}
      </p>
      <!-- 强制删除是敏感下架动作：提交前再提示一次，避免误删后还要走恢复流程 -->
      <p v-if="activeAction === 'DELETE'" class="v2-content-review__dialog-note">
        {{ t('admin.v2.contentReview.deleteIrreversible') }}
      </p>
      <p class="v2-content-review__dialog-note">
        {{ t('admin.v2.contentReview.dialogNote') }}
      </p>

      <template #footer>
        <el-button :disabled="list.busy.value" @click="dialogVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :disabled="list.busy.value" @click="confirm">{{ t('admin.v2.contentReview.confirmAction') }}</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="engagementAdjustmentVisible" :close-on-click-modal="false"
               :title="t('admin.v2.comments.adjustCount')" width="560px"
               @closed="engagementFocus.restore">
      <p class="v2-content-review__dialog-fact">
        {{ t('admin.v2.comments.countFacts', {
          actual: engagementForm.actualReactionCount,
          displayed: engagementForm.reactionCount,
        }) }}
      </p>
      <el-form v-loading="engagementLoading">
        <el-form-item :label="t('admin.v2.comments.adjustmentValue')">
          <el-input-number v-model="engagementForm.adjustment" :step="1" :precision="0" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.comments.reason')">
          <el-input v-model="engagementReason" type="textarea" :rows="3" maxlength="500"
                    :placeholder="t('admin.v2.comments.reasonPlaceholder')" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="engagementSaving" @click="engagementAdjustmentVisible = false">
          {{ t('admin.v2.common.cancel') }}
        </el-button>
        <el-button type="primary" :loading="engagementSaving"
                   :disabled="engagementLoading || engagementReason.trim().length < 2" @click="confirmEngagementAdjustment">
          {{ t('admin.v2.comments.saveAdjustment') }}
        </el-button>
      </template>
    </el-dialog>

    <el-drawer v-model="bodyVisible" :title="t('admin.v2.contentReview.bodyDrawer')" size="min(880px, 92vw)">
      <p class="v2-content-review__dialog-fact">
        {{ t('admin.v2.contentReview.dialogContent') }} {{ bodyRow?.id }} ·
        {{ t('admin.v2.contentReview.dialogSubmitted') }} {{ formatRfc3339(bodyRow?.createdAt) || t('admin.v2.common.notRecorded') }}
      </p>
      <!-- 抽屉内直接处置（2026-11-28）：此前正文可看、动作却在列表行上——"看着正文做决定"
           的路径被打断。动作集与行上同一张状态表（actionsFor 同源），提交走同一个
           openAction 弹窗（理由/通知作者闸不重复造）。deep-link 打开（无行上下文）时
           moderationState 也随详情下发，动作集照算。 -->
      <div v-if="bodyModerationActions.length > 0" class="v2-content-review__drawer-actions" data-test="drawer-actions">
        <el-button
          v-for="action in bodyModerationActions"
          :key="action"
          size="small"
          :type="buttonType(action)"
          :disabled="list.busy.value"
          @click="openBodyAction(action)"
        >{{ actionLabel(action) }}</el-button>
      </div>
      <p v-if="bodyLoading" class="v2-content-review__note">{{ t('admin.v2.common.loading') }}</p>
      <p v-else-if="bodyError" class="v2-content-review__phase--error">{{ bodyError }}</p>
      <template v-else>
        <h4 class="v2-content-review__body-title">{{ bodyRow?.title || t('admin.v2.contentReview.noTitle') }}</h4>
        <!-- 详情作者也保持可跳：正文复核到处置之间的"去看这个人还发过什么"不该断链 -->
        <p class="v2-content-review__dialog-fact">
          {{ t('admin.v2.contentReview.bodyAuthorLabel') }}
          <span v-if="isAnonAuthor(bodyRow?.author)" class="v2-content-review__anon" data-test="body-anon-persona">
            <img v-if="anonAvatarOf(bodyRow?.author)" :src="anonAvatarOf(bodyRow?.author) ?? undefined"
                 class="v2-content-review__anon-avatar" alt="" />
            <span class="v2-content-review__anon-name">{{ anonNameOr(bodyRow?.author, t('admin.v2.contentReview.authorAnonymous')) }}</span>
            <el-tag size="small" type="info">{{ t('admin.v2.contentReview.commentAnonymous') }}</el-tag>
          </span>
          <el-link v-if="bodyRow?.author?.authorId" type="primary" :underline="false"
                   @click="goBodyAuthor(bodyRow)">{{ bodyRow.author.handle || bodyRow.author.authorId }}</el-link>
          <span v-else-if="!isAnonAuthor(bodyRow?.author)">{{ t('admin.v2.contentReview.bodyAuthorMasked') }}</span>
        </p>
        <!-- 匿名/脱敏内容：公开视图只见别名，管理员可一键揭示真实身份（治理视角）。
             每次揭示都记审计日志；真实昵称/学号由后端治理视角随详情下发，未下发时如实提示，不编造。 -->
        <template v-if="isAnonymousBodyAuthor">
          <el-button v-if="!realIdentity" size="small" plain type="warning"
                     :loading="realIdentityLoading"
                     :disabled="bodyLoading" @click="revealRealIdentity">{{ t('admin.v2.contentReview.revealRealIdentity') }}</el-button>
          <div v-else class="v2-content-review__real-id" data-test="reveal-panel">
            <!-- persona 与真实身份并排（匿名功能 D7）：揭示前只见左列，揭示后两列并排——
                 匿名只改"展示"不改"责任"，两列同屏就是这条不变量在治理台的样子。 -->
            <div class="v2-content-review__identity-grid">
              <div>
                <p class="v2-content-review__identity-head">{{ t('admin.v2.contentReview.personaTitle') }}</p>
                <p class="v2-content-review__real-id-row">
                  <img v-if="anonAvatarOf(bodyRow?.author)" :src="anonAvatarOf(bodyRow?.author) ?? undefined"
                       class="v2-content-review__anon-avatar v2-content-review__anon-avatar--lg" alt="" />
                  <span class="v2-content-review__anon-name">{{ anonNameOr(bodyRow?.author, t('admin.v2.contentReview.notProvided')) }}</span>
                </p>
              </div>
              <div>
                <p class="v2-content-review__identity-head">{{ t('admin.v2.contentReview.realIdentityTitle') }}</p>
                <p class="v2-content-review__real-id-row">
                  <span class="v2-content-review__real-id-label">{{ t('admin.v2.contentReview.realNameLabel') }}</span>
                  <span>{{ realIdentity.displayName || t('admin.v2.contentReview.notProvided') }}</span>
                </p>
                <p class="v2-content-review__real-id-row">
                  <span class="v2-content-review__real-id-label">{{ t('admin.v2.contentReview.studentNoLabel') }}</span>
                  <span>{{ realIdentity.studentNumberMasked || t('admin.v2.contentReview.notProvided') }}</span>
                </p>
              </div>
            </div>
            <!-- D7 一键处置：真实 authorId 在手（揭示回执带出）才给禁言/拉黑，提交走既有端点（MFA + 理由必填）。
                 按钮同时受 users.act 权限门：本页权限是 forum.contents，端点要求 users.act，
                 没有该权限的管理员点下去只会吃 403，不如不摆出来。 -->
            <div v-if="canSanction" class="v2-content-review__sanction-bar">
              <el-button size="small" type="warning" plain :disabled="sanctionSubmitting"
                         data-test="sanction-mute" @click="openSanction('MUTE')">{{ t('admin.v2.users.actionMute') }}</el-button>
              <el-button size="small" type="danger" plain :disabled="sanctionSubmitting"
                         data-test="sanction-blacklist" @click="openSanction('BLACKLIST')">{{ t('admin.v2.users.actionBlacklist') }}</el-button>
            </div>
            <el-alert v-if="sanctionApplied" type="success" :closable="false" class="v2-content-review__alert"
                      data-test="sanction-done" :title="sanctionReceiptText" />
            <p class="v2-content-review__dialog-note">
              {{ t('admin.v2.contentReview.auditedNote') }} · {{ realIdentity.auditLogId }}
            </p>
            <p class="v2-content-review__dialog-note">{{ t('admin.v2.contentReview.revealAuditNote') }}</p>
          </div>
        </template>
        <p class="v2-content-review__body-text">{{ bodyRow?.body }}</p>
        <!-- 治理视角评论列表（2026-10-24）：正文可审、评论必须同样可审——评论区是"内容正文的延伸"。
             不过滤状态（已删/被举报折叠楼层给原文，供取证），作者给真实 ID。 -->
        <div class="v2-content-review__comments">
          <div class="v2-content-review__comments-head">
            <h4 class="v2-content-review__comments-title">{{ t('admin.v2.contentReview.commentsTitle') }}</h4>
            <el-tag v-if="!commentsLoading && !commentsError" size="small" type="info">
              {{ t('admin.v2.contentReview.commentsCount', { n: comments.length }) }}
            </el-tag>
          </div>
          <p v-if="commentsLoading" class="v2-content-review__note">{{ t('admin.v2.common.loading') }}</p>
          <p v-else-if="commentsError" class="v2-content-review__phase--error">{{ commentsError }}</p>
          <el-empty v-else-if="comments.length === 0" :description="t('admin.v2.contentReview.commentsEmpty')"
                    :image-size="48" />
          <template v-else>
            <div v-for="item in comments" :key="item.commentId"
                 class="v2-content-review__comment" :class="{ 'v2-content-review__comment--reply': item.parentId }">
              <div class="v2-content-review__comment-meta">
                <span class="v2-content-review__comment-author">
                  <!-- 匿名评论行（匿名功能 D 组）：persona 头像/昵称契约键（AdminCommentRow 现只有
                       anonymous 布尔）下发即亮出；治理视角恒保留真实 authorId，不让 persona 把它顶掉。 -->
                  <template v-if="isAnonAuthor(item)">
                    <img v-if="anonAvatarOf(item)" :src="anonAvatarOf(item) ?? undefined"
                         class="v2-content-review__anon-avatar" alt="" />
                    <span v-if="personaName(item) !== ''" class="v2-content-review__anon-name">{{ personaName(item) }}</span>
                  </template>
                  {{ t('admin.v2.contentReview.commentAuthor', { id: item.authorId.slice(0, 8) }) }}
                  <!-- 楼中楼作者同样可点（2026-11-28）：治理动线"从任何楼层点人 → 档案"不断链。 -->
                  <el-link type="primary" :underline="false" class="v2-content-review__comment-author-link"
                           :title="item.authorId" @click="goCommentAuthor(item.authorId)">{{ t('admin.v2.contentReview.commentAuthorProfile') }}</el-link>
                  <el-tag v-if="item.anonymous" size="small" type="info">
                    {{ t('admin.v2.contentReview.commentAnonymous') }}
                  </el-tag>
                </span>
                <el-tag size="small" :type="commentStateTag(item.status)">{{ commentStateText(item.status) }}</el-tag>
                <span class="v2-content-review__comment-time">{{ formatRfc3339(item.createdAt) || '—' }}</span>
              </div>
              <p class="v2-content-review__comment-body">{{ item.body }}</p>
              <div v-if="item.status === 'VISIBLE'" class="v2-content-review__comment-actions">
                <el-button size="small" type="danger" plain :loading="deletingCommentId === item.commentId"
                           @click="onDeleteComment(item)">
                  {{ t('admin.v2.contentReview.commentDelete') }}
                </el-button>
                <span v-if="deleteCommentError === item.commentId" class="v2-content-review__comment-del-error">
                  {{ deleteCommentErrorText }}
                </span>
              </div>
            </div>
            <div v-if="commentsHasMore" class="v2-content-review__comments-more">
              <el-button size="small" :loading="commentsLoading" @click="loadMoreComments">
                {{ t('admin.v2.common.loadMore') }}
              </el-button>
            </div>
          </template>
        </div>
        <!-- 处置记录（2026-11-28）：已删/已折叠的帖子必须能回答"谁、何时、什么理由、人为还是机审"。
             数据源 = GET /admin/audit-logs?targetType=content&targetId=…（按目标列出所有操作者的行）；
             机审结论不写 operation_audit（它随发布流落 content.review），行上的机审标签即机审事实，
             删除动作恒为人工（机审只自动通过/转人工，从不删除）。 -->
        <div class="v2-content-review__history">
          <div class="v2-content-review__comments-head">
            <h4 class="v2-content-review__comments-title">{{ t('admin.v2.contentReview.historyTitle') }}</h4>
            <el-tag v-if="!historyLoading && !historyError" size="small" type="info">
              {{ t('admin.v2.contentReview.commentsCount', { n: history.length }) }}
            </el-tag>
          </div>
          <p v-if="historyLoading" class="v2-content-review__note">{{ t('admin.v2.common.loading') }}</p>
          <p v-else-if="historyError" class="v2-content-review__phase--error">{{ historyError }}</p>
          <el-empty v-else-if="history.length === 0" :description="t('admin.v2.contentReview.historyEmpty')" :image-size="48" />
          <template v-else>
            <div v-for="entry in history" :key="entry.id" class="v2-content-review__history-row">
              <div class="v2-content-review__history-meta">
                <el-tag size="small" :type="historyActionTag(entry.action)">{{ historyActionText(entry.action) }}</el-tag>
                <span>{{ formatRfc3339(entry.occurredAt) || '—' }}</span>
                <span :title="entry.actorId">{{ t('admin.v2.contentReview.historyOperator', { id: entry.actorId.slice(0, 8) }) }}</span>
                <el-tag v-if="entry.state === 'DENIED'" size="small" type="warning">{{ t('admin.v2.contentReview.historyDenied') }}</el-tag>
              </div>
              <p v-if="entry.reason" class="v2-content-review__history-reason">{{ entry.reason }}</p>
            </div>
          </template>
        </div>
        <!-- 媒体可见（论坛 B1.5）：带图违规内容必须能人工复核图片；地址按请求短时效签发 -->
        <p v-if="!canViewMedia && bodyRow?.media?.length" class="v2-content-review__media-gate" data-test="media-gate">
          {{ t('admin.v2.common.mediaGateTip') }}
        </p>
        <div v-else-if="bodyRow?.media?.length" class="v2-content-review__media">
          <el-image v-for="item in bodyRow.media" :key="item.mediaId" :src="item.url" fit="cover" lazy
                    :preview-src-list="[item.url]" hide-on-click-modal
                    class="v2-content-review__media-item">
            <!-- 短时效签名 URL 在抽屉里坐一会儿就可能过期：加载失败必须可见，不能假装没配图 -->
            <template #error>
              <div class="v2-content-review__media-error">{{ t('admin.v2.contentReview.mediaLoadFailed') }}</div>
            </template>
          </el-image>
        </div>
      </template>
    </el-drawer>

    <!-- 批量处置对话框：理由统一进审计；成功后刷新列表并展示成功/失败计数。 -->
    <el-dialog v-model="batchDialogVisible" :close-on-click-modal="false" :title="t('admin.v2.contentReview.batchDialogTitle')" width="560px">
      <p class="v2-content-review__dialog-fact">
        {{ t('admin.v2.contentReview.selectedCount', { n: selectedRows.length }) }}
      </p>
      <el-form>
        <el-form-item :label="t('admin.v2.contentReview.labelReason')">
          <el-input v-model="batchReason" type="textarea" :rows="3" maxlength="500"
                    :placeholder="t('admin.v2.contentReview.reasonPlaceholder')" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="list.busy.value" @click="batchDialogVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :disabled="list.busy.value" @click="confirmBatch">{{ t('admin.v2.contentReview.confirmAction') }}</el-button>
      </template>
    </el-dialog>

    <!-- 匿名揭示面板的一键处置（D7）：字段与校验同 users 页禁言/拉黑对话框（时长/理由 2~500/MFA otp 可选），
         提交走既有 muteUser/blacklistUser（POST /mute、/ban），不在本页新造端点。 -->
    <el-dialog v-model="sanctionVisible" :close-on-click-modal="false" :title="sanctionDialogTitle" width="560px">
      <p class="v2-content-review__dialog-fact">
        {{ t('admin.v2.contentReview.sanctionTarget', { name: realIdentity?.displayName || t('admin.v2.contentReview.notProvided'), id: (realIdentity?.authorId ?? '').slice(0, 8) }) }}
      </p>
      <el-form>
        <el-form-item v-if="sanctionKind === 'MUTE'" :label="t('admin.v2.users.labelDuration')">
          <el-input-number v-model="sanctionDurationMinutes" :min="5" :max="10080" :step="30" />
          <span class="v2-content-review__dialog-note">{{ t('admin.v2.users.durationMinutesUnit') }}</span>
        </el-form-item>
        <el-form-item :label="t('admin.v2.orders.labelReason')">
          <el-input v-model="sanctionReason" type="textarea" :rows="3" maxlength="500" :placeholder="t('admin.v2.users.reasonPlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.users.labelOtp')">
          <el-input v-model="sanctionOtpCode" maxlength="16" :placeholder="t('admin.v2.users.otpPlaceholder')" />
        </el-form-item>
        <p class="v2-content-review__dialog-note">{{ MFA_NOTICE }}</p>
      </el-form>
      <p class="v2-content-review__dialog-note">{{ t('admin.v2.contentReview.revealAuditNote') }}</p>
      <template #footer>
        <el-button :disabled="sanctionSubmitting" @click="sanctionVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="warning" :disabled="sanctionSubmitting" :loading="sanctionSubmitting"
                   data-test="sanction-submit" @click="confirmSanction">{{ t('admin.v2.contentReview.confirmAction') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：内容审核与处置（Admin 端）。
 *
 * 服务端事实（出处见 shared/capability.ts）：
 *  - 八个动作全部有领域入口：APPROVE/REJECT → content.review 审核流水，
 *    TOP/UNTOP/FOLD/UNFOLD/DELETE/RESTORE → content.moderate 的 PIN/UNPIN/COLLAPSE/EXPAND/HIDE/UNHIDE。
 *    状态机最终裁决在服务端，本页只按当前状态**给出**合理的动作，不承诺客户端可越过它。
 *  - `state` 的值域 = 契约 `AdminContentState` 六格（= {@code content.state} 真能写的值，
 *    出处 feige-content/ContentStatus）；`reviewOnly` 等价于 state=UNDER_REVIEW。两个参数都进 SQL，
 *    所以本页不再有本地谓词，也不再有"本地筛选"那句口径说明。
 *  - `pinned` / `collapsed` 是 V1/V12 的两个标志位列：折叠与置顶**不改变 state**，
 *    所以它们既要在行上显示出来，也要决定这一行给 FOLD 还是 UNFOLD、给 TOP 还是 UNTOP。
 *  - `notifyAuthor` 由管理员在通过/拒绝时决定：关闭后服务端只落审核流水、不发审核结果通知；
 *    其余治理动作不涉及作者通知，请求体不带该字段。
 *  - 契约必填的 `reason` 与审计最小长度（2）在这里先把住。
 *  - 回执的 auditLogId 服务端现在会回填（W1 §27.3.3；真进程复现：APPROVE/TOP 都带审计行 ID），
 *    字段仍按可缺失处理 ⇒ 缺失时文案如实标注"未回填"。
 */
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { getAdminContent, listAdminContents, listAdminContentComments, moderateContent, batchModerateContents,
  revealContentAuthorIdentity, muteUser, blacklistUser, adminDeleteComment, listAuditLogs,
  getContentReactionAdjustment, setContentReactionAdjustment } from '../../api/admin'
import type { AdminContentDetail, AdminCommentRow, AdminContentAuthorIdentity, AuditLog } from '../../api/admin'
import { anonNameOr, anonymousAvatarSrc, isAnonAuthor } from '../shared/anonymous-display'
import type { AnonAuthorLike } from '../shared/anonymous-display'
import {
  ADMIN_CONTENT_KIND_DOMAIN,
  CONTENT_STATE_DOMAIN,
  actionReceiptStateText,
  contentKindText,
  contentMachineDecisionTag,
  contentMachineDecisionText,
  contentStateTag,
  contentStateText,
  formatRfc3339,
  maskedOrDash,
  verificationStatusText,
} from '../shared/format'
import type { TagType } from '../shared/format'
import { describeActionFailure } from '../shared/errors'
import { useDialogFocusReturn } from '../../shared/dialog-focus'
import CursorPager from '../shared/CursorPager.vue'
import { useCursorList } from '../shared/useCursorList'
import { usePermissions } from '../../shared/permissions'
import type { components } from '@api-schema'

type Schemas = components['schemas']
/** 列表行作者用契约形状：匿名行下发 persona 三格 + 真实 authorId 供追溯；真实昵称/认证态走揭示端点。 */
type AuthorWithRealIdentity = Schemas['AdminContentRecord']['author']
type ContentRow = Omit<Schemas['AdminContentRecord'], 'author'> & { author?: AuthorWithRealIdentity }
type ContentAction = Schemas['AdminContentModerationRequest']['action']
type ContentListFilter = {
  state?: Schemas['AdminContentState']
  pinned?: boolean
  kind?: Schemas['AdminContentKind']
  machine?: 'PASS' | 'RISKY' | 'ERROR' | 'NONE'
  authorId?: string
  keyword?: string
  createdFrom?: string
  createdTo?: string
}

const { t } = useI18n()

const ACTION_LABEL_KEY: Record<ContentAction, string> = {
  APPROVE: 'admin.v2.contentReview.approve',
  REJECT: 'admin.v2.contentReview.reject',
  FOLD: 'admin.v2.contentReview.action.fold',
  UNFOLD: 'admin.v2.contentReview.action.unfold',
  TOP: 'admin.v2.contentReview.action.top',
  UNTOP: 'admin.v2.contentReview.action.untop',
  // 2026-10-18：契约动作枚举扩 FEATURED/UNFEATURED（内容加精），Record 键与
  // AdminContentModerationRequest.action 一比一——漏一个键就是编译错误，
  // 逼着这里跟契约同步，而不是留 ?? 兜底把按钮显示成 "undefined"。
  FEATURED: 'admin.v2.contentReview.action.featured',
  UNFEATURED: 'admin.v2.contentReview.action.unfeatured',
  DELETE: 'admin.v2.contentReview.action.delete',
  RESTORE: 'admin.v2.contentReview.action.restore',
}

function actionLabel(action: ContentAction): string {
  return t(ACTION_LABEL_KEY[action])
}

/**
 * 按状态给出的动作集（服务端仍是终审；这里只负责不把明显无意义的按钮摆出来）。
 * 键合到 `AdminContentState` 上是有意为之：状态的写法一改，这里就是编译错误——
 * 原先这张表按契约的五个公开词汇建键，而服务端下发的是六个领域原文，
 * 于是 UNDER_REVIEW/DRAFT/HIDDEN/ARCHIVED 四种行全部落到 `?? []`，
 * 审核台对最需要动手的那批内容（待审）一个按钮都不给。
 *
 * 可执行性按领域迁移表算（ContentStatus#canTransitionTo）：
 *  - APPROVE/REJECT 走 Content#requireUnderReview ⇒ 只给 UNDER_REVIEW；
 *  - DELETE=HIDE 只能从 UNDER_REVIEW/PUBLISHED 进 HIDDEN；RESTORE=UNHIDE 只能从 HIDDEN 回 PUBLISHED；
 *  - DRAFT 还没进过队列、ARCHIVED/DELETED 是收起来的态 ⇒ 不放处置按钮。
 */
const ACTION_BY_STATE: Record<Schemas['AdminContentState'], readonly ContentAction[]> = {
  DRAFT: [],
  UNDER_REVIEW: ['APPROVE', 'REJECT', 'DELETE'],
  PUBLISHED: ['DELETE'],
  HIDDEN: ['RESTORE'],
  DELETED: [],
  ARCHIVED: [],
}

/** 折叠/置顶在哪两态才有意义：草稿没进任何出口、已下架与终态上摆它们只是噪音（服务端不拒，但会误点）。 */
const FLAGGABLE_STATES: readonly Schemas['AdminContentState'][] = ['UNDER_REVIEW', 'PUBLISHED']

const route = useRoute()

/** 处置弹窗焦点归还（2026-11-28）：从「更多操作」下拉进来，关掉后焦点回到触发按钮，
 *  键盘动线不断、也杜绝关闭瞬间焦点落 body 引起的重渲染闪动。 */
const actionFocus = useDialogFocusReturn()
/** 互动数修正弹窗的焦点归还（与行操作弹窗分开记触发点）。 */
const engagementFocus = useDialogFocusReturn()

/**
 * 深链收窄：运营概况的「内容待审核 / 已超SLA」两枚计数卡带 `?state=`。
 * 白名单向域本身要（CONTENT_STATE_DOMAIN），不另抄一份枚举；域外一律当"没带"——
 * 把脏值原样下发给服务端，管理员看到的是一个谁都筛不出来的条件配一张空列表。
 */
function stateFromQuery(): string {
  const raw = route?.query?.state
  const value = Array.isArray(raw) ? raw[0] : raw
  return typeof value === 'string' && (CONTENT_STATE_DOMAIN as readonly string[]).includes(value)
    ? value
    : ''
}

const stateFilter = ref(stateFromQuery())
/**
 * 筛选口径（2026-11-28 按钮排化）：
 *  - state 走服务端（`GET /api/v2/admin/contents#state` 在 SQL 里），按钮一击直达。
 *    reviewOnly 复选框退役：契约注明 reviewOnly ≡ state=UNDER_REVIEW，两套入口两处口径。
 *  - 2026-12-20 起 pinned / kind / machine / keyword / createdFrom / createdTo 全部由
 *    服务端下推 SQL（契约 adminListContents 同步登记）；页面不再只筛已加载的几行。
 *  - authorId 走服务端（V69 已下推 SQL），输完显式确认，避免每敲一个字符打一次列表。
 */
const REVIEW_ACTIONS: readonly ContentAction[] = ['APPROVE', 'REJECT']

function isReviewAction(action: ContentAction | null): boolean {
  return action !== null && REVIEW_ACTIONS.includes(action)
}

/** 置顶筛选：'' = 全部 / 'pinned' = 仅置顶 / 'unpinned' = 仅未置顶。 */
const pinnedFilter = ref<'' | 'pinned' | 'unpinned'>('')

/** 类型筛选：'' = 全部；值域 = 契约 AdminContentKind（与管理端 kind 文案同一张表）。 */
const kindFilter = ref<'' | Schemas['AdminContentKind']>('')

/** 机审筛选：'' = 全部 / RISKY / ERROR / PASS / NONE(未扫描)。 */
const machineFilter = ref<'' | 'RISKY' | 'ERROR' | 'PASS' | 'NONE'>('')

/** 作者筛选：输入框是草稿，确认后才进查询（appliedAuthorFilter 是真正下发的那枚）。 */
const authorFilter = ref('')
const appliedAuthorFilter = ref('')

/** 发帖日期筛选（2026-12-20）：快捷预设 + 自定义日期区间；按管理员本地日界换算成 UTC Instant。 */
const datePreset = ref<'all' | 'today' | 'yesterday' | 'last7' | 'last30' | 'custom'>('all')
const dateRange = ref<[string, string] | null>(null)

/** 标题关键词：输入框是草稿，确认/回车后才进查询。 */
const keywordFilter = ref('')
const appliedKeywordFilter = ref('')

function formatLocalDate(value: Date): string {
  const y = String(value.getFullYear())
  const m = String(value.getMonth() + 1).padStart(2, '0')
  const d = String(value.getDate()).padStart(2, '0')
  return `${y}-${m}-${d}`
}

function localDateRange(value: [string, string] | null): { createdFrom?: string; createdTo?: string } {
  if (!value || value.length !== 2) return {}
  const [fromDay, toDay] = value
  const fromParts = fromDay.split('-').map(Number)
  const toParts = toDay.split('-').map(Number)
  if (fromParts.length !== 3 || fromParts.some(Number.isNaN) || toParts.length !== 3 || toParts.some(Number.isNaN)) {
    return {}
  }
  const from = new Date(fromParts[0], fromParts[1] - 1, fromParts[2], 0, 0, 0, 0)
  // 上界为“结束日期次日 00:00”且查询用 <，不重不漏地包含结束日整天。
  const to = new Date(toParts[0], toParts[1] - 1, toParts[2] + 1, 0, 0, 0, 0)
  return { createdFrom: from.toISOString(), createdTo: to.toISOString() }
}

function presetDateRange(preset: string): [string, string] | null {
  if (preset === 'all' || preset === 'custom') return null
  const today = new Date()
  const from = new Date(today.getFullYear(), today.getMonth(), today.getDate())
  if (preset === 'today') return [formatLocalDate(from), formatLocalDate(from)]
  if (preset === 'yesterday') {
    const yesterday = new Date(from)
    yesterday.setDate(yesterday.getDate() - 1)
    return [formatLocalDate(yesterday), formatLocalDate(yesterday)]
  }
  if (preset === 'last7') {
    const start = new Date(from)
    start.setDate(start.getDate() - 6)
    return [formatLocalDate(start), formatLocalDate(from)]
  }
  if (preset === 'last30') {
    const start = new Date(from)
    start.setDate(start.getDate() - 29)
    return [formatLocalDate(start), formatLocalDate(from)]
  }
  return null
}

function onDatePresetChange(value: string | number | boolean): void {
  const preset = String(value) as 'all' | 'today' | 'yesterday' | 'last7' | 'last30' | 'custom'
  if (preset === 'custom') return
  datePreset.value = preset
  dateRange.value = presetDateRange(preset)
}

function onDateRangeChange(value: [string, string] | null): void {
  dateRange.value = value && value.length === 2 ? value : null
  datePreset.value = dateRange.value ? 'custom' : 'all'
}

const list = useCursorList<ContentRow, ContentListFilter>({
  fetchPage: (query) => listAdminContents(query),
  filter: () => ({
    state: (stateFilter.value || undefined) as Schemas['AdminContentState'] | undefined,
    pinned: pinnedFilter.value === '' ? undefined : pinnedFilter.value === 'pinned',
    kind: kindFilter.value || undefined,
    machine: machineFilter.value || undefined,
    authorId: appliedAuthorFilter.value || undefined,
    keyword: appliedKeywordFilter.value || undefined,
    ...localDateRange(dateRange.value),
  }),
})

function asRow(row: unknown): ContentRow {
  return row as ContentRow
}

/** 作者筛选确认/清除：UUIDv7 形状校验交给服务端（非法值 400 明说），这里不抄第二份正则。 */
function applyAuthorFilter(): void {
  const trimmed = authorFilter.value.trim()
  if (trimmed === appliedAuthorFilter.value) return
  appliedAuthorFilter.value = trimmed
  void list.reload()
}

function clearAuthorFilter(): void {
  authorFilter.value = ''
  if (appliedAuthorFilter.value === '') return
  appliedAuthorFilter.value = ''
  void list.reload()
}

function applyKeywordFilter(): void {
  const trimmed = keywordFilter.value.trim()
  if (trimmed === appliedKeywordFilter.value) return
  appliedKeywordFilter.value = trimmed
  void list.reload()
}

function clearKeywordFilter(): void {
  keywordFilter.value = ''
  if (appliedKeywordFilter.value === '') return
  appliedKeywordFilter.value = ''
  void list.reload()
}

const hasActiveFilters = computed(() =>
  stateFilter.value !== '' || pinnedFilter.value !== '' || kindFilter.value !== ''
  || machineFilter.value !== '' || appliedAuthorFilter.value !== ''
  || appliedKeywordFilter.value !== '' || dateRange.value !== null)

function resetAllFilters(): void {
  stateFilter.value = ''
  pinnedFilter.value = ''
  kindFilter.value = ''
  machineFilter.value = ''
  authorFilter.value = ''
  appliedAuthorFilter.value = ''
  keywordFilter.value = ''
  appliedKeywordFilter.value = ''
  datePreset.value = 'all'
  dateRange.value = null
  void list.reload()
}

/** 36 位内容 UUID 缩到 13 字符，全值挂 title；识别靠短值，取证/复制进详情。 */
function shortId(value?: string | null): string {
  if (!value) return '—'
  return value.length > 16 ? `${value.slice(0, 8)}…${value.slice(-4)}` : value
}

/** 作者列第二行：认证 + 租户。认证放前面，租户名长时先省略末尾，审核先看到「已认证/未认证」。 */
function authorMeta(row: ContentRow): string {
  const tenant = row.tenantName ?? row.tenantId ?? '—'
  return `${verificationStatusText(row.author?.verification)} · ${tenant}`
}

/**
 * 改筛选条件就重取：服务端筛选生效后，"沿用已加载的那几行再本地过一遍"是另一种假象——
 * 下一页的游标是在旧条件下排出来的，拿它配新条件会跳行或重复。
 */
watch([stateFilter, pinnedFilter, kindFilter, machineFilter, dateRange], () => void list.reload())

// ---------- 批量处置（POST /admin/content/batch-action） ----------
// 表格多选 + 批量删除/恢复/置顶/取消置顶；提交打到 admin.ts 的 batchModerateContents。
// 批量理由进审计，与单条裁决同一套长度闸门；返回 successCount/failedIds。

const selectedRows = ref<ContentRow[]>([])

function onSelectionChange(rows: ContentRow[]): void {
  selectedRows.value = rows
}

const batchDialogVisible = ref(false)
const batchAction = ref<ContentAction>('DELETE')
const batchReason = ref('')

const BATCH_ACTIONS: ReadonlyArray<{ action: ContentAction; label: string; type: 'danger' | 'success' | 'primary' | 'warning' }> = [
  { action: 'DELETE', label: t('admin.v2.contentReview.batchDelete'), type: 'danger' },
  { action: 'RESTORE', label: t('admin.v2.contentReview.batchRestore'), type: 'success' },
  { action: 'TOP', label: t('admin.v2.contentReview.batchTop'), type: 'primary' },
  { action: 'UNTOP', label: t('admin.v2.contentReview.batchUntop'), type: 'warning' },
]

function openBatchDialog(action: ContentAction): void {
  if (selectedRows.value.length === 0) {
    ElMessage.warning(t('admin.v2.contentReview.noSelection'))
    return
  }
  batchAction.value = action
  batchReason.value = ''
  batchDialogVisible.value = true
}

async function confirmBatch(): Promise<void> {
  const ids = selectedRows.value.map((row) => row.contentId)
  if (ids.length === 0) return
  // 契约 AdminContentBatchActionRequest.ids maxItems=100：跨页加载后选区可能超过上限，
  // 与其等一轮注定 400 的服务端往返，不如在提交前把住并明示上限。
  if (ids.length > 100) {
    ElMessage.warning(t('admin.v2.contentReview.batchTooMany', { max: 100 }))
    return
  }
  const text = batchReason.value.trim()
  if (text.length < 2) {
    ElMessage.warning(t('admin.v2.contentReview.reasonTooShort'))
    return
  }
  if (text.length > 500) {
    ElMessage.warning(t('admin.v2.contentReview.reasonTooLong'))
    return
  }
  // 单条处置用大写枚举（DELETE/TOP...），批量端点用小写词表（delete/pin...），在此映射。
  const batchActionMap: Partial<Record<ContentAction, 'delete' | 'restore' | 'pin' | 'unpin'>> = {
    DELETE: 'delete',
    RESTORE: 'restore',
    TOP: 'pin',
    UNTOP: 'unpin',
  }
  const mapped = batchActionMap[batchAction.value]
  if (!mapped) {
    ElMessage.warning(t('admin.v2.contentReview.batchUnsupported'))
    return
  }
  const result = await list.runAction(() => batchModerateContents({
    action: mapped,
    ids,
    reason: text,
  }))
  if (!result.ok) {
    ElMessage.error(describeActionFailure(result.cause))
    return
  }
  batchDialogVisible.value = false
  const failed = result.value.failedIds ?? []
  ElMessage.success(failed.length === 0
    ? t('admin.v2.contentReview.batchDone', { count: result.value.successCount })
    : t('admin.v2.contentReview.batchDonePartial', { count: result.value.successCount, failed: failed.length }))
  selectedRows.value = []
  await list.reload()
}

function actionsFor(row: ContentRow): readonly ContentAction[] {
  const stateful = ACTION_BY_STATE[row.state] ?? []
  if (!FLAGGABLE_STATES.includes(row.state)) return stateful
  // 标志位决定给哪一枚：已折叠的行只给「取消折叠」，已置顶的行只给「取消置顶」
  return [...stateful, row.collapsed ? 'UNFOLD' : 'FOLD', row.pinned ? 'UNTOP' : 'TOP']
}

/**
 * 面上按钮只留非破坏性、最高频的两枚（待审=通过/驳回，已发布=折叠/置顶）；
 * 强制删除/恢复与其余标志位动作进「更多操作」。固定列因此从 420px 收到 290px，
 * 不再盖住作者、机审、SLA、租户这些列。
 */
function inlineActions(row: ContentRow): readonly ContentAction[] {
  return actionsFor(row).filter(action => action !== 'DELETE' && action !== 'RESTORE').slice(0, 2)
}

function overflowActions(row: ContentRow): readonly ContentAction[] {
  const inline = inlineActions(row)
  return actionsFor(row).filter(action => !inline.includes(action))
}

/** 下拉命令只接受登记过的内容动作，未知 command 不误开处置弹窗。 */
function rowCommand(row: ContentRow): (command: string) => void {
  return (command: string) => {
    if (command === '__ENGAGEMENT_ADJUST') {
      void openEngagementAdjustment(row)
      return
    }
    if (!(command in ACTION_LABEL_KEY)) return
    openAction(row, command as ContentAction)
  }
}

/** 行上的标志位显示：不显示就等于让管理员从两枚按钮里猜当前是哪一枚。 */
function flagText(row: ContentRow): string {
  const flags = [row.pinned ? t('admin.v2.contentReview.flagPinned') : '',
    row.collapsed ? t('admin.v2.contentReview.flagFolded') : ''].filter(Boolean)
  return flags.length === 0 ? '' : ` · ${flags.join(' · ')}`
}

function buttonType(action: ContentAction): 'primary' | 'success' | 'warning' | 'danger' | 'info' {
  if (action === 'APPROVE' || action === 'RESTORE') return 'success'
  if (action === 'REJECT' || action === 'UNFOLD' || action === 'UNTOP') return 'warning'
  if (action === 'DELETE') return 'danger'
  return 'primary'
}

/** 作者快照缺 handle 时退回账号 ID 前缀，绝不显示空白让管理员以为无作者。 */
function authorText(row: ContentRow): string {
  const author = row.author
  if (!author) return t('admin.v2.contentReview.authorAnonymous')
  return author.handle
    ? `${author.handle}（${author.authorId.slice(0, 8)}…）`
    : t('admin.v2.contentReview.authorNoNickname', { id: author.authorId.slice(0, 8) })
}

/** 第一行只放昵称：昵称＋ID 在 150px 列里必然截断，完整「昵称（ID…）」留给 title。 */
function authorName(row: ContentRow): string {
  const author = row.author
  if (!author) return t('admin.v2.contentReview.authorAnonymous')
  return author.handle || t('admin.v2.contentReview.authorNoNickname', { id: author.authorId.slice(0, 8) })
}

// ---------- 作者联动（V69）：审核台 ↔ 用户档案 双向可达 ----------

const router = useRouter()

/** 行作者跳用户档案：author 快照在场才给链接；跳转失败不打断审核台本身。
 *  keep-alive 会缓存本页实例：跳走前必须把正文抽屉关掉，否则它叠在目标页上不消失。 */
function goAuthor(row: ContentRow): void {
  const authorId = row.author?.authorId
  if (!authorId) return
  bodyVisible.value = false
  void router.push({ path: '/v2/users', query: { userId: authorId } })
}

/** 评论区作者跳档案：楼中楼回复的作者ID同样是治理动线"从任何楼层点人 → 档案"的入口，不因"匿名/真实"分叉。 */
function goCommentAuthor(authorId: string): void {
  if (!authorId) return
  bodyVisible.value = false
  void router.push({ path: '/v2/users', query: { userId: authorId } })
}

/** 正文抽屉里的作者跳转：详情视图的 author 是脱敏投影，authorId 可能缺席（masked=true）。
 *  与 goAuthor 同理：跳走前关抽屉（keep-alive 缓存页面实例，抽屉不会自己消失）。 */
function goBodyAuthor(detail: AdminContentDetail): void {
  const authorId = detail.author?.authorId
  if (!authorId) return
  bodyVisible.value = false
  void router.push({ path: '/v2/users', query: { userId: authorId } })
}

// ---------- 抽屉内直接处置（2026-11-28）：看着正文做处置，不用先关抽屉 ----------

/** 抽屉打开的是哪一行（或深链无行）：动作集与刷新回填都按它算。 */
const bodySourceRow = ref<ContentRow | null>(null)

/** 详情下发 moderationState（契约必发格）：抽屉动作集与列表行同一张状态表算出，口径不分叉。 */
const bodyModerationActions = computed<readonly ContentAction[]>(() => {
  const detail = bodyRow.value
  if (!detail) return []
  return actionsFor({
    contentId: detail.id,
    state: detail.moderationState,
    pinned: detail.pinned,
    collapsed: detail.collapsed,
  } as ContentRow)
})

/** 抽屉动作按钮：合成行交给既有 openAction（理由/通知作者弹窗同源），处置成功后抽屉内自刷新。 */
function openBodyAction(action: ContentAction): void {
  const detail = bodyRow.value
  if (!detail) return
  bodySourceRow.value = {
    contentId: detail.id,
    state: detail.moderationState,
    pinned: detail.pinned,
    collapsed: detail.collapsed,
  } as ContentRow
  openAction(bodySourceRow.value, action)
}

// ---------- 机审结论（V69）：内容域词表 PASS/RISKY/ERROR，与媒体队列的 PASS/REVIEW/BLOCK 同形不同源 ----------

function machineText(value: string | undefined): string {
  return contentMachineDecisionText(value)
}

function machineTag(value: string | undefined): TagType {
  return contentMachineDecisionTag(value)
}

// ---------- 审核时限（V69 SLA）：进入 UNDER_REVIEW 起 4 小时，出审即清空 ----------

/**
 * "现在"只能取浏览器时钟（列表响应没有 serverTime 字段），60s 推进一步给倒计时续算。
 * 文案口径：已超时红色、剩不足 1 小时橙色、其余常规色；非待审行不参与（渲染 '—'）。
 */
const now = ref(Date.now())
let slaTimer: ReturnType<typeof setInterval> | undefined

onMounted(() => {
  slaTimer = setInterval(() => {
    now.value = Date.now()
  }, 60_000)
})

onBeforeUnmount(() => {
  if (slaTimer !== undefined) clearInterval(slaTimer)
})

/** 超时小时数保留一位小数（超时 90 分钟显示 1.5 小时而不是"已超时 1 小时"这种骗话）。 */
function overdueHours(millis: number): string {
  return String(Math.max(0.1, Math.round((millis / 3_600_000) * 10) / 10))
}

function slaCell(row: ContentRow): { text: string; type: TagType } | null {
  if (row.state !== 'UNDER_REVIEW' || !row.reviewDueAt) return null
  const millis = Date.parse(row.reviewDueAt) - now.value
  if (!Number.isFinite(millis)) return null
  if (millis <= 0) return { text: t('admin.v2.contentReview.slaOverdue', { hours: overdueHours(-millis) }), type: 'danger' }
  if (millis < 3_600_000) {
    return { text: t('admin.v2.contentReview.slaRemainingMinutes', { minutes: Math.max(1, Math.floor(millis / 60_000)) }), type: 'warning' }
  }
  return { text: t('admin.v2.contentReview.slaRemainingHours', { hours: Math.floor(millis / 3_600_000) }), type: 'primary' }
}

// ---------- 可见性（V69）：帖级可见范围在处置前必须可见 ----------

const VISIBILITY_KEY: Record<string, string> = {
  PUBLIC: 'visibilityPublic',
  SCHOOL_ONLY: 'visibilitySchoolOnly',
  PRIVATE: 'visibilityPrivate',
  FRIENDS_ONLY: 'visibilityFriends',
  VERIFIED_ONLY: 'visibilityVerified',
}

const VISIBILITY_TAG: Record<string, TagType> = {
  PUBLIC: 'success',
  SCHOOL_ONLY: 'primary',
  PRIVATE: 'info',
  FRIENDS_ONLY: 'warning',
  VERIFIED_ONLY: 'success',
}

function visibilityText(value: ContentRow['visibility']): string {
  const key = value ? VISIBILITY_KEY[value] : undefined
  return key ? t(`admin.v2.contentReview.${key}`) : (value ?? '—')
}

function visibilityTag(value: ContentRow['visibility']): TagType {
  return value ? VISIBILITY_TAG[value] ?? 'info' : 'info'
}

// ---------- 正文查看（论坛 P1-9 盲审收口）：审核员给结论前先能看到内容 ----------
const bodyVisible = ref(false)
const bodyLoading = ref(false)
const bodyError = ref('')
/** 详情类型：作者身份不随详情下发，揭示走独立端点并落审计。 */
type AdminContentDetailWithRealId = AdminContentDetail
const bodyRow = ref<AdminContentDetailWithRealId | null>(null)
// P1-2 修复：正文详情请求代次。深链/快速切行会连续触发 openBody，先发后到的旧响应
// 绝不允许覆盖当前行（否则抽屉展示/揭示错行的正文与 PII）——与 useCursorList 同模式。
let bodyRequestSeq = 0

// ---------- 匿名内容真实身份揭示（治理视角） ----------
// 公开视图只见随机网名/预设头像；管理员在审核台可揭示真实昵称+学号。每次揭示留审计日志。

/** persona 头像 key → 本地资产；域外/缺席 key 回 null，由模板回退不带头像的展示。 */
function anonAvatarOf(author: AnonAuthorLike | null | undefined): string | null {
  return anonymousAvatarSrc(author?.anonymousAvatar)
}

/** persona 昵称，缺席返回空串（模板据此隐藏节点）；治理 ID 恒另有其位，不靠它兜底。 */
function personaName(author: AnonAuthorLike | null | undefined): string {
  return anonNameOr(author, '')
}

const realIdentity = ref<AdminContentAuthorIdentity | null>(null)
const realIdentityLoading = ref(false)

/** 仅当本条内容确实匿名/脱敏时才给"查看真实身份"入口，避免对正常用户挂一个无意义按钮。
 *  masked（策略脱敏）、anonymous 布尔、persona 昵称三者任一在场即算（与列表/评论同口径）。 */
const isAnonymousBodyAuthor = computed(() => isAnonAuthor(bodyRow.value?.author))

/**
 * 管理员点击揭示真实身份：走治理视角端点（真实昵称 + 掩码学号），<b>每次读取都落一条
 * CONTENT_AUTHOR_REVEAL 操作审计</b>，回执带 auditLogId 并展示在面板里。
 * 失败按服务端原话上屏（403 治理范围/权限、404 内容不存在），不伪造成功。
 */
async function revealRealIdentity(): Promise<void> {
  const contentId = bodyRow.value?.id
  if (!contentId || realIdentityLoading.value) return
  realIdentityLoading.value = true
  // P1 竞态修复：揭示在途时切到别的行，慢回来的 PII 绝不允许挂到当前行下面
  // （否则禁言/拉黑按钮会对着另一个人的 authorId 动手）。
  const seq = bodyRequestSeq
  try {
    const identity = await revealContentAuthorIdentity(contentId)
    if (seq !== bodyRequestSeq) return
    realIdentity.value = identity
  } catch (cause) {
    if (seq === bodyRequestSeq) ElMessage.error(describeActionFailure(cause))
  } finally {
    if (seq === bodyRequestSeq) realIdentityLoading.value = false
  }
}

// ---------- 揭示面板一键处置（匿名功能 D7）：禁言 / 拉黑 ----------
// 字段与校验规则与 users 页禁言/拉黑对话框同款（时长 5~10080 分钟、理由 2~500、MFA otp 可选）；
// 提交走既有 muteUser/blacklistUser（POST /api/v2/admin/users/{id}/mute、/ban，带幂等键），
// 失败（403 AUTH_MFA_REQUIRED、理由过短被服务端拒等）按服务端原话透传，绝不伪装成功。

type SanctionKind = 'MUTE' | 'BLACKLIST'

const MFA_NOTICE = t('admin.v2.users.mfaGateIntro') + t('admin.v2.users.mfaGateBody')

const sanctionVisible = ref(false)
const sanctionKind = ref<SanctionKind>('MUTE')
const sanctionDurationMinutes = ref(60)
const sanctionReason = ref('')
const sanctionOtpCode = ref('')
const sanctionSubmitting = ref(false)

// D7 处置按钮与端点权限解耦修正：本页挂的是 forum.contents，端点吃 users.act ——
// 没有该权限点的管理员看着按钮点下去只会吃 403，不如按有效权限点把按钮藏掉
// （权限未加载时按可见渲染，与全站 fail-open 口径一致；服务端仍是终审）。
const { has: hasPermission } = usePermissions()
const canSanction = computed(() => hasPermission('users.act'))
// 媒体预览同口径：短时效签名地址端点在 /admin/media/** 下统一吃 media.review；
// 没有该权限点的审核员看图只会整区静默失败，提前按权限点给出说明（fail-open 同全站口径）。
const canViewMedia = computed(() => hasPermission('media.review'))
/** 成功回执连同动作一起留在面板上（失败为 null）：处置是落了 operation_audit 的事实，要让后来者看见。 */
const sanctionApplied = ref<{ kind: SanctionKind; receipt: Schemas['AdminActionReceipt'] } | null>(null)

const SANCTION_LABEL: Record<SanctionKind, string> = {
  MUTE: t('admin.v2.users.actionMute'),
  BLACKLIST: t('admin.v2.users.actionBlacklist'),
}

const sanctionDialogTitle = computed(() => SANCTION_LABEL[sanctionKind.value] ?? '')

const sanctionReceiptText = computed(() => {
  const applied = sanctionApplied.value
  if (!applied) return ''
  return t('admin.v2.contentReview.sanctionApplied',
    { action: SANCTION_LABEL[applied.kind], receipt: receiptText(applied.receipt) })
})

/** 真实 authorId 只来自揭示回执（作者快照对匿名内容给的是别名 ID，不能拿来处置）。 */
function openSanction(kind: SanctionKind): void {
  if (!realIdentity.value?.authorId || sanctionSubmitting.value) return
  sanctionKind.value = kind
  sanctionReason.value = ''
  sanctionOtpCode.value = ''
  sanctionDurationMinutes.value = 60
  sanctionVisible.value = true
}

/**
 * 处置成功后刷新面板：重读详情与评论（治理事实可能已变），但保留已揭示的真实身份——
 * 再调一次揭示端点会多落一条 CONTENT_AUTHOR_REVEAL 审计，"刷新"不该付这个代价。
 */
async function refreshBodyDetail(): Promise<void> {
  const contentId = bodyRow.value?.id
  if (!contentId) return
  const seq = ++bodyRequestSeq
  try {
    const detail = await getAdminContent(contentId, { skipCache: true })
    if (seq !== bodyRequestSeq) return
    bodyRow.value = detail
    void loadComments(contentId)
    void loadHistory(contentId)
  } catch (cause) {
    // 刷新失败不打断成功态（处置回执已在手），只如实提示重读失败
    if (seq === bodyRequestSeq) ElMessage.warning(describeActionFailure(cause))
  }
}

async function confirmSanction(): Promise<void> {
  const target = realIdentity.value
  if (!target?.authorId || sanctionSubmitting.value) return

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
  sanctionSubmitting.value = true
  try {
    const receipt = sanctionKind.value === 'MUTE'
      ? await muteUser(target.authorId, { durationMinutes: sanctionDurationMinutes.value, ...body })
      : await blacklistUser(target.authorId, body)
    sanctionApplied.value = { kind: sanctionKind.value, receipt }
    sanctionVisible.value = false
    ElMessage.success(receiptText(receipt))
    await refreshBodyDetail()
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  } finally {
    sanctionSubmitting.value = false
  }
}

async function openBody(row: { contentId: string }): Promise<void> {
  const seq = ++bodyRequestSeq
  bodyVisible.value = true
  bodyLoading.value = true
  bodyError.value = ''
  bodyRow.value = null
  realIdentity.value = null
  realIdentityLoading.value = false
  sanctionApplied.value = null
  resetComments()
  history.value = []
  historyError.value = ''
  try {
    const detail = await getAdminContent(row.contentId, { skipCache: true })
    // 已被更新的请求取代（又点了别的行 / 深链变化）：整包丢弃，不覆盖当前行。
    if (seq !== bodyRequestSeq) return
    bodyRow.value = detail
    void loadComments(row.contentId)
    void loadHistory(row.contentId)
  } catch (cause) {
    if (seq !== bodyRequestSeq) return
    bodyError.value = describeActionFailure(cause)
  } finally {
    // 只有最新代次才能收起 loading；旧代次不得动新请求的加载态。
    if (seq === bodyRequestSeq) bodyLoading.value = false
  }
}

// ---------- 治理视角评论列表（2026-10-24）：正文可审、评论同样可审 ----------

const comments = ref<AdminCommentRow[]>([])
// P0-7（2026-11-06）：审核员直接删除违规评论——此前契约+后端已交付 adminDeleteComment
// 但本页只读，评论治理闭环缺最后一格（只能绕道举报裁决）。
const deletingCommentId = ref('')
const deleteCommentError = ref('')
const deleteCommentErrorText = ref('')

async function onDeleteComment(row: AdminCommentRow): Promise<void> {
  if (deletingCommentId.value) return
  // window.prompt 两处不合规：无 maxlength（契约 reason 2..500 在客户端完全没闸住）、
  // 失败分支把服务端错误吞成通用文案。改 ElMessageBox.prompt 把住边界并透传失败。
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
    return // 管理员取消输入：与其它 prompt 取消路径同语义，不发请求。
  }
  deletingCommentId.value = row.commentId
  deleteCommentError.value = ''
  deleteCommentErrorText.value = ''
  try {
    await adminDeleteComment(row.commentId, trimmed)
    row.status = 'DELETED'
    row.body = t('admin.v2.contentReview.commentBodyDeleted')
    ElMessage.success(t('admin.v2.contentReview.commentDeleteDone'))
  } catch (cause) {
    deleteCommentError.value = row.commentId
    deleteCommentErrorText.value = describeActionFailure(cause)
  } finally {
    deletingCommentId.value = ''
  }
}
const commentsLoading = ref(false)
const commentsError = ref('')
const commentsHasMore = ref(false)
const commentsNextCursor = ref('')
/** 与正文请求同一代次闸：快速切行时旧内容的评论不许灌进新抽屉。 */
let commentsRequestSeq = 0

function resetComments(): void {
  commentsRequestSeq += 1
  comments.value = []
  commentsError.value = ''
  commentsHasMore.value = false
  commentsNextCursor.value = ''
}

async function loadComments(contentId: string, cursor?: string): Promise<void> {
  const seq = ++commentsRequestSeq
  commentsLoading.value = true
  if (cursor === undefined) commentsError.value = ''
  try {
    const page = await listAdminContentComments(contentId,
      { ...(cursor ? { cursor } : {}), limit: 20 }, { skipCache: true })
    if (seq !== commentsRequestSeq) return
    comments.value = cursor ? [...comments.value, ...page.items] : page.items
    commentsHasMore.value = page.hasMore
    commentsNextCursor.value = page.nextCursor ?? ''
  } catch (cause) {
    if (seq !== commentsRequestSeq) return
    commentsError.value = describeActionFailure(cause)
  } finally {
    if (seq === commentsRequestSeq) commentsLoading.value = false
  }
}

function loadMoreComments(): void {
  const contentId = bodyRow.value?.id
  if (!contentId || !commentsHasMore.value) return
  void loadComments(contentId, commentsNextCursor.value)
}

// ---------- 处置记录（2026-11-28）：按目标查 operation_audit ----------

const history = ref<AuditLog[]>([])
const historyLoading = ref(false)
const historyError = ref('')
let historyRequestSeq = 0

/** 内容处置动作码 → 文案：复用动作标签表，未登记的码原样显示（不编造）。 */
const HISTORY_ACTION_KEY: Record<string, string> = {
  CONTENT_APPROVE: 'admin.v2.contentReview.approve',
  CONTENT_REJECT: 'admin.v2.contentReview.reject',
  CONTENT_TOP: 'admin.v2.contentReview.action.top',
  CONTENT_UNTOP: 'admin.v2.contentReview.action.untop',
  CONTENT_FOLD: 'admin.v2.contentReview.action.fold',
  CONTENT_UNFOLD: 'admin.v2.contentReview.action.unfold',
  CONTENT_HIDE: 'admin.v2.contentReview.action.delete',
  CONTENT_FORCE_DELETE: 'admin.v2.contentReview.action.delete',
  CONTENT_RESTORE: 'admin.v2.contentReview.action.restore',
  CONTENT_FEATURED: 'admin.v2.contentReview.action.featured',
  CONTENT_UNFEATURED: 'admin.v2.contentReview.action.unfeatured',
  CONTENT_AUTHOR_REVEAL: 'admin.v2.contentReview.revealRealIdentity',
}

function historyActionText(action: string): string {
  const key = HISTORY_ACTION_KEY[action]
  return key ? t(key) : action
}

function historyActionTag(action: string): TagType {
  if (action === 'CONTENT_RESTORE' || action === 'CONTENT_APPROVE') return 'success'
  if (action === 'CONTENT_HIDE' || action === 'CONTENT_FORCE_DELETE' || action === 'CONTENT_REJECT') return 'danger'
  return 'info'
}

async function loadHistory(contentId: string): Promise<void> {
  const seq = ++historyRequestSeq
  historyLoading.value = true
  historyError.value = ''
  try {
    const page = await listAuditLogs(
      { targetType: 'content', targetId: contentId, limit: 20 },
      { skipCache: true },
    )
    if (seq !== historyRequestSeq) return
    history.value = page.items
  } catch (cause) {
    if (seq !== historyRequestSeq) return
    historyError.value = describeActionFailure(cause)
  } finally {
    if (seq === historyRequestSeq) historyLoading.value = false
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

/**
 * 运营概况的待审卡深链：?contentId=… 打开那一条的正文抽屉。
 * 抽屉按 contentId 直读详情端点，所以即便那条不在当前分页里也能审——这才是"点进去就是这条帖"的意思。
 * route 缺失时（挂载器没装 router）走 undefined 分支不进抽屉：与 users 页那条 Unhandled 同形，
 * 判据在 spec 里补了 useRoute stub，不靠页面里加防御。
 */
function deepLinkContentId(): string {
  const raw = route?.query?.contentId
  const value = Array.isArray(raw) ? raw[0] : raw
  return typeof value === 'string' ? value.trim() : ''
}

function followContentDeepLink(): void {
  const contentId = deepLinkContentId()
  if (contentId !== '') void openBody({ contentId })
}

watch(() => route?.query?.contentId, followContentDeepLink)
onMounted(followContentDeepLink)

const dialogVisible = ref(false)
const activeRow = ref<ContentRow | null>(null)
const activeAction = ref<ContentAction | null>(null)
const reason = ref('')
const engagementAdjustmentVisible = ref(false)
const engagementLoading = ref(false)
const engagementSaving = ref(false)
const engagementTarget = ref<ContentRow | null>(null)
const engagementReason = ref('')
const engagementForm = ref({ actualReactionCount: 0, adjustment: 0, reactionCount: 0, revision: 0 })
/** 审核结果是否通知作者：默认发（契约缺省 true），管理员可在通过/拒绝时显式关闭。 */
const notifyAuthor = ref(true)

/** 裁决原因模板（论坛 F5 §7.2 第 2 条）。key 走 i18n，四种语言同源。 */
const reasonTemplates = [
  { key: 'spam', label: t('admin.v2.contentReview.reasonTplSpam') },
  { key: 'harass', label: t('admin.v2.contentReview.reasonTplHarass') },
  { key: 'illegal', label: t('admin.v2.contentReview.reasonTplIllegal') },
]

/**
 * 点选模板：**只追加、不覆盖**。管理员往往已写了半句取证说明，
 * 覆盖掉等于替用户做决定；追加则模板只省掉重复输入那部分。
 */
function applyReasonTemplate(key: string): void {
  const tpl = reasonTemplates.find((item) => item.key === key)
  if (!tpl) return
  const current = reason.value.trim()
  reason.value = current === '' ? tpl.label : `${current}；${tpl.label}`
}

const dialogTitle = computed(() => `${activeAction.value ? actionLabel(activeAction.value) : ''}`)

async function openEngagementAdjustment(row: ContentRow): Promise<void> {
  if (row.state !== 'PUBLISHED') {
    ElMessage.warning(t('admin.v2.contentReview.actionUnavailable'))
    return
  }
  engagementTarget.value = row
  engagementReason.value = ''
  engagementFocus.remember()
  engagementAdjustmentVisible.value = true
  engagementLoading.value = true
  try {
    const value = await getContentReactionAdjustment(row.contentId)
    engagementForm.value = {
      actualReactionCount: value.actualReactionCount,
      adjustment: value.adjustment,
      reactionCount: value.reactionCount,
      revision: value.revision,
    }
  } catch (error) {
    engagementAdjustmentVisible.value = false
    ElMessage.error(describeActionFailure(error))
  } finally {
    engagementLoading.value = false
  }
}

async function confirmEngagementAdjustment(): Promise<void> {
  const target = engagementTarget.value
  const form = engagementForm.value
  const reasonText = engagementReason.value.trim()
  if (!target || engagementSaving.value) return
  if (!Number.isSafeInteger(form.adjustment) || reasonText.length < 2 || reasonText.length > 500) {
    ElMessage.warning(t('admin.v2.comments.invalidAdjustment'))
    return
  }
  engagementSaving.value = true
  try {
    const result = await setContentReactionAdjustment(target.contentId, {
      adjustment: form.adjustment,
      expectedRevision: form.revision,
      reason: reasonText,
    })
    engagementForm.value = {
      actualReactionCount: result.actualReactionCount,
      adjustment: result.adjustment,
      reactionCount: result.reactionCount,
      revision: result.revision,
    }
    engagementAdjustmentVisible.value = false
    ElMessage.success(t('admin.v2.comments.adjustmentSaved', { auditId: result.auditLogId ?? '—' }))
  } catch (error) {
    ElMessage.error(describeActionFailure(error))
  } finally {
    engagementSaving.value = false
  }
}

function openAction(row: ContentRow, action: ContentAction): void {
  if (!actionsFor(row).includes(action)) {
    ElMessage.warning(t('admin.v2.contentReview.actionUnavailable'))
    return
  }
  actionFocus.remember()
  activeRow.value = row
  activeAction.value = action
  reason.value = ''
  notifyAuthor.value = true
  dialogVisible.value = true
}

async function confirm(): Promise<void> {
  const row = activeRow.value
  const action = activeAction.value
  if (!row || !action || list.phase.value === 'submitting') return

  const text = reason.value.trim()
  if (text.length < 2) {
    ElMessage.warning(t('admin.v2.contentReview.reasonTooShort'))
    return
  }
  if (text.length > 500) {
    ElMessage.warning(t('admin.v2.contentReview.reasonTooLong'))
    return
  }

  const body: Schemas['AdminContentModerationRequest'] = {
    contentId: row.contentId,
    action,
    reason: text,
    // 契约把 notifyAuthor 按 default:true 生成成了必填字段；非审核动作不消费它，
    // 一并发送 true，避免把无关开关的语义带进治理动作。
    notifyAuthor: isReviewAction(action) ? notifyAuthor.value : true,
  }
  const result = await list.runAction(() => moderateContent(body))
  if (!result.ok) {
    ElMessage.error(describeActionFailure(result.cause))
    return
  }
  dialogVisible.value = false
  activeRow.value = null
  activeAction.value = null
  ElMessage.success(receiptText(result.value))
  // 抽屉正开着且处置的就是它：抽屉内自刷新（动作集/状态随之变），列表照常重载。
  if (bodyVisible.value && bodyRow.value?.id === row.contentId) void refreshBodyDetail()
  await list.reload()
}

function receiptText(receipt: Schemas['AdminActionReceipt']): string {
  const audit = receipt.auditLogId ?? ''
  const parts = [t('admin.v2.contentReview.accepted', { state: actionReceiptStateText(receipt.state) })]
  if (receipt.message) parts.push(receipt.message)
  parts.push(audit === ''
    ? t('admin.v2.contentReview.auditMissing')
    : t('admin.v2.contentReview.auditRecorded', { auditId: audit }))
  return parts.join('；')
}

defineExpose({
  list,
  stateFilter,
  pinnedFilter,
  kindFilter,
  machineFilter,
  datePreset,
  dateRange,
  keywordFilter,
  appliedKeywordFilter,
  onDatePresetChange,
  onDateRangeChange,
  applyKeywordFilter,
  clearKeywordFilter,
  resetAllFilters,
  hasActiveFilters,
  CONTENT_STATE_DOMAIN,
  dialogVisible,
  activeRow,
  activeAction,
  reason,
  notifyAuthor,
  isReviewAction,
  reasonTemplates,
  applyReasonTemplate,
  bodyVisible,
  bodyRow,
  openBody,
  comments,
  commentsLoading,
  commentsError,
  commentsHasMore,
  loadComments,
  loadMoreComments,
  commentStateText,
  commentStateTag,
  realIdentity,
  realIdentityLoading,
  isAnonymousBodyAuthor,
  revealRealIdentity,
  isAnonAuthor,
  anonAvatarOf,
  personaName,
  sanctionVisible,
  sanctionKind,
  sanctionDurationMinutes,
  sanctionReason,
  sanctionOtpCode,
  sanctionSubmitting,
  sanctionApplied,
  sanctionDialogTitle,
  sanctionReceiptText,
  openSanction,
  confirmSanction,
  refreshBodyDetail,
  actionsFor,
  inlineActions,
  overflowActions,
  rowCommand,
  engagementAdjustmentVisible,
  engagementForm,
  engagementReason,
  openEngagementAdjustment,
  confirmEngagementAdjustment,
  flagText,
  buttonType,
  authorText,
  goAuthor,
  goBodyAuthor,
  machineText,
  machineTag,
  slaCell,
  visibilityText,
  visibilityTag,
  now,
  openAction,
  confirm,
  receiptText,
  selectedRows,
  onSelectionChange,
  batchDialogVisible,
  batchAction,
  batchReason,
  BATCH_ACTIONS,
  openBatchDialog,
  confirmBatch,
})

// ---- 翻页位置的 URL 持久化（2026-11-28 运营反馈：刷新不许跳回第一页）----
// page/limit 写进 ?page=&limit=，与 ?state/?contentId 深链共存（router.replace 不产生历史条目）。
// 刷新后先按 limit 重拉首页，再把游标续拉到目标页——向前翻是内存切片，代价只有向后续拉那几次。

function numericQuery(name: string): number {
  const raw = route?.query?.[name]
  const value = Array.isArray(raw) ? raw[0] : raw
  const parsed = typeof value === 'string' ? Number.parseInt(value, 10) : NaN
  return Number.isFinite(parsed) && parsed > 0 ? parsed : 0
}

const initialPage = numericQuery('page')
const initialLimit = numericQuery('limit')

/** 翻页/换页大小 → 同步 URL（非法值交给 composable 钳制，这里只负责写回地址栏）。 */
function syncPageQuery(): void {
  const query = { ...route.query }
  query.page = String(list.page.value)
  query.limit = String(list.limit.value)
  void router.replace({ query })
}

async function onPageChange(next: number): Promise<void> {
  await list.setPage(next)
  syncPageQuery()
}

async function onLimitChange(next: number): Promise<void> {
  await list.setLimit(next)
  syncPageQuery()
}

onMounted(async () => {
  // 首屏必须先落地（limit 生效 + 第一页游标在手），深链页码的续拉才有正确的 hasMore 链；
  // 并行发会撞出"setPage 在空列表上瞬间放弃、首屏回来只到第 1 页"的竞态。
  if (initialLimit > 0 && initialLimit !== list.limit.value) await list.setLimit(initialLimit)
  else await list.reload()
  if (initialPage > 1) await list.setPage(initialPage)
})
</script>

<style scoped>
.v2-content-review__bar {
  display: flex;
  align-items: center;
  gap: 12px;
}
.v2-content-review__title {
  font-weight: 600;
}
.v2-content-review__select {
  width: 140px;
}
.v2-content-review__note {
  margin: 0 0 8px;
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-content-review__phase {
  padding: 48px 0;
  text-align: center;
  color: var(--feige-text-secondary);
}
.v2-content-review__phase--error {
  color: var(--feige-danger-text);
}
.v2-content-review__noop {
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-content-review__noop--actions {
  margin-left: 6px;
}
/* 8 列合并后的通用两行排版：第一行主事实，第二行补充事实；补充行超长省略，完整值在 title。 */
.v2-content-review__title,
.v2-content-review__sub,
.v2-content-review__time > span {
  display: block;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  line-height: 18px;
}
.v2-content-review__title {
  color: var(--feige-text-primary);
  font-weight: 500;
  display: -webkit-box;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
  white-space: normal;
}
.v2-content-review__sub,
.v2-content-review__time-sub {
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-content-review__time {
  font-variant-numeric: tabular-nums;
}
/* 作者快照是「昵称（ID 前 8 位）」：昵称一长就折成两行，把整行撑到 61px。
   第一行强制单行省略，完整值在 title；匿名 persona 行同理。 */
.v2-content-review__author-line {
  display: block;
  overflow: hidden;
  white-space: nowrap;
}
.v2-content-review__author-link {
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  vertical-align: top;
}
.v2-content-review__anon {
  display: flex;
  align-items: center;
  gap: 4px;
  height: 20px;
  overflow: hidden;
  white-space: nowrap;
}
.v2-content-review__anon-name {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.v2-content-review__anon .el-tag,
.v2-content-review__anon-avatar {
  flex: 0 0 auto;
}
/* 行列里的标签压到 18px：状态 + 标志、机审 + SLA 各占两行仍能落在 52px 行高内。 */
.v2-content-review__table :deep(.el-tag) {
  height: 18px;
  padding: 0 5px;
  font-size: 11px;
  line-height: 16px;
}
/* 状态列：标志串紧跟状态标签一行，不再另起一段把行高撑到 62px。 */
.v2-content-review__flags {
  display: block;
  margin-top: 0;
  color: var(--feige-text-secondary);
  font-size: 12px;
  line-height: 18px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
/* 操作列（190px 单行）：链接式按钮只占文字宽度，面上留查看正文 + 两枚高频处置，其余进「更多操作」。 */
.v2-content-review__table :deep(.v2-content-review__actions-col .cell) {
  white-space: nowrap;
  word-break: keep-all;
  line-height: 1.4;
  padding: 6px 8px;
}
.v2-content-review__table :deep(.v2-content-review__actions-col .cell .el-button) {
  margin: 0 0 0 10px;
  padding: 0;
  font-size: 12px;
}
.v2-content-review__table :deep(.v2-content-review__actions-col .cell .el-button:first-child) {
  margin-left: 0;
}
.v2-content-review__dropdown-danger {
  color: var(--feige-danger-text);
}
.v2-content-review__comments { margin-top: 16px; }
.v2-content-review__comments-head { display: flex; align-items: center; gap: 8px; margin-bottom: 8px; }
.v2-content-review__comments-title { margin: 0; font-size: 14px; }
.v2-content-review__comments-more { display: flex; justify-content: center; padding-top: 8px; }
.v2-content-review__comment {
  padding: 8px 12px;
  border-radius: 6px;
  background: var(--feige-surface-2);
  margin-bottom: 8px;
}
.v2-content-review__comment--reply { margin-left: 24px; }
.v2-content-review__comment-meta {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12px;
  color: var(--feige-text-secondary);
  flex-wrap: wrap;
}
.v2-content-review__comment-author { color: var(--feige-text-primary); }
.v2-content-review__comment-author-link { font-size: 12px; }
.v2-content-review__comment-time { color: var(--feige-text-secondary); margin-left: auto; }
/* 抽屉内处置条（2026-11-28）：看着正文直接处置，动作随 moderationState 下发。 */
.v2-content-review__drawer-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin: 8px 0 4px;
}
/* 筛选按钮排（2026-11-28）：状态/置顶/类型/机审/作者各占一行，一击直达。 */
.v2-content-review__filters {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 8px;
}
.v2-content-review__filters-label {
  color: var(--feige-text-secondary);
  font-size: 12px;
  min-width: 56px;
}
.v2-content-review__author-input {
  width: 260px;
}
/* 处置记录（2026-11-28）：按目标查 operation_audit 的时间线行。 */
.v2-content-review__history { margin-top: 16px; }
.v2-content-review__history-row {
  padding: 8px 0;
  border-bottom: 1px solid var(--feige-border);
}
.v2-content-review__history-meta {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  font-size: 12px;
  color: var(--feige-text-secondary);
}
.v2-content-review__history-reason {
  margin: 4px 0 0;
  font-size: 13px;
  white-space: pre-wrap;
  word-break: break-word;
}
.v2-content-review__comment-body {
  margin: 4px 0 0;
  white-space: pre-wrap;
  word-break: break-word;
  font-size: 13px;
  line-height: 1.6;
}
.v2-content-review__more {
  display: flex;
  justify-content: center;
  padding-top: 12px;
}
.v2-content-review__body-title { margin: 0 0 8px; font-size: 15px; }
.v2-content-review__body-text { white-space: pre-wrap; word-break: break-word; line-height: 1.7; }
.v2-content-review__media { display: flex; flex-wrap: wrap; gap: 8px; margin-top: 12px; }
.v2-content-review__media-gate { color: var(--el-text-color-secondary); font-size: 12px; margin-top: 12px; }
.v2-content-review__media-item { width: 160px; height: 160px; border-radius: 8px; }
.v2-content-review__dialog-fact {
  margin: 0 0 12px;
  color: var(--feige-text-secondary);
  font-size: 13px;
}
.v2-content-review__dialog-note {
  margin: 8px 0 0;
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-content-review__real-id {
  margin: 8px 0 12px;
  padding: 12px 16px;
  background: var(--feige-warning-bg);
  border: 1px solid var(--feige-border-color);
  border-radius: 6px;
}
.v2-content-review__real-id-row {
  margin: 0 0 6px;
  font-size: 13px;
  color: var(--feige-text-primary);
}
.v2-content-review__real-id-label {
  display: inline-block;
  width: 80px;
  color: var(--feige-text-secondary);
}
/* 匿名 persona（卡通头像 + 昵称 + 「匿名」小标）行内排布：列表作者格/详情作者行/评论行共用 */
.v2-content-review__anon {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  margin-right: 6px;
  vertical-align: middle;
}
.v2-content-review__anon-avatar {
  width: 22px;
  height: 22px;
  border-radius: 50%;
  object-fit: cover;
  flex: none;
}
.v2-content-review__anon-avatar--lg {
  width: 36px;
  height: 36px;
}
.v2-content-review__anon-name {
  font-weight: 500;
  color: var(--feige-text-primary);
}
/* 揭示面板：persona 与真实身份并排两列 */
.v2-content-review__identity-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 12px;
}
.v2-content-review__identity-head {
  margin: 0 0 6px;
  font-size: 12px;
  color: var(--feige-text-secondary);
}
.v2-content-review__sanction-bar {
  display: flex;
  gap: 8px;
  margin: 8px 0;
}
.v2-content-review__batch-bar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 8px;
  padding: 8px 12px;
  background: var(--feige-surface-2);
  border-radius: 6px;
}
.v2-content-review__batch-count {
  margin-right: 8px;
  font-size: 13px;
  font-weight: 600;
}
.v2-content-review__alert {
  margin-bottom: 12px;
}

/* 2026-12-20 运营反馈：审核台在宽屏被全局 1600px 容器限制、筛选也没有分区。
   仅本页放开外层内容容器宽度（保留侧栏与主区 padding），并给筛选项做一块清晰面板。 */
:global(.layout-content-wrapper:has(.v2-content-review--wide)) {
  max-width: none;
}
.v2-content-review--wide {
  width: 100%;
}
.v2-content-review__filter-panel {
  display: flex;
  flex-direction: column;
  gap: 9px;
  margin: 4px 0 12px;
  padding: 12px 14px;
  border: 1px solid var(--feige-border, var(--el-border-color-lighter));
  border-radius: 10px;
  background: var(--el-fill-color-light);
}
.v2-content-review__filters {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.v2-content-review__filters-label {
  flex: 0 0 72px;
  min-width: 72px;
  color: var(--feige-text-secondary);
  font-size: 13px;
}
.v2-content-review__date-picker {
  width: 270px;
}
.v2-content-review__keyword-input {
  width: 300px;
}
.v2-content-review__filter-actions {
  display: flex;
  justify-content: flex-end;
}
@media (max-width: 900px) {
  .v2-content-review__filters-label {
    flex-basis: 100%;
  }
  .v2-content-review__date-picker,
  .v2-content-review__keyword-input {
    width: 100%;
  }
}
</style>
