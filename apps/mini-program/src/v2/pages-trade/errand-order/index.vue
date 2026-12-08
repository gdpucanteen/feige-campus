<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <!-- 整页低代码宿主：errand-order-lowcode 已发布 → 渲染整页；未发布/失败 → 原生兜底 -->
  <LowcodeShell page-key="errand-order-lowcode">
  <view class="v2-errand">
    <!-- ═══════════════════════════════════════════════════════════
         顶部壳（低代码可配区 / top shell slot）：顶栏 + 筛选 Tab
         —— 返回/标题 + 我发布的/我接的/接单广场 切换；后续低代码化可整体替换
         ═══════════════════════════════════════════════════════════ -->
    <LowcodeShell page-key="errand-order-shell" />
    <!-- Threads 顶栏三段式：返回 | 居中标题 | 占位 -->
    <FeigeTopbar :title="view === 'detail' ? t('mini.errandOrder.titleDetail') : t('mini.errandOrder.titleList')" sticky fallback="/v2/pages/feed/index" />
    <!-- ═══════════════════════════════════════════════════════════
         顶部壳：顶栏到此结束（筛选 Tab 在下方 body 内随列表模式渲染）
         ═══════════════════════════════════════════════════════════ -->

    <feige-loading v-if="state === 'loading'" />

    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="load" />

    <view v-else class="v2-errand__body">
      <!-- ═══════════════════════════════════════════════════════════
           底部壳（低代码可配区 / bottom shell slot）：发布按钮（FAB，视觉固定于底部）
           —— 跳转跑腿发布页；后续低代码化可整体替换为配置化 CTA
           ═══════════════════════════════════════════════════════════ -->
      <!-- 发布入口：POST /errand/orders 已上线（创建 = UNPAID 待支付，支付托管接入前不入接单广场） -->
      <view class="v2-errand__fab" @tap="goPublish">
        <view class="feige-i feige-i-plus-white v2-errand__fab-icon" />
        <text>{{ t('mini.common.publishErrand') }}</text>
      </view>
      <!-- ═══════════════════════════════════════════════════════════
           底部壳 end
           ═══════════════════════════════════════════════════════════ -->

      <!-- 顶部壳续：筛选 Tab（列表模式才渲染；与顶栏同属可配区） -->
      <!-- 列表模式：我发布的 / 我接的；详情模式（?id=）不显示 tab -->
      <view v-if="view === 'list'" class="v2-errand__tabs">
        <text
          v-for="tab in TABS"
          :key="tab.key"
          class="v2-errand__tab"
          :class="{ 'v2-errand__tab--active': activeTab === tab.key }"
          @tap="switchTab(tab.key)"
        >{{ tab.label }}</text>
      </view>
      <scroll-view
        v-if="view === 'list' && activeTab !== 'OPEN'"
        class="v2-errand__state-filters"
        scroll-x
        :show-scrollbar="false"
      >
        <view class="v2-errand__state-filter-track">
          <text
            v-for="tab in ORDER_STATE_FILTERS"
            :key="tab.value || 'ALL'"
            class="v2-errand__state-filter"
            :class="{ 'v2-errand__state-filter--active': orderStateFilter === tab.value }"
            @tap="setOrderStateFilter(tab.value)"
          >{{ tab.label }}</text>
        </view>
      </scroll-view>
      <!-- ═══════════════════════════════════════════════════════════
           顶部壳 end（顶栏 + 筛选 Tab）
           ═══════════════════════════════════════════════════════════ -->

      <!-- ═══════════════════════════════════════════════════════════
           业务芯（硬编码 / business core）：订单列表 —— 保持不动
           ═══════════════════════════════════════════════════════════ -->
      <!-- 交接收件箱：别人要转给我的单（承接确认前我不在订单参与方之列，这是唯一发现入口）。
           放在卡片列表之外：骑手自己一单都没有时也必须能看到它。 -->
      <view v-if="!showGate && incomingHandoffs.length > 0" class="v2-errand__card v2-errand__handoff-inbox">
        <text class="v2-errand__section">{{ t('mini.errandOrder.handoffIncomingTitle') }}</text>
        <view v-for="handoff in incomingHandoffs" :key="handoff.id" class="v2-errand__handoff-inbox-row">
          <text class="v2-errand__meta">{{ t('mini.errandOrder.handoffIncomingLine', {
            order: shortId(handoff.orderId), rider: shortId(handoff.fromRider),
          }) }}</text>
          <button class="v2-errand__primary" :disabled="handoffBusyId !== ''" @tap="confirmIncomingHandoff(handoff)">
            {{ handoffBusyId === handoff.id ? t('mini.common.processing') : t('mini.errandOrder.handoffConfirm') }}
          </button>
        </view>
      </view>

      <!-- 骑手 tab 资格闸门：先查资格，未入驻/未通过不给看可接订单，如实给出去入驻入口 -->
      <view v-if="showGate" class="v2-errand__card v2-errand__gate">
        <text class="v2-errand__section">{{ riderGate === 'not-onboarded' ? t('mini.errandOrder.riderNotOnboarded') : t('mini.errandOrder.riderGateDenied') }}</text>
        <text v-for="reason in riderGateReasons" :key="reason" class="v2-errand__meta">{{ reason }}</text>
        <button class="v2-errand__primary" @tap="goRiderOnboarding">{{ t('mini.errandOrder.riderOnboarding') }}</button>
      </view>

      <template v-else-if="showCards">
        <view v-for="item in visibleOrders" :key="item.id" class="v2-errand__card">
          <text class="v2-errand__state" :class="stateTagClass(item.state)">{{ errandStateLabel(item.state) }}</text>
          <text class="v2-errand__meta">{{ t('mini.errandOrder.labelService') }}{{ errandServiceLabel(item.serviceType ?? '') || t('mini.tpl.errand') }} · {{ t('mini.errandOrder.labelReward') }}{{ formatMoney(item.rewardAmountMinor, item.currency) }}</text>
          <!-- 骑手净额（对接单/履约中的骑手）：悬赏减平台佣金后的预计到手，契约 riderEarningAmountMinor -->
          <text v-if="roleFor() === 'RIDER' && item.riderEarningAmountMinor != null" class="v2-errand__meta">{{ t('mini.errandOrder.labelRiderNet') }}{{ formatMoney(item.riderEarningAmountMinor, item.currency) }}</text>
          <text v-if="item.pickupLocation" class="v2-errand__meta">{{ t('mini.errandOrder.labelPickup') }}{{ squareAddress(item.pickupLocation) }}</text>
          <text v-if="item.dropoffLocation" class="v2-errand__meta">{{ t('mini.errandOrder.labelDropoff') }}{{ squareAddress(item.dropoffLocation) }}</text>
          <!-- 物品/时限事实（V74）：物品类型必发，描述/价值声明未填缺席；要求送达时间 = 发单时冻结的 serviceWindowEnd -->
          <text v-if="item.itemType" class="v2-errand__meta">{{ t('mini.errandOrder.labelItem') }}{{ errandItemLabel(item.itemType) }}{{ item.itemDescription ? ` · ${item.itemDescription}` : '' }}<template v-if="item.itemValueMinor != null"> · {{ t('mini.errandOrder.labelValue') }} {{ formatMoney(item.itemValueMinor, item.currency) }}</template></text>
        <!-- 来源事实（V154）：只做展示，不代表跑腿送达会驱动来源单状态 -->
        <text v-if="item.source" class="v2-errand__meta">{{ t('mini.errandOrder.labelSource') }}{{ errandSourceLabel(item.source.kind) }} · {{ shortId(item.source.sourceOrderId) }}</text>
          <text v-if="item.expectedWindowEnd" class="v2-errand__meta">{{ t('mini.errandOrder.expectedDeliveryPrefix') }}{{ t('mini.errandOrder.expectedDelivery', { time: formatDateTime(item.expectedWindowEnd) }) }}<template v-if="deliveryTimeRemaining(item)">（{{ deliveryTimeRemaining(item) }}）</template></text>
          <!-- 节点时限外显（V185）：接单/取货/送达/售后期四个截止都由服务端按本单快照算好，逾期是真的会执行的闸 -->
          <text v-if="nodeDeadlineText(item)" class="v2-errand__deadline">{{ nodeDeadlineText(item) }}</text>

          <!-- 自动完结倒计时：只按服务端 autoCompleteDeadlineAt - serverNow 推导，不用本机时钟 -->
          <text v-if="autoCompletionCountdown(item)" class="v2-errand__countdown">{{ autoCompletionCountdown(item) }}</text>

          <!-- 裁决终态只展示参与方需要知道的稳定结果；管理员理由、内部工单和资金细节不进入订单视图。 -->
          <text v-if="disputeResultText(item)" class="v2-errand__dispute-result">{{ disputeResultText(item) }}</text>

          <text class="v2-errand__meta">{{ t('mini.tpl.created') }}{{ formatDateTime(item.createdAt) }}</text>

          <!-- 履约证据墙（V4 二批 GET /evidence）：待确认/完成态按 stage 分组渲染；
               加载失败给重试入口，不做假数据；照片本体查看端点未上线，mediaId 只展示 -->
          <view v-if="showEvidenceWall(item)" class="v2-errand__evidence">
            <text class="v2-errand__section">{{ t('mini.tpl.fulfillment-evidence') }}</text>
            <template v-if="evidenceErrorOf(item)">
              <text class="v2-errand__error">{{ evidenceErrorOf(item) }}</text>
              <button class="v2-errand__option-btn" @tap="reloadEvidence(item)">{{ t('mini.tpl.retry-loading-evidence') }}</button>
            </template>
            <template v-else-if="evidenceLoadingOf(item)">
              <text class="v2-errand__meta">{{ t('mini.tpl.loading-evidence') }}</text>
            </template>
            <template v-else-if="evidenceGroupsOf(item).length > 0">
              <view v-for="group in evidenceGroupsOf(item)" :key="group.stage" class="v2-errand__evidence-group">
                <text class="v2-errand__meta">{{ group.label }}</text>
                <view v-for="entry in group.items" :key="entry.evidenceId" class="v2-errand__evidence-row">
                  <FeigeImage
                    v-if="entry.url"
                    :src="entry.url"
                    mode="aspectFill"
                    class="v2-errand__evidence-thumb"
                    @tap="previewEvidence(entry.url)"
                  />
                  <text class="v2-errand__meta">{{ evidenceItemText(entry) }}</text>
                </view>
              </view>
            </template>
            <text v-else class="v2-errand__meta">{{ t('mini.tpl.no-valid-evidence-yet-contact-support-to-verify') }}</text>
          </view>

          <!-- 对方联系方式（V4 二批 GET /contact）：窗口内真实号可复制/拨打并留痕；
               masked 只显示脱敏号；hidden/加载失败如实显示已隐藏，绝不伪装成可见 -->
          <view class="v2-errand__contact">
            <text class="v2-errand__meta">{{ t('mini.tpl.contact-2') }}{{ contactTextOf(item) }}</text>
            <button v-if="contactCopyableOf(item)" class="v2-errand__option-btn v2-errand__option-btn--inline" @tap="copyContactPhone(item)">{{ t('mini.tpl.copy') }}</button>
            <button v-if="contactCopyableOf(item)" class="v2-errand__option-btn v2-errand__option-btn--inline" @tap="callContactPhone(item)">{{ t('mini.tpl.call') }}</button>
          </view>

          <!-- 发布者看骑手位置（GET /location）：履约中按展示精度显示最后上报点与更新时间，
               精确坐标不下发；骑手未同意/无轨迹点如实显示占位，不编造地图。 -->
          <view v-if="riderLocationVisible(item)" class="v2-errand__location">
            <text class="v2-errand__meta">{{ t('mini.tpl.rider-location') }}{{ riderLocationTextOf(item) }}</text>
          </view>

          <!-- 定位上报连续失败徽标：如实透出，不静默吞掉 -->
          <text v-if="locationReportDegraded(item)" class="v2-errand__error">{{ t('mini.tpl.location-reporting-issue') }}</text>

          <!-- 发布者：UNPAID 单给t('mini.tpl.pay')入口（渠道未装配 503 如实呈现，绝不伪装成功） -->
          <button
            v-if="roleFor() === 'PUBLISHER' && item.state === 'UNPAID'"
            class="v2-errand__primary"
            :disabled="pendingOrderId !== ''"
            @tap="handlePay(item)"
          >{{ pendingOrderId === item.id ? t('mini.tpl.starting-payment-2') : t('mini.tpl.pay') }}</button>

          <!-- 发布者：未接单前可取消（二次确认；原因按契约枚举固定为发布者取消） -->
          <button
            v-if="roleFor() === 'PUBLISHER' && publisherCanCancel(item)"
            class="v2-errand__ghost"
            :disabled="pendingOrderId !== ''"
            @tap="handleCancel(item)"
          >{{ pendingOrderId === item.id ? t('mini.common.processing') : t('mini.common.cancelOrder') }}</button>

          <!-- 骑手：PAID 才是可接单态（接单广场 / 我接的都一样；并发抢单由服务端 CAS 裁决） -->
          <button
            v-if="activeTab === 'OPEN' && item.state === 'PAID'"
            class="v2-errand__primary"
            :disabled="pendingOrderId !== ''"
            @tap="handleAccept(item)"
          >{{ pendingOrderId === item.id ? t('mini.common.processing') : t('mini.tpl.accept-order') }}</button>

          <!-- 骑手：ACCEPTED → 取件（阶段证据随动作提交，必交与否由订单快照策略在服务端裁决） -->
          <view v-if="roleFor() === 'RIDER' && item.state === 'ACCEPTED'" class="v2-errand__actions">
            <view class="v2-errand__proofs">
              <text v-for="path in proofPreviewsByOrder[item.id] ?? []" :key="path" class="v2-errand__proof">{{ t('mini.tpl.selected-proof') }}{{ path.split('/').pop() }}</text>
              <text class="v2-errand__meta">{{ t('mini.tpl.upload-pickup-proof-as-required-by-the-order-pol') }}</text>
            </view>
            <button v-if="proofUploadAllowed(item, 'pickup')" class="v2-errand__option-btn" :disabled="proofUploadingOrderId === item.id" @tap="handleChooseProof(item)">
              {{ proofUploadingOrderId === item.id ? t('mini.common.uploading') : t('mini.tpl.take-select-pickup-proof') }}
            </button>
            <button class="v2-errand__primary" :disabled="pendingOrderId !== '' || !proofRequirementSatisfied(item, 'pickup') || proofUploadingOrderId === item.id" @tap="handlePickup(item)">
              {{ pendingOrderId === item.id ? t('mini.common.processing') : t('mini.tpl.confirm-pickup') }}
            </button>
            <!-- 误接出口：退回广场、不动资金（取件后本块消失，服务端 409 兜底） -->
            <button class="v2-errand__ghost" :disabled="pendingOrderId !== ''" @tap="handleRelease(item)">
              {{ pendingOrderId === item.id ? t('mini.common.processing') : t('mini.tpl.decline-order') }}
            </button>
          </view>

          <!-- 骑手：PICKED_UP → 送达（送达凭证必须真实上传，拒绝手填 mediaId） -->
          <view v-if="roleFor() === 'RIDER' && item.state === 'PICKED_UP'" class="v2-errand__actions">
            <view class="v2-errand__proofs">
              <text v-for="path in proofPreviewsByOrder[item.id] ?? []" :key="path" class="v2-errand__proof">{{ t('mini.tpl.selected-proof') }}{{ path.split('/').pop() }}</text>
              <text v-if="proofMissingCount(item, 'delivery') > 0" class="v2-errand__meta">{{ t('mini.tpl.upload-at-least-one-delivery-proof') }}</text>
            </view>
            <button v-if="proofUploadAllowed(item, 'delivery')" class="v2-errand__option-btn" :disabled="proofUploadingOrderId === item.id" @tap="handleChooseProof(item)">
              {{ proofUploadingOrderId === item.id ? t('mini.common.uploading') : t('mini.tpl.take-select-delivery-proof') }}
            </button>
            <button
              class="v2-errand__primary"
              :disabled="pendingOrderId !== '' || !proofRequirementSatisfied(item, 'delivery') || proofUploadingOrderId === item.id"
              @tap="handleDeliver(item)"
            >{{ pendingOrderId === item.id ? t('mini.common.processing') : t('mini.tpl.confirm-delivery') }}</button>
          </view>

          <!-- 骑手：中转交接（ACCEPTED/PICKED_UP）。承接人必须填对方骑手账号 ID（对方可在个人页复制）；
               要约发出去后由对方在"交接收件箱"确认，发起方在确认前可撤回。 -->
          <view v-if="roleFor() === 'RIDER' && (item.state === 'ACCEPTED' || item.state === 'PICKED_UP')" class="v2-errand__actions">
            <button class="v2-errand__ghost" :disabled="handoffBusyId !== ''" @tap="toggleHandoffPanel(item)">
              {{ t('mini.errandOrder.handoffAction') }}
            </button>
            <view v-if="handoffPanelOrderId === item.id" class="v2-errand__handoff">
              <text v-if="handoffLoadingOrderId === item.id" class="v2-errand__meta">{{ t('mini.common.loading') }}</text>
              <template v-else-if="handoffByOrder[item.id]?.status === 'OFFERED'">
                <text class="v2-errand__meta">{{ t('mini.errandOrder.handoffOfferedTo', {
                  rider: shortId(handoffByOrder[item.id]?.toRider ?? ''),
                }) }}</text>
                <button class="v2-errand__ghost" :disabled="handoffBusyId !== ''" @tap="withdrawHandoff(item)">
                  {{ handoffBusyId === item.id ? t('mini.common.processing') : t('mini.errandOrder.handoffWithdraw') }}
                </button>
              </template>
              <template v-else>
                <input v-model="handoffTargets[item.id]" placeholder-class="feige-ph" cursor-spacing="20" class="v2-errand__input"
                       :placeholder="t('mini.errandOrder.handoffTargetPlaceholder')" />
                <button class="v2-errand__primary" :disabled="handoffBusyId !== ''" @tap="offerHandoff(item)">
                  {{ handoffBusyId === item.id ? t('mini.common.processing') : t('mini.errandOrder.handoffOffer') }}
                </button>
              </template>
            </view>
          </view>

          <!-- 骑手：待确认 → 提交四位收货码完成（码值只在服务端裁决，无任何本地绕过入口） -->
          <view v-if="roleFor() === 'RIDER' && item.state === 'DELIVERED_AWAITING_CONFIRMATION'" class="v2-errand__actions">
            <text class="v2-errand__meta">{{ t('mini.tpl.ask-the-poster-for-the-4-digit-receipt-code-the-') }}</text>
            <input v-model="receiptFormOf(item.id).code" placeholder-class="feige-ph"
              cursor-spacing="20"
              class="v2-errand__input"
              type="number"
              :maxlength="4"
              :placeholder="t('mini.tpl.4-digit-receipt-code')"
            />
            <button class="v2-errand__primary" :disabled="pendingOrderId !== ''" @tap="handleReceiptCode(item)">
              {{ pendingOrderId === item.id ? t('mini.common.processing') : t('mini.tpl.submit-receipt-code') }}
            </button>
          </view>

          <!-- 发布者：待确认期直接展示当前四位收货码（GET /receipt-code，只读明文），不必先点t('mini.tpl.regenerate-code')；
               换码成功后本卡片同步为新码；冷却 429 如实提示，服务端失败不伪装成功 -->
          <view v-if="roleFor() === 'PUBLISHER' && item.state === 'DELIVERED_AWAITING_CONFIRMATION'" class="v2-errand__actions">
            <text v-if="receiptCodeOf(item)" class="v2-errand__code">
              {{ t('mini.tpl.current-receipt-code') }} {{ receiptCodeOf(item) }} {{ t('mini.tpl.tell-the-rider-the-code-the-old-code-expires-aft') }}
            </text>
            <text v-else class="v2-errand__meta">{{ t('mini.tpl.loading-receipt-code-you-can-regenerate-it-the-o') }}</text>
            <button class="v2-errand__option-btn" :disabled="regeneratingOrderId !== ''" @tap="handleRegenerateReceiptCode(item)">
              {{ regeneratingOrderId === item.id ? t('mini.tpl.regenerating') : t('mini.tpl.regenerate-code') }}
            </button>
          </view>

          <!-- 发布者：待确认期异议 / 完成态售后申请（disputeStatus=OPEN 时幂等禁用） -->
          <view v-if="roleFor() === 'PUBLISHER' && publisherCanDispute(item)" class="v2-errand__actions">
            <text class="v2-errand__meta">{{ afterSaleMode(item) ? t('mini.tpl.issue-with-this-service-request-after-sales-supp') : t('mini.tpl.submitting-an-issue-pauses-auto-completion-until') }}</text>
            <input v-model="disputeFormOf(item.id).category" placeholder-class="feige-ph" cursor-spacing="20" class="v2-errand__input" :placeholder="t('mini.tpl.issue-category-e-g-missing-damaged-late')" />
            <input v-model="disputeFormOf(item.id).description" placeholder-class="feige-ph" cursor-spacing="20" class="v2-errand__input" :placeholder="t('mini.tpl.issue-description-state-what-happened')" />
            <button
              class="v2-errand__ghost"
              :disabled="pendingOrderId !== '' || disputeBlocked(item)"
              @tap="handleDispute(item)"
            >{{ disputeBlocked(item) ? t('mini.tpl.issue-in-progress') : disputeButtonLabel(item) }}</button>
          </view>

          <!-- 催单（P1）：发单人 → 履约中骑手；冷却窗在服务端裁决（429 有专属文案） -->
          <view v-if="roleFor() === 'PUBLISHER' && canUrge(item)" class="v2-errand__actions">
            <text class="v2-errand__meta">{{ t('mini.errandUrge.hint') }}</text>
            <button class="v2-errand__ghost" :disabled="urgePendingId === item.id"
              @tap="urgeOrder(item)">{{ t('mini.errandUrge.button') }}</button>
          </view>

          <view v-if="activeTab !== 'OPEN'" class="v2-errand__actions">
            <button class="v2-errand__option-btn" @tap="askOrderHelp(item)">
              {{ t('mini.errandOrder.askOrderHelp') }}
            </button>
          </view>

          <!-- 双向评价（P0-1）：完结态可评，一人一单一次；互不可见在服务端裁决 -->
          <view v-if="isCompletedState(item)" class="v2-errand__actions">
            <text class="v2-errand__meta">{{ t('mini.errandRating.title') }}</text>
            <template v-if="ratingFormOf(item.id).submitted">
              <text class="v2-errand__meta">{{ t('mini.errandRating.ratedAs', { stars: ratingFormOf(item.id).stars }) }}{{ ratingFormOf(item.id).tags.length ? ' · ' + ratingFormOf(item.id).tags.join('、') : '' }}</text>
            </template>
            <template v-else>
              <view class="v2-errand__rating-row">
                <text v-for="s in [1, 2, 3, 4, 5]" :key="s" class="v2-errand__rating-star"
                  :class="{ 'v2-errand__rating-star--on': ratingFormOf(item.id).stars >= s }"
                  @tap="ratingFormOf(item.id).stars = s">★</text>
              </view>
              <view class="v2-errand__rating-row">
                <text v-for="tag in ratingTagOptions()" :key="tag" class="v2-errand__rating-tag"
                  :class="{ 'v2-errand__rating-tag--on': ratingFormOf(item.id).tags.includes(tag) }"
                  @tap="toggleRatingTag(item.id, tag)">{{ tag }}</text>
              </view>
              <input v-model="ratingFormOf(item.id).comment" placeholder-class="feige-ph" cursor-spacing="20" class="v2-errand__input"
                :placeholder="t('mini.errandRating.commentPlaceholder')" />
              <button class="v2-errand__ghost" :disabled="ratingFormOf(item.id).pending"
                @tap="submitRating(item)">{{ t('mini.errandRating.submit') }}</button>
            </template>
          </view>

          <text v-if="feedbackOrderId === item.id" :class="actionOk ? 'v2-errand__ok' : 'v2-errand__error'">{{ feedback }}</text>
        </view>
      </template>

      <FeigeEmpty v-if="showEmpty" class="v2-errand__empty" icon="feige-i-box-gray" :title="emptyText" />
      <view v-if="more" class="v2-errand__more" @tap="loadMore">{{ loadingMore ? t('mini.common.loadingMore') : t('mini.common.loadMore') }}</view>
      <view v-else-if="moreError" class="v2-errand__more v2-errand__more--error" @tap="switchTab(activeTab)">{{ moreError }} {{ t('mini.tpl.tap-to-retry') }}</view>

      <!-- 接单广场的接单结果：卡片已从广场移除，反馈落在广场级 -->
      <view v-if="squareFeedbackVisible" :class="actionOk ? 'v2-errand__ok' : 'v2-errand__error'">
        <text>{{ feedback }}</text>
      </view>

      <!-- 评分与评价（详情）：counterpart 受互不可见策略；聚合分来自 /errand/ratings/{accountId}/summary -->
      <view v-if="view === 'detail' && order" class="v2-errand__rating-card">
        <text class="v2-errand__section">{{ t('mini.errandRating.detailTitle') }}</text>
        <view v-if="counterpartRating && counterpartRating.ratingCount > 0" class="v2-errand__rating-summary">
          <text class="v2-errand__rating-avg">{{ t('mini.errandRating.avg', { stars: avgStarsText(counterpartRating.avgScoreBp), count: counterpartRating.ratingCount }) }}</text>
        </view>
        <text v-else class="v2-errand__meta">{{ t('mini.errandRating.summaryEmpty') }}</text>

        <view v-if="orderRating?.mine" class="v2-errand__rating-side">
          <text class="v2-errand__meta">{{ t('mini.errandRating.mineTitle') }}</text>
          <text class="v2-errand__meta">{{ ratingSideText(orderRating.mine) }}</text>
        </view>
        <view v-if="orderRating?.counterpart" class="v2-errand__rating-side">
          <text class="v2-errand__meta">{{ t('mini.errandRating.counterpartTitle') }}</text>
          <text class="v2-errand__meta">{{ ratingSideText(orderRating.counterpart) }}</text>
        </view>
        <text v-else-if="orderRating?.counterpartHidden" class="v2-errand__meta">{{ t('mini.errandRating.counterpartHidden') }}</text>
      </view>

      <view v-if="view === 'detail'" class="v2-errand__more" @tap="load">{{ t('mini.tpl.refresh-order-status') }}</view>
      <!-- ═══════════════════════════════════════════════════════════
           业务芯 end
           ═══════════════════════════════════════════════════════════ -->
    </view>
  </view>
  </LowcodeShell>
  <!-- 底部第二运营位：整页壳之外，独立发布，未发布为空 -->
  <LowcodeShell page-key="errand-order-bottom-slot" />
</template>

<script setup lang="ts">
import { useFontScale } from '../../shared/theme'
import { useMiniI18n } from '../../i18n'
import { usePageTitle } from '../../shared/use-page-title'
import { requestSubscribe } from '../../shared/subscribe'

/**
 * V2 平行实现：跑腿订单（我发布的/我接的/接单广场 + 订单动作），履约 V4 契约。
 * 契约约束：
 *  - 发布入口走 POST /errand/orders（创建 = UNPAID 待支付）：本页 FAB 跳发布页，不内嵌表单；
 *  - 接单广场 = GET /errand/orders/open（本校 state=PAID 待接单池，游标分页，items 复用 ErrandOrder）：
 *    任何登录用户可读，但本页复用骑手 tab 的资格闸门（未入驻先去入驻）；
 *  - 骑手 tab 先查骑手资格（/errand/riders/me/eligibility），未入驻/未通过时如实给出去入驻入口；
 *  - V4 接单必须随请求携带定位同意 + 首个定位点（Taro.getLocation gcj02），拒绝授权就不发请求，
 *    如实给失败卡片；服务端 422（ERRAND_LOCATION_*）有对应文案；
 *  - 履约期（ACCEPTED/PICKED_UP）每 30 秒上报一次定位（providerEventId 幂等），失败静默重试，
 *    连续失败 3 次亮"定位上报异常"徽标；进入待确认/终态立即停止，onHide/onUnload 全量清理；
 *  - 取货/送达走统一阶段证据快照（chooseMedia → /media 直传 → ErrandStageEvidenceRequest），
 *    必交与否由订单快照策略在服务端裁决（422 ERRAND_EVIDENCE_POLICY_VIOLATED 有文案）；
 *  - 完成只能走收货码（POST /receipt-code，服务端裁决）：错误 422 显示剩余次数、锁定 429 引导客服，
 *    没有任何本地绕过码的按钮；V3 的发布者"完成订单"入口已随契约删除；
 *  - 联系方式走 GET /contact（V4 二批）：订单进入 ACCEPTED 及之后（或 completedAt 仍在窗口）才发起读取，
 *    party 缺省由服务端取"对方"；真实号可复制/拨打并逐次上报 /contact-events（COPY/CALL）留痕；
 *    masked 只显示脱敏号；hidden/加载失败如实显示"已隐藏"，绝不伪装可见；
 *  - 证据墙走 GET /evidence（V4 二批）：待确认/完成态按 stage（取货/送达）分组渲染，ACCEPTED 显
 *    "已合格"+时间、REJECTED 给拒绝原因、其余状态词直出；照片本体查看端点未上线，mediaId 只展示不伪造图；
 *  - 发布者待确认期可重签收货码（POST /receipt-code/regenerate）：新码一次性弹窗展示
 *    （服务端不回显原码，页面不伪造"当前码"），冷却 429 显示"操作过于频繁"；
 *  - 自动完结倒计时只用服务端 autoCompleteDeadlineAt - serverNow 推导并每分钟刷新，
 *    不用本机时钟决定任何可操作性；三种完成态标签区分显示；
 *  - 异议（/dispute）：待确认期阻断自动完结，完成态变"申请售后"；disputeStatus=OPEN 幂等禁用；
 *  - 角色与动作可操作性全部来自服务端返回的订单状态（state），客户端不做本地裁决。
 */
import { computed, onMounted, onUnmounted, reactive, ref } from 'vue'
import LowcodeShell from '../../lowcode/render/LowcodeShell.vue'
import Taro, { useDidHide, useDidShow, usePullDownRefresh, useUnload, useShareAppMessage } from '@tarojs/taro'
import { feigeToast } from '../../shared/toast'
import { copyFailureHint, copyText } from '../../shared/clipboard'
import { currentIdentityGeneration, V2ApiError } from '../../services/api/client'
import {
  ERRAND_ORDER_STATE_KEYS,
  ERRAND_ORDER_SERVICE_KEYS,
  ERRAND_ORDER_ITEM_KEYS,
  ERRAND_ORDER_SOURCE_KEYS,
  errandLabelOf,
} from '../../shared/errand-order'
import { uploadMediaFile } from '../../services/api/media'
import type { components } from '@api-schema'
import {
  TRADE_PATHS,
  acceptErrandOrder,
  cancelErrandHandoff,
  cancelErrandOrder,
  confirmErrandHandoff,
  deliverErrandOrder,
  getErrandHandoff,
  getErrandOrder,
  getErrandOrderContact,
  getErrandOrderEvidence,
  getErrandLocation,
  getErrandReceiptCode,
  getMyRiderEligibility,
  listErrandOrders,
  listIncomingErrandHandoffs,
  listOpenErrandOrders,
  offerErrandHandoff,
  openErrandDispute,
  payErrandOrder,
  pickupErrandOrder,
  recordErrandContactEvent,
  regenerateErrandReceiptCode,
  releaseErrandOrder,
  reportErrandLocation,
  getErrandOrderRating,
  getErrandRatingSummary,
  submitErrandRating,
  submitErrandReceiptCode,
  urgeErrandOrder,
} from '../../services/api/trade'
import type {
  ErrandContactParty,
  ErrandContactView,
  ErrandEvidenceItem,
  ErrandHandoff,
  ErrandOrder,
  ErrandRatingOrderView,
  ErrandRatingSummary,
  RiderEligibility,
} from '../../services/api/trade'
import { me as getCurrentUser } from '../../services/api/identity'
import { errandUrgeScope } from './urge-recovery'
import { recoverLatestPayment, paymentOutcomeText, runPaymentFlow } from '../../payments/payment-flow'
import { errorTextOf, formatDateTime, formatMoney, describePageError, type PageErrorKind, type PagePhase } from '../../pages/shared/page-utils'
import FeigeErrorPhase from '../../pages/shared/FeigeErrorPhase.vue'
import FeigeEmpty from '../../pages/shared/FeigeEmpty.vue'
import FeigeImage from '../../pages/shared/FeigeImage.vue'
import FeigeLoading from '../../pages/shared/FeigeLoading.vue'
import FeigeTopbar from '../../pages/shared/FeigeTopbar.vue'

// weapp 无全局 DOM：字号令牌经 page-meta page-style 注入页面根节点（H5 由 theme.ts 写 documentElement）
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { t } = useMiniI18n()
usePageTitle('mini.errandOrder.titleList')
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

type OrderCancelInput = components['schemas']['OrderCancelRequest']

const PAGE_LIMIT = 20
const RIDER_ONBOARDING_URL = '/v2/pages-trade/rider-onboarding/index'
const ERRAND_PUBLISH_URL = '/v2/pages-trade/errand-publish/index'
const PROOF_MAX_COUNT = 3
const LOCATION_REPORT_INTERVAL_MS = 30_000
const LOCATION_MAX_CONSECUTIVE_FAILURES = 3
const RECEIPT_CODE_PATTERN = /^\d{4}$/
/** V4 定位采集同意事实：版本号随租户配置走，客户端按当前约定版本上送（服务端校验）。 */
const RIDER_LOCATION_CONSENT_VERSION = 1
const RIDER_LOCATION_CONSENT_TEXT_VERSION = 'rider-location-consent-v1'
let pageVisible = true

const TABS = [
  { key: 'PUBLISHER', get label() { return t('mini.enums.data.published') } },
  { key: 'RIDER', label: t('mini.tpl.accepted') },
  { key: 'OPEN', label: t('mini.tpl.order-board') },
] as const
type TabKey = (typeof TABS)[number]['key']

/** ErrandOrderState V4 词表（11 值），原生页与低代码卡片共用 `shared/errand-order.ts`。 */
const errandStateLabel = (code: string): string => errandLabelOf(ERRAND_ORDER_STATE_KEYS, code, t)
type ErrandStateFilter = '' | components['schemas']['ErrandOrderState']
const ORDER_STATE_FILTERS: { value: ErrandStateFilter; readonly label: string }[] = [
  { value: '', get label() { return t('mini.common.all') } },
  ...Object.keys(ERRAND_ORDER_STATE_KEYS).map((value) => ({
    value: value as ErrandStateFilter,
    get label() { return errandStateLabel(value) },
  })),
]
const errandServiceLabel = (code: string): string => errandLabelOf(ERRAND_ORDER_SERVICE_KEYS, code, t)
const errandItemLabel = (code: string): string => errandLabelOf(ERRAND_ORDER_ITEM_KEYS, code, t)
const errandSourceLabel = (code: string): string => errandLabelOf(ERRAND_ORDER_SOURCE_KEYS, code, t)

const PUBLISHER_CANCELLABLE_STATES = ['UNPAID', 'PAID']
const AWAITING_CONFIRMATION_STATES = ['DELIVERED_AWAITING_CONFIRMATION', 'DISPUTED']
const AFTER_SALE_STATES = ['COMPLETED_MANUAL', 'COMPLETED_AUTO', 'COMPLETED_ADMIN', 'POST_COMPLETION_DISPUTE']
const DISPUTE_ELIGIBLE_STATES = [...AWAITING_CONFIRMATION_STATES, ...AFTER_SALE_STATES]
/** 证据墙可见状态：待确认/完成态调 GET /evidence 渲染真实清单（PICKED_UP 尚无送达事实，不展示）。 */
const EVIDENCE_WALL_STATES = [...AWAITING_CONFIRMATION_STATES, ...AFTER_SALE_STATES]
/** 履约期（定位持续上报）状态；离开即停。 */
const FULFILLING_STATES = ['ACCEPTED', 'PICKED_UP']
/** 联系窗口可读取状态：ACCEPTED 及之后（completedAt 仍在窗口的完成单由服务端最终裁决可见性）。 */
const CONTACT_WINDOW_STATES = ['ACCEPTED', 'PICKED_UP', ...AWAITING_CONFIRMATION_STATES, ...AFTER_SALE_STATES]
const CONTACT_HIDDEN_TEXT = t('mini.tpl.hidden-contact-support')
const EVIDENCE_STAGE_LABELS: Record<string, string> = { PICKUP: t('mini.tpl.pickup-proof'), DELIVERY: t('mini.tpl.delivery-proof') }
const EVIDENCE_STATUS_LABELS: Record<string, string> = {
  get PENDING() { return t('mini.enums.data.awaiting-verification') },
  get ACCEPTED() { return t('mini.enums.data.qualified') },
  REJECTED: t('mini.common.rejected'),
  get MISSING() { return t('mini.enums.data.not-submitted') },
  get EXPIRED() { return t('mini.enums.data.expired-and-cleared') },
}

const state = ref<PagePhase>('success')
const errorText = ref('')
const errorKind = ref<PageErrorKind>('error')
const feedback = ref('')
const actionOk = ref(false)
const feedbackOrderId = ref('')
const pendingOrderId = ref('')

const view = ref<'list' | 'detail'>('list')
const activeTab = ref<TabKey>('PUBLISHER')
const orderStateFilter = ref<ErrandStateFilter>('')
const role = ref<'PUBLISHER' | 'RIDER'>('PUBLISHER')

const publisherOrders = ref<ErrandOrder[]>([])
const riderOrders = ref<ErrandOrder[]>([])
const openOrders = ref<ErrandOrder[]>([])
const cursor = ref<string | null>(null)
const more = ref(false)
const loadingMore = ref(false)
const moreError = ref('')

// 骑手资格闸门：ok=可接单；not-onboarded=未入驻；ineligible=已入驻但资格未通过
const riderGate = ref<'unknown' | 'ok' | 'not-onboarded' | 'ineligible'>('unknown')
const riderGateReasons = ref<string[]>([])

// 详情模式（?id=）：GET /errand/orders/{id} 单订单聚合视图
const order = ref<ErrandOrder | null>(null)
/** 详情页评分区：对方评价（互不可见策略由服务端裁决）+ 对方历史评分聚合。 */
const orderRating = ref<ErrandRatingOrderView | null>(null)
const counterpartRating = ref<ErrandRatingSummary | null>(null)

/**
 * 微信转发卡片（跑腿单详情视图）：卡片标题=服务类型 + 悬赏金额，落地路径=单号直达；
 * 列表视图未进入详情时回落到跑腿订单页根路径。
 *
 * 分享图不带：媒体只有 /media/{id}/download-url 现签短时效签名 URL（分钟级 TTL、需登录态换签），
 * 不是长期公开 URL——写进 imageUrl 会在接收方打开卡片时失效，由平台默认截图兜底
 * （与 feed/content-detail/二手商品转发同一口径）。
 */
useShareAppMessage?.(() => {
  const target = order.value
  if (!target) {
    return { title: t('mini.tpl.errand'), path: '/v2/pages-trade/errand-order/index' }
  }
  const service = errandServiceLabel(target.serviceType ?? '') || t('mini.tpl.errand')
  const reward = formatMoney(target.rewardAmountMinor, target.currency)
  return {
    title: `${service} · ${t('mini.errandOrder.labelReward')}${reward}`.slice(0, 40),
    path: `/v2/pages-trade/errand-order/index?id=${target.id}`,
  }
})

/** 每张卡独立的收货码表单：共享单例会在多张卡之间互相串写输入。 */
const receiptForms = reactive<Record<string, { code: string }>>({})
function receiptFormOf(orderId: string): { code: string } {
  if (!receiptForms[orderId]) receiptForms[orderId] = { code: '' }
  return receiptForms[orderId]
}

/** 每张卡独立的异议表单（类别 + 描述，对应 ErrandDisputeRequest）。 */
const disputeForms = reactive<Record<string, { category: string; description: string }>>({})
function disputeFormOf(orderId: string): { category: string; description: string } {
  if (!disputeForms[orderId]) disputeForms[orderId] = { category: '', description: '' }
  return disputeForms[orderId]
}

// ---------- 中转交接（6.1）：交接收件箱 + 订单卡内的发起/撤回 ----------
const incomingHandoffs = ref<ErrandHandoff[]>([])
const handoffBusyId = ref('')
const handoffPanelOrderId = ref('')
const handoffLoadingOrderId = ref('')
const handoffByOrder = reactive<Record<string, ErrandHandoff | null>>({})
const handoffTargets = reactive<Record<string, string>>({})

// 合约里 fromRider / toRider / sourceOrderId 都是必填，但模板里这几个 id 只用于"缩略展示"：
// 少一个就 value.slice 抛 TypeError，整页被崩溃遮罩盖住（7.补.81 实测踩到）。
// 缩略号缺失时回空串，最坏只显示「订单 · 骑手：」而不整页崩。
//
// 取「后 6 位」而不是前 8 位：本系统 id 是 ULID，前导是同一毫秒级时间戳，
// 同一天生成的两个订单前 8 位完全相同（实测 order 与 rider 都显示 "01J8ZQ00"，
// 用户无法分辨谁是谁）；末尾 6 位是随机段，才有区分度。
function shortId(value?: string | null): string {
  return (value ?? '').slice(-6)
}

/** 拉"给我的交接要约"：失败静默保留旧值，不影响订单主流程。
 *  另外把"响应形状不合契约"也挡在门外：这是旁路收件箱，一旦拿到 `{items: undefined}`
 *  这类畸形响应，赋值后模板 `incomingHandoffs.length` 会抛 Type，整页直接翻成错误态
 *  （2026-11-20 走查实测）。收件箱再坏也不该拖垮订单列表。 */
async function loadIncomingHandoffs(): Promise<void> {
  try {
    incomingHandoffs.value = (await listIncomingErrandHandoffs({ skipCache: true })) ?? []
  } catch {
    // 静默：收件箱是旁路，不阻塞列表
  }
}

async function toggleHandoffPanel(target: ErrandOrder): Promise<void> {
  if (handoffPanelOrderId.value === target.id) {
    handoffPanelOrderId.value = ''
    return
  }
  handoffPanelOrderId.value = target.id
  if (target.id in handoffByOrder) return
  handoffLoadingOrderId.value = target.id
  try {
    handoffByOrder[target.id] = await getErrandHandoff(target.id, { skipCache: true })
  } catch (cause) {
    if (cause instanceof V2ApiError && cause.httpStatus === 404) {
      handoffByOrder[target.id] = null
    } else {
      feigeToast(errorTextOf(cause, t('mini.errandOrder.handoffLoadFailed')))
    }
  } finally {
    handoffLoadingOrderId.value = ''
  }
}

async function offerHandoff(target: ErrandOrder): Promise<void> {
  if (handoffBusyId.value !== '') return
  const toRider = (handoffTargets[target.id] ?? '').trim()
  if (!/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(toRider)) {
    feigeToast(t('mini.errandOrder.handoffTargetInvalid'))
    return
  }
  handoffBusyId.value = target.id
  try {
    handoffByOrder[target.id] = await offerErrandHandoff(target.id, toRider)
    handoffTargets[target.id] = ''
    feigeToast(t('mini.errandOrder.handoffOffered'))
  } catch (cause) {
    feigeToast(errorTextOf(cause, t('mini.errandOrder.handoffOfferFailed')))
  } finally {
    handoffBusyId.value = ''
  }
}

async function withdrawHandoff(target: ErrandOrder): Promise<void> {
  if (handoffBusyId.value !== '') return
  handoffBusyId.value = target.id
  try {
    handoffByOrder[target.id] = await cancelErrandHandoff(target.id)
    feigeToast(t('mini.errandOrder.handoffWithdrawn'))
  } catch (cause) {
    feigeToast(errorTextOf(cause, t('mini.errandOrder.handoffWithdrawFailed')))
  } finally {
    handoffBusyId.value = ''
  }
}

/** 承接人确认：成功后该订单换到我名下，从收件箱移除并静默刷新当前列表。 */
async function confirmIncomingHandoff(handoff: ErrandHandoff): Promise<void> {
  if (handoffBusyId.value !== '') return
  const consented = await Taro.showModal({
    title: t('mini.errandOrder.handoffLocationTitle'),
    content: t('mini.errandOrder.handoffLocationConsent'),
    confirmText: t('mini.errandOrder.handoffConfirm'),
  })
  if (!consented.confirm) return
  handoffBusyId.value = handoff.id
  try {
    const fix = await Taro.getLocation({ type: 'gcj02' })
    if (typeof fix.latitude !== 'number' || typeof fix.longitude !== 'number') {
      throw new Error(t('mini.enums.data.accepting-requires-valid-location-enable-locatio'))
    }
    await confirmErrandHandoff(handoff.orderId, {
      consentVersion: RIDER_LOCATION_CONSENT_VERSION,
      consentTextVersion: RIDER_LOCATION_CONSENT_TEXT_VERSION,
      latitude: fix.latitude,
      longitude: fix.longitude,
      accuracyMeters: typeof fix.accuracy === 'number' && Number.isFinite(fix.accuracy) ? fix.accuracy : 0,
      capturedAt: new Date().toISOString(),
    })
    incomingHandoffs.value = incomingHandoffs.value.filter((row) => row.id !== handoff.id)
    feigeToast(t('mini.errandOrder.handoffConfirmed'))
    await silentRefreshCurrent()
  } catch (cause) {
    feigeToast(errorTextOf(cause, t('mini.errandOrder.handoffConfirmFailed')))
  } finally {
    handoffBusyId.value = ''
  }
}

/**
 * 双向评价（P0-1）：完结态卡片内的评价表单（星级 + 词表标签 + 可选文字）。
 * 标签词表与提交校验都在服务端口径下（词表外/敏感词 400、重复与越窗 409）：
 * 词表是提交载荷（数据）而非纯展示文案，恒用中文原词（R-12 登记例外，同 CATEGORY_PRESETS），
 * 服务端 ErrandRating 域会按词表逐字校验。
 */
const POSTER_RATING_TAGS = ['送得快', '包装完好', '态度好', '准时送达', '沟通顺畅']
const RIDER_RATING_TAGS = ['取件方便', '描述准确', '态度好', '放码及时', '沟通顺畅']
const ratingForms = reactive<Record<string, {
  stars: number; tags: string[]; comment: string; pending: boolean; submitted: boolean
}>>({})
function ratingFormOf(orderId: string): {
  stars: number; tags: string[]; comment: string; pending: boolean; submitted: boolean
} {
  if (!ratingForms[orderId]) ratingForms[orderId] = { stars: 5, tags: [], comment: '', pending: false, submitted: false }
  return ratingForms[orderId]
}
function isCompletedState(item: { state: string }): boolean {
  return String(item.state || '').startsWith('COMPLETED')
}
/** 催单（P1）：发单人 + 履约中可用；未知结果保留同一键，服务端回放原回执。 */
const urgePendingId = ref('')
function canUrge(item: { state: string }): boolean {
  return roleFor() === 'PUBLISHER'
    && (item.state === 'ACCEPTED' || item.state === 'PICKED_UP')
}
/** 订单专属帮助入口：在现有反馈页预填订单号，提交后可在同页查看管理员回复。 */
function askOrderHelp(item: ErrandOrder): void {
  const body = `${t('mini.errandOrder.orderHelpPrefix')}${item.id}`
  void Taro.navigateTo({
    url: `/v2/pages/feedback/index?category=OTHER&body=${encodeURIComponent(body)}`,
  })
}
async function urgeOrder(item: ErrandOrder): Promise<void> {
  if (urgePendingId.value === item.id) return
  urgePendingId.value = item.id
  let scope: Awaited<ReturnType<typeof errandUrgeScope>> | undefined
  let key: string | undefined
  try {
    scope = await errandUrgeScope(item.id)
    key = scope.prepare()
    const view = await urgeErrandOrder(item.id, { idempotencyKey: key, skipRetry: true })
    scope.clear(key)
    setCardFeedback(item.id, true,
      t('mini.errandUrge.urged', { count: view.urgeCount }))
  } catch (cause) {
    const code = cause instanceof V2ApiError ? String(cause.code) : ''
    // 这些响应明确表示命令未成功；超时、断网和 5xx 可能是提交后的未知结果，必须保留原键。
    if (scope && key && cause instanceof V2ApiError
      && [400, 401, 403, 404, 409, 422].includes(cause.httpStatus)) {
      try { scope.clear(key) } catch { /* 保留旧键也安全：服务端会按同键恢复原结果 */ }
    }
    const texts: Record<string, string> = {
      get RATE_LIMITED() { return t('mini.errandUrge.tooFrequent') },
      get CONFLICT() { return t('mini.errandUrge.notFulfilling') },
    }
    setCardFeedback(item.id, false, texts[code] ?? t('mini.errandUrge.failed'))
  } finally {
    scope?.close()
    urgePendingId.value = ''
  }
}
function ratingTagOptions(): string[] {
  return roleFor() === 'RIDER' ? RIDER_RATING_TAGS : POSTER_RATING_TAGS
}
function toggleRatingTag(orderId: string, tag: string): void {
  const form = ratingFormOf(orderId)
  form.tags = form.tags.includes(tag) ? form.tags.filter((t) => t !== tag) : [...form.tags, tag]
}
async function submitRating(item: ErrandOrder): Promise<void> {
  const form = ratingFormOf(item.id)
  if (form.pending) return
  form.pending = true
  try {
    await submitErrandRating(item.id, {
      stars: form.stars,
      tags: form.tags,
      comment: form.comment.trim() === '' ? undefined : form.comment.trim(),
    })
    form.submitted = true
    setCardFeedback(item.id, true, t('mini.errandRating.submitted'))
  } catch (cause) {
    const code = cause instanceof V2ApiError ? String(cause.code) : ''
    const texts: Record<string, string> = {
      // 重复提交与越窗在服务端同为 409（唯一键 + 7 天窗口）
      get CONFLICT() { return t('mini.errandRating.duplicateOrWindow') },
      get VALIDATION_FAILED() { return t('mini.errandRating.invalidContent') },
    }
    setCardFeedback(item.id, false, texts[code] ?? t('mini.errandRating.failed'))
  } finally {
    form.pending = false
  }
}

const proofIdsByOrder = ref<Record<string, string[]>>({})
const proofPreviewsByOrder = ref<Record<string, string[]>>({})
const proofUploadingOrderId = ref('')

type EvidenceStage = 'pickup' | 'delivery'
type EvidenceStagePolicy = components['schemas']['ErrandEvidenceStagePolicy']

function evidencePolicyOf(target: ErrandOrder, stage: EvidenceStage): EvidenceStagePolicy {
  const policy = target.evidencePolicy?.[stage]
  return policy ?? { requirement: 'REQUIRED', minCount: 1, maxCount: PROOF_MAX_COUNT }
}

function proofCountOf(target: ErrandOrder): number {
  return proofIdsByOrder.value[target.id]?.length ?? 0
}

function proofMissingCount(target: ErrandOrder, stage: EvidenceStage): number {
  const policy = evidencePolicyOf(target, stage)
  return policy.requirement === 'REQUIRED' ? Math.max(0, policy.minCount - proofCountOf(target)) : 0
}

function proofRequirementSatisfied(target: ErrandOrder, stage: EvidenceStage): boolean {
  return proofMissingCount(target, stage) === 0 && proofUploadingOrderId.value !== target.id
}

function proofUploadAllowed(target: ErrandOrder, stage: EvidenceStage): boolean {
  const policy = evidencePolicyOf(target, stage)
  return policy.requirement !== 'DISABLED' && proofCountOf(target) < policy.maxCount
}

const routerParams = (): Record<string, string | undefined> =>
  (Taro.getCurrentInstance?.().router?.params ?? {}) as Record<string, string | undefined>

const orderIdParam = computed(() => routerParams().id ?? '')
const tabParam = (): TabKey => {
  const tab = routerParams().tab
  return tab === 'RIDER' || tab === 'OPEN' ? tab : 'PUBLISHER'
}

const visibleOrders = computed<ErrandOrder[]>(() => {
  if (view.value === 'detail') return order.value ? [order.value] : []
  if (activeTab.value === 'RIDER') return riderOrders.value
  if (activeTab.value === 'OPEN') return riderGate.value === 'ok' ? openOrders.value : []
  return publisherOrders.value
})

/** 骑手 tab 闸门卡片：未入驻/资格未通过时取代订单列表（接单广场同样受闸门约束）。 */
const showGate = computed(() =>
  view.value === 'list' && activeTab.value === 'OPEN' && riderGate.value !== 'ok')

/** 当前是否处于接单广场 tab（接单动作成功后要从广场移除该单）。 */
const squareMode = computed(() => view.value === 'list' && activeTab.value === 'OPEN')

/** 广场级反馈键：接单成功后卡片已移除，反馈不再挂在卡片上。 */
const SQUARE_FEEDBACK_KEY = '__square__'
const squareFeedbackVisible = computed(() => squareMode.value && feedbackOrderId.value === SQUARE_FEEDBACK_KEY)

/** 订单卡片可见：详情模式、发布者 tab，或骑手/广场 tab 且资格通过。 */
const showCards = computed(() => {
  if (showGate.value) return false
  if (view.value === 'detail') return true
  if (activeTab.value === 'PUBLISHER') return true
  return activeTab.value === 'RIDER' || riderGate.value === 'ok'
})

const showEmpty = computed(() => state.value !== 'loading' && state.value !== 'error' && !showGate.value && visibleOrders.value.length === 0)

const emptyText = computed(() => {
  if (view.value === 'detail') return t('mini.tpl.order-does-not-exist-or-is-not-in-your-order-lis')
  if (orderStateFilter.value) return t('mini.tpl.no-orders-in-this-status')
  if (activeTab.value === 'PUBLISHER') return t('mini.errandOrder.emptyPublisher')
  if (activeTab.value === 'RIDER') return t('mini.errandOrder.emptyRider')
  return t('mini.tpl.no-available-orders-on-the-board')
})

function roleFor(): 'PUBLISHER' | 'RIDER' {
  if (view.value === 'detail') return role.value
  // 接单广场（OPEN）里的动作视角同样是骑手
  return activeTab.value === 'PUBLISHER' ? 'PUBLISHER' : 'RIDER'
}

/**
 * 接单广场地址脱敏（OPEN 待接池）：骑手接单前只给楼栋/驿站级（前 10 字 + 省略号），
 * 具体门牌号不下发；详情页与"我接的/我发布的"tab 原样返回完整地址。
 */
/**
 * 接单广场的地址展示。
 *
 * 2026-10-18（ER-10）：收件地址改由**服务端**遮蔽——`GET /errand/orders/open` 不再下发
 * `dropoffLocation`，广场卡片因此没有"送件"那一行。这里曾经按前 10 字符截断，那是**客户端遮蔽**：
 * 抓包即全文，而且 10 个汉字对中文地址（"东区宿舍12栋305室"）几乎等于不遮。
 * 保留截断只会让下一个人误以为安全边界在这里，所以去掉，只做空值兜底。
 * 取件点仍全量下发——那是骑手判断接不接这一单的必要信息。
 */
function squareAddress(value: string | undefined): string {
  return value?.trim() ?? ''
}

/** 服务端状态裁决：骑手接单前（UNPAID/PAID）发布者可取消，已取货后走退款链路由服务端裁决。 */
function publisherCanCancel(target: ErrandOrder): boolean {
  return PUBLISHER_CANCELLABLE_STATES.includes(target.state)
}

/** 异议入口：待确认期（阻断自动完结）与完成态（售后期争议）。 */
function publisherCanDispute(target: ErrandOrder): boolean {
  return DISPUTE_ELIGIBLE_STATES.includes(target.state)
    && target.disputeStatus !== 'RESOLVED'
    && target.disputeStatus !== 'REJECTED'
}

/** 已有打开的异议时按钮幂等禁用（重复提交由服务端 409 兜底）。 */
function disputeBlocked(target: ErrandOrder): boolean {
  return target.disputeStatus === 'OPEN'
}

/** 完成态的异议入口文案变"申请售后"。 */
function disputeButtonLabel(target: ErrandOrder): string {
  return afterSaleMode(target) ? t('mini.tpl.request-after-sales') : t('mini.tpl.submit-issue')
}

function afterSaleMode(target: ErrandOrder): boolean {
  return AFTER_SALE_STATES.includes(target.state)
}

/**
 * 参与方裁决结果。领域已将 upholdUser 固化为 RESOLVED、维持原判固化为 REJECTED；
 * 订单接口不携带 resolution 文本，因此这里不可能泄露管理员内部处理理由。
 */
function disputeResultText(target: ErrandOrder): string {
  const afterSale = typeof target.completedAt === 'string' || isCompletedState(target)
  const prefix = afterSale
    ? t('mini.errandOrder.postSaleResultPrefix')
    : t('mini.errandOrder.disputeResultPrefix')
  if (target.disputeStatus === 'RESOLVED') {
    return `${prefix}${roleFor() === 'PUBLISHER'
      ? t('mini.errandOrder.disputeResolvedPublisher')
      : t('mini.errandOrder.disputeResolvedParticipant')}`
  }
  if (target.disputeStatus === 'REJECTED') {
    return `${prefix}${t('mini.errandOrder.disputeRejected')}`
  }
  return ''
}

/**
 * 自动完结倒计时：只用服务端 autoCompleteDeadlineAt - serverNow 的差值推导，
 * minuteTick 只是本地显示刷新（每分钟 +1），不参与时间基准，绝不用设备时钟判断。
 */
const minuteTick = ref(0)
let minuteTimer: ReturnType<typeof setInterval> | null = null
function startMinuteTick(): void {
  if (minuteTimer) return
  minuteTimer = setInterval(() => {
    minuteTick.value += 1
  }, 60_000)
}
function stopMinuteTick(): void {
  if (minuteTimer) {
    clearInterval(minuteTimer)
    minuteTimer = null
  }
}

function autoCompletionCountdown(target: ErrandOrder): string {
  if (!AWAITING_CONFIRMATION_STATES.includes(target.state)) return ''
  if (!target.autoCompleteDeadlineAt || !target.serverNow) return ''
  const deadlineMs = new Date(target.autoCompleteDeadlineAt).getTime()
  const serverNowMs = new Date(target.serverNow).getTime()
  if (Number.isNaN(deadlineMs) || Number.isNaN(serverNowMs)) return ''
  const remainingMs = Math.max(0, deadlineMs - serverNowMs - minuteTick.value * 60_000)
  const remainingMinutes = Math.floor(remainingMs / 60_000)
  if (remainingMinutes <= 0) return t('mini.tpl.auto-completion-in-under-a-minute')
  const days = Math.floor(remainingMinutes / 1440)
  const hours = Math.floor((remainingMinutes % 1440) / 60)
  const minutes = remainingMinutes % 60
  const parts: string[] = []
  if (days > 0) parts.push(t('mini.tpl.p1-days', { p1: (days) }))
  if (hours > 0) parts.push(t('mini.tpl.p1-hours', { p1: (hours) }))
  if (minutes > 0 || parts.length === 0) parts.push(t('mini.tpl.p1-min', { p1: (minutes) }))
  return t('mini.tpl.auto-completes-in-p1', { p1: (parts.join(' ')) })
}

/**
 * 骑手视角的"还剩多久送达"：只对可接单/履约中的订单展示（已完成/已取消没有"要求"可言）。
 * 与自动完结倒计时同一口径——serverNow 为基准 + 分钟心跳推进，不用设备本地时钟。
 */
/**
 * 节点时限文案（V185）：接单 / 取货 / 送达 / 售后期四个截止都由服务端按本单快照算好下发。
 *
 * <p>这四个时钟都"有牙齿"：接单截止到点无人接 = 自动过期全额退款；取货截止到点 = 判骑手违约
 * （自动退款 + 违约回退）；送达截止到点 = 进送达超时救援队列；售后期截止到点 = 不再受理售后。
 * 被约束的人（尤其骑手）必须在被罚之前看到时钟，否则规则只存在于扫描任务里。
 *
 * <p>服务端不给（未付款/未接单/未取货/该单没有售后期）就整行不显示——客户端绝不兜一个默认倒计时。
 */
function nodeDeadlineText(target: ErrandOrder): string {
  const text = (iso?: string | null): string => {
    if (!iso) return ''
    return Number.isNaN(new Date(iso).getTime()) ? '' : formatDateTime(iso)
  }
  // 待付款（V186）：这单还没付钱，到点未付会被扫描自动关闭（EXPIRED_NO_PAYMENT）——发布者得先看到这个时钟
  if (target.state === 'UNPAID' && text(target.paymentDeadlineAt)) {
    return t('mini.errandOrder.paymentDeadline', { time: text(target.paymentDeadlineAt) })
  }
  if (target.state === 'PAID' && !target.rider && text(target.acceptanceDeadlineAt)) {
    return t('mini.errandOrder.acceptanceDeadline', { time: text(target.acceptanceDeadlineAt) })
  }
  if (target.state === 'ACCEPTED' && text(target.pickupDeadlineAt)) {
    return t('mini.errandOrder.pickupDeadline', { time: text(target.pickupDeadlineAt) })
  }
  if (target.state === 'PICKED_UP' && text(target.deliveryDeadlineAt)) {
    return t('mini.errandOrder.deliveryDeadline', { time: text(target.deliveryDeadlineAt) })
  }
  if (AFTER_SALE_STATES.includes(target.state) && text(target.postSaleDeadlineAt)) {
    return t('mini.errandOrder.afterSaleDeadline', { time: text(target.postSaleDeadlineAt) })
  }
  return ''
}

function deliveryTimeRemaining(target: ErrandOrder): string {
  const deliveryWindowActiveStates = ['PAID', 'ACCEPTED', 'PICKED_UP']
  if (!deliveryWindowActiveStates.includes(target.state)) return ''
  if (!target.expectedWindowEnd || !target.serverNow) return ''
  const deadlineMs = new Date(target.expectedWindowEnd).getTime()
  const serverNowMs = new Date(target.serverNow).getTime()
  if (Number.isNaN(deadlineMs) || Number.isNaN(serverNowMs)) return ''
  const remainingMs = Math.max(0, deadlineMs - serverNowMs - minuteTick.value * 60_000)
  const remainingMinutes = Math.floor(remainingMs / 60_000)
  if (remainingMinutes <= 0) return t('mini.tpl.past-the-required-delivery-time')
  if (remainingMinutes < 60) return t('mini.tpl.p1-min-left', { p1: (remainingMinutes) })
  // 组合格式与 autoCompletionCountdown 同构（天/小时/分钟全给出，不留"1 小时"糊成 1 小时的歧义）
  const days = Math.floor(remainingMinutes / 1440)
  const hours = Math.floor((remainingMinutes % 1440) / 60)
  const minutes = remainingMinutes % 60
  const parts: string[] = []
  if (days > 0) parts.push(t('mini.tpl.p1-days', { p1: (days) }))
  if (hours > 0) parts.push(t('mini.tpl.p1-hours', { p1: (hours) }))
  if (minutes > 0) parts.push(t('mini.tpl.p1-min', { p1: (minutes) }))
  return t('mini.tpl.remaining-time', { p1: parts.join(' ') })
}

// ---------- 联系方式（V4 二批 GET /contact + POST /contact-events） ----------

/** 每单的联系方式视图与加载状态：视图只来自服务端，任何本地推导都不产生"可见"。 */
const contactByOrder = ref<Record<string, ErrandContactView>>({})
const contactLoading = ref<Record<string, boolean>>({})
const contactRequested = ref<Record<string, boolean>>({})

function contactFetchEligible(target: ErrandOrder): boolean {
  if (CONTACT_WINDOW_STATES.includes(target.state)) return true
  // 完成态已翻篇但 completedAt 仍在展示窗口：读取照发，窗口开闭由服务端裁决
  return typeof target.completedAt === 'string' && target.completedAt.trim() !== ''
}

/** 被查看方：发布者看骑手（RIDER）、骑手看发布者（PUBLISHER）；contact-events 的 party 同口径。 */
function counterpartPartyOf(): ErrandContactParty {
  return roleFor() === 'RIDER' ? 'PUBLISHER' : 'RIDER'
}

/** 响应形状守卫：缺 masked/hidden 的响应视为不合规，按加载失败降级，不伪装可见。 */
function isContactView(value: unknown): value is ErrandContactView {
  if (typeof value !== 'object' || value === null) return false
  const candidate = value as Partial<ErrandContactView>
  return typeof candidate.masked === 'boolean' && typeof candidate.hidden === 'boolean'
}

/**
 * 读取对方联系方式视图（party 缺省 = 服务端取"对方"）：每单只请求一次。
 * 失败/响应不合规静默降级为"已隐藏"——拿不到就如实说拿不到，不伪装可见。
 */
async function ensureContactFor(target: ErrandOrder): Promise<void> {
  if (!contactFetchEligible(target) || contactRequested.value[target.id]) return
  contactRequested.value = { ...contactRequested.value, [target.id]: true }
  contactLoading.value = { ...contactLoading.value, [target.id]: true }
  try {
    const view = await getErrandOrderContact(target.id)
    if (!isContactView(view)) throw new Error(t('mini.tpl.contact-response-invalid'))
    contactByOrder.value = { ...contactByOrder.value, [target.id]: view }
  } catch {
    // 留空 = contactTextOf 落到"已隐藏（可联系客服）"
  } finally {
    contactLoading.value = { ...contactLoading.value, [target.id]: false }
  }
}

/** 展示口径：masked 显示服务端脱敏号（不二次拼接）；hidden/phone 缺席/未取到 = 已隐藏。 */
function contactTextOf(target: ErrandOrder): string {
  if (!contactFetchEligible(target)) return CONTACT_HIDDEN_TEXT
  if (contactLoading.value[target.id]) return t('mini.tpl.fetching')
  const view = contactByOrder.value[target.id]
  if (!view || view.hidden || typeof view.phone !== 'string' || view.phone.trim() === '') return CONTACT_HIDDEN_TEXT
  return view.phone
}

/** 可复制/拨打的口径：仅"服务端下发的真实号"（未脱敏、未隐藏）。脱敏号复制了也没意义，不给按钮。 */
function contactCopyableOf(target: ErrandOrder): string {
  if (!contactFetchEligible(target)) return ''
  const view = contactByOrder.value[target.id]
  if (!view || view.hidden || view.masked) return ''
  const phone = view.phone
  return typeof phone === 'string' && phone.trim() !== '' ? phone : ''
}

/** 复制成功才记 COPY 事实；留痕失败静默（动作已发生，不能反过来伪装复制失败）。 */
async function copyContactPhone(target: ErrandOrder): Promise<void> {
  const phone = contactCopyableOf(target)
  if (!phone) return
  // P3-3：失败原因要能区分——http 访问下是"根本没这个 API"（重试无用，得长按），
  // 而不是"这次没成"。原来一律提示"请重试"，用户在非加密连接下会一直点一直失败。
  const outcome = await copyText(phone)
  if (!outcome.copied) {
    setCardFeedback(target.id, false, copyFailureHint(outcome.reason))
    return
  }
  try {
    await recordErrandContactEvent(target.id, 'COPY', counterpartPartyOf())
  } catch {
    // 留痕失败不影响已完成的复制
  }
}

/** 拨打成功才记 CALL 事实；用户取消/无拨号能力不记、不伪装。 */
async function callContactPhone(target: ErrandOrder): Promise<void> {
  const phone = contactCopyableOf(target)
  if (!phone) return
  try {
    await Taro.makePhoneCall({ phoneNumber: phone })
  } catch {
    // 无拨号能力/系统拒绝：与低代码拨号动作同口径给一次轻提示，不再静默（AN-02）；取消与失败的 errMsg 分流待真机确认。
    feigeToast(t('mini.misc.dialFailed'))
    return
  }
  try {
    await recordErrandContactEvent(target.id, 'CALL', counterpartPartyOf())
  } catch {
    // 留痕失败不影响已发起的拨打
  }
}

// ---------- 履约证据墙（V4 二批 GET /evidence） ----------

const evidenceByOrder = ref<Record<string, ErrandEvidenceItem[]>>({})
const evidenceLoading = ref<Record<string, boolean>>({})
const evidenceError = ref<Record<string, string>>({})
const evidenceLoadedState = ref<Record<string, string>>({})

function showEvidenceWall(target: ErrandOrder): boolean {
  return EVIDENCE_WALL_STATES.includes(target.state)
}

function evidenceLoadingOf(target: ErrandOrder): boolean {
  return evidenceLoading.value[target.id] === true
}

function evidenceErrorOf(target: ErrandOrder): string {
  return evidenceError.value[target.id] ?? ''
}

/** 按订单状态守卫去重：同状态只拉一次，状态迁移（如送达进入待确认）后重拉纳入送达证据。 */
async function ensureEvidenceFor(target: ErrandOrder): Promise<void> {
  if (!showEvidenceWall(target) || evidenceLoadedState.value[target.id] === target.state) return
  evidenceLoadedState.value = { ...evidenceLoadedState.value, [target.id]: target.state }
  evidenceLoading.value = { ...evidenceLoading.value, [target.id]: true }
  evidenceError.value = { ...evidenceError.value, [target.id]: '' }
  try {
    const response = await getErrandOrderEvidence(target.id)
    if (!response || !Array.isArray(response.items)) throw new Error(t('mini.tpl.evidence-list-response-invalid'))
    evidenceByOrder.value = { ...evidenceByOrder.value, [target.id]: response.items }
  } catch (cause) {
    evidenceByOrder.value = { ...evidenceByOrder.value, [target.id]: [] }
    evidenceError.value = { ...evidenceError.value, [target.id]: errorTextOf(cause, t('mini.tpl.failed-to-load-fulfillment-evidence')) }
  } finally {
    evidenceLoading.value = { ...evidenceLoading.value, [target.id]: false }
  }
}

/** 失败重试：清掉状态守卫后重新拉取，成功与否都以服务端响应为准。 */
function reloadEvidence(target: ErrandOrder): Promise<void> {
  evidenceLoadedState.value = { ...evidenceLoadedState.value, [target.id]: '' }
  return ensureEvidenceFor(target)
}

type EvidenceGroup = { stage: 'PICKUP' | 'DELIVERY'; label: string; items: ErrandEvidenceItem[] }

function evidenceGroupsOf(target: ErrandOrder): EvidenceGroup[] {
  const items = evidenceByOrder.value[target.id] ?? []
  return (['PICKUP', 'DELIVERY'] as const)
    .map((stage) => ({
      stage,
      label: EVIDENCE_STAGE_LABELS[stage] ?? stage,
      items: items.filter((item) => item.stage === stage),
    }))
    .filter((group) => group.items.length > 0)
}

/** 单条证据文案：ACCEPTED 显"已合格"+时间；REJECTED 带服务端拒绝原因；其余状态词直出。
 *  照片由服务端签发短 TTL 签名 URL；URL 缺席时只展示 mediaId 凭证编号，不渲染假图。 */
function evidenceItemText(entry: ErrandEvidenceItem): string {
  const media = t('mini.tpl.proof-p1', { p1: (entry.mediaId) })
  if (entry.status === 'ACCEPTED') {
    const at = entry.capturedAt ?? entry.createdAt
    return t('mini.tpl.qualified-p1-p2', { p1: (formatDateTime(at)), p2: (media) })
  }
  if (entry.status === 'REJECTED') {
    return t('mini.tpl.rejected-p1-p2', { p1: (entry.rejectReason ?? t('mini.tpl.no-reason-provided')), p2: (media) })
  }
  return `${EVIDENCE_STATUS_LABELS[entry.status] ?? entry.status} · ${media}`
}

function previewEvidence(url: string | undefined): void {
  if (!url) return
  void Taro.previewImage({ urls: [url], current: url })
}

// ---------- 发布者查看当前收货码（GET /receipt-code）+ 重签（POST /receipt-code/regenerate） ----------

/** 当前收货码按订单缓存：只读明文展示，来源只有服务端 GET 响应，本地不伪造任何"当前码"。 */
const receiptCodeByOrder = ref<Record<string, string>>({})
const receiptCodeRequested = ref<Record<string, boolean>>({})
const receiptCodeRequestTokens = new Map<string, number>()
let receiptCodeRequestSequence = 0

function receiptCodeOf(target: ErrandOrder): string {
  return receiptCodeByOrder.value[target.id] ?? ''
}

/**
 * 待确认态由发布者视角进入卡片时拉一次当前收货码（GET 只读无副作用）：
 * 失败/未到资格态静默留空——卡片落"加载中…"文案，用户仍可点换一个码，不伪装成功。
 */
async function ensureReceiptCodeFor(target: ErrandOrder): Promise<void> {
  if (roleFor() !== 'PUBLISHER') return
  if (target.state !== 'DELIVERED_AWAITING_CONFIRMATION') return
  if (receiptCodeRequested.value[target.id]) return
  const requestToken = ++receiptCodeRequestSequence
  receiptCodeRequestTokens.set(target.id, requestToken)
  receiptCodeRequested.value = { ...receiptCodeRequested.value, [target.id]: true }
  try {
    const issued = await getErrandReceiptCode(target.id)
    if (receiptCodeRequestTokens.get(target.id) !== requestToken) return
    const code = typeof issued?.code === 'string' ? issued.code.trim() : ''
    if (RECEIPT_CODE_PATTERN.test(code)) {
      receiptCodeByOrder.value = { ...receiptCodeByOrder.value, [target.id]: code }
    }
  } catch {
    if (receiptCodeRequestTokens.get(target.id) === requestToken) {
      receiptCodeRequestTokens.delete(target.id)
      const requested = { ...receiptCodeRequested.value }
      delete requested[target.id]
      receiptCodeRequested.value = requested
    }
    // 拉取失败不打断列表：卡片显示兜底文案，可点换一个码
  }
}

const regeneratingOrderId = ref('')

/**
 * 换码：服务端裁决资格，新明文只在本次响应出现——弹窗一次性展示；换码成功后卡片上的
 * 当前码同步为新码。冷却 429 显示"操作过于频繁"；任何失败都保持真实失败态，绝不伪造"当前码"。
 */
async function handleRegenerateReceiptCode(target: ErrandOrder): Promise<void> {
  if (regeneratingOrderId.value) return
  regeneratingOrderId.value = target.id
  try {
    const issued = await regenerateErrandReceiptCode(target.id)
    const code = typeof issued?.code === 'string' ? issued.code : ''
    if (!RECEIPT_CODE_PATTERN.test(code)) throw new Error(t('mini.tpl.regenerate-response-missing-new-receipt-code'))
    receiptCodeByOrder.value = { ...receiptCodeByOrder.value, [target.id]: code }
    await Taro.showModal({
      get title() { return t('mini.enums.data.new-receipt-code') },
      content: t('mini.tpl.p1-note-it-usable-when-the-rider-completes-no-lo', { p1: (code) }),
      showCancel: false,
    })
    setCardFeedback(target.id, true, t('mini.tpl.receipt-code-regenerated-old-code-expired'))
  } catch (cause) {
    if (cause instanceof V2ApiError && cause.httpStatus === 429) {
      setCardFeedback(target.id, false, t('mini.tpl.too-many-requests-try-again-later'))
    } else if (cause instanceof V2ApiError && cause.code === 'TRADE_STATE_TRANSITION_DENIED') {
      setCardFeedback(target.id, false, t('mini.tpl.order-status-changed-refresh-to-see-the-latest-s'))
    } else {
      setCardFeedback(target.id, false, errorTextOf(cause, t('mini.tpl.failed-to-regenerate-code-try-again-later')))
    }
  } finally {
    regeneratingOrderId.value = ''
  }
}

/** 列表装载/订单回填后同步履约面板：联系窗口、证据墙、当前收货码都只按服务端返回的状态发起。 */
function syncFulfillmentPanels(targets: ErrandOrder[]): void {
  for (const target of targets) {
    void ensureContactFor(target)
    void ensureEvidenceFor(target)
    void ensureReceiptCodeFor(target)
    void loadRiderLocation(target)
  }
}

function setCardFeedback(orderId: string, ok: boolean, text: string): void {
  actionOk.value = ok
  feedback.value = text
  feedbackOrderId.value = orderId
}

function replaceOrder(updated: ErrandOrder): void {
  if (order.value?.id === updated.id) order.value = updated
  for (const list of [publisherOrders, riderOrders]) {
    const index = list.value.findIndex((item) => item.id === updated.id)
    if (index >= 0) list.value.splice(index, 1, updated)
  }
  // 状态迁移后同步履约面板：如送达进入待确认（证据墙）、接单开联系窗口
  syncFulfillmentPanels([updated])
}

// ---------- 骑手资格 ----------

async function ensureRiderEligibility(): Promise<void> {
  riderGate.value = 'unknown'
  riderGateReasons.value = []
  try {
    const eligibility: RiderEligibility = await getMyRiderEligibility()
    if (eligibility.eligible) {
      riderGate.value = 'ok'
    } else {
      riderGate.value = 'ineligible'
      riderGateReasons.value = eligibility.reasons ?? [t('mini.tpl.rider-qualification-not-approved-yet')]
    }
  } catch (cause) {
    if (cause instanceof V2ApiError && cause.httpStatus === 404) {
      // 未入驻：/me/eligibility 404 = 还没有骑手档案
      riderGate.value = 'not-onboarded'
    } else {
      riderGate.value = 'ineligible'
      riderGateReasons.value = [errorTextOf(cause, t('mini.tpl.failed-to-check-rider-qualification'))]
    }
  }
}

function goRiderOnboarding(): void {
  void Taro.navigateTo({ url: RIDER_ONBOARDING_URL })
}

// ---------- 加载 ----------

// 页面级代际守卫：PUBLISHER/RIDER/OPEN 共用同一根游标与 state，快速切 Tab 时
// 迟到的旧响应不得写入（否则会把 RIDER 的游标喂给 PUBLISHER 列表，翻页错乱）。
let listGeneration = 0
// 详情静默回读也按请求代次对齐：连续 didShow 时，旧状态不得覆盖更新的服务端快照。
let detailRefreshGeneration = 0

async function loadOrders(roleFilter: 'PUBLISHER' | 'RIDER', nextCursor?: string): Promise<void> {
  // 首屏加载才翻整页 loading；游标加载只挂 loadingMore，避免"加载更多"整页闪烁、丢滚动位置
  const generation = ++listGeneration
  if (!nextCursor) {
    state.value = 'loading'
    errorText.value = ''
  }
  moreError.value = ''
  try {
    const page = await listErrandOrders({
      role: roleFilter,
      limit: PAGE_LIMIT,
      ...(nextCursor ? { cursor: nextCursor } : {}),
      ...(orderStateFilter.value ? { state: orderStateFilter.value } : {}),
    })
    if (generation !== listGeneration) return
    const target = roleFilter === 'RIDER' ? riderOrders : publisherOrders
    target.value = nextCursor ? [...target.value, ...page.items] : page.items
    cursor.value = page.nextCursor
    more.value = page.hasMore && page.nextCursor !== null
    state.value = 'success'
    syncFulfillmentPanels(page.items)
    // P2-12：骑手订单列表拉到进行中订单即恢复上报（原先只在接单成功时启动过心跳）
    syncHeartbeatsWithVisibleOrders()
  } catch (cause) {
    if (generation !== listGeneration) return
    if (nextCursor) {
      // 游标加载失败：行内可重试，不把已渲染的列表整个翻成 error 态
      moreError.value = errorTextOf(cause, t('mini.common.loadMoreFailed'))
    } else {
      const info = describePageError(cause, t('mini.tpl.failed-to-load-orders'))
      errorText.value = info.text
      errorKind.value = info.kind
      state.value = 'error'
    }
  }
}

/** 接单广场：本校 PAID 待接单池（游标分页同款装载逻辑）。 */
async function loadOpenOrders(nextCursor?: string): Promise<void> {
  const generation = ++listGeneration
  if (!nextCursor) {
    state.value = 'loading'
    errorText.value = ''
  }
  moreError.value = ''
  try {
    const page = await listOpenErrandOrders({ limit: PAGE_LIMIT, ...(nextCursor ? { cursor: nextCursor } : {}) })
    if (generation !== listGeneration) return
    openOrders.value = nextCursor ? [...openOrders.value, ...page.items] : page.items
    cursor.value = page.nextCursor
    more.value = page.hasMore && page.nextCursor !== null
    state.value = 'success'
    // 广场单都是 PAID：面板同步按状态守卫自然 no-op
    syncFulfillmentPanels(page.items)
  } catch (cause) {
    if (generation !== listGeneration) return
    if (nextCursor) {
      moreError.value = errorTextOf(cause, t('mini.common.loadMoreFailed'))
    } else {
      const info = describePageError(cause, t('mini.tpl.failed-to-load-order-board'))
      errorText.value = info.text
      errorKind.value = info.kind
      state.value = 'error'
    }
  }
}

function loadMore(): Promise<void> {
  if (!cursor.value || loadingMore.value) return Promise.resolve()
  loadingMore.value = true
  const filter = view.value === 'detail' ? role.value : activeTab.value
  const task = filter === 'OPEN' ? loadOpenOrders(cursor.value) : loadOrders(filter, cursor.value)
  return task.finally(() => {
    loadingMore.value = false
  })
}

async function loadRatingInfo(): Promise<void> {
  orderRating.value = null
  counterpartRating.value = null
  const current = order.value
  if (!current) return
  try {
    orderRating.value = await getErrandOrderRating(current.id)
  } catch {
    // 未完结 / 无评价时服务端可不返回视图；评分区保持空态，不影响主流程。
  }
  const counterpartId = role.value === 'PUBLISHER' ? current.rider?.authorId : current.publisher?.authorId
  if (!counterpartId) return
  try {
    counterpartRating.value = await getErrandRatingSummary(counterpartId)
  } catch {
    counterpartRating.value = null
  }
}

function avgStarsText(avgScoreBp: number): string {
  return (avgScoreBp / 10000 * 5).toFixed(1)
}

function ratingSideText(side: { stars: number; tags: string[]; comment?: string }): string {
  return [`★ ${side.stars}`, side.tags.join('、'), side.comment ?? ''].filter(Boolean).join(' · ')
}

async function loadExisting(): Promise<void> {
  if (!orderIdParam.value) {
    state.value = 'empty'
    return
  }
  state.value = 'loading'
  errorText.value = ''
  view.value = 'detail'
  const requestGeneration = ++detailRefreshGeneration
  const identityGeneration = currentIdentityGeneration()
  receiptCodeByOrder.value = {}
  receiptCodeRequestTokens.clear()
  receiptCodeRequested.value = {}
  try {
    const [currentOrder, currentUser] = await Promise.all([
      getErrandOrder(orderIdParam.value),
      getCurrentUser(),
    ])
    if (requestGeneration !== detailRefreshGeneration || !pageVisible) return
    if (identityGeneration !== currentIdentityGeneration()) {
      order.value = null
      state.value = 'empty'
      return
    }
    const isPublisher = currentOrder.publisher?.authorId === currentUser.userId
    const isRider = currentOrder.rider?.authorId === currentUser.userId
    if (isPublisher === isRider) {
      order.value = null
      state.value = 'empty'
      return
    }
    role.value = isRider ? 'RIDER' : 'PUBLISHER'
    order.value = currentOrder
    state.value = 'success'
    void loadRatingInfo()
    syncFulfillmentPanels([order.value])
    // P2-12：从列表重进详情页也要按最新状态恢复骑手自己进行中订单的定位上报
    syncHeartbeatsWithVisibleOrders()
  } catch (cause) {
    if (requestGeneration !== detailRefreshGeneration || !pageVisible) return
    if (cause instanceof V2ApiError && cause.httpStatus === 404) {
      order.value = null
      state.value = 'empty'
    } else {
      const info = describePageError(cause, t('mini.tpl.failed-to-load-orders'))
      errorText.value = info.text
      errorKind.value = info.kind
      state.value = 'error'
    }
  }
}

/** 发布入口：POST /errand/orders 已在契约开放，创建成功为 UNPAID 待支付（发布页如实呈现）。 */
function goPublish(): void {
  void Taro.navigateTo({ url: ERRAND_PUBLISH_URL })
}

/** 状态标签配色：待支付橙 / 进行中蓝 / 完成绿 / 取消灰 / 争议红。 */
function stateTagClass(stateName: string): string {
  if (stateName === 'UNPAID') return 'v2-errand__state--warn'
  if (stateName === 'CANCELLED') return 'v2-errand__state--idle'
  if (stateName.startsWith('COMPLETED')) return 'v2-errand__state--done'
  if (stateName === 'DISPUTED' || stateName === 'POST_COMPLETION_DISPUTE') return 'v2-errand__state--danger'
  return 'v2-errand__state--active'
}

function switchTab(tab: TabKey): Promise<void> {
  if (activeTab.value !== tab) orderStateFilter.value = ''
  activeTab.value = tab
  view.value = 'list'
  if (tab === 'PUBLISHER') return loadOrders('PUBLISHER')
  // 骑手任务列表可恢复本人已承接订单；资格闸只拦新的接单广场。
  return ensureRiderEligibility().then(() => {
    if (tab === 'OPEN' && riderGate.value !== 'ok') {
      // 资格失效时取消旧广场请求并结束 loading，否则迟到/悬挂响应会遮住资格闸卡。
      listGeneration += 1
      state.value = 'success'
      loadingMore.value = false
      return Promise.resolve()
    }
    return tab === 'OPEN' ? loadOpenOrders() : loadOrders('RIDER')
  })
}

function setOrderStateFilter(filter: ErrandStateFilter): Promise<void> {
  if (activeTab.value === 'OPEN') return Promise.resolve()
  orderStateFilter.value = filter
  return loadOrders(activeTab.value)
}

async function load(preserveCurrentTab = false): Promise<void> {
  feedback.value = ''
  feedbackOrderId.value = ''
  pendingOrderId.value = ''
  // 手动刷新重置履约面板：联系窗口/证据清单都以最新一次服务端响应为准
  contactByOrder.value = {}
  contactLoading.value = {}
  contactRequested.value = {}
  evidenceByOrder.value = {}
  evidenceLoading.value = {}
  evidenceError.value = {}
  evidenceLoadedState.value = {}
  if (orderIdParam.value) {
    await loadExisting()
    return
  }
  view.value = 'list'
  if (!preserveCurrentTab) activeTab.value = tabParam()
  if (activeTab.value === 'RIDER' || activeTab.value === 'OPEN') {
    await switchTab(activeTab.value)
    return
  }
  await loadOrders('PUBLISHER')
}

// ---------- 动作 ----------

async function runAction(
  target: ErrandOrder,
  action: () => Promise<ErrandOrder>,
  okText: string,
  fallbackError: string,
  errorTexts: Record<string, string> = {},
  describeError?: (cause: V2ApiError) => string | undefined,
): Promise<ErrandOrder | null> {
  if (pendingOrderId.value) return null
  pendingOrderId.value = target.id
  try {
    const updated = await action()
    replaceOrder(updated)
    // 状态离开履约期（进入待确认/终态）立即停掉该单的定位上报
    syncHeartbeatWithState(updated)
    // 广场里接单成功：该单已不属于 OPEN 池，从广场移除并给广场级反馈
    if (squareMode.value) removeFromSquare(target.id)
    setCardFeedback(squareMode.value ? SQUARE_FEEDBACK_KEY : target.id, true, okText)
    return updated
  } catch (cause) {
    const described = cause instanceof V2ApiError ? describeError?.(cause) : undefined
    if (described) {
      setCardFeedback(target.id, false, described)
    } else if (cause instanceof V2ApiError && errorTexts[cause.code]) {
      setCardFeedback(target.id, false, errorTexts[cause.code])
    } else if (cause instanceof V2ApiError && cause.code === 'ERRAND_ALREADY_TAKEN') {
      setCardFeedback(target.id, false, t('mini.tpl.too-late-another-rider-accepted-this-order'))
    } else if (cause instanceof V2ApiError && cause.code === 'TRADE_STATE_TRANSITION_DENIED') {
      setCardFeedback(target.id, false, t('mini.tpl.order-status-changed-refresh-to-see-the-latest-s'))
    } else if (cause instanceof V2ApiError && cause.code === 'ERRAND_RIDER_NOT_ELIGIBLE') {
      setCardFeedback(target.id, false, t('mini.errandOrder.riderGateBlocked'))
    } else {
      setCardFeedback(target.id, false, errorTextOf(cause, fallbackError))
    }
    return null
  } finally {
    pendingOrderId.value = ''
  }
}

function removeFromSquare(orderId: string): void {
  openOrders.value = openOrders.value.filter((item) => item.id !== orderId)
}

/**
 * 422/403 ERRAND_RIDER_NOT_ELIGIBLE 的拒绝原因按领域原话细分（P2-27）："已关闭在线接单"是
 * 骑手自己动的开关，提示去档案页开启才有用；其余（未审批/停用/时段/等级/距离/配额）
 * 走"先完成入驻或资质提交"的既有文案。契约只给一个码，细分只能靠服务端原话——
 * 客户端不得按中文文案做别的事实判断，只做文案映射。
 */
function describeRiderIneligible(cause: V2ApiError): string | undefined {
  if (cause.code !== 'ERRAND_RIDER_NOT_ELIGIBLE') return undefined
  if (/已关闭在线接单/.test(cause.message ?? '')) return t('mini.tpl.you-turned-off-online-acceptance-enable-it-in-th')
  return t('mini.errandOrder.riderGateBlocked')
}

/**
 * 接单 = 定位授权 + ErrandAcceptRequest（同意事实 + 首点）。
 * 授权被拒/定位无效是硬门槛：就地给失败卡片，绝不发无定位的接单请求（服务端 422）。
 */
async function handleAccept(target: ErrandOrder): Promise<void> {
  if (pendingOrderId.value) return
  // 接单后就要开始履约并占用骑手在线接单名额，先确认再请求定位。
  const confirmed = await Taro.showModal({
    title: t('mini.tpl.accept-order'),
    content: t('mini.errandOrder.acceptConfirm'),
  })
  if (!confirmed.confirm) return
  pendingOrderId.value = target.id
  let fix: { latitude?: number; longitude?: number; accuracy?: number }
  try {
    fix = await Taro.getLocation({ type: 'gcj02' })
  } catch {
    pendingOrderId.value = ''
    setCardFeedback(target.id, false, t('mini.tpl.location-permission-required-to-accept-orders'))
    return
  }
  if (typeof fix.latitude !== 'number' || typeof fix.longitude !== 'number') {
    pendingOrderId.value = ''
    setCardFeedback(target.id, false, t('mini.tpl.invalid-location-check-location-services-and-ret'))
    return
  }
  // 定位授权窗口结束，pendingOrderId 交还 runAction 管理（同步交接，无并发缝隙）
  pendingOrderId.value = ''
  const accepted = await runAction(
    target,
    () => acceptErrandOrder({
      orderId: target.id,
      consentVersion: RIDER_LOCATION_CONSENT_VERSION,
      consentTextVersion: RIDER_LOCATION_CONSENT_TEXT_VERSION,
      latitude: fix.latitude as number,
      longitude: fix.longitude as number,
      accuracyMeters: typeof fix.accuracy === 'number' && Number.isFinite(fix.accuracy) ? fix.accuracy : 0,
      capturedAt: new Date().toISOString(),
    }),
    squareMode.value ? t('mini.tpl.order-accepted-check-progress-under-accepted') : t('mini.tpl.order-accepted'),
    t('mini.tpl.failed-to-accept-order-try-again-later'),
    {
      get ERRAND_LOCATION_CONSENT_REQUIRED() { return t('mini.enums.data.accept-the-location-terms-before-accepting-order') },
      get ERRAND_LOCATION_FIRST_POINT_REQUIRED() { return t('mini.enums.data.accepting-requires-valid-location-enable-locatio') },
      get ERRAND_LOCATION_REJECTED() { return t('mini.enums.data.location-rejected-by-server-accuracy-time-out-of') },
    },
    describeRiderIneligible,
  )
  // 服务端成功受理后才启动履约期定位上报
  if (accepted && accepted.state === 'ACCEPTED') {
    startLocationHeartbeat(accepted)
    // 骑手接单成功后静默请求"跑腿订单/接单提醒"订阅授权（后续取送状态通知；拒绝/失败不阻塞）
    void requestSubscribe(['ERRAND_ACCEPTED'])
  }
}

/** 取件：阶段证据随动作提交（无凭证也可提交，必交与否由服务端策略裁决）。 */
function handlePickup(target: ErrandOrder): Promise<void> {
  if (proofMissingCount(target, 'pickup') > 0 || proofUploadingOrderId.value === target.id) {
    setCardFeedback(target.id, false, t('mini.tpl.upload-pickup-proof-first'))
    return Promise.resolve()
  }
  return runAction(
    target,
    async () => {
      const updated = await pickupErrandOrder({ orderId: target.id, mediaIds: proofIdsByOrder.value[target.id] ?? [] })
      clearProofsOf(target.id)
      return updated
    },
    t('mini.tpl.pickup-successful'),
    t('mini.tpl.pickup-failed-try-again-later'),
    { ERRAND_EVIDENCE_POLICY_VIOLATED: t('mini.tpl.upload-pickup-proof-first') },
  ).then(() => undefined)
}

/**
 * 放弃接单（POST /{id}/release）：误接之后的出口——退回接单广场由其他骑手承接，
 * 悬赏仍留在担保中（本动作**不产生任何资金流水**，要退款得走管理员的取消/违约回退）。
 * 只在取货前出现（取件后本块消失）；二次确认避免误触；已取货由服务端 409 兜底。
 */
async function handleRelease(target: ErrandOrder): Promise<void> {
  const confirmed = await Taro.showModal({
    get title() { return t('mini.enums.data.decline-order') },
    get content() { return t('mini.enums.data.the-order-returns-to-the-board-for-other-riders-') },
  })
  if (!confirmed.confirm) return
  await runAction(
    target,
    () => releaseErrandOrder(target.id, {}),
    t('mini.tpl.order-declined-returned-to-the-board'),
    t('mini.tpl.failed-to-decline-try-again-later'),
    { TRADE_STATE_TRANSITION_DENIED: t('mini.tpl.order-moved-on-cannot-decline-contact-admin-if-a') },
  ).then(() => undefined)
}

/** 送达：门槛来自订单创建时冻结的策略；缺图先本地拦截，服务端继续兜底。 */
function handleDeliver(target: ErrandOrder): Promise<void> {
  const proofMediaIds = proofIdsByOrder.value[target.id] ?? []
  if (proofMissingCount(target, 'delivery') > 0 || proofUploadingOrderId.value === target.id) {
    setCardFeedback(target.id, false, t('mini.tpl.upload-delivery-proof-first'))
    return Promise.resolve()
  }
  return Taro.showModal({
    title: t('mini.tpl.confirm-delivery'),
    content: t('mini.errandOrder.deliverConfirm'),
  }).then((confirmed) => {
    if (!confirmed.confirm) return
    return runAction(
      target,
      async () => {
        const updated = await deliverErrandOrder({ orderId: target.id, mediaIds: proofMediaIds })
        // 送达后清掉本地暂存，防止把旧凭证重复提交给下一单
        clearProofsOf(target.id)
        return updated
      },
      t('mini.tpl.delivery-registered'),
      t('mini.tpl.failed-to-register-delivery-try-again-later'),
      { ERRAND_EVIDENCE_POLICY_VIOLATED: t('mini.tpl.upload-delivery-proof-first') },
    ).then(() => undefined)
  })
}

function clearProofsOf(orderId: string): void {
  const ids = { ...proofIdsByOrder.value }
  const previews = { ...proofPreviewsByOrder.value }
  delete ids[orderId]
  delete previews[orderId]
  proofIdsByOrder.value = ids
  proofPreviewsByOrder.value = previews
}

/** 收货码完成（POST /receipt-code）：四位数字才提交，码值正确性只在服务端裁决。 */
function handleReceiptCode(target: ErrandOrder): Promise<void> {
  const code = receiptFormOf(target.id).code.trim()
  if (!RECEIPT_CODE_PATTERN.test(code)) {
    setCardFeedback(target.id, false, t('mini.tpl.enter-the-4-digit-receipt-code'))
    return Promise.resolve()
  }
  return runAction(
    target,
    () => submitErrandReceiptCode({ orderId: target.id, code }),
    t('mini.tpl.receipt-code-verified-order-completed'),
    t('mini.tpl.failed-to-verify-receipt-code-try-again-later'),
    {
      get ERRAND_RECEIPT_CODE_LOCKED() { return t('mini.enums.data.receipt-code-is-locked-contact-support') },
      get ERRAND_RECEIPT_CODE_NOT_CONFIGURED() { return t('mini.enums.data.no-verifiable-receipt-code-contact-support') },
    },
    describeReceiptCodeInvalid,
  ).then(() => undefined)
}

/** 422 ERRAND_RECEIPT_CODE_INVALID：优先取服务端 details/文案里的剩余次数，取不到给统一文案。 */
function describeReceiptCodeInvalid(cause: V2ApiError): string | undefined {
  if (cause.code !== 'ERRAND_RECEIPT_CODE_INVALID') return undefined
  const remaining = cause.details['remainingAttempts'] ?? cause.details['remainingCount']
  if (typeof remaining === 'number' && Number.isFinite(remaining) && remaining >= 0) {
    return t('mini.tpl.incorrect-receipt-code-p1-attempts-left', { p1: (Math.trunc(remaining)) })
  }
  const match = /剩余\s*(\d+)\s*次/.exec(cause.message ?? '')
  if (match) return t('mini.tpl.incorrect-receipt-code-p1-attempts-left', { p1: (match[1]) })
  return t('mini.tpl.incorrect-receipt-code-check-and-retry')
}

/** 异议/售后申请：幂等（disputeStatus=OPEN 时按钮已禁用，重复提交由服务端 409 兜底）。 */
function handleDispute(target: ErrandOrder): Promise<void> {
  if (disputeBlocked(target)) return Promise.resolve()
  const form = disputeFormOf(target.id)
  const category = form.category.trim()
  const description = form.description.trim()
  if (!category || !description) {
    setCardFeedback(target.id, false, t('mini.tpl.fill-in-the-issue-category-and-description'))
    return Promise.resolve()
  }
  const afterSale = afterSaleMode(target)
  return runAction(
    target,
    () => openErrandDispute({ orderId: target.id, category, description }),
    afterSale ? t('mini.tpl.after-sales-request-submitted-awaiting-support') : t('mini.tpl.issue-submitted-auto-completion-paused'),
    t('mini.tpl.failed-to-submit-issue-try-again-later'),
    {
      get ERRAND_DISPUTE_ALREADY_OPEN() { return t('mini.enums.data.an-issue-is-already-in-progress-wait-for-support') },
      get ERRAND_POST_SALE_WINDOW_CLOSED() { return t('mini.enums.data.after-sales-period-ended') },
    },
  ).then(() => undefined)
}

async function handleCancel(target: ErrandOrder): Promise<void> {
  const confirmed = await Taro.showModal({ title: t('mini.common.cancelOrder'), content: t('mini.tpl.the-reward-will-be-refunded-per-platform-rules-c') })
  if (!confirmed.confirm) return
  const body: OrderCancelInput = { reason: 'PUBLISHER_CANCEL' }
  await runAction(target, () => cancelErrandOrder(target.id, body), t('mini.tpl.order-cancelled'), t('mini.tpl.failed-to-cancel-try-again-later'))
}

/**
 * 去支付（POST /{id}/pay）：建支付意图后如实回显结果；渠道未装配 503 时提示
 * "托管支付接入后开放"，绝不伪装支付成功。成功（真实渠道场景）后刷新订单状态。
 */

async function recoverPayment(): Promise<void> {
  const generation = currentIdentityGeneration()
  try {
    const attempt = await recoverLatestPayment('errand')
    if (!attempt || generation !== currentIdentityGeneration()) return
    const message = paymentOutcomeText(attempt.outcome, t)
    setCardFeedback(attempt.bizKey.slice('errand:'.length), true, message)

  } catch {
    if (generation !== currentIdentityGeneration()) return
    // 订单页保留原单操作入口，可再次主动查询。
  }
}

async function handlePay(target: ErrandOrder): Promise<void> {
  if (pendingOrderId.value) return
  const generation = currentIdentityGeneration()
  pendingOrderId.value = target.id
  try {
    const flow = await runPaymentFlow({
      bizKey: `errand:${target.id}`,
      h5: process.env.TARO_ENV === 'h5',
      createIntent: async (idempotencyKey) => {
        const intent = await payErrandOrder(target.id, { idempotencyKey, skipRetry: true })
        return {
          paymentId: intent.id,
          status: intent.status,
          channel: intent.channel,
          gatewayParams: intent.gatewayParams,
        }
      },
    })
    if (generation !== currentIdentityGeneration()) return
    if (flow.outcome === 'refunded' || flow.outcome === 'partial-refunded' || flow.outcome === 'closed') {
      setCardFeedback(target.id, true, paymentOutcomeText(flow.outcome, t))
    } else if (flow.outcome === 'paid') {
      const refreshed = await getErrandOrder(target.id)
      if (generation !== currentIdentityGeneration()) return
      replaceOrder(refreshed)
      setCardFeedback(target.id, true, t('mini.tpl.payment-invoked-check-the-server-order-status-fo'))
    } else if (flow.outcome === 'pending') {
      const refreshed = await getErrandOrder(target.id)
      if (generation !== currentIdentityGeneration()) return
      replaceOrder(refreshed)
      setCardFeedback(target.id, true, t('mini.tpl.payment-invoked-check-the-server-order-status-fo'))
    } else if (flow.outcome === 'cancelled') {
      setCardFeedback(target.id, false, t('mini.secondhandOrder.payIncomplete', {
        reason: flow.reason && flow.reason !== 'cancelled'
          ? flow.reason
          : t('mini.tpl.cancelled-by-user-or-payment-channel-failure'),
      }))
    } else {
      const refreshed = await getErrandOrder(target.id)
      if (generation !== currentIdentityGeneration()) return
      replaceOrder(refreshed)
      setCardFeedback(target.id, true, t('mini.tpl.payment-order-created-complete-the-payment'))
    }
  } catch (cause) {
    if (generation !== currentIdentityGeneration()) return
    if (cause instanceof V2ApiError && cause.httpStatus === 503) {
      setCardFeedback(target.id, false, t('mini.tpl.escrow-payment-channel-not-available-yet'))
    } else if (cause instanceof V2ApiError && cause.code === 'TRADE_STATE_TRANSITION_DENIED') {
      setCardFeedback(target.id, false, t('mini.tpl.order-status-changed-refresh-to-see-the-latest-s'))
    } else {
      setCardFeedback(target.id, false, errorTextOf(cause, t('mini.tpl.failed-to-start-payment-try-again-later')))
    }
  } finally {
    pendingOrderId.value = ''
  }
}

// ---------- 送达凭证（真实上传） ----------

/** 选图后立即走 /media 三步直传，拿真实 mediaId；每张图独立上传，失败重试会申请新签名地址。 */
function handleChooseProof(target: ErrandOrder): void {
  const existing = proofIdsByOrder.value[target.id] ?? []
  const stage: EvidenceStage = target.state === 'PICKED_UP' ? 'delivery' : 'pickup'
  if (!proofUploadAllowed(target, stage)) return
  Taro.chooseMedia({
    count: Math.max(1, evidencePolicyOf(target, stage).maxCount - existing.length),
    mediaType: ['image'],
    sizeType: ['compressed'],
    success: (result) => {
      void uploadProofs(target, result.tempFiles.map((file) => file.tempFilePath))
    },
    fail: () => setCardFeedback(target.id, false, t('mini.common.noImageSelected')),
  })
}

async function uploadProofs(target: ErrandOrder, filePaths: string[]): Promise<void> {
  if (filePaths.length === 0 || proofUploadingOrderId.value !== '') return
  const stage: EvidenceStage = target.state === 'PICKED_UP' ? 'delivery' : 'pickup'
  if (!proofUploadAllowed(target, stage)) return
  const identityGeneration = currentIdentityGeneration()
  const targetState = target.state
  const contextIsCurrent = (): boolean => {
    if (identityGeneration !== currentIdentityGeneration()) return false
    if (view.value === 'detail') return order.value?.id === target.id && order.value.state === targetState
    return visibleOrders.value.some((candidate) => candidate.id === target.id && candidate.state === targetState)
  }
  proofUploadingOrderId.value = target.id
  try {
    const uploaded: string[] = []
    const previews: string[] = []
    let failed = false
    const remaining = evidencePolicyOf(target, stage).maxCount - (proofIdsByOrder.value[target.id]?.length ?? 0)
    for (const filePath of filePaths.slice(0, remaining)) {
      if (!contextIsCurrent()) return
      try {
        const media = await uploadMediaFile({ filePath, purpose: 'ERRAND_PROOF' })
        // 换号、离开订单或订单已换阶段时，迟到媒体不能进入当前页面的提交集合。
        if (!contextIsCurrent()) return
        uploaded.push(media.id)
        previews.push(filePath)
      } catch {
        if (!contextIsCurrent()) return
        failed = true
      }
    }
    if (uploaded.length > 0) {
      proofIdsByOrder.value = {
        ...proofIdsByOrder.value,
        [target.id]: [...(proofIdsByOrder.value[target.id] ?? []), ...uploaded],
      }
      proofPreviewsByOrder.value = {
        ...proofPreviewsByOrder.value,
        [target.id]: [...(proofPreviewsByOrder.value[target.id] ?? []), ...previews],
      }
    }
    if (failed) {
      setCardFeedback(target.id, false, t('mini.tpl.failed-to-upload-proof-retry'))
    } else if (uploaded.length > 0) {
      setCardFeedback(target.id, true, t('mini.tpl.proof-uploaded'))
    }
  } finally {
    proofUploadingOrderId.value = ''
  }
}

// ---------- 履约期定位上报（30 秒心跳） ----------

const heartbeatTimers = new Map<string, ReturnType<typeof setInterval>>()
const heartbeatFailures = ref<Record<string, number>>({})

function heartbeatRunning(orderId: string): boolean {
  return heartbeatTimers.has(orderId)
}

/** 连续失败达到阈值：卡片亮"定位上报异常"徽标，上报继续重试、不静默吞掉。 */
function locationReportDegraded(target: ErrandOrder): boolean {
  return (heartbeatFailures.value[target.id] ?? 0) >= LOCATION_MAX_CONSECUTIVE_FAILURES
}

// ---------- 发布者看骑手位置（GET /location，只读摘要） ----------

type ErrandLocationSummary = components['schemas']['ErrandLocationSummary']
const riderLocationByOrder = ref<Record<string, ErrandLocationSummary>>({})
const riderLocationRequested = ref<Record<string, boolean>>({})

/** 仅发布者、且订单在履约期（ACCEPTED/PICKED_UP）才拉取骑手位置摘要。 */
function riderLocationVisible(target: ErrandOrder): boolean {
  if (roleFor() !== 'PUBLISHER') return false
  return target.state === 'ACCEPTED' || target.state === 'PICKED_UP'
}

function riderLocationTextOf(target: ErrandOrder): string {
  const view = riderLocationByOrder.value[target.id]
  if (!view) return t('mini.tpl.loading-location')
  if (!view.consented) return t('mini.tpl.rider-location-sharing-is-off')
  const at = view.lastReportAt ? `（${formatRelativeTime(view.lastReportAt)}）` : ''
  if (typeof view.displayLatitude === 'number' && typeof view.displayLongitude === 'number') {
    return `${view.displayLatitude.toFixed(3)}, ${view.displayLongitude.toFixed(3)}${at}`
  }
  if (view.status === 'STOPPED') return t('mini.tpl.rider-delivered-location-updates-stopped')
  return t('mini.tpl.locating-the-rider')
}

async function loadRiderLocation(target: ErrandOrder): Promise<void> {
  if (!riderLocationVisible(target) || riderLocationRequested.value[target.id]) return
  riderLocationRequested.value = { ...riderLocationRequested.value, [target.id]: true }
  try {
    const view = await getErrandLocation(target.id, { skipCache: true })
    riderLocationByOrder.value = { ...riderLocationByOrder.value, [target.id]: view }
  } catch {
    // 位置摘要失败不打断主流程；清除请求闸，下次订单刷新可重试同一只读读取。
    const requested = { ...riderLocationRequested.value }
    delete requested[target.id]
    riderLocationRequested.value = requested
  }
}

/** 把 ISO 时刻压成"N 分钟前"的相对文案；不可解析时回退原文。 */
function formatRelativeTime(iso: string): string {
  const timestamp = new Date(iso.replace('Z', 'Z')).getTime()
  if (Number.isNaN(timestamp)) return iso
  const diffSec = Math.max(0, Math.trunc((Date.now() - timestamp) / 1000))
  if (diffSec < 60) return t('mini.tpl.just-now')
  if (diffSec < 3600) return t('mini.tpl.p1-min-ago', { p1: (Math.trunc(diffSec / 60)) })
  return t('mini.tpl.p1-h-ago', { p1: (Math.trunc(diffSec / 3600)) })
}

function startLocationHeartbeat(target: ErrandOrder): void {
  if (!pageVisible) return
  stopLocationHeartbeat(target.id)
  heartbeatFailures.value = { ...heartbeatFailures.value, [target.id]: 0 }
  heartbeatTimers.set(target.id, setInterval(() => {
    void reportHeartbeatOnce(target)
  }, LOCATION_REPORT_INTERVAL_MS))
  // 立即先报一点，之后按 30 秒节拍续报
  void reportHeartbeatOnce(target)
}

function stopLocationHeartbeat(orderId: string): void {
  const timer = heartbeatTimers.get(orderId)
  if (timer) {
    clearInterval(timer)
    heartbeatTimers.delete(orderId)
  }
}

function stopAllHeartbeats(): void {
  for (const orderId of [...heartbeatTimers.keys()]) stopLocationHeartbeat(orderId)
}

function heartbeatEligible(target: ErrandOrder): boolean {
  return roleFor() === 'RIDER' && FULFILLING_STATES.includes(target.state)
}

/**
 * 单个订单的心跳对齐：离开履约期立即 stop；**仍在履约期且尚未上报则 start**
 * （P2-12：原先只"停不启"，于是"从列表重进详情页""从后台返回"都不会恢复上报）。
 */
function syncHeartbeatWithState(target: ErrandOrder): void {
  if (!pageVisible) {
    stopLocationHeartbeat(target.id)
    return
  }
  if (!heartbeatEligible(target)) {
    stopLocationHeartbeat(target.id)
    return
  }
  // 已在上报则不重启：否则每次刷新列表都会把 30 秒节拍重置成"立刻再报一次"
  if (!heartbeatTimers.has(target.id)) startLocationHeartbeat(target)
}

/**
 * 把心跳对齐到"服务端最新状态"：对**当前可见订单**（{@link visibleOrders} computed——
 * 已按 tab/闸门收窄）逐个停/启。
 *
 * <p>P2-12：服务端定位扫描（{@code ErrandLocationSweepWorker}）会按 {@code staleAfter}
 * 把无新点的轨迹标 {@code STALE} → {@code locationHealthy()=false} → 阻断自动完结。
 * 因此"骑手切后台接个电话 / 从列表重进订单页"再回来时**必须恢复上报**，否则订单会卡在
 * 待确认需人工介入——这正是修好 P1-8（让 STALE 真产生）后会立刻暴露的连带缺口。
 */
function syncHeartbeatsWithVisibleOrders(): void {
  for (const candidate of visibleOrders.value) syncHeartbeatWithState(candidate)
}

/** 单次上报：失败静默（下次 tick 再试），providerEventId 用 hb-{orderId}-{ts} 幂等。 */
async function reportHeartbeatOnce(target: ErrandOrder): Promise<void> {
  if (!heartbeatTimers.has(target.id)) return
  try {
    const fix = await Taro.getLocation({ type: 'gcj02' })
    if (!heartbeatTimers.has(target.id)) return
    // 与接单本地拒收同口径：经纬度非有限数时不把 0,0（null island）当有效坐标上送，
    // 跳过本 tick 并计入失败计数，下次 tick 再试；坏点由服务端 422 兜底但本地前置不应造坏点。
    const latOk = typeof fix.latitude === 'number' && Number.isFinite(fix.latitude)
    const lngOk = typeof fix.longitude === 'number' && Number.isFinite(fix.longitude)
    if (!latOk || !lngOk) {
      const next = (heartbeatFailures.value[target.id] ?? 0) + 1
      heartbeatFailures.value = { ...heartbeatFailures.value, [target.id]: next }
      return
    }
    await reportErrandLocation({
      orderId: target.id,
      latitude: fix.latitude,
      longitude: fix.longitude,
      accuracyMeters: typeof fix.accuracy === 'number' && Number.isFinite(fix.accuracy) ? fix.accuracy : 0,
      capturedAt: new Date().toISOString(),
      providerEventId: `hb-${target.id}-${Date.now()}`,
    })
    heartbeatFailures.value = { ...heartbeatFailures.value, [target.id]: 0 }
  } catch {
    const next = (heartbeatFailures.value[target.id] ?? 0) + 1
    heartbeatFailures.value = { ...heartbeatFailures.value, [target.id]: next }
  }
}

// ---------- 前台回显（useDidShow 静默刷新） ----------

/**
 * 从后台/其他页返回前台时静默重取当前 tab 首屏：不翻整页 loading、不动游标与"加载更多"，
 * 只把首屏数组换成服务端最新——骑手送达/换码/超时后发布者停在列表也能看到新状态。
 * 失败一律静默（保留旧列表），首次进入由 onMounted 的 load() 负责，不重复打。
 */
async function silentRefreshCurrent(): Promise<void> {
  if (orderIdParam.value) {
    const generation = ++detailRefreshGeneration
    try {
      const fresh = await getErrandOrder(orderIdParam.value)
      if (generation !== detailRefreshGeneration || !pageVisible) return
      if (!order.value || order.value.id === fresh.id) {
        order.value = fresh
        syncFulfillmentPanels([fresh])
        syncHeartbeatWithState(fresh)
      }
    } catch {
      // 静默：保留旧订单数据
    }
    return
  }
  const filter = activeTab.value
  if (filter === 'RIDER' && riderGate.value !== 'ok') return
  const generation = ++listGeneration
  try {
    const page = filter === 'OPEN'
      ? await listOpenErrandOrders({ limit: PAGE_LIMIT })
      : await listErrandOrders({
        role: filter,
        limit: PAGE_LIMIT,
        ...(orderStateFilter.value ? { state: orderStateFilter.value } : {}),
      })
    if (generation !== listGeneration) return
    const target = filter === 'OPEN' ? openOrders : filter === 'RIDER' ? riderOrders : publisherOrders
    const existing = target.value
    // 已翻过页（或还有下一页）时只按 id 合并首屏：整段替换会把已加载的尾部丢掉、
    // 游标倒回第一页，用户从详情返回后列表"缩水"且需要重新翻。
    const merging = existing.length > 0 && (more.value || existing.length > PAGE_LIMIT)
    if (merging) {
      const known = new Set(existing.map((item) => item.id))
      const freshById = new Map(page.items.map((item) => [item.id, item]))
      target.value = [
        ...page.items.filter((item) => !known.has(item.id)),
        ...existing.map((item) => freshById.get(item.id) ?? item),
      ]
    } else {
      target.value = page.items
      cursor.value = page.nextCursor
      more.value = page.hasMore && page.nextCursor !== null
    }
    moreError.value = ''
    syncFulfillmentPanels(target.value)
    syncHeartbeatsWithVisibleOrders()
  } catch {
    // 静默：保留旧列表
  }
}

// ---------- 详情轮询 ----------

/** 详情页每 20 秒静默回读一次订单（骑手接单/送达/换码/超时不依赖用户手动刷新）。 */
const DETAIL_POLL_MS = 20_000
let detailPollTimer: ReturnType<typeof setInterval> | null = null
let detailPolling = false

function startDetailPolling(): void {
  if (detailPollTimer !== null || !orderIdParam.value) return
  detailPollTimer = setInterval(() => {
    if (view.value !== 'detail' || detailPolling) return
    detailPolling = true
    void silentRefreshCurrent().finally(() => { detailPolling = false })
  }, DETAIL_POLL_MS)
}

function stopDetailPolling(): void {
  if (detailPollTimer !== null) {
    clearInterval(detailPollTimer)
    detailPollTimer = null
  }
}

// ---------- 生命周期清理 ----------

useDidHide(() => {
  pageVisible = false
  detailRefreshGeneration += 1
  stopDetailPolling()
  // 页面隐藏立即停上报，后台不再采集定位
  stopAllHeartbeats()
})

// P2-12：useDidHide 会停掉全部上报，返回前台必须按服务端最新状态恢复——
// 否则骑手切后台超过 staleAfter（默认 3 分钟）就会被标 STALE，自动完结被阻断。
// 返回前台同时静默刷新当前 tab 首屏：送达/换码/超时后列表状态仍是旧的，用户看不到进展。
let booted = false
useDidShow(() => {
  pageVisible = true
  void recoverPayment()
  if (booted) {
    // 若上次读取仍在 loading，离开页面期间将它作废；返回时需完整重读，不能依赖旧请求恢复。
    if (state.value === 'loading') void load(true)
    else void silentRefreshCurrent()
  }
  void loadIncomingHandoffs()
  booted = true
  // 让静默回读的服务端状态决定是否恢复心跳，避免旧状态在刷新完成前继续采集定位。
  startDetailPolling()
})

// 下拉刷新：用户主动拉取当前 tab/详情的最新事实；与 useDidShow 共用静默刷新，
// 不翻整页 loading，结束后必须 stopPullDownRefresh（否则转圈常驻）。
usePullDownRefresh(async () => {
  try {
    await silentRefreshCurrent()
  } finally {
    void Taro.stopPullDownRefresh()
  }
})

useUnload(() => {
  pageVisible = false
  detailRefreshGeneration += 1
  stopDetailPolling()
  stopAllHeartbeats()
  stopMinuteTick()
})

onUnmounted(() => {
  pageVisible = false
  detailRefreshGeneration += 1
  stopDetailPolling()
})

onUnmounted(() => {
  pageVisible = false
  detailRefreshGeneration += 1
  stopAllHeartbeats()
  stopMinuteTick()
})

defineExpose({
  state,
  errorText,
  feedback,
  actionOk,
  feedbackOrderId,
  view,
  activeTab,
  orderStateFilter,
  ORDER_STATE_FILTERS,
  setOrderStateFilter,
  role,
  order,
  publisherOrders,
  riderOrders,
  openOrders,
  visibleOrders,
  showGate,
  showCards,
  showEmpty,
  emptyText,
  squareMode,
  squareFeedbackVisible,
  SQUARE_FEEDBACK_KEY,
  riderGate,
  riderGateReasons,
  cursor,
  more,
  moreError,
  receiptFormOf,
  disputeFormOf,
  incomingHandoffs,
  handoffBusyId,
  handoffPanelOrderId,
  handoffByOrder,
  handoffTargets,
  loadIncomingHandoffs,
  toggleHandoffPanel,
  offerHandoff,
  withdrawHandoff,
  confirmIncomingHandoff,
  proofIdsByOrder,
  proofPreviewsByOrder,
  proofRequirementSatisfied,
  proofUploadAllowed,
  proofMissingCount,
  pendingOrderId,
  orderIdParam,
  minuteTick,
  heartbeatFailures,
  errandStateLabel,
  publisherCanCancel,
  publisherCanDispute,
  disputeBlocked,
  disputeButtonLabel,
  disputeResultText,
  afterSaleMode,
  autoCompletionCountdown,
  contactFetchEligible,
  contactByOrder,
  contactTextOf,
  contactCopyableOf,
  copyContactPhone,
  callContactPhone,
  ensureContactFor,
  showEvidenceWall,
  evidenceByOrder,
  evidenceGroupsOf,
  evidenceItemText,
  evidenceLoadingOf,
  evidenceErrorOf,
  ensureEvidenceFor,
  reloadEvidence,
  regeneratingOrderId,
  receiptCodeByOrder,
  receiptCodeOf,
  ensureReceiptCodeFor,
  handleRegenerateReceiptCode,
  locationReportDegraded,
  heartbeatRunning,
  reportHeartbeatOnce,
  startLocationHeartbeat,
  stopLocationHeartbeat,
  stopAllHeartbeats,
  startDetailPolling,
  stopDetailPolling,
  roleFor,
  load,
  loadExisting,
  loadOrders,
  loadOpenOrders,
  loadMore,
  switchTab,
  ensureRiderEligibility,
  goRiderOnboarding,
  handleAccept,
  handlePay,
  handlePickup,
  handleRelease,
  handleDeliver,
  handleReceiptCode,
  handleDispute,
  handleCancel,
  handleChooseProof,
  uploadProofs,
  TRADE_PATHS,
})

onMounted(() => {
  void recoverPayment()
  startMinuteTick()
  void load()
  void loadIncomingHandoffs()
})
</script>

<style lang="scss">
.v2-errand {
  min-height: 100vh;
  min-height: 100dvh;
  background: var(--feige-bg);
  /* 左右边距 28rpx；底部留白 ≥ FAB 高度 + 安全区 */
  padding: 0 28rpx calc(180rpx + env(safe-area-inset-bottom));
  box-sizing: border-box;

  /* 页头统一走 FeigeTopbar（sticky + 安全区、返回键 88rpx 热区），
     原先的自绘三段式顶栏已移除，避免与全局返回栏叠出双标题/双箭头。 */

  /* FAB：CTA 蓝大胶囊 */
  &__fab {
    position: fixed;
    left: 50%;
    transform: translateX(-50%);
    /* 抬到全局注入底栏（#h5-bottomnav ≈130rpx）上方，避免 FAB 被常驻导航盖住 */
    bottom: calc(150rpx + env(safe-area-inset-bottom));
    z-index: 30;
    display: inline-flex;
    align-items: center;
    gap: 10rpx;
    height: 88rpx;
    padding: 0 48rpx;
    background: var(--feige-cta);
    color: var(--feige-on-cta);
    border-radius: var(--feige-radius-full);
    font-size: calc(28rpx * var(--feige-font-scale, 1));
    font-weight: 700;
    text { color: var(--feige-on-cta); }
    transition: transform 120ms ease;
    &:active { transform: translateX(-50%) scale(0.97); }
  }
  &__fab-icon { width: 30rpx; height: 30rpx; }
  &__body { display: flex; flex-direction: column; gap: 8rpx; padding-top: 8rpx; }

  /* 页签：分段胶囊（Threads 口径），去掉活动态阴影 */
  &__tabs {
    display: flex; gap: 6rpx; padding: 6rpx;
    background: var(--feige-surface-muted); border-radius: var(--feige-radius-full);
    margin-bottom: 8rpx;
  }
  &__tab {
    flex: 1; text-align: center; padding: 16rpx 0; border-radius: var(--feige-radius-full);
    font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text-secondary);
    transition: color 120ms ease, background-color 120ms ease;
    &--active { background: var(--feige-surface); color: var(--feige-text); }
  }
  &__state-filters { width: 100%; margin: 8rpx 0 16rpx; white-space: nowrap; }
  &__state-filter-track { display: flex; gap: 10rpx; width: max-content; }
  &__state-filter {
    padding: 10rpx 20rpx; border-radius: var(--feige-radius-full);
    background: var(--feige-surface-muted); color: var(--feige-text-secondary);
    font-size: calc(23rpx * var(--feige-font-scale, 1));
    &--active { background: var(--feige-primary); color: var(--feige-primary-contrast); }
  }

  /* 订单卡：Threads 拍平——无描边无阴影，卡片间发丝线分隔 */
  &__card {
    background: var(--feige-surface);
    border-top: var(--feige-divider-width) solid var(--feige-divider-color);
    padding: 28rpx 0;
    display: flex; flex-direction: column; gap: 14rpx;
  }
  /* 闸门卡（骑手入驻）保留浅底通块以突出引导 */
  &__gate {
    background: var(--feige-surface-muted); border-radius: var(--feige-radius-md); padding: 28rpx;
  }
  &__section { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }

  /* 状态标签：胶囊 pill，语义色 */
  &__state {
    align-self: flex-start;
    padding: 6rpx 20rpx; border-radius: var(--feige-radius-full);
    font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 700;
    &--warn { color: var(--feige-warning); background: var(--feige-warning-bg); }
    &--active { color: var(--feige-info); background: var(--feige-info-bg); }
    &--done { color: var(--feige-success-text); background: var(--feige-success-bg); }
    &--idle { color: var(--feige-text-secondary); background: var(--feige-surface-muted); }
    &--danger { color: var(--feige-danger-text); background: var(--feige-danger-bg); }
  }
  &__countdown { font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-gold); font-variant-numeric: tabular-nums; }
  &__dispute-result {
    padding: 16rpx 20rpx; border-radius: var(--feige-radius-md);
    background: var(--feige-info-bg); color: var(--feige-info);
    font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 700; line-height: 1.5;
  }
  /* 节点时限（V185）：接单/取货/送达/售后四个截止是平台真会执行的闸，按警示语义上色。
     这条规则曾整体漏写，text 退回用户代理默认字号与纯黑——深色主题下黑字压在 #1c1c1c 卡片上（对比度 1.4:1）等于不可读。 */
  &__deadline {
    font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600;
    color: var(--feige-warning); line-height: 1.5; word-break: break-word;
  }
  /* 当前收货码：四位大字只读展示，发布者不必先换码 */
  &__code { font-size: calc(36rpx * var(--feige-font-scale, 1)); font-weight: 800; color: var(--feige-info); letter-spacing: 6rpx; font-variant-numeric: tabular-nums; }
  /* 订单事实行里会出现地址、物品描述、来源单号等长串，必须可折行（长 URL 无空格时否则被卡片右边缘硬切且不出省略号） */
  &__meta { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); line-height: 1.55; word-break: break-word; }
  /* 交接收件箱（旁路入口）：卡片内纵向排布，标题/单行说明/确认按钮各占一行 */
  &__handoff-inbox { display: flex; flex-direction: column; gap: 10rpx; }
  &__handoff-inbox-row { display: flex; flex-direction: column; gap: 8rpx; }
  &__rating-card {
    margin-top: 20rpx; padding: 26rpx 24rpx;
    border: var(--feige-card-border-width) solid var(--feige-card-border-color);
    border-radius: var(--feige-card-radius);
    background: var(--feige-card-bg);
    display: flex; flex-direction: column; gap: 10rpx;
  }
  &__rating-summary { display: flex; align-items: center; gap: 12rpx; }
  &__rating-avg { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__rating-side {
    padding-top: 12rpx;
    border-top: var(--feige-divider-width) solid var(--feige-divider-color);
    display: flex; flex-direction: column; gap: 6rpx;
  }
  &__contact { display: flex; align-items: center; gap: 12rpx; flex-wrap: wrap; }
  &__location { margin-top: 4rpx; }
  /* 操作区是 align-items:flex-end 的纵向 flex，输入框不定宽就会缩成内容宽（实测 207px），
     异议类别/描述的占位文字被裁在中间。这里显式撑满，和下方胶囊按钮对齐。 */
  &__input {
    width: 100%;
    height: 84rpx; padding: 0 28rpx;
    background: var(--feige-field-bg);
    border: 0; border-radius: var(--feige-radius-md);
    font-size: calc(28rpx * var(--feige-font-scale, 1)); box-sizing: border-box; color: var(--feige-text);
  }
  /* 操作区：按钮底部右对齐、胶囊形 */
  &__actions { display: flex; flex-direction: column; gap: 14rpx; align-items: flex-end; padding-top: 6rpx; }
  &__evidence { display: flex; flex-direction: column; gap: 8rpx; }
  &__evidence-group {
    display: flex; flex-direction: column; gap: 4rpx;
    padding-left: 18rpx; border-left: 4rpx solid var(--feige-border);
  }
  &__evidence-row { display: flex; gap: 12rpx; align-items: center; }
  &__evidence-thumb { width: 112rpx; height: 112rpx; border-radius: var(--feige-radius-md); flex-shrink: 0; }
  &__proofs { display: flex; flex-direction: column; gap: 8rpx; align-items: flex-end; }
  &__proof { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-primary); }
  /* 中转交接面板：账号输入框 + 发起按钮纵向排布（原先无规则，输入框会贴着按钮挤成一行） */
  &__handoff { display: flex; flex-direction: column; gap: 12rpx; width: 100%; }
  &__option-btn {
    align-self: flex-end;
    height: 72rpx; line-height: 72rpx; padding: 0 36rpx;
    background: var(--feige-surface-muted); color: var(--feige-text-secondary);
    border: 0; border-radius: var(--feige-radius-full); font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600;
    transition: transform 120ms ease;
    &::after { border: 0; }
    &:active { transform: scale(0.97); }
    &[disabled] { opacity: 0.45; }
    &--inline { height: 56rpx; line-height: 56rpx; padding: 0 26rpx; font-size: calc(24rpx * var(--feige-font-scale, 1)); }
  }
  /* 主行动：CTA 蓝胶囊，右对齐 */
  &__primary {
    align-self: flex-end;
    min-width: 220rpx; height: 80rpx; line-height: 80rpx; padding: 0 44rpx;
    background: var(--feige-cta); color: var(--feige-on-cta);
    border: 0; border-radius: var(--feige-radius-full); font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700;
    transition: transform 120ms ease;
    &::after { border: 0; }
    &:active { transform: scale(0.97); }
    &[disabled] { background: var(--feige-surface-muted); color: var(--feige-text-tertiary); transform: none; }
  }
  &__ghost {
    align-self: flex-end;
    min-width: 220rpx; height: 80rpx; line-height: 80rpx; padding: 0 44rpx;
    background: var(--feige-danger-bg); color: var(--feige-danger-text);
    border: 0; border-radius: var(--feige-radius-full); font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 600;
    transition: transform 120ms ease;
    &::after { border: 0; }
    &:active { transform: scale(0.97); }
    &[disabled] { opacity: 0.45; }
  }
  /* 空态：图标+标题居中 */
  &__empty {
    display: flex; flex-direction: column; align-items: center; gap: 8rpx;
    padding: 96rpx 0;
  }
  &__empty-glyph { width: 64rpx; height: 64rpx; }
  &__more { padding: 26rpx 0; text-align: center; color: var(--feige-text-tertiary); font-size: calc(24rpx * var(--feige-font-scale, 1));
    &--error { color: var(--feige-danger-text); }
  }
  &__error { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-danger-text); }
  &__ok { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-success-text); }
  &__retry { margin: 8rpx auto 0; width: 240rpx; }

  /* 双向评价（P0-1）：星级与词表标签的轻量点选样式 */
  &__rating-row { display: flex; flex-wrap: wrap; gap: 10rpx; margin: 6rpx 0; }
  &__rating-star {
    font-size: 40rpx; line-height: 1.2; color: var(--feige-border); cursor: pointer; /* a11y:fixed: 评分星星图标固定 */
    &--on { color: var(--feige-gold); }
  }
  &__rating-tag {
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    padding: 4rpx 16rpx; border-radius: var(--feige-radius-full);
    border: 1rpx solid var(--feige-border); color: var(--feige-text-secondary);
    &--on { border-color: var(--feige-primary); color: var(--feige-primary); }
  }
  /* 好评/差评评价骑手弹窗：底部抽屉 */
  &__sheet-mask {
    position: fixed; top: 0; right: 0; bottom: 0; left: 0; background: rgba(0,0,0,0.45); z-index: var(--feige-z-sheet-mask);
    display: flex; align-items: flex-end;
  }
  &__sheet {
    /* width:100% + 左右 28rpx 内边距，缺 border-box 会横向溢出 56rpx（右侧评价按钮被切） */
    width: 100%; box-sizing: border-box; background: var(--feige-surface);
    border-radius: var(--feige-radius-lg) var(--feige-radius-lg) 0 0; padding: 32rpx 28rpx calc(40rpx + env(safe-area-inset-bottom));
    display: flex; flex-direction: column; gap: 18rpx;
  }
  &__sheet-title { font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); text-align: center; }
  &__review-row { display: flex; gap: 18rpx; }
  &__review-btn {
    flex: 1; height: 88rpx; line-height: 88rpx; border-radius: var(--feige-radius-sm);
    border: 2rpx solid var(--feige-border); background: transparent;
    color: var(--feige-text); font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700;
    &::after { border: 0; }
    &--on { border-color: var(--feige-success-text); background: var(--feige-success-bg); color: var(--feige-success-text); }
    &--bad {
      border-color: var(--feige-danger-text);
      color: var(--feige-danger-text);
      &--on { border-color: var(--feige-danger-text); background: var(--feige-danger-bg); color: var(--feige-danger-text); }
    }
  }
}
</style>
