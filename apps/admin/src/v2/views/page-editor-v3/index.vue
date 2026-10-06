<template>
  <div class="pe3">
    <!-- 未建页：固定模板选择（不允许空白页） -->
    <div v-if="loadingExisting" class="pe3__picker"><p class="pe3__hint">正在加载页面草稿…</p></div>

    <div v-if="!page && !loadingExisting" class="pe3__picker">
      <h2>新建低代码页面</h2>
      <div v-if="pendingRestore" class="pe3__restore" data-test="restore-banner">
        <span>
          检测到未保存的本地草稿（{{ pendingRestore.savedAt ? pendingRestore.savedAt.replace('T', ' ').slice(0, 16) : '时间未知' }}），可能来自上次意外关闭。
        </span>
        <button data-test="restore-accept" @click="restoreAutosave">恢复草稿</button>
        <button data-test="restore-discard" @click="discardAutosave">丢弃</button>
      </div>
      <p class="pe3__hint">必须从版本化模板实例化；模板快照复制后不会随模板演进隐式改变。</p>
      <div class="pe3__templates">
        <button
          v-for="tpl in templates"
          :key="tpl.templateKey"
          class="pe3__template-card"
          :data-template="tpl.templateKey"
          @click="onPickTemplate(tpl.templateKey)"
        >
          <strong>{{ tpl.displayName }}</strong>
          <span>{{ tpl.description }}</span>
          <code>{{ tpl.templateKey }}</code>
        </button>
      </div>
    </div>

    <div v-else-if="page" class="pe3__workspace">
      <header class="pe3__toolbar">
        <label>页面标识
          <select v-model="pageKeyDraft" class="pe3__input" data-test="page-key" @change="onPageKeyChange">
            <option v-for="registration in pageRoutes" :key="registration.pageKey" :value="registration.pageKey">{{ registration.pageKey }}</option>
          </select>
        </label>
        <label>标题 <input v-model="titleDraft" class="pe3__input" data-test="page-title" @change="onTitleChange" /></label>
        <label>H5 路由 <output class="pe3__route" data-test="route-h5">{{ selectedPageRoute?.h5 ?? '未注册' }}</output></label>
        <label>小程序路由 <output class="pe3__route" data-test="route-mini-program">{{ selectedPageRoute?.miniProgram ?? '未注册' }}</output></label>
        <span class="pe3__spacer" />
        <span class="pe3__meta">{{ byteSize }} / 262144 字节<em v-if="dirty" class="pe3__dirty">未保存</em></span>
        <button :disabled="!canUndo" data-test="undo" @click="undo">撤销</button>
        <button :disabled="!canRedo" data-test="redo" @click="redo">重做</button>
        <select class="pe3__input" data-test="open-existing" :value="''" @change="onPickExisting(($event.target as HTMLSelectElement).value); ($event.target as HTMLSelectElement).value = ''">
          <option value="" disabled>打开已有页面…</option>
          <option v-for="draft in draftOptions" :key="draft.id" :value="draft.id">{{ draft.label }}</option>
        </select>
        <button data-test="save-draft" :disabled="saving || !selectedPageRoute" @click="saveDraft">仅保存草稿</button>
        <label class="pe3__preview-theme">预览主题 <select v-model="previewTheme" data-test="preview-theme"><option value="light">浅色</option><option value="dark">深色</option></select></label>
        <button data-test="open-h5-preview" @click="openH5Preview">打开 H5 预览</button>
        <button class="pe3__primary" data-test="save-publish" :disabled="saving || !selectedPageRoute" @click="saveAndPublish">保存并发布</button>
      </header>

      <div class="pe3__columns">
        <!-- 页面树 -->
        <section class="pe3__tree">
          <h3>页面树</h3>
          <p class="pe3__shortcut-hint">Ctrl/Cmd+Z 撤销 · Ctrl/Cmd+Shift+Z 重做 · Delete 删除选中</p>
          <div v-for="region in nodeSummaries" :key="region.id" class="pe3__region">
            <div
              class="pe3__region-row"
              :class="{
                'is-selected': selectedRegionId === region.id,
                'is-drop-append': dropHint?.regionId === region.id && dropHint?.beforeNodeId === null,
              }"
              @click="selectRegion(region.id)"
              @dragover.prevent="onRegionDragOver($event, region.id)"
              @drop.prevent="onDrop($event, region.id, dropHint?.beforeNodeId ?? null)"
            >
              区域 · {{ region.id }}（{{ region.layoutType }}）
            </div>
          <div
            v-for="node in region.nodes"
            :key="node.id"
            class="pe3__node-row"
            :class="{
              'is-selected': selectedNodeId === node.id,
              'is-drop-before': dropHint?.regionId === region.id && dropHint?.beforeNodeId === node.id,
            }"
            :data-node-id="node.id"
            draggable="true"
            @click.stop="selectNode(region.id, node.id)"
            @dragstart="onNodeDragStart($event, node.id)"
            @dragend="onDragEnd"
            @dragover.stop="onNodeDragOver($event, region.id, node.id)"
            @drop.stop.prevent="onDrop($event, region.id, dropHint?.beforeNodeId ?? null)"
          >
            <span>{{ node.componentType }} · {{ node.id }}</span>
              <span class="pe3__node-actions">
                <button title="上移" @click.stop="move(node.id, -1)">↑</button>
                <button title="下移" @click.stop="move(node.id, 1)">↓</button>
                <button title="复制" @click.stop="duplicate(node.id)">⧉</button>
                <button title="删除" @click.stop="remove(node.id)">✕</button>
              </span>
            </div>
          </div>
        </section>

        <!-- 组件面板 -->
        <section class="pe3__panel">
          <h3>组件面板</h3>
          <p class="pe3__hint">点击插入到选中区域；受控业务组件只能引用注册动作。</p>
          <div v-for="group in panelGroups" :key="group.category" class="pe3__panel-group">
            <h4>{{ group.label }}</h4>
            <button
              v-for="item in group.items"
              :key="item.componentType"
              class="pe3__component-item"
              :data-component="item.componentType"
              :title="`${item.displayName} · v${item.componentVersion} · ${item.supportedTargets.join('/')}（点击插入 / 拖到页面树指定位置）`"
              draggable="true"
              @click="insert(item.componentType)"
              @dragstart="onComponentDragStart($event, item.componentType)"
              @dragend="onDragEnd"
            >
              {{ item.displayName }}
              <em v-if="item.orchestration === 'controlled'">受控</em>
            </button>
          </div>
        </section>

        <!-- 画布：同源 iframe 复用预览渲染器，点击节点回传选中 -->
        <section class="pe3__canvas">
          <div class="pe3__canvas-head">
            <h3>画布</h3>
            <button data-test="reload-canvas" title="重新加载画布并同步当前选中" @click="reloadCanvas">↻ 重载</button>
          </div>
          <p class="pe3__hint">点击画布节点选中并编辑属性；画布与 H5 预览实时同步。</p>
          <iframe
            v-if="page"
            :key="canvasNonce"
            :src="canvasUrl"
            class="pe3__canvas-frame"
            data-test="canvas-frame"
            title="低代码页面画布"
          />
        </section>

        <!-- 属性 + 校验 -->
        <section class="pe3__props">
          <h3>属性面板</h3>
          <p v-if="!selectedNode" class="pe3__hint">未选中节点。</p>
          <template v-else>
            <p class="pe3__hint">{{ selectedNode.id }} · {{ selectedNode.componentType }} v{{ selectedNode.componentVersion }}</p>
            <div v-for="field in propFields" :key="field.key" class="pe3__field">
              <label>
                {{ field.key }}<em v-if="field.required">必填</em>
                <abbr
                  v-if="field.description"
                  class="pe3__field-help"
                  :title="field.description"
                  :data-test="`prop-desc-${field.key}`"
                >?</abbr>
              </label>
              <select
                v-if="field.enumValues"
                :value="String(propOf(field.key) ?? '')"
                @change="setProp(field.key, ($event.target as HTMLSelectElement).value)"
              >
                <option value="" disabled>请选择</option>
                <option v-for="opt in field.enumValues" :key="String(opt)" :value="String(opt)">{{ opt }}</option>
              </select>
              <input
                v-else-if="field.type === 'number'"
                type="number"
                :value="Number(propOf(field.key) ?? 0)"
                @change="setProp(field.key, Number(($event.target as HTMLInputElement).value))"
              />
              <input
                v-else-if="field.type === 'boolean'"
                type="checkbox"
                :checked="propOf(field.key) === true"
                @change="setProp(field.key, ($event.target as HTMLInputElement).checked)"
              />
              <template v-else-if="field.type === 'array' && field.itemProperties">
                <div class="pe3__array" :data-test="`prop-array-${field.key}`">
                  <p v-if="arrayItemsOf(field.key).length === 0" class="pe3__hint">暂无条目，点击下方按钮添加。</p>
                  <div
                    v-for="(item, itemIndex) in arrayItemsOf(field.key)"
                    :key="itemIndex"
                    class="pe3__array-row"
                    :data-test="`prop-array-${field.key}-row-${itemIndex}`"
                  >
                    <span class="pe3__array-index">{{ itemIndex + 1 }}</span>
                    <div v-for="itemProp in field.itemProperties" :key="itemProp.key" class="pe3__array-cell">
                      <label :title="itemProp.description ?? undefined">{{ itemProp.key }}<em v-if="itemProp.required">必填</em></label>
                      <select
                        v-if="itemProp.enumValues"
                        :data-test="`prop-array-${field.key}-${itemIndex}-${itemProp.key}`"
                        :value="String(itemValueOf(item, itemProp.key) ?? '')"
                        @change="setArrayItemValue(field.key, itemIndex, itemProp.key, ($event.target as HTMLSelectElement).value)"
                      >
                        <option value="" disabled>请选择</option>
                        <option v-for="opt in itemProp.enumValues" :key="String(opt)" :value="String(opt)">{{ opt }}</option>
                      </select>
                      <input
                        v-else-if="itemProp.type === 'number'"
                        type="number"
                        :data-test="`prop-array-${field.key}-${itemIndex}-${itemProp.key}`"
                        :value="Number(itemValueOf(item, itemProp.key) ?? 0)"
                        :min="itemProp.minimum"
                        :max="itemProp.maximum"
                        @change="setArrayItemValue(field.key, itemIndex, itemProp.key, Number(($event.target as HTMLInputElement).value))"
                      />
                      <input
                        v-else-if="itemProp.type === 'boolean'"
                        type="checkbox"
                        :data-test="`prop-array-${field.key}-${itemIndex}-${itemProp.key}`"
                        :checked="itemValueOf(item, itemProp.key) === true"
                        @change="setArrayItemValue(field.key, itemIndex, itemProp.key, ($event.target as HTMLInputElement).checked)"
                      />
                      <input
                        v-else
                        type="text"
                        :data-test="`prop-array-${field.key}-${itemIndex}-${itemProp.key}`"
                        :value="String(itemValueOf(item, itemProp.key) ?? '')"
                        @change="setArrayItemValue(field.key, itemIndex, itemProp.key, ($event.target as HTMLInputElement).value)"
                      />
                      <div v-if="isAssetKey(itemProp.key)" class="pe3__asset-line">
                        <button
                          :data-test="`asset-preview-${itemIndex}-${itemProp.key}`"
                          :disabled="assetPreviewOf(itemIndex, itemProp.key)?.status === 'loading'"
                          @click="onPreviewAsset(field.key, itemIndex, itemProp.key)"
                        >
                          {{ assetPreviewOf(itemIndex, itemProp.key)?.status === 'loading' ? '解析中…' : '预览' }}
                        </button>
                        <button
                          :data-test="`asset-pick-${itemIndex}-${itemProp.key}`"
                          @click="onToggleAssetPicker(field.key, itemIndex, itemProp.key)"
                        >
                          {{ pickerOpenFor(field.key, itemIndex, itemProp.key) ? '收起' : '素材库' }}
                        </button>
                        <img
                          v-if="assetPreviewOf(itemIndex, itemProp.key)?.status === 'ok'"
                          :src="assetPreviewOf(itemIndex, itemProp.key)?.url"
                          class="pe3__asset-thumb"
                          data-test="asset-thumb"
                          alt="素材预览"
                        />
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
                        <p v-if="assetPicker?.error" class="pe3__field-error" data-test="asset-picker-error">{{ assetPicker.error }}</p>
                        <p v-else-if="assetPicker?.items.length === 0 && !assetPicker?.loading" class="pe3__hint">素材库暂无可用媒体（仅展示审核通过的）。</p>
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
                        <button
                          v-if="assetPicker?.hasMore"
                          class="pe3__array-add"
                          :disabled="assetPicker?.loading"
                          data-test="asset-picker-more"
                          @click="onLoadMoreAssets"
                        >{{ assetPicker?.loading ? '载入中…' : '加载更多' }}</button>
                      </div>
                    </div>
                    <span class="pe3__array-actions">
                      <button title="上移" :data-test="`prop-array-${field.key}-up-${itemIndex}`" @click="moveArrayItem(field.key, itemIndex, -1)">↑</button>
                      <button title="下移" :data-test="`prop-array-${field.key}-down-${itemIndex}`" @click="moveArrayItem(field.key, itemIndex, 1)">↓</button>
                      <button title="删除" :data-test="`prop-array-${field.key}-remove-${itemIndex}`" @click="removeArrayItem(field.key, itemIndex)">✕</button>
                    </span>
                  </div>
                  <button
                    class="pe3__array-add"
                    :data-test="`prop-array-${field.key}-add`"
                    :disabled="field.itemMaxItems !== undefined && arrayItemsOf(field.key).length >= field.itemMaxItems"
                    @click="addArrayItem(field)"
                  >+ 添加条目</button>
                </div>
              </template>
              <textarea
                v-else-if="field.type === 'array' || field.type === 'object'"
                class="pe3__json"
                spellcheck="false"
                :data-test="`prop-json-${field.key}`"
                :value="jsonTextOf(field.key)"
                @change="setJsonProp(field.key, ($event.target as HTMLTextAreaElement).value)"
              />
              <input
                v-else
                type="text"
                :value="String(propOf(field.key) ?? '')"
                @change="setProp(field.key, ($event.target as HTMLInputElement).value)"
              />
              <p
                v-if="jsonFieldErrors[field.key]"
                class="pe3__field-error"
                :data-test="`prop-json-${field.key}-error`"
              >
                {{ jsonFieldErrors[field.key] }}
              </p>
            </div>

            <h4>样式（组件白名单内）</h4>
            <div v-for="key in editableStyleKeys" :key="key" class="pe3__field">
              <label>{{ key }}</label>
              <input
                v-if="isColorKey(key)"
                type="color"
                class="pe3__color"
                :value="colorSwatchOf(key)"
                @input="setStyle(key, ($event.target as HTMLInputElement).value)"
              />
              <input
                type="text"
                :value="String(styleOf(key) ?? '')"
                @change="setStyle(key, ($event.target as HTMLInputElement).value)"
              />
            </div>

            <h4>事件与动作</h4>
            <p v-if="selectedNodeEvents.length === 0" class="pe3__hint">
              未绑定事件。组件支持：{{ selectedEventNames.join(' / ') || '（无）' }}
            </p>
            <div v-for="evt in selectedNodeEvents" :key="evt.event" class="pe3__event-row" :data-test="`event-row-${evt.event}`">
              <span class="pe3__event-name">{{ evt.event }}</span>
              <span class="pe3__event-target" :data-test="`event-target-${evt.event}`">{{ actionDisplayName(String(evt.actionId)) }}</span>
              <button :data-test="`event-unbind-${evt.event}`" @click="onUnbindEvent(evt.event)">解绑</button>
            </div>
            <template v-if="addableEventNames.length > 0">
              <div class="pe3__event-add">
                <select v-model="pendingEvent" data-test="event-add-name">
                  <option value="" disabled>选择事件…</option>
                  <option v-for="name in addableEventNames" :key="name" :value="name">{{ name }}</option>
                </select>
                <select v-model="pendingMode" data-test="event-add-mode">
                  <option value="new">新建动作</option>
                  <option value="existing">引用已有动作</option>
                </select>
                <select
                  v-if="pendingMode === 'existing'"
                  v-model="pendingExistingActionId"
                  data-test="event-add-existing"
                >
                  <option value="" disabled>选择动作…</option>
                  <option v-for="action in pageActions" :key="String(action.id)" :value="String(action.id)">
                    {{ actionDisplayName(String(action.id)) }}
                  </option>
                </select>
                <button
                  data-test="event-add-submit"
                  :disabled="!pendingEvent || (pendingMode === 'existing' && !pendingExistingActionId)"
                  @click="onStartBindEvent"
                >下一步</button>
              </div>
            </template>
            <p v-else-if="selectedNodeEvents.length > 0" class="pe3__hint">该组件声明的事件已全部绑定。</p>
          </template>

          <h3>校验面板</h3>
          <p class="pe3__hint">错误 {{ report.errors.length }} · 降级警告 {{ report.warnings.length }}</p>
          <ul class="pe3__issues">
            <li v-for="issue in report.errors" :key="`e-${issue.path}-${issue.code}`" class="pe3__issue pe3__issue--error">
              [{{ issue.code }}] {{ issue.path }}：{{ issue.message }}
            </li>
            <li v-for="issue in report.warnings" :key="`w-${issue.path}-${issue.code}`" class="pe3__issue pe3__issue--warn">
              [{{ issue.code }}] {{ issue.path }}：{{ issue.message }}
            </li>
          </ul>

          <h3>页面动作</h3>
          <p class="pe3__hint">事件引用的动作集中在这里管理；被引用的动作删除会被拦截。</p>
          <p v-if="pageActions.length === 0" class="pe3__hint">尚无动作。</p>
          <div v-for="action in pageActions" :key="String(action.id)" class="pe3__event-row" :data-test="`action-row-${action.id}`">
            <span class="pe3__event-target">{{ actionDisplayName(String(action.id)) }}</span>
            <span class="pe3__node-actions">
              <button :data-test="`action-edit-${action.id}`" title="编辑" @click="onEditAction(String(action.id))">编辑</button>
              <button :data-test="`action-remove-${action.id}`" title="删除" @click="onDeleteAction(String(action.id))">✕</button>
            </span>
          </div>
          <button class="pe3__array-add" data-test="action-create" @click="onCreateAction">+ 新建页面动作</button>

          <template v-if="actionEdit">
            <div class="pe3__action-editor" data-test="action-editor">
              <h4>{{ actionEditHeading }}</h4>
              <div class="pe3__field">
                <label>动作类型</label>
                <select
                  data-test="action-type"
                  :disabled="actionEdit.purpose === 'edit' && !!actionEdit.actionId"
                  :value="actionEdit.actionType"
                  @change="onActionTypeChange(($event.target as HTMLSelectElement).value)"
                >
                  <option v-for="m in LOWCODE_ACTION_TYPES" :key="m.actionType" :value="m.actionType">{{ m.displayName }}</option>
                </select>
              </div>
              <p class="pe3__hint">{{ actionManifest?.description }}</p>
              <div v-for="field in actionEditVisibleFields" :key="field.key" class="pe3__field">
                <label>
                  {{ field.label }}<em v-if="field.required">必填</em>
                  <abbr v-if="field.description" class="pe3__field-help" :title="field.description">?</abbr>
                </label>
                <select
                  v-if="field.enumValues"
                  :data-test="`action-field-${field.key}`"
                  :value="String(actionEdit.config[field.key] ?? '')"
                  @change="setActionField(field.key, ($event.target as HTMLSelectElement).value)"
                >
                  <option value="" disabled>请选择</option>
                  <option v-for="opt in field.enumValues" :key="opt" :value="opt">{{ opt }}</option>
                </select>
                <select
                  v-else-if="field.type === 'action-ref'"
                  :data-test="`action-field-${field.key}`"
                  :value="String(actionEdit.config[field.key] ?? '')"
                  @change="setActionField(field.key, ($event.target as HTMLSelectElement).value)"
                >
                  <option value="" disabled>选择动作…</option>
                  <option v-for="refAction in actionRefOptions" :key="String(refAction.id)" :value="String(refAction.id)">
                    {{ actionDisplayName(String(refAction.id)) }}
                  </option>
                </select>
                <select
                  v-else-if="field.key === 'pageKey'"
                  :data-test="`action-field-${field.key}`"
                  :value="String(actionEdit.config[field.key] ?? '')"
                  @change="setActionField(field.key, ($event.target as HTMLSelectElement).value)"
                >
                  <option value="" disabled>选择已注册页面…</option>
                  <option v-for="registration in pageRoutes" :key="registration.pageKey" :value="registration.pageKey">{{ registration.pageKey }}</option>
                </select>
                <input
                  v-else
                  type="text"
                  :data-test="`action-field-${field.key}`"
                  :value="String(actionEdit.config[field.key] ?? '')"
                  @change="setActionField(field.key, ($event.target as HTMLInputElement).value)"
                />
              </div>
              <div v-if="actionManifest?.supportsParams" class="pe3__field">
                <label>params(JSON)</label>
                <textarea
                  class="pe3__json"
                  data-test="action-params"
                  spellcheck="false"
                  :value="actionEdit.paramsText"
                  @change="onActionParamsInput(($event.target as HTMLTextAreaElement).value)"
                />
              </div>
              <p v-if="actionEdit.paramsError" class="pe3__field-error" data-test="action-params-error">{{ actionEdit.paramsError }}</p>
              <div class="pe3__action-actions">
                <button class="pe3__primary" data-test="action-save" @click="onSaveActionEdit">保存</button>
                <button data-test="action-cancel" @click="actionEdit = null">取消</button>
              </div>
            </div>
          </template>

          <h3>数据绑定</h3>
          <p class="pe3__hint">把白名单数据源写入组件的数据面；来源字段与写入目标均按注册表约束。</p>
          <p v-if="pageDataBindings.length === 0" class="pe3__hint">尚无数据绑定。</p>
          <div v-for="binding in pageDataBindings" :key="String(binding.targetNodeId)" class="pe3__event-row" :data-test="`binding-row-${binding.targetNodeId}`">
            <span class="pe3__event-name">{{ nodeLabel(String(binding.targetNodeId)) }}</span>
            <span class="pe3__event-target">
              {{ sourceDisplayName(String(binding.sourceId)) }} · {{ (binding.fieldMapping ?? []).length }} 个字段映射
            </span>
            <span class="pe3__node-actions">
              <button :data-test="`binding-edit-${binding.targetNodeId}`" @click="onEditBinding(String(binding.targetNodeId))">编辑</button>
              <button :data-test="`binding-remove-${binding.targetNodeId}`" @click="onRemoveBinding(String(binding.targetNodeId))">✕</button>
            </span>
          </div>
          <button class="pe3__array-add" data-test="binding-create" :disabled="bindingEligibleNodes.length === 0" @click="onCreateBinding">+ 新建数据绑定</button>

          <template v-if="bindingEdit">
            <div class="pe3__action-editor" data-test="binding-editor">
              <h4>{{ bindingEditHeading }}</h4>
              <div class="pe3__field">
                <label>目标组件<em>必填</em></label>
                <select data-test="binding-node" :value="bindingEdit.targetNodeId" @change="onBindingNodeChange(($event.target as HTMLSelectElement).value)">
                  <option value="" disabled>选择组件…</option>
                  <option v-for="node in bindingEligibleNodes" :key="node.id" :value="node.id">{{ node.label }}</option>
                </select>
              </div>
              <div class="pe3__field">
                <label>数据源<em>必填</em></label>
                <select data-test="binding-source" :value="bindingEdit.sourceId" @change="onBindingSourceChange(($event.target as HTMLSelectElement).value)">
                  <option value="" disabled>选择数据源…</option>
                  <option v-for="source in LOWCODE_DATA_SOURCES" :key="source.sourceId" :value="source.sourceId">
                    {{ source.displayName }}（{{ source.sourceId }}）
                  </option>
                </select>
              </div>
              <p v-if="bindingSourceRegistration" class="pe3__hint">
                字段白名单：{{ bindingSourceRegistration.fields.map((f) => f.name).join('、') }}
              </p>
              <div v-for="(mapping, mi) in bindingEdit.mappings" :key="mi" class="pe3__binding-mapping" :data-test="`binding-mapping-${mi}`">
                <select :data-test="`binding-from-${mi}`" :value="mapping.from" @change="bindingEdit.mappings[mi]!.from = ($event.target as HTMLSelectElement).value">
                  <option value="" disabled>来源字段…</option>
                  <option v-for="f in bindingSourceRegistration?.fields ?? []" :key="f.name" :value="f.name">{{ f.name }}</option>
                </select>
                <span class="pe3__binding-arrow">→</span>
                <select :data-test="`binding-to-${mi}`" :value="mapping.to" @change="bindingEdit.mappings[mi]!.to = ($event.target as HTMLSelectElement).value">
                  <option value="" disabled>写入目标…</option>
                  <option v-for="target in bindingMappingTargets" :key="target" :value="target">{{ target }}</option>
                </select>
                <button :data-test="`binding-mapping-remove-${mi}`" @click="bindingEdit.mappings.splice(mi, 1)">✕</button>
              </div>
              <button class="pe3__array-add" data-test="binding-mapping-add" :disabled="bindingEdit.mappings.length >= 16" @click="bindingEdit.mappings.push({ from: '', to: '' })">+ 字段映射</button>
              <div class="pe3__action-actions">
                <button class="pe3__primary" data-test="binding-save" @click="onSaveBinding">保存</button>
                <button data-test="binding-cancel" @click="bindingEdit = null">取消</button>
              </div>
            </div>
          </template>

          <h3>服务端修订</h3>
          <p class="pe3__hint">append-only 草稿修订线（服务端事实，跨设备可用）；载回后置脏，保存即新修订。</p>
          <p v-if="!serverPageId" class="pe3__hint">页面尚未保存到服务端。</p>
          <p v-else-if="serverRevisionsError" class="pe3__hint" data-test="server-revisions-error">修订列表载入失败，请稍后重试。</p>
          <p v-else-if="serverRevisions.length === 0" class="pe3__hint">暂无修订。</p>
          <div v-for="item in serverRevisions" :key="item.revision" class="pe3__event-row" :data-test="`server-revision-${item.revision}`">
            <span class="pe3__event-name">r{{ item.revision }}</span>
            <span class="pe3__event-target">{{ String(item.createdAt).replace('T', ' ').slice(0, 19) }}</span>
            <button :data-test="`server-revision-load-${item.revision}`" @click="onLoadServerRevision(item.revision)">载入</button>
          </div>

          <h3>保存点（本机）</h3>
          <p class="pe3__hint">
            每次保存草稿在本机留下的快照，可载回编辑器、再保存为新修订（append-only）。仅本机浏览器有效；
            按修订号直接回滚线上版本请用"页面发布(V2)"。
          </p>
          <p v-if="!serverPageId" class="pe3__hint">页面尚未保存到服务端。</p>
          <p v-else-if="savedPoints.length === 0" class="pe3__hint">暂无保存点。</p>
          <div v-for="point in savedPoints" :key="point.revision" class="pe3__event-row" :data-test="`saved-point-${point.revision}`">
            <span class="pe3__event-name">r{{ point.revision }}</span>
            <span class="pe3__event-target">{{ point.savedAt.replace('T', ' ').slice(0, 19) }}</span>
            <button :data-test="`saved-point-load-${point.revision}`" @click="onLoadSavedPoint(point)">载入</button>
          </div>
        </section>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 低代码页面编辑器 V3（阶段三最小闭环）：
 * 固定模板新建 → 页面树/组件面板/属性面板/校验面板 → 撤销重做 → 草稿保存（复用 PageDraft API）。
 * 组件面板与属性面板完全由组件注册表派生；本文件刻意不写协议外的硬编码表单。
 */
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import * as vueRouter from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { LOWCODE_TEMPLATES } from '../../../../../../packages/api-contract/src/lowcode/templates'
import { LOWCODE_PAGE_ROUTES, findPageRoute } from '../../../../../../packages/api-contract/src/lowcode/route-registry'
import { resolveComponent } from '../../../../../../packages/api-contract/src/lowcode/component-registry'
import { LOWCODE_ACTION_TYPES, resolveActionType } from '../../../../../../packages/api-contract/src/lowcode/action-registry'
import { LOWCODE_DATA_SOURCES, findDataSource } from '../../../../../../packages/api-contract/src/lowcode/data-source-registry'
import { componentPanelGroups, propFieldDescriptors, styleFieldKeys } from './panel'
import type { PropFieldDescriptor } from './panel'
import { useLowcodeDocument } from './composables/useLowcodeDocument'
import { appendPageDraft, createPageDraft, getMediaDownloadUrl, getPageDraft, getPageRevision, listAdminMedia, listPageRevisions, listPages, releasePage } from '../../api/admin'
import { createLowcodePreviewChannel, isLowcodePreviewTapMessage } from '../../../../../../packages/api-contract/src/lowcode/preview-channel-v3'
import { createLowcodePreviewPublisher } from './preview-sync'

const route = vueRouter.useRoute()
const templates = LOWCODE_TEMPLATES
const pageRoutes = LOWCODE_PAGE_ROUTES
const panelGroups = componentPanelGroups()

const editor = useLowcodeDocument()
const {
  page, dirty, selectedRegionId, selectedNodeId, selectedNode,
  nodeSummaries, validationReport: report, byteSize, canUndo, canRedo,
  undo, redo, moveNodeTo, markSaved,
  pageActions, bindNodeEvent, unbindNodeEvent, upsertAction, removeAction,
  pageDataBindings, upsertDataBinding, removeDataBinding,
} = editor

const pageKeyDraft = ref('')
const titleDraft = ref('')
const saving = ref(false)
const loadingExisting = ref(false)
const serverPageId = ref<string | null>(null)
const serverVersion = ref<number | null>(null)
const serverRevision = ref<number | null>(null)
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

function reloadCanvas(): void {
  canvasNonce.value += 1
  // iframe 重新挂载后通道要重新加入，延迟补发当前选中（命中失败也无害）
  window.setTimeout(() => previewPublisher.publishSelection(selectedNodeId.value), 300)
  window.setTimeout(() => previewPublisher.publishSelection(selectedNodeId.value), 900)
}

function acceptCanvasTap(data: unknown): void {
  if (!isLowcodePreviewTapMessage(data)) return
  if (data.sourceId !== previewSourceId) return
  selectNode(data.regionId, data.nodeId)
}

function onChannelMessage(event: { data: unknown }): void {
  acceptCanvasTap(event.data)
}

function onEditorWindowMessage(event: MessageEvent<unknown>): void {
  // 无弹窗句柄时（例如浏览器不支持 BroadcastChannel 的降级路径）放宽 source 校验
  if (previewWindow.value && event.source !== previewWindow.value) return
  acceptCanvasTap(event.data)
}

watch(selectedNodeId, (nodeId) => {
  previewPublisher.publishSelection(nodeId)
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
    draftOptions.value = []
  }
}

/** 未保存时弹确认框：resolve=放弃修改继续，reject=留在当前状态。 */
async function confirmDiscardChanges(): Promise<boolean> {
  if (!dirty.value) return true
  try {
    await ElMessageBox.confirm('当前有未保存的修改，继续将丢弃这些修改，确定？', '未保存提醒', {
      type: 'warning',
      confirmButtonText: '放弃修改并继续',
      cancelButtonText: '留在本页',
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
  if (mod && event.key.toLowerCase() === 'd') {
    if (typing) return
    event.preventDefault()
    if (selectedNodeId.value) duplicate(selectedNodeId.value)
    return
  }
  if ((event.key === 'Delete' || event.key === 'Backspace') && !typing && selectedNodeId.value) {
    event.preventDefault()
    remove(selectedNodeId.value)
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
  return typeof value === 'string' && /^#[0-9a-fA-F]{3,8}$/.test(value) ? value : '#000000'
}

function syncMetaDrafts(): void {
  pageKeyDraft.value = page.value?.pageKey ?? ''
  titleDraft.value = page.value?.pageMeta.title ?? ''
}

function onPickTemplate(templateKey: string): void {
  serverPageId.value = null
  serverVersion.value = null
  serverRevision.value = null
  editor.instantiateFromTemplate(templateKey)
  syncMetaDrafts()
  refreshSavedPoints()
  void refreshServerRevisions()
}

function onPageKeyChange(): void {
  const registration = findPageRoute(pageKeyDraft.value)
  if (!registration) {
    syncMetaDrafts()
    ElMessage.error('页面标识不在服务端路由注册表中，无法保存')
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

function selectRegion(regionId: string): void {
  selectedRegionId.value = regionId
}
function selectNode(regionId: string, nodeId: string): void {
  selectedRegionId.value = regionId
  selectedNodeId.value = nodeId
}

// ---------- 拖拽：树节点移动（move）+ 组件面板拖入插入（insert，落点即插入位置） ----------
const dragPayload = ref<{ kind: 'move' | 'insert'; value: string } | null>(null)
const dropHint = ref<{ kind: 'move' | 'insert'; regionId: string; beforeNodeId: string | null } | null>(null)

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
}
function onDragEnd(): void {
  dragPayload.value = null
  dropHint.value = null
}
function nextNodeIdOf(regionId: string, nodeId: string): string | null {
  const region = nodeSummaries.value.find((entry) => entry.id === regionId)
  if (!region) return null
  const index = region.nodes.findIndex((node) => node.id === nodeId)
  if (index < 0 || index + 1 >= region.nodes.length) return null
  return region.nodes[index + 1].id
}
function onNodeDragOver(event: DragEvent, regionId: string, nodeId: string): void {
  if (!dragPayload.value) return
  event.preventDefault()
  event.stopPropagation()
  if (event.dataTransfer) event.dataTransfer.dropEffect = dragPayload.value.kind === 'move' ? 'move' : 'copy'
  const rect = (event.currentTarget as HTMLElement).getBoundingClientRect()
  const after = event.clientY > rect.top + rect.height / 2
  dropHint.value = {
    kind: dragPayload.value.kind,
    regionId,
    beforeNodeId: after ? nextNodeIdOf(regionId, nodeId) : nodeId,
  }
}
function onRegionDragOver(event: DragEvent, regionId: string): void {
  if (!dragPayload.value) return
  event.preventDefault()
  if (event.dataTransfer) event.dataTransfer.dropEffect = dragPayload.value.kind === 'move' ? 'move' : 'copy'
  dropHint.value = { kind: dragPayload.value.kind, regionId, beforeNodeId: null }
}
function onDrop(event: DragEvent, regionId: string, beforeNodeId: string | null): void {
  event.preventDefault()
  // 只接受编辑器内部 dragstart 设置的负载；外部拖入的文本不做语义猜测
  const payload = dragPayload.value
  if (!payload) return
  if (payload.kind === 'insert') editor.addNode(payload.value, regionId, beforeNodeId)
  else moveNodeTo(payload.value, regionId, beforeNodeId)
  dragPayload.value = null
  dropHint.value = null
}

function insert(componentType: string): void {
  const result = editor.addNode(componentType)
  if (!result.ok) ElMessage.warning(result.message)
}
function move(nodeId: string, delta: -1 | 1): void {
  editor.moveNode(nodeId, delta)
}
function duplicate(nodeId: string): void {
  editor.duplicateNode(nodeId)
}
function remove(nodeId: string): void {
  editor.removeNode(nodeId)
}

const selectedManifest = computed(() => {
  const node = selectedNode.value
  if (!node) return null
  const resolution = resolveComponent(String(node.componentType), node.componentVersion)
  return resolution.status === 'ok' ? resolution.manifest : null
})

const propFields = computed(() => (selectedManifest.value ? propFieldDescriptors(selectedManifest.value) : []))

const EDITABLE_NUMBER_STYLE_KEYS = ['fontSize', 'width', 'height', 'borderRadius', 'borderWidth', 'opacity']
const EDITABLE_COLOR_STYLE_KEYS = ['color', 'backgroundColor', 'borderColor']
function isColorKey(key: string): boolean {
  return EDITABLE_COLOR_STYLE_KEYS.includes(key)
}
function colorSwatchOf(colorKey: string): string {
  return styleSwatch(colorKey)
}
const editableStyleKeys = computed(() => {
  if (!selectedManifest.value) return []
  const allowed = new Set(styleFieldKeys(selectedManifest.value))
  return [...EDITABLE_NUMBER_STYLE_KEYS, ...EDITABLE_COLOR_STYLE_KEYS].filter((k) => allowed.has(k))
})

function propOf(key: string): unknown {
  const props = selectedNode.value?.props as Record<string, unknown> | undefined
  return props?.[key]
}
function styleOf(key: string): unknown {
  const style = selectedNode.value?.style as Record<string, unknown> | undefined
  return style?.[key]
}
function setProp(key: string, value: unknown): void {
  if (selectedNodeId.value) editor.updateNodeProps(selectedNodeId.value, key, value)
}
function setStyle(key: string, value: unknown): void {
  if (selectedNodeId.value) editor.updateNodeStyle(selectedNodeId.value, key, value)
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
      [key]: `不是合法 JSON：${error instanceof Error ? error.message : '解析失败'}`,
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

watch(selectedNodeId, () => {
  jsonFieldErrors.value = {}
  jsonDrafts.value = {}
  assetPreviews.value = {}
  assetPicker.value = null
})

// ---------- 数组字段的结构化编辑（itemSchema 为扁平标量对象时替代 JSON 手写） ----------
function arrayItemsOf(key: string): Array<Record<string, unknown>> {
  const value = propOf(key)
  return Array.isArray(value) ? value as Array<Record<string, unknown>> : []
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

function setArrayItemValue(key: string, index: number, propKey: string, value: unknown): void {
  const items = arrayItemsOf(key)
  if (index < 0 || index >= items.length) return
  setProp(key, items.map((item, i) => (i === index ? { ...(item as Record<string, unknown>), [propKey]: value } : item)))
}

// ---------- 素材 ID 预览：换取签名下载地址做存在性验证与缩略图（素材库浏览需后端列表 API，另行立项） ----------
interface AssetPreviewState {
  status: 'loading' | 'ok' | 'error'
  url?: string
  error?: string
}
const assetPreviews = ref<Record<string, AssetPreviewState>>({})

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
  const id = String(itemValueOf(arrayItemsOf(fieldKey)[itemIndex], propKey) ?? '').trim()
  const cacheKey = assetPreviewKey(itemIndex, propKey)
  if (!id) {
    assetPreviews.value = { ...assetPreviews.value, [cacheKey]: { status: 'error', error: '先填写素材 ID 再预览' } }
    return
  }
  assetPreviews.value = { ...assetPreviews.value, [cacheKey]: { status: 'loading' } }
  try {
    const result = await getMediaDownloadUrl(id)
    const url = typeof result.url === 'string' ? result.url : ''
    if (!url) throw new Error('服务端未返回下载地址')
    assetPreviews.value = { ...assetPreviews.value, [cacheKey]: { status: 'ok', url } }
  } catch (error) {
    const record = error as { httpStatus?: unknown; status?: unknown }
    const httpStatus = typeof record.httpStatus === 'number'
      ? record.httpStatus
      : typeof record.status === 'number' ? record.status : undefined
    const reason = httpStatus === 404
      ? '素材不存在（404）'
      : httpStatus === 403 ? '无权访问该素材（403）' : '素材地址解析失败，请稍后重试'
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
}
const assetPicker = ref<AssetPickerState | null>(null)

function pickerOpenFor(fieldKey: string, itemIndex: number, propKey: string): boolean {
  const picker = assetPicker.value
  return !!picker && picker.fieldKey === fieldKey && picker.itemIndex === itemIndex && picker.propKey === propKey
}

async function onToggleAssetPicker(fieldKey: string, itemIndex: number, propKey: string): Promise<void> {
  if (pickerOpenFor(fieldKey, itemIndex, propKey)) {
    assetPicker.value = null
    return
  }
  assetPicker.value = { fieldKey, itemIndex, propKey, items: [], nextCursor: null, hasMore: false, loading: true, error: '' }
  await fetchAssetsPage('')
}

async function fetchAssetsPage(cursor: string): Promise<void> {
  const picker = assetPicker.value
  if (!picker) return
  picker.loading = true
  picker.error = ''
  try {
    const page = await listAdminMedia(cursor ? { cursor, limit: 20 } : { limit: 20 })
    picker.items = [...picker.items, ...((page.items ?? []).map((item) => ({
      id: String(item.id),
      mimeType: String(item.mimeType ?? ''),
      sizeBytes: Number(item.sizeBytes ?? 0),
      createdAt: String(item.createdAt ?? ''),
    })))]
    picker.nextCursor = page.nextCursor ?? null
    picker.hasMore = page.hasMore === true
  } catch {
    picker.error = '素材库载入失败，请稍后重试'
  } finally {
    picker.loading = false
  }
}

function onLoadMoreAssets(): void {
  const picker = assetPicker.value
  if (picker?.nextCursor) void fetchAssetsPage(picker.nextCursor)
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

// ---------- 事件与动作编排（表单由 action-registry 派生；约束以校验器为准） ----------
interface ActionEditState {
  purpose: 'bind' | 'edit'
  bindEvent?: string
  actionId: string | null
  actionType: string
  config: Record<string, unknown>
  paramsText: string
  paramsError: string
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

function actionDisplayName(actionId: string): string {
  const action = pageActions.value.find((a) => String(a.id) === actionId)
  if (!action) return `${actionId}（未定义）`
  const manifest = resolveActionType(String(action.actionType))
  return manifest.status === 'ok' ? `${manifest.manifest.displayName}（${actionId}）` : `${String(action.actionType)}（${actionId}）`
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
  return manifest.fields.filter((field) => !field.showForTargets || field.showForTargets.includes(target))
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
  if (edit.purpose === 'bind') return `新建动作并绑定事件 ${edit.bindEvent ?? ''}`
  return edit.actionId ? `编辑动作 ${edit.actionId}` : '新建页面动作'
})

function onStartBindEvent(): void {
  if (!selectedNodeId.value || !pendingEvent.value) return
  if (pendingMode.value === 'existing') {
    const result = bindNodeEvent(selectedNodeId.value, pendingEvent.value, { id: pendingExistingActionId.value })
    if (!result.ok) {
      ElMessage.warning(result.message)
      return
    }
    ElMessage.success(result.message)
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
}

function onActionTypeChange(actionType: string): void {
  const edit = actionEdit.value
  if (!edit) return
  const manifest = actionManifestOf(actionType)
  edit.actionType = actionType
  edit.config = { ...(manifest?.defaultConfig ?? {}) }
  edit.paramsText = '{}'
  edit.paramsError = ''
}

function setActionField(key: string, value: unknown): void {
  const edit = actionEdit.value
  if (!edit) return
  edit.config[key] = value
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
    ElMessage.warning('动作类型未登记')
    return
  }
  const config: Record<string, unknown> = { ...edit.config }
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
        if (typeof parsed !== 'object' || parsed === null || Array.isArray(parsed)) throw new Error('必须是对象')
        config.params = parsed
      } catch (error) {
        edit.paramsError = `params 不是合法 JSON 对象：${error instanceof Error ? error.message : '解析失败'}`
        return
      }
    }
  }

  if (edit.purpose === 'bind') {
    if (!selectedNodeId.value || !edit.bindEvent) return
    const result = bindNodeEvent(selectedNodeId.value, edit.bindEvent, { actionType: edit.actionType, config })
    if (!result.ok) {
      ElMessage.warning(result.message)
      return
    }
    ElMessage.success(result.message)
  } else {
    const result = upsertAction(edit.actionType, config, edit.actionId ?? undefined)
    if (!result.ok) {
      ElMessage.warning(result.message)
      return
    }
    ElMessage.success(result.message)
  }
  actionEdit.value = null
  pendingEvent.value = ''
  pendingExistingActionId.value = ''
}

function onDeleteAction(actionId: string): void {
  const result = removeAction(actionId)
  if (result.ok) ElMessage.success(result.message)
  else ElMessage.warning(result.message)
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

const bindingEligibleNodes = computed<EligibleBindingNode[]>(() => {
  const out: EligibleBindingNode[] = []
  for (const region of nodeSummaries.value) {
    for (const node of region.nodes) {
      const resolution = resolveComponent(node.componentType)
      if (resolution.status === 'ok' && resolution.manifest.dataBindingSchema) {
        out.push({ id: node.id, label: `${node.id}（${node.componentType}）` })
      }
    }
  }
  return out
})

function nodeLabel(nodeId: string): string {
  for (const region of nodeSummaries.value) {
    const node = region.nodes.find((n) => n.id === nodeId)
    if (node) return `${node.id}（${node.componentType}）`
  }
  return nodeId
}

function sourceDisplayName(sourceId: string): string {
  return findDataSource(sourceId)?.displayName ?? sourceId
}

const bindingSourceRegistration = computed(() => (bindingEdit.value ? findDataSource(bindingEdit.value.sourceId) : null))

const bindingMappingTargets = computed(() => {
  const edit = bindingEdit.value
  if (!edit?.targetNodeId) return []
  for (const region of nodeSummaries.value) {
    const node = region.nodes.find((n) => n.id === edit.targetNodeId)
    if (!node) continue
    const resolution = resolveComponent(node.componentType)
    return resolution.status === 'ok' ? [...(resolution.manifest.dataBindingSchema?.fieldMappingTargets ?? [])] : []
  }
  return []
})

const bindingEditHeading = computed(() => {
  const edit = bindingEdit.value
  if (!edit) return ''
  const exists = pageDataBindings.value.some((b) => String(b.targetNodeId) === edit.targetNodeId)
  return exists ? `编辑数据绑定：${nodeLabel(edit.targetNodeId)}` : '新建数据绑定'
})

function onCreateBinding(): void {
  const first = bindingEligibleNodes.value[0]
  if (!first) {
    ElMessage.warning('页面中没有支持数据绑定的组件')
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

function onBindingSourceChange(sourceId: string): void {
  if (bindingEdit.value) bindingEdit.value.sourceId = sourceId
}

function onRemoveBinding(targetNodeId: string): void {
  const result = removeDataBinding(targetNodeId)
  if (result.ok) ElMessage.success(result.message)
  else ElMessage.warning(result.message)
}

function onSaveBinding(): void {
  const edit = bindingEdit.value
  if (!edit) return
  const mappings = edit.mappings.filter((m) => m.from && m.to)
  const result = upsertDataBinding(edit.targetNodeId, edit.sourceId, mappings)
  if (!result.ok) {
    ElMessage.warning(result.message)
    return
  }
  ElMessage.success(result.message)
  bindingEdit.value = null
}

let previewTimer: ReturnType<typeof setTimeout> | undefined

function postPreviewState(): void {
  if (!page.value) return
  previewPublisher.publish(page.value, previewTheme.value, {
    pageBackground: previewTheme.value === 'dark' ? '#09090b' : '#f5f6fa',
    fontFamily: 'Inter, -apple-system, BlinkMacSystemFont, "Segoe UI", sans-serif',
  })
}

function schedulePreviewBroadcast(): void {
  if (previewTimer) clearTimeout(previewTimer)
  previewTimer = setTimeout(postPreviewState, 50)
}

function openH5Preview(): void {
  if (typeof window === 'undefined') return
  const path = '/editor-preview-v3'
  const joiner = path.includes('?') ? '&' : '?'
  previewWindow.value = window.open(`${path}${joiner}sourceId=${encodeURIComponent(previewSourceId)}`, 'feige-lowcode-v3-preview', 'popup,width=430,height=860,resizable=yes,scrollbars=yes')
  postPreviewState()
  window.setTimeout(postPreviewState, 250)
  window.setTimeout(postPreviewState, 800)
}

async function persistDraft(): Promise<{ pageId: string; revision: number; version: number }> {
  if (!page.value || saving.value) throw new Error('page is not ready')
  if (!selectedPageRoute.value) {
    ElMessage.error('页面标识未注册，不能保存')
    throw new Error('page route is not registered')
  }
  const reportNow = report.value
  if (reportNow.errors.length > 0) {
    ElMessage.error(`存在 ${reportNow.errors.length} 个校验错误，保存被阻断；请先处理校验面板`)
    throw new Error('schema validation failed')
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
    serverVersion.value = draft.version ?? draft.revision
    serverRevision.value = draft.revision
    markSaved()
    void refreshDraftOptions()
    void refreshServerRevisions()
    recordSavedPoint(draft.pageId, {
      revision: draft.revision,
      version: draft.version ?? draft.revision,
      savedAt: new Date().toISOString(),
      schema,
    })
    return { pageId: draft.pageId, revision: draft.revision, version: draft.version ?? draft.revision }
  } catch (error) {
    const errorRecord = error && typeof error === 'object' ? error as { httpStatus?: unknown; status?: unknown } : {}
    const status = typeof errorRecord.httpStatus === 'number'
      ? errorRecord.httpStatus
      : typeof errorRecord.status === 'number' ? errorRecord.status : undefined
    if (status === 409) {
      ElMessage.error('草稿版本冲突（409）：本地修改仍保留')
      // 提供一键重读：载入服务端最新 head 草稿（丢弃本地修改）；取消则留在当前状态手工处理
      try {
        await ElMessageBox.confirm('服务端已有更新的草稿版本。重新载入将丢弃本地修改，是否重读？', '版本冲突', {
          type: 'warning',
          confirmButtonText: '重读最新草稿',
          cancelButtonText: '保留本地修改',
        })
        if (serverPageId.value) await loadExistingDraft(serverPageId.value)
      } catch {
        // 保留本地修改，由用户自行合并或另存
      }
    } else if (!(error instanceof Error && (error.message === 'schema validation failed' || error.message === 'page route is not registered'))) ElMessage.error('草稿保存失败，请稍后重试')
    throw error
  } finally {
    saving.value = false
  }
}

async function saveDraft(): Promise<void> {
  if (!page.value || saving.value) return
  try {
    const draft = await persistDraft()
    ElMessage.success(`草稿已保存（revision ${draft.revision}）；发布请使用“保存并发布”或页面发布(V2)`)
  } catch {
    // persistDraft 已展示错误；保留本地修改供用户修复或重试。
  }
}

async function saveAndPublish(): Promise<void> {
  if (!page.value || saving.value) return
  try {
    const draft = await persistDraft()
    const receipt = await releasePage({
      pageId: draft.pageId,
      action: 'PUBLISH',
      targetVersion: draft.revision,
      expectedVersion: draft.version,
    })
    ElMessage.success(`发布已受理（revision ${receipt.revision}，状态 ${receipt.state}）；运行时将按发布事件切换`)
  } catch {
    // 草稿可能已经保存成功；发布失败时保留草稿，避免用户误以为内容丢失。
  }
}
async function loadExistingDraft(pageId: string): Promise<void> {
  loadingExisting.value = true
  try {
    const draft = await getPageDraft(pageId)
    if (!draft.schema) throw new Error('草稿响应缺少 schema')
    const loaded = editor.loadFromJson(draft.schema)
    if (!loaded.ok) throw new Error(loaded.message)
    serverPageId.value = draft.pageId
    serverVersion.value = draft.version ?? draft.revision
    serverRevision.value = draft.revision
    syncMetaDrafts()
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '页面草稿加载失败')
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
const AUTOSAVE_STORAGE_KEY = 'feige-lowcode-v3-autosave'
// ---------- 本地保存点：每次保存草稿留快照，可载回编辑器（append-only 模型下再存即新修订） ----------
const SAVED_POINTS_KEY = 'feige-lowcode-v3-saved-points'
const SAVED_POINTS_LIMIT = 10
interface SavedPoint {
  revision: number
  version: number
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
    window.localStorage.setItem(SAVED_POINTS_KEY, JSON.stringify(all))
  } catch {
    // 存储不可用时静默：保存点尽力而为
  }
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
    if (!draft.schema) throw new Error('修订响应缺少 schema')
    const loaded = editor.loadFromJson(draft.schema)
    if (!loaded.ok) throw new Error(loaded.message)
    // version 是当前模板头乐观锁：载回历史修订后再保存可干净地追加为新修订
    serverVersion.value = draft.version ?? draft.revision
    serverRevision.value = revision
    dirty.value = true
    syncMetaDrafts()
    ElMessage.success(`已载入修订 r${revision}，保存后将作为新修订`)
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '修订载入失败')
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
  ElMessage.success(`已载入保存点 r${point.revision}，保存后将作为新修订`)
}

interface AutosavePayload {
  schema: string
  serverPageId: string | null
  serverVersion: number | null
  serverRevision: number | null
  savedAt: string
}
const pendingRestore = ref<AutosavePayload | null>(null)
let autosaveTimer: ReturnType<typeof setTimeout> | undefined

function readAutosave(): AutosavePayload | null {
  try {
    const raw = window.localStorage.getItem(AUTOSAVE_STORAGE_KEY)
    if (!raw) return null
    const parsed = JSON.parse(raw) as Partial<AutosavePayload>
    if (typeof parsed.schema !== 'string' || parsed.schema.length === 0) return null
    return {
      schema: parsed.schema,
      serverPageId: typeof parsed.serverPageId === 'string' ? parsed.serverPageId : null,
      serverVersion: typeof parsed.serverVersion === 'number' ? parsed.serverVersion : null,
      serverRevision: typeof parsed.serverRevision === 'number' ? parsed.serverRevision : null,
      savedAt: typeof parsed.savedAt === 'string' ? parsed.savedAt : '',
    }
  } catch {
    return null
  }
}

function clearAutosave(): void {
  try {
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
  try {
    window.localStorage.setItem(AUTOSAVE_STORAGE_KEY, JSON.stringify({
      schema: editor.toJson(),
      serverPageId: serverPageId.value,
      serverVersion: serverVersion.value,
      serverRevision: serverRevision.value,
      savedAt: new Date().toISOString(),
    }))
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
  window.addEventListener('beforeunload', onBeforeUnload)
  previewChannel?.addEventListener('message', onChannelMessage)
  window.addEventListener('message', onEditorWindowMessage)
  void refreshDraftOptions()
  const pageId = typeof route.query.pageId === 'string' ? route.query.pageId.trim() : ''
  if (pageId) {
    void loadExistingDraft(pageId)
  } else {
    const autosave = readAutosave()
    if (autosave) pendingRestore.value = autosave
  }
})

onBeforeUnmount(() => {
  window.removeEventListener('keydown', onKeyDown)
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
})
</script>

<style>
.pe3 { display: flex; flex-direction: column; gap: 16px; padding: 16px; }
.pe3__hint { color: #909399; font-size: 12px; margin: 4px 0; }
.pe3__templates { display: flex; gap: 12px; }
.pe3__template-card { display: flex; flex-direction: column; gap: 8px; width: 240px; padding: 16px; border: 1px solid #dcdfe6; border-radius: 8px; background: #fff; cursor: pointer; text-align: left; }
.pe3__template-card:hover { border-color: #1677ff; }
.pe3__workspace { display: flex; flex-direction: column; gap: 12px; }
.pe3__toolbar { display: flex; align-items: center; gap: 12px; flex-wrap: wrap; }
.pe3__toolbar label { display: inline-flex; align-items: center; gap: 4px; font-size: 13px; }
.pe3__input { width: 140px; padding: 4px 8px; border: 1px solid #dcdfe6; border-radius: 4px; }
.pe3__route { min-width: 140px; padding: 4px 8px; color: #606266; background: #f5f7fa; border: 1px solid #dcdfe6; border-radius: 4px; }
.pe3__spacer { flex: 1; }
.pe3__meta { font-size: 12px; color: #606266; }
.pe3__dirty { color: #e6a23c; margin-left: 6px; font-style: normal; }
.pe3__preview-theme { display: inline-flex; align-items: center; gap: 4px; font-size: 12px; color: #606266; }
.pe3__preview-theme select { padding: 4px 6px; border: 1px solid #dcdfe6; border-radius: 4px; }
.pe3__primary { background: #1677ff; color: #fff; border: none; border-radius: 4px; padding: 6px 16px; cursor: pointer; }
.pe3__columns { display: grid; grid-template-columns: 260px 220px minmax(320px, 1fr) 340px; gap: 12px; align-items: start; }
.pe3__tree, .pe3__panel, .pe3__canvas, .pe3__props { border: 1px solid #ebeef5; border-radius: 8px; padding: 12px; background: #fff; }
.pe3__canvas { display: flex; flex-direction: column; gap: 6px; }
.pe3__canvas-head { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.pe3__canvas-head h3 { margin: 0; }
.pe3__canvas-head button { border: 1px solid #dcdfe6; border-radius: 4px; background: #fff; cursor: pointer; padding: 2px 8px; font-size: 12px; }
.pe3__canvas-frame { width: 100%; height: min(72vh, 900px); border: 1px solid #dcdfe6; border-radius: 6px; background: #f5f6fa; }
.pe3__restore { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; margin-bottom: 10px; padding: 10px 12px; border: 1px solid #f3d19e; border-radius: 6px; background: #fdf6ec; font-size: 13px; }
.pe3__restore button { border: 1px solid #dcdfe6; border-radius: 4px; background: #fff; cursor: pointer; padding: 4px 10px; }
.pe3__restore button[data-test='restore-accept'] { border-color: #1677ff; color: #1677ff; }
.pe3__region-row, .pe3__node-row { display: flex; justify-content: space-between; gap: 8px; padding: 4px 8px; border-radius: 4px; cursor: pointer; font-size: 13px; }
.pe3__region-row { background: #f5f7fa; margin-top: 6px; font-weight: 600; }
.pe3__node-row { margin: 2px 0 2px 16px; }
.is-selected { outline: 2px solid #1677ff; }
.pe3__node-row[draggable='true'] { cursor: grab; }
.pe3__node-row.is-drop-before { box-shadow: inset 0 2px 0 #1677ff; }
.pe3__region-row.is-drop-append { box-shadow: inset 0 -2px 0 #1677ff; }
.pe3__node-actions button { border: none; background: transparent; cursor: pointer; }
.pe3__panel-group h4 { margin: 8px 0 4px; font-size: 13px; }
.pe3__component-item { display: inline-flex; gap: 4px; align-items: center; margin: 2px 4px 2px 0; padding: 4px 10px; border: 1px solid #dcdfe6; border-radius: 4px; background: #fff; cursor: pointer; font-size: 12px; }
.pe3__component-item:hover { border-color: #1677ff; }
.pe3__component-item em { font-style: normal; color: #e6a23c; }
.pe3__field { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; margin: 4px 0; font-size: 13px; }
.pe3__field label { width: 130px; color: #606266; }
.pe3__field em { font-style: normal; color: #f56c6c; margin-left: 4px; }
.pe3__field-help { color: #909399; cursor: help; text-decoration: none; font-size: 11px; margin-left: 2px; border: 1px solid #dcdfe6; border-radius: 50%; width: 14px; height: 14px; display: inline-flex; align-items: center; justify-content: center; }
.pe3__field input[type='text'], .pe3__field input[type='number'] { flex: 1; padding: 4px 8px; border: 1px solid #dcdfe6; border-radius: 4px; }
.pe3__field select { flex: 1; padding: 4px; }
.pe3__field textarea.pe3__json { flex: 1 100%; min-height: 72px; padding: 6px 8px; border: 1px solid #dcdfe6; border-radius: 4px; font: 12px/1.5 ui-monospace, SFMono-Regular, Consolas, monospace; resize: vertical; }
.pe3__field-error { flex: 1 100%; margin: 0; color: #f56c6c; font-size: 12px; }
.pe3__array { flex: 1 100%; display: flex; flex-direction: column; gap: 4px; }
.pe3__array-row { display: flex; align-items: flex-end; gap: 6px; padding: 4px 6px; border: 1px solid #ebeef5; border-radius: 4px; }
.pe3__array-index { color: #909399; font-size: 12px; align-self: center; }
.pe3__array-cell { display: flex; flex-direction: column; gap: 2px; flex: 1; min-width: 0; }
.pe3__array-cell label { font-size: 11px; color: #606266; }
.pe3__array-cell em { font-style: normal; color: #f56c6c; margin-left: 2px; }
.pe3__array-cell input { width: 100%; padding: 3px 6px; border: 1px solid #dcdfe6; border-radius: 4px; box-sizing: border-box; }
.pe3__array-actions { display: flex; gap: 2px; }
.pe3__array-actions button { border: none; background: transparent; cursor: pointer; }
.pe3__array-add { align-self: flex-start; border: 1px dashed #dcdfe6; border-radius: 4px; background: #fff; cursor: pointer; padding: 4px 10px; font-size: 12px; }
.pe3__array-add:disabled { cursor: not-allowed; color: #c0c4cc; }
.pe3__event-row { display: flex; align-items: center; gap: 8px; margin: 3px 0; padding: 4px 6px; border: 1px solid #ebeef5; border-radius: 4px; font-size: 12px; }
.pe3__event-name { font-weight: 600; }
.pe3__event-target { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; color: #606266; }
.pe3__event-row button { border: 1px solid #dcdfe6; border-radius: 4px; background: #fff; cursor: pointer; padding: 2px 8px; font-size: 12px; }
.pe3__event-add { display: flex; flex-wrap: wrap; gap: 6px; margin-top: 6px; }
.pe3__event-add select { flex: 1; min-width: 0; padding: 3px 4px; border: 1px solid #dcdfe6; border-radius: 4px; font-size: 12px; }
.pe3__event-add button { border: 1px solid #1677ff; color: #1677ff; border-radius: 4px; background: #fff; cursor: pointer; padding: 3px 10px; font-size: 12px; }
.pe3__event-add button:disabled { cursor: not-allowed; border-color: #dcdfe6; color: #c0c4cc; }
.pe3__action-editor { margin-top: 8px; padding: 10px; border: 1px solid #d9ecff; border-radius: 6px; background: #f6fafe; }
.pe3__action-editor h4 { margin: 0 0 6px; font-size: 13px; }
.pe3__action-actions { display: flex; gap: 8px; margin-top: 8px; }
.pe3__action-actions button { border-radius: 4px; cursor: pointer; padding: 5px 14px; font-size: 12px; border: 1px solid #dcdfe6; background: #fff; }
.pe3__asset-line { display: flex; align-items: center; gap: 6px; margin-top: 3px; }
.pe3__asset-line button { border: 1px solid #dcdfe6; border-radius: 4px; background: #fff; cursor: pointer; padding: 2px 8px; font-size: 11px; }
.pe3__asset-thumb { width: 40px; height: 40px; object-fit: cover; border: 1px solid #ebeef5; border-radius: 4px; }
.pe3__asset-picker { flex: 1 100%; display: flex; flex-direction: column; gap: 3px; margin-top: 4px; padding: 6px; border: 1px solid #ebeef5; border-radius: 4px; max-height: 220px; overflow: auto; }
.pe3__asset-option { display: flex; justify-content: space-between; gap: 6px; border: 1px solid #dcdfe6; background: #fff; border-radius: 4px; padding: 3px 8px; cursor: pointer; font-size: 12px; text-align: left; }
.pe3__asset-option:hover { border-color: #1677ff; }
.pe3__asset-option-id { font-family: ui-monospace, SFMono-Regular, Consolas, monospace; }
.pe3__asset-option-meta { color: #909399; }
.pe3__binding-mapping { display: flex; align-items: center; gap: 6px; margin: 3px 0; }
.pe3__binding-mapping select { flex: 1; min-width: 0; padding: 3px 4px; border: 1px solid #dcdfe6; border-radius: 4px; font-size: 12px; }
.pe3__binding-mapping button { border: none; background: transparent; cursor: pointer; }
.pe3__binding-arrow { color: #909399; }
.pe3__color { width: 40px; height: 28px; padding: 0 2px; border: 1px solid #dcdfe6; border-radius: 4px; background: none; flex: none; }
.pe3__shortcut-hint { color: #909399; font-size: 11px; margin: 6px 0 0; }
.pe3__issues { list-style: none; margin: 0; padding: 0; max-height: 260px; overflow: auto; }
.pe3__issue { font-size: 12px; padding: 4px 6px; border-radius: 4px; margin: 2px 0; }
.pe3__issue--error { background: #fef0f0; color: #c45656; }
.pe3__issue--warn { background: #fdf6ec; color: #b88230; }
</style>
