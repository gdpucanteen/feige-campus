<template>
  <div class="v2-errand">
    <el-card>
      <template #header>
        <div class="v2-errand__bar">
          <span class="v2-errand__title">{{ t('admin.v2.errand.title') }}</span>
          <el-radio-group v-model="activeTab">
            <el-radio-button value="orders">{{ t('admin.v2.errand.tabOrders') }}</el-radio-button>
            <el-radio-button value="rescue">{{ t('admin.v2.errand.tabRescue') }}</el-radio-button>
          </el-radio-group>
          <el-button :disabled="activeList.busy.value" @click="refreshActive">{{ t('admin.v2.common.refresh') }}</el-button>
        </div>
      </template>

      <p class="v2-errand__note">
        {{ t('admin.v2.errand.clockNote') }}
      </p>

      <div v-if="activeTab === 'orders'" class="v2-errand__filters">
        <el-select v-model="stateFilter" class="v2-errand__state" filterable>
          <el-option :label="t('admin.v2.common.allStates')" value="" />
          <el-option v-for="value in ERRAND_STATE_DOMAIN" :key="value" :value="value"
                     :label="`${orderStateText(value)}（${value}）`" />
        </el-select>
        <el-select v-model="blockReasonFilter" class="v2-errand__reason" filterable>
          <el-option :label="t('admin.v2.errand.allBlockReasons')" value="" />
          <el-option v-for="value in ERRAND_BLOCK_REASON_DOMAIN" :key="value" :value="value"
                     :label="blockReasonText(value)" />
        </el-select>
        <el-select v-model="riskLevelFilter" class="v2-errand__select">
          <el-option :label="t('admin.v2.errand.allRiskLevels')" value="" />
          <el-option v-for="value in ERRAND_RISK_LEVEL_DOMAIN" :key="value" :value="value"
                     :label="riskLevelText(value)" />
        </el-select>
        <el-select v-model="sourceFilter" class="v2-errand__select">
          <el-option :label="t('admin.v2.errand.allSources')" value="" />
          <el-option v-for="value in ERRAND_SOURCE_KIND_DOMAIN" :key="value" :value="value"
                     :label="errandSourceKindText(value)" />
        </el-select>
        <el-select v-model="closeKindFilter" class="v2-errand__select">
          <el-option :label="t('admin.v2.errand.allCloseKinds')" value="" />
          <el-option v-for="value in ERRAND_CLOSE_KIND_DOMAIN" :key="value" :value="value"
                     :label="`${closeKindText(value)}（${value}）`" />
        </el-select>
        <span class="v2-errand__switch">
          <el-switch v-model="disputeOpenOnly" /> {{ t('admin.v2.errand.disputeOpenOnly') }}
        </span>
        <span class="v2-errand__switch">
          <el-switch v-model="pendingConfirmationOnly" /> {{ t('admin.v2.errand.pendingConfirmationOnly') }}
        </span>
      </div>
      <div v-else class="v2-errand__filters">
        <el-select v-model="queueReason" class="v2-errand__reason" filterable>
          <el-option :label="t('admin.v2.errand.allBlockReasons')" value="" />
          <!-- 救援队列里没有"无阻断"的行：按 NONE 筛是一个必然空页，不提供这个选项 -->
          <el-option v-for="value in queueReasonOptions" :key="value" :value="value"
                     :label="blockReasonText(value)" />
        </el-select>
        <span class="v2-errand__note">{{ t('admin.v2.errand.rescueNote') }}</span>
      </div>

      <div v-if="activeList.phase.value === 'loading' && activeList.loaded.value.length === 0" class="v2-errand__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="activeList.phase.value === 'error' && activeList.loaded.value.length === 0" class="v2-errand__phase v2-errand__phase--error">
        <p>{{ activeList.errorText.value }}</p>
        <el-button @click="refreshActive">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <el-empty v-else-if="activeList.phase.value === 'empty'"
                :description="activeTab === 'orders' ? t('admin.v2.errand.emptyOrders') : t('admin.v2.errand.emptyRescue')" />

      <template v-else>
        <el-table :data="activeList.rows.value" class="v2-errand__table" @row-click="openDetail">
          <!-- 2026-11-13：订单页 10 列 1220、救援页 11 列 1330，对 1082 仍有 138/248px 横滚。
               合并「状态 + 完成方式」「阻断原因 + 风险」两组同源事实，编号/来源/时间收成短值或双行；
               全部改 min-width 让两页都恰好铺满 1082，不靠删列。 -->
          <el-table-column :label="t('admin.v2.errand.colOrderNo')" min-width="140">
            <template #default="{ row }">
              <span class="v2-errand__mono v2-errand__order-no" :title="asRow(row).orderNo">{{ asRow(row).orderNo }}</span>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.errand.colSource')" min-width="130">
            <template #default="{ row }">
              <!-- 来源是事实投影：NONE = 直接发单（含历史单），画成 — 而不是"未知" -->
              <span v-if="asRow(row).sourceKind !== 'NONE'">
                {{ errandSourceKindText(asRow(row).sourceKind) }}<br />
                <span class="v2-errand__mono" :title="asRow(row).sourceOrderId">{{ shortSourceId(asRow(row).sourceOrderId) }}</span>
              </span>
              <span v-else>—</span>
            </template>
          </el-table-column>
          <el-table-column :label="`${t('admin.v2.common.colState')} / ${t('admin.v2.errand.colCompletionMethod')}`" min-width="140">
            <template #default="{ row }">
              <div class="v2-errand__stack">
                <span><el-tag :type="orderStateTag(asRow(row).state)">{{ orderStateText(asRow(row).state) }}</el-tag></span>
                <span class="v2-errand__stack-sub">
                  <!-- 状态与完成方式文本相同时（如 COMPLETED_AUTO / 系统自动完结）只留上面那枚标签，
                       不在同一格里把同一句话印两遍；方法仍然可见，不另造一个词。 -->
                  <el-tag v-if="asRow(row).completionMethod && completionMethodText(asRow(row).completionMethod) !== orderStateText(asRow(row).state)"
                          :type="completionMethodTag(asRow(row).completionMethod)">
                    {{ completionMethodText(asRow(row).completionMethod) }}
                  </el-tag>
                  <template v-else-if="!asRow(row).completionMethod">{{ t('admin.v2.common.notIssued') }}</template>
                </span>
              </div>
            </template>
          </el-table-column>
          <el-table-column :label="`${t('admin.v2.errand.colRisk')} / ${t('admin.v2.errand.colBlockShort')}`" min-width="110">
            <template #default="{ row }">
              <div class="v2-errand__stack">
                <span><el-tag :type="riskLevelTag(asRow(row).riskLevel)">{{ riskLevelText(asRow(row).riskLevel) }}</el-tag></span>
                <span class="v2-errand__stack-sub v2-errand__block"
                      :title="asRow(row).blockReason === 'NONE' ? blockReasonText(asRow(row).blockReason) : `${t('admin.v2.errand.colBlockShort')} · ${blockReasonText(asRow(row).blockReason)}`">
                  {{ asRow(row).blockReason === 'NONE'
                    ? blockReasonText(asRow(row).blockReason)
                    : `${t('admin.v2.errand.colBlockShort')} · ${blockReasonText(asRow(row).blockReason)}` }}
                </span>
              </div>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.errand.colDispute')" min-width="100">
            <template #default="{ row }">{{ disputeStatusText(asRow(row).disputeStatus) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.errand.colReward')" min-width="100" align="right">
            <template #default="{ row }">{{ formatMoneyMinor(asRow(row).rewardAmountMinor, asRow(row).currency) }}</template>
          </el-table-column>
          <el-table-column v-if="activeTab === 'rescue'" :label="t('admin.v2.errand.colWaited')" min-width="110">
            <template #default="{ row }">{{ elapsedText(asRow(row).createdAt, nowTick) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.errand.colAutoCompleteCountdown')" min-width="130">
            <template #default="{ row }">
              <span v-if="asRow(row).autoCompleteDeadlineAt">{{ t('admin.v2.errand.remaining', { time: remainingText(asRow(row).autoCompleteDeadlineAt, nowTick) }) }}</span>
              <span v-else>—</span>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colCreatedAt')" min-width="120">
            <template #default="{ row }">
              <span v-if="timeParts(asRow(row).createdAt)" class="v2-errand__time">
                <span>{{ timeParts(asRow(row).createdAt)!.date }}</span>
                <span class="v2-errand__time-sub">{{ timeParts(asRow(row).createdAt)!.time }}</span>
              </span>
              <span v-else>—</span>
            </template>
          </el-table-column>
        </el-table>

        <div v-if="activeList.hasMore.value" class="v2-errand__more">
          <el-button :loading="activeList.loadingMore.value" @click="activeList.loadMore()">{{ t('admin.v2.common.loadMore') }}</el-button>
        </div>
      </template>
    </el-card>

    <el-drawer v-model="drawerVisible" size="640px" :title="t('admin.v2.errand.detailTitle')">
      <div v-if="detailPhase === 'loading'" class="v2-errand__phase">{{ t('admin.v2.errand.detailLoading') }}</div>
      <div v-else-if="detailPhase === 'error'" class="v2-errand__phase v2-errand__phase--error">
        <p>{{ detailErrorText }}</p>
        <el-button :disabled="submitting" @click="reopenDetail">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <el-empty v-else-if="detailPhase === 'empty' || !detail" :description="t('admin.v2.errand.noOrderSelected')" />
      <template v-else>
        <el-descriptions :column="2" border :title="t('admin.v2.errand.sectionBasic')">
          <el-descriptions-item :label="t('admin.v2.errand.colOrderNo')">{{ detail.orderNo }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.common.colState')">
            <el-tag :type="orderStateTag(detail.state)">{{ orderStateText(detail.state) }}</el-tag>
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.colCompletionMethod')">
            <el-tag v-if="detail.completionMethod" :type="completionMethodTag(detail.completionMethod)">
              {{ completionMethodText(detail.completionMethod) }}
            </el-tag>
            <span v-else>{{ t('admin.v2.errand.notCompleted') }}</span>
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.colCloseKind')">
            <!-- 详情 schema 仍然"仅取消态携带"：没带就是没关；行上那格是恒下发（NONE 哨兵） -->
            {{ detail.closeKind && detail.closeKind !== 'NONE'
              ? closeKindText(detail.closeKind) : t('admin.v2.errand.closeKindOnlyCancelled') }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.colBlockReason')">
            <el-tag :type="blockReasonTag(detail.blockReason)">{{ blockReasonText(detail.blockReason) }}</el-tag>
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.colRiskLevel')">
            <el-tag :type="riskLevelTag(detail.riskLevel)">{{ riskLevelText(detail.riskLevel) }}</el-tag>
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.colDisputeStatus')">{{ disputeStatusText(detail.disputeStatus) }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.colReward')">{{ formatMoneyMinor(detail.rewardAmountMinor, detail.currency) }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.colPublisher')">
            {{ detail.publisherId }}
            <el-button size="small" text type="primary"
                       @click="openProfile('publisher')">{{ t('admin.v2.errand.actionProfile') }}</el-button>
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.colRider')">
            {{ detail.riderId ?? t('admin.v2.errand.notTaken') }}
            <el-button v-if="detail.riderId" size="small" text type="primary"
                       @click="openProfile('rider')">{{ t('admin.v2.errand.actionProfile') }}</el-button>
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.common.colCreatedAt')">{{ formatRfc3339(detail.createdAt) }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.colServiceWindowEnd')">
            <template v-if="detail.serviceWindowEnd">{{ formatRfc3339(detail.serviceWindowEnd) }}</template>
            <template v-else>{{ t('admin.v2.errand.noServiceWindowHistory') }}</template>
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.colDeliveredAt')">{{ formatRfc3339(detail.deliveredAt) || '—' }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.colCompletedAt')">{{ formatRfc3339(detail.completedAt) || '—' }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.colAutoCompleteDeadline')">
            <template v-if="detail.autoCompleteDeadlineAt">
              {{ formatRfc3339(detail.autoCompleteDeadlineAt) }}
              {{ t('admin.v2.errand.autoCompleteRemaining', { time: remainingText(detail.autoCompleteDeadlineAt, nowTick) }) }}
            </template>
            <template v-else>—</template>
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.colVersion')">{{ detail.version }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.colOrderId')">{{ detail.id }}</el-descriptions-item>
        </el-descriptions>

        <!-- V74 物品与路线事实（跑腿单的处置上下文：送的是什么、从哪到哪、值多少） -->
        <h4 class="v2-errand__section">{{ t('admin.v2.errand.sectionItems') }}</h4>
        <el-descriptions :column="2" border>
          <el-descriptions-item :label="t('admin.v2.errand.colPickupPoint')">{{ detail.pickupPoint ?? '—' }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.colDeliverToPoint')">{{ detail.deliverToPoint ?? '—' }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.colItemType')">
            <template v-if="detail.itemType">{{ errandItemTypeText(detail.itemType) }}</template>
            <template v-else>—</template>
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.colItemDescription')">{{ detail.itemDescription ?? '—' }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.colItemValue')">
            <template v-if="detail.itemValueMinor != null">
              {{ formatMoneyMinor(detail.itemValueMinor, detail.currency) }}{{ t('admin.v2.errand.itemValueNote') }}
            </template>
            <template v-else>{{ t('admin.v2.errand.notDeclared') }}</template>
          </el-descriptions-item>
        </el-descriptions>

        <!-- 双向评价（P0-1，裁决/客诉依据）：互不可见策略不适用于管理端，展示双方评价全集 -->
        <h4 class="v2-errand__section">{{ t('admin.v2.errand.sectionRatings') }}</h4>
        <p v-if="orderRatings.length === 0" class="v2-errand__note">{{ t('admin.v2.errand.noRatings') }}</p>
        <el-table v-else :data="orderRatings" size="small" border>
          <el-table-column :label="t('admin.v2.errand.colRaterRole')" width="110">
            <template #default="{ row }">
              <el-tag :type="row.raterRole === 'POSTER' ? 'primary' : 'success'">
                {{ row.raterRole === 'POSTER' ? t('admin.v2.errand.rolePoster') : t('admin.v2.errand.roleRider') }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.errand.colStars')" width="90">
            <template #default="{ row }">{{ row.stars }} ★</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.errand.colTags')" min-width="140">
            <template #default="{ row }">{{ (row.tags ?? []).join('、') || '—' }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.errand.colComment')" min-width="160">
            <template #default="{ row }">{{ row.comment ?? '—' }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.errand.colCreatedAt')" min-width="150">
            <template #default="{ row }">{{ formatRfc3339(row.createdAt) }}</template>
          </el-table-column>
        </el-table>

        <h4 class="v2-errand__section">{{ t('admin.v2.errand.sectionEvidence') }}</h4>
        <p v-if="detail.evidence.length === 0" class="v2-errand__note">{{ t('admin.v2.errand.noEvidence') }}</p>
        <div v-for="group in evidenceGroups" :key="group.stage" class="v2-errand__evidence">
          <strong>{{ evidenceStageText(group.stage) }}</strong>
          <div v-for="item in group.items" :key="item.evidenceId" class="v2-errand__evidence-item">
            <el-tag :type="evidenceStatusTag(item.status)">{{ evidenceStatusText(item.status) }}</el-tag>
            <a v-if="item.url" :href="item.url" target="_blank" rel="noopener" class="v2-errand__evidence-link">{{ t('admin.v2.errand.viewEvidence') }}</a>
            <span v-if="item.rejectReason" class="v2-errand__reject">{{ t('admin.v2.errand.rejectReasonPrefix', { reason: item.rejectReason }) }}</span>
            <span>mediaId {{ item.mediaId }}</span>
            <span>{{ t('admin.v2.errand.uploadedBy', { id: item.uploadedBy ?? '—' }) }}</span>
            <span>{{ t('admin.v2.errand.capturedAtPrefix', { time: formatRfc3339(item.capturedAt) || t('admin.v2.errand.neverSubmitted') }) }}</span>
            <span>{{ t('admin.v2.errand.registeredAtPrefix', { time: formatRfc3339(item.createdAt) }) }}</span>
          </div>
        </div>

        <h4 class="v2-errand__section">{{ t('admin.v2.errand.sectionDispute') }}</h4>
        <el-descriptions :column="1" border>
          <el-descriptions-item :label="t('admin.v2.common.colState')">{{ disputeStatusText(detail.dispute.status) }}
            <span v-if="detail.dispute.kind">{{ detail.dispute.kind === 'AWAITING_CONFIRMATION' ? t('admin.v2.errand.disputePeriodAwaiting') : t('admin.v2.errand.disputePeriodPostSale') }}</span>
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.colDisputeCategory')">{{ detail.dispute.category ?? '—' }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.colDisputeDescription')">{{ detail.dispute.description ?? '—' }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.colResolution')">{{ detail.dispute.resolution ?? t('admin.v2.errand.notResolved') }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.colDisputeOpenedAt')">{{ formatRfc3339(detail.dispute.openedAt) || '—' }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.colDisputeResolvedAt')">{{ formatRfc3339(detail.dispute.resolvedAt) || '—' }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.colDisputeResolvedBy')">{{ detail.dispute.resolvedBy ?? '—' }}</el-descriptions-item>
        </el-descriptions>

        <h4 class="v2-errand__section">{{ t('admin.v2.errand.sectionLocation') }}</h4>
        <el-descriptions :column="2" border>
          <el-descriptions-item :label="t('admin.v2.common.colState')">
            <el-tag :type="locationStatusTag(detail.location.status)">{{ locationStatusText(detail.location.status) }}</el-tag>
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.colAnomalyReason')">{{ detail.location.anomalyReason ?? '—' }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.colDisplayCoordinate')">
            {{ detail.location.displayLatitude ?? '—' }} / {{ detail.location.displayLongitude ?? '—' }}
            {{ t('admin.v2.errand.displayCoordinateNote') }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.colLocationConsent')">{{ detail.location.consented === true ? t('admin.v2.errand.consentGranted') : t('admin.v2.errand.consentMissing') }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.colLastReportAt')">{{ formatRfc3339(detail.location.lastReportAt) || '—' }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.colFirstCapturedAt')">{{ formatRfc3339(detail.location.firstCapturedAt) || '—' }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.colRetentionExpiresAt')">{{ formatRfc3339(detail.location.retentionExpiresAt) || '—' }}</el-descriptions-item>
        </el-descriptions>

        <h4 class="v2-errand__section">{{ t('admin.v2.errand.sectionPhoneWindow') }}</h4>
        <el-descriptions :column="1" border>
          <el-descriptions-item :label="t('admin.v2.errand.colWindow')">
            <template v-if="detail.phoneWindow">
              {{ formatRfc3339(detail.phoneWindow.visibleUntil) || t('admin.v2.errand.windowClosed') }}
              <span v-if="detail.phoneWindow.hiddenReason">{{ t('admin.v2.errand.hiddenReasonSuffix', { reason: detail.phoneWindow.hiddenReason }) }}</span>
            </template>
            <template v-else>{{ t('admin.v2.errand.neverOpened') }}</template>
          </el-descriptions-item>
        </el-descriptions>

        <h4 class="v2-errand__section">{{ t('admin.v2.errand.sectionReceipt') }}</h4>
        <el-descriptions :column="2" border>
          <el-descriptions-item :label="t('admin.v2.errand.colAttempts')">
            {{ detail.receipt ? `${detail.receipt.attempts} / ${detail.receipt.maxAttempts}` : '—' }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.colLockedUntil')">{{ formatRfc3339(detail.receipt?.lockedUntil) || t('admin.v2.errand.notLocked') }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.colResetCount')">{{ detail.receipt ? detail.receipt.resetCount : '—' }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.colProtectionFact')">
            {{ detail.receipt ? t('admin.v2.errand.protectionActive') : t('admin.v2.errand.protectionInactive') }}
          </el-descriptions-item>
        </el-descriptions>

        <el-alert v-if="contactResult" class="v2-errand__alert" type="success" :closable="false">
          <template #title>
            {{ t('admin.v2.errand.sensitiveAudited', { logId: contactResult.auditLogId, time: formatRfc3339(contactResult.occurredAt) }) }}
          </template>
          <p class="v2-errand__contact-phone">
            {{ contactResultText(contactResult) }}
            <span v-if="contactResult.phone !== undefined">{{ contactResult.masked ? t('admin.v2.errand.maskedByServer') : t('admin.v2.errand.plaintextOnce') }}</span>
          </p>
        </el-alert>

        <!-- 定向邀约（V175）：只在"已付款且还没人接"时出现。
             邀约不是指派：后台只写"我请了他"，接单仍由骑手本人点（定位同意 + 资质 + 配额 + 并发裁决）。 -->
        <template v-if="inviteOpenable">
          <h4 class="v2-errand__section">{{ t('admin.v2.errand.invite.title') }}</h4>
          <p class="v2-errand__note">{{ t('admin.v2.errand.invite.hint') }}</p>
          <div class="v2-errand__invite-form">
            <el-select v-model="inviteRiderId" filterable clearable
                       :placeholder="t('admin.v2.errand.invite.pickRider')"
                       :loading="inviteRidersLoading" class="v2-errand__invite-rider">
              <el-option v-for="rider in inviteRiders" :key="rider.userId" :value="rider.userId"
                         :label="riderLabel(rider)" />
            </el-select>
            <el-select v-model="inviteTtlMinutes" class="v2-errand__invite-ttl">
              <el-option v-for="minutes in INVITE_TTL_OPTIONS" :key="minutes" :value="minutes"
                         :label="t(`admin.v2.errand.invite.ttl${minutes}`)" />
            </el-select>
            <el-button type="primary" :loading="inviteSubmitting" :disabled="inviteRiderId === ''"
                       @click="submitInvite">{{ t('admin.v2.errand.invite.submit') }}</el-button>
          </div>
          <p v-if="inviteRidersError" class="v2-errand__note v2-errand__note--error">
            {{ inviteRidersError }}
            <el-button size="small" text type="primary" @click="loadInviteRiders">{{ t('admin.v2.common.retry') }}</el-button>
          </p>
          <p v-else-if="!inviteRidersLoading && inviteRiders.length === 0" class="v2-errand__note">
            {{ t('admin.v2.errand.invite.noRider') }}
          </p>

          <h4 class="v2-errand__section">{{ t('admin.v2.errand.invite.invitedTitle') }}</h4>
          <p v-if="invites.length === 0" class="v2-errand__note">{{ t('admin.v2.errand.invite.invitedEmpty') }}</p>
          <el-table v-else :data="invites" size="small" border>
            <el-table-column :label="t('admin.v2.errand.invite.colRider')" min-width="180">
              <template #default="{ row }">{{ invitedRiderLabel(row.riderId) }}</template>
            </el-table-column>
            <el-table-column :label="t('admin.v2.errand.invite.colState')" width="120">
              <template #default="{ row }">
                <el-tag :type="inviteStateTag(row)">{{ inviteStateText(row) }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column :label="t('admin.v2.errand.invite.colExpiresAt')" min-width="170">
              <template #default="{ row }">{{ formatRfc3339(row.expiresAt) }}</template>
            </el-table-column>
            <el-table-column :label="t('admin.v2.errand.invite.colUpdatedAt')" min-width="170">
              <template #default="{ row }">{{ formatRfc3339(row.updatedAt) }}</template>
            </el-table-column>
          </el-table>
        </template>

        <div class="v2-errand__actions">
          <!-- 禁用条件必须是 `!detail.receipt` 而不是 `=== null`：服务端 no receipt 时是
               Java null，而全局 NON_NULL 序列化会**把整个键省略** ⇒ 前端拿到 undefined，
               `undefined === null` 恒 false ⇒ 按钮从不被禁用（P1-2）。
               真值判断与服务端 Optional.empty 一一对应：无码行时 adminReset 抛
               ERRAND_RECEIPT_CODE_NOT_CONFIGURED，正是这里要挡住的场景。同页收货码区块
               （receipt ? … : '无（未签发或已完结，重置不可用）'）用的就是真值判断。 -->
          <el-button type="danger" :disabled="submitting || !detail.receipt"
                     @click="openReset">{{ t('admin.v2.errand.actionResetReceipt') }}</el-button>
          <el-button type="warning" :disabled="submitting"
                     @click="openContact">{{ t('admin.v2.errand.actionViewContact') }}</el-button>
          <!-- P0-2 补齐的三个裁决/风险动作：此前应用层实现完整但零入口。
               裁决按钮只在争议 OPEN 时可用（否则服务端状态机会拒绝）。 -->
          <el-button type="primary" :disabled="submitting || !disputeOpen"
                     @click="openDispute">{{ t('admin.v2.errand.actionResolveDispute') }}</el-button>
          <el-button :disabled="submitting" @click="openRisk">{{ t('admin.v2.errand.actionMarkRisk') }}</el-button>
          <el-button type="danger" :disabled="submitting || !detail.riderId"
                     @click="openDefault">{{ t('admin.v2.errand.actionRiderDefault') }}</el-button>
          <span v-if="submitting" class="v2-errand__note">{{ t('admin.v2.errand.submittingNote') }}</span>
        </div>
      </template>
    <!-- 用户跑腿档案（E09）：敏感读取（reason 必填进审计），只含脱敏号 -->
    <el-dialog v-model="profileVisible" :title="t('admin.v2.errand.profileTitle')" width="560px" append-to-body>
      <div v-if="profileLoading">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="profileError" class="v2-errand__phase v2-errand-config__error">{{ profileError }}</div>
      <template v-else-if="profile">
        <el-descriptions :column="2" border>
          <el-descriptions-item :label="t('admin.v2.errand.colUser')">{{ profile.userId }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.colHandle')">{{ profile.handle ?? '—' }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.colPhone')">{{ profile.maskedPhone ?? t('admin.v2.errand.notBound') }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.colRider')">{{ profile.rider ? profile.rider.state : t('admin.v2.errand.notRider') }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.colPublished')">{{ t('admin.v2.errand.orderCount', { count: profile.errandStats.publishedCount }) }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.colRidden')">{{ t('admin.v2.errand.orderCount', { count: profile.errandStats.riddenCount }) }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.colCompletedAsPublisher')">{{ profile.errandStats.completedAsPublisher }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.colCompletedAsRider')">{{ profile.errandStats.completedAsRider }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.colDisputesOpened')">{{ profile.errandStats.disputesOpened }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.errand.colAuditedAt')">{{ profile.auditedAt }}</el-descriptions-item>
        </el-descriptions>
        <p class="v2-errand__note">{{ t('admin.v2.errand.profileNote') }}</p>
      </template>
      <template #footer>
        <el-button @click="profileVisible = false">{{ t('admin.v2.common.close') }}</el-button>
      </template>
    </el-dialog>
    </el-drawer>

    <el-dialog v-model="resetDialogVisible" :title="t('admin.v2.errand.resetDialogTitle')" width="560px">
      <p class="v2-errand__dialog-fact">
        {{ detail?.orderNo }} · {{ orderStateText(detail?.state) }} ·
        {{ t('admin.v2.errand.failedAttempts', { current: detail?.receipt?.attempts ?? '—', max: detail?.receipt?.maxAttempts ?? '—' }) }}
      </p>
      <el-form>
        <el-form-item :label="t('admin.v2.errand.colApprovalId')">
          <el-input v-model="resetApprovalId" :placeholder="t('admin.v2.errand.resetApprovalPlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.errand.colResetReason')">
          <el-input v-model="resetReason" type="textarea" :rows="3" maxlength="500" show-word-limit
                    :placeholder="t('admin.v2.errand.placeholderReason500')" />
        </el-form-item>
      </el-form>
      <p class="v2-errand__dialog-note">
        {{ t('admin.v2.errand.resetDialogNote') }}
      </p>
      <template #footer>
        <el-button :disabled="submitting" @click="resetDialogVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :disabled="submitting" @click="confirmReset">{{ t('admin.v2.errand.confirmReset') }}</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="contactDialogVisible" :title="t('admin.v2.errand.contactDialogTitle')" width="560px">
      <p class="v2-errand__dialog-fact">{{ detail?.orderNo }} · {{ orderStateText(detail?.state) }}</p>
      <el-form>
        <el-form-item :label="t('admin.v2.errand.colViewParty')">
          <el-radio-group v-model="contactParty">
            <el-radio value="publisher">{{ t('admin.v2.errand.colPublisher') }}</el-radio>
            <el-radio value="rider" :disabled="!detail?.riderId">{{ t('admin.v2.errand.colRider') }}{{ detail?.riderId ? '' : t('admin.v2.errand.notTakenSuffix') }}</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item :label="t('admin.v2.errand.colViewReason')">
          <el-input v-model="contactReason" type="textarea" :rows="3" maxlength="200" show-word-limit
                    :placeholder="t('admin.v2.errand.placeholderReason200')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.errand.colApprovalId')">
          <el-input v-model="contactApprovalId" :placeholder="t('admin.v2.errand.contactApprovalPlaceholder')" />
        </el-form-item>
      </el-form>
      <p class="v2-errand__dialog-note">
        {{ t('admin.v2.errand.contactDialogNote') }}
      </p>
      <template #footer>
        <el-button :disabled="submitting" @click="contactDialogVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :disabled="submitting" @click="confirmContact">{{ t('admin.v2.errand.confirmContact') }}</el-button>
      </template>
    </el-dialog>

    <!-- P0-2 裁决争议（待确认期 / 售后期共用一形：按 detail.dispute.kind 分流到不同端点） -->
    <el-dialog v-model="disputeDialogVisible" :title="t('admin.v2.errand.disputeDialogTitle')" width="560px" :close-on-click-modal="false">
      <p class="v2-errand__dialog-fact">
        {{ detail?.orderNo }} · {{ orderStateText(detail?.state) }} ·
        {{ detail?.dispute?.kind === 'POST_SALE' ? t('admin.v2.errand.postSaleDispute') : t('admin.v2.errand.awaitingDispute') }} ·
        {{ t('admin.v2.errand.disputeStatusLabel', { status: disputeStatusText(detail?.dispute?.status) }) }}
      </p>
      <el-form>
        <el-form-item :label="t('admin.v2.errand.colRulingLeaning')">
          <el-radio-group v-model="disputeUpholdUser">
            <el-radio :value="true">{{ t('admin.v2.errand.upholdUser', { suffix: detail?.dispute?.kind === 'POST_SALE' ? t('admin.v2.errand.upholdSuffixRestore') : t('admin.v2.errand.upholdSuffixBack') }) }}</el-radio>
            <el-radio :value="false">{{ t('admin.v2.errand.upholdOriginal') }}</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item :label="t('admin.v2.errand.colResolution')">
          <el-input v-model="disputeNote" type="textarea" :rows="3" maxlength="500" show-word-limit
                    :placeholder="t('admin.v2.errand.placeholderReason500')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.errand.colApprovalId')">
          <el-input v-model="disputeApprovalId" :placeholder="t('admin.v2.errand.disputeApprovalPlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.errand.colDispositionReason')">
          <el-input v-model="disputeReason" type="textarea" :rows="3" maxlength="500" show-word-limit
                    :placeholder="t('admin.v2.errand.placeholderReason500')" />
        </el-form-item>
      </el-form>
      <p class="v2-errand__dialog-note">
        {{ t('admin.v2.errand.disputeDialogNote') }}
      </p>
      <template #footer>
        <el-button :disabled="submitting" @click="disputeDialogVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :disabled="submitting" @click="confirmDispute">{{ t('admin.v2.errand.confirmDispute') }}</el-button>
      </template>
    </el-dialog>

    <!-- P0-2 登记风险等级 -->
    <el-dialog v-model="riskDialogVisible" :title="t('admin.v2.errand.riskDialogTitle')" width="560px" :close-on-click-modal="false">
      <p class="v2-errand__dialog-fact">
        {{ detail?.orderNo }} · {{ t('admin.v2.errand.currentRisk', { level: riskLevelText(detail?.riskLevel) }) }}
      </p>
      <el-form>
        <el-form-item :label="t('admin.v2.errand.colTargetRiskLevel')">
          <el-select v-model="riskTarget">
            <el-option v-for="value in ERRAND_RISK_LEVEL_DOMAIN" :key="value" :value="value"
                       :label="riskLevelText(value)" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('admin.v2.errand.colApprovalId')">
          <el-input v-model="riskApprovalId" :placeholder="t('admin.v2.errand.requiredApprovalPlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.errand.colAdjustReason')">
          <el-input v-model="riskReason" type="textarea" :rows="3" maxlength="500" show-word-limit
                    :placeholder="t('admin.v2.errand.placeholderReason500')" />
        </el-form-item>
      </el-form>
      <p class="v2-errand__dialog-note">
        {{ t('admin.v2.errand.riskDialogNote') }}
      </p>
      <template #footer>
        <el-button :disabled="submitting" @click="riskDialogVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :disabled="submitting" @click="confirmRisk">{{ t('admin.v2.errand.confirmRisk') }}</el-button>
      </template>
    </el-dialog>

    <!-- P0-2 骑手违约回退（资金动作最重） -->
    <el-dialog v-model="defaultDialogVisible" :title="t('admin.v2.errand.defaultDialogTitle')" width="560px" :close-on-click-modal="false">
      <p class="v2-errand__dialog-fact">
        {{ detail?.orderNo }} · {{ t('admin.v2.errand.colRider') }} {{ detail?.riderId ?? '—' }} · {{ orderStateText(detail?.state) }}
      </p>
      <p class="v2-errand__dialog-note">
        {{ t('admin.v2.errand.defaultDialogNote') }}
      </p>
      <el-form>
        <el-form-item :label="t('admin.v2.errand.colApprovalId')">
          <el-input v-model="defaultApprovalId" :placeholder="t('admin.v2.errand.requiredApprovalPlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.errand.colJudgmentReason')">
          <el-input v-model="defaultReason" type="textarea" :rows="3" maxlength="500" show-word-limit
                    :placeholder="t('admin.v2.errand.placeholderReason500')" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="submitting" @click="defaultDialogVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="danger" :disabled="submitting" @click="confirmDefault">{{ t('admin.v2.errand.confirmDefault') }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
/**
 * V2 跑腿工作台：订单筛选列表 + 救援队列 + 单单处置抽屉 + 两个敏感动作。
 *
 * 服务端事实（出处 server-v2/feige-web/.../admin/V2AdminErrandController.java，读码核对）：
 *  - 八枚订单筛选参数（state/blockReason/riskLevel/disputeOpen/pendingConfirmation/sourceKind/sourceOrderId/closeKind；
 *    完成方式与 state 一一对应，不设冗余筛选）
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
 */
import { computed, onMounted, onUnmounted, ref, shallowRef, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useI18n } from 'vue-i18n'
import {
  declareErrandRiderDefault,
  getAdminErrandOrder,
  getAdminErrandOrderRating,
  getAdminUserErrandProfile,
  inviteErrandRider,
  listAdminRiders,
  listAdminErrandOrders,
  listErrandRescueQueue,
  listErrandRiderInvites,
  markErrandRisk,
  resetErrandReceiptCode,
  resolveErrandDispute,
  resolveErrandPostCompletionDispute,
  viewAdminErrandContact,
  type AdminErrandContactView,
  type AdminErrandOrderDetail,
  type AdminErrandOrderRow,
  type AdminErrandRiderInviteRow,
} from '../../api/admin'
import {
  ERRAND_BLOCK_REASON_DOMAIN,
  ERRAND_CLOSE_KIND_DOMAIN,
  ERRAND_RISK_LEVEL_DOMAIN,
  ERRAND_SOURCE_KIND_DOMAIN,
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
  errandSourceKindText,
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
import type { components } from '@api-schema'

type Schemas = components['schemas']
type ErrandState = Extract<Schemas['AdminOrderState'], Schemas['ErrandOrderState']>
type CompletionMethod = Schemas['ErrandCompletionMethod']
type BlockReason = Schemas['ErrandAutoCompletionBlockReason']
type RiskLevel = Schemas['ErrandRiskLevel']
type SourceKind = Schemas['AdminErrandOrderSourceKind']
type CloseKind = Schemas['AdminErrandOrderCloseKind']

const { t } = useI18n()

/** 订单表筛选：八枚参数全部服务端消费，缺省一律 undefined（不发空串）。 */
interface OrderFilters {
  state?: ErrandState
  completionMethod?: CompletionMethod
  blockReason?: BlockReason
  riskLevel?: RiskLevel
  disputeOpen?: boolean
  pendingConfirmation?: boolean
  sourceKind?: SourceKind
  closeKind?: CloseKind
}

const activeTab = ref<'orders' | 'rescue'>('orders')

const stateFilter = ref<'' | ErrandState>('')
const blockReasonFilter = ref<'' | BlockReason>('')
const riskLevelFilter = ref<'' | RiskLevel>('')
const sourceFilter = ref<'' | SourceKind>('')
const closeKindFilter = ref<'' | CloseKind>('')
const disputeOpenOnly = ref(false)
const pendingConfirmationOnly = ref(false)

const orders = useCursorList<AdminErrandOrderRow, OrderFilters>({
  fetchPage: (query) => listAdminErrandOrders(query),
  filter: () => ({
    state: stateFilter.value === '' ? undefined : stateFilter.value,
    blockReason: blockReasonFilter.value === '' ? undefined : blockReasonFilter.value,
    riskLevel: riskLevelFilter.value === '' ? undefined : riskLevelFilter.value,
    sourceKind: sourceFilter.value === '' ? undefined : sourceFilter.value,
    closeKind: closeKindFilter.value === '' ? undefined : closeKindFilter.value,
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

/** 七枚筛选都进了 SQL ⇒ 改任何一枚都要重新打服务端（游标属于旧条件，本地续翻只会错页）。 */
watch([stateFilter, blockReasonFilter, riskLevelFilter, sourceFilter, disputeOpenOnly, pendingConfirmationOnly],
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

/** 来源单号只显示末 8 位：表格宽度有限，完整 ID 交给详情与导出——但它必须能对上二手订单，
 *  所以不做任何变形（小写、截断位置都原样），复制时仍取原文。 */
function shortSourceId(sourceOrderId: string | undefined): string {
  if (!sourceOrderId) return ''
  return sourceOrderId.length <= 8 ? sourceOrderId : `…${sourceOrderId.slice(-8)}`
}

/** 120px 列放不下完整时间戳：日期一行、时刻一行；完整值仍由 formatRfc3339 统一口径。 */
function timeParts(value: string | null | undefined): { date: string; time: string } | null {
  const text = formatRfc3339(value ?? undefined)
  if (!text) return null
  const [date, time = ''] = text.split(' ')
  return { date, time }
}

// ---------------------------------------------------------------- 倒计时（浏览器时钟，仅参考）

/** 30 秒一跳只驱动重渲染；换算本身在 format.ts 的纯函数里。ticker 只推 nowTick，绝不 reload——
 *  否则管理员翻到第 2 页后会被定时刷新打回第一页。首屏数据加载单独走下方 onMounted。 */
const nowTick = ref(Date.now())
let ticker: ReturnType<typeof setInterval> | null = null
onMounted(() => {
  ticker = setInterval(() => { nowTick.value = Date.now() }, 30_000)
})
onMounted(() => {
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
const orderRatings = ref<Schemas['AdminErrandRatingView'][]>([])
const activeOrderId = ref('')
const activeAction = ref<null | 'reset' | 'contact' | 'dispute' | 'risk' | 'default'>(null)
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
  orderRatings.value = []
  try {
    detail.value = await getAdminErrandOrder(orderId)
    // 评价（P0-1）非详情主链：失败不阻断抽屉，仅该段显示为空态
    orderRatings.value = await getAdminErrandOrderRating(orderId).catch(() => [])
    detailPhase.value = 'success'
    // 邀约名单同样是"锦上添花"：取不到不挡详情，也不冒充"没请过"
    invites.value = await listErrandRiderInvites(orderId).then((page) => page.items ?? []).catch(() => [])
    if (inviteOpenable.value) void loadInviteRiders()
  } catch (cause) {
    detailErrorText.value = describeLoadFailure(cause)
    detailPhase.value = 'error'
  }
}

// ---------------------------------------------------------------- 定向邀约（V175）
//
// 「邀约」不是「指派」：订单的 riderId / ACCEPTED 只能由骑手本人的接单动作写入。
// 后台单方面塞单，一旦这位骑手没看手机、正在停用期或当日配额已满，这单就压在一个人身上，
// 发布者还在等——比"暂时没人接"更难解释。所以这里只写"我请了他"，接单完全复用骑手端的 accept。

const invites = ref<AdminErrandRiderInviteRow[]>([])
const inviteRiders = ref<Schemas['AdminRiderRow'][]>([])
const inviteRidersLoading = ref(false)
const inviteRidersError = ref('')
const inviteRiderId = ref('')
const inviteSubmitting = ref(false)

/** 有效期档位（分钟）：给"人话档位"而不是分钟输入框；缺省 120 与服务端缺省一致。 */
const INVITE_TTL_OPTIONS = [30, 60, 120, 360, 720, 1440] as const
const inviteTtlMinutes = ref<number>(120)

/** 只有"可接单"态（已付款且还没有骑手）才挂邀约入口：别的状态请了也接不了。 */
const inviteOpenable = computed(() => {
  const current = detail.value
  if (!current) return false
  return current.state === 'PAID' && !current.riderId
})

async function loadInviteRiders(): Promise<void> {
  inviteRidersLoading.value = true
  inviteRidersError.value = ''
  try {
    // 只取"可接单"档：待审/停用/被拒的请了也接不了，列出来只会让管理员白点一次
    const page = await listAdminRiders({ limit: 50, state: 'ACTIVE' })
    inviteRiders.value = page.items ?? []
  } catch (cause) {
    inviteRidersError.value = describeLoadFailure(cause)
  } finally {
    inviteRidersLoading.value = false
  }
}

function riderLabel(rider: Schemas['AdminRiderRow']): string {
  const level = rider.qualificationLevel ? ` · ${rider.qualificationLevel}` : ''
  return `${rider.handle ?? rider.userId}${level}`
}

/** 已请名单只带 riderId，能对上候选池就显示句柄，对不上（非本校 / 已停用）就退回 ID，别造空串。 */
function invitedRiderLabel(riderId: string): string {
  const hit = inviteRiders.value.find((rider) => rider.userId === riderId)
  return hit ? (hit.handle ?? hit.userId) : riderId
}

function inviteStateText(row: AdminErrandRiderInviteRow): string {
  if (row.expired) return t('admin.v2.errand.invite.stateExpired')
  if (row.state === 'DECLINED') return t('admin.v2.errand.invite.stateDeclined')
  return t('admin.v2.errand.invite.statePending')
}

function inviteStateTag(row: AdminErrandRiderInviteRow): 'warning' | 'info' | 'success' {
  if (row.expired) return 'info'
  if (row.state === 'DECLINED') return 'info'
  return 'warning'
}

async function submitInvite(): Promise<void> {
  const current = detail.value
  if (!current || inviteRiderId.value === '' || inviteSubmitting.value) return
  inviteSubmitting.value = true
  try {
    const created = await inviteErrandRider(current.id, {
      riderId: inviteRiderId.value,
      ttlMinutes: inviteTtlMinutes.value === 120 ? undefined : inviteTtlMinutes.value,
    })
    // 幂等重发只刷新有效期：就地替换该骑手那一行，不整表重拉
    invites.value = [created, ...invites.value.filter((row) => row.riderId !== created.riderId)]
    inviteRiderId.value = ''
    ElMessage.success(t('admin.v2.errand.invite.done'))
  } catch (cause) {
    ElMessage.error(describeLoadFailure(cause))
  } finally {
    inviteSubmitting.value = false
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
    return { ok: false as const, warning: t('admin.v2.errand.resetNeedApproval') }
  }
  const text = resetReason.value.trim()
  if (text.length < 2) return { ok: false as const, warning: t('admin.v2.errand.resetReasonTooShort') }
  if (text.length > 500) return { ok: false as const, warning: t('admin.v2.errand.resetReasonTooLong') }
  return { ok: true as const, body: { reason: text, approvalId: approval } }
}

async function confirmReset(): Promise<void> {
  if (!detail.value || submitting.value) return
  const prepared = prepareReset()
  if (!prepared.ok) {
    ElMessage.warning(prepared.warning)
    return
  }
  const confirmed = await boxConfirm(t('admin.v2.errand.actionResetReceipt'),
    t('admin.v2.errand.confirmResetMessage', { orderNo: detail.value.orderNo }))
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
  const reason = t('admin.v2.errand.actionProfileReason', {
    orderNo: order.orderNo,
    party: party === 'rider' ? t('admin.v2.errand.partyRider') : t('admin.v2.errand.partyPublisher'),
  })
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
  if (!order) return { ok: false as const, warning: t('admin.v2.errand.noOrderSelected') }
  const userId = contactParty.value === 'rider' ? order.riderId : order.publisherId
  if (!userId) return { ok: false as const, warning: t('admin.v2.errand.noRiderViewOnly') }
  const text = contactReason.value.trim()
  if (text.length < 2) return { ok: false as const, warning: t('admin.v2.errand.contactReasonTooShort') }
  if (text.length > 200) return { ok: false as const, warning: t('admin.v2.errand.contactReasonTooLong') }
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
  const confirmed = await boxConfirm(t('admin.v2.errand.actionViewContact'),
    t('admin.v2.errand.confirmContactMessage', { orderNo: detail.value.orderNo }))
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
    return view.hidden ? t('admin.v2.errand.phoneHiddenByPolicy') : t('admin.v2.errand.phoneFactMissing')
  }
  return view.phone
}

// ---------------------------------------------------------------- P0-2 裁决 / 风险 / 违约回退

/** 争议是否处于可裁决态：只有 OPEN 才放行按钮（否则服务端状态机必然拒绝）。 */
const disputeOpen = computed(() => detail.value?.dispute?.status === 'OPEN')

// 动作一：裁决争议（待确认期 / 售后期按 kind 分流到不同端点，共用一份表单）
const disputeDialogVisible = ref(false)
const disputeUpholdUser = ref(true)
const disputeNote = ref('')
const disputeApprovalId = ref('')
const disputeReason = ref('')

function openDispute(): void {
  disputeUpholdUser.value = true
  disputeNote.value = ''
  disputeApprovalId.value = ''
  disputeReason.value = ''
  disputeDialogVisible.value = true
}

function prepareDispute():
  | { ok: true; body: Schemas['ErrandDisputeResolveRequest']; postSale: boolean }
  | { ok: false; warning: string } {
  const order = detail.value
  if (!order) return { ok: false as const, warning: t('admin.v2.errand.noOrderSelected') }
  const approval = disputeApprovalId.value.trim()
  if (approval === '') {
    return { ok: false as const, warning: t('admin.v2.errand.disputeNeedApproval') }
  }
  const note = disputeNote.value.trim()
  if (note.length < 2 || note.length > 500) return { ok: false as const, warning: t('admin.v2.errand.disputeVerdictLength') }
  const reason = disputeReason.value.trim()
  if (reason.length < 2 || reason.length > 500) return { ok: false as const, warning: t('admin.v2.errand.disputeReasonLength') }
  return {
    ok: true as const,
    postSale: order.dispute?.kind === 'POST_SALE',
    body: { upholdUser: disputeUpholdUser.value, resolutionNote: note, approvalId: approval, reason },
  }
}

async function confirmDispute(): Promise<void> {
  if (!detail.value || submitting.value) return
  const prepared = prepareDispute()
  if (!prepared.ok) {
    ElMessage.warning(prepared.warning)
    return
  }
  const confirmed = await boxConfirm(t('admin.v2.errand.actionResolveDispute'),
    t('admin.v2.errand.confirmDisputeMessage', { orderNo: detail.value.orderNo }))
  if (!confirmed) return
  activeAction.value = 'dispute'
  try {
    const receipt = prepared.postSale
      ? await resolveErrandPostCompletionDispute(detail.value.id, prepared.body)
      : await resolveErrandDispute(detail.value.id, prepared.body)
    disputeDialogVisible.value = false
    ElMessage.success(receiptText(receipt))
    await Promise.all([reloadDetailQuietly(), refreshActive()])
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  } finally {
    activeAction.value = null
  }
}

// 动作二：登记风险等级
const riskDialogVisible = ref(false)
const riskTarget = ref<RiskLevel>('LOW')
const riskApprovalId = ref('')
const riskReason = ref('')

function openRisk(): void {
  riskTarget.value = (detail.value?.riskLevel as RiskLevel) ?? 'LOW'
  riskApprovalId.value = ''
  riskReason.value = ''
  riskDialogVisible.value = true
}

function prepareRisk():
  | { ok: true; body: Schemas['ErrandRiskMarkRequest'] }
  | { ok: false; warning: string } {
  if (!detail.value) return { ok: false as const, warning: t('admin.v2.errand.noOrderSelected') }
  const approval = riskApprovalId.value.trim()
  if (approval === '') return { ok: false as const, warning: t('admin.v2.errand.riskNeedApproval') }
  const reason = riskReason.value.trim()
  if (reason.length < 2 || reason.length > 500) return { ok: false as const, warning: t('admin.v2.errand.riskReasonLength') }
  return { ok: true as const, body: { risk: riskTarget.value, approvalId: approval, reason } }
}

async function confirmRisk(): Promise<void> {
  if (!detail.value || submitting.value) return
  const prepared = prepareRisk()
  if (!prepared.ok) {
    ElMessage.warning(prepared.warning)
    return
  }
  const confirmed = await boxConfirm(t('admin.v2.errand.actionMarkRiskLevel'),
    t('admin.v2.errand.confirmRiskMessage', { orderNo: detail.value.orderNo, level: riskLevelText(riskTarget.value) }))
  if (!confirmed) return
  activeAction.value = 'risk'
  try {
    const receipt = await markErrandRisk(detail.value.id, prepared.body)
    riskDialogVisible.value = false
    ElMessage.success(receiptText(receipt))
    await Promise.all([reloadDetailQuietly(), refreshActive()])
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  } finally {
    activeAction.value = null
  }
}

// 动作三：骑手违约回退
const defaultDialogVisible = ref(false)
const defaultApprovalId = ref('')
const defaultReason = ref('')

function openDefault(): void {
  defaultApprovalId.value = ''
  defaultReason.value = ''
  defaultDialogVisible.value = true
}

function prepareDefault():
  | { ok: true; body: Schemas['ErrandRiderDefaultRequest'] }
  | { ok: false; warning: string } {
  if (!detail.value) return { ok: false as const, warning: t('admin.v2.errand.noOrderSelected') }
  if (!detail.value.riderId) return { ok: false as const, warning: t('admin.v2.errand.noRiderForDefault') }
  const approval = defaultApprovalId.value.trim()
  if (approval === '') return { ok: false as const, warning: t('admin.v2.errand.defaultNeedApproval') }
  const reason = defaultReason.value.trim()
  if (reason.length < 2 || reason.length > 500) return { ok: false as const, warning: t('admin.v2.errand.defaultReasonLength') }
  return { ok: true as const, body: { approvalId: approval, reason } }
}

async function confirmDefault(): Promise<void> {
  if (!detail.value || submitting.value) return
  const prepared = prepareDefault()
  if (!prepared.ok) {
    ElMessage.warning(prepared.warning)
    return
  }
  const confirmed = await boxConfirm(t('admin.v2.errand.actionRiderDefault'),
    t('admin.v2.errand.confirmDefaultMessage', { orderNo: detail.value.orderNo }))
  if (!confirmed) return
  activeAction.value = 'default'
  try {
    const receipt = await declareErrandRiderDefault(detail.value.id, prepared.body)
    defaultDialogVisible.value = false
    ElMessage.success(receiptText(receipt))
    await Promise.all([reloadDetailQuietly(), refreshActive()])
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  } finally {
    activeAction.value = null
  }
}

// ---------------------------------------------------------------- 回执与公共

/** NO_OP 是同键重放，必须显式说出来，不能读成"已执行"。 */
function receiptText(receipt: Schemas['AdminActionReceipt']): string {
  if (receipt.state === 'NO_OP') return t('admin.v2.errand.idempotentNoop')
  if (receipt.state === 'REJECTED') return t('admin.v2.errand.serverRejected', { detail: receipt.message ?? receipt.state })
  const audit = receipt.auditLogId ?? ''
  return t('admin.v2.errand.acceptedWithAudit', {
    state: actionReceiptStateText(receipt.state),
    audit: audit === '' ? t('admin.v2.errand.auditNotBackfilled') : t('admin.v2.errand.auditPrefix', { audit }),
  })
}

async function boxConfirm(title: string, message: string): Promise<boolean> {
  try {
    await ElMessageBox.confirm(message, title, { type: 'warning', confirmButtonText: t('admin.v2.common.confirm'), cancelButtonText: t('admin.v2.common.cancel') })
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
    ElMessage.warning(t('admin.v2.errand.detailRefreshFailed', { reason: describeLoadFailure(cause) }))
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
  sourceFilter,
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
  invites,
  inviteOpenable,
  inviteRiders,
  inviteRidersLoading,
  inviteRidersError,
  inviteRiderId,
  inviteSubmitting,
  inviteTtlMinutes,
  INVITE_TTL_OPTIONS,
  loadInviteRiders,
  riderLabel,
  invitedRiderLabel,
  inviteStateText,
  inviteStateTag,
  submitInvite,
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
  disputeOpen,
  disputeDialogVisible,
  disputeUpholdUser,
  disputeNote,
  disputeApprovalId,
  disputeReason,
  openDispute,
  prepareDispute,
  confirmDispute,
  riskDialogVisible,
  riskTarget,
  riskApprovalId,
  riskReason,
  openRisk,
  prepareRisk,
  confirmRisk,
  defaultDialogVisible,
  defaultApprovalId,
  defaultReason,
  openDefault,
  prepareDefault,
  confirmDefault,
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
  color: var(--feige-text-secondary);
  font-size: 12px;
}
/* 定向邀约：骑手选择 + 有效期待选 + 提交，同一行放得下就不换行 */
.v2-errand__invite-form {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
  margin: 8px 0;
}
.v2-errand__invite-rider {
  width: 240px;
}
.v2-errand__invite-ttl {
  width: 130px;
}
.v2-errand__note--error {
  color: var(--feige-danger-text);
}
.v2-errand__mono {
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: 12px;
  color: var(--feige-text-secondary);
}
.v2-errand__order-no {
  display: inline-block;
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--feige-text-primary);
  font-variant-numeric: tabular-nums;
}
/* 状态/完成方式、风险/阻断各两行：标签在上、补充事实在下，行高稳定 52，不再为两列各让 130px。 */
.v2-errand__stack {
  display: flex;
  flex-direction: column;
  gap: 2px;
  line-height: 18px;
}
.v2-errand__stack-sub {
  font-size: 12px;
  line-height: 18px;
  color: var(--feige-text-secondary);
}
.v2-errand__block {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.v2-errand__time {
  display: flex;
  flex-direction: column;
  line-height: 18px;
  font-variant-numeric: tabular-nums;
}
.v2-errand__time-sub {
  color: var(--feige-text-secondary);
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
  color: var(--feige-text-secondary);
  font-size: 13px;
}
.v2-errand__phase {
  padding: 48px 0;
  text-align: center;
  color: var(--feige-text-secondary);
}
.v2-errand__phase--error {
  color: var(--feige-danger-text);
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
  background: var(--feige-surface-2);
  border-radius: 4px;
  font-size: 12px;
  color: var(--feige-text-primary);
}
.v2-errand__reject {
  color: var(--feige-danger-text);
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
  color: var(--feige-text-secondary);
  font-size: 13px;
}
.v2-errand__dialog-note {
  margin: 8px 0 0;
  color: var(--feige-text-secondary);
  font-size: 12px;
}
</style>
