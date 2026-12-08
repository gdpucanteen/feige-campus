<template>
  <div class="v2-sh-review">
    <el-card>
      <template #header>
        <div class="v2-sh-review__bar">
          <span class="v2-sh-review__title">{{ t('admin.v2.secondhandReview.title') }}</span>
          <div>
            <el-radio-group v-if="viewMode === 'listings'" v-model="stateFilter" :disabled="busy" @change="reload">
              <!-- 值域从契约派生的 domain 渲染：手写按钮会漏态（LOCKED/SOLD 就这样漏过） -->
              <el-radio-button v-for="value in SECONDHAND_LISTING_STATE_DOMAIN" :key="value" :value="value">
                {{ STATE_LABELS[value] ? t(STATE_LABELS[value]) : value }}
              </el-radio-button>
            </el-radio-group>
            <el-button :disabled="busy" @click="viewMode === 'appeals' ? loadAppeals() : reload()">{{ t('admin.v2.common.refresh') }}</el-button>
            <button type="button" class="v2-sh-review__appeals-toggle" data-test="appeals-toggle" :disabled="busy" @click="toggleAppeals">
              {{ viewMode === 'appeals' ? t('admin.v2.secondhandReview.listingQueue') : t('admin.v2.secondhandReview.appealQueue') }}
            </button>
            <!-- 人工排序只在「在售」切片有语义：整批最终次序，至少要两条才有可比较的先后 -->
            <el-button v-if="viewMode === 'listings' && stateFilter === 'ON_SALE'" type="primary" plain
                       :disabled="busy || rows.length < 2"
                       data-test="order-listings-btn" @click="openOrderDialog">
              {{ t('admin.v2.secondhandReview.orderBtn') }}
            </el-button>
          </div>
        </div>
      </template>

      <template v-if="viewMode === 'appeals'">
        <div v-if="appealPhase === 'loading'" class="v2-sh-review__phase">{{ t('admin.v2.common.loading') }}</div>
        <div v-else-if="appealPhase === 'error'" class="v2-sh-review__phase v2-sh-review__phase--error">
          <p>{{ appealError }}</p>
          <el-button @click="loadAppeals">{{ t('admin.v2.common.retry') }}</el-button>
        </div>
        <template v-else>
          <el-table :data="appealRows" data-test="appeal-queue">
            <el-table-column :label="t('admin.v2.secondhandReview.appealListingId')" prop="listingId" min-width="230" />
            <el-table-column :label="t('admin.v2.secondhandReview.appealSourceDecision')" prop="sourceReviewId" min-width="230" />
            <el-table-column :label="t('admin.v2.common.colCreatedAt')" min-width="170">
              <template #default="{ row }">{{ formatRfc3339(row.submittedAt) }}</template>
            </el-table-column>
            <el-table-column fixed="right" :label="t('admin.v2.common.colActions')" width="120">
              <template #default="{ row }">
                <button type="button" class="el-button el-button--small" data-test="open-appeal-detail" @click="openAppealDetail(row)">
                  {{ t('admin.v2.secondhandReview.appealReview') }}
                </button>
              </template>
            </el-table-column>
          </el-table>
          <div v-if="appealNextCursor" class="v2-sh-review__more">
            <el-button @click="loadMoreAppeals">{{ t('admin.v2.common.loadMore') }}</el-button>
          </div>
          <el-empty v-if="appealRows.length === 0" :description="t('admin.v2.secondhandReview.appealQueueEmpty')" />
        </template>
      </template>
      <template v-else>
      <el-alert
        class="v2-sh-review__note"
        type="info"
        :closable="false"
        :title="t('admin.v2.secondhandReview.note')"
      />

      <div v-if="phase === 'loading'" class="v2-sh-review__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="phase === 'error'" class="v2-sh-review__phase v2-sh-review__phase--error">
        <p>{{ errorText }}</p>
        <el-button @click="reload">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <template v-else>
        <el-table v-loading="busy" :data="rows" class="v2-sh-review__table">
          <el-table-column :label="t('admin.v2.secondhandReview.colMedia')" width="90">
            <template #default="{ row }">
              <!-- media.review 权限前置门：没权限就不发注定 403 的签发请求，单元格给说明而不是黑图 -->
              <el-tooltip v-if="!canViewMedia" :content="t('admin.v2.common.mediaGateTip')" placement="top">
                <span class="v2-sh-review__thumb--none" data-test="media-gated">🔒</span>
              </el-tooltip>
              <el-image
                v-else-if="row.mediaUrls && row.mediaUrls.length"
                class="v2-sh-review__thumb"
                :src="row.mediaUrls[0]"
                :preview-src-list="row.mediaUrls.filter(Boolean)"
                fit="cover"
                hide-on-click-modal
                preview-teleported
              >
                <!-- 短时效签名 URL 失效时给中性占位，不留裂图 -->
                <template #error>
                  <span class="v2-sh-review__thumb--none">—</span>
                </template>
              </el-image>
              <span v-else class="v2-sh-review__thumb--none">—</span>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandReview.colListing')" min-width="220">
            <template #default="{ row }">
              <div class="v2-sh-review__item">
                <span class="v2-sh-review__item-title">{{ row.title }}</span>
                <span class="v2-sh-review__item-meta">
                  {{ formatMoneyMinor(row.priceAmountMinor) }} · {{ CONDITION_LABELS[row.conditionLevel] ? t(CONDITION_LABELS[row.conditionLevel]) : row.conditionLevel }}
                  <el-tag v-if="row.anonymous" size="small" type="info">{{ t('admin.v2.secondhandReview.tagAnonymous') }}</el-tag>
                </span>
                <span class="v2-sh-review__item-meta">
                  <img v-if="sellerAvatar(row.seller)" :src="sellerAvatar(row.seller) ?? undefined"
                       class="v2-sh-review__anon-avatar" alt="" />
                  {{ t('admin.v2.secondhandReview.sellerPrefix', { seller: sellerLabel(row.seller) }) }}
                </span>
              </div>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colState')" width="110">
            <template #default="{ row }">{{ listingStatusLabel(row) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandReview.colPublishedAt')" min-width="160">
            <template #default="{ row }">{{ formatRfc3339(row.createdAt) }}</template>
          </el-table-column>
          <el-table-column fixed="right" :label="t('admin.v2.common.colActions')" width="210"
                           class-name="v2-sh-review__actions-col">
            <template #default="{ row }">
              <el-button size="small" :disabled="busy" @click="openDetail(row as ListingRow)">
                {{ t('admin.v2.secondhandReview.actionDetail') }}
              </el-button>
              <template v-if="row.state === 'REVIEWING'">
                <el-button size="small" type="primary" :disabled="busy" @click="openDecision(row as ListingRow, 'APPROVE')">
                  {{ t('admin.v2.secondhandReview.approveBtn') }}
                </el-button>
                <el-button size="small" type="danger" :disabled="busy" @click="openDecision(row as ListingRow, 'REJECT')">
                  {{ t('admin.v2.secondhandReview.rejectBtn') }}
                </el-button>
              </template>
              <el-button
                v-else-if="canTakedown(row as ListingRow)"
                size="small" type="warning" :disabled="busy"
                @click="openTakedown(row as ListingRow)"
              >
                {{ t('admin.v2.secondhandReview.takedownBtn') }}
              </el-button>
              <span v-else class="v2-sh-review__done">{{ t('admin.v2.secondhandReview.done') }}</span>
            </template>
          </el-table-column>
        </el-table>
        <div v-if="nextCursor" class="v2-sh-review__more">
          <el-button :disabled="busy" @click="loadMore">{{ t('admin.v2.common.loadMore') }}</el-button>
        </div>
        <el-empty v-if="rows.length === 0 && phase === 'ready'" :description="t('admin.v2.secondhandReview.emptyListings')" />
      </template>
      </template>
    </el-card>

    <el-drawer v-model="appealDetailVisible" :title="t('admin.v2.secondhandReview.appealDetailTitle')" size="640px">
      <div v-if="appealDetailLoading" class="v2-sh-review__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="appealDetailError" class="v2-sh-review__phase v2-sh-review__phase--error">
        <p>{{ appealDetailError }}</p>
        <el-button @click="retryAppealDetail">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <template v-else-if="appealDetail && appealListing">
        <h4 class="v2-sh-review__section">{{ t('admin.v2.secondhandReview.appealSubmission') }}</h4>
        <p class="v2-sh-review__desc">{{ appealDetail.appeal.submissionText }}</p>
        <h4 class="v2-sh-review__section">{{ t('admin.v2.secondhandReview.appealOriginalReason') }}</h4>
        <p class="v2-sh-review__desc">{{ appealListing.listing.moderationReason || t('admin.v2.secondhandReview.detailNoValue') }}</p>
        <h4 class="v2-sh-review__section">{{ t('admin.v2.secondhandReview.appealEvidence') }}</h4>
        <div class="v2-sh-review__appeal-evidence">
          <img v-for="item in appealDetail.evidence" :key="item.mediaId" :src="item.previewUrl" :alt="item.mediaId" />
          <p v-if="appealDetail.evidence.length === 0" class="v2-sh-review__desc">{{ t('admin.v2.secondhandReview.detailNoValue') }}</p>
        </div>
        <template v-if="!appealDetail.appeal.outcome">
          <el-input v-model="appealDecisionReason" type="textarea" :rows="3" maxlength="500" show-word-limit
                    data-test="appeal-decision-reason" :placeholder="t('admin.v2.secondhandReview.appealDecisionReasonPlaceholder')" />
          <div class="v2-sh-review__appeal-actions">
            <button type="button" class="el-button el-button--warning" data-test="appeal-uphold"
                       :disabled="appealDecisionBusy || appealDecisionReason.trim().length < 4"
                       @click="decideAppeal('UPHELD')">{{ t('admin.v2.secondhandReview.appealUphold') }}</button>
            <button type="button" class="el-button el-button--primary" data-test="appeal-overturn"
                       :disabled="appealDecisionBusy || appealDecisionReason.trim().length < 4"
                       @click="decideAppeal('OVERTURNED')">{{ t('admin.v2.secondhandReview.appealOverturn') }}</button>
          </div>
        </template>
        <template v-else>
          <h4 class="v2-sh-review__section">{{ t('admin.v2.secondhandReview.appealFinalDecision') }}</h4>
          <p class="v2-sh-review__desc">{{ appealOutcomeLabel(appealDetail.appeal.outcome) }} · {{ appealDetail.appeal.decisionReason }}</p>
          <p v-if="appealDecisionListingState" class="v2-sh-review__desc" data-test="appeal-resulting-listing-state">
            {{ t('admin.v2.secondhandReview.appealListingState') }} {{ STATE_LABELS[appealDecisionListingState] ? t(STATE_LABELS[appealDecisionListingState]) : appealDecisionListingState }}
          </p>
        </template>
      </template>
    </el-drawer>

    <!-- 人工排序（契约 adminReorderSecondhandListings 的管理台入口，2026-11-20 接线）：
         整批最终次序落库（服务端按步长留缝写 secondhand_listing.rank），只影响 ON_SALE 行；
         applied < requested 时如实提示差额，绝不把"已不可编排"伪装成全部成功。 -->
    <el-dialog v-model="orderVisible" :close-on-click-modal="false" width="560px"
               :title="t('admin.v2.secondhandReview.orderBtn')" @closed="orderFocus.restore()">
      <div v-if="orderLoading" class="v2-sh-review__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="orderError" class="v2-sh-review__phase v2-sh-review__phase--error">
        <p>{{ orderError }}</p>
        <el-button :disabled="orderSaving" @click="openOrderDialog">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <template v-else>
        <el-alert type="info" :closable="false"
                  :title="t('admin.v2.secondhandReview.orderHint', { n: orderRows.length })" />
        <div class="v2-sh-review__order-list">
        <div v-for="(item, index) in orderRows" :key="item.id" class="v2-sh-review__order-row"
             draggable="true"
             :data-test="`order-row-${item.id}`"
             @dragstart="onOrderDragStart(index)"
             @dragover.prevent
             @drop="onOrderDrop(index)">
          <span class="v2-sh-review__order-index">{{ index + 1 }}</span>
          <span class="v2-sh-review__order-title">{{ item.title }}</span>
          <span class="v2-sh-review__order-price">{{ formatMoneyMinor(item.priceAmountMinor) }}</span>
          <span class="v2-sh-review__order-actions">
            <el-button size="small" :disabled="orderSaving || index === 0"
                       :data-test="`order-up-${item.id}`" @click="moveOrderRow(item.id, -1)">
              {{ t('admin.v2.secondhandReview.orderMoveUp') }}
            </el-button>
            <el-button size="small" :disabled="orderSaving || index === orderRows.length - 1"
                       :data-test="`order-down-${item.id}`" @click="moveOrderRow(item.id, 1)">
              {{ t('admin.v2.secondhandReview.orderMoveDown') }}
            </el-button>
          </span>
        </div>
        </div>
      </template>
      <template #footer>
        <el-button :disabled="orderSaving" @click="orderVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :disabled="orderSaving || orderLoading || Boolean(orderError) || orderRows.length === 0 || orderRows.length > 200"
                   data-test="order-submit" @click="submitListingOrder">
          {{ t('admin.v2.secondhandReview.orderSubmit') }}
        </el-button>
      </template>
    </el-dialog>

    <el-drawer
      v-model="detailVisible"
      :title="t('admin.v2.secondhandReview.detailTitle')"
      size="720px"
      destroy-on-close
    >
      <div v-if="detailLoading" class="v2-sh-review__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="detailError" class="v2-sh-review__phase v2-sh-review__phase--error">
        <p>{{ detailError }}</p>
        <el-button @click="reloadDetail">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <template v-else-if="detail">
        <!-- 商品主体：全字段直读契约行，不在页面上再复刻一份形状 -->
        <el-descriptions :column="2" border size="small">
          <el-descriptions-item :label="t('admin.v2.common.colTitle')" :span="2">
            {{ detail.listing.title }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhandReview.detailSeller')">
            <img v-if="sellerAvatar(detail.listing.seller)" :src="sellerAvatar(detail.listing.seller) ?? undefined"
                 class="v2-sh-review__anon-avatar" alt="" />
            {{ sellerLabel(detail.listing.seller) }}
            <el-tag v-if="detail.listing.anonymous" size="small" type="info">
              {{ t('admin.v2.secondhandReview.tagAnonymous') }}
            </el-tag>
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.common.colVerification')">
            {{ detail.listing.seller.verification || t('admin.v2.common.notSet') }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhandReview.detailPrice')">
            {{ formatMoneyMinor(detail.listing.priceAmountMinor) }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhandReview.detailOriginalPrice')">
            {{ detail.listing.originalPriceMinor != null ? formatMoneyMinor(detail.listing.originalPriceMinor) : t('admin.v2.secondhandReview.detailNoValue') }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhandReview.detailCondition')">
            {{ CONDITION_LABELS[detail.listing.conditionLevel ?? ''] ? t(CONDITION_LABELS[detail.listing.conditionLevel ?? '']) : detail.listing.conditionLevel }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhandReview.detailCategory')">
            {{ detail.listing.category || t('admin.v2.secondhandReview.detailNoValue') }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.common.colState')">
            {{ listingStatusLabel(detail.listing) }}
            <template v-if="detail.listing.takedownAt || detail.listing.soldOfflineAt || detail.listing.saleExpiredAt">
              {{ ' · ' + formatRfc3339(detail.listing.takedownAt ?? detail.listing.soldOfflineAt ?? detail.listing.saleExpiredAt) }}
            </template>
            <template v-if="detail.listing.takedownAt && detail.listing.saleExpiredAt">
              {{ ' · ' + t('admin.v2.secondhandSettings.saleExpired') + ' ' + formatRfc3339(detail.listing.saleExpiredAt) }}
            </template>
            <el-button v-if="canTakedown(detail.listing)" data-test="detail-takedown"
                       size="small" type="warning" :disabled="busy" @click="openTakedown(detail.listing)">
              {{ t('admin.v2.secondhandReview.takedownBtn') }}
            </el-button>
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhandReview.detailViewCount')">
            {{ detail.listing.viewCount ?? 0 }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhandReview.detailTradeMode')">
            {{ tradeModeLabel(detail.listing.tradeMode) }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhandReview.detailTradeLocation')">
            {{ detail.listing.tradeLocation || t('admin.v2.secondhandReview.detailNoValue') }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhandReview.detailContactPolicy')">
            {{ contactPolicyLabel(detail.listing.contactPolicy) }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhandReview.detailEscrow')">
            {{ detail.listing.escrowSupported ? t('admin.v2.secondhandReview.escrowYes') : t('admin.v2.secondhandReview.detailNoValue') }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhandReview.detailCreatedAt')">
            {{ formatRfc3339(detail.listing.createdAt) }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.secondhandReview.detailUpdatedAt')">
            {{ detail.listing.updatedAt ? formatRfc3339(detail.listing.updatedAt) : t('admin.v2.secondhandReview.detailNoValue') }}
          </el-descriptions-item>
        </el-descriptions>

        <h4 class="v2-sh-review__section">{{ t('admin.v2.secondhandReview.detailDescription') }}</h4>
        <p class="v2-sh-review__desc">{{ detail.listing.description || t('admin.v2.secondhandReview.detailNoValue') }}</p>

        <section v-if="detail.disclosure?.fields.length" data-test="detail-disclosure">
          <h4 class="v2-sh-review__section">{{ t('admin.v2.secondhandReview.detailDisclosure') }}</h4>
          <dl class="v2-sh-review__disclosure">
            <template v-for="field in detail.disclosure.fields" :key="field.code">
              <dt>{{ field.label }}</dt>
              <dd class="v2-sh-review__desc">
                {{ field.displayValue }}
                <span v-for="position in field.photoPositions" :key="position">
                  {{ t('admin.v2.agreements.disclosurePhotoPosition', { position: position + 1 }) }}
                </span>
              </dd>
            </template>
          </dl>
        </section>

        <section v-if="detail.lowPriceReview" data-test="detail-low-price-review">
          <h4 class="v2-sh-review__section">{{ t('admin.v2.secondhandLowPriceReview.title') }}</h4>
          <el-alert type="warning" :closable="false"
                    :title="t('admin.v2.secondhandLowPriceReview.manualOnly')" />
          <p v-if="detail.lowPriceReview.lowPriceMatched" class="v2-sh-review__desc">
            {{ t('admin.v2.secondhandLowPriceReview.lowPrice', {
              price: formatMoneyMinor(detail.lowPriceReview.priceAmountMinor),
              threshold: formatMoneyMinor(detail.lowPriceReview.thresholdMinor),
            }) }}
          </p>
          <p v-if="detail.lowPriceReview.matchedPhrases.length" class="v2-sh-review__desc">
            {{ t('admin.v2.secondhandLowPriceReview.phrases', {
              phrases: detail.lowPriceReview.matchedPhrases.join('、'),
            }) }}
          </p>
        </section>

        <section v-if="canViewMedia && detail.duplicatePhotoReview" data-test="detail-duplicate-photo-review">
          <h4 class="v2-sh-review__section">{{ t('admin.v2.secondhandPhotoReview.title') }}</h4>
          <p class="v2-sh-review__desc">
            {{ t('admin.v2.secondhandPhotoReview.sample', { hours: detail.duplicatePhotoReview.windowHours,
              examined: detail.duplicatePhotoReview.examinedCount }) }}
          </p>
          <el-alert v-if="detail.duplicatePhotoReview.truncated" type="warning" :closable="false"
                    :title="t('admin.v2.secondhandPhotoReview.truncated', { limit: detail.duplicatePhotoReview.sampleLimit })" />
          <p v-if="!detail.duplicatePhotoReview.subjectComparable" class="v2-sh-review__desc">
            {{ t('admin.v2.secondhandPhotoReview.photoUnavailable') }}
          </p>
          <template v-else>
            <p v-if="detail.duplicatePhotoReview.unverifiedCount" class="v2-sh-review__desc">
              {{ t('admin.v2.secondhandPhotoReview.unverified', { count: detail.duplicatePhotoReview.unverifiedCount }) }}
            </p>
            <p class="v2-sh-review__desc">
              {{ t('admin.v2.secondhandPhotoReview.matched', { count: detail.duplicatePhotoReview.matchedCount }) }}
            </p>
            <ul v-if="detail.duplicatePhotoReview.matches.length" class="v2-sh-review__photo-matches">
              <li v-for="match in detail.duplicatePhotoReview.matches" :key="match.listingId">
                <el-button text data-test="open-duplicate-review-listing" @click="openDetail(match.listingId)">{{ match.title }}</el-button>
                <span>{{ formatRfc3339(match.createdAt) }}</span>
              </li>
            </ul>
            <p v-if="detail.duplicatePhotoReview.matches.length" class="v2-sh-review__desc">{{ t('admin.v2.secondhandPhotoReview.verify') }}</p>
          </template>
        </section>

        <h4 class="v2-sh-review__section">{{ t('admin.v2.secondhandReview.detailMedia') }}</h4>
        <p v-if="!canViewMedia" class="v2-sh-review__desc" data-test="detail-media-gated">
          {{ t('admin.v2.common.mediaGateTip') }}
        </p>
        <div v-else-if="detailMediaUrls.length" class="v2-sh-review__gallery">
          <el-image
            v-for="(url, index) in detailMediaUrls"
            :key="url || index"
            class="v2-sh-review__gallery-img"
            :src="url"
            :preview-src-list="detailMediaUrls.filter(Boolean)"
            :initial-index="detailMediaUrls.slice(0, index).filter(Boolean).length"
            fit="cover"
            hide-on-click-modal
            preview-teleported
          >
            <template #error>
              <div class="v2-sh-review__gallery-error">{{ t('admin.v2.contentReview.mediaLoadFailed') }}</div>
            </template>
          </el-image>
        </div>
        <p v-else class="v2-sh-review__desc">{{ t('admin.v2.secondhandReview.detailNoValue') }}</p>

        <h4 class="v2-sh-review__section">
          {{ t('admin.v2.secondhandReview.detailComments', { count: detail.comments.length }) }}
        </h4>
        <el-table v-if="detail.comments.length" :data="detail.comments" size="small">
          <el-table-column :label="t('admin.v2.secondhandReview.commentAuthor')" min-width="150">
            <template #default="{ row }">
              <span class="v2-sh-review__comment-author">{{ row.authorId }}</span>
              <el-tag v-if="row.anonymous" size="small" type="info">
                {{ t('admin.v2.secondhandReview.commentAnonymous') }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colBody')" min-width="240">
            <template #default="{ row }"><span class="v2-sh-review__comment-body">{{ row.body }}</span></template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colVerification')" width="120">
            <template #default="{ row }">{{ row.verification || t('admin.v2.common.notSet') }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colCreatedAt')" width="160">
            <template #default="{ row }">{{ formatRfc3339(row.createdAt) }}</template>
          </el-table-column>
          <el-table-column fixed="right" :label="t('admin.v2.common.colActions')" width="90">
            <template #default="{ row }">
              <el-button size="small" type="danger" :disabled="commentBusy" @click="openDeleteComment(row)">
                {{ t('admin.v2.secondhandReview.commentDeleteBtn') }}
              </el-button>
            </template>
          </el-table-column>
        </el-table>
        <p v-else class="v2-sh-review__desc">{{ t('admin.v2.secondhandReview.detailCommentsEmpty') }}</p>
        <div v-if="detail.commentsHasMore" class="v2-sh-review__more">
          <el-button :disabled="commentBusy" @click="loadMoreComments">
            {{ t('admin.v2.secondhandReview.commentsMore') }}
          </el-button>
        </div>
      </template>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
/**
 * 二手商品审核队列（GET /admin/secondhand/listings + POST .../{id}/review，V43）。
 * 决策恰好一次在服务端（状态 CAS）；审核说明两种决策都必填（驳回理由展示给卖家）。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  adminDeleteListingComment,
  getAdminSecondhandListingDetail,
  getAdminMediaDownloadUrlsBatch,
  listSecondhandAppeals,
  getSecondhandAppeal,
  decideSecondhandAppeal,
  listSecondhandReviewQueue,
  reorderSecondhandListings,
  reviewSecondhandListing,
  takedownSecondhandListing,
} from '@/v2/api/admin'
import type { AdminSecondhandListingDetail } from '@/v2/api/admin'
import { presentError } from '@/v2/views/shared/errors'
import { anonymousAvatarSrc, anonNameOr, isAnonAuthor } from '@/v2/views/shared/anonymous-display'
import { SECONDHAND_LISTING_STATE_DOMAIN, formatMoneyMinor, formatRfc3339 } from '@/v2/views/shared/format'
import { useDialogFocusReturn } from '@/v2/shared/dialog-focus'
import { usePermissions } from '@/v2/shared/permissions'
import type { components } from '@api-schema'

const { t } = useI18n()

type Schemas = components['schemas']

/**
 * 审核队列行 = 契约行 `SecondhandListing` + 本页签发的媒体直链。
 * 此前本地复刻了整行（枚举放宽成 string、seller 内联成松形状），契约改格页面不会红，
 * `as unknown as` 又绕过类型检查。绑定契约后 `mediaUrls` 是唯一的本端增补字段，显式声明。
 */
type ListingRow = Schemas['SecondhandListing'] & {
  /** 已签发的媒体直链（缩略图 + 图集预览用）；解析失败或缺图时为空数组。 */
  mediaUrls?: string[]
}

type AppealRow = Schemas['SecondhandListingAppeal']

/** 匿名卖家：persona 昵称在前、真实昵称/ID 在后；非匿名卖家一字不改。 */
function sellerLabel(seller: ListingRow['seller'] | null | undefined): string {
  const real = seller?.handle || seller?.authorId || ''
  if (!isAnonAuthor(seller)) return real
  return `${anonNameOr(seller, t('admin.v2.secondhandReview.tagAnonymous'))} · ${real}`
}

function sellerAvatar(seller: ListingRow['seller'] | null | undefined): string | null {
  return isAnonAuthor(seller) ? anonymousAvatarSrc(seller?.anonymousAvatar) : null
}

function errorTextOf(cause: unknown, fallback: string): string {
  return presentError(cause).text || fallback
}

const phase = ref<'loading' | 'ready' | 'error'>('loading')
const errorText = ref('')
const busy = ref(false)
const viewMode = ref<'listings' | 'appeals'>('listings')
const appealPhase = ref<'loading' | 'ready' | 'error'>('loading')
const appealError = ref('')
const appealRows = ref<AppealRow[]>([])
const appealNextCursor = ref<string | null>(null)
const appealDetailVisible = ref(false)
const appealDetailLoading = ref(false)
const appealDetailError = ref('')
const appealDetail = ref<Schemas['SecondhandListingAppealDetail'] | null>(null)
const appealListing = ref<AdminSecondhandListingDetail | null>(null)
const appealDecisionReason = ref('')
const appealDecisionBusy = ref(false)
const appealDecisionListingState = ref('')
const activeAppealId = ref('')
const stateFilter = ref('REVIEWING')
/** 状态与成色都不把后端枚原本样摊给运营：词表与筛选值域同源，改枚举时这里红而不是静默外显。 */
const STATE_LABELS: Record<string, string> = {
  REVIEWING: 'admin.v2.secondhandReview.stateReviewing', ON_SALE: 'admin.v2.secondhandReview.stateOnSale', LOCKED: 'admin.v2.secondhandReview.stateLocked', SOLD: 'admin.v2.secondhandReview.stateSold', REMOVED: 'admin.v2.secondhandReview.stateRemoved', REJECTED: 'admin.v2.secondhandReview.stateRejected',
}

function canTakedown(listing: ListingRow): boolean {
  return !listing.takedownAt && (listing.state === 'ON_SALE' || listing.state === 'LOCKED'
    || (listing.state === 'REMOVED' && Boolean(listing.saleExpiredAt)))
}

function listingStatusLabel(listing: Pick<ListingRow, 'state' | 'soldOfflineAt' | 'saleExpiredAt' | 'takedownAt'>): string {
  if (listing.takedownAt) return t('admin.v2.secondhandReview.takedownStatus')
  if (listing.saleExpiredAt) return t('admin.v2.secondhandSettings.saleExpired')
  if (listing.soldOfflineAt) return t('admin.v2.secondhandReview.stateSoldOffline')
  const key = STATE_LABELS[listing.state]
  return key ? t(key) : listing.state
}

function appealOutcomeLabel(outcome: 'UPHELD' | 'OVERTURNED'): string {
  return outcome === 'UPHELD'
    ? t('admin.v2.secondhandReview.appealUphold')
    : t('admin.v2.secondhandReview.appealOverturn')
}

async function loadAppeals(cursor?: string): Promise<void> {
  appealPhase.value = 'loading'
  appealError.value = ''
  try {
    const page = await listSecondhandAppeals({ limit: 20, ...(cursor ? { cursor } : {}) }, { skipCache: true })
    appealRows.value = cursor ? [...appealRows.value, ...page.items] : page.items
    appealNextCursor.value = page.nextCursor
    appealPhase.value = 'ready'
  } catch (cause) {
    appealError.value = errorTextOf(cause, t('admin.v2.secondhandReview.appealLoadFailed'))
    appealPhase.value = 'error'
  }
}

async function loadMoreAppeals(): Promise<void> {
  if (!appealNextCursor.value || appealPhase.value === 'loading') return
  await loadAppeals(appealNextCursor.value)
}

async function toggleAppeals(): Promise<void> {
  if (viewMode.value === 'appeals') {
    viewMode.value = 'listings'
    await reload()
    return
  }
  viewMode.value = 'appeals'
  await loadAppeals()
}

async function openAppealDetail(appeal: AppealRow): Promise<void> {
  activeAppealId.value = appeal.id
  appealDetailVisible.value = true
  appealDetailLoading.value = true
  appealDetailError.value = ''
  appealDecisionReason.value = ''
  appealDecisionListingState.value = ''
  appealDetail.value = null
  appealListing.value = null
  try {
    const [detailResponse, listingResponse] = await Promise.all([
      getSecondhandAppeal(appeal.id),
      getAdminSecondhandListingDetail(appeal.listingId, { limit: 1 }),
    ])
    appealDetail.value = detailResponse
    appealListing.value = listingResponse
  } catch (cause) {
    appealDetailError.value = errorTextOf(cause, t('admin.v2.secondhandReview.appealDetailFailed'))
  } finally {
    appealDetailLoading.value = false
  }
}

async function retryAppealDetail(): Promise<void> {
  const row = appealRows.value.find((item) => item.id === activeAppealId.value)
  if (row) await openAppealDetail(row)
}

async function decideAppeal(outcome: Schemas['SecondhandAppealDecisionRequest']['outcome']): Promise<void> {
  const detailResponse = appealDetail.value
  const listingResponse = appealListing.value
  const reason = appealDecisionReason.value.trim()
  if (!detailResponse || !listingResponse || reason.length < 4 || appealDecisionBusy.value) return
  const expectedListingVersion = listingResponse.listing.version
  if (typeof expectedListingVersion !== 'number') {
    ElMessage.error(t('admin.v2.secondhandReview.appealDetailFailed'))
    return
  }
  appealDecisionBusy.value = true
  try {
    const receipt = await decideSecondhandAppeal(detailResponse.appeal.id, {
      outcome,
      reason,
      expectedListingVersion,
    })
    appealDetail.value = {
      ...detailResponse,
      appeal: { ...detailResponse.appeal, outcome, decisionReason: reason },
    }
    appealDecisionListingState.value = receipt.listingState
    await loadAppeals()
  } catch (cause) {
    ElMessage.error(errorTextOf(cause, t('admin.v2.secondhandReview.appealDecisionFailed')))
  } finally {
    appealDecisionBusy.value = false
  }
}
const CONDITION_LABELS: Record<string, string> = {
  NEW: 'admin.v2.secondhandReview.conditionNew', LIKE_NEW: 'admin.v2.secondhandReview.conditionLikeNew', GOOD: 'admin.v2.secondhandReview.conditionGood', FAIR: 'admin.v2.secondhandReview.conditionFair', BROKEN: 'admin.v2.secondhandReview.conditionBroken',
}
const rows = ref<ListingRow[]>([])
const nextCursor = ref<string | null>(null)

// ---------------------------------------------------------------- 详情抽屉（2026-11-07）
// 队列只能看行；时间线/档案里点开一件商品时此前无端点可走。抽屉直读单条详情 + 留言首屏，
// 留言删除的入口也在这里（服务端 adminDeleteComment 早已存在，此前没有页面可达）。
const detailVisible = ref(false)
const detailLoading = ref(false)
const detailError = ref('')
const detailId = ref('')
const detail = ref<AdminSecondhandListingDetail | null>(null)
const detailMediaUrls = ref<string[]>([])
const commentBusy = ref(false)
/** 详情请求代次：换商品/重试时旧响应迟到不得覆盖新抽屉。 */
let detailGeneration = 0

/**
 * 批量签发媒体直链（admin 语义，每批 ≤50 条分批）：返回 mediaId → url；
 * rejected/缺席条目由调用方兜底空串，与旧逐图行为的"单张失败不阻断"一致。
 */
async function signMediaUrls(mediaIds: string[]): Promise<Map<string, string>> {
  const unique = [...new Set(mediaIds)]
  const urlById = new Map<string, string>()
  for (let start = 0; start < unique.length; start += 50) {
    const batch = await getAdminMediaDownloadUrlsBatch(unique.slice(start, start + 50), { skipCache: true })
    for (const [id, entry] of Object.entries(batch.urls)) urlById.set(id, entry.url)
  }
  return urlById
}

/**
 * 为每行签发媒体直链：审核队列原先只显示标题价格，运营看不到商品图。
 * 2026-11-20 改批量签发（POST /admin/media/download-urls）：此前逐图 GET 一页最多 180 个请求，
 * 现在一页只发 ⌈媒体数/50⌉ 次调用。单条被拒（未过审等）落空串不阻断列表；
 * 整批失败（如缺 media.review 权限）明示一条警告，不再静默吞掉 180 个失败请求。
 */
/**
 * 媒体读权限前置门：已加载权限且无 media.review 时，批签请求根本不发（旧实现发 N 个注定 403
 * 的请求再静默吞掉）；fail-open 口径（权限未加载时按可见渲染）与全站一致。
 */
const { has: hasPermission } = usePermissions()
const canViewMedia = computed(() => hasPermission('media.review'))

async function attachMediaUrls(list: ListingRow[], generation: number): Promise<void> {
  const allIds = list.flatMap((row) => row.mediaIds ?? [])
  if (allIds.length === 0) return
  if (!canViewMedia.value) {
    list.forEach((row) => { row.mediaUrls = [] })
    return
  }
  let urlById: Map<string, string>
  try {
    urlById = await signMediaUrls(allIds)
  } catch {
    if (generation === reloadGeneration) {
      ElMessage.warning(t('admin.v2.secondhandReview.mediaBatchSignFailed'))
    }
    list.forEach((row) => { row.mediaUrls = [] })
    return
  }
  await Promise.all(list.map(async (row) => {
    if (generation !== reloadGeneration) return
    row.mediaUrls = (row.mediaIds ?? []).map((id) => urlById.get(id) ?? '')
  }))
}
/**
 * 请求代次令牌：reload/loadMore 共用。快速切筛选时，先发的旧档响应会**迟到**——
 * 无令牌就会按到达顺序覆盖 rows，出现「列表是旧档、标签已是新档」的错档渲染，
 * 运营可能对错档商品点"通过上架"。令牌保证只有最新一次请求的结果被采纳。
 */
let reloadGeneration = 0

async function reload(): Promise<void> {
  const generation = ++reloadGeneration
  phase.value = 'loading'
  errorText.value = ''
  // 置 busy：筛选按钮与刷新按钮据此禁用，杜绝在途时的第二次并发 reload。
  busy.value = true
  try {
    const page = await listSecondhandReviewQueue({ limit: 20, state: stateFilter.value as 'REVIEWING' })
    if (generation !== reloadGeneration) return
    rows.value = page.items
    nextCursor.value = page.nextCursor ?? null
    phase.value = 'ready'
    await attachMediaUrls(rows.value, generation)
  } catch (cause) {
    if (generation !== reloadGeneration) return
    phase.value = 'error'
    errorText.value = errorTextOf(cause, t('admin.v2.secondhandReview.loadFailed'))
  } finally {
    if (generation === reloadGeneration) busy.value = false
  }
}

async function loadMore(): Promise<void> {
  if (!nextCursor.value || busy.value) return
  const generation = reloadGeneration
  busy.value = true
  try {
    const page = await listSecondhandReviewQueue({
      limit: 20, cursor: nextCursor.value, state: stateFilter.value as 'REVIEWING',
    })
    // 期间发生过 reload（切了筛选）=> 本页是旧档的续页，丢弃，不能追加到新档列表上。
    if (generation !== reloadGeneration) return
    rows.value = [...rows.value, ...page.items]
    nextCursor.value = page.nextCursor ?? null
    await attachMediaUrls(rows.value, generation)
  } catch (cause) {
    if (generation !== reloadGeneration) return
    await ElMessageBox.alert(errorTextOf(cause, t('admin.v2.secondhandReview.loadMoreFailed')), t('admin.v2.secondhandReview.noticeTitle'))
  } finally {
    if (generation === reloadGeneration) busy.value = false
  }
}

/**
 * 理由输入校验（ ElMessageBox.prompt 的 inputValidator）：与提交口径一致——先 trim 再验 4~200。
 * 不用 inputPattern：一是 `.` 不匹配换行，多行理由会被误判不合法（用 [\s\S] 修）；
 * 二是 pattern 对原始输入整串匹配，trim 前校验会把「 合法理由 」拒掉、
 * 却放行「abc 」这种提交时才被 trim 掉空白、实际不足 4 字的输入。
 */
function reasonValidator(errorMessage: string): (input: string) => boolean | string {
  return (input: string) => {
    const trimmed = String(input ?? '').trim()
    return /^[\s\S]{4,200}$/.test(trimmed) ? true : errorMessage
  }
}

async function openDecision(row: ListingRow, decision: 'APPROVE' | 'REJECT'): Promise<void> {
  const title = decision === 'APPROVE' ? t('admin.v2.secondhandReview.approveConfirmTitle') : t('admin.v2.secondhandReview.rejectConfirmTitle')
  const placeholder = decision === 'APPROVE' ? t('admin.v2.secondhandReview.approveReasonPlaceholder') : t('admin.v2.secondhandReview.rejectReasonPlaceholder')
  let reason: string
  try {
    const result = await ElMessageBox.prompt(
      t('admin.v2.secondhandReview.decisionMessage', {
        title: row.title,
        seller: decision === 'REJECT' ? t('admin.v2.secondhandReview.shownToSeller') : '',
      }),
      title,
      { inputPlaceholder: placeholder, inputValidator: reasonValidator(t('admin.v2.secondhandReview.reasonLengthInvalid')) },
    )
    reason = String(result.value ?? '').trim()
  } catch {
    return
  }
  busy.value = true
  try {
    await reviewSecondhandListing(row.id, { decision, reason })
    await ElMessageBox.alert(decision === 'APPROVE' ? t('admin.v2.secondhandReview.approvedToast') : t('admin.v2.secondhandReview.rejectedToast'), t('admin.v2.secondhandReview.decidedTitle'))
    await reload()
  } catch (cause) {
    await ElMessageBox.alert(errorTextOf(cause, t('admin.v2.secondhandReview.decisionFailedToast')), t('admin.v2.secondhandReview.decisionFailedTitle'))
  } finally {
    busy.value = false
  }
}

onMounted(() => { void reload() })

// ---------------------------------------------------------------- 详情 / 留言治理

function tradeModeLabel(value: string | null | undefined): string {
  const map: Record<string, string> = {
    F2F: 'admin.v2.secondhandReview.tradeModeF2F',
    EXPRESS: 'admin.v2.secondhandReview.tradeModeExpress',
    EXPRESS_PAID: 'admin.v2.secondhandReview.tradeModeExpressPaid',
  }
  if (!value) return t('admin.v2.secondhandReview.detailNoValue')
  return map[value] ? t(map[value]) : value
}

function contactPolicyLabel(value: string | null | undefined): string {
  const map: Record<string, string> = {
    DM_ONLY: 'admin.v2.secondhandReview.contactPolicyDmOnly',
    DM_OR_VERIFY: 'admin.v2.secondhandReview.contactPolicyDmOrVerify',
  }
  if (!value) return t('admin.v2.secondhandReview.detailNoValue')
  return map[value] ? t(map[value]) : value
}

/** 批量签发详情抽屉媒体直链（与队列缩略图同一批签口径：单张失败落空串，不阻断详情）。 */
async function signDetailMedia(mediaIds: string[] | undefined): Promise<string[]> {
  if (!mediaIds?.length) return []
  if (!canViewMedia.value) return mediaIds.map(() => '')
  try {
    const urlById = await signMediaUrls(mediaIds)
    return mediaIds.map((id) => urlById.get(id) ?? '')
  } catch {
    return mediaIds.map(() => '')
  }
}

async function openDetail(row: ListingRow | string): Promise<void> {
  detailId.value = typeof row === 'string' ? row : row.id
  detail.value = null
  detailError.value = ''
  detailMediaUrls.value = []
  detailVisible.value = true
  await reloadDetail()
}

async function reloadDetail(): Promise<void> {
  if (!detailId.value) return
  const generation = ++detailGeneration
  detailLoading.value = true
  detailError.value = ''
  try {
    const response = await getAdminSecondhandListingDetail(detailId.value, { limit: 20 })
    if (generation !== detailGeneration) return
    const mediaUrls = await signDetailMedia(response.listing.mediaIds)
    if (generation !== detailGeneration) return
    detail.value = response
    detailMediaUrls.value = mediaUrls
  } catch (cause) {
    if (generation !== detailGeneration) return
    // 失败就把 detail 置空：不拿列表行冒充详情（列表行没有描述/留言/交易口径）
    detail.value = null
    detailError.value = errorTextOf(cause, t('admin.v2.secondhandReview.detailLoadFailed'))
  } finally {
    if (generation === detailGeneration) detailLoading.value = false
  }
}

async function loadMoreComments(): Promise<void> {
  const cursor = detail.value?.commentsNextCursor
  if (!cursor || commentBusy.value) return
  const generation = detailGeneration
  commentBusy.value = true
  try {
    const response = await getAdminSecondhandListingDetail(detailId.value, { limit: 20, cursor })
    if (generation !== detailGeneration || !detail.value) return
    detail.value = {
      ...detail.value,
      comments: [...detail.value.comments, ...response.comments],
      commentsNextCursor: response.commentsNextCursor,
      commentsHasMore: response.commentsHasMore,
    }
  } catch (cause) {
    if (generation !== detailGeneration) return
    await ElMessageBox.alert(errorTextOf(cause, t('admin.v2.secondhandReview.detailLoadFailed')),
      t('admin.v2.secondhandReview.noticeTitle'))
  } finally {
    if (generation === detailGeneration) commentBusy.value = false
  }
}

/** 删除违规留言：理由必填（4~200 字），软删由服务端幂等裁决；成功后重读详情让列表即刻收敛。 */
async function openDeleteComment(comment: AdminSecondhandListingDetail['comments'][number]): Promise<void> {
  let reason: string
  try {
    const result = await ElMessageBox.prompt(
      t('admin.v2.secondhandReview.commentDeleteMessage'),
      t('admin.v2.secondhandReview.commentDeleteTitle'),
      {
        inputPlaceholder: t('admin.v2.secondhandReview.commentDeleteReasonPlaceholder'),
        inputValidator: reasonValidator(t('admin.v2.secondhandReview.commentDeleteInvalid')),
      },
    )
    reason = String(result.value ?? '').trim()
  } catch {
    return
  }
  commentBusy.value = true
  try {
    await adminDeleteListingComment(comment.id, reason)
    ElMessage.success(t('admin.v2.secondhandReview.commentDeletedToast'))
    await reloadDetail()
  } catch (cause) {
    await ElMessageBox.alert(errorTextOf(cause, t('admin.v2.secondhandReview.commentDeleteFailed')),
      t('admin.v2.secondhandReview.noticeTitle'))
  } finally {
    commentBusy.value = false
  }
}

async function openTakedown(row: ListingRow): Promise<void> {
  if (busy.value || !canTakedown(row)) return
  busy.value = true
  try {
    let reason: string
    try {
      const result = await ElMessageBox.prompt(
        t('admin.v2.secondhandReview.takedownMessage', { title: row.title }),
        t('admin.v2.secondhandReview.takedownConfirmTitle'),
        { inputPlaceholder: t('admin.v2.secondhandReview.takedownReasonPlaceholder'), inputValidator: reasonValidator(t('admin.v2.secondhandReview.reasonLengthInvalid')) },
      )
      reason = String(result.value ?? '').trim()
    } catch {
      return
    }
    const updated = await takedownSecondhandListing(row.id, {
      reason,
      ...(row.version !== undefined ? { expectedVersion: row.version } : {}),
    })
    if (detail.value?.listing.id === updated.id && detailId.value === updated.id) {
      detail.value = { ...detail.value, listing: updated }
    }
    await ElMessageBox.alert(t('admin.v2.secondhandReview.takedownToast'), t('admin.v2.secondhandReview.decidedTitle'))
    await reload()
  } catch (cause) {
    await ElMessageBox.alert(errorTextOf(cause, t('admin.v2.secondhandReview.takedownFailedToast')), t('admin.v2.secondhandReview.decisionFailedTitle'))
  } finally {
    busy.value = false
  }
}

// ---------------------------------------------------------------- 在售人工排序（2026-11-20 接线）
// 契约 adminReorderSecondhandListings（P2-3/V153）此前契约+后端在、管理台零入口——
// 在售次序只能靠数据库直改。打开对话框时从 ON_SALE 第一页独立加载全部在售行，
// 不能把列表已加载的 20 条当成整批；提交时 reason 4~200 进审计，applied < requested 如实提示差额。

const orderVisible = ref(false)
const orderSaving = ref(false)
const orderLoading = ref(false)
const orderError = ref('')
/** 打开/关闭排序对话框的请求代次，旧全量读取不得覆盖新一轮。 */
let orderGeneration = 0
const ORDER_MAX_ITEMS = 200
/** 排序对话框的焦点归还：打开时记触发按钮，关闭后还回去（键盘用户不回页顶）。 */
const orderFocus = useDialogFocusReturn()
/** 排序工作副本：浅拷贝需要的展示字段，动序只改副本，取消不污染列表。 */
const orderRows = ref<Array<{ id: string; title: string; priceAmountMinor: number }>>([])

async function openOrderDialog(): Promise<void> {
  const generation = ++orderGeneration
  orderFocus.remember()
  orderRows.value = []
  orderError.value = ''
  orderLoading.value = true
  orderVisible.value = true
  const all: typeof orderRows.value = []
  let cursor: string | null = null
  let hasMore = true
  try {
    while (hasMore) {
      const page = await listSecondhandReviewQueue({
        limit: 20, state: 'ON_SALE', ...(cursor ? { cursor } : {}),
      })
      if (generation !== orderGeneration) return
      all.push(...page.items.map((row) => ({
        id: row.id, title: row.title, priceAmountMinor: row.priceAmountMinor,
      })))
      cursor = page.nextCursor ?? null
      hasMore = page.hasMore
      // orderedIds 契约上限 200；仍有下一页就绝不可能完整提交，不能静默截断。
      if (all.length > ORDER_MAX_ITEMS || (all.length === ORDER_MAX_ITEMS && hasMore)) {
        orderError.value = t('admin.v2.secondhandReview.orderTooMany')
        return
      }
      if (hasMore && !cursor) {
        orderError.value = t('admin.v2.secondhandReview.loadFailed')
        return
      }
    }
    orderRows.value = all
  } catch (cause) {
    if (generation !== orderGeneration) return
    orderError.value = errorTextOf(cause, t('admin.v2.secondhandReview.loadFailed'))
  } finally {
    if (generation === orderGeneration) orderLoading.value = false
  }
}

watch(orderVisible, (visible) => {
  if (!visible) {
    ++orderGeneration
    orderLoading.value = false
  }
})

function moveOrderRow(id: string, delta: -1 | 1): void {
  const from = orderRows.value.findIndex((item) => item.id === id)
  const to = from + delta
  if (from < 0 || to < 0 || to >= orderRows.value.length) return
  const next = [...orderRows.value]
  const [moved] = next.splice(from, 1)
  next.splice(to, 0, moved)
  orderRows.value = next
}

/** HTML5 拖拽编排：dragstart 记起点，drop 落位（上下移按钮保留作键盘/可达性兜底）。 */
const orderDragIndex = ref(-1)

function onOrderDragStart(index: number): void {
  orderDragIndex.value = index
}

function onOrderDrop(index: number): void {
  const from = orderDragIndex.value
  orderDragIndex.value = -1
  if (from < 0 || from === index) return
  const next = [...orderRows.value]
  const [moved] = next.splice(from, 1)
  next.splice(index, 0, moved)
  orderRows.value = next
}

async function submitListingOrder(): Promise<void> {
  if (orderSaving.value || orderLoading.value || Boolean(orderError.value)
    || orderRows.value.length === 0 || orderRows.value.length > ORDER_MAX_ITEMS) return
  const generation = orderGeneration
  let reason: string
  try {
    const result = await ElMessageBox.prompt(
      t('admin.v2.secondhandReview.orderReasonMessage'),
      t('admin.v2.secondhandReview.orderBtn'),
      {
        confirmButtonText: t('admin.v2.common.confirm'),
        cancelButtonText: t('admin.v2.common.cancel'),
        inputValidator: reasonValidator(t('admin.v2.secondhandReview.orderReasonInvalid')),
      },
    )
    reason = String(result.value ?? '').trim()
  } catch {
    return // 取消理由输入：对话框保持打开，已排好的次序不丢
  }
  if (generation !== orderGeneration || orderLoading.value || Boolean(orderError.value)) return
  orderSaving.value = true
  try {
    const receipt = await reorderSecondhandListings({
      orderedIds: orderRows.value.map((item) => item.id),
      reason,
    })
    orderVisible.value = false
    if (receipt.applied === receipt.requested) {
      ElMessage.success(t('admin.v2.secondhandReview.orderAppliedAll', { n: receipt.applied }))
    } else {
      // 契约约定 applied 可能小于 requested（差额=已不在售）：如实提示，不冒充全部落位
      ElMessage.warning(t('admin.v2.secondhandReview.orderAppliedPartial',
        { requested: receipt.requested, applied: receipt.applied }))
    }
    await reload()
  } catch (cause) {
    ElMessage.error(errorTextOf(cause, t('admin.v2.secondhandReview.orderSubmitFailed')))
  } finally {
    orderSaving.value = false
  }
}

defineExpose({
  phase, errorText, rows, nextCursor, stateFilter, reload, loadMore, openDecision, openTakedown,
  viewMode, appealPhase, appealRows, appealNextCursor, appealDetail, appealListing, appealDecisionReason,
  appealDecisionListingState,
  toggleAppeals, loadAppeals, loadMoreAppeals, openAppealDetail, decideAppeal,
  detailVisible, detailLoading, detailError, detailId, detail, detailMediaUrls, commentBusy,
  openDetail, reloadDetail, loadMoreComments, openDeleteComment,
  orderVisible, orderRows, orderSaving, orderLoading, orderError, openOrderDialog, moveOrderRow, submitListingOrder,
  onOrderDragStart, onOrderDrop,
})
</script>

<style scoped>
.v2-sh-review__bar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
}
.v2-sh-review__title {
  font-weight: 600;
}
.v2-sh-review__note {
  margin-bottom: 16px;
}
.v2-sh-review__order-list {
  max-height: 55vh;
  overflow-y: auto;
  margin-top: 12px;
}
.v2-sh-review__order-row {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 6px 4px;
  border-bottom: 1px solid var(--el-border-color-lighter);
  cursor: grab;
}
.v2-sh-review__order-index {
  width: 28px;
  text-align: center;
  color: var(--el-text-color-secondary);
  flex-shrink: 0;
}
.v2-sh-review__order-title {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.v2-sh-review__order-price {
  flex-shrink: 0;
  color: var(--el-text-color-secondary);
  font-variant-numeric: tabular-nums;
}
.v2-sh-review__order-actions {
  flex-shrink: 0;
  display: inline-flex;
  gap: 4px;
}
.v2-sh-review__phase {
  padding: 48px 0;
  text-align: center;
}
.v2-sh-review__phase--error {
  color: var(--feige-danger-text);
}
.v2-sh-review__item {
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.v2-sh-review__thumb {
  width: 64px;
  height: 64px;
  border-radius: 6px;
  border: 1px solid var(--feige-border-color);
}
.v2-sh-review__thumb--none {
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-sh-review__item-title {
  font-weight: 600;
}
.v2-sh-review__item-meta {
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-sh-review__anon-avatar {
  width: 16px;
  height: 16px;
  border-radius: 50%;
  vertical-align: -3px;
  margin-right: 4px;
}
.v2-sh-review__done {
  color: var(--feige-text-secondary);
  font-size: 12px;
}
/* 210px 单行：详情 + 通过/驳回（或下架）刚好一排，不再用 330px 盖住发布时间。 */
.v2-sh-review__table :deep(.v2-sh-review__actions-col .cell) {
  white-space: nowrap;
  padding: 6px 8px;
}
.v2-sh-review__table :deep(.v2-sh-review__actions-col .cell .el-button) {
  margin: 0 0 0 6px;
  padding: 5px 9px;
}
.v2-sh-review__table :deep(.v2-sh-review__actions-col .cell .el-button:first-child) {
  margin-left: 0;
}
.v2-sh-review__more {
  margin-top: 12px;
  text-align: center;
}
.v2-sh-review__section {
  margin: 20px 0 8px;
  font-weight: 600;
  font-size: 14px;
}
.v2-sh-review__appeal-evidence { display: flex; flex-wrap: wrap; gap: 10px; }
.v2-sh-review__appeal-evidence img { width: 120px; height: 120px; border-radius: 6px; object-fit: cover; }
.v2-sh-review__appeal-actions { display: flex; gap: 10px; margin-top: 14px; }
.v2-sh-review__desc {
  margin: 0;
  white-space: pre-wrap;
  color: var(--feige-text-secondary);
  font-size: 13px;
  line-height: 1.6;
}
.v2-sh-review__disclosure {
  display: grid;
  grid-template-columns: minmax(6rem, 1fr) 2fr;
  gap: 0.5rem 1rem;
  overflow-wrap: anywhere;
}
.v2-sh-review__disclosure dd {
  margin: 0;
}

.v2-sh-review__photo-matches {
  margin: 0;
  padding-inline-start: 24px;
  color: var(--el-text-color-secondary);
}
.v2-sh-review__gallery {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.v2-sh-review__gallery-img {
  width: 96px;
  height: 96px;
  border-radius: 6px;
  border: 1px solid var(--feige-border-color);
}
.v2-sh-review__gallery-error {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 100%;
  height: 100%;
  padding: 8px;
  text-align: center;
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-sh-review__comment-author {
  margin-right: 6px;
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: 12px;
  color: var(--feige-text-secondary);
  word-break: break-all;
}
.v2-sh-review__comment-body {
  white-space: pre-wrap;
  word-break: break-word;
}
</style>
