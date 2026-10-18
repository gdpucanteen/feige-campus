<template>
  <div class="v2-errand">
    <el-card>
      <template #header>
        <div class="v2-errand__bar">
          <span class="v2-errand__title">{{ t('admin.v2.errand.workbench.title') }}</span>
          <el-radio-group v-model="activeTab">
            <el-radio-button value="orders">{{ t('admin.v2.errand.workbench.tabOrders') }}</el-radio-button>
            <el-radio-button value="rescue">{{ t('admin.v2.errand.workbench.tabRescue') }}</el-radio-button>
          </el-radio-group>
          <el-button :disabled="activeList.busy.value" @click="refreshActive">{{ t('admin.v2.common.refresh') }}</el-button>
        </div>
      </template>

      <p class="v2-errand__note">
        {{ t('admin.v2.errand.workbench.note') }}
      </p>

      <div v-if="activeTab === 'orders'" class="v2-errand__filters">
        <el-select v-model="stateFilter" class="v2-errand__state" filterable>
          <el-option :label="t('admin.v2.common.allStates')" value="" />
          <el-option v-for="value in ERRAND_STATE_DOMAIN" :key="value" :value="value"
                     :label="`${orderStateText(value)}（${value}）`" />
        </el-select>
        <el-select v-model="blockReasonFilter" class="v2-errand__reason" filterable>
          <el-option :label="t('admin.v2.errand.workbench.allBlockReasons')" value="" />
          <el-option v-for="value in ERRAND_BLOCK_REASON_DOMAIN" :key="value" :value="value"
                     :label="blockReasonText(value)" />
        </el-select>
        <el-select v-model="riskLevelFilter" class="v2-errand__select">
          <el-option :label="t('admin.v2.errand.workbench.allRiskLevels')" value="" />
          <el-option v-for="value in ERRAND_RISK_LEVEL_DOMAIN" :key="value" :value="value"
                     :label="riskLevelText(value)" />
        </el-select>
        <span class="v2-errand__switch">
          <el-switch v-model="disputeOpenOnly" /> {{ t('admin.v2.errand.workbench.disputeOpenOnly') }}
        </span>
        <span class="v2-errand__switch">
          <el-switch v-model="pendingConfirmationOnly" /> {{ t('admin.v2.errand.workbench.pendingConfirmationOnly') }}
        </span>
      </div>
      <div v-else class="v2-errand__filters">
        <el-select v-model="queueReason" class="v2-errand__reason" filterable>
          <el-option :label="t('admin.v2.errand.workbench.allBlockReasons')" value="" />
          <!-- 救援队列里没有"无阻断"的行：按 NONE 筛是一个必然空页，不提供这个选项 -->
          <el-option v-for="value in queueReasonOptions" :key="value" :value="value"
                     :label="blockReasonText(value)" />
        </el-select>
        <span class="v2-errand__note">{{ t('admin.v2.errand.workbench.rescueNote') }}</span>
      </div>

      <div v-if="activeList.phase.value === 'loading'" class="v2-errand__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="activeList.phase.value === 'error'" class="v2-errand__phase v2-errand__phase--error">
        <p>{{ activeList.errorText.value }}</p>
        <el-button @click="refreshActive">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <el-empty v-else-if="activeList.phase.value === 'empty'"
                :description="activeTab === 'orders' ? t('admin.v2.errand.workbench.emptyOrders') : t('admin.v2.errand.workbench.emptyRescue')" />

      <template v-else>
        <el-table :data="activeList.rows.value" class="v2-errand__table" @row-click="openDetail">
          <el-table-column :label="t('admin.v2.errand.workbench.colOrderNo')" min-width="150">
            <template #default="{ row }">{{ asRow(row).orderNo }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colState')" width="130">
            <template #default="{ row }">
              <el-tag :type="orderStateTag(asRow(row).state)">{{ orderStateText(asRow(row).state) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.errand.workbench.colCompletionMethod')" width="130">
            <template #default="{ row }">
              <el-tag v-if="asRow(row).completionMethod" :type="completionMethodTag(asRow(row).completionMethod)">
                {{ completionMethodText(asRow(row).completionMethod) }}
              </el-tag>
              <span v-else>—</span>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.errand.workbench.colBlockReason')" width="120">
            <template #default="{ row }">
              <el-tag :type="blockReasonTag(asRow(row).blockReason)">{{ blockReasonText(asRow(row).blockReason) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.errand.workbench.colRisk')" width="90">
            <template #default="{ row }">
              <el-tag :type="riskLevelTag(asRow(row).riskLevel)">{{ riskLevelText(asRow(row).riskLevel) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.errand.workbench.colDispute')" width="100">
            <template #default="{ row }">{{ disputeStatusText(asRow(row).disputeStatus) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.errand.workbench.colReward')" width="100">
            <template #default="{ row }">{{ formatMoneyMinor(asRow(row).rewardAmountMinor, asRow(row).currency) }}</template>
          </el-table-column>
          <el-table-column v-if="activeTab === 'rescue'" :label="t('admin.v2.errand.workbench.colWaited')" width="110">
            <template #default="{ row }">{{ elapsedText(asRow(row).createdAt, nowTick) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.errand.workbench.colAutoCompleteCountdown')" min-width="130">
            <template #default="{ row }">
              <span v-if="asRow(row).autoCompleteDeadlineAt">{{ t('admin.v2.errand.workbench.remaining') }} {{ remainingText(asRow(row).autoCompleteDeadlineAt, nowTick) }}</span>
              <span v-else>—</span>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colCreatedAt')" min-width="130">
            <template #default="{ row }">{{ formatRfc3339(asRow(row).createdAt) }}</template>
          </el-table-column>
        </el-table>

        <div v-if="activeList.hasMore.value" class="v2-errand__more">
          <el-button :loading="activeList.loadingMore.value" @click="activeList.loadMore()">{{ t('admin.v2.common.loadMore') }}</el-button>
        </div>
      </template>
    </el-card>

    <el-drawer v-model="drawerVisible" size="640px" :title="t('admin.v2.errand.workbench.drawerTitle')">
      <div v-if="detailPhase === 'loading'" class="v2-errand__phase">{{ t('admin.v2.errand.workbench.detailLoading') }}</div>
      <div v-else-if="detailPhase === 'error'" class="v2-errand__phase v2-errand__phase--error">
        <p>{{ detailErrorText }}</p>
        <el-button :disabled="submitting" @click="reopenDetail">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <el-empty v-else-if="detailPhase === 'empty' || !detail" :description="t('admin.v2.errand.workbench.detailEmpty')" />
      <template v-else>
        <el-descriptions :column="2" border :title="t('admin.v2.errand.workbench.sectionBasic')">
          <el-descriptions-item :label="t('admin.v2.errand.workbench.colOrderNo')">{{ detail.orderNo }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.common.colState')">
            <el-tag :type="orderStateTag(detail.state)">{{ orderStateText(detail.state) }}</el-tag>
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.workbench.colCompletionMethod')">
            <el-tag v-if="detail.completionMethod" :type="completionMethodTag(detail.completionMethod)">
              {{ completionMethodText(detail.completionMethod) }}
            </el-tag>
            <span v-else>{{ t('admin.v2.errand.workbench.notCompleted') }}</span>
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.workbench.colCloseKind')">
            {{ detail.closeKind ? closeKindText(detail.closeKind) : t('admin.v2.errand.workbench.cancelOnly') }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.workbench.colBlockReason')">
            <el-tag :type="blockReasonTag(detail.blockReason)">{{ blockReasonText(detail.blockReason) }}</el-tag>
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.workbench.colRiskLevel')">
            <el-tag :type="riskLevelTag(detail.riskLevel)">{{ riskLevelText(detail.riskLevel) }}</el-tag>
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.workbench.colDisputeStatus')">{{ disputeStatusText(detail.disputeStatus) }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.workbench.colReward')">{{ formatMoneyMinor(detail.rewardAmountMinor, detail.currency) }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.workbench.publisher')">
            {{ detail.publisherId }}
            <el-button size="small" text type="primary"
                       @click="openProfile('publisher')">{{ t('admin.v2.errand.workbench.profile') }}</el-button>
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.workbench.rider')">
            {{ detail.riderId ?? t('admin.v2.errand.workbench.notAccepted') }}
            <el-button v-if="detail.riderId" size="small" text type="primary"
                       @click="openProfile('rider')">{{ t('admin.v2.errand.workbench.profile') }}</el-button>
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.common.colCreatedAt')">{{ formatRfc3339(detail.createdAt) }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.workbench.requiredDelivery')">
            <template v-if="detail.serviceWindowEnd">{{ formatRfc3339(detail.serviceWindowEnd) }}</template>
            <template v-else>{{ t('admin.v2.errand.workbench.legacyOrderAbsent') }}</template>
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.workbench.deliveredAt')">{{ formatRfc3339(detail.deliveredAt) || '—' }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.workbench.completedAt')">{{ formatRfc3339(detail.completedAt) || '—' }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.workbench.autoCompleteDeadline')">
            <template v-if="detail.autoCompleteDeadlineAt">
              {{ formatRfc3339(detail.autoCompleteDeadlineAt) }}
              （{{ t('admin.v2.errand.workbench.remaining') }} {{ remainingText(detail.autoCompleteDeadlineAt, nowTick) }}）
            </template>
            <template v-else>—</template>
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.workbench.optimisticVersion')">{{ detail.version }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.workbench.orderIdLabel')">{{ detail.id }}</el-descriptions-item>
        </el-descriptions>

        <!-- V74 物品与路线事实（跑腿单的处置上下文：送的是什么、从哪到哪、值多少） -->
        <h4 class="v2-errand__section">{{ t('admin.v2.errand.workbench.sectionItemRoute') }}</h4>
        <el-descriptions :column="2" border>
          <el-descriptions-item :label="t('admin.v2.errand.workbench.pickupPoint')">{{ detail.pickupPoint ?? '—' }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.workbench.deliverToPoint')">{{ detail.deliverToPoint ?? '—' }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.workbench.itemType')">
            <template v-if="detail.itemType">{{ errandItemTypeText(detail.itemType) }}</template>
            <template v-else>—</template>
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.workbench.itemDescription')">{{ detail.itemDescription ?? '—' }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.workbench.itemValue')">
            <template v-if="detail.itemValueMinor != null">
              {{ formatMoneyMinor(detail.itemValueMinor, detail.currency) }}{{ t('admin.v2.errand.workbench.itemValueHint') }}
            </template>
            <template v-else>{{ t('admin.v2.errand.workbench.notDeclared') }}</template>
          </el-descriptions-item>
        </el-descriptions>

        <h4 class="v2-errand__section">{{ t('admin.v2.errand.workbench.sectionEvidence') }}</h4>
        <p v-if="detail.evidence.length === 0" class="v2-errand__note">{{ t('admin.v2.errand.workbench.evidenceEmpty') }}</p>
        <div v-for="group in evidenceGroups" :key="group.stage" class="v2-errand__evidence">
          <strong>{{ evidenceStageText(group.stage) }}</strong>
          <div v-for="item in group.items" :key="item.evidenceId" class="v2-errand__evidence-item">
            <el-tag :type="evidenceStatusTag(item.status)">{{ evidenceStatusText(item.status) }}</el-tag>
            <span v-if="item.rejectReason" class="v2-errand__reject">{{ t('admin.v2.errand.workbench.rejectReasonLabel') }}{{ item.rejectReason }}</span>
            <span>mediaId {{ item.mediaId }}</span>
            <span>{{ t('admin.v2.errand.workbench.uploadedBy') }} {{ item.uploadedBy ?? '—' }}</span>
            <span>{{ t('admin.v2.errand.workbench.capturedAt') }} {{ formatRfc3339(item.capturedAt) || t('admin.v2.errand.workbench.neverSubmitted') }}</span>
            <span>{{ t('admin.v2.errand.workbench.registeredAt') }} {{ formatRfc3339(item.createdAt) }}</span>
          </div>
        </div>

        <h4 class="v2-errand__section">{{ t('admin.v2.errand.workbench.colDispute') }}</h4>
        <el-descriptions :column="1" border>
          <el-descriptions-item :label="t('admin.v2.common.colState')">{{ disputeStatusText(detail.dispute.status) }}
            <span v-if="detail.dispute.kind">（{{ detail.dispute.kind === 'AWAITING_CONFIRMATION' ? t('admin.v2.errand.workbench.awaitingConfirmation') : t('admin.v2.errand.workbench.postSalePeriod') }}）</span>
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.workbench.category')">{{ detail.dispute.category ?? '—' }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.workbench.description')">{{ detail.dispute.description ?? '—' }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.workbench.decisionResult')">{{ detail.dispute.resolution ?? t('admin.v2.errand.workbench.notDecided') }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.workbench.openedAt')">{{ formatRfc3339(detail.dispute.openedAt) || '—' }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.workbench.resolvedAt')">{{ formatRfc3339(detail.dispute.resolvedAt) || '—' }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.workbench.decidedBy')">{{ detail.dispute.resolvedBy ?? '—' }}</el-descriptions-item>
        </el-descriptions>

        <h4 class="v2-errand__section">{{ t('admin.v2.errand.workbench.sectionLocation') }}</h4>
        <el-descriptions :column="2" border>
          <el-descriptions-item :label="t('admin.v2.common.colState')">
            <el-tag :type="locationStatusTag(detail.location.status)">{{ locationStatusText(detail.location.status) }}</el-tag>
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.workbench.anomalyReason')">{{ detail.location.anomalyReason ?? '—' }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.workbench.displayCoords')">
            {{ detail.location.displayLatitude ?? '—' }} / {{ detail.location.displayLongitude ?? '—' }}
            {{ t('admin.v2.errand.workbench.displayCoordsHint') }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.workbench.locationConsent')">{{ detail.location.consented === true ? t('admin.v2.errand.workbench.consented') : t('admin.v2.errand.workbench.noConsent') }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.workbench.lastReport')">{{ formatRfc3339(detail.location.lastReportAt) || '—' }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.workbench.firstCapture')">{{ formatRfc3339(detail.location.firstCapturedAt) || '—' }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.workbench.retentionExpiry')">{{ formatRfc3339(detail.location.retentionExpiresAt) || '—' }}</el-descriptions-item>
        </el-descriptions>

        <h4 class="v2-errand__section">{{ t('admin.v2.errand.workbench.sectionContactWindow') }}</h4>
        <el-descriptions :column="1" border>
          <el-descriptions-item :label="t('admin.v2.errand.workbench.window')">
            <template v-if="detail.phoneWindow">
              {{ formatRfc3339(detail.phoneWindow.visibleUntil) || t('admin.v2.errand.workbench.closed') }}
              <span v-if="detail.phoneWindow.hiddenReason">；{{ detail.phoneWindow.hiddenReason }}</span>
            </template>
            <template v-else>{{ t('admin.v2.errand.workbench.neverOpened') }}</template>
          </el-descriptions-item>
        </el-descriptions>

        <h4 class="v2-errand__section">{{ t('admin.v2.errand.workbench.sectionReceipt') }}</h4>
        <el-descriptions :column="2" border>
          <el-descriptions-item :label="t('admin.v2.errand.workbench.attemptCount')">
            {{ detail.receipt ? `${detail.receipt.attempts} / ${detail.receipt.maxAttempts}` : '—' }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.workbench.lockedUntil')">{{ formatRfc3339(detail.receipt?.lockedUntil) || t('admin.v2.errand.workbench.notLocked') }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.workbench.adminResetCount')">{{ detail.receipt ? detail.receipt.resetCount : '—' }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.workbench.protectionFact')">
            {{ detail.receipt ? t('admin.v2.errand.workbench.active') : t('admin.v2.errand.workbench.inactive') }}
          </el-descriptions-item>
        </el-descriptions>

        <el-alert v-if="contactResult" class="v2-errand__alert" type="success" :closable="false">
          <template #title>
            {{ t('admin.v2.errand.workbench.auditedTitle', { id: contactResult.auditLogId, at: formatRfc3339(contactResult.occurredAt) }) }}
          </template>
          <p class="v2-errand__contact-phone">
            {{ contactResultText(contactResult) }}
            <span v-if="contactResult.phone !== undefined">（{{ contactResult.masked ? t('admin.v2.errand.workbench.serverMasked') : t('admin.v2.errand.workbench.plaintextOnce') }}）</span>
          </p>
        </el-alert>

        <div class="v2-errand__actions">
          <el-button type="danger" :disabled="submitting || detail.receipt === null"
                     @click="openReset">{{ t('admin.v2.errand.workbench.resetReceiptCode') }}</el-button>
          <el-button type="warning" :disabled="submitting"
                     @click="openContact">{{ t('admin.v2.errand.workbench.viewContact') }}</el-button>
          <span v-if="submitting" class="v2-errand__note">{{ t('admin.v2.errand.workbench.submitting') }}</span>
        </div>
      </template>
    <!-- 用户跑腿档案（E09）：敏感读取（reason 必填进审计），只含脱敏号 -->
    <el-dialog v-model="profileVisible" :title="t('admin.v2.errand.workbench.profileTitle')" width="520px" append-to-body>
      <div v-if="profileLoading">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="profileError" class="v2-errand__phase v2-errand-config__error">{{ profileError }}</div>
      <template v-else-if="profile">
        <el-descriptions :column="2" border>
          <el-descriptions-item :label="t('admin.v2.errand.workbench.user')">{{ profile.userId }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.workbench.handle')">{{ profile.handle ?? '—' }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.workbench.phoneLabel')">{{ profile.maskedPhone ?? t('admin.v2.errand.workbench.notBound') }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.workbench.rider')">{{ profile.rider ? profile.rider.state : t('admin.v2.errand.workbench.notRider') }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.workbench.publishedCount')">{{ profile.errandStats.publishedCount }} {{ t('admin.v2.errand.workbench.unitOrder') }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.workbench.riddenCount')">{{ profile.errandStats.riddenCount }} {{ t('admin.v2.errand.workbench.unitOrder') }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.workbench.completedAsPublisher')">{{ profile.errandStats.completedAsPublisher }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.workbench.completedAsRider')">{{ profile.errandStats.completedAsRider }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.workbench.disputesOpened')">{{ profile.errandStats.disputesOpened }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.workbench.auditedAt')">{{ profile.auditedAt }}</el-descriptions-item>
        </el-descriptions>
        <p class="v2-errand__note">{{ t('admin.v2.errand.workbench.profileNote') }}</p>
      </template>
      <template #footer>
        <el-button @click="profileVisible = false">{{ t('admin.v2.common.close') }}</el-button>
      </template>
    </el-dialog>
    </el-drawer>

    <el-dialog v-model="resetDialogVisible" :title="t('admin.v2.errand.workbench.resetDialogTitle')" width="520px">
      <p class="v2-errand__dialog-fact">
        {{ detail?.orderNo }} · {{ orderStateText(detail?.state) }} ·
        {{ t('admin.v2.errand.workbench.failedCount') }} {{ detail?.receipt?.attempts ?? '—' }}/{{ detail?.receipt?.maxAttempts ?? '—' }} {{ t('admin.v2.errand.workbench.unitAttempt') }}
      </p>
      <el-form>
        <el-form-item :label="t('admin.v2.errand.workbench.approvalIdLabel')">
          <el-input v-model="resetApprovalId" :placeholder="t('admin.v2.errand.workbench.approvalHint')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.errand.workbench.resetReason')">
          <el-input v-model="resetReason" type="textarea" :rows="3" maxlength="500" show-word-limit
                    :placeholder="t('admin.v2.errand.workbench.reasonPlaceholder')" />
        </el-form-item>
      </el-form>
      <p class="v2-errand__dialog-note">
        {{ t('admin.v2.errand.workbench.resetNote') }}
      </p>
      <template #footer>
        <el-button :disabled="submitting" @click="resetDialogVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :disabled="submitting" @click="confirmReset">{{ t('admin.v2.errand.workbench.confirmReset') }}</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="contactDialogVisible" :title="t('admin.v2.errand.workbench.viewContact')" width="520px">
      <p class="v2-errand__dialog-fact">{{ detail?.orderNo }} · {{ orderStateText(detail?.state) }}</p>
      <el-form>
        <el-form-item :label="t('admin.v2.errand.workbench.contactParty')">
          <el-radio-group v-model="contactParty">
            <el-radio value="publisher">{{ t('admin.v2.errand.workbench.publisher') }}</el-radio>
            <el-radio value="rider" :disabled="!detail?.riderId">{{ t('admin.v2.errand.workbench.rider') }}{{ detail?.riderId ? '' : t('admin.v2.errand.workbench.notAcceptedCompact') }}</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item :label="t('admin.v2.errand.workbench.contactReason')">
          <el-input v-model="contactReason" type="textarea" :rows="3" maxlength="200" show-word-limit
                    :placeholder="t('admin.v2.errand.workbench.contactReasonPlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.errand.workbench.approvalIdLabel')">
          <el-input v-model="contactApprovalId" :placeholder="t('admin.v2.errand.workbench.approvalOptionalHint')" />
        </el-form-item>
      </el-form>
      <p class="v2-errand__dialog-note">
        {{ t('admin.v2.errand.workbench.contactNote') }}
      </p>
      <template #footer>
        <el-button :disabled="submitting" @click="contactDialogVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :disabled="submitting" @click="confirmContact">{{ t('admin.v2.errand.workbench.confirmView') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
/**
 * V2 跑腿工作台：订单筛选列表 + 救援队列 + 单单处置抽屉 + 两个敏感动作。
 *
 * 服务端事实（出处 server-v2/feige-web/.../admin/V2AdminErrandController.java，读码核对）：
 *  - 五枚订单筛选参数（state/blockReason/riskLevel/disputeOpen/pendingConfirmation；完成方式与 state 一一对应，不设冗余筛选）
 *    全部被处理器读进 AdminListFilter，救援队列的 reason 同理 —— 所以本页只有服务端筛选，
 *    没有本地谓词，改条件必须重打服务端（useCursorList 的 server 模式）。
 *  - 救援队列行上恒有 blockReason != NONE；按 NONE 筛是一个必然空页，下拉不提供这个选项。
 *  - 重置收货码的 approvalId 在服务端是强制的（requireApprovalRef 缺位 409），契约把它标成可选
 *    只是"形状上收得下"；本页按必填校验，不让管理员白跑一次 409。
 *  - 收货码事实只有计数与锁定（attempts/maxAttempts/lockedUntil/resetCount），哈希/密文/明文
 *    在应用服务投影层就不存在 —— 界面明示"码值不可见"，不提供任何码值输入框。
 *  - 联系方式查看是敏感读：手机号只出现在那一次响应体；auditLogId 必须回显（"已审计"的证据），
 *    phone 缺席是事实（该方手机号缺失或策略隐藏），如实呈现不伪装成功。
 *  - 行与详情都**没有** serverTime：倒计时/队列年龄只能用浏览器时钟折算，页面顶部有声明。
 *
 * 状态机五态：两张列表各自由 useCursorList 提供 loading/empty/error/success/submitting；
 * 详情抽屉复用 loading/empty/error/success，动作期（activeAction 非空）即 submitting ——
 * 动作进行中按住抽屉与刷新控件，防止同一幂等键被点成两次。
 *
 * i18n：模板文本/静态属性走 t()（admin.v2.errand.workbench.* + admin.v2.common.*）；
 * 脚本侧动态提示（boxConfirm/ElMessage）与域状态文案（orderStateText 等）沿用中文约定。
 */
import { computed, onMounted, onUnmounted, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  getAdminErrandOrder,
  getAdminUserErrandProfile,
  listAdminErrandOrders,
  listErrandRescueQueue,
  resetErrandReceiptCode,
  viewAdminErrandContact,
  type AdminErrandContactView,
  type AdminErrandOrderDetail,
  type AdminErrandOrderRow,
} from '../../api/admin'
import {
  ERRAND_BLOCK_REASON_DOMAIN,
  ERRAND_RISK_LEVEL_DOMAIN,
  ERRAND_STATE_DOMAIN,
  actionReceiptStateText,
  blockReasonTag,
  blockReasonText,
  closeKindText,
  completionMethodTag,
  completionMethodText,
  disputeStatusText,
  elapsedText,
  evidenceStageText,
  evidenceStatusTag,
  evidenceStatusText,
  errandItemTypeText,
  formatMoneyMinor,
  formatRfc3339,
  locationStatusTag,
  locationStatusText,
  orderStateTag,
  orderStateText,
  remainingText,
  riskLevelTag,
  riskLevelText,
} from '../shared/format'
import { describeActionFailure, describeLoadFailure } from '../shared/errors'
import { useCursorList, type CursorList } from '../shared/useCursorList'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'

const { t } = useI18n()

type Schemas = components['schemas']
type ErrandState = Extract<Schemas['AdminOrderState'], Schemas['ErrandOrderState']>
type CompletionMethod = Schemas['ErrandCompletionMethod']
type BlockReason = Schemas['ErrandAutoCompletionBlockReason']
type RiskLevel = Schemas['ErrandRiskLevel']

/** 订单表筛选：六枚参数全部服务端消费，缺省一律 undefined（不发空串）。 */
interface OrderFilters {
  state?: ErrandState
  completionMethod?: CompletionMethod
  blockReason?: BlockReason
  riskLevel?: RiskLevel
  disputeOpen?: boolean
  pendingConfirmation?: boolean
}

const activeTab = ref<'orders' | 'rescue'>('orders')

const stateFilter = ref<'' | ErrandState>('')
const blockReasonFilter = ref<'' | BlockReason>('')
const riskLevelFilter = ref<'' | RiskLevel>('')
const disputeOpenOnly = ref(false)
const pendingConfirmationOnly = ref(false)

const orders = useCursorList<AdminErrandOrderRow, OrderFilters>({
  fetchPage: (query) => listAdminErrandOrders(query),
  filter: () => ({
    state: stateFilter.value === '' ? undefined : stateFilter.value,
    blockReason: blockReasonFilter.value === '' ? undefined : blockReasonFilter.value,
    riskLevel: riskLevelFilter.value === '' ? undefined : riskLevelFilter.value,
    disputeOpen: disputeOpenOnly.value || undefined,
    pendingConfirmation: pendingConfirmationOnly.value || undefined,
  }),
})

// 救援队列懒加载：切到该页签时才打第一枪，避免挂载即双请求。
const queueStarted = ref(false)
const queueReason = ref<'' | BlockReason>('')
const queue = useCursorList<AdminErrandOrderRow, { blockReason?: BlockReason }>({
  fetchPage: (query) => listErrandRescueQueue(query),
  filter: () => ({ blockReason: queueReason.value === '' ? undefined : queueReason.value }),
})

const queueReasonOptions = computed(() => ERRAND_BLOCK_REASON_DOMAIN.filter((value) => value !== 'NONE'))

const activeList = computed<CursorList<AdminErrandOrderRow>>(() => (activeTab.value === 'rescue' ? queue : orders))

/** 六枚筛选都进了 SQL ⇒ 改任何一枚都要重新打服务端（游标属于旧条件，本地续翻只会错页）。 */
watch([stateFilter, blockReasonFilter, riskLevelFilter, disputeOpenOnly, pendingConfirmationOnly],
  () => void orders.reload())
watch(queueReason, () => void queue.reload())
watch(activeTab, (tab) => {
  if (tab === 'rescue' && !queueStarted.value) {
    queueStarted.value = true
    void queue.reload()
  }
})

function refreshActive(): void {
  void activeList.value.reload()
}

function asRow(row: unknown): AdminErrandOrderRow {
  return row as AdminErrandOrderRow
}

// ---------------------------------------------------------------- 倒计时（浏览器时钟，仅参考）

/** 30 秒一跳只驱动重渲染；换算本身在 format.ts 的纯函数里。 */
const nowTick = ref(Date.now())
let ticker: ReturnType<typeof setInterval> | null = null
onMounted(() => {
  ticker = setInterval(() => { nowTick.value = Date.now() }, 30_000)
  void orders.reload()
})
onUnmounted(() => {
  if (ticker !== null) clearInterval(ticker)
})

// ---------------------------------------------------------------- 详情抽屉

type DetailPhase = 'idle' | 'loading' | 'empty' | 'error' | 'success'

const drawerVisible = ref(false)
const detailPhase = ref<DetailPhase>('idle')
const detailErrorText = ref('')
const detail = shallowRef<AdminErrandOrderDetail | null>(null)
const activeOrderId = ref('')
const activeAction = ref<null | 'reset' | 'contact'>(null)
const submitting = computed(() => activeAction.value !== null)

/** 证据按阶段分组（PICKUP/DELIVERY），组内保持服务端顺序。 */
const evidenceGroups = computed(() => {
  const items = detail.value?.evidence ?? []
  const groups: { stage: 'PICKUP' | 'DELIVERY'; items: Schemas['ErrandEvidenceItem'][] }[] = []
  for (const stage of ['PICKUP', 'DELIVERY'] as const) {
    const own = items.filter((item) => item.stage === stage)
    if (own.length > 0) groups.push({ stage, items: own })
  }
  return groups
})

function openDetail(row: AdminErrandOrderRow): void {
  activeOrderId.value = row.id
  contactResult.value = null
  drawerVisible.value = true
  void loadDetail(row.id)
}

function reopenDetail(): void {
  if (activeOrderId.value !== '') void loadDetail(activeOrderId.value)
}

async function loadDetail(orderId: string): Promise<void> {
  detailPhase.value = 'loading'
  detailErrorText.value = ''
  detail.value = null
  try {
    detail.value = await getAdminErrandOrder(orderId)
    detailPhase.value = 'success'
  } catch (cause) {
    detailErrorText.value = describeLoadFailure(cause)
    detailPhase.value = 'error'
  }
}

// ---------------------------------------------------------------- 敏感动作一：重置收货码

const resetDialogVisible = ref(false)
const resetApprovalId = ref('')
const resetReason = ref('')

function openReset(): void {
  resetApprovalId.value = ''
  resetReason.value = ''
  resetDialogVisible.value = true
}

/** 校验顺序即"先挡住必然 400/409 的那一类"：审批单 → 理由长度（进审计，与服务端下限同源）。 */
function prepareReset(): { ok: true; body: Schemas['AdminErrandReceiptResetRequest'] } | { ok: false; warning: string } {
  const approval = resetApprovalId.value.trim()
  if (approval === '') {
    return { ok: false as const, warning: '重置收货码必须携带审批单 approvalId（服务端缺位即 409，本页不发这种请求）' }
  }
  const text = resetReason.value.trim()
  if (text.length < 2) return { ok: false as const, warning: '重置理由至少 2 个字符（进操作审计）' }
  if (text.length > 500) return { ok: false as const, warning: '重置理由最长 500 个字符' }
  return { ok: true as const, body: { reason: text, approvalId: approval } }
}

async function confirmReset(): Promise<void> {
  if (!detail.value || submitting.value) return
  const prepared = prepareReset()
  if (!prepared.ok) {
    ElMessage.warning(prepared.warning)
    return
  }
  const confirmed = await boxConfirm('重置收货码',
    `确认重置订单 ${detail.value.orderNo} 的收货码？旧码立即作废，新码仅下单用户本人可见（管理端收不到码值）。`)
  if (!confirmed) return
  activeAction.value = 'reset'
  try {
    const receipt = await resetErrandReceiptCode(detail.value.id, prepared.body)
    resetDialogVisible.value = false
    ElMessage.success(receiptText(receipt))
    await Promise.all([reloadDetailQuietly(), refreshActive()])
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  } finally {
    activeAction.value = null
  }
}

// ---------------------------------------------------------------- 敏感动作二：查看联系方式

const contactDialogVisible = ref(false)
const contactParty = ref<'publisher' | 'rider'>('publisher')
const contactReason = ref('')
const contactApprovalId = ref('')
const contactResult = shallowRef<AdminErrandContactView | null>(null)

// ------------------------------------------------------------------ 用户档案（E09）
const profileVisible = ref(false)
const profileLoading = ref(false)
const profileError = ref('')
const profile = shallowRef<Schemas['AdminErrandUserProfile'] | null>(null)

async function openProfile(party: 'publisher' | 'rider'): Promise<void> {
  const order = detail.value
  if (!order) return
  const userId = party === 'rider' ? order.riderId : order.publisherId
  if (!userId) return
  // 理由模板化：服务端还会把它写进 ERRAND_PROFILE_VIEW 审计（2~200 字）
  const reason = `处置订单 ${order.orderNo} 时查看${party === 'rider' ? '骑手' : '发布者'}档案`
  profileVisible.value = true
  profileLoading.value = true
  profileError.value = ''
  profile.value = null
  try {
    profile.value = await getAdminUserErrandProfile(userId, { reason })
  } catch (error) {
    profileError.value = error instanceof Error ? error.message : String(error)
  } finally {
    profileLoading.value = false
  }
}

function openContact(): void {
  contactParty.value = 'publisher'
  contactReason.value = ''
  contactApprovalId.value = ''
  contactDialogVisible.value = true
}

function prepareContact(): { ok: true; body: Schemas['AdminErrandContactViewRequest'] } | { ok: false; warning: string } {
  const order = detail.value
  if (!order) return { ok: false as const, warning: '未选中订单' }
  const userId = contactParty.value === 'rider' ? order.riderId : order.publisherId
  if (!userId) return { ok: false as const, warning: '该订单没有骑手事实（未接单），只能查看发布者' }
  const text = contactReason.value.trim()
  if (text.length < 2) return { ok: false as const, warning: '查看理由至少 2 个字符（进操作审计）' }
  if (text.length > 200) return { ok: false as const, warning: '查看理由最长 200 个字符' }
  const approval = contactApprovalId.value.trim()
  const body: Schemas['AdminErrandContactViewRequest'] = { userId, reason: text }
  if (approval !== '') body.approvalId = approval
  return { ok: true as const, body }
}

async function confirmContact(): Promise<void> {
  if (!detail.value || submitting.value) return
  const prepared = prepareContact()
  if (!prepared.ok) {
    ElMessage.warning(prepared.warning)
    return
  }
  const confirmed = await boxConfirm('敏感查看联系方式',
    `确认查看订单 ${detail.value.orderNo} 参与方的联系方式？本次查看将写入操作审计（auditLogId 会回显）。`)
  if (!confirmed) return
  activeAction.value = 'contact'
  try {
    contactResult.value = await viewAdminErrandContact(detail.value.id, prepared.body)
    contactDialogVisible.value = false
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  } finally {
    activeAction.value = null
  }
}

/**
 * phone 缺席是事实不是失败：hidden=true 是策略拒绝，否则按"该方手机号事实缺失"呈现。
 * 两种情况审计都落了（auditLogId 在场），所以提示写"已审计"而不是"查看失败"。
 */
function contactResultText(view: AdminErrandContactView): string {
  if (view.phone === undefined) {
    return view.hidden ? '策略隐藏：服务端未下发号码' : '服务端未返回号码（该方手机号事实缺失）'
  }
  return view.phone
}

// ---------------------------------------------------------------- 回执与公共

/** NO_OP 是同键重放，必须显式说出来，不能读成"已执行"。 */
function receiptText(receipt: Schemas['AdminActionReceipt']): string {
  if (receipt.state === 'NO_OP') return '服务端判定无需变更（同键重放）'
  if (receipt.state === 'REJECTED') return `服务端拒绝：${receipt.message ?? receipt.state}`
  const audit = receipt.auditLogId ?? ''
  return `已受理（${actionReceiptStateText(receipt.state)}）；${audit === '' ? '审计日志 ID 未回填' : `审计 ${audit}`}`
}

async function boxConfirm(title: string, message: string): Promise<boolean> {
  try {
    await ElMessageBox.confirm(message, title, { type: 'warning', confirmButtonText: '确认', cancelButtonText: '取消' })
    return true
  } catch {
    return false
  }
}

/** 动作成功后详情就地重拉（计数/窗口都可能变了）；重拉失败只降级提示，不把抽屉打成错误页。 */
async function reloadDetailQuietly(): Promise<void> {
  try {
    detail.value = await getAdminErrandOrder(activeOrderId.value)
  } catch (cause) {
    ElMessage.warning(`详情刷新失败，收货码计数可能已过期：${describeLoadFailure(cause)}`)
  }
}

defineExpose({
  openProfile, profileVisible, profileLoading, profileError, profile,
  orders,
  queue,
  activeTab,
  activeList,
  nowTick,
  stateFilter,
  blockReasonFilter,
  riskLevelFilter,
  disputeOpenOnly,
  pendingConfirmationOnly,
  queueReason,
  queueReasonOptions,
  refreshActive,
  asRow,
  drawerVisible,
  detailPhase,
  detailErrorText,
  detail,
  activeOrderId,
  submitting,
  evidenceGroups,
  openDetail,
  reopenDetail,
  resetDialogVisible,
  resetApprovalId,
  resetReason,
  openReset,
  prepareReset,
  confirmReset,
  contactDialogVisible,
  contactParty,
  contactReason,
  contactApprovalId,
  contactResult,
  openContact,
  prepareContact,
  confirmContact,
  contactResultText,
  receiptText,
  remainingText,
  elapsedText,
})
</script>

<style scoped>
.v2-errand__bar {
  display: flex;
  align-items: center;
  gap: 12px;
}
.v2-errand__title {
  font-weight: 600;
}
.v2-errand__note {
  margin: 0 0 8px;
  color: #646a73;
  font-size: 12px;
}
.v2-errand__filters {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
  margin-bottom: 12px;
}
.v2-errand__state {
  width: 230px;
}
.v2-errand__reason {
  width: 190px;
}
.v2-errand__select {
  width: 170px;
}
.v2-errand__switch {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: #646a73;
  font-size: 13px;
}
.v2-errand__phase {
  padding: 48px 0;
  text-align: center;
  color: #646a73;
}
.v2-errand__phase--error {
  color: #d03050;
}
.v2-errand__more {
  display: flex;
  justify-content: center;
  padding-top: 12px;
}
.v2-errand__section {
  margin: 16px 0 8px;
}
.v2-errand__evidence {
  margin-bottom: 8px;
}
.v2-errand__evidence-item {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 6px;
  padding: 6px 8px;
  background: #f5f7fa;
  border-radius: 4px;
  font-size: 12px;
  color: #303133;
}
.v2-errand__reject {
  color: #d03050;
}
.v2-errand__alert {
  margin-top: 12px;
}
.v2-errand__contact-phone {
  margin: 0;
  font-weight: 600;
}
.v2-errand__actions {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-top: 16px;
}
.v2-errand__dialog-fact {
  margin: 0 0 12px;
  color: #646a73;
  font-size: 13px;
}
.v2-errand__dialog-note {
  margin: 8px 0 0;
  color: #a8abb2;
  font-size: 12px;
}
</style>
