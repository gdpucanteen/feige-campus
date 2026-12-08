<template>
  <div class="pe3">
    <!-- 未建页：固定模板选择（不允许空白页） -->
    <div v-if="loadingExisting" class="pe3__picker"><p class="pe3__hint">{{ pe('picker.loading') }}</p></div>

    <div v-if="!page && !loadingExisting" class="pe3__picker">
      <header class="pe3__picker-head">
        <div class="pe3__picker-badge">
          <el-icon size="22"><MagicStick /></el-icon>
        </div>
        <div class="pe3__picker-head-text">
          <h2>{{ pe('picker.title') }}</h2>
          <p class="pe3__hint">{{ pe('picker.hint') }}</p>
        </div>
      </header>
      <div v-if="pendingRestore" class="pe3__restore" data-test="restore-banner">
        <span>
          {{ pe('picker.restoreHint', { time: pendingRestore.savedAt ? formatLocalTime(pendingRestore.savedAt) : pe('picker.restoreUnknownTime') }) }}
        </span>
        <el-button data-test="restore-accept" @click="restoreAutosave">{{ pe('picker.restoreTitle') }}</el-button>
        <el-button data-test="restore-discard" @click="discardAutosave">{{ pe('picker.discard') }}</el-button>
      </div>
      <div class="pe3__templates">
        <button
          v-for="tpl in templates"
          :key="tpl.templateKey"
          class="pe3__template-card"
          :data-template="tpl.templateKey"
          @click="onPickTemplate(tpl.templateKey)"
        >
          <span class="pe3__template-icon">
            <el-icon size="20"><component :is="templateIcon(tpl.templateKey)" /></el-icon>
          </span>
          <strong>{{ templateNameOf(tpl) }}</strong>
          <span class="pe3__template-desc">{{ templateDescOf(tpl) }}</span>
          <span class="pe3__template-meta">
            <code>{{ tpl.templateKey }}</code>
            <span>{{ templateStats(tpl) }}</span>
          </span>
          <span class="pe3__template-cta">{{ pe('picker.start') }} →</span>
        </button>
      </div>
    </div>

    <div v-else-if="page" class="pe3__workspace">
      <header class="pe3__toolbar">
        <label>{{ pe('toolbar.pageKey') }}
          <el-select v-model="pageKeyDraft" class="pe3__input" data-test="page-key" :placeholder="pe('common.select')" @change="onPageKeyChange">
            <el-option v-for="registration in pageKeyOptions" :key="registration.pageKey" :value="registration.pageKey" :label="registration.pageKey" />
          </el-select>
        </label>
        <label>{{ pe('toolbar.title') }} <el-input v-model="titleDraft" class="pe3__input" data-test="page-title" @change="onTitleChange" /></label>
        <label>{{ pe('toolbar.h5Route') }} <output class="pe3__route" data-test="route-h5">{{ selectedPageRoute?.h5 ?? pe('toolbar.notRegistered') }}</output></label>
        <label>{{ pe('toolbar.miniRoute') }} <output class="pe3__route" data-test="route-mini-program">{{ selectedPageRoute?.miniProgram ?? pe('toolbar.notRegistered') }}</output></label>
        <span class="pe3__spacer" />
        <span class="pe3__meta">{{ pe('toolbar.bytes', { n: byteSize }) }}<em v-if="dirty" class="pe3__dirty">{{ pe('toolbar.unsaved') }}</em></span>
        <span class="pe3__tool-group" data-test="undo-redo-group">
          <el-button :disabled="!canUndo" data-test="undo" :title="pe('shortcuts.undo')" @click="undo">{{ pe('toolbar.undo') }}</el-button>
          <el-button :disabled="!canRedo" data-test="redo" :title="pe('shortcuts.redo')" @click="redo">{{ pe('toolbar.redo') }}</el-button>
        </span>
        <!-- 选中节点的结构操作：复制 / 删除（快捷键 Ctrl+D / Delete 的工具栏同位入口） -->
        <span class="pe3__tool-group" data-test="selection-node-group">
          <el-button :disabled="!selectedNodeId" data-test="toolbar-duplicate" :title="pe('shortcuts.duplicate')" @click="onToolbarDuplicate">{{ pe('toolbar.duplicate') }}</el-button>
          <el-button :disabled="!selectedNodeId" data-test="toolbar-remove" :title="pe('shortcuts.delete')" @click="onToolbarRemove">{{ pe('toolbar.remove') }}</el-button>
          <el-button :disabled="!selectedNodeId" data-test="toolbar-save-template" :title="pe('panel.saveAsTemplateTitle')" @click="onSaveSelectedAsTemplate">{{ pe('panel.saveAsTemplate') }}</el-button>
        </span>
        <!-- 对齐 / 分布：多选同一绝对定位容器内可用；不可用时置灰（把"为什么"留在界面上） -->
        <span class="pe3__tool-group" data-test="align-group">
          <el-button data-test="align-left" :disabled="!selectionGeometry.canAlignHorizontal" :title="pe('toolbar.alignLeft')" @click="alignSelected('left')">{{ pe('toolbar.alignLeftShort') }}</el-button>
          <el-button data-test="align-right" :disabled="!selectionGeometry.canAlignHorizontal" :title="pe('toolbar.alignRight')" @click="alignSelected('right')">{{ pe('toolbar.alignRightShort') }}</el-button>
          <el-button data-test="align-top" :disabled="!selectionGeometry.canAlignVertical" :title="pe('toolbar.alignTop')" @click="alignSelected('top')">{{ pe('toolbar.alignTopShort') }}</el-button>
          <el-button data-test="align-bottom" :disabled="!selectionGeometry.canAlignVertical" :title="pe('toolbar.alignBottom')" @click="alignSelected('bottom')">{{ pe('toolbar.alignBottomShort') }}</el-button>
          <el-button data-test="distribute-h" :disabled="!selectionGeometry.canDistribute" :title="pe('toolbar.distributeH')" @click="distributeSelected('h')">{{ pe('toolbar.distributeHShort') }}</el-button>
          <el-button data-test="distribute-v" :disabled="!selectionGeometry.canDistribute" :title="pe('toolbar.distributeV')" @click="distributeSelected('v')">{{ pe('toolbar.distributeVShort') }}</el-button>
          <span v-if="selectionGeometry.count > 1" class="pe3__selection-count" data-test="selection-count">{{ pe('toolbar.selectedN', { n: selectionGeometry.count }) }}</span>
        </span>
        <el-button data-test="toggle-history" :title="pe('history.hint')" @click="historyOpen = !historyOpen">{{ pe('toolbar.history') }}</el-button>
        <el-button data-test="json-export" :disabled="!page" :title="pe('json.exportTitle')" @click="onExportJson">{{ pe('toolbar.jsonExport') }}</el-button>
        <el-button data-test="json-import" :title="pe('json.importTitle')" @click="jsonImportFocus.remember(); jsonImportOpen = true">{{ pe('toolbar.jsonImport') }}</el-button>
        <el-select
          class="pe3__input"
          data-test="open-existing"
          :model-value="''"
          :placeholder="pe('toolbar.openExisting')"
          @change="(value: string | number | boolean) => onPickExisting(String(value))"
        >
          <el-option v-for="draft in draftOptions" :key="draft.id" :value="draft.id" :label="draft.label" />
        </el-select>
        <el-button data-test="save-draft" :disabled="saving || !selectedPageRoute" @click="saveDraft">{{ pe('toolbar.saveDraft') }}</el-button>
        <label class="pe3__preview-theme">{{ pe('toolbar.previewTheme') }} <el-select v-model="previewTheme" data-test="preview-theme"><el-option value="light" :label="pe('toolbar.themeLight')" /><el-option value="dark" :label="pe('toolbar.themeDark')" /></el-select></label>
        <el-button data-test="open-theme-studio" :title="pe('themeStudio.buttonHint')" @click="themeStudioOpen = true">{{ pe('themeStudio.button') }}</el-button>
        <el-button data-test="open-h5-preview" @click="openH5Preview">{{ pe('toolbar.openH5Preview') }}</el-button>
        <el-button data-test="toggle-help" :title="pe('shortcuts.help')" @click="helpOpen = !helpOpen">{{ pe('toolbar.help') }}</el-button>
        <el-button
          v-if="pageKeyDraft === 'profile'"
          data-test="profile-menu-designer-open"
          :title="pe('toolbar.profileMenuDesignerHint')"
          @click="profileMenuDesignerOpen = true"
        >{{ pe('toolbar.profileMenuDesigner') }}</el-button>
        <el-button type="primary" data-test="save-publish" :disabled="saving || !selectedPageRoute" @click="saveAndPublish">{{ pe('toolbar.savePublish') }}</el-button>
      </header>

      <!-- 快捷键帮助浮层：一线编辑器的"?"入口，按新增快捷键同步维护 -->
      <div v-if="helpOpen" ref="helpPanelRef" class="pe3__help" data-test="shortcuts-help">
        <div class="pe3__help-head">
          <h4>{{ pe('shortcuts.title') }}</h4>
          <button type="button" class="pe3__fb-banner-close" data-test="shortcuts-help-close" :title="pe('shortcuts.close')" @click="helpOpen = false">✕</button>
        </div>
        <ul class="pe3__help-list">
          <li v-for="row in shortcutRows" :key="row.keys"><kbd>{{ row.keys }}</kbd><span>{{ row.label }}</span></li>
        </ul>
      </div>

      <!-- 编辑历史：点击任意一步跳回该状态（之后的步骤进重做栈） -->
      <div v-if="historyOpen" ref="historyPanelRef" class="pe3__history" data-test="history-panel">
        <div class="pe3__help-head">
          <h4>{{ pe('history.title') }}</h4>
          <button type="button" class="pe3__fb-banner-close" data-test="history-close" :title="pe('history.close')" @click="historyOpen = false">✕</button>
        </div>
        <p class="pe3__hint">{{ pe('history.hint') }}</p>
        <ol class="pe3__history-list">
          <li v-for="entry in reversedHistoryEntries" :key="entry.index">
            <button
              type="button"
              class="pe3__history-step"
              :class="{ 'is-current': entry.current }"
              :data-test="`history-step-${entry.index}`"
              :disabled="entry.current"
              @click="onRestoreHistory(entry.index)"
            >
              <span class="pe3__history-label">{{ historyLabelOf(entry.label) }}</span>
              <em v-if="entry.current" class="pe3__history-current">{{ pe('history.current') }}</em>
            </button>
          </li>
        </ol>
      </div>

      <!-- 右键上下文菜单：画布/页面树行右击弹出，动作 id 派发；不可用项置灰（结构稳定可预测） -->
      <div
        v-if="contextMenu?.visible"
        class="pe3__ctx-backdrop"
        data-test="context-menu-backdrop"
        @click="closeContextMenu"
        @contextmenu.stop.prevent="closeContextMenu"
        @wheel.stop="closeContextMenu"
      />
      <div
        v-if="contextMenu?.visible"
        class="pe3__ctx"
        :style="{ left: `${contextMenu.left}px`, top: `${contextMenu.top}px` }"
        data-test="context-menu"
        @click.stop
        @contextmenu.stop.prevent
      >
        <button
          v-for="item in contextMenu.items"
          :key="item.id"
          type="button"
          class="pe3__ctx-item"
          :class="{ 'is-danger': item.danger, 'is-divided': item.dividerBefore }"
          :data-test="`ctx-${item.id}`"
          :disabled="item.disabled"
          @click="runContextAction(item.id)"
        >
          {{ pe(item.labelKey) }}
        </button>
      </div>

      <!-- 草稿 JSON 导入：跨环境迁移与手工备份入口（导入走 loadFromJson 的 Schema 校验门禁） -->
      <el-dialog v-model="jsonImportOpen" :close-on-click-modal="false"
        :title="pe('json.importTitle')"
        width="560px"
        append-to-body
        data-test="json-import-dialog"
        @closed="jsonImportFocus.restore()"
      >
        <el-input
          v-model="jsonImportText"
          type="textarea"
          class="pe3__json"
          :rows="12"
          :spellcheck="false"
          :placeholder="pe('json.importPlaceholder')"
          data-test="json-import-text"
        />
        <template #footer>
          <el-button data-test="json-import-cancel" @click="jsonImportOpen = false">{{ pe('common.cancel') }}</el-button>
          <el-button type="primary" data-test="json-import-confirm" @click="onImportJson">{{ pe('toolbar.jsonImport') }}</el-button>
        </template>
      </el-dialog>

      <div class="pe3__columns">
        <!-- 左栏：组件面板（选件插入）+ 页面树（结构整理），自上而下 -->
        <aside class="pe3__left">
        <!-- 组件面板 -->
        <section class="pe3__panel">
          <h3>{{ pe('panel.title') }}</h3>
          <p class="pe3__hint">{{ pe('panel.hint') }}</p>
          <el-input
            v-model="paletteSearch"
            class="pe3__palette-search"
            data-test="palette-search"
            :placeholder="pe('panel.searchPlaceholder')"
            clearable
          />
          <p v-if="paletteSearch.trim() && filteredPanelGroups.length === 0 && customPanelGroups.length === 0" class="pe3__hint" data-test="palette-empty">
            {{ pe('panel.emptySearch') }}
          </p>
          <!-- 最近使用 / 收藏：效率层分组（脏 localStorage 兜底，空组不渲染） -->
          <div v-for="group in customPanelGroups" :key="group.category" class="pe3__panel-group pe3__panel-group--custom">
            <h4 class="pe3__panel-group-head" :data-test="`panel-group-${group.category}`">{{ group.label }}</h4>
            <div>
              <span
                v-for="item in group.items"
                :key="item.componentType"
                class="pe3__component-item"
                :data-component="item.componentType"
                :title="pe('panel.itemHint', { name: componentNameOf(item.componentType), version: item.componentVersion, targets: item.supportedTargets.join('/') })"
                draggable="true"
                @click="insert(item.componentType)"
                @dragstart="onComponentDragStart($event, item.componentType)"
                @dragend="onDragEnd"
              >
                {{ componentNameOf(item.componentType) }}
                <em v-if="item.orchestration === 'controlled'">{{ pe('panel.controlled') }}</em>
              </span>
            </div>
          </div>
          <!-- 我的模板（本机）：选中组件"存为模板"后在此分组，点击插入节点快照 -->
          <div v-if="userTemplates.length > 0" class="pe3__panel-group pe3__panel-group--custom" data-test="panel-group-user-templates">
            <h4 class="pe3__panel-group-head">{{ pe('panel.myTemplates') }}</h4>
            <div>
              <span
                v-for="tpl in userTemplates"
                :key="tpl.name"
                class="pe3__component-item"
                :data-test="`user-template-${tpl.name}`"
                :title="pe('panel.myTemplatesHint', { type: componentNameOf(tpl.componentType) })"
                @click="onInsertUserTemplate(tpl)"
              >
                {{ tpl.name }}
                <span
                  class="pe3__component-star"
                  :data-test="`user-template-remove-${tpl.name}`"
                  :title="pe('panel.myTemplatesRemove')"
                  @click.stop="onRemoveUserTemplate(tpl.name)"
                >✕</span>
              </span>
            </div>
          </div>
          <div v-for="group in filteredPanelGroups" :key="group.category" class="pe3__panel-group">
            <h4 class="pe3__panel-group-head" :data-test="`panel-group-${group.category}`" @click="toggleGroup(group.category)">
              <span class="pe3__tree-toggle">{{ isGroupCollapsed(group.category) ? '▸' : '▾' }}</span>
              {{ group.label }}
            </h4>
            <div v-show="!isGroupCollapsed(group.category)">
              <button
                v-for="item in group.items"
                :key="item.componentType"
                class="pe3__component-item"
                :data-component="item.componentType"
                :title="pe('panel.itemHint', { name: componentNameOf(item.componentType), version: item.componentVersion, targets: item.supportedTargets.join('/') })"
                draggable="true"
                @click="insert(item.componentType)"
                @dragstart="onComponentDragStart($event, item.componentType)"
                @dragend="onDragEnd"
              >
                {{ componentNameOf(item.componentType) }}
                <em v-if="item.orchestration === 'controlled'">{{ pe('panel.controlled') }}</em>
                <span
                  class="pe3__component-star"
                  :class="{ 'is-fav': isFavorite(item.componentType) }"
                  :data-test="`fav-${item.componentType}`"
                  :title="isFavorite(item.componentType) ? pe('panel.unfavorite') : pe('panel.favorite')"
                  @click.stop="toggleFavorite(item.componentType)"
                >{{ favoriteStarOf(item) }}</span>
              </button>
            </div>
          </div>
        </section>

        <!-- 页面树 -->
        <section class="pe3__tree">
          <h3>{{ pe('tree.title') }}</h3>
          <p class="pe3__shortcut-hint">{{ pe('tree.shortcuts') }}</p>
          <!-- 树搜索：大页面里靠折叠逐层找节点不现实；搜索忽略折叠，命中行直接平铺出来 -->
          <div class="pe3__tree-search">
            <el-input
              v-model="treeQuery"
              data-test="tree-search"
              :placeholder="pe('tree.searchPlaceholder')"
              clearable
            />
            <span
              v-if="treeQuery.trim()"
              class="pe3__tree-search-count"
              data-test="tree-search-count"
            >{{ pe('tree.searchCount', { n: treeRenderRows.length }) }}</span>
          </div>
          <p v-if="treeQuery.trim() && treeRenderRows.length === 0" class="pe3__hint" data-test="tree-search-empty">
            {{ pe('tree.searchEmpty') }}
          </p>
          <div v-for="region in visibleRegions" :key="region.id" class="pe3__region">
            <div
              class="pe3__region-row"
              :class="{ 'is-selected': selectedRegionId === region.id, 'is-drop-append': dropHint?.parentId === region.id && dropHint?.beforeNodeId === null }"
              @click="selectRegion(region.id)"
              @contextmenu.stop.prevent="openContextMenu($event, { kind: 'region', nodeId: null, regionId: region.id })"
              @dragover.prevent="onRegionDragOver($event, region.id)"
              @drop.prevent="onDropInto($event, region.id)"
            >
              {{ pe('tree.region', { id: region.id, type: region.layoutType }) }}
            </div>
            <div
              v-for="row in rowsByRegion.get(region.id) ?? []"
              :key="row.id"
              class="pe3__node-row"
              role="treeitem"
              :aria-selected="selectedNodeId === row.id || selectedNodeIds.includes(row.id)"
              :aria-level="row.depth + 1"
              :aria-label="`${componentNameOf(row.componentType)} ${row.id}`"
              :class="{
                'is-selected': selectedNodeId === row.id || selectedNodeIds.includes(row.id),
                'is-drop-before': dropHint?.parentId === row.parentId && dropHint?.beforeNodeId === row.id,
                'is-drop-into': dropHint?.parentId === row.id && dropHint?.beforeNodeId === null,
                'is-container-row': row.isContainer,
              }"
              :style="{ marginLeft: `${16 + row.depth * 14}px` }"
              :data-node-id="row.id"
              :data-node-type="row.componentType"
              draggable="true"
              @click.stop="selectNode(row.regionId, row.id, $event.ctrlKey || $event.metaKey || $event.shiftKey)"
              @contextmenu.stop.prevent="openContextMenu($event, { kind: 'node', nodeId: row.id, regionId: row.regionId })"
              @dragstart="onNodeDragStart($event, row.id)"
              @dragend="onDragEnd"
              @dragover.stop="onRowDragOver($event, row)"
              @drop.stop.prevent="onDropInto($event, row.parentId)"
            >
              <span class="pe3__node-label">
                <button
                  v-if="row.isContainer && childParentIds.has(row.id)"
                  type="button"
                  class="pe3__tree-toggle"
                  :data-test="`tree-toggle-${row.id}`"
                  @click.stop="toggleNode(row.id)"
                >{{ isNodeOpen(row.id) ? '▾' : '▸' }}</button>
                <span v-else class="pe3__tree-toggle pe3__tree-toggle--spacer" />
                <span class="pe3__node-name"><template
                  v-for="(part, index) in highlightParts(treeRowLabel(row), treeQuery.trim())"
                  :key="index"
                ><mark v-if="part.hit" class="pe3__hit">{{ part.text }}</mark><template v-else>{{ part.text }}</template></template></span>
              </span>
              <span class="pe3__node-actions">
                <el-button
                  :title="pe('tree.moveUp')"
                  :disabled="siblingPosition.get(row.id)?.first === true"
                  :data-test="`tree-up-${row.id}`"
                  @click.stop="move(row.id, -1)"
                >↑</el-button>
                <el-button
                  :title="pe('tree.moveDown')"
                  :disabled="siblingPosition.get(row.id)?.last === true"
                  :data-test="`tree-down-${row.id}`"
                  @click.stop="move(row.id, 1)"
                >↓</el-button>
                <el-button :title="pe('tree.duplicate')" @click.stop="duplicate(row.id)">⧉</el-button>
                <el-button :title="pe('tree.remove')" @click.stop="remove(row.id)">✕</el-button>
              </span>
            </div>
          </div>
          <p class="pe3__sr-only" aria-live="polite" data-test="a11y-selection-announcer">{{ selectionAnnouncement }}</p>
        </section>
        </aside>

        <!--
          画布：同源 iframe 复用预览渲染器，点击节点回传选中；预览服务不可达时回退内置画布。

          ⚠ 安全取舍（已评估，勿"顺手修"）——本 iframe 刻意不加 sandbox：
          画布内容是小程序 H5 产物，它必须调同源 /api/v2 取草稿，而后端
          V2WebConfiguration 显式 cors.disable()（见其 :179）。加 sandbox 且不带
          allow-same-origin 会让文档 origin 退化为 opaque，跨域请求在没有 CORS 的后端下
          必然失败——画布直接白屏。而带 allow-same-origin 的 sandbox 又等于没加（仍共享
          origin 与存储）。所以 sandbox 在本拓扑下不是可用选项。

          由此承认的残留风险：iframe 与管理端**同源**，因此其中的脚本可读
          parent 的 Web Storage，而管理端令牌就在那里（session.ts 的 v2_access_token /
          v2_refresh_token）。任何能影响 H5 渲染的学生侧输入，理论上可借这条链换出管理员会话。

          正确的两条修法（均非纯前端，需架构/后端配合，已登记待决策）：
            1. 跨域部署：把预览宿主页迁到独立 origin（如 preview-admin.example.com），
               跨源 iframe 天然读不到 parent 存储；代价是要为该源单独开 CORS。
            2. 治本：refreshToken 改用 HttpOnly+Secure+SameSite cookie 下发，
               JS（含同源 iframe 里的 JS）读不到，这一类攻击整族消失。
          在此之前，本画布应当被视为"与管理端共享凭据域"的可信内容。
          另：popup 预览那条路径已补 noopener（见 openH5Preview），是这条链上可立即止血的一处。
        -->
        <section class="pe3__canvas" tabindex="0" :aria-label="pe('canvas.aria')">
          <div class="pe3__canvas-head">
            <h3>{{ pe('canvas.title') }}</h3>
            <span v-if="canvasMode === 'fallback'" class="pe3__canvas-badge" data-test="canvas-mode-badge">{{ pe('canvas.fallbackBadge') }}</span>
            <span class="pe3__spacer" />
            <!-- 设备视口：画布按目标机型尺寸出框，避免"按桌面宽度排版、到手机上挤成一列" -->
            <el-select
              v-model="deviceKey"
              class="pe3__device"
              data-test="canvas-device"
              :title="pe('canvas.deviceTitle')"
            >
              <el-option
                v-for="preset in DEVICE_PRESETS"
                :key="preset.key"
                :value="preset.key"
                :label="pe(preset.labelKey)"
              />
            </el-select>
            <!-- 画布缩放：外层承担布局尺寸、内层只做 scale，避免 width 与 transform 双重缩放 -->
            <span class="pe3__zoom" data-test="canvas-zoom">
              <button type="button" class="pe3__zoom-btn" data-test="zoom-out" :title="pe('toolbar.zoomOut')" @click="zoomBy(-0.1)">−</button>
              <button type="button" class="pe3__zoom-value" data-test="zoom-reset" :title="pe('toolbar.zoomReset')" @click="resetZoom">{{ Math.round(canvasZoom * 100) }}%</button>
              <button type="button" class="pe3__zoom-btn" data-test="zoom-in" :title="pe('toolbar.zoomIn')" @click="zoomBy(0.1)">+</button>
            </span>
            <el-button data-test="reload-canvas" :title="pe('canvas.reloadTitle')" @click="reloadCanvas">{{ pe('canvas.reload') }}</el-button>
          </div>
          <p class="pe3__hint">{{ pe('canvas.hint') }}</p>
          <div v-if="canvasMode === 'fallback' && !fallbackBannerDismissed" class="pe3__fb-banner" data-test="fallback-banner">
            <span class="pe3__fb-banner-text">{{ pe('canvas.fallbackBanner') }}</span>
            <el-button data-test="fallback-retry" @click="retryCanvasConnection">{{ pe('canvas.fallbackRetry') }}</el-button>
            <button type="button" class="pe3__fb-banner-close" data-test="fallback-banner-dismiss" :title="pe('canvas.fallbackDismiss')" @click="fallbackBannerDismissed = true">✕</button>
          </div>
          <div class="pe3__canvas-stage" :style="canvasStageStyle" data-test="canvas-stage">
            <div class="pe3__canvas-scaler">
              <iframe
                v-if="page && canvasMode === 'iframe'"
                ref="canvasFrameRef"
                :key="canvasNonce"
                :src="canvasUrl"
                class="pe3__canvas-frame"
                :style="canvasFrameStyle"
                data-test="canvas-frame"
                :title="pe('canvas.aria')"
                @load="onCanvasFrameLoad"
              />
              <FallbackCanvas
                v-else-if="page"
                class="pe3__canvas-frame"
                :style="canvasFrameStyle"
                :regions="fallbackRegions"
                :selected-id="selectedNodeId"
                :drag-payload="dragPayload"
                @select="selectNode"
                @duplicate="duplicate"
                @remove="remove"
                @node-dragstart="onFallbackNodeDragStart"
                @node-dragend="onDragEnd"
                @drop-at="onFallbackDropAt"
              />
            </div>
          </div>
        </section>

        <!-- 页面设置：页面级属性（标题/主题/投放端/路由），与节点选中无关，始终可见 -->
        <section class="pe3__page-settings" data-test="page-settings">
          <h3>{{ pe('pageSettings.title') }}</h3>
          <p class="pe3__hint">{{ pe('pageSettings.hint') }}</p>
          <template v-if="pageSettings">
            <div class="pe3__field">
              <label>{{ pe('pageSettings.titleLabel') }}</label>
              <el-input v-model="titleDraft" data-test="page-settings-title" @change="onTitleChange" />
            </div>
            <div class="pe3__field">
              <label :title="pe('pageSettings.titleI18nHint')">{{ pe('pageSettings.titleI18nLabel') }}</label>
              <el-input
                v-model="titleI18nKeyDraft"
                data-test="page-settings-title-i18n"
                :placeholder="pe('props.i18nKeyPlaceholder')"
                clearable
                @change="onTitleI18nKeyChange"
              />
            </div>
            <div class="pe3__field">
              <label>{{ pe('pageSettings.themeLabel') }}</label>
              <el-select v-model="themeDraft" data-test="page-settings-theme" @change="onThemeChange">
                <el-option value="" :label="pe('pageSettings.themeNone')" />
                <el-option
                  v-for="theme in themeOptions"
                  :key="theme.ref"
                  :value="theme.ref"
                  :disabled="theme.withdrawn === true"
                  :label="theme.withdrawn === true ? `${themeNameOf(theme.ref, theme.displayName)} · ${pe('pageSettings.themeWithdrawn')}` : themeNameOf(theme.ref, theme.displayName)"
                />
              </el-select>
              <div v-if="themeSwatches.length > 0" class="pe3__theme-swatch" data-test="page-settings-theme-swatch">
                <span
                  v-for="swatch in themeSwatches"
                  :key="swatch.token"
                  class="pe3__theme-dot"
                  :data-test="`theme-dot-${swatch.token}`"
                  :style="{ background: swatch.value }"
                  :title="`${swatch.token}: ${swatch.value}`"
                />
              </div>
              <!--
                「跟随小程序皮肤」没有 token 可摊开：这里给一句话说清它会跟着什么变，
                否则运营只看到下拉名字，会以为"没配色 = 没有主题"。
              -->
              <div v-else-if="activeTheme?.inheritsSkin === true" class="pe3__theme-inherit" data-test="page-settings-theme-inherit">
                {{ pe('pageSettings.themeInheritHint') }}
              </div>
            </div>
            <div class="pe3__field">
              <label>{{ pe('pageSettings.targetLabel') }}</label>
              <div class="pe3__target-group" data-test="page-settings-target">
                <el-checkbox
                  v-for="option in targetOptions"
                  :key="option.value"
                  :model-value="pageSettings.target.includes(option.value)"
                  :data-test="`page-settings-target-${option.value}`"
                  @change="onTargetToggle(option.value, $event)"
                >{{ pe(option.label) }}</el-checkbox>
              </div>
            </div>
            <div class="pe3__field">
              <label>{{ pe('pageSettings.routeH5Label') }}</label>
              <el-input v-model="routeH5Draft" data-test="page-settings-route-h5" @change="onRouteH5Change" />
            </div>
            <div class="pe3__field">
              <label>{{ pe('pageSettings.routeMiniLabel') }}</label>
              <el-input v-model="routeMiniDraft" data-test="page-settings-route-mini" @change="onRouteMiniChange" />
            </div>

            <!-- 页面级外观：背景 / 导航栏 / 分享。三项都写进 pageMeta，随草稿保存与发布。 -->
            <div class="pe3__field">
              <label :title="pe('pageSettings.backgroundHint')">{{ pe('pageSettings.backgroundLabel') }}</label>
              <div class="pe3__inline">
                <ColorPicker
                  :model-value="pageBackgroundDraft"
                  @update:model-value="onPageBackgroundChange"
                />
                <button
                  v-if="pageBackgroundDraft"
                  type="button"
                  class="pe3__link-btn"
                  data-test="page-settings-background-clear"
                  @click="onPageBackgroundClear"
                >{{ pe('pageSettings.clear') }}</button>
              </div>
            </div>
            <div class="pe3__field">
              <label :title="pe('pageSettings.navigationHint')">{{ pe('pageSettings.navigationLabel') }}</label>
              <el-select v-model="navigationStyleDraft" data-test="page-settings-navigation-style" @change="onNavigationChange">
                <el-option value="" :label="pe('pageSettings.navigationDefault')" />
                <el-option value="custom" :label="pe('pageSettings.navigationCustom')" />
              </el-select>
            </div>
            <template v-if="navigationStyleDraft === 'custom'">
              <div class="pe3__field">
                <label>{{ pe('pageSettings.navigationTitleLabel') }}</label>
                <el-input
                  v-model="navigationTitleDraft"
                  data-test="page-settings-navigation-title"
                  :placeholder="pe('pageSettings.navigationTitlePlaceholder')"
                  @change="onNavigationChange"
                />
              </div>
              <div class="pe3__field">
                <label :title="pe('pageSettings.i18nHint')">{{ pe('pageSettings.navigationTitleI18nLabel') }}</label>
                <el-input
                  v-model="navigationTitleI18nKeyDraft"
                  data-test="page-settings-navigation-title-i18n"
                  :placeholder="pe('props.i18nKeyPlaceholder')"
                  clearable
                  @change="onNavigationChange"
                />
              </div>
              <div class="pe3__field">
                <label>{{ pe('pageSettings.navigationBgLabel') }}</label>
                <ColorPicker :model-value="navigationBgDraft" @update:model-value="onNavigationBgChange" />
              </div>
              <div class="pe3__field">
                <label :title="pe('pageSettings.navigationTextHint')">{{ pe('pageSettings.navigationTextLabel') }}</label>
                <el-select v-model="navigationTextDraft" data-test="page-settings-navigation-text" @change="onNavigationChange">
                  <el-option value="" :label="pe('pageSettings.navigationTextAuto')" />
                  <el-option value="#000000" :label="pe('pageSettings.navigationTextBlack')" />
                  <el-option value="#ffffff" :label="pe('pageSettings.navigationTextWhite')" />
                </el-select>
              </div>
            </template>
            <div class="pe3__field">
              <label :title="pe('pageSettings.shareHint')">{{ pe('pageSettings.shareLabel') }}</label>
              <el-input
                v-model="shareTitleDraft"
                data-test="page-settings-share-title"
                :placeholder="pe('pageSettings.shareTitlePlaceholder')"
                @change="onShareChange"
              />
            </div>
            <div class="pe3__field">
              <label :title="pe('pageSettings.i18nHint')">{{ pe('pageSettings.shareTitleI18nLabel') }}</label>
              <el-input
                v-model="shareTitleI18nKeyDraft"
                data-test="page-settings-share-title-i18n"
                :placeholder="pe('props.i18nKeyPlaceholder')"
                clearable
                @change="onShareChange"
              />
            </div>
            <div class="pe3__field">
              <label>{{ pe('pageSettings.shareDescLabel') }}</label>
              <el-input
                v-model="shareDescDraft"
                data-test="page-settings-share-desc"
                :placeholder="pe('pageSettings.shareDescPlaceholder')"
                @change="onShareChange"
              />
            </div>
            <div class="pe3__field">
              <label :title="pe('pageSettings.shareImageHint')">{{ pe('pageSettings.shareImageLabel') }}</label>
              <el-input
                v-model="shareImageDraft"
                data-test="page-settings-share-image"
                :placeholder="pe('pageSettings.shareImagePlaceholder')"
                @change="onShareChange"
              />
            </div>

            <p class="pe3__hint" data-test="page-settings-template">
              {{ pe('pageSettings.templateLabel') }}：{{ pageTemplateNameOf() || pe('pageSettings.templateNone') }}
            </p>
          </template>
        </section>

        <!-- 属性 + 校验 -->
        <section ref="propsPanelRef" class="pe3__props" data-test="props-panel">
          <h3>{{ pe('props.title') }}</h3>
          <p v-if="!selectedNode" class="pe3__hint">{{ pe('props.empty') }}</p>
          <template v-else>
            <p class="pe3__hint pe3__breadcrumb" data-test="selected-breadcrumb">
              <template v-for="(crumb, index) in selectedBreadcrumb" :key="crumb.id">
                <span v-if="index > 0" class="pe3__breadcrumb-sep">›</span>
                <a
                  class="pe3__breadcrumb-item"
                  :class="{ 'is-current': index === selectedBreadcrumb.length - 1 }"
                  :data-test="`breadcrumb-${crumb.id}`"
                  @click="selectBreadcrumb(crumb)"
                >{{ crumb.label }}</a>
              </template>
            </p>
            <!-- 属性搜索：字段多的组件（swiper-banner/product-info）不必滚动找字段 -->
            <el-input
              v-if="propFields.length > 6"
              v-model="propsSearch"
              class="pe3__palette-search"
              data-test="props-search"
              :placeholder="pe('props.searchPlaceholder')"
              clearable
            />
            <p v-if="propsSearch.trim() && filteredPropFields.length === 0" class="pe3__hint" data-test="props-empty">
              {{ pe('props.noMatch') }}
            </p>
            <div v-for="field in filteredPropFields" :key="field.key" class="pe3__field">
              <label>
                {{ field.key }}<em v-if="field.required">{{ pe('props.required') }}</em>
                <abbr
                  v-if="field.desc"
                  class="pe3__field-help"
                  :title="field.desc"
                  :data-test="`prop-desc-${field.key}`"
                >?</abbr>
              </label>
              <el-select
                v-if="field.enumValues"
                :model-value="String(propOf(field.key) ?? '')"
                :placeholder="pe('common.select')"
                @change="(value: string | number | boolean) => setProp(field.key, String(value))"
              >
                <el-option v-for="opt in field.enumValues" :key="String(opt)" :value="String(opt)" :label="String(opt)" />
              </el-select>
              <el-input-number
                v-else-if="field.type === 'number'"
                :model-value="Number(propOf(field.key) ?? 0)"
                :min="field.minimum"
                :max="field.maximum"
                @change="(value: number | undefined) => setProp(field.key, Number(value ?? 0))"
              />
              <el-switch
                v-else-if="field.type === 'boolean'"
                :model-value="propOf(field.key) === true"
                @change="(value: string | number | boolean) => setProp(field.key, value === true)"
              />
              <!-- 结构化编辑：数组（slides/items/images）与对象（image.asset）共用一套行渲染，
                   对象字段按"单行"处理，让选图走素材库选择 + 预览而不是手写 JSON -->
              <template v-else-if="field.itemProperties">
                <div class="pe3__array" :data-test="`prop-array-${field.key}`">
                  <p v-if="structuredRowsOf(field).length === 0" class="pe3__hint">{{ pe('assetPicker.noEntries') }}</p>
                  <div
                    v-for="(item, itemIndex) in structuredRowsOf(field)"
                    :key="itemIndex"
                    class="pe3__array-row"
                    :data-test="`prop-array-${field.key}-row-${itemIndex}`"
                  >
                    <span v-if="field.type === 'array'" class="pe3__array-index">{{ itemIndex + 1 }}</span>
                    <div v-for="itemProp in field.itemProperties" :key="itemProp.key" class="pe3__array-cell">
                      <label :title="itemProp.desc ?? undefined" :data-test="`prop-item-desc-${field.key}-${itemProp.key}`">{{ itemProp.key }}<em v-if="itemProp.required">{{ pe('props.required') }}</em></label>
                      <el-select
                        v-if="itemProp.enumValues"
                        :data-test="`prop-array-${field.key}-${itemIndex}-${itemProp.key}`"
                        :model-value="String(itemValueOf(item, itemProp.key) ?? '')"
                        :placeholder="pe('common.select')"
                        @change="(value: string | number | boolean) => setArrayItemValue(field.key, itemIndex, itemProp.key, String(value))"
                      >
                        <el-option v-for="opt in itemProp.enumValues" :key="String(opt)" :value="String(opt)" :label="String(opt)" />
                      </el-select>
                      <el-input-number
                        v-else-if="itemProp.type === 'number'"
                        :data-test="`prop-array-${field.key}-${itemIndex}-${itemProp.key}`"
                        :model-value="Number(itemValueOf(item, itemProp.key) ?? 0)"
                        :min="itemProp.minimum"
                        :max="itemProp.maximum"
                        @change="(value: number | undefined) => setArrayItemValue(field.key, itemIndex, itemProp.key, Number(value ?? 0))"
                      />
                      <el-switch
                        v-else-if="itemProp.type === 'boolean'"
                        :data-test="`prop-array-${field.key}-${itemIndex}-${itemProp.key}`"
                        :model-value="itemValueOf(item, itemProp.key) === true"
                        @change="(value: string | number | boolean) => setArrayItemValue(field.key, itemIndex, itemProp.key, value === true)"
                      />
                      <el-input
                        v-else
                        :data-test="`prop-array-${field.key}-${itemIndex}-${itemProp.key}`"
                        :model-value="String(itemValueOf(item, itemProp.key) ?? '')"
                        @update:model-value="(value: string) => setArrayItemValue(field.key, itemIndex, itemProp.key, value)"
                        @change="(value: string) => setArrayItemValue(field.key, itemIndex, itemProp.key, value)"
                      />
                      <div v-if="isAssetKey(itemProp.key)" class="pe3__asset-line">
                        <el-button
                          :data-test="`asset-preview-${itemIndex}-${itemProp.key}`"
                          :disabled="assetPreviewOf(itemIndex, itemProp.key)?.status === 'loading'"
                          @click="onPreviewAsset(field.key, itemIndex, itemProp.key)"
                        >
                          {{ assetPreviewOf(itemIndex, itemProp.key)?.status === 'loading' ? pe('assetPicker.previewLoading') : pe('assetPicker.preview') }}
                        </el-button>
                        <el-button
                          :data-test="`asset-pick-${itemIndex}-${itemProp.key}`"
                          @click="onToggleAssetPicker(field.key, itemIndex, itemProp.key)"
                        >
                          {{ pickerOpenFor(field.key, itemIndex, itemProp.key) ? pe('assetPicker.collapse') : pe('assetPicker.pick') }}
                        </el-button>
                        <label class="pe3__audit-mode" data-test="asset-audit-mode" :title="pe('assetPicker.auditModeHint')">
                          <el-switch
                            v-model="auditPreviewMode"
                            :data-test="`asset-audit-switch-${itemIndex}-${itemProp.key}`"
                          />
                          {{ pe('assetPicker.auditMode') }}
                        </label>
                        <img
                          v-if="assetPreviewOf(itemIndex, itemProp.key)?.status === 'ok'"
                          :src="assetPreviewOf(itemIndex, itemProp.key)?.url"
                          class="pe3__asset-thumb"
                          data-test="asset-thumb"
                          :alt="pe('assetPicker.previewAlt')"
                        />
                        <span
                          v-if="assetPreviewOf(itemIndex, itemProp.key)?.status === 'ok' && assetPreviewOf(itemIndex, itemProp.key)?.moderationState"
                          class="pe3__audit-state"
                          :data-test="`asset-audit-state-${itemIndex}-${itemProp.key}`"
                        >{{ assetPreviewOf(itemIndex, itemProp.key)?.moderationState }}</span>
                        <span
                          v-if="assetPreviewOf(itemIndex, itemProp.key)?.status === 'error'"
                          class="pe3__field-error"
                          data-test="asset-preview-error"
                        >{{ assetPreviewOf(itemIndex, itemProp.key)?.error }}</span>
                      </div>
                      <div
                        v-if="pickerOpenFor(field.key, itemIndex, itemProp.key)"
                        class="pe3__asset-picker"
                        :data-test="`asset-picker-${itemIndex}-${itemProp.key}`"
                      >
                        <div class="pe3__asset-upload">
                          <input
                            ref="assetFileInput"
                            type="file"
                            :accept="UPLOAD_ACCEPT"
                            class="pe3__visually-hidden"
                            data-test="asset-upload-input"
                            @change="onUploadFileChange"
                          />
                          <el-button
                            class="pe3__array-add"
                            data-test="asset-upload-button"
                            :disabled="assetPicker?.uploading"
                            @click="assetFileInput?.click()"
                          >{{ assetPicker?.uploading ? pe('assetPicker.uploading') : pe('assetPicker.upload') }}</el-button>
                          <span
                            v-if="assetPicker?.uploadMessage"
                            class="pe3__hint"
                            data-test="asset-upload-message"
                          >{{ assetPicker.uploadMessage }}</span>
                        </div>
                        <p v-if="assetPicker?.error" class="pe3__field-error" data-test="asset-picker-error">{{ assetPicker.error }}</p>
                        <p v-else-if="assetPicker?.items.length === 0 && !assetPicker?.loading" class="pe3__hint">{{ pe('assetPicker.empty') }}</p>
                        <button
                          v-for="item in assetPicker?.items ?? []"
                          :key="item.id"
                          class="pe3__asset-option"
                          :data-test="`asset-option-${item.id}`"
                          :title="`${item.mimeType} · ${Math.max(1, Math.round(item.sizeBytes / 1024))}KB`"
                          @click="onChooseAsset(item)"
                        >
                          <span class="pe3__asset-option-id">{{ item.id.slice(0, 13) }}…</span>
                          <span class="pe3__asset-option-meta">{{ item.mimeType }}</span>
                        </button>
                        <el-button
                          v-if="assetPicker?.hasMore"
                          class="pe3__array-add"
                          :disabled="assetPicker?.loading"
                          data-test="asset-picker-more"
                          @click="onLoadMoreAssets"
                        >{{ assetPicker?.loading ? pe('assetPicker.loading') : pe('assetPicker.loadMore') }}</el-button>
                      </div>
                    </div>
                    <span class="pe3__array-actions">
                      <el-button :title="pe('tree.moveUp')" :data-test="`prop-array-${field.key}-up-${itemIndex}`" @click="moveArrayItem(field.key, itemIndex, -1)">↑</el-button>
                      <el-button :title="pe('tree.moveDown')" :data-test="`prop-array-${field.key}-down-${itemIndex}`" @click="moveArrayItem(field.key, itemIndex, 1)">↓</el-button>
                      <el-button :title="pe('tree.remove')" :data-test="`prop-array-${field.key}-remove-${itemIndex}`" @click="removeArrayItem(field.key, itemIndex)">✕</el-button>
                    </span>
                  </div>
                  <el-button
                    class="pe3__array-add"
                    :data-test="`prop-array-${field.key}-add`"
                    :disabled="field.itemMaxItems !== undefined && arrayItemsOf(field.key).length >= field.itemMaxItems"
                    @click="addArrayItem(field)"
                  >{{ pe('assetPicker.addItem') }}</el-button>
                </div>
              </template>
              <el-input
                v-else-if="field.type === 'array' || field.type === 'object'"
                type="textarea"
                class="pe3__json"
                :spellcheck="false"
                :data-test="`prop-json-${field.key}`"
                :model-value="jsonTextOf(field.key)"
                @update:model-value="(value: string) => onJsonTextInput(field.key, value)"
                @change="(value: string) => setJsonProp(field.key, value)"
              />
              <el-input
                v-else
                :data-test="`prop-input-${field.key}`"
                :model-value="propTextOf(field.key)"
                @update:model-value="(value: string) => onPropTextInput(field.key, value)"
                @change="(value: string) => onPropTextChange(field.key, value)"
              />
              <!-- 循环条目字段：节点在 repeat-container 子树内时，直接选 `$item.<field>`，不再手写路径 -->
              <el-select
                v-if="field.type === 'string' && selectedItemFields.length > 0"
                class="pe3__item-field"
                clearable
                :data-test="`prop-item-field-${field.key}`"
                :model-value="String(propOf(field.key) ?? '').startsWith('$item.') ? String(propOf(field.key)) : ''"
                :placeholder="pe('props.itemFieldPlaceholder')"
                @change="(value: string) => setProp(field.key, String(value))"
                @clear="() => setProp(field.key, '')"
              >
                <el-option v-for="itemField in selectedItemFields" :key="itemField.name" :value="`$item.${itemField.name}`" :label="`$item.${itemField.name}`" />
              </el-select>
              <!-- 文案语言键：字面值仍是运营兜底，填了 key 后运行时按当前语言取词（见契约 LOWCODE_I18N_KEY_PROP_SUFFIX）。
                   仅文本类字段提供；空串=未配置，校验器按缺键回退处理。 -->
              <el-input
                v-if="supportsI18nKey(field)"
                class="pe3__i18n-key"
                :data-test="`prop-i18n-${field.key}`"
                :model-value="String(propOf(`${field.key}I18nKey`) ?? '')"
                :placeholder="pe('props.i18nKeyPlaceholder')"
                clearable
                @update:model-value="(value: string) => setProp(`${field.key}I18nKey`, value)"
                @change="(value: string) => setProp(`${field.key}I18nKey`, value.trim())"
              />
              <p
                v-if="jsonFieldErrors[field.key]"
                class="pe3__field-error"
                :data-test="`prop-json-${field.key}-error`"
              >
                {{ jsonFieldErrors[field.key] }}
              </p>
            </div>

            <h4>{{ pe('props.styleTitle') }}</h4>
            <p v-if="styleSurfaceHint" class="pe3__field-hint" data-test="style-surface-hint">
              {{ pe('props.styleSurfaceHint') }}
            </p>
            <div v-if="selectedA11yWarnings.length > 0" class="pe3__a11y-warn" role="status" data-test="a11y-warnings">
              <p v-for="warning in selectedA11yWarnings" :key="warning.kind">
                {{ warning.kind === 'fontSize'
                  ? pe('props.a11yFontSize', { size: warning.size })
                  : pe('props.a11yContrast', { ratio: warning.ratio }) }}
              </p>
            </div>
            <!-- 控件类别由 style-spec 的 kind 决定：颜色用取色器、数字用带值域的步进框、
                 枚举用下拉、padding/margin 用「数值 + 单位」两段、其余走文本。
                 label 仍显示原始键名（画布缩放/自由坐标的既有用例按 label==='width' 定位输入框）。 -->
            <div
              v-for="field in styleFields"
              :key="field.key"
              class="pe3__field"
              :data-style-kind="field.kind"
              role="group"
              :aria-label="field.key"
            >
              <label :title="styleTitleOf(field.key, field.hint, field.label)">{{ field.key }}</label>
              <!-- 颜色：分组预设色板 + HEX 直输（ColorPicker 输出仍是协议合法的 #RRGGBB） -->
              <ColorPicker
                v-if="field.kind === 'color'"
                :model-value="colorSwatchOf(field.key)"
                @update:model-value="(value: string) => setStyle(field.key, value)"
              />
              <!-- 数字：fontSize / borderRadius 走增强配置器（预设档 + 联动可视化），
                   其余数字键（borderWidth/opacity）保持原有步进框 -->
              <!-- 数字：fontSize 走增强配置器（预设档 + 步进框）；
                   borderRadius 及四角独立键（borderTopLeftRadius 等）走圆角配置器：
                   简写键四角联动，单角键只渲该角输入（2026-10-28 边角独立） -->
              <SizeInput
                v-else-if="field.kind === 'number' && field.key === 'fontSize'"
                kind="number"
                :model-value="numberStyleOf(field.key)"
                :min="field.minimum"
                :max="field.maximum"
                :step="field.step ?? 1"
                @update:model-value="(value) => onNumberInputValue(field.key, value)"
              />
              <SizeInput
                v-else-if="field.kind === 'number' && isRadiusControlKey(field.key)"
                kind="radius"
                :corner="cornerOfKey(field.key)"
                :model-value="numberStyleOf(field.key)"
                :min="field.minimum"
                :max="field.maximum"
                @update:model-value="(value) => onNumberInputValue(field.key, value)"
              />
              <el-input-number
                v-else-if="field.kind === 'number'"
                :model-value="numberStyleOf(field.key)"
                :min="field.minimum"
                :max="field.maximum"
                :step="field.step ?? 1"
                @update:model-value="(value: number | null | undefined) => setNumberStyle(field.key, value)"
              />
              <!-- 字体类枚举：fontWeight / textAlign 走图标/分段按钮组（只渲染协议允许的值），
                   其余枚举（overflow）保留下拉 -->
              <FontControls
                v-else-if="field.kind === 'enum' && field.key === 'fontWeight'"
                variant="weight"
                :model-value="String(styleOf(field.key) ?? '')"
                :options="enumValuesOf(field.key)"
                @update:model-value="(value: string) => setStyle(field.key, value)"
              />
              <FontControls
                v-else-if="field.kind === 'enum' && field.key === 'textAlign'"
                variant="align"
                :model-value="String(styleOf(field.key) ?? '')"
                :options="enumValuesOf(field.key)"
                @update:model-value="(value: string) => setStyle(field.key, value)"
              />
              <el-select
                v-else-if="field.kind === 'enum'"
                clearable
                :model-value="String(styleOf(field.key) ?? '')"
                @update:model-value="(value: string) => setStyle(field.key, value === '' ? undefined : value)"
              >
                <el-option
                  v-for="option in enumValuesOf(field.key)"
                  :key="option"
                  :label="option"
                  :value="option"
                />
              </el-select>
              <!-- 间距（padding/margin）：四边联动 + 单位三档（SizeInput 内部恰好渲染 rpx/px/percent）；
                   单向键（marginTop/距前一行间隔、marginBottom/后面空行等）只渲该向一个输入 -->
              <div v-else-if="field.kind === 'length'" class="pe3__length-pair" :data-test="`style-length-${field.key}`">
                <SizeInput
                  kind="spacing"
                  :side="sideOfKey(field.key)"
                  :model-value="lengthOf(field.key)"
                  @update:model-value="(value) => onLengthInputValue(field.key, value)"
                />
              </div>
              <el-input
                v-else
                :model-value="String(styleOf(field.key) ?? '')"
                @change="(value: string) => setStyle(field.key, value)"
              />
            </div>

            <!-- 协议里有、本组件不开放的键：显示为禁用行，让"这条样式不吃"看得见，
                 而不是控件凭空少掉被读成编辑器坏了。 -->
            <div
              v-for="field in lockedStyleFields"
              :key="`locked-${field.key}`"
              class="pe3__locked"
              :data-test="`style-locked-${field.key}`"
              role="group"
              :aria-label="field.key"
            >
              <label :title="styleTitleOf(field.key, field.hint, field.label)">{{ field.key }}</label>
              <el-input disabled :model-value="''" />
            </div>

            <!-- 多选批量样式：选中 >1 项时，把同一样式键值一次写入所有 manifest 允许的节点。
                 键候选是各组件白名单的并集（按支持数降序，完全不支持的不入列）；
                 核心层单次提交 ⇒ 一步撤销整体回退。 -->
            <template v-if="selectionGeometry.count > 1">
              <h4>{{ pe('batchStyle.title') }}</h4>
              <p class="pe3__hint">{{ pe('batchStyle.hint', { n: selectionGeometry.count }) }}</p>
              <div class="pe3__field">
                <label>{{ pe('batchStyle.keyLabel') }}</label>
                <el-select v-model="batchStyleKey" data-test="batch-style-key" :placeholder="pe('batchStyle.selectKey')">
                  <el-option
                    v-for="option in batchStyleKeyOptions"
                    :key="option.key"
                    :value="option.key"
                    :label="`${option.key}（${option.support}/${option.total}）`"
                  />
                </el-select>
              </div>
              <div class="pe3__field" :data-style-kind="batchStyleSpec?.kind">
                <label :title="styleLabelOf(batchStyleKey, batchStyleSpec?.label ?? batchStyleKey)">{{ batchStyleKey }}</label>
                <ColorPicker
                  v-if="batchStyleSpec?.kind === 'color'"
                  data-test="batch-style-color"
                  :model-value="batchColorValue"
                  @update:model-value="(value: string) => { batchColorValue = value }"
                />
                <el-input-number
                  v-else-if="batchStyleSpec?.kind === 'number'"
                  data-test="batch-style-number"
                  :model-value="batchNumberValue"
                  :min="batchStyleSpec?.minimum"
                  :max="batchStyleSpec?.maximum"
                  :step="batchStyleSpec?.step ?? 1"
                  @update:model-value="(value: number | null | undefined) => { batchNumberValue = value ?? undefined }"
                />
                <el-select
                  v-else-if="batchStyleSpec?.kind === 'enum'"
                  data-test="batch-style-enum"
                  :model-value="batchEnumValue"
                  @update:model-value="(value: string) => { batchEnumValue = value }"
                >
                  <el-option v-for="opt in batchStyleSpec?.enumValues ?? []" :key="opt" :value="opt" :label="opt" />
                </el-select>
                <SizeInput
                  v-else-if="batchStyleSpec?.kind === 'length'"
                  kind="spacing"
                  data-test="batch-style-length"
                  :model-value="batchLengthValue"
                  @update:model-value="(value) => { batchLengthValue = typeof value === 'object' && value !== null ? value : (typeof value === 'number' ? { value: value } : undefined) }"
                />
                <el-input
                  v-else
                  data-test="batch-style-text"
                  :model-value="batchTextValue"
                  @update:model-value="(value: string) => { batchTextValue = value }"
                />
              </div>
              <div class="pe3__field">
                <el-button data-test="batch-style-apply" @click="applyBatchStyle">{{ pe('batchStyle.apply') }}</el-button>
              </div>
            </template>

            <h4>{{ pe('props.visibleWhenTitle') }}</h4>
            <p class="pe3__hint">{{ selectedNodeTransactionCritical ? pe('props.visibleWhenBlockedHint') : pe('props.visibleWhenHint') }}</p>
            <p v-if="selectedItemFields.length > 0" class="pe3__hint" data-test="visible-when-item-hint">{{ pe('props.visibleWhenItemHint') }}</p>
            <div v-if="!selectedNodeVisibleWhen && !visibleWhenEditing" class="pe3__field">
              <el-button v-if="!selectedNodeTransactionCritical" data-test="visible-when-add" @click="startVisibleWhenEdit">{{ pe('props.visibleWhenAdd') }}</el-button>
            </div>
            <template v-else>
              <div class="pe3__field">
                <label>{{ pe('props.visibleWhenField') }}</label>
                <el-input
                  data-test="visible-when-field"
                  :model-value="visibleWhenDraft.fieldPath"
                  :placeholder="selectedItemFields.length > 0 ? '$item.state' : 'state'"
                  @update:model-value="(value: string) => { visibleWhenDraft.fieldPath = value; }"
                />
              </div>
              <div class="pe3__field">
                <label>{{ pe('props.visibleWhenOperator') }}</label>
                <el-select data-test="visible-when-operator" :model-value="visibleWhenDraft.operator" @change="(value: string | number | boolean) => { visibleWhenDraft.operator = String(value); }">
                  <el-option value="eq" :label="pe('props.visibleWhenOpEq')" />
                  <el-option value="ne" :label="pe('props.visibleWhenOpNe')" />
                  <el-option value="exists" :label="pe('props.visibleWhenOpExists')" />
                  <el-option value="not_exists" :label="pe('props.visibleWhenOpNotExists')" />
                </el-select>
              </div>
              <div v-if="visibleWhenDraft.operator === 'eq' || visibleWhenDraft.operator === 'ne'" class="pe3__field">
                <label>{{ pe('props.visibleWhenValue') }}</label>
                <el-input
                  data-test="visible-when-value"
                  :model-value="visibleWhenDraft.value"
                  :placeholder="'PUBLISHED'"
                  @update:model-value="(value: string) => { visibleWhenDraft.value = value; }"
                />
              </div>
              <p v-if="visibleWhenError" class="pe3__field-error" data-test="visible-when-error">{{ visibleWhenError }}</p>
              <div class="pe3__action-actions">
                <el-button class="pe3__array-add" data-test="visible-when-apply" :disabled="!selectedNode" @click="applyVisibleWhen">{{ pe('props.visibleWhenApply') }}</el-button>
                <el-button data-test="visible-when-clear" :disabled="!selectedNode" @click="clearVisibleWhen">{{ pe('props.visibleWhenClear') }}</el-button>
              </div>
            </template>

            <h4>{{ pe('events.title') }}</h4>
            <p v-if="selectedNodeEvents.length === 0" class="pe3__hint">
              {{ pe('events.empty', { events: selectedEventNames.join(' / ') || pe('events.none') }) }}
            </p>
            <div v-for="evt in selectedNodeEvents" :key="evt.event" class="pe3__event-row" :data-test="`event-row-${evt.event}`">
              <span class="pe3__event-name">{{ evt.event }}</span>
              <span class="pe3__event-target" :data-test="`event-target-${evt.event}`">{{ actionDisplayName(String(evt.actionId)) }}</span>
              <el-button :data-test="`event-unbind-${evt.event}`" @click="onUnbindEvent(evt.event)">{{ pe('events.unbind') }}</el-button>
            </div>
            <template v-if="addableEventNames.length > 0">
              <div class="pe3__event-add">
                <el-select v-model="pendingEvent" data-test="event-add-name" :placeholder="pe('events.selectEvent')">
                  <el-option v-for="name in addableEventNames" :key="name" :value="name" :label="name" />
                </el-select>
                <el-select v-model="pendingMode" data-test="event-add-mode">
                  <el-option value="new" :label="pe('events.newAction')" />
                  <el-option value="existing" :label="pe('events.refAction')" />
                </el-select>
                <el-select
                  v-if="pendingMode === 'existing'"
                  v-model="pendingExistingActionId"
                  data-test="event-add-existing"
                  :placeholder="pe('pageActions.selectAction')"
                >
                  <el-option v-for="action in pageActions" :key="String(action.id)" :value="String(action.id)" :label="actionDisplayName(String(action.id))" />
                </el-select>
                <el-button
                  data-test="event-add-submit"
                  :disabled="!pendingEvent || (pendingMode === 'existing' && !pendingExistingActionId)"
                  @click="onStartBindEvent"
                >{{ pe('events.next') }}</el-button>
              </div>
            </template>
            <p v-else-if="selectedNodeEvents.length > 0" class="pe3__hint">{{ pe('events.allBound') }}</p>
          </template>

          <h3>{{ pe('validation.title') }}</h3>
          <p class="pe3__hint">{{ pe('validation.errors', { n: report.errors.length }) }} · {{ pe('validation.warnings', { n: report.warnings.length }) }}</p>
          <!-- 校验问题可定位：路径里能解析出节点 id 时给一个"定位"按钮，跳到出错节点 -->
          <ul class="pe3__issues">
            <li v-for="issue in report.errors" :key="`e-${issue.path}-${issue.code}`" class="pe3__issue pe3__issue--error">
              <span class="pe3__issue-text" :data-test="`issue-text-${issue.path}-${issue.code}`">[{{ issue.code }}] {{ issue.path }}：{{ issueMsg(issue) }}</span>
              <button
                v-if="nodeIdFromIssuePath(issue.path)"
                type="button"
                class="pe3__issue-locate"
                :data-test="`issue-locate-${nodeIdFromIssuePath(issue.path)}`"
                :title="pe('validation.locate')"
                @click="locateIssue(issue.path)"
              >{{ pe('validation.locate') }}</button>
            </li>
            <li v-for="issue in report.warnings" :key="`w-${issue.path}-${issue.code}`" class="pe3__issue pe3__issue--warn">
              <span class="pe3__issue-text" :data-test="`issue-warn-${issue.path}-${issue.code}`">[{{ issue.code }}] {{ issue.path }}：{{ issueMsg(issue) }}</span>
            </li>
          </ul>

          <h3>{{ pe('pageActions.title') }}</h3>
          <p class="pe3__hint">{{ pe('pageActions.hint') }}</p>
          <p v-if="pageActions.length === 0" class="pe3__hint">{{ pe('pageActions.empty') }}</p>
          <div v-for="action in pageActions" :key="String(action.id)" class="pe3__event-row" :data-test="`action-row-${action.id}`">
            <span class="pe3__event-target">{{ actionDisplayName(String(action.id)) }}</span>
            <span class="pe3__node-actions">
              <el-button :data-test="`action-edit-${action.id}`" :title="pe('pageActions.edit')" @click="onEditAction(String(action.id))">{{ pe('pageActions.edit') }}</el-button>
              <el-button :data-test="`action-remove-${action.id}`" :title="pe('tree.remove')" @click="onDeleteAction(String(action.id))">✕</el-button>
            </span>
          </div>
          <el-button class="pe3__array-add" data-test="action-create" @click="onCreateAction">{{ pe('pageActions.create') }}</el-button>

          <template v-if="actionEdit">
            <div class="pe3__action-editor" data-test="action-editor">
              <h4>{{ actionEditHeading }}</h4>
              <div class="pe3__field">
                <label>{{ pe('pageActions.actionType') }}</label>
                <el-select
                  data-test="action-type"
                  :disabled="actionEdit.purpose === 'edit' && !!actionEdit.actionId"
                  :model-value="actionEdit.actionType"
                  @change="(value: string | number | boolean) => onActionTypeChange(String(value))"
                >
                  <el-option v-for="m in LOWCODE_ACTION_TYPES" :key="m.actionType" :value="m.actionType" :label="actionNameOf(m.actionType)" />
                </el-select>
              </div>
              <p class="pe3__hint">{{ actionEdit ? actionDescOf(actionEdit.actionType) : '' }}</p>
              <div v-for="field in actionEditVisibleFields" :key="field.key" class="pe3__field">
                <label>
                  {{ actionEdit ? actionFieldLabelOf(actionEdit.actionType, field.key, field.label) : field.label }}<em v-if="field.required">{{ pe('props.required') }}</em>
                  <abbr v-if="field.desc" class="pe3__field-help" :title="field.desc" :data-test="`action-field-desc-${field.key}`">?</abbr>
                </label>
                <el-select
                  v-if="field.enumValues"
                  :data-test="`action-field-${field.key}`"
                  :model-value="String(actionEdit.config[field.key] ?? '')"
                  :placeholder="pe('common.select')"
                  @change="(value: string | number | boolean) => setActionField(field.key, String(value))"
                >
                  <el-option v-for="opt in field.enumValues" :key="String(opt)" :value="String(opt)" :label="String(opt)" />
                </el-select>
                <el-select
                  v-else-if="field.type === 'action-ref'"
                  :data-test="`action-field-${field.key}`"
                  :model-value="String(actionEdit.config[field.key] ?? '')"
                  :placeholder="pe('pageActions.selectAction')"
                  @change="(value: string | number | boolean) => setActionField(field.key, String(value))"
                >
                  <el-option v-for="refAction in actionRefOptions" :key="String(refAction.id)" :value="String(refAction.id)" :label="actionDisplayName(String(refAction.id))" />
                </el-select>
                <el-select
                  v-else-if="field.key === 'pageKey'"
                  :data-test="`action-field-${field.key}`"
                  :model-value="String(actionEdit.config[field.key] ?? '')"
                  :placeholder="pe('pageActions.selectPage')"
                  filterable
                  @change="(value: string | number | boolean) => setActionField(field.key, String(value))"
                >
                  <el-option v-for="registration in pageRoutes" :key="registration.pageKey" :value="registration.pageKey" :label="registration.pageKey" />
                </el-select>
                <div v-else-if="field.type === 'field-mapping'" class="pe3__field-mapping" data-test="field-mapping-editor">
                  <div v-for="(row, rowIndex) in actionEdit.fieldMappingRows ?? []" :key="rowIndex" class="pe3__mapping-row">
                    <el-input
                      :data-test="`mapping-param-${rowIndex}`"
                      class="pe3__mapping-param"
                      :model-value="row.paramKey"
                      :placeholder="pe('pageActions.mappingParamPlaceholder')"
                      @update:model-value="(value: string) => onFieldMappingRowInput(rowIndex, { paramKey: value })"
                      @change="(value: string) => onFieldMappingRowInput(rowIndex, { paramKey: value })"
                    />
                    <span class="pe3__mapping-arrow">→</span>
                    <el-select
                      :data-test="`mapping-field-${rowIndex}`"
                      class="pe3__mapping-field"
                      :model-value="row.fieldKey"
                      :placeholder="pe('pageActions.mappingFieldPlaceholder')"
                      filterable
                      allow-create
                      default-first-option
                      @change="(value: string) => onFieldMappingRowInput(rowIndex, { fieldKey: String(value) })"
                    >
                      <el-option v-for="key in formFieldKeyOptions" :key="key" :value="key" :label="key" />
                    </el-select>
                    <el-button class="pe3__mapping-remove" :data-test="`mapping-remove-${rowIndex}`" @click="removeFieldMappingRow(rowIndex)">✕</el-button>
                    <p v-if="isForbiddenMappingParam(row.paramKey)" class="pe3__field-error" :data-test="`mapping-forbidden-${rowIndex}`">
                      {{ pe('pageActions.mappingParamForbidden', { name: row.paramKey }) }}
                    </p>
                  </div>
                  <el-button class="pe3__array-add" data-test="mapping-add" @click="addFieldMappingRow">{{ pe('pageActions.mappingAddRow') }}</el-button>
                </div>
                <el-input
                  v-else
                  :data-test="`action-field-${field.key}`"
                  :model-value="String(actionEdit.config[field.key] ?? '')"
                  @update:model-value="(value: string) => setActionField(field.key, value)"
                  @change="(value: string) => setActionField(field.key, value)"
                />
              </div>
              <div v-if="isAgreementAction" class="pe3__field">
                <label>{{ pe('pageActions.selectAgreement') }}</label>
                <el-select
                  data-test="action-agreement"
                  :model-value="selectedAgreementKey"
                  :placeholder="pe('pageActions.selectAgreement')"
                  :loading="agreementsLoading"
                  :disabled="agreementsLoading || !!agreementsError"
                  filterable
                  @change="(value: string | number | boolean) => onSelectAgreement(String(value))"
                >
                  <el-option value="" :label="pe('pageActions.agreementDirectory')" />
                  <el-option v-for="item in agreementOptions" :key="item.docKey" :value="item.docKey" :label="item.title" />
                </el-select>
                <el-button
                  v-if="agreementsHasMore"
                  size="small"
                  :loading="agreementsLoadingMore"
                  :disabled="agreementsLoadingMore"
                  data-test="action-agreement-more"
                  @click="loadMoreAgreementOptions"
                >{{ pe('pageActions.loadMoreAgreements') }}</el-button>
                <p v-if="agreementsError" class="pe3__field-error" data-test="action-agreement-error">
                  {{ pe('pageActions.agreementLoadFailed') }}
                  <el-button data-test="action-agreement-retry" @click="loadAgreementOptions">{{ pe('pageActions.retryAgreement') }}</el-button>
                </p>
                <p v-else-if="!agreementsLoading && agreementOptions.length === 0" class="pe3__hint">{{ pe('pageActions.agreementEmpty') }}</p>
              </div>
              <div v-if="isAgreementAction && !selectedAgreementKey" class="pe3__field">
                <label>{{ pe('pageActions.agreementCategory') }}</label>
                <el-input :model-value="selectedAgreementCategory" maxlength="48" clearable
                  @change="(category: string) => onSelectAgreementParam('category', category.trim())" />
              </div>
              <div v-if="actionManifest?.supportsParams" class="pe3__field">
                <label>{{ pe('pageActions.paramsLabel') }}</label>
                <el-input
                  v-model="actionEdit.paramsText"
                  type="textarea"
                  class="pe3__json"
                  data-test="action-params"
                  :spellcheck="false"
                  @change="(value: string) => onActionParamsInput(value)"
                />
                <p class="pe3__hint">{{ pe('pageActions.paramsHint') }}</p>
              </div>
              <p v-if="actionEdit.paramsError" class="pe3__field-error" data-test="action-params-error">{{ actionEdit.paramsError }}</p>
              <div class="pe3__action-actions">
                <el-button type="primary" data-test="action-save" @click="onSaveActionEdit">{{ pe('pageActions.save') }}</el-button>
                <el-button data-test="action-cancel" @click="actionEdit = null">{{ pe('pageActions.cancel') }}</el-button>
              </div>
            </div>
          </template>

          <h3>{{ pe('bindings.title') }}</h3>
          <p class="pe3__hint">{{ pe('bindings.hint') }}</p>
          <p v-if="pageDataBindings.length === 0" class="pe3__hint">{{ pe('bindings.empty') }}</p>
          <div v-for="binding in pageDataBindings" :key="String(binding.targetNodeId)" class="pe3__event-row" :data-test="`binding-row-${binding.targetNodeId}`">
            <span class="pe3__event-name">{{ nodeLabel(String(binding.targetNodeId)) }}</span>
            <span class="pe3__event-target">
              {{ sourceDisplayName(String(binding.sourceId)) }} · {{ pe('bindings.mappingCount', { n: (binding.fieldMapping ?? []).length }) }}
            </span>
            <span class="pe3__node-actions">
              <el-button :data-test="`binding-edit-${binding.targetNodeId}`" @click="onEditBinding(String(binding.targetNodeId))">{{ pe('pageActions.edit') }}</el-button>
              <el-button :data-test="`binding-remove-${binding.targetNodeId}`" @click="onRemoveBinding(String(binding.targetNodeId))">✕</el-button>
            </span>
          </div>
          <el-button class="pe3__array-add" data-test="binding-create" :disabled="bindingEligibleNodes.length === 0" @click="onCreateBinding">{{ pe('bindings.create') }}</el-button>

          <template v-if="bindingEdit">
            <div class="pe3__action-editor" data-test="binding-editor">
              <h4>{{ bindingEditHeading }}</h4>
              <div class="pe3__field">
                <label>{{ pe('bindings.targetNode') }}<em>{{ pe('props.required') }}</em></label>
                <el-select data-test="binding-node" :model-value="bindingEdit.targetNodeId" :placeholder="pe('bindings.selectNode')" @change="(value: string | number | boolean) => onBindingNodeChange(String(value))">
                  <el-option v-for="node in bindingEligibleNodes" :key="node.id" :value="node.id" :label="node.label" />
                </el-select>
              </div>
              <div class="pe3__field">
                <label>{{ pe('bindings.source') }}<em>{{ pe('props.required') }}</em></label>
                <el-select data-test="binding-source" :model-value="bindingEdit.sourceId" :placeholder="pe('bindings.selectSource')" @change="(value: string | number | boolean) => onBindingSourceChange(String(value))">
                  <el-option v-for="source in LOWCODE_DATA_SOURCES" :key="source.sourceId" :value="source.sourceId" :label="`${dataSourceNameOf(source.sourceId, source.displayName)}（${source.sourceId}）`" />
                </el-select>
              </div>
              <p v-if="bindingSourceRegistration" class="pe3__hint">
                {{ pe('bindings.fieldWhitelist', { fields: listJoin(bindingSourceRegistration.fields.map((f) => f.name)) }) }}
              </p>
              <div v-for="(mapping, mi) in bindingEdit.mappings" :key="mi" class="pe3__binding-mapping" :data-test="`binding-mapping-${mi}`">
                <el-select :data-test="`binding-from-${mi}`" :model-value="mapping.from" :placeholder="pe('bindings.fromPlaceholder')" @change="(value: string | number | boolean) => setBindingMappingValue(mi, 'from', String(value))">
                  <el-option v-for="f in bindingSourceRegistration?.fields ?? []" :key="f.name" :value="f.name" :label="f.name" />
                </el-select>
                <span class="pe3__binding-arrow">→</span>
                <el-select :data-test="`binding-to-${mi}`" :model-value="mapping.to" :placeholder="pe('bindings.toPlaceholder')" @change="(value: string | number | boolean) => setBindingMappingValue(mi, 'to', String(value))">
                  <el-option v-for="target in bindingMappingTargets" :key="target" :value="target" :label="target" />
                </el-select>
                <el-button :data-test="`binding-mapping-remove-${mi}`" @click="bindingEdit.mappings.splice(mi, 1)">✕</el-button>
              </div>
              <el-button class="pe3__array-add" data-test="binding-mapping-add" :disabled="bindingEdit.mappings.length >= 16" @click="bindingEdit.mappings.push({ from: '', to: '' })">{{ pe('bindings.addMapping') }}</el-button>
              <div class="pe3__action-actions">
                <el-button type="primary" data-test="binding-save" @click="onSaveBinding">{{ pe('bindings.save') }}</el-button>
                <el-button data-test="binding-cancel" @click="bindingEdit = null">{{ pe('bindings.cancel') }}</el-button>
              </div>
            </div>
          </template>

          <h3>{{ pe('revisions.title') }}</h3>
          <p class="pe3__hint">{{ pe('revisions.hint') }}</p>
          <p v-if="!serverPageId" class="pe3__hint">{{ pe('revisions.notSaved') }}</p>
          <p v-else-if="serverRevisionsError" class="pe3__hint" data-test="server-revisions-error">{{ pe('revisions.loadFailed') }}</p>
          <p v-else-if="serverRevisions.length === 0" class="pe3__hint">{{ pe('revisions.empty') }}</p>
          <div v-for="item in serverRevisions" :key="item.revision" class="pe3__event-row" :data-test="`server-revision-${item.revision}`">
            <span class="pe3__event-name">r{{ item.revision }}</span>
            <span class="pe3__event-target">{{ formatLocalTime(String(item.createdAt)) }}</span>
            <span class="pe3__event-by" :title="pe('revisions.byTitle', { id: item.createdBy })">{{ pe('revisions.by', { id: shortActorId(item.createdBy) }) }}</span>
            <el-button size="small" :data-test="`server-revision-diff-${item.revision}`" :title="pe('revisions.diffTitle', { revision: item.revision })" @click="onPreviewRevisionDiff(item.revision)">
              {{ revisionDiffRevision === item.revision ? pe('revisions.diffClose') : pe('revisions.diff') }}
            </el-button>
            <el-button size="small" type="primary" :data-test="`server-revision-load-${item.revision}`" @click="onLoadServerRevision(item.revision)">{{ pe('revisions.load') }}</el-button>
          </div>
          <!-- 修订差异预览：只读展示"历史 r{n} → 当前"动了哪些节点，与载入动作分离 -->
          <div v-if="revisionDiffRevision !== null" class="pe3__diff" :data-test="`revision-diff-panel-${revisionDiffRevision}`">
            <p class="pe3__hint">{{ pe('revisions.diffHint', { revision: revisionDiffRevision }) }}</p>
            <p v-if="revisionDiffLoading" class="pe3__hint" data-test="revision-diff-loading">{{ pe('revisions.diffLoading') }}</p>
            <template v-else-if="revisionDiff">
              <p v-if="isEmptyDiff(revisionDiff)" class="pe3__hint" data-test="revision-diff-empty">{{ pe('revisions.diffEmpty') }}</p>
              <ul v-else class="pe3__diff-list">
                <li v-if="revisionDiff.nodesAdded.length" class="pe3__diff-add" :data-test="`revision-diff-add-${revisionDiffRevision}`">
                  {{ pe('revisions.diffAdded', { n: revisionDiff.nodesAdded.length }) }}：{{ listJoin(revisionDiff.nodesAdded) }}
                </li>
                <li v-if="revisionDiff.nodesRemoved.length" class="pe3__diff-remove" :data-test="`revision-diff-remove-${revisionDiffRevision}`">
                  {{ pe('revisions.diffRemoved', { n: revisionDiff.nodesRemoved.length }) }}：{{ listJoin(revisionDiff.nodesRemoved) }}
                </li>
                <li v-if="revisionDiff.nodesChanged.length" class="pe3__diff-change" :data-test="`revision-diff-change-${revisionDiffRevision}`">
                  {{ pe('revisions.diffChanged', { n: revisionDiff.nodesChanged.length }) }}：{{ listJoin(revisionDiff.nodesChanged) }}
                </li>
                <li v-if="revisionDiff.settingsChanged.length" class="pe3__diff-settings" :data-test="`revision-diff-settings-${revisionDiffRevision}`">
                  {{ pe('revisions.diffSettings', { items: listJoin(revisionDiff.settingsChanged) }) }}
                </li>
              </ul>
            </template>
          </div>

          <h3>{{ pe('savedPoints.title') }}</h3>
          <p class="pe3__hint">{{ pe('savedPoints.hint') }}</p>
          <p v-if="!serverPageId" class="pe3__hint">{{ pe('savedPoints.notSaved') }}</p>
          <p v-else-if="savedPoints.length === 0" class="pe3__hint">{{ pe('savedPoints.empty') }}</p>
          <div v-for="point in savedPoints" :key="point.revision" class="pe3__event-row" :data-test="`saved-point-${point.revision}`">
            <span class="pe3__event-name">r{{ point.revision }}</span>
            <span class="pe3__event-target">{{ formatLocalTime(point.savedAt) }}</span>
            <el-button :data-test="`saved-point-load-${point.revision}`" @click="onLoadSavedPoint(point)">{{ pe('savedPoints.load') }}</el-button>
          </div>
        </section>
      </div>
    </div>
    <ProfileMenuDesigner v-model="profileMenuDesignerOpen" />
    <!-- 换 UI：一套界面风格应用后，小程序全部页面随皮肤令牌一起变（PC 后台不跟随）。 -->
    <ThemeStudio v-model="themeStudioOpen" />
  </div>
</template>

<script setup lang="ts">
/**
 * 低代码页面编辑器 V3（阶段三最小闭环）：
 * 固定模板新建 → 页面树/组件面板/属性面板/校验面板 → 撤销重做 → 草稿保存（复用 PageDraft API）。
 * 组件面板与属性面板完全由组件注册表派生；本文件刻意不写协议外的硬编码表单。
 */
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useDialogFocusReturn } from '../../shared/dialog-focus'
import { a11yWarningsForStyle, a11yWarningsInPage } from './a11y'
import { useI18n } from 'vue-i18n'
import * as vueRouter from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { HomeFilled, Calendar, ShoppingBag, MagicStick, List, Document, User } from '@element-plus/icons-vue'
import { LOWCODE_TEMPLATES } from '../../../../../../packages/api-contract/src/lowcode/templates'
import { LOWCODE_PAGE_ROUTES, findPageRoute, renderablePageRoutes } from '../../../../../../packages/api-contract/src/lowcode/route-registry'
import { resolveComponent } from '../../../../../../packages/api-contract/src/lowcode/component-registry'
import { LOWCODE_STYLE_FIELDS, styleFieldSpec } from '../../../../../../packages/api-contract/src/lowcode/style-spec'
import { LOWCODE_ACTION_TYPES, resolveActionType } from '../../../../../../packages/api-contract/src/lowcode/action-registry'
import { FORBIDDEN_PARAM_NAMES, LOWCODE_SCHEMA_LIMITS } from '../../../../../../packages/api-contract/src/lowcode/page-schema-v3'
import { LOWCODE_DATA_SOURCES, findDataSource } from '../../../../../../packages/api-contract/src/lowcode/data-source-registry'
import { LOWCODE_THEME_DEFINITIONS, LOWCODE_THEME_TOKEN_NAMES, findThemeDefinition } from '../../../../../../packages/api-contract/src/lowcode/theme-registry'
import { componentPanelGroups, hasInnerSurface, lockedStyleDescriptors, propFieldDescriptors, searchPanelItems, styleFieldDescriptors, recordRecentComponent, toggleFavoriteComponent, customPanelGroup, RECENT_COMPONENT_LIMIT } from './panel'
import { buildContextMenu, contextMenuPosition } from './context-menu'
import type { ContextMenuActionId, ContextMenuItem } from './context-menu'
import { diffPageSchemas, isEmptyDiff } from './diff'
import type { PageDiffSummary } from './diff'
import { loadUserTemplates, removeUserTemplate, upsertUserTemplate } from './user-templates'
import type { UserComponentTemplate } from './user-templates'
import type { ComponentPanelGroup, ComponentPanelItem, PropFieldDescriptor, PropFieldDescResolver } from './panel'
import { useLowcodeDocument } from './composables/useLowcodeDocument'
import type { HistoryStepLabel, LowcodePageSettingResult, LowcodePageTarget } from './composables/useLowcodeDocument'
import FallbackCanvas from './FallbackCanvas.vue'
import ColorPicker from './ColorPicker.vue'
import SizeInput from './SizeInput.vue'
import FontControls from './FontControls.vue'
import ProfileMenuDesigner from '../forum/ProfileMenuDesigner.vue'
import ThemeStudio from './ThemeStudio.vue'
import { CANVAS_READY_TIMEOUT_MS, isCanvasLivenessMessage, PREVIEW_ROOT_SELECTOR } from './fallback-canvas'
import { appendPageDraft, completeMediaUpload, createMedia, createPageDraft, getAdminMediaAuditUrl, getAdminMediaDownloadUrl, getPageDraft, getPageRevision, listAdminMedia, listPageRevisions, listPages, releasePage } from '../../api/admin'
import { listPublishedAgreements } from '../../api/agreements'
import type { components } from '@api-schema'
import { listJoin, releaseReceiptStateText } from '../shared/format'
import { createLowcodePreviewChannel, isLowcodePreviewAbsoluteMoveMessage, isLowcodePreviewInsertMessage, isLowcodePreviewMoveMessage, isLowcodePreviewResizeMessage, isLowcodePreviewTapMessage } from '../../../../../../packages/api-contract/src/lowcode/preview-channel-v3'
import { createLowcodePreviewPublisher } from './preview-sync'
// P2-1 修复：window 消息接收侧 origin/source 校验（BroadcastChannel 天然同源，不经过此 helper）。
import { isTrustedPreviewMessageEvent } from './preview-message-guard'

const route = vueRouter.useRoute()
const { t, te } = useI18n()
/** 编辑器壳层 i18n 快捷入口：省略 admin.v2.pageEditor 前缀。 */
const pe = (key: string, params?: Record<string, unknown>) =>
  t(`admin.v2.pageEditor.${key}`, params ?? {})

/**
 * 注册表派生标签的本地化出口。
 *
 * 背景：组件/动作/数据源/模板/样式规格的 displayName / label 由 api-contract 注册表携带，
 * 是**契约里的中文**（发布校验、运行时降级文案共用同一出处，不该按语言分叉）。
 * 但它们在编辑器里是运营**点选的名字**——en/ja/tw 下直接渲染中文即漏语言。
 * 故展示层改为：优先取 pageEditor.* 的译文，键缺失时回退注册表原文。
 *
 * 键缺失=注册表新增了条目而 i18n 未跟上。该情形由门禁 check-registry-labels.mjs 拦截；
 * 运行时仍回退（历史草稿可能带未登记键），不会把 `componentNames.xxx` 这种裸键漏到界面上。
 */
function registryLabel(key: string, fallback: string): string {
  const full = `admin.v2.pageEditor.${key}`
  return te(full) ? t(full) : fallback
}
/** 组件显示名（组件面板 / 面板悬浮提示 / 回退画布 chip）。 */
function componentNameOf(componentType: string): string {
  const resolution = resolveComponent(componentType)
  const fallback = resolution.status === 'ok' ? resolution.manifest.displayName : componentType
  return registryLabel(`componentNames.${componentType}`, fallback)
}
/** 操作人 UUID 缩显：完整 UUID 占满行宽，展示前 8 位即可辨识；空值回落占位符。 */
function shortActorId(id: string): string {
  if (!id) return '—'
  return id.length > 8 ? id.slice(0, 8) : id
}
/** 组件面板类目标签（基础展示 / 布局 / 数据 / 业务（受控））。 */
function componentCategoryOf(category: string): string {
  return registryLabel(`componentCategories.${category}`, category)
}
/** 动作类型显示名（动作下拉 / 事件目标标签）。 */
function actionNameOf(actionType: string): string {
  const resolution = resolveActionType(actionType)
  const fallback = resolution.status === 'ok' ? resolution.manifest.displayName : actionType
  return registryLabel(`actionNames.${actionType}`, fallback)
}
/** 动作类型说明（动作类型选择器下方的提示行）。 */
function actionDescOf(actionType: string): string {
  const resolution = resolveActionType(actionType)
  if (resolution.status !== 'ok') return ''
  return registryLabel(`actionDescs.${actionType}`, resolution.manifest.description)
}
/** 动作字段标签（跳转目标类型 / 页面标识 / …）。字段 key 仅在动作内唯一，故按动作限定。 */
function actionFieldLabelOf(actionType: string, fieldKey: string, fallback: string): string {
  return registryLabel(`actionFieldLabels.${actionType}.${fieldKey}`, fallback)
}
/** 数据源显示名。 */
function dataSourceNameOf(sourceId: string, fallback: string): string {
  return registryLabel(`dataSources.${sourceId}`, fallback)
}
/** 模板名 / 模板描述。 */
function templateNameOf(tpl: { templateKey: string; displayName: string }): string {
  return registryLabel(`templateNames.${tpl.templateKey}`, tpl.displayName)
}
function templateDescOf(tpl: { templateKey: string; description: string }): string {
  return registryLabel(`templateDescs.${tpl.templateKey}`, tpl.description)
}
/** 页面主题显示名（页面设置面板下拉）。 */
function themeNameOf(themeRef: string, fallback: string): string {
  return registryLabel(`themeNames.${themeRef}`, fallback)
}
/** 页面主题下拉候选：契约注册表派生，编辑器与端侧共用同一张表；withdrawn 的主题保留但禁用。 */
const themeOptions = LOWCODE_THEME_DEFINITIONS
/**
 * 当前生效主题的定义（未选 themeRef 时为 undefined）。
 *
 * 面板用它的 tokens 出色板：下拉里只有名字时，运营要凭记忆判断"深海蓝到底多深"；
 * 色板把 background/text/primary 直接摊开，选择成本从"试错"变成"看"。
 */
const activeTheme = computed(() => findThemeDefinition(page.value?.themeRef))
/** 色板按契约 token 名顺序展示（与端侧解析同一组键，不多不少）。 */
const themeSwatches = computed(() => {
  const theme = activeTheme.value
  if (!theme) return []
  return LOWCODE_THEME_TOKEN_NAMES
    .filter((token) => theme.tokens[token])
    .map((token) => ({ token, value: theme.tokens[token] }))
})
/** 投放端候选；值域与 schema.target 的 enum 一致。 */
const targetOptions = [
  { value: 'h5' as const, label: 'pageSettings.targetH5' },
  { value: 'mini-program' as const, label: 'pageSettings.targetMiniProgram' },
]
/** 样式字段标签（样式面板 label 的悬浮提示）。 */
function styleLabelOf(styleKey: string, fallback: string): string {
  return registryLabel(`styleLabels.${styleKey}`, fallback)
}
/** 样式字段取值说明；规格未注记 hint 时回退标签。 */
function styleTitleOf(styleKey: string, hint: string | undefined, label: string): string {
  return hint ? registryLabel(`styleHints.${styleKey}`, hint) : styleLabelOf(styleKey, label)
}

/**
 * 历史步骤标签：核心层只带 **键**（与操作结果的 code 同口径），此处按当前语言解析。
 * 键未命中时回退核心层给的原文——历史步骤标签不像注册表标签那样有"契约原文"可兜，
 * 故回退值由核心层随标签一起给出（`HistoryStepLabel.text`）。
 */
function historyLabelOf(label: HistoryStepLabel): string {
  const full = `admin.v2.pageEditor.${label.code}`
  return te(full) ? t(full, label.params ?? {}) : label.text
}

/**
 * 文档核心返回结果的本地化出口：核心层已在 code 里带上 i18n 键（+可选 params），
 * 优先按键取当前语言文案；无 code 时回退原始 message（兼容历史路径）。
 */
const coreMsg = (result: { code?: string; params?: Record<string, unknown>; message: string }): string =>
  result.code ? pe(result.code, result.params ?? {}) : result.message

/**
 * 发布校验问题的本地化出口：校验器已在 messageKey 里带上 i18n 键（+可选 messageParams），
 * 优先按键取当前语言文案；无键或键未命中时回退 message（源语言基准）。
 *
 * 与 coreMsg 的差别：这里**判了键是否存在**。原因是校验可能在服务端执行并随响应回传，
 * 前后端版本错开时客户端可能没有该键，此时必须回退而不是把裸键漏到界面上。
 */
const issueMsg = (issue: { messageKey?: string; messageParams?: Record<string, unknown>; message: string }): string => {
  if (!issue.messageKey) return issue.message
  const full = `admin.v2.pageEditor.${issue.messageKey}`
  return te(full) ? t(full, issue.messageParams ?? {}) : issue.message
}
const templates = LOWCODE_TEMPLATES

/** 模板卡片图标：按 templateKey 前缀挑，未登记的回退魔棒。 */
const TEMPLATE_ICONS: Record<string, unknown> = {
  'campus-home': HomeFilled,
  'activity-detail': Calendar,
  'product-detail': ShoppingBag,
  'generic-list': List,
  'content-article': Document,
  'profile': User,
}
function templateIcon(templateKey: string): unknown {
  return TEMPLATE_ICONS[templateKey.replace(/-v\d+$/, '')] ?? MagicStick
}

/** 模板卡片统计：区域数与组件节点数（只做展示，纯读 schema）。 */
function templateStats(tpl: { schema: { regions?: ReadonlyArray<{ nodes?: readonly unknown[] }> } }): string {
  const regions = tpl.schema.regions ?? []
  let nodes = 0
  const count = (list: readonly unknown[]): void => {
    for (const item of list) {
      nodes += 1
      const children = (item as { children?: readonly unknown[]; nodes?: readonly unknown[] }) ?? {}
      if (children.children) count(children.children)
      if (children.nodes) count(children.nodes)
    }
  }
  for (const region of regions) count(region.nodes ?? [])
  return pe('picker.stats', { regions: regions.length, nodes })
}

const pageRoutes = LOWCODE_PAGE_ROUTES
// pageKey 下拉只列"端上真有宿主"的 key：原生-only 的 key（wallet/search/settings 等）发布后
// 永远不会被渲染，列出来只会让运营配出一张永远不生效的页面。导航目标仍用全量 pageRoutes。
const renderableRoutes = renderablePageRoutes()
/**
 * 下拉选项 = 可渲染 key + 当前页自身的 key。
 * 后者兜住"历史上已建在原生-only key 上的页面"：直接把它藏掉会让编辑老页面时
 * select 显示空白、切页后无法回看，等于把存量数据弄丢一半。
 */
const pageKeyOptions = computed(() => {
  const current = pageKeyDraft.value
  if (current && !renderableRoutes.some((registration) => registration.pageKey === current)) {
    return [...renderableRoutes, findPageRoute(current) ?? { pageKey: current }]
  }
  return renderableRoutes
})
// 类目标签走 i18n（labelOf 注入）；computed 以跟随语言切换重算
const panelGroups = computed(() => componentPanelGroups(undefined, componentCategoryOf))

// ---------- 组件面板搜索：过滤逻辑收编到 panel.ts 纯函数 searchPanelItems（类目标签一并匹配，含单测） ----------
const paletteSearch = ref('')
const filteredPanelGroups = computed(() => searchPanelItems(panelGroups.value, paletteSearch.value))

// 组件分类可折叠：默认全展开，收起的分类在搜索时自动展开（保证匹配项可见）
const collapsedGroups = ref<Set<string>>(new Set())
function toggleGroup(category: string): void {
  const next = new Set(collapsedGroups.value)
  if (next.has(category)) next.delete(category)
  else next.add(category)
  collapsedGroups.value = next
}
function isGroupCollapsed(category: string): boolean {
  return collapsedGroups.value.has(category) && !paletteSearch.value.trim()
}

// ---------- 最近使用 / 收藏：面板效率层（对标微搭/宜搭的"最近 / 收藏"惯例） ----------
// localStorage 持久化（与自动保存分 key）；脏数据 / 隐私模式静默降级为空列表，不阻塞面板。
const FAVORITE_COMPONENTS_KEY = 'feige-lowcode-v3-favorite-components'
const RECENT_COMPONENTS_KEY = 'feige-lowcode-v3-recent-components'

function readStoredTypes(key: string): string[] {
  try {
    const parsed: unknown = JSON.parse(window.localStorage.getItem(key) ?? '[]')
    return Array.isArray(parsed) ? parsed.filter((type): type is string => typeof type === 'string') : []
  } catch {
    return []
  }
}
function persistStoredTypes(key: string, types: string[]): void {
  try {
    window.localStorage.setItem(key, JSON.stringify(types))
  } catch {
    // 配额已满 / 隐私模式：静默降级，本会话内仍生效，只是不跨会话记忆
  }
}

const favoriteTypes = ref<string[]>(readStoredTypes(FAVORITE_COMPONENTS_KEY))
const recentTypes = ref<string[]>(readStoredTypes(RECENT_COMPONENTS_KEY))

/** 是否已收藏（组件面板星标）。 */
function isFavorite(componentType: string): boolean {
  return favoriteTypes.value.includes(componentType)
}
/** 星标渲染位只暴露 ★/☆：门禁无法区分"componentType 仅作条件"与"直渲原文"，会判违规。 */
function favoriteStarOf(item: ComponentPanelItem): string {
  return isFavorite(item.componentType) ? '★' : '☆'
}
/** 切换收藏并写回 localStorage，跨会话保留。 */
function toggleFavorite(componentType: string): void {
  favoriteTypes.value = toggleFavoriteComponent(favoriteTypes.value, componentType)
  persistStoredTypes(FAVORITE_COMPONENTS_KEY, favoriteTypes.value)
}
/** 记账一次使用：最新置前、去重、按 RECENT_COMPONENT_LIMIT 裁剪。 */
function recordRecentUse(componentType: string): void {
  recentTypes.value = recordRecentComponent(recentTypes.value, componentType, RECENT_COMPONENT_LIMIT)
  persistStoredTypes(RECENT_COMPONENTS_KEY, recentTypes.value)
}

/** 效率层分组（最近使用 / 收藏）：无可用项时整组不渲染（customPanelGroup 返回 null）。 */
const customPanelGroups = computed<ComponentPanelGroup[]>(() => {
  const groups = [
    customPanelGroup('recent', pe('panel.recent'), recentTypes.value),
    customPanelGroup('favorites', pe('panel.favorites'), favoriteTypes.value),
  ]
  return groups.filter((group): group is ComponentPanelGroup => group !== null)
})

const editor = useLowcodeDocument()
const {
  page, dirty, selectedRegionId, selectedNodeId, selectedNode, ancestorChain,
  selectedNodeIds, selectionGeometry,
  nodeSummaries, locateNode, validationReport: report, byteSize, canUndo, canRedo,
  undo, redo, moveNodeTo, markSaved, updateNodeStyle, pasteNode, insertNodeSnapshot,
  clearSelection, selectAll, alignSelected, distributeSelected, nudgeSelected, removeSelected, duplicateSelected,
  siblingBounds, nodeParentInfo,
  pageActions, bindNodeEvent, unbindNodeEvent, upsertAction, removeAction,
  pageDataBindings, dataBindableNodes, upsertDataBinding, removeDataBinding,
  pageSettings, updatePageTheme, updatePageTarget,
} = editor

const pageKeyDraft = ref('')
/** “我的”页菜单编排：仅在页面标识为 profile 时从工具栏打开。 */
const profileMenuDesignerOpen = ref(false)
const titleDraft = ref('')
const themeDraft = ref('')
const routeH5Draft = ref('')
const routeMiniDraft = ref('')
/** 页面级外观草稿：背景色 / 导航栏 / 分享卡片（与 pageMeta 的三项新增字段一一对应）。 */
const pageBackgroundDraft = ref('')
const navigationStyleDraft = ref('')
const navigationTitleDraft = ref('')
const navigationTitleI18nKeyDraft = ref('')
const navigationBgDraft = ref('')
const navigationTextDraft = ref('')
const shareTitleDraft = ref('')
const shareTitleI18nKeyDraft = ref('')
const shareDescDraft = ref('')
const shareImageDraft = ref('')
const titleI18nKeyDraft = ref('')
const saving = ref(false)
const loadingExisting = ref(false)
const serverPageId = ref<string | null>(null)
const serverVersion = ref<number | null>(null)
const serverRevision = ref<number | null>(null)

// ---------- 用户自定义组件模板（本机 localStorage） ----------
const userTemplates = ref<UserComponentTemplate[]>(loadUserTemplates())

/** 选中节点"存为模板"：ElMessageBox 命名 → 深拷贝快照入本机列表。 */
async function onSaveSelectedAsTemplate(): Promise<void> {
  const nodeId = selectedNodeId.value
  if (!nodeId) return
  const located = locateNode(nodeId)
  if (!located) return
  try {
    const { value } = await ElMessageBox.prompt(
      pe('panel.saveAsTemplatePrompt'),
      pe('panel.saveAsTemplateTitle'),
      { confirmButtonText: pe('panel.saveAsTemplateConfirm'), cancelButtonText: pe('common.cancel'), inputValue: componentNameOf(String(located.node.componentType)), inputPattern: /^\S.{0,29}$/, inputErrorMessage: pe('panel.saveAsTemplateInvalid') },
    )
    userTemplates.value = upsertUserTemplate(userTemplates.value, value, located.node)
    ElMessage.success(pe('panel.saveAsTemplateSaved', { name: value.trim() }))
  } catch {
    // 取消：静默
  }
}

async function onRemoveUserTemplate(name: string): Promise<void> {
  // 删除不可恢复（localStorage 即刻生效）：先确认，取消则原样保留
  try {
    await ElMessageBox.confirm(pe('panel.myTemplatesRemoveConfirm', { name }), pe('panel.myTemplates'), {
      type: 'warning',
      confirmButtonText: pe('panel.myTemplatesRemove'),
      cancelButtonText: pe('common.cancel'),
    })
  } catch {
    return
  }
  userTemplates.value = removeUserTemplate(userTemplates.value, name)
}

/** 从"我的模板"分组插入：与面板点击插入同一落点（选中容器内，否则选中区域）。 */
function onInsertUserTemplate(tpl: UserComponentTemplate): void {
  const targetParentId = selectedNode.value && Array.isArray(selectedNode.value.nodes)
    ? String(selectedNode.value.id)
    : null
  const result = insertNodeSnapshot(tpl.node, targetParentId, null, null)
  if (!result.ok) ElMessage.warning(coreMsg(result))
}
const previewTheme = ref<'light' | 'dark'>('light')
const selectedPageRoute = computed(() => findPageRoute(pageKeyDraft.value))
const previewWindow = ref<Window | null>(null)
const previewSourceId = typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function'
  ? `editor-${crypto.randomUUID()}`
  : `editor-${Math.random().toString(36).slice(2)}`
const previewChannel = typeof window !== 'undefined' ? createLowcodePreviewChannel() : null
const previewPublisher = createLowcodePreviewPublisher({
  channel: previewChannel,
  getWindow: () => previewWindow.value,
  sourceId: previewSourceId,
})

// ---------- 内嵌画布：同源 iframe 复用预览渲染器；点击节点回传选中，选中变化回推高亮 ----------
const canvasNonce = ref(0)
const canvasUrl = computed(() => `/editor-preview-v3?sourceId=${encodeURIComponent(previewSourceId)}&embed=1`)

// ---------- 画布存活探测：预览服务未启动时 iframe 空白、编辑器不可用，必须显式回退 ----------
// 判定：iframe 挂载后 CANVAS_READY_TIMEOUT_MS 内收到画布回传消息（tap/move/resize/absolute-move）
// 或 DOM 探针命中预览宿主根节点 → 存活；否则切换内置画布（结构渲染 + 点选/拖放，保存发布不受影响）。
const canvasFrameRef = ref<HTMLIFrameElement | null>(null)
const canvasAlive = ref(false)
const canvasMode = ref<'iframe' | 'fallback'>('iframe')
const fallbackBannerDismissed = ref(false)
let canvasProbeTimer: ReturnType<typeof setTimeout> | undefined
// 预览补发延迟定时器登记：卸载时统一清理，避免组件卸载后死通道上的延迟回调仍触发 publish
const pendingPreviewTimers = new Set<number>()
function armPreviewTimer(fn: () => void, ms: number): void {
  const timer: number = window.setTimeout(() => {
    pendingPreviewTimers.delete(timer)
    fn()
  }, ms)
  pendingPreviewTimers.add(timer)
}

// ---------- 画布缩放：外层 stage 承担布局尺寸、内层 scaler 只做 scale（避免双重缩放） ----------
const ZOOM_MIN = 0.5
const ZOOM_MAX = 2
const canvasZoom = ref(1)
const canvasStageStyle = computed<Record<string, string>>(() => ({ '--pe3-zoom': String(canvasZoom.value) }))
function zoomBy(delta: number): void {
  const next = Math.round((canvasZoom.value + delta) * 100) / 100
  canvasZoom.value = Math.min(ZOOM_MAX, Math.max(ZOOM_MIN, next))
}
function resetZoom(): void {
  canvasZoom.value = 1
}

// ---------- 设备视口：画布按目标机型宽度出框（高度仍由内容撑开） ----------
/** 预设只锁宽度族（桌面/平板/手机的典型 CSS 宽度）；标签文案在语言包 canvas.device*。 */
const DEVICE_PRESETS = [
  { key: 'desktop', labelKey: 'canvas.deviceDesktop', width: 1280 },
  { key: 'tablet', labelKey: 'canvas.deviceTablet', width: 768 },
  { key: 'mobile', labelKey: 'canvas.deviceMobile', width: 390 },
] as const
const deviceKey = ref<string>(DEVICE_PRESETS[0].key)
const canvasFrameStyle = computed<Record<string, string>>(() => {
  const preset = DEVICE_PRESETS.find((d) => d.key === deviceKey.value) ?? DEVICE_PRESETS[0]
  return { width: `${preset.width}px`, maxWidth: '100%' }
})

// ---------- 快捷键帮助浮层 / 编辑历史面板 ----------
const helpOpen = ref(false)
const historyOpen = ref(false)
/** 「换 UI」面板：改 nav config 的 skinPolicy，一处改动全站页面生效。 */
const themeStudioOpen = ref(false)
const helpPanelRef = ref<HTMLElement | null>(null)
const historyPanelRef = ref<HTMLElement | null>(null)

/**
 * 帮助/历史浮层没有全屏遮罩，点面板外任意处关闭（AD-9）。
 * 排除两个开合按钮：pointerdown 先于 click，若在按钮上关掉，随后的 click 又会把面板重新打开。
 */
function onPanelOutsidePointerDown(event: PointerEvent): void {
  if (!helpOpen.value && !historyOpen.value) return
  const target = event.target as Node | null
  if (!target) return
  const element = target instanceof Element ? target : target.parentElement
  if (element?.closest('[data-test="toggle-help"], [data-test="toggle-history"]')) return
  if (helpOpen.value && !helpPanelRef.value?.contains(target)) helpOpen.value = false
  if (historyOpen.value && !historyPanelRef.value?.contains(target)) historyOpen.value = false
}
const shortcutRows = computed<Array<{ keys: string; label: string }>>(() => [
  { keys: 'Ctrl/Cmd + Z', label: pe('shortcuts.undo') },
  { keys: 'Ctrl/Cmd + Shift + Z / Ctrl + Y', label: pe('shortcuts.redo') },
  { keys: 'Ctrl/Cmd + S', label: pe('shortcuts.save') },
  { keys: 'Ctrl/Cmd + D', label: pe('shortcuts.duplicate') },
  { keys: 'Ctrl/Cmd + C', label: pe('shortcuts.copy') },
  { keys: 'Ctrl/Cmd + V', label: pe('shortcuts.paste') },
  { keys: 'Delete / Backspace', label: pe('shortcuts.delete') },
  { keys: 'Ctrl/Cmd + A', label: pe('shortcuts.selectAll') },
  { keys: 'Ctrl/Cmd + ↑/↓/←/→', label: `${pe('shortcuts.nudge')}（Shift ${pe('shortcuts.nudgeFast')}）` },
  { keys: pe('shortcutMultiSelectKeys'), label: pe('shortcuts.multiSelect') },
  { keys: 'Esc', label: pe('shortcuts.deselect') },
  { keys: 'Tab / Shift + Tab', label: pe('shortcuts.cycleNodes') },
  { keys: '↑ / ↓', label: `${pe('shortcuts.moveUp')} / ${pe('shortcuts.moveDown')}` },
  { keys: 'Alt + ↑ / ↓', label: `${pe('shortcuts.moveTop')} / ${pe('shortcuts.moveBottom')}` },
  { keys: '?', label: pe('shortcuts.help') },
])
const reversedHistoryEntries = computed(() => editor.historyEntries.value.slice().reverse())
function onRestoreHistory(index: number): void {
  editor.restoreTo(index)
}

/** DOM 探针：同源 iframe 内是否真的渲染出预览宿主（错误页/空白页判定）。 */
function previewFrameReachable(): boolean {
  try {
    const doc = canvasFrameRef.value?.contentDocument
    return !!doc && doc.querySelector(PREVIEW_ROOT_SELECTOR) !== null
  } catch {
    // 跨源等异常一律视为不可达：回退是安全方向
    return false
  }
}

function armCanvasProbe(): void {
  if (canvasProbeTimer) clearTimeout(canvasProbeTimer)
  canvasAlive.value = false
  canvasProbeTimer = setTimeout(() => {
    canvasProbeTimer = undefined
    if (canvasAlive.value || previewFrameReachable()) return
    canvasMode.value = 'fallback'
    fallbackBannerDismissed.value = false
  }, CANVAS_READY_TIMEOUT_MS)
}

/** 画布回传消息 = 预览服务存活；回退态收到即自动回切 iframe 并补发文档/选中。 */
function markCanvasAlive(): void {
  canvasAlive.value = true
  if (canvasProbeTimer) {
    clearTimeout(canvasProbeTimer)
    canvasProbeTimer = undefined
  }
  if (canvasMode.value !== 'fallback') return
  canvasMode.value = 'iframe'
  canvasNonce.value += 1
  armPreviewTimer(postPreviewState, 250)
  armPreviewTimer(() => previewPublisher.publishSelection(selectedNodeId.value), 400)
}

function reloadCanvas(): void {
  canvasMode.value = 'iframe'
  fallbackBannerDismissed.value = false
  canvasNonce.value += 1
  // iframe 重新挂载后通道要重新加入：补发文档与当前选中（延迟双发，命中失败也无害）
  armPreviewTimer(postPreviewState, 250)
  armPreviewTimer(postPreviewState, 900)
  armPreviewTimer(() => previewPublisher.publishSelection(selectedNodeId.value), 300)
}

/** 顶栏"重试连接"：回切 iframe 并重挂（探测随后重新武装）。 */
function retryCanvasConnection(): void {
  reloadCanvas()
}

/**
 * iframe 文档加载完成后补发：H5 预览页要等 bundle 执行到 onMounted 才加入 BroadcastChannel，
 * 编辑器挂载时的第一拍可能早于监听注册而丢失。早前构建小、时序刚好命中；包变大后画布会
 * 停在空态并触发“预览服务未连接”。这里在 load 后立即发，再延迟双发兜住 Taro 路由初始化。
 */
function onCanvasFrameLoad(): void {
  if (canvasMode.value !== 'iframe' || !page.value) return
  postPreviewState()
  armPreviewTimer(postPreviewState, 250)
  armPreviewTimer(postPreviewState, 900)
  armPreviewTimer(() => previewPublisher.publishSelection(selectedNodeId.value), 300)
}

// 文档变化时内置画布的数据源（区域树直读文档；visibleWhen 属运行时语义，编辑态全量可见）
const fallbackRegions = computed(() => (page.value?.regions ?? []).map((region) => ({
  id: region.id,
  layoutType: String(region.layout?.type ?? 'stack'),
  nodes: region.nodes,
})))

// 内置画布的拖拽负载与页面树/调色板共用 dragPayload：画布内只解析落点，执行仍在文档核心
function onFallbackNodeDragStart(nodeId: string): void {
  dragPayload.value = { kind: 'move', value: nodeId }
}

function onFallbackDropAt(target: { parentId: string; beforeNodeId: string | null }): void {
  const payload = dragPayload.value
  dragPayload.value = null
  dropHint.value = null
  if (!payload) return
  if (payload.kind === 'insert') {
    const result = editor.addNode(payload.value, null, target.beforeNodeId, target.parentId)
    if (!result.ok) ElMessage.warning(coreMsg(result))
    return
  }
  if (!moveNodeTo(payload.value, target.parentId, target.beforeNodeId)) ElMessage.warning(pe('messages.nodeMoved'))
}

function acceptCanvasTap(data: unknown): void {
  if (isLowcodePreviewTapMessage(data)) {
    if (data.sourceId !== previewSourceId) return
    markCanvasAlive()
    selectNode(data.regionId, data.nodeId, data.additive === true)
    return
  }
  // 画布可视化拖排：shell-drop 组装的 move 消息 → 文档核心移动（等价位置/子树守卫在核心内）
  if (isLowcodePreviewMoveMessage(data)) {
    if (data.sourceId !== previewSourceId) return
    markCanvasAlive()
    const result = moveNodeTo(data.nodeId, data.targetParentId, data.beforeNodeId)
    if (!result) ElMessage.warning(pe('messages.nodeMoved'))
    return
  }
  // 调色板拖入 iframe 画布：画布把落点回传，这里走与点选插入/回退画布拖入同一个文档核心
  if (isLowcodePreviewInsertMessage(data)) {
    if (data.sourceId !== previewSourceId) return
    markCanvasAlive()
    // targetParentId 既可能是区域 id 也可能是容器节点 id（与 move 同一套语义），按树里有没有这个 id 分流
    const asContainer = treeRows.value.some((row) => row.id === data.targetParentId)
    const result = asContainer
      ? editor.addNode(data.componentType, null, data.beforeNodeId, data.targetParentId)
      : editor.addNode(data.componentType, data.targetParentId, data.beforeNodeId, null)
    if (!result.ok) ElMessage.warning(coreMsg(result))
    return
  }
  // 画布可视化缩放：手柄松手组装的 resize 消息 → style.width/height 落库（px 字符串已过消息守卫）
  if (isLowcodePreviewResizeMessage(data)) {
    if (data.sourceId !== previewSourceId) return
    markCanvasAlive()
    if (data.width) updateNodeStyle(data.nodeId, 'width', data.width)
    if (data.height) updateNodeStyle(data.nodeId, 'height', data.height)
  }
  // 3.2 自由坐标：absolute 容器内拖拽 → style.left/top 落库（px 字符串已过消息守卫；树序不受影响）
  if (isLowcodePreviewAbsoluteMoveMessage(data)) {
    if (data.sourceId !== previewSourceId) return
    markCanvasAlive()
    if (data.left) updateNodeStyle(data.nodeId, 'left', data.left)
    if (data.top) updateNodeStyle(data.nodeId, 'top', data.top)
  }
  // 非本会话来源但确为画布回传形态：同样证明预览服务在跑（存活判定与会话校验解耦）
  if (!canvasAlive.value && isCanvasLivenessMessage(data)) markCanvasAlive()
}

function onChannelMessage(event: { data: unknown }): void {
  acceptCanvasTap(event.data)
}

function onEditorWindowMessage(event: MessageEvent<unknown>): void {
  // P2-1 修复：只接受同源预览窗口的消息（noopener popup 无句柄时仅 origin 兜底；
  // 有句柄时同时校验 source）。不可信来源一律丢弃，不进入 acceptCanvasTap。
  if (!isTrustedPreviewMessageEvent(event, {
    expectedOrigin: typeof window !== 'undefined' && window.location ? window.location.origin : '',
    expectedSource: previewWindow.value,
  })) return
  acceptCanvasTap(event.data)
}

watch(selectedNodeId, (nodeId) => {
  previewPublisher.publishSelection(nodeId)
})

// iframe（重）挂载即武装存活探测：文档就绪/重试连接/画布回切都会经 canvasNonce 触发
watch([page, canvasNonce], () => {
  if (page.value && canvasMode.value === 'iframe') armCanvasProbe()
})

// ---------- 打开已有页面：草稿清单 + 未保存确认 ----------
interface DraftOption {
  id: string
  label: string
}
const draftOptions = ref<DraftOption[]>([])

async function refreshDraftOptions(): Promise<void> {
  try {
    const result = await listPages({ limit: 50 })
    draftOptions.value = (result.items ?? []).map((item) => ({
      id: item.id,
      label: `${item.name || item.key}（${item.key} · ${item.state}）`,
    }))
  } catch {
    // 静默清空会让管理员把「403/网络失败」读成「我一条草稿都没有」——失败必须可见。
    draftOptions.value = []
    ElMessage.warning(pe('messages.draftLoadFailed'))
  }
}

/** 未保存时弹确认框：resolve=放弃修改继续，reject=留在当前状态。 */
async function confirmDiscardChanges(): Promise<boolean> {
  if (!dirty.value) return true
  try {
    await ElMessageBox.confirm(pe('messages.unsavedConfirm'), pe('messages.unsavedConfirmTitle'), {
      type: 'warning',
      confirmButtonText: pe('messages.unsavedConfirmOk'),
      cancelButtonText: pe('messages.unsavedConfirmCancel'),
    })
    return true
  } catch {
    return false
  }
}

async function onPickExisting(pageId: string): Promise<void> {
  if (!pageId) return
  if (!(await confirmDiscardChanges())) return
  void loadExistingDraft(pageId)
}

// ---------- 键盘快捷键：Ctrl/Cmd+Z 撤销、Ctrl/Cmd+Shift+Z 或 Ctrl+Y 重做、Ctrl/Cmd+S 保存、Ctrl/Cmd+D 复制、Delete 删除选中节点 ----------
function onKeyDown(event: KeyboardEvent): void {
  const target = event.target as HTMLElement | null
  const typing = Boolean(target && (target.tagName === 'INPUT' || target.tagName === 'TEXTAREA'
    || target.tagName === 'SELECT' || target.isContentEditable))
  const mod = event.ctrlKey || event.metaKey
  if (mod && event.key.toLowerCase() === 'z') {
    if (typing) return
    event.preventDefault()
    if (event.shiftKey) redo()
    else undo()
    return
  }
  if (mod && event.key.toLowerCase() === 'y') {
    if (typing) return
    event.preventDefault()
    redo()
    return
  }
  if (mod && event.key.toLowerCase() === 's') {
    // 浏览器默认"保存网页"必须拦截；输入焦点中同样允许保存
    event.preventDefault()
    if (page.value && !saving.value) void saveDraft()
    return
  }
  if (mod && event.key.toLowerCase() === 'a') {
    // Ctrl/Cmd+A：全选（与行业编辑器一致；对齐/分布类操作在多选同父容器时才可用）
    if (typing) return
    event.preventDefault()
    selectAll()
    return
  }
  if (mod && event.key.toLowerCase() === 'd') {
    if (typing) return
    event.preventDefault()
    if (selectedNodeIds.value.length > 1) duplicateSelected()
    else if (selectedNodeId.value) duplicate(selectedNodeId.value)
    return
  }
  // Ctrl/Cmd+C：复制选中节点到内部剪贴板（与 Ctrl+V 成对；此前只有粘贴没有复制）。
  // 用户框选了文本（非输入框，如画布文案）时放行原生复制：只有无选区才拦截为"复制节点"。
  if (mod && event.key.toLowerCase() === 'c') {
    if (typing) return
    if (window.getSelection()?.toString()) return
    event.preventDefault()
    copySelectionToClipboard()
    return
  }
  // Ctrl/Cmd+V：内部剪贴板粘贴。粘贴到选中节点之后（同父级），无选中则追加到选中区域末尾；
  // 空剪贴板静默忽略（与主流编辑器一致）。
  if (mod && event.key.toLowerCase() === 'v') {
    if (typing) return
    event.preventDefault()
    pasteAtAnchor(selectedNodeId.value, selectedRegionId.value)
    return
  }
  // Tab / Shift+Tab：焦点在画布或节点树内时，在节点间前后移动选中。
  // 不劫持全局 Tab：焦点还在工具栏/页面外边时，Tab 必须走浏览器原生顺序；
  // 到首/尾节点也不循环，交还浏览器，避免把键盘用户困在画布里（WCAG 键盘陷阱）。
  if (event.key === 'Tab' && !typing && !mod) {
    if (!(target instanceof HTMLElement)) return
    if (target.closest('button, a, input, textarea, select, [contenteditable="true"]') !== null) return
    const inCanvas = target.closest('.pe3__canvas, .pe3__tree') !== null
    if (!inCanvas) return
    const rows = treeRows.value
    if (rows.length === 0) return
    const current = rows.findIndex((row) => row.id === selectedNodeId.value)
    const step = event.shiftKey ? -1 : 1
    const start = current >= 0 ? current : (step > 0 ? -1 : 0)
    const next = start + step
    if (next < 0 || next >= rows.length) return
    event.preventDefault()
    selectNode(rows[next].regionId, rows[next].id)
    return
  }
  // Ctrl/Cmd+方向键：微移绝对定位节点坐标（Figma 式 nudge）；Shift 加速。多选整体偏移。
  if (mod && (event.key === 'ArrowUp' || event.key === 'ArrowDown' || event.key === 'ArrowLeft' || event.key === 'ArrowRight') && !typing) {
    event.preventDefault()
    const step = event.shiftKey ? 8 : 1
    const dx = event.key === 'ArrowRight' ? step : event.key === 'ArrowLeft' ? -step : 0
    const dy = event.key === 'ArrowDown' ? step : event.key === 'ArrowUp' ? -step : 0
    nudgeSelected(dx, dy)
    return
  }
  if ((event.key === 'Delete' || event.key === 'Backspace') && !typing && selectedNodeId.value) {
    event.preventDefault()
    if (selectedNodeIds.value.length > 1) removeMultiple()
    else remove(selectedNodeId.value)
    return
  }
  // Esc：先收浮层（帮助/历史），再关右键菜单、清选中；输入框中交给控件自己处理，不抢
  if (event.key === 'Escape' && !typing) {
    if (helpOpen.value || historyOpen.value) {
      helpOpen.value = false
      historyOpen.value = false
      return
    }
    closeContextMenu()
    clearSelection()
    return
  }
  // ↑/↓ 移动选中节点一位；Alt+↑↓ 移到首/末（↑/= 缩放交给 ? 帮助里声明的组合）
  if ((event.key === 'ArrowUp' || event.key === 'ArrowDown') && !typing && selectedNodeId.value && !mod) {
    event.preventDefault()
    const delta: -1 | 1 = event.key === 'ArrowUp' ? -1 : 1
    if (event.altKey) moveToEdge(selectedNodeId.value, delta)
    else move(selectedNodeId.value, delta)
    return
  }
  // ?：快捷键帮助浮层（输入框中不触发）
  if (event.key === '?' && !typing) {
    event.preventDefault()
    helpOpen.value = !helpOpen.value
  }
}

/**
 * 粘贴落点：选中节点存在时插到它**后面**（同父级），否则退回区域末尾。
 * 此前 Ctrl+V 一律追加到区域末尾，与"复制后紧接着改"的主路径不一致。
 */
function pasteAtAnchor(anchorNodeId: string | null, regionId: string | null): void {
  const parentId = anchorNodeId ? parentIdOf(anchorNodeId) : null
  // parentIdOf 对顶层节点返回"区域 id"，而 pasteNode 的第一参会按"父容器节点"查找，
  // 把区域 id 当容器传进去会查不到槽位、整次粘贴静默失败。顶层锚点必须走 region 落点。
  const parentIsRegion = parentId !== null && nodeSummaries.value.some((region) => region.id === parentId)
  let result: ReturnType<typeof pasteNode>
  if (!parentId) result = pasteNode(null, null, regionId)
  else if (parentIsRegion) result = pasteNode(null, nextSiblingIdOf(anchorNodeId!), parentId)
  else result = pasteNode(parentId, nextSiblingIdOf(anchorNodeId!), null)
  if (!result.ok && result.code !== 'messages.clipboardEmpty') {
    ElMessage.info(coreMsg(result))
  }
}

/** 选中节点所在父容器 id（顶层节点 = 区域 id），供粘贴落点解析。 */
function parentIdOf(nodeId: string): string | null {
  for (const region of nodeSummaries.value) {
    if (region.nodes.some((n) => n.id === nodeId)) return region.id
    const found = findParentContainer(region.nodes, nodeId)
    if (found) return found
  }
  return null
}

function findParentContainer(nodes: Array<{ id: string; nodes?: Array<{ id: string }> }>, nodeId: string): string | null {
  for (const node of nodes) {
    const children = (node as { nodes?: Array<{ id: string }> }).nodes ?? []
    if (children.some((child) => child.id === nodeId)) return node.id
    const deeper = findParentContainer(children as never[], nodeId)
    if (deeper) return deeper
  }
  return null
}

function nextSiblingIdOf(nodeId: string): string | null {
  const row = treeRows.value.find((candidate) => candidate.id === nodeId)
  if (!row) return null
  const index = treeRows.value.indexOf(row)
  const next = treeRows.value[index + 1]
  return next && next.parentId === row.parentId ? next.id : null
}

/** Alt+↑/↓：移到同级首位/末位（重复调用 moveNode 直到越界，共用一条撤销链的多次提交）。 */
function moveToEdge(nodeId: string, direction: -1 | 1): void {
  for (let guard = 0; guard < 500; guard += 1) {
    const located = editor.locateNode(nodeId)
    if (!located) return
    const target = located.index + direction
    if (target < 0 || target >= located.parentArray.length) return
    editor.moveNode(nodeId, direction)
  }
}

// ---------- 未保存离开守卫：刷新/关闭走 beforeunload；应用内路由离开走路由守卫（mock 环境防御式注册） ----------
function onBeforeUnload(event: BeforeUnloadEvent): void {
  if (!dirty.value) return
  event.preventDefault()
  event.returnValue = ''
}

function styleSwatch(colorKey: string): string {
  const value = styleOf(colorKey)
  // 未设置返回空串而不是 #000000 假值：ColorPicker 对空串显示"未设置"（transparent + unset 标签），
  // 若喂 #000000，清空后输入框会被重新同步成黑、下一次 change 又把假值写回 schema——键永远删不掉。
  return typeof value === 'string' && /^#[0-9a-fA-F]{3,8}$/.test(value) ? value : ''
}

function syncMetaDrafts(): void {
  pageKeyDraft.value = page.value?.pageKey ?? ''
  titleDraft.value = page.value?.pageMeta.title ?? ''
  titleI18nKeyDraft.value = page.value?.pageMeta.titleI18nKey ?? ''
  themeDraft.value = page.value?.themeRef ?? ''
  routeH5Draft.value = page.value?.pageMeta.route?.h5 ?? ''
  routeMiniDraft.value = page.value?.pageMeta.route?.miniProgram ?? ''
  const meta = page.value?.pageMeta
  pageBackgroundDraft.value = meta?.pageBackground ?? ''
  // navigation 缺省 → 下拉停在"默认导航栏"（空串），而不是 'default'：
  // schema 里"没配"和"配成 default"是两种文档，混用会让清除操作写出一条多余字段。
  navigationStyleDraft.value = meta?.navigation?.style ?? ''
  navigationTitleDraft.value = meta?.navigation?.title ?? ''
  navigationTitleI18nKeyDraft.value = meta?.navigation?.titleI18nKey ?? ''
  navigationBgDraft.value = meta?.navigation?.backgroundColor ?? ''
  navigationTextDraft.value = meta?.navigation?.textColor ?? ''
  shareTitleDraft.value = meta?.share?.title ?? ''
  shareTitleI18nKeyDraft.value = meta?.share?.titleI18nKey ?? ''
  shareDescDraft.value = meta?.share?.description ?? ''
  shareImageDraft.value = meta?.share?.imageAssetId ?? ''
}

// ---------- 草稿 JSON 导入/导出：跨环境迁移与手工备份（载入走 loadFromJson 的 Schema 校验门禁） ----------
// 自动保存与冲突备份的键前缀集中在此：备份先于"重读"逻辑被引用，避免声明顺序踩 TDZ。
const AUTOSAVE_STORAGE_KEY = 'feige-lowcode-v3-autosave'
const AUTOSAVE_SLOT_SEPARATOR = '::'
const CONFLICT_STORAGE_PREFIX = 'feige-lowcode-v3-conflict'
const jsonImportOpen = ref(false)
const jsonImportFocus = useDialogFocusReturn()
const jsonImportText = ref('')

function downloadJson(text: string, name: string): void {
  const blob = new Blob([text], { type: 'application/json' })
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = name
  document.body.appendChild(link)
  link.click()
  link.remove()
  URL.revokeObjectURL(url)
}

function onExportJson(): void {
  if (!page.value) return
  try {
    downloadJson(editor.toJson(), `${page.value.pageKey || 'lowcode-page'}-${serverRevision.value ?? 'draft'}.json`)
  } catch {
    ElMessage.error(pe('json.exportFailed'))
  }
}

/**
 * 409 冲突点"重读"前的兜底：先把本地文档导出成文件、再落一份 conflict 备份。
 * 没有这一步，`loadExistingDraft` 会重置脏态 → 1s 后 `writeAutosave` 见 dirty=false 直接
 * `clearAutosave()`，本地未保存副本连同撤销栈一起蒸发（2026-11-28 审查 P1-7）。
 */
function backupLocalBeforeReload(pageId: string): void {
  const current = page.value
  if (!current) return
  try {
    window.localStorage.setItem(
      `${CONFLICT_STORAGE_PREFIX}${AUTOSAVE_SLOT_SEPARATOR}${pageId}${AUTOSAVE_SLOT_SEPARATOR}${Date.now()}`,
      JSON.stringify({
        schema: editor.toJson(),
        pageKey: current.pageKey,
        serverRevision: serverRevision.value,
        savedAt: new Date().toISOString(),
      }),
    )
  } catch {
    // 配额满等写失败不阻塞重读：文件导出已经保住内容
  }
  try {
    downloadJson(editor.toJson(), `${current.pageKey || 'lowcode-page'}-conflict-${serverRevision.value ?? 'draft'}.json`)
  } catch {
    // 下载被浏览器拦截时仍有 conflict 备份与提示文案兜底
  }
}

async function onImportJson(): Promise<void> {
  const text = jsonImportText.value.trim()
  if (!text) {
    ElMessage.info(pe('json.importEmpty'))
    return
  }
  // loadFromJson 会清空撤销历史并重置脏态：带未保存修改时先确认，否则一键导入即静默丢改动
  if (dirty.value && !(await confirmDiscardChanges())) return
  const result = editor.loadFromJson(text)
  if (!result.ok) {
    ElMessage.error(coreMsg(result))
    return
  }
  syncMetaDrafts()
  ElMessage.success(pe('json.importOk'))
  jsonImportText.value = ''
  jsonImportOpen.value = false
}

function onPickTemplate(templateKey: string): void {
  serverPageId.value = null
  serverVersion.value = null
  serverRevision.value = null
  // 选了模板即放弃待恢复的本地草稿：横幅只在未建页时出现，不清会让恢复入口永久不可达
  // 且 localStorage 里的自动保存残留到下次打开又冒出来（2026-10-12 修复）
  pendingRestore.value = null
  clearAutosave()
  editor.instantiateFromTemplate(templateKey)
  syncMetaDrafts()
  refreshSavedPoints()
  void refreshServerRevisions()
}

/** 时间戳按本机时区展示（此前直接切 UTC 的 ISO 串，显示的不是本地时间）。 */
function formatLocalTime(value: string): string {
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return value
  const pad = (n: number): string => String(n).padStart(2, '0')
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}`
}

function onPageKeyChange(): void {
  const registration = findPageRoute(pageKeyDraft.value)
  if (!registration) {
    syncMetaDrafts()
    ElMessage.error(pe('messages.pageKeyNotRegistered'))
    return
  }
  editor.updatePageKey(registration.pageKey)
  editor.updatePageMeta({
    routeH5: registration.h5 ?? '',
    routeMiniProgram: registration.miniProgram ?? '',
  })
  syncMetaDrafts()
}
function onTitleChange(): void {
  editor.updatePageMeta({ title: titleDraft.value })
}
/** 标题语言键：清空写 null 删字段（空串留在文档里没有语义，且会让"是否配过"变成三态）。 */
function onTitleI18nKeyChange(value: string): void {
  titleI18nKeyDraft.value = value
  editor.updatePageMeta({ titleI18nKey: value.trim() || null })
}
/** 页面级设置的统一反馈：成功即提示，失败按原因告警（含"至少一个投放端"等约束）。 */
function notifyPageSetting(result: LowcodePageSettingResult): void {
  if (result.ok) ElMessage.success(coreMsg(result))
  else ElMessage.warning(coreMsg(result))
}
function onThemeChange(): void {
  notifyPageSetting(updatePageTheme(themeDraft.value || undefined))
}
function onTargetToggle(value: LowcodePageTarget, checked: boolean | string | number): void {
  const current = pageSettings.value?.target ?? []
  const next = checked ? [...current, value] : current.filter((t) => t !== value)
  notifyPageSetting(updatePageTarget(next))
}
function onRouteH5Change(): void {
  editor.updatePageMeta({ routeH5: routeH5Draft.value })
}
function onRouteMiniChange(): void {
  editor.updatePageMeta({ routeMiniProgram: routeMiniDraft.value })
}

// ---------- 页面级外观：背景色 / 导航栏 / 分享卡片 ----------
/** ColorPicker 输出的颜色即 #RRGGBB；守卫保留给手输与未来控件变化，非法值不写进 schema。 */
const HEX_COLOR_RE = /^#[0-9a-fA-F]{6}$/

function onPageBackgroundChange(value: string): void {
  pageBackgroundDraft.value = value
  // ColorPicker 清空输入 emit ''：与"清除"按钮同一语义（null 删键回落主题背景），
  // 否则选择器显示"未设置"而 schema 仍是旧色，两处状态失联。
  if (value === '') {
    editor.updatePageMeta({ pageBackground: null })
    return
  }
  if (!HEX_COLOR_RE.test(value)) return
  editor.updatePageMeta({ pageBackground: value })
}

/** 清除背景 = 回落到 themeRef 的主题背景（写 null，不是空串——空串过不了契约形状校验）。 */
function onPageBackgroundClear(): void {
  pageBackgroundDraft.value = ''
  editor.updatePageMeta({ pageBackground: null })
}

/**
 * 导航栏写入。
 *
 * 选「默认导航栏」时整块删除 navigation，而不是写 `{style:'default'}`：后者会让文档多出
 * 一个语义上等于"没配置"的字段，后续再想判断"运营是否自定义过"就得比对默认值。
 */
function onNavigationChange(): void {
  if (navigationStyleDraft.value !== 'custom') {
    editor.updatePageMeta({ navigation: null })
    return
  }
  const title = navigationTitleDraft.value.trim()
  const titleI18nKey = navigationTitleI18nKeyDraft.value.trim()
  const background = navigationBgDraft.value
  const textColor = navigationTextDraft.value
  editor.updatePageMeta({
    navigation: {
      style: 'custom',
      ...(title ? { title } : {}),
      ...(titleI18nKey ? { titleI18nKey } : {}),
      ...(HEX_COLOR_RE.test(background) ? { backgroundColor: background } : {}),
      ...(textColor === '#000000' || textColor === '#ffffff' ? { textColor } : {}),
    },
  })
}

function onNavigationBgChange(value: string): void {
  navigationBgDraft.value = value
  onNavigationChange()
}

/**
 * 分享卡片写入。
 *
 * share.title 在契约里必填：标题被清空时整块删除 share，而不是写一个缺 title 的对象——
 * 后者能存进草稿却过不了发布校验，运营会在点发布时才看到一句莫名的"share.title 必填"。
 */
function onShareChange(): void {
  const title = shareTitleDraft.value.trim()
  if (!title) {
    editor.updatePageMeta({ share: null })
    return
  }
  const description = shareDescDraft.value.trim()
  const titleI18nKey = shareTitleI18nKeyDraft.value.trim()
  const imageAssetId = shareImageDraft.value.trim()
  editor.updatePageMeta({
    share: {
      title,
      ...(titleI18nKey ? { titleI18nKey } : {}),
      ...(description ? { description } : {}),
      ...(imageAssetId ? { imageAssetId } : {}),
    },
  })
}
/** 当前页面的模板来源显示名；无模板（手工搭建）返回空串，由视图回退提示文案。 */
function pageTemplateNameOf(): string {
  const key = pageSettings.value?.templateKey
  if (!key) return ''
  const tpl = LOWCODE_TEMPLATES.find((candidate) => candidate.templateKey === key)
  return tpl ? templateNameOf(tpl) : key
}

function selectRegion(regionId: string): void {
  selectedRegionId.value = regionId
}
/**
 * 选中节点：委托核心 selectNode（维护 selectedNodeId 主选中 + selectedNodeIds 多选集合）。
 * additive=true 时加选/反选（页面树 Ctrl/Shift 点击、画布多选点选同步）。
 */
function selectNode(regionId: string, nodeId: string, additive = false): void {
  selectedRegionId.value = regionId
  editor.selectNode(nodeId, additive)
}

/** 内部剪贴板是否有内容：决定上下文菜单「粘贴」是否可用（复制成功即置位）。 */
const hasClipboard = ref(false)
function copySelectionToClipboard(): void {
  const ids = selectedNodeIds.value.length > 1
    ? [...selectedNodeIds.value]
    : (selectedNodeId.value ? [selectedNodeId.value] : [])
  if (ids.length === 0) return
  const result = editor.copyNodes(ids)
  if (result.ok) {
    hasClipboard.value = true
    ElMessage.success(coreMsg(result))
  }
}

// ---------- 右键上下文菜单：画布/页面树行右击 → 派生菜单（buildContextMenu）+ 视口内定位 ----------
interface ContextMenuState {
  visible: boolean
  left: number
  top: number
  kind: 'node' | 'region'
  nodeId: string | null
  regionId: string | null
  items: ContextMenuItem[]
}
const contextMenu = ref<ContextMenuState | null>(null)

/** 打开上下文菜单：节点右击先纳入选中（非多选区时收敛为单选），再派生全量菜单。 */
function openContextMenu(event: MouseEvent, opts: { kind: 'node' | 'region'; nodeId: string | null; regionId: string | null }): void {
  event.preventDefault()
  let nodeId: string | null = opts.nodeId
  if (opts.kind === 'node' && nodeId) {
    // 右击不在选区内的节点：先单选它（选区既有内容则并入多选）
    if (!selectedNodeIds.value.includes(nodeId)) {
      selectNode(opts.regionId ?? selectedRegionId.value ?? '', nodeId, selectedNodeIds.value.length > 0)
    }
  } else {
    nodeId = null
  }
  const bounds = nodeId ? siblingBounds(nodeId) : { canMoveUp: false, canMoveDown: false }
  const parentInfo = nodeId ? nodeParentInfo(nodeId) : null
  const geom = selectionGeometry.value
  const capabilities = {
    kind: opts.kind,
    selectionCount: geom.count,
    hasClipboard: hasClipboard.value,
    canMoveUp: bounds.canMoveUp,
    canMoveDown: bounds.canMoveDown,
    canSelectParent: parentInfo ? !parentInfo.parentIsRegion : false,
    canSelectRegion: opts.kind === 'node',
    canAlignHorizontal: geom.canAlignHorizontal,
    canAlignVertical: geom.canAlignVertical,
    canDistribute: geom.canDistribute,
  }
  const items = buildContextMenu(capabilities)
  const measured = { width: 200, height: items.length * 32 + 12 }
  const anchor = (event.currentTarget as HTMLElement | null)?.getBoundingClientRect()
  const pos = contextMenuPosition(
    { x: anchor ? anchor.left + anchor.width / 2 : event.clientX, y: anchor ? anchor.top + 8 : event.clientY },
    measured,
    { width: window.innerWidth, height: window.innerHeight },
  )
  contextMenu.value = {
    visible: true, left: pos.left, top: pos.top, kind: opts.kind, nodeId, regionId: opts.regionId, items,
  }
}
function closeContextMenu(): void {
  if (contextMenu.value) contextMenu.value = { ...contextMenu.value, visible: false }
}

/** 派发上下文菜单动作：按 id 走既有编辑命令，菜单随即关闭。 */
function runContextAction(id: ContextMenuActionId): void {
  const menu = contextMenu.value
  const nodeId = menu?.nodeId ?? selectedNodeId.value
  const regionId = menu?.regionId ?? selectedRegionId.value
  switch (id) {
    case 'copy':
      copySelectionToClipboard()
      break
    case 'paste':
      pasteAtAnchor(selectedNodeId.value, selectedRegionId.value)
      break
    case 'duplicate':
      if (selectedNodeIds.value.length > 1) duplicateSelected()
      else if (nodeId) duplicate(nodeId)
      break
    case 'remove':
      if (selectedNodeIds.value.length > 1) removeMultiple()
      else if (nodeId) remove(nodeId)
      break
    case 'move-up':
      if (nodeId) move(nodeId, -1)
      break
    case 'move-down':
      if (nodeId) move(nodeId, 1)
      break
    case 'move-top':
      if (nodeId) moveToEdge(nodeId, -1)
      break
    case 'move-bottom':
      if (nodeId) moveToEdge(nodeId, 1)
      break
    case 'align-left':
      alignSelected('left')
      break
    case 'align-right':
      alignSelected('right')
      break
    case 'align-top':
      alignSelected('top')
      break
    case 'align-bottom':
      alignSelected('bottom')
      break
    case 'distribute-h':
      distributeSelected('h')
      break
    case 'distribute-v':
      distributeSelected('v')
      break
    case 'select-parent': {
      const info = nodeId ? nodeParentInfo(nodeId) : null
      if (info && !info.parentIsRegion) {
        const row = treeRows.value.find((r) => r.id === info.parentId)
        if (row) selectNode(row.regionId, info.parentId)
      }
      break
    }
    case 'select-region':
      if (regionId) selectRegion(regionId)
      break
  }
  closeContextMenu()
}

// ---------- 校验问题定位：把校验面板里的一条错误跳到画布/树上的出错节点 ----------
/**
 * 校验问题的 path 用数组下标描述（regions[0].nodes[1].props.title），**不含节点 id**；
 * 这里按同一套下标逐层走当前 schema，解析出问题所在的「区域」与「最深节点」id。
 * 解析不出（区域级问题如 regions[0].id、或 path 已随编辑失效）时返回 null，
 * 面板即隐藏「定位」按钮——不猜、不误跳。
 */
function resolveIssueLocation(path: string): { regionId: string | null; nodeId: string | null } {
  const schema = page.value as unknown as { regions?: Array<Record<string, unknown>> } | null
  if (!schema || !path) return { regionId: null, nodeId: null }
  const tokens = path.split(/[.[\]]/).filter((t) => t !== '')
  let regionId: string | null = null
  let nodeId: string | null = null
  let cursor: unknown = schema
  for (const token of tokens) {
    if (cursor === null || typeof cursor !== 'object') break
    if (/^\d+$/.test(token)) {
      if (!Array.isArray(cursor)) break
      cursor = cursor[Number(token)]
    } else {
      cursor = (cursor as Record<string, unknown>)[token]
    }
    if (cursor && typeof cursor === 'object') {
      const obj = cursor as Record<string, unknown>
      // 区域靠 layout 标识、节点靠 componentType 标识（同有 id，不能只看 id）
      if (typeof obj.id === 'string') {
        if ('layout' in obj) regionId = obj.id
        else if ('componentType' in obj) nodeId = obj.id
      }
    }
  }
  return { regionId, nodeId }
}

/** 面板只关心「能不能跳到某个节点」：解析出节点 id 才给定位按钮。 */
function nodeIdFromIssuePath(path: string): string | null {
  return resolveIssueLocation(path).nodeId
}

/** 定位：选中出错节点（连带其区域），让属性面板直接落到问题处。区域级问题无节点可选时忽略。 */
function locateIssue(path: string): void {
  const { regionId, nodeId } = resolveIssueLocation(path)
  if (regionId && nodeId) selectNode(regionId, nodeId)
}

// ---------- 嵌套树扁平行：深度缩进渲染 + 拖放目标解析（区域 / 容器均可为目标） ----------
interface TreeRow {
  id: string
  componentType: string
  isContainer: boolean
  depth: number
  parentId: string
  regionId: string
}

const treeRows = computed<TreeRow[]>(() => {
  const rows: TreeRow[] = []
  const walk = (
    nodes: Array<{ id: string; componentType: string; isContainer: boolean; nodes: never[] }>,
    depth: number,
    parentId: string,
    regionId: string,
  ): void => {
    for (const node of nodes) {
      rows.push({ id: node.id, componentType: node.componentType, isContainer: node.isContainer, depth, parentId, regionId })
      if (node.isContainer) walk(node.nodes, depth + 1, node.id, regionId)
    }
  }
  for (const region of nodeSummaries.value) {
    walk(region.nodes as never[], 0, region.id, region.id)
  }
  return rows
})

/** 屏幕阅读器播报当前选中节点；Tab 循环选中时也能听到变化，而不是只有视觉高亮。 */
const selectionAnnouncement = computed(() => {
  if (!selectedNodeId.value) return ''
  const row = treeRows.value.find((candidate) => candidate.id === selectedNodeId.value)
  if (!row) return ''
  return pe('tree.selectedAnnouncement', { type: row.componentType, id: row.id })
})

/**
 * 每个节点在"同一父级内的位置"：用于把树行的 ↑/↓ 在首位/末位置灰。
 * 之前按钮永远可点，点到边界是无声 no-op（列表没动、也没提示），用户会以为点击丢了。
 * 注意块内兄弟在两段数组里并不连续（容器的子节点插在中间），所以按 parentId 分组取组内序号，
 * 不能拿 treeRows 的相邻行当兄弟。
 */
const siblingPosition = computed<Map<string, { first: boolean, last: boolean }>>(() => {
  const groups = new Map<string, string[]>()
  for (const row of treeRows.value) {
    const ids = groups.get(row.parentId)
    if (ids) ids.push(row.id)
    else groups.set(row.parentId, [row.id])
  }
  const positions = new Map<string, { first: boolean, last: boolean }>()
  for (const ids of groups.values()) {
    ids.forEach((id, index) => {
      positions.set(id, { first: index === 0, last: index === ids.length - 1 })
    })
  }
  return positions
})

/**
 * 选中节点的祖先链（区域 → 各层容器 → 自身）：嵌套容器（3.1）场景的层级定位面包屑。
 * 深层节点在画布/属性面板里看不到"自己在哪"，链上每一环可点即跳（P1 层级导航）。
 */
const selectedBreadcrumb = computed<Array<{ id: string; label: string; kind: 'region' | 'node' }>>(() => {
  const target = selectedNodeId.value
  if (!target) return []
  let found: Array<{ id: string; label: string; kind: 'region' | 'node' }> | null = null
  const walk = (
    nodes: Array<{ id: string; componentType: string; isContainer: boolean; nodes: never[] }>,
    trail: Array<{ id: string; label: string; kind: 'region' | 'node' }>,
  ): void => {
    for (const node of nodes) {
      if (found) return
      const next = [...trail, { id: node.id, label: `${componentNameOf(node.componentType)} · ${node.id}`, kind: 'node' as const }]
      if (node.id === target) {
        found = next
        return
      }
      if (node.isContainer) walk(node.nodes as never[], next)
    }
  }
  for (const region of nodeSummaries.value) {
    if (found) break
    walk(region.nodes as never[], [{ id: region.id, label: pe('tree.regionCrumb', { id: region.id }), kind: 'region' }])
  }
  return found ?? []
})

function selectBreadcrumb(crumb: { id: string; kind: 'region' | 'node' }): void {
  if (crumb.kind === 'region') selectRegion(crumb.id)
  else selectNode(selectedRegionId.value ?? '', crumb.id)
}

// ---------- 节点树折叠：默认只展开第一层；深层容器点箭头展开，选中节点的祖先链自动展开 ----------
// 背景：整树平铺时，深层页面每个节点都渲染成一行，选中/拖拽/校验都触发全表重排。
// 这里把"可见行"与"全量行(treeRows)"分离：treeRows 仍服务拖放落点/兄弟序解析，
// 渲染只走 visibleTreeRows——深度 0 恒显示，深层行仅当父容器展开时才挂载。
const expandedNodeIds = ref<Set<string>>(new Set())

/** 含有子节点的容器 id 集合：只有这些容器才渲染展开/折叠箭头（叶子容器不显示箭头）。 */
const childParentIds = computed<Set<string>>(() => {
  const set = new Set<string>()
  for (const row of treeRows.value) set.add(row.parentId)
  return set
})

/** 选中节点的祖先容器链（含自身若是容器）：自动展开，保证画布/校验定位过来的节点在树里可见。 */
const selectedAncestorIds = computed<Set<string>>(() => {
  const set = new Set<string>()
  const target = selectedNodeId.value
  if (!target) return set
  const targetRow = treeRows.value.find((row) => row.id === target)
  if (targetRow?.isContainer) set.add(target)
  let cursor: string | null = targetRow?.parentId ?? null
  while (cursor) {
    const row = treeRows.value.find((candidate) => candidate.id === cursor)
    if (!row) break // 区域 id 不是节点，向上到区域即止
    set.add(cursor)
    cursor = row.parentId
  }
  return set
})

/** 容器是否展开：手动展开，或选中节点位于其子树内（自动展开）。 */
function isNodeOpen(nodeId: string): boolean {
  return expandedNodeIds.value.has(nodeId) || selectedAncestorIds.value.has(nodeId)
}

function toggleNode(nodeId: string): void {
  const next = new Set(expandedNodeIds.value)
  if (next.has(nodeId)) next.delete(nodeId)
  else next.add(nodeId)
  expandedNodeIds.value = next
}

/** 渲染用扁平行：深度 0 恒显示；深层行仅当父容器展开时挂载（未展开的子树不产生 DOM）。 */
const visibleTreeRows = computed<TreeRow[]>(() => {
  const rows: TreeRow[] = []
  const walk = (
    nodes: Array<{ id: string; componentType: string; isContainer: boolean; nodes: never[] }>,
    depth: number,
    parentId: string,
    regionId: string,
  ): void => {
    for (const node of nodes) {
      const parentOpen = depth === 0 || isNodeOpen(parentId)
      if (parentOpen) {
        rows.push({ id: node.id, componentType: node.componentType, isContainer: node.isContainer, depth, parentId, regionId })
      }
      if (node.isContainer) walk(node.nodes, depth + 1, node.id, regionId)
    }
  }
  for (const region of nodeSummaries.value) {
    walk(region.nodes as never[], 0, region.id, region.id)
  }
  return rows
})

// ---------- 树搜索：忽略折叠，直接在全量行里匹配 ----------
// 背景：树默认折叠，大页面里找一个节点要逐层点箭头；搜索绕开折叠状态，命中行直接平铺。
const treeQuery = ref('')

/** 行的可读标签（与树行显示同源，供搜索高亮复用）。 */
function treeRowLabel(row: TreeRow): string {
  return `${row.isContainer ? pe('tree.containerLabel') : componentNameOf(row.componentType)} · ${row.id}`
}

/**
 * 匹配 id / componentType / 本地化组件名。
 * 运营记不住 `home-banner` 这种 id，通常记得"按钮""徽章"——所以本地化名必须参与匹配。
 */
function matchesTreeQuery(row: TreeRow, query: string): boolean {
  const needle = query.toLowerCase()
  return row.id.toLowerCase().includes(needle)
    || row.componentType.toLowerCase().includes(needle)
    || componentNameOf(row.componentType).toLowerCase().includes(needle)
}

const treeRenderRows = computed<TreeRow[]>(() => {
  const query = treeQuery.value.trim()
  if (!query) return visibleTreeRows.value
  return treeRows.value.filter((row) => matchesTreeQuery(row, query))
})

/** 搜索时只渲染有命中的区域：否则一堆空区域标题会把结果挤出视野。 */
const visibleRegions = computed(() => {
  if (!treeQuery.value.trim()) return nodeSummaries.value
  const hitRegions = new Set(treeRenderRows.value.map((row) => row.regionId))
  return nodeSummaries.value.filter((region) => hitRegions.has(region.id))
})

/**
 * 按 regionId 预分组树行。原先模板里是
 * `v-for="row in treeRenderRows.filter((c) => c.regionId === region.id)"`——
 * 每个区域在每次组件重渲染时都全量扫一遍整棵树（R×N 次比较），
 * 树搜索框打字（60~100 字符/分）或选中态变化都会触发整棵树面板重渲染。
 * 提到 computed 后只随树/搜索结果变化算一次，模板直接按 region 取分组。
 */
const rowsByRegion = computed<Map<string, TreeRow[]>>(() => {
  const map = new Map<string, TreeRow[]>()
  for (const row of treeRenderRows.value) {
    const list = map.get(row.regionId)
    if (list === undefined) {
      map.set(row.regionId, [row])
    } else {
      list.push(row)
    }
  }
  return map
})

/** 命中片段切分：hit=true 的片段由模板渲染成 <mark>，其余原样输出。 */
function highlightParts(text: string, query: string): Array<{ text: string; hit: boolean }> {
  if (!query) return [{ text, hit: false }]
  const haystack = text.toLowerCase()
  const needle = query.toLowerCase()
  const parts: Array<{ text: string; hit: boolean }> = []
  let cursor = 0
  while (cursor < text.length) {
    const at = haystack.indexOf(needle, cursor)
    if (at < 0) {
      parts.push({ text: text.slice(cursor), hit: false })
      break
    }
    if (at > cursor) parts.push({ text: text.slice(cursor, at), hit: false })
    parts.push({ text: text.slice(at, at + needle.length), hit: true })
    cursor = at + needle.length
  }
  return parts
}

// ---------- 拖拽：树节点移动（move）+ 组件面板拖入插入（insert，落点即插入位置） ----------
const dragPayload = ref<{ kind: 'move' | 'insert'; value: string } | null>(null)
const dropHint = ref<{ kind: 'move' | 'insert'; parentId: string; beforeNodeId: string | null } | null>(null)

function onNodeDragStart(event: DragEvent, nodeId: string): void {
  dragPayload.value = { kind: 'move', value: nodeId }
  if (event.dataTransfer) {
    event.dataTransfer.effectAllowed = 'move'
    event.dataTransfer.setData('text/plain', nodeId)
  }
}
function onComponentDragStart(event: DragEvent, componentType: string): void {
  dragPayload.value = { kind: 'insert', value: componentType }
  if (event.dataTransfer) {
    event.dataTransfer.effectAllowed = 'copy'
    event.dataTransfer.setData('text/plain', componentType)
  }
  // iframe 画布读不到本文档的 dataTransfer（拖拽负载不跨文档），落点要靠画布回传，
  // 所以先把"正在拖哪个组件"预备给它；拖拽结束一律解除。
  const resolution = resolveComponent(componentType)
  previewPublisher.publishArmInsert(
    resolution.status === 'ok' ? componentType : null,
    resolution.status === 'ok' ? resolution.manifest.componentVersion : null,
  )
}
function onDragEnd(): void {
  dragPayload.value = null
  dropHint.value = null
  previewPublisher.publishArmInsert(null, null)
}
function siblingAfterId(row: TreeRow): string | null {
  const index = treeRows.value.findIndex((r) => r.id === row.id)
  const next = treeRows.value[index + 1]
  return next && next.parentId === row.parentId ? next.id : null
}
function onRowDragOver(event: DragEvent, row: TreeRow): void {
  if (!dragPayload.value) return
  event.preventDefault()
  event.stopPropagation()
  if (event.dataTransfer) event.dataTransfer.dropEffect = dragPayload.value.kind === 'move' ? 'move' : 'copy'
  const rect = (event.currentTarget as HTMLElement).getBoundingClientRect()
  const after = event.clientY > rect.top + rect.height / 2
  const next = after && row.isContainer
    // 下半部落在容器行 = 追加进该容器末尾
    ? { kind: dragPayload.value.kind, parentId: row.id, beforeNodeId: null as string | null }
    : after
      ? { kind: dragPayload.value.kind, parentId: row.parentId, beforeNodeId: siblingAfterId(row) }
      : { kind: dragPayload.value.kind, parentId: row.parentId, beforeNodeId: row.id }
  // 同落点内反复 dragover 不重写 dropHint，避免占位框闪烁与整表无意义重渲染
  const prev = dropHint.value
  if (!prev || prev.parentId !== next.parentId || prev.beforeNodeId !== next.beforeNodeId) {
    dropHint.value = next
  }
}
function onRegionDragOver(event: DragEvent, regionId: string): void {
  if (!dragPayload.value) return
  event.preventDefault()
  if (event.dataTransfer) event.dataTransfer.dropEffect = dragPayload.value.kind === 'move' ? 'move' : 'copy'
  const prev = dropHint.value
  if (!prev || prev.parentId !== regionId || prev.beforeNodeId !== null) {
    dropHint.value = { kind: dragPayload.value.kind, parentId: regionId, beforeNodeId: null }
  }
}
function onDropInto(event: DragEvent, fallbackParentId: string): void {
  event.preventDefault()
  // 只接受编辑器内部 dragstart 设置的负载；外部拖入的文本不做语义猜测
  const payload = dragPayload.value
  const hint = dropHint.value
  // dragover 已解析目标（容器下半部 / 行前插入）；无 hint 时退回调用方给定的父级
  const parentId = hint?.parentId ?? fallbackParentId
  const beforeNodeId = hint?.parentId === parentId ? hint.beforeNodeId : null
  if (!payload) return
  if (payload.kind === 'insert') {
    const result = editor.addNode(payload.value, null, beforeNodeId, parentId)
    // 目标已消失/组件未登记时核心会给 code：必须提示，否则拖上去像"点空"了
    if (!result.ok) ElMessage.warning(coreMsg(result))
  } else if (!moveNodeTo(payload.value, parentId, beforeNodeId)) {
    // 与回退画布/iframe 画布同一条失败出口（如移入自身子树）：
    // 树内 HTML5 拖放此前静默 no-op，用户只看到节点没动、不知道是被守卫拦了
    ElMessage.warning(pe('messages.nodeMoved'))
  }
  dragPayload.value = null
  dropHint.value = null
}

function insert(componentType: string): void {
  // 选中的是容器 → 面板点击默认插入该容器内
  const result = selectedNode.value && Array.isArray(selectedNode.value.nodes)
    ? editor.addNode(componentType, null, null, String(selectedNode.value.id))
    : editor.addNode(componentType)
  if (!result.ok) ElMessage.warning(coreMsg(result))
  else recordRecentUse(componentType)
}
function move(nodeId: string, delta: -1 | 1): void {
  editor.moveNode(nodeId, delta)
}
function duplicate(nodeId: string): void {
  editor.duplicateNode(nodeId)
}
/** 删除节点前收集子树事件绑定的动作 id：删除后这些动作可能变成无人引用的孤儿。 */
function collectSubtreeActionIds(nodeId: string): string[] {
  const located = editor.locateNode(nodeId)
  if (!located) return []
  const ids = new Set<string>()
  forEachNodeDeepInView([located.node as unknown as Record<string, unknown>], (node) => {
    for (const event of (node.events ?? []) as Array<{ actionId?: string }>) {
      if (event.actionId) ids.add(String(event.actionId))
    }
  })
  return [...ids]
}

/** 动作是否仍被页面内任意节点事件或 login-gate 的 continueActionId 引用。 */
function isActionReferenced(actionId: string): boolean {
  const doc = page.value
  if (!doc) return false
  for (const action of doc.actions ?? []) {
    if (action.actionType === 'login-gate'
      && String((action.config as Record<string, unknown> | undefined)?.continueActionId ?? '') === actionId) {
      return true
    }
  }
  let hit = false
  for (const region of doc.regions) {
    forEachNodeDeepInView([region as unknown as Record<string, unknown>], (node) => {
      for (const event of (node.events ?? []) as Array<{ actionId?: string }>) {
        if (String(event.actionId ?? '') === actionId) hit = true
      }
    })
  }
  return hit
}

function warnOrphanedActions(boundActionIds: string[]): void {
  const orphaned = boundActionIds.filter((id) => !isActionReferenced(id))
  if (orphaned.length > 0) {
    ElMessage.warning(pe('messages.actionsOrphaned', { count: orphaned.length }))
  }
}

function remove(nodeId: string): void {
  const boundActionIds = collectSubtreeActionIds(nodeId)
  editor.removeNode(nodeId)
  // 动作本体按设计保留（供其他事件续用），但删除绑定的节点后必须让运营知道有孤儿动作，否则只会烂在动作面板
  warnOrphanedActions(boundActionIds)
}

/** 多选删除：先收集整批选区的动作绑定，再交给核心批量删除。 */
function removeMultiple(): void {
  const boundActionIds = selectedNodeIds.value.flatMap((id) => collectSubtreeActionIds(id))
  removeSelected()
  warnOrphanedActions(boundActionIds)
}

/** 工具栏复制：多选走批量 duplicateSelected，单选走 duplicateNode（与 Ctrl+D 同径）。 */
function onToolbarDuplicate(): void {
  if (selectedNodeIds.value.length > 1) duplicateSelected()
  else if (selectedNodeId.value) editor.duplicateNode(selectedNodeId.value)
}
/** 工具栏删除：多选走批量 removeSelected，单选走 removeNode（与 Delete 同径）。 */
function onToolbarRemove(): void {
  if (selectedNodeIds.value.length > 1) removeMultiple()
  else if (selectedNodeId.value) remove(selectedNodeId.value)
}

const selectedManifest = computed(() => {
  const node = selectedNode.value
  if (!node) return null
  const resolution = resolveComponent(String(node.componentType), node.componentVersion)
  return resolution.status === 'ok' ? resolution.manifest : null
})

/**
 * 属性面板字段描述：运营注记（propsSchema.description）走 i18n 本地化，
 * 键口径 `propFieldDescs.<组件>.<字段>` / `propItemDescs.<组件>.<字段>.<子键>`
 * （registry-descs.spec.ts 从注册表侧钉住键与 zh-CN 基准值）。
 * 键未命中回退注册表原文；zh-CN 逐字等于原文 ⇒ 中文搜索与既有断言零漂移。
 */
const propFields = computed(() => {
  const manifest = selectedManifest.value
  if (!manifest) return []
  const resolveDesc: PropFieldDescResolver = (fieldKey, itemKey, fallback) =>
    fallback === undefined
      ? undefined
      : registryLabel(
        itemKey
          ? `propItemDescs.${manifest.componentType}.${fieldKey}.${itemKey}`
          : `propFieldDescs.${manifest.componentType}.${fieldKey}`,
        fallback,
      )
  return propFieldDescriptors(manifest, resolveDesc)
})

/**
 * 选中节点落在循环容器子树内时，找到最近循环容器的数据绑定来源，
 * 把该来源的标量字段作为 `$item.<field>` 可选项，免去运营手写点号路径。
 */
/** 样式面板的可访问性提示：小字号 / 文字色与“自身或最近祖先的 HEX 底色”对比不足。 */
const selectedInheritedBackground = computed<unknown>(() => {
  if (!selectedNodeId.value) return undefined
  const ancestors = ancestorChain(selectedNodeId.value).slice(0, -1).reverse()
  for (const node of ancestors) {
    const style = node.style as Record<string, unknown> | null | undefined
    const bg = style?.backgroundColor
    if (typeof bg === 'string' && bg !== '') return bg
  }
  return undefined
})
const selectedA11yWarnings = computed(() => a11yWarningsForStyle(
  (selectedNode.value?.style ?? null) as Record<string, unknown> | null,
  selectedInheritedBackground.value,
))

const selectedItemFields = computed(() => {  if (!selectedNodeId.value) return []
  const chain = ancestorChain(selectedNodeId.value)
  const repeat = [...chain.slice(0, -1)].reverse().find((node) => node.componentType === 'repeat-container')
  if (!repeat) return []
  const binding = (page.value?.dataBindings ?? []).find((item) => String(item.targetNodeId) === String(repeat.id))
  if (!binding) return []
  const source = LOWCODE_DATA_SOURCES.find((item) => item.sourceId === binding.sourceId)
  return (source?.fields ?? []).filter((field) => field.type === 'string' || field.type === 'number' || field.type === 'boolean')
})


// 属性搜索：按 key 与运营注记 desc 匹配，减少长表单的滚动查找
const propsSearch = ref('')
const filteredPropFields = computed(() => {
  const needle = String(propsSearch.value ?? '').trim().toLowerCase()
  if (!needle) return propFields.value
  return propFields.value.filter((field) =>
    field.key.toLowerCase().includes(needle)
    || String(field.desc ?? '').toLowerCase().includes(needle))
})
watch(selectedNodeId, () => {
  propsSearch.value = ''
})

// ---------- 条件显隐（visibleWhen）编辑：草稿态 + 白名单守卫的应用/清除 ----------
interface VisibleWhenDraft { fieldPath: string; operator: string; value: string }
const visibleWhenDraft = ref<VisibleWhenDraft>({ fieldPath: '', operator: 'eq', value: '' })
const visibleWhenError = ref('')
const visibleWhenEditing = ref(false)

const selectedNodeVisibleWhen = computed(() => {
  const node = selectedNode.value
  if (!node) return null
  const condition = node.visibleWhen
  return condition && typeof condition === 'object'
    ? {
      fieldPath: String((condition as { fieldPath: unknown }).fieldPath ?? ''),
      operator: String((condition as { operator: unknown }).operator ?? 'eq'),
      value: (condition as { value?: unknown }).value !== undefined
        ? String((condition as { value: unknown }).value)
        : '',
    }
    : null
})

/**
 * 当前节点是否交易关键组件（报名/购买/登录/订单状态）。
 * 与契约 TRANSACTION_CRITICAL_COMPONENT_TYPES / 服务端 LowcodeSchemaPrecheck 逐字同步：
 * 这些入口禁止条件隐藏，面板不提供"添加显示条件"，避免给出注定发布失败的操作。
 */
const TRANSACTION_CRITICAL_TYPES: readonly string[] = [
  'signup-entry', 'product-purchase-entry', 'login-gate', 'native-order-status',
]
const selectedNodeTransactionCritical = computed(() => {
  const node = selectedNode.value
  return !!node && TRANSACTION_CRITICAL_TYPES.includes(String((node as { componentType?: unknown }).componentType ?? ''))
})

watch([selectedNodeId, selectedNodeVisibleWhen], () => {
  // 选中节点变化或文档条件落定：退出编辑态、清草稿与错误
  visibleWhenEditing.value = false
  visibleWhenError.value = ''
  const existing = selectedNodeVisibleWhen.value
  visibleWhenDraft.value = existing ?? { fieldPath: '', operator: 'eq', value: '' }
})

function startVisibleWhenEdit(): void {
  visibleWhenDraft.value = selectedNodeVisibleWhen.value ?? { fieldPath: '', operator: 'eq', value: '' }
  visibleWhenError.value = ''
  visibleWhenEditing.value = true
}

function applyVisibleWhen(): void {
  const node = selectedNode.value
  if (!node) return
  const rawValue = visibleWhenDraft.value.value.trim()
  const hasValue = visibleWhenDraft.value.operator === 'eq' || visibleWhenDraft.value.operator === 'ne'
  const result = editor.updateNodeVisibleWhen(String(node.id), {
    fieldPath: visibleWhenDraft.value.fieldPath.trim(),
    operator: visibleWhenDraft.value.operator,
    ...(hasValue ? { value: rawValue } : {}),
  })
  if (!result.ok) {
    visibleWhenError.value = coreMsg(result)
    return
  }
  visibleWhenError.value = ''
}

function clearVisibleWhen(): void {
  const node = selectedNode.value
  if (!node) return
  const result = editor.updateNodeVisibleWhen(String(node.id), null)
  if (!result.ok) {
    visibleWhenError.value = coreMsg(result)
    return
  }
  visibleWhenDraft.value = { fieldPath: '', operator: 'eq', value: '' }
  visibleWhenError.value = ''
}

/**
 * 样式控件清单：注册表白名单 ∩ style-spec，按表的顺序输出。
 * 原先这里抄了一份 11 键硬清单（8 数字 + 3 颜色），而注册表全量样式 17 枚 ⇒
 * padding/margin/fontWeight/textAlign/boxShadow/overflow 六枚没有控件，
 * 且 width/height/left/top 用文本框、数字键也不带值域，填越界了要到发布才发现。
 */
const styleFields = computed(() => {
  const manifest = selectedManifest.value
  return manifest ? styleFieldDescriptors(manifest) : []
})

/** 协议内、本组件不开放的键：面板以禁用行显示，见 panel.lockedStyleDescriptors。 */
const lockedStyleFields = computed(() => {
  const manifest = selectedManifest.value
  return manifest ? lockedStyleDescriptors(manifest) : []
})

/** 组件自带内层卡片/气泡：背景与边框只会落在被盖住的外框上，面板给一句提示。 */
const styleSurfaceHint = computed(() => hasInnerSurface(selectedNode.value?.componentType))

// ---------- 多选批量样式：键候选 = 各选中组件 styleSchema 白名单的并集，按支持数排序 ----------
/**
 * 为什么按"支持数"降序：能被全部选中项接受的键排最前（一次写入即 100% 生效），
 * 只被个别组件支持的键靠后；完全不支持的键不进候选——核心层本来就会整组拒绝，
 * 列出来只会诱导无效操作（与单选面板"协议内不开放的键显示为禁用行"是两种场景：
 * 那边只有一个组件、候选是该组件的子集；这边候选是并集，禁用行没有意义）。
 */
const batchStyleKeyOptions = computed(() => {
  const support = new Map<string, number>()
  let total = 0
  for (const id of selectedNodeIds.value) {
    const located = editor.locateNode(id)
    if (!located) continue
    const resolution = resolveComponent(String(located.node.componentType), located.node.componentVersion)
    if (resolution.status !== 'ok') continue
    total += 1
    for (const key of Object.keys(resolution.manifest.styleSchema.properties ?? {})) {
      support.set(key, (support.get(key) ?? 0) + 1)
    }
  }
  if (total === 0) return []
  return LOWCODE_STYLE_FIELDS
    .map((spec, index) => ({ ...spec, index, support: support.get(spec.key) ?? 0, total }))
    .filter((option) => option.support > 0)
    .sort((a, b) => b.support - a.support || a.index - b.index)
})

const batchStyleKey = ref('color')
const batchStyleSpec = computed(() => styleFieldSpec(batchStyleKey.value))
// 值按 kind 分格保存：切换样式项再切回不丢已填内容（各控件形状互不兼容，共用一个变量会互相踩）
const batchColorValue = ref('')
const batchNumberValue = ref<number | undefined>(undefined)
const batchEnumValue = ref('')
const batchLengthValue = ref<{ value?: number, unit?: string } | undefined>(undefined)
const batchTextValue = ref('')

function batchStyleValueOf(): unknown {
  const spec = batchStyleSpec.value
  if (!spec) return undefined
  switch (spec.kind) {
    case 'color': return batchColorValue.value || undefined
    case 'number': return batchNumberValue.value ?? undefined
    case 'enum': return batchEnumValue.value || undefined
    case 'length': return batchLengthValue.value
    default: return batchTextValue.value.trim() || undefined
  }
}

/**
 * 选区变化后原键可能不再被任何选中项支持（候选随之收缩）：
 * 回落到首个仍可用的键，而不是把下拉停在空值上——否则用户点了应用才吃一个拒绝提示。
 * 候选为空（选中项全都解析不到 manifest）时不动，让核心层给出真实失败原因。
 */
watch(batchStyleKeyOptions, (options) => {
  if (options.length === 0) return
  if (!options.some((option) => option.key === batchStyleKey.value)) {
    batchStyleKey.value = options[0]!.key
  }
})

/**
 * 批量套用：核心层一次提交整体撤销；这里只做"值没填"的前置提示与结果播报。
 * 部分组件不支持该键时核心层会跳过并如实计数——播报带上写入/跳过数，不粉饰成全部成功。
 */
function applyBatchStyle(): void {
  const value = batchStyleValueOf()
  if (value === undefined) {
    ElMessage.warning(pe('batchStyle.valueRequired'))
    return
  }
  const result = editor.applyStyleToSelection(batchStyleKey.value, value)
  if (!result.ok) {
    ElMessage.warning(coreMsg(result))
    return
  }
  ElMessage.success(pe('messages.batchStyleApplied', {
    key: batchStyleKey.value,
    applied: result.applied,
    skipped: result.skipped,
  }))
}

function colorSwatchOf(colorKey: string): string {
  return styleSwatch(colorKey)
}

/** 数字类样式（fontSize/borderRadius/borderWidth/opacity）：非数字一律按未设置显示。 */
function numberStyleOf(key: string): number | undefined {
  const value = styleOf(key)
  return typeof value === 'number' && Number.isFinite(value) ? value : undefined
}

function setNumberStyle(key: string, value: number | null | undefined): void {
  setStyle(key, value ?? undefined)
}

/**
 * padding/margin 的合法形状是 {value, unit}——所以面板给两段。
 * 半截（只填了值没选单位）也照原样写进文档：发布校验会点名 STYLE_INVALID，
 * 比悄悄补一个用户没选过的单位诚实。
 */
function lengthOf(key: string): { value?: number, unit?: string } {
  const value = styleOf(key)
  return typeof value === 'object' && value !== null ? value as { value?: number, unit?: string } : {}
}

function setLengthPart(key: string, patch: { value?: number, unit?: string }): void {
  setStyle(key, { ...lengthOf(key), ...patch })
}

/**
 * SizeInput（number/radius 模式）回包：只认数字；对象/空值归一为未设置。
 * 协议里 fontSize/borderRadius 是单一数字，配置器的四角可视化同绑这一个值。
 */
function onNumberInputValue(key: string, value: number | { value?: number, unit?: string } | undefined): void {
  setNumberStyle(key, typeof value === 'number' ? value : undefined)
}

/**
 * SizeInput（spacing 模式）回包：padding/margin 合法形状是 {value, unit}。
 * 配置器四边同绑一个 value，单位三档原样透传；数字回包补成 {value}。
 * 单向键（marginTop 等）回包落到各自键上，形状相同。
 */
function onLengthInputValue(key: string, value: number | { value?: number, unit?: string } | undefined): void {
  if (typeof value === 'object' && value !== null) setLengthPart(key, value)
  else if (typeof value === 'number') setLengthPart(key, { value })
}

/** 单向间距键 → 单格输入定位（marginTop='t'=距前一行间隔，marginBottom='b'=后面空行）。 */
const PER_SIDE_LENGTH_SIDES: Record<string, 't' | 'r' | 'b' | 'l'> = {
  marginTop: 't', marginRight: 'r', marginBottom: 'b', marginLeft: 'l',
  paddingTop: 't', paddingRight: 'r', paddingBottom: 'b', paddingLeft: 'l',
}
function sideOfKey(key: string): 't' | 'r' | 'b' | 'l' | undefined {
  return PER_SIDE_LENGTH_SIDES[key]
}

/** 四角独立圆角键 → 单角输入定位；borderRadius 简写键不在此表（走四角联动）。 */
const CORNER_RADII: Record<string, 'tl' | 'tr' | 'br' | 'bl'> = {
  borderTopLeftRadius: 'tl', borderTopRightRadius: 'tr',
  borderBottomLeftRadius: 'bl', borderBottomRightRadius: 'br',
}
function isRadiusControlKey(key: string): boolean {
  return key === 'borderRadius' || key in CORNER_RADII
}
function cornerOfKey(key: string): 'tl' | 'tr' | 'br' | 'bl' | undefined {
  return CORNER_RADII[key]
}

/** enum 类（fontWeight/textAlign/overflow）：候选值来自表，与校验器同一出处。 */
function enumValuesOf(key: string): readonly string[] {
  const field = styleFields.value.find((candidate) => candidate.key === key)
  return field?.enumValues ?? []
}

function propOf(key: string): unknown {
  const props = selectedNode.value?.props as Record<string, unknown> | undefined
  return props?.[key]
}
/**
 * 该属性是否值得配语言键：只给"人看的文本"，技术字段（颜色/链接/素材/动作 key）
 * 配语言键只会制造噪音；枚举文案由模板选项自身维护。
 */
function supportsI18nKey(field: { key: string; type: string; enumValues?: readonly unknown[] }): boolean {
  if (field.type !== 'string' || field.enumValues) return false
  return !/(Color|Url|Key|Id|Route|Target|Asset|Token)$/i.test(field.key)
}
function styleOf(key: string): unknown {
  const style = selectedNode.value?.style as Record<string, unknown> | undefined
  return style?.[key]
}
function setProp(key: string, value: unknown): void {
  if (selectedNodeId.value) editor.updateNodeProps(selectedNodeId.value, key, value)
}

/**
 * 属性文本输入的“输入中原文”。
 *
 * 不能只写 `:model-value` + `@change`：Element Plus 的 el-input 在 emit
 * `update:modelValue` 后，若没有监听方，会在 nextTick 把 native input 回写成
 * 旧 modelValue，用户每敲一个字就被清掉。也不能每个按键都 setProp：300 节点页面
 * 每次键入都 clone 整份文档并跑校验，输入会变卡。这里在编辑期保留原文，
 * 失焦/change 时才提交成一次可撤销的文档修改。
 */
const propTextDrafts = ref<Record<string, string>>({})

function propTextOf(key: string): string {
  const draft = propTextDrafts.value[key]
  return draft !== undefined ? draft : String(propOf(key) ?? '')
}

function onPropTextInput(key: string, value: string): void {
  propTextDrafts.value = { ...propTextDrafts.value, [key]: value }
}

function onPropTextChange(key: string, value: string): void {
  const next = { ...propTextDrafts.value }
  delete next[key]
  propTextDrafts.value = next
  setProp(key, value)
}
function setStyle(key: string, value: unknown): void {
  // ColorPicker 清空输入会 emit ''：映射为 undefined 让 JSON 落盘时删键——
  // 空串过不了契约 COLOR_RE（发布才炸），undefined 经 JSON.stringify 丢弃，键真正消失。
  if (selectedNodeId.value) editor.updateNodeStyle(selectedNodeId.value, key, value === '' ? undefined : value)
}

// ---------- 数组/对象属性：JSON 文本编辑（坏 JSON 拒绝写入并就地提示；类型错误交给校验面板） ----------
// 编辑中的原文保存在 jsonDrafts：解析失败时文本框保留用户输入，不被重渲染按 props 重置。
const jsonFieldErrors = ref<Record<string, string>>({})
const jsonDrafts = ref<Record<string, string>>({})

function jsonTextOf(key: string): string {
  const draft = jsonDrafts.value[key]
  if (draft !== undefined) return draft
  const value = propOf(key)
  if (value === undefined) return ''
  try {
    return JSON.stringify(value, null, 2)
  } catch {
    return String(value)
  }
}

function setJsonProp(key: string, raw: string): void {
  jsonDrafts.value = { ...jsonDrafts.value, [key]: raw }
  let parsed: unknown
  try {
    parsed = JSON.parse(raw)
  } catch (error) {
    jsonFieldErrors.value = {
      ...jsonFieldErrors.value,
      [key]: pe('messages.jsonInvalid', { reason: error instanceof Error ? error.message : pe('messages.parseFailed') }),
    }
    return
  }
  const nextErrors = { ...jsonFieldErrors.value }
  delete nextErrors[key]
  jsonFieldErrors.value = nextErrors
  const nextDrafts = { ...jsonDrafts.value }
  delete nextDrafts[key]
  jsonDrafts.value = nextDrafts
  setProp(key, parsed)
}

/**
 * JSON textarea 输入中的原文只进 drafts，不在每次按键时解析。
 *
 * Element Plus 的 `el-input` 在 `update:modelValue` 发出后、没有监听方时会在 nextTick
 * 用 `modelValue` 回写 native input（见其 `handleInput`）：只写 `:model-value` + `@change`
 * 会让用户每敲一个字就被重置成旧值。故输入阶段必须让 `jsonTextOf()` 的 modelValue 跟着
 * 原文走，失焦/change 时再做 JSON.parse 与写入。
 */
function onJsonTextInput(key: string, raw: string): void {
  jsonDrafts.value = { ...jsonDrafts.value, [key]: raw }
}

// 属性面板容器：切换选中节点时回到顶部，避免停留在上一个组件的校验/动作区看不见新属性
const propsPanelRef = ref<HTMLElement | null>(null)

watch(selectedNodeId, () => {
  jsonFieldErrors.value = {}
  jsonDrafts.value = {}
  propTextDrafts.value = {}
  assetPreviews.value = {}
  assetPicker.value = null
  // 选中新组件后属性面板从顶部开始展示（面包屑 + 基础属性），而不是停留在上一次滚动位置
  if (propsPanelRef.value) propsPanelRef.value.scrollTop = 0
})

// ---------- 数组字段的结构化编辑（itemSchema 为扁平标量对象时替代 JSON 手写） ----------
function arrayItemsOf(key: string): Array<Record<string, unknown>> {
  const value = propOf(key)
  return Array.isArray(value) ? value as Array<Record<string, unknown>> : []
}

/**
 * 结构化编辑的行数据源：数组字段 = 逐项；对象字段（如 image.asset）= 单行。
 * 让"选图"这类最高频操作走素材库选择 + 预览，而不是手写 JSON。
 */
function structuredRowsOf(field: PropFieldDescriptor): Array<Record<string, unknown>> {
  if (field.type === 'array') return arrayItemsOf(field.key)
  const value = propOf(field.key)
  if (value && typeof value === 'object' && !Array.isArray(value)) return [value as Record<string, unknown>]
  return []
}

function itemValueOf(item: unknown, propKey: string): unknown {
  if (typeof item !== 'object' || item === null) return undefined
  return (item as Record<string, unknown>)[propKey]
}

function addArrayItem(field: PropFieldDescriptor): void {
  const item: Record<string, unknown> = {}
  for (const itemProp of field.itemProperties ?? []) {
    if (!itemProp.required) continue
    if (itemProp.type === 'number') item[itemProp.key] = itemProp.minimum ?? 0
    else if (itemProp.type === 'boolean') item[itemProp.key] = false
    else if (itemProp.enumValues?.length) item[itemProp.key] = itemProp.enumValues[0]
    else item[itemProp.key] = ''
  }
  setProp(field.key, [...arrayItemsOf(field.key), item])
}

function removeArrayItem(key: string, index: number): void {
  setProp(key, arrayItemsOf(key).filter((_, i) => i !== index))
}

function moveArrayItem(key: string, index: number, delta: -1 | 1): void {
  const items = [...arrayItemsOf(key)]
  const target = index + delta
  if (target < 0 || target >= items.length) return
  const [item] = items.splice(index, 1)
  items.splice(target, 0, item)
  setProp(key, items)
}

/**
 * 结构化字段写入：对象字段（image.asset）按单行原地更新，数组字段按 index 更新。
 * 两种形态共用同一套写路径，走 updateNodeProps → 同一条撤销/校验链。
 */
function setArrayItemValue(key: string, index: number, propKey: string, value: unknown): void {
  const current = propOf(key)
  if (current && typeof current === 'object' && !Array.isArray(current)) {
    setProp(key, { ...(current as Record<string, unknown>), [propKey]: value })
    return
  }
  const items = arrayItemsOf(key)
  if (index < 0 || index >= items.length) return
  setProp(key, items.map((item, i) => (i === index ? { ...(item as Record<string, unknown>), [propKey]: value } : item)))
}

// ---------- 素材 ID 预览：换取签名下载地址做存在性验证与缩略图（素材库浏览需后端列表 API，另行立项） ----------
interface AssetPreviewState {
  status: 'loading' | 'ok' | 'error'
  url?: string
  error?: string
  /** 审核模式下签发时刻的媒体审核态（audit-url 响应带回，供徽标展示）。 */
  moderationState?: string
}
const assetPreviews = ref<Record<string, AssetPreviewState>>({})
/** 审核模式（产品 2026-10-08 拍板）：开启后预览走 audit-url——待审/已拒/隔离媒体可看，签发写审计。 */
const auditPreviewMode = ref(false)

function assetPreviewKey(itemIndex: number, propKey: string): string {
  return `${itemIndex}:${propKey}`
}

function assetPreviewOf(itemIndex: number, propKey: string): AssetPreviewState | undefined {
  return assetPreviews.value[assetPreviewKey(itemIndex, propKey)]
}

function isAssetKey(key: string): boolean {
  return key === 'assetId' || key === 'mediaId'
}

async function onPreviewAsset(fieldKey: string, itemIndex: number, propKey: string): Promise<void> {
  // 数组字段取第 itemIndex 项；对象字段（image.asset）取对象本身
  const raw = propOf(fieldKey)
  const row = Array.isArray(raw) ? raw[itemIndex] : (raw && typeof raw === 'object' ? raw : undefined)
  const id = String(itemValueOf(row, propKey) ?? '').trim()
  const cacheKey = assetPreviewKey(itemIndex, propKey)
  if (!id) {
    assetPreviews.value = { ...assetPreviews.value, [cacheKey]: { status: 'error', error: pe('messages.assetPreviewNoId') } }
    return
  }
  assetPreviews.value = { ...assetPreviews.value, [cacheKey]: { status: 'loading' } }
  try {
    // 普通预览走管理端签名端点（APPROVED 且本租户即可签，属主授权对学生媒体 403）；
    // 审核模式走 audit-url——待审/已拒/隔离可看，服务端每次签发写 media.audit-preview 审计
    if (auditPreviewMode.value) {
      const audited = await getAdminMediaAuditUrl(id)
      const auditedUrl = typeof audited.url === 'string' ? audited.url : ''
      if (!auditedUrl) throw new Error(pe('messages.assetNoDownloadUrl'))
      const state = typeof audited.moderationState === 'string' ? audited.moderationState : ''
      assetPreviews.value = { ...assetPreviews.value, [cacheKey]: { status: 'ok', url: auditedUrl, moderationState: state } }
      return
    }
    const result = await getAdminMediaDownloadUrl(id)
    const url = typeof result.url === 'string' ? result.url : ''
    if (!url) throw new Error(pe('messages.assetNoDownloadUrl'))
    assetPreviews.value = { ...assetPreviews.value, [cacheKey]: { status: 'ok', url } }
  } catch (error) {
    const record = error as { httpStatus?: unknown; status?: unknown }
    const httpStatus = typeof record.httpStatus === 'number'
      ? record.httpStatus
      : typeof record.status === 'number' ? record.status : undefined
    const reason = httpStatus === 404
      ? pe('messages.assetNotFound404')
      : httpStatus === 409 ? pe('messages.assetPendingReview') : pe('messages.assetPreviewFailed')
    assetPreviews.value = { ...assetPreviews.value, [cacheKey]: { status: 'error', error: reason } }
  }
}

// ---------- 素材库选择器：管理端素材库（本租户 APPROVED）列表，点选回填 assetId ----------
interface AssetPickerState {
  fieldKey: string
  itemIndex: number
  propKey: string
  items: Array<{ id: string; mimeType: string; sizeBytes: number; createdAt: string }>
  nextCursor: string | null
  hasMore: boolean
  loading: boolean
  error: string
  uploading: boolean
  uploadMessage: string
}
const assetPicker = ref<AssetPickerState | null>(null)
const assetFileInput = ref<HTMLInputElement | null>(null)

function pickerOpenFor(fieldKey: string, itemIndex: number, propKey: string): boolean {
  const picker = assetPicker.value
  return !!picker && picker.fieldKey === fieldKey && picker.itemIndex === itemIndex && picker.propKey === propKey
}

async function onToggleAssetPicker(fieldKey: string, itemIndex: number, propKey: string): Promise<void> {
  if (pickerOpenFor(fieldKey, itemIndex, propKey)) {
    assetPicker.value = null
    return
  }
  assetPicker.value = {
    fieldKey, itemIndex, propKey, items: [], nextCursor: null, hasMore: false,
    loading: true, error: '', uploading: false, uploadMessage: '',
  }
  await fetchAssetsPage('')
}

/**
 * 拉取素材分页：空 cursor = 从头拉取（**重置**列表），有 cursor = 追加。
 * 此前空 cursor 也走追加，导致上传完成后刷新把第一页再拼一遍（列表出现重复项）。
 */
async function fetchAssetsPage(cursor: string): Promise<void> {
  const picker = assetPicker.value
  if (!picker) return
  picker.loading = true
  picker.error = ''
  try {
    const page = await listAdminMedia(cursor ? { cursor, limit: 20 } : { limit: 20 })
    const items = (page.items ?? []).map((item) => ({
      id: String(item.id),
      mimeType: String(item.mimeType ?? ''),
      sizeBytes: Number(item.sizeBytes ?? 0),
      createdAt: String(item.createdAt ?? ''),
    }))
    picker.items = cursor ? [...picker.items, ...items] : items
    picker.nextCursor = page.nextCursor ?? null
    picker.hasMore = page.hasMore === true
  } catch {
    picker.error = pe('messages.assetLibraryLoadFailed')
  } finally {
    picker.loading = false
  }
}

function onLoadMoreAssets(): void {
  const picker = assetPicker.value
  // 重入守卫：`fetchAssetsPage` 是纯追加（`[...picker.items, ...items]`）且不带请求代次，
  // 请求在途时再点一次会带**同一个 cursor** 追加两遍同一页 ⇒ 列表出现重复项。
  // 按钮的 `:disabled="assetPicker?.loading"` 只在本次渲染提交后生效，连点/回车可穿过它。
  if (picker?.nextCursor && !picker.loading) void fetchAssetsPage(picker.nextCursor)
}

function onChooseAsset(item: { id: string }): void {
  const picker = assetPicker.value
  if (!picker) return
  setArrayItemValue(picker.fieldKey, picker.itemIndex, picker.propKey, item.id)
  // 旧预览已失效：清掉该槽位的缩略图/错误
  const cacheKey = assetPreviewKey(picker.itemIndex, picker.propKey)
  const next = { ...assetPreviews.value }
  delete next[cacheKey]
  assetPreviews.value = next
  assetPicker.value = null
}

// ---------- 素材上传：createMedia → MinIO 直传 PUT → complete；过审后进素材库 ----------
const UPLOAD_ACCEPT = 'image/png,image/jpeg,image/webp'

async function onUploadFileChange(event: Event): Promise<void> {
  const picker = assetPicker.value
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  if (!picker || !file) return
  picker.uploading = true
  picker.uploadMessage = ''
  try {
    // 兼容无 Blob.arrayBuffer 的旧环境（jsdom/旧 Safari）：FileReader 回退
    const buffer = await (file.arrayBuffer
      ? file.arrayBuffer.call(file)
      : new Promise<ArrayBuffer>((resolve, reject) => {
        const reader = new FileReader()
        reader.onload = () => resolve(reader.result as ArrayBuffer)
        reader.onerror = () => reject(new Error(pe('messages.fileReadFailed')))
        reader.readAsArrayBuffer(file)
      }))
    const digest = await crypto.subtle.digest('SHA-256', buffer)
    const sha256Hex = Array.from(new Uint8Array(digest)).map((b) => b.toString(16).padStart(2, '0')).join('')
    const media = await createMedia({
      fileName: file.name,
      mimeType: file.type || 'application/octet-stream',
      sizeBytes: file.size,
      checksumSha256: sha256Hex,
      purpose: 'CONTENT_IMAGE',
    })
    if (!media.uploadUrl) throw new Error(pe('messages.uploadNoUrl'))
    const put = await fetch(media.uploadUrl, { method: 'PUT', body: file })
    if (!put.ok) throw new Error(pe('messages.uploadPutFailed', { status: put.status }))
    const completed = await completeMediaUpload(media.id)
    picker.uploadMessage = completed.state === 'AVAILABLE' && completed.moderationVerdict === 'PASS'
      ? pe('messages.uploadSuccess')
      : pe('messages.uploadPendingReview', { state: completed.state })
    await fetchAssetsPage('')
  } catch (error) {
    picker.uploadMessage = error instanceof Error ? pe('messages.uploadFailedWithReason', { reason: error.message }) : pe('messages.uploadFailed')
  } finally {
    picker.uploading = false
    input.value = ''
  }
}

// ---------- 事件与动作编排（表单由 action-registry 派生；约束以校验器为准） ----------
interface ActionEditState {
  purpose: 'bind' | 'edit'
  bindEvent?: string
  actionId: string | null
  actionType: string
  config: Record<string, unknown>
  paramsText: string
  paramsError: string
  /** form-submit 字段映射行视图（独立于 config；保存时按行生成对象，空行不写入）。 */
  fieldMappingRows?: FieldMappingRow[]
}

const selectedNodeEvents = computed(() =>
  ((selectedNode.value?.events ?? []) as Array<{ event: string; actionId: string }>),
)
const selectedEventNames = computed(() =>
  (selectedManifest.value?.eventSchema ?? []).map((e) => e.event),
)
const addableEventNames = computed(() =>
  selectedEventNames.value.filter((name) => !selectedNodeEvents.value.some((binding) => binding.event === name)),
)

const pendingEvent = ref('')
const pendingMode = ref<'new' | 'existing'>('new')
const pendingExistingActionId = ref('')
const actionEdit = ref<ActionEditState | null>(null)
type PublicAgreementSummary = components['schemas']['PublicAgreementSummary']
const agreementOptions = ref<PublicAgreementSummary[]>([])
const agreementsLoading = ref(false)
const agreementsLoadingMore = ref(false)
const agreementsCursor = ref<string | undefined>()
const agreementsHasMore = ref(false)
const agreementsError = ref(false)
const isAgreementAction = computed(() => actionEdit.value?.actionType === 'navigate'
  && actionEdit.value.config.target === 'internal-page'
  && actionEdit.value.config.pageKey === 'agreement')
const selectedAgreementKey = computed(() => agreementParam('docKey'))
const selectedAgreementCategory = computed(() => agreementParam('category'))

function agreementParam(key: 'docKey' | 'category'): string {
  try {
    const params = JSON.parse(actionEdit.value?.paramsText ?? '{}') as Record<string, unknown>
    const value = params[key]
    return value && typeof value === 'object' && 'type' in value && value.type === 'literal'
      && 'value' in value && typeof value.value === 'string' ? value.value : ''
  } catch {
    return ''
  }
}

async function loadAgreementOptions(): Promise<void> {
  if (agreementsLoading.value) return
  agreementsLoading.value = true
  agreementsError.value = false
  try {
    const response = await listPublishedAgreements(undefined, { skipCache: true })
    agreementOptions.value = response.items
    agreementsCursor.value = response.nextCursor ?? undefined
    agreementsHasMore.value = response.hasMore
  } catch {
    agreementsError.value = true
  } finally {
    agreementsLoading.value = false
  }
}

async function loadMoreAgreementOptions(): Promise<void> {
  const cursor = agreementsCursor.value
  if (!cursor || !agreementsHasMore.value || agreementsLoadingMore.value) return
  agreementsLoadingMore.value = true
  agreementsError.value = false
  try {
    const response = await listPublishedAgreements(cursor, { skipCache: true })
    agreementOptions.value = [...agreementOptions.value, ...response.items]
    agreementsCursor.value = response.nextCursor ?? undefined
    agreementsHasMore.value = response.hasMore
  } catch {
    agreementsError.value = true
  } finally {
    agreementsLoadingMore.value = false
  }
}

function onSelectAgreement(docKey: string): void {
  onSelectAgreementParam('docKey', docKey)
}

function onSelectAgreementParam(key: 'docKey' | 'category', value: string): void {
  const edit = actionEdit.value
  if (!edit) return
  try {
    const params = JSON.parse(edit.paramsText || '{}') as unknown
    if (typeof params !== 'object' || params === null || Array.isArray(params)) throw new Error(pe('messages.paramsMustBeObject'))
    const next = { ...params } as Record<string, unknown>
    if (value) next[key] = { type: 'literal', value }
    else delete next[key]
    if (key === 'docKey' && value) delete next.category
    edit.paramsText = JSON.stringify(next, null, 2)
    edit.paramsError = ''
  } catch (error) {
    edit.paramsError = pe('messages.paramsInvalidJson', { reason: error instanceof Error ? error.message : pe('messages.parseFailed') })
  }
}

function actionDisplayName(actionId: string): string {
  const action = pageActions.value.find((a) => String(a.id) === actionId)
  if (!action) return pe('pageActions.undefinedAction', { id: actionId })
  const type = String(action.actionType)
  const resolution = resolveActionType(type)
  // 未登记动作类型：中文契约没有它的名字，回退类型 key（原行为）
  return resolution.status === 'ok' ? `${actionNameOf(type)}（${actionId}）` : `${type}（${actionId}）`
}

function actionManifestOf(actionType: string) {
  const resolution = resolveActionType(actionType)
  return resolution.status === 'ok' ? resolution.manifest : null
}

const actionManifest = computed(() => (actionEdit.value ? actionManifestOf(actionEdit.value.actionType) : null))

const actionEditVisibleFields = computed(() => {
  const manifest = actionManifest.value
  const edit = actionEdit.value
  if (!manifest || !edit) return []
  const target = String(edit.config.target ?? '')
  return manifest.fields
    .filter((field) => !field.showForTargets || field.showForTargets.includes(target))
    .map(({ description, ...field }) => ({
      ...field,
      // 字段说明走 i18n（键未命中回退注册表原文）；zh-CN 逐字等于原文 ⇒ 断言零漂移。
      // 注册表原文 description 在此解构剥离、只以 desc 透出映射结果——
      // 两类文本不同名，模板里读 desc 才是已本地化的那个（见 panel.ts 同名约定）。
      desc: description === undefined
        ? undefined
        : registryLabel(`actionFieldDescs.${manifest.actionType}.${field.key}`, description),
    }))
})

const actionRefOptions = computed(() => {
  const edit = actionEdit.value
  // login-gate 续链被校验器禁止：候选动作排除 login-gate 自身与当前编辑的动作
  return pageActions.value.filter((action) => {
    if (action.actionType === 'login-gate') return false
    if (edit?.actionId && String(action.id) === edit.actionId) return false
    return true
  })
})

const actionEditHeading = computed(() => {
  const edit = actionEdit.value
  if (!edit) return ''
  if (edit.purpose === 'bind') return pe('messages.actionBindHeading', { event: edit.bindEvent ?? '' })
  return edit.actionId ? pe('messages.actionEditHeading', { id: edit.actionId }) : pe('messages.actionNewHeading')
})

function onStartBindEvent(): void {
  if (!selectedNodeId.value || !pendingEvent.value) return
  if (pendingMode.value === 'existing') {
    const result = bindNodeEvent(selectedNodeId.value, pendingEvent.value, { id: pendingExistingActionId.value })
    if (!result.ok) {
      ElMessage.warning(coreMsg(result))
      return
    }
    ElMessage.success(coreMsg(result))
    pendingEvent.value = ''
    pendingExistingActionId.value = ''
    return
  }
  const manifest = actionManifestOf('navigate')
  actionEdit.value = {
    purpose: 'bind',
    bindEvent: pendingEvent.value,
    actionId: null,
    actionType: 'navigate',
    config: { ...(manifest?.defaultConfig ?? {}) },
    paramsText: '{}',
    paramsError: '',
  }
  initFieldMappingRows(actionEdit.value)
  if (isAgreementAction.value) void loadAgreementOptions()
}

function onUnbindEvent(event: string): void {
  if (selectedNodeId.value) unbindNodeEvent(selectedNodeId.value, event)
}

function onEditAction(actionId: string): void {
  const action = pageActions.value.find((a) => String(a.id) === actionId)
  if (!action) return
  const manifest = actionManifestOf(String(action.actionType))
  const config = { ...(action.config as Record<string, unknown>) }
  const params = manifest?.supportsParams ? config.params : undefined
  delete config.params
  actionEdit.value = {
    purpose: 'edit',
    actionId,
    actionType: String(action.actionType),
    config,
    paramsText: params ? JSON.stringify(params, null, 2) : '{}',
    paramsError: '',
  }
  initFieldMappingRows(actionEdit.value)
  if (isAgreementAction.value) void loadAgreementOptions()
}

function onCreateAction(): void {
  const manifest = actionManifestOf('navigate')
  actionEdit.value = {
    purpose: 'edit',
    actionId: null,
    actionType: 'navigate',
    config: { ...(manifest?.defaultConfig ?? {}) },
    paramsText: '{}',
    paramsError: '',
  }
  initFieldMappingRows(actionEdit.value)
}

function onActionTypeChange(actionType: string): void {
  const edit = actionEdit.value
  if (!edit) return
  const manifest = actionManifestOf(actionType)
  edit.actionType = actionType
  edit.config = { ...(manifest?.defaultConfig ?? {}) }
  edit.paramsText = '{}'
  edit.paramsError = ''
  initFieldMappingRows(edit)
}

function setActionField(key: string, value: unknown): void {
  const edit = actionEdit.value
  if (!edit) return
  edit.config[key] = value
  if (isAgreementAction.value) void loadAgreementOptions()
}

// ---------- form-submit 字段映射：结构化行编辑（替代手写 JSON，保存即对象） ----------
interface FieldMappingRow {
  paramKey: string
  fieldKey: string
}

/** 页面内已声明 fieldKey 的表单节点候选（form-input / address-picker，任意深度）——与运行时收集来源一致。 */
const formFieldKeyOptions = computed<string[]>(() => {
  const out = new Set<string>()
  for (const region of page.value?.regions ?? []) {
    forEachNodeDeepInView(region.nodes, (node) => {
      const type = String(node.componentType)
      if (type !== 'form-input' && type !== 'address-picker') return
      const key = String((node.props as Record<string, unknown> | null)?.fieldKey ?? '')
      if (key) out.add(key)
    })
  }
  return [...out]
})

function forEachNodeDeepInView(nodes: Array<Record<string, unknown>>, visit: (node: Record<string, unknown>) => void): void {
  for (const node of nodes) {
    visit(node)
    const children = node.nodes
    if (Array.isArray(children)) forEachNodeDeepInView(children as Array<Record<string, unknown>>, visit)
  }
}

/** 面板内 config.fieldMapping 始终以对象存储（契约要求）；行视图独立于 config，空行可停留编辑态。 */
function fieldMappingRowsFrom(config: Record<string, unknown>): FieldMappingRow[] {
  const raw = config.fieldMapping
  if (!raw || typeof raw !== 'object') return []
  return Object.entries(raw as Record<string, unknown>).map(([paramKey, fieldKey]) => ({
    paramKey,
    fieldKey: String(fieldKey ?? ''),
  }))
}

function initFieldMappingRows(edit: ActionEditState): void {
  edit.fieldMappingRows = fieldMappingRowsFrom(edit.config)
}

function onFieldMappingRowInput(rowIndex: number, patch: Partial<FieldMappingRow>): void {
  const edit = actionEdit.value
  if (!edit) return
  const rows = edit.fieldMappingRows ?? []
  const current = rows[rowIndex] ?? { paramKey: '', fieldKey: '' }
  rows[rowIndex] = { ...current, ...patch }
}

function addFieldMappingRow(): void {
  const edit = actionEdit.value
  if (!edit) return
  const rows = edit.fieldMappingRows ?? []
  rows.push({ paramKey: '', fieldKey: '' })
  edit.fieldMappingRows = [...rows]
}

function removeFieldMappingRow(index: number): void {
  const edit = actionEdit.value
  if (!edit) return
  const rows = edit.fieldMappingRows ?? []
  rows.splice(index, 1)
  edit.fieldMappingRows = [...rows]
}

/** 保存时由行视图生成对象：空行/空键不写入（契约 fieldMapping 必须对象且键值非空）。 */
function fieldMappingFromRows(rows: FieldMappingRow[]): Record<string, string> {
  const mapping: Record<string, string> = {}
  for (const row of rows) {
    const paramKey = row.paramKey.trim()
    const fieldKey = row.fieldKey.trim()
    if (!paramKey || !fieldKey) continue
    mapping[paramKey] = fieldKey
  }
  return mapping
}

/** 面板即时拒绝租户上下文字段（与契约 checkAction 同名单，早于发布暴露问题）。 */
function isForbiddenMappingParam(paramKey: string): boolean {
  return FORBIDDEN_PARAM_NAMES.includes(paramKey.trim())
}

function onActionParamsInput(raw: string): void {
  const edit = actionEdit.value
  if (!edit) return
  edit.paramsText = raw
  edit.paramsError = ''
}

function onSaveActionEdit(): void {
  const edit = actionEdit.value
  if (!edit) return
  const manifest = actionManifestOf(edit.actionType)
  if (!manifest) {
    ElMessage.warning(pe('messages.actionTypeUnregistered', { type: edit.actionType }))
    return
  }
  const config: Record<string, unknown> = { ...edit.config }
  // form-submit 字段映射：仅注册表声明 field-mapping 字段的动作才写回（保存时由行视图生成对象，
  // 空行/空键不写入；config 始终是对象，契约层可过）。其他动作不携带 fieldMapping 键。
  if (manifest.fields.some((field) => field.type === 'field-mapping') && edit.fieldMappingRows !== undefined) {
    config.fieldMapping = fieldMappingFromRows(edit.fieldMappingRows)
  }
  // navigate 条件字段按 target 裁剪：校验器禁止携带非当前 target 的键
  for (const field of manifest.fields) {
    if (field.showForTargets && !field.showForTargets.includes(String(config.target ?? ''))) {
      delete config[field.key]
    }
  }
  if (manifest.supportsParams) {
    const text = edit.paramsText.trim()
    if (text && text !== '{}') {
      try {
        const parsed = JSON.parse(text) as unknown
        if (typeof parsed !== 'object' || parsed === null || Array.isArray(parsed)) throw new Error(pe('messages.paramsMustBeObject'))
        config.params = parsed
      } catch (error) {
        edit.paramsError = pe('messages.paramsInvalidJson', { reason: error instanceof Error ? error.message : pe('messages.parseFailed') })
        return
      }
    }
  }

  if (edit.purpose === 'bind') {
    if (!selectedNodeId.value || !edit.bindEvent) return
    const result = bindNodeEvent(selectedNodeId.value, edit.bindEvent, { actionType: edit.actionType, config })
    if (!result.ok) {
      ElMessage.warning(coreMsg(result))
      return
    }
    ElMessage.success(coreMsg(result))
  } else {
    const result = upsertAction(edit.actionType, config, edit.actionId ?? undefined)
    if (!result.ok) {
      ElMessage.warning(coreMsg(result))
      return
    }
    ElMessage.success(coreMsg(result))
  }
  actionEdit.value = null
  pendingEvent.value = ''
  pendingExistingActionId.value = ''
}

function onDeleteAction(actionId: string): void {
  const result = removeAction(actionId)
  if (result.ok) ElMessage.success(coreMsg(result))
  else ElMessage.warning(coreMsg(result))
}

// ---------- 数据绑定面板（数据源与字段白名单由 data-source-registry 派生） ----------
interface BindingEditState {
  targetNodeId: string
  sourceId: string
  mappings: Array<{ from: string; to: string }>
}
const bindingEdit = ref<BindingEditState | null>(null)

interface EligibleBindingNode {
  id: string
  label: string
}

// 候选节点来自核心层（任意深度，见 dataBindableNodes 注释）；视图层只负责拼标签文案。
const bindingEligibleNodes = computed<EligibleBindingNode[]>(() =>
  dataBindableNodes.value.map((node) => ({
    id: node.id,
    label: `${node.id}（${componentNameOf(node.componentType)}）`,
  })),
)

function nodeLabel(nodeId: string): string {
  // 递归查找（含容器内嵌套节点）——绑定目标不限于区域顶层
  const located = locateNode(nodeId)
  return located ? `${String(located.node.id)}（${componentNameOf(String(located.node.componentType))}）` : nodeId
}

function sourceDisplayName(sourceId: string): string {
  return dataSourceNameOf(sourceId, findDataSource(sourceId)?.displayName ?? sourceId)
}

const bindingSourceRegistration = computed(() => (bindingEdit.value ? findDataSource(bindingEdit.value.sourceId) : null))

const bindingMappingTargets = computed(() => {
  const edit = bindingEdit.value
  if (!edit?.targetNodeId) return []
  // 递归定位：容器内嵌套节点也需要解析其组件的绑定面
  const located = locateNode(edit.targetNodeId)
  if (!located) return []
  const resolution = resolveComponent(String(located.node.componentType), located.node.componentVersion)
  return resolution.status === 'ok' ? [...(resolution.manifest.dataBindingSchema?.fieldMappingTargets ?? [])] : []
})

const bindingEditHeading = computed(() => {
  const edit = bindingEdit.value
  if (!edit) return ''
  const exists = pageDataBindings.value.some((b) => String(b.targetNodeId) === edit.targetNodeId)
  return exists ? pe('messages.bindingEditHeading', { node: nodeLabel(edit.targetNodeId) }) : pe('messages.bindingNewHeading')
})

function onCreateBinding(): void {
  const first = bindingEligibleNodes.value[0]
  if (!first) {
    ElMessage.warning(pe('messages.bindingNoEligibleNode'))
    return
  }
  bindingEdit.value = {
    targetNodeId: first.id,
    sourceId: LOWCODE_DATA_SOURCES[0]?.sourceId ?? '',
    mappings: [{ from: '', to: '' }],
  }
}

function onEditBinding(targetNodeId: string): void {
  const binding = pageDataBindings.value.find((b) => String(b.targetNodeId) === targetNodeId)
  if (!binding) return
  bindingEdit.value = {
    targetNodeId,
    sourceId: String(binding.sourceId),
    mappings: ((binding.fieldMapping ?? []) as Array<{ from: string; to: string }>).map((m) => ({ from: m.from, to: m.to })),
  }
}

function onBindingNodeChange(targetNodeId: string): void {
  if (bindingEdit.value) bindingEdit.value.targetNodeId = targetNodeId
}

function setBindingMappingValue(mi: number, key: 'from' | 'to', value: string): void {
  const edit = bindingEdit.value
  if (!edit) return
  edit.mappings[mi]![key] = value
}

function onBindingSourceChange(sourceId: string): void {
  if (bindingEdit.value) bindingEdit.value.sourceId = sourceId
}

function onRemoveBinding(targetNodeId: string): void {
  const result = removeDataBinding(targetNodeId)
  if (result.ok) ElMessage.success(coreMsg(result))
  else ElMessage.warning(coreMsg(result))
}

function onSaveBinding(): void {
  const edit = bindingEdit.value
  if (!edit) return
  const mappings = edit.mappings.filter((m) => m.from && m.to)
  const result = upsertDataBinding(edit.targetNodeId, edit.sourceId, mappings)
  if (!result.ok) {
    ElMessage.warning(coreMsg(result))
    return
  }
  ElMessage.success(coreMsg(result))
  bindingEdit.value = null
}

let previewTimer: ReturnType<typeof setTimeout> | undefined

function postPreviewState(): void {
  if (!page.value) return
  // 不在这里塞 pageBackground：预览根必须先按页面 themeRef 渲染，否则编辑器会用管理端
  // `--feige-surface` 把主题背景覆盖掉，暗色页面在画布里变成“管理端灰底”。
  previewPublisher.publish(page.value, previewTheme.value, {
    fontFamily: 'Inter, -apple-system, BlinkMacSystemFont, "Segoe UI", sans-serif',
  })
}

function schedulePreviewBroadcast(): void {
  // 300ms 去抖：属性连续编辑（取色器拖动、数字步进）期间不在每帧全量回推预览，
  // 停止操作后再统一刷新一次；选中高亮走独立的 publishSelection，不受此延迟影响。
  if (previewTimer) clearTimeout(previewTimer)
  previewTimer = setTimeout(postPreviewState, 300)
}

function openH5Preview(): void {
  if (typeof window === 'undefined') return
  const path = '/editor-preview-v3'
  const joiner = path.includes('?') ? '&' : '?'
  // noopener：切断新窗口的 window.opener 回到管理端页面。预览窗口承载的是小程序 H5 产物
  // （面向 C 端、可从学生输入影响渲染），而管理端令牌就在同一个 origin 的 Web Storage 里
  // （v2_access_token / v2_refresh_token）——同源且无隔离时，H5 侧任何脚本都能
  // `window.opener.localStorage` 读走它并换出完整管理员会话。
  // 代价：window.open 返回 null，previewWindow 无句柄，onEditorWindowMessage 走"放宽 source
  // 校验"分支——该降级路径本就存在（见其上方注释）。通信不受影响：BroadcastChannel 是主通道
  // （preview-sync.ts 的 options.channel?.postMessage），popup 的 postMessage 只是补充，
  // 且按 getWindow?.()?.postMessage(...) 可选链短路（返回 null 即静默跳过）。
  previewWindow.value = window.open(`${path}${joiner}sourceId=${encodeURIComponent(previewSourceId)}`, 'feige-lowcode-v3-preview', 'popup,width=430,height=860,resizable=yes,scrollbars=yes,noopener')
  postPreviewState()
  armPreviewTimer(postPreviewState, 250)
  armPreviewTimer(postPreviewState, 800)
}

async function persistDraft(options: { requireValid?: boolean } = {}): Promise<{ pageId: string; revision: number; version: number | null }> {
  if (!page.value || saving.value) throw new Error('page is not ready')
  if (!selectedPageRoute.value) {
    ElMessage.error(pe('messages.pageKeyNotRegisteredShort'))
    throw new Error('page route is not registered')
  }
  const reportNow = report.value
  // 草稿是工作中间态：允许带校验错误保存；发布/预览才要求 schema 完整。
  if (options.requireValid && reportNow.errors.length > 0) {
    ElMessage.error(pe('messages.validationBlocked', { n: reportNow.errors.length }))
    throw new Error('schema validation failed')
  }
  // 契约硬上限（MAX_SCHEMA_BYTES=524288）的客户端预检：超限直接拒存，
  // 不把注定被服务端拒绝的 payload 发出去再等 400。
  if (byteSize.value > LOWCODE_SCHEMA_LIMITS.MAX_SCHEMA_BYTES) {
    ElMessage.error(pe('messages.draftTooLarge', { n: byteSize.value }))
    throw new Error('draft exceeds schema byte limit')
  }
  saving.value = true
  try {
    const schema = editor.toJson()
    const draft = serverPageId.value
      ? await appendPageDraft(serverPageId.value, {
        schema,
        expectedVersion: serverVersion.value ?? 0,
      })
      : await createPageDraft({
        slug: page.value.pageKey,
        name: page.value.pageMeta.title,
        schema,
      })
    serverPageId.value = draft.pageId
    // `version`(模板头乐观锁) 与 `revision`(草稿修订号) 是**两条独立的计数线**（契约 PageDraft 说明）。
    // 此前写成 `draft.version ?? draft.revision`：一旦 version 缺位就把 revision 当乐观锁令牌发出去，
    // 服务端按模板头版本 CAS 必然失败 ⇒ 谎报"已被他人修改"。缺位就是缺位，不下发语义不同的值。
    serverVersion.value = draft.version ?? null
    serverRevision.value = draft.revision
    markSaved()
    void refreshDraftOptions()
    void refreshServerRevisions()
    recordSavedPoint(draft.pageId, {
      revision: draft.revision,
      version: draft.version ?? null,
      savedAt: new Date().toISOString(),
      schema,
    })
    return { pageId: draft.pageId, revision: draft.revision, version: draft.version ?? null }
  } catch (error) {
    const errorRecord = error && typeof error === 'object' ? error as { httpStatus?: unknown; status?: unknown } : {}
    const status = typeof errorRecord.httpStatus === 'number'
      ? errorRecord.httpStatus
      : typeof errorRecord.status === 'number' ? errorRecord.status : undefined
    if (status === 409) {
      if (!serverPageId.value) {
        // 首次保存（createPageDraft）409 = 页面标识/slug 已被占用：此刻 serverPageId 仍为 null，
        // "重读草稿"入口不可达（loadExistingDraft 需要 pageId），旧的"重读"确认是死循环且文案误导。
        // 如实告知冲突原因与出路：打开已有草稿，或换一个页面标识。
        ElMessage.error(pe('messages.slugConflict'))
      } else {
        ElMessage.error(pe('messages.draftConflict409'))
        // 提供一键重读：载入服务端最新 head 草稿（丢弃本地修改）；取消则留在当前状态手工处理
        try {
          await ElMessageBox.confirm(pe('messages.draftConflictConfirm'), pe('messages.draftConflictConfirmTitle'), {
            type: 'warning',
            confirmButtonText: pe('messages.draftConflictConfirmOk'),
            cancelButtonText: pe('messages.draftConflictConfirmCancel'),
          })
          if (serverPageId.value) {
            // 先导出本地文档并落 conflict 备份，再载入服务端草稿：重读后脏态被重置，
            // 自动保存会在 1s 内被清掉，不留这一步等于把本地修改直接删掉。
            backupLocalBeforeReload(serverPageId.value)
            await loadExistingDraft(serverPageId.value)
          }
        } catch {
          // 保留本地修改，由用户自行合并或另存
        }
      }
    } else if (!(error instanceof Error && (error.message === 'schema validation failed' || error.message === 'page route is not registered' || error.message === 'draft exceeds schema byte limit'))) ElMessage.error(pe('messages.draftSaveFailed'))
    throw error
  } finally {
    saving.value = false
  }
}

async function saveDraft(): Promise<void> {
  if (!page.value || saving.value) return
  try {
    const draft = await persistDraft()
    ElMessage.success(pe('messages.draftSaved', { revision: draft.revision }))
  } catch {
    // persistDraft 已展示错误；保留本地修改供用户修复或重试。
  }
}

async function saveAndPublish(): Promise<void> {
  if (!page.value || saving.value) return
  const draft = await persistDraft({ requireValid: true }).catch(() => null)
  if (draft === null) {
    // persistDraft 已展示具体错误（校验/409/保存失败）；保留本地修改供修复或重试。
    return
  }
  // 契约把 PageReleaseRequest.expectedVersion 列为必填（模板头乐观锁），而此刻草稿已 append 成功。
  // 回执没带 version 时**不能**拿 revision 顶替（另一条计数线，服务端 CAS 必失败 ⇒ 谎报并发冲突）；
  // 也不能谎报"保存失败"骗管理员重存——草稿线是 append-only，重存会白白多出一条修订。
  // 如实告知：草稿已保存，但这次不发布。
  if (draft.version === null) {
    ElMessage.warning(pe('messages.draftSaved', { revision: draft.revision }))
    return
  }
  // 发布是面向线上的动作：受理前弹确认，取消则停在"已保存未发布"状态（草稿不丢）。
  // 可访问性提示不阻断发布，但必须在确认框里出现一次，避免运营完全无感。
  const a11yCount = a11yWarningsInPage(page.value).length
  const confirmText = pe('messages.publishConfirm', { revision: draft.revision })
    + (a11yCount > 0 ? `\n\n${pe('messages.publishA11yWarning', { n: a11yCount })}` : '')
  try {
    await ElMessageBox.confirm(confirmText, pe('toolbar.savePublish'), {
      type: 'warning',
      confirmButtonText: pe('common.save'),
      cancelButtonText: pe('common.cancel'),
    })
  } catch {
    return
  }
  try {
    const receipt = await releasePage({
      pageId: draft.pageId,
      action: 'PUBLISH',
      targetVersion: draft.revision,
      expectedVersion: draft.version,
    })
    ElMessage.success(pe('messages.publishAccepted', { revision: receipt.revision, state: releaseReceiptStateText(receipt.state) }))
  } catch (error) {
    // 草稿已保存，发布调用失败必须让运营看见；不能吞掉后让人以为点漏了。
    ElMessage.error(pe('messages.publishFailed', {
      reason: error instanceof Error && error.message ? error.message : 'unknown',
    }))
  }
}
async function loadExistingDraft(pageId: string): Promise<void> {
  loadingExisting.value = true
  try {
    const draft = await getPageDraft(pageId)
    if (!draft.schema) throw new Error(pe('messages.draftSchemaMissing'))
    const loaded = editor.loadFromJson(draft.schema)
    if (!loaded.ok) throw new Error(loaded.message)
    serverPageId.value = draft.pageId
    serverVersion.value = draft.version ?? null
    serverRevision.value = draft.revision
    syncMetaDrafts()
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : pe('messages.draftLoadFailed'))
  } finally {
    loadingExisting.value = false
    refreshSavedPoints()
    void refreshServerRevisions()
  }
}

watch([page, previewTheme], schedulePreviewBroadcast, { deep: true, immediate: true })

// 应用内导航携带 pageId 时（如从页面发布列表跳转）响应式载入；组件被复用而不重挂载也生效
watch(() => route.query.pageId, async (value) => {
  const pageId = typeof value === 'string' ? value.trim() : ''
  if (!pageId || pageId === serverPageId.value) return
  if (!(await confirmDiscardChanges())) return
  void loadExistingDraft(pageId)
})

// 未保存离开守卫：刷新/关闭走 beforeunload；应用内路由离开走 onBeforeRouteLeave
vueRouter.onBeforeRouteLeave(async () => confirmDiscardChanges())

// ---------- 本地自动保存：编辑去抖写入 localStorage，意外关闭后可恢复；保存成功即清除 ----------
// 键前缀在"JSON 导出/冲突备份"一节声明（备份逻辑先于本段引用）。
// ---------- 本地保存点：每次保存草稿留快照，可载回编辑器（append-only 模型下再存即新修订） ----------
const SAVED_POINTS_KEY = 'feige-lowcode-v3-saved-points'
const SAVED_POINTS_LIMIT = 10
/**
 * 保存点按"每页 10 条"裁剪，但**页面数本身没有上限**——长期使用的浏览器会为每个
 * 编辑过的页面留一份全量 schema（单页可达数十 KB），5MB localStorage 配额会被慢慢吃满，
 * 届时写入静默失败、保存点功能整体失效。这里再压一道"最近编辑的页面数"上限：
 * 按各页最新保存时间排序，超出上限的旧页面整份淘汰（保存点是本机便利功能，不是归档）。
 */
const SAVED_POINTS_PAGE_LIMIT = 20
interface SavedPoint {
  revision: number
  /** 保存时的模板头乐观锁版本；草稿回执未下发时为 null（**不**用 revision 顶替）。 */
  version: number | null
  savedAt: string
  schema: string
}
const savedPoints = ref<SavedPoint[]>([])

function loadSavedPoints(pageId: string): SavedPoint[] {
  try {
    const raw = window.localStorage.getItem(SAVED_POINTS_KEY)
    if (!raw) return []
    const all = JSON.parse(raw) as Record<string, SavedPoint[]>
    return Array.isArray(all[pageId]) ? all[pageId] : []
  } catch {
    return []
  }
}

function persistSavedPoints(pageId: string, points: SavedPoint[]): void {
  try {
    const raw = window.localStorage.getItem(SAVED_POINTS_KEY)
    const all = raw ? (JSON.parse(raw) as Record<string, SavedPoint[]>) : {}
    all[pageId] = points
    window.localStorage.setItem(SAVED_POINTS_KEY, JSON.stringify(pruneSavedPointPages(all)))
  } catch {
    // 存储不可用时静默：保存点尽力而为
  }
}

/** 页面数超限时按"该页最后一条保存点的时间"淘汰最旧的页面，避免配额被历史页面吃满。 */
function pruneSavedPointPages(all: Record<string, SavedPoint[]>): Record<string, SavedPoint[]> {
  const entries = Object.entries(all)
  if (entries.length <= SAVED_POINTS_PAGE_LIMIT) return all
  const lastSavedAt = (points: SavedPoint[]): number => {
    const last = points[points.length - 1]
    const time = last ? new Date(last.savedAt).getTime() : 0
    return Number.isNaN(time) ? 0 : time
  }
  const keep = entries
    .sort((a, b) => lastSavedAt(b[1]) - lastSavedAt(a[1]))
    .slice(0, SAVED_POINTS_PAGE_LIMIT)
  return Object.fromEntries(keep)
}

function recordSavedPoint(pageId: string, point: SavedPoint): void {
  const points = [...loadSavedPoints(pageId), point].slice(-SAVED_POINTS_LIMIT)
  persistSavedPoints(pageId, points)
  savedPoints.value = points
}

function refreshSavedPoints(): void {
  savedPoints.value = serverPageId.value ? loadSavedPoints(serverPageId.value) : []
}

// ---------- 服务端修订线：append-only 修订的元数据与按修订载回（服务端事实，跨设备可用） ----------
const serverRevisions = ref<Array<{ revision: number; createdAt: string; createdBy: string }>>([])
const serverRevisionsError = ref(false)

async function refreshServerRevisions(): Promise<void> {
  if (!serverPageId.value) {
    serverRevisions.value = []
    serverRevisionsError.value = false
    return
  }
  try {
    const items = await listPageRevisions(serverPageId.value)
    serverRevisions.value = (items ?? []).map((item) => ({
      revision: Number(item.revision),
      createdAt: String(item.createdAt ?? ''),
      createdBy: String(item.createdBy ?? ''),
    }))
    serverRevisionsError.value = false
  } catch {
    serverRevisions.value = []
    serverRevisionsError.value = true
  }
}

async function onLoadServerRevision(revision: number): Promise<void> {
  if (!serverPageId.value) return
  if (dirty.value && !(await confirmDiscardChanges())) return
  try {
    const draft = await getPageRevision(serverPageId.value, revision)
    if (!draft.schema) throw new Error(pe('messages.revisionSchemaMissing'))
    const loaded = editor.loadFromJson(draft.schema)
    if (!loaded.ok) throw new Error(loaded.message)
    // version 是当前模板头乐观锁：载回历史修订后再保存可干净地追加为新修订
    serverVersion.value = draft.version ?? null
    serverRevision.value = revision
    dirty.value = true
    syncMetaDrafts()
    ElMessage.success(pe('messages.revisionLoadSuccess', { revision }))
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : pe('messages.revisionLoadFailed'))
  }
}

// ---------- 修订差异预览：把 diff.ts 从孤儿模块接入 UI ----------
// 与"载入"拆开：先看清 r{n} 相对当前文档动了哪些节点，再决定要不要载回。
// 差异是只读计算，不写文档、不改脏态。
const revisionDiffRevision = ref<number | null>(null)
const revisionDiffLoading = ref(false)
const revisionDiff = ref<PageDiffSummary | null>(null)
// 竞态守卫：getPageRevision 在途时用户可切换目标修订或收起面板，陈旧响应不得回写
let revisionDiffSeq = 0

/** 切换某个修订的差异预览；再次点击同一条 = 收起。 */
async function onPreviewRevisionDiff(revision: number): Promise<void> {
  if (!serverPageId.value) return
  if (revisionDiffRevision.value === revision) {
    revisionDiffSeq += 1
    revisionDiffRevision.value = null
    revisionDiff.value = null
    revisionDiffLoading.value = false
    return
  }
  const seq = ++revisionDiffSeq
  revisionDiffRevision.value = revision
  revisionDiff.value = null
  revisionDiffLoading.value = true
  try {
    const draft = await getPageRevision(serverPageId.value, revision)
    if (seq !== revisionDiffSeq) return
    if (!draft.schema) throw new Error(pe('messages.revisionSchemaMissing'))
    let historySchema: unknown = null
    try {
      historySchema = JSON.parse(draft.schema)
    } catch {
      throw new Error(pe('messages.revisionSchemaMissing'))
    }
    let currentSchema: unknown = null
    try {
      currentSchema = JSON.parse(editor.toJson())
    } catch {
      // 空文档：toJson 会抛；与历史比较时空文档当作空 schema
      currentSchema = { regions: [] }
    }
    // before = 历史修订，after = 当前文档（diff.ts 命名口径）
    revisionDiff.value = diffPageSchemas(historySchema, currentSchema)
  } catch (error) {
    if (seq !== revisionDiffSeq) return
    revisionDiff.value = null
    ElMessage.error(error instanceof Error ? error.message : pe('revisions.diffFailed'))
  } finally {
    if (seq === revisionDiffSeq) revisionDiffLoading.value = false
  }
}

async function onLoadSavedPoint(point: SavedPoint): Promise<void> {
  if (!page.value) return
  if (dirty.value && !(await confirmDiscardChanges())) return
  const loaded = editor.loadFromJson(point.schema)
  if (!loaded.ok) {
    ElMessage.error(loaded.message)
    return
  }
  // 快照携带保存时的乐观锁版本：服务端 head 已前移时，再保存会 409 提示重读
  serverVersion.value = point.version
  serverRevision.value = point.revision
  dirty.value = true
  syncMetaDrafts()
  ElMessage.success(pe('messages.restoreSuccess', { revision: point.revision }))
}

interface AutosavePayload {
  schema: string
  serverPageId: string | null
  serverVersion: number | null
  serverRevision: number | null
  savedAt: string
  /** 备份所属页面的 pageKey：恢复前用于识别"这份备份是不是当前这一页的" */
  pageKey: string
}
const pendingRestore = ref<AutosavePayload | null>(null)
let autosaveTimer: ReturnType<typeof setTimeout> | undefined
/**
 * 最近一次写入的槽位。首次保存会把槽位从 pageKey 变成 pageId；只清"当前槽"会留下
 * 上一槽的孤儿备份（保存成功后仍能被恢复出来重存一遍）。清除时必须同时覆盖两槽。
 */
let lastAutosaveSlot: string | null = null

/** 备份槽位：已落库的页按 pageId，未落库的新建页统一进 new 槽。 */
function autosaveSlot(): string {
  return serverPageId.value ?? page.value?.pageKey ?? 'new'
}

function autosaveKeyFor(slot: string): string {
  return `${AUTOSAVE_STORAGE_KEY}${AUTOSAVE_SLOT_SEPARATOR}${slot}`
}

function parseAutosave(raw: string | null): AutosavePayload | null {
  if (!raw) return null
  try {
    const parsed = JSON.parse(raw) as Partial<AutosavePayload>
    if (typeof parsed.schema !== 'string' || parsed.schema.length === 0) return null
    return {
      schema: parsed.schema,
      serverPageId: typeof parsed.serverPageId === 'string' ? parsed.serverPageId : null,
      serverVersion: typeof parsed.serverVersion === 'number' ? parsed.serverVersion : null,
      serverRevision: typeof parsed.serverRevision === 'number' ? parsed.serverRevision : null,
      savedAt: typeof parsed.savedAt === 'string' ? parsed.savedAt : '',
      pageKey: typeof parsed.pageKey === 'string' ? parsed.pageKey : '',
    }
  } catch {
    return null
  }
}

/**
 * 读某个槽位的备份。槽位键优先，旧单键只作兼容兜底：多标签同时编辑不同页时，
 * 各写各的槽，旧单键不再被新代码写入，避免"后保存的标签覆盖前一页的备份"（审查 P2-6）。
 * new 槽允许恢复任何备份（包括带 serverPageId 的旧格式）——横幅本身已写明"上一次自动保存"，
 * 恢复后 serverPageId 指回原页，语义仍是"继续那一页"，不是串档。
 */
function readAutosave(slot: string): AutosavePayload | null {
  for (const key of [autosaveKeyFor(slot), AUTOSAVE_STORAGE_KEY]) {
    const payload = parseAutosave(window.localStorage.getItem(key))
    if (!payload) continue
    if (slot === 'new') return payload
    // 非 new 槽：备份必须属于当前页，pageKey 缺失的旧格式按 serverPageId 判断
    const currentPageKey = page.value?.pageKey ?? ''
    const matches = payload.pageKey ? payload.pageKey === currentPageKey : payload.serverPageId === serverPageId.value
    if (!matches) continue
    return payload
  }
  return null
}

function clearAutosave(): void {
  try {
    const slots = [autosaveSlot(), lastAutosaveSlot].filter((slot): slot is string => typeof slot === 'string' && slot.length > 0)
    for (const slot of slots) window.localStorage.removeItem(autosaveKeyFor(slot))
    lastAutosaveSlot = null
    // 旧单键是历史格式：新槽写入后必须清掉，否则它会被当成"上一页的备份"再次交付
    window.localStorage.removeItem(AUTOSAVE_STORAGE_KEY)
  } catch {
    // 存储不可用时静默：自动保存尽力而为
  }
}

function writeAutosave(): void {
  if (!page.value || !dirty.value) {
    clearAutosave()
    return
  }
  const slot = autosaveSlot()
  try {
    window.localStorage.setItem(autosaveKeyFor(slot), JSON.stringify({
      schema: editor.toJson(),
      pageKey: page.value.pageKey ?? '',
      serverPageId: serverPageId.value,
      serverVersion: serverVersion.value,
      serverRevision: serverRevision.value,
      savedAt: new Date().toISOString(),
    }))
    if (slot !== 'new') window.localStorage.removeItem(AUTOSAVE_STORAGE_KEY)
    lastAutosaveSlot = slot
  } catch {
    // 配额满等写失败静默：不阻塞编辑
  }
}

function scheduleAutosave(): void {
  if (autosaveTimer) clearTimeout(autosaveTimer)
  autosaveTimer = setTimeout(writeAutosave, 1000)
}

watch([page, dirty], scheduleAutosave, { deep: true })

function restoreAutosave(): void {
  const autosave = pendingRestore.value
  if (!autosave) return
  const loaded = editor.loadFromJson(autosave.schema)
  if (!loaded.ok) {
    ElMessage.error(loaded.message)
    discardAutosave()
    return
  }
  serverPageId.value = autosave.serverPageId
  serverVersion.value = autosave.serverVersion
  serverRevision.value = autosave.serverRevision
  // 恢复的是未保存的工作，置脏提示尽快落库
  dirty.value = true
  syncMetaDrafts()
  refreshSavedPoints()
  void refreshServerRevisions()
  pendingRestore.value = null
  clearAutosave()
}

function discardAutosave(): void {
  pendingRestore.value = null
  clearAutosave()
}

onMounted(() => {
  window.addEventListener('keydown', onKeyDown)
  document.addEventListener('pointerdown', onPanelOutsidePointerDown)
  window.addEventListener('beforeunload', onBeforeUnload)
  previewChannel?.addEventListener('message', onChannelMessage)
  window.addEventListener('message', onEditorWindowMessage)
  void refreshDraftOptions()
  const pageId = typeof route.query.pageId === 'string' ? route.query.pageId.trim() : ''
  if (pageId) {
    void loadExistingDraft(pageId)
  } else {
    // 发布中心"从模板新建"深链：?templateKey=xxx 直接实例化模板进入编辑态
    // （与模板选择器同路径：草稿保存、命名、发布都在编辑器内完成，见 onPickTemplate）。
    const templateKey = typeof route.query.templateKey === 'string' ? route.query.templateKey.trim() : ''
    if (templateKey && LOWCODE_TEMPLATES.some((tpl) => tpl.templateKey === templateKey)) {
      onPickTemplate(templateKey)
    } else {
      const autosave = readAutosave('new')
      if (autosave) pendingRestore.value = autosave
    }
  }
})

onBeforeUnmount(() => {
  window.removeEventListener('keydown', onKeyDown)
  document.removeEventListener('pointerdown', onPanelOutsidePointerDown)
  window.removeEventListener('beforeunload', onBeforeUnload)
  previewChannel?.removeEventListener('message', onChannelMessage)
  window.removeEventListener('message', onEditorWindowMessage)
  if (previewTimer) clearTimeout(previewTimer)
  // 卸载时去抖未到期：有未保存修改立即落盘，避免应用内切换丢自动保存
  if (autosaveTimer) {
    clearTimeout(autosaveTimer)
    autosaveTimer = undefined
    writeAutosave()
  }
  previewWindow.value = null
  previewChannel?.close()
  if (canvasProbeTimer) clearTimeout(canvasProbeTimer)
  pendingPreviewTimers.forEach((timer) => clearTimeout(timer))
  pendingPreviewTimers.clear()
})
</script>

<style>
.pe3 { display: flex; flex-direction: column; gap: 16px; padding: 16px; }
/* 编辑器面板跟随全局主题（含暗色）；只有画布里的手机预览保持浅色，见 .pe3__canvas-frame */
.pe3 {
  color: var(--feige-text-primary);
  --el-text-color-primary: var(--feige-text-primary);
  --el-text-color-regular: var(--feige-text-regular);
  --el-text-color-secondary: var(--feige-text-secondary);
  --el-text-color-placeholder: var(--feige-text-placeholder);
  --el-bg-color: var(--feige-surface);
  --el-bg-color-overlay: var(--feige-surface);
  --el-fill-color-blank: var(--feige-surface);
  --el-input-text-color: var(--feige-text-primary);
  --el-input-bg-color: var(--feige-surface);
  --el-select-input-color: var(--feige-text-secondary);
  --el-button-text-color: var(--feige-text-secondary);
  --el-button-disabled-text-color: var(--feige-text-secondary);
  --el-button-bg-color: var(--feige-surface);
  --el-border-color: var(--feige-border-color-strong);
  --el-border-color-light: var(--feige-border-color);
}
.pe3__hint { color: var(--feige-text-secondary); font-size: 12px; margin: 4px 0; }
.pe3__sr-only {
  position: absolute;
  width: 1px;
  height: 1px;
  margin: -1px;
  padding: 0;
  overflow: hidden;
  clip: rect(0 0 0 0);
  white-space: nowrap;
  border: 0;
}
.pe3__a11y-warn {
  margin: 0 0 8px;
  padding: 6px 10px;
  border-left: 3px solid var(--feige-warning, #e6a23c);
  background: var(--feige-warning-surface, #fdf6ec);
  color: var(--feige-warning-text, #8a5a00);
  font-size: 12px;
  line-height: 1.5;
}
.pe3__a11y-warn p { margin: 0; }
.pe3__breadcrumb-sep { color: var(--feige-text-secondary); margin: 0 4px; }
.pe3__breadcrumb-item { cursor: pointer; color: var(--feige-primary-text); }
.pe3__breadcrumb-item:hover { text-decoration: underline; }
.pe3__breadcrumb-item.is-current { color: var(--feige-text-secondary); cursor: default; font-weight: 600; }
.pe3__picker-head { display: flex; align-items: center; gap: 14px; margin-bottom: 16px; }
.pe3__picker-badge { width: 48px; height: 48px; border-radius: 14px; background: linear-gradient(135deg, var(--feige-primary-text) 0%, var(--feige-primary-lighter) 100%); color: var(--feige-text-inverse); display: flex; align-items: center; justify-content: center; box-shadow: none; flex-shrink: 0; }
.pe3__picker-head-text h2 { margin: 0 0 4px; font-size: 20px; font-weight: 700; letter-spacing: -0.3px; }
.pe3__picker-head-text .pe3__hint { margin: 0; }
.pe3__templates { display: grid; grid-template-columns: repeat(auto-fill, minmax(280px, 1fr)); gap: 14px; }
.pe3__template-card { position: relative; display: flex; flex-direction: column; gap: 8px; padding: 20px; border: 1px solid var(--feige-border-color); border-radius: 16px; background: var(--feige-surface); color: var(--feige-text-primary); cursor: pointer; text-align: left; transition: transform 0.18s ease, box-shadow 0.18s ease, border-color 0.18s ease; }
.pe3__template-card:hover { transform: translateY(-2px); border-color: var(--feige-primary-text); box-shadow: none; }
.pe3__template-icon { width: 42px; height: 42px; border: 1px solid var(--feige-border-color); border-radius: 12px; background: var(--feige-surface); color: var(--feige-primary-text); display: flex; align-items: center; justify-content: center; margin-bottom: 2px; }
.pe3__template-card strong { font-size: 15px; font-weight: 700; }
.pe3__template-desc { font-size: 12px; line-height: 1.6; color: var(--feige-text-secondary); }
.pe3__template-meta { display: flex; align-items: center; justify-content: space-between; gap: 8px; margin-top: 4px; }
.pe3__template-meta code { font-size: 11px; color: var(--feige-text-secondary); }
.pe3__template-meta > span { font-size: 11px; color: var(--feige-text-secondary); white-space: nowrap; }
.pe3__template-cta { margin-top: 6px; padding-top: 10px; border-top: 1px dashed var(--feige-border-color); font-size: 12px; font-weight: 600; color: var(--feige-primary-text); }
.pe3__workspace { display: flex; flex-direction: column; gap: 12px; }
.pe3__toolbar { display: flex; align-items: center; gap: 12px; flex-wrap: wrap; padding: 12px; border: 1px solid var(--feige-border-color); border-radius: 8px; background: var(--feige-surface); position: sticky; top: 0; z-index: 30; box-shadow: none; }
/* 撤销/重做成组：左侧分隔线 + 间距，从工具条里一眼可辨 */
.pe3__tool-group { display: inline-flex; gap: 6px; align-items: center; padding-left: 10px; margin-left: 2px; border-left: 1px solid var(--feige-border-color); }
.pe3__toolbar label { display: inline-flex; align-items: center; gap: 4px; font-size: 13px; }
.pe3__input.el-input, .pe3__input.el-select { width: 140px; flex: none; }
.pe3__route { min-width: 140px; padding: 4px 8px; color: var(--feige-text-secondary); background: var(--feige-surface-2); border: 1px solid var(--feige-border-color-strong); border-radius: 4px; }
.pe3__spacer { flex: 1; }
.pe3__meta { font-size: 12px; color: var(--feige-text-secondary); }
.pe3__dirty { color: var(--feige-warning-text); margin-left: 6px; font-style: normal; }
.pe3__preview-theme { display: inline-flex; align-items: center; gap: 4px; font-size: 12px; color: var(--feige-text-secondary); }
.pe3__preview-theme .el-select { width: 96px; }
.pe3__columns { display: grid; grid-template-columns: 300px minmax(360px, 1fr) 360px; gap: 12px; align-items: start; }
/* 窄屏（1280 及以下）右侧属性栏会被固定三列挤成一条缝：左栏收窄、属性栏整行落到画布下方，
   组件面板仍可用，画布也不再横向溢出。 */
@media (max-width: 1280px) {
  .pe3__columns { grid-template-columns: 240px minmax(0, 1fr); }
  .pe3__props { grid-column: 1 / -1; max-height: none; }
  .pe3__page-settings { grid-column: 1 / -1; }
}
/* 左栏 = 组件面板 + 页面树 纵向排布（运营动线：先选件、再调结构） */
.pe3__left { display: flex; flex-direction: column; gap: 12px; min-width: 0; }
.pe3__left .pe3__tree { max-height: 52vh; overflow: auto; }
/* 属性/校验/动作/绑定右侧栏：固定可视高度独立滚动，切换组件时从顶部（面包屑+基础属性）开始 */
.pe3__props { max-height: 80vh; overflow: auto; }
.pe3__tree, .pe3__panel, .pe3__canvas, .pe3__props, .pe3__page-settings { border: 1px solid var(--feige-border-color); border-radius: 8px; padding: 12px; background: var(--feige-surface); }
/* 页面设置：标题/主题/投放端/路由，纵向紧凑排布 */
.pe3__page-settings { display: flex; flex-direction: column; gap: 8px; }
.pe3__page-settings h3 { margin: 0; font-size: 14px; }
.pe3__target-group { display: flex; gap: 14px; flex-wrap: wrap; }
.pe3__theme-swatch { display: flex; gap: 4px; margin-top: 6px; }
.pe3__theme-dot { width: 18px; height: 18px; border-radius: 4px; border: 1px solid var(--feige-border-color); }
/* 「跟随皮肤」没有色板可摊，用一行说明替代：否则运营会以为"没配色 = 没选上"。 */
.pe3__theme-inherit { margin-top: 6px; font-size: 12px; line-height: 1.5; color: var(--feige-text-secondary); }
.pe3__inline { display: flex; align-items: center; gap: 8px; }
.pe3__link-btn { border: none; background: none; padding: 0; color: var(--feige-primary-text); font-size: 12px; cursor: pointer; }
.pe3__link-btn:hover { text-decoration: underline; }
.pe3__canvas { display: flex; flex-direction: column; gap: 6px; align-items: center; }
/* 画布自身可聚焦：键盘用户 Tab 进来后按 Tab/Shift+Tab 在节点间移动，焦点环必须可见。 */
.pe3__canvas:focus-visible { outline: 3px solid var(--feige-primary); outline-offset: 3px; }
.pe3__canvas-head { display: flex; align-items: center; justify-content: space-between; gap: 8px; width: 100%; }
.pe3__canvas-head h3 { margin: 0; }
/* 手机画布：375pt 逻辑宽度的机身壳；缩放由外层 stage 承担布局尺寸、内层 scaler 只做
   transform: scale——两者分离，避免 width 与 transform 同时乘 zoom 的双重缩放 bug。 */
.pe3__canvas-stage {
  position: relative;
  width: calc(395px * var(--pe3-zoom, 1));
  height: calc((min(72vh, 812px) + 20px) * var(--pe3-zoom, 1));
  overflow: hidden;
}
.pe3__canvas-scaler { position: absolute; top: 0; left: 0; transform-origin: top left; transform: scale(var(--pe3-zoom, 1)); }
/* 两种画布外壳几何保持一致（395×h+20 外框 / 375×h 内容区），缩放时布局尺寸才不会漂移 */
.pe3__canvas-frame { width: 395px; height: calc(min(72vh, 812px) + 20px); border: 10px solid var(--feige-border-color); border-radius: 36px; background: var(--feige-surface); box-shadow: none; box-sizing: border-box; }
/* 画布模式徽标 + 回退横幅：预览服务未连接的显式降级提示（保存/发布不受影响） */
.pe3__canvas-badge { padding: 1px 8px; border: 1px solid var(--feige-warning-text); border-radius: 3px; color: var(--feige-warning-text); font-size: 11px; font-weight: 600; white-space: nowrap; }
.pe3__fb-banner { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; width: 100%; padding: 8px 10px; border: 1px solid var(--feige-warning); border-radius: 6px; background: var(--feige-warning-bg); font-size: 12px; }
.pe3__fb-banner-text { flex: 1; min-width: 0; color: var(--feige-warning-text); }
.pe3__fb-banner-close { flex: none; width: 22px; height: 22px; border: none; border-radius: 4px; background: transparent; color: var(--feige-warning-text); cursor: pointer; font-size: 12px; }
.pe3__fb-banner-close:hover { background: var(--feige-surface-hover); color: var(--feige-text-primary); }
/* 内置回退画布：结构 chip + 主文案/图片占位 + 子树缩进；点选高亮与页面树同视觉 */
.pe3__fb { display: flex; flex-direction: column; gap: 10px; width: 395px; max-width: 100%; height: calc(min(72vh, 812px) + 20px); padding: 10px; overflow: auto; background: var(--feige-surface); border-radius: 26px; box-sizing: border-box; }
.pe3__fb-region { display: flex; flex-direction: column; gap: 6px; padding: 8px; border: 1px dashed var(--feige-border-color-strong); border-radius: 8px; background: var(--feige-surface); }
.pe3__fb-region-label { color: var(--feige-text-secondary); font-size: 11px; font-weight: 600; }
.pe3__fb-empty { margin: 0; color: var(--feige-text-secondary); font-size: 12px; }
.pe3__fb-node { position: relative; display: flex; flex-direction: column; gap: 4px; padding: 6px 8px; border: 1px solid var(--feige-border-color); border-radius: 6px; background: var(--feige-surface); cursor: pointer; }
.pe3__fb-node:hover { border-color: var(--feige-primary-text); }
.pe3__fb-node.is-selected { outline: 2px solid var(--feige-primary); outline-offset: 1px; }
.pe3__fb-node.is-drop-before { box-shadow: inset 0 2px 0 var(--feige-primary); }
.pe3__fb-node.is-drop-into { outline: 2px dashed var(--feige-primary); outline-offset: -2px; }
.pe3__fb-head { display: flex; align-items: center; justify-content: space-between; gap: 6px; }
.pe3__fb-chip { display: inline-flex; align-items: center; padding: 1px 8px; border: 1px solid var(--feige-primary-text); border-radius: 10px; background: var(--feige-surface); color: var(--feige-primary-text); font-size: 11px; font-weight: 600; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.pe3__fb-actions { display: flex; gap: 2px; opacity: 0; transition: opacity 0.12s ease; }
.pe3__fb-node:hover .pe3__fb-actions, .pe3__fb-node.is-selected .pe3__fb-actions { opacity: 1; }
.pe3__fb-actions button { width: 22px; height: 22px; padding: 0; border: 1px solid var(--feige-border-color-strong); border-radius: 4px; background: var(--feige-surface); color: var(--feige-text-secondary); cursor: pointer; font-size: 12px; line-height: 1; }
.pe3__fb-actions button:hover { border-color: var(--feige-primary-text); color: var(--feige-primary-text); }
.pe3__fb-text { font-size: 13px; color: var(--feige-text-primary); word-break: break-word; }
.pe3__fb-img { display: flex; align-items: center; justify-content: center; min-height: 56px; border: 1px dashed var(--feige-border-color-strong); border-radius: 6px; color: var(--feige-text-secondary); font-size: 12px; }
.pe3__fb-children { display: flex; flex-direction: column; gap: 6px; margin-left: 12px; padding-left: 8px; border-left: 2px solid var(--feige-primary); }
/* 组件面板搜索 */
.pe3__palette-search { margin: 6px 0 2px; }
/* 拖拽负载视觉：内置画布节点可拖动 */
.pe3__fb-node[draggable='true'] { cursor: grab; }
.pe3__restore { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; margin-bottom: 10px; padding: 10px 12px; border: 1px solid var(--feige-warning); border-radius: 6px; background: var(--feige-warning-bg); font-size: 13px; }
.pe3__region-row, .pe3__node-row { display: flex; justify-content: space-between; gap: 8px; padding: 4px 8px; border-radius: 4px; cursor: pointer; font-size: 13px; }
.pe3__region-row { background: var(--feige-surface-2); margin-top: 6px; font-weight: 600; }
.pe3__node-row { margin: 2px 0 2px 16px; }
.is-selected { outline: 2px solid var(--feige-primary); }
/* 树内选中：左侧实心竖条 + 纯 surface 底，不再用半透明灰填充 */
.pe3__region-row.is-selected, .pe3__node-row.is-selected { outline: none; background: var(--feige-surface); box-shadow: inset 3px 0 0 var(--feige-primary); }

/* 多选计数（工具条）：徽标样式，跟随选区实时更新 */
.pe3__selection-count { display: inline-flex; align-items: center; margin-left: 6px; padding: 1px 8px; border: 1px solid var(--feige-primary-text); border-radius: 10px; background: var(--feige-surface); color: var(--feige-primary-text); font-size: 12px; font-weight: 600; }
/* 右键上下文菜单：固定定位浮层 + 背景遮罩；分组分隔线按 deriveContextMenu 的 dividerBefore 渲染 */
.pe3__ctx-backdrop { position: fixed; inset: 0; z-index: 60; background: transparent; }
.pe3__ctx { position: fixed; z-index: 61; min-width: 200px; padding: 6px 0; border: 1px solid var(--feige-border-color); border-radius: 8px; background: var(--feige-surface); box-shadow: none; font-size: 13px; }
.pe3__ctx-item { display: block; width: 100%; padding: 7px 16px; border: none; background: transparent; color: var(--feige-text-primary); text-align: left; cursor: pointer; }
.pe3__ctx-item:hover:not(:disabled) { background: var(--feige-surface-hover); color: var(--feige-primary-text); }
.pe3__ctx-item:disabled { color: var(--feige-text-secondary); cursor: not-allowed; }
.pe3__ctx-item.is-danger { color: var(--feige-danger-text); }
.pe3__ctx-item.is-danger:hover:not(:disabled) { background: var(--feige-danger-bg); color: var(--feige-danger-text); }
.pe3__ctx-item.is-divided { border-top: 1px solid var(--feige-border-color); margin-top: 4px; padding-top: 9px; }
.pe3__node-row[draggable='true'] { cursor: grab; }
.pe3__node-row.is-drop-before { box-shadow: inset 0 2px 0 var(--feige-primary); }
.pe3__region-row.is-drop-append { box-shadow: inset 0 -2px 0 var(--feige-primary); }
.pe3__node-row.is-drop-into { outline: 2px dashed var(--feige-primary); outline-offset: -2px; }
.pe3__node-row.is-container-row > span:first-child { font-weight: 600; }
/* 节点行：标签区（折叠箭头 + 名称）与操作按钮两端对齐 */
.pe3__node-label { display: inline-flex; align-items: center; gap: 4px; min-width: 0; flex: 1; }
.pe3__node-name { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.pe3__tree-search { display: flex; align-items: center; gap: 8px; }
.pe3__tree-search-count { flex: none; color: var(--feige-text-secondary); font-size: 12px; white-space: nowrap; }
.pe3__hit { background: var(--feige-primary); color: var(--feige-text-inverse); padding: 0; border-radius: 2px; }
.pe3__tree-toggle { width: 14px; height: 14px; flex: none; padding: 0; border: none; background: transparent; color: var(--feige-text-secondary); cursor: pointer; font-size: 10px; line-height: 14px; text-align: center; }
.pe3__tree-toggle:hover { color: var(--feige-primary-text); }
.pe3__tree-toggle--spacer { cursor: default; }
/* 组件分类头可点折叠 */
.pe3__panel-group h4 { margin: 8px 0 4px; font-size: 13px; }
.pe3__panel-group-head { display: flex; align-items: center; gap: 4px; cursor: pointer; user-select: none; }
.pe3__panel-group-head:hover { color: var(--feige-primary-text); }
.pe3__component-item { display: inline-flex; gap: 4px; align-items: center; margin: 2px 4px 2px 0; padding: 4px 10px; border: 1px solid var(--feige-border-color-strong); border-radius: 4px; background: var(--feige-surface); color: var(--feige-text-primary); cursor: pointer; font-size: 12px; }
/* EP disabled 按钮在暗色主题下的变量链落到白色半透明，白底不可读：直接覆盖 */
.pe3 .el-button.is-disabled { color: var(--feige-text-secondary); background-color: var(--feige-surface); border-color: var(--feige-border-color); }
.pe3__component-item:hover { border-color: var(--feige-primary-text); }
.pe3__component-item em { font-style: normal; color: var(--feige-warning-text); }
/* 收藏星标：默认空心灰、悬停金色、已收藏实心金 */
.pe3__component-star { margin-left: 4px; color: var(--feige-text-secondary); font-size: 12px; line-height: 1; }
.pe3__component-star:hover { color: var(--feige-warning-text); }
.pe3__component-star.is-fav { color: var(--feige-warning-text); }
.pe3__field { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; margin: 4px 0; font-size: 13px; }
.pe3__field label { width: 130px; color: var(--feige-text-secondary); }
.pe3__field em { font-style: normal; color: var(--feige-danger-text); margin-left: 4px; }
.pe3__field-help { color: var(--feige-text-secondary); cursor: help; text-decoration: none; font-size: 11px; margin-left: 2px; border: 1px solid var(--feige-border-color-strong); border-radius: 50%; width: 14px; height: 14px; display: inline-flex; align-items: center; justify-content: center; }
/* EP 壳层接管边框/内距；这里只保留布局尺寸 */
.pe3__field .el-select, .pe3__field .el-input { flex: 1; min-width: 0; }
.pe3__field .el-input-number { flex: none; width: 140px; }
.pe3__field .pe3__json { flex: 1 100%; }
.pe3__field .pe3__item-field { flex: 1 100%; margin-top: 2px; }
.pe3__field .pe3__json .el-textarea__inner { min-height: 72px; font: 12px/1.5 ui-monospace, SFMono-Regular, Consolas, monospace; resize: vertical; }
.pe3__field-error { flex: 1 100%; margin: 0; color: var(--feige-danger-text); font-size: 12px; }
/* 本组件不开放的协议键：独立类名，不复用 .pe3__field（既有用例按 .pe3__field input 取值） */
.pe3__locked { display: flex; align-items: center; gap: 8px; margin: 4px 0; font-size: 13px; }
.pe3__locked label { width: 130px; color: var(--feige-text-secondary); text-decoration: line-through; text-decoration-thickness: 1px; }
.pe3__locked .el-input { flex: 1; min-width: 0; }
.pe3__array { flex: 1 100%; display: flex; flex-direction: column; gap: 4px; }
.pe3__array-row { display: flex; align-items: flex-end; gap: 6px; padding: 4px 6px; border: 1px solid var(--feige-border-color); border-radius: 4px; }
.pe3__array-index { color: var(--feige-text-secondary); font-size: 12px; align-self: center; }
.pe3__array-cell { display: flex; flex-direction: column; gap: 2px; flex: 1; min-width: 0; }
.pe3__array-cell label { font-size: 11px; color: var(--feige-text-secondary); }
.pe3__array-cell em { font-style: normal; color: var(--feige-danger-text); margin-left: 2px; }
.pe3__array-cell .el-input, .pe3__array-cell .el-input-number, .pe3__array-cell .el-select, .pe3__array-cell .el-switch { width: 100%; }
.pe3__array-actions { display: flex; gap: 2px; }
.pe3__array-add.el-button { align-self: flex-start; border-style: dashed; font-size: 12px; }
.pe3__event-row { display: flex; align-items: center; gap: 8px; margin: 3px 0; padding: 4px 6px; border: 1px solid var(--feige-border-color); border-radius: 4px; font-size: 12px; }
/* form-submit 字段映射：逐行编辑（目标参数名 → 表单字段 key），保存即对象 */
.pe3__field-mapping { flex: 1 100%; display: flex; flex-direction: column; gap: 4px; }
.pe3__mapping-row { display: flex; align-items: flex-start; flex-wrap: wrap; gap: 6px; padding: 4px 6px; border: 1px solid var(--feige-border-color); border-radius: 4px; }
.pe3__mapping-param { flex: 0 0 160px; }
.pe3__mapping-field { flex: 1; min-width: 140px; }
.pe3__mapping-arrow { line-height: 32px; color: var(--feige-text-secondary); font-size: 13px; }
.pe3__mapping-remove.el-button { flex: none; line-height: 1; padding: 6px 8px; }
.pe3__mapping-row .pe3__field-error { flex: 1 100%; margin-top: 2px; }
.pe3__event-name { font-weight: 600; }
.pe3__event-target { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; color: var(--feige-text-secondary); }
.pe3__event-by { flex-shrink: 0; font-size: 11px; color: var(--feige-text-secondary); font-family: ui-monospace, monospace; }
.pe3__diff { margin: 4px 0 8px; padding: 8px; border: 1px dashed var(--feige-border-color); border-radius: 6px; background: var(--feige-surface); }
.pe3__diff-list { margin: 4px 0 0; padding-left: 18px; font-size: 12px; line-height: 1.7; }
.pe3__diff-add { color: var(--feige-success-text); word-break: break-all; }
.pe3__diff-remove { color: var(--feige-danger-text); word-break: break-all; }
.pe3__diff-change { color: var(--feige-warning-text); word-break: break-all; }
.pe3__diff-settings { color: var(--feige-primary-text); word-break: break-all; }
.pe3__event-add { display: flex; flex-wrap: wrap; gap: 6px; margin-top: 6px; }
.pe3__event-add .el-select { flex: 1; min-width: 0; }
.pe3__action-editor { margin-top: 8px; padding: 10px; border: 1px solid var(--feige-border-color); border-radius: 6px; background: var(--feige-surface); }
.pe3__action-editor h4 { margin: 0 0 6px; font-size: 13px; }
.pe3__action-actions { display: flex; gap: 8px; margin-top: 8px; }
.pe3__asset-line { display: flex; align-items: center; gap: 6px; margin-top: 3px; }
.pe3__audit-mode { display: inline-flex; align-items: center; gap: 4px; font-size: 11px; color: var(--feige-text-secondary); cursor: pointer; white-space: nowrap; }
.pe3__audit-state { padding: 1px 6px; border: 1px solid var(--feige-warning-text); border-radius: 3px; color: var(--feige-warning-text); font-size: 11px; font-weight: 600; white-space: nowrap; }
.pe3__asset-thumb { width: 40px; height: 40px; object-fit: cover; border: 1px solid var(--feige-border-color); border-radius: 4px; }
.pe3__asset-picker { flex: 1 100%; display: flex; flex-direction: column; gap: 3px; margin-top: 4px; padding: 6px; border: 1px solid var(--feige-border-color); border-radius: 4px; max-height: 220px; overflow: auto; }
.pe3__asset-option { display: flex; justify-content: space-between; gap: 6px; border: 1px solid var(--feige-border-color-strong); background: var(--feige-surface); border-radius: 4px; padding: 3px 8px; cursor: pointer; font-size: 12px; text-align: left; }
.pe3__asset-option:hover { border-color: var(--feige-primary-text); }
.pe3__asset-option-id { font-family: ui-monospace, SFMono-Regular, Consolas, monospace; }
.pe3__asset-option-meta { color: var(--feige-text-secondary); }
.pe3__binding-mapping { display: flex; align-items: center; gap: 6px; margin: 3px 0; }
.pe3__binding-mapping .el-select { flex: 1; min-width: 0; }
.pe3__binding-arrow { color: var(--feige-text-secondary); }
.pe3__asset-upload { display: flex; align-items: center; gap: 8px; margin-bottom: 4px; }
.pe3__visually-hidden { position: absolute; width: 1px; height: 1px; opacity: 0; pointer-events: none; }
.pe3__color.el-color-picker { width: 40px; height: 28px; flex: none; }
.pe3__shortcut-hint { color: var(--feige-text-secondary); font-size: 11px; margin: 6px 0 0; }
.pe3__issues { list-style: none; margin: 0; padding: 0; max-height: 260px; overflow: auto; }
.pe3__issue { font-size: 12px; padding: 4px 6px; border-radius: 4px; margin: 2px 0; }
.pe3__issue--error { background: var(--feige-danger-bg); color: var(--feige-danger-text); }
.pe3__issue--warn { background: var(--feige-warning-bg); color: var(--feige-warning-text); }
/* 模板选择页：暗色下标题/说明补对比度，模板卡由白底改深底（白底在暗色里是整块白板） */
html.dark .pe3__picker-head-text h2 { color: var(--feige-text-primary); }
html.dark .pe3__picker-head-text .pe3__hint { color: var(--feige-text-secondary); }
html.dark .pe3__template-cta { border-top-color: var(--feige-border-color); }
html.dark .pe3__template-card { background: var(--feige-surface-2); border-color: var(--feige-border-color); color: var(--feige-text-regular); }
html.dark .pe3__template-card:hover { border-color: var(--feige-primary); }
html.dark .pe3__template-cta { color: var(--feige-primary-text); }
html.dark .pe3__template-icon { background: var(--feige-surface-sunken); color: var(--feige-primary-text); }
html.dark .pe3__issue--error { background: var(--feige-danger-bg); }
html.dark .pe3__issue--warn { background: var(--feige-warning-bg); color: var(--feige-warning-text); }
/* G6：系统请求减少动效时，编辑器壳层不做过渡/动画；键盘与选中态仍即时反馈。 */
@media (prefers-reduced-motion: reduce) {
  .pe3__layout *, .pe3__layout *::before, .pe3__layout *::after {
    animation-duration: 0.01ms !important;
    animation-iteration-count: 1 !important;
    transition-duration: 0.01ms !important;
    scroll-behavior: auto !important;
  }
}
</style>
