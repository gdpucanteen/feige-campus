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
        <el-input v-model="orderNoDraft" clearable :placeholder="t('admin.v2.errand.filterOrderNo')"
                  class="v2-errand__search" @keyup.enter="applyTextSearch" />
        <el-input v-model="sourceOrderNoDraft" clearable :placeholder="t('admin.v2.errand.filterSourceOrderNo')"
                  class="v2-errand__search" @keyup.enter="applyTextSearch" />
        <el-input v-model="riderIdDraft" clearable :placeholder="t('admin.v2.errand.filterRiderId')"
                  class="v2-errand__search" @keyup.enter="applyTextSearch" />
        <el-select v-model="campusIdFilter" clearable class="v2-errand__search"
                   :placeholder="t('admin.v2.errand.filterCampusId')">
          <el-option v-for="campus in campuses" :key="campus.campusId" :label="campus.name" :value="campus.campusId" />
        </el-select>
        <el-button @click="applyTextSearch">{{ t('admin.v2.errand.filterSearch') }}</el-button>
        <el-date-picker v-model="createdFromFilter" type="date" value-format="YYYY-MM-DD"
                        :placeholder="t('admin.v2.errand.filterCreatedFrom')" />
        <el-date-picker v-model="createdToFilter" type="date" value-format="YYYY-MM-DD"
                        :placeholder="t('admin.v2.errand.filterCreatedTo')" />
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
        <p class="v2-errand__table-scroll-note">{{ t('admin.v2.errand.tableScrollNote') }}</p>
        <el-table :data="activeList.rows.value" :class="['v2-errand__table', activeTab === 'orders' ? 'v2-errand__table--orders' : 'v2-errand__table--rescue']" @row-click="openDetail">
          <!-- 2026-11-13：订单页 10 列 1220、救援页 11 列 1330，对 1082 仍有 138/248px 横滚。
               合并「状态 + 完成方式」「阻断原因 + 风险」两组同源事实，编号/来源/时间收成短值或双行；
               全部改 min-width 让两页都恰好铺满 1082，不靠删列。 -->
          <el-table-column fixed="left" :label="t('admin.v2.errand.colOrderNo')" :min-width="activeTab === 'orders' ? 150 : 165">
            <template #default="{ row }">
              <span class="v2-errand__mono v2-errand__order-no" :title="asRow(row).orderNo">{{ asRow(row).orderNo }}</span>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.errand.colSource')" :min-width="activeTab === 'orders' ? 90 : 115">
            <template #default="{ row }">
              <!-- 来源是事实投影：NONE = 直接发单（含历史单），画成 — 而不是"未知" -->
              <span v-if="asRow(row).sourceKind !== 'NONE'">
                {{ errandSourceKindText(asRow(row).sourceKind) }}<br />
                <span class="v2-errand__mono" :title="asRow(row).sourceOrderId">{{ shortSourceId(asRow(row).sourceOrderId) }}</span>
              </span>
              <span v-else>—</span>
            </template>
          </el-table-column>
          <el-table-column :label="`${t('admin.v2.common.colState')} / ${t('admin.v2.errand.colCompletionMethod')}`" :min-width="activeTab === 'orders' ? 130 : 140">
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
          <el-table-column :label="`${t('admin.v2.errand.colRisk')} / ${t('admin.v2.errand.colBlockShort')}`" :min-width="activeTab === 'orders' ? 185 : 245">
            <template #default="{ row }">
              <div class="v2-errand__stack">
                <span><el-tag :type="riskLevelTag(asRow(row).riskLevel)">{{ riskLevelText(asRow(row).riskLevel) }}</el-tag></span>
                <span class="v2-errand__stack-sub v2-errand__block"
                      :title="asRow(row).blockReason === 'NONE' ? blockReasonText(asRow(row).blockReason) : `${t('admin.v2.errand.colBlockShort')} · ${blockReasonText(asRow(row).blockReason)}`">
                  {{ asRow(row).blockReason === 'NONE'
                    ? blockReasonText(asRow(row).blockReason)
                    : `${t('admin.v2.errand.colBlockShort')} · ${blockReasonText(asRow(row).blockReason)}` }}
                </span>
                <span v-if="activeTab === 'rescue' && asRow(row).nextStepReason"
                      class="v2-errand__stack-sub v2-errand__next-step">
                  {{ nextStepReasonText(asRow(row).nextStepReason) }}
                </span>
                <div v-for="signal in asRow(row).riskSignals ?? []" :key="signal.kind"
                     class="v2-errand__stack-sub">
                  <strong>{{ riskKindText(signal.kind) }}</strong> · {{ t(`admin.v2.slaTasks.${layerKey[signal.layer]}`) }}
                  <div v-if="signal.machineDeadline">{{ t('admin.v2.slaTasks.machineDeadline') }} · {{ formatRfc3339(signal.machineDeadline) }}</div>
                  <div v-if="signal.factUpdatedAt">{{ t('admin.v2.slaTasks.factUpdatedAt') }} · {{ formatRfc3339(signal.factUpdatedAt) }}</div>
                  <div v-if="signal.factState">{{ riskFactText(signal.factState) }}</div>
                  <div v-if="signal.kind === 'SOURCE_ABNORMAL'">{{ sourceStageText(asRow(row)) }}</div>
                </div>
                <span v-for="task in asRow(row).openSlaTasks" :key="task.id" class="v2-errand__stack-sub">
                  <router-link :to="{ name: 'V2ErrandSlaTasks', query: { taskId: task.id, orderId: asRow(row).id } }"
                               @click.stop>{{ t('admin.v2.slaTasks.history') }}</router-link>
                  {{ t('admin.v2.errandSla.colOwner') }}: {{ task.ownerDisplayName ?? task.owner ?? '—' }} ·
                  {{ t('admin.v2.slaTasks.nextFollowUp') }}: {{ formatRfc3339(task.nextFollowUpAt) || '—' }}
                </span>
              </div>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.errand.colDispute')" :min-width="activeTab === 'orders' ? 90 : 100">
            <template #default="{ row }">{{ disputeStatusText(asRow(row).disputeStatus) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.errand.colReward')" :min-width="activeTab === 'orders' ? 85 : 100" align="right">
            <template #default="{ row }">{{ formatMoneyMinor(asRow(row).rewardAmountMinor, asRow(row).currency) }}</template>
          </el-table-column>
          <el-table-column v-if="activeTab === 'rescue'" :label="t('admin.v2.errand.colWaited')" min-width="95">
            <template #default="{ row }">{{ elapsedText(asRow(row).createdAt, nowTick) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.errand.colAutoCompleteCountdown')" :min-width="activeTab === 'rescue' ? 170 : 150">
            <template #default="{ row }">
              <span v-if="asRow(row).autoCompleteDeadlineAt" class="v2-errand__deadline">
                <span>{{ timeParts(asRow(row).autoCompleteDeadlineAt)?.date }}</span>
                <span class="v2-errand__time-sub">{{ timeParts(asRow(row).autoCompleteDeadlineAt)?.time }}</span>
                <span class="v2-errand__time-sub">{{ t('admin.v2.errand.remaining', { time: remainingText(asRow(row).autoCompleteDeadlineAt, nowTick) }) }}</span>
              </span>
              <span v-else>—</span>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colCreatedAt')" min-width="155">
            <template #default="{ row }">
              <span v-if="timeParts(asRow(row).createdAt)" class="v2-errand__time">
                <span>{{ timeParts(asRow(row).createdAt)!.date }}</span>
                <span class="v2-errand__time-sub">{{ timeParts(asRow(row).createdAt)!.time }}</span>
              </span>
              <span v-else>—</span>
            </template>
          </el-table-column>
          <el-table-column fixed="right" :label="t('admin.v2.common.colActions')" width="88">
            <template #default="{ row }">
              <el-button link type="primary" @click.stop="openDetail(asRow(row))">{{ t('admin.v2.orders.viewDetail') }}</el-button>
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

        <div v-for="(label, section) in sensitiveSections" :key="section">
          <el-button v-if="detail.capabilities?.includes('errand.sensitive.' + section) && !loadedSections.includes(section)"
                     :disabled="sectionBusy" :data-test="'load-' + section" @click="loadSection(section)">
            {{ t('admin.v2.common.preview') }} · {{ t(label) }}
          </el-button>
          <span v-else-if="!detail.capabilities?.includes('errand.sensitive.' + section)">{{ t(label) }} · {{ t('admin.v2.common.permissionDenied') }}</span>
        </div>
        <el-alert v-if="sectionError" type="error" :title="sectionError" :closable="false" />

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
            <template #default="{ row }">{{ listJoin(row.tags ?? []) || '—' }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.errand.colComment')" min-width="160">
            <template #default="{ row }">{{ row.comment ?? '—' }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.errand.colCreatedAt')" min-width="150">
            <template #default="{ row }">{{ formatRfc3339(row.createdAt) }}</template>
          </el-table-column>
        </el-table>

        <h4 class="v2-errand__section">{{ t('admin.v2.errand.sectionEvidence') }}</h4>
        <p v-if="detail.evidence?.length === 0" class="v2-errand__note">{{ t('admin.v2.errand.noEvidence') }}</p>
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

        <h4 v-if="detail.location" class="v2-errand__section">{{ t('admin.v2.errand.sectionLocation') }}</h4>
        <el-descriptions v-if="detail.location" :column="2" border>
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

        <h4 class="v2-errand__section">{{ t('admin.v2.errand.sectionHandoffHistory') }}</h4>
        <p class="v2-errand__note">{{ t('admin.v2.errand.currentCustodian', {
          rider: detail.riderId ?? t('admin.v2.errand.notTaken'),
        }) }}</p>
        <el-button v-if="!handoffLoaded && detail.capabilities?.includes('errand.sensitive.location')" :disabled="sectionBusy"
                   data-test="load-handoff-history" @click="loadHistory">{{ t('admin.v2.common.preview') }}</el-button>
        <el-alert v-if="handoffHistoryError" type="error" :closable="false"
                  :title="t('admin.v2.errand.handoffHistoryLoadError', { reason: handoffHistoryError })" />
        <el-empty v-else-if="handoffLoaded && handoffHistory.items.length === 0"
                  :description="t('admin.v2.errand.handoffHistoryEmpty')" />
        <el-timeline v-else-if="handoffLoaded">
          <el-timeline-item v-for="segment in handoffHistory.items" :key="segment.handoffId"
                            :timestamp="formatRfc3339(segment.handoffAt)">
            <p>{{ t('admin.v2.errand.handoffRiderPair', { from: segment.fromRider, to: segment.toRider }) }}</p>
            <p>{{ t('admin.v2.errand.handoffStage', { stage: orderStateText(segment.stage) }) }}</p>
            <p>{{ t('admin.v2.errand.handoffConsentPair', {
              from: segment.fromConsentVersion ?? t('admin.v2.errand.handoffUnknown'),
              fromText: segment.fromConsentTextVersion ?? t('admin.v2.errand.handoffUnknown'),
              to: segment.toConsentVersion,
              toText: segment.toConsentTextVersion,
            }) }}</p>
            <p>{{ t('admin.v2.errand.handoffCoordinatesExpire', {
              time: formatRfc3339(segment.coordinatesExpiresAt),
            }) }}</p>
          </el-timeline-item>
        </el-timeline>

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

        <!-- 定向邀约（V175）：邀请动作只在 PAID 且没人接时出现；邀约结果对所有订单状态都可回查。 -->
        <section>
          <h4 class="v2-errand__section">{{ t('admin.v2.errand.invite.title') }}</h4>
          <p v-if="inviteOpenable" class="v2-errand__note">{{ t('admin.v2.errand.invite.hint') }}</p>
          <div v-if="inviteOpenable" class="v2-errand__invite-form">
            <form class="v2-errand__invite-search" @submit.prevent="searchCandidates">
              <el-input v-model="candidateDraft" clearable maxlength="64" class="v2-errand__invite-rider"
                        :aria-label="t('admin.v2.errand.invite.searchHint')" :placeholder="t('admin.v2.errand.invite.searchHint')" />
              <el-button native-type="submit">{{ t('admin.v2.errand.invite.search') }}</el-button>
            </form>

            <el-select v-model="inviteRiderId" clearable :disabled="inviteSubmitting || !!pendingInvite"
                       :placeholder="t('admin.v2.errand.invite.pickRider')" class="v2-errand__invite-rider">
              <el-option v-for="rider in candidateOptions" :key="rider.riderId" :value="rider.riderId"
                         :disabled="!rider.invitable" :label="riderLabel(rider)" />
            </el-select>
            <el-select v-model="inviteTtlMinutes" :disabled="inviteSubmitting || !!pendingInvite" class="v2-errand__invite-ttl">
              <el-option v-for="minutes in INVITE_TTL_OPTIONS" :key="minutes" :value="minutes"
                         :label="t(`admin.v2.errand.invite.ttl${minutes}`)" />
            </el-select>
            <el-button type="primary" :loading="inviteSubmitting" :disabled="!pendingInvite && !selectedCandidate?.invitable"
                       @click="submitInvite">{{ pendingInvite ? t('admin.v2.errand.invite.retryRequest') : invites.some(item => item.riderId === inviteRiderId) ? t('admin.v2.errand.invite.reinvite') : t('admin.v2.errand.invite.submit') }}</el-button>
          </div>
          <p v-if="inviteSubmitError" role="alert" class="v2-errand__note v2-errand__note--error">{{ inviteSubmitError }}</p>
          <p v-if="inviteOpenable && pendingInvite && !inviteSubmitting" class="v2-errand__note">{{ t('admin.v2.errand.invite.unknownResult') }}</p>
          <p v-if="inviteOpenable && inviteRidersLoading" role="status" class="v2-errand__note">{{ t('admin.v2.errand.invite.searchLoading') }}</p>
          <p v-else-if="inviteOpenable && inviteRidersError" class="v2-errand__note v2-errand__note--error">
            {{ inviteRidersError }}
            <el-button size="small" text type="primary" @click="loadInviteRiders(!!candidateCursor)">{{ t('admin.v2.common.retry') }}</el-button>
          </p>
          <el-button v-else-if="inviteOpenable && candidateCursor" text type="primary" @click="loadInviteRiders(true)">{{ t('admin.v2.errand.invite.more') }}</el-button>
          <p v-else-if="inviteOpenable && inviteRiders.length === 0" class="v2-errand__note">{{ t('admin.v2.errand.invite.noRider') }}</p>

          <h4 class="v2-errand__section">{{ t('admin.v2.errand.invite.invitedTitle') }}</h4>
          <p class="v2-errand__note">{{ t('admin.v2.errand.invite.historyHint') }}</p>
          <p v-if="inviteErrorText" class="v2-errand__note v2-errand__note--error">
            {{ inviteErrorText }}
            <el-button size="small" text type="primary" @click="reopenDetail">{{ t('admin.v2.common.retry') }}</el-button>
          </p>
          <template v-else>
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
            <el-table-column :label="t('admin.v2.errand.invite.historyTitle')" min-width="260">
              <template #default="{ row }">
                <div v-if="row?.events?.length" class="v2-errand__invite-events">
                  <div v-for="event in row?.events ?? []" :key="event.eventId" class="v2-errand__invite-event">
                    <span>{{ inviteEventText(event.type) }}</span>
                    <time>{{ formatRfc3339(event.occurredAt) }}</time>
                  </div>
                </div>
                <span v-else>—</span>
              </template>
            </el-table-column>
            </el-table>
          </template>
        </section>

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
          <el-button type="primary" :disabled="submitting || (pendingExecution ? !pendingExecution.includes('_DISPUTE_') : !disputeOpen)"
                     @click="openDispute">{{ t('admin.v2.errand.actionResolveDispute') }}</el-button>
          <el-button :disabled="submitting" @click="openRisk">{{ t('admin.v2.errand.actionMarkRisk') }}</el-button>
          <el-button type="danger" :disabled="submitting || (pendingExecution ? pendingExecution !== 'ERRAND_RIDER_DEFAULT' : !detail.riderId)"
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
          <el-descriptions-item :label="t('admin.v2.errand.colAuditedAt')">{{ formatRfc3339(profile.auditedAt) || '—' }}</el-descriptions-item>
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
          <el-radio-group v-model="disputeUpholdUser" :disabled="!!disputeRecovery || submitting">
            <el-radio :value="true">{{ t('admin.v2.errand.upholdUser', { suffix: detail?.dispute?.kind === 'POST_SALE' ? t('admin.v2.errand.upholdSuffixRestore') : t('admin.v2.errand.upholdSuffixBack') }) }}</el-radio>
            <el-radio :value="false">{{ t('admin.v2.errand.upholdOriginal') }}</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item :label="t('admin.v2.errand.colResolution')">
          <el-input v-model="disputeNote" :disabled="!!disputeRecovery || submitting" type="textarea" :rows="3" maxlength="500" show-word-limit
                    :placeholder="t('admin.v2.errand.placeholderReason500')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.errand.colApprovalId')">
          <el-input v-model="disputeApprovalId" :disabled="!!disputeRecovery || submitting" :placeholder="t('admin.v2.errand.disputeApprovalPlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.errand.colDispositionReason')">
          <el-input v-model="disputeReason" :disabled="!!disputeRecovery || submitting" type="textarea" :rows="3" maxlength="500" show-word-limit
                    :placeholder="t('admin.v2.errand.placeholderReason500')" />
        </el-form-item>
      </el-form>
      <p class="v2-errand__dialog-note">
        {{ t('admin.v2.errand.disputeDialogNote') }}
      </p>
      <p v-if="disputeRecovery" class="v2-errand__dialog-note">{{ t('admin.v2.errand.executionRecover') }}</p>
      <el-input v-model="disputeOtp" type="password" autocomplete="one-time-code"
                :placeholder="t('admin.v2.errand.executionOtp')" />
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
          <el-input v-model="defaultApprovalId" :disabled="!!defaultRecovery || submitting" :placeholder="t('admin.v2.errand.requiredApprovalPlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.errand.colJudgmentReason')">
          <el-input v-model="defaultReason" :disabled="!!defaultRecovery || submitting" type="textarea" :rows="3" maxlength="500" show-word-limit
                    :placeholder="t('admin.v2.errand.placeholderReason500')" />
        </el-form-item>
      </el-form>
      <p v-if="defaultRecovery" class="v2-errand__dialog-note">{{ t('admin.v2.errand.executionRecover') }}</p>
      <el-input v-model="defaultOtp" type="password" autocomplete="one-time-code"
                :placeholder="t('admin.v2.errand.executionOtp')" />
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
 *  - 重置收货码的 approvalId 自后端 D2 策略起是非资金动作的可选审计备注（缺位不再 409）；
 *    本页按可选透传，只在填了非空串时校验 UUID 形状（形状非法的串服务端必 400，先拦下）。
 *  - 收货码事实只有计数与锁定（attempts/maxAttempts/lockedUntil/resetCount），哈希/密文/明文
 *    在应用服务投影层就不存在 —— 界面明示"码值不可见"，不提供任何码值输入框。
 *  - 联系方式查看是敏感读：手机号只出现在那一次响应体；auditLogId 必须回显（"已审计"的证据），
 *    phone 缺席是事实（该方手机号缺失或策略隐藏），如实呈现不伪装成功。
 *  - 列表页携带服务端时刻；倒计时通过服务端偏移校正浏览器显示时间。
 *
 * 状态机五态：两张列表各自由 useCursorList 提供 loading/empty/error/success/submitting；
 * 详情抽屉复用 loading/empty/error/success，动作期（activeAction 非空）即 submitting ——
 * 动作进行中按住抽屉与刷新控件，防止同一幂等键被点成两次。
 */
import { useRoute } from 'vue-router'
import { computed, onActivated, onDeactivated, onMounted, onUnmounted, ref, shallowRef, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useI18n } from 'vue-i18n'
import { verificationSession } from '../../api/session'
import { ERRAND_DISPUTE_OPERATIONS, beginErrandAttempt, sendErrandAttempt, readErrandAttempt, readErrandOperation } from '../shared/errandExecution'
import { generateIdempotencyKey, V2ApiError, type CursorPage } from '../../api/client'
import {
  declareErrandRiderDefault,
  getAdminErrandOrder,
  getAdminErrandHandoffHistory,
  getAdminErrandOrderRating,
  getAdminUserErrandProfile,
  inviteErrandRider,
  listErrandRiderCandidates,
  getErrandCampus,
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
  isUuidV7,
  listJoin,
  locationStatusTag,
  locationStatusText,
  qualificationLevelText,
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

const { t, te } = useI18n()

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
  orderNo?: string
  sourceOrderNo?: string
  riderId?: string
  campusId?: string
  createdFrom?: string
  createdTo?: string
}

const activeTab = ref<'orders' | 'rescue'>('orders')

const stateFilter = ref<'' | ErrandState>('')
const blockReasonFilter = ref<'' | BlockReason>('')
const riskLevelFilter = ref<'' | RiskLevel>('')
const sourceFilter = ref<'' | SourceKind>('')
const closeKindFilter = ref<'' | CloseKind>('')
const disputeOpenOnly = ref(false)
const pendingConfirmationOnly = ref(false)
const orderNoFilter = ref('')
const sourceOrderNoFilter = ref('')
const riderIdFilter = ref('')
const campusIdFilter = ref('')
const campuses = shallowRef<Array<{ campusId: string; name: string }>>([])
const orderNoDraft = ref('')
const sourceOrderNoDraft = ref('')
const riderIdDraft = ref('')
const createdFromFilter = ref('')
const createdToFilter = ref('')

function dateBoundary(value: string, endOfDay = false): string | undefined {
  if (!value) return undefined
  const date = new Date(`${value}T00:00:00`)
  if (endOfDay) date.setDate(date.getDate() + 1)
  return date.toISOString()
}

function applyTextSearch(): void {
  orderNoFilter.value = orderNoDraft.value.trim()
  sourceOrderNoFilter.value = sourceOrderNoDraft.value.trim()
  riderIdFilter.value = riderIdDraft.value.trim()
}

const orders = useCursorList<AdminErrandOrderRow, OrderFilters>({
  fetchPage: async (query) => syncServerClock(await listAdminErrandOrders(query)),
  filter: () => ({
    state: stateFilter.value === '' ? undefined : stateFilter.value,
    blockReason: blockReasonFilter.value === '' ? undefined : blockReasonFilter.value,
    riskLevel: riskLevelFilter.value === '' ? undefined : riskLevelFilter.value,
    sourceKind: sourceFilter.value === '' ? undefined : sourceFilter.value,
    closeKind: closeKindFilter.value === '' ? undefined : closeKindFilter.value,
    disputeOpen: disputeOpenOnly.value || undefined,
    pendingConfirmation: pendingConfirmationOnly.value || undefined,
    orderNo: orderNoFilter.value.trim() || undefined,
    sourceOrderNo: sourceOrderNoFilter.value.trim() || undefined,
    riderId: riderIdFilter.value.trim() || undefined,
    campusId: campusIdFilter.value.trim() || undefined,
    createdFrom: dateBoundary(createdFromFilter.value),
    createdTo: dateBoundary(createdToFilter.value, true),
  }),
})

// 救援队列懒加载：切到该页签时才打第一枪，避免挂载即双请求。
const queueStarted = ref(false)
const queueReason = ref<'' | BlockReason>('')
const queue = useCursorList<AdminErrandOrderRow, { blockReason?: BlockReason }>({
  fetchPage: async (query) => syncServerClock(await listErrandRescueQueue(query)),
  filter: () => ({ blockReason: queueReason.value === '' ? undefined : queueReason.value }),
})

const queueReasonOptions = computed(() => ERRAND_BLOCK_REASON_DOMAIN.filter((value) => value !== 'NONE'))

const activeList = computed<CursorList<AdminErrandOrderRow>>(() => (activeTab.value === 'rescue' ? queue : orders))

/** 七枚筛选都进了 SQL ⇒ 改任何一枚都要重新打服务端（游标属于旧条件，本地续翻只会错页）。 */
watch([stateFilter, blockReasonFilter, riskLevelFilter, sourceFilter, closeKindFilter, disputeOpenOnly,
  pendingConfirmationOnly, orderNoFilter, sourceOrderNoFilter, riderIdFilter, campusIdFilter,
  createdFromFilter, createdToFilter], () => void orders.reload())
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

const layerKey = { WARN: 'layerWarn', BREACH: 'layerBreach', CRITICAL: 'layerCritical' } as const
const factKey = {
  COMMAND_MISSING: 'commandMissing', PENDING: 'pendingReceipt', APPLIED: 'appliedReceipt',
  REJECTED: 'rejectedReceipt', SOURCE_FACTS_UNCONFIRMED: 'sourceUnconfirmed',
  SOURCE_DISPUTE_OPEN: 'sourceDisputeOpen', UNCONFIRMED: 'factUnconfirmed',
} as const

function riskFactText(state: string) {
  return t(`admin.v2.slaTasks.${Object.hasOwn(factKey, state) ? factKey[state as keyof typeof factKey] : 'factUnconfirmed'}`)
}

function riskKindText(kind: Schemas['AdminErrandRiskSignal']['kind']) {
  const keys = {
    ACCEPT_DUE_SOON: 'kindAcceptDueSoon', PICKUP_OVERDUE: 'kindPickupOverdue', DELIVERY_OVERDUE: 'kindDeliveryOverdue',
    PAYMENT_UNCONFIRMED: 'kindPaymentUnconfirmed', REFUND_UNCONFIRMED: 'kindRefundUnconfirmed',
    HANDOFF_INTERRUPTED: 'kindHandoffInterrupted', SOURCE_ABNORMAL: 'kindSourceAbnormal',
    DISPUTE_OPEN: 'kindDisputeOpen', AUTO_COMPLETE_BLOCK: 'kindAutoCompleteBlock',
  } as const
  return t(`admin.v2.slaTasks.${keys[kind]}`)
}

function sourceStageText(row: AdminErrandOrderRow) {
  if (row.deliveredAt || row.state === 'DELIVERED_AWAITING_CONFIRMATION') return t('admin.v2.slaTasks.afterDelivery')
  if (row.state === 'PICKED_UP') return t('admin.v2.slaTasks.afterPickup')
  if (['UNPAID', 'PAID', 'ACCEPTED'].includes(row.state)) return t('admin.v2.slaTasks.beforePickup')
  return t('admin.v2.slaTasks.factUnconfirmed')
}

function nextStepReasonText(reason: Schemas['AdminErrandNextStepReason'] | undefined): string {
  return reason ? t(`admin.v2.errand.nextStep.${reason}`) : ''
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
let serverClockOffset = 0
function syncServerClock<T>(page: CursorPage<T>): CursorPage<T> {
  if (page.serverNow) {
    const parsedServerTime = Date.parse(page.serverNow)
    if (Number.isFinite(parsedServerTime)) {
      serverClockOffset = parsedServerTime - Date.now()
      nowTick.value = parsedServerTime
    }
  }
  return page
}
let ticker: ReturnType<typeof setInterval> | null = null
onMounted(() => {
  ticker = setInterval(() => { nowTick.value = Date.now() + serverClockOffset }, 30_000)
})
onMounted(() => {
  void orders.reload()
  void loadCampuses()
})

async function loadCampuses(): Promise<void> {
  try {
    const campus = await getErrandCampus()
    campuses.value = campus.name ? [{ campusId: campus.campusId, name: campus.name }] : []
  } catch {
    campuses.value = []
  }
}
onUnmounted(() => {
  if (ticker !== null) clearInterval(ticker)
})

// ---------------------------------------------------------------- 详情抽屉

type DetailPhase = 'idle' | 'loading' | 'empty' | 'error' | 'success'

const drawerVisible = ref(false)
const detailPhase = ref<DetailPhase>('idle')
const detailErrorText = ref('')
const detail = shallowRef<AdminErrandOrderDetail | null>(null)
const handoffHistory = shallowRef<Schemas['AdminErrandHandoffLocationHistory']>({ items: [], serverNow: '' })
const handoffHistoryError = ref('')
const handoffLoaded = ref(false)
const sectionBusy = ref(false)
const sectionError = ref('')
type SensitiveSection = 'evidence' | 'location' | 'fulfillment' | 'contact' | 'receipt-status'
const sensitiveSections: Record<SensitiveSection, string> = {
  evidence: 'admin.v2.errand.sectionEvidence', location: 'admin.v2.errand.sectionLocation',
  fulfillment: 'admin.v2.errand.sectionItems', contact: 'admin.v2.errand.sectionPhoneWindow',
  'receipt-status': 'admin.v2.errand.sectionReceipt',
}
const loadedSections = ref<SensitiveSection[]>([])
async function loadSection(section: SensitiveSection) {
  const order = detail.value
  if (!order || sectionBusy.value || !order.capabilities.includes('errand.sensitive.' + section)) return
  const generation = detailGen
  sectionBusy.value = true
  sectionError.value = ''
  try {
    const data = await getAdminErrandOrder(order.id, undefined, [section])
    if (generation !== detailGen || !detail.value) return
    const fields = {
      evidence: { evidence: data.evidence },
      location: { location: data.location },
      fulfillment: { pickupPoint: data.pickupPoint, deliverToPoint: data.deliverToPoint,
        itemDescription: data.itemDescription, dispute: data.dispute },
      contact: { phoneWindow: data.phoneWindow },
      'receipt-status': { receipt: data.receipt },
    }
    detail.value = { ...detail.value, ...fields[section] }
    loadedSections.value.push(section)
  } catch (cause) {
    if (generation === detailGen) sectionError.value = describeLoadFailure(cause)
  } finally {
    if (generation === detailGen) sectionBusy.value = false
  }
}
async function loadHistory() {
  const order = detail.value
  if (!order || sectionBusy.value || !order.capabilities.includes('errand.sensitive.location')) return
  const generation = detailGen
  sectionBusy.value = true
  handoffHistoryError.value = ''
  try {
    const history = await getAdminErrandHandoffHistory(order.id)
    if (generation !== detailGen) return
    handoffHistory.value = history
    handoffLoaded.value = true
  } catch (cause) {
    if (generation === detailGen) handoffHistoryError.value = describeLoadFailure(cause)
  } finally {
    if (generation === detailGen) sectionBusy.value = false
  }
}
const orderRatings = ref<Schemas['AdminErrandRatingView'][]>([])
const inviteErrorText = ref('')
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

const route = useRoute()
const pageActive = ref(true)
let executionGeneration = 0
function invalidateExecution(): void {
  executionGeneration++
  disputeOtp.value = ''
  defaultOtp.value = ''
  disputeDialogVisible.value = false
  defaultDialogVisible.value = false
  if (activeAction.value === 'dispute' || activeAction.value === 'default') activeAction.value = null
}
onActivated(() => { pageActive.value = true })
onDeactivated(() => {
  pageActive.value = false
  invalidateExecution()
})
onUnmounted(invalidateExecution)
watch(() => pageActive.value && route?.name === 'V2Errand' ? route.query.orderId : undefined, id => {
  if (typeof id === 'string' && isUuidV7(id)) openOrderById(id)
}, { immediate: true, flush: 'post' })
function openDetail(row: AdminErrandOrderRow): void { openOrderById(row.id) }
function openOrderById(id: string): void {
  invalidateExecution()
  activeOrderId.value = id
  contactResult.value = null
  drawerVisible.value = true
  void loadDetail(id)
}

function reopenDetail(): void {
  if (activeOrderId.value !== '') void loadDetail(activeOrderId.value)
}

/**
 * 请求代次：连续点两行时，慢的旧响应不得覆盖新行的事实（详情/评价/邀约名单都受它守）。
 * 评分与邀约是详情之后的"锦上添花"请求——它们落地前同样先验代次，超代的整批丢弃。
 */
let detailGen = 0

watch(drawerVisible, (visible) => {
  if (visible) return
  // 抽屉关闭后使未完成的详情/历史响应失效，避免切账号后迟到的定位历史回填到隐藏状态。
  detailGen += 1
  resetInviteForm()
  invites.value = []
  handoffHistory.value = { items: [], serverNow: '' }
  handoffHistoryError.value = ''
}, { flush: 'sync' })
onUnmounted(() => { ++detailGen; ++candidateGen })

async function loadDetail(orderId: string): Promise<void> {
  const gen = ++detailGen
  resetInviteForm(orderId)
  detailPhase.value = 'loading'
  detailErrorText.value = ''
  detail.value = null
  sectionBusy.value = false
  loadedSections.value = []
  sectionError.value = ''
  handoffLoaded.value = false
  handoffHistory.value = { items: [], serverNow: '' }
  handoffHistoryError.value = ''
  orderRatings.value = []
  inviteErrorText.value = ''
  // 上一单的已邀名单不许闪进新单抽屉：进来先清空，加载完成后按本单事实回填
  invites.value = []
  try {
    const loaded = await getAdminErrandOrder(orderId)
    if (gen !== detailGen) return
    detail.value = loaded
    // 评价（P0-1）非详情主链：失败不阻断抽屉，仅该段显示为空态
    const ratings = await getAdminErrandOrderRating(orderId).catch(() => [])
    if (gen !== detailGen) return
    orderRatings.value = ratings
    detailPhase.value = 'success'
    // 邀约名单同样是"锦上添花"：取不到不挡详情，也不冒充"没请过"
    const invitePage = await listErrandRiderInvites(orderId).catch((cause) => {
      if (gen === detailGen) inviteErrorText.value = describeLoadFailure(cause)
      return null
    })
    if (gen !== detailGen) return
    invites.value = invitePage?.items ?? []
    if (inviteOpenable.value) void loadInviteRiders()
  } catch (cause) {
    if (gen !== detailGen) return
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
type Candidate = Schemas['AdminErrandRiderCandidate']
const inviteRiders = ref<Candidate[]>([])
const inviteRidersLoading = ref(false)
const inviteRidersError = ref('')
const inviteSubmitError = ref('')
const candidateDraft = ref('')
const candidateQuery = ref('')
const candidateCursor = ref<string | null>(null)
const selectedCandidate = ref<Candidate | null>(null)
const candidateOptions = computed(() => selectedCandidate.value && !inviteRiders.value.some(item => item.riderId === selectedCandidate.value?.riderId)
  ? [selectedCandidate.value, ...inviteRiders.value] : inviteRiders.value)
let candidateGen = 0
const inviteRiderId = ref('')
const inviteSubmitting = ref(false)
type InviteAttempt = { candidate: Candidate; ttl: number; key: string }
const attempts = new Map<string, InviteAttempt>()
const rejectedAttempts = new Map<string, InviteAttempt>()
const pendingInvite = shallowRef<InviteAttempt | null>(null)
watch(inviteRiderId, id => {
  selectedCandidate.value = candidateOptions.value.find(item => item.riderId === id) ?? null
}, { flush: 'sync' })

/** 有效期档位（分钟）：给"人话档位"而不是分钟输入框；缺省 120 与服务端缺省一致。 */
const INVITE_TTL_OPTIONS = [30, 60, 120, 360, 720, 1440] as const
const inviteTtlMinutes = ref<number>(120)

/** 只有"可接单"态（已付款且还没有骑手）才挂邀约入口：别的状态请了也接不了。 */
const inviteOpenable = computed(() => {
  const current = detail.value
  if (!current) return false
  return current.state === 'PAID' && !current.riderId
})

function resetInviteForm(orderId?: string): void {
  ++candidateGen
  candidateDraft.value = candidateQuery.value = ''
  candidateCursor.value = null
  inviteRiders.value = []
  inviteRidersLoading.value = inviteSubmitting.value = false
  inviteRidersError.value = inviteSubmitError.value = ''
  const attempt = orderId ? attempts.get(orderId) : undefined
  pendingInvite.value = attempt ?? null
  selectedCandidate.value = attempt?.candidate ?? null
  inviteRiderId.value = attempt?.candidate.riderId ?? ''
  inviteTtlMinutes.value = attempt?.ttl ?? 120
}

function searchCandidates(): void {
  candidateQuery.value = candidateDraft.value.trim()
  void loadInviteRiders()
}

async function loadInviteRiders(append = false): Promise<void> {
  if (!inviteOpenable.value || !drawerVisible.value || (append && (!candidateCursor.value || inviteRidersLoading.value))) return
  const gen = ++candidateGen
  const cursor = append ? candidateCursor.value : null
  if (!append) {
    candidateCursor.value = null
    inviteRiders.value = []
  }
  inviteRidersLoading.value = true
  inviteRidersError.value = ''
  try {
    const page = await listErrandRiderCandidates(activeOrderId.value, {
      limit: 50, ...(candidateQuery.value && { q: candidateQuery.value }), ...(cursor && { cursor }),
    })
    if (gen !== candidateGen) return
    const rows = new Map(inviteRiders.value.map(item => [item.riderId, item]))
    for (const item of page.items) rows.set(item.riderId, item)
    inviteRiders.value = [...rows.values()]
    selectedCandidate.value = rows.get(inviteRiderId.value) ?? selectedCandidate.value
    candidateCursor.value = page.hasMore ? page.nextCursor : null
  } catch (cause) {
    if (gen === candidateGen) inviteRidersError.value = describeLoadFailure(cause)
  } finally {
    if (gen === candidateGen) inviteRidersLoading.value = false
  }
}

function riderLabel(rider: Candidate): string {
  const reason = rider.invitable ? '' : ' · ' + t(`admin.v2.errand.invite.eligibility.${rider.eligibilityReason}`)
  return (rider.displayName || rider.riderId) + ' · ' + qualificationLevelText(rider.qualification) + reason
}

function invitedRiderLabel(riderId: string): string {
  return candidateOptions.value.find(item => item.riderId === riderId)?.displayName || riderId
}

function inviteStateText(row: AdminErrandRiderInviteRow): string {
  switch (row.state) {
    case 'DECLINED': return t('admin.v2.errand.invite.stateDeclined')
    case 'EXPIRED': return t('admin.v2.errand.invite.stateExpired')
    case 'ACCEPTED': return t('admin.v2.errand.invite.stateAccepted')
    case 'TAKEN': return t('admin.v2.errand.invite.stateTaken')
    case 'ORDER_CLOSED': return t('admin.v2.errand.invite.stateOrderClosed')
    default: return t('admin.v2.errand.invite.statePending')
  }
}

function inviteStateTag(row: AdminErrandRiderInviteRow): 'warning' | 'info' | 'success' {
  if (row.state === 'ACCEPTED') return 'success'
  if (row.state === 'PENDING') return 'warning'
  return 'info'
}

function inviteEventText(type: AdminErrandRiderInviteRow['events'][number]['type']): string {
  switch (type) {
    case 'LEGACY_SNAPSHOT': return t('admin.v2.errand.invite.eventLegacySnapshot')
    case 'INVITED': return t('admin.v2.errand.invite.eventInvited')
    case 'REINVITED': return t('admin.v2.errand.invite.eventReinvited')
    case 'ACCEPTED': return t('admin.v2.errand.invite.eventAccepted')
    case 'DECLINED': return t('admin.v2.errand.invite.eventDeclined')
    case 'EXPIRED': return t('admin.v2.errand.invite.eventExpired')
    case 'TAKEN': return t('admin.v2.errand.invite.eventTaken')
    case 'ORDER_CLOSED': return t('admin.v2.errand.invite.eventOrderClosed')
    case 'NOTIFICATION_QUEUED': return t('admin.v2.errand.invite.eventNotificationQueued')
    case 'NOTIFICATION_PUBLISH_FAILED': return t('admin.v2.errand.invite.eventNotificationPublishFailed')
  }
}

async function submitInvite(): Promise<void> {
  const current = detail.value
  if (!current || !drawerVisible.value || !inviteOpenable.value || inviteSubmitting.value) return
  const selected = selectedCandidate.value
  if (!pendingInvite.value && !selected?.invitable) return
  const rejected = rejectedAttempts.get(current.id)
  const replay = rejected && rejected.candidate.riderId === selected?.riderId && rejected.ttl === inviteTtlMinutes.value ? rejected : null
  const attempt = pendingInvite.value ?? replay ?? { candidate: selected!, ttl: inviteTtlMinutes.value, key: generateIdempotencyKey() }
  const gen = detailGen
  attempts.set(current.id, attempt)
  pendingInvite.value = attempt
  inviteSubmitting.value = true
  inviteSubmitError.value = ''
  try {
    const created = await inviteErrandRider(current.id, {
      riderId: attempt.candidate.riderId, ttlMinutes: attempt.ttl === 120 ? undefined : attempt.ttl,
    }, { idempotencyKey: attempt.key })
    if (gen !== detailGen) return
    attempts.delete(current.id)
    rejectedAttempts.delete(current.id)
    pendingInvite.value = null
    inviteErrorText.value = ''
    invites.value = [created, ...invites.value.filter(row => row.riderId !== created.riderId)]
    inviteRiderId.value = ''
    ElMessage.success(t('admin.v2.errand.invite.done'))
  } catch (cause) {
    if (gen !== detailGen) return
    let message = describeLoadFailure(cause)
    if (cause instanceof V2ApiError && !cause.retryable && cause.httpStatus >= 400 && cause.httpStatus < 500) {
      attempts.delete(current.id)
      pendingInvite.value = null
      rejectedAttempts.set(current.id, attempt)
      const reasonKey = 'admin.v2.errand.invite.eligibility.' + cause.message
      if (cause.code === 'ERRAND_RIDER_NOT_ELIGIBLE' && te(reasonKey)) message = t(reasonKey) + ' · ' + message
      if (cause.httpStatus === 409 || cause.code === 'ERRAND_RIDER_NOT_ELIGIBLE') void loadDetail(current.id)
    }
    inviteSubmitError.value = message
  } finally {
    if (gen === detailGen) inviteSubmitting.value = false
  }
}

// ---------------------------------------------------------------- 敏感动作一：重置收货码

const resetDialogVisible = ref(false)
const resetApprovalId = ref('')
const resetReason = ref('')
let pendingReset: { fingerprint: string; key: string } | null = null

function openReset(): void {
  resetApprovalId.value = ''
  resetReason.value = ''
  resetDialogVisible.value = true
}

/** 校验顺序即"先挡住必然 400 的那一类"：审批单形状（填了才查）→ 理由长度（进审计，与服务端下限同源）。
 *  D2 后 approvalId 是可选审计备注：缺位透传 undefined，不再替服务端把可做的动作拦下来。 */
function prepareReset(): { ok: true; body: Schemas['AdminErrandReceiptResetRequest'] } | { ok: false; warning: string } {
  const approval = resetApprovalId.value.trim()
  if (approval !== '' && !isUuidV7(approval)) {
    return { ok: false as const, warning: t('admin.v2.errand.approvalIdMalformed') }
  }
  const text = resetReason.value.trim()
  if (text.length < 2) return { ok: false as const, warning: t('admin.v2.errand.resetReasonTooShort') }
  if (text.length > 500) return { ok: false as const, warning: t('admin.v2.errand.resetReasonTooLong') }
  return { ok: true as const, body: { reason: text, approvalId: approval === '' ? undefined : approval } }
}

async function confirmReset(): Promise<void> {
  if (!detail.value || submitting.value) return
  const generation = detailGen
  const orderId = detail.value.id
  const prepared = prepareReset()
  if (!prepared.ok) {
    ElMessage.warning(prepared.warning)
    return
  }
  const confirmed = await boxConfirm(t('admin.v2.errand.actionResetReceipt'),
    t('admin.v2.errand.confirmResetMessage', { orderNo: detail.value.orderNo }))
  if (!confirmed || generation !== detailGen || submitting.value) return
  const fingerprint = JSON.stringify([orderId, prepared.body.reason, prepared.body.approvalId])
  if (pendingReset?.fingerprint !== fingerprint) pendingReset = { fingerprint, key: generateIdempotencyKey() }
  activeAction.value = 'reset'
  try {
    const receipt = await resetErrandReceiptCode(orderId, prepared.body, { idempotencyKey: pendingReset.key })
    pendingReset = null
    if (generation !== detailGen) return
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
    profileError.value = describeLoadFailure(error)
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
  const generation = detailGen
  const orderId = detail.value.id
  const prepared = prepareContact()
  if (!prepared.ok) {
    ElMessage.warning(prepared.warning)
    return
  }
  const confirmed = await boxConfirm(t('admin.v2.errand.actionViewContact'),
    t('admin.v2.errand.confirmContactMessage', { orderNo: detail.value.orderNo }))
  if (!confirmed || generation !== detailGen || submitting.value) return
  activeAction.value = 'contact'
  try {
    const contact = await viewAdminErrandContact(orderId, prepared.body)
    if (generation !== detailGen) return
    contactResult.value = contact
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
const executionRevision = ref(0)
const pendingExecution = computed(() => {
  void executionRevision.value
  if (!detail.value) return null
  try {
    return readErrandOperation(verificationSession(), detail.value.id)
  } catch {
    return 'INVALID'
  }
})

const disputeOpen = computed(() => detail.value?.dispute?.status === 'OPEN')

// 动作一：裁决争议（待确认期 / 售后期按 kind 分流到不同端点，共用一份表单）
const disputeDialogVisible = ref(false)
const disputeOtp = ref('')
let disputeSession = ''
const disputeRecovery = ref('')
watch(disputeDialogVisible, (visible) => {
  if (!visible) {
    executionGeneration++
    disputeOtp.value = ''
    if (activeAction.value === 'dispute') activeAction.value = null
  }
}, { flush: 'sync' })
const disputeUpholdUser = ref(true)
const disputeNote = ref('')
const disputeApprovalId = ref('')
const disputeReason = ref('')

function openDispute(): void {
  executionGeneration++
  disputeSession = verificationSession()
  disputeRecovery.value = ''
  disputeOtp.value = ''
  disputeUpholdUser.value = true
  disputeNote.value = ''
  disputeApprovalId.value = ''
  disputeReason.value = ''
  const orderId = detail.value?.id
  if (!orderId) return
  try {
    const operation = readErrandOperation(disputeSession, orderId)
    if (ERRAND_DISPUTE_OPERATIONS.some((action) => action === operation)) {
      const pending = readErrandAttempt<Schemas['ErrandDisputeResolveRequest']>(disputeSession, orderId, operation!)
      if (pending) {
        disputeRecovery.value = pending.operation
        disputeUpholdUser.value = pending.body.upholdUser
        disputeNote.value = pending.body.resolutionNote
        disputeApprovalId.value = pending.body.approvalId ?? ''
        disputeReason.value = pending.body.reason
      }
    }
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
    return
  }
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
  const order = detail.value
  const session = disputeSession
  let operation = (`ERRAND_${detail.value.dispute?.kind === 'POST_SALE' ? 'POSTSALE' : 'CONFIRM'}_DISPUTE_${disputeUpholdUser.value ? 'UPHOLD' : 'REJECT'}`)
  const generation = executionGeneration
  const current = () => pageActive.value && drawerVisible.value && disputeDialogVisible.value
    && executionGeneration === generation && detail.value?.id === order.id && verificationSession() === session
  if (!current()) return
  activeAction.value = 'dispute'
  try {
    const candidates = ['ERRAND_CONFIRM_DISPUTE_UPHOLD', 'ERRAND_CONFIRM_DISPUTE_REJECT',
      'ERRAND_POSTSALE_DISPUTE_UPHOLD', 'ERRAND_POSTSALE_DISPUTE_REJECT']
    const pendingOperation = candidates.find((candidate) => readErrandAttempt(session, order.id, candidate))
    if (pendingOperation) operation = pendingOperation
    const pending = readErrandAttempt<Schemas['ErrandDisputeResolveRequest']>(session, order.id, operation)
    const otp = disputeOtp.value.trim()
    const prepared = pending ? null : prepareDispute()
    if (prepared && !prepared.ok) {
      ElMessage.warning(prepared.warning)
      return
    }
    if (!pending && !otp) {
      ElMessage.warning(t('admin.v2.errand.executionOtpRequired'))
      return
    }
    if (!await boxConfirm(t('admin.v2.errand.actionResolveDispute'),
      pending ? t('admin.v2.errand.executionRecover') : t('admin.v2.errand.confirmDisputeMessage', { orderNo: order.orderNo }))) return
    if (!current()) return
    const attempt = pending ?? await beginErrandAttempt(session, order.id, operation, prepared!.body)
    if (!current()) return
    disputeOtp.value = ''
    try {
      const assertCurrent = () => { if (!current()) throw new Error('Execution context changed') }
      const receipt = await sendErrandAttempt(session, order.id, operation, attempt.key, () => {
        assertCurrent()
        return (operation.startsWith('ERRAND_POSTSALE') ? resolveErrandPostCompletionDispute : resolveErrandDispute)(order.id, attempt.body, otp || undefined, {
        idempotencyKey: attempt.key,
        assertCurrent,
        })
      })
      if (!current()) return
      disputeDialogVisible.value = false
      if (receipt.state === 'REJECTED') ElMessage.error(receiptText(receipt))
      else ElMessage.success(receiptText(receipt))
      await Promise.all([reloadDetailQuietly(), refreshActive()])
    } catch (cause) {
      if (current() && readErrandAttempt(session, order.id, operation)?.key === attempt.key) {
        disputeRecovery.value = operation
        disputeUpholdUser.value = attempt.body.upholdUser
        disputeNote.value = attempt.body.resolutionNote
        disputeApprovalId.value = attempt.body.approvalId
        disputeReason.value = attempt.body.reason
      }
      throw cause
    }
  } catch (cause) {
    if (current()) ElMessage.error(describeActionFailure(cause))
  } finally {
    executionRevision.value++
    if (executionGeneration === generation) activeAction.value = null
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
  // D2：风险标记是非资金动作，approvalId 可选（服务端 `approvalId() == null ? null` 透传），只查形状
  if (approval !== '' && !isUuidV7(approval)) {
    return { ok: false as const, warning: t('admin.v2.errand.approvalIdMalformed') }
  }
  const reason = riskReason.value.trim()
  if (reason.length < 2 || reason.length > 500) return { ok: false as const, warning: t('admin.v2.errand.riskReasonLength') }
  return { ok: true as const, body: { risk: riskTarget.value, approvalId: approval === '' ? undefined : approval, reason } }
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
const defaultOtp = ref('')
let defaultSession = ''
const defaultRecovery = ref('')
watch(defaultDialogVisible, (visible) => {
  if (!visible) {
    executionGeneration++
    defaultOtp.value = ''
    if (activeAction.value === 'default') activeAction.value = null
  }
}, { flush: 'sync' })
const defaultApprovalId = ref('')
const defaultReason = ref('')

function openDefault(): void {
  executionGeneration++
  defaultSession = verificationSession()
  defaultRecovery.value = ''
  defaultOtp.value = ''
  defaultApprovalId.value = ''
  defaultReason.value = ''
  const orderId = detail.value?.id
  if (!orderId) return
  try {
    const pending = readErrandAttempt<Schemas['ErrandRiderDefaultRequest']>(defaultSession, orderId, 'ERRAND_RIDER_DEFAULT')
    if (pending) {
      defaultRecovery.value = pending.operation
      defaultApprovalId.value = pending.body.approvalId ?? ''
      defaultReason.value = pending.body.reason
    }
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
    return
  }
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
  const order = detail.value
  const session = defaultSession
  const operation = 'ERRAND_RIDER_DEFAULT'
  const generation = executionGeneration
  const current = () => pageActive.value && drawerVisible.value && defaultDialogVisible.value
    && executionGeneration === generation && detail.value?.id === order.id && verificationSession() === session
  if (!current()) return
  activeAction.value = 'default'
  try {
    const pending = readErrandAttempt<Schemas['ErrandRiderDefaultRequest']>(session, order.id, operation)
    const otp = defaultOtp.value.trim()
    const prepared = pending ? null : prepareDefault()
    if (prepared && !prepared.ok) {
      ElMessage.warning(prepared.warning)
      return
    }
    if (!pending && !otp) {
      ElMessage.warning(t('admin.v2.errand.executionOtpRequired'))
      return
    }
    if (!await boxConfirm(t('admin.v2.errand.actionRiderDefault'),
      pending ? t('admin.v2.errand.executionRecover') : t('admin.v2.errand.confirmDefaultMessage', { orderNo: order.orderNo }))) return
    if (!current()) return
    const attempt = pending ?? await beginErrandAttempt(session, order.id, operation, prepared!.body)
    if (!current()) return
    defaultOtp.value = ''
    try {
      const assertCurrent = () => { if (!current()) throw new Error('Execution context changed') }
      const receipt = await sendErrandAttempt(session, order.id, operation, attempt.key, () => {
        assertCurrent()
        return declareErrandRiderDefault(order.id, attempt.body, otp || undefined, {
        idempotencyKey: attempt.key,
        assertCurrent,
        })
      })
      if (!current()) return
      defaultDialogVisible.value = false
      if (receipt.state === 'REJECTED') ElMessage.error(receiptText(receipt))
      else ElMessage.success(receiptText(receipt))
      await Promise.all([reloadDetailQuietly(), refreshActive()])
    } catch (cause) {
      if (current() && readErrandAttempt(session, order.id, operation)?.key === attempt.key) {
        defaultRecovery.value = operation
        defaultApprovalId.value = attempt.body.approvalId
        defaultReason.value = attempt.body.reason
      }
      throw cause
    }
  } catch (cause) {
    if (current()) ElMessage.error(describeActionFailure(cause))
  } finally {
    executionRevision.value++
    if (executionGeneration === generation) activeAction.value = null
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
  const generation = detailGen
  const session = verificationSession()
  const current = () => pageActive.value && drawerVisible.value
    && generation === detailGen && verificationSession() === session
  try {
    const refreshed = await getAdminErrandOrder(activeOrderId.value)
    if (!current()) return
    detail.value = refreshed
    loadedSections.value = []
  } catch (cause) {
    if (current()) ElMessage.warning(t('admin.v2.errand.detailRefreshFailed', { reason: describeLoadFailure(cause) }))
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
  orderNoFilter,
  sourceOrderNoFilter,
  riderIdFilter,
  campusIdFilter,
  orderNoDraft,
  sourceOrderNoDraft,
  riderIdDraft,
  campuses,
  applyTextSearch,
  createdFromFilter,
  createdToFilter,
  queueReason,
  queueReasonOptions,
  refreshActive,
  asRow,
  nextStepReasonText,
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
  candidateCursor,
  candidateDraft,
  searchCandidates,
  candidateOptions,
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
  disputeOtp,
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
  defaultOtp,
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
.v2-errand__invite-form,
.v2-errand__invite-search {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
  margin: 8px 0;
}
.v2-errand__invite-search {
  width: 100%;
  margin: 0;
}
.v2-errand__invite-rider {
  width: min(310px, 100%);
}
.v2-errand__invite-ttl {
  width: 130px;
}
.v2-errand__invite-events {
  display: grid;
  gap: 5px;
  max-height: 180px;
  overflow: auto;
}
.v2-errand__invite-event {
  display: flex;
  flex-wrap: wrap;
  justify-content: space-between;
  gap: 4px 10px;
  line-height: 1.45;
}
.v2-errand__invite-event time {
  color: var(--feige-text-secondary);
  font-size: 12px;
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
  min-width: 132px;
  display: flex;
  flex-direction: column;
  line-height: 18px;
  font-variant-numeric: tabular-nums;
}
.v2-errand__deadline {
  display: flex;
  flex-direction: column;
  min-width: 132px;
  line-height: 18px;
  font-variant-numeric: tabular-nums;
}
.v2-errand__time-sub {
  white-space: nowrap;
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-errand__next-step {
  white-space: normal;
  line-height: 18px;
  padding-bottom: 6px;
  overflow: visible;
}
.v2-errand__table-scroll-note {
  margin: 0 0 6px;
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-errand__table {
  width: 100%;
  min-width: 0;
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
.v2-errand__search {
  width: 190px;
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
