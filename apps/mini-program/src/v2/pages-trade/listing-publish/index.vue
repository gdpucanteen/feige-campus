<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-listing">
    <!-- ══════ 顶部壳（低代码可配区） start ══════ -->
    <!-- 公共页头：H5 全局返回栏对这页退让，否则上下两行标题；发布键沉到底栏，取消放右槽 -->
    <FeigeTopbar
      :title="relisting ? relistLabel : editing ? t('mini.tpl.edit-listing') : t('mini.profile.publishSecondhand')"
      fallback="/v2/pages/feed/index"
    >
      <template #right>
        <text class="v2-listing__cancel" @tap="cancelCompose">{{ t('mini.common.cancel') }}</text>
      </template>
    </FeigeTopbar>
    <view v-if="sessionChanged" class="v2-listing__notice v2-listing__notice--error">
      <text class="v2-listing__error">{{ t('mini.listingPublish.sessionChanged') }}</text>
    </view>
    <template v-else>
    <!-- 顶部运营位：二手发布页公告 / 规则提示，由后台按 listing-publish-slot 配置；未发布为空。 -->
    <LowcodeShell page-key="listing-publish-slot" />
    <!-- ══════ 顶部壳 end ══════ -->

    <!-- ══════ 业务芯（硬编码） start ══════ -->
    <!-- 编辑模式（#2）：以服务端商品为真源回填表单；发布资格闸门不适用于编辑 -->
    <view v-if="editing" class="v2-listing__notice">
      <text v-if="relisting && editBaseline" class="v2-listing__notice-title">{{ editBaseline.title }}</text>
      <template v-else-if="!relisting">
        <text class="v2-listing__notice-title">{{ t('mini.listingPublish.editingTitle') }}</text>
        <text class="v2-listing__hint">{{ t('mini.listingPublish.editingHint') }}</text>
      </template>
      <text v-if="editState === 'loading'" class="v2-listing__hint">{{ t('mini.listingPublish.loadingListing') }}</text>
      <template v-else-if="editState === 'error'">
        <text class="v2-listing__error">{{ editError }}</text>
        <button class="v2-listing__pill-btn" @tap="loadForEdit">{{ t('mini.common.retry') }}</button>
      </template>
      <!-- 409：商品在别的端被改过。锁住保存，明确告知重载会丢弃本地改动，由用户自己点 -->
      <template v-else-if="editConflict">
        <text class="v2-listing__error">{{ t('mini.listingPublish.editConflictHint') }}</text>
        <button class="v2-listing__pill-btn" @tap="reloadEditConflict">{{ t('mini.listingPublish.editConflictReload') }}</button>
      </template>
    </view>

    <template v-else>
    <!-- 发布资格闸门（V41）：认证与额度全部服务端口径，前端只渲染与引导 -->
    <view v-if="policyError" class="v2-listing__notice v2-listing__notice--error">
      <text class="v2-listing__error">{{ policyError }}</text>
      <button v-if="policyRemedy" class="v2-listing__pill-btn v2-listing__policy-remedy" @tap="openRemedy(policyRemedy)">{{ policyRemedy.label }}</button>
      <button v-else class="v2-listing__pill-btn" @tap="loadPolicy">{{ t('mini.common.retry') }}</button>
    </view>
    <view v-else-if="policy && (policy.publishEnabled === false || !policy.canPublish)" class="v2-listing__notice">
      <text class="v2-listing__notice-title">{{ policyGateTitle }}</text>
      <text class="v2-listing__hint">{{ policyGateHint }}</text>
      <button v-if="policy.reasonCode === 'NOT_CERTIFIED'" class="v2-listing__cta-btn" @tap="goVerification">{{ t('mini.tpl.verify-student-status') }}</button>
      <button v-if="policy.reasonCode === 'MEMBERSHIP_REQUIRED'" class="v2-listing__cta-btn" @tap="goMembership">{{ t('mini.tpl.view-membership-benefits') }}</button>
    </view>
    <view v-else-if="policy" class="v2-listing__notice">
      <!-- 额度行 quotaSummary 的 p3 已拼过「· 毕业季标题」，这里若再单独渲染标题，
           同一串活动名会连续出现两次（7.补.81 实拍）。公告文案仍独立一行。 -->
      <text class="v2-listing__hint">{{ quotaSummary }}</text>
      <text v-if="policy.quota.graduationSeasonActive && policy.quota.graduationAnnouncement" class="v2-listing__hint">{{ policy.quota.graduationAnnouncement }}</text>
      <!-- 审核预提示（2026-11-15 外显补齐）：开启审核的校园，发布后进 REVIEWING 等管理员通过才上架；
           此前只在上架/提交 toast 里事后说，用户不知道为什么"发布成功"了却搜不到。 -->
      <text v-if="policy.reviewRequired" class="v2-listing__hint">{{ t('mini.secondhandV2.reviewRequiredHint') }}</text>
    </view>
    <view v-else class="v2-listing__notice">
      <text class="v2-listing__hint">{{ t('mini.tpl.verifying-student-status-and-listing-quota') }}</text>
    </view>
    </template>

    <view v-if="!editing || editState === 'ready'" class="v2-listing__panel">
      <!-- 图片（闲鱼式发布流：先图后文，第一张即封面；Threads/IG 缩略图网格口径） -->
      <view class="v2-listing__section-head">
        <text class="v2-listing__label">{{ t('mini.tpl.images') }}</text>
        <text class="v2-listing__counter">{{ imageTiles.length }}/{{ IMAGE_MAX_COUNT }}</text>
      </view>
      <view class="v2-listing__media">
        <view v-for="(tile, index) in imageTiles" :key="tile.key" class="v2-listing__media-item">
          <FeigeImage v-if="tile.path" class="v2-listing__media-thumb" :src="tile.path" mode="aspectFill" />
          <view v-else class="v2-listing__media-thumb v2-listing__media-thumb--placeholder">
            <text>{{ t('mini.tpl.uploaded') }}</text>
          </view>
          <view v-if="index === 0" class="v2-listing__media-cover">{{ t('mini.tpl.cover') }}</view>
          <view v-if="tile.status === 'uploading'" class="v2-listing__media-mask">
            <view class="feige-spinner v2-listing__media-spinner" />
          </view>
          <view v-else-if="tile.status === 'failed'" class="v2-listing__media-mask" @tap="retryOne(index)">
            <text>{{ t('mini.tpl.failed-retry') }}</text>
          </view>
          <view class="v2-listing__media-remove-hit feige-press" @tap="removeImage(index)">
            <view class="v2-listing__media-remove"><text>×</text></view>
          </view>
        </view>
        <view
          v-if="imageTiles.length < IMAGE_MAX_COUNT"
          class="v2-listing__media-item v2-listing__media-add"
          @tap="pickFromAlbum"
        >
          <text class="v2-listing__media-plus">＋</text>
          <text class="v2-listing__media-add-label">{{ t('mini.tpl.album') }}</text>
        </view>
        <!-- 拍照与相册并列成同一形制的虚线方块：原先它是网格下方一行孤立的小字链，
             看着像散落的标签，也没能传达"这里可以点" -->
        <view
          v-if="imageTiles.length < IMAGE_MAX_COUNT"
          class="v2-listing__media-item v2-listing__media-add"
          @tap="pickAndUploadImages"
        >
          <text class="v2-listing__media-add-label">{{ t('mini.tpl.camera') }}</text>
        </view>
      </view>
      <view class="v2-listing__media-actions">
        <text v-if="hasFailedImage" class="v2-listing__link v2-listing__link--warn" @tap="retryFailedUploads">{{ t('mini.tpl.retry-all-failed-images') }}</text>
      </view>
      <text v-if="imageError" class="v2-listing__error">{{ imageError }}</text>
      <text class="v2-listing__hint">{{ t('mini.tpl.the-first-image-is-the-list-cover-show-the-whole') }}</text>

      <template v-if="!relisting">
      <view class="v2-listing__section-head">
        <text class="v2-listing__label">{{ t('mini.tpl.title') }}</text>
        <text class="v2-listing__counter">{{ title.length }}/80</text>
      </view>
      <view class="v2-listing__field">
        <input v-model="title" cursor-spacing="20" class="v2-listing__input" :placeholder="t('mini.tpl.e-g-like-new-mountain-bike-campus-pickup')" maxlength="80" placeholder-class="v2-listing__ph" />
      </view>
      <text v-if="fieldErrors.title" class="v2-listing__error">{{ fieldErrors.title }}</text>

      <view class="v2-listing__section-head">
        <text class="v2-listing__label">{{ t('mini.tpl.description') }}</text>
        <text class="v2-listing__counter">{{ description.length }}/2000</text>
      </view>
      <view class="v2-listing__field-area">
        <textarea v-model="description"
          cursor-spacing="20"
          class="v2-listing__textarea"
          :placeholder="t('mini.tpl.where-bought-how-long-used-why-selling-etc')"
          placeholder-class="v2-listing__ph"
          maxlength="2000"
        />
      </view>
      <text v-if="fieldErrors.description" class="v2-listing__error">{{ fieldErrors.description }}</text>

      <view class="v2-listing__section-head">
        <text class="v2-listing__label">{{ t('mini.tpl.price') }}</text>
      </view>
      <view class="v2-listing__gift-mode">
        <button class="v2-listing__gift-toggle" :class="{ 'v2-listing__gift-toggle--on': freeGiftMode }" @tap="setFreeGiftMode(!freeGiftMode)">
          {{ freeGiftMode ? t('mini.secondhandV2.giftModeSelected') : t('mini.secondhandV2.giftModeChoose') }}
        </button>
        <text class="v2-listing__hint">{{ t('mini.secondhandV2.giftModeHint') }}</text>
      </view>
      <view v-if="!freeGiftMode || editing" class="v2-listing__price-row">
        <text class="v2-listing__price-symbol">¥</text>
        <!-- 占位只由原生画（weapp 走 placeholder-class / H5 走全局 ::placeholder）：
             自绘叠层会在聚焦后与原生各画一遍，实测错位成「¥ CCOOO」。 -->
        <view class="v2-listing__price-field">
          <input cursor-spacing="20" :value="priceYuan" class="v2-listing__price-input" type="digit" placeholder="0.00" placeholder-class="v2-listing__ph" @input="onPriceInput" />
        </view>
      </view>
      <text v-else class="v2-listing__free-gift-label">{{ t('mini.secondhandV2.freeGift') }}</text>
      <text v-if="fieldErrors.priceYuan" class="v2-listing__error">{{ fieldErrors.priceYuan }}</text>
      <text v-if="!freeGiftMode" class="v2-listing__hint">{{ t('mini.tpl.converted-to-integer-minor-units-cents-on-submit') }}</text>

      <view v-if="!editing || canEditStock" class="v2-listing__section-head">
        <text class="v2-listing__label">{{ editing ? t('mini.listingPublish.editStockQuantity') : t('mini.listingPublish.stockQuantity') }}</text>
      </view>
      <view v-if="!editing || canEditStock" class="v2-listing__field">
        <input v-model.number="stockQuantity" class="v2-listing__input" type="number"
          min="1" max="1000" cursor-spacing="20" placeholder-class="feige-ph"
          :placeholder="editing ? t('mini.listingPublish.editStockQuantity') : t('mini.listingPublish.stockQuantityHint')" />
      </view>
      <text v-if="canEditStock" class="v2-listing__hint">{{ t('mini.listingPublish.editStockQuantityHint') }}</text>
      <text v-if="fieldErrors.stockQuantity" class="v2-listing__error">{{ fieldErrors.stockQuantity }}</text>

      <view v-if="!freeGiftMode" class="v2-listing__section-head v2-listing__original-price">
        <text class="v2-listing__label">{{ t('mini.secondhandV2.originalPriceLabel') }}</text>
      </view>
      <view v-if="!freeGiftMode" class="v2-listing__price-row v2-listing__original-price">
        <text class="v2-listing__price-symbol">¥</text>
        <view class="v2-listing__price-field">
          <input v-model="originalPriceYuan" cursor-spacing="20" class="v2-listing__price-input" type="digit" :placeholder="t('mini.secondhandV2.originalPricePlaceholder')" placeholder-class="v2-listing__ph" />
        </view>
      </view>
      <text v-if="!freeGiftMode && fieldErrors.originalPriceYuan" class="v2-listing__error">{{ fieldErrors.originalPriceYuan }}</text>
      <text v-if="!freeGiftMode" class="v2-listing__hint">{{ t('mini.secondhandV2.originalPriceHint') }}</text>

      <view class="v2-listing__section-head">
        <text class="v2-listing__label">{{ t('mini.tpl.category-optional') }}</text>
      </view>
      <view class="v2-listing__chips">
        <text
          v-for="preset in categoryChoices"
          :key="preset.code"
          class="v2-listing__chip"
          :class="{ 'v2-listing__chip--on': category === preset.value }"
          @tap="category = category === preset.value ? '' : preset.value"
        >{{ preset.label }}</text>
      </view>
      <input v-model="category" placeholder-class="feige-ph" cursor-spacing="20" class="v2-listing__input" :placeholder="t('mini.tpl.or-enter-a-custom-category-up-to-32-chars')" maxlength="32" />
      </template>

      <view v-if="disclosureLoadError && category.trim()" class="v2-listing__notice">
        <text class="v2-listing__error">{{ t('mini.listingPublish.disclosureLoadFailed') }}</text>
        <button class="v2-listing__pill-btn" @tap="loadDisclosureTemplates">{{ t('mini.common.retry') }}</button>
      </view>
      <view v-if="disclosureTemplate" data-test="listing-disclosure">
        <view class="v2-listing__section-head">
          <text class="v2-listing__label">{{ t('mini.listingPublish.disclosureTitle') }}</text>
        </view>
        <view v-for="field in disclosureTemplate.fields" :key="field.code">
          <text class="v2-listing__label">{{ field.label }}{{ field.required ? ' *' : '' }}</text>
          <text v-if="field.hint" class="v2-listing__hint">{{ field.hint }}</text>
          <view v-if="field.type === 'SINGLE_SELECT' || field.type === 'BOOLEAN'" class="v2-listing__chips">
            <button v-for="option in disclosureOptions(field)" :key="option.value" class="v2-listing__pill-btn"
              :class="{ 'v2-listing__chip--on': disclosureEntry(field.code)?.value === option.value }"
              @tap="setDisclosureValue(field.code, disclosureEntry(field.code)?.value === option.value ? '' : option.value)">
              {{ option.label }}
            </button>
          </view>
          <textarea v-else-if="field.type === 'TEXTAREA'" class="v2-listing__textarea"
            :data-test="'disclosure-value-' + field.code" :maxlength="field.maxLength"
            :value="disclosureEntry(field.code)?.value ?? ''" @input="readDisclosureInput(field.code, $event)" />
          <input v-else class="v2-listing__input" :data-test="'disclosure-value-' + field.code"
            :type="field.type === 'NUMBER' ? 'digit' : 'text'" :maxlength="field.maxLength || 500"
            :value="disclosureEntry(field.code)?.value ?? ''" @input="readDisclosureInput(field.code, $event)" />
          <template v-if="field.requiresPhoto">
            <text class="v2-listing__hint">{{ t('mini.listingPublish.disclosurePhotoHint') }}</text>
            <view class="v2-listing__chips">
              <button v-for="(mediaId, index) in imageMediaIds" :key="index"
                class="v2-listing__pill-btn" :disabled="!mediaId"
                :data-test="'disclosure-photo-' + field.code + '-' + index"
                :class="{ 'v2-listing__chip--on': disclosureEntry(field.code)?.mediaIds.includes(mediaId) }"
                @tap="toggleDisclosurePhoto(field.code, mediaId)">
                {{ t('mini.listingPublish.disclosurePhotoPosition', { position: index + 1 }) }}
              </button>
            </view>
          </template>
          <text v-if="fieldErrors['disclosure:' + field.code]" class="v2-listing__error">{{ fieldErrors['disclosure:' + field.code] }}</text>
        </view>
      </view>

      <template v-if="!relisting">
      <template v-if="campusOptions.length || campusId">
        <view class="v2-listing__section-head">
          <text class="v2-listing__label">{{ t('mini.listingPublish.campusOptional') }}</text>
        </view>
        <view class="v2-listing__chips">
          <text class="v2-listing__chip" data-test="listing-campus-none"
            :class="{ 'v2-listing__chip--on': !campusId }" @tap="campusId = ''">
            {{ t('mini.listingPublish.campusUnassigned') }}
          </text>
          <text v-for="campus in campusOptions" :key="campus.id" class="v2-listing__chip"
            :data-test="'listing-campus-' + campus.id"
            :class="{ 'v2-listing__chip--on': campusId === campus.id }" @tap="campusId = campus.id">
            {{ campus.name }}
          </text>
        </view>
        <text v-if="campusChoiceUnavailable" class="v2-listing__hint">{{ t('mini.listingPublish.campusUnavailable') }}</text>
      </template>
      <view class="v2-listing__section-head">
        <text class="v2-listing__label">{{ t('mini.tpl.trade-location-optional') }}</text>
      </view>
      <view class="v2-listing__addr-row">
        <input v-model="tradeLocation" placeholder-class="feige-ph" cursor-spacing="20" class="v2-listing__input v2-listing__input--flex" :placeholder="t('mini.tpl.e-g-east-campus-teaching-building-1-lobby')" maxlength="120" />
        <text class="v2-listing__link" @tap="addressPickerVisible = true">{{ t('mini.common.addressBook') }}</text>
      </view>
      <text class="v2-listing__hint">{{ t('mini.tpl.shown-to-buyers-as-an-in-person-trade-reference-') }}</text>

      <view class="v2-listing__section-head">
        <text class="v2-listing__label">{{ t('mini.tpl.condition') }}</text>
      </view>
      <view class="v2-listing__chips">
        <text
          v-for="option in (dynamicConditions.length ? dynamicConditions : CONDITION_OPTIONS)"
          :key="option.value"
          class="v2-listing__chip"
          :class="{ 'v2-listing__chip--on': conditionLevel === option.value }"
          @tap="conditionLevel = option.value as ListingCreateInput['conditionLevel']"
        >{{ option.label }}</text>
      </view>

      <view class="v2-listing__section-head">
        <text class="v2-listing__label">{{ t('mini.secondhandV2.tradeModeLabel') }}</text>
      </view>
      <view class="v2-listing__chips">
        <text
          v-for="option in (freeGiftMode ? TRADE_MODE_OPTIONS.slice(0, 1) : TRADE_MODE_OPTIONS)"
          :key="option.value"
          class="v2-listing__chip"
          :class="{ 'v2-listing__chip--on': tradeMode === option.value }"
          @tap="tradeMode = option.value"
        >{{ option.label }}</text>
      </view>

      <!-- 二手闲置叫跑腿（V164/V166）：后台配价，这里只显示"智能估算运费"并让卖家选谁承担 -->
      <view v-if="!freeGiftMode && errandPricing?.enabled" class="v2-listing__section-head v2-listing__errand-pricing">
        <text class="v2-listing__label">{{ t('mini.secondhandV2.errandFeeTitle') }}</text>
      </view>
      <view v-if="!freeGiftMode && errandPricing?.enabled" class="v2-listing__price-row v2-listing__errand-pricing">
        <input v-model="weightInput" placeholder-class="feige-ph"
          cursor-spacing="20"
          class="v2-listing__price-input"
          type="number"
          :placeholder="t('mini.secondhandV2.errandWeightPlaceholder')"
        />
        <text class="v2-listing__price-symbol">{{ t('mini.secondhandV2.errandWeightUnit') }}</text>
      </view>
      <text v-if="!freeGiftMode && errandPricing?.enabled" class="v2-listing__hint v2-listing__errand-pricing">{{ errandEstimateText }}</text>
      <view v-if="!freeGiftMode && errandPricing?.enabled" class="v2-listing__chips v2-listing__errand-pricing">
        <text
          v-for="option in ERRAND_BEARER_OPTIONS"
          :key="option.value"
          class="v2-listing__chip"
          :class="{ 'v2-listing__chip--on': feeBearer === option.value }"
          @tap="feeBearer = option.value"
        >{{ option.label }}</text>
      </view>
      <text v-if="!freeGiftMode && errandPricing?.enabled" class="v2-listing__hint v2-listing__errand-pricing">{{ t('mini.secondhandV2.errandFeeBearerHint') }}</text>

      <view class="v2-listing__section-head">
        <text class="v2-listing__label">{{ t('mini.tpl.contact-info') }}</text>
      </view>
      <view class="v2-listing__chips">
        <text
          v-for="option in CONTACT_OPTIONS"
          :key="option.value"
          class="v2-listing__chip"
          :class="{ 'v2-listing__chip--on': contactPolicy === option.value }"
          @tap="contactPolicy = option.value"
        >{{ option.label }}</text>
      </view>
      <text class="v2-listing__hint">{{ contactPolicy === 'DM_ONLY' ? t('mini.tpl.only-direct-messages-other-contact-info-is-hidde') : t('mini.tpl.direct-messages-or-in-person-inspection-are-allo') }}</text>
      </template>
    </view>

    <view v-if="(!editing || relisting) && (policy?.sellerTerms?.terms.length || relisting && policyError)"
      class="v2-listing__section">
      <button v-if="policyError" @tap="loadPolicy">{{ t('mini.listingPublish.sellerTermsRetry') }}</button>
      <template v-for="term in policy?.sellerTerms?.terms ?? []" :key="term.revisionId">
        <button @tap="openSellerTerm(term.revisionId)">
          {{ term.title }} · {{ term.version }}
        </button>
        <rich-text v-if="openedSellerTerm === term.revisionId" :nodes="agreementImageSources(term.previewContent ?? term.content)" />
        <text v-if="reviewedSellerTerms.includes(term.revisionId)">{{ t('mini.listingPublish.sellerTermsReviewed') }}</text>
        <button v-if="term.explicitConsentRequired" :disabled="!reviewedSellerTerms.includes(term.revisionId)"
          :aria-pressed="acceptedSellerTerms.includes(term.revisionId)" data-test="seller-term-consent"
          @tap="toggleSellerTerm(term.revisionId)">
          {{ acceptedSellerTerms.includes(term.revisionId) ? '✓ ' : '□ ' }}{{ t('mini.listingPublish.sellerTermsAgree') }}
        </button>
      </template>
    </view>
    <!-- 服务端错误：保留表单内容，就地逐条展示，不跳全屏错误页 -->
    <view v-if="serverErrorLines.length" class="v2-listing__server-errors">
      <text v-for="line in serverErrorLines" :key="line" class="v2-listing__error">{{ line }}</text>
      <button v-if="submitRemedy" class="v2-listing__pill-btn v2-listing__submit-remedy" @tap="openRemedy(submitRemedy)">{{ submitRemedy.label }}</button>
    </view>
    <!-- ══════ 业务芯 end ══════ -->

    <!-- ══════ 底部壳（低代码可配区） start ══════ -->
    <!-- Threads 式底部固定创作栏：右侧胶囊 CTA，必填缺失/上传中/编辑未就绪即置灰 -->
    <view class="v2-listing__bottombar" :class="{ 'v2-listing__bottombar--h5nav': h5Runtime }">
      <button class="v2-listing__submit" :disabled="submitDisabled" @tap="submit">
        {{ submitting ? (editing ? t('mini.common.saving') : t('mini.common.publishing')) : relisting ? relistLabel : (editing ? t('mini.tpl.save-changes') : t('mini.tpl.publish')) }}
      </button>
    </view>
    <!-- ══════ 底部壳 end ══════ -->

    <FeigeAddressPicker :visible="addressPickerVisible" @close="addressPickerVisible = false" @select="onAddressPicked" />
    </template>
  </view>
</template>

<script setup lang="ts">
import { useFontScale } from '../../shared/theme'
import LowcodeShell from '../../lowcode/render/LowcodeShell.vue'
import { useMiniI18n } from '../../i18n'
import { usePageTitle } from '../../shared/use-page-title'

/**
 * V2 平行实现：发布二手商品（POST /api/v2/secondhand/listings）。
 * 契约约束（SecondhandListingCreateRequest）：
 *  - title/description/conditionLevel/priceAmountMinor/currency/contactPolicy 为必填骨架，
 *    category 与 mediaIds 可选；图片走 /media 三步直传（purpose=CONTENT_IMAGE）拿真实 mediaId；
 *  - 价格输入用元字符串，提交前整数化成 minor（分）：全程字符串解析 + 整数运算，不让浮点参与金额；
 *  - 发布成功返回 201 的商品并退回上一页；服务端校验失败（400 VALIDATION_FAILED）逐条如实展示。
 * 体验与内容发布页（/v2/pages/publish）对齐：Threads 顶栏 + 固定底栏胶囊 CTA、图片逐张带状态
 * （上传中转圈 / 成功缩略图 / 失败点按重试）、最多 2 路并发上传、校验错误就地红字不弹 toast。
 */
import { computed, onMounted, onUnmounted, ref, shallowRef, watch } from 'vue'
import Taro from '@tarojs/taro'
import { feigeToast } from '../../shared/toast'
import { agreementImageSources } from '../../shared/agreement-image'
import { generateIdempotencyKey, onTokensLifecycle, V2ApiError } from '../../services/api/client'
import { forumDraftScope } from '../../stores/forum-draft-owner'
import { uploadMediaFile } from '../../services/api/media'
import { getMediaDownloadUrl } from '../../services/api/content'
import { createListing, getListing, getPublishPolicy, getSecondhandCategoryDisclosureTemplates, getSecondhandErrandFee, listSecondhandCampuses, relistSecondhandListing, updateListing, listPublicCategories, listPublicConditions } from '../../services/api/trade'
import type { SecondhandCampus, SecondhandListing, SecondhandPublishPolicy } from '../../services/api/trade'
import type { components } from '@api-schema'
import { errorTextOf, formatYuanMinor, schoolActionRemedy } from '../../pages/shared/page-utils'
import FeigeAddressPicker from '../../pages/shared/FeigeAddressPicker.vue'
import FeigeTopbar from '../../pages/shared/FeigeTopbar.vue'
import FeigeImage from '../../pages/shared/FeigeImage.vue'
import { readListingPublishDraft, type DisclosureDraft, type ListingPublishDraft } from './index.utils'

// weapp 无全局 DOM：字号令牌经 page-meta page-style 注入页面根节点（H5 由 theme.ts 写 documentElement）
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { t } = useMiniI18n()
usePageTitle('mini.page.listingPublish')
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()
/* H5 端全局底栏（61PX）避让标记：weapp 无全局底栏不启用 */
const h5Runtime = process.env.TARO_ENV === 'h5'

type ListingCreateInput = components['schemas']['SecondhandListingCreateRequest']

const IMAGE_MAX_COUNT = 9
const pageScope = forumDraftScope()
const draftStorageKey = pageScope.owner ? `v2:secondhand:listing-publish:draft:${pageScope.owner}` : ''
const sessionChanged = ref(false)
let pageActive = true

function hasCurrentSession(): boolean {
  return pageActive && !sessionChanged.value && forumDraftScope().session === pageScope.session
}

function refreshSessionBoundary(): void {
  if (forumDraftScope().session !== pageScope.session) sessionChanged.value = true
}

const unsubscribeTokens = onTokensLifecycle(refreshSessionBoundary)
const composeWriteOptions = {
  assertCurrent() {
    if (!hasCurrentSession()) throw new Error('Secondhand listing edit session changed')
  },
}
/** 图片并发上传上限：与内容发布页一致，固定 2 路 worker，既不打满上行又比串行快近一倍。 */
const MAX_CONCURRENT_UPLOADS = 2
/** 契约 CurrencyCode 是开放 string，业务现役只有人民币计价。 */
const CURRENCY_CNY = 'CNY'

/** 分类快捷预设：点选即填入 category 自由文本（契约仍是 32 字字符串，不发明枚举能力），可再手改；标签随语言切换（与二手订单/搜索筛选页同口径）。 */
const CATEGORY_PRESETS = [
  t('mini.tpl.textbooks'),
  t('mini.tpl.electronics'),
  t('mini.tpl.daily-goods'),
  t('mini.tpl.beauty'),
  t('mini.tpl.clothing'),
  t('mini.tpl.sports'),
  t('mini.tpl.instruments'),
  t('mini.tpl.other'),
] as const

const CONDITION_OPTIONS = [
  { value: 'NEW', get label() { return t('mini.enums.data.brand-new') } },
  { value: 'LIKE_NEW', get label() { return t('mini.enums.data.like-new') } },
  { value: 'GOOD', get label() { return t('mini.enums.data.minor-wear') } },
  { value: 'FAIR', get label() { return t('mini.enums.data.visible-wear') } },
  { value: 'BROKEN', get label() { return t('mini.enums.data.needs-repair') } },
] as const

const CONTACT_OPTIONS = [
  { value: 'DM_ONLY', label: t('mini.tpl.dm-only') },
  { value: 'DM_OR_VERIFY', label: t('mini.tpl.in-person-inspection-allowed') },
] as const

const title = ref('')
const description = ref('')
const conditionLevel = ref<ListingCreateInput['conditionLevel']>('GOOD')
const priceYuan = ref('')
const stockQuantity = ref(1)
const freeGiftMode = ref(false)
// P2-3 原价/划线价（选填，元字符串；填写时必须严格高于售价）
const originalPriceYuan = ref('')
const category = ref('')
type DisclosureTemplate = components['schemas']['SecondhandPublicCategoryDisclosureTemplate']
const disclosureTemplates = ref<DisclosureTemplate[]>([])
const disclosureDraft = ref<DisclosureDraft>()
const disclosureReady = ref(false)
const disclosureLoadError = ref(false)
const disclosureTemplate = computed(() => {
  const selected = category.value.trim()
  const baseline = editBaseline.value
  const publishedCode = selected === baseline?.category ? baseline.disclosure?.categoryCode : undefined
  return disclosureTemplates.value.find((template) => template.categoryCode === (publishedCode ?? selected))
    ?? disclosureTemplates.value.find((template) => template.categoryName === selected)
})

async function loadDisclosureTemplates(): Promise<void> {
  disclosureReady.value = false
  disclosureLoadError.value = false
  try {
    const response = await getSecondhandCategoryDisclosureTemplates({ skipCache: true })
    if (!hasCurrentSession()) return
    disclosureTemplates.value = response.categories
    disclosureReady.value = true
  } catch {
    if (hasCurrentSession()) disclosureLoadError.value = true
  }
}

function disclosureEntry(code: string) {
  const draft = disclosureDraft.value
  const template = disclosureTemplate.value
  return template && draft?.category === category.value.trim() && draft.templateVersion === template.version
    ? draft.fields[code] : undefined
}

function setDisclosureEntry(code: string, entry: DisclosureDraft['fields'][string]): void {
  const template = disclosureTemplate.value
  if (!template) return
  if (!disclosureEntry(code) && (disclosureDraft.value?.category !== category.value.trim()
    || disclosureDraft.value?.templateVersion !== template.version)) {
    disclosureDraft.value = { category: category.value.trim(), templateVersion: template.version, fields: {} }
  }
  if (disclosureDraft.value) disclosureDraft.value.fields[code] = entry
}

function setDisclosureValue(code: string, value: string): void {
  setDisclosureEntry(code, { value, mediaIds: disclosureEntry(code)?.mediaIds ?? [] })
}

function readDisclosureInput(code: string, event: Event): void {
  const detail = (event as CustomEvent<{ value?: string }>).detail
  const value = detail?.value ?? (event.target as HTMLInputElement | null)?.value
  setDisclosureValue(code, value ?? '')
}

function toggleDisclosurePhoto(code: string, mediaId: string): void {
  if (!mediaId) return
  const entry = disclosureEntry(code) ?? { value: '', mediaIds: [] }
  setDisclosureEntry(code, { ...entry, mediaIds: entry.mediaIds.includes(mediaId)
    ? entry.mediaIds.filter((item) => item !== mediaId) : [...entry.mediaIds, mediaId] })
}

function disclosureOptions(field: DisclosureTemplate['fields'][number]) {
  return field.type === 'BOOLEAN' ? [
    { value: 'true', label: t('mini.listingPublish.disclosureYes') },
    { value: 'false', label: t('mini.listingPublish.disclosureNo') },
  ] : field.options
}

function disclosureSubmission(): ListingCreateInput['disclosure'] {
  const template = disclosureTemplate.value
  if (!template) return undefined
  const answers = template.fields.flatMap((field) => {
    const entry = disclosureEntry(field.code)
    if (!entry) return []
    const value = entry.value.trim()
    const photoPositions = imageMediaIds.value.flatMap((mediaId, index) =>
      entry.mediaIds.includes(mediaId) ? [index] : [])
    return value || photoPositions.length ? [{ code: field.code, value, photoPositions }] : []
  })
  return { templateVersion: template.version, answers }
}
const tradeLocation = ref('')
const campusId = ref('')
const campusOptions = ref<SecondhandCampus[]>([])
const campusDirectoryLoaded = ref(false)
const campusChoiceUnavailable = computed(() => campusDirectoryLoaded.value && campusId.value !== ''
  && !campusOptions.value.some((campus) => campus.id === campusId.value))

async function loadCampusOptions(): Promise<void> {
  try {
    const directory = await listSecondhandCampuses()
    if (hasCurrentSession()) {
      campusOptions.value = directory.campuses
      campusDirectoryLoaded.value = true
    }
  } catch {
    // Keep the loaded choices during a transient refresh failure.
  }
}
const contactPolicy = ref<ListingCreateInput['contactPolicy']>('DM_ONLY')
// P2-8 交易方式：F2F=面交 / EXPRESS=快递运费自理 / EXPRESS_PAID=包邮
type TradeMode = 'F2F' | 'EXPRESS' | 'EXPRESS_PAID'
const tradeMode = ref<TradeMode>('F2F')

const TRADE_MODE_OPTIONS = [
  { value: 'F2F', get label() { return t('mini.secondhandV2.tradeModeMeetup') } },
  { value: 'EXPRESS', get label() { return t('mini.secondhandV2.tradeModeShippingBuyer') } },
  { value: 'EXPRESS_PAID', get label() { return t('mini.secondhandV2.tradeModeFreeShipping') } },
] as const

// ---- 二手闲置叫跑腿（V164/V166）：价格全由后台价目表决定，页面只做估算展示 + 谁承担的选择 ----
type ErrandFeeBearer = 'SELLER' | 'BUYER'
type ErrandPricing = {
  enabled: boolean
  priceable: boolean
  feeMinor?: number | null
  tierNo?: number | null
  tierMaxWeightGrams?: number | null
  defaultedWeight: boolean
  overHeaviest: boolean
  heaviestGrams: number
  defaultFeeBearer?: string
}
const weightInput = ref('')
const feeBearer = ref<ErrandFeeBearer>('SELLER')
const errandPricing = ref<ErrandPricing | null>(null)

const ERRAND_BEARER_OPTIONS = [
  { value: 'SELLER', get label() { return t('mini.secondhandV2.errandFeeBearerSeller') } },
  { value: 'BUYER', get label() { return t('mini.secondhandV2.errandFeeBearerBuyer') } },
] as const

/**
 * 重量展示（克 → kg 串，整数位不必带小数）：
 * 原实现 `(grams / 1000).toFixed(...)` 是浮点参与数值展示，3500 会先变成 3.4999… 再四舍五入；
 * 这里全程整数：按 0.1kg 一位取整后拼字符串（K-6）。
 */
function formatKgLabel(grams: number): string {
  const rounded = Math.max(0, Math.round(Number.isFinite(grams) ? grams : 0))
  const tenthKg = Math.round(rounded / 100)
  if (tenthKg % 10 === 0) return String(tenthKg / 10)
  return `${Math.floor(tenthKg / 10)}.${tenthKg % 10}`
}

/** 估算运费文案：能报价就给"约 ¥X（重量 · 第N档）"；超重/未开启如实说清楚，不假装有价。 */
const errandEstimateText = computed(() => {
  const pricing = errandPricing.value
  if (!pricing || !pricing.enabled) return ''
  if (!pricing.priceable || pricing.feeMinor === null || pricing.feeMinor === undefined) {
    return pricing.overHeaviest
      ? t('mini.secondhandV2.errandFeeOverweight', { kg: formatKgLabel(pricing.heaviestGrams) })
      : t('mini.secondhandV2.errandFeeDisabled')
  }
  // K-6：金额走 formatYuanMinor（minor 整数运算，不拿 feeMinor/100 的浮点再去 toFixed），
  // 插值走 i18n 的 params，不再对译文做字符串 replace。
  const grams = pricing.defaultedWeight ? 3000 : Number(weightInput.value || 0)
  const text = t('mini.secondhandV2.errandFeeEstimate', {
    fee: `¥${formatYuanMinor(pricing.feeMinor)}`,
    kg: formatKgLabel(grams),
  })
  return pricing.tierNo ? `${text} · #${pricing.tierNo}` : text
})

async function loadErrandPricing(weightGrams?: number): Promise<void> {
  try {
    const view = await getSecondhandErrandFee(weightGrams)
    errandPricing.value = view as ErrandPricing
    // 只在卖家还没改过选择时回填后台默认，避免重算价格把用户的选择悄悄重置
    if (!bearerTouched.value && (view.defaultFeeBearer === 'BUYER' || view.defaultFeeBearer === 'SELLER')) {
      feeBearer.value = view.defaultFeeBearer
    }
  } catch {
    // 估算拿不到就整块不显示：宁可不展示，也不编一个价格出来
    errandPricing.value = null
  }
}

const bearerTouched = ref(false)
watch(feeBearer, () => { bearerTouched.value = true })

let errandEstimateTimer: ReturnType<typeof setTimeout> | undefined
watch(weightInput, (raw) => {
  if (errandEstimateTimer) clearTimeout(errandEstimateTimer)
  const grams = Number(raw)
  errandEstimateTimer = setTimeout(() => {
    void loadErrandPricing(Number.isFinite(grams) && grams > 0 ? Math.round(grams) : undefined)
  }, 250)
})

// P2-5 动态类目/成色：从公开目录拉取（enabled=1），失败降级本地枚举
const dynamicCategories = ref<Array<{ code: string; name: string }>>([])
const dynamicConditions = ref<Array<{ value: string; label: string }>>([])
const categoryChoices = computed(() => {
  if (!dynamicCategories.value.length) return CATEGORY_PRESETS.map((label) => ({ code: label, label, value: label }))
  const nameCounts = new Map<string, number>()
  for (const { name } of dynamicCategories.value) nameCounts.set(name, (nameCounts.get(name) ?? 0) + 1)
  return dynamicCategories.value.map(({ code, name }) => nameCounts.get(name) === 1 && name.length <= 32
    ? { code, label: name, value: name } : { code, label: `${name} (${code})`, value: code })
})

async function loadCatalog(): Promise<void> {
  try {
    const [cats, conds] = await Promise.all([listPublicCategories(), listPublicConditions()])
    dynamicCategories.value = (cats.items ?? []).filter((item) => item.name)
    dynamicConditions.value = (conds.items ?? []).map((item) => ({ value: item.code, label: item.name }))
  } catch {
    // 目录拉取失败：保持空数组，模板回落到 CATEGORY_PRESETS / CONDITION_OPTIONS
  }
}

// ---- 地址簿（V70）：交易地点从常用地址带入，选中即触达 lastUsedAt（组件内处理） ----
const addressPickerVisible = ref(false)

function onAddressPicked(tradeLocationEntry: { pointName: string; doorDetail?: string }): void {
  tradeLocation.value = (tradeLocationEntry.doorDetail
    ? `${tradeLocationEntry.pointName} ${tradeLocationEntry.doorDetail}`
    : tradeLocationEntry.pointName).slice(0, 120)
  addressPickerVisible.value = false
}

const fieldErrors = ref<Record<string, string>>({})
const serverErrorLines = ref<string[]>([])
const submitRemedy = ref<ReturnType<typeof schoolActionRemedy>>(null)

function openRemedy(remedy: ReturnType<typeof schoolActionRemedy>): void {
  if (remedy) void Taro.navigateTo({ url: remedy.url })
}
const submitting = ref(false)
const published = ref<SecondhandListing | null>(null)

// ---- 编辑模式（#2 商品编辑/降价）：?listingId= 进入，PATCH 替代 POST ----
const editListingId = computed(() => {
  const params = (Taro.getCurrentInstance?.().router?.params ?? {}) as Record<string, string | undefined>
  return params.listingId ?? ''
})
const editing = computed(() => editListingId.value !== '')
const relisting = computed(() => {
  const params = Taro.getCurrentInstance?.().router?.params
  return editing.value && params?.mode === 'relist'
})
/** 编辑态装载：loading 中禁止提交，装载失败如实报错并可重试。 */
const editState = ref<'idle' | 'loading' | 'ready' | 'error'>('idle')
const editError = ref('')
/** 409 后锁住保存：本地草稿与最新服务端态已分叉，必须由用户显式重载。 */
const editConflict = ref(false)
let relistAttempt: { signature: string; idempotencyKey: string } | undefined
/** 编辑基线：mediaIds 以服务端现值为基线，未改动的图沿用原 id（避免无谓的重传）。 */
const editBaseline = shallowRef<SecondhandListing | null>(null)
const relistLabel = computed(() => editBaseline.value?.anonymous
  ? t('mini.secondhandV2.relistWithIdentity') : t('mini.secondhandV2.relist'))
const canEditStock = computed(() => editState.value === 'ready'
  && editBaseline.value?.stockRemaining !== undefined && editBaseline.value?.version !== undefined)
const stockChanged = computed(() => canEditStock.value && stockQuantity.value !== editBaseline.value?.stockRemaining)
const stockInvalid = computed(() => (!editing.value || stockChanged.value)
  && (!Number.isInteger(stockQuantity.value) || stockQuantity.value < 1 || stockQuantity.value > 1000))

/** minor（分）→ 元字符串（两位小数内），供编辑态回填价格输入框。 */
function minorToYuanInput(minor: number): string {
  const yuan = Math.floor(minor / 100)
  const cents = minor % 100
  return cents === 0 ? String(yuan) : `${yuan}.${String(cents).padStart(2, '0')}`
}

async function loadForEdit(): Promise<void> {
  editState.value = 'loading'
  editError.value = ''
  editConflict.value = false
  try {
    const listing = await getListing(editListingId.value, { skipCache: true })
    if (!hasCurrentSession()) return
    if (listing.state !== (relisting.value ? 'REMOVED' : 'ON_SALE')) {
      // 契约只有 ON_SALE 可编辑：非在售（审核中/交易中/终态）如实报错，不给必败表单
      editState.value = 'error'
      editError.value = relisting.value ? t('mini.common.operationFailed')
        : t('mini.tpl.only-on-sale-items-can-be-edited-current-status') + listing.state + '）'
      return
    }
    editBaseline.value = listing
    stockQuantity.value = listing.stockRemaining ?? 1
    title.value = listing.title
    description.value = listing.description ?? ''
    conditionLevel.value = (listing.conditionLevel ?? 'GOOD') as ListingCreateInput['conditionLevel']
    priceYuan.value = minorToYuanInput(listing.priceAmountMinor)
    freeGiftMode.value = listing.priceAmountMinor === 0
    category.value = listing.category ?? ''
    tradeLocation.value = listing.tradeLocation ?? ''
    campusId.value = listing.campusId ?? ''
    // contactPolicy 由契约回显，编辑态读回当前选择：回落默认值会让"保存一次文案"把
    // 卖家选过的「可当面验货」静默降回「仅私信」，而 PATCH 体总是带上表单当前值
    contactPolicy.value = (listing.contactPolicy ?? 'DM_ONLY') as ListingCreateInput['contactPolicy']
    // P2-3/P2-8：原价划线价与交易方式同样回显当前选择，避免 PATCH 静默降回默认
    originalPriceYuan.value = listing.originalPriceMinor ? minorToYuanInput(listing.originalPriceMinor) : ''
    tradeMode.value = listing.priceAmountMinor === 0 ? 'F2F' : (listing.tradeMode ?? 'F2F') as TradeMode
    const ids = listing.mediaIds ?? []
    disclosureDraft.value = listing.disclosure ? {
      category: category.value,
      templateVersion: listing.disclosure.templateVersion,
      fields: Object.fromEntries(listing.disclosure.fields.map((field) => [field.code, {
        value: field.value, mediaIds: field.photoPositions.flatMap((position) => ids[position] ? [ids[position]] : []),
      }])),
    } : undefined
    imageMediaIds.value = [...ids]
    imagePaths.value = ids.map(() => '')
    // 编辑态图片全部已有服务端 mediaId：不进上传/失败态
    imageFailedFlags.value = ids.map(() => false)
    // 重量是商品事实：编辑回填当前值，避免“只改标题”把已有重量当成空输入清成 0。
    weightInput.value = listing.weightGrams ? String(listing.weightGrams) : ''
    editState.value = 'ready'
    // 封面回显：逐张取短时效直链；失败的留空占位（tile 走"已上传"占位），不阻塞编辑
    await Promise.all(ids.map(async (mediaId) => {
      try {
        const download = await getMediaDownloadUrl(mediaId)
        const index = imageMediaIds.value.indexOf(mediaId)
        if (!hasCurrentSession() || editBaseline.value !== listing || index < 0) return
        const next = [...imagePaths.value]
        next[index] = download.url
        imagePaths.value = next
      } catch {
        // 直链失败保持空串：该图仍以原 mediaId 提交，保存不受影响
      }
    }))
  } catch (cause) {
    editState.value = 'error'
    editError.value = errorTextOf(cause, t('mini.tpl.item-load-failed'))
  }
}

/** 409 后由用户显式确认：重读服务端最新商品，本地未保存改动会让位（提示条已写明）。 */
async function reloadEditConflict(): Promise<void> {
  await loadForEdit()
  if (editState.value === 'ready') feigeToast(t('mini.listingPublish.editConflictReloaded'), { icon: 'success' })
}

// 发布资格（V41）：认证/额度服务端唯一解释，页面只渲染闸门与引导
const policy = ref<SecondhandPublishPolicy | null>(null)
const policyError = ref('')
const acceptedSellerTerms = ref<string[]>([])
const reviewedSellerTerms = ref<string[]>([])
const openedSellerTerm = ref('')
function openSellerTerm(id: string): void {
  openedSellerTerm.value = openedSellerTerm.value === id ? '' : id
  if (!reviewedSellerTerms.value.includes(id)) reviewedSellerTerms.value = [...reviewedSellerTerms.value, id]
}
const sellerConsentMissing = computed(() => policy.value?.sellerTerms?.terms.some((term) =>
  term.explicitConsentRequired && !acceptedSellerTerms.value.includes(term.revisionId)) === true)
function toggleSellerTerm(id: string): void {
  acceptedSellerTerms.value = acceptedSellerTerms.value.includes(id)
    ? acceptedSellerTerms.value.filter((accepted) => accepted !== id)
    : [...acceptedSellerTerms.value, id]
}
function sellerTermsIdentity(value: SecondhandPublishPolicy | null): string {
  return JSON.stringify([value?.sellerTerms?.policyRevision, value?.sellerTerms?.terms.map((term) => term.revisionId)])
}
const policyRemedy = ref<ReturnType<typeof schoolActionRemedy>>(null)

const policyGateTitle = ref('')
const policyGateHint = ref('')
const quotaSummary = ref('')

async function loadPolicy(): Promise<void> {
  policyError.value = ''
  policyRemedy.value = null
  try {
    const result = await getPublishPolicy({ skipCache: true })
    if (!hasCurrentSession()) return
    if (sellerTermsIdentity(result) !== sellerTermsIdentity(policy.value)) {
      acceptedSellerTerms.value = []
      reviewedSellerTerms.value = []
      openedSellerTerm.value = ''
    }
    policy.value = result
    // 总开关前置闸（2026-11-15 外显补齐）：false = 校园二手暂停发布——前置禁用表单与提交，
    // 不再让用户填完一整页才在提交时吃服务端 CONFLICT。闸门文案 + 优先级高于资格分支。
    if (result.publishEnabled === false) {
      policyGateTitle.value = t('mini.secondhandV2.publishDisabledTitle')
      policyGateHint.value = t('mini.secondhandV2.publishDisabledHint')
    } else if (!result.canPublish) {
      policyGateTitle.value = ''
      policyGateHint.value = ''
      quotaSummary.value = result.quota.unlimited
        ? t('mini.tpl.quota-unlimited', { p1: result.quota.onlineCount, p2: result.quota.graduationSeasonActive ? ` · ${result.quota.graduationTitle ?? t('mini.tpl.graduation-season')}` : '' })
        : t('mini.tpl.quota-limited', { p1: result.quota.onlineCount, p2: result.quota.effectiveQuota, p3: result.quota.graduationSeasonActive ? ` · ${result.quota.graduationTitle ?? t('mini.tpl.graduation-season')}` : '' })
    }
  } catch (cause) {
    // 配置读取失败服务端 fail-closed，这里如实给出失败态，不放行发布
    policy.value = null
    policyRemedy.value = schoolActionRemedy(cause)
    policyError.value = errorTextOf(cause, t('mini.tpl.failed-to-load-publishing-eligibility-retry'))
  }
}

function goVerification(): void {
  // navigateTo 在部分宿主/测试环境可能不可用（返回 undefined）：统一包一层 Promise 再 catch
  void Promise.resolve(Taro.navigateTo?.({ url: '/v2/pages/auth/index' })).catch(() => undefined)
}

function goMembership(): void {
  void Promise.resolve(Taro.navigateTo?.({ url: '/v2/pages-trade/membership/index' })).catch(() => undefined)
}

/** 顶栏"取消"：直接退出编辑器（表单已防抖落草稿，下次进入可恢复）。
 *  H5 优先交给外壳的 routeStack（`__feigeBack`），栈空兜底回广场——否则 hash 直跳进来点了没反应。
 *  提交在途时禁用（2026-11-15 修复）：POST 在途点取消会把本页弹掉，成功分支随后 navigateBack
 *  再弹掉下一层页面，导航栈错乱；失败分支也会把错误写进已卸载的 ref。 */
function cancelCompose(): void {
  if (submitting.value) return
  if (process.env.TARO_ENV === 'h5') {
    const shellBack = (globalThis as { __feigeBack?: () => void }).__feigeBack
    if (typeof shellBack === 'function') {
      shellBack()
      return
    }
  }
  void Promise.resolve(Taro.navigateBack()).catch(() => {
    void Promise.resolve(Taro.switchTab({ url: '/v2/pages/feed/index' })).catch(() => undefined)
  })
}

// ---- 图片（逐张直传，最多 2 路并发；状态：uploading / done / failed）----
const imagePaths = ref<string[]>([])
const imageMediaIds = ref<string[]>([])
/** 与 imagePaths/imageMediaIds 平行：仅标记"已尝试但失败"的待传项，done 项恒为 false。 */
const imageFailedFlags = ref<boolean[]>([])
const imageError = ref('')

/** 派生每格展示状态：有 mediaId 即 done，否则按失败标记分 failed / uploading。 */
const imageTiles = computed<Array<{ key: string; path: string; status: 'uploading' | 'done' | 'failed' }>>(() =>
  imagePaths.value.map((path, index) => ({
    key: `tile-${index}-${imageMediaIds.value[index] || path || index}`,
    path,
    status: imageMediaIds.value[index] ? 'done' : (imageFailedFlags.value[index] ? 'failed' : 'uploading'),
  })),
)
/** 仍在上传中的图片：提交按钮据此置灰，上传中不允许提交。 */
const imageUploading = computed(() => imageTiles.value.some((tile) => tile.status === 'uploading'))
const hasFailedImage = computed(() => imageTiles.value.some((tile) => tile.status === 'failed'))

const draftFields = (): ListingPublishDraft => ({
  title: title.value, description: description.value, conditionLevel: conditionLevel.value,
  priceYuan: priceYuan.value, originalPriceYuan: originalPriceYuan.value, category: category.value,
  stockQuantity: stockQuantity.value,
  contactPolicy: contactPolicy.value, tradeMode: tradeMode.value, freeGiftMode: freeGiftMode.value,
  anonymous: false, tradeLocation: tradeLocation.value,
  ...(campusId.value ? { campusId: campusId.value } : {}),
  // P2 修复（2026-11-07）：本地临时路径不落盘——重启后临时文件已失效，恢复出来是裂图。
  // 只落 mediaIds（服务端事实）；未传完的项与 publish 页同口径：从空开始重新选图。
  imagePaths: [],
  imageMediaIds: imageMediaIds.value,
  disclosure: disclosureDraft.value,
})

function restoreDraft(): boolean {
  if (!draftStorageKey || !hasCurrentSession()) return false
  const draft = readListingPublishDraft(Taro.getStorageSync?.(draftStorageKey))
  if (!draft) return false
  title.value = draft.title
  description.value = draft.description
  conditionLevel.value = draft.conditionLevel
  priceYuan.value = draft.priceYuan
  stockQuantity.value = draft.stockQuantity
  freeGiftMode.value = draft.freeGiftMode
  originalPriceYuan.value = draft.originalPriceYuan
  category.value = draft.category
  disclosureDraft.value = draft.disclosure
  contactPolicy.value = draft.contactPolicy
  tradeMode.value = draft.tradeMode
  tradeLocation.value = draft.tradeLocation
  campusId.value = draft.campusId ?? ''
  // P2 修复（2026-11-07）：本地路径不还原；已传完（有 mediaId）的项以占位+done 态还原
  imagePaths.value = draft.imageMediaIds.map(() => '')
  imageMediaIds.value = draft.imageMediaIds
  // 草稿里 mediaId 为空的是"未传完"的项：本次会话临时路径多半已失效，按失败态渲染（可点按重试），
  // 而不是挂一个永不结束的上传圈
  imageFailedFlags.value = imageMediaIds.value.map((id) => !id)
  return true
}

// 草稿写入防抖：原来每个字符都同步写一次 storage，输入长文案时频繁 IO。
// 300ms 内连续改动合并为最后一次落盘；卸载/提交时由调用方直接写盘保证不丢。
let draftSaveTimer: ReturnType<typeof setTimeout> | undefined
watch([title, description, conditionLevel, priceYuan, stockQuantity, freeGiftMode, originalPriceYuan, category, contactPolicy, tradeMode, tradeLocation, campusId, imagePaths, imageMediaIds, disclosureDraft], () => {
  // 编辑模式不落草稿：商品事实以服务端为真源，本地草稿只服务"新发布"场景
  if (published.value || editing.value || !draftStorageKey || !hasCurrentSession()) return
  if (draftSaveTimer) clearTimeout(draftSaveTimer)
  draftSaveTimer = setTimeout(() => {
    if (hasCurrentSession()) Taro.setStorageSync?.(draftStorageKey, draftFields())
  }, 300)
}, { deep: true })
onMounted(() => {
  void loadCatalog()
  void loadDisclosureTemplates()
  void loadErrandPricing()
  if (!relisting.value) void loadCampusOptions()
  if (editing.value) {
    void loadForEdit()
    if (relisting.value) void loadPolicy()
    return
  }
  restoreDraft()
  void loadPolicy()
})

// 卸载收口（AK-03）：退出页面后待触发的防抖回调不得再触碰已卸载的响应式状态；
// 300ms 窗口内离开时把最后一份草稿同步落盘（此前只 clear，最后一个字符会丢）。
onUnmounted(() => {
  if (errandEstimateTimer) { clearTimeout(errandEstimateTimer); errandEstimateTimer = undefined }
  if (draftSaveTimer) {
    clearTimeout(draftSaveTimer)
    draftSaveTimer = undefined
    if (draftStorageKey && !published.value && !editing.value && hasCurrentSession()) {
      Taro.setStorageSync?.(draftStorageKey, draftFields())
    }
  }
  pageActive = false
  unsubscribeTokens()
})

// 从会员/学生认证页返回时重拉发布资格（2026-11-15 修复）：此前 loadPolicy 只在挂载时执行一次，
// 用户被 CTA 压顶去买了会员/过了认证，返回后闸门还是 canPublish=false 的旧快照——提交被拦、
// 且该形态下没有重试按钮，只能退出重进。useDidShow 首次触发与 onMounted 重叠，跳过首拍。
Taro.useDidShow?.(() => {
  refreshSessionBoundary()
  if (!hasCurrentSession()) return
  if (policyReloadDidShow) {
    policyReloadDidShow = false
    return
  }
  if (!relisting.value) void loadCampusOptions()
  if ((!editing.value || relisting.value) && !submitting.value) void loadPolicy()
})
let policyReloadDidShow = true

/**
 * 元字符串 → minor 整数：只接受最多 2 位小数的非负数，其余一律拒绝。
 * 返回 null 表示输入不合法；不抛错、不做四舍五入（分以下的输入本就不该出现）。
 */
/** 重量输入（克）：只接受正整数，空/非法一律 null（= 这件商品没填重量，买家看不到预估运费）。 */
function parseWeightGrams(input: string): number | null {
  const trimmed = input.trim()
  if (!/^\d{1,7}$/.test(trimmed)) return null
  const grams = Number(trimmed)
  if (grams <= 0 || grams > 1_000_000) return null
  return grams
}

function parseYuanToMinor(input: string): number | null {
  const trimmed = input.trim()
  if (!/^\d{1,6}(\.\d{1,2})?$/.test(trimmed)) return null
  const [yuanPart, fractionPart = ''] = trimmed.split('.')
  return Number(yuanPart) * 100 + Number(`${fractionPart}00`.slice(0, 2))
}

/**
 * 价格输入就地清洗（只作用于用户键盘输入，不碰程序化赋值）：只留数字与一个小数点，
 * 小数最多 2 位。受控 :value + @input，避免 watch 误把测试/编辑回填的合法样本二次改写。
 */
function onPriceInput(e: unknown): void {
  const value = (e as { detail: { value: string } }).detail.value
  const cleaned = value.replace(/[^\d.]/g, '')
  const match = cleaned.match(/^\d{0,6}(\.\d{0,2})?/)
  priceYuan.value = match ? match[0] : ''
}

function setFreeGiftMode(enabled: boolean): void {
  freeGiftMode.value = enabled
  originalPriceYuan.value = ''
  if (enabled) {
    priceYuan.value = '0'
    tradeMode.value = 'F2F'
    weightInput.value = ''
  } else if (priceYuan.value === '0') {
    priceYuan.value = ''
  }
}

/** 服务端 400 的信封 details 里所有字符串事实逐条展示，不整形成猜测的字段结构。 */
function collectServerErrorLines(cause: unknown, fallback: string): string[] {
  const lines = [errorTextOf(cause, fallback)]
  if (schoolActionRemedy(cause)) return lines
  if (cause instanceof V2ApiError) {
    for (const [key, value] of Object.entries(cause.details ?? {})) {
      if (typeof value === 'string' && value !== '') lines.push(`${key}: ${value}`)
      else if (Array.isArray(value)) {
        for (const item of value) {
          if (typeof item === 'string' && item !== '') lines.push(`${key}: ${item}`)
        }
      }
    }
  }
  return lines
}

function pickAndUploadImages(): void {
  chooseImages('camera')
}

function pickFromAlbum(): void {
  chooseImages('album')
}

function chooseImages(source: 'camera' | 'album'): void {
  const remaining = IMAGE_MAX_COUNT - imagePaths.value.length
  if (remaining <= 0) return
  Taro.chooseMedia({
    count: remaining,
    mediaType: ['image'],
    sourceType: [source],
    sizeType: ['compressed'],
    success: (result) => { void uploadImages(result.tempFiles.map((file) => file.tempFilePath)) },
    fail: () => { imageError.value = t('mini.common.noImageSelected') },
  })
}

async function uploadImages(filePaths: string[]): Promise<void> {
  if (filePaths.length === 0) return
  const knownPaths = new Set(imagePaths.value)
  const newIndexes: number[] = []
  for (const path of filePaths) {
    if (imagePaths.value.length >= IMAGE_MAX_COUNT) break
    if (!knownPaths.has(path)) {
      knownPaths.add(path)
      imagePaths.value = [...imagePaths.value, path]
      imageMediaIds.value = [...imageMediaIds.value, '']
      imageFailedFlags.value = [...imageFailedFlags.value, false]
      newIndexes.push(imagePaths.value.length - 1)
    }
  }
  if (newIndexes.length > 0) {
    // 在途登记：重试入口（retryOne/retryFailedUploads）按路径判重，初始上传与失败重试共享同一把锁。
    for (const index of newIndexes) uploadingPaths.value.add(imagePaths.value[index])
    await runUploads(newIndexes)
  }
}

/** 固定 2 路 worker 的小并发上传池：既不打满上行带宽，又比串行快近一倍。 */
async function runUploads(indexes: number[]): Promise<void> {
  if (indexes.length === 0) return
  imageError.value = ''
  let cursor = 0
  const workers = Array.from(
    { length: Math.min(MAX_CONCURRENT_UPLOADS, indexes.length) },
    async () => {
      while (cursor < indexes.length) {
        const index = indexes[cursor]
        cursor += 1
        await uploadOne(index)
      }
    },
  )
  await Promise.all(workers)
}

async function uploadOne(index: number, capturedPath?: string): Promise<void> {
  // 路径在下标出队时捕获：上传期间数组可能被删除/移动重排，await 后的旧下标不可信。
  const path = capturedPath ?? imagePaths.value[index]
  if (!path || !hasCurrentSession()) return
  try {
    const media = await uploadMediaFile({ filePath: path, purpose: 'CONTENT_IMAGE' }, composeWriteOptions)
    if (!hasCurrentSession()) return
    // 回写按路径恒等重新定位下标（2026-11-15 修复）：用户上传中删除该图时，路径已不在列表，
    // 旧实现按旧下标写回，会把已删除图片的 mediaId 写进别的槽位——删掉的图照样被发布、
    // 或缩略图与 mediaId 错配（图文错配）。路径已删即整体丢弃本次上传结果。
    const liveIndex = imagePaths.value.indexOf(path)
    if (liveIndex < 0) {
      uploadingPaths.value.delete(path)
      return
    }
    uploadingPaths.value.delete(path)
    const nextIds = [...imageMediaIds.value]
    nextIds[liveIndex] = media.id
    imageMediaIds.value = nextIds
    const nextFlags = [...imageFailedFlags.value]
    nextFlags[liveIndex] = false
    imageFailedFlags.value = nextFlags
  } catch (cause) {
    uploadingPaths.value.delete(path)
    if (!hasCurrentSession()) return
    const liveIndex = imagePaths.value.indexOf(path)
    if (liveIndex < 0) return
    const nextFlags = [...imageFailedFlags.value]
    nextFlags[liveIndex] = true
    imageFailedFlags.value = nextFlags
    imageError.value = errorTextOf(cause, t('mini.common.imageUploadFailed'))
  }
}

/** 在途上传的路径集合：删除/重试/重试全部共享这一把"真的在传"判据。 */
const uploadingPaths = ref(new Set<string>())

/** 失败格点按：只重传该张，不动其它已传成功的图；在途/已成功的格不重入。 */
function retryOne(index: number): void {
  if (index < 0 || index >= imagePaths.value.length) return
  if (imageMediaIds.value[index]) return
  const path = imagePaths.value[index]
  if (uploadingPaths.value.has(path)) return
  uploadingPaths.value.add(path)
  void uploadOne(index, path)
}

async function retryFailedUploads(): Promise<void> {
  // 只挑"确实失败且不在途"的格：旧实现按 !mediaId 过滤，会把正在上传中的格也排进队列，
  // 同一文件并发上传两次、两个 mediaId 竞写同一槽位（孤儿媒体 + 封面错图）。
  const pendingIndexes = imagePaths.value
    .map((path, index) => ({ path, index }))
    .filter(({ path, index }) => imageFailedFlags.value[index] && !imageMediaIds.value[index]
      && !uploadingPaths.value.has(path))
  for (const { path } of pendingIndexes) uploadingPaths.value.add(path)
  if (pendingIndexes.length > 0) await runUploads(pendingIndexes.map(({ index }) => index))
}

function moveImage(index: number, offset: -1 | 1): void {
  const target = index + offset
  if (index < 0 || index >= imagePaths.value.length) return
  if (target < 0 || target >= imagePaths.value.length || index === target) return
  const paths = [...imagePaths.value]
  const ids = [...imageMediaIds.value]
  const flags = [...imageFailedFlags.value]
  const [movedPath] = paths.splice(index, 1)
  paths.splice(target, 0, movedPath)
  const [movedId] = ids.splice(index, 1)
  ids.splice(target, 0, movedId)
  const [movedFlag] = flags.splice(index, 1)
  flags.splice(target, 0, movedFlag)
  imagePaths.value = paths
  imageMediaIds.value = ids
  imageFailedFlags.value = flags
}

function removeImage(index: number): void {
  if (index < 0 || index >= imagePaths.value.length) return
  imagePaths.value = imagePaths.value.filter((_, itemIndex) => itemIndex !== index)
  imageMediaIds.value = imageMediaIds.value.filter((_, itemIndex) => itemIndex !== index)
  imageFailedFlags.value = imageFailedFlags.value.filter((_, itemIndex) => itemIndex !== index)
}

/** 提交按钮禁用态：必填缺失 / 价格非法 / 仍有图片在传或失败 / 编辑未就绪 / 发布资格未放行。 */
const submitDisabled = computed(() => {
  if (submitting.value) return true
  if (editing.value && editState.value !== 'ready') return true
  if (relisting.value) return editConflict.value || editBaseline.value?.version === undefined
    || !policy.value || sellerConsentMissing.value
    || imageTiles.value.some((tile) => tile.status !== 'done') || Boolean(category.value.trim() && !disclosureReady.value)
  if (!title.value.trim() || title.value.trim().length < 2) return true
  if (!description.value.trim()) return true
  const minor = freeGiftMode.value ? 0 : parseYuanToMinor(priceYuan.value)
  if (minor === null || (minor <= 0 && !freeGiftMode.value)) return true
  if (stockInvalid.value) return true
  if (imageTiles.value.some((tile) => tile.status !== 'done')) return true
  if (category.value.trim() && !disclosureReady.value) return true
  if (!editing.value && (policyError.value || !policy.value || !policy.value.canPublish
    || policy.value.publishEnabled === false || sellerConsentMissing.value)) return true
  return false
})

function validate(): boolean {
  const errors: Record<string, string> = {}
  if (!relisting.value) {
    if (!title.value.trim()) errors.title = t('mini.tpl.please-enter-a-title')
    else if (title.value.trim().length < 2) errors.title = t('mini.tpl.title-must-be-at-least-2-characters')
    if (!description.value.trim()) errors.description = t('mini.tpl.please-enter-a-description')
    const minor = freeGiftMode.value ? 0 : parseYuanToMinor(priceYuan.value)
    if (minor === null) errors.priceYuan = t('mini.tpl.invalid-price-format-up-to-2-decimals-e-g-12-50')
    else if (minor <= 0 && !freeGiftMode.value) errors.priceYuan = t('mini.tpl.price-must-be-greater-than-0')
    if (stockInvalid.value) errors.stockQuantity = t('mini.listingPublish.stockQuantityInvalid')
  }
  const answers = disclosureSubmission()?.answers ?? []
  for (const field of disclosureTemplate.value?.fields ?? []) {
    const answer = answers.find((candidate) => candidate.code === field.code)
    const key = 'disclosure:' + field.code
    if (field.required && !answer?.value) errors[key] = t('mini.listingPublish.disclosureRequired')
    else if (field.requiresPhoto && (field.required || answer) && !answer?.photoPositions.length) {
      errors[key] = t('mini.listingPublish.disclosurePhotoHint')
    }
  }
  // P2-3 原价选填：填了才校验格式与"严格高于售价"，不填=不划线
  if (!relisting.value && !freeGiftMode.value && originalPriceYuan.value.trim()) {
    const minor = parseYuanToMinor(priceYuan.value)
    const originalMinor = parseYuanToMinor(originalPriceYuan.value)
    if (originalMinor === null) errors.originalPriceYuan = t('mini.tpl.invalid-price-format-up-to-2-decimals-e-g-12-50')
    else if (minor !== null && minor > 0 && originalMinor <= minor) errors.originalPriceYuan = t('mini.secondhandV2.originalPriceMustGreater')
  }
  fieldErrors.value = errors
  return Object.keys(errors).length === 0
}

async function submit(): Promise<void> {
  if (submitting.value || !hasCurrentSession()) return
  if (editing.value && editState.value !== 'ready') return
  if (editing.value && editConflict.value) {
    feigeToast(t('mini.listingPublish.editConflictReloadFirst'))
    return
  }
  serverErrorLines.value = []
  submitRemedy.value = null
  if (category.value.trim() && !disclosureReady.value) {
    feigeToast(t('mini.listingPublish.disclosureLoadFailed'))
    return
  }
  if (!validate()) return
  const disclosure = disclosureSubmission()
  // 发布额度按商品计。编辑沿用服务端的商品编辑授权。
  if (!editing.value) {
    if (policyError.value || !policy.value) {
      feigeToast(t('mini.tpl.failed-to-load-publishing-eligibility-retry'))
      return
    }
    if (!policy.value.canPublish) {
      feigeToast(policyGateTitle.value || t('mini.tpl.publishing-requirements-not-met'))
      return
    }
  }
  if (imageMediaIds.value.some((id) => !id)) {
    feigeToast(t('mini.tpl.retry-or-remove-failed-images'))
    return
  }
  const activeTerms = editing.value && !relisting.value ? undefined : policy.value?.sellerTerms
  if (relisting.value && !policy.value) {
    feigeToast(t('mini.listingPublish.sellerTermsRetry'))
    return
  }
  if ((!editing.value || relisting.value) && activeTerms?.terms.some((term) => !reviewedSellerTerms.value.includes(term.revisionId))) {
    feigeToast(t('mini.listingPublish.sellerTermsReadRequired'))
    return
  }
  if ((!editing.value || relisting.value) && sellerConsentMissing.value) {
    feigeToast(t('mini.listingPublish.sellerTermsRequired'))
    return
  }
  const sellerTerms = activeTerms?.terms.length ? {
    policyRevision: activeTerms.policyRevision,
    reviewedRevisionIds: [...reviewedSellerTerms.value],
    consentedRevisionIds: acceptedSellerTerms.value,
  } : undefined
  submitting.value = true
  try {
    if (relisting.value) {
      const baseline = editBaseline.value
      if (baseline?.version === undefined) return
      const mediaIds = [...imageMediaIds.value]
      const mediaChanged = JSON.stringify(mediaIds) !== JSON.stringify(baseline.mediaIds ?? [])
      if (baseline.anonymous) {
        const choice = await Taro.showModal({
          title: t('mini.secondhandV2.confirmIdentityRelistTitle'),
          content: t('mini.secondhandV2.confirmIdentityRelistBody'),
          confirmText: t('mini.secondhandV2.confirmIdentityRelistAction'),
          cancelText: t('mini.common.cancel'),
        })
        if (!choice.confirm || !hasCurrentSession()) return
      }
      const revision = {
        expectedVersion: baseline.version,
        ...(mediaChanged ? { mediaIds } : {}),
        ...(disclosure ? { disclosure } : {}),
        ...(sellerTerms ? { sellerTerms } : {}),
      }
      const signature = JSON.stringify([baseline.id, baseline.anonymous, revision, sellerTerms])
      if (relistAttempt?.signature !== signature) {
        relistAttempt = { signature, idempotencyKey: generateIdempotencyKey() }
      }
      const result = await relistSecondhandListing(baseline.id, Boolean(baseline.anonymous), {
        ...composeWriteOptions,
        idempotencyKey: relistAttempt.idempotencyKey,
      }, revision)
      if (!hasCurrentSession()) return
      feigeToast(result.state === 'REVIEWING' ? t('mini.secondhandV2.relistPendingReview')
        : baseline.anonymous ? t('mini.secondhandV2.republishedWithIdentity') : t('mini.secondhandV2.relisted'), { icon: 'success' })
      try {
        await Taro.navigateBack?.()
      } catch {
        await Taro.switchTab?.({ url: '/v2/pages/feed/index' })
      }
      return
    }
    if (editing.value) {
      const baseline = editBaseline.value
      const stockAdjustment = stockChanged.value
        && baseline?.stockRemaining !== undefined && baseline.version !== undefined
        ? { listingVersion: baseline.version, expectedAvailable: baseline.stockRemaining, available: stockQuantity.value }
        : undefined
      // 编辑：全量快照 PATCH（契约 minProperties=1 恒满足）；成功后回退，列表页 useDidShow 自动重拉
      await updateListing(editListingId.value, {
        title: title.value.trim(),
        description: description.value.trim(),
        conditionLevel: conditionLevel.value,
        priceAmountMinor: freeGiftMode.value ? 0 : parseYuanToMinor(priceYuan.value) ?? 0,
        // PATCH 的缺席 = 不改：编辑态必须显式携带清空语义，不能靠省略字段。
        category: category.value.trim(),
        mediaIds: [...imageMediaIds.value],
        contactPolicy: contactPolicy.value,
        anonymous: false,
        tradeMode: tradeMode.value,
        // 原价/划线价：null 只表示"不改"，所以输入框清空必须显式带 clearOriginalPrice。
        // 二者互斥（后端同时收到即 400），这里按"有值就设、没值才清"二选一。
        ...(freeGiftMode.value ? { clearOriginalPrice: true } : originalPriceYuan.value.trim()
          ? { originalPriceMinor: parseYuanToMinor(originalPriceYuan.value) ?? 0 }
          : { clearOriginalPrice: true }),
        tradeLocation: tradeLocation.value.trim(),
        ...(campusId.value === (editBaseline.value?.campusId ?? '') ? {}
          : campusId.value ? { campusId: campusId.value } : { clearCampus: true }),
        // 契约：null=不改、0=清空；输入框为空即明确清空商品重量。
        weightGrams: parseWeightGrams(weightInput.value) ?? 0,
        ...(stockAdjustment ? { stockAdjustment } : {}),
        ...(disclosure ? { disclosure } : {}),
      }, composeWriteOptions)
      if (!hasCurrentSession()) return
      feigeToast(t('mini.tpl.changes-saved'), { icon: 'success' })
      try {
        await Taro.navigateBack?.()
      } catch {
        await Taro.switchTab?.({ url: '/v2/pages/feed/index' })
      }
      return
    }
    const body: ListingCreateInput = {
      title: title.value.trim(),
      description: description.value.trim(),
      conditionLevel: conditionLevel.value,
      priceAmountMinor: freeGiftMode.value ? 0 : parseYuanToMinor(priceYuan.value) ?? 0,
      currency: CURRENCY_CNY,
      contactPolicy: contactPolicy.value,
      tradeMode: freeGiftMode.value ? 'F2F' : tradeMode.value,
      stockQuantity: stockQuantity.value,
      ...(!freeGiftMode.value && errandPricing.value?.enabled ? { feeBearer: feeBearer.value } : {}),
      // V169：重量是商品事实，不是"这一次估算的输入"——填了才带，不填就不带（服务端存 0）
      ...(!freeGiftMode.value && parseWeightGrams(weightInput.value) !== null
        ? { weightGrams: parseWeightGrams(weightInput.value) as number }
        : {}),
      ...(originalPriceYuan.value.trim()
        ? { originalPriceMinor: parseYuanToMinor(originalPriceYuan.value) ?? 0 }
        : {}),
      ...(category.value.trim() ? { category: category.value.trim() } : {}),
      ...(imageMediaIds.value.length > 0 ? { mediaIds: imageMediaIds.value } : {}),
      ...(tradeLocation.value.trim() ? { tradeLocation: tradeLocation.value.trim() } : {}),
      ...(campusId.value ? { campusId: campusId.value } : {}),
      ...(disclosure ? { disclosure } : {}),
      ...(sellerTerms ? { sellerTerms } : {}),
    }
    const result = await createListing(body, composeWriteOptions)
    if (!hasCurrentSession()) return
    published.value = result
    // 先清掉未触发的防抖写盘，再删草稿：避免 remove 之后被挂起的 300ms 定时器回写一份旧草稿
    if (draftSaveTimer) { clearTimeout(draftSaveTimer); draftSaveTimer = undefined }
    if (draftStorageKey) Taro.removeStorageSync?.(draftStorageKey)
    // 开启商品审核时发布落的是 REVIEWING——校内列表看不见它，说"已发布"是骗人
    feigeToast(published.value.state === 'REVIEWING' ? t('mini.tpl.submitted-listed-after-approval') : t('mini.tpl.item-published'), { icon: 'success' })
    // 分享/扫码直达时本页可能是栈底：navigateBack 失败兜底回首页，别把用户困在已清空的表单页
    try {
      await Taro.navigateBack?.()
    } catch {
      await Taro.switchTab?.({ url: '/v2/pages/feed/index' })
    }
  } catch (cause) {
    if (!hasCurrentSession()) return
    submitRemedy.value = schoolActionRemedy(cause)
    if ((!editing.value || relisting.value) && cause instanceof V2ApiError && cause.httpStatus === 409) {
      const previousTerms = sellerTermsIdentity(policy.value)
      await loadPolicy()
      if (!hasCurrentSession()) return
      if (previousTerms !== sellerTermsIdentity(policy.value)) {
        serverErrorLines.value = [t('mini.listingPublish.sellerTermsChanged')]
        return
      }
    }
    // 编辑态 409 = 商品在别处被改过：不把旧快照再发一次，锁保存并让用户显式重载基线
    if (editing.value && cause instanceof V2ApiError && cause.httpStatus === 409) {
      editConflict.value = true
      void loadDisclosureTemplates()
      serverErrorLines.value = []
      feigeToast(t('mini.listingPublish.editConflictToast'))
      return
    }
    if (cause instanceof V2ApiError && cause.httpStatus === 409 && category.value.trim()) {
      void loadDisclosureTemplates()
    }
    // 发布/保存失败不退页不伪装成功：信封 message + details 字符串逐条展示，表单内容保留
    serverErrorLines.value = collectServerErrorLines(cause, editing.value ? t('mini.tpl.save-failed-try-again-later') : t('mini.tpl.publish-failed-try-again-later'))
  } finally {
    submitting.value = false
  }
}

defineExpose({
  title,
  description,
  conditionLevel,
  priceYuan,
  freeGiftMode,
  setFreeGiftMode,
  category,
  contactPolicy,
  policy,
  policyError,
  policyGateTitle,
  policyGateHint,
  quotaSummary,
  loadPolicy,
  fieldErrors,
  serverErrorLines,
  submitting,
  published,
  imagePaths,
  imageMediaIds,
  imageFailedFlags,
  imageTiles,
  imageUploading,
  hasFailedImage,
  imageError,
  parseYuanToMinor,
  minorToYuanInput,
  CATEGORY_PRESETS,
  pickAndUploadImages,
  pickFromAlbum,
  uploadImages,
  retryFailedUploads,
  retryOne,
  moveImage,
  removeImage,
  restoreDraft,
  validate,
  submit,
  onAddressPicked,
  editListingId,
  editing,
  editState,
  editError,
  editConflict,
  editBaseline,
  loadForEdit,
  reloadEditConflict,
})
</script>

<style lang="scss">
.v2-listing {
  min-height: 100vh;
  min-height: 100dvh;
  background: var(--feige-bg);
  /* 左右边距 28rpx；底部留白 ≥ 固定创作栏高度 + 安全区 */
  padding: 0 28rpx calc(140rpx + env(safe-area-inset-bottom));
  box-sizing: border-box;

  /* 顶栏已换成公共页头 FeigeTopbar，这里只剩右槽的"取消"文字 */
  &__cancel { flex-shrink: 0; font-size: calc(36rpx * var(--feige-font-scale, 1)); font-weight: 400; color: var(--feige-text); }

  /* 表单区块：块间间距 24rpx，无卡片容器，贴近 Threads 平铺流 */
  &__panel { display: flex; flex-direction: column; gap: 24rpx; padding-top: 12rpx; }

  /* 资格/编辑提示条：浅底通栏，不抢表单视觉 */
  &__notice {
    display: flex; flex-direction: column; gap: 10rpx;
    margin-top: 16rpx; padding: 20rpx 24rpx;
    background: var(--feige-surface-muted);
    border-radius: var(--feige-radius-md);
    &--error { border: 2rpx solid var(--feige-danger); }
  }
  &__notice-title { font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__graduation-title { font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-primary); }

  &__section-head {
    display: flex; align-items: baseline; justify-content: space-between; gap: 16rpx;
  }
  &__label { font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text-secondary); }
  &__counter {
    font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary);
    font-variant-numeric: tabular-nums;
  }

  /* 输入区：与全站表单同一口径（84rpx 高、28rpx 内边距、28rpx 字号、field-bg 底、md 圆角） */
  &__input {
    width: 100%; height: 84rpx; padding: 0 28rpx; box-sizing: border-box;
    background: var(--feige-field-bg); border: 0; border-radius: var(--feige-radius-md);
    font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-text);
  }
  /* 占位色：weapp 只认 placeholder-class（wxss 不支持 ::placeholder），H5 由全局
     .weui-input::placeholder 收口。两者同色，保证不再出现两层不同位置的字。 */
  &__ph { color: var(--feige-text-placeholder); font-size: calc(28rpx * var(--feige-font-scale, 1)); }
  &__input--flex { flex: 1; min-width: 0; }
  /* 多行框外观画在外层：Taro 的 textarea 本体被全局规则强制透明 */
  &__field { position: relative; }
  /* 价格占位与输入框同一个盒子里：不再靠 left:70rpx 猜 ¥ 的宽度，字体缩放后也不会错位 */
  &__price-field { position: relative; flex: 1; min-width: 0; display: flex; }
  &__field-area {
    position: relative; width: 100%; box-sizing: border-box; padding: 18rpx 28rpx;
    background: var(--feige-field-bg); border-radius: var(--feige-radius-md);
  }
  &__textarea {
    width: 100%; min-height: 200rpx; padding: 0;
    background: transparent; border: 0;
    font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-text); line-height: 1.55; box-sizing: border-box;
    /* Taro 把 textarea 标签改写成外层 taro-textarea-core，内层真正的 <textarea> 要穿透：
       不穿透的话 UA 的拉伸把手会留在右下角，屏幕上就是描述框角落里那个孤零零的小点 */
    .taro-textarea {
      width: 100%; min-height: inherit; padding: 0;
      background: transparent; border: 0; outline: none; resize: none;
      font: inherit; color: var(--feige-text); line-height: inherit;
    }
  }

  /* 价格行：¥ 前缀 + 大数字，整行做成输入框 */
  &__price-row {
    position: relative;
    display: flex; align-items: center; gap: 12rpx;
    height: 96rpx; padding: 0 28rpx; box-sizing: border-box;
    background: var(--feige-field-bg); border-radius: var(--feige-radius-md);
  }
  &__price-symbol { font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__gift-mode { display: flex; align-items: center; flex-wrap: wrap; gap: 12rpx; }
  &__gift-toggle {
    margin: 0; padding: 10rpx 24rpx; border: 1rpx solid var(--feige-border);
    border-radius: var(--feige-radius-full); background: var(--feige-surface-muted);
    color: var(--feige-text-secondary); font-size: calc(24rpx * var(--feige-font-scale, 1)); line-height: 1.5;
    &--on { border-color: var(--feige-primary); background: var(--feige-primary-soft); color: var(--feige-primary); font-weight: 600; }
  }
  &__free-gift-label { color: var(--feige-primary); font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 700; }
  &__price-input {
    flex: 1; min-width: 0; height: 64rpx;
    background: transparent; border: 0;
    font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text);
    /* 占位跟随正文色号但弱一档、不加粗（原生一层，别再加自绘层） */
    &::placeholder { color: var(--feige-text-placeholder); font-weight: 400; }
  }

  /* 胶囊选择器（分类/成色/联系方式/匿名）：选中主色高亮 */
  &__chips { display: flex; flex-wrap: wrap; gap: 14rpx; }
  &__chip {
    padding: 12rpx 28rpx; border-radius: var(--feige-radius-full);
    background: var(--feige-surface-muted);
    font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary);
    transition: color 120ms ease, background-color 120ms ease;
    &--on { background: var(--feige-primary-soft); color: var(--feige-primary); font-weight: 600; }
  }

  /* 地址行 */
  &__addr-row { display: flex; align-items: center; gap: 14rpx; }

  /* ── 图片缩略图网格（Threads/IG composer 口径）：132rpx 方块 ── */
  &__media { display: flex; flex-wrap: wrap; gap: 14rpx; }
  &__media-item {
    position: relative;
    width: 132rpx; height: 132rpx;
    border-radius: var(--feige-radius-md);
    overflow: hidden;
    background: var(--feige-surface-muted);
  }
  &__media-thumb { width: 100%; height: 100%; display: block; }
  &__media-thumb--placeholder {
    display: flex; align-items: center; justify-content: center;
    font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary);
  }
  &__media-cover {
    position: absolute; left: 0; top: 0;
    padding: 4rpx 14rpx;
    background: rgba(16, 16, 16, 0.62); color: var(--feige-on-media);
    border-radius: 0 var(--feige-radius-md) 0 0;
    font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600;
  }
  &__media-mask {
    position: absolute; top: 0; right: 0; bottom: 0; left: 0;
    background: rgba(0, 0, 0, 0.45);
    display: flex; align-items: center; justify-content: center;
    text { color: var(--feige-on-media); font-size: calc(24rpx * var(--feige-font-scale, 1)); }
  }
  &__media-spinner {
    width: 40rpx; height: 40rpx;
    border-width: 4rpx;
    border-color: rgba(255, 255, 255, 0.35);
    border-top-color: var(--feige-on-media);
  }
  &__media-remove-hit {
    position: absolute; top: 0; right: 0;
    width: 72rpx; height: 72rpx;
    display: flex; align-items: flex-start; justify-content: flex-end;
    padding: 4rpx; box-sizing: border-box;
  }
  &__media-remove {
    width: 40rpx; height: 40rpx; border-radius: 50%;
    background: rgba(0, 0, 0, 0.55);
    display: flex; align-items: center; justify-content: center;
    text { color: var(--feige-on-media); font-size: 32rpx; line-height: 1; margin-top: -4rpx; } /* a11y:fixed: 删除按钮图标固定 */
  }
  &__media-add {
    display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 6rpx;
    border: 2rpx dashed var(--feige-border-strong); background: var(--feige-surface);
    &:active { transform: scale(0.97); }
  }
  &__media-plus { font-size: calc(48rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); line-height: 1; }
  &__media-add-label { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__media-actions { display: flex; flex-wrap: wrap; gap: 24rpx; }

  /* 文字链接按钮（拍照 / 地址簿 / 重试全部） */
  &__link { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-primary); font-weight: 600; }
  &__link--warn { color: var(--feige-gold); }

  /* 次级小按钮（闸门重试）：浅底胶囊 */
  &__pill-btn {
    align-self: flex-start;
    height: 68rpx; line-height: 68rpx; padding: 0 36rpx;
    background: var(--feige-surface-muted); color: var(--feige-text);
    border: 0; border-radius: var(--feige-radius-full);
    font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600;
    &::after { border: 0; }
  }
  /* 闸门主行动（去认证 / 会员）：CTA 蓝胶囊 */
  &__cta-btn {
    align-self: flex-start;
    height: 68rpx; line-height: 68rpx; padding: 0 44rpx;
    background: var(--feige-cta); color: var(--feige-on-cta);
    border: 0; border-radius: var(--feige-radius-full);
    font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 700;
    &::after { border: 0; }
    &:active { transform: scale(0.97); }
  }

  &__server-errors { display: flex; flex-direction: column; gap: 6rpx; margin-top: 16rpx; }

  /* ── Threads 式底部固定创作栏：右侧全圆角胶囊 CTA ── */
  &__bottombar {
    position: fixed; left: 50%; right: auto; transform: translateX(-50%);
    width: 100%; max-width: var(--h5-app-w); box-sizing: border-box;
    bottom: 0; z-index: 20;
    background: var(--feige-bg);
    border-top: 1PX solid var(--feige-border);
    padding: 16rpx 28rpx calc(16rpx + env(safe-area-inset-bottom));
    display: flex;

    /* H5 全局底栏（61PX）避让：整条抬到其上方；weapp 不启用 */
    &--h5nav { bottom: var(--h5-bottomnav-h, 61PX); }
  }
  /* 主 CTA：可用态 CTA 蓝全圆角胶囊；禁用态灰底灰字（Threads composer 口径） */
  &__submit {
    /* 全站主 CTA 口径：底部全宽 88rpx（7.补.68 归位，此前是 Threads 式右侧 76rpx 胶囊） */
    box-sizing: border-box; width: 100%;
    margin: 0; padding: 0; height: 88rpx; line-height: 88rpx;
    background: var(--feige-cta); color: var(--feige-on-cta);
    border: 0; border-radius: var(--feige-radius-full);
    font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700;
    transition: transform 120ms ease;
    &::after { border: 0; }
    &:active { transform: scale(0.97); }
    &[disabled] { opacity: 1; background: var(--feige-surface-muted); color: var(--feige-text-secondary); transform: none; }
  }

  &__hint { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); line-height: 1.5; }
  &__error { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-danger-text); line-height: 1.4; }
}
</style>
