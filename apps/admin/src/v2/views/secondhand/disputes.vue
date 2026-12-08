<template>
  <div class="v2-sh-disputes">
    <el-card class="v2-sh-disputes__head">
      <div class="v2-sh-disputes__bar">
        <el-radio-group :model-value="wb.tab.value"
                        @update:model-value="wb.changeTab($event as ArbitrationCaseState)">
          <el-radio-button v-for="state in ARBITRATION_CASE_STATE_DOMAIN" :key="state" :value="state">
            {{ arbitrationCaseStateText(state) }}
          </el-radio-button>
        </el-radio-group>
        <el-input v-model="wb.keyword.value" class="v2-sh-disputes__keyword" clearable
                  data-test="keyword-input"
                  :placeholder="t('admin.v2.secondhandDisputes.keywordPlaceholder')" />
        <el-button :disabled="wb.list.busy.value" @click="wb.list.reload()">{{ t('admin.v2.common.refresh') }}</el-button>
      </div>
      <p v-if="wb.list.localNote.value" class="v2-sh-disputes__note">{{ wb.list.localNote.value }}</p>
      <el-alert :closable="false" show-icon type="info" class="v2-sh-disputes__alert" :title="tabNote" />
    </el-card>

    <div class="v2-sh-disputes__columns">
      <el-card class="v2-sh-disputes__list">
        <div v-if="wb.list.phase.value === 'loading' && wb.list.loaded.value.length === 0"
             class="v2-sh-disputes__phase">{{ t('admin.v2.common.loading') }}</div>
        <div v-else-if="wb.list.phase.value === 'error'" class="v2-sh-disputes__phase v2-sh-disputes__phase--error">
          <p>{{ wb.list.errorText.value }}</p>
          <el-button @click="wb.list.reload()">{{ t('admin.v2.common.retry') }}</el-button>
        </div>
        <el-empty v-else-if="wb.list.rows.value.length === 0" :description="t('admin.v2.secondhandDisputes.empty')" />
        <template v-else>
          <div v-for="row in wb.list.rows.value" :key="row.caseId"
               class="v2-sh-disputes__row"
               :class="{ 'v2-sh-disputes__row--active': wb.selected.value?.caseId === row.caseId }"
               :data-test="`dispute-row-${row.caseId}`" @click="wb.select(row)">
            <div class="v2-sh-disputes__row-head">
              <span class="v2-sh-disputes__order-no">{{ row.orderNo }}</span>
              <el-tag size="small" :type="arbitrationCaseStateTag(row.state)">
                {{ arbitrationCaseStateText(row.state) }}
              </el-tag>
            </div>
            <p class="v2-sh-disputes__claim">{{ row.claim || '—' }}</p>
            <p class="v2-sh-disputes__meta">
              {{ formatRfc3339(row.filedAt) }}
              <template v-if="row.ruling">
                · {{ arbitrationRulingText(row.ruling) }}
                <template v-if="row.refundAmountMinor != null">
                  · {{ formatMoneyMinor(row.refundAmountMinor, row.currency) }}
                </template>
              </template>
            </p>
          </div>
          <div v-if="wb.list.hasMore.value" class="v2-sh-disputes__more">
            <el-button :loading="wb.list.loadingMore.value" @click="wb.list.loadMore()">
              {{ t('admin.v2.common.loadMore') }}
            </el-button>
          </div>
        </template>
      </el-card>

      <el-card class="v2-sh-disputes__panel">
        <el-empty v-if="!wb.selected.value" :description="t('admin.v2.secondhandDisputes.pickPrompt')" />
        <p v-else-if="wb.detailPhase.value === 'loading'" class="v2-sh-disputes__phase">
          {{ t('admin.v2.common.loading') }}
        </p>
        <div v-else-if="wb.detailPhase.value === 'error'"
             class="v2-sh-disputes__phase v2-sh-disputes__phase--error">
          <p>{{ wb.detailError.value }}</p>
          <el-button data-test="detail-retry" @click="wb.select(wb.selected.value)">
            {{ t('admin.v2.common.retry') }}
          </el-button>
        </div>
        <template v-else-if="wb.detail.value">
          <h4 class="v2-sh-disputes__section">{{ t('admin.v2.secondhandDisputes.caseFacts') }}</h4>
          <el-descriptions :column="2" size="small" border>
            <el-descriptions-item :label="t('admin.v2.secondhandDisputes.colOrderNo')">
              {{ wb.selected.value.orderNo }}
            </el-descriptions-item>
            <el-descriptions-item :label="t('admin.v2.common.colState')">
              <el-tag size="small" :type="arbitrationCaseStateTag(wb.selected.value.state)">
                {{ arbitrationCaseStateText(wb.selected.value.state) }}
              </el-tag>
            </el-descriptions-item>
            <el-descriptions-item :label="t('admin.v2.secondhandDisputes.colBuyer')">
              {{ shortId(wb.selected.value.buyerId) }}
            </el-descriptions-item>
            <el-descriptions-item :label="t('admin.v2.secondhandDisputes.colSeller')">
              {{ shortId(wb.selected.value.sellerId) }}
            </el-descriptions-item>
            <el-descriptions-item :label="t('admin.v2.secondhandDisputes.colClaim')" :span="2">
              {{ wb.selected.value.claim || '—' }}
            </el-descriptions-item>
            <el-descriptions-item :label="t('admin.v2.secondhandDisputes.colEvidenceDeadline')">
              {{ formatRfc3339(wb.selected.value.evidenceDeadline) }}
            </el-descriptions-item>
            <el-descriptions-item :label="t('admin.v2.secondhandProfile.colArbitrationCaseId')">
              {{ shortId(wb.selected.value.caseId) }}
            </el-descriptions-item>
          </el-descriptions>

          <h4 class="v2-sh-disputes__section">{{ t('admin.v2.secondhandDisputes.imageRetentionTitle') }}</h4>
          <div v-if="imageRetention" data-test="order-image-retention">
            <p>{{ t('admin.v2.secondhandDisputes.imageRetentionUntil', {
              at: imageRetention.releaseAfter ? formatRfc3339(imageRetention.releaseAfter) : t('admin.v2.secondhandDisputes.imageRetentionPermanent'),
            }) }}</p>
            <p v-if="imageRetention.imagesReleasedAt">
              {{ t('admin.v2.secondhandDisputes.imageRetentionReleased', { at: formatRfc3339(imageRetention.imagesReleasedAt) }) }}
            </p>
            <el-tag v-for="hold in imageRetention.holds" :key="hold.type" type="warning">
              {{ hold.type }} · {{ hold.reason }}
            </el-tag>
            <el-form label-width="140px">
              <el-form-item :label="t('admin.v2.secondhandDisputes.imageRetentionType')">
                <el-select v-model="imageHoldType">
                  <el-option value="DISPUTE" :label="t('admin.v2.secondhandDisputes.imageHoldDispute')" />
                  <el-option value="LEGAL" :label="t('admin.v2.secondhandDisputes.imageHoldLegal')" />
                </el-select>
              </el-form-item>
              <el-form-item :label="t('admin.v2.secondhandDisputes.imageRetentionReason')">
                <el-input v-model="imageHoldReason" maxlength="500" />
              </el-form-item>
            </el-form>
            <el-button :disabled="imageHoldBusy || imageHoldReason.trim().length < 2 || !!imageRetention.imagesReleasedAt"
                       data-test="place-image-hold" @click="changeImageHold('HOLD')">
              {{ t('admin.v2.secondhandDisputes.imageHoldAction') }}
            </el-button>
            <el-button :disabled="imageHoldBusy || imageHoldReason.trim().length < 2 || !imageRetention.holds.some(hold => hold.type === imageHoldType)"
                       data-test="release-image-hold" @click="changeImageHold('RELEASE')">
              {{ t('admin.v2.secondhandDisputes.imageReleaseAction') }}
            </el-button>
            <el-table :data="imageRetention.history" size="small">
              <el-table-column prop="action" :label="t('admin.v2.secondhandDisputes.imageAuditAction')" />
              <el-table-column prop="reason" :label="t('admin.v2.secondhandDisputes.imageRetentionReason')" />
              <el-table-column prop="createdAt" :label="t('admin.v2.secondhandDisputes.imageAuditTime')" />
            </el-table>
          </div>
          <p v-else-if="imageRetentionError" class="v2-sh-disputes__phase--error">{{ imageRetentionError }}</p>
          <el-button v-else :loading="imageRetentionBusy" @click="loadImageRetention">
            {{ t('admin.v2.secondhandDisputes.imageRetentionLoad') }}
          </el-button>

          <h4 class="v2-sh-disputes__section">{{ t('admin.v2.agreements.orderEvidence') }}</h4>
          <el-input v-model="termsReason" maxlength="512" :placeholder="t('admin.v2.agreements.orderEvidenceReason')" />
          <el-button :disabled="termsReason.trim().length < 2" :loading="termsLoading" @click="loadOrderTerms">
            {{ t('admin.v2.agreements.orderEvidenceView') }}
          </el-button>
          <p v-if="termsError" class="v2-sh-disputes__phase--error">{{ termsError }}</p>
          <template v-if="orderEvidence">
            <details v-if="orderEvidence.listingSnapshot" open>
              <summary>{{ t('admin.v2.agreements.listingSnapshot') }}</summary>
              <p>{{ t('admin.v2.agreements.listingSnapshotVersion', { version: orderEvidence.listingSnapshot.listingVersion }) }}</p>
              <p>{{ t(conditionLabels[orderEvidence.listingSnapshot.conditionLevel]) }}</p>
              <p class="v2-sh-disputes__snapshot-description">{{ orderEvidence.listingSnapshot.description || t('admin.v2.agreements.noListingDescription') }}</p>
              <dl v-if="orderEvidence.listingSnapshot.disclosure?.fields.length">
                <template v-for="field in orderEvidence.listingSnapshot.disclosure.fields" :key="field.code">
                  <dt>{{ field.label }}</dt>
                  <dd>
                    {{ field.displayValue }}
                    <span v-for="position in field.photoPositions" :key="position">
                      {{ t('admin.v2.agreements.disclosurePhotoPosition', { position: position + 1 }) }}
                    </span>
                  </dd>
                </template>
              </dl>
              <div v-if="archivedImages.length" class="v2-sh-disputes__snapshot-images">
                <div v-for="(image, index) in archivedImages" :key="image.url">
                  <el-image :src="image.url" fit="cover"
                            :preview-src-list="archivedImageUrls" :initial-index="index" preview-teleported />
                  <p v-if="image.position !== undefined">
                    {{ t('admin.v2.agreements.disclosurePhotoPosition', { position: image.position + 1 }) }}
                  </p>
                </div>
              </div>
              <p v-if="archivedImages.length < orderEvidence.listingSnapshot.imageCount">{{ t('admin.v2.agreements.archivedImagesUnavailable') }}</p>
            </details>
            <p v-else>{{ t('admin.v2.agreements.noListingSnapshot') }}</p>
            <details v-if="orderEvidence.sellerPublication">
              <summary>{{ t('admin.v2.agreements.sellerPublication') }}</summary>
              <p v-if="!orderEvidence.sellerPublication.recorded">{{ t('admin.v2.agreements.sellerPublicationMissing') }}</p>
              <p v-else-if="!orderEvidence.sellerPublication.terms.length">{{ t('admin.v2.agreements.sellerPublicationEmpty') }}</p>
              <details v-for="term in orderEvidence.sellerPublication.terms" :key="term.revisionId">
                <summary>{{ term.title }} · {{ term.version }}</summary>
                <p v-if="term.sellerConsentedAt">{{ t('admin.v2.agreements.sellerPublicationAccepted', { at: formatRfc3339(term.sellerConsentedAt) }) }}</p>
                <div v-html="term.previewContent ?? term.content" />
              </details>
            </details>
          </template>
          <el-empty v-if="orderEvidence?.terms.length === 0" :description="t('admin.v2.agreements.orderTermsEmpty')" />
          <details v-for="term in orderEvidence?.terms" :key="term.revisionId">
            <summary>{{ term.title }} · {{ term.version }}</summary>
            <p>{{ t('admin.v2.agreements.orderTermsPublished', { at: formatRfc3339(term.publishedAt) }) }}</p>
            <p v-if="term.buyerConsentedAt">{{ t('admin.v2.agreements.orderTermsAccepted', { at: formatRfc3339(term.buyerConsentedAt) }) }}</p>
            <div v-html="term.previewContent ?? term.content" />
          </details>

          <h4 class="v2-sh-disputes__section">{{ t('admin.v2.orders.detailFunds') }}</h4>
          <el-descriptions :column="2" size="small" border>
            <el-descriptions-item :label="t('admin.v2.orders.detailDeliveryMode')">
              {{ deliveryModeText(wb.detail.value.deliveryMode) }}
            </el-descriptions-item>
            <el-descriptions-item :label="t('admin.v2.orders.detailPayoutHoldUntil')">
              {{ formatRfc3339(wb.detail.value.payoutHoldUntil) }}
            </el-descriptions-item>
            <el-descriptions-item :label="t('admin.v2.orders.detailRefundable')">
              {{ formatMoneyMinor(wb.detail.value.refundableMinor, wb.detail.value.currency) }}
            </el-descriptions-item>
            <el-descriptions-item :label="t('admin.v2.secondhandDisputes.labelPaidAmount')">
              {{ formatMoneyMinor(wb.selected.value.paidAmountMinor, wb.selected.value.currency) }}
            </el-descriptions-item>
          </el-descriptions>

          <h4 class="v2-sh-disputes__section">
            {{ t('admin.v2.secondhandDisputes.evidenceSection') }}
            <el-tag v-if="evidenceList.length" size="small" type="info">
              {{ t('admin.v2.secondhandDisputes.evidenceCount', { n: evidenceList.length }) }}
            </el-tag>
          </h4>
          <p v-if="!wb.canViewMedia.value && evidenceList.length" class="v2-sh-disputes__note"
             data-test="media-gate">
            {{ t('admin.v2.common.mediaGateTip') }}
          </p>
          <el-empty v-else-if="evidenceList.length === 0"
                    :description="t('admin.v2.secondhandDisputes.evidenceEmpty')" :image-size="48" />
          <template v-else>
            <div class="v2-sh-disputes__evidence">
              <figure v-for="item in evidenceList" :key="item.evidenceId" class="v2-sh-disputes__evidence-item">
                <img v-if="wb.evidenceUrls.value[item.evidenceId]"
                     :src="wb.evidenceUrls.value[item.evidenceId]" alt="" class="v2-sh-disputes__evidence-img" />
                <div v-else-if="wb.evidenceFailures.value[item.evidenceId]" class="v2-sh-disputes__evidence-broken"
                     data-test="evidence-broken">
                  {{ wb.evidenceFailures.value[item.evidenceId] === 'reference'
                    ? t('admin.v2.secondhandDisputes.evidenceNotMedia')
                    : t('admin.v2.secondhandDisputes.evidenceSignFailed') }}
                </div>
                <div v-else class="v2-sh-disputes__evidence-broken">{{ t('admin.v2.common.loading') }}</div>
                <figcaption class="v2-sh-disputes__evidence-note">
                  {{ item.description || t('admin.v2.secondhandDisputes.evidenceNoDescription') }}
                  <el-tag v-if="item.lateSubmission" size="small" type="warning">
                    {{ t('admin.v2.secondhandDisputes.evidenceLate') }}
                  </el-tag>
                </figcaption>
              </figure>
            </div>
          </template>

          <h4 class="v2-sh-disputes__section">{{ t('admin.v2.secondhandDisputes.conversationSection') }}</h4>
          <el-button size="small" :disabled="wb.conversationPhase.value === 'loading'"
                     data-test="open-conversation" @click="wb.openConversation()">
            {{ t('admin.v2.secondhandDisputes.viewConversation') }}
          </el-button>
          <p v-if="wb.conversationPhase.value === 'error'" class="v2-sh-disputes__phase--error">
            {{ wb.conversationError.value }}
          </p>
          <template v-if="wb.conversation.value">
            <el-button v-if="wb.conversation.value.hasMore" size="small"
                       :loading="wb.conversationPhase.value === 'loading'"
                       data-test="conversation-load-more" @click="wb.loadOlderConversation()">
              {{ t('admin.v2.common.loadMore') }}
            </el-button>
            <p v-if="wb.conversation.value.messages.length === 0" class="v2-sh-disputes__note">
              {{ t('admin.v2.secondhandDisputes.conversationEmpty') }}
            </p>
            <ul v-else class="v2-sh-disputes__messages" data-test="conversation-messages">
              <li v-for="message in wb.conversation.value.messages" :key="message.id"
                  class="v2-sh-disputes__message">
                <span class="v2-sh-disputes__message-sender">{{ shortId(message.senderId) }}</span>
                <span class="v2-sh-disputes__message-time">{{ formatRfc3339(message.sentAt) }}</span>
                <p>{{ message.body || t('admin.v2.secondhandDisputes.messageDestroyed') }}</p>
              </li>
            </ul>
          </template>

          <h4 class="v2-sh-disputes__section">{{ panelTitle }}</h4>
          <el-alert v-if="panelHint" :closable="false" show-icon class="v2-sh-disputes__alert"
                    :type="panelHintType" :title="panelHint" />

          <template v-if="wb.tab.value === 'FILED'">
            <el-form label-width="128px" class="v2-sh-disputes__form">
              <el-form-item :label="t('admin.v2.orders.labelRuling')" required>
                <el-radio-group v-model="wb.ruling.value" data-test="ruling-choice">
                  <el-radio v-for="option in ARBITRATION_RULING_DOMAIN" :key="option" :value="option"
                            :disabled="wb.rulingBlocked(option) !== ''">
                    {{ arbitrationRulingText(option) }}
                  </el-radio>
                </el-radio-group>
              </el-form-item>
              <el-form-item v-if="wb.ruling.value === 'REFUND_PARTIAL'"
                            :label="t('admin.v2.orders.labelRefundAmount')" required>
                <el-input v-model="wb.refundAmountText.value" data-test="refund-amount"
                          :placeholder="t('admin.v2.orders.amountPlaceholder')" />
                <p v-if="wb.refundAmountInvalid.value" class="v2-sh-disputes__error">
                  {{ t('admin.v2.secondhandDisputes.refundAmountInvalid', {
                    ceiling: formatMoneyMinor(wb.selected.value.refundableCeilingMinor,
                                              wb.selected.value.currency) }) }}
                </p>
              </el-form-item>
              <el-form-item :label="t('admin.v2.secondhandDisputes.labelReason')" required>
                <el-input v-model="wb.reason.value" type="textarea" :rows="3" maxlength="500" show-word-limit
                          data-test="ruling-reason"
                          :placeholder="wb.ruling.value === 'MEDIATED'
                            ? t('admin.v2.secondhandDisputes.mediationReasonPlaceholder') : ''" />
              </el-form-item>
              <template v-if="rulingNeedsApprovalToRule(wb.ruling.value)">
                <el-form-item :label="t('admin.v2.orders.labelApprovalId')" required>
                  <el-select v-model="wb.approvalId.value" filterable clearable allow-create
                             default-first-option :loading="wb.approvalsLoading.value"
                             data-test="approval-select"
                             :placeholder="t('admin.v2.orders.approvalPlaceholder')">
                    <el-option v-for="option in wb.approvals.value" :key="option.id" :value="option.id"
                               :label="approvalLabel(option)" />
                  </el-select>
                  <el-button size="small" link type="primary" :loading="wb.requestingApproval.value"
                             data-test="request-approval" @click="onRequestApprovalForRuling">
                    {{ t('admin.v2.secondhandDisputes.approvalCreate') }}
                  </el-button>
                </el-form-item>
                <el-form-item :label="t('admin.v2.orders.labelOtpCode')" required>
                  <el-input v-model="wb.otpCode.value" maxlength="16" data-test="otp-input"
                            :placeholder="t('admin.v2.orders.otpPlaceholder')" />
                </el-form-item>
              </template>
            </el-form>
            <p v-if="rulingProblemText" class="v2-sh-disputes__error" data-test="ruling-problem">
              {{ rulingProblemText }}
            </p>
            <el-button type="primary" :loading="wb.submitting.value" data-test="submit-ruling"
                       @click="wb.submitRuling()">
              {{ t('admin.v2.secondhandDisputes.confirmBtn') }}
            </el-button>
          </template>

          <template v-else-if="wb.tab.value === 'RULED'">
            <el-descriptions :column="2" size="small" border>
              <el-descriptions-item :label="t('admin.v2.secondhandDisputes.labelJudgement')">
                {{ arbitrationRulingText(wb.selected.value.ruling) }}
              </el-descriptions-item>
              <el-descriptions-item v-if="wb.selected.value.refundAmountMinor != null"
                                    :label="t('admin.v2.orders.labelRefundAmount')">
                {{ formatMoneyMinor(wb.selected.value.refundAmountMinor, wb.selected.value.currency) }}
              </el-descriptions-item>
            </el-descriptions>
            <el-form label-width="128px" class="v2-sh-disputes__form">
              <el-form-item :label="t('admin.v2.secondhandDisputes.labelReason')" required>
                <el-input v-model="wb.reason.value" type="textarea" :rows="2" maxlength="500" show-word-limit
                          data-test="execute-reason"
                          :placeholder="t('admin.v2.secondhandDisputes.executeReasonPlaceholder')" />
              </el-form-item>
              <template v-if="rulingMovesFunds(wb.selected.value.ruling)">
                <el-form-item :label="t('admin.v2.orders.labelApprovalId')" required>
                  <el-select v-model="wb.approvalId.value" filterable clearable allow-create
                             default-first-option :loading="wb.approvalsLoading.value"
                             data-test="approval-select"
                             :placeholder="t('admin.v2.orders.approvalPlaceholder')">
                    <el-option v-for="option in wb.approvals.value" :key="option.id" :value="option.id"
                               :label="approvalLabel(option)" />
                  </el-select>
                  <el-button size="small" link type="primary" :loading="wb.requestingApproval.value"
                             data-test="request-approval"
                             @click="wb.requestApproval('ARBITRATION_EXECUTE',
                               wb.selected.value.refundAmountMinor ?? undefined)">
                    {{ t('admin.v2.secondhandDisputes.approvalCreate') }}
                  </el-button>
                </el-form-item>
                <el-form-item :label="t('admin.v2.orders.labelOtpCode')" required>
                  <el-input v-model="wb.otpCode.value" maxlength="16" data-test="otp-input"
                            :placeholder="t('admin.v2.orders.otpPlaceholder')" />
                </el-form-item>
              </template>
            </el-form>
            <p v-if="executeProblemText" class="v2-sh-disputes__error" data-test="execute-problem">
              {{ executeProblemText }}
            </p>
            <el-button type="primary" :loading="wb.submitting.value" data-test="submit-execute"
                       @click="wb.executeRuling()">
              {{ t('admin.v2.secondhandDisputes.executeBtn') }}
            </el-button>
            <p class="v2-sh-disputes__note">{{ t('admin.v2.secondhandDisputes.executeNote') }}</p>
          </template>

          <template v-else>
            <el-descriptions :column="2" size="small" border>
              <el-descriptions-item :label="t('admin.v2.secondhandDisputes.labelJudgement')">
                {{ arbitrationRulingText(wb.selected.value.ruling) }}
              </el-descriptions-item>
              <el-descriptions-item v-if="wb.selected.value.refundAmountMinor != null"
                                    :label="t('admin.v2.orders.labelRefundAmount')">
                {{ formatMoneyMinor(wb.selected.value.refundAmountMinor, wb.selected.value.currency) }}
              </el-descriptions-item>
            </el-descriptions>
            <p class="v2-sh-disputes__note">{{ t('admin.v2.secondhandDisputes.executedNote') }}</p>
          </template>
        </template>
      </el-card>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 二手仲裁工作台（2026-11-28 重写）。
 *
 * 三个页签对应案件的三段生命周期：待裁决（FILED）→ 待执行（RULED）→ 已执行（EXECUTED）。
 * 裁决本身不动钱，必须再执行一次资金才会移动——旧版只有待裁决一个列表，案件一裁决就从
 * 列表消失，"已裁决未执行"在整个后台没有入口，退款就此挂起。
 *
 * 运营动线：列表选案件 → 右侧看全貌（双方 / 主张 / 举证图片 / 沟通记录 / 资金态）→
 * 出结论（六种，部分退款给金额）→ 待执行页签里执行。什么动作要审批单与动态码，
 * 由 useDisputeWorkbench 与服务端 AdminOrderActions 用同一口径回答。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { getSecondhandDisputeTerms, getSecondhandOrderImageRetention,
  holdSecondhandOrderImages, releaseSecondhandOrderImageHold, type AdminApproval,
  type SecondhandOrderImageRetentionView } from '@/v2/api/admin'
import { useDisputeWorkbench, rulingNeedsApprovalToRule } from './dispute-workbench/useDisputeWorkbench'
import { formatMoneyMinor, formatRfc3339 } from '@/v2/views/shared/format'
import {
  ARBITRATION_CASE_STATE_DOMAIN,
  ARBITRATION_RULING_DOMAIN,
  arbitrationCaseStateTag,
  arbitrationCaseStateText,
  arbitrationRulingText,
  deliveryModeText,
  rulingMovesFunds,
  type ArbitrationCaseState,
} from '@/v2/views/shared/format'

const { t } = useI18n()
const wb = useDisputeWorkbench()
const termsReason = ref('')
const termsLoading = ref(false)
const termsError = ref('')
const orderEvidence = ref<Awaited<ReturnType<typeof getSecondhandDisputeTerms>> | null>(null)
const imageRetention = ref<SecondhandOrderImageRetentionView | null>(null)
const imageRetentionError = ref('')
const imageRetentionBusy = ref(false)
const imageHoldBusy = ref(false)
const imageHoldType = ref<'DISPUTE' | 'LEGAL'>('DISPUTE')
const imageHoldReason = ref('')
const archivedImages = computed(() => (orderEvidence.value?.listingSnapshot?.images ?? [])
  .flatMap((image) => image.url ? [{ ...image, url: image.url }] : []))
const archivedImageUrls = computed(() => archivedImages.value.map((image) => image.url))
const conditionLabels = {
  NEW: 'admin.v2.secondhandReview.conditionNew',
  LIKE_NEW: 'admin.v2.secondhandReview.conditionLikeNew',
  GOOD: 'admin.v2.secondhandReview.conditionGood',
  FAIR: 'admin.v2.secondhandReview.conditionFair',
  BROKEN: 'admin.v2.secondhandReview.conditionBroken',
}
let termsRequest = 0

watch([() => wb.selected.value?.orderId, () => wb.selected.value?.caseId], () => {
  ++termsRequest
  termsReason.value = ''
  termsLoading.value = false
  termsError.value = ''
  orderEvidence.value = null
  imageRetention.value = null
  imageRetentionError.value = ''
  void loadImageRetention()
})

async function loadImageRetention(): Promise<void> {
  const orderId = wb.selected.value?.orderId
  if (!orderId) return
  imageRetentionBusy.value = true
  imageRetentionError.value = ''
  try {
    imageRetention.value = await getSecondhandOrderImageRetention(orderId, { skipCache: true })
  } catch (cause) {
    imageRetentionError.value = cause instanceof Error ? cause.message : String(cause)
  } finally {
    imageRetentionBusy.value = false
  }
}

async function changeImageHold(action: 'HOLD' | 'RELEASE'): Promise<void> {
  const orderId = wb.selected.value?.orderId
  const reason = imageHoldReason.value.trim()
  if (!orderId || reason.length < 2 || imageHoldBusy.value) return
  imageHoldBusy.value = true
  try {
    const request = { type: imageHoldType.value, reason }
    imageRetention.value = action === 'HOLD'
      ? await holdSecondhandOrderImages(orderId, request, { skipCache: true })
      : await releaseSecondhandOrderImageHold(orderId, request, { skipCache: true })
    imageHoldReason.value = ''
  } catch (cause) {
    imageRetentionError.value = cause instanceof Error ? cause.message : String(cause)
  } finally {
    imageHoldBusy.value = false
  }
}

async function loadOrderTerms(): Promise<void> {
  const selected = wb.selected.value
  const reason = termsReason.value.trim()
  if (!selected || reason.length < 2 || termsLoading.value) return
  const request = ++termsRequest
  termsLoading.value = true
  termsError.value = ''
  orderEvidence.value = null
  try {
    const result = await getSecondhandDisputeTerms(selected.orderId, selected.caseId, reason)
    if (request === termsRequest) orderEvidence.value = result
  } catch (error) {
    if (request === termsRequest) termsError.value = error instanceof Error ? error.message : String(error)
  } finally {
    if (request === termsRequest) termsLoading.value = false
  }
}

onMounted(() => {
  void wb.list.reload()
})

/** UUIDv7 太长，列表与当事人列只显示前 8 位；缺失显示占位符。 */
function shortId(id: string | undefined): string {
  return id ? id.slice(0, 8) : '—'
}

/** 当前案件的全部举证（来自订单详情的案卷）。 */
const evidenceList = computed(() => wb.selectedCase.value?.evidences ?? [])

const tabNote = computed(() => t(`admin.v2.secondhandDisputes.note${wb.tab.value}`))

const panelTitle = computed(() => {
  if (wb.tab.value === 'FILED') return t('admin.v2.secondhandDisputes.panelRuling')
  if (wb.tab.value === 'RULED') return t('admin.v2.secondhandDisputes.panelExecute')
  return t('admin.v2.secondhandDisputes.panelExecuted')
})

/** 到账期与取货线的事实提示：判之前把"为什么不能退款"摆在运营眼前。 */
const panelHint = computed(() => {
  const item = wb.selected.value
  if (!item) return ''
  if (wb.tab.value === 'FILED' && !wb.refundWindowOpen.value) {
    return t('admin.v2.secondhandDisputes.arrivalClosed', { orderNo: item.orderNo })
  }
  return ''
})

const panelHintType = computed(() => (panelHint.value ? 'warning' : 'info'))

function approvalLabel(option: AdminApproval): string {
  const amount = option.amountMinor === undefined
    ? t('admin.v2.orders.approvalNoAmount')
    : formatMoneyMinor(option.amountMinor, option.currency ?? 'CNY')
  return `${option.id.slice(0, 8)} · ${amount} · ${option.requestedBy.slice(0, 8)}`
}

/** 裁决面板就地发起审批单：部分退款把本次金额一并带上（审批单与执行金额逐格对账）。 */
function onRequestApprovalForRuling(): void {
  void wb.requestApproval('ARBITRATION_RULE',
    wb.ruling.value === 'REFUND_PARTIAL' ? (wb.refundAmountMinor.value ?? undefined) : undefined)
}

const PROBLEM_TEXT: Record<string, string> = {
  pickRuling: 'admin.v2.secondhandDisputes.pickRuling',
  refundAmountRequired: 'admin.v2.secondhandDisputes.refundAmountRequired',
  refundAmountInvalid: 'admin.v2.secondhandDisputes.refundAmountInvalid',
  reasonRequired: 'admin.v2.secondhandDisputes.reasonRequired',
  approvalRequired: 'admin.v2.secondhandDisputes.approvalRequired',
  otpRequired: 'admin.v2.secondhandDisputes.otpRequired',
  executeReasonRequired: 'admin.v2.secondhandDisputes.executeReasonRequired',
  notRuled: 'admin.v2.secondhandDisputes.staleCase',
}

const rulingProblemText = computed(() => {
  const problem = wb.rulingFormProblem.value
  return problem === '' ? '' : t(PROBLEM_TEXT[problem] ?? problem)
})

const executeProblemText = computed(() => {
  const problem = wb.executeFormProblem.value
  return problem === '' ? '' : t(PROBLEM_TEXT[problem] ?? problem)
})

defineExpose({ wb, shortId, evidenceList, tabNote, panelTitle, panelHint, rulingProblemText, executeProblemText })
</script>

<style scoped>
.v2-sh-disputes__snapshot-description {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

.v2-sh-disputes__snapshot-images {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.v2-sh-disputes__snapshot-images .el-image {
  width: 80px;
  height: 80px;
  border-radius: 6px;
}
.v2-sh-disputes__head {
  margin-bottom: 12px;
}
.v2-sh-disputes__bar {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}
.v2-sh-disputes__keyword {
  width: 280px;
}
.v2-sh-disputes__note {
  margin: 8px 0 0;
  color: var(--el-text-color-secondary);
  font-size: 12px;
}
.v2-sh-disputes__alert {
  margin-top: 10px;
}
.v2-sh-disputes__columns {
  display: grid;
  grid-template-columns: minmax(320px, 5fr) minmax(360px, 7fr);
  gap: 12px;
  align-items: start;
}
.v2-sh-disputes__phase {
  padding: 32px 0;
  text-align: center;
  color: var(--el-text-color-secondary);
}
.v2-sh-disputes__phase--error {
  color: var(--el-color-danger);
}
.v2-sh-disputes__row {
  padding: 10px 12px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 8px;
  margin-bottom: 8px;
  cursor: pointer;
}
.v2-sh-disputes__row--active {
  border-color: var(--el-color-primary);
  background: var(--el-color-primary-light-9);
}
.v2-sh-disputes__row-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
}
.v2-sh-disputes__order-no {
  font-weight: 600;
}
.v2-sh-disputes__claim {
  margin: 6px 0 4px;
  font-size: 13px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.v2-sh-disputes__meta {
  margin: 0;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.v2-sh-disputes__more {
  text-align: center;
  padding-top: 8px;
}
.v2-sh-disputes__section {
  margin: 18px 0 8px;
  font-size: 14px;
}
.v2-sh-disputes__form {
  margin-top: 10px;
}
.v2-sh-disputes__error {
  color: var(--el-color-danger);
  font-size: 12px;
  margin: 4px 0;
}
.v2-sh-disputes__evidence {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
}
.v2-sh-disputes__evidence-item {
  margin: 0;
  width: 180px;
}
.v2-sh-disputes__evidence-img {
  width: 180px;
  height: 135px;
  object-fit: cover;
  border-radius: 8px;
  display: block;
}
.v2-sh-disputes__evidence-broken {
  width: 180px;
  height: 135px;
  border-radius: 8px;
  border: 1px dashed var(--el-border-color);
  display: flex;
  align-items: center;
  justify-content: center;
  text-align: center;
  padding: 8px;
  font-size: 12px;
  color: var(--el-text-color-secondary);
  box-sizing: border-box;
}
.v2-sh-disputes__evidence-note {
  margin-top: 4px;
  font-size: 12px;
  color: var(--el-text-color-secondary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.v2-sh-disputes__messages {
  list-style: none;
  margin: 10px 0 0;
  padding: 0;
  max-height: 320px;
  overflow-y: auto;
}
.v2-sh-disputes__message {
  padding: 8px 10px;
  border-bottom: 1px solid var(--el-border-color-lighter);
  font-size: 13px;
}
.v2-sh-disputes__message-sender {
  font-weight: 600;
  margin-right: 8px;
}
.v2-sh-disputes__message-time {
  color: var(--el-text-color-secondary);
  font-size: 12px;
}
@media (max-width: 1100px) {
  .v2-sh-disputes__columns {
    grid-template-columns: 1fr;
  }
}
</style>
