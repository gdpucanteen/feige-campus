<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <!-- ══════════════════════════════════════════════════════════════════
       页面三层结构（壳低代码 + 芯硬编码）：
         ① 顶部壳 —— 可配区：顶栏 + 分类 tab + 筛选栏（搜索/品类/成色/价格），当前硬编码默认布局，
                      提取为独立区块，后续由低代码 PageHeader/QuickEntryGrid 配置渲染替换
         ② 业务芯 —— 硬编码：商品瀑布流 / 我的在售 / 买卖订单 / 商品详情下单，不动
         ③ 底部壳 —— 可配区：推荐运营位插槽，后续由低代码 OperationSlot 渲染
       暗色模式一律走 --feige-* CSS 变量。
       ══════════════════════════════════════════════════════════════════ -->
  <!-- 整页低代码宿主：secondhand-order-lowcode 已发布 → 渲染整页；未发布/失败 → 原生兜底 -->
  <LowcodeShell page-key="secondhand-order-lowcode">
  <view class="v2-sh-order" :class="{ 'v2-sh-order--h5': isH5 }">
    <!-- ── ① 顶部壳（可配区）开始：Threads 顶栏三段式：返回 | 居中标题 | 占位。
         当前硬编码默认布局；壳区提取为独立 template 区块，后续整区替换为低代码 PageHeader 配置渲染。 -->
    <LowcodeShell page-key="secondhand-order-shell" />
    <FeigeTopbar :title="topbarTitle" sticky fallback="/v2/pages/feed/index" />

    <feige-error-phase v-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="load" />

    <FeigeEmpty
      v-else-if="state === 'empty'"
      icon="feige-i-tag-indigo"
      :title="t('mini.secondhandOrder.empty')"
    />

    <!-- 列表浏览：发现（本校在售）/ 我买的 / 我卖的 -->
    <view v-else-if="view === 'tabs'" class="v2-sh-order__body">
      <!-- ① 顶部壳续：分类 tab（发现/我买的/我卖的/我的在售）——可配区，后续随壳区整体低代码化 -->
      <view class="v2-sh-order__tabs">
        <text
          v-for="tab in TABS"
          :key="tab.key"
          class="v2-sh-order__tab"
          :class="{ 'v2-sh-order__tab--active': activeTab === tab.key }"
          @tap="switchTab(tab.key)"
        >{{ tab.label }}</text>
      </view>

      <!-- 发现：校内在售商品列表，关键词和搜索词表由服务端处理。 -->
      <template v-if="activeTab === 'DISCOVER'">
        <MarketCampaignBanner v-if="!keyword.trim()" />
        <view class="v2-sh-order__search">
          <view class="v2-sh-order__field">
            <view class="feige-i feige-i-search-gray v2-sh-order__search-glyph" />
            <input v-model="keyword" placeholder-class="feige-ph"
              cursor-spacing="20"
              class="v2-sh-order__search-input"
              :placeholder="t('mini.secondhandOrder.searchPlaceholder')"
              confirm-type="search"
              @confirm="searchListings"
            />
            <text v-if="keyword" class="v2-sh-order__search-clear" @tap="clearKeyword">×</text>
          </view>
          <button class="v2-sh-order__search-btn" @tap="searchListings">{{ t('mini.common.searchAction') }}</button>
        </view>
        <!-- 快捷搜索与手动输入使用同一个商品搜索入口。 -->
        <scroll-view class="v2-sh-order__quick" scroll-x :show-scrollbar="false">
          <view class="v2-sh-order__quick-track">
            <text
              v-for="word in QUICK_KEYWORDS"
              :key="word"
              class="v2-sh-order__quick-chip"
              :class="{ 'v2-sh-order__quick-chip--active': keyword === word }"
              @tap="quickSearch(word)"
            >{{ word }}</text>
          </view>
        </scroll-view>
        <!-- 筛选：分类/成色 chips（点选即查，服务端过滤） + 价格区间（闭区间，min>max 客户端拦截） -->
        <scroll-view class="v2-sh-order__quick" scroll-x :show-scrollbar="false">
          <view class="v2-sh-order__quick-track">
            <text
              class="v2-sh-order__quick-chip"
              :class="{ 'v2-sh-order__quick-chip--active': filterCategory === '' }"
              @tap="setCategoryFilter('')"
            >{{ t('mini.secondhandOrder.allCategories') }}</text>
            <text
              v-for="preset in FILTER_CATEGORIES"
              :key="preset"
              class="v2-sh-order__quick-chip"
              :class="{ 'v2-sh-order__quick-chip--active': filterCategory === preset }"
              @tap="setCategoryFilter(preset)"
            >{{ preset }}</text>
          </view>
        </scroll-view>
        <scroll-view v-if="campusOptions.length" class="v2-sh-order__quick" scroll-x :show-scrollbar="false">
          <view class="v2-sh-order__quick-track">
            <text class="v2-sh-order__quick-chip" data-test="market-campus-all"
              :class="{ 'v2-sh-order__quick-chip--active': !filterCampus }" @tap="setCampusFilter('')">
              {{ t('mini.secondhandOrder.allCampuses') }}
            </text>
            <text v-for="campus in campusOptions" :key="campus.id" class="v2-sh-order__quick-chip"
              :data-test="'market-campus-' + campus.id"
              :class="{ 'v2-sh-order__quick-chip--active': filterCampus === campus.id }" @tap="setCampusFilter(campus.id)">
              {{ campus.name }}
            </text>
          </view>
        </scroll-view>
        <scroll-view class="v2-sh-order__quick" scroll-x :show-scrollbar="false">
          <view class="v2-sh-order__quick-track">
            <text
              class="v2-sh-order__quick-chip"
              :class="{ 'v2-sh-order__quick-chip--active': filterCondition === '' }"
              @tap="setConditionFilter('')"
            >{{ t('mini.secondhandOrder.allConditions') }}</text>
            <text
              v-for="option in CONDITION_FILTERS"
              :key="option.value"
              class="v2-sh-order__quick-chip"
              :class="{ 'v2-sh-order__quick-chip--active': filterCondition === option.value }"
              @tap="setConditionFilter(option.value)"
            >{{ option.label }}</text>
          </view>
        </scroll-view>
        <view class="v2-sh-order__price-filter">
          <input v-model="filterMinPrice" placeholder-class="feige-ph" cursor-spacing="20" class="v2-sh-order__price-input" type="digit" :placeholder="t('mini.secondhandOrder.minPrice')" />
          <text class="v2-sh-order__price-sep">-</text>
          <input v-model="filterMaxPrice" placeholder-class="feige-ph" cursor-spacing="20" class="v2-sh-order__price-input" type="digit" :placeholder="t('mini.secondhandOrder.maxPrice')" />
          <button class="v2-sh-order__price-apply" @tap="applyPriceFilter">{{ t('mini.secondhandOrder.apply') }}</button>
        </view>
        <!-- P1 排序切换：最新 / 价格升 / 价格降 / 好评优先，点选即带 sort 重查 -->
        <scroll-view class="v2-sh-order__quick" scroll-x :show-scrollbar="false">
          <view class="v2-sh-order__quick-track">
            <text
              v-for="option in SORT_OPTIONS"
              :key="option.value"
              class="v2-sh-order__quick-chip"
              :class="{ 'v2-sh-order__quick-chip--active': sortMode === option.value }"
              @tap="setSortMode(option.value)"
            >{{ option.label }}</text>
          </view>
        </scroll-view>
        <!-- /① 顶部壳（顶栏 + 分类 tab + 搜索/品类/成色/价格筛选栏 结束） -->
        <!-- ── ② 业务芯（硬编码，不动）：商品瀑布流 / 我的在售 / 买卖订单 / 详情下单 ── -->
        <!-- 首屏骨架：闲鱼式占位卡，弱网下先给版式再给数据 -->
        <view v-if="state === 'loading'" class="v2-sh-order__waterfall">
          <view class="v2-sh-order__col">
            <view v-for="n in 3" :key="`l-${n}`" class="v2-sh-order__skeleton">
              <view class="v2-sh-order__skeleton-cover" />
              <view class="v2-sh-order__skeleton-body">
                <view class="v2-sh-order__skeleton-line" />
                <view class="v2-sh-order__skeleton-line v2-sh-order__skeleton-line--short" />
                <view class="v2-sh-order__skeleton-line v2-sh-order__skeleton-line--price" />
              </view>
            </view>
          </view>
          <view class="v2-sh-order__col">
            <view v-for="n in 3" :key="`r-${n}`" class="v2-sh-order__skeleton">
              <view class="v2-sh-order__skeleton-cover" />
              <view class="v2-sh-order__skeleton-body">
                <view class="v2-sh-order__skeleton-line" />
                <view class="v2-sh-order__skeleton-line v2-sh-order__skeleton-line--short" />
                <view class="v2-sh-order__skeleton-line v2-sh-order__skeleton-line--price" />
              </view>
            </view>
          </view>
        </view>
        <template v-else>
          <view v-if="listings.length === 0" class="v2-sh-order__empty-state">
            <text class="v2-sh-order__empty-state-title">{{ keyword ? t('mini.tpl.no-matching-listings') : t('mini.tpl.no-listings-on-sale-at-this-campus-yet') }}</text>
            <text class="v2-sh-order__empty-state-hint">{{ keyword ? t('mini.tpl.try-another-keyword-or-post-your-own-item') : t('mini.tpl.tap-post-listing-below-to-sell-your-first-item') }}</text>
          </view>
          <view v-else class="v2-sh-order__waterfall">
            <view class="v2-sh-order__col">
              <view
                v-for="item in listingColumns.left"
                :key="item.id"
                class="v2-sh-order__goods"
                @tap="openListing(item)"
              >
                <view class="v2-sh-order__goods-media">
                  <FeigeImage class="v2-sh-order__goods-cover" :src="coverUrlOf(item)" mode="aspectFill" />
                  <view v-if="imageCountOf(item) > 1" class="v2-sh-order__goods-count">{{ imageCountOf(item) }}{{ t('mini.tpl.images-2') }}</view>
                </view>
                <view class="v2-sh-order__goods-body">
                  <text class="v2-sh-order__goods-title">{{ item.title }}</text>
                  <view class="v2-sh-order__goods-tags">
                    <text v-if="item.homePlacement === 'FEATURED'" class="feige-tag feige-tag--soft" data-test="home-featured-label">{{ t('mini.secondhandV2.homeFeatured') }}</text>
                    <text v-else-if="item.homePlacement === 'FILL'" class="feige-tag feige-tag--soft">{{ t('mini.secondhandV2.homeRecommended') }}</text>
                    <text class="feige-tag">{{ CONDITION_LABELS[item.conditionLevel ?? ''] ?? t('mini.common.unknownCondition') }}</text>
                    <text v-if="item.category" class="feige-tag">{{ item.category }}</text>
                    <text v-if="tradeModeTagOf(item)" class="feige-tag feige-tag--soft">{{ tradeModeTagOf(item) }}</text>
                    <text v-if="handoffTagOf(item)" class="feige-tag feige-tag--soft">{{ handoffTagOf(item) }}</text>
                    <text v-if="wantCountTextOfListing(item)" class="v2-sh-order__goods-want">{{ wantCountTextOfListing(item) }}</text>
                  </view>
                  <view class="v2-sh-order__goods-price-row">
                    <text class="v2-sh-order__goods-price" :class="{ 'feige-price': item.priceAmountMinor !== 0 }">{{ listingPriceLabelOf(item) }}</text>
                    <text v-if="item.priceAmountMinor !== 0 && originalPriceYuanOf(item)" class="v2-sh-order__goods-price-origin">¥{{ originalPriceYuanOf(item) }}</text>
                    <text v-if="item.priceAmountMinor !== 0 && discountPercentOf(item)" class="v2-sh-order__goods-discount">{{ t('mini.secondhandV2.offBadge', { percent: discountPercentOf(item) }) }}</text>
                  </view>
                  <view class="v2-sh-order__goods-seller">
                    <view class="feige-avatar feige-avatar--sm">{{ (item.seller?.handle ?? t('mini.tpl.avatar-fallback-seller')).slice(0, 1).toUpperCase() }}</view>
                    <text class="v2-sh-order__goods-seller-name">{{ item.seller?.handle ?? t('mini.common.unknown') }}</text>
                  </view>
                </view>
              </view>
            </view>
            <view class="v2-sh-order__col">
              <view
                v-for="item in listingColumns.right"
                :key="item.id"
                class="v2-sh-order__goods"
                @tap="openListing(item)"
              >
                <view class="v2-sh-order__goods-media">
                  <FeigeImage class="v2-sh-order__goods-cover" :src="coverUrlOf(item)" mode="aspectFill" />
                  <view v-if="imageCountOf(item) > 1" class="v2-sh-order__goods-count">{{ imageCountOf(item) }}{{ t('mini.tpl.images-2') }}</view>
                </view>
                <view class="v2-sh-order__goods-body">
                  <text class="v2-sh-order__goods-title">{{ item.title }}</text>
                  <view class="v2-sh-order__goods-tags">
                    <text v-if="item.homePlacement === 'FEATURED'" class="feige-tag feige-tag--soft" data-test="home-featured-label">{{ t('mini.secondhandV2.homeFeatured') }}</text>
                    <text v-else-if="item.homePlacement === 'FILL'" class="feige-tag feige-tag--soft">{{ t('mini.secondhandV2.homeRecommended') }}</text>
                    <text class="feige-tag">{{ CONDITION_LABELS[item.conditionLevel ?? ''] ?? t('mini.common.unknownCondition') }}</text>
                    <text v-if="item.category" class="feige-tag">{{ item.category }}</text>
                    <text v-if="tradeModeTagOf(item)" class="feige-tag feige-tag--soft">{{ tradeModeTagOf(item) }}</text>
                    <text v-if="handoffTagOf(item)" class="feige-tag feige-tag--soft">{{ handoffTagOf(item) }}</text>
                    <text v-if="wantCountTextOfListing(item)" class="v2-sh-order__goods-want">{{ wantCountTextOfListing(item) }}</text>
                  </view>
                  <view class="v2-sh-order__goods-price-row">
                    <text class="v2-sh-order__goods-price" :class="{ 'feige-price': item.priceAmountMinor !== 0 }">{{ listingPriceLabelOf(item) }}</text>
                    <text v-if="item.priceAmountMinor !== 0 && originalPriceYuanOf(item)" class="v2-sh-order__goods-price-origin">¥{{ originalPriceYuanOf(item) }}</text>
                    <text v-if="item.priceAmountMinor !== 0 && discountPercentOf(item)" class="v2-sh-order__goods-discount">{{ t('mini.secondhandV2.offBadge', { percent: discountPercentOf(item) }) }}</text>
                  </view>
                  <view class="v2-sh-order__goods-seller">
                    <view class="feige-avatar feige-avatar--sm">{{ (item.seller?.handle ?? t('mini.tpl.avatar-fallback-seller')).slice(0, 1).toUpperCase() }}</view>
                    <text class="v2-sh-order__goods-seller-name">{{ item.seller?.handle ?? t('mini.common.unknown') }}</text>
                  </view>
                </view>
              </view>
            </view>
          </view>
          <!-- 翻页失败要先于t('mini.common.loadMore')渲染：能触发翻页的前提是 listingsMore 为真，
               失败后它仍是真 ⇒ 把错误分支放在 v-else 上等于永远不显示，用户只看到按钮还在 -->
          <view v-if="listingsError" class="v2-sh-order__more v2-sh-order__more--error" @tap="loadMoreListings">{{ listingsError }} {{ t('mini.tpl.tap-to-retry') }}</view>
          <view v-else-if="listingsMore" class="v2-sh-order__more" @tap="loadMoreListings">
            {{ listingsLoadingMore ? t('mini.common.loadingMore') : t('mini.common.loadMore') }}
          </view>
        </template>
      </template>

      <!-- 我的在售：卖家自助管理（P2-4 拆分在售/已下架子 tab；下架终态不可复活，重复下架服务端 409） -->
      <template v-else-if="activeTab === 'MINE'">
        <scroll-view class="v2-sh-order__quick" scroll-x :show-scrollbar="false">
          <view class="v2-sh-order__quick-track">
            <text
              class="v2-sh-order__quick-chip"
              :class="{ 'v2-sh-order__quick-chip--active': mineFilter === 'ON_SALE' }"
              @tap="setMineFilter('ON_SALE')"
            >{{ t('mini.secondhandV2.onSaleTab') }}</text>
            <text
              class="v2-sh-order__quick-chip"
              :class="{ 'v2-sh-order__quick-chip--active': mineFilter === 'REMOVED' }"
              @tap="setMineFilter('REMOVED')"
            >{{ t('mini.secondhandV2.offSaleTab') }}</text>
            <text
              class="v2-sh-order__quick-chip"
              :class="{ 'v2-sh-order__quick-chip--active': mineFilter === 'OFFLINE_SOLD' }"
              @tap="setMineFilter('OFFLINE_SOLD')"
            >{{ t('mini.secondhandOrder.soldOffline') }}</text>
          </view>
        </scroll-view>
        <feige-loading v-if="state === 'loading'" />
        <template v-else>
          <view v-if="visibleMineListings.length === 0" class="v2-sh-order__empty">
            {{ mineEmptyText }}
          </view>
          <view v-for="item in visibleMineListings" :key="item.id" class="v2-sh-order__card v2-sh-order__mine-item">
            <view class="v2-sh-order__row v2-sh-order__row--split">
              <text class="v2-sh-order__title">{{ item.title }}</text>
              <text class="v2-sh-order__state-chip" :class="{ 'v2-sh-order__state-chip--on': item.state === 'ON_SALE' }">{{ listingStatusText(item) }}</text>
            </view>
            <text class="v2-sh-order__price">{{ priceText(item.priceAmountMinor) }}</text>
            <text class="v2-sh-order__meta">{{ t('mini.tpl.condition') }} {{ CONDITION_LABELS[item.conditionLevel ?? ''] ?? '-' }} {{ t('mini.tpl.published-at', { p1: formatDateTime(item.createdAt) }) }}</text>
            <text v-if="item.state === 'ON_SALE' && item.lastConfirmedOnSaleAt" class="v2-sh-order__meta">
              {{ t('mini.secondhandOrder.saleConfirmedAt', { at: formatDateTime(item.lastConfirmedOnSaleAt) }) }}
            </text>
            <text v-if="item.soldOfflineAt" class="v2-sh-order__meta">{{ formatDateTime(item.soldOfflineAt) }}</text>
            <view v-if="item.state === 'ON_SALE' || item.state === 'LOCKED'" class="v2-sh-order__row">
              <button
                v-if="item.state === 'ON_SALE' && !item.anonymous && item.stockRemaining !== 0"
                class="v2-sh-order__ghost v2-sh-order__confirm-on-sale"
                :disabled="pendingListingId !== ''"
                @tap="handleConfirmOnSale(item)"
              >{{ t('mini.secondhandOrder.confirmOnSale') }}</button>
              <button
                v-if="item.state === 'ON_SALE' && !item.anonymous && item.stockRemaining && item.version"
                class="v2-sh-order__ghost v2-sh-order__sold-offline"
                :disabled="pendingListingId !== ''"
                @tap="handleMarkSoldOffline(item)"
              >{{ t('mini.secondhandOrder.markSoldOffline') }}</button>
              <button
                v-if="item.state === 'ON_SALE' && !item.anonymous"
                class="v2-sh-order__ghost v2-sh-order__ghost--dm v2-sh-order__listing-edit"
                @tap="editListing(item)"
              >{{ t('mini.tpl.edit-lower-price') }}</button>
              <button
                class="v2-sh-order__ghost"
                :disabled="pendingListingId !== ''"
                @tap="handleDelist(item)"
              >{{ pendingListingId === item.id ? t('mini.common.processing') : t('mini.tpl.unlist') }}</button>
            </view>
            <!-- P2-4 已下架：重新上架（复活为 ON_SALE）/ 删除（软删，不可恢复，二次确认） -->
            <view v-if="item.state === 'REMOVED' && !item.takedownAt" class="v2-sh-order__row">
              <button
                class="v2-sh-order__ghost v2-sh-order__ghost--dm"
                :disabled="pendingListingId !== ''"
                @tap="handleRelist(item)"
              >{{ pendingListingId === item.id ? t('mini.common.processing') : item.anonymous ? t('mini.secondhandV2.relistWithIdentity') : t('mini.secondhandV2.relist') }}</button>
              <button
                v-if="!item.saleExpiredAt"
                class="v2-sh-order__ghost v2-sh-order__ghost--danger"
                :disabled="pendingListingId !== ''"
                @tap="handleDeleteListing(item)"
              >{{ t('mini.common.delete') }}</button>
            </view>
            <text v-if="listingFeedbackId === item.id" :class="listingFeedbackOk ? 'v2-sh-order__ok' : 'v2-sh-order__error'">{{ listingFeedback }}</text>
          </view>
          <view v-if="mineError" class="v2-sh-order__more v2-sh-order__more--error" @tap="loadMoreMine">{{ mineError }} {{ t('mini.tpl.tap-to-retry') }}</view>
          <view v-else-if="mineMore" class="v2-sh-order__more" @tap="loadMoreMine">
            {{ mineLoadingMore ? t('mini.common.loadingMore') : t('mini.common.loadMore') }}
          </view>
        </template>
      </template>

      <!-- 我买的 / 我卖的：订单卡片按状态渲染动作 -->
      <template v-else>
        <feige-loading v-if="state === 'loading'" />
        <template v-else>
          <!-- 状态筛选 Tab（对标闲鱼）：全部/待付款/待发货/待收货/已完成/退款中，服务端多轴谓词过滤 -->
          <scroll-view class="v2-sh-order__quick" scroll-x :show-scrollbar="false">
            <view class="v2-sh-order__quick-track">
              <text
                v-for="tab in ORDER_STATE_TABS"
                :key="tab.label"
                class="v2-sh-order__quick-chip"
                :class="{ 'v2-sh-order__quick-chip--active': orderStateFilter === tab.value }"
                @tap="setOrderStateFilter(tab.value)"
              >{{ tab.label }}</text>
            </view>
          </scroll-view>
          <view v-if="visibleOrders.length === 0" class="v2-sh-order__empty-state">
            <text class="v2-sh-order__empty-state-title">{{ orderStateFilter ? t('mini.tpl.no-orders-in-this-status') : (activeTab === 'BUYER' ? t('mini.tpl.no-purchase-orders-yet') : t('mini.tpl.no-sales-orders-yet')) }}</text>
            <text v-if="activeTab === 'BUYER' && !orderStateFilter" class="v2-sh-order__empty-state-hint">{{ t('mini.tpl.browse-discover-and-find-something-you-like') }}</text>
          </view>
        <view v-for="order in visibleOrders" :key="order.id" class="v2-sh-order__card v2-sh-order__order-card">
          <view class="v2-sh-order__order-head">
            <view class="feige-avatar feige-avatar--sm">{{ counterpartyHandle(order).slice(0, 1).toUpperCase() }}</view>
            <text class="v2-sh-order__order-peer">{{ counterpartyHandle(order) }}</text>
            <text class="v2-sh-order__order-state" :class="'v2-sh-order__order-state--' + orderStateToneOf(order.state)">{{ orderStateTextOf(order) }}</text>
          </view>
          <!-- 商品行：封面 + 标题快照 + 价格；点按进订单详情（动作按钮在卡底，不冒泡） -->
          <view class="v2-sh-order__order-goods" @tap="openOrderDetail(order)">
            <FeigeImage class="v2-sh-order__order-thumb" :src="orderCoverUrlOf(order)" mode="aspectFill" />
            <view class="v2-sh-order__order-goods-main">
              <text class="v2-sh-order__order-title">{{ order.listingTitle || t('mini.tpl.item-info') }}</text>
              <text v-if="order.trackingNo" class="v2-sh-order__order-tracking">{{ t('mini.tpl.tracking-no') }} {{ order.trackingNo }}</text>
              <text v-if="order.freeGift" class="v2-sh-order__order-price">{{ t('mini.secondhandV2.freeGift') }}</text>
              <text v-else-if="isZeroPaySubsidizedOrder(order)" class="v2-sh-order__order-price feige-price">¥{{ priceYuanMinorOf(order.feeBreakdown?.itemAmountMinor ?? order.amountMinor) }}</text>
              <text v-else class="v2-sh-order__order-price feige-price">¥{{ priceYuanMinorOf(order.amountMinor) }}</text>
            </view>
          </view>
          <view class="v2-sh-order__order-foot">
            <text class="v2-sh-order__order-time">{{ formatDateTime(order.createdAt) }}</text>
            <text v-if="order.escrowReleased" class="v2-sh-order__order-escrow">{{ t('mini.tpl.escrow-released') }}</text>
          </view>
          <!-- 再次购买（闲鱼式终态动作）：拉原商品，在售即进下单视图；非在售如实提示 -->
          <view v-if="activeTab === 'BUYER' && (order.state === 'COMPLETED' || order.state === 'CLOSED' || order.state === 'REFUNDED')" class="v2-sh-order__order-quick">
            <text class="v2-sh-order__order-quick-buy" @tap.stop="openOrderListing(order)">{{ t('mini.tpl.buy-again') }}</text>
          </view>

          <!-- 最近一次支付意图（按订单归属展示；契约视图 = PaymentOrder，状态以服务端为准） -->
          <template v-if="paymentOrder && paymentOrder.bizId === order.id && !order.freeGift && !isZeroPaySubsidizedOrder(order)">
            <text class="v2-sh-order__meta">
              {{ t('mini.tpl.payment-intent') }}{{ PAY_STATUS_LABELS[paymentOrder.status] ?? paymentOrder.status }} · {{ t('mini.tpl.channel-label') }} {{ PAY_CHANNEL_LABELS[paymentOrder.channel] ?? paymentOrder.channel }} · {{ priceText(paymentOrder.amountMinor) }}
            </text>
            <text v-if="paymentOrder.expiresAt" class="v2-sh-order__meta">{{ t('mini.tpl.pay-before') }}{{ formatDateTime(paymentOrder.expiresAt) }}</text>
          </template>

          <!-- 买家：待支付 → 去支付 / 取消订单（取消即关闭并立即释放库存，服务端 409 = 已支付走退款） -->
          <view v-if="activeTab === 'BUYER' && order.state === 'AWAITING_PAYMENT' && !order.freeGift && !isZeroPaySubsidizedOrder(order)" class="v2-sh-order__actions">
            <text v-if="paymentDeadlineTextOf(order.paymentDeadlineAt, t, formatDateTime)" class="v2-sh-order__hint">{{ paymentDeadlineTextOf(order.paymentDeadlineAt, t, formatDateTime) }}</text>
            <button
              class="v2-sh-order__primary"
              :disabled="pendingOrderId !== ''"
              @tap="handlePay(order)"
            >{{ pendingOrderId === order.id ? t('mini.tpl.starting-payment') : t('mini.tpl.pay') }}</button>
            <button
              class="v2-sh-order__ghost v2-sh-order__ghost--dm"
              :disabled="pendingOrderId !== ''"
              @tap="handleCancel(order)"
            >{{ pendingOrderId === order.id ? t('mini.common.processing') : t('mini.common.cancelOrder') }}</button>
          </view>
          <view v-if="activeTab === 'BUYER' && order.state === 'AWAITING_PAYMENT' && isZeroPaySubsidizedOrder(order)" class="v2-sh-order__actions">
            <text class="v2-sh-order__hint">{{ t('mini.tpl.awaiting-shipment') }}</text>
            <button class="v2-sh-order__ghost v2-sh-order__ghost--dm" :disabled="pendingOrderId !== ''" @tap="handleCancel(order)">
              {{ pendingOrderId === order.id ? t('mini.common.processing') : t('mini.common.cancelOrder') }}
            </button>
          </view>
          <view v-if="activeTab === 'BUYER' && order.state === 'AWAITING_PAYMENT' && order.freeGift" class="v2-sh-order__actions">
            <text v-if="giftClaimDeadlineTextOf(order)" class="v2-sh-order__hint v2-sh-order__hint--warn">{{ giftClaimDeadlineTextOf(order) }}</text>
            <button class="v2-sh-order__ghost" :disabled="pendingOrderId !== ''" @tap="handleCancel(order)">
              {{ pendingOrderId === order.id ? t('mini.common.processing') : t('mini.secondhandV2.giftCancelClaim') }}
            </button>
          </view>

          <!-- 买家：已发货 → 确认收货 -->
          <button
            v-if="activeTab === 'BUYER' && order.state === 'SHIPPED'"
            class="v2-sh-order__primary"
            :disabled="pendingOrderId !== ''"
            @tap="handleConfirm(order)"
          >{{ pendingOrderId === order.id ? t('mini.common.processing') : t('mini.tpl.confirm-receipt') }}</button>

          <!-- 买家：已支付未发货 → 申请退款（理由 + 补充说明；已发货订单服务端只认仲裁，不提供必败按钮） -->
          <view v-if="activeTab === 'BUYER' && canRequestRefund(order)" class="v2-sh-order__actions">
            <view class="v2-sh-order__row">
              <text
                v-for="reason in REFUND_REASONS"
                :key="reason.value"
                class="v2-sh-order__option"
                :class="{ 'v2-sh-order__option--active': refundFormOf(order.id).reason === reason.value }"
                @tap="refundFormOf(order.id).reason = reason.value"
              >{{ reason.label }}</text>
            </view>
            <input v-model="refundFormOf(order.id).detail" placeholder-class="feige-ph" cursor-spacing="20" class="v2-sh-order__input" maxlength="200" :placeholder="t('mini.tpl.additional-notes-optional')" />
            <button
              class="v2-sh-order__ghost"
              :disabled="pendingOrderId !== ''"
              @tap="handleRefund(order)"
            >{{ pendingOrderId === order.id ? t('mini.common.processing') : `${t('mini.tpl.request-refund')}${priceText(order.amountMinor)}）` }}</button>
          </view>

          <view v-if="activeTab === 'BUYER' && order.state === 'REFUND_REQUESTED'" class="v2-sh-order__actions">
            <text class="v2-sh-order__hint">{{ t('mini.tpl.refund-waiting-seller-decision') }}</text>
            <button
              class="v2-sh-order__ghost"
              :disabled="pendingOrderId !== ''"
              @tap="handleWithdrawRefund(order)"
            >{{ pendingOrderId === order.id ? t('mini.common.processing') : t('mini.tpl.withdraw-refund-request') }}</button>
          </view>

          <!-- 卖家：买家已申请退款 → 同意/拒绝（此前只在详情有，列表层到点自动按主张额通过，
               卖家在列表里既看不到提醒也没有处理入口；与详情同构：截止提示 + 同意 + 理由必填的拒绝） -->
          <view v-if="activeTab === 'SELLER' && order.state === 'REFUND_REQUESTED'" class="v2-sh-order__actions">
            <text class="v2-sh-order__hint">{{ t('mini.secondhandOrder.sellerRefundHint') }}</text>
            <text v-if="sellerRefundDeadlineHintOf(order)" class="v2-sh-order__hint">{{ sellerRefundDeadlineHintOf(order) }}</text>
            <button
              class="v2-sh-order__primary"
              :disabled="pendingOrderId !== ''"
              @tap="handleApproveRefund(order)"
            >{{ pendingOrderId === order.id ? t('mini.common.processing') : t('mini.enums.data.approve-refund') }}</button>
            <input v-model="rejectFormOf(order.id).reason" placeholder-class="feige-ph"
              cursor-spacing="20"
              class="v2-sh-order__input"
              maxlength="512"
              :placeholder="t('mini.tpl.refund-reject-reason-required')"
            />
            <button
              class="v2-sh-order__ghost"
              :disabled="pendingOrderId !== ''"
              @tap="handleRejectRefund(order)"
            >{{ pendingOrderId === order.id ? t('mini.common.processing') : t('mini.tpl.reject-refund') }}</button>
          </view>

          <!-- 卖家：已支付待发货 → 发货（EXPRESS 必填运单号） -->
          <view v-if="activeTab === 'SELLER' && (order.state === 'PAID' || (order.state === 'AWAITING_PAYMENT' && (order.freeGift || isZeroPaySubsidizedOrder(order))))" class="v2-sh-order__actions">
            <text v-if="order.freeGift" class="v2-sh-order__hint">{{ t('mini.secondhandV2.giftWaitingSeller') }}</text>
            <text v-if="shipmentDeadlineTextOf(order.shipmentDeadlineAt, t, formatDateTime)" class="v2-sh-order__hint">{{ shipmentDeadlineTextOf(order.shipmentDeadlineAt, t, formatDateTime) }}</text>
            <view class="v2-sh-order__row">
              <text
                v-for="mode in deliveryModesFor(order)"
                :key="mode.value"
                class="v2-sh-order__option"
                :class="{ 'v2-sh-order__option--active': shipFormOf(order.id).mode === mode.value }"
                @tap="shipFormOf(order.id).mode = mode.value"
              >{{ mode.label }}</text>
            </view>
            <input v-if="shipFormOf(order.id).mode === 'EXPRESS'" v-model="shipFormOf(order.id).trackingNo"
              placeholder-class="feige-ph"
              cursor-spacing="20"
              class="v2-sh-order__input"
              :placeholder="t('mini.tpl.tracking-number-required-for-delivery')"
            />
            <text v-if="shipFormOf(order.id).mode !== 'EXPRESS' && order.pickupAddress" class="v2-sh-order__pickup-hint">{{ t('mini.tpl.buyer-pickup') }}{{ order.pickupAddress }}</text>
            <input v-model="shipFormOf(order.id).note" placeholder-class="feige-ph" cursor-spacing="20" class="v2-sh-order__input" maxlength="120" :placeholder="t('mini.tpl.shipping-note-optional')" />
            <button class="v2-sh-order__primary" :disabled="pendingOrderId !== ''" @tap="handleShip(order)">
              {{ pendingOrderId === order.id ? t('mini.common.processing') : t('mini.tpl.confirm-shipment') }}
            </button>
            <!-- 来源联动（V154）：同一笔交易在售中叫跑腿送货，跑腿单带着来源事实，后台可对账、
                 同一笔交易只允许一张在途跑腿单，买家也不能承接卖家发起的这一单 -->
            <button v-if="!order.freeGift" class="v2-sh-order__ghost" :disabled="pendingOrderId !== ''" @tap="handleErrandDelivery(order)">
              {{ t('mini.tpl.ask-errand-to-send') }}
            </button>
            <text v-if="!order.freeGift" class="v2-sh-order__hint">{{ t('mini.tpl.ask-errand-hint') }}</text>
          </view>

          <!-- 卖家：买家已确认、托管未放款 → 完成放款（二次确认）；不给的话系统最迟何时自动放款（V183 兜底闸外显） -->
          <view v-if="activeTab === 'SELLER' && order.state === 'CONFIRMED' && !order.escrowReleased" class="v2-sh-order__actions">
            <text v-if="autoReleaseTextOf(order.autoReleaseDeadlineAt, t, formatDateTime)" class="v2-sh-order__hint">{{ autoReleaseTextOf(order.autoReleaseDeadlineAt, t, formatDateTime) }}</text>
            <button
              class="v2-sh-order__primary"
              :disabled="pendingOrderId !== ''"
              @tap="handleComplete(order)"
            >{{ pendingOrderId === order.id ? t('mini.common.processing') : t('mini.tpl.release-payment') }}</button>
          </view>

          <!-- 卖家：争议未结且已收回退货 → 登记已收到退货（领域只认 SHIPPED/CONFIRMED） -->
          <button
            v-if="canReturnGoods(order)"
            class="v2-sh-order__ghost"
            :disabled="pendingOrderId !== ''"
            @tap="handleReturnGoods(order)"
          >{{ pendingOrderId === order.id ? t('mini.common.processing') : t('mini.tpl.mark-return-received') }}</button>

          <!-- 争议仲裁：双方皆可发起（契约角色 STUDENT 不限买家卖家）；已发货退款只认仲裁 -->
          <view v-if="canOpenArbitration(order)" class="v2-sh-order__actions">
            <view class="v2-sh-order__row">
              <text
                v-for="claim in CLAIM_TYPES"
                :key="claim.value"
                class="v2-sh-order__option"
                :class="{ 'v2-sh-order__option--active': arbFormOf(order.id).claimType === claim.value }"
                @tap="arbFormOf(order.id).claimType = claim.value"
              >{{ claim.label }}</text>
            </view>
            <input v-model="arbFormOf(order.id).description" placeholder-class="feige-ph" cursor-spacing="20" class="v2-sh-order__input" maxlength="500" :placeholder="t('mini.tpl.arbitration-description-required')" />
            <button class="v2-sh-order__ghost" :disabled="pendingOrderId !== ''" @tap="handleArbitration(order)">
              {{ pendingOrderId === order.id ? t('mini.common.processing') : t('mini.tpl.start-arbitration') }}
            </button>
          </view>

          <!-- 仲裁举证（P2-3 前端接入）：仅"已立案且窗口未关"出现，按案号寻址提交凭证 -->
          <view v-if="canSubmitEvidence(order)" class="v2-sh-order__actions">
            <text class="v2-sh-order__label">{{ t('mini.tpl.arbitration-evidence-submit-proof-for-this-case') }}</text>
            <text v-if="evidenceDeadlineTextOf(order.evidenceDeadline, t, formatDateTime)" class="v2-sh-order__hint">{{ evidenceDeadlineTextOf(order.evidenceDeadline, t, formatDateTime) }}</text>
            <button
              class="v2-sh-order__ghost"
              :disabled="pendingOrderId !== '' || evidenceFormOf(order.id).uploading"
              @tap="chooseEvidence(order)"
            >{{ evidenceFormOf(order.id).uploading ? t('mini.common.uploading') : (evidenceFormOf(order.id).fileName || t('mini.tpl.select-evidence-image')) }}</button>
            <input v-model="evidenceFormOf(order.id).description" placeholder-class="feige-ph" cursor-spacing="20" class="v2-sh-order__input" :placeholder="t('mini.tpl.evidence-note-optional-up-to-500-chars')" />
            <text v-if="evidenceFormOf(order.id).error" class="v2-sh-order__hint">{{ evidenceFormOf(order.id).error }}</text>
            <button
              class="v2-sh-order__primary"
              :disabled="pendingOrderId !== '' || evidenceFormOf(order.id).uploading"
              @tap="submitEvidence(order)"
            >{{ pendingOrderId === order.id ? t('mini.common.submitting') : t('mini.tpl.submit-evidence') }}</button>
          </view>

          <!-- 联系对方：买卖沟通走 DM（契约 source=ORDER）；对象快照缺失/脱敏时不提供入口 -->
          <button
            v-if="counterpartyId(order)"
            class="v2-sh-order__ghost v2-sh-order__ghost--dm"
            @tap="contactOrderPeer(order)"
          >{{ t('mini.tpl.contact-the-other-party') }}</button>

          <view v-if="isRateableOrder(order)" class="v2-sh-order__rating">
            <text class="v2-sh-order__label">{{ t('mini.tpl.trade-review') }}</text>
            <!-- 评价窗口（2026-11-14）：服务端按后台配置算好截止时刻下发，客户端只播报；缺席=不设限 -->
            <text v-if="ratingDeadlineTextOf(order.ratingDeadlineAt, t, formatDateTime)" class="v2-sh-order__hint">{{ ratingDeadlineTextOf(order.ratingDeadlineAt, t, formatDateTime) }}</text>
            <text v-if="ratingStateOf(order.id) === 'loading'" class="v2-sh-order__hint">{{ t('mini.tpl.loading-review-status') }}</text>
            <text v-else-if="ratingStateOf(order.id) === 'success'" class="v2-sh-order__ok">{{ t('mini.tpl.reviewed') }}</text>
            <view v-else class="v2-sh-order__rating-form">
              <text class="v2-sh-order__hint">{{ t('mini.tpl.leave-a-review') }}</text>
              <view class="v2-sh-order__stars">
                <text
                  v-for="star in 5"
                  :key="star"
                  class="v2-sh-order__star"
                  :class="{ 'v2-sh-order__star--active': (ratingFormOf(order.id).score ?? 0) >= star * 20 }"
                  @tap="setOverallRating(order.id, star)"
                >★</text>
              </view>
              <view class="v2-sh-order__rating-tags">
                <text
                  v-for="tag in RATING_TAGS"
                  :key="tag"
                  class="v2-sh-order__rating-tag"
                  @tap="appendRatingTag(order.id, tag)"
                >{{ tag }}</text>
              </view>
              <view class="v2-sh-order__row">
                <input v-model.number="ratingFormOf(order.id).score" placeholder-class="feige-ph" cursor-spacing="20" class="v2-sh-order__input v2-sh-order__rating-input" type="number" :placeholder="t('mini.tpl.overall-rating-0-100')" />
                <input v-model.number="ratingFormOf(order.id).communication" placeholder-class="feige-ph" cursor-spacing="20" class="v2-sh-order__input v2-sh-order__rating-input" type="number" :placeholder="t('mini.tpl.communication-0-100')" />
                <input v-model.number="ratingFormOf(order.id).itemAccuracy" placeholder-class="feige-ph" cursor-spacing="20" class="v2-sh-order__input v2-sh-order__rating-input" type="number" :placeholder="t('mini.tpl.item-as-described-0-100')" />
                <input v-model.number="ratingFormOf(order.id).handoff" placeholder-class="feige-ph" cursor-spacing="20" class="v2-sh-order__input v2-sh-order__rating-input" type="number" :placeholder="t('mini.tpl.handoff-0-100')" />
              </view>
              <textarea v-model="ratingFormOf(order.id).comment" placeholder-class="feige-ph" cursor-spacing="20" class="v2-sh-order__input v2-sh-order__rating-comment" maxlength="500" :placeholder="t('mini.tpl.review-content-optional-up-to-500-chars')" />
              <button
                class="v2-sh-order__primary"
                :disabled="ratingStateOf(order.id) === 'submitting'"
                @tap="handleRate(order)"
              >{{ ratingStateOf(order.id) === 'submitting' ? t('mini.common.submitting') : t('mini.tpl.submit-review') }}</button>
              <text v-if="ratingStateOf(order.id) === 'error'" class="v2-sh-order__error">{{ t('mini.tpl.review-failed') }}{{ ratingErrorOf(order.id) }}</text>
            </view>
          </view>
          <text v-if="feedbackOrderId === order.id" :class="actionOk ? 'v2-sh-order__ok' : 'v2-sh-order__error'">{{ feedback }}</text>
          <button v-if="feedbackOrderId === order.id && paymentSupportReason" class="v2-sh-order__ghost"
                  :data-test="`${paymentSupportReason}-failure-support`"
                  @tap="openSupportTicket('SECONDHAND_ORDER', order.id, 'PAYMENT')">
            {{ paymentSupportReason === 'payment' ? t('mini.secondhandOrder.paymentFailureSupport') : t('mini.secondhandOrder.refundFailureSupport') }}
          </button>
        </view>
        <view v-if="ordersError" class="v2-sh-order__more v2-sh-order__more--error" @tap="loadMoreOrders">{{ ordersError }} {{ t('mini.tpl.tap-to-retry') }}</view>
        <view v-else-if="ordersMore" class="v2-sh-order__more" @tap="loadMoreOrders">
          {{ ordersLoadingMore ? t('mini.common.loadingMore') : t('mini.common.loadMore') }}
        </view>
        </template>
      </template>
      <!-- /② 业务芯（列表浏览态结束） -->

      <!-- ── ③ 底部壳（可配区）：推荐运营位插槽。
           当前为空占位 view（零高度、不占视觉）；低代码运营配置发布后由 LowcodeOperationSlot
           渲染推荐商品/活动卡，业务芯列表不感知。 -->
      <view class="v2-sh-order__shell-slot" />
    </view>

    <!-- 商品展示 + 下单视图（发现列表点入，或 ?listingId=/?id= 直达）：对标闲鱼详情信息架构 -->
    <view v-else class="v2-sh-order__body">
      <feige-loading v-if="state === 'loading'" />

      <template v-else>
        <view v-if="viewingListing" class="v2-sh-order__listing">
          <!-- 图集轮播：短时效直链就绪即追加；点击全屏预览 -->
          <view v-if="viewingMediaUrls.length" class="v2-sh-order__gallery">
            <swiper
              class="v2-sh-order__gallery-swiper"
              circular
              :current="viewingImageIndex"
              @change="onGalleryChange"
            >
              <swiper-item v-for="url in viewingMediaUrls" :key="url">
                <FeigeImage
                  class="v2-sh-order__gallery-image"
                  :src="url"
                  mode="aspectFill"
                  @tap="previewListingMedia(viewingImageIndex)"
                />
              </swiper-item>
            </swiper>
            <view v-if="viewingMediaUrls.length > 1" class="v2-sh-order__gallery-counter">{{ viewingImageIndex + 1 }}/{{ viewingMediaUrls.length }}</view>
          </view>
          <view v-else class="v2-sh-order__gallery v2-sh-order__gallery--ph">
            <view class="feige-i feige-i-image-gray v2-sh-order__goods-ph-icon" />
          </view>

          <view class="v2-sh-order__listing-body">
            <!-- 价格区：价格 + 担保交易标识 + 浏览量（viewCount 为契约字段，缺失即隐藏） -->
            <view class="v2-sh-order__price-row">
              <text v-if="isFreeGiftListing" class="v2-sh-order__price">{{ t('mini.secondhandV2.freeGift') }}</text>
              <text v-else class="v2-sh-order__price feige-price">¥{{ priceYuanOf(viewingListing) }}</text>
              <text v-if="viewingListing.stockRemaining != null" class="v2-sh-order__meta">
                {{ t('mini.secondhandV2.stockRemaining', { count: viewingListing.stockRemaining }) }}
              </text>
              <text v-if="!isFreeGiftListing && originalPriceYuanOf(viewingListing)" class="v2-sh-order__price-origin">¥{{ originalPriceYuanOf(viewingListing) }}</text>
              <text v-if="!isFreeGiftListing && discountPercentOf(viewingListing)" class="v2-sh-order__price-discount">{{ t('mini.secondhandV2.offBadge', { percent: discountPercentOf(viewingListing) }) }}</text>
              <text class="v2-sh-order__trust-badge">{{ t('mini.tpl.escrow-trade') }}</text>
              <text v-if="viewCountTextOf(viewingListing)" class="v2-sh-order__views">{{ viewCountTextOf(viewingListing) }}</text>
              <!-- 方向 A：在售商品「生成海报」入口——卖家拉新成交（对标闲鱼商品海报）；
                   SOLD/REMOVED 不产出营销海报 -->
              <text
                v-if="viewingListing.state === 'ON_SALE'"
                class="v2-sh-order__poster-entry feige-press"
                @tap="openListingPoster"
              >{{ t('mini.tpl.generate-poster') }}</text>
            </view>
            <text class="v2-sh-order__title">{{ viewingListing.title }}</text>
            <text class="v2-sh-order__detail-copy" @tap="openSupportTicket('SECONDHAND_LISTING', viewingListing.id)">
              {{ t('mini.feedback.tradeSupport') }}
            </text>
            <view class="v2-sh-order__goods-tags">
              <text class="feige-tag">{{ CONDITION_LABELS[viewingListing.conditionLevel ?? ''] ?? t('mini.common.unknownCondition') }}</text>
              <text v-if="viewingListing.category" class="feige-tag">{{ viewingListing.category }}</text>
              <text v-if="tradeModeTagOf(viewingListing)" class="feige-tag feige-tag--soft">{{ tradeModeTagOf(viewingListing) }}</text>
              <text v-if="wantCountTextOfListing(viewingListing)" class="v2-sh-order__goods-want">{{ wantCountTextOfListing(viewingListing) }}</text>
            </view>
            <view v-if="isViewingOwnListing(viewingListing) && viewingListing.moderationReason
                         && (viewingListing.state === 'REJECTED' || viewingListing.takedownAt)"
                  class="v2-sh-order__moderation-reason" data-test="listing-moderation-reason">
              <text class="v2-sh-order__meta">{{ viewingListing.state === 'REJECTED'
                ? t('mini.secondhandOrder.reviewRejected')
                : t('mini.secondhandOrder.takedownReason') }}</text>
              <text>{{ viewingListing.moderationReason }}</text>
            </view>
            <view v-if="canAppealListing(viewingListing)"
                  class="v2-sh-order__appeal" data-test="listing-appeal">
              <button v-if="!appealPanelOpen" class="v2-sh-order__ghost v2-sh-order__ghost--dm"
                      data-test="listing-appeal-open" :disabled="appealLoading" @tap="openListingAppeal">
                {{ t('mini.secondhandAppeal.open') }}
              </button>
              <view v-else class="v2-sh-order__appeal-panel">
                <text class="v2-sh-order__section-title">{{ t('mini.secondhandAppeal.title') }}</text>
                <text v-if="appealLoading" class="v2-sh-order__meta">{{ t('mini.common.loading') }}</text>
                <text v-else-if="appealError" class="v2-sh-order__error">{{ appealError }}</text>
                <template v-else-if="listingAppeal">
                  <text class="v2-sh-order__state-chip" data-test="listing-appeal-status">
                    {{ appealOutcomeLabel(listingAppeal) }}
                  </text>
                  <text class="v2-sh-order__meta">{{ listingAppeal.submissionText }}</text>
                  <text v-if="listingAppeal.decisionReason" class="v2-sh-order__meta">
                    {{ t('mini.secondhandAppeal.decisionReason', { reason: listingAppeal.decisionReason }) }}
                  </text>
                </template>
                <template v-else>
                  <textarea v-model="appealText" placeholder-class="feige-ph" cursor-spacing="20"
                            class="v2-sh-order__appeal-input" maxlength="2000"
                            :placeholder="t('mini.secondhandAppeal.reasonPlaceholder')" />
                  <text class="v2-sh-order__meta">{{ t('mini.secondhandAppeal.mediaCount', { count: appealMediaIds.length }) }}</text>
                  <view class="v2-sh-order__row">
                    <button class="v2-sh-order__ghost" :disabled="appealUploading || appealSubmitting || appealMediaIds.length >= 9"
                            @tap="chooseAppealMedia">
                      {{ appealUploading ? t('mini.common.uploading') : t('mini.secondhandAppeal.addImage') }}
                    </button>
                    <button class="v2-sh-order__ghost v2-sh-order__ghost--dm"
                            data-test="listing-appeal-submit"
                            :disabled="appealSubmitting || appealUploading || appealText.trim().length < 10"
                            @tap="submitListingAppeal">
                      {{ appealSubmitting ? t('mini.common.processing') : t('mini.secondhandAppeal.submit') }}
                    </button>
                  </view>
                </template>
              </view>
            </view>
            <!-- 交易地点（V76）：卖家声明的当面交易参考点，未声明缺席 -->
            <text v-if="viewingCampusName" class="v2-sh-order__trade-location">{{ viewingCampusName }}</text>
            <text v-if="viewingListing.tradeLocation" class="v2-sh-order__trade-location">{{ t('mini.tpl.trade-location') }}{{ viewingListing.tradeLocation }}{{ t('mini.tpl.trade-location-note-suffix') }}</text>

            <!-- 卖家卡：统一身份、认证标识与完成卖单数。 -->
            <view class="v2-sh-order__seller" @tap="openSellerProfile">
              <view class="feige-avatar feige-avatar--sm">{{ (viewingListing.seller?.handle ?? t('mini.tpl.avatar-fallback-seller')).slice(0, 1).toUpperCase() }}</view>
              <view class="v2-sh-order__seller-info">
                <view class="v2-sh-order__seller-name-row">
                  <text class="v2-sh-order__seller-name">{{ viewingListing.seller?.handle ?? t('mini.common.unknown') }}</text>
                  <text v-if="sellerVerified(viewingListing)" class="v2-sh-order__seller-badge">{{ t('mini.tpl.verified-student') }}</text>
                </view>
                <text v-if="sellerSummaryTextOf()" class="v2-sh-order__seller-meta">{{ sellerSummaryTextOf() }}</text>
                <text v-else-if="relativeTimeOf(viewingListing.createdAt)" class="v2-sh-order__seller-meta">{{ relativeTimeOf(viewingListing.createdAt) }}{{ t('mini.tpl.publish') }}</text>
              </view>
              <view class="v2-sh-order__seller-actions">
                <button
                  v-if="viewingListing.seller?.authorId && !isViewingOwnListing(viewingListing)"
                  class="v2-sh-order__ghost v2-sh-order__seller-follow"
                  :class="{ 'v2-sh-order__seller-follow--on': sellerFollowed }"
                  :disabled="followLoading"
                  @tap.stop="toggleFollowSeller"
                >{{ sellerFollowed ? t('mini.secondhandV2.following') : t('mini.secondhandV2.followSeller') }}</button>
                <button
                  v-if="viewingListing.seller?.authorId && !isViewingOwnListing(viewingListing)"
                  class="v2-sh-order__ghost v2-sh-order__ghost--dm v2-sh-order__seller-contact"
                  @tap.stop="contactListingSeller"
                >{{ t('mini.tpl.chat') }}</button>
              </view>
            </view>

            <view v-if="viewingListing.description" class="v2-sh-order__desc">
              <text class="v2-sh-order__desc-text">{{ viewingListing.description }}</text>
            </view>
            <ListingDisclosure :disclosure="viewingListing.disclosure" />

            <!-- 互动行：想要（#1，Toggle）+ 收藏（#7，默认收藏夹兜底）+ 我想要（P2-6，拉起卖家会话带商品卡）；自己的商品不出现 -->
            <view v-if="!isViewingOwnListing(viewingListing)" class="v2-sh-order__listing-actions">
              <view
                class="v2-sh-order__action-pill"
                :class="{ 'v2-sh-order__action-pill--active': wantWantedOf(viewingListing) }"
                @tap="toggleWant"
              >
                <text class="v2-sh-order__action-heart">{{ wantWantedOf(viewingListing) ? '❤' : '♡' }}</text>
                <text>{{ t('mini.tpl.want') }}<template v-if="wantStates[viewingListing.id]"> · {{ wantStates[viewingListing.id]?.wantCount ?? 0 }}</template></text>
              </view>
              <view class="v2-sh-order__action-pill" @tap="favoriteListing">
                <text class="v2-sh-order__action-heart">☆</text>
                <text>{{ t('mini.common.favorite') }}</text>
              </view>
              <!-- 举报商品（#12）：入口与提交向导已落地；提交端点契约未落定前如实标注待接线，不假装成功 -->
              <view class="v2-sh-order__action-pill" @tap="openListingReport">
                <text class="v2-sh-order__action-heart">⚑</text>
                <text>{{ t('mini.common.report') }}</text>
              </view>
              <view v-if="viewingListing.state === 'ON_SALE' && !hasActiveOffer && !isFreeGiftListing"
                    class="v2-sh-order__action-pill v2-sh-order__action-offer" @tap="openOfferSheet">
                <text class="v2-sh-order__action-heart">¥</text>
                <text>{{ t('mini.tpl.make-offer') }}</text>
              </view>
              <button
                class="v2-sh-order__action-want"
                :disabled="wantPending"
                @tap="handleInquire"
              >{{ wantPending ? t('mini.secondhandV2.wantConnecting') : t('mini.secondhandV2.wantThis') }}</button>
            </view>
            <!-- P0-1 修复（2026-11-06）：状态条只认有效态（PENDING/ACCEPTED）——此前对一切非
                 PENDING 状态渲染"报价已通过"，取消/拒绝/过期被显示成已通过，向买家展示假事实 -->
            <text v-if="staleOffer" class="v2-sh-order__meta">{{ t('mini.secondhandOrder.offerListingChanged') }}</text>
            <view v-if="hasActiveOffer && !isFreeGiftListing" class="v2-sh-order__offer-status">
              <text v-if="myOffer?.state === 'PENDING'" class="v2-sh-order__offer-status-text">
                {{ t('mini.secondhandV2.offerPending', { amount: priceText(myOffer?.amountMinor ?? 0) }) }}
              </text>
              <text v-else class="v2-sh-order__offer-status-text v2-sh-order__offer-status-text--accepted">
                {{ t('mini.secondhandV2.offerAccepted', { amount: priceText(myOffer?.amountMinor ?? 0) }) }}
              </text>
              <text v-if="acceptedOffer?.exclusiveReservation" class="v2-sh-order__meta">
                {{ t('mini.secondhandOrder.exclusiveForYou', { at: formatDateTime(acceptedOffer.expiresAt) }) }}
              </text>
              <button v-if="myOffer?.state === 'PENDING' || acceptedOffer?.exclusiveReservation" class="v2-sh-order__offer-cancel"
                      :disabled="offerActionBusyId === myOffer?.id"
                      @tap="cancelMyOffer">{{ t('mini.secondhandV2.offerCancel') }}</button>
            </view>
          </view>
        </view>

        <!-- 同卖家在售（#3 橱窗内联）：横滑小卡，点按进对应商品视图；匿名/自己商品不展示 -->
        <view v-if="viewingListing && sellerOtherListings.length > 0" class="v2-sh-order__card">
          <text class="v2-sh-order__section-title">{{ t('mini.secondhandOrder.moreFromSeller') }}</text>
          <scroll-view class="v2-sh-order__reco-scroll" scroll-x :show-scrollbar="false">
            <view class="v2-sh-order__reco-track">
              <view
                v-for="item in sellerOtherListings"
                :key="item.id"
                class="v2-sh-order__reco-card feige-press"
                @tap="openListing(item)"
              >
                <FeigeImage class="v2-sh-order__reco-cover" :src="inlineCoverUrlOf(item)" mode="aspectFill" />
                <text class="v2-sh-order__reco-price" :class="{ 'feige-price': item.priceAmountMinor !== 0 }">{{ listingPriceLabelOf(item) }}</text>
              </view>
            </view>
          </scroll-view>
        </view>

        <!-- 猜你喜欢：同品类在售（剔除当前商品与同卖家），双列小卡 -->
        <view v-if="viewingListing && relatedListings.length > 0" class="v2-sh-order__card">
          <text class="v2-sh-order__section-title">{{ t('mini.secondhandOrder.youMayLike') }}</text>
          <view class="v2-sh-order__reco-grid">
            <view
              v-for="item in relatedListings"
              :key="item.id"
              class="v2-sh-order__reco-card feige-press"
              @tap="openListing(item)"
            >
              <FeigeImage class="v2-sh-order__reco-cover" :src="inlineCoverUrlOf(item)" mode="aspectFill" />
              <text class="v2-sh-order__reco-title">{{ item.title }}</text>
              <text class="v2-sh-order__reco-price" :class="{ 'feige-price': item.priceAmountMinor !== 0 }">{{ listingPriceLabelOf(item) }}</text>
            </view>
          </view>
        </view>

        <!-- 商品留言（#6）：时间正序（旧→新），本人留言可删；独立卡片，首屏失败可重试不打断主视图 -->
        <view v-if="viewingListing" class="v2-sh-order__card">
          <text class="v2-sh-order__section-title">{{ t('mini.tpl.comments') }}</text>
          <view v-if="commentsError" class="v2-sh-order__more v2-sh-order__more--error" @tap="loadComments(viewingListing.id)">{{ commentsError }} {{ t('mini.tpl.tap-to-retry') }}</view>
          <view v-else-if="comments.length === 0" class="v2-sh-order__hint">{{ t('mini.tpl.no-comments-yet-ask-about-condition-price-or-vie') }}</view>
          <view v-for="entry in comments" :key="entry.id" class="v2-sh-order__comment">
            <view class="feige-avatar feige-avatar--sm">{{ (entry.author?.handle ?? t('mini.tpl.avatar-fallback')).slice(0, 1).toUpperCase() }}</view>
            <view class="v2-sh-order__comment-main">
              <view class="v2-sh-order__comment-head">
                <text class="v2-sh-order__comment-author">{{ entry.author?.handle || t('mini.profile.defaultNickname') }}</text>
                <text class="v2-sh-order__comment-time">{{ relativeTimeOf(entry.createdAt) }}</text>
              </view>
              <text class="v2-sh-order__comment-body">{{ entry.body }}</text>
            </view>
            <text
              v-if="isMyComment(entry)"
              class="v2-sh-order__comment-del"
              :class="{ 'v2-sh-order__comment-del--busy': commentDeletingId === entry.id }"
              @tap="removeComment(entry)"
            >{{ t('mini.common.delete') }}</text>
          </view>
          <view v-if="commentsMore" class="v2-sh-order__more" @tap="loadMoreComments">
            {{ commentsLoadingMore ? t('mini.tpl.loading') : t('mini.tpl.more-comments') }}
          </view>
          <view class="v2-sh-order__comment-input-row">
            <input v-model="commentDraft" placeholder-class="feige-ph"
              cursor-spacing="20"
              class="v2-sh-order__input v2-sh-order__comment-input"
              :placeholder="t('mini.tpl.ask-about-condition-or-price')"
              maxlength="500"
              confirm-type="send"
              @confirm="submitComment"
            />
            <button class="v2-sh-order__search-btn" :disabled="commentPending || !commentDraft.trim()" @tap="submitComment">
              {{ commentPending ? t('mini.common.sending') : t('mini.common.send') }}
            </button>
          </view>
        </view>

        <!-- 确认订单：金额=商品价（服务端不信任客户端改价），托管担保说明如实呈现 -->
        <template v-if="!activeOrder">
          <view v-if="viewingListing" class="v2-sh-order__card v2-sh-order__checkout">
            <text class="v2-sh-order__section-title">{{ t('mini.tpl.confirm-order') }}</text>
            <view class="v2-sh-order__checkout-summary">
              <FeigeImage class="v2-sh-order__checkout-thumb" :src="coverUrlOf(viewingListing)" mode="aspectFill" />
              <view class="v2-sh-order__checkout-info">
                <text class="v2-sh-order__checkout-name">{{ viewingListing.title }}</text>
                <text class="v2-sh-order__checkout-condition">{{ CONDITION_LABELS[viewingListing.conditionLevel ?? ''] ?? t('mini.common.unknownCondition') }}</text>
              </view>
              <text class="v2-sh-order__checkout-price" :class="{ 'feige-price': !isFreeGiftListing }">{{ isFreeGiftListing ? t('mini.secondhandV2.freeGift') : `¥${priceYuanOf(viewingListing)}` }}</text>
            </view>
            <view class="v2-sh-order__terms">
              <text class="v2-sh-order__section-title">{{ t('mini.secondhandOrder.listingAtCheckout') }}</text>
              <text class="v2-sh-order__desc-text">{{ viewingListing.description || t('mini.secondhandOrder.noListingDescription') }}</text>
              <ListingDisclosure :disclosure="viewingListing.disclosure" />
              <view v-if="previousCheckoutListing">
                <text class="v2-sh-order__meta">{{ t('mini.secondhandOrder.previousListingInformation') }}</text>
                <text class="v2-sh-order__meta">
                  {{ CONDITION_LABELS[previousCheckoutListing.conditionLevel ?? ''] ?? t('mini.common.unknownCondition') }}
                </text>
                <text v-if="previousCheckoutListing.description !== viewingListing.description"
                      class="v2-sh-order__desc-text">{{ previousCheckoutListing.description || t('mini.secondhandOrder.noListingDescription') }}</text>
                <text v-if="listingImagesChanged(previousCheckoutListing, viewingListing)"
                      class="v2-sh-order__meta">{{ t('mini.secondhandOrder.checkoutImagesChanged') }}</text>
                <ListingDisclosure v-if="listingDisclosureChanged(previousCheckoutListing, viewingListing)"
                                   :disclosure="previousCheckoutListing.disclosure" />
              </view>
            </view>
            <view v-if="isViewingOwnListing(viewingListing) && receivedOffers.length > 0"
                  class="v2-sh-order__received-offers">
              <text class="v2-sh-order__section-title">{{ t('mini.tpl.received-offers') }}</text>
              <view v-for="offer in receivedOffers" :key="offer.id" class="v2-sh-order__received-offer">
                <view class="v2-sh-order__received-info">
                  <text class="v2-sh-order__received-amount">¥{{ priceText(offer.amountMinor) }}</text>
                  <text v-if="offer.message" class="v2-sh-order__meta">{{ offer.message }}</text>
                </view>
                <text v-if="!matchesOfferVersion(offer, viewingListing)" class="v2-sh-order__meta">{{ t('mini.secondhandOrder.offerListingChanged') }}</text>
                <view class="v2-sh-order__received-actions">
                  <button v-if="matchesOfferVersion(offer, viewingListing)" class="v2-sh-order__received-accept" :disabled="offerActionBusyId === offer.id" @tap="acceptOfferAction(offer)">{{ t('mini.secondhandV2.offerAccept') }}</button>
                  <button class="v2-sh-order__received-reject" :disabled="offerActionBusyId === offer.id" @tap="rejectOfferAction(offer)">{{ t('mini.secondhandV2.offerReject') }}</button>
                </view>
              </view>
            </view>
            <MeetingPlacePicker v-if="viewingListing.tradeMode === 'F2F' && !isViewingOwnListing(viewingListing)"
              :key="viewingListing.id" v-model="meetingSelection" :disabled="pendingOrderId !== ''" />
            <view v-if="!meetingSelection" class="v2-sh-order__addr-row">
              <input v-model="pickupAddress" placeholder-class="feige-ph" cursor-spacing="20" class="v2-sh-order__input v2-sh-order__input--addr" :placeholder="t('mini.tpl.pickup-location-optional-e-g-parcel-locker-in-do')" />
              <text class="v2-sh-order__addr-btn" @tap="addressPickerVisible = true">{{ t('mini.common.addressBook') }}</text>
            </view>
            <view v-if="!meetingSelection && !pickupAddress && viewingListing.tradeLocation" class="v2-sh-order__addr-hint-row">
              <text class="v2-sh-order__pickup-hint">{{ t('mini.tpl.seller-location') }}{{ viewingListing.tradeLocation }}</text>
              <text class="v2-sh-order__addr-use-btn" @tap="pickupAddress = viewingListing.tradeLocation ?? ''">{{ t('mini.tpl.fill-in') }}</text>
            </view>
            <input v-model="remark" placeholder-class="feige-ph" cursor-spacing="20" class="v2-sh-order__input" :placeholder="t('mini.tpl.message-the-seller-optional-agree-on-handover-ti')" />
            <view v-if="!isViewingOwnListing(viewingListing) && viewingListing.state === 'ON_SALE'"
                  class="v2-sh-order__terms">
              <text class="v2-sh-order__section-title">{{ t('mini.secondhandOrder.applicableTerms') }}</text>
              <text v-if="checkoutTermsPhase === 'loading'" class="v2-sh-order__meta">{{ t('mini.secondhandOrder.termsLoading') }}</text>
              <button v-else-if="checkoutTermsPhase === 'error'" @tap="reloadCheckoutTerms">{{ t('mini.secondhandOrder.termsRetry') }}</button>
              <view v-for="term in checkoutTerms" :key="term.revisionId">
                <button @tap="toggleTerm(term.revisionId)">{{ term.title }} · {{ term.version }}</button>
                <rich-text v-if="expandedTermId === term.revisionId" :nodes="agreementImageSources(term.content)" />
                <checkbox-group v-if="term.explicitConsentRequired" @change="setTermConsent(term.revisionId, $event)">
                  <label><checkbox :value="term.revisionId" :checked="acceptedTermIds.includes(term.revisionId)"
                                   :disabled="pendingOrderId !== '' || checkoutTermsPhase !== 'ready'" />
                    {{ t('mini.secondhandOrder.acceptTerm', { title: term.title }) }}</label>
                </checkbox-group>
              </view>
            </view>
            <view class="v2-sh-order__escrow">
              <text class="v2-sh-order__escrow-badge">{{ t('mini.tpl.escrow-trade') }}</text>
              <text class="v2-sh-order__hint">{{ t('mini.tpl.funds-are-held-in-escrow-by-the-platform-and-rel') }}</text>
            </view>
          </view>
        </template>

      <!-- 订单详情：状态头 + 商品卡 + 价格明细 + 订单信息（对标闲鱼 APP 订单详情信息架构） -->
      <view v-else class="v2-sh-order__card v2-sh-order__order-detail">
        <view class="v2-sh-order__detail-state">
          <text class="v2-sh-order__detail-state-text">{{ orderStateTextOf(activeOrder) }}</text>
          <text v-if="refundAmountTextOf(activeOrder)" class="v2-sh-order__detail-state-money">{{ refundAmountTextOf(activeOrder) }}</text>
          <text class="v2-sh-order__detail-state-hint">{{ orderStateHintOf(activeOrder.state, activeOrder) }}</text>
          <text v-if="activeOrder.freeGift" class="v2-sh-order__detail-state-hint">{{ t('mini.secondhandV2.freeGift') }}</text>
          <text v-if="giftClaimDeadlineTextOf(activeOrder)" class="v2-sh-order__detail-state-hint v2-sh-order__detail-state-hint--warn">{{ giftClaimDeadlineTextOf(activeOrder) }}</text>
          <!-- 自动确认收货倒计时（2026-10-25 PM 审查 B）：发货后未确认时外显，逾期系统自动确认并放款 -->
          <text v-if="autoConfirmHintOf(activeOrder)" class="v2-sh-order__detail-state-hint v2-sh-order__detail-state-hint--warn">{{ autoConfirmHintOf(activeOrder) }}</text>
          <!-- 付款/发货截止（V184）：窗口均按后台配置下发绝对时刻；后台设成"不自动"时服务端不下发，这里自然不显示 -->
          <text v-if="paymentDeadlineTextOf(activeOrder.paymentDeadlineAt, t, formatDateTime)" class="v2-sh-order__detail-state-hint v2-sh-order__detail-state-hint--warn">{{ paymentDeadlineTextOf(activeOrder.paymentDeadlineAt, t, formatDateTime) }}</text>
          <text v-if="shipmentDeadlineTextOf(activeOrder.shipmentDeadlineAt, t, formatDateTime)" class="v2-sh-order__detail-state-hint v2-sh-order__detail-state-hint--warn">{{ shipmentDeadlineTextOf(activeOrder.shipmentDeadlineAt, t, formatDateTime) }}</text>
          <text v-if="autoReleaseTextOf(activeOrder.autoReleaseDeadlineAt, t, formatDateTime)" class="v2-sh-order__detail-state-hint v2-sh-order__detail-state-hint--warn">{{ autoReleaseTextOf(activeOrder.autoReleaseDeadlineAt, t, formatDateTime) }}</text>
          <!-- 评价截止（2026-11-14）：完结后窗口走完就不能再评；缺席=不设限或未完结 -->
          <text v-if="ratingDeadlineTextOf(activeOrder.ratingDeadlineAt, t, formatDateTime)" class="v2-sh-order__detail-state-hint v2-sh-order__detail-state-hint--warn">{{ ratingDeadlineTextOf(activeOrder.ratingDeadlineAt, t, formatDateTime) }}</text>
          <!-- 退款协商倒计时：到点未处理系统按主张额自动通过（与调度器同一窗口） -->
          <text v-if="refundDeadlineHintOf(activeOrder)" class="v2-sh-order__detail-state-hint v2-sh-order__detail-state-hint--warn">{{ refundDeadlineHintOf(activeOrder) }}</text>
          <!-- 卖家拒绝退款留痕：买家改金额重提或发起仲裁的事实起点 -->
          <text v-if="refundRejectHintOf(activeOrder)" class="v2-sh-order__detail-state-hint v2-sh-order__detail-state-hint--warn">{{ refundRejectHintOf(activeOrder) }}</text>
        </view>

        <view class="v2-sh-order__terms">
          <button :disabled="historicalTermsPhase === 'loading'" @tap="loadHistoricalTerms(activeOrder.id)">
            {{ t(historicalTermsPhase === 'error' ? 'mini.secondhandOrder.termsRetry' : 'mini.secondhandOrder.orderEvidence') }}
          </button>
          <text v-if="historicalTermsPhase === 'loading'" class="v2-sh-order__meta">{{ t('mini.secondhandOrder.termsLoading') }}</text>
          <view v-if="historicalListing">
            <text class="v2-sh-order__section-title">{{ t('mini.secondhandOrder.listingAtCheckout') }}</text>
            <text class="v2-sh-order__meta">{{ CONDITION_LABELS[historicalListing.conditionLevel] }}</text>
            <text class="v2-sh-order__desc-text">{{ historicalListing.description || t('mini.secondhandOrder.noListingDescription') }}</text>
            <ListingDisclosure :disclosure="historicalListing.disclosure" />
            <view v-if="historicalListingImages.length" class="v2-sh-order__archive-images">
              <view v-for="image in historicalListingImages" :key="image.mediaId">
                <FeigeImage class="v2-sh-order__checkout-thumb" :src="image.url" mode="aspectFill"
                            @tap="previewHistoricalListingImage(image.url)" />
                <text v-if="image.position !== undefined" class="v2-sh-order__meta">
                  {{ t('mini.listingPublish.disclosurePhotoPosition', { position: image.position + 1 }) }}
                </text>
              </view>
            </view>
            <text v-if="historicalListingImages.length < historicalListing.imageCount" class="v2-sh-order__meta">
              {{ t('mini.secondhandOrder.archivedImagesUnavailable') }}
            </text>
          </view>
          <text v-else-if="historicalTermsPhase === 'ready'" class="v2-sh-order__meta">{{ t('mini.secondhandOrder.noArchivedListing') }}</text>
          <text v-if="historicalTermsPhase === 'ready' && historicalTerms.length === 0" class="v2-sh-order__meta">{{ t('mini.secondhandOrder.noArchivedTerms') }}</text>
          <template v-if="sellerPublication">
            <text class="v2-sh-order__meta">{{ t('mini.secondhandOrder.sellerPublication') }}</text>
            <text v-if="!sellerPublication.recorded" class="v2-sh-order__meta">{{ t('mini.secondhandOrder.sellerPublicationMissing') }}</text>
            <text v-else-if="!sellerPublication.terms.length" class="v2-sh-order__meta">{{ t('mini.secondhandOrder.sellerPublicationEmpty') }}</text>
            <view v-for="term in sellerPublication.terms" :key="term.revisionId">
              <text>{{ term.title }} · {{ term.version }}</text>
              <text v-if="term.sellerConsentedAt">{{ t('mini.secondhandOrder.sellerPublicationAccepted', { at: formatDateTime(term.sellerConsentedAt) }) }}</text>
              <rich-text :nodes="agreementImageSources(term.previewContent ?? term.content)" />
            </view>
          </template>
          <view v-for="term in historicalTerms" :key="term.revisionId">
            <button @tap="toggleTerm(term.revisionId)">{{ term.title }} · {{ term.version }}</button>
            <view v-if="expandedTermId === term.revisionId">
              <text class="v2-sh-order__meta">{{ t('mini.secondhandOrder.termPublishedAt', { at: formatDateTime(term.publishedAt) }) }}</text>
              <text v-if="term.buyerConsentedAt" class="v2-sh-order__meta">{{ t('mini.secondhandOrder.termAcceptedAt', { at: formatDateTime(term.buyerConsentedAt) }) }}</text>
              <rich-text :nodes="agreementImageSources(term.previewContent ?? term.content)" />
            </view>
          </view>
        </view>

        <!-- 商品卡：订单快照（标题冻结 + 封面），点击尝试回商品视图（已下架如实提示） -->
        <view class="v2-sh-order__order-goods" @tap="openOrderListing(activeOrder)">
          <FeigeImage class="v2-sh-order__order-thumb" :src="orderCoverUrlOf(activeOrder)" mode="aspectFill" />
          <view class="v2-sh-order__order-goods-main">
            <text class="v2-sh-order__order-title">{{ activeOrder.listingTitle || t('mini.tpl.item-info') }}</text>
            <text v-if="activeOrder.trackingNo" class="v2-sh-order__order-tracking">{{ t('mini.tpl.tracking-no') }} {{ activeOrder.trackingNo }}</text>
            <text v-if="activeOrder.freeGift" class="v2-sh-order__order-price">{{ t('mini.secondhandV2.freeGift') }}</text>
            <text v-else-if="isZeroPaySubsidizedOrder(activeOrder)" class="v2-sh-order__order-price feige-price">¥{{ priceYuanMinorOf(activeOrder.feeBreakdown?.itemAmountMinor ?? activeOrder.amountMinor) }}</text>
            <text v-else class="v2-sh-order__order-price feige-price">¥{{ priceYuanMinorOf(activeOrder.amountMinor) }}</text>
          </view>
        </view>

        <view class="v2-sh-order__detail-amount">
          <text class="v2-sh-order__label">{{ activeOrder.freeGift ? t('mini.secondhandV2.freeGift') : t('mini.tpl.amount-paid') }}</text>
          <text v-if="!activeOrder.freeGift" class="v2-sh-order__price feige-price">{{ priceText(activeOrder.amountMinor) }}</text>
        </view>

        <!-- 费用明细：下单时冻结的快照（货款/买家服务费/佣金/净额）；历史无快照的订单不渲染 -->
        <view v-if="activeOrder.feeBreakdown && !activeOrder.freeGift" class="v2-sh-order__fee-breakdown">
          <text class="v2-sh-order__label">{{ t('mini.tpl.feeBreakdownTitle') }}</text>
          <view class="v2-sh-order__fee-row">
            <text class="v2-sh-order__meta">{{ t('mini.tpl.feeItemAmount') }}</text>
            <text class="v2-sh-order__meta">{{ priceText(activeOrder.feeBreakdown.itemAmountMinor) }}</text>
          </view>
          <view v-if="activeOrder.feeBreakdown.buyerServiceFeeMinor > 0" class="v2-sh-order__fee-row">
            <text class="v2-sh-order__meta">{{ t('mini.tpl.feeBuyerService') }}</text>
            <text class="v2-sh-order__meta">{{ priceText(activeOrder.feeBreakdown.buyerServiceFeeMinor) }}</text>
          </view>
          <view v-if="(activeOrder.feeBreakdown.errandFeeMinor ?? 0) > 0" class="v2-sh-order__fee-row">
            <text class="v2-sh-order__meta">{{ t('mini.tpl.feeErrandFee') }}</text>
            <text class="v2-sh-order__meta">{{ priceText(activeOrder.feeBreakdown.errandFeeMinor ?? 0) }}</text>
          </view>
          <!-- 退款口径（2026-11-14）：运费按"骑手是否取货"切，别让买家以为运费一定跟着商品款退 -->
          <text v-if="(activeOrder.feeBreakdown.errandFeeMinor ?? 0) > 0" class="v2-sh-order__meta">{{ t('mini.tpl.feeErrandRefundNote') }}</text>
          <view class="v2-sh-order__fee-row">
            <text class="v2-sh-order__meta">{{ t('mini.tpl.feeBuyerTotal') }}</text>
            <text class="v2-sh-order__meta">{{ priceText(activeOrder.feeBreakdown.buyerTotalMinor) }}</text>
          </view>
          <view v-if="activeOrder.feeBreakdown.sellerCommissionMinor > 0" class="v2-sh-order__fee-row">
            <text class="v2-sh-order__meta">{{ t('mini.tpl.feeSellerCommission') }}</text>
            <text class="v2-sh-order__meta">{{ priceText(activeOrder.feeBreakdown.sellerCommissionMinor) }}</text>
          </view>
          <view class="v2-sh-order__fee-row">
            <text class="v2-sh-order__meta">{{ t('mini.tpl.feeSellerNet') }}</text>
            <text class="v2-sh-order__meta">{{ priceText(activeOrder.feeBreakdown.sellerNetMinor) }}</text>
          </view>
        </view>

        <view class="v2-sh-order__detail-meta">
          <view v-if="activeOrder.orderNo" class="v2-sh-order__detail-meta-row">
            <text class="v2-sh-order__meta">{{ t('mini.tpl.order-number') }} {{ activeOrder.orderNo }}</text>
            <text class="v2-sh-order__detail-copy" @tap="copyOrderNo(activeOrder)">{{ t('mini.tpl.copy') }}</text>
          </view>
          <text class="v2-sh-order__detail-copy" @tap="openSupportTicket('SECONDHAND_ORDER', activeOrder.id)">
            {{ t('mini.feedback.tradeSupport') }}
          </text>
          <text class="v2-sh-order__meta">{{ t('mini.tpl.placed-at') }}{{ formatDateTime(activeOrder.createdAt) }}</text>
          <text v-if="activeOrder.pickupAddress" class="v2-sh-order__meta">{{ t('mini.tpl.pickup') }}{{ activeOrder.pickupAddress }}</text>
          <text v-if="activeOrder.paidAt" class="v2-sh-order__meta">{{ t('mini.tpl.paid-at') }}{{ formatDateTime(activeOrder.paidAt) }}</text>
          <text v-if="activeOrder.shippedAt" class="v2-sh-order__meta">{{ t('mini.tpl.shipped-at') }}{{ formatDateTime(activeOrder.shippedAt) }}</text>
          <text v-if="activeOrder.confirmedAt" class="v2-sh-order__meta">{{ t('mini.tpl.confirmed-at') }}{{ formatDateTime(activeOrder.confirmedAt) }}</text>
          <text v-if="activeOrder.completedAt" class="v2-sh-order__meta">{{ t('mini.tpl.completed-at') }}{{ formatDateTime(activeOrder.completedAt) }}</text>
          <text v-if="activeOrder.deliveryMode" class="v2-sh-order__meta">{{ t('mini.tpl.delivery-mode') }}{{ deliveryModeLabel(activeOrder.deliveryMode) }}</text>
          <text v-if="activeOrder.trackingNo" class="v2-sh-order__meta">{{ t('mini.tpl.tracking-no-2') }}{{ activeOrder.trackingNo }}</text>
          <!-- V155：这笔交易叫过跑腿（卖家在发货区发起）。只展示单号与状态分组，不带骑手/手机号/收货码 -->
          <text v-if="activeOrder.errand" class="v2-sh-order__meta">{{ t('mini.tpl.errand-delivery') }}{{ activeOrder.errand.orderNo }} · {{ errandPhaseTextOf(activeOrder.errand.state) }}</text>
          <text v-if="activeOrder.escrowReleased" class="v2-sh-order__meta">{{ t('mini.tpl.escrow-released') }}</text>
          <!-- V179：货款已到卖家账户但还在到账期里——买卖双方都该看见"几号能提现" -->
          <text v-if="payoutHoldText" class="v2-sh-order__meta">{{ payoutHoldText }}</text>
        </view>

        <OrderMeetingDetails v-if="isMyOrderBuyer(activeOrder) || isMyOrderSeller(activeOrder)"
          :key="activeOrder.id" :order-id="activeOrder.id" />
        <OrderHandoff
          v-if="(activeOrder.deliveryMode === 'IN_PERSON' || activeOrder.deliveryMode === 'CAMPUS_PICKUP')
            && (isMyOrderBuyer(activeOrder) || isMyOrderSeller(activeOrder))"
          :key="activeOrder.id"
          :order-id="activeOrder.id"
          :buyer="isMyOrderBuyer(activeOrder)"
          :phase="`${activeOrder.state}:${activeOrder.arbitrationState ?? ''}`"
          @verified="loadOrderTimeline(activeOrder.id, true)"
          @rejection="handleHandoffRejection(activeOrder)"
        />

        <!-- M3：订单状态轨迹（当事人可见的脱敏事实；不含管理端备注/内部引用） -->
        <view class="v2-sh-order__detail-timeline">
          <text class="v2-sh-order__detail-guarantee-title">{{ t('mini.tpl.order-timeline') }}</text>
          <text v-if="timelinePhase === 'loading'" class="v2-sh-order__meta">{{ t('mini.common.loading') }}</text>
          <text v-else-if="timelinePhase === 'error'" class="v2-sh-order__meta">{{ t('mini.tpl.order-timeline-error') }}</text>
          <text v-else-if="timelineEntries.length === 0" class="v2-sh-order__meta">{{ t('mini.tpl.order-timeline-empty') }}</text>
          <view v-else class="v2-sh-order__timeline">
            <view v-for="entry in timelineEntries" :key="entry.action + ':' + entry.toVersion" class="v2-sh-order__timeline-row">
              <view class="v2-sh-order__timeline-dot" />
              <view class="v2-sh-order__timeline-main">
                <text class="v2-sh-order__timeline-state">
                  {{ entry.action === 'verify-handoff'
                    ? t('mini.secondhandHandoff.title')
                    : `${orderStateLabel(entry.orderStateFrom)} → ${orderStateLabel(entry.orderStateTo)}` }}
                </text>
                <text class="v2-sh-order__timeline-meta">{{ entry.operatorRole }} · {{ formatDateTime(entry.movedAt) }}</text>
              </view>
            </view>
          </view>
        </view>

        <!-- 服务保障（对标闲鱼t('mini.tpl.service-guarantee')卡）：如实描述我们的担保与仲裁口径 -->
        <view class="v2-sh-order__detail-guarantee">
          <text class="v2-sh-order__detail-guarantee-title">{{ t('mini.tpl.service-guarantee') }}</text>
          <text class="v2-sh-order__detail-guarantee-body">{{ t('mini.tpl.escrow-trade-funds-are-held-by-the-platform-and-') }}</text>
        </view>

        <template v-if="paymentOrder && paymentOrder.bizId === activeOrder.id && !activeOrder.freeGift && !isZeroPaySubsidizedOrder(activeOrder)">
          <text class="v2-sh-order__meta">
            {{ t('mini.tpl.payment-intent') }}{{ PAY_STATUS_LABELS[paymentOrder.status] ?? paymentOrder.status }} · {{ t('mini.tpl.channel-label') }} {{ PAY_CHANNEL_LABELS[paymentOrder.channel] ?? paymentOrder.channel }} · {{ priceText(paymentOrder.amountMinor) }}
          </text>
          <text v-if="paymentOrder.expiresAt" class="v2-sh-order__meta">{{ t('mini.tpl.pay-before') }}{{ formatDateTime(paymentOrder.expiresAt) }}</text>
        </template>

        <!-- 买家退款：与列表卡片同构（理由 + 补充说明） -->
        <view v-if="canRequestRefund(activeOrder) && isMyOrderBuyer(activeOrder)" class="v2-sh-order__actions">
          <view class="v2-sh-order__row">
            <text
              v-for="reason in REFUND_REASONS"
              :key="reason.value"
              class="v2-sh-order__option"
              :class="{ 'v2-sh-order__option--active': refundFormOf(activeOrder.id).reason === reason.value }"
              @tap="refundFormOf(activeOrder.id).reason = reason.value"
            >{{ reason.label }}</text>
          </view>
          <input v-model="refundFormOf(activeOrder.id).detail" placeholder-class="feige-ph" cursor-spacing="20" class="v2-sh-order__input" maxlength="200" :placeholder="t('mini.tpl.additional-notes-optional')" />
          <button
            class="v2-sh-order__ghost"
            :disabled="pendingOrderId !== ''"
            @tap="handleRefund(activeOrder)"
          >{{ pendingOrderId === activeOrder.id ? t('mini.common.processing') : `${t('mini.tpl.request-refund')}${priceText(activeOrder.amountMinor)}）` }}</button>
        </view>

        <!-- 买家：退款等待卖家答复 → 撤销申请（回到待发货，钱始终在担保户） -->
        <view v-if="activeOrder.state === 'REFUND_REQUESTED' && isMyOrderBuyer(activeOrder)" class="v2-sh-order__actions">
          <text class="v2-sh-order__hint">{{ t('mini.tpl.refund-waiting-seller-decision') }}</text>
          <button
            class="v2-sh-order__ghost"
            :disabled="pendingOrderId !== ''"
            @tap="handleWithdrawRefund(activeOrder)"
          >{{ pendingOrderId === activeOrder.id ? t('mini.common.processing') : t('mini.tpl.withdraw-refund-request') }}</button>
        </view>

        <!-- 直达订单视图同样提供仲裁入口（买家已发货退款被拒后的唯一救济路径） -->
        <view v-if="canOpenArbitration(activeOrder)" class="v2-sh-order__actions">
          <view class="v2-sh-order__row">
            <text
              v-for="claim in CLAIM_TYPES"
              :key="claim.value"
              class="v2-sh-order__option"
              :class="{ 'v2-sh-order__option--active': arbFormOf(activeOrder.id).claimType === claim.value }"
              @tap="arbFormOf(activeOrder.id).claimType = claim.value"
            >{{ claim.label }}</text>
          </view>
          <input v-model="arbFormOf(activeOrder.id).description" placeholder-class="feige-ph" cursor-spacing="20" class="v2-sh-order__input" :placeholder="t('mini.tpl.arbitration-description-required')" />
          <button class="v2-sh-order__ghost" :disabled="pendingOrderId !== ''" @tap="handleArbitration(activeOrder)">
            {{ pendingOrderId === activeOrder.id ? t('mini.common.processing') : t('mini.tpl.start-arbitration') }}
          </button>
        </view>

        <!-- 仲裁举证（P2-3 前端接入）：仅"已立案且窗口未关"出现，按案号寻址提交凭证 -->
        <view v-if="canSubmitEvidence(activeOrder)" class="v2-sh-order__actions">
          <text class="v2-sh-order__label">{{ t('mini.tpl.arbitration-evidence-submit-proof-for-this-case') }}</text>
          <text v-if="evidenceDeadlineTextOf(activeOrder.evidenceDeadline, t, formatDateTime)" class="v2-sh-order__hint">{{ evidenceDeadlineTextOf(activeOrder.evidenceDeadline, t, formatDateTime) }}</text>
          <button
            class="v2-sh-order__ghost"
            :disabled="pendingOrderId !== '' || evidenceFormOf(activeOrder.id).uploading"
            @tap="chooseEvidence(activeOrder)"
          >{{ evidenceFormOf(activeOrder.id).uploading ? t('mini.common.uploading') : (evidenceFormOf(activeOrder.id).fileName || t('mini.tpl.select-evidence-image')) }}</button>
          <input v-model="evidenceFormOf(activeOrder.id).description" placeholder-class="feige-ph" cursor-spacing="20" class="v2-sh-order__input" :placeholder="t('mini.tpl.evidence-note-optional-up-to-500-chars')" />
          <text v-if="evidenceFormOf(activeOrder.id).error" class="v2-sh-order__hint">{{ evidenceFormOf(activeOrder.id).error }}</text>
          <button
            class="v2-sh-order__primary"
            :disabled="pendingOrderId !== '' || evidenceFormOf(activeOrder.id).uploading"
            @tap="submitEvidence(activeOrder)"
          >{{ pendingOrderId === activeOrder.id ? t('mini.common.submitting') : t('mini.tpl.submit-evidence') }}</button>
        </view>

        <!-- 卖家：已支付待发货 → 发货（EXPRESS 必填运单号）；深链进详情同样需要该入口 -->
        <view v-if="(activeOrder.state === 'PAID' || (activeOrder.state === 'AWAITING_PAYMENT' && (activeOrder.freeGift || isZeroPaySubsidizedOrder(activeOrder)))) && isMyOrderSeller(activeOrder)" class="v2-sh-order__actions">
          <text v-if="activeOrder.freeGift" class="v2-sh-order__hint">{{ t('mini.secondhandV2.giftWaitingSeller') }}</text>
          <view class="v2-sh-order__row">
            <text
              v-for="mode in deliveryModesFor(activeOrder)"
              :key="mode.value"
              class="v2-sh-order__option"
              :class="{ 'v2-sh-order__option--active': shipFormOf(activeOrder.id).mode === mode.value }"
              @tap="shipFormOf(activeOrder.id).mode = mode.value"
            >{{ mode.label }}</text>
          </view>
          <input v-if="shipFormOf(activeOrder.id).mode === 'EXPRESS'" v-model="shipFormOf(activeOrder.id).trackingNo"
            placeholder-class="feige-ph"
            cursor-spacing="20"
            class="v2-sh-order__input"
            :placeholder="t('mini.tpl.tracking-number-required-for-delivery')"
          />
          <text v-if="shipFormOf(activeOrder.id).mode !== 'EXPRESS' && activeOrder.pickupAddress" class="v2-sh-order__pickup-hint">{{ t('mini.tpl.buyer-pickup') }}{{ activeOrder.pickupAddress }}</text>
          <input v-model="shipFormOf(activeOrder.id).note" placeholder-class="feige-ph" cursor-spacing="20" class="v2-sh-order__input" :placeholder="t('mini.tpl.shipping-note-optional')" />
          <button class="v2-sh-order__primary" :disabled="pendingOrderId !== ''" @tap="handleShip(activeOrder)">
            {{ pendingOrderId === activeOrder.id ? t('mini.common.processing') : t('mini.tpl.confirm-shipment') }}
          </button>
        </view>

        <!-- 卖家：买家已申请退款 → 同意退款（工单/金额服务端给，买家拒绝时走仲裁） -->
        <view v-if="activeOrder.state === 'REFUND_REQUESTED' && isMyOrderSeller(activeOrder)" class="v2-sh-order__actions">
          <text class="v2-sh-order__hint">{{ t('mini.secondhandOrder.sellerRefundHint') }}</text>
          <!-- 这里是卖家真正要动手的地方，人称改成"请你处理"，而不是第三人称播报 -->
          <text v-if="sellerRefundDeadlineHintOf(activeOrder)" class="v2-sh-order__hint">{{ sellerRefundDeadlineHintOf(activeOrder) }}</text>
          <button
            class="v2-sh-order__primary"
            :disabled="pendingOrderId !== ''"
            @tap="handleApproveRefund(activeOrder)"
          >{{ pendingOrderId === activeOrder.id ? t('mini.common.processing') : t('mini.enums.data.approve-refund') }}</button>
          <input v-model="rejectFormOf(activeOrder.id).reason" placeholder-class="feige-ph"
            cursor-spacing="20"
            class="v2-sh-order__input"
            maxlength="512"
            :placeholder="t('mini.tpl.refund-reject-reason-required')"
          />
          <button
            class="v2-sh-order__ghost"
            :disabled="pendingOrderId !== ''"
            @tap="handleRejectRefund(activeOrder)"
          >{{ pendingOrderId === activeOrder.id ? t('mini.common.processing') : t('mini.tpl.reject-refund') }}</button>
        </view>

        <!-- 交易评价：深链进详情同样可评价（与列表卡片同构） -->
        <view v-if="isRateableOrder(activeOrder)" class="v2-sh-order__rating">
          <text class="v2-sh-order__label">{{ t('mini.tpl.trade-review') }}</text>
          <text v-if="ratingStateOf(activeOrder.id) === 'loading'" class="v2-sh-order__hint">{{ t('mini.tpl.loading-review-status') }}</text>
          <text v-else-if="ratingStateOf(activeOrder.id) === 'success'" class="v2-sh-order__ok">{{ t('mini.tpl.reviewed') }}</text>
          <view v-else class="v2-sh-order__rating-form">
            <text class="v2-sh-order__hint">{{ t('mini.tpl.leave-a-review') }}</text>
              <view class="v2-sh-order__stars">
                <text
                  v-for="star in 5"
                  :key="star"
                  class="v2-sh-order__star"
                  :class="{ 'v2-sh-order__star--active': (ratingFormOf(activeOrder.id).score ?? 0) >= star * 20 }"
                  @tap="setOverallRating(activeOrder.id, star)"
                >★</text>
              </view>
              <view class="v2-sh-order__rating-tags">
                <text
                  v-for="tag in RATING_TAGS"
                  :key="tag"
                  class="v2-sh-order__rating-tag"
                  @tap="appendRatingTag(activeOrder.id, tag)"
                >{{ tag }}</text>
              </view>
            <view class="v2-sh-order__row">
              <input v-model.number="ratingFormOf(activeOrder.id).score" placeholder-class="feige-ph" cursor-spacing="20" class="v2-sh-order__input v2-sh-order__rating-input" type="number" :placeholder="t('mini.tpl.overall-rating-0-100')" />
              <input v-model.number="ratingFormOf(activeOrder.id).communication" placeholder-class="feige-ph" cursor-spacing="20" class="v2-sh-order__input v2-sh-order__rating-input" type="number" :placeholder="t('mini.tpl.communication-0-100')" />
              <input v-model.number="ratingFormOf(activeOrder.id).itemAccuracy" placeholder-class="feige-ph" cursor-spacing="20" class="v2-sh-order__input v2-sh-order__rating-input" type="number" :placeholder="t('mini.tpl.item-as-described-0-100')" />
              <input v-model.number="ratingFormOf(activeOrder.id).handoff" placeholder-class="feige-ph" cursor-spacing="20" class="v2-sh-order__input v2-sh-order__rating-input" type="number" :placeholder="t('mini.tpl.handoff-0-100')" />
            </view>
            <textarea v-model="ratingFormOf(activeOrder.id).comment" placeholder-class="feige-ph" cursor-spacing="20" class="v2-sh-order__input v2-sh-order__rating-comment" maxlength="500" :placeholder="t('mini.tpl.review-content-optional-up-to-500-chars')" />
            <button
              class="v2-sh-order__primary"
              :disabled="ratingStateOf(activeOrder.id) === 'submitting'"
              @tap="handleRate(activeOrder)"
            >{{ ratingStateOf(activeOrder.id) === 'submitting' ? t('mini.common.submitting') : t('mini.tpl.submit-review') }}</button>
            <text v-if="ratingStateOf(activeOrder.id) === 'error'" class="v2-sh-order__error">{{ t('mini.tpl.review-failed') }}{{ ratingErrorOf(activeOrder.id) }}</text>
          </view>
        </view>
      </view>
      </template>

      <!-- 订单详情粘性动作栏（对标闲鱼详情底栏）：联系对方在左，各状态主动作在右；
           表单类（退款/仲裁）留在卡内工作区。买卖视角用"卖家是否是我"裁决 -->
      <view v-if="activeOrder && view === 'listing'" class="v2-sh-order__detail-bar">
        <button
          v-if="counterpartyId(activeOrder)"
          class="v2-sh-order__bar-contact"
          @tap="contactOrderPeer(activeOrder)"
        >{{ t('mini.tpl.contact-the-other-party') }}</button>
        <view class="v2-sh-order__bar-spacer" />
        <button
          v-if="activeOrder.state === 'AWAITING_PAYMENT' && isMyOrderBuyer(activeOrder)"
          class="v2-sh-order__bar-ghost"
          :disabled="pendingOrderId !== ''"
          @tap="handleCancel(activeOrder)"
        >{{ pendingOrderId === activeOrder.id ? t('mini.common.processing') : t('mini.common.cancelOrder') }}</button>
        <button
          v-if="activeOrder.state === 'AWAITING_PAYMENT' && isMyOrderBuyer(activeOrder) && !isZeroPaySubsidizedOrder(activeOrder)"
          class="v2-sh-order__bar-primary"
          :disabled="pendingOrderId !== ''"
          @tap="handlePay(activeOrder)"
        >{{ pendingOrderId === activeOrder.id ? t('mini.tpl.starting-payment') : t('mini.tpl.pay') }}</button>
        <button
          v-if="activeOrder.state === 'SHIPPED' && isMyOrderBuyer(activeOrder)"
          class="v2-sh-order__bar-primary"
          :disabled="pendingOrderId !== ''"
          @tap="handleConfirm(activeOrder)"
        >{{ pendingOrderId === activeOrder.id ? t('mini.common.processing') : t('mini.tpl.confirm-receipt') }}</button>
        <button
          v-if="activeOrder.state === 'CONFIRMED' && isMyOrderSeller(activeOrder)"
          class="v2-sh-order__bar-primary"
          :disabled="pendingOrderId !== ''"
          @tap="handleComplete(activeOrder)"
        >{{ pendingOrderId === activeOrder.id ? t('mini.common.processing') : t('mini.tpl.release-payment') }}</button>
        <button
          v-if="canReturnGoods(activeOrder)"
          class="v2-sh-order__bar-ghost"
          :disabled="pendingOrderId !== ''"
          @tap="handleReturnGoods(activeOrder)"
        >{{ pendingOrderId === activeOrder.id ? t('mini.common.processing') : t('mini.tpl.mark-return-received') }}</button>
        <button
          v-if="activeOrder.state === 'COMPLETED' || activeOrder.state === 'CLOSED' || activeOrder.state === 'REFUNDED'"
          class="v2-sh-order__bar-primary"
          @tap="openOrderListing(activeOrder)"
        >{{ t('mini.tpl.buy-again') }}</button>
      </view>

      <view v-if="!activeOrder && viewingListing && isViewingOwnListing(viewingListing)
                   && ((viewingListing.state === 'ON_SALE' && !viewingListing.anonymous)
                     || (viewingListing.saleExpiredAt && !viewingListing.takedownAt)
                     || listingFeedbackId === viewingListing.id)"
            class="v2-sh-order__card">
        <text v-if="viewingListing.lastConfirmedOnSaleAt && viewingListing.state === 'ON_SALE'" class="v2-sh-order__meta">
          {{ t('mini.secondhandOrder.saleConfirmedAt', { at: formatDateTime(viewingListing.lastConfirmedOnSaleAt) }) }}
        </text>
        <view v-if="viewingListing.state === 'ON_SALE' && !viewingListing.anonymous" class="v2-sh-order__row">
          <button v-if="viewingListing.stockRemaining" class="v2-sh-order__ghost" data-test="detail-confirm-sale"
                  :disabled="pendingListingId !== ''" @tap="handleConfirmOnSale(viewingListing)">
            {{ t('mini.secondhandOrder.confirmOnSale') }}
          </button>
          <button v-if="viewingListing.stockRemaining && viewingListing.version" class="v2-sh-order__ghost"
                  :disabled="pendingListingId !== ''" @tap="handleMarkSoldOffline(viewingListing)">
            {{ t('mini.secondhandOrder.markSoldOffline') }}
          </button>
          <button class="v2-sh-order__ghost" :disabled="pendingListingId !== ''" @tap="handleDelist(viewingListing)">
            {{ t('mini.tpl.unlist') }}
          </button>
        </view>
        <button v-if="viewingListing.saleExpiredAt && !viewingListing.takedownAt" class="v2-sh-order__ghost" data-test="detail-expiry-relist"
                :disabled="pendingListingId !== ''" @tap="handleRelist(viewingListing)">
          {{ t('mini.secondhandV2.relist') }}
        </button>
        <text v-if="listingFeedbackId === viewingListing.id" :class="listingFeedbackOk ? 'v2-sh-order__ok' : 'v2-sh-order__error'">
          {{ listingFeedback }}
        </text>
      </view>

      <view v-if="restockListing && (restockError || restockState?.subscribed || restockState?.canSubscribe || restockState?.exclusiveUntil)"
            class="v2-sh-order__card">
        <text v-if="restockState?.exclusiveUntil" class="v2-sh-order__meta" data-test="exclusive-offer-status">
          {{ t('mini.secondhandOrder.exclusiveUntil', { at: formatDateTime(restockState.exclusiveUntil) }) }}
        </text>
        <button v-if="restockState?.subscribed || restockState?.canSubscribe" class="v2-sh-order__ghost"
                data-test="restock-subscription" :disabled="restockBusy" @tap="toggleRestockSubscription">
          {{ restockState.subscribed ? t('mini.secondhandOrder.restockUnsubscribe') : t('mini.secondhandOrder.restockSubscribe') }}
        </button>
        <text v-if="restockState?.subscribed && restockState.expiresAt" class="v2-sh-order__meta">
          {{ t('mini.secondhandOrder.restockUntil', { at: formatDateTime(restockState.expiresAt) }) }}
        </text>
        <text v-if="restockError" class="v2-sh-order__error">{{ restockError }}</text>
        <button v-if="restockError && !restockState" class="v2-sh-order__ghost"
                :disabled="restockBusy" @tap="loadRestockSubscription">
          {{ t('mini.secondhandOrder.restockRetry') }}
        </button>
      </view>

      <view v-if="priceDropListing && (priceDropError || priceDropState?.subscribed || priceDropState?.canSubscribe)"
            class="v2-sh-order__card" data-test="price-drop-subscription-card">
        <button v-if="priceDropState?.subscribed || priceDropState?.canSubscribe"
                class="v2-sh-order__ghost" data-test="price-drop-subscription"
                :disabled="priceDropBusy" @tap="togglePriceDropSubscription">
          {{ priceDropState.subscribed ? t('mini.secondhandOrder.priceDropUnsubscribe') : t('mini.secondhandOrder.priceDropSubscribe') }}
        </button>
        <text v-if="priceDropState?.subscribed && priceDropState.expiresAt" class="v2-sh-order__meta">
          {{ t('mini.secondhandOrder.priceDropUntil', { at: formatDateTime(priceDropState.expiresAt) }) }}
        </text>
        <text v-if="priceDropError" class="v2-sh-order__error">{{ priceDropError }}</text>
        <button v-if="priceDropError && !priceDropState" class="v2-sh-order__ghost"
                :disabled="priceDropBusy" @tap="loadPriceDropSubscription">
          {{ t('mini.secondhandOrder.restockRetry') }}
        </button>
      </view>

      <!-- 粘性提交栏：商品金额、咨询和下单入口，落在 safe-area 内。 -->
      <view v-if="!activeOrder && viewingListing" class="v2-sh-order__checkout-bar">
        <view class="v2-sh-order__checkout-bar-total">
          <text class="v2-sh-order__checkout-bar-label">{{ viewingListing.state === 'ON_SALE' ? t('mini.tpl.feeItemAmount') : listingStatusText(viewingListing, t('mini.tpl.not-available-now')) }}</text>
          <text class="v2-sh-order__checkout-bar-price" :class="{ 'feige-price': !isFreeGiftListing }">{{ isFreeGiftListing ? t('mini.secondhandV2.freeGift') : priceText(effectiveOrderPriceMinor) }}</text>
          <text v-if="acceptedOffer" class="v2-sh-order__checkout-bar-offer">{{ t('mini.secondhandV2.offerApplied') }}</text>
        </view>
        <button
          v-if="canContactSeller(viewingListing) && !isViewingOwnListing(viewingListing)"
          class="v2-sh-order__checkout-chat"
          :disabled="pendingOrderId !== ''"
          @tap="contactListingSeller"
        >{{ t('mini.tpl.chat') }}</button>
        <!-- 自己的商品不出现"立即下单/聊一聊"（此前点了必吃服务端 403）：在售自有商品才给"编辑商品"直达发布页编辑模式；审核中/终态为必败入口，不渲染（LA-04） -->
        <button
          v-if="isViewingOwnListing(viewingListing) && viewingListing?.state === 'ON_SALE'"
          class="v2-sh-order__checkout-submit"
          @tap="editListing(viewingListing)"
        >{{ t('mini.tpl.edit-listing') }}</button>
        <button
          v-else
          class="v2-sh-order__checkout-submit"
          :disabled="pendingOrderId !== '' || (!canRetryCreate && (viewingListing.state !== 'ON_SALE' || !!restockState?.exclusiveUntil))"
          @tap="handleCreateOrder"
        >{{ pendingOrderId !== '' ? t('mini.tpl.placing-order') : canRetryCreate ? t('mini.secondhandOrder.retryCreate') : restockState?.exclusiveUntil ? t('mini.secondhandOrder.exclusiveUnavailable') : viewingListing.state !== 'ON_SALE' ? t('mini.tpl.cannot-order') : isFreeGiftListing ? t('mini.secondhandV2.giftClaimNow') : t('mini.tpl.buy-now') }}</button>
      </view>

      <view v-if="view === 'listing' && !listingParam" class="v2-sh-order__more" @tap="backToTabs">{{ t('mini.tpl.back-to-list') }}</view>
      <text v-if="feedbackOrderId === (activeOrder?.id ?? 'create')" :class="actionOk ? 'v2-sh-order__ok' : 'v2-sh-order__error'">{{ feedback }}</text>
      <button v-if="activeOrder && feedbackOrderId === activeOrder.id && paymentSupportReason" class="v2-sh-order__ghost"
              :data-test="`${paymentSupportReason}-failure-support`"
              @tap="openSupportTicket('SECONDHAND_ORDER', activeOrder.id, 'PAYMENT')">
        {{ paymentSupportReason === 'payment' ? t('mini.secondhandOrder.paymentFailureSupport') : t('mini.secondhandOrder.refundFailureSupport') }}
      </button>
    </view>

    <!-- 闲鱼式中央发布按钮：列表浏览态常驻，直达发布页 -->
    <view v-if="view === 'tabs'" class="v2-sh-order__fab" @tap="goPublish">
      <view class="feige-i feige-i-plus-white v2-sh-order__fab-icon" />
      <text>{{ t('mini.tpl.post-listing') }}</text>
    </view>

    <FeigeAddressPicker :visible="addressPickerVisible" @close="addressPickerVisible = false" @select="onAddressPicked" />

    <!-- 方向 A：商品分享海报弹层。weapp = canvas 2d 现画现存（预览即产物）；
         H5 = canvas 合成 data URL 图片。主图走现签短时效直链 + downloadFile 落临时路径，
         实时绘制不受分享卡片签名 URL 过期限制（mini-poster-pm-audit-20261028.md §5） -->
    <FeigeBottomSheet :visible="posterSheetOpen" :title="t('mini.tpl.save-poster')" @close="closeListingPoster">
      <view class="v2-sh-order__poster-wrap">
        <canvas v-if="isWeapp" id="listingPosterCanvas" type="2d" class="v2-sh-order__poster-canvas" />
        <image v-else-if="listingPosterDataUrl" class="v2-sh-order__poster-img" :src="listingPosterDataUrl" mode="widthFix" />
        <view v-else class="v2-sh-order__poster-loading">{{ t('mini.tpl.generating-poster') }}</view>
        <view class="feige-sheet__item" @tap="saveListingPoster">
          <view class="feige-i feige-i-image-gray feige-sheet__icon" />
          <text class="feige-sheet__label">{{ t('mini.tpl.save-poster') }}</text>
        </view>
      </view>
    </FeigeBottomSheet>

    <!-- 举报商品向导（#12）：原因分类 → 确认+补充说明 → 提交。
         提交端点已接线（POST /secondhand/listings/{id}/reports，举报领域 LISTING 目标同口径）。 -->
    <FeigeBottomSheet :visible="offerSheetOpen" :title="t('mini.tpl.make-offer')" @close="offerSheetOpen = false">
      <view v-if="offerReviewListing" class="v2-sh-order__offer-form">
        <text class="v2-sh-order__meta">{{ CONDITION_LABELS[offerReviewListing.conditionLevel ?? ''] ?? t('mini.common.unknownCondition') }}</text>
        <text class="v2-sh-order__desc-text">{{ offerReviewListing.description || t('mini.secondhandOrder.noListingDescription') }}</text>
        <ListingDisclosure :disclosure="offerReviewListing.disclosure" />
        <view v-if="previousCheckoutListing && previousCheckoutListing.id === offerReviewListing.id">
          <text class="v2-sh-order__meta">{{ t('mini.secondhandOrder.previousListingInformation') }}</text>
          <text class="v2-sh-order__meta">{{ CONDITION_LABELS[previousCheckoutListing.conditionLevel ?? ''] ?? t('mini.common.unknownCondition') }}</text>
          <text class="v2-sh-order__desc-text">{{ previousCheckoutListing.description || t('mini.secondhandOrder.noListingDescription') }}</text>
          <text v-if="listingImagesChanged(previousCheckoutListing, offerReviewListing)" class="v2-sh-order__meta">{{ t('mini.secondhandOrder.checkoutImagesChanged') }}</text>
          <ListingDisclosure v-if="listingDisclosureChanged(previousCheckoutListing, offerReviewListing)" :disclosure="previousCheckoutListing.disclosure" />
        </view>
        <text class="v2-sh-order__meta">{{ t('mini.secondhandV2.offerFormHint', { price: priceText(offerReviewListing.priceAmountMinor) }) }}</text>
        <input v-model="offerAmountYuan" placeholder-class="feige-ph" cursor-spacing="20" class="v2-sh-order__input" type="digit"
               :placeholder="t('mini.secondhandV2.offerAmountPlaceholder')" />
        <textarea v-model="offerMessage" placeholder-class="feige-ph" cursor-spacing="20" class="v2-sh-order__report-detail" maxlength="200"
                  :placeholder="t('mini.secondhandV2.offerMessagePlaceholder')" />
        <button class="v2-sh-order__report-submit" :disabled="offerSubmitting" @tap="submitOffer">
          {{ offerSubmitting ? t('mini.common.processing') : t('mini.secondhandV2.offerSubmit') }}
        </button>
      </view>
    </FeigeBottomSheet>

    <FeigeBottomSheet :visible="listingReportOpen" :title="t('mini.tpl.report-this-content')" @close="closeListingReport">
      <template v-if="listingReportReason === null">
        <view
          v-for="item in REPORT_REASONS"
          :key="item.value"
          class="feige-sheet__item"
          @tap="listingReportReason = item.value"
        >
          <view class="feige-i feige-i-flag-red feige-sheet__icon" />
          <text class="feige-sheet__label">{{ reasonText(item.value) }}</text>
        </view>
      </template>
      <template v-else>
        <text class="v2-sh-order__report-confirm-text">{{ t('mini.tpl.report') }}{{ listingReportReasonLabel }}{{ t('mini.tpl.for-this-content-the-platform-will-verify-after-') }}</text>
        <textarea v-model="listingReportDetail" placeholder-class="feige-ph"
          cursor-spacing="20"
          class="v2-sh-order__report-detail"
          :maxlength="REPORT_DETAIL_MAX_CODEPOINTS"
          :placeholder="t('mini.feed.reportDetailPlaceholder')"
        />
        <text class="v2-sh-order__report-detail-count">{{ listingReportDetailCount }}/{{ REPORT_DETAIL_MAX_CODEPOINTS }}</text>
        <button class="v2-sh-order__report-submit" :disabled="listingReportSubmitting" @tap="submitListingReport">{{ listingReportSubmitting ? t('mini.common.processing') : t('mini.tpl.submit-report') }}</button>
      </template>
    </FeigeBottomSheet>
  </view>
  </LowcodeShell>
</template>

<script setup lang="ts">
import { useFontScale } from '../../shared/theme'
import { requestSubscribe } from '../../shared/subscribe'

/**
 * V2 平行实现：二手交易页（发现/我买的/我卖的 + 下单视图）。
 * 契约约束：
 *  - 下单 amountMinor 必须等于商品价，服务端不信任客户端价格；
 *  - 下单/退款是资金写操作，api 模块已关掉静默重试（失败立刻反馈，不伪装成功）；
 *  - 买家确认收货不直接放款，放款由卖家 complete 触发 ESCROW_RELEASE 结算命令；
 *  - 待支付订单走 POST /orders/{id}/pay 建支付意图（PaymentOrder 视图）：渠道未装配 503
 *    CAPABILITY_NOT_CONFIGURED 时如实提示"支付渠道未开通"，不伪装成功；
 *  - 契约无"买家取消未支付订单"端点，未支付订单的退出路径是等待超时关单（服务端责任）；
 *  - 动作可操作性全部来自服务端返回的订单状态（state/escrowReleased/refundId），客户端不做本地裁决。
 */
import { computed, onMounted, onUnmounted, reactive, ref, shallowRef, watch } from 'vue'
import LowcodeShell from '../../lowcode/render/LowcodeShell.vue'
import Taro, { useShareAppMessage } from '@tarojs/taro'
import { copyFailureHint, copyText } from '../../shared/clipboard'
import { dedupeToast, feigeToast } from '../../shared/toast'
import { generateIdempotencyKey, V2ApiError } from '../../services/api/client'
import { addFavoriteItem, createDmConversation, createFavoriteFolder, getMediaDownloadUrl, listFavoriteFolders } from '../../services/api/content'
import { me as fetchCurrentUser } from '../../services/api/identity'
import {
  TRADE_PATHS,
  cancelSecondhandOrder,
  approveSecondhandRefund,
  confirmSecondhandOrder,
  confirmSecondhandListingOnSale,
  createListingComment,
  createSecondhandOrder,
  acceptSecondhandOffer,
  cancelSecondhandOffer,
  createSecondhandOffer,
  listMySecondhandOffers,
  listReceivedSecondhandOffers,
  rejectSecondhandOffer,
  deleteListingComment,
  getListing,
  getSellerSummary,
  getSecondhandOrder,
  getCurrentSecondhandOrderTerms,
  getSecondhandCheckoutQuote,
  getSecondhandRestockSubscription,
  setSecondhandRestockSubscription,
  getSecondhandPriceDropSubscription,
  setSecondhandPriceDropSubscription,
  getMySecondhandListingAppeal,
  submitSecondhandListingAppeal,
  getSecondhandOrderTerms,
  getSecondhandOrderTimeline,
  getWantState,
  listListingComments,
  listListings,
  listSecondhandCampuses,
  listMyListings,
  markSecondhandListingSoldOffline,
  listSecondhandOrders,
  listUserListings,
  openSecondhandArbitration,
  submitSecondhandArbitrationEvidence,
  removeSecondhandListing,
  requestSecondhandRefund,
  rejectSecondhandRefund,
  withdrawSecondhandRefund,
  returnSecondhandGoods,
  shipSecondhandOrder,
  completeSecondhandOrder,
  paySecondhandOrder,
  rateSecondhandOrder,
  reportListing,
  listSecondhandOrderRatings,
  unwantListing,
  wantListing,
  relistSecondhandListing,
  getSecondhandCategoryDisclosureTemplates,
  getPublishPolicy,
  deleteSecondhandListing,
  inquireSellerListing,
  followSeller,
  unfollowSeller,
  getSellerFollowState,
} from '../../services/api/trade'
import type { AddressBookEntry, PaymentOrder, SecondhandListing, SecondhandListingAppeal, SecondhandListingComment, SecondhandOffer, SecondhandOrder, SecondhandOrderTimelineEntry, SecondhandSellerSummary, SecondhandTransactionRating, SecondhandWantState, SecondhandSort } from '../../services/api/trade'
import type { MyListingState, SecondhandCampus, SecondhandOrderAgreementTerm, SecondhandOrderTermsResponse, SecondhandRestockSubscription } from '../../services/api/trade'
import type { SecondhandPriceDropSubscription } from '../../services/api/trade'
import { currentIdentityGeneration, onTokensLifecycle } from '../../services/api/client'
import { agreementImageSources } from '../../shared/agreement-image'
import { recoverLatestPayment, paymentOutcomeText, runPaymentFlow } from '../../payments/payment-flow'
import { errorTextOf, formatDateTime, describePageError, relativeTimeCn, type PageErrorKind, type PagePhase } from '../../pages/shared/page-utils'
import { REPORT_REASONS, reportReasonLabel as reasonText, type ReportReasonValue } from '../../pages/shared/report-reasons'
import { isReportInCooldown, markReportSubmitted } from '../../pages/shared/report-guard'
import { uploadMediaFile } from '../../services/api/media'
import FeigeErrorPhase from '../../pages/shared/FeigeErrorPhase.vue'
import FeigeEmpty from '../../pages/shared/FeigeEmpty.vue'
import FeigeImage from '../../pages/shared/FeigeImage.vue'
import FeigeLoading from '../../pages/shared/FeigeLoading.vue'
import FeigeTopbar from '../../pages/shared/FeigeTopbar.vue'
import MarketCampaignBanner from '../secondhand-campaign/MarketCampaignBanner.vue'
import FeigeAddressPicker from '../../pages/shared/FeigeAddressPicker.vue'
import FeigeBottomSheet from '../../pages/shared/FeigeBottomSheet.vue'
import ListingDisclosure from './ListingDisclosure.vue'
import OrderHandoff from './OrderHandoff.vue'
import MeetingPlacePicker from './MeetingPlacePicker.vue'
import OrderMeetingDetails from './OrderMeetingDetails.vue'
import type { SecondhandMeetingSelection } from '../../services/api/secondhand-meeting'
// 方向 A：商品分享海报——与 feed 帖子海报共用同一组绘制原语/保存流程（shared/poster/）
import {
  POSTER_H,
  POSTER_W,
  paintBrandHeader,
  paintQrFallbackText,
  paintQrGuide,
  paintQrMatrix,
  posterPriceYuan,
  posterQrY,
  wrapPosterBody,
  type PosterCtx,
} from '../../shared/poster/poster-shared'
import { downloadH5Poster, saveWeappCanvasPoster } from '../../shared/poster/poster-save'
import { downloadWeappPosterImage } from '../../shared/poster/poster-images'
import { buildShareLink } from '../../shared/share-link'
import {
  SECONDHAND_ORDER_STATE_KEYS,
  SECONDHAND_LISTING_STATE_KEYS,
  SECONDHAND_DELIVERY_KEYS,
  secondhandLabelOf,
  payoutHoldTextOf,
  evidenceDeadlineTextOf,
  paymentDeadlineTextOf,
  shipmentDeadlineTextOf,
  autoReleaseTextOf,
  ratingDeadlineTextOf,
} from '../../shared/secondhand-order'
import { useMiniI18n } from '../../i18n'
import { usePageTitle } from '../../shared/use-page-title'

// weapp 无全局 DOM：字号令牌经 page-meta page-style 注入页面根节点（H5 由 theme.ts 写 documentElement）
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { t } = useMiniI18n()
usePageTitle('mini.page.secondhandOrder')
// H5 的 tabBar 悬浮在页面视口之上（weapp 原生 tabBar 在页面区外）：粘性栏需抬高一个 tabBar 高度
const isH5 = process.env.TARO_ENV === 'h5'
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

const PAGE_LIMIT = 20

/** 校园高频闲置品类的快捷搜索词。 */
const QUICK_KEYWORDS = [t('mini.tpl.textbook'), t('mini.tpl.bicycle'), t('mini.tpl.e-bike'), t('mini.tpl.desk-lamp'), t('mini.tpl.cable'), t('mini.tpl.hair-dryer'), t('mini.tpl.basketball'), t('mini.tpl.umbrella')] as const

const TABS = [
  { key: 'DISCOVER', get label() { return t('mini.enums.data.discover') } },
  { key: 'BUYER', label: t('mini.tpl.bought') },
  { key: 'SELLER', label: t('mini.tpl.sold') },
  { key: 'MINE', get label() { return t('mini.enums.data.my-listings') } },
] as const
type TabKey = (typeof TABS)[number]['key']

const listingStateLabel = (code: string, unknownFallback = code): string =>
  secondhandLabelOf(SECONDHAND_LISTING_STATE_KEYS, code, t) || unknownFallback

function listingStatusText(listing: SecondhandListing, fallback?: string): string {
  if (listing.takedownAt) return t('mini.secondhandOrder.takedownStatus')
  if (listing.saleExpiredAt) return t('mini.secondhandOrder.saleExpired')
  if (listing.soldOfflineAt) return t('mini.secondhandOrder.soldOffline')
  return listingStateLabel(listing.state, fallback)
}

const orderStateLabel = (code: string): string =>
  secondhandLabelOf(SECONDHAND_ORDER_STATE_KEYS, code, t) || code
const deliveryModeLabel = (code: string): string =>
  secondhandLabelOf(SECONDHAND_DELIVERY_KEYS, code, t) || code

const CONDITION_LABELS: Record<string, string> = {
  get NEW() { return t('mini.enums.data.brand-new') },
  get LIKE_NEW() { return t('mini.enums.data.like-new') },
  get GOOD() { return t('mini.enums.data.minor-wear') },
  get FAIR() { return t('mini.enums.data.visible-wear') },
  get BROKEN() { return t('mini.enums.data.needs-repair') },
}

const DELIVERY_MODES = [
  { value: 'CAMPUS_PICKUP', get label() { return deliveryModeLabel('CAMPUS_PICKUP') } },
  { value: 'EXPRESS', get label() { return deliveryModeLabel('EXPRESS') } },
  { value: 'IN_PERSON', get label() { return deliveryModeLabel('IN_PERSON') } },
  // 跑腿送达（2026-11-09）：卖家先在这笔订单上叫了跑腿，骑手送到买家手上。
  // 服务端有闸门：本单上没有已收款的跑腿单时这一档会被 409 拒绝，前端不预判、只如实报错。
  { value: 'ERRAND', get label() { return deliveryModeLabel('ERRAND') } },
] as const
const FREE_GIFT_DELIVERY_MODES = DELIVERY_MODES.filter(mode =>
  mode.value === 'CAMPUS_PICKUP' || mode.value === 'IN_PERSON',
)
function deliveryModesFor(order: SecondhandOrder): typeof DELIVERY_MODES | typeof FREE_GIFT_DELIVERY_MODES {
  return order.freeGift ? FREE_GIFT_DELIVERY_MODES : DELIVERY_MODES
}

const CLAIM_TYPES = [
  { value: 'REFUND_FOR_ME', label: t('mini.tpl.refund-to-me') },
  { value: 'REFUND_FOR_SELLER', label: t('mini.tpl.refund-to-seller') },
  { value: 'SPLIT', label: t('mini.tpl.split-refund') },
  { value: 'COMPENSATION', label: t('mini.tpl.compensation') },
] as const

/** 契约 SecondhandRefundReason 的展示名（六值全量映射，默认 CHANGE_MIND）。 */
const REFUND_REASONS = [
  { value: 'NOT_AS_DESCRIBED', label: t('mini.tpl.not-as-described') },
  { value: 'DAMAGED', label: t('mini.tpl.item-damaged') },
  { value: 'NOT_RECEIVED', label: t('mini.tpl.item-not-received') },
  { value: 'CHANGE_MIND', label: t('mini.tpl.no-longer-wanted') },
  { value: 'SELLER_CANCEL', label: t('mini.tpl.seller-cancelled') },
  { value: 'OTHER', get label() { return t('mini.enums.data.other') } },
] as const

/** PaymentOrder.status 契约枚举的展示名（未识别值原样展示，不发明）。 */
const PAY_STATUS_LABELS: Record<string, string> = {
  get CREATED() { return t('mini.enums.data.created') },
  get PAYING() { return t('mini.enums.data.paying') },
  get SUCCEEDED() { return t('mini.enums.data.payment-succeeded') },
  get FAILED() { return t('mini.enums.data.payment-failed') },
  get CLOSED() { return t('mini.enums.data.closed-2') },
  get REFUNDED() { return t('mini.enums.data.refunded') },
  get PARTIAL_REFUNDED() { return t('mini.enums.data.partial-refund') },
}

/** PaymentOrder.channel 契约枚举的展示名（TIANQUE 无既定中文名，原样展示）。 */
const PAY_CHANNEL_LABELS: Record<string, string> = {
  get WECHAT() { return t('mini.enums.data.wechat-pay') },
  get WALLET() { return t('mini.enums.data.wallet-balance') },
  get OFFLINE() { return t('mini.enums.data.offline-payment') },
}

const state = ref<PagePhase>('success')
const errorText = ref('')
const errorKind = ref<PageErrorKind>('error')
const feedback = ref('')
const actionOk = ref(false)
const feedbackOrderId = ref('')
const paymentSupportReason = ref<'payment' | 'refund' | null>(null)

const view = ref<'tabs' | 'listing'>('tabs')
const activeTab = ref<TabKey>('DISCOVER')

/** 页内顶栏标题：列表浏览按当前 tab，商品/订单详情态显示详情。 */
const topbarTitle = computed(() => {
  if (view.value === 'listing') return t('mini.tpl.product-detail')
  const tab = TABS.find((t) => t.key === activeTab.value)
  return tab?.key === 'DISCOVER' ? t('mini.tpl.secondhand-market') : (tab?.label ?? t('mini.tpl.secondhand-orders'))
})

// 列表数据（游标翻页）
const keyword = ref('')
const listings = ref<SecondhandListing[]>([])
const listingsCursor = ref<string | null>(null)
const listingsMore = ref(false)
const listingsLoadingMore = ref(false)
const listingsError = ref('')

const buyerOrders = ref<SecondhandOrder[]>([])
const sellerOrders = ref<SecondhandOrder[]>([])
const ordersCursor = ref<string | null>(null)
const ordersMore = ref(false)
const ordersLoadingMore = ref(false)
const ordersError = ref('')

// 我的在售（卖家自助管理；契约 GET /listings/mine 含 REMOVED/SOLD 终态）
const mineListings = ref<SecondhandListing[]>([])
const mineCursor = ref<string | null>(null)
const mineMore = ref(false)
const mineLoadingMore = ref(false)
const mineError = ref('')
const pendingListingId = ref('')

// 下单视图（发现列表点入或路由直达）
const viewingListing = ref<SecondhandListing | null>(null)
const meetingSelection = ref<SecondhandMeetingSelection>()
const activeOrder = ref<SecondhandOrder | null>(null)
const restockListing = computed(() => {
  const listing = viewingListing.value
  return !activeOrder.value && listing && (listing.state === 'LOCKED' || listing.state === 'ON_SALE') && !listing.anonymous
    && !isViewingOwnListing(listing) ? listing.id : ''
})
const restockState = ref<SecondhandRestockSubscription | null>(null)
const restockError = ref('')
const restockBusy = ref(false)
const restockIdentity = ref(currentIdentityGeneration())
const stopRestockIdentity = onTokensLifecycle(() => { restockIdentity.value = currentIdentityGeneration() })
onUnmounted(() => { restockGeneration++; stopRestockIdentity() })
let restockGeneration = 0

watch(() => restockState.value?.exclusiveUntil, (until, _, onCleanup) => {
  if (!until) return
  const timer = setTimeout(() => {
    const current = restockState.value
    if (current?.exclusiveUntil !== until) return
    restockState.value = { ...current, exclusiveUntil: null, canSubscribe: false }
    void loadRestockSubscription()
  }, Math.max(15_000, Date.parse(until) - Date.now()))
  onCleanup(() => clearTimeout(timer))
})

async function loadRestockSubscription(): Promise<void> {
  const listingId = restockListing.value
  if (!listingId || restockBusy.value) return
  const identity = currentIdentityGeneration()
  const generation = restockGeneration
  restockBusy.value = true
  restockError.value = ''
  try {
    const state = await getSecondhandRestockSubscription(listingId)
    if (generation === restockGeneration && identity === currentIdentityGeneration()) restockState.value = state
  } catch (error) {
    if (generation === restockGeneration && identity === currentIdentityGeneration()) {
      restockError.value = errorTextOf(error, t('mini.secondhandOrder.restockFailed'))
    }
  } finally {
    if (generation === restockGeneration) restockBusy.value = false
  }
}

async function toggleRestockSubscription(): Promise<void> {
  const listingId = restockListing.value
  const state = restockState.value
  if (!listingId || !state || restockBusy.value) return
  const identity = currentIdentityGeneration()
  const generation = restockGeneration
  restockBusy.value = true
  restockError.value = ''
  try {
    const saved = await setSecondhandRestockSubscription(listingId, !state.subscribed)
    if (generation === restockGeneration && identity === currentIdentityGeneration()) restockState.value = saved
  } catch (error) {
    if (generation === restockGeneration && identity === currentIdentityGeneration()) {
      restockError.value = errorTextOf(error, t('mini.secondhandOrder.restockFailed'))
    }
  } finally {
    if (generation === restockGeneration) restockBusy.value = false
  }
}

watch([restockListing, restockIdentity], () => {
  restockGeneration++
  restockState.value = null
  restockError.value = ''
  restockBusy.value = false
  if (restockListing.value) void loadRestockSubscription()
}, { flush: 'sync' })

const priceDropListing = computed(() => {
  const listing = viewingListing.value
  return !activeOrder.value && listing?.state === 'ON_SALE' && !listing.anonymous
    && !isViewingOwnListing(listing) ? listing.id : ''
})
const priceDropState = ref<SecondhandPriceDropSubscription | null>(null)
const priceDropError = ref('')
const priceDropBusy = ref(false)
let priceDropGeneration = 0

async function loadPriceDropSubscription(): Promise<void> {
  const listingId = priceDropListing.value
  if (!listingId || priceDropBusy.value) return
  const identity = currentIdentityGeneration()
  const generation = priceDropGeneration
  priceDropBusy.value = true
  priceDropError.value = ''
  try {
    const state = await getSecondhandPriceDropSubscription(listingId)
    if (generation === priceDropGeneration && identity === currentIdentityGeneration()) priceDropState.value = state
  } catch (error) {
    if (generation === priceDropGeneration && identity === currentIdentityGeneration()) {
      priceDropError.value = errorTextOf(error, t('mini.secondhandOrder.priceDropFailed'))
    }
  } finally {
    if (generation === priceDropGeneration) priceDropBusy.value = false
  }
}

async function togglePriceDropSubscription(): Promise<void> {
  const listingId = priceDropListing.value
  const state = priceDropState.value
  if (!listingId || !state || priceDropBusy.value) return
  const identity = currentIdentityGeneration()
  const generation = priceDropGeneration
  priceDropBusy.value = true
  priceDropError.value = ''
  try {
    const saved = await setSecondhandPriceDropSubscription(listingId, !state.subscribed)
    if (generation === priceDropGeneration && identity === currentIdentityGeneration()) priceDropState.value = saved
  } catch (error) {
    if (generation === priceDropGeneration && identity === currentIdentityGeneration()) {
      priceDropError.value = errorTextOf(error, t('mini.secondhandOrder.priceDropFailed'))
    }
  } finally {
    if (generation === priceDropGeneration) priceDropBusy.value = false
  }
}

watch([priceDropListing, restockIdentity], () => {
  priceDropGeneration++
  priceDropState.value = null
  priceDropError.value = ''
  priceDropBusy.value = false
  if (priceDropListing.value) void loadPriceDropSubscription()
}, { flush: 'sync' })
const checkoutTerms = ref<SecondhandOrderAgreementTerm[]>([])
const checkoutTermsPhase = ref<'idle' | 'loading' | 'ready' | 'error'>('idle')
const acceptedTermIds = ref<string[]>([])
const historicalTerms = ref<SecondhandOrderAgreementTerm[]>([])
const sellerPublication = ref<SecondhandOrderTermsResponse['sellerPublication']>()
const historicalListing = ref<Awaited<ReturnType<typeof getSecondhandOrderTerms>>['listingSnapshot']>()
const historicalListingImages = computed(() => (historicalListing.value?.images ?? [])
  .flatMap((image) => image.url ? [{ mediaId: image.mediaId, url: image.url, position: image.position }] : []))
const historicalTermsPhase = ref<'idle' | 'loading' | 'ready' | 'error'>('idle')
const expandedTermId = ref('')
const previousCheckoutListing = ref<SecondhandListing | null>(null)
let checkoutTermsRequest: Promise<boolean> | null = null

function toggleTerm(revisionId: string): void {
  expandedTermId.value = expandedTermId.value === revisionId ? '' : revisionId
}

function setTermConsent(revisionId: string, event: { detail: { value: string[] } }): void {
  if (pendingOrderId.value || checkoutTermsPhase.value !== 'ready') return
  const remaining = acceptedTermIds.value.filter((id) => id !== revisionId)
  acceptedTermIds.value = event.detail.value.includes(revisionId) ? [...remaining, revisionId] : remaining
}

function reloadCheckoutTerms(): Promise<boolean> {
  if (checkoutTermsRequest) return checkoutTermsRequest
  const listingId = viewingListing.value?.id
  const identity = currentIdentityGeneration()
  checkoutTermsPhase.value = 'loading'
  checkoutTermsRequest = (async () => {
    try {
      const response = await getCurrentSecondhandOrderTerms()
      if (viewingListing.value?.id !== listingId || identity !== currentIdentityGeneration()) return false
      checkoutTerms.value = response.terms
      acceptedTermIds.value = acceptedTermIds.value.filter((id) =>
        response.terms.some((term) => term.revisionId === id && term.explicitConsentRequired))
      checkoutTermsPhase.value = 'ready'
      return true
    } catch {
      if (viewingListing.value?.id === listingId && identity === currentIdentityGeneration()) {
        checkoutTerms.value = []
        acceptedTermIds.value = []
        checkoutTermsPhase.value = 'error'
      }
      return false
    }
  })().finally(() => {
    checkoutTermsRequest = null
    if (viewingListing.value?.id && !activeOrder.value
      && (viewingListing.value.id !== listingId || identity !== currentIdentityGeneration())) {
      void reloadCheckoutTerms()
    }
  })
  return checkoutTermsRequest
}

watch([() => viewingListing.value?.id, restockIdentity], ([listingId]) => {
  meetingSelection.value = undefined
  previousCheckoutListing.value = null
  checkoutTerms.value = []
  acceptedTermIds.value = []
  expandedTermId.value = ''
  checkoutTermsPhase.value = 'idle'
  if (listingId) void reloadCheckoutTerms()
})

async function loadHistoricalTerms(orderId: string): Promise<void> {
  if (historicalTermsPhase.value === 'loading') return
  const identity = currentIdentityGeneration()
  historicalTermsPhase.value = 'loading'
  historicalListing.value = undefined
  historicalTerms.value = []
  sellerPublication.value = undefined
  try {
    const response = await getSecondhandOrderTerms(orderId)
    if (activeOrder.value?.id !== orderId || identity !== currentIdentityGeneration()) return
    historicalTerms.value = response.terms
    sellerPublication.value = response.sellerPublication
    historicalListing.value = response.listingSnapshot
    historicalTermsPhase.value = 'ready'
  } catch {
    if (activeOrder.value?.id === orderId && identity === currentIdentityGeneration()) historicalTermsPhase.value = 'error'
  }
}

function previewHistoricalListingImage(current: string): void {
  void Taro.previewImage({ current, urls: historicalListingImages.value.map((image) => image.url) })
}
/** M3：订单状态轨迹（当事人可见、服务端已脱敏）；随 activeOrder 变化重拉。 */
const timelineEntries = ref<SecondhandOrderTimelineEntry[]>([])
const timelinePhase = ref<'idle' | 'loading' | 'success' | 'error'>('idle')

let timelineRequest = 0
async function loadOrderTimeline(orderId: string, fresh = false): Promise<void> {
  const identity = currentIdentityGeneration()
  const generation = ++timelineRequest
  const current = () => activeOrder.value?.id === orderId && identity === currentIdentityGeneration()
    && generation === timelineRequest
  timelinePhase.value = 'loading'
  timelineEntries.value = []
  try {
    const response = await (fresh
      ? getSecondhandOrderTimeline(orderId, { skipCache: true })
      : getSecondhandOrderTimeline(orderId))
    if (!current()) return
    timelineEntries.value = response.items
    timelinePhase.value = 'success'
  } catch {
    if (!current()) return
    timelinePhase.value = 'error'
  }
}

watch([() => activeOrder.value?.id, restockIdentity], ([orderId]) => {
  historicalTerms.value = []
  sellerPublication.value = undefined
  historicalListing.value = undefined
  historicalTermsPhase.value = 'idle'
  expandedTermId.value = ''
  if (orderId) {
    void loadOrderTimeline(orderId)
  } else {
    timelineEntries.value = []
    timelinePhase.value = 'idle'
  }
})
const paymentOrder = ref<PaymentOrder | null>(null)
const pickupAddress = ref('')
const remark = ref('')
// ---------- 二手议价（V131）：我的有效报价 / 卖家收到的同商品报价 ----------
const myOffer = ref<SecondhandOffer | null>(null)
const receivedOffers = ref<SecondhandOffer[]>([])
const offerSheetOpen = ref(false)
const offerReviewListing = ref<SecondhandListing | null>(null)
const offerAmountYuan = ref('')
const offerMessage = ref('')
const offerSubmitting = ref(false)
// 接受/拒绝/取消报价在途闸：与报价列表 busyId 同口径，同一报价在响应返回前连点只发一次，避免并发重复成交/撤销
const offerActionBusyId = ref('')
// 删评论在途闸：确认弹窗后响应返回前连点只发一次 deleteListingComment，避免并发重复删除
const commentDeletingId = ref('')
function matchesOfferVersion(offer: SecondhandOffer, listing: SecondhandListing | null): boolean {
  return !!listing && offer.listingId === listing.id && offer.listingVersion != null
    && offer.listingVersion === listing.version
}

const staleOffer = computed(() => !!myOffer.value && !matchesOfferVersion(myOffer.value, viewingListing.value))
const acceptedOffer = computed(() => !staleOffer.value && myOffer.value?.state === 'ACCEPTED' ? myOffer.value : null)

watch(() => acceptedOffer.value?.expiresAt, (until, _, onCleanup) => {
  if (!until) return
  const timer = setTimeout(() => {
    const listing = viewingListing.value
    if (listing && acceptedOffer.value?.expiresAt === until) void loadListingOffers(listing)
  }, Math.max(15_000, Date.parse(until) - Date.now()))
  onCleanup(() => clearTimeout(timer))
})
const isFreeGiftListing = computed(() => viewingListing.value?.priceAmountMinor === 0)
const effectiveOrderPriceMinor = computed(() => acceptedOffer.value?.amountMinor
  ?? viewingListing.value?.priceAmountMinor ?? 0)
const effectiveOrderCurrency = computed(() => acceptedOffer.value?.currency
  ?? viewingListing.value?.currency ?? 'CNY')

/**
 * 当前商品的还价状态条是否成立（P0-1 修复）：只认服务端仍有效（PENDING/ACCEPTED）的报价——
 * 取消/拒绝/过期不属于有效还价，不再渲染也不挡再报价入口。
 */
const hasActiveOffer = computed(() =>
  myOffer.value !== null && !staleOffer.value
  && (myOffer.value.state === 'PENDING' || myOffer.value.state === 'ACCEPTED'))

let listingOffersGeneration = 0
watch(restockIdentity, () => {
  listingOffersGeneration++
  offerSheetOpen.value = false
  offerReviewListing.value = null
  myOffer.value = null
  receivedOffers.value = []
  if (viewingListing.value && !activeOrder.value) void loadListingOffers(viewingListing.value)
})

/** 当前商品的有效还价（买家视角）与待处理报价（卖家视角）；失败静默，不影响商品详情。 */
async function loadListingOffers(listing: SecondhandListing): Promise<void> {
  const generation = ++listingOffersGeneration
  const identity = currentIdentityGeneration()
  const isCurrent = () => generation === listingOffersGeneration
    && identity === currentIdentityGeneration() && viewingListing.value?.id === listing.id
  myOffer.value = null
  receivedOffers.value = []
  if (listing.priceAmountMinor === 0) return
  try {
    if (isViewingOwnListing(listing)) {
      const received = await listReceivedSecondhandOffers({ state: 'PENDING', limit: 50 })
      if (!isCurrent()) return
      receivedOffers.value = received.items.filter((offer) => offer.listingId === listing.id)
    } else {
      const result = await listMySecondhandOffers({ listingId: listing.id, limit: 1 })
      if (!isCurrent()) return
      myOffer.value = result.items.find((offer) => offer.listingId === listing.id
        && (offer.state === 'PENDING' || offer.state === 'ACCEPTED')) ?? null
    }
  } catch {
    // 商品资料仍可浏览。报价失败后可通过重新进入详情恢复。
  }
}

function openOfferSheet(): void {
  if (isFreeGiftListing.value) return
  if (!viewingListing.value || hasActiveOffer.value) return
  offerReviewListing.value = viewingListing.value
  offerAmountYuan.value = ''
  offerMessage.value = ''
  offerSheetOpen.value = true
}

function offerMinorFromInput(): number {
  const yuan = offerAmountYuan.value.trim()
  if (!/^\d+(\.\d{1,2})?$/.test(yuan)) return 0
  const parts = yuan.split('.')
  return Number(parts[0]) * 100 + Number((parts[1] ?? '').padEnd(2, '0'))
}

async function refreshOfferDisclosure(listing: SecondhandListing, identity: number): Promise<void> {
  const message = t('mini.secondhandOrder.offerListingChanged')
  await refreshCheckoutAfterPriceChange(listing, identity, message)
  if (identity !== currentIdentityGeneration() || viewingListing.value?.id !== listing.id) return
  offerSheetOpen.value = false
  offerReviewListing.value = null
  feigeToast(message)
}

async function submitOffer(): Promise<void> {
  const listing = offerReviewListing.value
  if (!offerSheetOpen.value || !listing || viewingListing.value?.id !== listing.id || offerSubmitting.value) return
  const identity = currentIdentityGeneration()
  if (listing.version == null || listing.version !== viewingListing.value.version) {
    await refreshOfferDisclosure(listing, identity)
    return
  }
  const amountMinor = offerMinorFromInput()
  if (amountMinor <= 0 || amountMinor >= listing.priceAmountMinor) {
    feigeToast(t('mini.secondhandV2.offerAmountInvalid'))
    return
  }
  offerSubmitting.value = true
  try {
    const submitted = await createSecondhandOffer(listing.id, {
      listingVersion: listing.version, amountMinor,
      currency: listing.currency,
      ...(offerMessage.value.trim() ? { message: offerMessage.value.trim() } : {}),
    })
    if (identity !== currentIdentityGeneration() || viewingListing.value?.id !== listing.id) return
    myOffer.value = submitted
    offerSheetOpen.value = false
    feigeToast(t('mini.secondhandV2.offerSubmitted'))
  } catch (cause) {
    if (identity !== currentIdentityGeneration() || viewingListing.value?.id !== listing.id) return
    if (cause instanceof V2ApiError && cause.code === 'OPTIMISTIC_LOCK_CONFLICT') {
      await refreshOfferDisclosure(listing, identity)
      return
    }
    feigeToast(errorTextOf(cause, t('mini.secondhandV2.offerSubmitFailed')))
  } finally {
    offerSubmitting.value = false
  }
}

async function cancelMyOffer(): Promise<void> {
  if (!myOffer.value || offerActionBusyId.value) return
  offerActionBusyId.value = myOffer.value.id
  try {
    const cancelled = await cancelSecondhandOffer(myOffer.value.id)
    // P0-1 修复（2026-11-06）：撤销是终态事实，把 CANCELLED 写回 myOffer 曾让状态条
    // 渲染"报价已通过"且再报价入口永久消失。撤销成功 = 本商品无有效还价：清空状态条、
    // 恢复再报价入口；服务端事实（CANCELLED）以 toast 口径反馈。
    void cancelled
    myOffer.value = null
    feigeToast(t('mini.secondhandV2.offerCancelled'))
  } catch (cause) {
    feigeToast(errorTextOf(cause, t('mini.secondhandV2.offerActionFailed')))
  } finally {
    offerActionBusyId.value = ''
  }
}

async function acceptOfferAction(offer: SecondhandOffer): Promise<void> {
  const listing = viewingListing.value
  if (offerActionBusyId.value || !listing || !matchesOfferVersion(offer, listing)) return
  const identity = currentIdentityGeneration()
  offerActionBusyId.value = offer.id
  try {
    const accepted = await acceptSecondhandOffer(offer.id)
    if (identity !== currentIdentityGeneration() || viewingListing.value?.id !== listing.id) return
    receivedOffers.value = receivedOffers.value.filter((item) => item.id !== accepted.id)
    feigeToast(t('mini.secondhandV2.offerAcceptedToast'))
  } catch (cause) {
    if (identity !== currentIdentityGeneration() || viewingListing.value?.id !== listing.id) return
    if (cause instanceof V2ApiError && cause.code === 'OPTIMISTIC_LOCK_CONFLICT') {
      await refreshOfferDisclosure(listing, identity)
      return
    }
    feigeToast(errorTextOf(cause, t('mini.secondhandV2.offerActionFailed')))
  } finally {
    offerActionBusyId.value = ''
  }
}

async function rejectOfferAction(offer: SecondhandOffer): Promise<void> {
  if (offerActionBusyId.value) return
  offerActionBusyId.value = offer.id
  try {
    await rejectSecondhandOffer(offer.id)
    receivedOffers.value = receivedOffers.value.filter((item) => item.id !== offer.id)
    feigeToast(t('mini.secondhandV2.offerRejectedToast'))
  } catch (cause) {
    feigeToast(errorTextOf(cause, t('mini.secondhandV2.offerActionFailed')))
  } finally {
    offerActionBusyId.value = ''
  }
}
/** 地址簿选择器（V70）：自取地点支持从常用地址带入，选中即触达 lastUsedAt（组件内处理）。 */
const addressPickerVisible = ref(false)

/**
 * 微信转发卡片（二手商品详情视图）：卡片标题=商品标题，落地路径=listingId 直达；
 * 列表/订单视图未进入商品详情时回落到闲置市场页根路径。
 *
 * 分享图不带：商品图走 /media/{id}/download-url 现签短时效签名 URL（分钟级 TTL，
 * 且需登录态换签），不是长期公开 URL——写进 imageUrl 会在接收方打开卡片时失效，
 * 由平台用默认页面截图兜底（与 feed/content-detail 转发同一口径，lowcode 页注释同判）。
 */
useShareAppMessage?.(() => {
  const listing = viewingListing.value
  if (!listing) {
    return { title: t('mini.tpl.secondhand-market'), path: '/v2/pages-trade/secondhand-order/index' }
  }
  return {
    title: (listing.title || t('mini.tpl.secondhand-market')).slice(0, 40),
    path: `/v2/pages-trade/secondhand-order/index?listingId=${listing.id}`,
  }
})

// ---------- 方向 A：商品分享海报（在售详情"生成海报"入口，对标闲鱼商品海报） ----------
// 版式：品牌头 + 主图 + 价格(#ef4444 同 .feige-price) + 标题 + 卖家 + 二维码。
// 主图 = viewingMediaUrls 首图（现签短时效直链）：weapp 先 downloadFile 落临时路径再
// canvas.createImage；H5 远程图可能污染画布 → toDataURL 抛错时降级重绘无主图版。
// 二维码内容 = 本商品 H5 落地链接；未注入 TARO_APP_H5_ORIGIN → 码区降级文案，不伪造。
const isWeapp = process.env.TARO_ENV === 'weapp'
const posterSheetOpen = ref(false)
const listingPosterDataUrl = ref('')

/** weapp canvas 节点扩展形状（createImage 是 canvas 2d 节点方法，TS DOM 类型没有）。 */
type WeappPosterCanvasNode = {
  width: number
  height: number
  getContext: (t: '2d') => PosterCtx
  createImage?: () => { onload: () => void; onerror: () => void; src: string; width: number; height: number }
}

/** 可绘制图片的最小形状（weapp Image / H5 HTMLImageElement 都有 width/height）。 */
type PosterCoverImage = { width: number; height: number }

function closeListingPoster(): void {
  posterSheetOpen.value = false
}

// ---------- 举报商品向导（#12）：原因分类 → 确认+补充说明 → 提交 ----------
// 端点已接线：POST /api/v2/secondhand/listings/{id}/reports（举报领域 LISTING 目标，与帖子/评论同口径：
// insertIfNew 去重合并 + 幂等键 + 可见性闸）。提交成功接本地冷却守卫，失败如实 toast。
const listingReportOpen = ref(false)
const listingReportReason = ref<ReportReasonValue | null>(null)
const listingReportDetail = ref('')
/** 补充说明码点上限：与帖子/评论举报同口径（契约 ReportCreateRequest.detail 500 码点）。 */
const REPORT_DETAIL_MAX_CODEPOINTS = 500
const listingReportDetailCount = computed(() => Array.from(listingReportDetail.value.trim()).length)
const listingReportReasonLabel = computed(() => (listingReportReason.value ? reasonText(listingReportReason.value) : ''))

function openListingReport(): void {
  if (!viewingListing.value) return
  if (isReportInCooldown()) {
    feigeToast(t('mini.feed.reportCooldownHint'))
    return
  }
  listingReportReason.value = null
  listingReportDetail.value = ''
  listingReportOpen.value = true
}

function closeListingReport(): void {
  listingReportOpen.value = false
  listingReportReason.value = null
  listingReportDetail.value = ''
}

/** 提交中守卫：向导提交按钮防重复点（弱网下按钮禁不住，与内容详情页提交举报同口径）。 */
const listingReportSubmitting = ref(false)

/**
 * 提交举报商品（POST /secondhand/listings/{id}/reports）：与帖子/评论举报同一受理口径——
 * 领域侧 insertIfNew 对同一人重复举报去重合并、幂等键由 apiClient 自动生成；
 * 成功后接本地冷却守卫 markReportSubmitted()，失败如实 toast 不假装成功。
 */
async function submitListingReport(): Promise<void> {
  const reason = listingReportReason.value
  const listingId = viewingListing.value?.id
  if (!reason || !listingId || listingReportSubmitting.value) return
  listingReportSubmitting.value = true
  try {
    const detail = listingReportDetail.value.trim()
    const receipt = await reportListing(listingId, { reason, ...(detail ? { detail } : {}) })
    markReportSubmitted()
    feigeToast(receipt.status === 'RECEIVED' ? t('mini.contentDetail.reportAccepted') : t('mini.contentDetail.reportSubmitted'))
    closeListingReport()
  } catch (cause) {
    feigeToast(errorTextOf(cause, t('mini.contentDetail.reportFailed')))
  } finally {
    listingReportSubmitting.value = false
  }
}

/** 海报落地 H5 链接（与转发卡片同一路径）；weapp 未注入 TARO_APP_H5_ORIGIN 时 null。 */
function listingPosterLink(listing: SecondhandListing): string | null {
  return buildShareLink(`/v2/pages-trade/secondhand-order/index?listingId=${listing.id}`)
}

/** 主图源：weapp 下载落临时路径；H5 给远程 URL 自绘；无图/失败 → null（画灰占位块）。 */
async function resolvePosterCover(_listing: SecondhandListing): Promise<string | null> {
  const url = viewingMediaUrls.value[0] ?? ''
  if (!url) return null
  if (!isWeapp) return url
  return downloadWeappPosterImage(url)
}

/** H5：加载一张 HTMLImageElement，失败给 null（不阻塞出图）。 */
function loadHtmlImage(src: string, anonymous: boolean): Promise<HTMLImageElement | null> {
  return new Promise((resolve) => {
    const img = new Image()
    if (anonymous) img.crossOrigin = 'anonymous'
    img.onload = () => resolve(img)
    img.onerror = () => resolve(null)
    img.src = src
  })
}

/**
 * 商品海报版式（两端共用）：白底 + 品牌头 + 主图区(cover 裁切铺满) + 价格/卖家同行 +
 * 标题两行；二维码区块由端侧回调绘制（weapp 画矩阵 / H5 画 data URL 图）。
 */
function paintListingPoster(
  ctx: PosterCtx,
  listing: SecondhandListing,
  cover: PosterCoverImage | null,
  drawQr: () => void,
): void {
  const W = POSTER_W
  const H = POSTER_H
  ctx.fillStyle = '#ffffff'
  ctx.fillRect(0, 0, W, H)
  paintBrandHeader(ctx, W, t('mini.tpl.feige-campus'), t('mini.tpl.from-feige-campus'))
  // 主图区 44,110 → 556,380（cover 等比裁切铺满）
  const imgX = 44
  const imgY = 110
  const imgW = W - 88
  const imgH = 270
  if (cover) {
    const scale = Math.max(imgW / cover.width, imgH / cover.height)
    const dw = cover.width * scale
    const dh = cover.height * scale
    ctx.drawImage(cover as never, (imgW - dw) / 2 + imgX, (imgH - dh) / 2 + imgY, dw, dh)
  } else {
    ctx.fillStyle = '#f2f3f5'
    ctx.fillRect(imgX, imgY, imgW, imgH)
  }
  // 价格（#ef4444 与界面 .feige-price 同色）+ 卖家 handle 右对齐同行
  const baseline = imgY + imgH + 64
  ctx.fillStyle = '#ef4444'
  ctx.font = '700 44px sans-serif'
  ctx.textAlign = 'left'
  ctx.fillText(`¥${posterPriceYuan(listing.priceAmountMinor)}`, 44, baseline)
  ctx.fillStyle = '#9aa3b5'
  ctx.font = '400 22px sans-serif'
  ctx.textAlign = 'right'
  ctx.fillText(`@${listing.seller?.handle || t('mini.common.campusClassmate')}`, W - 44, baseline)
  ctx.textAlign = 'left'
  // 标题（最多 2 行截断）
  ctx.fillStyle = '#141414'
  ctx.font = '600 28px sans-serif'
  wrapPosterBody(ctx, listing.title || '', W - 88, 2).forEach((l, i) => ctx.fillText(l, 44, baseline + 44 + i * 40))
  drawQr()
}

/** 二维码旁引导文案（商品版）。 */
function paintListingQrGuide(ctx: PosterCtx, H: number): void {
  paintQrGuide(ctx, H, t('mini.tpl.scan-to-view-this-listing'), t('mini.tpl.jump-to-listing-detail-and-contact'))
}

/** weapp：canvas 2d 现画商品海报（节点 v-if 渲染后取）。 */
function drawListingPosterWeapp(listing: SecondhandListing): void {
  Taro.createSelectorQuery()
    .select('#listingPosterCanvas')
    .fields({ node: true, size: true })
    .exec(async (res) => {
      const canvas = (res?.[0] as { node?: WeappPosterCanvasNode } | undefined)?.node
      if (!canvas) {
        feigeToast(t('mini.tpl.poster-not-generated-open-again'))
        return
      }
      const W = POSTER_W
      const H = POSTER_H
      const dpr = Taro.getSystemInfoSync().pixelRatio || 2
      canvas.width = W * dpr
      canvas.height = H * dpr
      const ctx = canvas.getContext('2d')
      ctx.scale(dpr, dpr)
      // 主图：downloadFile 落临时路径 → canvas.createImage 加载（weapp canvas 不能直画远程 URL）
      let cover: PosterCoverImage | null = null
      const coverPath = await resolvePosterCover(listing)
      if (coverPath && canvas.createImage) {
        try {
          const img = canvas.createImage()
          await new Promise<void>((resolve) => {
            img.onload = () => { cover = img; resolve() }
            img.onerror = () => resolve()
            img.src = coverPath
          })
        } catch { cover = null }
      }
      const link = listingPosterLink(listing) ?? ''
      let QRCode: typeof import('qrcode') | undefined
      try { QRCode = await import('qrcode') } catch { /* 降级到 drawQr 的 catch 分支 */ }
      const drawQr = (): void => {
        try {
          if (!QRCode) throw new Error('qrcode unavailable')
          const qr = QRCode.create(link)
          paintQrMatrix(ctx, qr.modules, 216, 44, posterQrY(H))
          paintListingQrGuide(ctx, H)
        } catch {
          paintQrFallbackText(ctx, H, t('mini.tpl.failed-to-generate-qr-code-copy-the-link-to-shar'))
        }
      }
      try {
        paintListingPoster(ctx, listing, cover, drawQr)
      } catch {
        feigeToast(t('mini.tpl.poster-generate-failed-retry'))
      }
    })
}

/** H5：离屏 canvas 合成 data URL（带主图试画，画布被远程图污染则降级无主图版重绘）。 */
async function drawListingPosterH5(listing: SecondhandListing): Promise<void> {
  try {
    const link = listingPosterLink(listing) ?? ''
    const qrDataUrl = await import('qrcode')
      .then(({ default: QRCode }) => QRCode.toDataURL(link, { margin: 2, width: 360, color: { dark: '#141414', light: '#ffffff' } }))
      .catch(() => '')
    const coverUrl = await resolvePosterCover(listing)
    const cover = coverUrl ? await loadHtmlImage(coverUrl, true) : null
    const qrImg = qrDataUrl ? await loadHtmlImage(qrDataUrl, false) : null
    const render = (coverArg: PosterCoverImage | null): string => {
      const W = POSTER_W
      const H = POSTER_H
      const canvas = document.createElement('canvas')
      canvas.width = W
      canvas.height = H
      const ctx = canvas.getContext('2d')
      if (!ctx) throw new Error('canvas unavailable')
      paintListingPoster(ctx, listing, coverArg, () => {
        if (qrImg) {
          ctx.drawImage(qrImg, 44, posterQrY(H), 216, 216)
          paintListingQrGuide(ctx, H)
        } else {
          paintQrFallbackText(ctx, H, t('mini.tpl.failed-to-generate-qr-code-copy-the-link-to-shar'))
        }
      })
      return canvas.toDataURL('image/png')
    }
    try {
      listingPosterDataUrl.value = render(cover)
    } catch {
      // 远程主图无 CORS 污染画布：重绘无主图版，码区/文字仍可分享
      listingPosterDataUrl.value = render(null)
    }
  } catch {
    feigeToast(t('mini.tpl.poster-generate-failed-retry'))
  }
}

function openListingPoster(): void {
  const listing = viewingListing.value
  if (!listing) return
  posterSheetOpen.value = true
  listingPosterDataUrl.value = ''
  if (isWeapp) {
    Taro.nextTick(() => setTimeout(() => drawListingPosterWeapp(listing), 120))
    return
  }
  void drawListingPosterH5(listing)
}

function saveListingPoster(): void {
  if (isWeapp) {
    Taro.createSelectorQuery()
      .select('#listingPosterCanvas')
      .fields({ node: true })
      .exec((res) => {
        const canvas = (res?.[0] as { node?: unknown } | undefined)?.node
        if (!canvas) {
          feigeToast(t('mini.tpl.poster-not-generated-open-again'))
          return
        }
        void saveWeappCanvasPoster(canvas, {
          saved: t('mini.feed.posterSaved'),
          saveFailed: t('mini.feed.posterSaveFailed'),
        })
      })
    return
  }
  downloadH5Poster(listingPosterDataUrl.value, 'feige-listing-share.png', t('mini.tpl.poster-saved'))
}

function onAddressPicked(entry: AddressBookEntry): void {
  pickupAddress.value = (entry.doorDetail
    ? `${entry.pointName} ${entry.doorDetail}`
    : entry.pointName).slice(0, 200)
  addressPickerVisible.value = false
}
/** 详情图集轮播的当前页（"n/总数"角标联动）。 */
const viewingImageIndex = ref(0)

function onGalleryChange(event: { detail?: { current?: number } }): void {
  viewingImageIndex.value = event?.detail?.current ?? 0
}

// ---------- 商品互动层（#1 想要 / #7 收藏 / #6 留言 / #4 卖家概览 / #2 编辑入口） ----------

/** 想要状态（按商品 id 缓存）：字段来自契约 SecondhandWantState，拉取失败不占位。 */
const wantStates = reactive<Record<string, SecondhandWantState>>({})
const pendingWant = ref(false)

function wantWantedOf(listing: SecondhandListing): boolean {
  return wantStates[listing.id]?.wanted ?? false
}

function wantCountTextOfListing(listing: SecondhandListing): string {
  const count = wantStates[listing.id]?.wantCount ?? listing.wantCount ?? 0
  return count > 0 ? t('mini.secondhandOrder.wantCount', { count }) : ''
}

async function refreshWantState(listingId: string): Promise<void> {
  try {
    wantStates[listingId] = await getWantState(listingId)
  } catch {
    // 拉不到状态就不渲染计数（按钮点击仍会以服务端裁决为准），不编造"0 人想要"
    if (!wantStates[listingId]) delete wantStates[listingId]
  }
}

/** 想要 Toggle：写动作 skipRetry，409（非在售）/403（自己的商品）如实 toast。 */
async function toggleWant(): Promise<void> {
  const listing = viewingListing.value
  if (!listing || pendingWant.value) return
  pendingWant.value = true
  try {
    // 状态没拉到手时（首屏 getWantState 失败）不能把"未知"当成"还没想要"去 POST——
    // 想要是幂等的，于是已经想过的商品永远取消不掉。先向服务端要一次真实方向。
    const current = wantStates[listing.id] ?? await getWantState(listing.id)
    const next = current.wanted
      ? await unwantListing(listing.id, { skipRetry: true })
      : await wantListing(listing.id, { skipRetry: true })
    wantStates[listing.id] = next
  } catch (cause) {
    dedupeToast(errorTextOf(cause, t('mini.tpl.failed-to-update-wants')))
  } finally {
    pendingWant.value = false
  }
}

const pendingFavorite = ref(false)

/**
 * 收藏商品（#7）：契约无默认夹语义，沿用内容详情页的兜底口径——取第一个收藏夹，
 * 没有就建"默认收藏"。重复收藏服务端 409 →"已在收藏夹"如实提示。
 */
async function favoriteListing(): Promise<void> {
  const listing = viewingListing.value
  if (!listing || pendingFavorite.value) return
  pendingFavorite.value = true
  try {
    const folders = await listFavoriteFolders({ limit: 50 })
    const folder = folders.items[0] ?? await createFavoriteFolder({ name: t('mini.tpl.default-favorite') })
    await addFavoriteItem(folder.id, { targetType: 'LISTING', targetId: listing.id })
    feigeToast(t('mini.secondhandOrder.favoriteAdded'), { icon: 'success' })
  } catch (cause) {
    dedupeToast(cause instanceof V2ApiError && cause.code === 'CONFLICT'
      ? t('mini.secondhandOrder.favoriteExists')
      : errorTextOf(cause, t('mini.secondhandOrder.favoriteFailed')))
  } finally {
    pendingFavorite.value = false
  }
}

// ---- 留言（#6）：时间正序（旧→新），最新在底部；只提供本人留言的删除入口 ----

const comments = ref<SecondhandListingComment[]>([])
const commentsCursor = ref<string | null>(null)
const commentsMore = ref(false)
const commentsLoadingMore = ref(false)
const commentsError = ref('')
const commentDraft = ref('')
const commentPending = ref(false)
/** 当前登录用户 id：仅用于"是否展示删除入口"的本地判断，权限仍由服务端裁决。 */
const myUserId = ref('')
const appealPanelOpen = ref(false)
const appealLoading = ref(false)
const appealSubmitting = ref(false)
const appealUploading = ref(false)
const appealError = ref('')
const appealText = ref('')
const appealMediaIds = ref<string[]>([])
const listingAppeal = ref<SecondhandListingAppeal | null>(null)
let appealGeneration = 0
let appealIdentity = currentIdentityGeneration()

function resetListingAppeal(): void {
  appealGeneration++
  appealPanelOpen.value = false
  appealLoading.value = false
  appealSubmitting.value = false
  appealUploading.value = false
  appealError.value = ''
  appealText.value = ''
  appealMediaIds.value = []
  listingAppeal.value = null
}

const stopAppealIdentity = onTokensLifecycle(() => {
  const identity = currentIdentityGeneration()
  if (identity === appealIdentity) return
  appealIdentity = identity
  resetListingAppeal()
})
onUnmounted(() => {
  appealGeneration++
  stopAppealIdentity()
})

function listingAppealScope(listingId: string) {
  const generation = appealGeneration
  const identity = currentIdentityGeneration()
  const current = () => generation === appealGeneration && identity === currentIdentityGeneration()
    && viewingListing.value?.id === listingId
  return {
    current,
    assertCurrent() {
      if (!current()) throw new Error('Listing appeal context changed')
    },
  }
}

async function loadMyUserId(): Promise<void> {
  if (myUserId.value) return
  try {
    myUserId.value = (await fetchCurrentUser()).userId
  } catch {
    myUserId.value = ''
  }
}

function isMyComment(comment: SecondhandListingComment): boolean {
  return myUserId.value !== '' && comment.author?.authorId === myUserId.value
}

async function loadComments(listingId: string, cursor?: string): Promise<void> {
  if (!cursor) commentsError.value = ''
  try {
    const page = await listListingComments(listingId, { limit: 20, ...(cursor ? { cursor } : {}) })
    // 竞态守卫（P2 修复）：快速切商品时 A 的留言回包不得渲染进 B 的详情（含游标）。
    if (viewingListing.value?.id !== listingId) return
    comments.value = cursor ? [...comments.value, ...page.items] : page.items
    commentsCursor.value = page.nextCursor
    commentsMore.value = page.hasMore && page.nextCursor !== null
  } catch (cause) {
    if (viewingListing.value?.id !== listingId) return
    // 首屏与翻页失败统一走行内可重试（此前 if/else 两分支赋值完全相同，死分支顺手收掉）
    commentsError.value = errorTextOf(cause, t('mini.tpl.failed-to-load-comments'))
  }
}

function loadMoreComments(): Promise<void> {
  const listing = viewingListing.value
  if (!listing || !commentsCursor.value || commentsLoadingMore.value) return Promise.resolve()
  commentsLoadingMore.value = true
  return loadComments(listing.id, commentsCursor.value).finally(() => {
    commentsLoadingMore.value = false
  })
}

async function submitComment(): Promise<void> {
  const listing = viewingListing.value
  const body = commentDraft.value.trim()
  if (!listing || !body || commentPending.value) return
  commentPending.value = true
  try {
    // 匿名留言是契约能力，留言区先以实名为主（作者快照随查看者脱敏），后续可加开关
    const created = await createListingComment(listing.id, { body, anonymous: false }, { skipRetry: true })
    commentDraft.value = ''
    comments.value = [...comments.value, created]
  } catch (cause) {
    dedupeToast(errorTextOf(cause, t('mini.tpl.failed-to-post-comment')))
  } finally {
    commentPending.value = false
  }
}

async function removeComment(comment: SecondhandListingComment): Promise<void> {
  if (!isMyComment(comment) || commentDeletingId.value) return
  const confirmed = await Taro.showModal({ title: t('mini.tpl.delete-comment-2'), content: t('mini.tpl.other-students-will-no-longer-see-this-comment-d') })
  if (!confirmed.confirm) return
  commentDeletingId.value = comment.id
  try {
    await deleteListingComment(comment.id, { skipRetry: true })
    comments.value = comments.value.filter((entry) => entry.id !== comment.id)
  } catch (cause) {
    dedupeToast(errorTextOf(cause, t('mini.tpl.failed-to-delete-comment')))
  } finally {
    commentDeletingId.value = ''
  }
}

// ---- 卖家概览（#4）与橱窗入口（#3） ----

const sellerSummary = ref<SecondhandSellerSummary | null>(null)

async function loadSellerSummary(listing: SecondhandListing): Promise<void> {
  sellerSummary.value = null
  const sellerId = listing.seller?.authorId
  // 匿名脱敏视图下 authorId 是稳定别名而非真实用户 id，概览必然查不到——不发起请求
  if (!sellerId || (listing.anonymous && !isViewingOwnListing(listing))) return
  try {
    sellerSummary.value = await getSellerSummary(sellerId)
    // 竞态守卫（P2 修复）：回包时仍在看同一商品才落地，慢回包不得渲染到下一个商品详情下。
    if (viewingListing.value?.id !== listing.id) sellerSummary.value = null
  } catch {
    sellerSummary.value = null
  }
}

/** 卖家卡只展示完成卖单数；概览未就绪回落到发布时间。 */
function sellerSummaryTextOf(): string {
  const summary = sellerSummary.value
  if (!summary) return ''
  return t('mini.secondhandOrder.soldCountLine', { count: summary.soldCount })
}

// ---- 同卖家在售（#3 橱窗内联）：复用 GET /users/{id}/listings，剔除当前商品 ----
const sellerOtherListings = ref<SecondhandListing[]>([])

async function loadSellerOtherListings(listing: SecondhandListing): Promise<void> {
  sellerOtherListings.value = []
  const sellerId = listing.seller?.authorId
  if (!sellerId || (listing.anonymous && !isViewingOwnListing(listing))) return
  try {
    const page = await listUserListings(sellerId, { limit: 10 })
    // 竞态守卫（P2 修复）：回包时仍在看同一商品才落地，橱窗不得串台。
    if (viewingListing.value?.id !== listing.id) return
    sellerOtherListings.value = page.items.filter((item) => item.id !== listing.id)
    for (const item of sellerOtherListings.value) void ensureListingMedia(item, 'cover')
  } catch {
    if (viewingListing.value?.id !== listing.id) return
    sellerOtherListings.value = []
  }
}

// ---- 猜你喜欢：同品类在售（复用 listListings category 过滤），剔除当前商品与同卖家已列 ----
const relatedListings = ref<SecondhandListing[]>([])

async function loadRelatedListings(listing: SecondhandListing): Promise<void> {
  relatedListings.value = []
  const category = listing.category?.trim()
  if (!category) return
  try {
    const page = await listListings({ category, limit: 12 })
    // 竞态守卫（P2 修复）：回包时仍在看同一商品才落地，"猜你喜欢"不得串台。
    if (viewingListing.value?.id !== listing.id) return
    const otherSellerIds = new Set(sellerOtherListings.value.map((item) => item.id))
    relatedListings.value = page.items
      .filter((item) => item.id !== listing.id && !otherSellerIds.has(item.id))
      .slice(0, 6)
    for (const item of relatedListings.value) void ensureListingMedia(item, 'cover')
  } catch {
    if (viewingListing.value?.id !== listing.id) return
    relatedListings.value = []
  }
}

/** 内联推荐卡封面：与发现瀑布流同一取链缓存（listingMedia 已含）。 */
function inlineCoverUrlOf(listing: SecondhandListing): string {
  const coverId = listing.mediaIds?.[0]
  const cached = coverId ? listingMedia[coverId] : undefined
  return cached && !cached.failed ? cached.url : ''
}

/** 面交/自提角标：tradeLocation 非空即渲染（校内手交付场景），否则缺席。 */
function handoffTagOf(listing: SecondhandListing): string {
  return listing.tradeLocation ? t('mini.secondhandOrder.inPersonPickup') : ''
}

function isViewingOwnListing(listing: SecondhandListing): boolean {
  return myUserId.value !== '' && listing.seller?.authorId === myUserId.value
}

function canAppealListing(listing: SecondhandListing): boolean {
  return isViewingOwnListing(listing) && (listing.state === 'REJECTED' || Boolean(listing.takedownAt))
}

function appealOutcomeLabel(appeal: SecondhandListingAppeal): string {
  if (!appeal.outcome) return t('mini.secondhandAppeal.OPEN')
  return appeal.outcome === 'UPHELD'
    ? t('mini.secondhandAppeal.UPHELD')
    : t('mini.secondhandAppeal.OVERTURNED')
}

async function openListingAppeal(): Promise<void> {
  const listing = viewingListing.value
  if (!listing || !canAppealListing(listing) || appealLoading.value) return
  resetListingAppeal()
  const scope = listingAppealScope(listing.id)
  appealPanelOpen.value = true
  appealLoading.value = true
  try {
    const appeal = await getMySecondhandListingAppeal(listing.id, scope)
    if (scope.current()) listingAppeal.value = appeal
  } catch (cause) {
    if (!scope.current() || (cause instanceof V2ApiError && cause.httpStatus === 404)) return
    appealError.value = errorTextOf(cause, t('mini.secondhandAppeal.loadFailed'))
  } finally {
    if (scope.current()) appealLoading.value = false
  }
}

function chooseAppealMedia(): void {
  const listing = viewingListing.value
  if (!listing || appealUploading.value || appealMediaIds.value.length >= 9) return
  const scope = listingAppealScope(listing.id)
  Taro.chooseMedia({
    count: 1,
    mediaType: ['image'],
    success: (result: { tempFiles: { tempFilePath?: string }[] }) => {
      const path = result.tempFiles[0]?.tempFilePath
      if (path && scope.current()) void uploadAppealMedia(path)
    },
  })
}

async function uploadAppealMedia(filePath: string): Promise<void> {
  const listing = viewingListing.value
  if (!listing || !canAppealListing(listing) || appealUploading.value || appealMediaIds.value.length >= 9) return
  const scope = listingAppealScope(listing.id)
  appealUploading.value = true
  appealError.value = ''
  try {
    const uploaded = await uploadMediaFile({ filePath, purpose: 'CONTENT_IMAGE' }, scope)
    if (!scope.current()) return
    if (uploaded.state !== 'AVAILABLE') {
      appealError.value = t('mini.secondhandAppeal.imageReviewPending')
      return
    }
    if (!appealMediaIds.value.includes(uploaded.id)) appealMediaIds.value.push(uploaded.id)
  } catch (cause) {
    if (scope.current()) appealError.value = errorTextOf(cause, t('mini.secondhandAppeal.imageUploadFailed'))
  } finally {
    if (scope.current()) appealUploading.value = false
  }
}

async function submitListingAppeal(): Promise<void> {
  const listing = viewingListing.value
  const submissionText = appealText.value.trim()
  if (!listing || !canAppealListing(listing) || submissionText.length < 10 || appealSubmitting.value) return
  const scope = listingAppealScope(listing.id)
  appealSubmitting.value = true
  appealError.value = ''
  try {
    const appeal = await submitSecondhandListingAppeal(listing.id, {
      submissionText,
      ...(appealMediaIds.value.length ? { mediaIds: [...appealMediaIds.value] } : {}),
    }, scope)
    if (scope.current()) listingAppeal.value = appeal
  } catch (cause) {
    if (scope.current()) appealError.value = errorTextOf(cause, t('mini.secondhandAppeal.submitFailed'))
  } finally {
    if (scope.current()) appealSubmitting.value = false
  }
}

/** 详情粘性栏视角裁决：完成放款只属于卖家本人（契约 complete 的角色约束）。 */
function isMyOrderSeller(order: SecondhandOrder): boolean {
  return myUserId.value !== '' && order.seller?.authorId === myUserId.value
}

/** 买家视角：撤销退款申请只属于买家本人（与卖家拒绝同一状态迁移，授权不同）。 */
function isMyOrderBuyer(order: SecondhandOrder): boolean {
  return myUserId.value !== '' && order.buyer?.authorId === myUserId.value
}

/** 卖家卡点击 → 他人主页橱窗；匿名脱敏视图无真实 userId，不提供入口。 */
function openSellerProfile(): void {
  const listing = viewingListing.value
  if (!listing?.seller?.authorId) return
  if (listing.anonymous && !isViewingOwnListing(listing)) return
  void Taro.navigateTo({ url: `/v2/pages/user-profile/index?userId=${listing.seller.authorId}&source=SECONDHAND` })
}

// ---- 编辑入口（#2）：在售商品可进发布页编辑模式（PATCH），审核中/终态不给入口 ----

function editListing(listing: SecondhandListing): void {
  void Taro.navigateTo({ url: `/v2/pages-trade/listing-publish/index?listingId=${listing.id}` })
}

// ---------- 发现列表筛选（#5）：分类/成色/价格区间，全部服务端过滤 ----------

const FILTER_CATEGORIES = [t('mini.tpl.textbooks'), t('mini.tpl.electronics'), t('mini.tpl.daily-goods'), t('mini.tpl.beauty'), t('mini.tpl.clothing'), t('mini.tpl.sports'), t('mini.tpl.instruments'), t('mini.tpl.other')] as const

const CONDITION_FILTERS = [
  { value: 'NEW', get label() { return t('mini.enums.data.brand-new') } },
  { value: 'LIKE_NEW', get label() { return t('mini.enums.data.like-new') } },
  { value: 'GOOD', get label() { return t('mini.enums.data.minor-wear') } },
  { value: 'FAIR', get label() { return t('mini.enums.data.visible-wear') } },
  { value: 'BROKEN', get label() { return t('mini.enums.data.needs-repair') } },
] as const

const filterCategory = ref('')
const filterCampus = ref('')
const campusOptions = ref<SecondhandCampus[]>([])
const viewingCampusName = computed(() => campusOptions.value.find((campus) => campus.id === viewingListing.value?.campusId)?.name ?? '')
let campusDirectoryGeneration = 0
onUnmounted(() => { campusDirectoryGeneration++ })

async function refreshMarketCampuses(): Promise<void> {
  const request = ++campusDirectoryGeneration
  const identity = currentIdentityGeneration()
  try {
    const directory = await listSecondhandCampuses()
    if (request !== campusDirectoryGeneration || identity !== currentIdentityGeneration()) return
    campusOptions.value = directory.campuses
    if (filterCampus.value && !directory.campuses.some((campus) => campus.id === filterCampus.value)) {
      filterCampus.value = ''
      if (view.value === 'tabs' && activeTab.value === 'DISCOVER') void searchListings()
    }
  } catch {
    // An optional filter does not interrupt scrolling an already loaded market.
  }
}

watch(restockIdentity, () => {
  campusDirectoryGeneration++
  campusOptions.value = []
  filterCampus.value = ''
  if (view.value === 'tabs' && activeTab.value === 'DISCOVER') {
    listings.value = []
    listingsCursor.value = null
    listingsMore.value = false
    void refreshMarketCampuses()
    void searchListings()
  }
})

function setCampusFilter(campusId: string): void {
  if (filterCampus.value === campusId) return
  filterCampus.value = campusId
  void searchListings()
}
const filterCondition = ref('')
const filterMinPrice = ref('')
const filterMaxPrice = ref('')

type DiscoverSort = SecondhandSort | 'HOME'
const SORT_OPTIONS: Array<{ value: DiscoverSort; label: string }> = [
  { value: 'HOME', get label() { return t('mini.secondhandV2.homeRecommended') } },
  { value: 'LATEST', get label() { return t('mini.secondhandV2.sortLatest') } },
  { value: 'PRICE_ASC', get label() { return t('mini.secondhandV2.sortPriceAsc') } },
  { value: 'PRICE_DESC', get label() { return t('mini.secondhandV2.sortPriceDesc') } },
]
const sortMode = ref<DiscoverSort>('HOME')

function setSortMode(value: DiscoverSort): void {
  if (sortMode.value === value) return
  sortMode.value = value
  void searchListings()
}

/** 交易方式（P2-8）：F2F=面交 / EXPRESS=快递运费自理 / EXPRESS_PAID=包邮，未声明缺席。 */
const TRADE_MODE_LABELS: Record<string, string> = {
  get F2F() { return t('mini.secondhandV2.tradeModeMeetup') },
  get EXPRESS() { return t('mini.secondhandV2.tradeModeShippingBuyer') },
  get EXPRESS_PAID() { return t('mini.secondhandV2.tradeModeFreeShipping') },
}
function tradeModeTagOf(listing: SecondhandListing): string {
  return listing.tradeMode ? (TRADE_MODE_LABELS[listing.tradeMode] ?? '') : ''
}

/** 划线价折扣角标（P2-3）：原价存在且严格高于售价时，计算省幅百分比。 */
function discountPercentOf(listing: SecondhandListing): string {
  const original = listing.originalPriceMinor
  const price = listing.priceAmountMinor
  if (!original || original <= price || price <= 0) return ''
  const off = Math.round(((original - price) / original) * 100)
  return off > 0 ? String(off) : ''
}
function originalPriceYuanOf(listing: SecondhandListing): string {
  return listing.originalPriceMinor ? priceYuanMinorOf(listing.originalPriceMinor) : ''
}

/** 元字符串 → 分（与发布页同一整数字口径）；空串返回 null 表示不筛。 */
function priceFilterMinorOf(input: string): number | null {
  const trimmed = input.trim()
  if (!trimmed) return null
  if (!/^\d{1,6}(\.\d{1,2})?$/.test(trimmed)) return Number.NaN
  const [yuanPart, fractionPart = ''] = trimmed.split('.')
  return Number(yuanPart) * 100 + Number(`${fractionPart}00`.slice(0, 2))
}

function setCategoryFilter(category: string): void {
  filterCategory.value = category
  void searchListings()
}

function setConditionFilter(condition: string): void {
  filterCondition.value = condition
  void searchListings()
}

function applyPriceFilter(): void {
  const min = priceFilterMinorOf(filterMinPrice.value)
  const max = priceFilterMinorOf(filterMaxPrice.value)
  if (Number.isNaN(min) || Number.isNaN(max)) {
    feigeToast(t('mini.secondhandOrder.badPrice'))
    return
  }
  if (min !== null && max !== null && min > max) {
    feigeToast(t('mini.secondhandOrder.minGreaterThanMax'))
    return
  }
  void searchListings()
}

// 动作表单状态（同一时刻只操作一张卡片）
const pendingOrderId = ref('')
/** 每张订单卡独立的发货/仲裁/退款表单：页面级单例会让两张卡互相串写输入。 */
interface ShipFormState { mode: 'CAMPUS_PICKUP' | 'EXPRESS' | 'IN_PERSON' | 'ERRAND'; trackingNo: string; note: string }
interface ArbFormState { claimType: 'REFUND_FOR_ME' | 'REFUND_FOR_SELLER' | 'SPLIT' | 'COMPENSATION'; description: string }
interface RefundFormState { reason: 'NOT_AS_DESCRIBED' | 'DAMAGED' | 'NOT_RECEIVED' | 'CHANGE_MIND' | 'SELLER_CANCEL' | 'OTHER'; detail: string }
interface RejectFormState { reason: string }
const shipForms = reactive<Record<string, ShipFormState>>({})
const arbForms = reactive<Record<string, ArbFormState>>({})
const refundForms = reactive<Record<string, RefundFormState>>({})
const rejectForms = reactive<Record<string, RejectFormState>>({})
type RatingSide = 'BUYER' | 'SELLER'
type RatingUiState = 'loading' | 'idle' | 'submitting' | 'success' | 'error'
interface RatingFormState {
  score: number | null
  communication: number | null
  itemAccuracy: number | null
  handoff: number | null
  comment: string
}
const ratingForms = reactive<Record<string, RatingFormState>>({})
const ratingStates = reactive<Record<string, RatingUiState>>({})
const ratingErrors = reactive<Record<string, string>>({})
const ratingFacts = reactive<Record<string, SecondhandTransactionRating | undefined>>({})
function shipFormOf(orderId: string): ShipFormState {
  if (!shipForms[orderId]) shipForms[orderId] = { mode: 'CAMPUS_PICKUP', trackingNo: '', note: '' }
  return shipForms[orderId]
}
function arbFormOf(orderId: string): ArbFormState {
  if (!arbForms[orderId]) arbForms[orderId] = { claimType: 'REFUND_FOR_ME', description: '' }
  return arbForms[orderId]
}
function refundFormOf(orderId: string): RefundFormState {
  if (!refundForms[orderId]) refundForms[orderId] = { reason: 'CHANGE_MIND', detail: '' }
  return refundForms[orderId]
}
function rejectFormOf(orderId: string): RejectFormState {
  if (!rejectForms[orderId]) rejectForms[orderId] = { reason: '' }
  return rejectForms[orderId]
}

// 仲裁举证（P2-3 前端接入）：案号来自订单视图 arbitrationCaseId；每张卡独立表单，避免两卡互相串写。
interface EvidenceFormState {
  /** 已上传证据媒体的 ID（提交时作为契约的 fileReference） */
  fileReference: string
  fileName: string
  description: string
  uploading: boolean
  error: string
}
const evidenceForms = reactive<Record<string, EvidenceFormState>>({})
function evidenceFormOf(orderId: string): EvidenceFormState {
  if (!evidenceForms[orderId]) {
    evidenceForms[orderId] = { fileReference: '', fileName: '', description: '', uploading: false, error: '' }
  }
  return evidenceForms[orderId]
}

/**
 * 举证入口只在"案子已立案且仍在举证窗口内"时出现：
 * `arbitrationCaseId` 是案子存在的唯一凭据（契约：从无争议时缺席），
 * `arbitrationState=OPEN` 才在窗口内（RESOLVED/REJECTED 都已结案）。
 * 窗口是否真开着由服务端裁决（关闭后 409），前端只按这两个事实给入口并如实播报结果。
 */
function canSubmitEvidence(order: SecondhandOrder): boolean {
  return order.arbitrationState === 'OPEN' && Boolean(order.arbitrationCaseId)
}

function ratingSideForView(): RatingSide | null {
  if (activeTab.value === 'BUYER' || activeTab.value === 'SELLER') return activeTab.value
  // 深链订单详情（?id= 命中订单兜底、或经商品页下钻）落在 DISCOVER Tab：
  // 按"我在这单里的角色"派生评价视角，否则完成订单在深链里永远出不来评价区块
  // （旧实现只认 Tab，深链评价功能是死路；注释声称"深链进详情同样可评价"从未成立）。
  const order = activeOrder.value
  if (order) {
    if (isMyOrderBuyer(order)) return 'BUYER'
    if (isMyOrderSeller(order)) return 'SELLER'
  }
  return null
}

function ratingKey(orderId: string, side = ratingSideForView() ?? 'BUYER'): string {
  return `${orderId}:${side}`
}

const RATING_TAGS = computed(() => [
  t('mini.secondhandOrder.ratingTagCommunication'),
  t('mini.secondhandOrder.ratingTagAccuracy'),
  t('mini.secondhandOrder.ratingTagHandoff'),
])

/** 点星星 = 一键给四维同分（20/40/60/80/100）；数字框仍保留给需要细调的用户。 */
function setOverallRating(orderId: string, stars: number): void {
  const score = Math.max(1, Math.min(5, stars)) * 20
  const form = ratingFormOf(orderId)
  form.score = score
  form.communication = score
  form.itemAccuracy = score
  form.handoff = score
}

/** 快捷标签只追加到评论文本，不覆盖用户已写内容。 */
function appendRatingTag(orderId: string, tag: string): void {
  const form = ratingFormOf(orderId)
  form.comment = form.comment.trim() ? `${form.comment.trim()} ${tag}` : tag
}

function ratingFormOf(orderId: string): RatingFormState {
  const key = ratingKey(orderId)
  if (!ratingForms[key]) {
    // P1 修复（2026-11-06）：四维不再默认 100 分——一键盲提满分好评稀释评价公信力；
    // 默认空值 + 提交前必填校验。
    ratingForms[key] = { score: null, communication: null, itemAccuracy: null, handoff: null, comment: '' }
  }
  return ratingForms[key]
}

function ratingStateOf(orderId: string): RatingUiState {
  return ratingStates[ratingKey(orderId)] ?? 'idle'
}

function ratingErrorOf(orderId: string): string {
  return ratingErrors[ratingKey(orderId)] ?? ''
}

function isRateableOrder(order: SecondhandOrder): boolean {
  return order.state === 'COMPLETED' && ratingSideForView() !== null
}

/**
 * 交易评价：仅完成订单允许提交；评分字段在客户端先做边界校验，服务端仍会再次校验。
 * 评价写入失败保留表单与 error 状态，用户可以修正或重试，不伪造成功。
 */
/** 卖家同意退款：先确认，再走服务端审批出口；退款是否到账仍以资金回执为准。 */
async function handleApproveRefund(order: SecondhandOrder): Promise<void> {
  if (pendingOrderId.value !== '') return
  const confirmed = await Taro.showModal({
    title: t('mini.enums.data.approve-refund'),
    content: t('mini.secondhandOrder.sellerApproveConfirm'),
  })
  if (!confirmed.confirm) return
  pendingOrderId.value = order.id
  try {
    replaceOrder(await approveSecondhandRefund(order.id))
    setCardFeedback(order.id, true, t('mini.secondhandOrder.refundApproved'))
  } catch (cause) {
    setCardFeedback(order.id, false, errorTextOf(cause, t('mini.secondhandOrder.refundApproveFailed')), 'refund')
  } finally {
    pendingOrderId.value = ''
  }
}

/**
 * 卖家拒绝退款：理由必填（2~512 字，客户端先校验、服务端复核）。
 * 拒绝后订单回到待发货，钱始终留在担保户；买家会收到带理由的通知。
 */
async function handleRejectRefund(order: SecondhandOrder): Promise<void> {
  if (pendingOrderId.value !== '') return
  const reason = rejectFormOf(order.id).reason.trim()
  if (reason.length < 2 || reason.length > 512) {
    setCardFeedback(order.id, false, t('mini.tpl.refund-reject-reason-required'))
    return
  }
  const confirmed = await Taro.showModal({
    title: t('mini.tpl.reject-refund'),
    content: t('mini.secondhandOrder.sellerRejectConfirm'),
  })
  if (!confirmed.confirm) return
  pendingOrderId.value = order.id
  try {
    replaceOrder(await rejectSecondhandRefund(order.id, { reason }))
    rejectForms[order.id] = { reason: '' }
    setCardFeedback(order.id, true, t('mini.secondhandOrder.refundRejected'))
  } catch (cause) {
    setCardFeedback(order.id, false, errorTextOf(cause, t('mini.secondhandOrder.refundRejectFailed')), 'refund')
  } finally {
    pendingOrderId.value = ''
  }
}

/** 买家撤销退款申请：回到待发货；已同意待回执或仲裁接管时服务端 409，不伪装成功。 */
async function handleWithdrawRefund(order: SecondhandOrder): Promise<void> {
  if (pendingOrderId.value !== '') return
  const confirmed = await Taro.showModal({
    title: t('mini.tpl.withdraw-refund-request'),
    content: t('mini.secondhandOrder.buyerWithdrawConfirm'),
  })
  if (!confirmed.confirm) return
  pendingOrderId.value = order.id
  try {
    replaceOrder(await withdrawSecondhandRefund(order.id))
    setCardFeedback(order.id, true, t('mini.secondhandOrder.refundWithdrawn'))
  } catch (cause) {
    setCardFeedback(order.id, false, errorTextOf(cause, t('mini.secondhandOrder.refundWithdrawFailed')), 'refund')
  } finally {
    pendingOrderId.value = ''
  }
}

async function handleRate(order: SecondhandOrder): Promise<void> {
  const side = ratingSideForView()
  if (side === null || order.state !== 'COMPLETED') return
  const key = ratingKey(order.id, side)
  if (ratingStates[key] === 'submitting' || ratingStates[key] === 'success') return
  const form = ratingFormOf(order.id)
  const dimensions = [form.score, form.communication, form.itemAccuracy, form.handoff]
  if (dimensions.some((value) => value === null)) {
    ratingStates[key] = 'error'
    ratingErrors[key] = t('mini.tpl.rating-required')
    return
  }
  const scores = dimensions as number[]
  if (scores.some((value) => !Number.isInteger(value) || value < 0 || value > 100)) {
    ratingStates[key] = 'error'
    ratingErrors[key] = t('mini.tpl.rating-must-be-an-integer-0-100')
    return
  }
  if (form.comment.trim().length > 500) {
    ratingStates[key] = 'error'
    ratingErrors[key] = t('mini.tpl.review-content-up-to-500-characters')
    return
  }
  ratingStates[key] = 'submitting'
  ratingErrors[key] = ''
  try {
    const rating = await rateSecondhandOrder(order.id, {
      score: scores[0],
      communication: scores[1],
      itemAccuracy: scores[2],
      handoff: scores[3],
      ...(form.comment.trim() ? { comment: form.comment.trim() } : {}),
    }, { skipRetry: true })
    ratingFacts[key] = rating
    ratingStates[key] = 'success'
    setCardFeedback(order.id, true, t('mini.tpl.review-submitted'))
  } catch (cause) {
    ratingStates[key] = 'error'
    ratingErrors[key] = errorTextOf(cause, t('mini.tpl.failed-to-submit-review-try-again-later'))
  }
}

const routerParams = (): Record<string, string | undefined> =>
  (Taro.getCurrentInstance?.().router?.params ?? {}) as Record<string, string | undefined>

/** 兼容两种外部入口：?listingId= 新入口，?id= 旧入口（历史上直传商品 id）。 */
const listingParam = computed(() => {
  const params = routerParams()
  return params.listingId ?? params.id ?? ''
})

/** 到账期（V179）：口径与低代码订单卡同一份共享函数，避免两端说法分家。 */
const payoutHoldText = computed(() =>
  payoutHoldTextOf(activeOrder.value?.payoutHoldUntil, t, formatDateTime))

const visibleOrders = computed<SecondhandOrder[]>(() => {
  if (view.value === 'listing') return activeOrder.value ? [activeOrder.value] : []
  if (activeTab.value === 'BUYER') return buyerOrders.value
  if (activeTab.value === 'SELLER') return sellerOrders.value
  return []
})

/** 闲鱼式双列瀑布流：按奇偶交替分列（高度近似均衡，封面比例一致时不严苛）。 */
const listingColumns = computed<{ left: SecondhandListing[]; right: SecondhandListing[] }>(() => {
  const left: SecondhandListing[] = []
  const right: SecondhandListing[] = []
  listings.value.forEach((item, index) => {
    (index % 2 === 0 ? left : right).push(item)
  })
  return { left, right }
})

/** minor（分）→ "299" / "299.5" / "299.99"：整数元省略小数，闲鱼式简洁价签。 */
function priceYuanMinorOf(minor: number): string {
  const yuan = Math.floor(minor / 100)
  const cents = minor % 100
  return cents === 0 ? String(yuan) : `${yuan}.${String(cents).padStart(2, '0')}`
}

function priceYuanOf(listing: SecondhandListing): string {
  return priceYuanMinorOf(listing.priceAmountMinor)
}

function listingPriceLabelOf(listing: SecondhandListing): string {
  return listing.priceAmountMinor === 0
    ? t('mini.secondhandV2.freeGift')
    : `¥${priceYuanOf(listing)}`
}

/** 全页统一价签：带 ¥ 符号 + 元位整数省略小数（与发现瀑布流一致）。
 *  原先商品列表用 "¥299"、订单实付款/我的在售用 formatMoney 的 "¥299.00"，同页两种价签；
 *  统一走这里，避免 ¥299 与 ¥299.00 混用。本系统币种恒为 CNY。 */
function priceText(minor: number): string {
  return `¥${priceYuanMinorOf(minor)}`
}

/** 订单状态筛选 Tab（对标闲鱼）：value 走契约 state 参数（服务端多轴谓词过滤）。 */
const ORDER_STATE_TABS = [
  { value: '', label: t('mini.common.all') },
  { value: 'AWAITING_PAYMENT', get label() { return t('mini.enums.data.awaiting-payment-2') } },
  { value: 'PAID', label: t('mini.tpl.awaiting-shipment') },
  { value: 'SHIPPED', label: t('mini.tpl.awaiting-delivery') },
  { value: 'COMPLETED', get label() { return t('mini.enums.data.completed') } },
  { value: 'REFUND_REQUESTED', get label() { return t('mini.enums.data.refunding') } },
  { value: 'REFUNDED', get label() { return t('mini.enums.data.refunded') } },
] as const
const orderStateFilter = ref('')

function setOrderStateFilter(value: string): void {
  orderStateFilter.value = value
  // 当前就在买卖 Tab 上：原位重拉（游标归零，过滤口径切换）
  void switchTab(activeTab.value)
}

/** 订单状态 → 详情头副文案（如实描述当前阶段，不承诺平台外的赔付口径）。 */
const ORDER_STATE_META: Record<string, { hint: string; tone: 'warn' | 'info' | 'success' | 'danger' | 'neutral' }> = {
  CREATED: { hint: t('mini.tpl.creating-order'), tone: 'neutral' },
  AWAITING_PAYMENT: { hint: t('mini.tpl.please-pay-soon-unpaid-orders-close-automaticall'), tone: 'warn' },
  PAID: { hint: t('mini.tpl.escrow-received-the-seller-will-ship-soon-or-arr'), tone: 'info' },
  SHIPPED: { hint: t('mini.tpl.item-delivered-confirm-receipt-after-checking'), tone: 'info' },
  CONFIRMED: { hint: t('mini.tpl.receipt-confirmed-waiting-for-the-seller-to-rele'), tone: 'info' },
  REFUND_REQUESTED: { hint: t('mini.tpl.refund-in-progress-request-arbitration-if-platfo'), tone: 'danger' },
  REFUNDED: { hint: t('mini.tpl.payment-refunded'), tone: 'neutral' },
  COMPLETED: { hint: t('mini.tpl.trade-complete-escrow-released'), tone: 'success' },
  CLOSED: { hint: t('mini.tpl.order-closed-item-relisted'), tone: 'neutral' },
}

function orderStateToneOf(state: string): string {
  return ORDER_STATE_META[state]?.tone ?? 'neutral'
}

function orderStateHintOf(state: string, order?: SecondhandOrder): string {
  if (order && isZeroPaySubsidizedOrder(order)) return t('mini.tpl.awaiting-shipment')
  return ORDER_STATE_META[state]?.hint ?? ''
}

/**
 * 跑腿状态分组（V155）：服务端只下发 `ErrandOrderState` 原词，分组在这里按**同一份终态判据**派生
 * （三种完成态 = 已完成；CANCELLED = 已取消；其余含待支付/待接单/履约中/待确认/争议 = 进行中）。
 * 不在这里另写一套 11 值词表——分组只有三档，词表在跑腿订单页自己维护。
 */
const ERRAND_COMPLETED_STATES = ['COMPLETED_MANUAL', 'COMPLETED_AUTO', 'COMPLETED_ADMIN']

function errandPhaseTextOf(state: string): string {
  if (ERRAND_COMPLETED_STATES.includes(state)) return t('mini.tpl.errand-phase-done')
  if (state === 'CANCELLED') return t('mini.tpl.errand-phase-cancelled')
  return t('mini.tpl.errand-phase-active')
}

/**
 * 口语化状态行（对标闲鱼："交易成功/交易关闭，有退款/等待见面交易"）：
 * 派生状态 + 退款事实（refundAmountMinor，服务端已落账的退款额）+ 交付方式（发货后可知）共同决定，
 * 不发明状态。用退款**金额**而不是工单号：契约不声明工单号（领域只把工单号当结算命令的幂等键），
 * 而"退过多少钱"才是订单聚合里的真事实。
 */
function isZeroPaySubsidizedOrder(order: SecondhandOrder): boolean {
  const fees = order.feeBreakdown
  return !order.freeGift && !!fees && fees.itemAmountMinor > 0 && fees.buyerTotalMinor === 0
}

function orderStateTextOf(order: SecondhandOrder): string {
  if (order.freeGift && order.state === 'AWAITING_PAYMENT') return t('mini.secondhandV2.giftWaitingSeller')
  if (order.state === 'AWAITING_PAYMENT' && isZeroPaySubsidizedOrder(order)) return t('mini.tpl.awaiting-shipment')
  if (order.state === 'COMPLETED') return t('mini.tpl.transaction-succeeded')
  if (order.state === 'REFUNDED') return t('mini.tpl.trade-closed-with-refund')
  if (order.state === 'CLOSED') return order.refundAmountMinor !== undefined ? t('mini.tpl.trade-closed-with-refund') : t('mini.tpl.transaction-closed')
  if (order.state === 'SHIPPED') {
    return order.deliveryMode === 'IN_PERSON' || order.deliveryMode === 'CAMPUS_PICKUP'
      ? t('mini.tpl.awaiting-in-person-trade')
      : t('mini.tpl.shipped-awaiting-confirmation')
  }
  if (order.state === 'CONFIRMED') return t('mini.tpl.confirmed-awaiting-release')
  if (order.state === 'PAID') return t('mini.tpl.paid-awaiting-shipment')
  if (order.state === 'AWAITING_PAYMENT') return t('mini.tpl.awaiting-payment')
  if (order.state === 'REFUND_REQUESTED') return t('mini.tpl.refund-in-progress')
  return orderStateLabel(order.state)
}

/** 详情头退款金额行（对标闲鱼"¥x 退款已从担保账户退回"）：仅在确有退款事实时出现。 */
function refundAmountTextOf(order: SecondhandOrder): string {
  return typeof order.refundAmountMinor === 'number' && order.refundAmountMinor > 0
    ? t('mini.secondhandOrder.refundReturned', { amount: priceYuanMinorOf(order.refundAmountMinor) })
    : ''
}

function giftClaimDeadlineTextOf(order: SecondhandOrder): string {
  if (!order.freeGift || !order.giftClaimDeadlineAt) return ''
  return t('mini.secondhandV2.giftClaimDeadline', { at: formatDateTime(order.giftClaimDeadlineAt) })
}

/**
 * 自动确认收货倒计时提示（2026-10-25 PM 审查 B）：仅 SHIPPED 态且契约下发 autoConfirmDeadlineAt 时显示。
 * 计算剩余天数/小时；逾期或已终态不显示（服务端会自动推进，前端只如实提示剩余时间）。
 */
// P2 修复（2026-11-07）：倒计时心跳——hints 在渲染时求值一次后不再衰减，页面停留
        // 时"剩 X 天/分钟"会变陈旧。30s 心跳驱动模板重算（errand-order 同款节奏）。
        const minuteTick = ref(0)
        let minuteTimer: ReturnType<typeof setInterval> | null = null
        onMounted(() => {
          minuteTimer = setInterval(() => { minuteTick.value += 1 }, 30_000)
        })
        onUnmounted(() => {
          if (minuteTimer !== null) clearInterval(minuteTimer)
        })

        function autoConfirmHintOf(order: SecondhandOrder): string {
  const deadline = (order as { autoConfirmDeadlineAt?: string | null }).autoConfirmDeadlineAt
  if (!deadline || order.state !== 'SHIPPED') return ''
  void minuteTick.value // 心跳依赖：tick 变化驱动模板重算本函数
  const ms = Date.parse(deadline) - Date.now()
  if (Number.isNaN(ms) || ms <= 0) return ''
  const days = Math.floor(ms / 86_400_000)
  const hours = Math.floor((ms % 86_400_000) / 3_600_000)
  if (days > 0) return t('mini.secondhandOrder.autoConfirmDays', { days })
  if (hours > 0) return t('mini.secondhandOrder.autoConfirmHours', { hours })
  return t('mini.secondhandOrder.autoConfirmSoon')
}

/**
 * 退款协商倒计时：服务端只下发截止时刻，文案在端上按剩余分钟派生。
 * 截止时刻与超时自动审批共用同一个窗口，到点后按买家主张额自动通过。
 */
function refundDeadlineHintOf(order: SecondhandOrder): string {
  if (order.state !== 'REFUND_REQUESTED' || !order.refundDecisionDeadlineAt) return ''
  void minuteTick.value // 心跳依赖
  const ms = Date.parse(order.refundDecisionDeadlineAt) - Date.now()
  if (Number.isNaN(ms) || ms <= 0) return ''
  const minutes = Math.max(1, Math.ceil(ms / 60_000))
  return t('mini.secondhandOrder.refundDeadlineHint', { minutes })
}

/**
 * 同一枚截止时刻，按"被约束的当事人"改人称：这个窗口约束的是卖家（不处理就自动退款），
 * 但详情状态头用的是第三人称播报（买家也要看懂"为什么卖家还没处理"）。
 * 卖家操作区不能只给第三人称——那里是卖家真正要动手的地方，得说"请你在 X 分钟内处理"。
 */
function sellerRefundDeadlineHintOf(order: SecondhandOrder): string {
  if (order.state !== 'REFUND_REQUESTED' || !order.refundDecisionDeadlineAt) return ''
  void minuteTick.value
  const ms = Date.parse(order.refundDecisionDeadlineAt) - Date.now()
  if (Number.isNaN(ms) || ms <= 0) return ''
  const minutes = Math.max(1, Math.ceil(ms / 60_000))
  return t('mini.secondhandOrder.sellerRefundDeadlineHint', { minutes })
}

/** 卖家拒绝退款留痕：理由随单回显，作为买家改权重提或发起仲裁的事实起点。 */
function refundRejectHintOf(order: SecondhandOrder): string {
  if (!order.refundRejectedAt || !order.refundRejectReason) return ''
  return t('mini.secondhandOrder.refundRejectedReason', { reason: order.refundRejectReason })
}

/** 商品图集数量：卡片右下"N图"角标（>1 才展示）。 */
function imageCountOf(listing: SecondhandListing): number {
  return listing.mediaIds?.length ?? 0
}

/** 卖家学生认证外显：AuthorSnapshotPublic.verification 的 VERIFIED 才展示徽标。 */
function sellerVerified(listing: SecondhandListing): boolean {
  return listing.seller?.verification === 'VERIFIED'
}

/**
 * 浏览量文案：PV（"N浏览"）+ UV 维度（V149，"M人看过·今日新增K"）。契约字段缺席即
 * 隐藏不编造——UV 两格只有详情出口下发，列表/橱窗按旧口径只显示 PV。
 */
function viewCountTextOf(listing: SecondhandListing): string {
  if (typeof listing.viewCount !== 'number' || listing.viewCount <= 0) return ''
  let text = t('mini.secondhandOrder.viewCountLine', { count: listing.viewCount })
  if (typeof listing.viewerCount === 'number' && listing.viewerCount > 0) {
    text += ' · ' + t('mini.secondhandOrder.viewerCountLine', { count: listing.viewerCount })
    if (typeof listing.newViewerCount === 'number' && listing.newViewerCount > 0) {
      text += t('mini.secondhandOrder.newViewerCountLine', { count: listing.newViewerCount })
    }
  }
  return text
}

/** 相对发布时间（复用全局 Threads 式中文口径），无法解析返回空串。 */
function relativeTimeOf(iso: string | undefined): string {
  return relativeTimeCn(iso)
}

function clearKeyword(): void {
  keyword.value = ''
  void searchListings()
}

function quickSearch(word: string): void {
  keyword.value = word
  void searchListings()
}

/** 订单卡封面直链：与商品图集同一 mediaId 键空间缓存；coverMediaId 缺席（软删/无图）= 灰底占位。 */
function orderCoverUrlOf(order: SecondhandOrder): string {
  const coverId = order.coverMediaId
  const cached = coverId ? listingMedia[coverId] : undefined
  return cached && !cached.failed ? cached.url : ''
}

async function ensureOrderCover(order: SecondhandOrder): Promise<void> {
  const coverId = order.coverMediaId
  if (!coverId) return
  const cached = listingMedia[coverId]
  // 与商品图集同一 TTL 口径：签名直链分钟级过期，过期/失败满 30 秒允许重取（下拉刷新可自愈）。
  if (cached && !cached.failed && Date.now() - cached.at < MEDIA_URL_TTL_MS) return
  if (cached && cached.failed && Date.now() - cached.at < MEDIA_FAILURE_RETRY_MS) return
  listingMedia[coverId] = { url: '', failed: false, at: Date.now() }
  try {
    const download = await getMediaDownloadUrl(coverId)
    if (listingMedia[coverId]) {
      listingMedia[coverId].url = download.url
      listingMedia[coverId].at = Date.now()
    }
  } catch {
    // 取链失败按"无图"呈现，不因封面挂掉整卡
    if (listingMedia[coverId]) {
      listingMedia[coverId].failed = true
      listingMedia[coverId].at = Date.now()
    }
  }
}

/** 点订单卡 → 订单详情视图（activeOrder 复用既有动作机件；封面直链与我的 id 异步就绪）。 */
function openOrderDetail(order: SecondhandOrder): void {
  activeOrder.value = order
  viewingListing.value = null
  viewingImageIndex.value = 0
  view.value = 'listing'
  state.value = 'success'
  void ensureOrderCover(order)
  void loadMyUserId()
}

let orderListingRequest = 0

/** 商品已到期、被违规下架或公开详情不可读时，从原订单展示只读卡片。 */
async function openOrderListing(order: SecondhandOrder): Promise<void> {
  if (state.value === 'loading') return
  const request = ++orderListingRequest
  const identity = currentIdentityGeneration()
  const originOrder = activeOrder.value
  const originView = view.value
  const originTab = activeTab.value
  const current = () => request === orderListingRequest && identity === currentIdentityGeneration()
    && activeOrder.value === originOrder && view.value === originView && activeTab.value === originTab
  try {
    const listing = await getListing(order.listingId, { skipCache: true }).catch((cause: unknown) => {
      if (cause instanceof V2ApiError && [403, 404, 410].includes(cause.httpStatus)) return null
      throw cause
    })
    if (!current()) return
    if (!listing || listing.saleExpiredAt || listing.takedownAt) {
      const historical = await getSecondhandOrder(order.id, { skipCache: true })
      if (!current()) return
      if (historical.listingId !== order.listingId) {
        feigeToast(t('mini.secondhandOrder.unavailable'))
        return
      }
      await Taro.showModal({
        title: historical.listingTitle || t('mini.chat.listingHistory'),
        content: t('mini.secondhandOrder.historyOrderAmount', { amount: priceText(historical.amountMinor) }),
        showCancel: false,
      })
      return
    }
    // 换商品清掉上一家的下单留言/自取地点
    if (viewingListing.value?.id !== listing.id) {
      pickupAddress.value = ''
      remark.value = ''
    }
    viewingListing.value = listing
    activeOrder.value = null
    viewingImageIndex.value = 0
    view.value = 'listing'
    void ensureListingMedia(listing)
    loadListingInteractions(listing)
  } catch {
    if (current()) feigeToast(t('mini.secondhandOrder.unavailable'))
  }
}

function openSupportTicket(type: 'SECONDHAND_LISTING' | 'SECONDHAND_ORDER', id: string, category?: 'PAYMENT'): void {
  const categoryParam = category ? `&category=${category}` : ''
  void Taro.navigateTo({ url: `/v2/pages/feedback/index?sourceType=${type}&sourceId=${encodeURIComponent(id)}${categoryParam}&__lc=native` })
}

async function copyOrderNo(order: SecondhandOrder): Promise<void> {
  if (!order.orderNo) return
  // P3-3：原来是 `void setClipboardData?.(...)` + 无条件提示"已复制"——成了也报、没成也报，
  // 用户去粘贴拿到的是上一次的剪贴板内容。改为按真实结局提示。
  const outcome = await copyText(order.orderNo)
  feigeToast(outcome.copied ? t('mini.tpl.order-number-copied') : copyFailureHint(outcome.reason))
}

function goPublish(): void {
  void Taro.navigateTo?.({ url: '/v2/pages-trade/listing-publish/index' })
}

/**
 * 已支付未发货才展示直接退款；已发货后服务端只认仲裁（TRADE_ALREADY_SHIPPED），
 * 客户端不渲染保证失败的按钮，改由仲裁入口承接。是否真的可退以服务端退款事实为准
 * （refundAmountMinor：订单聚合已落账的退款额；部分退款同样不该再开一次"直接退款"）。
 */
function canRequestRefund(order: SecondhandOrder): boolean {
  if (order.refundAmountMinor !== undefined) return false
  return order.state === 'PAID'
}

/**
 * 争议入口：已发货/已确认收货/退款处理中且仲裁未开启时，买卖双方都能发起仲裁
 * （契约 openSecondhandArbitration 角色为 STUDENT，不限于卖家）。
 */
function canOpenArbitration(order: SecondhandOrder): boolean {
  if (order.arbitrationState !== undefined && order.arbitrationState !== 'NONE') return false
  return order.state === 'SHIPPED' || order.state === 'REFUND_REQUESTED' || order.state === 'CONFIRMED'
}

/**
 * 卖家登记退货入口（P1 修复：裁决全额退款的物理前提）。
 *
 * 领域对 REFUND_FULL 的执行硬性要求"货先回到卖家手里"，而把发货轴推到 RETURNED 的
 * 只有这一步。入口刻意收得很紧，三缺一就不给按钮：
 *  ① 我是卖家——登记的是"我收到了退货"这一事实，买家/第三人点了必然 403；
 *  ② 订单还在 SHIPPED/CONFIRMED——领域只接受这两种物流态登记退货；
 *  ③ 有未了结的仲裁案（OPEN 含"已裁决未执行"）——没有争议时给这个按钮会让健康订单
 *     卡在 RETURNED：买家再也无法确认收货（领域要求物流态为 SHIPPED），订单直接死锁。
 */
function canReturnGoods(order: SecondhandOrder): boolean {
  // 用订单身份而非 activeTab 判断卖家：深链进详情视图时 activeTab 可能不是 SELLER，
  // 但卖家在详情粘性栏同样需要登记退货入口。
  if (!isMyOrderSeller(order)) return false
  if (order.state !== 'SHIPPED' && order.state !== 'CONFIRMED') return false
  return order.arbitrationState === 'OPEN'
}

/** 交易对方快照 id：买家看卖家、卖家看买家；详情视图以"非我一方"为准（我的 id 未就绪时回落卖家）。
 *  快照缺失/脱敏时不提供 DM 入口。 */
function counterpartyId(order: SecondhandOrder): string {
  if (view.value === 'listing') {
    const sellerIsMe = myUserId.value !== '' && order.seller?.authorId === myUserId.value
    const peer = sellerIsMe ? order.buyer : order.seller
    return peer && !peer.masked && !peer.disabled ? peer.authorId : ''
  }
  const peer = activeTab.value === 'BUYER' ? order.seller : order.buyer
  return peer && !peer.masked && !peer.disabled ? peer.authorId : ''
}

function counterpartyHandle(order: SecondhandOrder): string {
  const peer = activeTab.value === 'BUYER' ? order.seller : order.buyer
  return peer?.handle ?? t('mini.common.unknown')
}

/** 联系对方：用订单快照的商品范围开聊，避免复用双方的论坛私信。 */
async function contactOrderPeer(order: SecondhandOrder): Promise<void> {
  const peerId = counterpartyId(order)
  if (!peerId) return
  try {
    const conversation = await createDmConversation({ peerUserId: peerId, source: 'ORDER', listingId: order.listingId })
    await Taro.navigateTo({
      url: `/v2/pages/chat/index?id=${conversation.id}&listingId=${order.listingId}&orderId=${order.id}`,
    })
  } catch (cause) {
    dedupeToast(errorTextOf(cause, t('mini.common.dmCreateFailed')))
  }
}

/** 底部"聊一聊"按钮可见性：有卖家 authorId 且非匿名（匿名商品 seller.authorId 是别名，不可通信）。 */
function canContactSeller(listing: SecondhandListing): boolean {
  if (!listing.seller?.authorId) return false
  if (listing.anonymous && !isViewingOwnListing(listing)) return false
  return true
}

/** 联系卖家（商品视图）：契约要求 source=LISTING 时 listingId 必填——不带它，服务端的商品准入与会话绑定都不发生。 */
async function contactListingSeller(): Promise<void> {
  const listing = viewingListing.value
  const sellerId = listing?.seller?.authorId
  if (!listing || !sellerId) return
  // 匿名商品的 seller.authorId 是服务端别名，不是可通信的账号：拿它建会话只会打给一个不存在的用户。
  // 准入只认 (peerUserId, listingId) 成对，后端没有"按商品找卖家"的入口 → 如实引导到公开留言区。
  if (listing.anonymous && !isViewingOwnListing(listing)) {
    feigeToast(t('mini.secondhandOrder.anonymousHint'))
    return
  }
  try {
    const conversation = await createDmConversation({
      peerUserId: sellerId,
      source: 'LISTING',
      listingId: listing.id,
    })
    // 商品上下文随跳转传递（IM 打磨 2026-10-24）：聊天页钉住"聊的是哪个商品"，可一键回商品页
    const title = encodeURIComponent(listing.title ?? '')
    await Taro.navigateTo({
      url: `/v2/pages/chat/index?id=${conversation.id}&listingId=${listing.id}&listingTitle=${title}`,
    })
  } catch (cause) {
    dedupeToast(errorTextOf(cause, t('mini.common.dmCreateFailed')))
  }
}

function setCardFeedback(orderId: string, ok: boolean, text: string, supportReason: 'payment' | 'refund' | null = null): void {
  actionOk.value = ok
  feedback.value = text
  feedbackOrderId.value = orderId
  paymentSupportReason.value = supportReason
}

// ---------- P2-1 关注卖家 / P2-6 我想要 ----------
const sellerFollowed = ref(false)
const followLoading = ref(false)
const wantPending = ref(false)

/** 进入详情时拉取关注状态（匿名/自己商品不发起）。 */
async function loadFollowState(listing: SecondhandListing): Promise<void> {
  const sellerId = listing.seller?.authorId
  sellerFollowed.value = false
  if (!sellerId || (listing.anonymous && !isViewingOwnListing(listing))) return
  try {
    const stateResult = await getSellerFollowState(sellerId)
    sellerFollowed.value = stateResult.followed
  } catch {
    // 关注状态读取失败不阻塞详情：按钮按未关注渲染，点按仍会幂等切换
  }
}

async function toggleFollowSeller(): Promise<void> {
  const listing = viewingListing.value
  const sellerId = listing?.seller?.authorId
  if (!listing || !sellerId || followLoading.value) return
  followLoading.value = true
  try {
    const next = sellerFollowed.value
      ? await unfollowSeller(sellerId)
      : await followSeller(sellerId)
    sellerFollowed.value = next.followed
    feigeToast(next.followed ? t('mini.secondhandV2.followSuccess') : t('mini.secondhandV2.unfollowSuccess'))
  } catch (cause) {
    dedupeToast(errorTextOf(cause, t('mini.common.followFailed')))
  } finally {
    followLoading.value = false
  }
}

/** P2-6 我想要：调 inquire 生成/复用卖家会话（服务端绑定商品卡），toast 后询问是否跳聊天。 */
async function handleInquire(): Promise<void> {
  const listing = viewingListing.value
  if (!listing || wantPending.value) return
  const sellerId = listing.seller?.authorId
  if (!sellerId) return
  if (listing.anonymous && !isViewingOwnListing(listing)) {
    feigeToast(t('mini.secondhandOrder.anonymousHint'))
    return
  }
  wantPending.value = true
  try {
    const result = await inquireSellerListing(listing.id)
    feigeToast(t('mini.secondhandV2.wantConnected'), { icon: 'success' })
    // 会话已生成/复用并由服务端绑定商品卡：toast 后直接跳进聊天页（用户点"我想要"即意图联系卖家）
    const title = encodeURIComponent(listing.title ?? '')
    await Taro.navigateTo({
      url: `/v2/pages/chat/index?id=${result.conversationId}&listingId=${listing.id}&listingTitle=${title}`,
    })
  } catch (cause) {
    dedupeToast(errorTextOf(cause, t('mini.common.dmCreateFailed')))
  } finally {
    wantPending.value = false
  }
}

/** 动作返回的是迁移后的订单：就地替换三个视图里的同 id 订单，保证所有视图一致。 */
function replaceOrder(updated: SecondhandOrder): void {
  const previous = activeOrder.value
  if (previous?.id === updated.id) {
    activeOrder.value = updated
    // 同 id 就地替换不触发 activeOrder.id 的 watch：状态轴动了就重拉时间线，
    // 否则"订单状态轨迹"停在动作前（同意/拒绝退款、发货、确认收货后缺最后一行，重进详情才恢复）。
    if (previous.state !== updated.state) void loadOrderTimeline(updated.id)
  }
  for (const list of [buyerOrders, sellerOrders]) {
    const index = list.value.findIndex((item) => item.id === updated.id)
    if (index >= 0) list.value.splice(index, 1, updated)
  }
}

// ---------- 加载 ----------

// 页面级代际守卫：发现/订单 Tab 共用同一 state，快速切 Tab 时后到的旧响应
// 不得覆盖新 Tab 的数据（含游标），否则翻页会把 A 角色的游标喂给 B 角色。
let viewGeneration = 0

/** 发现列表的查询参数：首屏与翻页必须同源——翻页漏带筛选会把"无筛选"的下一页追加进筛选结果。 */
function discoverQuery(): Parameters<typeof listListings>[0] {
  const trimmed = keyword.value.trim()
  const minMinor = priceFilterMinorOf(filterMinPrice.value)
  const maxMinor = priceFilterMinorOf(filterMaxPrice.value)
  const home = sortMode.value === 'HOME' && !trimmed && !filterCategory.value && !filterCondition.value && !filterCampus.value
    && minMinor === null && maxMinor === null
  return {
    limit: PAGE_LIMIT,
    sort: sortMode.value === 'HOME' ? 'LATEST' : sortMode.value,
    ...(home ? { home: true } : {}),
    ...(trimmed ? { keyword: trimmed } : {}),
    ...(filterCategory.value ? { category: filterCategory.value } : {}),
    ...(filterCampus.value ? { campusId: filterCampus.value } : {}),
    ...(filterCondition.value ? { conditionLevel: filterCondition.value as SecondhandListing['conditionLevel'] } : {}),
    ...(minMinor !== null && !Number.isNaN(minMinor) ? { minPriceMinor: minMinor } : {}),
    ...(maxMinor !== null && !Number.isNaN(maxMinor) ? { maxPriceMinor: maxMinor } : {}),
  }
}

async function loadDiscover(): Promise<void> {
  const generation = ++viewGeneration
  state.value = 'loading'
  errorText.value = ''
  listingsError.value = ''
  try {
    const page = await listListings(discoverQuery())
    if (generation !== viewGeneration) return
    listings.value = page.items
    listingsCursor.value = page.nextCursor
    listingsMore.value = page.hasMore && page.nextCursor !== null
    state.value = 'success'
    for (const item of page.items) void ensureListingMedia(item, 'cover')
  } catch (cause) {
    if (generation !== viewGeneration) return
    // 发现列表接口失败时如实展示错误（后端未就绪/网关异常都直接可见），不伪装成空列表
    const info = describePageError(cause, t('mini.tpl.failed-to-load-listings'))
    errorText.value = info.text
    errorKind.value = info.kind
    state.value = 'error'
  }
}

async function loadMoreListings(): Promise<void> {
  if (!listingsCursor.value || listingsLoadingMore.value) return
  const generation = viewGeneration
  const query = discoverQuery()
  listingsLoadingMore.value = true
  listingsError.value = ''
  try {
    const page = await listListings({ ...query, cursor: listingsCursor.value })
    if (generation !== viewGeneration) return
    listings.value = [...listings.value, ...page.items]
    listingsCursor.value = page.nextCursor
    listingsMore.value = page.hasMore && page.nextCursor !== null
    for (const item of page.items) void ensureListingMedia(item, 'cover')
  } catch (cause) {
    if (generation !== viewGeneration) return
    if (query?.home && cause instanceof V2ApiError && cause.code === 'OPTIMISTIC_LOCK_CONFLICT') {
      await loadDiscover()
      return
    }
    listingsError.value = errorTextOf(cause, t('mini.common.loadMoreFailed'))
  } finally {
    listingsLoadingMore.value = false
  }
}

function searchListings(): Promise<void> {
  listingsCursor.value = null
  return loadDiscover()
}

async function loadOrders(role: 'BUYER' | 'SELLER', cursor?: string): Promise<void> {
  // 首屏加载才翻整页 loading；游标加载只挂 loadingMore，避免"加载更多"整页闪烁、丢滚动位置
  const generation = ++viewGeneration
  if (!cursor) {
    state.value = 'loading'
    errorText.value = ''
  }
  ordersError.value = ''
  try {
    const page = await listSecondhandOrders({ role, limit: PAGE_LIMIT,
      ...(cursor ? { cursor } : {}),
      ...(orderStateFilter.value ? { state: orderStateFilter.value as SecondhandOrder['state'] } : {}) })
    if (generation !== viewGeneration) return
    if (role === 'BUYER') buyerOrders.value = cursor ? [...buyerOrders.value, ...page.items] : page.items
    else sellerOrders.value = cursor ? [...sellerOrders.value, ...page.items] : page.items
    ordersCursor.value = page.nextCursor
    ordersMore.value = page.hasMore && page.nextCursor !== null
    state.value = 'success'
    for (const order of page.items) void ensureOrderCover(order)
    await loadRatingsForOrders(page.items, role, generation)
  } catch (cause) {
    if (generation !== viewGeneration) return
    if (cursor) {
      // 游标加载失败：行内可重试，不把已渲染的列表整个翻成 error 态
      ordersError.value = errorTextOf(cause, t('mini.common.loadMoreFailed'))
    } else {
      const info = describePageError(cause, t('mini.tpl.failed-to-load-orders'))
      errorText.value = info.text
      errorKind.value = info.kind
      state.value = 'error'
    }
  }
}

function loadMoreOrders(): Promise<void> {
  if (!ordersCursor.value || ordersLoadingMore.value) return Promise.resolve()
  ordersLoadingMore.value = true
  const role = activeTab.value === 'SELLER' ? 'SELLER' : 'BUYER'
  return loadOrders(role, ordersCursor.value).finally(() => {
    ordersLoadingMore.value = false
  })
}

async function loadRatingsForOrders(orders: SecondhandOrder[], side: RatingSide, generation: number): Promise<void> {
  await Promise.all(orders.filter((order) => order.state === 'COMPLETED').map(async (order) => {
    const key = ratingKey(order.id, side)
    ratingStates[key] = 'loading'
    ratingErrors[key] = ''
    try {
      const ratings = await listSecondhandOrderRatings(order.id, { skipCache: true }) ?? []
      if (generation !== viewGeneration) return
      const ownRating = ratings.find((rating) => rating.side === side)
      if (ownRating) ratingFacts[key] = ownRating
      ratingStates[key] = ownRating ? 'success' : 'idle'
    } catch (cause) {
      if (generation !== viewGeneration) return
      ratingStates[key] = 'error'
      ratingErrors[key] = errorTextOf(cause, t('mini.tpl.failed-to-load-review-status-retry'))
    }
  }))
}

let latestSaleConfirmation: { identity: number; listingId: string; confirmedAt: string } | undefined

async function loadMine(cursor?: string): Promise<void> {
  const generation = ++viewGeneration
  const identity = currentIdentityGeneration()
  const sellerState = mineFilter.value
  if (!cursor) {
    state.value = 'loading'
    errorText.value = ''
    mineListings.value = []
    mineCursor.value = null
    mineMore.value = false
  }
  mineError.value = ''
  try {
    const page = await listMyListings({ limit: PAGE_LIMIT, state: sellerState, ...(cursor ? { cursor } : {}) })
    if (generation !== viewGeneration || identity !== currentIdentityGeneration()) return
    const confirmation = latestSaleConfirmation
    const items = page.items.map((item) => {
      if (confirmation?.identity !== identity || confirmation.listingId !== item.id) return item
      if (item.lastConfirmedOnSaleAt && Date.parse(item.lastConfirmedOnSaleAt) >= Date.parse(confirmation.confirmedAt)) {
        return item
      }
      return { ...item, lastConfirmedOnSaleAt: confirmation.confirmedAt }
    })
    mineListings.value = cursor ? [...mineListings.value, ...items] : items
    mineCursor.value = page.nextCursor
    mineMore.value = page.hasMore && page.nextCursor !== null
    state.value = 'success'
  } catch (cause) {
    if (generation !== viewGeneration || identity !== currentIdentityGeneration()) return
    if (cursor) {
      mineError.value = errorTextOf(cause, t('mini.common.loadMoreFailed'))
    } else {
      const info = describePageError(cause, t('mini.tpl.failed-to-load-my-items'))
      errorText.value = info.text
      errorKind.value = info.kind
      state.value = 'error'
    }
  }
}

function loadMoreMine(): Promise<void> {
  if (!mineCursor.value || mineLoadingMore.value) return Promise.resolve()
  mineLoadingMore.value = true
  return loadMine(mineCursor.value).finally(() => {
    mineLoadingMore.value = false
  })
}

async function handleConfirmOnSale(listing: SecondhandListing): Promise<void> {
  if (pendingListingId.value !== '') return
  pendingListingId.value = listing.id
  listingFeedbackId.value = ''
  const identity = currentIdentityGeneration()
  try {
    const result = await confirmSecondhandListingOnSale(listing.id)
    if (identity !== currentIdentityGeneration()) return
    latestSaleConfirmation = { identity, listingId: listing.id, confirmedAt: result.lastConfirmedOnSaleAt }
    const current = mineListings.value.find((item) => item.id === listing.id)
    if (current) current.lastConfirmedOnSaleAt = result.lastConfirmedOnSaleAt
    if (viewingListing.value?.id === listing.id) viewingListing.value.lastConfirmedOnSaleAt = result.lastConfirmedOnSaleAt
  } catch (cause) {
    if (identity !== currentIdentityGeneration()) return
    setListingFeedback(listing.id, false, errorTextOf(cause, t('mini.secondhandOrder.saleConfirmFailed')))
  } finally {
    pendingListingId.value = ''
  }
}

async function handleMarkSoldOffline(listing: SecondhandListing): Promise<void> {
  if (pendingListingId.value || !listing.version) return
  const identity = currentIdentityGeneration()
  pendingListingId.value = listing.id
  listingFeedbackId.value = ''
  try {
    const decision = await Taro.showModal({
      title: t('mini.secondhandOrder.markSoldOffline'),
      content: t('mini.secondhandOrder.soldOfflineConfirm'),
    })
    if (!decision.confirm || identity !== currentIdentityGeneration()) return
    const receipt = await markSecondhandListingSoldOffline(listing.id, listing.version)
    if (identity !== currentIdentityGeneration()) return
    feigeToast(t('mini.secondhandOrder.soldOffline'))
    if (viewingListing.value?.id === listing.id) {
      viewingListing.value = { ...viewingListing.value, state: 'SOLD', stockRemaining: 0, ...receipt }
    }
    if (view.value === 'tabs' && activeTab.value === 'MINE' && mineFilter.value === 'ON_SALE') {
      await setMineFilter('OFFLINE_SOLD')
    }
  } catch (cause) {
    if (identity === currentIdentityGeneration()) {
      setListingFeedback(listing.id, false, errorTextOf(cause, t('mini.secondhandOrder.soldOfflineFailed')))
    }
  } finally {
    pendingListingId.value = ''
  }
}

/** 卖家下架：二次确认后提交；重复下架由服务端 409 如实反馈。 */
async function handleDelist(listing: SecondhandListing): Promise<void> {
  if (pendingListingId.value !== '') return
  const identity = currentIdentityGeneration()
  pendingListingId.value = listing.id
  try {
    const confirmed = await Taro.showModal({
      get title() { return t('mini.enums.data.unlist-item') },
      content: t('mini.secondhandOrder.takeDownConfirm', { title: listing.title }),
    })
    if (!confirmed.confirm || identity !== currentIdentityGeneration()) return
    const removed = await removeSecondhandListing(listing.id)
    if (identity !== currentIdentityGeneration()) return
    // 就地用服务端回执替换该行：下架是单条状态变更，整页重拉会丢掉用户当前的
    // 筛选/滚动位置（也会让"已下架"反馈落后一拍）。回执就是权威状态。
    const index = mineListings.value.findIndex((item) => item.id === removed.id)
    if (index >= 0) mineListings.value.splice(index, 1, removed)
    if (viewingListing.value?.id === removed.id) viewingListing.value = removed
    setListingFeedback(removed.id, true, t('mini.tpl.removed'))
  } catch (cause) {
    if (identity !== currentIdentityGeneration()) return
    setListingFeedback(listing.id, false, errorTextOf(cause, t('mini.tpl.failed-to-unlist-try-again-later')))
  } finally {
    pendingListingId.value = ''
  }
}

// 商品卡反馈（下架动作不在订单卡上，单独一份反馈位）
const listingFeedbackId = ref('')
const listingFeedback = ref('')
const listingFeedbackOk = ref(false)
function setListingFeedback(listingId: string, ok: boolean, text: string): void {
  listingFeedbackOk.value = ok
  listingFeedback.value = text
  listingFeedbackId.value = listingId
}

// ---------- P2-4 我的在售/已下架子 tab + 重新上架/删除 ----------
const mineFilter = ref<MyListingState>('ON_SALE')
const mineEmptyText = computed(() => {
  if (mineFilter.value === 'OFFLINE_SOLD') return t('mini.secondhandOrder.soldOfflineEmpty')
  if (mineFilter.value === 'REMOVED') return t('mini.secondhandV2.deletedEmptyHint')
  return t('mini.tpl.no-listings-yet-post-one-from-the-me-tab')
})

function setMineFilter(filter: MyListingState): Promise<void> {
  if (mineFilter.value === filter) return Promise.resolve()
  mineFilter.value = filter
  return loadMine()
}

/** 在售视图聚合 ON_SALE/LOCKED/REVIEWING；已下架只看 REMOVED（SOLD 终态不进这两个自助视图）。 */
const visibleMineListings = computed<SecondhandListing[]>(() => {
  if (mineFilter.value === 'OFFLINE_SOLD') return mineListings.value.filter((item) => Boolean(item.soldOfflineAt))
  if (mineFilter.value === 'REMOVED') return mineListings.value.filter((item) => item.state === 'REMOVED')
  return mineListings.value.filter((item) => item.state === 'ON_SALE' || item.state === 'LOCKED' || item.state === 'REVIEWING')
})

/** 重新上架：REMOVED 复活为 ON_SALE，就地替换列表项。 */
async function handleRelist(listing: SecondhandListing): Promise<void> {
  if (pendingListingId.value !== '') return
  const identity = currentIdentityGeneration()
  pendingListingId.value = listing.id
  try {
    const policy = await getPublishPolicy({ skipCache: true })
    if (identity !== currentIdentityGeneration()) return
    if (policy.sellerTerms?.terms.length) {
      await Taro.navigateTo({ url: `/v2/pages-trade/listing-publish/index?listingId=${encodeURIComponent(listing.id)}&mode=relist` })
      return
    }
    if (listing.category) {
      const { categories } = await getSecondhandCategoryDisclosureTemplates({ skipCache: true })
      if (identity !== currentIdentityGeneration()) return
      const applicable = categories.some((template) => template.categoryCode === listing.category
        || template.categoryName === listing.category)
      if (applicable) {
        await Taro.navigateTo({ url: `/v2/pages-trade/listing-publish/index?listingId=${encodeURIComponent(listing.id)}&mode=relist` })
        return
      }
    }
    const consentToPublicIdentity = Boolean(listing.anonymous)
    if (consentToPublicIdentity) {
      const confirmed = await Taro.showModal({
        title: t('mini.secondhandV2.confirmIdentityRelistTitle'),
        content: t('mini.secondhandV2.confirmIdentityRelistBody'),
        confirmText: t('mini.secondhandV2.confirmIdentityRelistAction'),
        cancelText: t('mini.common.cancel'),
      }).catch(() => ({ confirm: false, cancel: true }))
      if (!confirmed.confirm || identity !== currentIdentityGeneration()) return
    }
    const relisted = await relistSecondhandListing(listing.id, consentToPublicIdentity)
    if (identity !== currentIdentityGeneration()) return
    if (viewingListing.value?.id === listing.id) viewingListing.value = relisted
    const result = relisted.state === 'REVIEWING'
      ? t('mini.secondhandV2.relistPendingReview')
      : t('mini.secondhandV2.relisted')
    setListingFeedback(consentToPublicIdentity ? relisted.id : listing.id, true, consentToPublicIdentity
      ? t('mini.secondhandV2.republishedWithIdentity')
      : result)
    if (view.value === 'tabs') {
      if (consentToPublicIdentity || listing.saleExpiredAt) mineFilter.value = 'ON_SALE'
      await loadMine()
    }
  } catch (cause) {
    if (identity !== currentIdentityGeneration()) return
    setListingFeedback(listing.id, false, errorTextOf(cause, t('mini.common.operationFailed')))
  } finally {
    if (identity === currentIdentityGeneration()) pendingListingId.value = ''
  }
}

/** 删除商品：二次确认后软删，从我的列表移除。 */
async function handleDeleteListing(listing: SecondhandListing): Promise<void> {
  if (pendingListingId.value !== '') return
  const confirmed = await Taro.showModal({
    title: t('mini.common.delete'),
    content: t('mini.secondhandV2.confirmDeleteListing'),
  }).catch(() => ({ confirm: false, cancel: true }))
  if (!confirmed.confirm) return
  pendingListingId.value = listing.id
  try {
    await deleteSecondhandListing(listing.id)
    feigeToast(t('mini.secondhandV2.listingDeleted'))
    await loadMine()
  } catch (cause) {
    setListingFeedback(listing.id, false, errorTextOf(cause, t('mini.common.deleteFailed')))
  } finally {
    pendingListingId.value = ''
  }
}

// ---------- 商品图片（契约 GET /media/{id}/download-url，短时效直链；与内容详情页同一机制） ----------

interface MediaViewState { url: string; failed: boolean; at: number }
/** 以 mediaId 为键的下载直链缓存：列表封面与商品视图图集共享，重复渲染不重复取链。 */
const listingMedia = reactive<Record<string, MediaViewState>>({})
/** 直链是服务端签名的分钟级短时效 URL：缓存过期/取链失败满 30 秒即可重取，否则长会话里图片会 403 变灰且永不恢复。 */
const MEDIA_URL_TTL_MS = 60_000
const MEDIA_FAILURE_RETRY_MS = 30_000

function coverUrlOf(listing: SecondhandListing): string {
  const coverId = listing.mediaIds?.[0]
  const state = coverId ? listingMedia[coverId] : undefined
  return state && !state.failed ? state.url : ''
}

/**
 * 解析商品图片直链：{@code cover} 只取首图（发现卡封面，一页 20 卡不至于打出几十个取链请求），
 * {@code all} 全量取（商品视图图集）。缓存带写入时刻：签名直链是分钟级 TTL，
 * 过期条目与"失败满 30 秒"的条目允许重取——旧实现一次写入永久命中（失败也写 failed=true），
 * 长会话里图片 403 变灰、下拉刷新也不恢复。
 */
async function ensureListingMedia(listing: SecondhandListing, scope: 'cover' | 'all' = 'all'): Promise<void> {
  const allIds = listing.mediaIds ?? []
  const ids = scope === 'cover' ? allIds.slice(0, 1) : allIds
  await Promise.all(ids.map(async (mediaId) => {
    const cached = listingMedia[mediaId]
    if (cached && !cached.failed && Date.now() - cached.at < MEDIA_URL_TTL_MS) return
    if (cached && cached.failed && Date.now() - cached.at < MEDIA_FAILURE_RETRY_MS) return
    listingMedia[mediaId] = { url: '', failed: false, at: Date.now() }
    try {
      const download = await getMediaDownloadUrl(mediaId)
      if (listingMedia[mediaId]) {
        listingMedia[mediaId].url = download.url
        listingMedia[mediaId].at = Date.now()
      }
    } catch {
      // 取链失败按"无图"呈现：卡片仍有标题/价格/成色，不因图挂掉整卡；满 30 秒后允许重取
      if (listingMedia[mediaId]) {
        listingMedia[mediaId].failed = true
        listingMedia[mediaId].at = Date.now()
      }
    }
  }))
}

/** 商品视图的已就绪图集（未取到链的不占位，就绪即追加）。 */
const viewingMediaUrls = computed<string[]>(() => {
  const ids = viewingListing.value?.mediaIds ?? []
  return ids
    .map((mediaId) => (listingMedia[mediaId] && !listingMedia[mediaId].failed ? listingMedia[mediaId].url : ''))
    .filter((url) => url !== '')
})

function previewListingMedia(index: number): void {
  const urls = viewingMediaUrls.value
  if (urls.length === 0) return
  void Taro.previewImage({ current: urls[index], urls })
}

function switchTab(tab: TabKey): Promise<void> {
  activeTab.value = tab
  if (tab === 'DISCOVER') return loadDiscover()
  if (tab === 'MINE') return loadMine()
  return loadOrders(tab)
}

/** 进入商品视图时加载互动层事实（想要/留言/卖家概览/同卖家在售/猜你喜欢/我的 id），各自独立失败不打断主视图。 */
function loadListingInteractions(listing: SecondhandListing): void {
  void refreshWantState(listing.id)
  comments.value = []
  commentsCursor.value = null
  commentsMore.value = false
  commentsError.value = ''
  void loadComments(listing.id)
  void loadMyUserId().then(() => {
    void loadSellerSummary(listing)
    void loadFollowState(listing)
  })
  // 同卖家在售先于猜你喜欢：猜你喜欢要按它去重，避免同一件货在两个推荐位重复出现
  void loadSellerOtherListings(listing).then(() => loadRelatedListings(listing))
}

async function openListing(listing: SecondhandListing): Promise<void> {
  // 换商品时清掉上一家的下单留言/自取地点，避免误带给错误卖家
  if (viewingListing.value?.id !== listing.id) {
    pickupAddress.value = ''
    remark.value = ''
  }
  viewingListing.value = listing
  resetListingAppeal()
  activeOrder.value = null
  viewingImageIndex.value = 0
  view.value = 'listing'
  state.value = 'success'
  void ensureListingMedia(listing)
  void loadListingOffers(listing)
  loadListingInteractions(listing)
}

async function loadListing(listingId: string): Promise<void> {
  state.value = 'loading'
  errorText.value = ''
  // 性能专项（2026-10-28）：身份查询与商品详情并行首发。原实现里 loadMyUserId 排在
  // getListing 之后，卖家概览/评分/关注态又排在身份之后——串行三个 RTT。
  // loadMyUserId 内部有 myUserId 缓存守卫，提前调用幂等，不改变任何裁决分支。
  void loadMyUserId()
  try {
    const listing = await getListing(listingId, { skipCache: true })
    viewingListing.value = listing
    resetListingAppeal()
    void loadListingOffers(listing)
    // 同一商品的在途订单面板不能在 onShow/下拉刷新时被清掉：用户刚下单后去聊天再回来，
    // 面板消失会重新显示"立即下单"，再点只会撞上"已锁定/售出"。换商品才清，同商品则静默刷新状态。
    const previousOrder = activeOrder.value
    if (previousOrder && previousOrder.listingId === listing.id) {
      void getSecondhandOrder(previousOrder.id)
        .then((fresh) => {
          if (activeOrder.value?.id === fresh.id) activeOrder.value = fresh
        })
        .catch(() => undefined)
    } else {
      activeOrder.value = null
    }
    viewingImageIndex.value = 0
    view.value = 'listing'
    state.value = 'success'
    void ensureListingMedia(listing)
    loadListingInteractions(listing)
  } catch (listingCause) {
    // ?id= 历史上也可能承载订单 id：商品查不到（404）时按订单详情兜底，两者都失败才是"不存在"。
    if (!(listingCause instanceof V2ApiError) || listingCause.httpStatus !== 404) {
      errorText.value = errorTextOf(listingCause, t('mini.tpl.failed-to-load-item'))
      state.value = 'error'
      return
    }
    try {
      activeOrder.value = await getSecondhandOrder(listingId)
      viewingListing.value = null
      viewingImageIndex.value = 0
      view.value = 'listing'
      state.value = 'success'
      void ensureOrderCover(activeOrder.value)
      // 与 openOrderDetail 对齐：详情粘性栏里"完成放款/登记退货/发货"这些只属于本人的动作
      // 全靠 myUserId 裁决。深链直达此前不加载身份，卖家从推送点进自己的订单详情会看不到任何主动作。
      void loadMyUserId()
      // 评价事实此前只在 loadOrders（Tab 列表路径）加载——深链订单详情的评价状态恒为 idle，
      // "已评价"永不出来、表单也出不来（ratingSideForView 现按订单角色派生，加载事实补齐闭环）。
      const order = activeOrder.value
      if (order.state === 'COMPLETED') {
        void loadMyUserId().then(() => {
          const side = ratingSideForView()
          if (side) void loadRatingsForOrders([order], side, viewGeneration)
        })
      }
    } catch (orderCause) {
      errorText.value = errorTextOf(orderCause, t('mini.secondhandOrder.empty'))
      state.value = orderCause instanceof V2ApiError && orderCause.httpStatus === 404 ? 'empty' : 'error'
    }
  }
}

function backToTabs(): void {
  view.value = 'tabs'
  viewingListing.value = null
  activeOrder.value = null
  // 详情里新创建/推进的订单要出现在对应列表里：回 Tab 时按当前 Tab 静默重拉
  // （switchTab 自带首屏 loading；详情动作路径此前已 replaceOrder 就地更新，这里只补"深链新建订单"的遗漏）。
  void switchTab(activeTab.value)
}

async function load(): Promise<void> {
  feedback.value = ''
  feedbackOrderId.value = ''
  listingFeedback.value = ''
  listingFeedbackId.value = ''
  // pendingOrderId/pendingListingId 是动作在途的防双击闸，只归各动作的 finally 复位。
  // 下拉刷新/onShow 重拉不得越权清空：动作 RTT 内清掉闸，按钮解锁、可再点一次，
  // 第二个动作靠服务端 409 兜底但会出脏错误提示。此前 load() 无条件清零，已在途即漏。
  if (listingParam.value) {
    await loadListing(listingParam.value)
    return
  }
  // 从聊天/支付等页面返回时：详情/下单视图原位刷新数据，不得把用户踢回 Tab 列表
  if (view.value === 'listing') {
    if (viewingListing.value) {
      const listingId = viewingListing.value.id
      try {
        const fresh = await getListing(listingId, { skipCache: true })
        if (view.value === 'listing' && viewingListing.value?.id === listingId) {
          viewingListing.value = fresh
          void ensureListingMedia(fresh)
        }
      } catch {
        // 刷新失败（商品恰被下架等）保留本地视图，用户仍可返回列表
      }
      return
    }
    if (activeOrder.value) {
      const orderId = activeOrder.value.id
      try {
        const fresh = await getSecondhandOrder(orderId)
        if (view.value === 'listing' && activeOrder.value?.id === orderId) replaceOrder(fresh)
      } catch {
        // 同上：保留本地视图
      }
      return
    }
  }
  // ?tab= 直达（profile「我的二手」入口）：只在首次加载生效——用户手动切 Tab 后返回页面不得被拉回
  if (!didApplyInitialTab) {
    didApplyInitialTab = true
    const wanted = routerParams().tab
    if (wanted === 'DISCOVER' || wanted === 'BUYER' || wanted === 'SELLER' || wanted === 'MINE') {
      activeTab.value = wanted
    }
  }
  view.value = 'tabs'
  if (activeTab.value === 'DISCOVER') await loadDiscover()
  else if (activeTab.value === 'MINE') await loadMine()
  else await loadOrders(activeTab.value)
}

let didApplyInitialTab = false

// ---------- 动作 ----------

/** 同一表单快照复用幂等键：超时重试不能换新键，否则服务端已落单时第二次会撞 CONFLICT。 */
let pendingCreateKey: string | null = null
let pendingCreateSignature = ''
const uncertainCreate = shallowRef<{ identity: number; listingId: string; pickup: string; remark: string;
  body: Parameters<typeof createSecondhandOrder>[0]; key: string } | null>(null)
const canRetryCreate = computed(() => uncertainCreate.value?.listingId === viewingListing.value?.id &&
  uncertainCreate.value?.identity === currentIdentityGeneration() &&
  uncertainCreate.value?.pickup === (meetingSelection.value ? '' : pickupAddress.value.trim()) &&
  JSON.stringify(uncertainCreate.value?.body.meeting) === JSON.stringify(meetingSelection.value) &&
  uncertainCreate.value?.remark === remark.value.trim())

function showPlacedOrder(order: SecondhandOrder): void {
  activeOrder.value = order
  pendingCreateKey = null
  pendingCreateSignature = ''
  uncertainCreate.value = null
  setCardFeedback(order.id, true, t('mini.tpl.order-created'))
  void ensureOrderCover(order)
  state.value = 'success'
  void requestSubscribe(['TRADE_ORDER'])
}

function listingImagesChanged(before: SecondhandListing, after: SecondhandListing): boolean {
  return (before.mediaIds ?? []).join() !== (after.mediaIds ?? []).join()
}

function listingDisclosureChanged(before: SecondhandListing, after: SecondhandListing): boolean {
  return JSON.stringify(before.disclosure) !== JSON.stringify(after.disclosure)
}

function showUpdatedCheckout(before: SecondhandListing, fresh: SecondhandListing,
  message = t('mini.secondhandOrder.checkoutListingChanged')): void {
  const imagesChanged = listingImagesChanged(before, fresh)
  viewingListing.value = fresh
  if (fresh.tradeMode !== 'F2F') meetingSelection.value = undefined
  if (imagesChanged) {
    viewingImageIndex.value = 0
    void ensureListingMedia(fresh)
  }
  if (fresh.priceAmountMinor === 0) myOffer.value = null
  if (before.description !== fresh.description || before.conditionLevel !== fresh.conditionLevel
      || imagesChanged || listingDisclosureChanged(before, fresh)) {
    previousCheckoutListing.value = before
  }
  setCardFeedback('create', false, message)
}

async function refreshCheckoutAfterPriceChange(before: SecondhandListing, identity: number,
  message = t('mini.secondhandOrder.checkoutListingChanged')): Promise<void> {
  const fresh = await getListing(before.id, { skipCache: true }).catch(() => null)
  if (identity !== currentIdentityGeneration() || viewingListing.value?.id !== before.id) return
  if (fresh) {
    showUpdatedCheckout(before, fresh, message)
  } else {
    setCardFeedback('create', false, message)
  }
}

async function handleCreateOrder(): Promise<void> {
  const listing = viewingListing.value
  if (!listing || pendingOrderId.value !== '') return
  const identity = currentIdentityGeneration()
  const meeting = meetingSelection.value
  const pickup = meeting ? '' : pickupAddress.value.trim()
  const note = remark.value.trim()
  const retry = canRetryCreate.value ? uncertainCreate.value : null
  // 只有 ON_SALE 可下单（服务端对非在售一律 409）：深链进来看到"立即下单"是点一个必败的按钮
  if (listing.state !== 'ON_SALE' && !retry) {
    setCardFeedback('create', false,
      t('mini.secondhandOrder.orderBlockedByState', { state: listingStateLabel(listing.state) }))
    return
  }
  pendingOrderId.value = 'create'
  feedback.value = ''
  try {
    if (retry) {
      const order = await createSecondhandOrder(retry.body, { skipRetry: true, idempotencyKey: retry.key })
      if (identity === currentIdentityGeneration() && viewingListing.value?.id === listing.id) showPlacedOrder(order)
      return
    }
    if (checkoutTermsPhase.value !== 'ready' && !await reloadCheckoutTerms()) {
      setCardFeedback('create', false, t('mini.secondhandOrder.termsRetry'))
      return
    }
    if (checkoutTerms.value.some((term) => term.explicitConsentRequired && !acceptedTermIds.value.includes(term.revisionId))) {
      setCardFeedback('create', false, t('mini.secondhandOrder.termsConfirmationRequired'))
      return
    }
    const fresh = await getListing(listing.id, { skipCache: true })
    if (identity !== currentIdentityGeneration() || viewingListing.value?.id !== listing.id) return
    viewingListing.value = fresh
    if (fresh.state !== 'ON_SALE') {
      setCardFeedback('create', false,
        t('mini.secondhandOrder.orderBlockedByState', { state: listingStateLabel(fresh.state) }))
      return
    }
    if ((listing.version !== undefined && fresh.version !== undefined && listing.version !== fresh.version)
      || listing.priceAmountMinor !== fresh.priceAmountMinor || listing.currency !== fresh.currency
      || listing.description !== fresh.description || listing.conditionLevel !== fresh.conditionLevel
      || listingImagesChanged(listing, fresh) || listingDisclosureChanged(listing, fresh)
      || listing.tradeMode !== fresh.tradeMode || listing.tradeLocation !== fresh.tradeLocation
      || listing.weightGrams !== fresh.weightGrams) {
      showUpdatedCheckout(listing, fresh)
      return
    }
    const accepted = fresh.priceAmountMinor === 0 ? null : acceptedOffer.value
    const quote = await getSecondhandCheckoutQuote(fresh.id, accepted?.id).catch((cause: unknown) => {
      if (identity === currentIdentityGeneration() && viewingListing.value?.id === listing.id) {
        setCardFeedback('create', false, errorTextOf(cause, t('mini.secondhandOrder.createFailed')))
        void loadRestockSubscription()
        void loadListingOffers(fresh)
      }
      return null
    })
    if (!quote || identity !== currentIdentityGeneration() || viewingListing.value?.id !== listing.id) return
    if ((fresh.version !== undefined && quote.listingVersion !== fresh.version)
        || quote.itemAmountMinor !== (accepted?.amountMinor ?? fresh.priceAmountMinor)
        || quote.currency !== (accepted?.currency ?? fresh.currency)) {
      await refreshCheckoutAfterPriceChange(fresh, identity)
      return
    }
    const expiresAt = Date.parse(quote.expiresAt)
    const deadlineWasAhead = expiresAt > Date.now()
    if (quote.itemAmountMinor > 0 || quote.buyerTotalMinor > 0) {
      const amounts = [
        `${t('mini.tpl.feeItemAmount')} ${priceText(quote.itemAmountMinor)}`,
        `${t('mini.tpl.feeBuyerService')} ${priceText(quote.buyerServiceFeeMinor)}`,
        `${t('mini.tpl.feeErrandFee')} ${priceText(quote.errandFeeMinor)}`,
        ...(quote.subsidyDiscountMinor > 0
          ? [`${t('mini.secondhandOrder.checkoutSubsidyDiscount')} -${priceText(quote.subsidyDiscountMinor)}`]
          : []),
        `${t('mini.secondhandOrder.checkoutBuyerPayable')} ${priceText(quote.buyerTotalMinor)}`,
      ]
      if (quote.paymentChannel) {
        amounts.push(`${t('mini.tpl.channel-label')} ${PAY_CHANNEL_LABELS[quote.paymentChannel] ?? quote.paymentChannel}`)
      }
      if (Number.isFinite(expiresAt)) {
        amounts.push(t('mini.secondhandOrder.checkoutQuoteUntil', { at: formatDateTime(quote.expiresAt) }))
      }
      const decision = await Taro.showModal({ title: t('mini.tpl.confirm-order'), content: amounts.join('\n') })
      if (!decision.confirm || identity !== currentIdentityGeneration() || viewingListing.value?.id !== listing.id) return
    }
    // 本机时钟可能偏快，只有确认期间跨过截止时间才在本地提前提示。最终以下单接口为准。
    if (deadlineWasAhead && Date.now() >= expiresAt) {
      setCardFeedback('create', false, t('mini.secondhandOrder.checkoutQuoteExpired'))
      return
    }
    const body = {
      listingId: fresh.id,
      amountMinor: quote.itemAmountMinor,
      currency: quote.currency,
      listingVersion: quote.listingVersion,
      quoteFingerprint: quote.quoteFingerprint,
      ...(pickup ? { pickupAddress: pickup } : {}),
      ...(meeting ? { meeting } : {}),
      ...(note ? { remark: note } : {}),
      ...(accepted ? { offerId: accepted.id } : {}),
      ...(acceptedTermIds.value.length ? { consentedAgreementRevisionIds: [...acceptedTermIds.value].sort() } : {}),
    }
    const signature = JSON.stringify(body)
    if (!pendingCreateKey || pendingCreateSignature !== signature) {
      pendingCreateKey = generateIdempotencyKey()
      pendingCreateSignature = signature
    }
    uncertainCreate.value = { identity, listingId: listing.id, pickup, remark: note, body, key: pendingCreateKey }
    const order = await createSecondhandOrder(body, {
      skipRetry: true,
      idempotencyKey: pendingCreateKey,
    })
    if (identity === currentIdentityGeneration() && viewingListing.value?.id === listing.id) showPlacedOrder(order)
  } catch (cause) {
    if (identity !== currentIdentityGeneration() || viewingListing.value?.id !== listing.id) return
    if (cause instanceof V2ApiError && cause.httpStatus >= 400 && cause.httpStatus < 500 && !cause.retryable) {
      uncertainCreate.value = null
    }
    if (cause instanceof V2ApiError && cause.code === 'OPTIMISTIC_LOCK_CONFLICT') {
      uncertainCreate.value = null
      await refreshCheckoutAfterPriceChange(listing, identity, t('mini.secondhandOrder.checkoutQuoteStale'))
      if (identity === currentIdentityGeneration() && viewingListing.value?.id === listing.id) {
        void loadListingOffers(viewingListing.value)
      }
      return
    }
    if (cause instanceof V2ApiError && cause.code === 'CONFLICT') {
      if (meeting) {
        setCardFeedback('create', false, errorTextOf(cause, t('mini.secondhandMeeting.retry')))
        return
      }
      const previousTerms = checkoutTerms.value
        .map((term) => [term.revisionId, term.explicitConsentRequired]).join('|')
      if (await reloadCheckoutTerms() && previousTerms !== checkoutTerms.value
        .map((term) => [term.revisionId, term.explicitConsentRequired]).join('|')) {
        setCardFeedback('create', false, t('mini.secondhandOrder.termsChanged'))
        return
      }
    }
    setCardFeedback('create', false, cause instanceof V2ApiError && cause.code === 'CONFLICT'
      ? t('mini.tpl.this-item-cannot-be-ordered-now-locked-or-sold')
      : errorTextOf(cause, t('mini.secondhandOrder.createFailed')))
  } finally {
    pendingOrderId.value = ''
  }
}

/**
 * 买家待支付订单发起支付（POST /secondhand/orders/{id}/pay，幂等键必填 + skipRetry）。
 * 契约事实：201 = PaymentOrder 支付意图；渠道未装配 503 CAPABILITY_NOT_CONFIGURED →
 * "支付渠道未开通"如实文案。收银台参数（gatewayParams）下发齐备时调起微信支付，
 * 调起结果只作为提示——钱是否到账始终以服务端订单状态（渠道回调）为准。
 */
async function recoverPayment(): Promise<void> {
  const generation = currentIdentityGeneration()
  try {
    const attempt = await recoverLatestPayment('secondhand')
    if (!attempt || generation !== currentIdentityGeneration()) return
    const message = paymentOutcomeText(attempt.outcome, t)
    setCardFeedback(attempt.bizKey.slice('secondhand:'.length), true, message)

  } catch {
    if (generation !== currentIdentityGeneration()) return
    // 订单页保留原单操作入口，可再次主动查询。
  }
}

async function handlePay(order: SecondhandOrder): Promise<void> {
  if (order.freeGift) {
    feigeToast(t('mini.secondhandV2.freeGiftNoPayment'))
    return
  }
  if (pendingOrderId.value !== '') return
  const generation = currentIdentityGeneration()
  pendingOrderId.value = order.id
  try {
    let created: PaymentOrder | undefined
    const flow = await runPaymentFlow({
      bizKey: `secondhand:${order.id}`,
      h5: isH5,
      createIntent: async (idempotencyKey) => {
        const intent = await paySecondhandOrder(order.id, { idempotencyKey, skipRetry: true })
        created = intent
        return { paymentId: intent.id, status: intent.status, channel: intent.channel, gatewayParams: intent.gatewayParams }
      },
    })
    // 回读订单刷新本地状态；回读失败不掩盖"意图已创建"这一服务端事实
    if (generation !== currentIdentityGeneration()) return
    if (created) paymentOrder.value = created
    const refreshed = await getSecondhandOrder(order.id).catch(() => undefined)
    if (generation !== currentIdentityGeneration()) return
    if (refreshed) replaceOrder(refreshed)
    const intent = flow.order ?? paymentOrder.value
    if (generation !== currentIdentityGeneration()) return
    if (flow.outcome === 'refunded' || flow.outcome === 'partial-refunded' || flow.outcome === 'closed') {
      setCardFeedback(order.id, true, paymentOutcomeText(flow.outcome, t))
    } else if (flow.outcome === 'paid') {
      setCardFeedback(order.id, true, t('mini.tpl.payment-invoked-check-the-server-order-status-fo'))
    } else if (flow.outcome === 'pending') {
      setCardFeedback(order.id, true, t('mini.tpl.payment-invoked-check-the-server-order-status-fo'))
    } else if (flow.outcome === 'cancelled') {
      // flow.reason 在取消路径是宿主原始 errMsg（如 "requestPayment:fail cancel"），
      // 对用户没有信息量还暴露英文内部串：一律落统一的"已取消或支付失败"文案。
      setCardFeedback(order.id, false, t('mini.secondhandOrder.payIncomplete', {
        reason: t('mini.tpl.cancelled-by-user-or-payment-channel-failure'),
      }), 'payment')
    } else {
      const status = intent?.status ?? 'PAYING'
      const channel = intent?.channel ?? 'WECHAT'
      setCardFeedback(
        order.id,
        true,
        isH5
          ? t('mini.secondhandOrder.payIntentWeb', {
            status: PAY_STATUS_LABELS[status] ?? status,
            channel: PAY_CHANNEL_LABELS[channel] ?? channel,
          })
          : t('mini.secondhandOrder.payIntentCreated', {
            status: PAY_STATUS_LABELS[status] ?? status,
            channel: PAY_CHANNEL_LABELS[channel] ?? channel,
          }),
      )
    }
  } catch (cause) {
    if (generation !== currentIdentityGeneration()) return
    if (cause instanceof V2ApiError && (cause.code === 'CAPABILITY_NOT_CONFIGURED' || cause.httpStatus === 503)) {
      setCardFeedback(order.id, false, cause.envelope && cause.message ? t('mini.secondhandOrder.payChannelReason', { reason: cause.message }) : t('mini.tpl.payment-channel-unavailable-cannot-pay-now'), 'payment')
    } else {
      setCardFeedback(order.id, false, errorTextOf(cause, t('mini.secondhandOrder.payFailed')), 'payment')
    }
  } finally {
    pendingOrderId.value = ''
  }
}

/**
 * 买家确认收货：不直接放款，放款由卖家 complete 触发结算命令。
 */
async function handleConfirm(order: SecondhandOrder): Promise<void> {
  if (pendingOrderId.value !== '') return
  // 确认收货是资金方向的关键动作（触发担保放款）：一次误触就不可逆，先确认。
  const confirmed = await Taro.showModal({
    title: t('mini.tpl.confirm-receipt'),
    content: t('mini.tpl.confirmReceiptContent'),
  })
  if (!confirmed.confirm) return
  pendingOrderId.value = order.id
  try {
    replaceOrder(await confirmSecondhandOrder(order.id, { skipRetry: true }))
    setCardFeedback(order.id, true, t('mini.tpl.receipt-confirmed'))
  } catch (cause) {
    setCardFeedback(order.id, false, errorTextOf(cause, t('mini.tpl.failed-to-confirm-receipt-try-again-later')))
  } finally {
    pendingOrderId.value = ''
  }
}

/**
 * 买家取消未支付订单：服务端仅放行未支付单（关闭 + 立即释放库存预占）；
 * 已支付单 409——那时退出路径是退款，不产生退款工单。409 时回读一次订单，
 * 把"其实已支付"的服务端事实带回来，而不是让用户对着旧状态猜。
 */
async function handleCancel(order: SecondhandOrder): Promise<void> {
  if (pendingOrderId.value !== '') return
  const confirmed = await Taro.showModal({
    title: t('mini.common.cancelOrder'),
    get content() { return t('mini.enums.data.the-order-closes-and-the-item-returns-on-sale-ca') },
  })
  if (!confirmed.confirm) return
  pendingOrderId.value = order.id
  try {
    replaceOrder(await cancelSecondhandOrder(order.id, { skipRetry: true }))
    setCardFeedback(order.id, true, t('mini.tpl.order-cancelled-item-relisted'))
  } catch (cause) {
    if (cause instanceof V2ApiError && cause.code === 'CONFLICT') {
      await getSecondhandOrder(order.id).then(replaceOrder).catch(() => undefined)
      setCardFeedback(order.id, false, t('mini.tpl.order-status-changed-possibly-paid-cannot-cancel'))
    } else {
      setCardFeedback(order.id, false, errorTextOf(cause, t('mini.tpl.failed-to-cancel-try-again-later')))
    }
  } finally {
    pendingOrderId.value = ''
  }
}

async function handleRefund(order: SecondhandOrder): Promise<void> {
  if (pendingOrderId.value !== '') return
  const form = refundFormOf(order.id)
  const reasonLabel = REFUND_REASONS.find((reason) => reason.value === form.reason)?.label ?? form.reason
  const confirmed = await Taro.showModal({
    get title() { return t('mini.enums.data.request-refund') },
    content: t('mini.secondhandOrder.refundConfirm', { amount: priceText(order.amountMinor), reason: reasonLabel }),
  })
  if (!confirmed.confirm) return
  pendingOrderId.value = order.id
  try {
    const trimmedDetail = form.detail.trim()
    replaceOrder(await requestSecondhandRefund(order.id, {
      refundAmountMinor: order.amountMinor,
      currency: order.currency,
      reason: form.reason,
      ...(trimmedDetail ? { detail: trimmedDetail } : {}),
    }, { skipRetry: true }))
    setCardFeedback(order.id, true, t('mini.tpl.refund-request-submitted'))
  } catch (cause) {
    setCardFeedback(order.id, false, cause instanceof V2ApiError && cause.code === 'REFUND_ALREADY_FINAL'
      ? t('mini.tpl.refund-already-settled-cannot-reapply')
      : cause instanceof V2ApiError && cause.code === 'TRADE_ALREADY_SHIPPED'
        ? t('mini.tpl.order-shipped-request-a-refund-via-arbitration')
        : errorTextOf(cause, t('mini.tpl.failed-to-request-refund-try-again-later')), 'refund')
  } finally {
    pendingOrderId.value = ''
  }
}

/**
 * 叫跑腿送（V154）：把商品标题与来源单号带给发单页，用户在那边选物品类型/时限/悬赏再下单。
 *
 * <p>只带「类型 + 来源单号」：归属必须是这笔交易的买卖双方、时机必须是已付款待发货、对手方
 * （另一方）不得承接这一单——三条全部由服务端按二手订单事实裁决，前端不参与也不可编辑。
 * 跑腿费与商品款是两笔钱：跑腿送达不会驱动二手确认收货/放款。
 */
function handleErrandDelivery(order: SecondhandOrder): void {
  if (pendingOrderId.value !== '') return
  const title = String(order.listingTitle ?? '').trim().slice(0, 120)
  const query = [
    `sourceOrderId=${encodeURIComponent(order.id)}`,
    // V172：发单页要按"这件商品记死的重量"去后台档位表取价，所以把商品标识一起带过去
    ...(order.listingId ? [`listingId=${encodeURIComponent(order.listingId)}`] : []),
    ...(title ? [`itemDescription=${encodeURIComponent(title)}`] : []),
    'itemType=OTHER',
  ].join('&')
  void Taro.navigateTo({ url: `/v2/pages-trade/errand-publish/index?${query}` })
}

async function handleShip(order: SecondhandOrder): Promise<void> {  if (pendingOrderId.value !== '') return
  const form = shipFormOf(order.id)
  // 契约只约束 EXPRESS 需要运单号（trackingNo 可选字段，业务上快递必填）
  if (form.mode === 'EXPRESS' && !form.trackingNo.trim()) {
    setCardFeedback(order.id, false, t('mini.tpl.tracking-number-required-for-delivery-shipments'))
    return
  }
  pendingOrderId.value = order.id
  try {
    const trimmedNote = form.note.trim()
    replaceOrder(await shipSecondhandOrder(order.id, {
      deliveryMode: form.mode,
      ...(form.mode === 'EXPRESS' ? { trackingNo: form.trackingNo.trim() } : {}),
      ...(trimmedNote ? { note: trimmedNote } : {}),
    }, { skipRetry: true }))
    shipForms[order.id] = { mode: 'CAMPUS_PICKUP', trackingNo: '', note: '' }
    setCardFeedback(order.id, true, t('mini.tpl.shipped'))
  } catch (cause) {
    setCardFeedback(order.id, false, cause instanceof V2ApiError && cause.code === 'TRADE_ALREADY_SHIPPED'
      ? t('mini.tpl.order-already-shipped-no-need-to-repeat')
      : errorTextOf(cause, t('mini.tpl.failed-to-ship-try-again-later')))
  } finally {
    pendingOrderId.value = ''
  }
}

/**
 * 卖家登记退货：货回到手里后点这一下，管理端才对"全额退款"裁决放行。
 *
 * 二次确认不可省——这一步会把订单物流态钉在 RETURNED，买家从此无法确认收货；
 * 点错了又没有仲裁兜底，订单就真的卡死了。409 如实播报（已登记过/状态不对），
 * 不静默吞掉：卖家需要知道"我到底登记成功没有"。
 */
async function handleReturnGoods(order: SecondhandOrder): Promise<void> {
  if (pendingOrderId.value !== '') return
  const confirmed = await Taro.showModal({
    get title() { return t('mini.enums.data.register-return') },
    get content() { return t('mini.enums.data.confirm-the-buyer-returned-the-item-or-you-refus') },
  })
  if (!confirmed.confirm) return
  pendingOrderId.value = order.id
  try {
    replaceOrder(await returnSecondhandGoods(order.id, { skipRetry: true }))
    setCardFeedback(order.id, true, t('mini.tpl.return-registered-awaiting-admin-refund-decision'))
  } catch (cause) {
    setCardFeedback(order.id, false, errorTextOf(cause, t('mini.tpl.failed-to-register-return-try-again-later')))
  } finally {
    pendingOrderId.value = ''
  }
}

/** 卖家完成放款：投递 ESCROW_RELEASE 结算命令，担保金额划给卖家。 */
async function handleComplete(order: SecondhandOrder): Promise<void> {
  if (pendingOrderId.value !== '') return
  const confirmed = await Taro.showModal({ title: t('mini.tpl.release-payment'), content: t('mini.tpl.escrow-will-be-settled-to-the-seller-complete-th') })
  if (!confirmed.confirm) return
  pendingOrderId.value = order.id
  try {
    replaceOrder(await completeSecondhandOrder(order.id, { skipRetry: true }))
    setCardFeedback(order.id, true, t('mini.tpl.order-completed-escrow-released'))
  } catch (cause) {
    setCardFeedback(order.id, false, cause instanceof V2ApiError && cause.code === 'TRADE_ALREADY_COMPLETED'
      ? t('mini.tpl.order-already-completed-no-need-to-repeat')
      : errorTextOf(cause, t('mini.tpl.failed-to-release-payment-try-again-later')))
  } finally {
    pendingOrderId.value = ''
  }
}

async function handleArbitration(order: SecondhandOrder): Promise<void> {
  if (pendingOrderId.value !== '') return
  const form = arbFormOf(order.id)
  const trimmedDescription = form.description.trim()
  if (!trimmedDescription) {
    setCardFeedback(order.id, false, t('mini.tpl.please-fill-in-the-arbitration-description'))
    return
  }
  // 契约 ArbitrationRequest.description minLength 5：1–4 字本地拦下，避免必吃服务端 400（LA-05）。
  if (trimmedDescription.length < 5) {
    setCardFeedback(order.id, false, t('mini.tpl.arbitration-description-too-short'))
    return
  }
  const confirmed = await Taro.showModal({ title: t('mini.tpl.start-arbitration'), content: t('mini.tpl.platform-will-arbitrate-the-refund-start-arbitra') })
  if (!confirmed.confirm) return
  pendingOrderId.value = order.id
  try {
    replaceOrder(await openSecondhandArbitration(order.id, {
      claimType: form.claimType,
      description: trimmedDescription,
    }, { skipRetry: true }))
    arbForms[order.id] = { claimType: 'REFUND_FOR_ME', description: '' }
    setCardFeedback(order.id, true, t('mini.tpl.arbitration-accepted'))
  } catch (cause) {
    setCardFeedback(order.id, false, errorTextOf(cause, t('mini.tpl.failed-to-start-arbitration-try-again-later')))
  } finally {
    pendingOrderId.value = ''
  }
}

/** 面交拒收只预填现有仲裁申请并沿用其确认步骤，不直接创建退款或确认收货。 */
async function handleHandoffRejection(order: SecondhandOrder): Promise<void> {
  if (!canOpenArbitration(order)) return
  const form = arbFormOf(order.id)
  form.claimType = 'REFUND_FOR_ME'
  form.description = t('mini.secondhandHandoff.rejectionDescription')
  await handleArbitration(order)
}

/** 选图：先上传成媒体，拿到 mediaId 才能当契约的 fileReference。 */
function chooseEvidence(order: SecondhandOrder): void {
  const form = evidenceFormOf(order.id)
  if (form.uploading) return
  Taro.chooseMedia({
    count: 1,
    mediaType: ['image'],
    sourceType: ['album', 'camera'],
    sizeType: ['compressed'],
    success: (result) => { void uploadEvidence(order, result.tempFiles[0]?.tempFilePath ?? '') },
    fail: () => { form.error = t('mini.common.noImageSelected') },
  })
}

async function uploadEvidence(order: SecondhandOrder, filePath: string): Promise<void> {
  const form = evidenceFormOf(order.id)
  if (!filePath) return
  form.uploading = true
  form.error = ''
  try {
    // 证据是图片：媒体用途枚举里没有"二手举证"专用值（CONTENT_IMAGE/AVATAR/VERIFICATION_PROOF/
    // ERRAND_PROOF/CHAT_MEDIA/AI_DOCUMENT），沿用通用图片用途——用途只影响媒体的复核口径，
    // 案卷归属由 evidence 端点的案号与当事人判定负责，不靠 purpose 区分。
    const media = await uploadMediaFile({ filePath, purpose: 'CONTENT_IMAGE' })
    form.fileReference = media.id
    // Media 契约不下发原始文件名（只有 mimeType），展示标签就按类型拼，不伪造一个不存在的字段。
    form.fileName = t('mini.secondhandOrder.uploadedImage', { mime: media.mimeType })
  } catch (cause) {
    form.error = errorTextOf(cause, t('mini.tpl.failed-to-upload-evidence-image-retry'))
  } finally {
    form.uploading = false
  }
}

/**
 * 提交证据（201 返回迁移后的订单）。语义是命令型：提交一次就新增一条证据行，
 * 同一 Idempotency-Key 重放返回首次结果；窗口关闭后服务端 409，如实播报而不是假装已收下。
 */
async function submitEvidence(order: SecondhandOrder): Promise<void> {
  if (pendingOrderId.value !== '') return
  const form = evidenceFormOf(order.id)
  const caseId = order.arbitrationCaseId
  if (!caseId) {
    setCardFeedback(order.id, false, t('mini.tpl.no-arbitration-case-for-this-order'))
    return
  }
  if (form.uploading) {
    setCardFeedback(order.id, false, t('mini.tpl.uploading-evidence-images-wait-a-moment'))
    return
  }
  if (!form.fileReference) {
    setCardFeedback(order.id, false, t('mini.tpl.select-and-upload-evidence-images-first'))
    return
  }
  const description = form.description.trim()
  if (description.length > 500) {
    setCardFeedback(order.id, false, t('mini.tpl.evidence-description-up-to-500-characters'))
    return
  }
  pendingOrderId.value = order.id
  try {
    replaceOrder(await submitSecondhandArbitrationEvidence(order.id, caseId, {
      fileReference: form.fileReference,
      ...(description ? { description } : {}),
    }, { skipRetry: true }))
    evidenceForms[order.id] = { fileReference: '', fileName: '', description: '', uploading: false, error: '' }
    setCardFeedback(order.id, true, t('mini.tpl.evidence-submitted'))
  } catch (cause) {
    setCardFeedback(order.id, false, errorTextOf(cause, t('mini.tpl.failed-to-submit-evidence-try-again-later')))
  } finally {
    pendingOrderId.value = ''
  }
}

defineExpose({
  state,
  errorText,
  feedback,
  actionOk,
  feedbackOrderId,
  view,
  activeTab,
  keyword,
  listings,
  listingsMore,
  listingsError,
  buyerOrders,
  sellerOrders,
  payoutHoldText,
  ordersMore,
  ordersError,
  mineListings,
  mineMore,
  mineError,
  pendingListingId,
  listingFeedback,
  listingFeedbackId,
  listingStateLabel,
  loadMine,
  loadMoreMine,
  handleDelist,
  viewingListing,
  appealPanelOpen,
  appealLoading,
  appealSubmitting,
  appealUploading,
  appealError,
  appealText,
  appealMediaIds,
  listingAppeal,
  openListingAppeal,
  chooseAppealMedia,
  uploadAppealMedia,
  submitListingAppeal,
  activeOrder,
  paymentOrder,
  myOffer,
  receivedOffers,
  acceptedOffer,
  effectiveOrderPriceMinor,
  effectiveOrderCurrency,
  offerSheetOpen,
  offerAmountYuan,
  offerMessage,
  offerSubmitting,
  offerActionBusyId,
  openOfferSheet,
  submitOffer,
  cancelMyOffer,
  acceptOfferAction,
  rejectOfferAction,
  pickupAddress,
  remark,
  listingParam,
  visibleOrders,
  shipFormOf,
  arbFormOf,
  refundFormOf,
  evidenceFormOf,
  canSubmitEvidence,
  chooseEvidence,
  uploadEvidence,
  submitEvidence,
  pendingOrderId,
  orderStateLabel,
  CONDITION_LABELS,
  PAY_STATUS_LABELS,
  PAY_CHANNEL_LABELS,
  REFUND_REASONS,
  canRequestRefund,
  canOpenArbitration,
  counterpartyId,
  counterpartyHandle,
  contactOrderPeer,
  contactListingSeller,
  coverUrlOf,
  viewingMediaUrls,
  viewingImageIndex,
  onGalleryChange,
  previewListingMedia,
  priceYuanOf,
  imageCountOf,
  sellerVerified,
  viewCountTextOf,
  relativeTimeOf,
  QUICK_KEYWORDS,
  clearKeyword,
  quickSearch,
  orderCoverUrlOf,
  ensureOrderCover,
  openOrderDetail,
  openOrderListing,
  copyOrderNo,
  orderStateToneOf,
  orderStateHintOf,
  orderStateTextOf,
  errandPhaseTextOf,
  refundAmountTextOf,
  priceYuanMinorOf,
  ORDER_STATE_TABS,
  orderStateFilter,
  setOrderStateFilter,
  wantStates,
  wantWantedOf,
  wantCountTextOfListing,
  toggleWant,
  pendingWant,
  refreshWantState,
  favoriteListing,
  pendingFavorite,
  comments,
  commentsMore,
  commentsLoadingMore,
  commentsError,
  commentDraft,
  commentPending,
  loadComments,
  loadMoreComments,
  submitComment,
  removeComment,
  commentDeletingId,
  isMyComment,
  myUserId,
  sellerSummary,
  loadSellerSummary,
  sellerSummaryTextOf,
  isViewingOwnListing,
  isMyOrderSeller,
  openSellerProfile,
  editListing,
  FILTER_CATEGORIES,
  CONDITION_FILTERS,
  filterCategory,
  filterCondition,
  filterMinPrice,
  filterMaxPrice,
  priceFilterMinorOf,
  setCategoryFilter,
  setConditionFilter,
  applyPriceFilter,
  load,
  loadDiscover,
  searchListings,
  loadMoreListings,
  loadOrders,
  switchTab,
  openListing,
  backToTabs,
  handleCreateOrder,
  handlePay,
  handleConfirm,
  handleCancel,
  handleRefund,
  handleShip,
  handleComplete,
  handleArbitration,
  ratingFormOf,
  setOverallRating,
  appendRatingTag,
  RATING_TAGS,
  ratingStateOf,
  ratingErrorOf,
  isRateableOrder,
  handleRate,
  handleApproveRefund,
  handleRejectRefund,
  handleWithdrawRefund,
  rejectFormOf,
  refundDeadlineHintOf,
  sellerRefundDeadlineHintOf,
  refundRejectHintOf,
  isMyOrderBuyer,
  TRADE_PATHS,
})

onMounted(() => {
  void recoverPayment()
  void refreshMarketCampuses()
  void load()
})

// 从支付/聊天等页面返回时自动重拉：渠道回调落地后的订单状态、切校后的数据都以
// onShow 为准；首次进入不重复拉（onMounted 已经拉过）。
let didShowFirst = true
Taro.useDidShow(() => {
  void recoverPayment()
  if (didShowFirst) {
    didShowFirst = false
    return
  }
  if (restockListing.value) void loadRestockSubscription()
  if (activeTab.value === 'MINE') {
    void loadMine()
    return
  }
  // P1 修复（2026-11-06）：已翻页（游标推进）后 onShow 全量重拉会把列表打回第一页、
  // 丢滚动位置——跳过自动刷新，用户用下拉刷新取新数据（详情视图的原位刷新不受影响）。
  if (listingsCursor.value !== null || ordersCursor.value !== null) return
  void load()
})

Taro.usePullDownRefresh(() => {
  if (view.value === 'tabs' && activeTab.value === 'DISCOVER') void refreshMarketCampuses()
  void load().finally(() => {
    void Taro.stopPullDownRefresh()
  })
})

// 触底自动加载（对标闲鱼无限滚动）：按当前视图分发到对应游标；按钮保留作兜底
Taro.useReachBottom(() => {
  if (view.value !== 'tabs' || state.value !== 'success') return
  if (activeTab.value === 'DISCOVER' && listingsMore.value && !listingsLoadingMore.value) {
    void loadMoreListings()
  } else if ((activeTab.value === 'BUYER' || activeTab.value === 'SELLER') && ordersMore.value && !ordersLoadingMore.value) {
    void loadMoreOrders()
  } else if (activeTab.value === 'MINE' && mineMore.value && !mineLoadingMore.value) {
    void loadMoreMine()
  }
})
</script>

<style lang="scss">
.v2-sh-order {
  min-height: 100vh;
  min-height: 100dvh;
  background: var(--feige-bg);
  /* 左右边距 28rpx；底部留白 ≥ 固定栏/FAB 高度 + 安全区 */
  padding: 0 28rpx;
  padding-bottom: calc(240rpx + env(safe-area-inset-bottom));
  box-sizing: border-box;

  /* ── 三层壳插槽：推荐运营位（OperationSlot 预留）。空占位零高度不占视觉；
     配置内容注入后由低代码 OperationSlot 组件自带样式接管，色值一律走 --feige-* 变量 ── */
  &__shell-slot { min-height: 0; }

/* 页头统一走 FeigeTopbar（sticky + 安全区、返回键 88rpx 热区），
   原先的自绘三段式顶栏已移除，避免与全局返回栏叠出双标题/双箭头。 */

  &__empty-glyph { width: 48rpx; height: 48rpx; opacity: 0.8; }
  &__retry { margin: 8rpx auto 0; width: 240rpx; }
  &__body { display: flex; flex-direction: column; gap: 24rpx; }
  &__tabs {
    display: flex; gap: 6rpx; padding: 6rpx;
    background: var(--feige-surface-muted); border-radius: var(--feige-radius-full);
  }
  &__tab {
    flex: 1; text-align: center; padding: 16rpx 0; border-radius: var(--feige-radius-full);
    font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text-secondary);
    transition: color 120ms ease, background-color 120ms ease;
    &--active { background: var(--feige-surface); color: var(--feige-text); }
  }
  &__search { display: flex; gap: 16rpx; }
  &__field {
    flex: 1;
    display: flex;
    align-items: center;
    gap: 12rpx;
    height: 76rpx;
    padding: 0 26rpx;
    background: var(--feige-surface);
    border: 1rpx solid var(--feige-border);
    border-radius: var(--feige-radius-full);
  }
  &__search-glyph { width: 30rpx; height: 30rpx; }
  &__search-input { flex: 1; height: 76rpx; font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-text); }
  &__search-btn {
    width: 140rpx; height: 76rpx; line-height: 76rpx; padding: 0;
    background: var(--feige-text); color: var(--feige-bg);
    border: 0; border-radius: var(--feige-radius-full); font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600;
    &::after { border: 0; }
    &[disabled] { opacity: 0.45; }
  }
  &__search-clear {
    /* <text> 是行内元素：只写 width/height 不生效（命中区实际只有一个「×」字形，约 13px 宽）。
       改 inline-flex 真撑成 56rpx 方块，并把字形居中，避免与 line-height 差的 4rpx 上下偏。 */
    display: inline-flex; align-items: center; justify-content: center;
    flex-shrink: 0; width: 56rpx; height: 56rpx; line-height: 1; text-align: center;
    border-radius: var(--feige-radius-full); background: var(--feige-field-bg);
    color: var(--feige-text-tertiary); font-size: calc(26rpx * var(--feige-font-scale, 1));
  }
  /* 快捷搜索：横向滚动品类词 */
  &__quick {
    display: block;
    width: 100%;
    overflow-x: auto;
    overflow-y: hidden;
    -webkit-overflow-scrolling: touch;
    scrollbar-width: none;
    white-space: nowrap;
  }
  &__quick-track { display: inline-flex; gap: 12rpx; padding: 2rpx; }
  &__quick-chip {
    display: inline-block; padding: 10rpx 28rpx; border-radius: var(--feige-radius-full);
    background: var(--feige-surface); border: 1rpx solid var(--feige-border);
    color: var(--feige-text-secondary); font-size: calc(24rpx * var(--feige-font-scale, 1));
    &--active { background: var(--feige-primary-soft); border-color: transparent; color: var(--feige-primary); font-weight: 600; }
  }
  /* 闲鱼式双列瀑布流 */
  &__waterfall { display: flex; gap: 16rpx; align-items: flex-start; }
  &__col { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 16rpx; }
  /* 首屏骨架：占位卡先给版式 */
  &__skeleton {
    background: var(--feige-surface);
    border: 1rpx solid var(--feige-border);
    border-radius: var(--feige-radius-lg);
    overflow: hidden;
  }
  &__skeleton-cover {
    height: 320rpx;
    background: linear-gradient(100deg, var(--feige-surface-muted) 40%, var(--feige-border) 50%, var(--feige-surface-muted) 60%);
    background-size: 200% 100%;
    animation: feige-skeleton-shimmer 1.4s ease infinite;
  }
  &__skeleton-body { padding: 18rpx 20rpx 22rpx; display: flex; flex-direction: column; gap: 14rpx; }
  &__skeleton-line {
    height: 24rpx; border-radius: var(--feige-radius-xs);
    background: linear-gradient(100deg, var(--feige-surface-muted) 40%, var(--feige-border) 50%, var(--feige-surface-muted) 60%);
    background-size: 200% 100%;
    animation: feige-skeleton-shimmer 1.4s ease infinite;
    &--short { width: 55%; }
    &--price { width: 38%; height: 32rpx; }
  }
  &__goods {
    background: var(--feige-surface);
    border-radius: var(--feige-radius-md);
    overflow: hidden;
    transition: transform 120ms ease;
    &:active { transform: scale(0.98); }
  }
  &__goods-cover { width: 100%; height: 320rpx; background: var(--feige-surface-muted); display: block; }
  &__goods-ph-icon { width: 56rpx; height: 56rpx; opacity: 0.6; }
  &__goods-media { position: relative; }
  &__goods-count {
    position: absolute; right: 12rpx; bottom: 12rpx;
    padding: 4rpx 16rpx; border-radius: var(--feige-radius-full);
    background: rgba(16, 16, 16, 0.55); color: var(--feige-on-media);
    font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600;
    font-variant-numeric: tabular-nums;
  }
  &__goods-want {
    padding: 2rpx 14rpx; border-radius: var(--feige-radius-full);
    background: var(--feige-danger-bg); color: var(--feige-danger-text);
    font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600;
    font-variant-numeric: tabular-nums;
  }
  /* 筛选行：价格区间 */
  &__price-filter { display: flex; align-items: center; gap: 12rpx; }
  &__price-input {
    flex: 1; min-width: 0; height: 64rpx; padding: 0 22rpx;
    background: var(--feige-surface); border: 1rpx solid var(--feige-border); border-radius: var(--feige-radius-full);
    font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text); box-sizing: border-box;
  }
  &__price-sep { color: var(--feige-text-tertiary); font-size: calc(24rpx * var(--feige-font-scale, 1)); }
  &__price-apply {
    margin: 0; width: 120rpx; height: 64rpx; line-height: 64rpx; padding: 0;
    background: var(--feige-surface); border: 1rpx solid var(--feige-border); border-radius: var(--feige-radius-full);
    color: var(--feige-primary); font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600;
    &::after { border: 0; }
    &:active { transform: scale(0.96); }
  }
  /* 商品互动行：想要 / 收藏 */
  &__listing-actions { display: flex; gap: 16rpx; }
  &__action-pill {
    display: inline-flex; align-items: center; gap: 8rpx;
    padding: 12rpx 30rpx; border-radius: var(--feige-radius-full);
    border: 1rpx solid var(--feige-border);
    color: var(--feige-text-secondary); font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600;
    &:active { transform: scale(0.96); }
    &--active {
      background: var(--feige-danger-bg); border-color: transparent; color: var(--feige-danger-text);
    }
  }
  &__action-heart { font-size: calc(26rpx * var(--feige-font-scale, 1)); }
  /* 留言区 */
  &__comment { display: flex; align-items: flex-start; gap: 14rpx; }
  &__comment .feige-avatar--sm { width: 52rpx; height: 52rpx; font-size: calc(24rpx * var(--feige-font-scale, 1)); flex-shrink: 0; }
  &__comment-main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 6rpx; }
  &__comment-head { display: flex; align-items: baseline; gap: 12rpx; }
  &__comment-author { font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text-secondary); }
  &__comment-time { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__comment-body { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text); line-height: 1.6; word-break: break-word; }
  &__comment-del {
    flex-shrink: 0; font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary);
    padding: 4rpx 8rpx;
    &--busy { opacity: 0.6; }
  }
  &__comment-input-row { display: flex; gap: 14rpx; align-items: center; margin-top: 4rpx; }
  &__comment-input { height: 72rpx; border-radius: var(--feige-radius-full); }
  &__listing-edit { flex: 1; }
  &__goods-body { padding: 18rpx 20rpx 20rpx; display: flex; flex-direction: column; gap: 12rpx; }
  &__goods-title {
    font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text); line-height: 1.45;
    word-break: break-word;
    display: -webkit-box; -webkit-box-orient: vertical; -webkit-line-clamp: 2; overflow: hidden;
  }
  &__goods-tags { display: flex; flex-wrap: wrap; gap: 8rpx; }
  &__goods-price { font-size: calc(36rpx * var(--feige-font-scale, 1)); line-height: 1.1; }
  &__goods-price-row { display: flex; align-items: baseline; gap: 10rpx; flex-wrap: wrap; }
  &__goods-price-origin { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); text-decoration: line-through; }
  &__goods-discount {
    font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-danger-text);
    padding: 2rpx 10rpx; border-radius: var(--feige-radius-sm); background: var(--feige-danger-bg);
  }
  &__price-origin { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); text-decoration: line-through; }
  &__price-discount {
    font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-danger-text);
    padding: 2rpx 12rpx; border-radius: var(--feige-radius-sm); background: var(--feige-danger-bg);
  }
  &__seller-actions { display: flex; align-items: center; gap: 12rpx; flex-shrink: 0; }
  &__seller-follow {
    margin: 0; padding: 0 22rpx; height: 56rpx; line-height: 56rpx;
    font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600;
    border-radius: var(--feige-radius-full); border: 1rpx solid var(--feige-primary-soft);
    background: var(--feige-surface); color: var(--feige-primary);
    &--on { background: var(--feige-surface-muted); color: var(--feige-text-tertiary); border-color: transparent; }
    &::after { border: 0; }
  }
  &__action-want {
    margin: 0; padding: 0 36rpx; height: 64rpx; line-height: 64rpx;
    background: var(--feige-cta); color: var(--feige-on-cta); border: 0;
    border-radius: var(--feige-radius-full); font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 700;
    &::after { border: 0; }
    &:disabled { opacity: 0.7; }
  }
  /* 举报商品向导：确认步文案 + 补充说明输入（契约 detail，可空） */
  &__report-confirm-text {
    display: block;
    font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); line-height: 1.6;
    padding: 8rpx 4rpx 20rpx;
  }
  &__report-detail {
    display: block;
    width: 100%;
    box-sizing: border-box;
    margin: 0 0 8rpx;
    padding: 20rpx;
    min-height: 160rpx;
    border-radius: var(--feige-radius-md);
    background: var(--feige-surface-muted);
    color: var(--feige-text);
    font-size: calc(26rpx * var(--feige-font-scale, 1));
    line-height: 1.5;
  }
  &__report-detail-count {
    display: block;
    text-align: right;
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    color: var(--feige-text-tertiary);
  }
  &__report-submit {
    margin: 8rpx 0 0; width: 100%; height: 84rpx;
    background: var(--feige-cta); color: var(--feige-on-cta); border: 0;
    border-radius: var(--feige-radius-full); font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700;
    &::after { border: 0; }
  }
  &__ghost--danger { color: var(--feige-danger-text); border-color: var(--feige-danger-text); }
  &__goods-seller { display: flex; align-items: center; gap: 10rpx; min-width: 0; }
  &__goods-seller .feige-avatar--sm { width: 44rpx; height: 44rpx; font-size: calc(24rpx * var(--feige-font-scale, 1)); }
  &__goods-seller-name {
    font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary);
    overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
  }
  /* 闲鱼式中央发布按钮 */
  &__fab {
    position: fixed;
    left: 50%;
    transform: translateX(-50%);
    bottom: calc(40rpx + env(safe-area-inset-bottom));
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
  &__input {
    flex: 1; height: 84rpx; padding: 0 28rpx;
    background: var(--feige-field-bg);
    border: 0; border-radius: var(--feige-radius-md);
    font-size: calc(28rpx * var(--feige-font-scale, 1)); box-sizing: border-box; color: var(--feige-text);
  }
  &__addr-row { display: flex; align-items: center; gap: 14rpx; }
  &__input--addr { flex: 1; min-width: 0; }
  &__pickup-hint {
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    color: var(--feige-text-placeholder);
    line-height: 1.5;
  }
  &__addr-hint-row {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 14rpx;
  }
  &__addr-use-btn {
    flex-shrink: 0;
    padding: 8rpx 22rpx;
    background: var(--feige-primary-soft);
    color: var(--feige-primary);
    border-radius: var(--feige-radius-full);
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    font-weight: 600;
    &:active { opacity: 0.7; }
  }
  &__trade-location {
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    color: var(--feige-text-tertiary);
    line-height: 1.5;
  }
  &__addr-btn {
    flex-shrink: 0;
    padding: 12rpx 24rpx;
    background: var(--feige-primary-soft);
    color: var(--feige-primary);
    border-radius: var(--feige-radius-full);
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    font-weight: 600;
    &:active { opacity: 0.7; }
  }
  &__card {
    background: var(--feige-surface);
    padding: 28rpx 0;
    display: flex; flex-direction: column; gap: 14rpx;
  }
  &__mine-item { transition: transform 120ms ease; &:active { transform: scale(0.99); } }
  &__cover { width: 100%; height: 300rpx; border-radius: var(--feige-radius-md); background: var(--feige-surface-muted); }
  /* 商品展示区：图集轮播 + 价格区 + 卖家卡 + 描述（对标闲鱼详情信息架构） */
  &__listing {
    background: var(--feige-surface);
    border-radius: var(--feige-radius-md);
    overflow: hidden;
  }
  &__gallery { position: relative; width: 100%; }
  &__gallery-swiper { width: 100%; height: 640rpx; }
  &__gallery-image { width: 100%; height: 640rpx; background: var(--feige-surface-muted); display: block; }
  &__gallery-counter {
    position: absolute; right: 20rpx; bottom: 20rpx;
    padding: 6rpx 20rpx; border-radius: var(--feige-radius-full);
    background: rgba(16, 16, 16, 0.55); color: var(--feige-on-media);
    font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600;
    font-variant-numeric: tabular-nums;
  }
  &__gallery--ph {
    /* 与 __gallery-swiper 同高：短时效图集 URL 异步就绪前占位，避免 400→640rpx 布局位移 */
    height: 640rpx; display: flex; align-items: center; justify-content: center;
    background: var(--feige-surface-muted);
  }
  &__listing-body { padding: 26rpx 28rpx 30rpx; display: flex; flex-direction: column; gap: 16rpx; }
  &__price-row { display: flex; align-items: baseline; gap: 16rpx; flex-wrap: wrap; }
  &__trust-badge {
    padding: 4rpx 18rpx; border-radius: var(--feige-radius-full);
    background: var(--feige-success-bg); color: var(--feige-success-text);
    font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600;
    align-self: center;
  }
  &__views {
    margin-left: auto;
    font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary);
    font-variant-numeric: tabular-nums; align-self: center;
  }
  /* 方向 A：在售商品「生成海报」入口（ghost 胶囊，与筛选项 chip 同语系） */
  &__poster-entry {
    margin-left: auto;
    padding: 8rpx 22rpx; border-radius: var(--feige-radius-full);
    background: var(--feige-surface-muted); color: var(--feige-primary);
    font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600;
  }
  /* 方向 A：海报弹层——weapp canvas 即预览（600×840 逻辑 → 宽度 600rpx 展示） */
  &__poster-wrap { display: flex; flex-direction: column; gap: 16rpx; }
  &__poster-canvas { width: 600rpx; height: 840rpx; border-radius: var(--feige-radius-md); }
  &__poster-img { width: 600rpx; border-radius: var(--feige-radius-md); }
  &__poster-loading {
    height: 400rpx; display: flex; align-items: center; justify-content: center;
    color: var(--feige-text-tertiary); font-size: calc(26rpx * var(--feige-font-scale, 1));
  }
  &__seller {
    display: flex; align-items: center; gap: 16rpx;
    padding: 20rpx; border-radius: var(--feige-radius-md);
    background: var(--feige-surface-muted);
  }
  &__seller .feige-avatar--sm { width: 64rpx; height: 64rpx; font-size: calc(24rpx * var(--feige-font-scale, 1)); }
  &__seller-info { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 4rpx; }
  &__seller-name-row { display: flex; align-items: center; gap: 12rpx; min-width: 0; }
  &__seller-name {
    font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text);
    overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
  }
  &__seller-badge {
    flex-shrink: 0; padding: 2rpx 14rpx; border-radius: var(--feige-radius-full);
    background: var(--feige-primary-soft); color: var(--feige-primary);
    font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600;
  }
  &__seller-meta { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__seller-meta--rate { color: var(--feige-primary); font-weight: 600; }
  /* 同卖家在售横滑 + 猜你喜欢双列：小卡封面 + 红价，与发现瀑布流同口径 */
  &__reco-scroll {
    display: block;
    width: 100%;
    overflow-x: auto;
    overflow-y: hidden;
    -webkit-overflow-scrolling: touch;
    scrollbar-width: none;
    white-space: nowrap;
  }
  &__reco-track { display: inline-flex; gap: 16rpx; padding-top: 4rpx; }
  &__reco-grid { display: grid; grid-template-columns: repeat(3, 1fr); gap: 16rpx; }
  &__reco-card {
    display: flex; flex-direction: column; gap: 8rpx;
    background: var(--feige-surface-muted); border-radius: var(--feige-radius-md); overflow: hidden;
  }
  &__reco-cover { width: 100%; height: 150rpx; background: var(--feige-surface-muted); display: block; }
  &__reco-title {
    padding: 0 12rpx; font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text);
    line-height: 1.4; display: -webkit-box; -webkit-box-orient: vertical; -webkit-line-clamp: 1; overflow: hidden;
  }
  &__reco-price { padding: 0 12rpx 10rpx; }
  &__seller-contact {
    margin: 0;
    flex-shrink: 0;
    /* H5 的 button 默认撑满可用宽度（weapp 是内容宽）：显式收成内容宽，避免挤扁卖家信息列 */
    width: auto;
    display: inline-flex;
    align-items: center;
    justify-content: center;
    height: 64rpx;
    padding: 0 30rpx;
  }
  &__desc {
    padding-top: 4rpx;
  }
  &__desc-text {
    font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text); line-height: 1.7;
    white-space: pre-wrap; word-break: break-word;
  }
  /* 确认订单卡 */
  &__section-title { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__checkout-summary { display: flex; align-items: center; gap: 18rpx; }
  &__checkout-thumb {
    width: 128rpx; height: 128rpx; border-radius: var(--feige-radius-md);
    background: var(--feige-surface-muted); flex-shrink: 0;
  }
  &__checkout-info { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 8rpx; }
  &__checkout-name {
    font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text); line-height: 1.45;
    word-break: break-word;
    display: -webkit-box; -webkit-box-orient: vertical; -webkit-line-clamp: 2; overflow: hidden;
  }
  &__checkout-condition { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__checkout-price { font-size: calc(32rpx * var(--feige-font-scale, 1)); flex-shrink: 0; }
  &__terms { display: flex; flex-direction: column; gap: 12rpx; margin: 16rpx 0; }
  &__archive-images { display: flex; flex-wrap: wrap; gap: 12rpx; margin-top: 12rpx; }
  &__escrow { display: flex; align-items: flex-start; gap: 12rpx; }
  &__escrow-badge {
    flex-shrink: 0; padding: 4rpx 16rpx; border-radius: var(--feige-radius-full);
    background: var(--feige-success-bg); color: var(--feige-success-text);
    font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600;
  }
  /* 订单卡（对标闲鱼列表卡）：对方行 + 商品行 + 时间/担保行 */
  /* 订单详情粘性动作栏（对标闲鱼详情底栏）：联系对方在左，主动作在右 */
  &__detail-bar {
    position: fixed;
    left: 0;
    right: 0;
    bottom: 0;
    z-index: 25;
    display: flex;
    align-items: center;
    gap: 16rpx;
    padding: 16rpx 28rpx calc(16rpx + env(safe-area-inset-bottom));
    background: var(--feige-surface);
    border-top: var(--feige-divider-width) solid var(--feige-divider-color);
    box-shadow: 0 -4rpx 16rpx rgba(0, 0, 0, 0.04);
  }
  &__bar-contact {
    margin: 0; flex-shrink: 0; height: 76rpx; line-height: 76rpx; padding: 0 36rpx;
    background: var(--feige-primary-soft); color: var(--feige-primary);
    border: 0; border-radius: var(--feige-radius-full);
    font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600;
    &::after { border: 0; }
    &:active { transform: scale(0.97); }
  }
  &__bar-spacer { flex: 1; }
  &__bar-ghost {
    margin: 0; flex-shrink: 0; height: 76rpx; line-height: 76rpx; padding: 0 36rpx;
    background: var(--feige-surface); color: var(--feige-text-secondary);
    border: 1rpx solid var(--feige-border-strong); border-radius: var(--feige-radius-full);
    font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600;
    &::after { border: 0; }
    &:active { transform: scale(0.97); }
    &[disabled] { opacity: 0.45; }
  }
  &__bar-primary {
    margin: 0; flex-shrink: 0; height: 76rpx; line-height: 76rpx; padding: 0 52rpx;
    background: var(--feige-cta); color: var(--feige-on-cta);
    border: 0; border-radius: var(--feige-radius-full);
    font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700;
    &::after { border: 0; }
    &:active { transform: scale(0.97); }
    &[disabled] { background: var(--feige-surface-muted); color: var(--feige-text-tertiary); }
  }
  &__order-card { gap: 18rpx; border-top: var(--feige-divider-width) solid var(--feige-divider-color); padding-top: 24rpx; }
  /* 我的在售列表项：发丝线分隔 */
  &__mine-item { border-top: var(--feige-divider-width) solid var(--feige-divider-color); border-radius: 0; overflow: visible; }
  &__order-head { display: flex; align-items: center; gap: 12rpx; min-width: 0; }
  &__order-head .feige-avatar--sm { width: 44rpx; height: 44rpx; font-size: calc(24rpx * var(--feige-font-scale, 1)); }
  &__order-peer {
    flex: 1; min-width: 0;
    font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text);
    overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
  }
  &__order-state {
    flex-shrink: 0; padding: 4rpx 18rpx; border-radius: var(--feige-radius-full);
    font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 700;
    &--warn { color: var(--feige-warning); background: var(--feige-warning-bg); }
    &--info { color: var(--feige-info); background: var(--feige-info-bg); }
    &--success { color: var(--feige-success-text); background: var(--feige-success-bg); }
    &--danger { color: var(--feige-danger-text); background: var(--feige-danger-bg); }
    &--neutral { color: var(--feige-text-secondary); background: var(--feige-surface-muted); }
  }
  &__order-goods { display: flex; gap: 16rpx; }
  &__order-thumb {
    width: 152rpx; height: 152rpx; border-radius: var(--feige-radius-md);
    background: var(--feige-surface-muted); flex-shrink: 0;
  }
  &__order-goods-main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 8rpx; }
  &__order-title {
    font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text); line-height: 1.45;
    word-break: break-word;
    display: -webkit-box; -webkit-box-orient: vertical; -webkit-line-clamp: 2; overflow: hidden;
  }
  &__order-tracking { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__order-price { margin-top: auto; font-size: calc(32rpx * var(--feige-font-scale, 1)); }
  &__order-foot { display: flex; align-items: center; justify-content: space-between; gap: 12rpx; }
  &__order-time { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); font-variant-numeric: tabular-nums; }
  &__order-escrow { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-success-text); font-weight: 600; }
  &__order-quick { display: flex; justify-content: flex-end; }
  &__order-quick-buy {
    padding: 8rpx 28rpx; border-radius: var(--feige-radius-full);
    background: var(--feige-primary-soft); color: var(--feige-primary);
    font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600;
    &:active { transform: scale(0.96); }
  }
  /* 订单详情：状态头 + 商品卡 + 价格明细 + 订单信息 */
  &__order-detail { gap: 20rpx; }
  &__detail-state {
    display: flex; flex-direction: column; gap: 6rpx;
    padding-bottom: 18rpx; border-bottom: var(--feige-divider-width) solid var(--feige-divider-color);
  }
  &__detail-state-text { font-size: calc(36rpx * var(--feige-font-scale, 1)); font-weight: 800; color: var(--feige-text); }
  &__detail-state-hint { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); line-height: 1.5; }
  &__detail-state-hint--warn { color: var(--feige-warning); }
  &__detail-state-money {
    font-size: calc(26rpx * var(--feige-font-scale, 1));
    color: var(--feige-danger-text);
    font-weight: 700;
    font-variant-numeric: tabular-nums;
  }
  &__detail-guarantee {
    display: flex;
    flex-direction: column;
    gap: 8rpx;
    padding: 18rpx 20rpx;
    border-radius: var(--feige-radius-md);
    background: var(--feige-surface-muted);
  }
  &__detail-guarantee-title { font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__detail-guarantee-body { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); line-height: 1.6; }
  &__detail-timeline {
    display: flex;
    flex-direction: column;
    gap: 10rpx;
    margin-top: 18rpx;
    padding: 18rpx 20rpx;
    border-radius: var(--feige-radius-md);
    background: var(--feige-surface-muted);
  }
  &__timeline { display: flex; flex-direction: column; gap: 12rpx; margin-top: 6rpx; }
  &__timeline-row { display: flex; align-items: flex-start; gap: 12rpx; }
  &__timeline-dot {
    flex-shrink: 0;
    width: 10rpx;
    height: 10rpx;
    margin-top: 10rpx;
    border-radius: 50%;
    background: var(--feige-primary);
  }
  &__timeline-main { display: flex; flex-direction: column; gap: 2rpx; }
  &__timeline-state { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text); }
  &__timeline-meta { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__detail-amount { display: flex; align-items: baseline; justify-content: space-between; gap: 12rpx; }
  &__fee-breakdown { display: flex; flex-direction: column; gap: 8rpx; padding: 16rpx; border-radius: var(--feige-radius-md); background: var(--feige-surface-muted); }
  &__fee-row { display: flex; align-items: baseline; justify-content: space-between; gap: 12rpx; }
  &__detail-meta {
    display: flex; flex-direction: column; gap: 8rpx;
    padding-top: 16rpx; border-top: var(--feige-divider-width) solid var(--feige-divider-color);
  }
  &__detail-meta-row { display: flex; align-items: center; justify-content: space-between; gap: 12rpx; }
  &__detail-copy {
    flex-shrink: 0; padding: 4rpx 18rpx; border-radius: var(--feige-radius-full);
    background: var(--feige-primary-soft); color: var(--feige-primary);
    font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600;
  }
  /* 粘性提交栏（移动端边界）：合计 + 主 CTA，safe-area 内 */
  &__checkout-bar {
    position: fixed; left: 50%; right: auto; transform: translateX(-50%);
    width: 100%; max-width: var(--h5-app-w); box-sizing: border-box;
    bottom: 0; z-index: 25;
    display: flex; align-items: center; gap: 20rpx;
    padding: 16rpx 28rpx calc(16rpx + env(safe-area-inset-bottom));
    background: var(--feige-surface);
    border-top: var(--feige-divider-width) solid var(--feige-divider-color);
    box-shadow: 0 -4rpx 16rpx rgba(0, 0, 0, 0.04);
  }
  &__checkout-bar-total { flex: 1; display: flex; align-items: baseline; gap: 12rpx; min-width: 0; }
  &__checkout-bar-label { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__checkout-bar-price { font-size: calc(36rpx * var(--feige-font-scale, 1)); }
  &__checkout-bar-offer { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-primary); }
  &__offer-status {
    margin-top: 12rpx;
    padding: 12rpx 16rpx;
    border-radius: var(--feige-radius-md);
    background: var(--feige-surface-muted);
    display: flex;
    align-items: center;
    gap: 12rpx;
  }
  &__offer-status-text { flex: 1; font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
  &__offer-status-text--accepted { color: var(--feige-primary); font-weight: 600; }
  &__offer-cancel { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); background: transparent; padding: 0; }
  &__received-offers { margin-top: 16rpx; display: flex; flex-direction: column; gap: 12rpx; }
  &__received-offer {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 12rpx;
    padding: 12rpx 16rpx;
    border-radius: var(--feige-radius-md);
    background: var(--feige-surface-muted);
  }
  &__received-info { display: flex; flex-direction: column; gap: 4rpx; min-width: 0; }
  &__received-amount { font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__received-actions { display: flex; gap: 8rpx; flex-shrink: 0; }
  &__received-accept, &__received-reject {
    font-size: calc(24rpx * var(--feige-font-scale, 1));
    padding: 0 16rpx;
    line-height: 48rpx;
    border-radius: var(--feige-radius-full);
  }
  &__received-accept { color: var(--feige-primary-contrast); background: var(--feige-primary); }
  &__received-reject { color: var(--feige-text-secondary); background: var(--feige-bg); }
  &__offer-form { display: flex; flex-direction: column; gap: 14rpx; padding: 8rpx 0 16rpx; }
  &__checkout-submit {
    margin: 0; flex-shrink: 0; height: 76rpx; line-height: 76rpx; padding: 0 56rpx;
    background: var(--feige-cta); color: var(--feige-on-cta);
    border: 0; border-radius: var(--feige-radius-full);
    font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700;
    &::after { border: 0; }
    &:active { transform: scale(0.97); }
    &[disabled] { background: var(--feige-surface-muted); color: var(--feige-text-tertiary); }
  }
  /* 聊一聊（议价/咨询入口，对标闲鱼底部 [聊一聊] [立即购买]）：次级描边钮 */
  &__checkout-chat {
    margin: 0; flex-shrink: 0; height: 76rpx; line-height: 76rpx; padding: 0 36rpx;
    background: var(--feige-surface); color: var(--feige-text);
    border: 1rpx solid var(--feige-border); border-radius: var(--feige-radius-full);
    font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 600;
    &::after { border: 0; }
    &:active { transform: scale(0.97); }
    &[disabled] { opacity: 0.5; }
  }
  &__title { font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); line-height: 1.4; }
  &__price { font-size: calc(40rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-danger-text); font-variant-numeric: tabular-nums; }
  &__label { font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text-secondary); }
  &__state { font-size: calc(36rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__meta { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); line-height: 1.55; }
  &__row { display: flex; flex-wrap: wrap; gap: 14rpx;
    &--split { justify-content: space-between; align-items: center; }
  }
  &__state-chip {
    font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text-secondary); background: var(--feige-surface-muted);
    border-radius: var(--feige-radius-full); padding: 6rpx 22rpx;
    &--on { color: var(--feige-success-text); background: var(--feige-success-bg); }
  }
  &__option {
    padding: 12rpx 30rpx; border-radius: var(--feige-radius-full);
    border: 1rpx solid var(--feige-border); font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); background: var(--feige-surface);
    transition: color 120ms ease, background-color 120ms ease;
    &--active { background: var(--feige-primary-soft); border-color: transparent; color: var(--feige-primary); font-weight: 600; }
  }
  &__actions { display: flex; flex-direction: column; gap: 14rpx; align-items: flex-end; padding-top: 6rpx; }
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
    &--dm {
      background: var(--feige-surface-muted); color: var(--feige-text-secondary);
    }
    &[disabled] { opacity: 0.45; }
  }
  &__empty {
    text-align: center; color: var(--feige-text-tertiary); font-size: calc(26rpx * var(--feige-font-scale, 1)); padding: 72rpx 0;
  }
  /* 发现页空态：标题 + 引导语，转化去发布 */
  &__empty-state {
    display: flex; flex-direction: column; align-items: center; gap: 12rpx;
    text-align: center; padding: 88rpx 40rpx;
  }
  &__empty-state-title { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text-secondary); }
  &__empty-state-hint { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); line-height: 1.6; }
  &__more { padding: 26rpx 0; text-align: center; color: var(--feige-text-tertiary); font-size: calc(24rpx * var(--feige-font-scale, 1));
    &--error { color: var(--feige-danger-text); }
  }
  &__rating { margin-top: 8rpx; padding-top: 24rpx; border-top: var(--feige-divider-width) solid var(--feige-divider-color); gap: 16rpx; display: flex; flex-direction: column; }
  &__rating-form { display: flex; flex-direction: column; gap: 16rpx; }
  &__stars { display: flex; gap: 12rpx; }
  &__star { font-size: calc(44rpx * var(--feige-font-scale, 1)); color: var(--feige-border); cursor: pointer; }
  &__star--active { color: var(--feige-warning); }
  &__rating-tags { display: flex; flex-wrap: wrap; gap: 12rpx; }
  &__rating-tag { padding: 6rpx 18rpx; border-radius: var(--feige-radius-full); background: var(--feige-surface-muted); color: var(--feige-text-secondary); font-size: calc(24rpx * var(--feige-font-scale, 1)); }
  &__rating-input { flex: 1; min-width: 220rpx; }
  &__rating-comment { min-height: 120rpx; padding-top: 20rpx; height: auto; line-height: 1.6; }
  &__error { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-danger-text); }
  &__ok { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-success-text); }
  &__hint { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); line-height: 1.5; }
  &__appeal { margin-top: 20rpx; padding: 20rpx; border-radius: var(--feige-radius-md); background: var(--feige-surface-muted); }
  &__appeal-panel { display: flex; flex-direction: column; gap: 16rpx; }
  &__appeal-input { width: 100%; min-height: 180rpx; padding: 16rpx; box-sizing: border-box; border-radius: var(--feige-radius-sm); background: var(--feige-surface); color: var(--feige-text); }
}

@keyframes feige-skeleton-shimmer {
  0% { background-position: 100% 0; }
  100% { background-position: -100% 0; }
}

/* H5：tabBar 悬浮于视口底部，粘性栏需抬到 tabBar 之上（weapp 原生 tabBar 在页面区外，无需偏移） */
.v2-sh-order--h5 {
  .v2-sh-order__checkout-bar,
  .v2-sh-order__detail-bar {
    bottom: 100rpx;
  }
}
</style>
