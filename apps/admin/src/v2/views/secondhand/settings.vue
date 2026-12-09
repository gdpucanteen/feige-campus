<template>
  <div class="v2-sh-settings">
    <el-card>
      <template #header>
        <div class="v2-sh-settings__bar">
          <span class="v2-sh-settings__title">{{ t('admin.v2.secondhandSettings.title') }}</span>
          <div>
            <el-tag class="v2-sh-settings__version">{{ t('admin.v2.secondhandSettings.currentVersion', { version }) }}</el-tag>
            <el-button :disabled="busy || reloading" @click="reload">{{ t('admin.v2.common.refresh') }}</el-button>
          </div>
        </div>
      </template>

      <el-alert
        class="v2-sh-settings__note"
        type="info"
        :closable="false"
        :title="t('admin.v2.secondhandSettings.note')"
      />

      <div v-if="phase === 'loading'" class="v2-sh-settings__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="phase === 'error'" class="v2-sh-settings__phase v2-sh-settings__phase--error">
        <p>{{ errorText }}</p>
        <el-button @click="reload">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <template v-else>
        <CampusDirectorySettings @change="campusOptions = $event" />
        <h4>{{ t('admin.v2.secondhandSettings.quotaTitle') }}</h4>
        <el-form label-width="208px">
          <el-form-item :label="t('admin.v2.secondhandSettings.labelFreeQuota')">
            <el-input-number v-model="form.freeListingQuota" :min="0" :max="999" />
            <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhandSettings.hintFreeQuota') }}</span>
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.labelFreeUnlimited')">
            <el-switch v-model="form.freeUnlimited" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.labelMembershipTrigger')">
            <el-switch v-model="form.membershipTriggerEnabled" />
            <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhandSettings.hintMembershipTrigger') }}</span>
          </el-form-item>
        </el-form>

        <h4>{{ t('admin.v2.secondhandSettings.membershipTitle') }}</h4>
        <el-table :data="form.plans" size="small">
          <el-table-column :label="t('admin.v2.secondhandSettings.colPlan')" width="140">
            <template #default="{ row }">
              <el-select v-model="row.planCode" size="small" style="width: 110px">
                <el-option v-for="code in PLAN_CODES" :key="code" :value="code" :label="t(PLAN_LABELS[code])" />
              </el-select>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandSettings.enabled')" width="80">
            <template #default="{ row }">
              <el-switch v-model="row.enabled" />
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandSettings.colPriceMinor')" width="160" align="right">
            <template #default="{ row }">
              <el-input-number v-model="row.priceAmountMinor" :min="1" :max="9999999" size="small" />
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandSettings.colBonusQuota')" width="150">
            <template #default="{ row }">
              <el-input-number v-model="row.bonusQuota" :min="0" :max="999" size="small" />
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandSettings.colDurationDays')" width="150" align="right">
            <template #default="{ row }">
              <el-input-number v-model="row.durationDays" :min="1" :max="3650" size="small" />
            </template>
          </el-table-column>
          <el-table-column fixed="right" :label="t('admin.v2.common.colActions')" width="90">
            <template #default="{ $index }">
              <el-button size="small" text type="danger" @click="removePlan($index)">{{ t('admin.v2.secondhandSettings.deleteBtn') }}</el-button>
            </template>
          </el-table-column>
        </el-table>
        <el-button class="v2-sh-settings__add" size="small" :disabled="form.plans.length >= 4" @click="addPlan">
          {{ t('admin.v2.secondhandSettings.addPlan') }}
        </el-button>

        <h4>{{ t('admin.v2.secondhandSettings.feeTitle') }}</h4>
        <el-alert class="v2-sh-settings__note" type="info" :closable="false"
                  :title="t('admin.v2.secondhandSettings.feeNote')" />
        <el-form label-width="208px">
          <el-form-item :label="t('admin.v2.secondhandSettings.labelBuyerServiceFee')">
            <el-input-number v-model="form.feePolicy.buyerServiceFeeBps" :min="0" :max="10000" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.labelSellerCommission')">
            <el-input-number v-model="form.feePolicy.sellerCommissionBps" :min="0" :max="10000" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.labelMemberServiceFeeDiscount')">
            <el-input-number v-model="form.feePolicy.memberServiceFeeDiscountBps" :min="0" :max="10000" />
            <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhandSettings.hintMemberServiceFee') }}</span>
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.labelMemberCommissionDiscount')">
            <el-input-number v-model="form.feePolicy.memberCommissionDiscountBps" :min="0" :max="10000" />
            <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhandSettings.hintMemberCommission') }}</span>
          </el-form-item>
        </el-form>
        <h5>{{ t('admin.v2.secondhandSettings.channelFeeRulesTitle') }}</h5>
        <el-alert class="v2-sh-settings__note" type="warning" :closable="false"
                  :title="t('admin.v2.secondhandSettings.channelFeeRulesNote')" />
        <el-table :data="form.feePolicy.channelFeeRules" size="small" row-key="channel">
          <el-table-column :label="t('admin.v2.secondhandSettings.channelFeeChannel')" width="150">
            <template #default="{ row, $index }">
              <el-select v-model="row.channel" size="small" style="width: 120px">
                <el-option v-for="channel in CHANNELS" :key="channel" :value="channel"
                           :label="t(`admin.v2.secondhandSettings.channel${channel}`)"
                           :disabled="channelTaken(channel, $index)" />
              </el-select>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandSettings.enabled')" width="90">
            <template #default="{ row }"><el-switch v-model="row.enabled" /></template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandSettings.channelRateBps')" width="150">
            <template #default="{ row }"><el-input-number v-model="row.rateBps" :min="0" :max="10000" size="small" /></template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandSettings.channelFixedCostMinor')" width="175">
            <template #default="{ row }"><el-input-number v-model="row.fixedCostMinor" :min="0" :max="1000000" size="small" /></template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandSettings.channelFeeBasis')" width="190">
            <template #default="{ row }">
              <el-select v-model="row.feeBasis" size="small" style="width: 165px">
                <el-option value="PRE_CHANNEL_CHARGE" :label="t('admin.v2.secondhandSettings.feeBasisPreChannel')" />
                <el-option value="FINAL_BUYER_CHARGE" :label="t('admin.v2.secondhandSettings.feeBasisFinalBuyer')" />
              </el-select>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandSettings.channelBuyerShareBps')" width="160">
            <template #default="{ row }"><el-input-number v-model="row.buyerShareBps" :min="0" :max="10000" size="small" /></template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandSettings.channelSellerShareBps')" width="160">
            <template #default="{ row }"><el-input-number v-model="row.sellerShareBps" :min="0" :max="10000" size="small" /></template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandSettings.channelPlatformShareBps')" width="160">
            <template #default="{ row }"><el-input-number v-model="row.platformShareBps" :min="0" :max="10000" size="small" /></template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandSettings.minimumPlatformMarginMinor')" width="190">
            <template #default="{ row }"><el-input-number v-model="row.minimumPlatformMarginMinor" :min="0" :max="100000000" size="small" /></template>
          </el-table-column>
          <el-table-column fixed="right" :label="t('admin.v2.common.colActions')" width="90">
            <template #default="{ $index }">
              <el-button size="small" text type="danger" @click="form.feePolicy.channelFeeRules.splice($index, 1)">
                {{ t('admin.v2.secondhandSettings.deleteBtn') }}
              </el-button>
            </template>
          </el-table-column>
        </el-table>
        <el-button class="v2-sh-settings__add" size="small"
                   :disabled="form.feePolicy.channelFeeRules.length >= CHANNELS.length" @click="addChannelFeeRule">
          {{ t('admin.v2.secondhandSettings.addChannelFeeRule') }}
        </el-button>

        <h5>{{ t('admin.v2.secondhandSettings.channelFeePreviewTitle') }}</h5>
        <p class="v2-sh-settings__hint">{{ t('admin.v2.secondhandSettings.channelFeePreviewNote') }}</p>
        <el-form label-width="208px">
          <el-form-item :label="t('admin.v2.secondhandSettings.channelFeeChannel')">
            <el-select v-model="feePreviewInputs.channel" style="width: 180px">
              <el-option v-for="rule in form.feePolicy.channelFeeRules" :key="rule.channel" :value="rule.channel"
                         :label="t(`admin.v2.secondhandSettings.channel${rule.channel}`)" />
            </el-select>
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.channelFeePreviewItem')">
            <el-input-number v-model="feePreviewInputs.itemAmountMinor" :min="1" :max="MAX_PREVIEW_MINOR" :precision="0" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.channelFeePreviewErrand')">
            <el-input-number v-model="feePreviewInputs.errandFeeMinor" :min="0" :max="MAX_PREVIEW_MINOR" :precision="0" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.channelFeePreviewMember')">
            <el-switch v-model="feePreviewInputs.member" />
          </el-form-item>
          <el-form-item v-if="selectedChannelRule" data-test="channel-fee-share-presets"
                        :label="t('admin.v2.secondhandSettings.channelFeeSharePreset')">
            <el-button @click="setChannelFeeShare('buyer')">{{ t('admin.v2.secondhandSettings.channelFeeBuyerPays') }}</el-button>
            <el-button @click="setChannelFeeShare('seller')">{{ t('admin.v2.secondhandSettings.channelFeeSellerPays') }}</el-button>
            <el-button @click="setChannelFeeShare('platform')">{{ t('admin.v2.secondhandSettings.channelFeePlatformPays') }}</el-button>
          </el-form-item>
          <el-form-item>
            <el-button :loading="feePreviewBusy" :disabled="busy || reloading || !channelFeePreviewRequest"
                       @click="previewChannelFee">
              {{ t('admin.v2.secondhandSettings.channelFeePreviewTitle') }}
            </el-button>
          </el-form-item>
        </el-form>
        <el-alert v-if="feePreviewError" class="v2-sh-settings__note" type="error" :closable="false"
                  :title="feePreviewError" />
        <el-descriptions v-if="feePreview" data-test="channel-fee-preview-result" :column="2" border>
          <el-descriptions-item v-for="entry in feePreviewRows" :key="entry.label" :label="entry.label">
            {{ formatMoneyMinor(entry.amount, feePreview.currency) }}
          </el-descriptions-item>
        </el-descriptions>

        <h4>{{ t('admin.v2.secondhandSettings.graduationTitle') }}</h4>
        <el-form label-width="208px">
          <el-form-item :label="t('admin.v2.secondhandSettings.enabled')">
            <el-switch v-model="form.graduationEnabled" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.labelStartsAt')">
            <el-date-picker v-model="form.graduationStartsAt" type="datetime" value-format="YYYY-MM-DDTHH:mm:ssZ" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.labelEndsAt')">
            <el-date-picker v-model="form.graduationEndsAt" type="datetime" value-format="YYYY-MM-DDTHH:mm:ssZ" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.labelGraduationQuota')">
            <el-input-number v-model="form.graduationQuota" :min="0" :max="999" />
            <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhandSettings.hintGraduationQuota') }}</span>
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.labelGraduationUnlimited')">
            <el-switch v-model="form.graduationUnlimited" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.labelGraduationTitle')">
            <el-input v-model="form.graduationTitle" maxlength="64" style="width: 320px" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.labelGraduationAnnouncement')">
            <el-input v-model="form.graduationAnnouncement" type="textarea" maxlength="500" :rows="3" style="width: 480px" />
          </el-form-item>
        </el-form>

        <el-alert class="v2-sh-settings__note" type="info" :closable="false"
                  :title="t('admin.v2.secondhandCampaigns.platformRevenueAvailableMinor', {
                    amount: confirmedPlatformRevenueAvailableMinor,
                  })" />
        <CampusCampaignSettings v-model="form.campaigns" :categories="saleCategories" :campuses="campusOptions" :disabled="busy"
                                :budget-summaries="campaignSubsidyBudgets" :fee-policy="form.feePolicy" />

        <h4>{{ t('admin.v2.secondhandSettings.reviewTitle') }}</h4>
        <el-form label-width="208px">
          <el-form-item :label="t('admin.v2.secondhandSettings.labelReviewEnabled')">
            <el-switch v-model="form.reviewEnabled" />
            <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhandSettings.hintReviewEnabled') }}</span>
          </el-form-item>
        </el-form>

        <h4>{{ t('admin.v2.secondhandSettings.lowPriceReviewTitle') }}</h4>
        <el-alert class="v2-sh-settings__note" type="info" :closable="false"
                  :title="t('admin.v2.secondhandSettings.lowPriceReviewHint')" />
        <el-form label-width="208px" data-test="low-price-review-settings">
          <el-form-item :label="t('admin.v2.secondhandSettings.lowPriceReviewCategory')">
            <el-select :model-value="''" class="v2-sh-settings__sale-select" filterable :loading="saleCategoriesLoading"
                       :disabled="unusedLowPriceCategories.length === 0 || form.lowPriceReview.categoryOverrides.length >= 50"
                       :placeholder="t('admin.v2.secondhandSettings.saleCategoryAdd')" @change="addLowPriceCategory">
              <el-option v-for="category in unusedLowPriceCategories" :key="category.code"
                         :value="category.code" :label="category.name" />
            </el-select>
          </el-form-item>
          <fieldset v-for="(entry, index) in lowPriceReviewRows" :key="entry.categoryCode"
                    class="v2-sh-settings__sale-category">
            <legend>{{ entry.categoryCode
              ? saleCategories.find((row) => row.code === entry.categoryCode)?.name ?? entry.categoryCode
              : t('admin.v2.secondhandSettings.lowPriceReviewDefaults') }}</legend>
            <el-form-item :label="t('admin.v2.secondhandSettings.lowPriceReviewEnabled')">
              <el-switch v-model="entry.rule.lowPriceEnabled" />
              <el-button v-if="entry.categoryCode" text type="danger"
                         @click="form.lowPriceReview.categoryOverrides.splice(index - 1, 1)">
                {{ t('admin.v2.secondhandSettings.saleCategoryRemove') }}
              </el-button>
            </el-form-item>
            <el-form-item :label="t('admin.v2.secondhandSettings.lowPriceThreshold')">
              <el-input-number v-model="entry.rule.thresholdMinor" :min="1" :max="100000000" :precision="0" />
            </el-form-item>
            <el-form-item :label="t('admin.v2.secondhandSettings.fullSetPhrases')">
              <el-input :model-value="entry.rule.fullSetPhrases.join('，')" maxlength="220"
                        :placeholder="t('admin.v2.secondhandSettings.fullSetPhrasesHint')"
                        @update:model-value="updateFullSetPhrases(entry.rule, $event)" />
            </el-form-item>
          </fieldset>
        </el-form>

        <h4>{{ t('admin.v2.secondhandSettings.photoReviewTitle') }}</h4>
        <el-form label-width="208px" data-test="photo-review-settings">
          <el-form-item :label="t('admin.v2.secondhandSettings.photoReviewCategory')">
            <el-select :model-value="''" class="v2-sh-settings__sale-select" filterable :loading="saleCategoriesLoading"
                       :disabled="unusedPhotoReviewCategories.length === 0 || form.photoReview.categoryOverrides.length >= 50"
                       :placeholder="t('admin.v2.secondhandSettings.saleCategoryAdd')" @change="addPhotoReviewCategory">
              <el-option v-for="category in unusedPhotoReviewCategories" :key="category.code"
                         :value="category.code" :label="category.name" />
            </el-select>
            <el-button v-if="saleCategoriesFailed" text @click="loadSaleCategories(reloadGeneration)">
              {{ t('admin.v2.secondhandSettings.saleCategoryRetry') }}
            </el-button>
          </el-form-item>
          <fieldset v-for="(entry, index) in photoReviewRows" :key="entry.categoryCode"
                    class="v2-sh-settings__sale-category">
            <legend>{{ entry.categoryCode
              ? saleCategories.find((row) => row.code === entry.categoryCode)?.name ?? entry.categoryCode
              : t('admin.v2.secondhandSettings.photoReviewDefaults') }}</legend>
            <el-form-item :label="t('admin.v2.secondhandSettings.photoReviewEnabled')">
              <el-switch v-model="entry.rule.enabled" />
              <el-button v-if="entry.categoryCode" text type="danger"
                         @click="form.photoReview.categoryOverrides.splice(index - 1, 1)">
                {{ t('admin.v2.secondhandSettings.saleCategoryRemove') }}
              </el-button>
            </el-form-item>
            <el-form-item :label="t('admin.v2.secondhandSettings.photoReviewWindow')">
              <el-input-number v-model="entry.rule.windowHours" :min="1" :max="168" :precision="0" />
            </el-form-item>
            <el-form-item :label="t('admin.v2.secondhandSettings.photoReviewSample')">
              <el-input-number v-model="entry.rule.sampleLimit" :min="1" :max="100" :precision="0" />
            </el-form-item>
            <el-form-item :label="t('admin.v2.secondhandSettings.photoReviewMinMatches')">
              <el-input-number v-model="entry.rule.minimumMatches" :min="1" :max="entry.rule.sampleLimit" :precision="0" />
            </el-form-item>
            <el-form-item :label="t('admin.v2.secondhandSettings.photoReviewBundleExclusions')">
              <el-select v-model="entry.rule.bundleExclusionPhrases" multiple filterable allow-create
                         default-first-option :multiple-limit="10" />
            </el-form-item>
          </fieldset>
        </el-form>

        <h4>{{ t('admin.v2.secondhandSettings.operationalTitle') }}</h4>
        <el-alert class="v2-sh-settings__note" type="info" :closable="false"
                  :title="t('admin.v2.secondhandSettings.operationalNote')" />
        <el-form label-width="208px">
          <h5>{{ t('admin.v2.secondhandSettings.sellerCountTitle') }}</h5>
          <el-alert class="v2-sh-settings__note" type="info" :closable="false"
                    :title="t('admin.v2.secondhandSettings.sellerCountNote')" />
          <el-form-item :label="t('admin.v2.secondhandSettings.includeFullyRefunded')">
            <el-switch v-model="form.operational.sellerCountPolicy.includeFullyRefunded" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.includePartiallyRefunded')">
            <el-switch v-model="form.operational.sellerCountPolicy.includePartiallyRefunded" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.includeFreeGifts')">
            <el-switch v-model="form.operational.sellerCountPolicy.includeFreeGifts" />
          </el-form-item>
          <el-form-item>
            <div class="v2-sh-settings__seller-preview">
              <el-button data-test="seller-count-preview" :loading="sellerCountPreviewBusy"
                         :disabled="busy || reloading" @click="previewSellerCount">
                {{ t('admin.v2.secondhandSettings.previewSellerCount') }}
              </el-button>
              <span v-if="visibleSellerCountPreview" data-test="seller-count-preview-result"
                    class="v2-sh-settings__hint">
                {{ t('admin.v2.secondhandSettings.sellerCountPreviewResult', visibleSellerCountPreview) }}
              </span>
            </div>
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.labelWantEnabled')">
            <el-switch v-model="form.operational.wantControls.enabled" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.labelWantUnlimited')">
            <el-switch v-model="form.operational.wantControls.unlimited" />
            <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhandSettings.hintWantUnlimited') }}</span>
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.labelWantDailyLimit')">
            <el-input-number v-model="form.operational.wantControls.dailyLimit" :min="1" :max="1000"
                             :disabled="form.operational.wantControls.unlimited" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.labelWantCooldown')">
            <el-input-number v-model="form.operational.wantControls.cooldownSeconds" :min="0" :max="86400" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.labelReviewSla')">
            <el-input-number v-model="form.operational.reviewSla.reviewSlaHours" :min="1" :max="720" clearable />
            <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhandSettings.hintReviewSla') }}</span>
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.labelPriceMin')">
            <el-input-number v-model="form.operational.publishBounds.priceMinAmountMinor" :min="0" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.supportResponseHours')">
            <el-input-number v-model="form.operational.supportResponseHours" :min="1" :max="720" :precision="0" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.supportResolutionHours')">
            <el-input-number v-model="form.operational.supportResolutionHours" :min="1" :max="1440" :precision="0" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.labelPriceMax')">
            <el-input-number v-model="form.operational.publishBounds.priceMaxAmountMinor" :min="0" clearable />
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.labelMaxMedia')">
            <el-input-number v-model="form.operational.publishBounds.maxMedia" :min="1" :max="9" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.labelMaxWeight')">
            <el-input-number v-model="form.operational.publishBounds.maxWeightGrams" :min="1" :max="1000000" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.labelMaxComment')">
            <el-input-number v-model="form.operational.publishBounds.maxCommentCodePoints" :min="1" :max="500" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.labelMaxRating')">
            <el-input-number v-model="form.operational.publishBounds.maxRatingChars" :min="1" :max="500" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.labelMaxOffer')">
            <el-input-number v-model="form.operational.publishBounds.maxOfferMessageChars" :min="1" :max="200" />
          </el-form-item>
        </el-form>

        <h4>{{ t('admin.v2.secondhandSettings.buyerReservationLimitTitle') }}</h4>
        <el-form label-width="208px" data-test="buyer-reservation-limit">
          <el-form-item :label="t('admin.v2.secondhandSettings.buyerReservationLimit')">
            <el-input-number v-model="form.operational.buyerReservationLimit" :min="0" :max="1000"
                             :precision="0" />
            <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhandSettings.buyerReservationLimitHint') }}</span>
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.buyerCancellationCooldown')">
            <el-input-number v-model="form.operational.buyerCancellationCooldownMinutes"
                             :min="0" :max="1440" :precision="0" />
            <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhandSettings.buyerCancellationCooldownHint') }}</span>
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.exclusiveOffersEnabled')">
            <el-switch v-model="form.operational.exclusiveOffersEnabled" data-test="exclusive-offers-enabled" />
            <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhandSettings.exclusiveOffersHint') }}</span>
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.restockNoticeEnabled')">
            <el-switch v-model="form.operational.restockNoticeEnabled" />
          </el-form-item>
          <el-form-item data-test="price-drop-notice-enabled"
                        :label="t('admin.v2.secondhandSettings.priceDropNoticeEnabled')">
            <el-switch v-model="form.operational.priceDropNoticeEnabled" />
            <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhandSettings.priceDropNoticeHint') }}</span>
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.marketingQuietHours')" data-test="marketing-quiet-hours">
            <el-switch v-model="form.operational.marketingQuietHours.enabled" />
            <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhandSettings.marketingQuietHoursHint') }}</span>
          </el-form-item>
          <template v-if="form.operational.marketingQuietHours.enabled">
            <el-form-item :label="t('admin.v2.secondhandSettings.marketingQuietHoursStart')">
              <el-time-picker v-model="form.operational.marketingQuietHours.startsAt" format="HH:mm"
                              value-format="HH:mm" :clearable="false" />
            </el-form-item>
            <el-form-item :label="t('admin.v2.secondhandSettings.marketingQuietHoursEnd')">
              <el-time-picker v-model="form.operational.marketingQuietHours.endsAt" format="HH:mm"
                              value-format="HH:mm" :clearable="false" />
            </el-form-item>
          </template>
        </el-form>
        <h4>{{ t('admin.v2.secondhandSettings.freeGiftPolicyTitle') }}</h4>
        <el-form label-width="208px" data-test="free-gift-policy-settings">
          <el-form-item :label="t('admin.v2.secondhandSettings.freeGiftPolicyEnabled')">
            <el-switch v-model="form.operational.freeGiftPolicy.enabled" />
            <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhandSettings.freeGiftPolicyHint') }}</span>
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.freeGiftPolicyDisabledCategories')">
            <el-select v-model="form.operational.freeGiftPolicy.disabledCategories"
                       multiple filterable clearable :multiple-limit="50" :loading="saleCategoriesLoading"
                       class="v2-sh-settings__sale-select">
              <el-option v-for="category in saleCategories" :key="category.code"
                         :value="category.code" :label="category.name" />
            </el-select>
          </el-form-item>
        </el-form>
        <section data-test="handoff-policy-settings">
          <h4>{{ t('admin.v2.secondhandSettings.handoffTitle') }}</h4>
          <el-form label-width="208px">
            <el-form-item :label="t('admin.v2.secondhandSettings.handoffEnabled')">
              <el-switch v-model="form.handoffPolicy.enabled" data-test="handoff-enabled" />
            </el-form-item>
            <el-form-item :label="t('admin.v2.secondhandSettings.handoffCategories')">
              <el-select v-model="form.handoffPolicy.categoryCodes" multiple filterable clearable
                         :multiple-limit="50" :loading="saleCategoriesLoading" class="v2-sh-settings__sale-select">
                <el-option v-for="category in saleCategories" :key="category.code"
                           :value="category.code" :label="category.name" />
              </el-select>
              <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhandSettings.handoffHint') }}</span>
            </el-form-item>
          </el-form>
          <MeetingPlaceSettings :campuses="campusOptions" />
        </section>
        <section data-test="home-display-settings">
          <h4>{{ t('admin.v2.secondhandSettings.homeDisplayTitle') }}</h4>
          <el-form label-width="208px">
            <el-form-item :label="t('admin.v2.secondhandSettings.homeFeaturedCount')">
              <el-input-number v-model="form.operational.homeDisplay.featuredCount" :min="0" :max="20" :precision="0" />
              <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhandSettings.homeFeaturedHint') }}</span>
            </el-form-item>
            <el-form-item :label="t('admin.v2.secondhandSettings.homeSellerWindow')">
              <el-input-number v-model="form.operational.homeDisplay.sellerWindow" :min="1" :max="50" :precision="0" />
            </el-form-item>
            <el-form-item :label="t('admin.v2.secondhandSettings.homeSellerCap')">
              <el-input-number v-model="form.operational.homeDisplay.sellerCap" :min="0"
                               :max="form.operational.homeDisplay.sellerWindow" :precision="0" />
              <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhandSettings.homeSellerCapHint') }}</span>
            </el-form-item>
            <el-form-item :label="t('admin.v2.secondhandSettings.homeFillFeatured')">
              <el-switch v-model="form.operational.homeDisplay.fillFeatured" />
            </el-form-item>
          </el-form>
        </section>
        <section data-test="search-alias-settings">
          <h4>{{ t('admin.v2.secondhandSettings.searchAliasesTitle') }}</h4>
          <el-form label-width="208px">
            <el-form-item :label="t('admin.v2.secondhandSettings.searchAliasesEnabled')">
              <el-switch v-model="form.operational.searchAliases.enabled" data-test="search-alias-enabled" />
              <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhandSettings.searchAliasesHint') }}</span>
            </el-form-item>
          </el-form>
          <el-table v-if="form.operational.searchAliases.rules.length" :data="form.operational.searchAliases.rules"
                    size="small">
            <el-table-column :label="t('admin.v2.secondhandSettings.searchAliasTerm')" min-width="140">
              <template #default="{ row }"><el-input v-model="row.alias" maxlength="64" /></template>
            </el-table-column>
            <el-table-column :label="t('admin.v2.secondhandSettings.searchAliasKind')" min-width="130">
              <template #default="{ row }">
                <el-select v-model="row.kind" @change="row.value = ''">
                  <el-option value="TITLE" :label="t('admin.v2.secondhandSettings.searchAliasTitleKind')" />
                  <el-option value="CATEGORY" :label="t('admin.v2.secondhandSettings.searchAliasCategoryKind')" />
                </el-select>
              </template>
            </el-table-column>
            <el-table-column :label="t('admin.v2.secondhandSettings.searchAliasValue')" min-width="170">
              <template #default="{ row }">
                <el-input v-if="row.kind === 'TITLE'" v-model="row.value" maxlength="64" />
                <el-select v-else v-model="row.value" filterable :loading="saleCategoriesLoading">
                  <el-option v-for="category in saleCategories" :key="category.code" :value="category.code"
                             :label="category.name" :disabled="!category.enabled" />
                </el-select>
              </template>
            </el-table-column>
            <el-table-column :label="t('admin.v2.secondhandSettings.searchAliasExpiresAt')" min-width="238">
              <template #default="{ row }">
                <el-date-picker v-model="row.expiresAt" type="datetime" value-format="YYYY-MM-DDTHH:mm:ssZ"
                                :placeholder="t('admin.v2.secondhandSettings.searchAliasNoExpiry')" />
              </template>
            </el-table-column>
            <el-table-column width="85">
              <template #default="{ $index }">
                <el-button text type="danger" @click="form.operational.searchAliases.rules.splice($index, 1)">
                  {{ t('admin.v2.secondhandSettings.deleteBtn') }}
                </el-button>
              </template>
            </el-table-column>
          </el-table>
          <el-button size="small" data-test="search-alias-add"
                     :disabled="form.operational.searchAliases.rules.length >= MAX_SEARCH_ALIASES"
                     @click="form.operational.searchAliases.rules.push({ alias: '', kind: 'TITLE', value: '', expiresAt: null })">
            {{ t('admin.v2.secondhandSettings.searchAliasAdd') }}
          </el-button>
        </section>
        <h4>{{ t('admin.v2.secondhandSettings.saleReminderTitle') }}</h4>
        <el-form label-width="208px" data-test="sale-reminder-settings">
          <el-form-item :label="t('admin.v2.secondhandSettings.saleReminderEnabled')">
            <el-switch v-model="form.operational.saleReminder.enabled" />
            <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhandSettings.saleReminderHint') }}</span>
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.saleReminderFirst')">
            <el-input-number v-model="form.operational.saleReminder.firstAfterDays" :min="1" :max="90"
                             :disabled="!form.operational.saleReminder.enabled" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.saleReminderRepeat')">
            <el-input-number v-model="form.operational.saleReminder.repeatEveryDays" :min="1" :max="30"
                             :disabled="!form.operational.saleReminder.enabled" />
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.saleReminderCount')">
            <el-input-number v-model="form.operational.saleReminder.maxReminders" :min="1" :max="10"
                             :disabled="!form.operational.saleReminder.enabled" />
          </el-form-item>
        </el-form>

        <el-form data-test="sale-expiry-settings" label-width="208px">
          <el-form-item :label="t('admin.v2.secondhandSettings.saleExpiryAction')">
            <el-select v-model="form.operational.saleReminder.expiryAction" class="v2-sh-settings__sale-select">
              <el-option value="REMIND_ONLY" :label="t('admin.v2.secondhandSettings.saleExpiryRemindOnly')" />
              <el-option value="HIDE" :label="t('admin.v2.secondhandSettings.saleExpiryHide')" />
            </el-select>
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.saleExpiryGrace')">
            <el-input-number v-model="form.operational.saleReminder.graceDays" :min="1" :max="30"
                             :disabled="form.operational.saleReminder.expiryAction === 'REMIND_ONLY'" />
            <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhandSettings.saleExpiryHint') }}</span>
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.saleCategoryOverrides')">
            <el-select :model-value="''" class="v2-sh-settings__sale-select" filterable :loading="saleCategoriesLoading"
                       :placeholder="t('admin.v2.secondhandSettings.saleCategoryAdd')" @change="addSaleCategory">
              <el-option v-for="category in unusedSaleCategories" :key="category.code"
                         :value="category.code" :label="category.name" />
            </el-select>
            <el-button v-if="saleCategoriesFailed" text @click="loadSaleCategories(reloadGeneration)">
              {{ t('admin.v2.secondhandSettings.saleCategoryRetry') }}
            </el-button>
          </el-form-item>
          <fieldset v-for="(entry, index) in form.operational.saleReminder.categories" :key="entry.category"
                    class="v2-sh-settings__sale-category">
            <legend>{{ saleCategories.find((row) => row.code === entry.category)?.name ?? entry.category }}</legend>
            <el-form-item :label="t('admin.v2.secondhandSettings.saleReminderEnabled')">
              <el-switch v-model="entry.rule.enabled" />
              <el-button text type="danger" @click="form.operational.saleReminder.categories.splice(index, 1)">
                {{ t('admin.v2.secondhandSettings.saleCategoryRemove') }}
              </el-button>
            </el-form-item>
            <el-form-item v-for="field in reminderFields" :key="field.key" :label="t(field.label)">
              <el-input-number v-model="entry.rule[field.key]" :min="1" :max="field.max" :disabled="!entry.rule.enabled" />
            </el-form-item>
            <el-form-item :label="t('admin.v2.secondhandSettings.saleExpiryAction')">
              <el-select v-model="entry.rule.expiryAction" class="v2-sh-settings__sale-select" :disabled="!entry.rule.enabled">
                <el-option value="REMIND_ONLY" :label="t('admin.v2.secondhandSettings.saleExpiryRemindOnly')" />
                <el-option value="HIDE" :label="t('admin.v2.secondhandSettings.saleExpiryHide')" />
              </el-select>
            </el-form-item>
          </fieldset>
        </el-form>

        <h4>{{ t('admin.v2.secondhandSettings.expiryTitle') }}</h4>
        <el-form label-width="208px">
          <el-form-item :label="t('admin.v2.secondhandSettings.labelOverQuotaStrategy')">
            <el-select v-model="form.overQuotaStrategy" style="width: 260px">
              <el-option value="KEEP_ALL" :label="t('admin.v2.secondhandSettings.strategyKeepAll')" />
              <el-option value="DELIST_OLDEST" :label="t('admin.v2.secondhandSettings.strategyDelistOldest')" />
            </el-select>
            <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhandSettings.hintOverQuotaStrategy') }}</span>
          </el-form-item>
          <el-form-item :label="t('admin.v2.secondhandSettings.labelKeepRecentN')">
            <!-- KEEP_ALL 忽略 keepRecentN（契约语义）：策略未启用时禁用输入并说明，避免管理员
                 误以为改它有生效——此前该值在 KEEP_ALL 下可随意编辑，保存后无人消费。 -->
            <el-input-number v-model="form.keepRecentN" :min="0" :max="99"
                             :disabled="form.overQuotaStrategy === 'KEEP_ALL'" />
            <span class="v2-sh-settings__hint">
              {{ form.overQuotaStrategy === 'KEEP_ALL'
                ? t('admin.v2.secondhandSettings.hintKeepRecentNDisabled')
                : t('admin.v2.secondhandSettings.hintKeepRecentN') }}
            </span>
          </el-form-item>
        </el-form>

        <h4>{{ t('admin.v2.secondhandSettings.templateTitle') }}</h4>
        <el-alert class="v2-sh-settings__note" type="info" :closable="false"
                  :title="t('admin.v2.secondhandSettings.templateNote')" />
        <div class="v2-sh-settings__hint v2-sh-settings__template-hint">
          {{ t('admin.v2.secondhandSettings.templateKeyHint') }}
        </div>
        <el-table :data="form.templates" size="small">
          <el-table-column :label="t('admin.v2.secondhandSettings.colTemplateKey')" min-width="240">
            <template #default="{ row, $index }">
              <el-select v-model="row.templateKey" size="small" filterable style="width: 100%"
                         :placeholder="t('admin.v2.secondhandSettings.colTemplateKey')">
                <el-option
                  v-for="key in TEMPLATE_KEYS"
                  :key="key"
                  :value="key"
                  :label="`${t(TEMPLATE_LABELS[key])}（${key}）`"
                  :disabled="templateKeyTaken(key, $index)"
                />
              </el-select>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandSettings.colOverrideTitle')" min-width="220">
            <template #default="{ row }">
              <el-input v-model="row.title" size="small" maxlength="120" />
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.secondhandSettings.colOverrideBody')" min-width="260">
            <template #default="{ row }">
              <el-input v-model="row.body" size="small" maxlength="300" />
            </template>
          </el-table-column>
          <el-table-column fixed="right" :label="t('admin.v2.common.colActions')" width="90">
            <template #default="{ $index }">
              <el-button size="small" text type="danger" @click="form.templates.splice($index, 1)">{{ t('admin.v2.secondhandSettings.deleteBtn') }}</el-button>
            </template>
          </el-table-column>
        </el-table>
        <el-button class="v2-sh-settings__add" size="small" :disabled="form.templates.length >= 8"
                   @click="addTemplate">
          {{ t('admin.v2.secondhandSettings.addTemplate') }}
        </el-button>

        <h4>{{ t('admin.v2.secondhandSettings.imTitle') }}</h4>
        <div class="v2-sh-settings__im-policy" :aria-label="t('admin.v2.secondhandSettings.imPolicyAria')">
          <el-form label-width="208px">
            <el-form-item :label="t('admin.v2.secondhandSettings.imRetentionLabel')">
              <el-input-number v-model="form.retentionDays" :min="IM_RETENTION_MIN" :max="IM_RETENTION_MAX"
                               :step="1" class="v2-sh-settings__days" />
              <span class="v2-sh-settings__unit">{{ t('admin.v2.secondhandSettings.imRetentionUnit') }}</span>
              <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhandSettings.imRetentionHint') }}</span>
            </el-form-item>
            <el-form-item :label="t('admin.v2.secondhandSettings.imDestroyLabel')">
              <el-switch v-model="form.destroyEnabled" />
              <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhandSettings.imDestroyHint') }}</span>
            </el-form-item>
            <el-form-item data-test="consultation-cooldown" :label="t('admin.v2.secondhandSettings.consultationCooldownLabel')">
              <el-input-number v-model="form.consultationFollowUpCooldownSeconds" :min="0"
                               :max="CONSULTATION_COOLDOWN_MAX" :step="1" :precision="0"
                               class="v2-sh-settings__days" />
              <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhandSettings.consultationCooldownHint') }}</span>
            </el-form-item>
            <el-form-item data-test="first-contact-daily-limit" :label="t('admin.v2.secondhandSettings.firstContactDailyLimitLabel')">
              <el-input-number v-model="form.consultationFirstContactDailyLimit" :min="0"
                               :max="FIRST_CONTACT_DAILY_LIMIT_MAX" :step="1" :precision="0"
                               class="v2-sh-settings__days" />
              <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhandSettings.firstContactDailyLimitHint') }}</span>
            </el-form-item>
          </el-form>
          <el-alert v-if="!form.destroyEnabled" type="warning" :closable="false" show-icon
                    :title="t('admin.v2.secondhandSettings.imDestroyOffWarning')" />
          <el-tag type="warning">{{ t('admin.v2.secondhandSettings.tagNoExport') }}</el-tag>
        </div>

        <h4>{{ t('admin.v2.secondhandSettings.saveTitle') }}</h4>
        <el-form label-width="208px">
          <el-form-item :label="t('admin.v2.secondhandSettings.labelReason')">
            <el-input v-model="reason" type="textarea" maxlength="200" :rows="2" style="width: 480px"
                      :placeholder="t('admin.v2.secondhandSettings.reasonPlaceholder')" />
          </el-form-item>
        </el-form>
        <div class="v2-sh-settings__actions">
          <el-button type="primary" :disabled="busy" @click="save">{{ t('admin.v2.secondhandSettings.saveBtn') }}</el-button>
        </div>
      </template>
    </el-card>

    <ErrandPricingCard />

    <el-card>
      <template #header>
        <div class="v2-sh-settings__head">
          <h3>{{ t('admin.v2.secondhandSettings.payoutHoldTitle') }}</h3>
          <el-tag v-if="!holdConfigured && !holdLoadFailed" type="info">
            {{ t('admin.v2.secondhandSettings.payoutHoldDefaultTag') }}
          </el-tag>
        </div>
      </template>
      <el-alert class="v2-sh-settings__note" type="info" :closable="false"
                :title="t('admin.v2.secondhandSettings.payoutHoldNote')" />
      <!-- 读失败时页面上的默认值可能不是线上生效值：卡内显式告警，别让"系统默认"标签冒充现状 -->
      <el-alert v-if="holdLoadFailed" class="v2-sh-settings__note v2-sh-settings__load-warning"
                type="warning" :closable="false"
                :title="t('admin.v2.secondhandSettings.payoutHoldLoadFailed')" />
      <el-form label-width="208px">
        <el-form-item :label="t('admin.v2.secondhandSettings.labelHoldDays')">
          <el-input-number v-model="holdDays" :min="0" :max="30" />
          <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhandSettings.hintHoldDays') }}</span>
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhandSettings.labelReason')">
          <el-input v-model="holdReason" type="textarea" maxlength="200" :rows="2" style="width: 480px"
                    :placeholder="t('admin.v2.secondhandSettings.reasonPlaceholder')" />
        </el-form-item>
      </el-form>
      <div class="v2-sh-settings__actions">
        <el-button type="primary" :disabled="holdBusy || holdLoadFailed || holdRevision === undefined" @click="saveHold">
          {{ t('admin.v2.secondhandSettings.saveBtn') }}
        </el-button>
      </div>
    </el-card>

    <el-card>
      <template #header>
        <div class="v2-sh-settings__head">
          <h3>{{ t('admin.v2.secondhandSettings.orderImageRetentionTitle') }}</h3>
          <el-tag v-if="!imageRetentionConfigured && !imageRetentionLoadFailed" type="info">
            {{ t('admin.v2.secondhandSettings.orderImageRetentionDefaultTag') }}
          </el-tag>
        </div>
      </template>
      <el-alert class="v2-sh-settings__note" type="info" :closable="false"
                :title="t('admin.v2.secondhandSettings.orderImageRetentionNote')" />
      <el-alert v-if="imageRetentionLoadFailed" class="v2-sh-settings__note v2-sh-settings__load-warning"
                type="warning" :closable="false"
                :title="t('admin.v2.secondhandSettings.orderImageRetentionLoadFailed')" />
      <el-form label-width="208px">
        <el-form-item :label="t('admin.v2.secondhandSettings.orderImageRetentionDaysLabel')">
          <el-input-number v-model="imageRetentionDays" :min="0" :max="3650" :step="1" :precision="0" />
          <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhandSettings.orderImageRetentionDaysHint') }}</span>
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhandSettings.labelReason')">
          <el-input v-model="imageRetentionReason" type="textarea" maxlength="200" :rows="2" style="width: 480px"
                    :placeholder="t('admin.v2.secondhandSettings.reasonPlaceholder')" />
        </el-form-item>
      </el-form>
      <div class="v2-sh-settings__actions">
        <el-button type="primary" :disabled="imageRetentionBusy || imageRetentionLoadFailed || imageRetentionRevision === undefined"
                   @click="saveImageRetention">
          {{ t('admin.v2.secondhandSettings.saveBtn') }}
        </el-button>
      </div>
    </el-card>

    <el-card>
      <template #header>
        <div class="v2-sh-settings__head">
          <h3>{{ t('admin.v2.secondhandSettings.tradeTimingTitle') }}</h3>
          <el-tag v-if="!timingConfigured && !timingLoadFailed" type="info">
            {{ t('admin.v2.secondhandSettings.tradeTimingDefaultTag') }}
          </el-tag>
        </div>
      </template>
      <el-alert class="v2-sh-settings__note" type="info" :closable="false"
                :title="t('admin.v2.secondhandSettings.tradeTimingNote')" />
      <!-- 同上：读不到时不能靠默认 24/2 冒充"默认配置" -->
      <el-alert v-if="timingLoadFailed" class="v2-sh-settings__note v2-sh-settings__load-warning"
                type="warning" :closable="false"
                :title="t('admin.v2.secondhandSettings.tradeTimingLoadFailed')" />
      <el-form label-width="208px">
        <el-form-item :label="t('admin.v2.secondhandSettings.labelOfferTtlHours')">
          <el-input-number v-model="offerTtlHours" :min="1" :max="72" />
          <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhandSettings.hintOfferTtlHours') }}</span>
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhandSettings.labelAcceptedTtlHours')">
          <el-input-number v-model="acceptedTtlHours" :min="1" :max="24" />
          <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhandSettings.hintAcceptedTtlHours') }}</span>
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhandSettings.labelReason')">
          <el-input v-model="timingReason" type="textarea" maxlength="200" :rows="2" style="width: 480px"
                    :placeholder="t('admin.v2.secondhandSettings.reasonPlaceholder')" />
        </el-form-item>
      </el-form>
      <div class="v2-sh-settings__actions">
        <el-button type="primary" :disabled="timingBusy || timingLoadFailed || timingRevision === undefined" @click="saveTiming">
          {{ t('admin.v2.secondhandSettings.saveBtn') }}
        </el-button>
      </div>
    </el-card>

    <el-card>
      <template #header>
        <div class="v2-sh-settings__head">
          <h3>{{ t('admin.v2.secondhandSettings.tradeNodesTitle') }}</h3>
          <el-tag v-if="!nodeConfigured && !nodeLoadFailed" type="info">
            {{ t('admin.v2.secondhandSettings.tradeNodesDefaultTag') }}
          </el-tag>
        </div>
      </template>
      <el-alert class="v2-sh-settings__note" type="info" :closable="false"
                :title="t('admin.v2.secondhandSettings.tradeNodesNote')" />
      <!-- 同议价时限：读不到时不能靠默认 7/48 冒充"默认配置" -->
      <el-alert v-if="nodeLoadFailed" class="v2-sh-settings__note v2-sh-settings__load-warning"
                type="warning" :closable="false"
                :title="t('admin.v2.secondhandSettings.tradeNodesLoadFailed')" />
      <el-form label-width="208px">
        <el-form-item :label="t('admin.v2.secondhandSettings.labelAutoReleaseGraceDays')">
          <el-input-number v-model="autoReleaseGraceDays" :min="1" :max="30" />
          <span class="v2-sh-settings__hint">
            {{ t('admin.v2.secondhandSettings.hintAutoReleaseGraceDays') }}
          </span>
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhandSettings.labelEvidenceHours')">
          <el-input-number v-model="evidenceHours" :min="1" :max="168" />
          <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhandSettings.hintEvidenceHours') }}</span>
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhandSettings.labelGiftClaimHours')">
          <el-input-number v-model="giftClaimHours" :min="1" :max="168" />
          <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhandSettings.hintGiftClaimHours') }}</span>
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhandSettings.labelCheckoutQuoteMinutes')">
          <el-input-number v-model="checkoutQuoteMinutes" :min="1" :max="60" :precision="0" />
          <span class="v2-sh-settings__hint">{{ t('admin.v2.secondhandSettings.hintCheckoutQuoteMinutes') }}</span>
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhandSettings.labelReason')">
          <el-input v-model="nodeReason" type="textarea" maxlength="200" :rows="2" style="width: 480px"
                    :placeholder="t('admin.v2.secondhandSettings.reasonPlaceholder')" />
        </el-form-item>
      </el-form>
      <div class="v2-sh-settings__actions">
        <el-button type="primary" :disabled="nodeBusy || nodeLoadFailed || nodeRevision === undefined" @click="saveNodes">
          {{ t('admin.v2.secondhandSettings.saveBtn') }}
        </el-button>
      </div>
    </el-card>

    <el-card class="v2-sh-settings__legacy-notice">
      <template #header>
        <div class="v2-sh-settings__head">
          <h3>{{ t('admin.v2.secondhandSettings.legacyNoticeTitle') }}</h3>
          <el-tag v-if="!legacyNoticeConfigured && !legacyNoticeLoadFailed" type="info">
            {{ t('admin.v2.secondhandSettings.legacyNoticeDefaultTag') }}
          </el-tag>
        </div>
      </template>
      <el-alert class="v2-sh-settings__note" type="info" :closable="false"
                :title="t('admin.v2.secondhandSettings.legacyNoticeNote')" />
      <el-alert v-if="legacyNoticeLoadFailed" class="v2-sh-settings__note v2-sh-settings__load-warning"
                type="warning" :closable="false"
                :title="t('admin.v2.secondhandSettings.legacyNoticeLoadFailed')" />
      <el-form label-width="208px">
        <el-form-item :label="t('admin.v2.secondhandSettings.legacyNoticeEnabled')">
          <el-switch v-model="legacyNoticePolicy.enabled" :disabled="legacyNoticeLoadFailed" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhandSettings.legacyNoticeInterval')">
          <el-input-number v-model="legacyNoticePolicy.reminderIntervalHours" :min="1" :max="720"
                           :disabled="legacyNoticeLoadFailed" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhandSettings.legacyNoticeMaxCount')">
          <el-input-number v-model="legacyNoticePolicy.maxReminderCount" :min="1" :max="10"
                           :disabled="legacyNoticeLoadFailed" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhandSettings.legacyNoticeWindow')">
          <el-input-number v-model="legacyNoticePolicy.responseWindowDays" :min="1" :max="365"
                           :disabled="legacyNoticeLoadFailed" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhandSettings.legacyNoticeOverdueAction')">
          <el-select v-model="legacyNoticePolicy.overdueAction" :disabled="legacyNoticeLoadFailed">
            <el-option value="KEEP_PRIVATE" :label="t('admin.v2.secondhandSettings.legacyNoticeKeepPrivate')" />
            <el-option value="SOFT_DELETE" :label="t('admin.v2.secondhandSettings.legacyNoticeSoftDelete')" />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('admin.v2.secondhandSettings.labelReason')">
          <el-input v-model="legacyNoticeReason" type="textarea" maxlength="200" :rows="2" style="width: 480px"
                    :placeholder="t('admin.v2.secondhandSettings.reasonPlaceholder')" />
        </el-form-item>
      </el-form>
      <div class="v2-sh-settings__actions">
        <el-button type="primary" :disabled="legacyNoticeBusy || legacyNoticeLoadFailed || legacyNoticeRevision === undefined"
                   @click="saveLegacyNoticePolicy">
          {{ t('admin.v2.secondhandSettings.saveBtn') }}
        </el-button>
      </div>
    </el-card>

  </div>
</template>

<script setup lang="ts">
/**
 * 二手闲置全局设置中心（GET/PUT /api/v2/admin/secondhand/settings）。
 * 乐观锁：保存带 expectedVersion（并发 409 时提示刷新）；每次成功保存版本 +1 并落操作审计，
 * 变更理由必填。会员周期/价格不在客户端写死——本页就是那个"配置"。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  getSecondhandGlobalSettings, getSecondhandPayoutHoldSettings, getSecondhandTradeNodes,
  getSecondhandOrderImageRetentionSettings, updateSecondhandOrderImageRetentionSettings,
  getSecondhandLegacyNoticePolicy, getSecondhandTradeTiming, updateSecondhandGlobalSettings,
  previewSecondhandChannelFee, previewSecondhandSellerCount,
  updateSecondhandLegacyNoticePolicy, updateSecondhandPayoutHoldSettings, updateSecondhandTradeNodes,
  updateSecondhandTradeTiming, listSecondhandCategories,
} from '@/v2/api/admin'
import type {
  AdminCatalogItem, SecondhandGlobalSettings, SecondhandGlobalSettingsUpdateRequest,
  SecondhandChannelFeePreview, SecondhandChannelFeePreviewRequest,
  SecondhandSellerCountPreview,
  SecondhandLegacyNoticePolicy, SecondhandLegacyNoticePolicyUpdateRequest,
} from '@/v2/api/admin'
import { presentError } from '@/v2/views/shared/errors'
import type { SecondhandCampaignConfig, SecondhandCampaignSubsidyBudgetSummary } from '@/v2/api/secondhandCampaigns'
import type { SecondhandCampus } from '@/v2/api/secondhandCampuses'
import CampusCampaignSettings from './CampusCampaignSettings.vue'
import CampusDirectorySettings from './CampusDirectorySettings.vue'
import MeetingPlaceSettings from './MeetingPlaceSettings.vue'
import { V2ApiError } from '@/v2/api/client'
import { formatMoneyMinor, listJoin } from '../shared/format'
import ErrandPricingCard from './ErrandPricingCard.vue'

const { t } = useI18n()
const campusOptions = ref<SecondhandCampus[]>([])

/** 统一错误文案：信封 message 优先，兜底按错误类别。 */
function errorTextOf(cause: unknown, fallback: string): string {
  const presented = presentError(cause)
  return presented.text || fallback
}

/** 409 或契约冲突码：当前 expectedVersion 已过期，必须先把基线拉回来再让管理员重试。 */
function isConflict(cause: unknown): boolean {
  return (cause instanceof V2ApiError && cause.httpStatus === 409) || presentError(cause).kind === 'conflict'
}

type PlanRow = { planCode: string; enabled: boolean; priceAmountMinor: number; bonusQuota: number; durationDays: number }

const PLAN_CODES = ['MONTHLY', 'QUARTERLY', 'SEMESTER', 'YEARLY'] as const
const PLAN_LABELS: Record<string, string> = {
  MONTHLY: 'admin.v2.secondhandSettings.planMonthly', QUARTERLY: 'admin.v2.secondhandSettings.planQuarterly', SEMESTER: 'admin.v2.secondhandSettings.planSemester', YEARLY: 'admin.v2.secondhandSettings.planYearly',
}

/**
 * 通知模板键清单：与后端 {@code SecondhandNotificationKeys}（22 个可覆盖的用户触达模板）同源。
 * 以前这里是自由输入框——填错一个字符也能保存成功，但发送侧永远匹配不到，覆盖静默失效。
 * 现在只能从清单里选；服务端也会对未知键 400（双方各一道，防止绕过页面直接用 API）。
 */
const TEMPLATE_KEYS = [
  'secondhand.order.created', 'secondhand.order.paid', 'secondhand.order.shipped',
  'secondhand.order.completed', 'secondhand.order.closed',
  'secondhand.price.dropped', 'secondhand.want.price_dropped',
  'secondhand.refund.requested', 'secondhand.refund.approved', 'secondhand.refund.rejected',
  'secondhand.refund.withdrawn', 'secondhand.refund.final', 'secondhand.refund.failed',
  'secondhand.escrow.released', 'secondhand.escrow.failed',
  'secondhand.arbitration.filed', 'secondhand.arbitration.ruled', 'secondhand.arbitration.executed',
  'secondhand.quota-guard', 'secondhand.legacy.comment', 'secondhand.legacy.listing', 'forum.legacy.comment',
  'secondhand.sale.reminder', 'secondhand.sale.expiry_warning', 'secondhand.sale.expired', 'secondhand.sale.takedown',
  'secondhand.sale.restock',
] as const

const TEMPLATE_LABELS: Record<string, string> = {
  'secondhand.order.created': 'admin.v2.secondhandSettings.tplOrderCreated',
  'secondhand.order.paid': 'admin.v2.secondhandSettings.tplOrderPaid',
  'secondhand.order.shipped': 'admin.v2.secondhandSettings.tplOrderShipped',
  'secondhand.order.completed': 'admin.v2.secondhandSettings.tplOrderCompleted',
  'secondhand.order.closed': 'admin.v2.secondhandSettings.tplOrderClosed',
  'secondhand.price.dropped': 'admin.v2.secondhandSettings.tplPriceDropped',
  'secondhand.want.price_dropped': 'admin.v2.secondhandSettings.tplWantPriceDropped',
  'secondhand.refund.requested': 'admin.v2.secondhandSettings.tplRefundRequested',
  'secondhand.refund.approved': 'admin.v2.secondhandSettings.tplRefundApproved',
  'secondhand.refund.rejected': 'admin.v2.secondhandSettings.tplRefundRejected',
  'secondhand.refund.withdrawn': 'admin.v2.secondhandSettings.tplRefundWithdrawn',
  'secondhand.refund.final': 'admin.v2.secondhandSettings.tplRefundFinal',
  'secondhand.escrow.released': 'admin.v2.secondhandSettings.tplEscrowReleased',
  'secondhand.escrow.failed': 'admin.v2.secondhandSettings.tplEscrowFailed',
  'secondhand.arbitration.filed': 'admin.v2.secondhandSettings.tplArbitrationFiled',
  'secondhand.arbitration.ruled': 'admin.v2.secondhandSettings.tplArbitrationRuled',
  'secondhand.arbitration.executed': 'admin.v2.secondhandSettings.tplArbitrationExecuted',
  'secondhand.refund.failed': 'admin.v2.secondhandSettings.tplRefundFailed',
  'secondhand.quota-guard': 'admin.v2.secondhandSettings.tplQuotaGuard',
  'secondhand.sale.reminder': 'admin.v2.secondhandSettings.saleReminderTitle',
  'secondhand.sale.expiry_warning': 'admin.v2.secondhandSettings.saleExpiryWarning',
  'secondhand.sale.expired': 'admin.v2.secondhandSettings.saleExpired',
  'secondhand.sale.takedown': 'admin.v2.secondhandReview.takedownStatus',
  'secondhand.sale.restock': 'admin.v2.secondhandSettings.restockNoticeEnabled',
  'secondhand.legacy.comment': 'admin.v2.secondhandSettings.tplLegacyComment',
  'secondhand.legacy.listing': 'admin.v2.secondhandSettings.tplLegacyListing',
  'forum.legacy.comment': 'admin.v2.secondhandSettings.tplLegacyForumComment',
}

const phase = ref<'loading' | 'ready' | 'error'>('loading')
const errorText = ref('')
const busy = ref(false)
const version = ref(0)
const campaignSubsidyBudgets = ref<SecondhandCampaignSubsidyBudgetSummary[]>([])
const confirmedPlatformRevenueAvailableMinor = ref(0)
const reason = ref('')

/** 售后冻结天数（V173）：运营自己配，0 = 关闭冻结；configured=false 表示现在显示的是系统默认 1 天。 */
const holdDays = ref<number>()
const holdRevision = ref<number>()
const holdConfigured = ref(false)
/** 同 timingLoadFailed：冻结天数读失败时不能挂着"系统默认"标签骗人。 */
const holdLoadFailed = ref(false)
const holdReason = ref('')
const holdBusy = ref(false)

const imageRetentionDays = ref<number>()
const imageRetentionRevision = ref<number>()
const imageRetentionConfigured = ref(false)
const imageRetentionLoadFailed = ref(false)
const imageRetentionReason = ref('')
const imageRetentionBusy = ref(false)

/** 议价时限（V182）：还价有效期与接受后下单窗口，两个都是小时数。 */
const offerTtlHours = ref<number>()
const acceptedTtlHours = ref<number>()
const timingRevision = ref<number>()
const timingConfigured = ref(false)
/** 读失败时清空数值并禁用保存，不能把代码默认值冒充线上值。 */
const timingLoadFailed = ref(false)
const timingReason = ref('')
const timingBusy = ref(false)

/** 交易节点时限（V183）：兜底放款等待（天）与仲裁举证窗（小时）。 */
const autoReleaseGraceDays = ref<number>()
const evidenceHours = ref<number>()
const giftClaimHours = ref<number>()
const checkoutQuoteMinutes = ref<number>()
const nodeRevision = ref<number>()
const nodeConfigured = ref(false)
/** 读失败时清空数值并禁用保存，不能把代码默认值冒充线上值。 */
const nodeLoadFailed = ref(false)
const nodeReason = ref('')
const nodeBusy = ref(false)

const legacyNoticePolicy = ref<Omit<SecondhandLegacyNoticePolicy, 'configured' | 'revision'>>({
  enabled: true, reminderIntervalHours: 168, maxReminderCount: 3,
  responseWindowDays: 30, overdueAction: 'KEEP_PRIVATE',
})
const legacyNoticeRevision = ref<number>()
const legacyNoticeConfigured = ref(false)
const legacyNoticeLoadFailed = ref(false)
const legacyNoticeReason = ref('')
const legacyNoticeBusy = ref(false)


/**
 * IM 保留天数的可配置边界：与契约（1~365）和服务端领域校验同源。
 * 页面不做"取整到 90"的隐藏动作——管理员填多少就发多少，服务端按该校当前值算销毁 cutoff。
 */
const IM_RETENTION_MIN = 1
const IM_RETENTION_MAX = 365
const CONSULTATION_COOLDOWN_MAX = 86400
const FIRST_CONTACT_DAILY_LIMIT_MAX = 100
const CHANNELS = ['WECHAT', 'TIANQUE'] as const

type SaleReminder = NonNullable<SecondhandGlobalSettings['operational']['saleReminder']>
type SaleCategory = NonNullable<SaleReminder['categories']>[number]
type SearchAliases = NonNullable<SecondhandGlobalSettings['operational']['searchAliases']>
type PhotoReviewPolicy = SecondhandGlobalSettings['moderation']['photoReview']
type LowPriceReviewPolicy = NonNullable<SecondhandGlobalSettings['moderation']['lowPriceReview']>
const DEFAULT_PHOTO_REVIEW_RULE: PhotoReviewPolicy['defaults'] = {
  enabled: true, windowHours: 24, sampleLimit: 100, minimumMatches: 1, bundleExclusionPhrases: [],
}
const DEFAULT_LOW_PRICE_REVIEW_RULE: LowPriceReviewPolicy['defaults'] = {
  lowPriceEnabled: false, thresholdMinor: 1000, fullSetPhrases: [], currency: 'CNY',
}
const MAX_SEARCH_ALIASES = 100
const DEFAULT_HOME_DISPLAY = { featuredCount: 0, sellerWindow: 20, sellerCap: 0, fillFeatured: false }
const DEFAULT_SALE_REMINDER: SaleCategory['rule'] = {
  enabled: false, firstAfterDays: 30, repeatEveryDays: 7, maxReminders: 3, graceDays: 7, expiryAction: 'REMIND_ONLY',
}
const reminderFields = [
  { key: 'firstAfterDays', label: 'admin.v2.secondhandSettings.saleReminderFirst', max: 90 },
  { key: 'repeatEveryDays', label: 'admin.v2.secondhandSettings.saleReminderRepeat', max: 30 },
  { key: 'maxReminders', label: 'admin.v2.secondhandSettings.saleReminderCount', max: 10 },
  { key: 'graceDays', label: 'admin.v2.secondhandSettings.saleExpiryGrace', max: 30 },
] as const
const saleCategories = ref<AdminCatalogItem[]>([])
const saleCategoriesLoading = ref(false)
const saleCategoriesFailed = ref(false)

const form = ref({
  freeListingQuota: 4,
  freeUnlimited: false,
  membershipTriggerEnabled: true,
  plans: [] as PlanRow[],
  feePolicy: {
    buyerServiceFeeBps: 0,
    sellerCommissionBps: 0,
    memberServiceFeeDiscountBps: 0,
    memberCommissionDiscountBps: 0,
    channelFeeRules: [] as {
      channel: typeof CHANNELS[number]; enabled: boolean; rateBps: number; fixedCostMinor: number
      feeBasis: 'PRE_CHANNEL_CHARGE' | 'FINAL_BUYER_CHARGE'; buyerShareBps: number
      sellerShareBps: number; platformShareBps: number; minimumPlatformMarginMinor: number
    }[],
  },
  graduationEnabled: false,
  graduationStartsAt: '' as string | null,
  graduationEndsAt: '' as string | null,
  graduationQuota: 20,
  graduationUnlimited: false,
  graduationTitle: '',
  graduationAnnouncement: '',
  campaigns: [] as SecondhandCampaignConfig[],
  handoffPolicy: { enabled: false, categoryCodes: [] as string[] },
  retentionDays: 90,
  destroyEnabled: true,
  consultationFollowUpCooldownSeconds: 0,
  consultationFirstContactDailyLimit: 0,
  reviewEnabled: false,
  photoReview: {
    defaults: { ...DEFAULT_PHOTO_REVIEW_RULE },
    categoryOverrides: [] as PhotoReviewPolicy['categoryOverrides'],
  },
  lowPriceReview: {
    defaults: { ...DEFAULT_LOW_PRICE_REVIEW_RULE },
    categoryOverrides: [] as LowPriceReviewPolicy['categoryOverrides'],
  },
  operational: {
    restockNoticeEnabled: true,
    priceDropNoticeEnabled: true,
    marketingQuietHours: { enabled: false, startsAt: '22:00', endsAt: '08:00' },
    supportResponseHours: 24,
    supportResolutionHours: 168,
    exclusiveOffersEnabled: false,
    searchAliases: { enabled: false, rules: [] } as SearchAliases,
    homeDisplay: { ...DEFAULT_HOME_DISPLAY },
    buyerReservationLimit: 0 as number | undefined,
    buyerCancellationCooldownMinutes: 0 as number | undefined,
    freeGiftPolicy: { enabled: true, disabledCategories: [] as string[] },
    saleReminder: { ...DEFAULT_SALE_REMINDER, categories: [] as SaleCategory[] },
    sellerCountPolicy: { includeFullyRefunded: false, includePartiallyRefunded: true, includeFreeGifts: true },
    creditRewards: { completedDelta: 2, arbitrationLossDelta: -10, ruleVersion: 1 },
    wantControls: { enabled: true, unlimited: true, dailyLimit: null as number | null, cooldownSeconds: 0 },
    reviewSla: { reviewSlaHours: null as number | null },
    publishBounds: {
      priceMinAmountMinor: 0, priceMaxAmountMinor: null as number | null, maxMedia: 9,
      maxWeightGrams: 1000000, maxCommentCodePoints: 500, maxRatingChars: 500, maxOfferMessageChars: 200,
    },
  },
  overQuotaStrategy: 'KEEP_ALL',
  keepRecentN: 0,
  templates: [] as { templateKey: string; title: string; body?: string }[],
})

const photoReviewRows = computed(() => [
  { categoryCode: '', rule: form.value.photoReview.defaults },
  ...form.value.photoReview.categoryOverrides,
])
const lowPriceReviewRows = computed(() => [
  { categoryCode: '', rule: form.value.lowPriceReview.defaults },
  ...form.value.lowPriceReview.categoryOverrides,
])
const unusedLowPriceCategories = computed(() => saleCategories.value.filter((row) => row.enabled
  && !form.value.lowPriceReview.categoryOverrides.some((entry) => entry.categoryCode === row.code)))

function addLowPriceCategory(categoryCode: string): void {
  const { defaults, categoryOverrides } = form.value.lowPriceReview
  if (categoryOverrides.length >= 50 || !unusedLowPriceCategories.value.some((row) => row.code === categoryCode)) return
  categoryOverrides.push({ categoryCode, rule: { ...defaults, fullSetPhrases: [...defaults.fullSetPhrases] } })
}

function updateFullSetPhrases(rule: LowPriceReviewPolicy['defaults'], value: string | undefined): void {
  rule.fullSetPhrases = (value ?? '').split(/[，,\n]/).map((phrase) => phrase.trim()).filter(Boolean).slice(0, 10)
}
const unusedPhotoReviewCategories = computed(() => saleCategories.value.filter((row) => row.enabled
  && !form.value.photoReview.categoryOverrides.some((entry) => entry.categoryCode === row.code)))

function addPhotoReviewCategory(categoryCode: string): void {
  const { defaults, categoryOverrides } = form.value.photoReview
  if (categoryOverrides.length >= 50 || !unusedPhotoReviewCategories.value.some((row) => row.code === categoryCode)) return
  categoryOverrides.push({ categoryCode, rule: { ...defaults, bundleExclusionPhrases: [...(defaults.bundleExclusionPhrases ?? [])] } })
}

const unusedSaleCategories = computed(() => saleCategories.value.filter((row) => row.enabled
  && !form.value.operational.saleReminder.categories.some((entry) => entry.category === row.code)))

function addSaleCategory(category: string): void {
  const reminder = form.value.operational.saleReminder
  if (reminder.categories.length >= 50 || !unusedSaleCategories.value.some((row) => row.code === category)) return
  const { enabled, firstAfterDays, repeatEveryDays, maxReminders, graceDays, expiryAction } = reminder
  reminder.categories.push({ category, rule: { enabled, firstAfterDays, repeatEveryDays, maxReminders, graceDays, expiryAction } })
}

const MAX_PREVIEW_MINOR = Number.MAX_SAFE_INTEGER
const feePreviewInputs = ref({
  channel: undefined as SecondhandChannelFeePreviewRequest['channel'] | undefined,
  itemAmountMinor: undefined as number | undefined,
  errandFeeMinor: 0 as number | undefined,
  member: false,
})
const feePreview = ref<SecondhandChannelFeePreview>()
const feePreviewError = ref('')
const feePreviewBusy = ref(false)
let feePreviewGeneration = 0
const selectedChannelRule = computed(() =>
  form.value.feePolicy.channelFeeRules.find((rule) => rule.channel === feePreviewInputs.value.channel))
const channelFeePreviewRequest = computed<SecondhandChannelFeePreviewRequest | undefined>(() => {
  const { itemAmountMinor, errandFeeMinor, member } = feePreviewInputs.value
  const selected = selectedChannelRule.value
  if (!selected || typeof itemAmountMinor !== 'number' || typeof errandFeeMinor !== 'number'
      || !Number.isSafeInteger(itemAmountMinor) || itemAmountMinor < 1 || itemAmountMinor > MAX_PREVIEW_MINOR
      || !Number.isSafeInteger(errandFeeMinor) || errandFeeMinor < 0 || errandFeeMinor > MAX_PREVIEW_MINOR) return
  return {
    itemAmountMinor, errandFeeMinor, currency: 'CNY', member, channel: selected.channel,
    feePolicy: { ...form.value.feePolicy, channelFeeRules: form.value.feePolicy.channelFeeRules.map((rule) => ({ ...rule })) },
  }
})

const feePreviewRows = computed(() => {
  const result = feePreview.value
  if (!result) return []
  return [
    { label: t('admin.v2.secondhandSettings.channelFeePreviewBuyer'), amount: result.buyerChargeMinor },
    { label: t('admin.v2.secondhandSettings.channelFeePreviewSeller'), amount: result.sellerReceivesMinor },
    { label: t('admin.v2.secondhandSettings.channelFeePreviewMargin'), amount: result.platformMarginMinor },
    { label: t('admin.v2.secondhandSettings.channelFeePreviewCost'), amount: result.channelCostMinor },
    { label: t('admin.v2.secondhandSettings.channelFeePreviewBuyerShare'), amount: result.buyerShareMinor },
    { label: t('admin.v2.secondhandSettings.channelFeePreviewSellerShare'), amount: result.sellerShareMinor },
    { label: t('admin.v2.secondhandSettings.channelFeePreviewPlatformShare'), amount: result.platformShareMinor },
    { label: t('admin.v2.secondhandSettings.channelFeePreviewServiceFee'), amount: result.buyerServiceFeeMinor },
    { label: t('admin.v2.secondhandSettings.channelFeePreviewCommission'), amount: result.sellerCommissionMinor },
  ]
})

function invalidateChannelFeePreview(): void {
  feePreviewGeneration++
  feePreview.value = undefined
  feePreviewError.value = ''
}

watch(channelFeePreviewRequest, invalidateChannelFeePreview, { flush: 'sync' })

function setChannelFeeShare(party: 'buyer' | 'seller' | 'platform'): void {
  const rule = selectedChannelRule.value
  if (!rule) return
  rule.buyerShareBps = party === 'buyer' ? 10_000 : 0
  rule.sellerShareBps = party === 'seller' ? 10_000 : 0
  rule.platformShareBps = party === 'platform' ? 10_000 : 0
}

async function previewChannelFee(): Promise<void> {
  const request = channelFeePreviewRequest.value
  if (!request || feePreviewBusy.value || busy.value || reloading.value) return
  invalidateChannelFeePreview()
  const generation = feePreviewGeneration
  feePreviewBusy.value = true
  try {
    const result = await previewSecondhandChannelFee(request)
    if (generation === feePreviewGeneration) feePreview.value = result
  } catch (cause) {
    if (generation === feePreviewGeneration) feePreviewError.value = errorTextOf(cause, t('admin.v2.secondhandSettings.channelFeePreviewFailed'))
  } finally {
    feePreviewBusy.value = false
  }
}

const sellerCountPreviewBusy = ref(false)
const sellerCountPreview = ref<SecondhandSellerCountPreview | null>(null)
const sellerCountPreviewKey = ref('')
const currentSellerCountPreviewKey = computed(() => JSON.stringify([
  version.value, form.value.operational.sellerCountPolicy.includeFullyRefunded,
  form.value.operational.sellerCountPolicy.includePartiallyRefunded,
  form.value.operational.sellerCountPolicy.includeFreeGifts,
]))
const visibleSellerCountPreview = computed(() =>
  sellerCountPreviewKey.value === currentSellerCountPreviewKey.value ? sellerCountPreview.value : null)

async function previewSellerCount(): Promise<void> {
  sellerCountPreviewBusy.value = true
  sellerCountPreview.value = null
  const requestedKey = currentSellerCountPreviewKey.value
  try {
    const value = await previewSecondhandSellerCount({
      expectedVersion: version.value,
      ...form.value.operational.sellerCountPolicy,
    })
    if (requestedKey === currentSellerCountPreviewKey.value && value.version === version.value) {
      sellerCountPreviewKey.value = requestedKey
      sellerCountPreview.value = value
    }
  } catch (cause) {
    if (isConflict(cause)) await reload()
    await ElMessageBox.alert(errorTextOf(cause, t('admin.v2.secondhandSettings.previewFailed')),
      t('admin.v2.secondhandSettings.previewFailedTitle'))
  } finally {
    sellerCountPreviewBusy.value = false
  }
}

function applyView(view: SecondhandGlobalSettings): void {
  sellerCountPreview.value = null
  version.value = view.version
  campaignSubsidyBudgets.value = view.campaignSubsidyBudgets ?? []
  confirmedPlatformRevenueAvailableMinor.value = view.confirmedPlatformRevenueAvailableMinor ?? 0
  form.value.freeListingQuota = view.quota.freeListingQuota
  form.value.freeUnlimited = view.quota.freeUnlimited
  form.value.membershipTriggerEnabled = view.quota.membershipTriggerEnabled
  form.value.plans = view.membership.plans.map((plan) => ({
    planCode: plan.planCode, enabled: plan.enabled, priceAmountMinor: plan.priceAmountMinor,
    bonusQuota: plan.bonusQuota, durationDays: plan.durationDays,
  }))
  form.value.feePolicy = {
    ...view.feePolicy,
    channelFeeRules: view.feePolicy.channelFeeRules.map((rule) => ({ ...rule })),
  }
  form.value.graduationEnabled = view.graduationSeason.enabled
  form.value.graduationStartsAt = view.graduationSeason.startsAt ?? null
  form.value.graduationEndsAt = view.graduationSeason.endsAt ?? null
  form.value.graduationQuota = view.graduationSeason.quota
  form.value.graduationUnlimited = view.graduationSeason.unlimited
  form.value.graduationTitle = view.graduationSeason.title
  form.value.graduationAnnouncement = view.graduationSeason.announcement
  form.value.campaigns = view.campaigns?.map(campaign => ({ ...campaign,
    categoryCodes: [...campaign.categoryCodes], listingIds: [...campaign.listingIds] })) ?? []
  form.value.handoffPolicy = { enabled: view.handoffPolicy?.enabled ?? false,
    categoryCodes: [...(view.handoffPolicy?.categoryCodes ?? [])] }
  form.value.retentionDays = view.imRetention.retentionDays
  form.value.destroyEnabled = view.imRetention.destroyEnabled
  form.value.consultationFollowUpCooldownSeconds = view.imRetention.consultationFollowUpCooldownSeconds ?? 0
  form.value.consultationFirstContactDailyLimit = view.imRetention.consultationFirstContactDailyLimit ?? 0
  form.value.reviewEnabled = view.moderation.reviewEnabled
  const photoReview = view.moderation.photoReview
  form.value.photoReview = {
    defaults: { ...DEFAULT_PHOTO_REVIEW_RULE, ...photoReview?.defaults,
      bundleExclusionPhrases: [...(photoReview?.defaults.bundleExclusionPhrases ?? [])] },
    categoryOverrides: (photoReview?.categoryOverrides ?? []).map((row) => ({
      categoryCode: row.categoryCode, rule: { ...DEFAULT_PHOTO_REVIEW_RULE, ...row.rule,
        bundleExclusionPhrases: [...(row.rule.bundleExclusionPhrases ?? [])] },
    })),
  }
  const lowPriceReview = view.moderation.lowPriceReview
  form.value.lowPriceReview = {
    defaults: { ...(lowPriceReview?.defaults ?? DEFAULT_LOW_PRICE_REVIEW_RULE),
      fullSetPhrases: [...(lowPriceReview?.defaults.fullSetPhrases ?? DEFAULT_LOW_PRICE_REVIEW_RULE.fullSetPhrases)] },
    categoryOverrides: (lowPriceReview?.categoryOverrides ?? []).map((row) => ({
      categoryCode: row.categoryCode,
      rule: { ...row.rule, fullSetPhrases: [...row.rule.fullSetPhrases] },
    })),
  }
  form.value.operational = {
    restockNoticeEnabled: view.operational.restockNoticeEnabled ?? true,
    priceDropNoticeEnabled: view.operational.priceDropNoticeEnabled ?? true,
    marketingQuietHours: { ...(view.operational.marketingQuietHours ?? { enabled: false, startsAt: '22:00', endsAt: '08:00' }) },
    supportResponseHours: view.operational.supportResponseHours ?? 24,
    supportResolutionHours: view.operational.supportResolutionHours ?? 168,
    exclusiveOffersEnabled: view.operational.exclusiveOffersEnabled ?? false,
    searchAliases: {
      enabled: view.operational.searchAliases?.enabled ?? false,
      rules: (view.operational.searchAliases?.rules ?? []).map((rule) => ({ ...rule })),
    },
    homeDisplay: { ...DEFAULT_HOME_DISPLAY, ...view.operational.homeDisplay },
    buyerReservationLimit: view.operational.buyerReservationLimit ?? 0,
    buyerCancellationCooldownMinutes: view.operational.buyerCancellationCooldownMinutes ?? 0,
    freeGiftPolicy: {
      enabled: view.operational.freeGiftPolicy?.enabled ?? true,
      disabledCategories: [...(view.operational.freeGiftPolicy?.disabledCategories ?? [])],
    },
    saleReminder: { ...DEFAULT_SALE_REMINDER, ...view.operational.saleReminder,
      categories: (view.operational.saleReminder?.categories ?? []).map((entry) => ({
        category: entry.category, rule: { ...entry.rule },
      })) },
    sellerCountPolicy: { ...(view.operational.sellerCountPolicy ?? {
      includeFullyRefunded: false, includePartiallyRefunded: true, includeFreeGifts: true,
    }) },
    creditRewards: { ...view.operational.creditRewards },
    // 契约里这四枚是可选 + 可空（unlimited=true 时 dailyLimit 缺席即 null；reviewSla / 上限同理），
    // 表单类型要求"有这一格"，所以在这里把缺席折成 null，而不是让 el-input-number 拿到 undefined。
    wantControls: {
      enabled: view.operational.wantControls.enabled,
      unlimited: view.operational.wantControls.unlimited,
      dailyLimit: view.operational.wantControls.dailyLimit ?? null,
      cooldownSeconds: view.operational.wantControls.cooldownSeconds,
    },
    reviewSla: { reviewSlaHours: view.operational.reviewSla.reviewSlaHours ?? null },
    publishBounds: {
      ...view.operational.publishBounds,
      priceMaxAmountMinor: view.operational.publishBounds.priceMaxAmountMinor ?? null,
    },
  }
  form.value.overQuotaStrategy = view.expiryHandling.overQuotaStrategy
  form.value.keepRecentN = view.expiryHandling.keepRecentN
  form.value.templates = view.notificationTemplates.map((o) => ({ ...o }))
}

/**
 * 刷新并发防护（generation token）：连点刷新/重试时，旧请求可能比新请求晚到——
 * 没有代际号的话，迟到的旧视图会把新数据整屏覆盖回去。只有代际号仍是最新的那次
 * reload 才允许落屏；刷新按钮在 reload 期间用 reloading 置灰，从源头少造并发。
 */
const reloading = ref(false)
let reloadGeneration = 0

async function reload(): Promise<void> {
  invalidateChannelFeePreview()
  reloading.value = true
  const gen = ++reloadGeneration
  void loadSaleCategories(gen)
  phase.value = 'loading'
  errorText.value = ''
  holdLoadFailed.value = false
  timingLoadFailed.value = false
  nodeLoadFailed.value = false
  legacyNoticeLoadFailed.value = false
  holdRevision.value = undefined
  imageRetentionLoadFailed.value = false
  imageRetentionRevision.value = undefined
  timingRevision.value = undefined
  nodeRevision.value = undefined
  try {
    const view = await getSecondhandGlobalSettings()
    if (gen !== reloadGeneration) return
    applyView(view)
    await loadHold()
    if (gen !== reloadGeneration) return
    await loadImageRetention()
    if (gen !== reloadGeneration) return
    await loadTiming()
    if (gen !== reloadGeneration) return
    await loadNodes()
    if (gen !== reloadGeneration) return
    await loadLegacyNoticePolicy()
    if (gen !== reloadGeneration) return
    phase.value = 'ready'
  } catch (cause) {
    if (gen !== reloadGeneration) return
    phase.value = 'error'
    errorText.value = errorTextOf(cause, t('admin.v2.secondhandSettings.loadFailed'))
  } finally {
    // 被更新的 reload 取代时不得复位 reloading（它的归属已经是新那次 reload）
    if (gen === reloadGeneration) reloading.value = false
  }
}

async function loadImageRetention(): Promise<void> {
  try {
    const settings = await getSecondhandOrderImageRetentionSettings()
    imageRetentionDays.value = settings.retentionDays
    imageRetentionConfigured.value = settings.configured
    imageRetentionRevision.value = settings.revision
    imageRetentionLoadFailed.value = false
  } catch {
    imageRetentionDays.value = undefined
    imageRetentionRevision.value = undefined
    imageRetentionConfigured.value = false
    imageRetentionLoadFailed.value = true
  }
}

async function saveImageRetention(): Promise<void> {
  if (imageRetentionBusy.value || imageRetentionLoadFailed.value || imageRetentionRevision.value === undefined) return
  if (imageRetentionReason.value.trim().length < 2) {
    await ElMessageBox.alert(t('admin.v2.secondhandSettings.reasonMissing'),
      t('admin.v2.secondhandSettings.orderImageRetentionSaveFailedTitle'))
    return
  }
  const days = imageRetentionDays.value
  if (days === undefined || !Number.isInteger(days) || days < 0 || days > 3650) return
  imageRetentionBusy.value = true
  try {
    const saved = await updateSecondhandOrderImageRetentionSettings({
      retentionDays: days, expectedRevision: imageRetentionRevision.value, reason: imageRetentionReason.value.trim(),
    })
    imageRetentionDays.value = saved.retentionDays
    imageRetentionRevision.value = saved.revision
    imageRetentionConfigured.value = saved.configured
    imageRetentionReason.value = ''
    ElMessage.success(t('admin.v2.secondhandSettings.orderImageRetentionSaved'))
  } catch (cause) {
    if (isConflict(cause)) {
      await loadImageRetention()
      await ElMessageBox.alert(t('admin.v2.secondhandSettings.conflictReloaded'),
        t('admin.v2.secondhandSettings.conflictReloadedTitle'))
      return
    }
    await ElMessageBox.alert(errorTextOf(cause, t('admin.v2.secondhandSettings.orderImageRetentionSaveFailed')),
      t('admin.v2.secondhandSettings.orderImageRetentionSaveFailedTitle'))
  } finally {
    imageRetentionBusy.value = false
  }
}

async function loadSaleCategories(generation: number): Promise<void> {
  saleCategoriesLoading.value = true
  saleCategoriesFailed.value = false
  try {
    const result = await listSecondhandCategories({ skipCache: true })
    if (generation === reloadGeneration) saleCategories.value = result.items
  } catch {
    if (generation === reloadGeneration) saleCategoriesFailed.value = true
  } finally {
    if (generation === reloadGeneration) saleCategoriesLoading.value = false
  }
}

async function loadLegacyNoticePolicy(): Promise<void> {
  try {
    const value = await getSecondhandLegacyNoticePolicy()
    legacyNoticePolicy.value = {
      enabled: value.enabled, reminderIntervalHours: value.reminderIntervalHours,
      maxReminderCount: value.maxReminderCount, responseWindowDays: value.responseWindowDays,
      overdueAction: value.overdueAction,
    }
    legacyNoticeRevision.value = value.revision
    legacyNoticeConfigured.value = value.configured
    legacyNoticeLoadFailed.value = false
  } catch {
    legacyNoticeRevision.value = undefined
    legacyNoticeConfigured.value = false
    legacyNoticeLoadFailed.value = true
  }
}

async function saveLegacyNoticePolicy(): Promise<void> {
  if (legacyNoticeBusy.value || legacyNoticeLoadFailed.value || legacyNoticeRevision.value === undefined) return
  if (legacyNoticeReason.value.trim().length < 4) {
    await ElMessageBox.alert(t('admin.v2.secondhandSettings.reasonHint'),
      t('admin.v2.secondhandSettings.reasonMissing'))
    return
  }
  const value = legacyNoticePolicy.value
  const expected = legacyNoticeRevision.value
  if (!Number.isInteger(value.reminderIntervalHours) || value.reminderIntervalHours < 1 || value.reminderIntervalHours > 720
      || !Number.isInteger(value.maxReminderCount) || value.maxReminderCount < 1 || value.maxReminderCount > 10
      || !Number.isInteger(value.responseWindowDays) || value.responseWindowDays < 1 || value.responseWindowDays > 365) {
    await ElMessageBox.alert(t('admin.v2.secondhandSettings.legacyNoticeInvalid'),
      t('admin.v2.secondhandSettings.legacyNoticeInvalidTitle'))
    return
  }
  legacyNoticeBusy.value = true
  try {
    const body: SecondhandLegacyNoticePolicyUpdateRequest = {
      ...value, expectedVersion: expected, reason: legacyNoticeReason.value.trim(),
    }
    const saved = await updateSecondhandLegacyNoticePolicy(body)
    legacyNoticePolicy.value = {
      enabled: saved.enabled, reminderIntervalHours: saved.reminderIntervalHours,
      maxReminderCount: saved.maxReminderCount, responseWindowDays: saved.responseWindowDays,
      overdueAction: saved.overdueAction,
    }
    legacyNoticeRevision.value = saved.revision
    legacyNoticeConfigured.value = saved.configured
    legacyNoticeReason.value = ''
    ElMessage.success(t('admin.v2.secondhandSettings.legacyNoticeSaved'))
  } catch (cause) {
    if (isConflict(cause)) {
      await loadLegacyNoticePolicy()
      await ElMessageBox.alert(t('admin.v2.secondhandSettings.conflictReloaded'),
        t('admin.v2.secondhandSettings.conflictReloadedTitle'))
      return
    }
    await ElMessageBox.alert(errorTextOf(cause, t('admin.v2.secondhandSettings.legacyNoticeSaveFailed')),
      t('admin.v2.secondhandSettings.legacyNoticeSaveFailedTitle'))
  } finally {
    legacyNoticeBusy.value = false
  }
}

/** 读售后冻结天数：读失败不改默认值（fail-closed：读不到就保持"未配置"，保存时服务端再校验）。 */
async function loadHold(): Promise<void> {
  try {
    const hold = await getSecondhandPayoutHoldSettings()
    holdDays.value = hold.holdDays
    holdConfigured.value = hold.configured
    holdRevision.value = hold.revision
    holdLoadFailed.value = false
  } catch {
    // 不把错误塞进页面级 errorText（那只在 phase=error 时渲染），改用卡内告警
    holdDays.value = undefined
    holdRevision.value = undefined
    holdConfigured.value = false
    holdLoadFailed.value = true
  }
}

/** 保存售后冻结天数：理由必填（与服务端同门槛 4 字），只影响之后确认收货的单。 */
async function saveHold(): Promise<void> {
  if (holdBusy.value || holdLoadFailed.value || holdRevision.value === undefined) return
  if (holdReason.value.trim().length < 4) {
    await ElMessageBox.alert(t('admin.v2.secondhandSettings.reasonHint'),
      t('admin.v2.secondhandSettings.reasonMissing'))
    return
  }
  const days = holdDays.value
  const expected = holdRevision.value
  if ((days === null || days === undefined) || !Number.isInteger(days) || days < 0 || days > 30 || expected === undefined) {
    await ElMessageBox.alert(t('admin.v2.secondhandSettings.holdDaysInvalid'),
      t('admin.v2.secondhandSettings.holdDaysInvalidTitle'))
    return
  }
  holdBusy.value = true
  try {
    const saved = await updateSecondhandPayoutHoldSettings({
      holdDays: days, expectedVersion: expected, reason: holdReason.value.trim(),
    })
    holdDays.value = saved.holdDays
    holdRevision.value = saved.revision
    holdConfigured.value = saved.configured
    holdReason.value = ''
    ElMessage.success(t('admin.v2.secondhandSettings.payoutHoldSaved'))
  } catch (cause) {
    if (isConflict(cause)) {
      // 版本已过期：先把服务端最新基线拉回来，否则弹窗里留着旧值，下一次保存必再撞 409
      await loadHold()
      await ElMessageBox.alert(t('admin.v2.secondhandSettings.conflictReloaded'),
        t('admin.v2.secondhandSettings.conflictReloadedTitle'))
      return
    }
    await ElMessageBox.alert(errorTextOf(cause, t('admin.v2.secondhandSettings.payoutHoldSaveFailed')),
      t('admin.v2.secondhandSettings.payoutHoldSaveFailedTitle'))
  } finally {
    holdBusy.value = false
  }
}

/** 读议价时限：读失败不改默认值（fail-closed：读不到就保持"未配置"，保存时服务端再校验）。 */
async function loadTiming(): Promise<void> {
  try {
    const timing = await getSecondhandTradeTiming()
    offerTtlHours.value = timing.offerTtlHours
    acceptedTtlHours.value = timing.acceptedTtlHours
    timingConfigured.value = timing.configured
    timingRevision.value = timing.revision
    timingLoadFailed.value = false
  } catch {
    offerTtlHours.value = undefined
    acceptedTtlHours.value = undefined
    timingRevision.value = undefined
    timingConfigured.value = false
    timingLoadFailed.value = true
  }
}

/** 保存议价时限：理由必填（与服务端同门槛 4 字），只影响之后发出的报价。 */
async function saveTiming(): Promise<void> {
  if (timingBusy.value || timingLoadFailed.value || timingRevision.value === undefined) return
  if (timingReason.value.trim().length < 4) {
    await ElMessageBox.alert(t('admin.v2.secondhandSettings.reasonHint'),
      t('admin.v2.secondhandSettings.reasonMissing'))
    return
  }
  const offerHours = offerTtlHours.value
  const acceptedHours = acceptedTtlHours.value
  const expected = timingRevision.value
  if ((offerHours === null || offerHours === undefined) || (acceptedHours === null || acceptedHours === undefined) || expected === undefined
      || !Number.isInteger(offerHours) || offerHours < 1 || offerHours > 72
      || !Number.isInteger(acceptedHours) || acceptedHours < 1 || acceptedHours > 24) {
    await ElMessageBox.alert(t('admin.v2.secondhandSettings.tradeTimingInvalid'),
      t('admin.v2.secondhandSettings.tradeTimingInvalidTitle'))
    return
  }
  timingBusy.value = true
  try {
    const saved = await updateSecondhandTradeTiming({
      offerTtlHours: offerHours, acceptedTtlHours: acceptedHours, expectedVersion: expected,
      reason: timingReason.value.trim(),
    })
    offerTtlHours.value = saved.offerTtlHours
    acceptedTtlHours.value = saved.acceptedTtlHours
    timingRevision.value = saved.revision
    timingConfigured.value = saved.configured
    timingReason.value = ''
    ElMessage.success(t('admin.v2.secondhandSettings.tradeTimingSaved'))
  } catch (cause) {
    if (isConflict(cause)) {
      await loadTiming()
      await ElMessageBox.alert(t('admin.v2.secondhandSettings.conflictReloaded'),
        t('admin.v2.secondhandSettings.conflictReloadedTitle'))
      return
    }
    await ElMessageBox.alert(errorTextOf(cause, t('admin.v2.secondhandSettings.tradeTimingSaveFailed')),
      t('admin.v2.secondhandSettings.tradeTimingSaveFailedTitle'))
  } finally {
    timingBusy.value = false
  }
}

/** 读交易节点时限：读失败不改默认值（fail-closed：读不到就保持"未配置"，保存时服务端再校验）。 */
async function loadNodes(): Promise<void> {
  try {
    const nodes = await getSecondhandTradeNodes()
    autoReleaseGraceDays.value = nodes.autoReleaseGraceDays
    evidenceHours.value = nodes.evidenceHours
    giftClaimHours.value = nodes.giftClaimHours
    checkoutQuoteMinutes.value = nodes.checkoutQuoteMinutes
    nodeConfigured.value = nodes.configured
    nodeRevision.value = nodes.revision
    nodeLoadFailed.value = false
  } catch {
    autoReleaseGraceDays.value = undefined
    evidenceHours.value = undefined
    giftClaimHours.value = undefined
    checkoutQuoteMinutes.value = undefined
    nodeRevision.value = undefined
    nodeConfigured.value = false
    nodeLoadFailed.value = true
  }
}

/** 保存交易节点时限：理由必填（与服务端同门槛 4 字）；只影响之后到期的判定与新立案件。 */
async function saveNodes(): Promise<void> {
  if (nodeBusy.value || nodeLoadFailed.value || nodeRevision.value === undefined) return
  if (nodeReason.value.trim().length < 4) {
    await ElMessageBox.alert(t('admin.v2.secondhandSettings.reasonHint'),
      t('admin.v2.secondhandSettings.reasonMissing'))
    return
  }
  const graceDays = autoReleaseGraceDays.value
  const hours = evidenceHours.value
  const claimHours = giftClaimHours.value
  const quoteMinutes = checkoutQuoteMinutes.value
  const expected = nodeRevision.value
  if ((graceDays === null || graceDays === undefined) || (hours === null || hours === undefined) || (claimHours === null || claimHours === undefined) || expected === undefined
      || !Number.isInteger(graceDays) || graceDays < 1 || graceDays > 30
      || !Number.isInteger(hours) || hours < 1 || hours > 168
      || !Number.isInteger(claimHours) || claimHours < 1 || claimHours > 168
      || quoteMinutes === null || quoteMinutes === undefined
      || !Number.isInteger(quoteMinutes) || quoteMinutes < 1 || quoteMinutes > 60) {
    await ElMessageBox.alert(t('admin.v2.secondhandSettings.tradeNodesInvalid'),
      t('admin.v2.secondhandSettings.tradeNodesInvalidTitle'))
    return
  }
  nodeBusy.value = true
  try {
    const saved = await updateSecondhandTradeNodes({
      autoReleaseGraceDays: graceDays, evidenceHours: hours, giftClaimHours: claimHours,
      checkoutQuoteMinutes: quoteMinutes, expectedVersion: expected,
      reason: nodeReason.value.trim(),
    })
    autoReleaseGraceDays.value = saved.autoReleaseGraceDays
    evidenceHours.value = saved.evidenceHours
    giftClaimHours.value = saved.giftClaimHours
    checkoutQuoteMinutes.value = saved.checkoutQuoteMinutes
    nodeRevision.value = saved.revision
    nodeConfigured.value = saved.configured
    nodeReason.value = ''
    ElMessage.success(t('admin.v2.secondhandSettings.tradeNodesSaved'))
  } catch (cause) {
    if (isConflict(cause)) {
      await loadNodes()
      await ElMessageBox.alert(t('admin.v2.secondhandSettings.conflictReloaded'),
        t('admin.v2.secondhandSettings.conflictReloadedTitle'))
      return
    }
    await ElMessageBox.alert(errorTextOf(cause, t('admin.v2.secondhandSettings.tradeNodesSaveFailed')),
      t('admin.v2.secondhandSettings.tradeNodesSaveFailedTitle'))
  } finally {
    nodeBusy.value = false
  }
}

function addPlan(): void {
  form.value.plans.push({ planCode: 'MONTHLY', enabled: true, priceAmountMinor: 800, bonusQuota: 10, durationDays: 30 })
}

function removePlan(index: number): void {
  form.value.plans.splice(index, 1)
}

function channelTaken(channel: string, index: number): boolean {
  return form.value.feePolicy.channelFeeRules.some((rule, i) => i !== index && rule.channel === channel)
}

function addChannelFeeRule(): void {
  const channel = CHANNELS.find((candidate) => !form.value.feePolicy.channelFeeRules.some((row) => row.channel === candidate))
  if (!channel) return
  form.value.feePolicy.channelFeeRules.push({ channel, enabled: false, rateBps: 0, fixedCostMinor: 0,
    feeBasis: 'PRE_CHANNEL_CHARGE', buyerShareBps: 0, sellerShareBps: 0, platformShareBps: 10000,
    minimumPlatformMarginMinor: 0 })
}

/** 该键是否已被别的行占用：下拉里置灰，避免选到重复键（服务端也会拒）。 */
function templateKeyTaken(key: string, index: number): boolean {
  return form.value.templates.some((row, i) => i !== index && row.templateKey === key)
}

/** 新增覆盖默认落在第一个还没用过的真实模板键上，而不是过去那个永远匹配不到的 `secondhand.order.`。 */
function addTemplate(): void {
  const unused = TEMPLATE_KEYS.find((key) => !form.value.templates.some((row) => row.templateKey === key))
  form.value.templates.push({ templateKey: unused ?? TEMPLATE_KEYS[0], title: '', body: '' })
}

async function save(): Promise<void> {
  if (busy.value) return
  if (reason.value.trim().length < 4) {
    await ElMessageBox.alert(t('admin.v2.secondhandSettings.reasonHint'), t('admin.v2.secondhandSettings.reasonMissing'))
    return
  }
  const invalidCampaignSubsidy = form.value.campaigns.some(({ subsidy }) => {
    if (!subsidy) return false
    const amounts = [subsidy.totalBudgetMinor, subsidy.discountValue, subsidy.perOrderCapMinor, subsidy.perBuyerCapMinor]
    if (subsidy.currency !== 'CNY' || amounts.some((amount) => !Number.isSafeInteger(amount) || amount < 0)
        || (subsidy.discountType !== 'FIXED' && subsidy.discountType !== 'PERCENT_BPS')) return true
    return subsidy.enabled && (subsidy.totalBudgetMinor <= 0 || subsidy.discountValue <= 0
      || subsidy.perOrderCapMinor <= 0 || subsidy.perBuyerCapMinor <= 0
      || (subsidy.discountType === 'PERCENT_BPS' && subsidy.discountValue > 10000))
  })
  if (invalidCampaignSubsidy) {
    await ElMessageBox.alert(t('admin.v2.secondhandCampaigns.subsidyInvalid'),
      t('admin.v2.secondhandCampaigns.subsidyInvalidTitle'))
    return
  }
  const days = form.value.retentionDays
  if (!Number.isInteger(days) || days < IM_RETENTION_MIN || days > IM_RETENTION_MAX) {
    await ElMessageBox.alert(t('admin.v2.secondhandSettings.imRetentionInvalid', { min: IM_RETENTION_MIN, max: IM_RETENTION_MAX }),
      t('admin.v2.secondhandSettings.imRetentionInvalidTitle'))
    return
  }
  const consultationCooldown = form.value.consultationFollowUpCooldownSeconds
  if (!Number.isInteger(consultationCooldown) || consultationCooldown < 0
      || consultationCooldown > CONSULTATION_COOLDOWN_MAX) {
    await ElMessageBox.alert(t('admin.v2.secondhandSettings.consultationCooldownHint'),
      t('admin.v2.secondhandSettings.consultationCooldownLabel'))
    return
  }
  const firstContactLimit = form.value.consultationFirstContactDailyLimit
  if (!Number.isInteger(firstContactLimit) || firstContactLimit < 0 || firstContactLimit > FIRST_CONTACT_DAILY_LIMIT_MAX) {
    await ElMessageBox.alert(t('admin.v2.secondhandSettings.firstContactDailyLimitHint'),
      t('admin.v2.secondhandSettings.firstContactDailyLimitLabel'))
    return
  }
  // 毕业季起止时间跨字段校验（2026-11-15 补齐）：两侧都填时结束不得早于开始——
  // 此前只能靠服务端 400 兜底，管理员要凭 alert 才知道哪边填反了。
  const startsAt = form.value.graduationStartsAt
  const endsAt = form.value.graduationEndsAt
  if (startsAt && endsAt && new Date(endsAt).getTime() < new Date(startsAt).getTime()) {
    await ElMessageBox.alert(t('admin.v2.secondhandSettings.graduationRangeInvalid'),
      t('admin.v2.secondhandSettings.graduationRangeInvalidTitle'))
    return
  }
  const photoReview = form.value.photoReview
  if (photoReviewRows.value.some(({ rule }) => !Number.isInteger(rule.windowHours)
      || rule.windowHours < 1 || rule.windowHours > 168
      || !Number.isInteger(rule.sampleLimit) || rule.sampleLimit < 1 || rule.sampleLimit > 100
      || !Number.isInteger(rule.minimumMatches ?? 1) || (rule.minimumMatches ?? 1) < 1
      || (rule.minimumMatches ?? 1) > rule.sampleLimit
      || rule.bundleExclusionPhrases?.some(phrase => !phrase.trim() || phrase.length > 20 || phrase !== phrase.trim()))) {
    await ElMessageBox.alert(t('admin.v2.secondhandSettings.photoReviewInvalid'))
    return
  }
  const lowPriceReview = form.value.lowPriceReview
  if (lowPriceReviewRows.value.some(({ rule }) => !Number.isInteger(rule.thresholdMinor)
      || rule.thresholdMinor < 1 || rule.thresholdMinor > 100000000
      || rule.fullSetPhrases.length > 10
      || rule.fullSetPhrases.some((phrase) => phrase.trim().length === 0 || phrase.length > 20))) {
    await ElMessageBox.alert(t('admin.v2.secondhandSettings.lowPriceReviewInvalid'))
    return
  }
  const op = form.value.operational
  const quietHours = op.marketingQuietHours
  const timeOfDay = /^(?:[01][0-9]|2[0-3]):[0-5][0-9]$/
  if (!timeOfDay.test(quietHours.startsAt) || !timeOfDay.test(quietHours.endsAt)
      || (quietHours.enabled && quietHours.startsAt === quietHours.endsAt)) {
    await ElMessageBox.alert(t('admin.v2.secondhandSettings.marketingQuietHoursInvalid'))
    return
  }
  const { featuredCount, sellerWindow, sellerCap } = op.homeDisplay
  if (!Number.isInteger(featuredCount) || featuredCount < 0 || featuredCount > 20
      || !Number.isInteger(sellerWindow) || sellerWindow < 1 || sellerWindow > 50
      || !Number.isInteger(sellerCap) || sellerCap < 0 || sellerCap > sellerWindow) {
    await ElMessageBox.alert(t('admin.v2.secondhandSettings.homeDisplayInvalid'))
    return
  }
  const searchAliases = op.searchAliases
  const aliasTerms = searchAliases.rules.map((rule) => rule.alias.normalize('NFKC').trim().toLowerCase().replace(/ +/g, ' '))
  if (aliasTerms.length > MAX_SEARCH_ALIASES || new Set(aliasTerms).size !== aliasTerms.length
      || aliasTerms.some((term) => term.length === 0 || term.length > 64)
      || searchAliases.rules.some((rule) => !rule.value.trim() || rule.value.trim().length > 64
        || (rule.kind === 'CATEGORY' && !/^[A-Z][A-Z0-9_]{0,31}$/.test(rule.value))
        || (!!rule.expiresAt && Number.isNaN(Date.parse(rule.expiresAt))))) {
    await ElMessageBox.alert(t('admin.v2.secondhandSettings.searchAliasInvalid'))
    return
  }
  const reservationLimit = op.buyerReservationLimit
  const cancellationCooldown = op.buyerCancellationCooldownMinutes
  const daily = op.wantControls.dailyLimit
  const priceMax = op.publishBounds.priceMaxAmountMinor
  const supportResponseHours = op.supportResponseHours
  const supportResolutionHours = op.supportResolutionHours
  const invalidReminder = [op.saleReminder, ...op.saleReminder.categories.map((entry) => entry.rule)]
    .some((rule) => reminderFields.some(({ key, max }) => !Number.isInteger(rule[key]) || rule[key] < 1 || rule[key] > max))
  if ((!op.wantControls.unlimited && (daily === null || daily === undefined || !Number.isInteger(daily) || daily < 1 || daily > 1000))
      || (priceMax !== null && priceMax !== undefined && (!Number.isInteger(priceMax) || priceMax < op.publishBounds.priceMinAmountMinor))
      || reservationLimit === undefined || !Number.isInteger(reservationLimit) || reservationLimit < 0 || reservationLimit > 1000
      || cancellationCooldown === undefined || !Number.isInteger(cancellationCooldown) || cancellationCooldown < 0 || cancellationCooldown > 1440
      || invalidReminder) {
    await ElMessageBox.alert(t('admin.v2.secondhandSettings.operationalInvalid'),
      t('admin.v2.secondhandSettings.operationalInvalidTitle'))
    return
  }
  if (!Number.isInteger(supportResponseHours) || supportResponseHours < 1 || supportResponseHours > 720) {
    await ElMessageBox.alert(t('admin.v2.secondhandSettings.supportResponseHoursInvalid'))
    return
  }
  if (!Number.isInteger(supportResolutionHours) || supportResolutionHours < 1 || supportResolutionHours > 1440) {
    await ElMessageBox.alert(t('admin.v2.secondhandSettings.supportResolutionHoursInvalid'))
    return
  }
  // 模板键必须在真实发送清单里，否则保存成功也不会被任何通知读到——本地先拦，服务端再拦一道。
  const unknownKeys = form.value.templates
    .map((row) => row.templateKey)
    .filter((key) => !(TEMPLATE_KEYS as readonly string[]).includes(key))
  if (unknownKeys.length > 0) {
    await ElMessageBox.alert(
      t('admin.v2.secondhandSettings.templateKeyUnknown', { keys: listJoin(unknownKeys) }),
      t('admin.v2.secondhandSettings.templateKeyUnknownTitle'))
    return
  }
  // 关掉"到期销毁"是明确的合规决定，不是顺手一点的开关：二次确认把后果讲清楚再落库。
  if (!form.value.destroyEnabled) {
    const acknowledged = await ElMessageBox.confirm(
      t('admin.v2.secondhandSettings.imDestroyOffConfirm'), t('admin.v2.secondhandSettings.imDestroyOffConfirmTitle'),
      { type: 'warning' },
    ).then(() => true).catch(() => false)
    if (!acknowledged) return
  }
  // 取消必须走 .catch(() => false)：裸 await 的话 ElMessageBox 取消即 reject，
  // 成为一个未处理的 Promise 拒绝（本仓范式见 security/roles 两页与 errand 的 boxConfirm）。
  const confirmed = await ElMessageBox.confirm(
    t('admin.v2.secondhandSettings.saveConfirm', { current: version.value, next: version.value + 1 }),
    t('admin.v2.secondhandSettings.saveConfirmTitle'), { type: 'warning' },
  ).then(() => true).catch(() => false)
  if (!confirmed) return
  busy.value = true
  try {
    const body: SecondhandGlobalSettingsUpdateRequest = {
      expectedVersion: version.value,
      reason: reason.value.trim(),
      quota: {
        freeListingQuota: form.value.freeListingQuota,
        freeUnlimited: form.value.freeUnlimited,
        membershipTriggerEnabled: form.value.membershipTriggerEnabled,
      },
      membership: {
        plans: form.value.plans.map((plan) => ({
          planCode: plan.planCode as 'MONTHLY' | 'QUARTERLY' | 'SEMESTER' | 'YEARLY',
          enabled: plan.enabled,
          priceAmountMinor: plan.priceAmountMinor,
          currency: 'CNY',
          bonusQuota: plan.bonusQuota,
          durationDays: plan.durationDays,
        })),
      },
      feePolicy: { ...form.value.feePolicy },
      graduationSeason: {
        enabled: form.value.graduationEnabled,
        ...(form.value.graduationStartsAt ? { startsAt: form.value.graduationStartsAt } : {}),
        ...(form.value.graduationEndsAt ? { endsAt: form.value.graduationEndsAt } : {}),
        quota: form.value.graduationQuota,
        unlimited: form.value.graduationUnlimited,
        title: form.value.graduationTitle,
        announcement: form.value.graduationAnnouncement,
      },
      campaigns: form.value.campaigns,
      handoffPolicy: { enabled: form.value.handoffPolicy.enabled,
        categoryCodes: [...form.value.handoffPolicy.categoryCodes] },
      imRetention: {
        retentionDays: days,
        destroyEnabled: form.value.destroyEnabled,
        consultationFollowUpCooldownSeconds: consultationCooldown,
        consultationFirstContactDailyLimit: firstContactLimit,
      },
      moderation: {
        reviewEnabled: form.value.reviewEnabled,
        photoReview,
        lowPriceReview,
      },
      expiryHandling: {
        overQuotaStrategy: form.value.overQuotaStrategy as 'KEEP_ALL' | 'DELIST_OLDEST',
        keepRecentN: form.value.keepRecentN,
      },
      notificationTemplates: form.value.templates,
      operational: {
        restockNoticeEnabled: op.restockNoticeEnabled,
        priceDropNoticeEnabled: op.priceDropNoticeEnabled,
        marketingQuietHours: { ...op.marketingQuietHours },
        supportResponseHours: op.supportResponseHours,
        supportResolutionHours: op.supportResolutionHours,
        exclusiveOffersEnabled: op.exclusiveOffersEnabled,
        homeDisplay: { ...op.homeDisplay },
        searchAliases: {
          enabled: searchAliases.enabled,
          rules: searchAliases.rules.map((rule) => ({ ...rule, alias: rule.alias.trim(), value: rule.value.trim() })),
        },
        buyerReservationLimit: reservationLimit,
        buyerCancellationCooldownMinutes: cancellationCooldown,
        freeGiftPolicy: { ...op.freeGiftPolicy },
        saleReminder: { ...op.saleReminder },
        sellerCountPolicy: { ...op.sellerCountPolicy },
        // 兼容旧设置契约；二手信用计分已停用，不允许运营表单重新开启。
        creditRewards: { completedDelta: 2, arbitrationLossDelta: -10, ruleVersion: 1 },
        wantControls: { ...op.wantControls, dailyLimit: op.wantControls.unlimited ? null : daily },
        reviewSla: { reviewSlaHours: op.reviewSla.reviewSlaHours },
        publishBounds: { ...op.publishBounds, priceMaxAmountMinor: priceMax },
      },
    }
    applyView(await updateSecondhandGlobalSettings(body))
    reason.value = ''
    await ElMessageBox.alert(t('admin.v2.secondhandSettings.savedToast', { version: version.value }), t('admin.v2.secondhandSettings.savedTitle'))
  } catch (cause) {
    if (isConflict(cause)) {
      // 全局设置 409：整页基线（version + 四张卡）一起重读，避免只刷一角、其余卡仍拿旧 revision 撞锁
      await reload()
      await ElMessageBox.alert(t('admin.v2.secondhandSettings.conflictReloaded'),
        t('admin.v2.secondhandSettings.conflictReloadedTitle'))
      return
    }
    await ElMessageBox.alert(errorTextOf(cause, t('admin.v2.secondhandSettings.saveFailedToast')), t('admin.v2.secondhandSettings.saveFailedTitle'))
  } finally {
    busy.value = false
  }
}

onMounted(() => { void reload() })

defineExpose({ phase, errorText, version, form, reason, reload, reloading, save, previewSellerCount,
  feePreviewInputs, previewChannelFee,
  addPlan, removePlan, addTemplate, addPhotoReviewCategory,
  templateKeyTaken, holdDays, holdRevision, holdConfigured, holdLoadFailed, holdReason, saveHold,
  imageRetentionDays, imageRetentionRevision, imageRetentionConfigured, imageRetentionLoadFailed,
  imageRetentionReason, saveImageRetention,
  offerTtlHours, acceptedTtlHours, timingRevision, timingConfigured, timingLoadFailed, timingReason, saveTiming,
  autoReleaseGraceDays, evidenceHours, giftClaimHours, checkoutQuoteMinutes, nodeRevision, nodeConfigured, nodeLoadFailed,
  nodeReason, saveNodes, legacyNoticePolicy, legacyNoticeRevision, legacyNoticeConfigured,
  legacyNoticeLoadFailed, legacyNoticeReason, saveLegacyNoticePolicy })
</script>

<style scoped>
.v2-sh-settings__bar {
  display: flex;
  justify-content: space-between;
  align-items: center;
}
.v2-sh-settings__title {
  font-weight: 600;
}
.v2-sh-settings__version {
  margin-right: 12px;
}
.v2-sh-settings__note {
  margin-bottom: 16px;
}
.v2-sh-settings__phase {
  padding: 48px 0;
  text-align: center;
}
.v2-sh-settings__phase--error {
  color: var(--feige-danger-text);
}
.v2-sh-settings__im-policy {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 8px;
}
.v2-sh-settings__days {
  width: 140px;
}
.v2-sh-settings__unit {
  margin-left: 8px;
  color: var(--feige-text-secondary);
}
.v2-sh-settings__hint {
  margin-left: 12px;
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-sh-settings__sale-select { width: min(100%, 260px); }
.v2-sh-settings__sale-category { margin: 0 0 12px; padding: 12px; border: 1px solid var(--el-border-color); }
.v2-sh-settings__seller-preview {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  min-width: 0;
}
.v2-sh-settings__seller-preview .v2-sh-settings__hint {
  margin-left: 0;
  overflow-wrap: anywhere;
}
.v2-sh-settings__template-hint {
  margin: 0 0 8px;
}
.v2-sh-settings__add {
  margin-top: 8px;
}
.v2-sh-settings__actions {
  margin-top: 8px;
}
</style>
