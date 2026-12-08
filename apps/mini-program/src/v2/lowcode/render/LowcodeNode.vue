<template>
  <view
    v-if="view.status === 'ok' && (editorShell || !orphanItemCondition)"
    class="lowcode-node"
    :class="editorShellClasses"
    :style="rootStyle"
    :aria-role="ariaRole"
    :data-node-id="editorShell ? nodeId : undefined"
    :data-parent-node-id="editorShell ? (parentNodeId ?? '') : undefined"
    :draggable="(editorShell && !parentAbsolute) || undefined"
    @tap="onRootTap"
    @longpress="onRootLongPress"
    @click.stop="editorShell ? emitShellTap($event) : undefined"
    @dragstart.stop="editorShell && !parentAbsolute ? emitShellDragStart($event) : undefined"
    @dragover.stop.prevent="editorShell && !parentAbsolute ? emitShellDragOver($event) : undefined"
    @drop.stop.prevent="editorShell && !parentAbsolute ? emitShellDrop($event) : undefined"
    @mousedown="editorShell && parentAbsolute ? onNodeMoveStart($event) : undefined"
  >
    <lowcode-text
      v-if="type === 'text'"
      :content="strProp('content')"
      :lines="numProp('lines')"
      :ellipsis="boolProp('ellipsis')"
    />
    <lowcode-rich-text
      v-else-if="type === 'rich-text'"
      :markdown="richTextMarkdown"
      :font-size="numProp('fontSize') ?? styleNumProp('fontSize')"
      :line-height="numProp('lineHeight') ?? styleNumProp('lineHeight')"
      :text-color="nodeStyleColor(strProp('textColor') || styleStrProp('color'))"
      :text-align="strProp('textAlign') || styleStrProp('textAlign')"
    />
    <lowcode-image
      v-else-if="type === 'image'"
      :asset="assetProp()"
      :fit="strProp('fit') || 'cover'"
      :lazy="boolProp('lazy')"
      :radius="styleNumProp('borderRadius')"
      :resolve-asset="resolveAsset"
      @asset-failed="reportAssetFailed"
    />
    <lowcode-icon
      v-else-if="type === 'icon'"
      :icon-key="strProp('iconKey')"
      :size="numProp('size') || styleNumProp('fontSize') || 32"
    />
    <lowcode-badge
      v-else-if="type === 'badge'"
      :text="strProp('text')"
      :tone="strProp('tone') || 'neutral'"
      :font-size="styleNumProp('fontSize')"
    />
    <lowcode-button
      v-else-if="type === 'button'"
      :label="strProp('label')"
      :size="strProp('size') || 'medium'"
      :tone="strProp('tone') || 'primary'"
      :loading="buttonBusy"
      :icon-key="strProp('iconKey')"
      :block="boolProp('block')"
      :disabled="boolProp('disabled')"
      :font-size="styleNumProp('fontSize')"
      :font-weight="styleStrProp('fontWeight')"
      :text-color="styleStrProp('color')"
      :text-align="styleStrProp('textAlign')"
      :radius="styleNumProp('borderRadius')"
      :action-id="buttonActionId"
      @press="onButtonPress"
    />
    <lowcode-divider
      v-else-if="type === 'divider'"
      :orientation="strProp('orientation') || 'horizontal'"
      :color="strProp('color') || styleStrProp('color')"
      :thickness="numProp('thickness') ?? styleNumProp('borderWidth')"
      :dashed="boolProp('dashed')"
      :margin="strProp('margin')"
      :inset="boolProp('inset')"
    />
    <lowcode-spacer v-else-if="type === 'spacer'" />
    <lowcode-form-input
      v-else-if="type === 'form-input'"
      :field-key="strProp('fieldKey')"
      :placeholder="strProp('placeholder')"
      :value="strProp('value')"
      :type="strProp('type') || 'text'"
      :bg-color="nodeStyleColor(strProp('bgColor') || styleStrProp('backgroundColor'))"
      :radius="numProp('radius') ?? styleNumProp('borderRadius')"
      :text-color="nodeStyleColor(strProp('textColor') || styleStrProp('color'))"
      :height="numProp('height') ?? styleNumProp('height')"
      :font-size="numProp('fontSize') ?? styleNumProp('fontSize')"
      :border-color="nodeStyleColor(strProp('borderColor') || styleStrProp('borderColor'))"
      :border-width="numProp('borderWidth') ?? styleNumProp('borderWidth')"
      :border-style="styleStrProp('borderStyle')"
      :text-align="strProp('textAlign') || styleStrProp('textAlign')"
      @input="onFormFieldInput"
    />
    <lowcode-form-button
      v-else-if="type === 'form-button'"
      :label="strProp('label')"
      :loading="buttonBusy"
      :bg-color="nodeStyleColor(strProp('bgColor') || styleStrProp('backgroundColor'))"
      :text-color="nodeStyleColor(strProp('textColor') || styleStrProp('color'))"
      :radius="numProp('radius') ?? styleNumProp('borderRadius')"
      :height="numProp('height') ?? styleNumProp('height')"
      :font-size="numProp('fontSize') ?? styleNumProp('fontSize')"
      :font-weight="strProp('fontWeight') || styleStrProp('fontWeight')"
      :border-color="nodeStyleColor(strProp('borderColor') || styleStrProp('borderColor'))"
      :border-width="numProp('borderWidth') ?? styleNumProp('borderWidth')"
    />
    <lowcode-switch-row
      v-else-if="type === 'switch-row'"
      :label="strProp('label')"
      :description="strProp('description')"
      :value="boolProp('value')"
      :disabled="boolProp('disabled')"
      :accent-color="nodeStyleColor(strProp('accentColor'))"
      :text-color="nodeStyleColor(strProp('textColor') || styleStrProp('color'))"
      :bg-color="nodeStyleColor(styleStrProp('backgroundColor'))"
      :border-color="nodeStyleColor(styleStrProp('borderColor'))"
      :border-width="styleNumProp('borderWidth')"
      :radius="styleNumProp('borderRadius')"
      @change="(value) => onFormFieldChange(value ? 'true' : 'false')"
    />
    <lowcode-radio-group
      v-else-if="type === 'radio-group'"
      :label="strProp('label')"
      :description="strProp('description')"
      :value="strProp('value')"
      :direction="strProp('direction') === 'horizontal' ? 'horizontal' : 'vertical'"
      :options="radioOptions"
      :accent-color="nodeStyleColor(strProp('accentColor'))"
      :text-color="nodeStyleColor(strProp('textColor') || styleStrProp('color'))"
      :bg-color="nodeStyleColor(styleStrProp('backgroundColor'))"
      :border-color="nodeStyleColor(styleStrProp('borderColor'))"
      :border-width="styleNumProp('borderWidth')"
      :radius="styleNumProp('borderRadius')"
      @change="onFormFieldChange"
    />
    <lowcode-settings-appearance
      v-else-if="type === 'settings-appearance'"
      :title="strProp('title')"
      :description="strProp('description')"
      :show-language="boolProp('showLanguage')"
      :show-theme="boolProp('showTheme')"
      :show-font="boolProp('showFont')"
      :bg-color="nodeStyleColor(strProp('bgColor') || styleStrProp('backgroundColor'))"
      :border-color="nodeStyleColor(strProp('borderColor') || styleStrProp('borderColor'))"
      :border-width="numProp('borderWidth') ?? styleNumProp('borderWidth')"
      :radius="numProp('radius') ?? styleNumProp('borderRadius')"
      :text-color="nodeStyleColor(strProp('textColor') || styleStrProp('color'))"
      :hint-color="nodeStyleColor(strProp('hintColor'))"
      :accent-color="nodeStyleColor(strProp('accentColor'))"
      :divider-color="nodeStyleColor(strProp('dividerColor'))"
      :row-bg-color="nodeStyleColor(strProp('rowBgColor'))"
    />
    <lowcode-settings-notification
      v-else-if="type === 'settings-notification'"
      :title="strProp('title')"
      :description="strProp('description')"
      :show-entry="boolProp('showEntry')"
      :show-kinds="boolProp('showKinds')"
      :bg-color="nodeStyleColor(strProp('bgColor') || styleStrProp('backgroundColor'))"
      :border-color="nodeStyleColor(strProp('borderColor') || styleStrProp('borderColor'))"
      :border-width="numProp('borderWidth') ?? styleNumProp('borderWidth')"
      :radius="numProp('radius') ?? styleNumProp('borderRadius')"
      :text-color="nodeStyleColor(strProp('textColor') || styleStrProp('color'))"
      :hint-color="nodeStyleColor(strProp('hintColor'))"
      :accent-color="nodeStyleColor(strProp('accentColor'))"
      :divider-color="nodeStyleColor(strProp('dividerColor'))"
      :row-bg-color="nodeStyleColor(strProp('rowBgColor'))"
    />
    <lowcode-settings-consent
      v-else-if="type === 'settings-consent'"
      :title="strProp('title')"
      :description="strProp('description')"
      :show-history="boolProp('showHistory')"
      :bg-color="nodeStyleColor(strProp('bgColor') || styleStrProp('backgroundColor'))"
      :border-color="nodeStyleColor(strProp('borderColor') || styleStrProp('borderColor'))"
      :border-width="numProp('borderWidth') ?? styleNumProp('borderWidth')"
      :radius="numProp('radius') ?? styleNumProp('borderRadius')"
      :text-color="nodeStyleColor(strProp('textColor') || styleStrProp('color'))"
      :hint-color="nodeStyleColor(strProp('hintColor'))"
      :accent-color="nodeStyleColor(strProp('accentColor'))"
      :divider-color="nodeStyleColor(strProp('dividerColor'))"
      :row-bg-color="nodeStyleColor(strProp('rowBgColor'))"
      :action-bg-color="nodeStyleColor(strProp('actionBgColor'))"
      :action-text-color="nodeStyleColor(strProp('actionTextColor'))"
    />
    <lowcode-settings-account
      v-else-if="type === 'settings-account'"
      :title="strProp('title')"
      :description="strProp('description')"
      :show-agreements="boolProp('showAgreements')"
      :show-delete-account="boolProp('showDeleteAccount')"
      :show-logout="boolProp('showLogout')"
      :bg-color="nodeStyleColor(strProp('bgColor') || styleStrProp('backgroundColor'))"
      :border-color="nodeStyleColor(strProp('borderColor') || styleStrProp('borderColor'))"
      :border-width="numProp('borderWidth') ?? styleNumProp('borderWidth')"
      :radius="numProp('radius') ?? styleNumProp('borderRadius')"
      :text-color="nodeStyleColor(strProp('textColor') || styleStrProp('color'))"
      :hint-color="nodeStyleColor(strProp('hintColor'))"
      :danger-color="nodeStyleColor(strProp('dangerColor'))"
      :divider-color="nodeStyleColor(strProp('dividerColor'))"
      :row-bg-color="nodeStyleColor(strProp('rowBgColor'))"
      :button-bg-color="nodeStyleColor(strProp('buttonBgColor'))"
      :button-text-color="nodeStyleColor(strProp('buttonTextColor'))"
    />
    <lowcode-address-picker
      v-else-if="type === 'address-picker'"
      :field-key="strProp('fieldKey')"
      :label="strProp('label')"
      :placeholder="strProp('placeholder')"
      :value="strProp('value')"
      :options="addressPickerOptions"
      :disabled="boolProp('disabled')"
      :bg-color="nodeStyleColor(strProp('bgColor') || styleStrProp('backgroundColor'))"
      :text-color="nodeStyleColor(strProp('textColor') || styleStrProp('color'))"
      :placeholder-color="strProp('placeholderColor')"
      :border-color="nodeStyleColor(strProp('borderColor') || styleStrProp('borderColor'))"
      :border-width="numProp('borderWidth') ?? styleNumProp('borderWidth')"
      :radius="numProp('radius') ?? styleNumProp('borderRadius')"
      :height="numProp('height') ?? styleNumProp('height')"
      :font-size="numProp('fontSize') ?? styleNumProp('fontSize')"
      :text-align="strProp('textAlign') || styleStrProp('textAlign')"
      @change="(value, label) => onFormFieldChange(String(label || value))"
    />
    <view v-else-if="type === 'repeat-container'" class="lowcode-repeat">
      <view v-if="repeatDepthTooDeep" class="lowcode-repeat__empty">
        <text>{{ t('mini.lowcode.componentUnavailable') }}</text>
      </view>
      <template v-else>
        <view v-if="repeatItems.length === 0 && !editorShell" class="lowcode-repeat__empty">
          <text>{{ strProp('emptyText') || t('mini.lowcode.emptyData') }}</text>
        </view>
        <view
          v-for="(group, ii) in repeatGroups"
          :key="`${nodeId}-${ii}`"
          class="lowcode-repeat__item"
        >
          <LowcodeNode
            v-for="(child, ci) in group"
            :key="`${nodeId}-${ii}-${String(child.id)}`"
            :node="child"
            :theme="theme"
            :resolve-asset="resolveAsset"
            :editor-shell="editorShell"
            :parent-node-id="nodeId"
            :parent-absolute="false"
            :next-sibling-id="group[ci + 1] ? String(group[ci + 1].id) : null"
            :selected-id="selectedId"
            :repeat-depth="childRepeatDepth"
            @action="(payload) => emit('action', payload)"
            @render-issue="(payload) => emit('render-issue', payload)"
            @form-field="(payload) => emit('form-field', payload)"
          />
        </view>
      </template>
    </view>
    <lowcode-container
      v-else-if="type === 'container'"
      :direction="strProp('direction') || 'vertical'"
      :gap="numProp('gap')"
      :align="strProp('align')"
      :justify="strProp('justify')"
      :wrap="boolProp('wrap')"
      :padding="strProp('padding')"
      :margin="strProp('margin')"
      :bg-color="strProp('bgColor')"
      :radius="numProp('radius')"
      :border-width="numProp('borderWidth')"
      :border-color="strProp('borderColor')"
      :shadow="boolProp('shadow')"
      :min-height="numProp('minHeight')"
    >
      <LowcodeNode
        v-for="(child, ci) in containerChildren"
        :key="String(child.id)"
        :node="child"
        :theme="theme"
        :resolve-asset="resolveAsset"
        :editor-shell="editorShell"
        :parent-node-id="nodeId"
        :parent-absolute="containerAbsolute"
        :next-sibling-id="containerChildren[ci + 1] ? String(containerChildren[ci + 1].id) : null"
        :selected-id="selectedId"
        :repeat-depth="childRepeatDepth"
        @action="(payload) => emit('action', payload)"
        @render-issue="(payload) => emit('render-issue', payload)"
        @form-field="(payload) => emit('form-field', payload)"
        @load-more="(payload) => emit('load-more', payload)"
        @navigate="(payload) => emit('navigate', payload)"
        @shell-tap="(payload) => emit('shell-tap', payload)"
        @shell-dragstart="(payload) => emit('shell-dragstart', payload)"
        @shell-dragover="(payload) => emit('shell-dragover', payload)"
        @shell-drop="(payload) => emit('shell-drop', payload)"
        @shell-absolute-move="(payload) => emit('shell-absolute-move', payload)"
      />
    </lowcode-container>
    <!-- 布局族真实渲染：stack/row/grid/card 直接承载子节点；tabs/collapse 提供页头/折叠体面板 -->
    <view
      v-else-if="childrenLayout"
      class="lowcode-layout"
      :class="childrenLayoutClasses"
      :style="childrenLayoutStyle"
    >
      <text v-if="type === 'card' && strProp('headerTitle')" class="lowcode-layout__title" :style="layoutTitleStrongStyle">{{ strProp('headerTitle') }}</text>
      <!-- 选项卡页头：条目来自 props.items，激活页为本地 UI 态；子节点即当前激活页内容 -->
      <view v-if="type === 'tabs'" class="lowcode-tabs__bar">
        <text
          v-for="item in tabItems"
          :key="String(item.key ?? '')"
          class="lowcode-tabs__item"
          :class="{ 'is-active': String(item.key ?? '') === tabActiveKey }"
          :style="String(item.key ?? '') === tabActiveKey ? tabsActiveItemStyle : tabsItemStyle"
          @tap.stop="tabActiveKeyDraft = String(item.key ?? '')"
        >{{ String(item.label ?? item.key ?? '') }}</text>
      </view>
      <!-- 折叠面板头：点击切换展开/收起（本地 UI 态，defaultOpen 给初值） -->
      <view v-if="type === 'collapse'" class="lowcode-collapse__head" @tap.stop="collapseOpen = !collapseOpen">
        <text class="lowcode-collapse__title" :style="collapseTitleStyle">{{ strProp('title') }}</text>
        <text class="lowcode-collapse__state" :style="collapseStateStyle">{{ collapseOpen ? t('mini.lowcode.collapseOpen') : t('mini.lowcode.collapseClose') }}</text>
      </view>
      <!-- 折叠体单独包一层（收起即不渲染）；其余布局子节点直接平铺——网格的格子必须是网格元素的直接子元素 -->
      <view v-if="type === 'collapse' && collapseOpen" class="lowcode-collapse__body">
        <LowcodeNode
          v-for="(child, ci) in containerChildren"
          :key="String(child.id)"
          :node="child"
          :theme="theme"
          :resolve-asset="resolveAsset"
          :editor-shell="editorShell"
          :parent-node-id="nodeId"
          :parent-absolute="false"
          :next-sibling-id="containerChildren[ci + 1] ? String(containerChildren[ci + 1].id) : null"
          :selected-id="selectedId"
          :repeat-depth="childRepeatDepth"
          @action="(payload) => emit('action', payload)"
          @render-issue="(payload) => emit('render-issue', payload)"
          @form-field="(payload) => emit('form-field', payload)"
        @load-more="(payload) => emit('load-more', payload)"
        @navigate="(payload) => emit('navigate', payload)"
          @shell-tap="(payload) => emit('shell-tap', payload)"
          @shell-dragstart="(payload) => emit('shell-dragstart', payload)"
          @shell-dragover="(payload) => emit('shell-dragover', payload)"
          @shell-drop="(payload) => emit('shell-drop', payload)"
          @shell-absolute-move="(payload) => emit('shell-absolute-move', payload)"
        />
      </view>
      <template v-else-if="type !== 'collapse'">
        <LowcodeNode
          v-for="(child, ci) in containerChildren"
          :key="String(child.id)"
          :node="child"
          :theme="theme"
          :resolve-asset="resolveAsset"
          :editor-shell="editorShell"
          :parent-node-id="nodeId"
          :parent-absolute="false"
          :next-sibling-id="containerChildren[ci + 1] ? String(containerChildren[ci + 1].id) : null"
          :selected-id="selectedId"
          :repeat-depth="childRepeatDepth"
          @action="(payload) => emit('action', payload)"
          @render-issue="(payload) => emit('render-issue', payload)"
          @form-field="(payload) => emit('form-field', payload)"
        @load-more="(payload) => emit('load-more', payload)"
        @navigate="(payload) => emit('navigate', payload)"
          @shell-tap="(payload) => emit('shell-tap', payload)"
          @shell-dragstart="(payload) => emit('shell-dragstart', payload)"
          @shell-dragover="(payload) => emit('shell-dragover', payload)"
          @shell-drop="(payload) => emit('shell-drop', payload)"
          @shell-absolute-move="(payload) => emit('shell-absolute-move', payload)"
        />
      </template>
    </view>
    <lowcode-swiper-banner
      v-else-if="type === 'swiper-banner'"
      :autoplay="boolProp('autoplay')"
      :interval-ms="numProp('intervalMs')"
      :height="numProp('height') ?? styleNumProp('height')"
      :slides="swiperSlides"
      :resolve-asset="resolveAsset"
      @asset-failed="reportAssetFailed"
    />
    <!-- 页面壳族（3.3）：顶栏/底栏/轮播/快捷入口/运营位/公告条；交互区点击统一走 node tap action -->
    <lowcode-page-header
      v-else-if="type === 'page-header'"
      :title="strProp('title')"
      :title-color="nodeStyleColor(strProp('titleColor') || styleStrProp('color'))"
      :title-size="numProp('titleSize') ?? styleNumProp('fontSize')"
      :show-back="boolPropOn('showBack')"
      :back-icon="strProp('backIcon')"
      :right-text="strProp('rightText')"
      :right-icon="strProp('rightIcon')"
      :bg-color="nodeStyleColor(strProp('bgColor') || styleStrProp('backgroundColor'))"
      :height="numProp('height') ?? styleNumProp('height')"
      :show-border="boolPropOn('showBorder')"
      @back="onShellZoneTap"
      @right-tap="onShellZoneTap"
    />
    <lowcode-page-footer
      v-else-if="type === 'page-footer'"
      :buttons="footerButtons"
      :bg-color="nodeStyleColor(strProp('bgColor') || styleStrProp('backgroundColor'))"
      :show-safe-area="boolPropOn('showSafeArea')"
      @press="onButtonPress"
    />
    <lowcode-banner-carousel
      v-else-if="type === 'banner-carousel'"
      :images="bannerImages"
      :height="numProp('height') ?? styleNumProp('height')"
      :radius="numProp('radius') ?? styleNumProp('borderRadius')"
      :auto-play="boolPropOn('autoPlay')"
      :interval="numProp('interval')"
      :show-dots="boolPropOn('showDots')"
      @tap="onShellZoneTap"
    />
    <lowcode-quick-entry-grid
      v-else-if="type === 'quick-entry-grid'"
      :entries="quickEntries"
      :columns="numProp('columns')"
      :icon-size="numProp('iconSize') ?? styleNumProp('fontSize')"
      :bg-color="nodeStyleColor(strProp('bgColor') || styleStrProp('backgroundColor'))"
      @tap="onShellZoneTap"
      @entry-tap="onQuickEntryTap"
    />
    <lowcode-operation-slot
      v-else-if="type === 'operation-slot'"
      :title="strProp('title')"
      :subtitle="strProp('subtitle')"
      :bg-color="strProp('bgColor')"
      :link="strProp('link')"
      :radius="numProp('radius')"
      @tap="onShellZoneTap"
    />
    <lowcode-notice-bar
      v-else-if="type === 'notice-bar'"
      :text="strProp('text')"
      :icon="strProp('icon')"
      :scrollable="boolProp('scrollable')"
      :bg-color="nodeStyleColor(strProp('bgColor') || styleStrProp('backgroundColor'))"
      :text-color="strProp('textColor')"
      :border-color="nodeStyleColor(styleStrProp('borderColor'))"
      :border-width="styleNumProp('borderWidth')"
      :radius="styleNumProp('borderRadius')"
      :surface-style="innerSurfaceStyle"
      @tap="onShellZoneTap"
    />
    <lowcode-data-list
      v-else-if="type === 'data-list'"
      :item-layout="dataListLayout"
      :show-divider="boolProp('showDivider')"
      :items="dataListItems"
      :clickable="Boolean(buttonActionId)"
      :title-size="nodeStyleFontSize(numProp('titleSize') ?? styleNumProp('fontSize'))" :title-color="nodeStyleColor(strProp('titleColor') || styleStrProp('color'))"
      :title-weight="nodeStyleWeight(numProp('titleWeight') ?? styleNumProp('fontWeight'))"
      :description-size="nodeStyleFontSize(numProp('descriptionSize'))"
      :description-color="nodeStyleColor(strProp('descriptionColor'))"
      :price-size="nodeStyleFontSize(numProp('priceSize') ?? styleNumProp('fontSize'))"
      :price-color="nodeStyleColor(strProp('priceColor') || styleStrProp('color'))"
      :price-weight="nodeStyleWeight(numProp('priceWeight') ?? styleNumProp('fontWeight'))"
      :status-size="nodeStyleFontSize(numProp('statusSize'))"
      :status-color="nodeStyleColor(strProp('statusColor'))"
      :card-radius="numProp('cardRadius') ?? styleNumProp('borderRadius')"
      :card-padding="numProp('cardPadding')"
      :card-background="nodeStyleColor(strProp('cardBackground') || styleStrProp('backgroundColor'))"
      :card-border-width="styleNumProp('borderWidth')"
      :card-border-color="nodeStyleColor(styleStrProp('borderColor'))"
      :empty-text="strProp('emptyText')"
      @item-tap="onItemTap"
    />
    <lowcode-wallet-ledger
      v-else-if="type === 'wallet-ledger-list'"
      :items="dataListItems"
      :account="walletAccount"
      :available-amount-minor="numProp('availableAmountMinor')"
      :frozen-amount-minor="numProp('frozenAmountMinor')"
      :currency="strProp('currency')"
      :show-account="boolPropOn('showAccount')"
      :title="strProp('title')"
      :empty-text="strProp('emptyText')"
      :show-balance="boolPropOn('showBalance')"
      :title-size="nodeStyleFontSize(numProp('titleSize') ?? styleNumProp('fontSize'))"
      :title-color="nodeStyleColor(strProp('titleColor') || styleStrProp('color'))"
      :category-size="nodeStyleFontSize(numProp('categorySize'))"
      :category-color="nodeStyleColor(strProp('categoryColor'))"
      :amount-size="nodeStyleFontSize(numProp('amountSize') ?? styleNumProp('fontSize'))"
      :amount-color="nodeStyleColor(strProp('amountColor'))"
      :card-radius="numProp('cardRadius') ?? styleNumProp('borderRadius')"
      :card-padding="numProp('cardPadding')"
      :card-background="nodeStyleColor(strProp('cardBackground') || styleStrProp('backgroundColor'))"
      :card-border-width="styleNumProp('borderWidth')"
      :card-border-color="nodeStyleColor(styleStrProp('borderColor'))"
    />
    <lowcode-feedback-thread
      v-else-if="type === 'feedback-thread-list'"
      :items="dataListItems"
      :title="strProp('title')"
      :empty-text="strProp('emptyText')"
      :reply-label="strProp('replyLabel')"
      :no-reply-text="strProp('noReplyText')"
      :title-size="nodeStyleFontSize(numProp('titleSize') ?? styleNumProp('fontSize'))"
      :title-color="nodeStyleColor(strProp('titleColor') || styleStrProp('color'))"
      :meta-size="nodeStyleFontSize(numProp('metaSize'))"
      :content-size="nodeStyleFontSize(numProp('contentSize'))"
      :content-color="nodeStyleColor(strProp('contentColor'))"
      :card-radius="numProp('cardRadius') ?? styleNumProp('borderRadius')"
      :card-padding="numProp('cardPadding')"
      :card-background="nodeStyleColor(strProp('cardBackground') || styleStrProp('backgroundColor'))"
      :reply-background="nodeStyleColor(strProp('replyBackground'))"
    />
    <lowcode-invite-tier
      v-else-if="type === 'invite-tier-list'"
      :summary="inviteSummary"
      :code="inviteCode"
      :invited-count="numProp('invitedCount')"
      :points-earned="numProp('pointsEarned')"
      :tiers="inviteTiers"
      :title="strProp('title')"
      :empty-text="strProp('emptyText')"
      :show-code="boolPropOn('showCode')"
      :show-stats="boolPropOn('showStats')"
      :show-tiers="boolPropOn('showTiers')"
      :title-size="nodeStyleFontSize(numProp('titleSize') ?? styleNumProp('fontSize'))"
      :title-color="nodeStyleColor(strProp('titleColor') || styleStrProp('color'))"
      :meta-size="nodeStyleFontSize(numProp('metaSize'))"
      :content-size="nodeStyleFontSize(numProp('contentSize'))"
      :code-size="nodeStyleFontSize(numProp('codeSize') ?? styleNumProp('fontSize'))"
      :card-radius="numProp('cardRadius') ?? styleNumProp('borderRadius')"
      :card-padding="numProp('cardPadding')"
      :card-background="nodeStyleColor(strProp('cardBackground') || styleStrProp('backgroundColor'))"
    />
    <lowcode-help-faq
      v-else-if="type === 'help-faq-list'"
      :items="helpFaqItems"
      :title="strProp('title')"
      :title-i18n-key="strProp('titleI18nKey')"
      :search-placeholder="strProp('searchPlaceholder')"
      :search-placeholder-i18n-key="strProp('searchPlaceholderI18nKey')"
      :empty-text="strProp('emptyText')"
      :empty-text-i18n-key="strProp('emptyTextI18nKey')"
      :ask-label="strProp('askLabel')"
      :ask-label-i18n-key="strProp('askLabelI18nKey')"
      :ask-action-id="buttonActionId"
      :show-search="boolPropOn('showSearch')"
      :show-categories="boolPropOn('showCategories')"
      :show-ask="boolPropOn('showAsk')"
      :title-size="nodeStyleFontSize(numProp('titleSize') ?? styleNumProp('fontSize'))"
      :title-color="nodeStyleColor(strProp('titleColor') || styleStrProp('color'))"
      :search-height="numProp('searchHeight')"
      :search-background="nodeStyleColor(strProp('searchBackground'))"
      :search-border-width="numProp('searchBorderWidth')"
      :search-radius="numProp('searchRadius')"
      :chip-background="nodeStyleColor(strProp('chipBackground'))"
      :chip-color="nodeStyleColor(strProp('chipColor'))"
      :chip-active-background="nodeStyleColor(strProp('chipActiveBackground'))"
      :chip-active-color="nodeStyleColor(strProp('chipActiveColor'))"
      :chip-radius="numProp('chipRadius')"
      :question-size="nodeStyleFontSize(numProp('questionSize') ?? styleNumProp('fontSize'))"
      :question-color="nodeStyleColor(strProp('questionColor'))"
      :answer-size="nodeStyleFontSize(numProp('answerSize'))"
      :answer-color="nodeStyleColor(strProp('answerColor'))"
      :card-background="nodeStyleColor(strProp('cardBackground') || styleStrProp('backgroundColor'))"
      :card-border-width="numProp('cardBorderWidth') ?? styleNumProp('borderWidth')"
      :card-border-color="nodeStyleColor(strProp('cardBorderColor') || styleStrProp('borderColor'))"
      :card-radius="numProp('cardRadius') ?? styleNumProp('borderRadius')"
      :card-padding="numProp('cardPadding')"
      @action="onComponentAction"
    />
    <lowcode-errand-order
      v-else-if="type === 'errand-order-card'"
      :items="errandOrderItems"
      :title="strProp('title')"
      :title-i18n-key="strProp('titleI18nKey')"
      :empty-text="strProp('emptyText')"
      :empty-text-i18n-key="strProp('emptyTextI18nKey')"
      :action-id="buttonActionId"
      :open-label="strProp('openLabel')"
      :open-label-i18n-key="strProp('openLabelI18nKey')"
      :show-title="boolPropOn('showTitle')"
      :show-rider-net="boolPropOn('showRiderNet')"
      :show-locations="boolPropOn('showLocations')"
      :show-item="boolPropOn('showItem')"
      :show-expected="boolPropOn('showExpected')"
      :show-created="boolPropOn('showCreated')"
      :show-parties="boolPropOn('showParties')"
      :title-size="nodeStyleFontSize(numProp('titleSize') ?? styleNumProp('fontSize'))"
      :title-color="nodeStyleColor(strProp('titleColor') || styleStrProp('color'))"
      :card-background="nodeStyleColor(strProp('cardBackground') || styleStrProp('backgroundColor'))"
      :card-border-width="numProp('cardBorderWidth') ?? styleNumProp('borderWidth')"
      :card-border-color="nodeStyleColor(strProp('cardBorderColor') || styleStrProp('borderColor'))"
      :card-radius="numProp('cardRadius') ?? styleNumProp('borderRadius')"
      :card-padding="numProp('cardPadding')"
      :state-size="nodeStyleFontSize(numProp('stateSize'))"
      :state-color="nodeStyleColor(strProp('stateColor'))"
      :state-background="nodeStyleColor(strProp('stateBackground'))"
      :state-radius="numProp('stateRadius')"
      :meta-size="nodeStyleFontSize(numProp('metaSize'))"
      :meta-color="nodeStyleColor(strProp('metaColor'))"
      :amount-size="nodeStyleFontSize(numProp('amountSize'))"
      :amount-color="nodeStyleColor(strProp('amountColor'))"
      @action="onComponentAction"
    />
    <lowcode-secondhand-order
      v-else-if="type === 'secondhand-order-card'"
      :items="secondhandOrderItems"
      :title="strProp('title')"
      :title-i18n-key="strProp('titleI18nKey')"
      :empty-text="strProp('emptyText')"
      :empty-text-i18n-key="strProp('emptyTextI18nKey')"
      :action-id="buttonActionId"
      :open-label="strProp('openLabel')"
      :open-label-i18n-key="strProp('openLabelI18nKey')"
      :show-title="boolPropOn('showTitle')"
      :show-order-no="boolPropOn('showOrderNo')"
      :show-counterparty="boolPropOn('showCounterparty')"
      :show-amount="boolPropOn('showAmount')"
      :show-refund="boolPropOn('showRefund')"
      :show-delivery="boolPropOn('showDelivery')"
      :show-escrow="boolPropOn('showEscrow')"
      :show-times="boolPropOn('showTimes')"
      :show-pickup="boolPropOn('showPickup')"
      :show-arbitration="boolPropOn('showArbitration')"
      :show-errand="boolPropOn('showErrand')"
      :show-remark="boolPropOn('showRemark')"
      :subject-size="nodeStyleFontSize(numProp('subjectSize'))"
      :title-size="nodeStyleFontSize(numProp('titleSize') ?? styleNumProp('fontSize'))"
      :title-color="nodeStyleColor(strProp('titleColor') || styleStrProp('color'))"
      :card-background="nodeStyleColor(strProp('cardBackground') || styleStrProp('backgroundColor'))"
      :card-border-width="numProp('cardBorderWidth') ?? styleNumProp('borderWidth')"
      :card-border-color="nodeStyleColor(strProp('cardBorderColor') || styleStrProp('borderColor'))"
      :card-radius="numProp('cardRadius') ?? styleNumProp('borderRadius')"
      :card-padding="numProp('cardPadding')"
      :state-size="nodeStyleFontSize(numProp('stateSize'))"
      :state-color="nodeStyleColor(strProp('stateColor'))"
      :state-background="nodeStyleColor(strProp('stateBackground'))"
      :state-radius="numProp('stateRadius')"
      :meta-size="nodeStyleFontSize(numProp('metaSize'))"
      :meta-color="nodeStyleColor(strProp('metaColor'))"
      :amount-size="nodeStyleFontSize(numProp('amountSize'))"
      :amount-color="nodeStyleColor(strProp('amountColor'))"
      @action="onComponentAction"
    />
    <lowcode-rider-onboarding
      v-else-if="type === 'rider-onboarding-card'"
      :state="strProp('state')"
      :online="optionalBoolProp('online')"
      :service-areas="stringArrayProp('serviceAreas')"
      :completed-count="numProp('completedCount')"
      :updated-at="strProp('updatedAt')"
      :eligible="optionalBoolProp('eligible')"
      :reasons="stringArrayProp('reasons')"
      :required-documents="stringArrayProp('requiredDocuments')"
      :submitted-documents="stringArrayProp('submittedDocuments')"
      :denied-reason="strProp('deniedReason')"
      :evaluated-at="strProp('evaluatedAt')"
      :today="objectProp('today')"
      :week="objectProp('week')"
      :month="objectProp('month')"
      :title="strProp('title')"
      :title-i18n-key="strProp('titleI18nKey')"
      :empty-text="strProp('emptyText')"
      :empty-text-i18n-key="strProp('emptyTextI18nKey')"
      :action-id="buttonActionId"
      :open-label="strProp('openLabel')"
      :open-label-i18n-key="strProp('openLabelI18nKey')"
      :show-title="boolPropOn('showTitle')"
      :show-eligibility="boolPropOn('showEligibility')"
      :show-profile="boolPropOn('showProfile')"
      :show-earnings="boolPropOn('showEarnings')"
      :show-documents="boolPropOn('showDocuments')"
      :show-times="boolPropOn('showTimes')"
      :title-size="nodeStyleFontSize(numProp('titleSize') ?? styleNumProp('fontSize'))"
      :title-color="nodeStyleColor(strProp('titleColor') || styleStrProp('color'))"
      :card-background="nodeStyleColor(strProp('cardBackground') || styleStrProp('backgroundColor'))"
      :card-border-width="numProp('cardBorderWidth') ?? styleNumProp('borderWidth')"
      :card-border-color="nodeStyleColor(strProp('cardBorderColor') || styleStrProp('borderColor'))"
      :card-radius="numProp('cardRadius') ?? styleNumProp('borderRadius')"
      :card-padding="numProp('cardPadding')"
      :meta-size="nodeStyleFontSize(numProp('metaSize'))"
      :meta-color="nodeStyleColor(strProp('metaColor'))"
      @action="onComponentAction"
    />
    <lowcode-data-card
      v-else-if="type === 'data-card'"
      :padded="boolProp('padded')"
      :data="dataCardData"
      :bg-color="nodeStyleColor(styleStrProp('backgroundColor'))"
      :border-color="nodeStyleColor(styleStrProp('borderColor'))"
      :border-width="styleNumProp('borderWidth')"
      :radius="styleNumProp('borderRadius')"
      :surface-style="innerSurfaceStyle"
    />
    <view v-else-if="type === 'empty-state'" class="lowcode-state lowcode-state--empty">
      <text class="lowcode-state__title" :style="stateTitleStyle">{{ strProp('title') }}</text>
      <text v-if="strProp('description')" class="lowcode-state__description" :style="stateDescriptionStyle">{{ strProp('description') }}</text>
    </view>
    <view v-else-if="type === 'loading-state'" class="lowcode-state lowcode-state--loading" :style="stateDescriptionStyle"><text>{{ strProp('text') || t('mini.common.loading') }}</text></view>
    <view v-else-if="type === 'error-state'" class="lowcode-state lowcode-state--error" :style="stateDescriptionStyle">
      <text>{{ strProp('title') }}</text><text v-if="boolProp('retryable')">{{ t('mini.lowcode.clickRetry') }}</text>
    </view>
    <view v-else-if="type === 'load-more'" v-show="!boolProp('hidden')" class="lowcode-load-more" :style="loadMoreStyle" @tap.stop="onLoadMoreTap"><text>{{ strProp('state') === 'exhausted' ? (strProp('exhaustedText') || t('mini.common.noMore')) : (strProp('text') || t('mini.common.loadMore')) }}</text></view>
    <view v-else-if="type === 'activity-entry'" class="lowcode-business-entry" @tap="onActivityEntryTap">
      <lowcode-image v-if="strProp('coverAssetId')" :asset="{ assetId: strProp('coverAssetId') }" fit="cover" :resolve-asset="resolveAsset" @asset-failed="reportAssetFailed" />
      <text class="lowcode-business-entry__title">{{ strProp('title') || t('mini.lowcode.activityEntry') }}</text>
    </view>
    <lowcode-activity-countdown
      v-else-if="type === 'activity-countdown'"
      :ends-at="strProp('endsAt')"
      :prefix-text="strProp('prefixText')"
    />
    <lowcode-controlled-entry
      v-else-if="type === 'login-gate'"
      variant="login"
      :label="t('mini.lowcode.loginGateLabel')"
      :hint="strProp('hint')"
      :action-key="strProp('gateActionKey')"
      @press="onEntryPress"
    />
    <lowcode-controlled-entry
      v-else-if="type === 'signup-entry'"
      variant="signup"
      :label="strProp('label')"
      :action-key="strProp('signupActionKey')"
      :require-verified="boolProp('requireVerified')"
      @press="onEntryPress"
    />
    <lowcode-product-info
      v-else-if="type === 'product-info'"
      :title="strProp('title')"
      :selling-points="stringArrayProp('sellingPoints')"
      :show-selling-points="boolProp('showSellingPoints')"
      :title-lines="numProp('titleLines')"
      :title-size="numProp('titleSize') ?? styleNumProp('fontSize')"
      :title-color="nodeStyleColor(strProp('titleColor') || styleStrProp('color'))"
    />
    <lowcode-product-gallery
      v-else-if="type === 'product-gallery'"
      :images="assetArrayProp('images')"
      :show-thumbs="boolProp('showThumbs')"
      :autoplay="boolProp('autoplay')"
      :resolve-asset="resolveAsset"
      @asset-failed="reportAssetFailed"
    />
    <lowcode-controlled-entry
      v-else-if="type === 'product-purchase-entry'"
      variant="purchase"
      :label="strProp('label')"
      :action-key="strProp('purchaseActionKey')"
      @press="onEntryPress"
    />
    <view v-else-if="type === 'native-order-status'" class="lowcode-order-status">
      <text class="lowcode-order-status__label">{{ strProp('statusLabel') || t('mini.lowcode.orderStatusLabel') }}</text>
      <template v-if="boolProp('showTimeline')">
        <text v-for="(item, index) in orderTimeline" :key="String(item.id ?? index)" class="lowcode-order-status__item">{{ String(item.label ?? item.status ?? '') }}</text>
      </template>
    </view>
    <!-- 业务展示族：帖子卡片/订单卡片/用户卡片/话题标签/统计行/价格标签/状态胶囊 -->
    <lowcode-post-card
      v-else-if="type === 'post-card'"
      :author-name="strProp('authorName')"
      :author-avatar="strProp('authorAvatar')"
      :content="strProp('content')"
      :image-url="strProp('imageUrl')"
      :time="strProp('time')"
      :like-count="numProp('likeCount') ?? 0"
      :comment-count="numProp('commentCount') ?? 0"
      :avatar-size="numProp('avatarSize')"
      :avatar-radius="numProp('avatarRadius')"
      :name-size="numProp('nameSize') ?? styleNumProp('fontSize')"
      :name-color="nodeStyleColor(strProp('nameColor') || styleStrProp('color'))"
      :content-size="numProp('contentSize') ?? styleNumProp('fontSize')"
      :content-line-height="numProp('contentLineHeight') ?? styleNumProp('lineHeight')"
      :content-color="nodeStyleColor(strProp('contentColor') || styleStrProp('color'))"
      :image-radius="numProp('imageRadius')"
      :bg-color="nodeStyleColor(strProp('bgColor') || styleStrProp('backgroundColor'))"
      :border-color="nodeStyleColor(styleStrProp('borderColor'))"
      :border-width="styleNumProp('borderWidth')"
      :radius="styleNumProp('borderRadius')"
      :surface-style="innerSurfaceStyle"
      :padding="numProp('padding')"
      @tap="onShellZoneTap"
    />
    <lowcode-order-card
      v-else-if="type === 'order-card'"
      :order-no="strProp('orderNo')"
      :status="strProp('status')"
      :product-title="strProp('productTitle')"
      :price="numProp('price') ?? 0"
      :status-color="nodeStyleColor(strProp('statusColor'))"
      :status-bg-color="strProp('statusBgColor')"
      :status-radius="numProp('statusRadius')"
      :price-color="nodeStyleColor(strProp('priceColor') || styleStrProp('color'))"
      :price-size="numProp('priceSize') ?? styleNumProp('fontSize')"
      :bg-color="nodeStyleColor(strProp('bgColor') || styleStrProp('backgroundColor'))"
      :border-color="nodeStyleColor(styleStrProp('borderColor'))"
      :border-width="styleNumProp('borderWidth')"
      :radius="styleNumProp('borderRadius')"
      :surface-style="innerSurfaceStyle"
      :padding="numProp('padding')"
      @tap="onShellZoneTap"
    />
    <lowcode-user-card
      v-else-if="type === 'user-card'"
      :name="strProp('name')"
      :avatar="strProp('avatar')"
      :bio="strProp('bio')"
      :is-verified="boolProp('isVerified')"
      :follow-status="strProp('followStatus')"
      :disabled="boolProp('disabled')"
      :disabled-text="strProp('disabledText')"
      :avatar-size="numProp('avatarSize')"
      :avatar-border="strProp('avatarBorder')"
      :name-size="numProp('nameSize') ?? styleNumProp('fontSize')"
      :name-color="nodeStyleColor(strProp('nameColor') || styleStrProp('color'))"
      :bio-color="strProp('bioColor')"
      :bio-size="numProp('bioSize')"
      :button-bg-color="strProp('buttonBgColor')"
      :button-text-color="strProp('buttonTextColor')"
      :bg-color="nodeStyleColor(strProp('bgColor') || styleStrProp('backgroundColor'))"
      :border-color="nodeStyleColor(styleStrProp('borderColor'))"
      :border-width="styleNumProp('borderWidth')"
      :radius="styleNumProp('borderRadius')"
      :surface-style="innerSurfaceStyle"
      :padding="numProp('padding')"
      @tap="onShellZoneTap"
      @follow-tap="onShellZoneTap"
    />
    <lowcode-topic-chip
      v-else-if="type === 'topic-chip'"
      :name="strProp('name')"
      :count="numProp('count')"
      :bg-color="strProp('bgColor')"
      :radius="numProp('radius')"
      :padding="numProp('padding')"
      :font-size="numProp('fontSize') ?? styleNumProp('fontSize')"
      :text-color="nodeStyleColor(strProp('textColor') || styleStrProp('color'))"
      @tap="onShellZoneTap"
    />
    <lowcode-stats-row
      v-else-if="type === 'stats-row'"
      :stats="statsRowData"
      :layout="strProp('layout') || 'horizontal'"
      :value-size="numProp('valueSize') ?? styleNumProp('fontSize')"
      :value-color="nodeStyleColor(strProp('valueColor') || styleStrProp('color'))"
      :value-weight="numProp('valueWeight') ?? styleNumProp('fontWeight')"
      :label-color="strProp('labelColor')"
      :label-size="numProp('labelSize')"
      :bg-color="strProp('bgColor')"
      :padding="numProp('padding')"
    />
    <lowcode-price-tag
      v-else-if="type === 'price-tag'"
      :price="numProp('price') ?? 0"
      :original-price="numProp('originalPrice')"
      :unit="strProp('unit')"
      :price-size="numProp('priceSize') ?? styleNumProp('fontSize')"
      :price-color="nodeStyleColor(strProp('priceColor') || styleStrProp('color'))"
      :price-weight="numProp('priceWeight') ?? styleNumProp('fontWeight')"
      :original-price-color="strProp('originalPriceColor')"
      :bg-color="strProp('bgColor')"
      :radius="numProp('radius')"
    />
    <lowcode-status-pill
      v-else-if="type === 'status-pill'"
      :text="strProp('text')"
      :tone="strProp('tone') || 'neutral'"
      :bg-color="strProp('bgColor')"
      :radius="numProp('radius')"
      :font-size="numProp('fontSize') ?? styleNumProp('fontSize')"
      :text-color="nodeStyleColor(strProp('textColor') || styleStrProp('color'))"
      :padding="numProp('padding')"
    />
    <span
      v-if="showMoveHandle"
      class="preview-node-move"
      @mousedown.stop.prevent="onMoveStart"
    />
    <span
      v-if="showResizeHandle"
      class="preview-node-resize"
      @mousedown.stop.prevent="onResizeStart"
    />
  </view>

  <view v-else class="lowcode-node__fallback" :data-node-id="nodeId" :data-reason="view.status">
    <text>{{ fallbackMessage }}</text>
  </view>
</template>

<script setup lang="ts">
import { computed, inject, onBeforeUnmount, ref, watch, type CSSProperties, type Ref } from 'vue'
import type { components } from '@api-schema'
import { INNER_CARD_EXTRA_STYLE_KEYS, INNER_CARD_SURFACE_COMPONENT_TYPES } from './style-surface'
import { scopeNodeForItem } from './item-scope'
import { computeNodeView, propSchemaForNode } from './node-view'
import { rpxLength } from './normalize-style'
import { provideLowcodePreviewMode } from './preview-mode'
import { resolveTokenValue } from './tokens'
import type { LowcodeThemeTokens } from './tokens'
import LowcodeText from './components/LowcodeText.vue'
import LowcodeRichText from './components/LowcodeRichText.vue'
import LowcodeImage from './components/LowcodeImage.vue'
import LowcodeIcon from './components/LowcodeIcon.vue'
import LowcodeBadge from './components/LowcodeBadge.vue'
import LowcodeButton from './components/LowcodeButton.vue'
import LowcodeDivider from './components/LowcodeDivider.vue'
import LowcodeSpacer from './components/LowcodeSpacer.vue'
import LowcodeSwiperBanner from './components/LowcodeSwiperBanner.vue'
import LowcodeDataList from './components/LowcodeDataList.vue'
import LowcodeWalletLedger from './components/LowcodeWalletLedger.vue'
import LowcodeFeedbackThread from './components/LowcodeFeedbackThread.vue'
import LowcodeInviteTier from './components/LowcodeInviteTier.vue'
import LowcodeHelpFaq from './components/LowcodeHelpFaq.vue'
import LowcodeErrandOrder from './components/LowcodeErrandOrder.vue'
import LowcodeSecondhandOrder from './components/LowcodeSecondhandOrder.vue'
import LowcodeRiderOnboarding from './components/LowcodeRiderOnboarding.vue'
import LowcodeDataCard from './components/LowcodeDataCard.vue'
import LowcodeActivityCountdown from './components/LowcodeActivityCountdown.vue'
import LowcodeControlledEntry from './components/LowcodeControlledEntry.vue'
import LowcodeProductInfo from './components/LowcodeProductInfo.vue'
import LowcodeProductGallery from './components/LowcodeProductGallery.vue'
import LowcodePageHeader from './components/LowcodePageHeader.vue'
import LowcodePageFooter from './components/LowcodePageFooter.vue'
import LowcodeBannerCarousel from './components/LowcodeBannerCarousel.vue'
import LowcodeQuickEntryGrid from './components/LowcodeQuickEntryGrid.vue'
import LowcodeOperationSlot from './components/LowcodeOperationSlot.vue'
import LowcodeNoticeBar from './components/LowcodeNoticeBar.vue'
import LowcodePostCard from './components/LowcodePostCard.vue'
import LowcodeOrderCard from './components/LowcodeOrderCard.vue'
import LowcodeUserCard from './components/LowcodeUserCard.vue'
import LowcodeTopicChip from './components/LowcodeTopicChip.vue'
import LowcodeStatsRow from './components/LowcodeStatsRow.vue'
import LowcodePriceTag from './components/LowcodePriceTag.vue'
import LowcodeStatusPill from './components/LowcodeStatusPill.vue'
import LowcodeContainer from './components/LowcodeContainer.vue'
import LowcodeFormInput from './components/LowcodeFormInput.vue'
import LowcodeFormButton from './components/LowcodeFormButton.vue'
import LowcodeSwitchRow from './components/LowcodeSwitchRow.vue'
import LowcodeRadioGroup, { type RadioOption } from './components/LowcodeRadioGroup.vue'
import LowcodeSettingsAppearance from './components/LowcodeSettingsAppearance.vue'
import LowcodeSettingsNotification from './components/LowcodeSettingsNotification.vue'
import LowcodeSettingsConsent from './components/LowcodeSettingsConsent.vue'
import LowcodeSettingsAccount from './components/LowcodeSettingsAccount.vue'
import LowcodeAddressPicker, { type AddressOption } from './components/LowcodeAddressPicker.vue'
import { useMiniI18n } from '../../i18n'
import { LOWCODE_PENDING_ACTIONS_KEY } from './pending-actions'

const { t } = useMiniI18n()

type LowcodeComponentNode = components['schemas']['LowcodeComponentNode']
type Asset = { assetId: string; alt?: string }
type DataItem = Record<string, unknown>

const props = defineProps<{
  node: LowcodeComponentNode
  theme?: LowcodeThemeTokens
  resolveAsset?: (assetId: string) => string | Promise<string>
  /** 编辑器画布模式：节点渲染可选中/可拖拽壳层；运行时页面不传，零行为变化。 */
  editorShell?: boolean
  /** 壳层模式下当前节点的父容器/区域 id。 */
  parentNodeId?: string | null
  /** 壳层模式下父容器是否为 direction:absolute（自由坐标）：禁用树序拖放，启用 left/top 移动手柄。 */
  parentAbsolute?: boolean
  /** 壳层模式下同層下一个兄弟节点 id（"之后插入"锚点）。 */
  nextSiblingId?: string | null
  /** 壳层模式下当前编辑器选中的节点 id（高亮）。 */
  selectedId?: string | null
  /** 当前节点已处于第几层循环容器内（顶层循环为 1）；运行时对存量脏文档兜底。 */
  repeatDepth?: number
}>()

const emit = defineEmits<{
  (e: 'action', payload: { nodeId: string; actionId: string; event: 'tap' | 'long-press'; item?: Record<string, unknown>; confirmText?: string }): void
  (e: 'render-issue', payload: { nodeId: string; kind: string; message: string }): void
  (e: 'shell-tap', payload: { nodeId: string; parentNodeId: string | null; additive?: boolean }): void
  (e: 'shell-dragstart', payload: { nodeId: string }): void
  (e: 'shell-dragover', payload: { nodeId: string; parentNodeId: string | null; targetParentId: string; beforeNodeId: string | null }): void
  (e: 'shell-drop', payload: { nodeId: string; parentNodeId: string | null; targetParentId: string; beforeNodeId: string | null }): void
  (e: 'shell-resize', payload: { nodeId: string; width: string | null; height: string | null }): void
  (e: 'shell-absolute-move', payload: { nodeId: string; left: string | null; top: string | null }): void
  (e: 'form-field', payload: { nodeId: string; key: string; value: string }): void
  (e: 'load-more', payload: { nodeId: string; sourceId: string }): void
  (e: 'navigate', payload: { nodeId: string; url: string }): void
}>()

const type = computed(() => String(props.node.componentType))
const nodeId = computed(() => String(props.node.id))
// 编辑器画布子树不取业务数据：没有小程序登录态，取数只会渲染 401 红字。
provideLowcodePreviewMode(() => props.editorShell === true)
const view = computed(() => computeNodeView(props.node, props.theme))
/** 存量脏文档兜底：`$item.` 条件出现在循环外时无法求值，运行时直接不渲染。 */
const orphanItemCondition = computed(() => {
  if ((props.repeatDepth ?? 0) > 0) return false
  const condition = props.node.visibleWhen
  return !!condition && typeof condition === 'object'
    && String((condition as { fieldPath?: unknown }).fieldPath ?? '').startsWith('$item.')
})
/** 容器/布局族共用的子节点列表（schema 未带 nodes 视为空）。 */
const containerChildren = computed(() => ((props.node.nodes ?? []) as LowcodeComponentNode[]))
function countSubtree(nodes: readonly LowcodeComponentNode[]): number {
  let total = 0
  for (const node of nodes) {
    total += 1 + countSubtree(((node.nodes ?? []) as LowcodeComponentNode[]))
  }
  return total
}
/** 循环容器：只收对象行；条数硬上限 50，且展开后不得把单容器铺过 300 节点（运行时兜底）。 */
const repeatItems = computed<Record<string, unknown>[]>(() => {
  const raw = arrayProp('items')
  if (!Array.isArray(raw)) return []
  const limitRaw = numProp('limit')
  const requested = limitRaw !== undefined && Number.isFinite(limitRaw) ? Math.min(50, Math.max(1, Math.floor(limitRaw))) : 20
  const subtreeSize = countSubtree(containerChildren.value)
  const budgeted = Math.max(1, Math.floor(300 / Math.max(1, subtreeSize)))
  const limit = Math.min(requested, budgeted)
  return raw
    .filter((entry): entry is Record<string, unknown> => Boolean(entry && typeof entry === 'object' && !Array.isArray(entry)))
    .slice(0, limit)
})
/** 每个条目复制一份子节点模板，并把 `$item.` props 解析成该条目的值；编辑器里没数据也要露出模板供拖拽。 */
const repeatGroups = computed<LowcodeComponentNode[][]>(() => {
  // 编辑器无数据时仍露出模板供拖拽；一旦条目有数据，编辑器画布也必须按真实条目求值，
  // 否则 `$item.` 在“预览”里永远原样显示，作者看不到循环后的页面。
  if (props.editorShell && repeatItems.value.length === 0) return [containerChildren.value]
  return repeatItems.value.map((item) => (
    containerChildren.value
      .map((child) => scopeNodeForItem(child, item, propSchemaForNode))
      .filter((child): child is LowcodeComponentNode => child !== null)
  ))
})
const repeatDepthTooDeep = computed(() => type.value === 'repeat-container' && (props.repeatDepth ?? 0) >= 2)
/** 循环子节点深度 +1；容器子孙沿用当前深度，避免容器把嵌套层数“洗掉”。 */
const childRepeatDepth = computed(() => (props.repeatDepth ?? 0) + (type.value === 'repeat-container' ? 1 : 0))
const containerAbsolute = computed(() => strProp('direction') === 'absolute')

// ---------- 布局族真实渲染（3.1 起布局组件承载子节点）：stack/row/grid/card + tabs/collapse 面板体 ----------
const CHILDREN_LAYOUT_TYPES: ReadonlySet<string> = new Set(['stack', 'row', 'grid', 'card', 'tabs', 'collapse'])
const childrenLayout = computed(() => (CHILDREN_LAYOUT_TYPES.has(type.value) ? type.value : null))
const childrenLayoutClasses = computed(() => (childrenLayout.value ? [`lowcode-layout--${childrenLayout.value}`] : []))

const STACK_ALIGN_TO_CSS: Record<string, string> = { start: 'flex-start', center: 'center', end: 'flex-end', stretch: 'stretch' }
const ROW_JUSTIFY_TO_CSS: Record<string, string> = { start: 'flex-start', center: 'center', end: 'flex-end', between: 'space-between' }

/**
 * props 驱动的布局内联样式：gap/对齐/列数/卡片内距（node.style 仍由根节点 rootStyle 承载）。
 * 数值按 schema 约定换算 rpx；网格列数用 repeat(columns, minmax(0,1fr)) 防溢出。
 */
const childrenLayoutStyle = computed(() => {
  const style: Record<string, string> = {}
  const gap = numProp('gap')
  if (gap !== undefined) style.gap = rpxLength(gap)
  if (childrenLayout.value === 'stack') {
    const align = strProp('align')
    if (align) style['align-items'] = STACK_ALIGN_TO_CSS[align] ?? align
  } else if (childrenLayout.value === 'row') {
    const justify = strProp('justify')
    if (justify) style['justify-content'] = ROW_JUSTIFY_TO_CSS[justify] ?? justify
    if (boolProp('wrap')) style['flex-wrap'] = 'wrap'
  } else if (childrenLayout.value === 'grid') {
    const columns = numProp('columns')
    if (columns !== undefined) style['grid-template-columns'] = `repeat(${columns}, minmax(0, 1fr))`
  } else if (childrenLayout.value === 'card' && propOf('padded') === false) {
    style.padding = '0'
  }
  return style
})

/** 选项卡激活页（本地 UI 态）：草稿 key 不在条目表内时回退第一项。 */
const tabActiveKeyDraft = ref('')
const tabActiveKey = computed(() => {
  const keys = tabItems.value.map((item) => String(item.key ?? ''))
  return keys.includes(tabActiveKeyDraft.value) ? tabActiveKeyDraft.value : (keys[0] ?? '')
})

/** 折叠面板展开态（本地 UI 态）：初值取 props.defaultOpen。 */
const collapseOpen = ref(boolProp('defaultOpen'))

// ---------- 画布缩放（编辑器壳层专用）：右下角手柄拖拽 → shell-resize（width/height px） ----------
const resizeCapabilities = computed(() => {
  const properties = view.value.manifest?.styleSchema?.properties ?? {}
  return { width: 'width' in properties, height: 'height' in properties }
})
const showResizeHandle = computed(() => props.editorShell === true && (resizeCapabilities.value.width || resizeCapabilities.value.height))
const resizeDraft = ref<{ width: string; height: string } | null>(null)

// ---------- 画布自由坐标（3.2，编辑器壳层专用）：左上角手柄拖拽 → shell-absolute-move（left/top px） ----------
const absoluteCapabilities = computed(() => {
  const properties = view.value.manifest?.styleSchema?.properties ?? {}
  return { left: 'left' in properties, top: 'top' in properties }
})
const showMoveHandle = computed(() =>
  props.editorShell === true && props.parentAbsolute === true && (absoluteCapabilities.value.left || absoluteCapabilities.value.top))
const moveDraft = ref<{ left: string; top: string } | null>(null)
const rootStyle = computed(() => {
  const base = moveDraft.value
    ? { ...view.value.style, ...moveDraft.value }
    : resizeDraft.value ? { ...view.value.style, ...resizeDraft.value } : { ...view.value.style }
  if (!INNER_CARD_SURFACE_COMPONENT_TYPES.has(type.value)) return base
  const inner: Record<string, string> = { ...(base as Record<string, string>) }
  delete inner.background
  delete inner.border
  delete inner['border-radius']
  for (const key of INNER_CARD_EXTRA_STYLE_KEYS) delete inner[key]
  return inner
})

/** 逐边边框/逐角圆角/阴影：统一 props 表达不了，原样下沉到内层卡面。 */
const innerSurfaceStyle = computed<Record<string, string>>(() => {
  const source = view.value.style as Record<string, unknown>
  const extra: Record<string, string> = {}
  for (const key of INNER_CARD_EXTRA_STYLE_KEYS) {
    const value = source[key]
    if (typeof value === 'string' && value) extra[key] = value
  }
  // normalize 只把 borderStyle 折进 border 简写，没有单独输出 border-style；
  // 内层卡面用 props 拼 border，必须把线型单独带下去。
  const borderStyle = styleStrProp('borderStyle')
  if (borderStyle) extra['border-style'] = borderStyle
  return extra
})

interface ResizeSession { startX: number; startY: number; baseWidth: number; baseHeight: number }
let resizeSession: ResizeSession | null = null

interface MoveSession { startX: number; startY: number; baseLeft: number; baseTop: number }
let moveSession: MoveSession | null = null

/**
 * 拖拽/缩放会话的 document 监听摘除器（I-6）。
 * 正常路径由 mouseup 里的 onUp 摘除；但组件在拖拽中途被卸载（编辑器关停、撤销重渲染、
 * 节点被删）时 mouseup 永远不会到达，监听器会攥住已卸载组件的闭包。这里登记当前会话的
 * 摘除动作，卸载钩子兜底清掉；同一时刻只允许一个指针会话，开新会话前先摘旧的。
 */
let activePointerCleanup: (() => void) | null = null

function endPointerSession(): void {
  activePointerCleanup?.()
  activePointerCleanup = null
}

function beginPointerSession(cleanup: () => void): void {
  endPointerSession()
  activePointerCleanup = cleanup
}

onBeforeUnmount(endPointerSession)

function declaredOffset(style: Record<string, unknown>, key: 'left' | 'top'): number {
  const raw = style[key]
  const num = typeof raw === 'number' ? raw : typeof raw === 'string' ? parseFloat(raw) : NaN
  return Number.isFinite(num) ? num : NaN
}

function onMoveStart(event: MouseEvent): void {
  beginAbsoluteMove(event, true)
}

/**
 * 整节点自由拖拽入口（absolute 容器内的子节点，编辑器壳层）：
 * 按住节点任意位置即可拖动（不限于移动手柄）；不 preventDefault，
 * 未发生位移的按下-抬起仍派生原生 click → 走选中链路，拖拽与点选互不挤占。
 */
function onNodeMoveStart(event: MouseEvent): void {
  // 最内层节点接管拖拽：阻止 mousedown 冒泡到外层容器节点，避免嵌套时内外双会话双发
  event.stopPropagation()
  beginAbsoluteMove(event, false)
}

function beginAbsoluteMove(event: MouseEvent, preventDefault: boolean): void {
  if (props.editorShell !== true || props.parentAbsolute !== true) return
  const style = (props.node.style as Record<string, unknown> | undefined) ?? {}
  const host = (event.currentTarget as HTMLElement).closest('.lowcode-node') as HTMLElement | null
  const el = host ?? (event.currentTarget as HTMLElement)
  // 基线优先取已声明坐标（不依赖运行时布局），未声明时回退实测 offset（absolute 容器即 offsetParent）
  moveSession = {
    startX: event.clientX,
    startY: event.clientY,
    baseLeft: Number.isNaN(declaredOffset(style, 'left')) ? el.offsetLeft : declaredOffset(style, 'left'),
    baseTop: Number.isNaN(declaredOffset(style, 'top')) ? el.offsetTop : declaredOffset(style, 'top'),
  }
  const onMove = (move: MouseEvent): void => {
    if (!moveSession) return
    const left = absoluteCapabilities.value.left
      ? `${Math.max(0, Math.round(moveSession.baseLeft + move.clientX - moveSession.startX))}px` : ''
    const top = absoluteCapabilities.value.top
      ? `${Math.max(0, Math.round(moveSession.baseTop + move.clientY - moveSession.startY))}px` : ''
    moveDraft.value = { left, top }
  }
  const onUp = (): void => {
    endPointerSession()
    const draft = moveDraft.value
    moveSession = null
    moveDraft.value = null
    if (!draft) return
    emit('shell-absolute-move', {
      nodeId: nodeId.value,
      left: absoluteCapabilities.value.left && draft.left ? draft.left : null,
      top: absoluteCapabilities.value.top && draft.top ? draft.top : null,
    })
  }
  beginPointerSession(() => {
    document.removeEventListener('mousemove', onMove)
    document.removeEventListener('mouseup', onUp)
  })
  document.addEventListener('mousemove', onMove)
  document.addEventListener('mouseup', onUp)
  if (preventDefault) event.preventDefault()
}

function onResizeStart(event: MouseEvent): void {
  if (props.editorShell !== true) return
  const style = (props.node.style as Record<string, unknown> | undefined) ?? {}
  const declared = (key: 'width' | 'height'): number => {
    const raw = style[key]
    const num = typeof raw === 'number' ? raw : typeof raw === 'string' ? parseFloat(raw) : NaN
    return Number.isFinite(num) && num > 0 ? num : NaN
  }
  const host = (event.currentTarget as HTMLElement).closest('.lowcode-node') as HTMLElement | null
  const rect = (host ?? (event.currentTarget as HTMLElement)).getBoundingClientRect()
  // 基线优先取已声明尺寸（不依赖运行时布局），未声明时回退实测 rect
  resizeSession = {
    startX: event.clientX,
    startY: event.clientY,
    baseWidth: Number.isNaN(declared('width')) ? rect.width : declared('width'),
    baseHeight: Number.isNaN(declared('height')) ? rect.height : declared('height'),
  }
  const onMove = (move: MouseEvent): void => {
    if (!resizeSession) return
    const width = resizeCapabilities.value.width
      ? `${Math.max(40, Math.round(resizeSession.baseWidth + move.clientX - resizeSession.startX))}px` : ''
    const height = resizeCapabilities.value.height
      ? `${Math.max(24, Math.round(resizeSession.baseHeight + move.clientY - resizeSession.startY))}px` : ''
    resizeDraft.value = { width, height }
  }
  const onUp = (): void => {
    endPointerSession()
    const draft = resizeDraft.value
    resizeSession = null
    resizeDraft.value = null
    if (!draft) return
    emit('shell-resize', {
      nodeId: nodeId.value,
      width: resizeCapabilities.value.width && draft.width ? draft.width : null,
      height: resizeCapabilities.value.height && draft.height ? draft.height : null,
    })
  }
  beginPointerSession(() => {
    document.removeEventListener('mousemove', onMove)
    document.removeEventListener('mouseup', onUp)
  })
  document.addEventListener('mousemove', onMove)
  document.addEventListener('mouseup', onUp)
  event.preventDefault()
}
const isContainerNode = computed(() => Array.isArray(props.node.nodes))
const editorShellClasses = computed(() => {
  if (!props.editorShell) return {}
  return {
    'preview-node-shell': true,
    'is-editor-selected': props.selectedId === nodeId.value,
    'is-drop-into': isContainerNode.value && dropIntoActive.value,
  }
})
const dropIntoActive = ref(false)

function emitShellTap(event?: MouseEvent): void {
  const additive = Boolean(event && (event.ctrlKey || event.metaKey || event.shiftKey))
  emit('shell-tap', {
    nodeId: nodeId.value,
    parentNodeId: props.parentNodeId ?? null,
    ...(additive ? { additive: true } : {}),
  })
}

function emitShellDragStart(event: DragEvent): void {
  if (event.dataTransfer) event.dataTransfer.setData('text/plain', nodeId.value)
  emit('shell-dragstart', { nodeId: nodeId.value })
}

function shellDropTarget(event: DragEvent): { targetParentId: string; beforeNodeId: string | null } {
  const rect = (event.currentTarget as HTMLElement).getBoundingClientRect()
  const after = event.clientY > rect.top + rect.height / 2
  if (after && isContainerNode.value) {
    // 下半部落在容器上 = 追加进该容器末尾
    return { targetParentId: nodeId.value, beforeNodeId: null }
  }
  return {
    targetParentId: props.parentNodeId ?? nodeId.value,
    beforeNodeId: after ? (props.nextSiblingId ?? null) : nodeId.value,
  }
}

function emitShellDragOver(event: DragEvent): void {
  const target = shellDropTarget(event)
  dropIntoActive.value = target.beforeNodeId === null
  emit('shell-dragover', { nodeId: nodeId.value, parentNodeId: props.parentNodeId ?? null, ...target })
}

function emitShellDrop(event: DragEvent): void {
  const target = shellDropTarget(event)
  dropIntoActive.value = false
  emit('shell-drop', { nodeId: nodeId.value, parentNodeId: props.parentNodeId ?? null, ...target })
}
const buttonActionId = computed(() => {
  const events = (props.node.events ?? []) as readonly { event: string; actionId: string }[]
  return events.find((event) => event.event === 'tap')?.actionId
})

/** 页面级进行中动作集合由 Shell provide；节点不在 Shell 下（如编辑器画布）时为 null。 */
const pendingActions = inject<Ref<ReadonlySet<string>> | null>(LOWCODE_PENDING_ACTIONS_KEY, null)
const buttonBusy = computed(() => Boolean(buttonActionId.value && pendingActions?.value.has(buttonActionId.value)))

const FALLBACK_KEY_BY_STATUS: Record<string, string> = {
  'unknown-type': 'mini.lowcode.unsupportedType',
  'version-incompatible': 'mini.lowcode.versionIncompatible',
  'invalid-props': 'mini.lowcode.invalidProps',
  'not-implemented': 'mini.lowcode.notImplemented',
  'page-safe-fallback': 'mini.lowcode.pageSafeFallback',
}

const fallbackMessage = computed(() => {
  if (view.value.manifest?.fallback?.mode === 'message' && view.value.manifest.fallback.message) {
    return view.value.manifest.fallback.message
  }
  return FALLBACK_KEY_BY_STATUS[view.value.status] ? t(FALLBACK_KEY_BY_STATUS[view.value.status]) : t('mini.lowcode.componentUnavailable')
})

watch(
  () => [view.value.status, view.value.styleIssues.join('|')] as const,
  ([status, styleJoined], previous) => {
    if (previous !== undefined && status === previous[0] && styleJoined === previous[1]) return
    if (status !== 'ok') emit('render-issue', { nodeId: nodeId.value, kind: status, message: fallbackMessage.value })
    if (styleJoined !== '') {
      for (const message of styleJoined.split('|')) {
        emit('render-issue', { nodeId: nodeId.value, kind: 'style-token', message })
      }
    }
  },
  { immediate: true },
)

defineExpose({ view, childrenLayoutStyle })

const ariaRole = computed(() => (view.value.rootTapActionId ? 'button' : undefined))

function propOf(key: string): unknown {
  const record = props.node.props as Record<string, unknown> | undefined
  return record?.[key]
}
function strProp(key: string): string {
  return localizedText(propOf(key), propOf(`${key}I18nKey`))
}
/** 文案：`*I18nKey` 命中当前语言时取译文，缺键/非法时回退字面值（key 不上屏）。 */
function localizedText(literal: unknown, i18nKey: unknown): string {
  const key = typeof i18nKey === 'string' ? i18nKey.trim() : ''
  if (key.length > 0) {
    const translated = t(key)
    if (translated.length > 0 && translated !== key) return translated
  }
  return typeof literal === 'string' ? literal : ''
}

/**
 * 表单字段收集：fieldKey 在节点 props 上声明（模板/编辑器均通过 fieldKey 建立
 * 提交映射），输入/选择变化时上抛 form-field，由宿主写入页面级 formState。
 * 未声明 fieldKey 的输入框不参与收集，行为与先前一致（纯展示输入）。
 */
function onFormFieldInput(value: string): void {
  const key = strProp('fieldKey')
  if (!key) return
  emit('form-field', { nodeId: nodeId.value, key, value })
}
function onFormFieldChange(value: string): void {
  const key = strProp('fieldKey')
  if (!key) return
  emit('form-field', { nodeId: nodeId.value, key, value })
}
function numProp(key: string): number | undefined {
  const value = propOf(key)
  return typeof value === 'number' ? value : undefined
}
function boolProp(key: string): boolean {
  return propOf(key) === true
}
/** 可缺席布尔：undefined 表示“字段未下发”，不能折叠成 false（在线状态/资格结论都不能猜）。 */
function optionalBoolProp(key: string): boolean | undefined {
  const value = propOf(key)
  return typeof value === 'boolean' ? value : undefined
}
/** 单对象数据源的桶字段（today/week/month）：只收非数组对象。 */
function objectProp(key: string): Record<string, unknown> | undefined {
  const value = propOf(key)
  return value && typeof value === 'object' && !Array.isArray(value) ? (value as Record<string, unknown>) : undefined
}
/**
 * 节点级样式读取：编辑器把字号/字重/颜色/对齐写在 node.style 上。
 * 组件若内部 class 固定了这些值，编辑器改了看不见——这里统一取出，
 * 由组件以行内样式覆盖（行内 > class），保证 styleSchema 里声明的字段
 * 在运行时全部真实生效（此前 button 的 color/fontSize 是"假能力"）。
 */
function styleNumProp(key: string): number | undefined {
  const style = (props.node.style as Record<string, unknown> | undefined) ?? {}
  const value = style[key]
  return typeof value === 'number' ? value : undefined
}
function styleStrProp(key: string): string | undefined {
  const style = (props.node.style as Record<string, unknown> | undefined) ?? {}
  const value = style[key]
  return typeof value === 'string' ? value : undefined
}
/** 地址选择器选项：schema 数组 → 归一化后的 {value,label} 列表。 */
const addressPickerOptions = computed<AddressOption[]>(() =>
  arrayProp('options')
    .filter((v): v is Record<string, unknown> => Boolean(v && typeof v === 'object' && !Array.isArray(v)))
    .map((v) => ({
      value: String(v.value ?? ''),
      label: localizedText(v.label, v.labelI18nKey),
    }))
    .filter((o) => o.label.length > 0),
)
/** 单选设置组选项：schema 数组 → 归一化后的 {value,label,hint} 列表。 */
const radioOptions = computed<RadioOption[]>(() =>
  arrayProp('options')
    .filter((v): v is Record<string, unknown> => Boolean(v && typeof v === 'object' && !Array.isArray(v)))
    .map((v) => ({
      value: String(v.value ?? ''),
      label: localizedText(v.label ?? v.value, v.labelI18nKey),
      hint: localizedText(v.hint, v.hintI18nKey),
    }))
    .filter((o) => o.value.length > 0),
)
/** 布尔 props：未配置时回退 true（页面壳开关类：返回/分隔线/安全区/自动播放/指示点默认开）。 */
function boolPropOn(key: string): boolean {
  const value = propOf(key)
  return value === undefined ? true : value === true
}
function arrayProp(key: string): unknown[] {
  const value = propOf(key)
  return Array.isArray(value) ? value : []
}
function stringArrayProp(key: string): string[] {
  return arrayProp(key).filter((value): value is string => typeof value === 'string')
}
function assetArrayProp(key: string): Asset[] {
  return arrayProp(key).filter((value): value is Asset => Boolean(value && typeof value === 'object' && typeof (value as Asset).assetId === 'string'))
}
function assetProp(): Asset | undefined {
  const value = propOf('asset')
  return value && typeof value === 'object' && typeof (value as Asset).assetId === 'string'
    ? { assetId: (value as Asset).assetId, alt: (value as Asset).alt }
    : undefined
}

const richTextMarkdown = computed(() => strProp('markdown'))
const swiperSlides = computed(() => assetArrayProp('slides'))
// ---------- 页面壳族列表 props：运行时值来自不可信 schema，逐条过滤并归一化类型 ----------
const footerButtons = computed(() =>
  arrayProp('buttons')
    .filter((v): v is Record<string, unknown> => Boolean(v && typeof v === 'object' && !Array.isArray(v)))
    .map((v) => ({
      label: typeof v.label === 'string' ? v.label : '',
      type: v.type === 'secondary' ? ('secondary' as const) : ('primary' as const),
      icon: typeof v.icon === 'string' ? v.icon : undefined,
      actionId: typeof v.actionId === 'string' ? v.actionId : undefined,
    })))
const bannerImages = computed(() =>
  arrayProp('images')
    .filter((v): v is Record<string, unknown> => Boolean(v && typeof v === 'object' && !Array.isArray(v)))
    .map((v) => ({
      url: typeof v.url === 'string' ? v.url : '',
      link: typeof v.link === 'string' ? v.link : undefined,
    }))
    .filter((v) => v.url !== ''))
const quickEntries = computed(() =>
  arrayProp('entries')
    .filter((v): v is Record<string, unknown> => Boolean(v && typeof v === 'object' && !Array.isArray(v)))
    .map((v) => ({
      icon: typeof v.icon === 'string' ? v.icon : '',
      label: typeof v.label === 'string' ? v.label : '',
      link: typeof v.link === 'string' ? v.link : undefined,
    }))
    .filter((v) => v.icon !== '' && v.label !== ''))
const dataListLayout = computed<'plain' | 'card'>(() => strProp('itemLayout') === 'card' ? 'card' : 'plain')
const dataListItems = computed<DataItem[]>(() => arrayProp('items').filter((value): value is DataItem => Boolean(value && typeof value === 'object' && !Array.isArray(value))))
/** 帮助 FAQ：默认空数组让组件走同源 12 条；管理员传 items 时才覆盖。 */
const helpFaqItems = computed<DataItem[]>(() => arrayProp('items').filter((value): value is DataItem => Boolean(value && typeof value === 'object' && !Array.isArray(value))))
/** 跑腿订单卡片：只收对象行，空数组时组件显示模板空态，不造假单。 */
const errandOrderItems = computed<DataItem[]>(() => arrayProp('items').filter((value): value is DataItem => Boolean(value && typeof value === 'object' && !Array.isArray(value))))
/** 二手订单卡片：只收对象行，空数组时组件显示模板空态，不造假单。 */
const secondhandOrderItems = computed<DataItem[]>(() => arrayProp('items').filter((value): value is DataItem => Boolean(value && typeof value === 'object' && !Array.isArray(value))))
/** `help-faq-list` 的 action 只带 actionId/item，补上当前节点 id 后交给页面级执行器。 */
function onComponentAction(payload: Record<string, unknown>): void {
  const actionId = typeof payload.actionId === 'string' ? payload.actionId : ''
  if (!actionId) return
  const item = payload.item && typeof payload.item === 'object' && !Array.isArray(payload.item)
    ? (payload.item as Record<string, unknown>)
    : undefined
  emit('action', {
    nodeId: String(props.node.id),
    actionId,
    event: 'tap',
    ...(item ? { item } : {}),
  })
}
/** 邀请汇总：dataBinding 把 ds-invite-summary 整体写进 props.summary（对象，不是列表）。 */
const inviteSummary = computed<DataItem | null>(() => {
  const value = propOf('summary')
  return value && typeof value === 'object' && !Array.isArray(value) ? (value as DataItem) : null
})
/** 邀请数据源的四个字段分别绑定：code 是对象，tiers 是数组，缺省不传避免空态被 [] 误判为有数据。 */
const inviteCode = computed<DataItem | null | undefined>(() => {
  const value = propOf('code')
  if (value === undefined) return undefined
  return value && typeof value === 'object' && !Array.isArray(value) ? (value as DataItem) : null
})
const inviteTiers = computed<DataItem[] | undefined>(() => {
  const value = propOf('tiers')
  return Array.isArray(value) ? value.filter((item): item is DataItem => Boolean(item && typeof item === 'object' && !Array.isArray(item))) : undefined
})
/** 钱包账户：dataBinding 把 ds-wallet 整体写进 props.account（对象，可空）。 */
const walletAccount = computed<DataItem | null>(() => {
  const value = propOf('account')
  return value && typeof value === 'object' && !Array.isArray(value) ? (value as DataItem) : null
})
const tabItems = computed<DataItem[]>(() => arrayProp('items').filter((value): value is DataItem => Boolean(value && typeof value === 'object' && !Array.isArray(value))))
const orderTimeline = computed<DataItem[]>(() => arrayProp('timeline').filter((value): value is DataItem => Boolean(value && typeof value === 'object' && !Array.isArray(value))))
const dataCardData = computed<DataItem>(() => {
  const value = propOf('data')
  return value && typeof value === 'object' && !Array.isArray(value) ? value as DataItem : {}
})
const statsRowData = computed<{ value: string; label: string }[]>(() =>
  arrayProp('stats')
    .filter((v): v is Record<string, unknown> => Boolean(v && typeof v === 'object' && !Array.isArray(v)))
    .map((v) => ({
      value: typeof v.value === 'string' ? v.value : String(v.value ?? ''),
      label: typeof v.label === 'string' ? v.label : String(v.label ?? ''),
    })))

// ---------- 布局壳/状态组件节点级样式（编辑器写在 node.style 的字号/颜色/字重，行内覆盖 class 固定值） ----------
type InlineTextStyle = CSSProperties
/** 字号统一走 rpxLength（N × 100vw/750 × 全局字号倍数），端上/H5 预览同口径。 */
function nodeStyleFontSize(raw: unknown, fallbackRpx?: number): string | undefined {
  const num = typeof raw === 'number' ? raw : typeof raw === 'string' ? parseFloat(raw) : NaN
  if (Number.isFinite(num) && num > 0) return rpxLength(num, true)
  if (fallbackRpx !== undefined) return rpxLength(fallbackRpx, true)
  return undefined
}
/** 颜色走主题 token 解析（token:xxx → 实际色值），与 normalize-style 同源；解析失败丢弃。 */
function nodeStyleColor(raw: string | undefined): string | undefined {
  if (!raw) return undefined
  const resolved = resolveTokenValue(raw, props.theme)
  return resolved.issue !== undefined ? undefined : resolved.value
}
function nodeStyleWeight(raw: unknown): string | undefined {
  const num = typeof raw === 'number' ? raw : typeof raw === 'string' ? parseFloat(raw) : NaN
  return Number.isFinite(num) && num >= 400 && num <= 900 ? String(num) : undefined
}
const layoutTitleStyle = computed<InlineTextStyle>(() => {
  const style = (props.node.style as Record<string, unknown> | undefined) ?? {}
  const out: InlineTextStyle = {}
  const size = nodeStyleFontSize(style.fontSize)
  if (size) out.fontSize = size
  const color = nodeStyleColor(typeof style.color === 'string' ? style.color : undefined)
  if (color) out.color = color
  const weight = nodeStyleWeight(style.fontWeight)
  if (weight) out.fontWeight = weight
  return out
})
const layoutTitleStrongStyle = computed<InlineTextStyle>(() => ({ ...layoutTitleStyle.value, ...(layoutTitleStyle.value.fontWeight ? {} : { fontWeight: '600' }) }))
const tabsItemStyle = computed<InlineTextStyle>(() => ({ ...layoutTitleStyle.value, color: undefined }))
const tabsActiveItemStyle = computed<InlineTextStyle>(() => ({
  ...layoutTitleStyle.value,
  color: layoutTitleStyle.value.color ?? 'var(--feige-primary)',
  fontWeight: layoutTitleStyle.value.fontWeight ?? '600',
}))
const collapseTitleStyle = computed<InlineTextStyle>(() => layoutTitleStrongStyle.value)
const collapseStateStyle = computed<InlineTextStyle>(() => layoutTitleStyle.value)
const stateTitleStyle = computed<InlineTextStyle>(() => layoutTitleStrongStyle.value)
const stateDescriptionStyle = computed<InlineTextStyle>(() => layoutTitleStyle.value)
const loadMoreStyle = computed<InlineTextStyle>(() => layoutTitleStyle.value)


function fire(actionId: string | undefined, event: 'tap' | 'long-press', item?: Record<string, unknown>): void {
  if (!actionId) return
  if (!view.value.manifest?.eventSchema.some((entry) => entry.event === event)) return
  emit('action', item === undefined ? { nodeId: nodeId.value, actionId, event } : { nodeId: nodeId.value, actionId, event, item })
}
function onRootTap(): void {
  // 表单按钮的点击由 root 统一派发；动作未完成时 root 必须拦住，否则 spinner 只是装饰，
  // 用户连点仍会重复触发（executor 虽 throttle，但会先消耗一次表单值）。
  if (type.value === 'form-button' && buttonBusy.value) return
  fire(view.value.rootTapActionId, 'tap')
}
function onRootLongPress(): void { fire(view.value.rootLongPressActionId, 'long-press') }
function onButtonPress(actionId: string): void {
  // 二次确认由宿主壳执行（渲染层不直接调 Taro，jsdom 用例才能脱离宿主跑）。
  // 只把确认文案带上去；空文案 = 走原来的直执行路径，行为不变。
  const confirmText = strProp('confirmText').trim()
  if (confirmText === '') {
    fire(actionId, 'tap')
    return
  }
  emit('action', { nodeId: nodeId.value, actionId, event: 'tap', confirmText })
}
/** 数据列表整行点击：把该行原始数据一并上抛，供动作的 item 参数解析。 */
function onItemTap(item: Record<string, unknown>): void { fire(view.value.rootTapActionId, 'tap', item) }
/** 页面壳族交互区（返回/右侧区/轮播/入口/运营位/公告条）点击：统一走 node 级 tap action。 */
function onShellZoneTap(): void { fire(view.value.rootTapActionId, 'tap') }
/**
 * 快捷宫格每格独立跳转：link 已在组件内经 safeMiniProgramLink 收窄成站内绝对路径。
 * 向上抛 navigate 由页面宿主执行 Taro 跳转，避免渲染组件直接 import Taro 把纯 jsdom 用例拖崩。
 * 不再触发 node 级 tap，避免"既跳转又跑整块动作"的双击。
 */
function onQuickEntryTap(entry: { link: string }): void {
  emit('navigate', { nodeId: nodeId.value, url: entry.link })
}

/**
 * 加载更多：先上抛 sourceId 让页面按游标取下一页，再照常触发节点 tap 动作（埋点不丢）。
 * tap 必须 stop：否则同一击会冒泡到根节点，变成两次动作。
 */
function onLoadMoreTap(): void {
  const sourceId = strProp('sourceId')
  if (sourceId) emit('load-more', { nodeId: nodeId.value, sourceId })
  fire(view.value.rootTapActionId, 'tap')
}

/** 受控入口点击：事件系统 tap actionId 优先，否则回退组件预设 actionKey（页面动作表存在对应 id 时执行）。 */
function onEntryPress(actionKey: string | undefined): void {
  fire(view.value.rootTapActionId ?? actionKey, 'tap')
}

/** 活动入口点击：entryActionKey 预设动作（事件系统 tap 优先）。 */
function onActivityEntryTap(): void {
  fire(view.value.rootTapActionId ?? strProp('entryActionKey'), 'tap')
}
function reportAssetFailed(message: string): void {
  emit('render-issue', { nodeId: nodeId.value, kind: 'asset', message })
}
</script>

<style>
.lowcode-node__fallback {
  display: flex;
  align-items: center;
  justify-content: center;
  min-height: 64rpx;
  padding: 16rpx;
  border: 1rpx dashed var(--feige-border-strong);
  border-radius: 8rpx;
  color: var(--feige-text-tertiary);
  font-size: calc(24rpx * var(--feige-font-scale, 1));
}

/* 低代码容器/状态的默认面走主题令牌：此前写死 #fff/#ebeef5/#1677ff，#fff 在深色页面里
   会浮出一整块白卡（论坛首页/个人页实测）。改为 surface + hairline + primary 后与原生页同语言。 */
.lowcode-layout, .lowcode-state, .lowcode-load-more, .lowcode-business-entry, .lowcode-order-status { display: flex; flex-direction: column; gap: 8rpx; padding: 20rpx; border-radius: 12rpx; background: var(--feige-surface); }
.lowcode-layout--row { flex-direction: row; }
.lowcode-layout--container { padding: 20rpx; }
.lowcode-layout--container.lowcode-layout--horizontal { flex-direction: row; align-items: flex-start; }
.lowcode-layout--container.lowcode-layout--horizontal > .lowcode-node { flex: 1 1 0; min-width: 0; }
/* 3.2 自由坐标容器：子节点按 style.left/top 绝对定位，容器作为包含块 */
.lowcode-layout--container.lowcode-layout--absolute { display: block; position: relative; }
.lowcode-layout--container.lowcode-layout--absolute > .lowcode-node { flex: none; }
.preview-node-resize { position: absolute; right: -2rpx; bottom: -2rpx; width: 24rpx; height: 24rpx; background: var(--feige-primary, #000000); border: 4rpx solid var(--feige-bg, #ffffff); border-radius: 6rpx 0 12rpx 0; cursor: nwse-resize; }
.preview-node-move { position: absolute; left: -2rpx; top: -2rpx; width: 24rpx; height: 24rpx; background: var(--feige-text-secondary, #666666); border: 4rpx solid var(--feige-bg, #ffffff); border-radius: 12rpx 0 6rpx 0; cursor: move; }
.lowcode-node.preview-node-shell { position: relative; }
/* 网格：列数由 props.columns 内联 repeat(columns, minmax(0,1fr)) 注入；此处只兜底等宽两列 */
.lowcode-layout--grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); }
.lowcode-layout--card { border: 1rpx solid var(--feige-border); box-shadow: var(--feige-shadow-hover); }
.lowcode-layout__title { font-weight: 600; }
.lowcode-tabs__bar { display: flex; gap: 24rpx; padding-bottom: 8rpx; border-bottom: var(--feige-divider-width) solid var(--feige-divider-color); }
.lowcode-tabs__item { color: var(--feige-text-secondary); }
.lowcode-tabs__item.is-active { color: var(--feige-primary); font-weight: 600; }
.lowcode-collapse__head { display: flex; align-items: center; justify-content: space-between; }
.lowcode-collapse__title { font-weight: 600; }
.lowcode-collapse__state { color: var(--feige-text-tertiary); }
.lowcode-collapse__body { display: flex; flex-direction: column; gap: 8rpx; }
.lowcode-state--empty, .lowcode-load-more { align-items: center; color: var(--feige-text-tertiary); }
.lowcode-state__title, .lowcode-business-entry__title, .lowcode-order-status__label { font-weight: 600; }
.lowcode-state__description, .lowcode-order-status__item { color: var(--feige-text-secondary); }
.lowcode-state--error { color: var(--feige-danger-text); }

.lowcode-repeat__item { width: 100%; }
.lowcode-repeat__empty {
  display: flex;
  align-items: center;
  justify-content: center;
  min-height: 120rpx;
  color: var(--feige-text-weak);
  font-size: calc(26rpx * var(--feige-font-scale, 1));
}
</style>
