<template>
  <div class="v2-overview">
    <!-- ══ 驾驶舱页头 ══ -->
    <header class="cockpit-hero">
      <div class="cockpit-hero__orb cockpit-hero__orb--a" aria-hidden="true"></div>
      <div class="cockpit-hero__orb cockpit-hero__orb--b" aria-hidden="true"></div>
      <div class="cockpit-hero__grid" aria-hidden="true"></div>

      <div class="cockpit-hero__main">
        <span class="cockpit-hero__eyebrow">{{ t('admin.v2.overview.cockpitEyebrow') }}</span>
        <h1 class="cockpit-hero__title">{{ t('admin.v2.overview.title') }}</h1>
        <p class="cockpit-hero__welcome">{{ welcomeText }}</p>
        <div class="cockpit-hero__chips">
          <span class="cockpit-chip">
            <el-icon><OfficeBuilding /></el-icon>{{ scopeLabel || '—' }}
          </span>
          <span class="cockpit-chip">
            <el-icon><Calendar /></el-icon>{{ windowLabel }}
          </span>
          <span class="cockpit-chip cockpit-chip--push" :class="`is-${reviewPushStatus}`">
            <i class="cockpit-chip__dot"></i>{{ pushStatusText }}
          </span>
          <span v-if="overview" class="cockpit-chip cockpit-chip--muted">
            {{ t('admin.v2.overview.generatedAt') }} {{ formatRfc3339(overview.generatedAt) }}
          </span>
        </div>
      </div>

      <div class="cockpit-hero__controls">
        <div class="cockpit-seg" role="tablist">
          <button
            v-for="item in windowPresets"
            :key="item.key"
            type="button"
            class="cockpit-seg__btn"
            :class="{ 'is-active': preset === item.key }"
            @click="preset = item.key"
          >{{ item.label }}</button>
        </div>
        <div class="cockpit-hero__row">
          <el-date-picker
            v-model="customRange"
            type="daterange"
            size="small"
            class="cockpit-hero__range"
            value-format="YYYY-MM-DD"
            :start-placeholder="t('admin.v2.overview.startPlaceholder')"
            :end-placeholder="t('admin.v2.overview.endPlaceholder')"
          />
          <el-button
            size="small"
            class="cockpit-hero__refresh"
            :loading="statsPhase === 'loading'"
            @click="reloadAll"
          >
            <el-icon><Refresh /></el-icon>
            {{ t('admin.v2.overview.refresh') }}
          </el-button>
          <el-button size="small" text class="cockpit-hero__dict" @click="metricDictVisible = true">
            {{ t('admin.v2.overview.metricDictOpen') }}
          </el-button>
        </div>
      </div>
    </header>

    <div v-if="statsPhase === 'error'" class="cockpit-banner cockpit-banner--error">
      <span>{{ statsErrorText }}</span>
      <el-button size="small" text @click="reloadStats">{{ t('admin.v2.overview.retry') }}</el-button>
    </div>

    <!-- ══ 今日核心 ══ -->
    <section class="cockpit-section">
      <div class="cockpit-section__head">
        <div class="cockpit-section__titles">
          <span class="cockpit-eyebrow">{{ t('admin.v2.overview.pulseEyebrow') }}</span>
          <h2 class="cockpit-section__title">{{ t('admin.v2.overview.pulseTitle') }}</h2>
        </div>
        <span class="cockpit-section__meta">{{ todayCaptionText }}</span>
      </div>

      <div v-if="statsPhase === 'loading'" class="pulse-grid">
        <div v-for="n in 5" :key="n" class="pulse-card is-skeleton">
          <span class="sk-line sk-line--sm"></span>
          <span class="sk-line sk-line--lg"></span>
          <span class="sk-line sk-line--sm"></span>
        </div>
      </div>

      <div v-else class="pulse-grid">
        <div
          v-for="card in pulseCards"
          :key="card.key"
          class="pulse-card"
          :class="[`pulse-card--${card.tone}`, { 'is-absent': card.absent }]"
          role="button"
          tabindex="0"
          @click="card.path && go(card.path, card.query)"
          @keydown.enter="card.path && go(card.path, card.query)"
        >
          <div class="pulse-card__top">
            <span class="pulse-card__label">{{ card.label }}</span>
            <span class="pulse-card__icon"><el-icon><component :is="card.icon" /></el-icon></span>
          </div>
          <div class="pulse-card__value">{{ card.value }}</div>
          <div class="pulse-card__bottom">
            <span
              v-if="card.dod"
              class="cockpit-delta"
              :class="card.dod.up ? 'is-up' : 'is-down'"
            >{{ card.dod.text }}</span>
            <span v-else class="cockpit-delta is-flat">{{ t('admin.v2.overview.dodLabel') }} —</span>
            <span class="pulse-card__note">{{ card.note }}</span>
          </div>
          <div v-if="card.bars && card.bars.length" class="pulse-card__spark" aria-hidden="true">
            <span
              v-for="(bar, index) in card.bars"
              :key="index"
              :style="{ height: `${Math.max(bar, 6)}%` }"
            ></span>
          </div>
        </div>
      </div>
    </section>

    <!-- ══ 窗口指标（选中时间窗） ══ -->
    <section class="cockpit-strip">
      <div class="cockpit-strip__head">
        <span class="cockpit-eyebrow">{{ t('admin.v2.overview.kpiEyebrow') }}</span>
        <span class="cockpit-strip__window">{{ windowLabel }}</span>
      </div>
      <div class="cockpit-strip__items">
        <div v-for="card in kpiCards" :key="card.key" class="cockpit-strip__item">
          <span class="cockpit-strip__label">{{ card.label }}</span>
          <strong class="cockpit-strip__value" :class="{ 'is-absent': card.absent }">{{ card.value }}</strong>
        </div>
      </div>
    </section>

    <!-- ══ 待我处理 ══ -->
    <section class="cockpit-section">
      <div class="cockpit-section__head">
        <div class="cockpit-section__titles">
          <span class="cockpit-eyebrow">{{ t('admin.v2.overview.todoEyebrow') }}</span>
          <h2 class="cockpit-section__title">{{ t('admin.v2.overview.todoPanelTitle') }}</h2>
        </div>
        <span class="cockpit-section__meta">{{ t('admin.v2.overview.queueStockNote') }}</span>
      </div>

      <div class="todo-grid">
        <button
          v-for="card in queueCountCards"
          :key="card.key"
          type="button"
          class="v2-overview__queue-count cockpit-tile"
          :class="{
            'v2-overview__queue-count--prominent': card.prominent,
            'v2-overview__queue-count--danger': card.danger,
          }"
          @click="go(card.path, card.query)"
        >
          <span class="cockpit-tile__label">{{ card.label }}</span>
          <strong
            class="cockpit-tile__value"
            :class="{ 'is-absent': card.absent }"
          >{{ card.absent ? '—' : card.count }}</strong>
          <span class="cockpit-tile__foot">
            <span>{{ t('admin.v2.overview.goto') }}</span>
            <el-icon><ArrowRight /></el-icon>
          </span>
        </button>

        <button
          v-for="card in opsTodoCards"
          :key="card.key"
          type="button"
          class="cockpit-tile cockpit-tile--ops"
          :class="{ 'cockpit-tile--danger': card.danger }"
          @click="go(card.path)"
        >
          <span class="cockpit-tile__label">{{ card.label }}</span>
          <strong class="cockpit-tile__value" :class="{ 'is-absent': card.absent }">
            {{ card.absent ? '—' : card.count }}
          </strong>
          <span class="cockpit-tile__foot">
            <span>{{ card.footnote }}</span>
            <el-icon><ArrowRight /></el-icon>
          </span>
        </button>

      </div>

      <p v-if="queuesAbsent" class="cockpit-note">
        <el-icon><WarningFilled /></el-icon>{{ t('admin.v2.overview.queuesNotIssued') }}
      </p>
      <p v-else-if="!statsPhaseLoading" class="cockpit-note">{{ t('admin.v2.overview.queueStockNote') }}</p>
      <div v-if="todoClear" class="cockpit-clear" data-test="queue-clear">
        <span class="cockpit-clear__icon"><el-icon><CircleCheckFilled /></el-icon></span>
        <div class="cockpit-clear__texts">
          <strong>{{ t('admin.v2.overview.queueClearTitle') }}</strong>
          <span>{{ t('admin.v2.overview.queueClearNote') }}</span>
        </div>
      </div>
    </section>

    <!-- ══ 风险预警（要人判断的两类） ══ -->
    <section class="risk-band">
      <div class="cockpit-section__head">
        <div class="cockpit-section__titles">
          <span class="cockpit-eyebrow cockpit-eyebrow--risk">{{ t('admin.v2.overview.riskEyebrow') }}</span>
          <h2 class="cockpit-section__title">{{ t('admin.v2.overview.riskTitle') }}</h2>
        </div>
        <span class="cockpit-section__meta">{{ t('admin.v2.overview.riskMeta') }}</span>
      </div>

      <div class="risk-band__grid">
        <button
          v-for="card in riskCards"
          :key="card.key"
          type="button"
          class="risk-card"
          :class="{ 'risk-card--alert': card.danger, 'risk-card--clear': !card.danger }"
          :data-test="`risk-${card.key}`"
          @click="go(card.path, card.query)"
        >
          <div class="risk-card__top">
            <span class="risk-card__label">{{ card.label }}</span>
            <span class="risk-card__badge">{{ card.danger ? t('admin.v2.overview.riskBadgeAlert') : t('admin.v2.overview.riskBadgeClear') }}</span>
          </div>
          <strong class="risk-card__value">{{ card.value }}</strong>
          <span class="risk-card__note">{{ card.note }}</span>
          <span class="risk-card__cta">
            <span>{{ t('admin.v2.overview.alertGoto') }}</span>
            <el-icon><ArrowRight /></el-icon>
          </span>
        </button>
      </div>
    </section>

    <!-- ══ 二手 / 跑腿 ══ -->
    <section class="biz-grid">
      <article class="biz-card biz-card--secondhand">
        <header class="biz-card__head">
          <div class="biz-card__identity">
            <span class="biz-card__icon"><el-icon><ShoppingBag /></el-icon></span>
            <div>
              <h3 class="biz-card__title">{{ t('admin.v2.overview.bizSecondhand') }}</h3>
              <span class="biz-card__sub">{{ t('admin.v2.overview.bizSecondhandSub') }}</span>
            </div>
          </div>
          <button type="button" class="cockpit-link" @click="go('/v2/secondhand-review')">
            {{ t('admin.v2.overview.bizEnter') }}<el-icon><ArrowRight /></el-icon>
          </button>
        </header>

        <div class="biz-card__hero">
          <div class="biz-hero__main">
            <strong class="biz-hero__num" :class="{ 'is-absent': bizSecondhand.onSaleAbsent }">
              {{ bizSecondhand.onSaleText }}
            </strong>
            <span class="biz-hero__unit">{{ t('admin.v2.overview.bizOnSaleUnit') }}</span>
          </div>
          <div class="biz-hero__side">
            <span class="biz-hero__side-label">{{ t('admin.v2.overview.bizAvgPrice') }}</span>
            <strong class="biz-hero__side-value">{{ bizSecondhand.avgPriceText }}</strong>
          </div>
        </div>

        <div class="biz-stats">
          <div class="biz-stat">
            <span>{{ t('admin.v2.overview.bizTodayCreated') }}</span>
            <strong>{{ bizSecondhand.todayCreatedText }}</strong>
          </div>
          <div class="biz-stat">
            <span>{{ t('admin.v2.overview.bizTodayOrders') }}</span>
            <strong>{{ bizSecondhand.todayOrdersText }}</strong>
          </div>
          <div class="biz-stat">
            <span>{{ t('admin.v2.overview.bizTodayGiftOrders') }}</span>
            <strong>{{ bizSecondhand.giftOrdersText }}</strong>
          </div>
          <div class="biz-stat">
            <span>{{ t('admin.v2.overview.bizTodayGiftCompleted') }}</span>
            <strong>{{ bizSecondhand.giftCompletedText }}</strong>
          </div>
          <div class="biz-stat">
            <span>{{ t('admin.v2.overview.bizTodayGmv') }}</span>
            <strong>{{ bizSecondhand.gmvText }}</strong>
          </div>
          <div class="biz-stat biz-stat--accent">
            <span>{{ t('admin.v2.overview.bizCommission') }}</span>
            <strong>{{ bizSecondhand.revenueText }}</strong>
          </div>
        </div>

        <div class="biz-chart" aria-hidden="true">
          <span
            v-for="(bar, index) in bizSecondhand.bars"
            :key="index"
            :style="{ height: `${Math.max(bar, 4)}%` }"
          ></span>
        </div>
        <p class="biz-card__note">{{ t('admin.v2.overview.bizSecondhandNote') }}</p>
      </article>

      <article class="biz-card biz-card--errand">
        <header class="biz-card__head">
          <div class="biz-card__identity">
            <span class="biz-card__icon"><el-icon><Van /></el-icon></span>
            <div>
              <h3 class="biz-card__title">{{ t('admin.v2.overview.bizErrand') }}</h3>
              <span class="biz-card__sub">{{ t('admin.v2.overview.bizErrandSub') }}</span>
            </div>
          </div>
          <button type="button" class="cockpit-link" @click="go('/v2/errand')">
            {{ t('admin.v2.overview.bizEnter') }}<el-icon><ArrowRight /></el-icon>
          </button>
        </header>

        <div class="biz-card__hero">
          <div class="biz-hero__main">
            <strong class="biz-hero__num" :class="{ 'is-alert': bizErrand.pendingAccept > 0 }">
              {{ bizErrand.pendingAcceptText }}
            </strong>
            <span class="biz-hero__unit">{{ t('admin.v2.overview.bizPendingAccept') }}</span>
          </div>
          <div class="biz-hero__side">
            <span class="biz-hero__side-label">{{ t('admin.v2.overview.bizTodayCompleted') }}</span>
            <strong class="biz-hero__side-value">{{ bizErrand.completedText }}</strong>
          </div>
        </div>

        <div class="biz-stats">
          <div class="biz-stat">
            <span>{{ t('admin.v2.overview.bizTodayOrders') }}</span>
            <strong>{{ bizErrand.todayOrdersText }}</strong>
          </div>
          <div class="biz-stat">
            <span>{{ t('admin.v2.overview.bizTodayGmv') }}</span>
            <strong>{{ bizErrand.gmvText }}</strong>
          </div>
          <div class="biz-stat biz-stat--accent">
            <span>{{ t('admin.v2.overview.bizFee') }}</span>
            <strong>{{ bizErrand.feeText }}</strong>
          </div>
          <div class="biz-stat">
            <span>{{ t('admin.v2.overview.bizOnlineRiders') }}</span>
            <strong>{{ bizErrand.onlineRidersText }}</strong>
          </div>
        </div>

        <div class="biz-chart biz-chart--errand" aria-hidden="true">
          <span
            v-for="(bar, index) in bizErrand.bars"
            :key="index"
            :style="{ height: `${Math.max(bar, 4)}%` }"
          ></span>
        </div>
        <p class="biz-card__note">{{ t('admin.v2.overview.bizErrandNote') }}</p>
      </article>
    </section>

    <!-- ══ 系统健康 ══ -->
    <section class="cockpit-section">
      <div class="cockpit-section__head">
        <div class="cockpit-section__titles">
          <span class="cockpit-eyebrow">{{ t('admin.v2.overview.healthEyebrow') }}</span>
          <h2 class="cockpit-section__title">{{ t('admin.v2.overview.healthTitle') }}</h2>
        </div>
        <div class="cockpit-section__actions">
          <span class="cockpit-section__meta">{{ t('admin.v2.overview.healthSubtitle') }}</span>
          <el-button size="small" text :loading="healthPhase === 'loading'" @click="reloadHealth">
            {{ t('admin.v2.overview.refresh') }}
          </el-button>
        </div>
      </div>

      <div v-if="healthPhase === 'error'" class="cockpit-banner">
        <span>{{ healthErrorText }}</span>
        <el-button size="small" text @click="reloadHealth">{{ t('admin.v2.overview.retry') }}</el-button>
      </div>

      <div v-else class="health-grid">
        <article
          v-for="tile in healthTiles"
          :key="tile.key"
          class="health-card"
          :class="`health-card--${tile.status}`"
        >
          <header class="health-card__head">
            <span class="health-card__icon"><el-icon><component :is="tile.icon" /></el-icon></span>
            <span class="health-card__title">{{ tile.title }}</span>
            <span class="health-card__status">{{ tile.statusText }}</span>
          </header>

          <div class="health-card__main">
            <strong>{{ tile.mainValue }}</strong>
            <span>{{ tile.mainUnit }}</span>
          </div>

          <div class="health-card__rows">
            <div v-for="row in tile.rows" :key="row.label" class="health-card__row">
              <span>{{ row.label }}</span>
              <b>{{ row.value }}</b>
            </div>
          </div>

          <div v-if="tile.progress !== null" class="health-card__progress">
            <span :style="{ width: `${tile.progress}%` }"></span>
          </div>
          <p v-if="tile.footnote" class="health-card__foot">{{ tile.footnote }}</p>
        </article>
      </div>
    </section>

    <!-- ══ 趋势 ══ -->
    <section class="cockpit-section">
      <div class="cockpit-section__head">
        <div class="cockpit-section__titles">
          <span class="cockpit-eyebrow">{{ t('admin.v2.overview.trendEyebrow') }}</span>
          <h2 class="cockpit-section__title">{{ t('admin.v2.overview.trendTitle') }}</h2>
        </div>
        <span class="cockpit-section__meta">{{ t('admin.v2.overview.trendLegend') }}</span>
      </div>

      <p v-if="!trendHasFacts && trendPoints.length > 0" class="cockpit-note" data-test="trend-empty">
        <el-icon><WarningFilled /></el-icon>{{ t('admin.v2.overview.trendEmptyNote') }}
      </p>

      <div v-if="trendPoints.length === 0" class="cockpit-empty">{{ t('admin.v2.overview.trendNoData') }}</div>
      <div v-else class="chart-grid" :class="{ 'chart-grid--empty': !trendHasFacts }">
        <article v-for="chart in charts" :key="chart.key" class="chart-card">
          <header class="chart-card__head">
            <span class="chart-card__title">{{ chart.title }}</span>
            <span class="chart-card__legend">
              <i class="chart-legend chart-legend--bar"></i>{{ chart.legendBar }}
              <i v-if="chart.legendLine" class="chart-legend chart-legend--line"></i>
              <template v-if="chart.legendLine">{{ chart.legendLine }}</template>
            </span>
          </header>
          <svg class="chart-card__svg" viewBox="0 0 320 180" role="img">
            <line
              v-for="(guide, idx) in chart.geo.guides"
              :key="`g-${idx}`"
              :x1="guide.x1" :y1="guide.y1" :x2="guide.x2" :y2="guide.y2"
              class="chart-guide"
            />
            <rect
              v-for="(bar, idx) in chart.geo.bars"
              :key="`b-${idx}`"
              :x="bar.x" :y="bar.y" :width="bar.w" :height="bar.h"
              rx="3"
              class="chart-bar"
            />
            <polyline v-if="chart.geo.line" :points="chart.geo.line" class="chart-line" />
            <circle
              v-for="(dot, idx) in chart.geo.dots"
              :key="`d-${idx}`"
              :cx="dot.x" :cy="dot.y" r="2.6"
              class="chart-dot"
            />
            <text
              v-for="(label, idx) in chart.geo.labels"
              :key="`t-${idx}`"
              :x="label.x" y="172"
              text-anchor="middle"
              class="chart-axis"
            >{{ label.text }}</text>
          </svg>
        </article>
      </div>
    </section>

    <!-- ══ 漏斗 ══ -->
    <section class="funnel-grid">
      <article class="funnel-card">
        <header class="funnel-card__head">
          <h3 class="funnel-card__title">{{ t('admin.v2.overview.funnelTitle') }}</h3>
          <span class="funnel-card__meta">{{ t('admin.v2.overview.funnelWindowTag') }}</span>
        </header>
        <div class="funnel-card__steps">
          <div v-for="(step, index) in funnelSteps" :key="step.key" class="funnel-step">
            <div class="funnel-step__head">
              <span class="funnel-step__label">{{ step.label }}</span>
              <strong class="funnel-step__count">{{ step.count }}</strong>
            </div>
            <div class="funnel-step__bar">
              <span :style="{ width: `${step.width}%` }"></span>
            </div>
            <span v-if="index > 0" class="funnel-step__rate">
              {{ t('admin.v2.overview.funnelRate', { rate: step.rate }) }}
            </span>
          </div>
        </div>
        <p class="funnel-card__note">{{ t('admin.v2.overview.funnelNote') }}</p>
      </article>

      <article class="funnel-card">
        <header class="funnel-card__head">
          <h3 class="funnel-card__title">{{ t('admin.v2.overview.funnelErrandTitle') }}</h3>
          <span class="funnel-card__meta">{{ t('admin.v2.overview.funnelWindowTag') }}</span>
        </header>
        <div class="funnel-card__steps">
          <div v-for="(step, index) in errandFunnelSteps" :key="step.key" class="funnel-step">
            <div class="funnel-step__head">
              <span class="funnel-step__label">{{ step.label }}</span>
              <strong class="funnel-step__count">{{ step.count }}</strong>
            </div>
            <div class="funnel-step__bar funnel-step__bar--errand">
              <span :style="{ width: `${step.width}%` }"></span>
            </div>
            <span v-if="index > 0" class="funnel-step__rate">
              {{ t('admin.v2.overview.funnelRate', { rate: step.rate }) }}
            </span>
          </div>
        </div>
        <p class="funnel-card__note">{{ t('admin.v2.overview.funnelErrandNote') }}</p>
      </article>
    </section>

    <!-- ══ 待办与队列 ══ -->
    <section class="cockpit-section">
      <div class="cockpit-section__head">
        <div class="cockpit-section__titles">
          <span class="cockpit-eyebrow">{{ t('admin.v2.overview.todoQueueEyebrow') }}</span>
          <h2 class="cockpit-section__title">{{ t('admin.v2.overview.todoTitle') }}</h2>
        </div>
        <span class="cockpit-section__meta">{{ t('admin.v2.overview.todoNote') }}</span>
      </div>

      <div class="v2-overview__queues queue-grid">
        <article v-for="queue in queues" :key="queue.key" class="queue-card">
          <header class="v2-overview__queue-head queue-card__head">
            <h3 class="v2-overview__queue-title">{{ queue.title }}</h3>
            <button type="button" class="cockpit-link cockpit-link--sm" @click="go(queue.path)">
              {{ t('admin.v2.overview.goto') }}<el-icon><ArrowRight /></el-icon>
            </button>
          </header>

          <p v-if="queue.phase === 'loading'" class="v2-overview__queue-phase">{{ t('admin.v2.overview.trendLoading') }}</p>
          <p
            v-else-if="queue.phase === 'error'"
            class="v2-overview__queue-phase v2-overview__queue-phase--error"
          >{{ queue.errorText }}</p>
          <p
            v-else-if="queue.items.length === 0"
            class="v2-overview__queue-phase v2-overview__queue-phase--clear"
          >{{ t('admin.v2.overview.empty') }}</p>
          <ul v-else class="v2-overview__queue-list">
            <li
              v-for="item in queue.items"
              :key="item.id"
              class="v2-overview__queue-item"
              data-test="queue-item"
              @click="goItem(queue, item)"
            >
              <div class="v2-overview__queue-item-main">
                <span class="v2-overview__queue-item-text">{{ item.primary }}</span>
                <span v-if="item.secondary" class="v2-overview__queue-item-sub">{{ item.secondary }}</span>
              </div>
              <div class="v2-overview__queue-item-side">
                <el-tag v-if="item.tagText" size="small" :type="item.tagType">{{ item.tagText }}</el-tag>
                <span v-if="item.time" class="v2-overview__queue-item-time">{{ item.time }}</span>
              </div>
            </li>
          </ul>
          <p v-if="queue.note" class="v2-overview__queue-note">{{ queue.note }}</p>
        </article>
      </div>
    </section>

    <!-- ══ 按天明细 ══ -->
    <section class="cockpit-section">
      <div class="cockpit-section__head">
        <div class="cockpit-section__titles">
          <span class="cockpit-eyebrow">{{ t('admin.v2.overview.seriesEyebrow') }}</span>
          <h2 class="cockpit-section__title">{{ t('admin.v2.overview.seriesTitle') }}</h2>
        </div>
        <span class="cockpit-section__meta">{{ t('admin.v2.overview.seriesNote') }}</span>
      </div>

      <div v-if="seriesRows.length === 0" class="cockpit-empty">{{ t('admin.v2.overview.seriesNotIssued') }}</div>
      <div v-else class="series-card">
        <el-table :data="seriesRows" class="v2-overview__series">
          <el-table-column prop="date" :label="t('admin.v2.overview.colDateUtc')" min-width="110" />
          <el-table-column prop="newContentCount" :label="t('admin.v2.overview.colNewContent')" min-width="90" align="right" />
          <el-table-column prop="newVerificationCount" :label="t('admin.v2.overview.colNewVerification')" min-width="100" align="right" />
          <el-table-column prop="newUserCount" :label="t('admin.v2.overview.colNewUser')" min-width="90" align="right">
            <template #default="{ row }">
              {{ row.newUserCount === undefined ? t('admin.v2.common.notIssued') : row.newUserCount }}
            </template>
          </el-table-column>
          <el-table-column prop="newSessionCount" :label="t('admin.v2.overview.colNewSession')" min-width="90" align="right" />
          <el-table-column prop="orderCount" :label="t('admin.v2.overview.colOrders')" min-width="90" align="right" />
          <el-table-column prop="gmvText" :label="t('admin.v2.overview.colGmv')" min-width="110" align="right" />
        </el-table>
      </div>
    </section>

    <!-- ══ 功能导航 ══ -->
    <section class="cockpit-section">
      <div class="cockpit-section__head">
        <div class="cockpit-section__titles">
          <span class="cockpit-eyebrow">{{ t('admin.v2.overview.shortcutEyebrow') }}</span>
          <h2 class="cockpit-section__title">{{ t('admin.v2.overview.shortcutTitle') }}</h2>
        </div>
      </div>
      <div class="shortcut-grid">
        <button
          v-for="item in SHORTCUTS"
          :key="item.path"
          type="button"
          class="shortcut-item"
          @click="go(item.path)"
        >
          <span class="shortcut-item__icon"><el-icon><component :is="iconOf(item.icon)" /></el-icon></span>
          <span class="shortcut-item__body">
            <strong>{{ item.title }}</strong>
            <span>{{ item.desc }}</span>
          </span>
        </button>
      </div>
    </section>

    <!-- ══ 指标字典抽屉 ══ -->
    <el-drawer v-model="metricDictVisible" size="520px" :title="t('admin.v2.overview.metricDictTitle')">
      <p class="metric-dict__intro">{{ t('admin.v2.overview.metricDictIntro') }}</p>
      <el-table :data="metricDictionary" size="small">
        <el-table-column prop="label" :label="t('admin.v2.overview.metricDictColMetric')" min-width="110" />
        <el-table-column prop="definition" :label="t('admin.v2.overview.metricDictColDefinition')" min-width="220" />
        <el-table-column prop="source" :label="t('admin.v2.overview.metricDictColSource')" min-width="150" />
        <el-table-column prop="window" :label="t('admin.v2.overview.metricDictColWindow')" min-width="80" />
      </el-table>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
/**
 * V2 运营概况（登录落地页）。
 *
 * 与数据看板的分工：看板页是 stats/overview 的完整契约呈现（含 tenants 表与口径说明）；
 * 本页是运营者的第一屏——同一份指标换成 KPI 卡，加上六个待办队列的存量计数、
 * 最新条目与模块直达入口。
 *
 * 诚实边界（与全仓口径一致）：
 *  - 时间窗（今天/昨天/近7天/近30天/自定义）永远发显式 from/to（V69：契约注明成对给出时
 *    优先于 rangeDays）；rangeDays 只作为窗口解析失败时的内部回退参数；
 *  - 待办存量计数来自 stats/overview 的 queues（存量口径，不看时间窗）；未下发显示 —，不编数字；
 *  - 列表契约只有游标分页（禁止 total），所以待办卡片展示"最新一页条目"，与计数各说各的事实；
 *  - 举报列表没有服务端状态筛选（契约无该参数），PENDING 是本地筛出来的，必须标注；
 *  - 队列之间用 allSettled 隔离：一个队列 403/失败不拖垮整页，各自显示失败与重试。
 */
import { computed, onMounted, onBeforeUnmount, reactive, ref, watch } from 'vue'
import { ElNotification } from 'element-plus'
import { subscribeReviewNotifications } from '../../shared/reviewNotifications'
import { currentV2BaseUrl } from '../../api/client'
import { useI18n } from 'vue-i18n'
import { useRouter } from 'vue-router'
import {
  MagicStick, Upload, Notification, Calendar, Reading, ShoppingCart,
  UserFilled, OfficeBuilding, DataAnalysis, Wallet, Odometer, TrendCharts,
  Refresh, ArrowRight, WarningFilled, ShoppingBag, Van, Monitor, Connection, Files,
  User, EditPen, ChatDotRound, Coin, CircleCheckFilled,
} from '@element-plus/icons-vue'
import { me } from '../../api/auth'
import {
  statsOverview, listAdminContents, listAdminReports, listAdminVerifications,
  listSecondhandReviewQueue, listFeedback, listErrandRescueQueue, listSecondhandDisputes,
  adminSystemHealth,
  type AdminStatsOverview, type AdminSystemHealth,
} from '../../api/admin'
import type { components } from '@api-schema'
import { describeLoadFailure } from '../shared/errors'
import type { TagType } from '../shared/format'
import {
  formatMoneyMinor, formatRfc3339, contentStateText, feedbackCategoryText,
  blockReasonText, riskLevelText,
} from '../shared/format'

type Schemas = components['schemas']
type StatMetrics = Schemas['StatMetrics']
type AdminContentRecord = Schemas['AdminContentRecord']
type AdminReportRow = Schemas['AdminReport']
type StudentVerification = Schemas['StudentVerification']
type SecondhandListing = Schemas['SecondhandListing']
type FeedbackRow = Schemas['Feedback']
type AdminErrandOrderRow = Schemas['AdminErrandOrderRow']
type AdminQueuesOverview = Schemas['AdminQueuesOverview']
type AdminDailySeriesPoint = Schemas['AdminDailySeriesPoint']
/** statsOverview 的查询参数直接取 API 函数签名的第一参（契约 ListQuery<'adminStatsOverview'>）。 */
type StatsOverviewQuery = Parameters<typeof statsOverview>[0]

const { t } = useI18n()
const router = useRouter()

/** 待办卡片一次取几条：给概览扫一眼用的宽度，处理动作去各自的队列页做。 */
const QUEUE_LIMIT = 5
/** 举报没有服务端状态筛选：本地筛 PENDING 的取样窗口。 */
const REPORT_SAMPLE_LIMIT = 20
/**
 * 二手仲裁没有"案件条数"的服务端计数：案件状态在订单聚合的密文值列表里，
 * 表上只有 has_open_case 布尔投影（"该订单还有未结案"，NULL = 尚未投影），数不出 FILED 细分，
 * 所以用"取样上界"计数：取 50 条按 state=FILED 数，数出来的就是"至少这么多"，hasMore 时显示 N+。
 */
const DISPUTE_SAMPLE_LIMIT = 50

/** 契约 rangeDays 的边界（minimum 1, maximum 366）：只作为显式 from/to 不可用时的内部回退。 */
const FALLBACK_RANGE_LIMITS = { min: 1, max: 366 } as const
const DAY_MS = 86_400_000

/** 时间窗预设：统一落成显式 from/to（契约：成对给出时优先于 rangeDays）。 */
type WindowPreset = 'today' | 'yesterday' | 'last7' | 'last30'

const WINDOW_PRESET_TEXT: Record<WindowPreset, string> = {
  today: t('admin.v2.overview.presetToday'),
  yesterday: t('admin.v2.overview.presetYesterday'),
  last7: t('admin.v2.overview.presetLast7'),
  last30: t('admin.v2.overview.presetLast30'),
}

type Phase = 'loading' | 'error' | 'success'

interface QueueItemView {
  id: string
  primary: string
  secondary?: string
  time?: string
  tagText?: string
  tagType?: TagType
}

interface QueueView {
  key: string
  title: string
  path: string
  phase: Phase
  items: QueueItemView[]
  /**
   * 点条目时把 item.id 作为这个 query 键带过去（深链到那一条）。
   * 只有语义对得上的队列才填：内容队列的 id 就是 contentId，举报/认证/反馈那些 id
   * 各自另有含义，不共用一个 query 名——留空即维持"跳到该队列列表"的原行为。
   */
  itemQueryKey?: string
  /** 本地筛选等必须让管理员看见的口径说明 */
  note: string
  errorText: string
}

const statsPhase = ref<Phase>('loading')
const statsPhaseLoading = computed(() => statsPhase.value === 'loading')
const statsErrorText = ref('')
const overview = ref<AdminStatsOverview | null>(null)

/** 系统健康（平台级运维事实，与租户内统计分开发请求、分开失败）。 */
const healthPhase = ref<Phase>('loading')
const healthErrorText = ref('')
const health = ref<AdminSystemHealth | null>(null)
/** 默认窗口：近7天。选自定义时置空（预设取消选中）。 */
const preset = ref<WindowPreset | ''>('last7')
/** 自定义区间（YYYY-MM-DD，含起止）：起始 00:00 → 结束日 +1 天 00:00（终点不含）。 */
const customRange = ref<[string, string] | null>(null)
/** 内部回退参数：只在 from/to 解析失败时兜底发送。 */
const rangeDays = ref(7)

const adminName = ref('')
const welcomeText = computed(() => {
  const base = t('admin.v2.overview.welcome', { name: adminName.value || t('admin.administrator') })
  return base
})

function go(path: string, query?: Record<string, string>): void {
  void router.push(query === undefined ? path : { path, query })
}

/** 队列条目：该队列声明了深链 query 键就点到那一条，否则维持跳列表。 */
function goItem(queue: QueueView, item: QueueItemView): void {
  const key = queue.itemQueryKey
  if (!key) {
    go(queue.path)
    return
  }
  void router.push({ path: queue.path, query: { [key]: item.id } })
}

// ── KPI：与数据看板同一组 totals 指标 ─────────────────────────
const kpiCards = computed(() => {
  const metrics: StatMetrics | undefined = overview.value?.totals
  const absent = t('admin.v2.common.notIssued')
  return [
    { key: 'activeUsers', label: t('admin.v2.overview.kpiActiveUsers'), value: countText(metrics?.activeUserCount, absent), absent: metrics?.activeUserCount === undefined },
    { key: 'newContent', label: t('admin.v2.overview.kpiNewContent'), value: countText(metrics?.newContentCount, absent), absent: metrics?.newContentCount === undefined },
    { key: 'publishedContent', label: t('admin.v2.overview.kpiPublishedContent'), value: countText(metrics?.publishedContentCount, absent), absent: metrics?.publishedContentCount === undefined },
    { key: 'newVerifications', label: t('admin.v2.overview.kpiNewVerifications'), value: countText(metrics?.newVerificationCount, absent), absent: metrics?.newVerificationCount === undefined },
    { key: 'orders', label: t('admin.v2.overview.kpiOrders'), value: countText(metrics?.orderCount, absent), absent: metrics?.orderCount === undefined },
    { key: 'gmv', label: t('admin.v2.overview.kpiGmv'), value: metrics?.gmvAmountMinor === undefined ? absent : formatMoneyMinor(metrics.gmvAmountMinor, metrics.currency), absent: metrics?.gmvAmountMinor === undefined },
    { key: 'refund', label: t('admin.v2.overview.kpiRefund'), value: metrics?.refundAmountMinor === undefined ? absent : formatMoneyMinor(metrics.refundAmountMinor, metrics.currency), absent: metrics?.refundAmountMinor === undefined },
  ]
})

/**
 * 指标字典（M2-4）：与 JooqAdminReadGateway 的实现逐项对齐——定义、数据源、窗口。
 * "当前登录账号"是快照口径（device_session.status=ACTIVE 的去重 account_id），不随窗口变化；
 * 把它写成窗口指标会让管理员把"在登"误读成"窗口内活跃"，因此字典明确标注 SNAPSHOT。
 */
const metricDictVisible = ref(false)
const metricDictionary = computed(() => [
  {
    key: 'activeUsers',
    label: t('admin.v2.overview.kpiActiveUsers'),
    definition: t('admin.v2.overview.metricDictActive'),
    source: 'device_session',
    window: t('admin.v2.overview.metricDictWindowSnapshot'),
  },
  {
    key: 'newContent',
    label: t('admin.v2.overview.kpiNewContent'),
    definition: t('admin.v2.overview.metricDictNewContent'),
    source: 'content.created_at',
    window: t('admin.v2.overview.metricDictWindowRange'),
  },
  {
    key: 'publishedContent',
    label: t('admin.v2.overview.kpiPublishedContent'),
    definition: t('admin.v2.overview.metricDictPublishedContent'),
    source: 'content.state',
    window: t('admin.v2.overview.metricDictWindowAll'),
  },
  {
    key: 'newVerifications',
    label: t('admin.v2.overview.kpiNewVerifications'),
    definition: t('admin.v2.overview.metricDictNewVerification'),
    source: 'student_verification.applied_at',
    window: t('admin.v2.overview.metricDictWindowRange'),
  },
  {
    key: 'orders',
    label: t('admin.v2.overview.kpiOrders'),
    definition: t('admin.v2.overview.metricDictOrders'),
    source: 'secondhand_order / errand_order',
    window: t('admin.v2.overview.metricDictWindowRange'),
  },
  {
    key: 'gmv',
    label: t('admin.v2.overview.kpiGmv'),
    definition: t('admin.v2.overview.metricDictGmv'),
    source: 'order.amount_minor',
    window: t('admin.v2.overview.metricDictWindowRange'),
  },
  {
    key: 'refund',
    label: t('admin.v2.overview.kpiRefund'),
    definition: t('admin.v2.overview.metricDictRefund'),
    source: 'refund_order.state=SUCCEEDED',
    window: t('admin.v2.overview.metricDictWindowRange'),
  },
  {
    key: 'newUser',
    label: t('admin.v2.overview.colNewUser'),
    definition: t('admin.v2.overview.metricDictNewUser'),
    source: 'account.created_at',
    window: t('admin.v2.overview.metricDictWindowRange'),
  },
  {
    key: 'newSession',
    label: t('admin.v2.overview.colNewSession'),
    definition: t('admin.v2.overview.metricDictNewSession'),
    source: 'device_session.issued_at',
    window: t('admin.v2.overview.metricDictWindowRange'),
  },
])

function countText(value: number | undefined, absent: string): string {
  return value === undefined ? absent : String(value)
}

function scopeText(scope: AdminStatsOverview['scope']): string {
  return scope === 'PLATFORM' ? t('admin.v2.overview.scopePlatform') : t('admin.v2.overview.scopeCurrent')
}

/** 页头口径胶囊：真实 scope 出来之前给空串，模板用 — 兜底。 */
const scopeLabel = computed(() => (overview.value ? scopeText(overview.value.scope) : ''))

/** 时间窗分段控件的四项（顺序固定：今天 / 昨天 / 近7天 / 近30天）。 */
const windowPresets = computed(() => (['today', 'yesterday', 'last7', 'last30'] as WindowPreset[])
  .map(key => ({ key, label: WINDOW_PRESET_TEXT[key] })))

/** SSE 推送的连接状态文案：连接失败必须肉眼可见，不能静默。 */
const pushStatusText = computed(() => {
  switch (reviewPushStatus.value) {
    case 'open': return t('admin.v2.overview.pushOpen')
    case 'connecting': return t('admin.v2.overview.pushConnecting')
    case 'reconnecting': return t('admin.v2.overview.pushReconnecting')
    case 'auth-failed': return t('admin.v2.overview.pushAuthFailed')
    default: return t('admin.v2.overview.pushStopped')
  }
})

/** 今日卡片的日期注脚（UTC 日界，与 series 同口径）。 */
const todayCaptionText = computed(() => t('admin.v2.overview.todayCaption', { date: todayDate.value || '—' }))

// ── 时间窗：预设/自定义 → 显式 from/to ────────────────────────

/** 本地自然日 00:00 → UTC 时刻（ISO 字符串）。日界按管理员本地时区，时刻本身是绝对瞬间。 */
function localDayStartISO(year: number, month: number, day: number): string {
  return new Date(year, month, day).toISOString()
}

interface StatsWindow {
  from: string
  to: string
}

/**
 * 显式统计窗：
 *  - 今天 = 本地今天 00:00 → 现在；昨天 = 昨天 00:00 → 今天 00:00；
 *  - 近7天/近30天 = 现在 - 7d/30d → 现在；
 *  - 自定义 = 起始日 00:00 → 结束日 +1 天 00:00（终点不含）。
 * 解析不出（自定义被清了一半）时返回 null，由调用方回退 rangeDays。
 */
const statsWindow = computed<StatsWindow | null>(() => {
  const now = new Date()
  const custom = customRange.value
  if (custom) {
    const [start, end] = custom
    if (!start || !end) return null
    const [sy, sm, sd] = start.split('-').map(Number)
    const [ey, em, ed] = end.split('-').map(Number)
    if (!sy || !sm || !sd || !ey || !em || !ed) return null
    return {
      from: localDayStartISO(sy, sm - 1, sd),
      to: localDayStartISO(ey, em - 1, ed + 1),
    }
  }
  switch (preset.value) {
    case 'today':
      return {
        from: localDayStartISO(now.getFullYear(), now.getMonth(), now.getDate()),
        to: now.toISOString(),
      }
    case 'yesterday': {
      const todayStart = new Date(now.getFullYear(), now.getMonth(), now.getDate())
      return {
        from: localDayStartISO(todayStart.getFullYear(), todayStart.getMonth(), todayStart.getDate() - 1),
        to: todayStart.toISOString(),
      }
    }
    case 'last7':
      return { from: new Date(now.getTime() - 7 * DAY_MS).toISOString(), to: now.toISOString() }
    case 'last30':
      return { from: new Date(now.getTime() - 30 * DAY_MS).toISOString(), to: now.toISOString() }
    default:
      return null
  }
})

/** KPI 标题里的窗口文案：自定义给出日期区间，其余给预设名。 */
const windowLabel = computed(() => {
  const custom = customRange.value
  if (custom && custom[0] && custom[1]) return `${custom[0]} ~ ${custom[1]}`
  return preset.value ? WINDOW_PRESET_TEXT[preset.value] : t('admin.v2.overview.windowNearDays', { n: rangeDays.value })
})

/** rangeDays 仅作为 from/to 不可用时的内部回退参数；跟随所选窗口同步，契约上限 366。 */
function syncFallbackRangeDays(): void {
  if (preset.value === 'today' || preset.value === 'yesterday') rangeDays.value = 1
  else if (preset.value === 'last7') rangeDays.value = 7
  else if (preset.value === 'last30') rangeDays.value = 30
  else if (customRange.value?.[0] && customRange.value?.[1]) {
    const spanMs = Date.parse(`${customRange.value[1]}T00:00:00`) - Date.parse(`${customRange.value[0]}T00:00:00`)
    const days = Number.isFinite(spanMs) ? Math.round(spanMs / DAY_MS) + 1 : 1
    rangeDays.value = Math.min(FALLBACK_RANGE_LIMITS.max, Math.max(FALLBACK_RANGE_LIMITS.min, days))
  }
}

async function reloadStats(): Promise<void> {
  statsPhase.value = 'loading'
  statsErrorText.value = ''
  try {
    const windowRange = statsWindow.value
    // 预设与自定义永远发显式 from/to；rangeDays 只在窗口解析失败时兜底
    const query: StatsOverviewQuery = windowRange ?? { rangeDays: rangeDays.value }
    overview.value = await statsOverview(query)
    statsPhase.value = 'success'
  } catch (cause) {
    overview.value = null
    statsErrorText.value = describeLoadFailure(cause)
    statsPhase.value = 'error'
  }
}

// ── 待办存量：queues 六格计数（存量口径，不看时间窗） ──────────

interface QueueCountCard {
  key: keyof AdminQueuesOverview
  label: string
  path: string
  query?: Record<string, string>
  count: number
  /** 服务端未下发 queues 时的显式缺位：显示 —，不编 0 */
  absent: boolean
  /** 已超SLA：计数 > 0 时整卡标红 */
  danger: boolean
  /** 内容待审核：首页必须一眼看到的格子 */
  prominent: boolean
}

const QUEUE_COUNT_DEFS: readonly {
  key: QueueCountCard['key']
  label: string
  path: string
  /** 带上就按条件进队列，不带就是原来的整串列表 */
  query?: Record<string, string>
  prominent?: boolean
}[] = [
  {
    key: 'pendingContentCount',
    label: t('admin.v2.overview.queuePendingContent'),
    path: '/v2/contents',
    query: { state: 'UNDER_REVIEW' },
    prominent: true,
  },
  // 服务端没有"只看超时"这个过滤参数（属契约改动，台账 §81.12 留了口径），
  // 所以这枚只能把人送到待审队列——那一列自己会把"已超时 X 小时"标红，不再让他在全量里翻。
  {
    key: 'overdueContentCount',
    label: t('admin.v2.overview.queueOverdueContent'),
    path: '/v2/contents',
    query: { state: 'UNDER_REVIEW' },
  },
  { key: 'pendingReportCount', label: t('admin.v2.overview.queuePendingReport'), path: '/v2/reports' },
  { key: 'pendingVerificationCount', label: t('admin.v2.overview.queuePendingVerification'), path: '/v2/verifications' },
  { key: 'pendingSecondhandReviewCount', label: t('admin.v2.overview.queueSecondhandReview'), path: '/v2/secondhand-review' },
  { key: 'openFeedbackCount', label: t('admin.v2.overview.queueOpenFeedback'), path: '/v2/feedback' },
  { key: 'pendingApprovalCount', label: t('admin.v2.overview.queuePendingApproval'), path: '/v2/approvals' },
]

const queueCountCards = computed<QueueCountCard[]>(() => {
  const stock = overview.value?.queues
  return QUEUE_COUNT_DEFS.map(def => ({
    key: def.key,
    label: def.label,
    path: def.path,
    query: def.query,
    count: stock?.[def.key] ?? 0,
    absent: stock?.[def.key] === undefined,
    danger: def.key === 'overdueContentCount' && (stock?.[def.key] ?? 0) > 0,
    prominent: def.prominent === true,
  }))
})

/** 服务端没下发 queues 时，待办格全是 —，页面必须显式说清而不是让人以为"清零了"。 */
const queuesAbsent = computed(() => queueCountCards.value.every(card => card.absent))

/**
 * 客诉/仲裁两格（与上面 7 枚"库存计数"分开）：
 * - 客诉预警用 {@code queues.staleFeedbackCount}（未结工单超 24h 未回复），是服务端真数；
 * - 二手仲裁用取样上界（{@code DISPUTE_SAMPLE_LIMIT} 条）计数，hasMore 时显示 N+，
 *   因为案件状态在订单聚合的密文值列表里，只有订单级 has_open_case 投影，
 *   编一个"精确的 FILED 总数"比显示下界更糟。
 */
interface RiskCard {
  key: 'staleFeedback' | 'pendingDispute'
  label: string
  value: string
  note: string
  path: string
  query?: Record<string, string>
  danger: boolean
  absent: boolean
}

const riskCards = computed<RiskCard[]>(() => [
  {
    key: 'staleFeedback',
    label: t('admin.v2.overview.riskStaleFeedback'),
    value: overview.value?.queues?.staleFeedbackCount === undefined
      ? '—' : String(overview.value.queues.staleFeedbackCount),
    note: t('admin.v2.overview.riskStaleFeedbackNote'),
    path: '/v2/feedback',
    query: { state: 'OPEN' },
    danger: (overview.value?.queues?.staleFeedbackCount ?? 0) > 0,
    absent: overview.value?.queues?.staleFeedbackCount === undefined,
  },
  {
    key: 'pendingDispute',
    label: t('admin.v2.overview.riskPendingDispute'),
    value: disputes.phase === 'error'
      ? '—'
      : disputes.capped ? `${disputes.count}+` : String(disputes.count),
    note: t('admin.v2.overview.riskPendingDisputeNote', { n: DISPUTE_SAMPLE_LIMIT }),
    path: '/v2/disputes',
    danger: disputes.count > 0,
    absent: disputes.phase === 'error',
  },
])

/**
 * 待办全线清零：待办 8 格 + 风险 2 格里凡能读到的事实都是 0，且没有缺位/取样失败。
 * 清零时页面要给一句"确实没事"的确认，而不是让人对着九枚 0 自己判断。
 */
const todoClear = computed(() => {
  if (queuesAbsent.value) return false
  const queuesZero = queueCountCards.value.every(card => card.absent || card.count === 0)
  const risksZero = riskCards.value.every(card => card.absent || card.value === '0')
  return queuesZero && risksZero
})

interface FunnelStep {
  key: string
  label: string
  count: number
  width: number
  rate: string
}

/**
 * 付费二手转化漏斗：四步是窗口内独立事实，比率只表达"相邻两步的数量比"，
 * 不是同一批商品的 cohort 留存（发布数本来就不等于下单数）。
 * 宽度以第一步为 100%；第一步为 0 时全部 0 宽，数字仍然可见。
 */
function buildFunnelSteps<T extends Record<string, number>>(
  source: T,
  defs: ReadonlyArray<{ key: keyof T; label: string }>,
): FunnelStep[] {
  const base = Math.max(Number(source[defs[0].key]), 1)
  return defs.map((def, index) => {
    const count = Number(source[def.key] ?? 0)
    const previous = index === 0 ? null : Number(source[defs[index - 1].key] ?? 0)
    const rate = previous === null
      ? ''
      : previous === 0
        ? '—'
        : `${((count / previous) * 100).toFixed(1)}%`
    return {
      key: String(def.key),
      label: def.label,
      count,
      width: Math.min(100, Math.round((count / base) * 100)),
      rate,
    }
  })
}

const funnelSteps = computed<FunnelStep[]>(() => {
  const funnel = overview.value?.funnel
  if (!funnel) return []
  return buildFunnelSteps(funnel, [
    { key: 'listingCreatedCount', label: t('admin.v2.overview.funnelListing') },
    { key: 'orderCreatedCount', label: t('admin.v2.overview.funnelOrder') },
    { key: 'orderPaidCount', label: t('admin.v2.overview.funnelPaid') },
    { key: 'orderCompletedCount', label: t('admin.v2.overview.funnelCompleted') },
  ])
})

const errandFunnelSteps = computed<FunnelStep[]>(() => {
  const funnel = overview.value?.funnel
  if (!funnel) return []
  return buildFunnelSteps(funnel, [
    { key: 'errandOrderCreatedCount', label: t('admin.v2.overview.funnelErrandCreated') },
    { key: 'errandOrderAcceptedCount', label: t('admin.v2.overview.funnelErrandAccepted') },
    { key: 'errandOrderDeliveredCount', label: t('admin.v2.overview.funnelErrandDelivered') },
    { key: 'errandOrderCompletedCount', label: t('admin.v2.overview.funnelErrandCompleted') },
  ])
})

// ── 按天明细：series 按 UTC 自然日，窗口内没事实的日期由前端补 0 ──

interface SeriesRow {
  date: string
  newContentCount: number
  newVerificationCount: number
  newSessionCount: number
  newUserCount: number | undefined
  orderCount: number
  gmvText: string
}

/** [startDay, endDayExclusive) 的 UTC 自然日列表；跨度超 366 天或日期不合法返回 null。 */
function utcDayList(startDay: string, endDayExclusive: string): string[] | null {
  const start = Date.parse(`${startDay}T00:00:00Z`)
  const end = Date.parse(`${endDayExclusive}T00:00:00Z`)
  if (!Number.isFinite(start) || !Number.isFinite(end) || end < start) return null
  if ((end - start) / DAY_MS > 366) return null
  const days: string[] = []
  for (let t = start; t < end; t += DAY_MS) days.push(new Date(t).toISOString().slice(0, 10))
  return days
}

const seriesRows = computed<SeriesRow[]>(() => {
  const points: AdminDailySeriesPoint[] | undefined = overview.value?.series
  if (!points || points.length === 0) return []
  const currency = overview.value?.totals.currency
  const toRow = (point: AdminDailySeriesPoint): SeriesRow => ({
    date: point.date,
    newContentCount: point.newContentCount,
    newVerificationCount: point.newVerificationCount,
    newSessionCount: point.newSessionCount,
    // 旧服务端不下发这一格：保留 undefined（页面显示"未下发"），不拿会话数冒充新增用户
    newUserCount: point.newUserCount,
    orderCount: point.orderCount,
    gmvText: formatMoneyMinor(point.gmvAmountMinor, currency),
  })
  const byDate = new Map(points.map(point => [point.date, point]))
  const windowRange = statsWindow.value
  const days = windowRange ? utcDayList(windowRange.from.slice(0, 10), windowRange.to.slice(0, 10)) : null
  // ≤92 天的窗口逐日补 0；更长的窗口只展示服务端下发的日期（升序进来，倒序出去）
  const source = days && days.length > 0 && days.length <= 92
    ? days
    : points.map(point => point.date).sort((a, b) => a.localeCompare(b))
  return source.slice().reverse().map((day) => {
    const point = byDate.get(day)
    return toRow(point ?? {
      date: day, newContentCount: 0, newVerificationCount: 0, newSessionCount: 0, newUserCount: 0,
      orderCount: 0, gmvAmountMinor: 0,
      // 补零日的币种与 totals 同源（缺格时按空串出，金额 0 无币种可声称，展示层仍走 totals）
      currency: currency ?? '',
    })
  })
})

// ── 今日速览 + 告警汇总 + 近7天趋势（全部派生自单次 statsOverview，不新增请求） ──

const TREND_DAYS = 7

/**
 * 近 7 个 UTC 自然日（以序列最新一日为锚向前补零）：
 * 契约约定没发生事实的日期由前端补 0；图表与"今日"卡共用这一份升序序列。
 */
const trendPoints = computed<AdminDailySeriesPoint[]>(() => {
  const raw = overview.value?.series ?? []
  if (raw.length === 0) return []
  const byDate = new Map(raw.map(point => [point.date, point]))
  const dates = raw.map(point => point.date).sort()
  const last = dates[dates.length - 1]
  const [y, m, d] = last.split('-').map(Number)
  const currency = overview.value?.totals.currency ?? ''
  const filled: AdminDailySeriesPoint[] = []
  for (let i = TREND_DAYS - 1; i >= 0; i -= 1) {
    const key = new Date(Date.UTC(y, m - 1, d - i)).toISOString().slice(0, 10)
    filled.push(byDate.get(key) ?? {
      date: key, newContentCount: 0, newVerificationCount: 0,
      newSessionCount: 0, newUserCount: 0, orderCount: 0, gmvAmountMinor: 0, currency,
    })
  }
  return filled
})

const todayPoint = computed(() => trendPoints.value[trendPoints.value.length - 1])
/** 窗口内是否真的发生过事实：全 0 的序列不画成"趋势"，图表降透明度并给一句说明。 */
const trendHasFacts = computed(() =>
  trendPoints.value.some(point =>
    (point.newSessionCount ?? 0) > 0
    || (point.newContentCount ?? 0) > 0
    || (point.orderCount ?? 0) > 0
    || (point.errandOrderCount ?? 0) > 0
    || (point.secondhandOrderCount ?? 0) > 0
    || (point.gmvAmountMinor ?? 0) > 0))
const yesterdayPoint = computed(() => trendPoints.value[trendPoints.value.length - 2])
const todayDate = computed(() => todayPoint.value?.date ?? '')

/** 环比：今日 vs 昨日；昨日缺失或为 0 时返回 null（前端不编百分比）。 */
function dod(today: number | undefined, yesterday: number | undefined): { text: string; up: boolean } | null {
  if (today === undefined || yesterday === undefined || yesterday === 0) return null
  const pct = ((today - yesterday) / yesterday) * 100
  const up = pct >= 0
  return { text: `${up ? '+' : ''}${pct.toFixed(1)}%`, up }
}

interface TodayCard {
  key: string
  label: string
  value: string
  absent: boolean
  dod: { text: string; up: boolean } | null
}

const todayCards = computed<TodayCard[]>(() => {
  const cur = todayPoint.value
  const prev = yesterdayPoint.value
  const stock = overview.value?.queues
  const curOrders = cur?.orderCount
  const curUsers = cur?.newUserCount
  const curGmv = cur?.gmvAmountMinor
  return [
    {
      key: 'orders',
      label: t('admin.v2.overview.todayOrders'),
      value: curOrders === undefined ? t('admin.v2.common.notIssued') : String(curOrders),
      absent: curOrders === undefined,
      dod: dod(curOrders, prev?.orderCount),
    },
    {
      key: 'newUsers',
      label: t('admin.v2.overview.todayNewUsers'),
      value: curUsers === undefined ? t('admin.v2.common.notIssued') : String(curUsers),
      absent: curUsers === undefined,
      dod: dod(curUsers, prev?.newUserCount),
    },
    {
      key: 'gmv',
      label: t('admin.v2.overview.todayGmv'),
      value: curGmv === undefined ? t('admin.v2.common.notIssued') : formatMoneyMinor(curGmv, cur?.currency),
      absent: curGmv === undefined,
      dod: dod(curGmv, prev?.gmvAmountMinor),
    },
    {
      key: 'pendingContent',
      label: t('admin.v2.overview.todayPendingContent'),
      value: stock?.pendingContentCount === undefined ? t('admin.v2.common.notIssued') : String(stock.pendingContentCount),
      absent: stock?.pendingContentCount === undefined,
      dod: null,
    },
    {
      key: 'pendingDisputes',
      label: t('admin.v2.overview.todayPendingDisputes'),
      value: stock?.pendingReportCount === undefined ? t('admin.v2.common.notIssued') : String(stock.pendingReportCount),
      absent: stock?.pendingReportCount === undefined,
      dod: null,
    },
  ]
})

interface AlertRow {
  key: string
  label: string
  badgeText: string
  danger: boolean
  path: string
  query?: Record<string, string>
  note?: string
  /** 服务端未下发该计数：不画 Badge（原来画成"深色胶囊 + —"，看起来像可点按钮） */
  empty?: boolean
  emptyHint?: string
}

const alertRows = computed<AlertRow[]>(() => {
  const stock = overview.value?.queues
  // 异常订单：后端 queues 已下发未处置救援任务存量（errand_sla_task.status=OPEN），不再拿首屏条数近似。
  const rescueCount = stock?.openRescueTaskCount
  const pendingContent = stock?.pendingContentCount
  const pendingDispute = stock?.pendingReportCount
  return [
    {
      key: 'content',
      label: t('admin.v2.overview.alertPendingContent'),
      badgeText: pendingContent === undefined ? '—' : String(pendingContent),
      danger: (pendingContent ?? 0) > 0,
      path: '/v2/contents',
      query: { state: 'UNDER_REVIEW' },
      empty: pendingContent === undefined,
    },
    {
      key: 'dispute',
      label: t('admin.v2.overview.alertPendingDisputes'),
      badgeText: pendingDispute === undefined ? '—' : String(pendingDispute),
      danger: (pendingDispute ?? 0) > 0,
      path: '/v2/reports',
      empty: pendingDispute === undefined,
    },
    {
      key: 'abnormal',
      label: t('admin.v2.overview.alertAbnormalOrders'),
      badgeText: rescueCount === undefined ? '—' : String(rescueCount),
      danger: (rescueCount ?? 0) > 0,
      path: '/v2/errand',
      note: t('admin.v2.overview.alertAbnormalNote'),
      empty: rescueCount === undefined,
    },
  ]
})

// ── 今日核心：DAU / 发帖 / 评论 / 成交额 / 平台佣金（全部来自同一次 statsOverview） ──

function barsOf(values: Array<number | undefined>, height = 100): number[] {
  const max = Math.max(1, ...values.map(v => v ?? 0))
  return values.map(v => Math.round(((v ?? 0) / max) * height))
}

function revenueOf(point: AdminDailySeriesPoint | undefined): number | undefined {
  if (!point) return undefined
  const sh = point.secondhandPlatformRevenueMinor
  const er = point.errandPlatformFeeMinor
  if (sh === undefined && er === undefined) return undefined
  return (sh ?? 0) + (er ?? 0)
}

interface PulseCard {
  key: string
  label: string
  value: string
  absent: boolean
  note: string
  tone: 'blue' | 'violet' | 'orange' | 'green' | 'gold'
  icon: unknown
  dod: { text: string; up: boolean } | null
  bars?: number[]
  path?: string
  query?: Record<string, string>
}

const pulseCards = computed<PulseCard[]>(() => {
  const cur = todayPoint.value
  const prev = yesterdayPoint.value
  const ops = overview.value?.ops
  const money = (minor: number | undefined, currency: string | undefined) =>
    minor === undefined ? t('admin.v2.common.notIssued') : formatMoneyMinor(minor, currency)
  const currency = cur?.currency ?? overview.value?.totals.currency
  const visitors = ops?.todayActiveUserCount
  const revenue = revenueOf(cur)
  const prevRevenue = revenueOf(prev)
  const shGmv = cur?.secondhandGmvAmountMinor
  const erGmv = cur?.errandGmvAmountMinor
  return [
    {
      key: 'visitors',
      label: t('admin.v2.overview.pulseVisitors'),
      value: visitors === undefined ? t('admin.v2.common.notIssued') : String(visitors),
      absent: visitors === undefined,
      note: t('admin.v2.overview.pulseVisitorsNote'),
      tone: 'blue',
      icon: User,
      dod: null,
      path: '/v2/users',
    },
    {
      key: 'posts',
      label: t('admin.v2.overview.pulsePosts'),
      value: cur?.newContentCount === undefined ? t('admin.v2.common.notIssued') : String(cur.newContentCount),
      absent: cur?.newContentCount === undefined,
      note: t('admin.v2.overview.pulsePostsNote'),
      tone: 'violet',
      icon: EditPen,
      dod: dod(cur?.newContentCount, prev?.newContentCount),
      bars: barsOf(trendPoints.value.map(p => p.newContentCount)),
      path: '/v2/contents',
    },
    {
      key: 'comments',
      label: t('admin.v2.overview.pulseComments'),
      value: cur?.newCommentCount === undefined ? t('admin.v2.common.notIssued') : String(cur.newCommentCount),
      absent: cur?.newCommentCount === undefined,
      note: t('admin.v2.overview.pulseCommentsNote'),
      tone: 'orange',
      icon: ChatDotRound,
      dod: dod(cur?.newCommentCount, prev?.newCommentCount),
      bars: barsOf(trendPoints.value.map(p => p.newCommentCount)),
      // 评论有独立治理台（按内容/作者检索 + 隐藏）：下钻不能再去帖子审核页翻楼层
      path: '/v2/comments',
    },
    {
      key: 'gmv',
      label: t('admin.v2.overview.pulseGmv'),
      value: money(cur?.gmvAmountMinor, currency),
      absent: cur?.gmvAmountMinor === undefined,
      note: t('admin.v2.overview.pulseSplit', {
        a: money(shGmv, currency),
        b: money(erGmv, currency),
      }),
      tone: 'green',
      icon: Coin,
      dod: dod(cur?.gmvAmountMinor, prev?.gmvAmountMinor),
      bars: barsOf(trendPoints.value.map(p => p.gmvAmountMinor)),
    },
    {
      key: 'revenue',
      label: t('admin.v2.overview.pulseRevenue'),
      value: money(revenue, currency),
      absent: revenue === undefined,
      note: t('admin.v2.overview.pulseCommissionNote'),
      tone: 'gold',
      icon: Wallet,
      dod: dod(revenue, prevRevenue),
      bars: barsOf(trendPoints.value.map(p => revenueOf(p))),
    },
  ]
})

/** 待我处理里两枚"存量"补充格：跑腿待接单、异常订单救援。 */
const opsTodoCards = computed(() => {
  const ops = overview.value?.ops
  const stock = overview.value?.queues
  return [
    {
      key: 'pendingAccept',
      label: t('admin.v2.overview.bizPendingAccept'),
      count: ops?.pendingErrandAcceptCount ?? 0,
      absent: ops?.pendingErrandAcceptCount === undefined,
      danger: (ops?.pendingErrandAcceptCount ?? 0) > 0,
      path: '/v2/errand',
      footnote: t('admin.v2.overview.opsTodoGoto'),
    },
    {
      key: 'rescue',
      label: t('admin.v2.overview.alertAbnormalOrders'),
      count: stock?.openRescueTaskCount ?? 0,
      absent: stock?.openRescueTaskCount === undefined,
      danger: (stock?.openRescueTaskCount ?? 0) > 0,
      path: '/v2/errand',
      footnote: t('admin.v2.overview.opsTodoRescue'),
    },
  ]
})

// ── 二手 / 跑腿 业务盘 ────────────────────────────────────────

const bizSecondhand = computed(() => {
  const ops = overview.value?.ops
  const funnel = overview.value?.funnel
  const cur = todayPoint.value
  const currency = cur?.currency ?? overview.value?.totals.currency
  const absent = t('admin.v2.common.notIssued')
  const money = (minor: number | undefined) =>
    minor === undefined ? absent : formatMoneyMinor(minor, currency)
  return {
    onSaleText: ops?.onSaleListingCount === undefined ? '—' : String(ops.onSaleListingCount),
    onSaleAbsent: ops?.onSaleListingCount === undefined,
    avgPriceText: ops?.avgOnSalePriceMinor === null || ops?.avgOnSalePriceMinor === undefined
      ? '—' : formatMoneyMinor(ops.avgOnSalePriceMinor, ops.currency),
    todayCreatedText: funnel?.listingCreatedCount === undefined ? absent : String(funnel.listingCreatedCount),
    todayOrdersText: cur?.secondhandOrderCount === undefined ? absent : String(cur.secondhandOrderCount),
    giftOrdersText: cur?.secondhandGiftOrderCount === undefined
      ? absent : String(cur.secondhandGiftOrderCount),
    giftCompletedText: cur?.secondhandGiftOrderCompletedCount === undefined
      ? absent : String(cur.secondhandGiftOrderCompletedCount),
    gmvText: money(cur?.secondhandGmvAmountMinor),
    revenueText: money(cur?.secondhandPlatformRevenueMinor),
    bars: barsOf(trendPoints.value.map(p => p.secondhandOrderCount)),
  }
})

const bizErrand = computed(() => {
  const ops = overview.value?.ops
  const cur = todayPoint.value
  const totals = overview.value?.totals
  const currency = cur?.currency ?? totals?.currency
  const absent = t('admin.v2.common.notIssued')
  const money = (minor: number | undefined) =>
    minor === undefined ? absent : formatMoneyMinor(minor, currency)
  return {
    pendingAccept: ops?.pendingErrandAcceptCount ?? 0,
    pendingAcceptText: ops?.pendingErrandAcceptCount === undefined ? '—' : String(ops.pendingErrandAcceptCount),
    completedText: cur?.errandOrderCompletedCount === undefined ? absent : String(cur.errandOrderCompletedCount),
    todayOrdersText: cur?.errandOrderCount === undefined ? absent : String(cur.errandOrderCount),
    gmvText: money(cur?.errandGmvAmountMinor),
    feeText: money(cur?.errandPlatformFeeMinor),
    onlineRidersText: totals?.onlineRiderCount === undefined ? absent : String(totals.onlineRiderCount),
    bars: barsOf(trendPoints.value.map(p => p.errandOrderCount)),
  }
})

// ── 系统健康：服务器 / 数据库 / 图片存储 ─────────────────────────

function fmtBytes(value: number | null | undefined): string {
  if (value === null || value === undefined) return '—'
  const units = ['B', 'KB', 'MB', 'GB', 'TB', 'PB']
  let amount = Math.max(0, value)
  let index = 0
  while (amount >= 1024 && index < units.length - 1) {
    amount /= 1024
    index += 1
  }
  const text = amount >= 100 || index === 0 ? String(Math.round(amount)) : amount.toFixed(1)
  return `${text} ${units[index]}`
}

function fmtDuration(seconds: number | null | undefined): string {
  if (seconds === null || seconds === undefined) return '—'
  const days = Math.floor(seconds / 86400)
  const hours = Math.floor((seconds % 86400) / 3600)
  const minutes = Math.floor((seconds % 3600) / 60)
  if (days > 0) return `${days}d ${hours}h`
  if (hours > 0) return `${hours}h ${minutes}m`
  return `${minutes}m`
}

/**
 * 容量分母按存储厂商口径（十进制 1000）显示：MinIO 报 1,026,108,821,504 就是"1 TB 盘"，
 * 换成二进制会印成"956 GB"，看起来像少买了 68G。已用量仍走二进制（JVM/文件字节的习惯口径）。
 */
function fmtCapacityBytes(value: number | null | undefined): string {
  if (value === null || value === undefined) return '—'
  const units = ['B', 'KB', 'MB', 'GB', 'TB', 'PB']
  let amount = Math.max(0, value)
  let index = 0
  while (amount >= 1000 && index < units.length - 1) {
    amount /= 1000
    index += 1
  }
  const text = index === 0 ? String(Math.round(amount)) : amount >= 100 ? String(Math.round(amount)) : amount.toFixed(1)
  return `${text} ${units[index]}`
}

/**
 * 写满天数的口语文案：容量自动探测后分母变成整块盘（TB 级），按天直出会出现"约 10680 天"这种没人能读的数，
 * 所以按量级换算成天/月/年。小数值向下取整——宁可早一天预警，不晚报。
 */
function fmtDaysToFull(days: number | null | undefined): string | undefined {
  if (days === null || days === undefined) return undefined
  if (days < 1) return t('admin.v2.overview.healthDaysToFull', { n: 1 })
  if (days < 90) return t('admin.v2.overview.healthDaysToFull', { n: Math.floor(days) })
  if (days < 730) return t('admin.v2.overview.healthMonthsToFull', { n: Math.floor(days / 30) })
  if (days < 36_500) return t('admin.v2.overview.healthYearsToFull', { n: Math.floor(days / 365) })
  // 容量改用整盘自动探测后，常见结果是几万年：与其印个大数，不如直接说"不着急"
  return t('admin.v2.overview.healthBeyondHorizon')
}

const healthTiles = computed(() => {
  const data = health.value
  const unknown = t('admin.v2.overview.healthUnknown')
  const unavailable = t('admin.v2.overview.healthUnavailableText')
  const server = data?.server
  const database = data?.database
  const storage = data?.storage
  const cluster = data?.cluster

  const heapPercent = server && server.heapMaxBytes > 0
    ? Math.round((server.heapUsedBytes / server.heapMaxBytes) * 1000) / 10
    : null
  const serverStatus = heapPercent === null ? 'unknown' : heapPercent >= 92 ? 'bad' : heapPercent >= 80 ? 'warn' : 'ok'

  const poolTotal = database?.totalConnections ?? null
  const poolActive = database?.activeConnections ?? null
  const poolRatio = poolTotal && poolTotal > 0 && poolActive !== null ? poolActive / poolTotal : null
  const databaseStatus = database === undefined || !database?.available
    ? 'unknown'
    : poolRatio !== null && poolRatio >= 0.9 ? 'bad'
      : (database.pendingRequests ?? 0) > 0 ? 'warn' : 'ok'

  const usedPercent = storage?.usedPercent ?? null
  const storageStatus = storage === undefined || !storage?.available
    ? 'unknown'
    : usedPercent === null ? 'ok' : usedPercent >= 90 ? 'bad' : usedPercent >= 75 ? 'warn' : 'ok'

  // 容量分母可能来自人工配置（云 OSS 套餐）或 MinIO 卷自动探测，两者量级差很远，必须写在数字旁边
  const capacityBytes = storage?.capacityBytes ?? 0
  const capacityValue = capacityBytes > 0
    ? `${fmtCapacityBytes(capacityBytes)}${
      storage?.capacitySource === 'MINIO'
        ? ` · ${t('admin.v2.overview.healthCapacityProbed')}`
        : storage?.capacitySource === 'CONFIG'
          ? ` · ${t('admin.v2.overview.healthCapacityConfigured')}` : ''}`
    : t('admin.v2.overview.healthCapacityUnset')

  // 探针缺失（up < total）是硬故障；CPU/内存过线只是预警——两者都不该被"有读数"掩盖
  const targetsMissing = cluster?.available === true && cluster.targetsTotal !== null
    && cluster.targetsTotal !== undefined && cluster.targetsUp !== null
    && cluster.targetsUp !== undefined && cluster.targetsUp < cluster.targetsTotal
  const clusterStatus = cluster === undefined || !cluster?.available
    ? 'unknown'
    : targetsMissing
      ? 'bad'
      : (cluster.cpuPercent ?? 0) >= 85 || (cluster.memoryPercent ?? 0) >= 90 ? 'warn' : 'ok'

  const statusText = (status: string) => ({
    ok: t('admin.v2.overview.healthAvailable'),
    warn: t('admin.v2.overview.healthWarn'),
    bad: t('admin.v2.overview.healthBad'),
    unknown,
  })[status] ?? unknown

  return [
    {
      key: 'server',
      title: t('admin.v2.overview.healthServer'),
      icon: Monitor,
      status: serverStatus,
      statusText: statusText(serverStatus),
      mainValue: heapPercent === null ? '—' : `${heapPercent}%`,
      mainUnit: t('admin.v2.overview.healthHeap'),
      rows: server
        ? [
            { label: t('admin.v2.overview.healthLoad'), value: server.loadAverage1m === null || server.loadAverage1m === undefined ? '—' : server.loadAverage1m.toFixed(2) },
            { label: t('admin.v2.overview.healthProcessCpu'), value: server.processCpuPercent === null || server.processCpuPercent === undefined ? '—' : `${server.processCpuPercent}%` },
            { label: t('admin.v2.overview.healthThreads'), value: String(server.threadCount) },
            { label: t('admin.v2.overview.healthUptime'), value: fmtDuration(server.uptimeSeconds) },
            { label: t('admin.v2.overview.healthCores'), value: String(server.cpuCores) },
          ]
        : [{ label: t('admin.v2.overview.healthLoad'), value: '—' }],
      progress: null,
      footnote: server ? `${fmtBytes(server.heapUsedBytes)} / ${fmtBytes(server.heapMaxBytes)}` : unavailable,
    },
    {
      key: 'database',
      title: t('admin.v2.overview.healthDatabase'),
      icon: Connection,
      status: databaseStatus,
      statusText: statusText(databaseStatus),
      mainValue: database?.activeConnections === null || database?.activeConnections === undefined ? '—' : String(database.activeConnections),
      mainUnit: t('admin.v2.overview.healthPool'),
      rows: database
        ? [
            { label: t('admin.v2.overview.healthPoolIdle'), value: database.idleConnections === null || database.idleConnections === undefined ? '—' : String(database.idleConnections) },
            { label: t('admin.v2.overview.healthPoolTotal'), value: database.totalConnections === null || database.totalConnections === undefined ? '—' : String(database.totalConnections) },
            { label: t('admin.v2.overview.healthPoolPending'), value: database.pendingRequests === null || database.pendingRequests === undefined ? '—' : String(database.pendingRequests) },
            { label: t('admin.v2.overview.healthDbSize'), value: fmtBytes(database.sizeBytes) },
          ]
        : [{ label: t('admin.v2.overview.healthDbSize'), value: '—' }],
      progress: null,
      footnote: database?.available ? undefined : unavailable,
    },
    {
      key: 'storage',
      title: t('admin.v2.overview.healthStorage'),
      icon: Files,
      status: storageStatus,
      statusText: statusText(storageStatus),
      mainValue: fmtBytes(storage?.usedBytes),
      mainUnit: t('admin.v2.overview.healthUsed'),
      rows: storage
        ? [
            { label: t('admin.v2.overview.healthImages'), value: String(storage.imageCount) },
            { label: t('admin.v2.overview.healthObjects'), value: String(storage.objectCount) },
            { label: t('admin.v2.overview.healthGrowth'), value: fmtBytes(storage.avgDailyGrowthBytes) },
            { label: t('admin.v2.overview.healthCapacity'), value: capacityValue },
          ]
        : [{ label: t('admin.v2.overview.healthCapacity'), value: '—' }],
      progress: usedPercent,
      footnote: (() => {
        const days = fmtDaysToFull(storage?.projectedDaysToFull)
        if (days) return days
        if (capacityBytes <= 0) return t('admin.v2.overview.healthCapacityUnset')
        if (storage?.usedPercent !== null && storage?.usedPercent !== undefined) {
          return t('admin.v2.overview.healthNoGrowth')
        }
        return undefined
      })(),
    },
    {
      key: 'cluster',
      title: t('admin.v2.overview.healthCluster'),
      icon: Odometer,
      // 集群格的可信度只看两件事：探针是否都在，节点 CPU/内存是否过阈值
      status: clusterStatus,
      statusText: statusText(clusterStatus),
      mainValue: cluster?.available === true
        ? (cluster.targetsUp === null || cluster.targetsUp === undefined ? '—' : String(cluster.targetsUp))
        : '—',
      mainUnit: t('admin.v2.overview.healthTargets'),
      rows: cluster?.available === true
        ? [
            { label: t('admin.v2.overview.healthTargetsTotal'), value: cluster.targetsTotal === null || cluster.targetsTotal === undefined ? '—' : String(cluster.targetsTotal) },
            { label: t('admin.v2.overview.healthClusterCpu'), value: cluster.cpuPercent === null || cluster.cpuPercent === undefined ? '—' : `${cluster.cpuPercent}%` },
            { label: t('admin.v2.overview.healthClusterMemory'), value: cluster.memoryPercent === null || cluster.memoryPercent === undefined ? '—' : `${cluster.memoryPercent}%` },
          ]
        : [{ label: t('admin.v2.overview.healthPrometheus'), value: cluster?.detail ?? unavailable }],
      progress: null,
      footnote: cluster?.available ? t('admin.v2.overview.healthClusterSource') : unavailable,
    },
  ]
})

async function reloadHealth(): Promise<void> {
  healthPhase.value = 'loading'
  healthErrorText.value = ''
  try {
    health.value = await adminSystemHealth()
    healthPhase.value = 'success'
  } catch (cause) {
    health.value = null
    healthErrorText.value = describeLoadFailure(cause)
    healthPhase.value = 'error'
  }
}

// ── 图表几何：三张图共用一套刻度，柱=第一序列，线=第二序列（同轴同刻度，避免双轴误读） ──

interface ChartGeometry {
  bars: Array<{ x: number, y: number, w: number, h: number }>
  line: string | null
  dots: Array<{ x: number, y: number }>
  labels: Array<{ x: number, text: string }>
  guides: Array<{ x1: number, y1: number, x2: number, y2: number }>
}

function chartGeometry(barValues: number[], lineValues?: number[]): ChartGeometry {
  const count = barValues.length
  const innerW = CHART_W - CHART_PAD_L * 2
  const innerH = CHART_H - CHART_PAD_T - CHART_PAD_B
  const all = lineValues ? [...barValues, ...lineValues] : barValues
  const max = Math.max(1, ...all)
  const slot = count > 0 ? innerW / count : innerW
  const barW = Math.max(4, slot * 0.48)
  const bars = barValues.map((value, index) => {
    const h = (value / max) * innerH
    return {
      x: Number((CHART_PAD_L + index * slot + (slot - barW) / 2).toFixed(1)),
      y: Number((CHART_PAD_T + innerH - h).toFixed(1)),
      w: Number(barW.toFixed(1)),
      h: Number(Math.max(0, h).toFixed(1)),
    }
  })
  const dots = (lineValues ?? []).map((value, index) => ({
    x: Number((CHART_PAD_L + index * slot + slot / 2).toFixed(1)),
    y: Number((CHART_PAD_T + innerH - (value / max) * innerH).toFixed(1)),
  }))
  return {
    bars,
    line: dots.length > 1 ? dots.map(d => `${d.x},${d.y}`).join(' ') : null,
    dots,
    labels: trendPoints.value.map((point, index) => ({
      x: Number((CHART_PAD_L + index * slot + slot / 2).toFixed(1)),
      text: point.date.slice(5),
    })),
    guides: [0, 0.5, 1].map(ratio => ({
      x1: CHART_PAD_L,
      y1: Number((CHART_PAD_T + innerH * ratio).toFixed(1)),
      x2: CHART_W - CHART_PAD_L,
      y2: Number((CHART_PAD_T + innerH * ratio).toFixed(1)),
    })),
  }
}

const charts = computed(() => {
  const points = trendPoints.value
  return [
    {
      key: 'orders',
      title: t('admin.v2.overview.chartOrders'),
      legendBar: t('admin.v2.overview.chartBarOrders'),
      legendLine: '',
      geo: chartGeometry(points.map(p => p.orderCount)),
    },
    {
      key: 'content',
      title: t('admin.v2.overview.chartContent'),
      legendBar: t('admin.v2.overview.chartBarPosts'),
      legendLine: t('admin.v2.overview.chartLineComments'),
      geo: chartGeometry(points.map(p => p.newContentCount ?? 0), points.map(p => p.newCommentCount ?? 0)),
    },
    {
      key: 'gmv',
      title: t('admin.v2.overview.chartGmv'),
      legendBar: t('admin.v2.overview.chartBarGmv'),
      legendLine: '',
      geo: chartGeometry(points.map(p => p.gmvAmountMinor ?? 0)),
    },
  ]
})

// ── SVG 趋势几何（viewBox 320x180，纯计算，无 echarts 生命周期） ──

const CHART_W = 320
const CHART_H = 180
const CHART_PAD_L = 16
const CHART_PAD_B = 24
const CHART_PAD_T = 12

const orderLine = computed(() => {
  const pts = trendPoints.value
  if (pts.length === 0) return null
  const max = Math.max(1, ...pts.map(p => p.orderCount))
  const innerW = CHART_W - CHART_PAD_L * 2
  const innerH = CHART_H - CHART_PAD_T - CHART_PAD_B
  const stepX = pts.length > 1 ? innerW / (pts.length - 1) : 0
  const points = pts.map((p, i) => {
    const x = CHART_PAD_L + i * stepX
    const y = CHART_PAD_T + innerH - (p.orderCount / max) * innerH
    return [Number(x.toFixed(1)), Number(y.toFixed(1))] as const
  })
  return {
    polyline: points.map(pt => `${pt[0]},${pt[1]}`).join(' '),
    points,
    stepX,
    labels: pts.map(p => p.date.slice(5)),
  }
})

const userBars = computed(() => {
  const pts = trendPoints.value
  if (pts.length === 0) return null
  const max = Math.max(1, ...pts.map(p => p.newSessionCount))
  const innerW = CHART_W - CHART_PAD_L * 2
  const innerH = CHART_H - CHART_PAD_T - CHART_PAD_B
  const slot = innerW / pts.length
  const barW = Math.max(4, slot * 0.6)
  const bars = pts.map((p) => {
    const h = (p.newSessionCount / max) * innerH
    const x = CHART_PAD_L + pts.indexOf(p) * slot + (slot - barW) / 2
    const y = CHART_PAD_T + innerH - h
    return { x: Number(x.toFixed(1)), y: Number(y.toFixed(1)), w: Number(barW.toFixed(1)), h: Number(Math.max(0, h).toFixed(1)), label: p.date.slice(5) }
  })
  return { bars }
})

// ── 待办队列：六路并行，彼此隔离 ───────────────────────────────
const VERIFICATION_TYPE_TEXT: Record<string, string> = {
  STUDENT_CARD: t('admin.v2.overview.verificationStudentCard'),
  ENROLLMENT_PROOF: t('admin.v2.overview.verificationEnrollmentProof'),
  OFFLINE_COUNTER: t('admin.v2.overview.verificationOfflineCounter'),
  EDU_EMAIL: t('admin.v2.overview.verificationEduEmail'),
  ACADEMIC_NETWORK: t('admin.v2.overview.verificationAcademicNetwork'),
}

const REPORT_REASON_TEXT: Record<string, string> = {
  SPAM: t('admin.v2.overview.reportReasonSpam'),
  HARASSMENT: t('admin.v2.overview.reportReasonHarassment'),
  FRAUD: t('admin.v2.overview.reportReasonFraud'),
  PRIVACY_LEAK: t('admin.v2.overview.reportReasonPrivacyLeak'),
  ILLEGAL: t('admin.v2.overview.reportReasonIllegal'),
  OTHER: t('admin.v2.overview.reportReasonOther'),
}

function makeQueue(key: string, title: string, path: string, itemQueryKey?: string): QueueView {
  // 必须是 reactive 代理：fillQueue 通过这些模块级 const 写入，普通对象会绕过 ref 内层
  // 代理，phase/items 不触发重渲染——队列卡停在"加载中…"，直到页面别处恰好引起一次渲染。
  return reactive({ key, title, path, itemQueryKey, phase: 'loading', items: [], note: '', errorText: '' })
}

const queueContents = makeQueue('contents', t('admin.v2.overview.queueContents'), '/v2/contents', 'contentId')
const queueReports = makeQueue('reports', t('admin.v2.overview.queueReports'), '/v2/reports')
const queueVerifications = makeQueue('verifications', t('admin.v2.overview.queueVerifications'), '/v2/verifications')
const queueSecondhand = makeQueue('secondhand', t('admin.v2.overview.queueSecondhand'), '/v2/secondhand-review')
const queueFeedback = makeQueue('feedback', t('admin.v2.overview.queueFeedback'), '/v2/feedback')
const queueRescue = makeQueue('rescue', t('admin.v2.overview.queueRescue'), '/v2/errand')

/** 仲裁队列的取样计数：count 是"取到的条数"，capped=true 表示还有更多（显示 N+）。 */
const disputes = reactive({ count: 0, capped: false, phase: 'loading' as Phase, errorText: '' })

const queues = ref<QueueView[]>([
  queueContents, queueReports, queueVerifications, queueSecondhand, queueFeedback, queueRescue,
])

function fillQueue<T>(
  queue: QueueView,
  settled: PromiseSettledResult<{ items: T[] }>,
  toView: (row: T) => QueueItemView,
  note = '',
  keep?: (row: T) => boolean,
): void {
  queue.note = note
  if (settled.status === 'rejected') {
    queue.phase = 'error'
    queue.items = []
    queue.errorText = describeLoadFailure(settled.reason)
    return
  }
  queue.phase = 'success'
  queue.errorText = ''
  queue.items = settled.value.items
    .filter(row => keep?.(row) ?? true)
    .slice(0, QUEUE_LIMIT)
    .map(toView)
}

/**
 * 队列刷新单飞 + 尾随合并：
 *  - 同一时刻只允许一轮 6 个列表请求在飞（SSE 事件/手动刷新/首屏可能同时到达）；
 *  - 在飞期间又有刷新请求 ⇒ 记一次尾随，待当前轮结束后**再补一轮**，不会漏掉最新事件；
 *  - 没有代次覆盖问题：旧轮结果在新一轮开始前已经写回，且新一轮读到的是最新数据。
 */
let queuesInFlight: Promise<void> | null = null
let queuesRerunRequested = false

function reloadQueues(): Promise<void> {
  if (queuesInFlight) {
    queuesRerunRequested = true
    return queuesInFlight
  }
  queuesInFlight = (async () => {
    try {
      do {
        queuesRerunRequested = false
        await fetchQueuesOnce()
      } while (queuesRerunRequested)
    } finally {
      queuesInFlight = null
    }
  })()
  return queuesInFlight
}

async function fetchQueuesOnce(): Promise<void> {
  for (const queue of queues.value) {
    queue.phase = 'loading'
    queue.errorText = ''
  }
  disputes.phase = 'loading'
  disputes.errorText = ''
  const [contents, reports, verifications, secondhand, feedback, rescue, arbitration] = await Promise.allSettled([
    listAdminContents({ reviewOnly: true, limit: QUEUE_LIMIT }),
    listAdminReports({ limit: REPORT_SAMPLE_LIMIT }),
    listAdminVerifications({ status: 'PENDING', limit: QUEUE_LIMIT }),
    listSecondhandReviewQueue({ state: 'REVIEWING', limit: QUEUE_LIMIT }),
    listFeedback({ state: 'OPEN', limit: QUEUE_LIMIT }),
    listErrandRescueQueue({ limit: QUEUE_LIMIT }),
    listSecondhandDisputes({ state: 'FILED', limit: DISPUTE_SAMPLE_LIMIT }),
  ])

  fillQueue(queueContents, contents, (row: AdminContentRecord) => ({
    id: row.contentId,
    primary: row.title || contentStateText(row.state),
    secondary: row.author?.handle,
    time: formatRfc3339(row.submittedAt),
    tagText: contentStateText(row.state),
  }))

  // 举报列表契约没有状态筛选参数：PENDING 从最新 20 条里本地筛，说明必须跟着展示
  const reportNote = t('admin.v2.overview.reportsLocalNote', { n: REPORT_SAMPLE_LIMIT })
  fillQueue(queueReports, reports, (row: AdminReportRow) => ({
    id: row.id,
    primary: `${REPORT_REASON_TEXT[row.reason] ?? row.reason} · ${row.targetType === 'COMMENT' ? t('admin.v2.overview.targetComment') : t('admin.v2.overview.targetContent')}`,
    time: formatRfc3339(row.createdAt),
    tagText: row.status,
  }), reportNote, (row) => row.status === 'PENDING')

  fillQueue(queueVerifications, verifications, (row: StudentVerification) => ({
    id: row.id,
    primary: VERIFICATION_TYPE_TEXT[row.verificationType ?? ''] ?? row.verificationType ?? row.id,
    secondary: row.studentNumberMasked,
    time: formatRfc3339(row.submittedAt),
    tagText: row.status,
  }))

  fillQueue(queueSecondhand, secondhand, (row: SecondhandListing) => ({
    id: row.id,
    primary: row.title,
    secondary: row.seller?.handle,
    time: formatRfc3339(row.createdAt),
    tagText: formatMoneyMinor(row.priceAmountMinor, row.currency),
    tagType: 'warning',
  }))

  fillQueue(queueFeedback, feedback, (row: FeedbackRow) => ({
    id: row.id,
    primary: row.content ? row.content.slice(0, 60) : feedbackCategoryText(row.category),
    // 无正文时主行已回退为分类文案，副行不再重复
    secondary: row.content ? feedbackCategoryText(row.category) : undefined,
    time: formatRfc3339(row.createdAt),
    tagText: row.state,
    tagType: 'warning',
  }))

  fillQueue(queueRescue, rescue, (row: AdminErrandOrderRow) => ({
    id: row.id,
    primary: row.orderNo,
    secondary: blockReasonText(row.blockReason),
    time: formatRfc3339(row.createdAt),
    tagText: riskLevelText(row.riskLevel),
    tagType: 'danger',
  }))

  if (arbitration.status === 'rejected') {
    disputes.phase = 'error'
    disputes.count = 0
    disputes.capped = false
    disputes.errorText = describeLoadFailure(arbitration.reason)
  } else {
    disputes.phase = 'success'
    disputes.errorText = ''
    disputes.count = arbitration.value.items.length
    disputes.capped = arbitration.value.hasMore
  }
}

async function reloadAll(): Promise<void> {
  await Promise.all([reloadStats(), reloadQueues(), reloadHealth()])
}

// 换窗口只重打指标；队列存量/条目与窗口无关，不跟着抖动
watch(preset, (value) => {
  if (!value) return // 置空只发生在自定义接管时，由 customRange 侧负责
  customRange.value = null
  syncFallbackRangeDays()
  void reloadStats()
})

watch(customRange, (value) => {
  if (value) {
    preset.value = '' // 自定义生效时预设取消选中
    syncFallbackRangeDays()
    void reloadStats()
    return
  }
  // 自定义被清空：回到默认近7天（由 preset watcher 触发重打）
  if (preset.value === '') preset.value = 'last7'
})

// ── 功能导航 ──────────────────────────────────────────────────
interface ShortcutView {
  path: string
  icon: string
  title: string
  desc: string
}

const SHORTCUTS: readonly ShortcutView[] = [
  { path: '/v2/editor-v3', icon: 'MagicStick', title: t('admin.v2.overview.scEditor'), desc: t('admin.v2.overview.scEditorDesc') },
  { path: '/v2/pages', icon: 'Upload', title: t('admin.v2.overview.scPages'), desc: t('admin.v2.overview.scPagesDesc') },
  { path: '/v2/announcements', icon: 'Notification', title: t('admin.v2.overview.scAnnouncements'), desc: t('admin.v2.overview.scAnnouncementsDesc') },
  { path: '/v2/activities', icon: 'Calendar', title: t('admin.v2.overview.scActivities'), desc: t('admin.v2.overview.scActivitiesDesc') },
  { path: '/v2/courses', icon: 'Reading', title: t('admin.v2.overview.scCourses'), desc: t('admin.v2.overview.scCoursesDesc') },
  { path: '/v2/orders', icon: 'ShoppingCart', title: t('admin.v2.overview.scOrders'), desc: t('admin.v2.overview.scOrdersDesc') },
  { path: '/v2/users', icon: 'UserFilled', title: t('admin.v2.overview.scUsers'), desc: t('admin.v2.overview.scUsersDesc') },
  { path: '/v2/access-policy', icon: 'OfficeBuilding', title: t('admin.v2.overview.scAccess'), desc: t('admin.v2.overview.scAccessDesc') },
  { path: '/v2/dashboard', icon: 'DataAnalysis', title: t('admin.v2.overview.scDashboard'), desc: t('admin.v2.overview.scDashboardDesc') },
  { path: '/v2/operational-reports', icon: 'TrendCharts', title: t('admin.v2.operationalReports.title'), desc: t('admin.v2.operationalReports.subtitle') },
  { path: '/v2/settings/payment', icon: 'Wallet', title: t('admin.v2.overview.scPayment'), desc: t('admin.v2.overview.scPaymentDesc') },
]

const SHORTCUT_ICONS: Record<string, unknown> = {
  MagicStick, Upload, Notification, Calendar, Reading, ShoppingCart,
  UserFilled, OfficeBuilding, DataAnalysis, Wallet, TrendCharts,
}

function iconOf(name: string): unknown {
  return SHORTCUT_ICONS[name] ?? Odometer
}

/** 推送连接状态（connecting/open/reconnecting/auth-failed/stopped）：出问题时界面可见，不再静默死亡。 */
const reviewPushStatus = ref<'connecting' | 'open' | 'reconnecting' | 'auth-failed' | 'stopped'>('stopped')

defineExpose({
  statsPhase, statsErrorText, overview, rangeDays,
  preset, customRange, statsWindow, windowLabel, queueCountCards, seriesRows,
  queues, reloadStats, reloadQueues, reloadAll, reviewPushStatus,
  todayCards, alertRows, trendPoints, todayDate, orderLine, userBars,
  kpiCards, metricDictionary, metricDictVisible,
  QUEUE_LIMIT, REPORT_SAMPLE_LIMIT, SHORTCUTS,
  pulseCards, opsTodoCards, bizSecondhand, bizErrand, charts,
  health, healthPhase, healthErrorText, healthTiles, reloadHealth,
  riskCards, disputes, DISPUTE_SAMPLE_LIMIT, todoClear, trendHasFacts,
})

// 人工审核推送（V82）：SSE 长连，收到事件弹提醒并刷新待办队列；组件卸载即断开。
const QUEUE_REFRESH_DEBOUNCE_MS = 400
let reviewPush: { stop: () => void } | null = null
let queueRefreshTimer: ReturnType<typeof setTimeout> | null = null

/** 审核事件合并：高峰期一串事件只触发一轮队列刷新（6 个请求），而不是每条事件一轮。 */
function scheduleQueueRefresh(): void {
  if (queueRefreshTimer !== null) clearTimeout(queueRefreshTimer)
  queueRefreshTimer = setTimeout(() => {
    queueRefreshTimer = null
    void reloadQueues()
  }, QUEUE_REFRESH_DEBOUNCE_MS)
}

function stopQueueRefreshTimer(): void {
  if (queueRefreshTimer !== null) {
    clearTimeout(queueRefreshTimer)
    queueRefreshTimer = null
  }
}

onMounted(async () => {
  void reloadAll()
  // 头像栏身份展示：失败不拦路（同 Layout 顶栏口径）
  try {
    const user = await me({ skipCache: true })
    adminName.value = user.nickname
  } catch {
    adminName.value = ''
  }
  reviewPush = subscribeReviewNotifications(currentV2BaseUrl(), () => {
    ElNotification.info({ title: t('admin.v2.overview.reviewPushTitle'), message: t('admin.v2.overview.reviewPushBody') })
    scheduleQueueRefresh()
  }, {
    onStatusChange: (status) => { reviewPushStatus.value = status },
    // SSE 401 时不再无限空转：借一次受保护请求触发客户端单飞刷新；刷新成功才自动重连。
    onAuthError: async () => {
      try {
        await me({ skipCache: true })
        return true
      } catch {
        ElNotification.error({
          title: t('admin.v2.overview.reviewPushDisconnectedTitle'),
          message: t('admin.v2.overview.reviewPushDisconnectedBody'),
        })
        return false
      }
    },
  })
})

onBeforeUnmount(() => {
  stopQueueRefreshTimer()
  reviewPush?.stop()
  reviewPush = null
})
</script>

<style scoped>
/* ══════════════════════════════════════════════════════════════
   运营驾驶舱：视觉基准=一线品牌工作台
   原则：大留白、单一强调色、数字等宽、卡片 18px 圆角、1px 描边
   所有数字都来自 stats/overview 与 system/health 的真实下发布局
   ══════════════════════════════════════════════════════════════ */

.v2-overview {
  --ck-ink: var(--feige-text-primary, #0f172a);
  --ck-ink-2: var(--feige-text-secondary, #5b6472);
  --ck-line: var(--feige-border-color, rgba(15, 23, 42, 0.08));
  --ck-surface: var(--feige-surface-1, #ffffff);
  --ck-surface-2: var(--feige-surface-2, #f6f7f9);
  --ck-accent: var(--feige-primary, #3b6fe0);
  --ck-accent-soft: rgba(59, 111, 224, 0.1);
  --ck-orange: #f2802d;
  --ck-green: #1f8f68;
  --ck-red: #d14343;
  --ck-radius-lg: 18px;
  --ck-radius-md: 12px;
  --ck-shadow: 0 1px 2px rgba(16, 24, 40, 0.04), 0 12px 28px -18px rgba(16, 24, 40, 0.28);

  display: flex;
  flex-direction: column;
  gap: 22px;
  padding-bottom: 8px;
  color: var(--ck-ink);
}

/* ── 页头 ── */
.cockpit-hero {
  position: relative;
  display: flex;
  align-items: stretch;
  justify-content: space-between;
  gap: 24px;
  flex-wrap: wrap;
  padding: 26px 28px;
  border-radius: 24px;
  overflow: hidden;
  color: #eaf0ff;
  background:
    radial-gradient(120% 140% at 0% 0%, #1b3a8c 0%, #12275f 42%, #0c1a44 100%),
    #0c1a44;
  box-shadow: 0 18px 40px -24px rgba(9, 24, 68, 0.7);
}

.cockpit-hero__orb {
  position: absolute;
  border-radius: 50%;
  pointer-events: none;
  filter: blur(0.5px);
}
.cockpit-hero__orb--a {
  width: 260px;
  height: 260px;
  right: -70px;
  top: -120px;
  background: radial-gradient(circle, rgba(96, 149, 255, 0.34), transparent 68%);
}
.cockpit-hero__orb--b {
  width: 200px;
  height: 200px;
  right: 180px;
  bottom: -140px;
  background: radial-gradient(circle, rgba(242, 128, 45, 0.18), transparent 70%);
}
.cockpit-hero__grid {
  position: absolute;
  inset: 0;
  background-image:
    linear-gradient(rgba(255, 255, 255, 0.035) 1px, transparent 1px),
    linear-gradient(90deg, rgba(255, 255, 255, 0.035) 1px, transparent 1px);
  background-size: 34px 34px;
  mask-image: linear-gradient(to bottom, rgba(0, 0, 0, 0.9), transparent 75%);
  pointer-events: none;
}

.cockpit-hero__main {
  position: relative;
  z-index: 1;
  min-width: 280px;
  flex: 1 1 380px;
}

.cockpit-hero__eyebrow {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  font-size: 11px;
  font-weight: 600;
  letter-spacing: 0.16em;
  text-transform: uppercase;
  color: rgba(234, 240, 255, 0.62);
}
.cockpit-hero__eyebrow::before {
  content: '';
  width: 18px;
  height: 2px;
  border-radius: 2px;
  background: linear-gradient(90deg, #7aa7ff, rgba(122, 167, 255, 0));
}

.cockpit-hero__title {
  margin: 10px 0 0;
  font-size: 30px;
  line-height: 1.15;
  font-weight: 700;
  letter-spacing: -0.6px;
  color: #ffffff;
}

.cockpit-hero__welcome {
  margin: 8px 0 0;
  font-size: 13px;
  line-height: 1.6;
  color: rgba(234, 240, 255, 0.72);
}

.cockpit-hero__chips {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 16px;
}

.cockpit-chip {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 5px 11px;
  border-radius: 999px;
  font-size: 12px;
  color: rgba(234, 240, 255, 0.9);
  background: rgba(255, 255, 255, 0.08);
  border: 1px solid rgba(255, 255, 255, 0.1);
  backdrop-filter: blur(6px);
}
.cockpit-chip--muted {
  color: rgba(234, 240, 255, 0.58);
  background: transparent;
}
.cockpit-chip__dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #6b7280;
}
.cockpit-chip--push.is-open .cockpit-chip__dot { background: #38d99e; box-shadow: 0 0 0 3px rgba(56, 217, 158, 0.18); }
.cockpit-chip--push.is-connecting .cockpit-chip__dot,
.cockpit-chip--push.is-reconnecting .cockpit-chip__dot { background: #f6c343; }
.cockpit-chip--push.is-auth-failed .cockpit-chip__dot,
.cockpit-chip--push.is-stopped .cockpit-chip__dot { background: #d14343; }

.cockpit-hero__controls {
  position: relative;
  z-index: 1;
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  justify-content: flex-start;
  gap: 10px;
  flex: 0 1 auto;
}

.cockpit-seg {
  display: inline-flex;
  padding: 4px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.08);
  border: 1px solid rgba(255, 255, 255, 0.1);
}
.cockpit-seg__btn {
  border: 0;
  background: transparent;
  color: rgba(234, 240, 255, 0.7);
  font: inherit;
  font-size: 12px;
  padding: 6px 14px;
  border-radius: 999px;
  cursor: pointer;
  transition: background 0.18s ease, color 0.18s ease;
}
.cockpit-seg__btn:hover { color: #fff; }
.cockpit-seg__btn.is-active {
  background: #ffffff;
  color: #16307a;
  font-weight: 600;
  box-shadow: 0 2px 8px rgba(6, 17, 48, 0.25);
}

.cockpit-hero__row {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  justify-content: flex-end;
}

.cockpit-hero__range {
  width: 250px;
}

.cockpit-hero__refresh {
  --el-button-bg-color: transparent;
  --el-button-text-color: #eaf0ff;
  --el-button-border-color: rgba(255, 255, 255, 0.22);
  --el-button-hover-bg-color: rgba(255, 255, 255, 0.12);
  --el-button-hover-text-color: #ffffff;
  --el-button-hover-border-color: rgba(255, 255, 255, 0.4);
}

.cockpit-hero__dict {
  color: rgba(234, 240, 255, 0.72);
}

/* ── 提示条 ── */
.cockpit-banner {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 10px 14px;
  border-radius: var(--ck-radius-md);
  font-size: 12px;
  color: var(--ck-ink-2);
  background: var(--ck-surface-2);
  border: 1px solid var(--ck-line);
}
.cockpit-banner--error {
  color: var(--ck-red);
  background: rgba(209, 67, 67, 0.06);
  border-color: rgba(209, 67, 67, 0.22);
}

/* ── 分区标题 ── */
.cockpit-section { display: flex; flex-direction: column; gap: 14px; }

.cockpit-section__head {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}
.cockpit-section__titles { display: flex; flex-direction: column; gap: 4px; }
.cockpit-eyebrow {
  font-size: 10.5px;
  font-weight: 600;
  letter-spacing: 0.14em;
  text-transform: uppercase;
  color: var(--ck-ink-2);
}
.cockpit-eyebrow::before {
  content: '';
  display: inline-block;
  width: 14px;
  height: 2px;
  margin-right: 7px;
  vertical-align: middle;
  border-radius: 2px;
  background: var(--ck-accent);
}
.cockpit-eyebrow--risk { color: var(--ck-red); }
.cockpit-eyebrow--risk::before { background: var(--ck-red); }
.cockpit-section__title {
  margin: 0;
  font-size: 17px;
  font-weight: 650;
  letter-spacing: -0.2px;
  color: var(--ck-ink);
}
.cockpit-section__meta { font-size: 11.5px; color: var(--ck-ink-2); }
.cockpit-section__actions { display: flex; align-items: center; gap: 10px; }

.cockpit-note {
  display: flex;
  align-items: center;
  gap: 6px;
  margin: 0;
  font-size: 11.5px;
  color: var(--ck-ink-2);
}

/* 待办清零：给一句"确实没事"的确认，避免九枚 0 被误读成"没加载出来" */
.cockpit-clear {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-top: 14px;
  padding: 14px 18px;
  border-radius: 12px;
  border: 1px solid rgba(25, 135, 84, 0.18);
  background: linear-gradient(90deg, rgba(25, 135, 84, 0.07), rgba(25, 135, 84, 0.02));
}
.cockpit-clear__icon {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 30px;
  height: 30px;
  border-radius: 50%;
  background: rgba(25, 135, 84, 0.12);
  color: #198754;
  font-size: 16px;
}
.cockpit-clear__texts { display: flex; flex-direction: column; gap: 3px; }
.cockpit-clear__texts strong { font-size: 13px; color: var(--ck-ink); }
.cockpit-clear__texts span { font-size: 11.5px; color: var(--ck-ink-2); }

.cockpit-empty {
  padding: 34px 0;
  text-align: center;
  font-size: 12.5px;
  color: var(--ck-ink-2);
  background: var(--ck-surface);
  border: 1px solid var(--ck-line);
  border-radius: var(--ck-radius-lg);
}

/* ── 今日核心大卡 ── */
.pulse-grid {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 12px;
}

.pulse-card {
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 16px 16px 14px;
  border-radius: var(--ck-radius-lg);
  background: var(--ck-surface);
  border: 1px solid var(--ck-line);
  box-shadow: var(--ck-shadow);
  text-align: left;
  font: inherit;
  color: inherit;
  cursor: pointer;
  overflow: hidden;
  transition: transform 0.18s ease, box-shadow 0.18s ease, border-color 0.18s ease;
}
.pulse-card::before {
  content: '';
  position: absolute;
  inset: 0 auto 0 0;
  width: 3px;
  background: var(--ck-accent);
  opacity: 0.9;
}
.pulse-card--violet::before { background: #7c5cf0; }
.pulse-card--orange::before { background: var(--ck-orange); }
.pulse-card--green::before { background: var(--ck-green); }
.pulse-card--gold::before { background: #c9971a; }

.pulse-card:hover {
  transform: translateY(-3px);
  border-color: rgba(59, 111, 224, 0.35);
  box-shadow: 0 2px 4px rgba(16, 24, 40, 0.05), 0 20px 34px -20px rgba(16, 24, 40, 0.38);
}
.pulse-card.is-absent { cursor: default; }
.pulse-card.is-skeleton { cursor: progress; }

.pulse-card__top { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.pulse-card__label { font-size: 12px; color: var(--ck-ink-2); }
.pulse-card__icon {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 26px;
  height: 26px;
  border-radius: 8px;
  font-size: 14px;
  color: var(--ck-accent);
  background: var(--ck-accent-soft);
}
.pulse-card--violet .pulse-card__icon { color: #7c5cf0; background: rgba(124, 92, 240, 0.1); }
.pulse-card--orange .pulse-card__icon { color: var(--ck-orange); background: rgba(242, 128, 45, 0.1); }
.pulse-card--green .pulse-card__icon { color: var(--ck-green); background: rgba(31, 143, 104, 0.1); }
.pulse-card--gold .pulse-card__icon { color: #c9971a; background: rgba(201, 151, 26, 0.12); }

.pulse-card__value {
  font-size: 30px;
  line-height: 1.08;
  font-weight: 700;
  letter-spacing: -0.8px;
  font-variant-numeric: tabular-nums;
  color: var(--ck-ink);
  word-break: break-all;
}
.pulse-card.is-absent .pulse-card__value { color: var(--ck-ink-2); font-weight: 500; font-size: 22px; }

.pulse-card__bottom { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.pulse-card__note { font-size: 11px; color: var(--ck-ink-2); }

.cockpit-delta {
  display: inline-flex;
  align-items: center;
  padding: 2px 7px;
  border-radius: 6px;
  font-size: 11px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  background: var(--ck-surface-2);
  color: var(--ck-ink-2);
}
.cockpit-delta.is-up { color: var(--ck-green); background: rgba(31, 143, 104, 0.1); }
.cockpit-delta.is-down { color: var(--ck-red); background: rgba(209, 67, 67, 0.1); }

.pulse-card__spark {
  display: flex;
  align-items: flex-end;
  gap: 3px;
  height: 30px;
  margin-top: 4px;
}
.pulse-card__spark span {
  flex: 1;
  min-width: 2px;
  border-radius: 3px 3px 0 0;
  background: linear-gradient(180deg, rgba(59, 111, 224, 0.34), rgba(59, 111, 224, 0.12));
  transition: height 0.3s ease;
}
.pulse-card--violet .pulse-card__spark span { background: linear-gradient(180deg, rgba(124, 92, 240, 0.34), rgba(124, 92, 240, 0.12)); }
.pulse-card--orange .pulse-card__spark span { background: linear-gradient(180deg, rgba(242, 128, 45, 0.34), rgba(242, 128, 45, 0.12)); }
.pulse-card--green .pulse-card__spark span { background: linear-gradient(180deg, rgba(31, 143, 104, 0.34), rgba(31, 143, 104, 0.12)); }
.pulse-card--gold .pulse-card__spark span { background: linear-gradient(180deg, rgba(201, 151, 26, 0.34), rgba(201, 151, 26, 0.12)); }

/* 骨架 */
.sk-line { display: block; height: 10px; border-radius: 6px; background: linear-gradient(90deg, #eceff4 25%, #f7f8fa 50%, #eceff4 75%); background-size: 200% 100%; animation: ck-shimmer 1.4s infinite; }
.sk-line--sm { width: 46%; }
.sk-line--lg { height: 26px; width: 72%; }
@keyframes ck-shimmer { from { background-position: 200% 0; } to { background-position: -200% 0; } }

/* ── 窗口指标条 ── */
.cockpit-strip {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 14px 18px;
  border-radius: var(--ck-radius-lg);
  background: var(--ck-surface-2);
  border: 1px solid var(--ck-line);
}
.cockpit-strip__head { display: flex; align-items: center; justify-content: space-between; }
.cockpit-strip__window { font-size: 11.5px; color: var(--ck-ink-2); }
.cockpit-strip__items {
  display: grid;
  grid-template-columns: repeat(7, minmax(0, 1fr));
  gap: 10px;
}
.cockpit-strip__item { display: flex; flex-direction: column; gap: 3px; min-width: 0; }
.cockpit-strip__label { font-size: 11.5px; color: var(--ck-ink-2); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.cockpit-strip__value { font-size: 18px; font-weight: 650; font-variant-numeric: tabular-nums; letter-spacing: -0.3px; }
.cockpit-strip__value.is-absent { font-size: 14px; font-weight: 500; color: var(--ck-ink-2); }

/* ── 待我处理 ── */
.todo-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
}

.v2-overview__queue-count {
  position: relative;
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 4px;
  padding: 14px;
  border: 1px solid var(--ck-line);
  border-radius: var(--ck-radius-md);
  background: var(--ck-surface);
  cursor: pointer;
  text-align: left;
  font: inherit;
  color: inherit;
  transition: transform 0.16s ease, border-color 0.16s ease, box-shadow 0.16s ease;
}

/* 补充格（跑腿待接单 / 异常订单）与队列格同一套骨架，只靠 --ops 换虚线边框，
   否则按钮落回 inline 默认排版，标签和数字会挤成一行。 */
.cockpit-tile {
  position: relative;
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 4px;
  padding: 14px;
  border: 1px solid var(--ck-line);
  border-radius: var(--ck-radius-md);
  background: var(--ck-surface);
  cursor: pointer;
  text-align: left;
  font: inherit;
  color: inherit;
  transition: transform 0.16s ease, border-color 0.16s ease, box-shadow 0.16s ease;
}
.v2-overview__queue-count:hover,
.cockpit-tile:hover {
  transform: translateY(-2px);
  border-color: rgba(59, 111, 224, 0.4);
  box-shadow: var(--ck-shadow);
}
.cockpit-tile__label {
  font-size: 11.5px;
  color: var(--ck-ink-2);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  max-width: 100%;
}
.cockpit-tile__value {
  font-size: 28px;
  font-weight: 700;
  line-height: 1.1;
  font-variant-numeric: tabular-nums;
  letter-spacing: -0.5px;
}
.cockpit-tile__value.is-absent { font-size: 16px; font-weight: 500; color: var(--ck-ink-2); }
.cockpit-tile__foot {
  display: flex;
  align-items: center;
  gap: 3px;
  margin-top: 2px;
  font-size: 10.5px;
  color: var(--ck-ink-2);
}

.cockpit-tile--ops { border-style: dashed; }

/* ── 风险预警 ── */
.risk-band__grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
}
.risk-card {
  position: relative;
  display: grid;
  grid-template-columns: 1fr auto;
  grid-template-areas:
    'top   cta'
    'value cta'
    'note  cta';
  align-items: start;
  gap: 4px 16px;
  padding: 16px 18px;
  border: 1px solid var(--ck-line);
  border-radius: var(--ck-radius-md);
  background: var(--ck-surface);
  cursor: pointer;
  text-align: left;
  font: inherit;
  color: inherit;
  transition: transform 0.16s ease, border-color 0.16s ease, box-shadow 0.16s ease;
}
.risk-card:hover { transform: translateY(-2px); box-shadow: var(--ck-shadow); }
.risk-card--alert {
  border-color: rgba(209, 67, 67, 0.42);
  background: linear-gradient(135deg, rgba(209, 67, 67, 0.10), rgba(209, 67, 67, 0.02)), var(--ck-surface);
}
.risk-card--alert:hover { border-color: rgba(209, 67, 67, 0.6); }
.risk-card--clear { border-color: rgba(34, 154, 106, 0.28); }
.risk-card__top {
  grid-area: top;
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.risk-card__label {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--ck-ink-1);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.risk-card__badge {
  flex-shrink: 0;
  padding: 1px 7px;
  border-radius: 999px;
  font-size: 10px;
  font-weight: 600;
  letter-spacing: 0.2px;
}
.risk-card--alert .risk-card__badge { color: #fff; background: var(--ck-red); }
.risk-card--clear .risk-card__badge { color: #1a7d55; background: rgba(34, 154, 106, 0.14); }
.risk-card__value {
  grid-area: value;
  font-size: 34px;
  font-weight: 750;
  line-height: 1.05;
  letter-spacing: -1px;
  font-variant-numeric: tabular-nums;
}
.risk-card--alert .risk-card__value { color: var(--ck-red); }
.risk-card--clear .risk-card__value { color: #1a7d55; }
.risk-card__note {
  grid-area: note;
  font-size: 11.5px;
  line-height: 1.5;
  color: var(--ck-ink-2);
}
.risk-card__cta {
  grid-area: cta;
  align-self: center;
  display: inline-flex;
  align-items: center;
  gap: 3px;
  padding: 6px 10px;
  border-radius: 999px;
  font-size: 11.5px;
  font-weight: 600;
  white-space: nowrap;
  color: var(--ck-ink-2);
  background: var(--ck-surface-2);
}
.risk-card--alert .risk-card__cta { color: var(--ck-red); background: rgba(209, 67, 67, 0.12); }
.risk-card:hover .risk-card__cta { color: var(--ck-accent); background: var(--ck-accent-soft); }
.cockpit-tile--danger .cockpit-tile__value { color: var(--ck-red); }
.cockpit-tile--danger { border-color: rgba(209, 67, 67, 0.4); }

.v2-overview__queue-count--prominent {
  background: linear-gradient(160deg, rgba(59, 111, 224, 0.09), rgba(59, 111, 224, 0.02)), var(--ck-surface);
  border-color: rgba(59, 111, 224, 0.45);
}
.v2-overview__queue-count--prominent .cockpit-tile__label,
.v2-overview__queue-count--prominent .cockpit-tile__value { color: var(--ck-accent); }

.v2-overview__queue-count--danger { border-color: rgba(209, 67, 67, 0.45); }
.v2-overview__queue-count--danger .cockpit-tile__label,
.v2-overview__queue-count--danger .cockpit-tile__value { color: var(--ck-red); }

/* ── 二手 / 跑腿 ── */
.biz-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px;
}

.biz-card {
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 16px;
  padding: 20px 22px;
  border-radius: 20px;
  background: var(--ck-surface);
  border: 1px solid var(--ck-line);
  box-shadow: var(--ck-shadow);
  overflow: hidden;
}
.biz-card::after {
  content: '';
  position: absolute;
  right: -60px;
  top: -80px;
  width: 200px;
  height: 200px;
  border-radius: 50%;
  pointer-events: none;
}
.biz-card--secondhand::after { background: radial-gradient(circle, rgba(59, 111, 224, 0.14), transparent 70%); }
.biz-card--errand::after { background: radial-gradient(circle, rgba(242, 128, 45, 0.16), transparent 70%); }

.biz-card__head {
  position: relative;
  z-index: 1;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}
.biz-card__identity { display: flex; align-items: center; gap: 12px; }
.biz-card__icon {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 40px;
  height: 40px;
  border-radius: 12px;
  font-size: 19px;
  color: var(--ck-accent);
  background: var(--ck-accent-soft);
}
.biz-card--errand .biz-card__icon { color: var(--ck-orange); background: rgba(242, 128, 45, 0.12); }
.biz-card__title { margin: 0; font-size: 15.5px; font-weight: 650; }
.biz-card__sub { font-size: 11.5px; color: var(--ck-ink-2); }

.biz-card__hero {
  position: relative;
  z-index: 1;
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 16px;
  padding: 14px 16px;
  border-radius: var(--ck-radius-md);
  background: var(--ck-surface-2);
}
.biz-hero__main { display: flex; align-items: baseline; gap: 6px; min-width: 0; }
.biz-hero__num {
  font-size: 38px;
  line-height: 1;
  font-weight: 750;
  letter-spacing: -1.2px;
  font-variant-numeric: tabular-nums;
}
.biz-hero__num.is-absent { font-size: 22px; font-weight: 500; color: var(--ck-ink-2); }
.biz-hero__num.is-alert { color: var(--ck-red); }
.biz-hero__unit { font-size: 12px; color: var(--ck-ink-2); }
.biz-hero__side { display: flex; flex-direction: column; align-items: flex-end; gap: 2px; flex-shrink: 0; }
.biz-hero__side-label { font-size: 11px; color: var(--ck-ink-2); }
.biz-hero__side-value { font-size: 19px; font-weight: 650; font-variant-numeric: tabular-nums; }

.biz-stats {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px 14px;
}
.biz-stat { display: flex; flex-direction: column; gap: 3px; min-width: 0; }
.biz-stat span { font-size: 11px; color: var(--ck-ink-2); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.biz-stat strong { font-size: 18px; font-weight: 650; font-variant-numeric: tabular-nums; letter-spacing: -0.2px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.biz-stat--accent strong { color: var(--ck-green); }

.biz-chart {
  display: flex;
  align-items: flex-end;
  gap: 4px;
  height: 46px;
}
.biz-chart span {
  flex: 1;
  border-radius: 4px 4px 0 0;
  background: linear-gradient(180deg, rgba(59, 111, 224, 0.38), rgba(59, 111, 224, 0.1));
  transition: height 0.3s ease;
}
.biz-chart--errand span { background: linear-gradient(180deg, rgba(242, 128, 45, 0.4), rgba(242, 128, 45, 0.1)); }

.biz-card__note { margin: 0; font-size: 10.5px; line-height: 1.5; color: var(--ck-ink-2); }

.cockpit-link {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  border: 0;
  background: transparent;
  padding: 4px 6px;
  border-radius: 8px;
  font: inherit;
  font-size: 12px;
  font-weight: 600;
  color: var(--ck-accent);
  cursor: pointer;
  transition: background 0.16s ease;
}
.cockpit-link:hover { background: var(--ck-accent-soft); }
.cockpit-link--sm { font-size: 11.5px; font-weight: 500; }

/* ── 系统健康 ── */
.health-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 14px;
}

.health-card {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 18px;
  border-radius: var(--ck-radius-lg);
  background: var(--ck-surface);
  border: 1px solid var(--ck-line);
  box-shadow: var(--ck-shadow);
  border-top: 3px solid var(--ck-line);
}
.health-card--ok { border-top-color: var(--ck-green); }
.health-card--warn { border-top-color: var(--ck-orange); }
.health-card--bad { border-top-color: var(--ck-red); }
.health-card--unknown { border-top-color: #b7bdc8; }

.health-card__head { display: flex; align-items: center; gap: 8px; }
.health-card__icon { font-size: 16px; color: var(--ck-ink-2); display: inline-flex; }
.health-card__title { font-size: 13px; font-weight: 650; }
.health-card__status {
  margin-left: auto;
  padding: 2px 8px;
  border-radius: 999px;
  font-size: 10.5px;
  font-weight: 600;
  background: var(--ck-surface-2);
  color: var(--ck-ink-2);
}
.health-card--ok .health-card__status { color: var(--ck-green); background: rgba(31, 143, 104, 0.1); }
.health-card--warn .health-card__status { color: var(--ck-orange); background: rgba(242, 128, 45, 0.12); }
.health-card--bad .health-card__status { color: var(--ck-red); background: rgba(209, 67, 67, 0.1); }

.health-card__main { display: flex; align-items: baseline; gap: 6px; }
.health-card__main strong { font-size: 30px; font-weight: 750; letter-spacing: -1px; font-variant-numeric: tabular-nums; line-height: 1; }
.health-card__main span { font-size: 11.5px; color: var(--ck-ink-2); }

.health-card__rows { display: flex; flex-direction: column; gap: 6px; }
.health-card__row { display: flex; align-items: center; justify-content: space-between; font-size: 11.5px; color: var(--ck-ink-2); }
.health-card__row b { font-weight: 600; color: var(--ck-ink); font-variant-numeric: tabular-nums; }

.health-card__progress {
  height: 6px;
  border-radius: 999px;
  background: var(--ck-surface-2);
  overflow: hidden;
}
.health-card__progress span { display: block; height: 100%; border-radius: 999px; background: var(--ck-accent); transition: width 0.3s ease; }
.health-card--warn .health-card__progress span { background: var(--ck-orange); }
.health-card--bad .health-card__progress span { background: var(--ck-red); }

.health-card__foot { margin: 0; font-size: 10.5px; line-height: 1.5; color: var(--ck-ink-2); }

/* ── 趋势图 ── */
.chart-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 14px;
}
/* 窗口内没有任何事实：图轴还在，但整组降透明度，别把全 0 画成一条"平趋势" */
.chart-grid--empty { opacity: 0.45; filter: grayscale(0.55); }
.chart-card {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 16px 16px 8px;
  border-radius: var(--ck-radius-lg);
  background: var(--ck-surface);
  border: 1px solid var(--ck-line);
  box-shadow: var(--ck-shadow);
}
.chart-card__head { display: flex; align-items: center; justify-content: space-between; gap: 8px; flex-wrap: wrap; }
.chart-card__title { font-size: 13px; font-weight: 650; }
.chart-card__legend { display: inline-flex; align-items: center; gap: 4px; font-size: 10.5px; color: var(--ck-ink-2); }
.chart-legend { display: inline-block; width: 10px; height: 8px; border-radius: 2px; }
.chart-legend--bar { background: rgba(59, 111, 224, 0.4); }
.chart-legend--line { background: transparent; border-top: 2px solid var(--ck-orange); height: 0; }
.chart-card__svg { width: 100%; height: 170px; }
.chart-guide { stroke: rgba(15, 23, 42, 0.07); stroke-width: 1; }
.chart-bar { fill: rgba(59, 111, 224, 0.34); }
.chart-line { fill: none; stroke: var(--ck-orange); stroke-width: 2; stroke-linejoin: round; }
.chart-dot { fill: var(--ck-orange); }
.chart-axis { font-size: 9px; fill: var(--ck-ink-2); }

/* ── 漏斗 ── */
.funnel-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px;
}
.funnel-card {
  display: flex;
  flex-direction: column;
  gap: 14px;
  padding: 18px 20px;
  border-radius: var(--ck-radius-lg);
  background: var(--ck-surface);
  border: 1px solid var(--ck-line);
  box-shadow: var(--ck-shadow);
}
.funnel-card__head { display: flex; align-items: center; justify-content: space-between; }
.funnel-card__title { margin: 0; font-size: 14px; font-weight: 650; }
.funnel-card__meta { font-size: 10.5px; color: var(--ck-ink-2); }
.funnel-card__steps { display: flex; flex-direction: column; gap: 10px; }
.funnel-step { display: flex; flex-direction: column; gap: 4px; }
.funnel-step__head { display: flex; align-items: baseline; justify-content: space-between; }
.funnel-step__label { font-size: 12px; color: var(--ck-ink-2); }
.funnel-step__count { font-size: 15px; font-weight: 700; font-variant-numeric: tabular-nums; }
.funnel-step__bar { height: 8px; border-radius: 999px; background: var(--ck-surface-2); overflow: hidden; }
.funnel-step__bar span { display: block; height: 100%; border-radius: 999px; background: linear-gradient(90deg, rgba(59, 111, 224, 0.85), rgba(59, 111, 224, 0.45)); transition: width 0.3s ease; }
.funnel-step__bar--errand span { background: linear-gradient(90deg, rgba(242, 128, 45, 0.85), rgba(242, 128, 45, 0.45)); }
.funnel-step__rate { font-size: 10.5px; color: var(--ck-ink-2); }
.funnel-card__note { margin: 0; font-size: 10.5px; line-height: 1.5; color: var(--ck-ink-2); }

/* ── 队列卡 ── */
.v2-overview__queues { display: grid; grid-template-columns: repeat(auto-fill, minmax(300px, 1fr)); gap: 14px; }
.queue-card {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 16px 18px;
  border-radius: var(--ck-radius-lg);
  background: var(--ck-surface);
  border: 1px solid var(--ck-line);
  box-shadow: var(--ck-shadow);
}
.v2-overview__queue-head { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.v2-overview__queue-title { margin: 0; font-size: 13.5px; font-weight: 650; }
.v2-overview__queue-phase { margin: 0; padding: 14px 0; text-align: center; font-size: 12px; color: var(--ck-ink-2); }
.v2-overview__queue-phase--error { color: var(--ck-red); }
.v2-overview__queue-phase--clear { color: var(--ck-ink-2); }
.v2-overview__queue-list { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; }
.v2-overview__queue-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 8px 6px;
  border-radius: 8px;
  cursor: pointer;
  transition: background 0.14s ease;
}
.v2-overview__queue-item:hover { background: var(--ck-surface-2); }
.v2-overview__queue-item-main { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.v2-overview__queue-item-text { font-size: 12.5px; color: var(--ck-ink); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.v2-overview__queue-item-sub { font-size: 11px; color: var(--ck-ink-2); }
.v2-overview__queue-item-side { display: flex; align-items: center; gap: 6px; flex-shrink: 0; }
.v2-overview__queue-item-time { font-size: 10.5px; color: var(--ck-ink-2); white-space: nowrap; }
.v2-overview__queue-note { margin: 0; font-size: 10.5px; color: var(--ck-ink-2); line-height: 1.5; }

/* ── 按天明细 ── */
.series-card {
  padding: 10px 14px;
  border-radius: var(--ck-radius-lg);
  background: var(--ck-surface);
  border: 1px solid var(--ck-line);
  box-shadow: var(--ck-shadow);
}
.v2-overview__series { width: 100%; }

/* ── 功能导航 ── */
.shortcut-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(230px, 1fr));
  gap: 10px;
}
.shortcut-item {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 13px 14px;
  border-radius: var(--ck-radius-md);
  border: 1px solid var(--ck-line);
  background: var(--ck-surface);
  text-align: left;
  font: inherit;
  color: inherit;
  cursor: pointer;
  transition: transform 0.16s ease, border-color 0.16s ease, box-shadow 0.16s ease;
}
.shortcut-item:hover { transform: translateY(-2px); border-color: rgba(59, 111, 224, 0.4); box-shadow: var(--ck-shadow); }
.shortcut-item__icon {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 34px;
  height: 34px;
  border-radius: 10px;
  font-size: 16px;
  color: var(--ck-accent);
  background: var(--ck-accent-soft);
  flex-shrink: 0;
}
.shortcut-item__body { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.shortcut-item__body strong { font-size: 12.5px; font-weight: 650; }
.shortcut-item__body span { font-size: 11px; color: var(--ck-ink-2); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }

.metric-dict__intro { margin: 0 0 12px; font-size: 12px; line-height: 1.6; color: var(--ck-ink-2); }

/* ── 响应式 ── */
@media (max-width: 1440px) {
  .todo-grid { grid-template-columns: repeat(3, minmax(0, 1fr)); }
}
@media (max-width: 1180px) {
  .cockpit-strip__items { grid-template-columns: repeat(4, minmax(0, 1fr)); }
  .biz-grid, .funnel-grid { grid-template-columns: 1fr; }
  .health-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .chart-grid { grid-template-columns: 1fr; }
}
@media (max-width: 860px) {
  .cockpit-hero { padding: 20px; }
  .cockpit-hero__title { font-size: 24px; }
  .pulse-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .todo-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .risk-band__grid { grid-template-columns: 1fr; }
  .cockpit-strip__items { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}

/* ── 暗色适配 ── */
html.dark .v2-overview {
  --ck-line: rgba(255, 255, 255, 0.08);
  --ck-surface: var(--feige-surface-1, #15181f);
  --ck-surface-2: var(--feige-surface-2, #1d2129);
  --ck-accent-soft: rgba(96, 149, 255, 0.14);
  --ck-shadow: 0 1px 2px rgba(0, 0, 0, 0.4), 0 16px 30px -20px rgba(0, 0, 0, 0.8);
}
html.dark .sk-line { background: linear-gradient(90deg, #23262e 25%, #2c3038 50%, #23262e 75%); background-size: 200% 100%; }
html.dark .chart-guide { stroke: rgba(255, 255, 255, 0.08); }
html.dark .chart-bar { fill: rgba(96, 149, 255, 0.32); }
html.dark .cockpit-seg__btn.is-active { background: #ffffff; color: #16307a; }
</style>
