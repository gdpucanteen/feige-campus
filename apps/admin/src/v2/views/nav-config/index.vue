<template>
  <div class="v2-nav-config">
    <el-card>
      <template #header>
        <div class="v2-nav-config__bar">
          <span class="v2-nav-config__title">{{ t('admin.v2.navConfig.title') }}</span>
          <el-tag v-if="form" size="small">{{ t('admin.v2.navConfig.version') }} {{ version }}</el-tag>
          <span v-if="dirty" class="v2-nav-config__dirty">{{ t('admin.v2.navConfig.dirty') }}</span>
          <span v-if="loaded?.updatedAt" class="v2-nav-config__meta">
            {{ t('admin.v2.navConfig.lastSaved') }}: {{ loaded.updatedBy || '-' }} · {{ formatRfc3339(loaded.updatedAt) }}
          </span>
          <el-button :disabled="loading" @click="load">{{ t('admin.v2.navConfig.refresh') }}</el-button>
        </div>
      </template>

      <el-alert type="info" :closable="false" class="v2-nav-config__note"
                :title="t('admin.v2.navConfig.note')" />

      <!-- 加载失败：给出可见的错误块与重试，不留一个只有页头的空壳（运营会以为"没地方选"） -->
      <div v-if="!form && loadError" class="v2-nav-config__loadfail" data-test="nav-config-loadfail">
        <div class="v2-nav-config__loadfail-text">
          <strong>{{ t('admin.v2.navConfig.loadFailTitle') }}</strong>
          <p class="v2-nav-config__hint">{{ t('admin.v2.navConfig.loadFailHint') }}</p>
          <p class="v2-nav-config__hint">{{ loadError }}</p>
        </div>
        <el-button type="primary" plain :loading="loading" @click="load">
          {{ t('admin.v2.navConfig.retry') }}
        </el-button>
      </div>
      <div v-if="form" class="v2-nav-config__layout">
        <div class="v2-nav-config__editor">
          <!-- 全站界面风格（2026-11-30）：默认皮肤 / 强制模式 / 底栏跟随，与底栏配置同一次乐观锁保存。 -->
          <div class="v2-nav-config__skins" data-test="nav-skin-policy">
            <div class="v2-nav-config__styles-head">
              <div>
                <h4 class="v2-nav-config__group">全站界面风格</h4>
                <p class="v2-nav-config__hint">
                  默认皮肤只影响尚未自行选择的用户；强制统一会覆盖所有人的选择，用户端设置页置灰。
                  「底栏跟随皮肤」打开后，底栏背景/选中色/分隔线改用皮肤色板；关闭则沿用下方底栏自己的配色。
                </p>
              </div>
            </div>
            <div class="v2-nav-config__skin-grid">
              <button v-for="skin in SKIN_OPTIONS" :key="skin.id" type="button"
                      class="v2-nav-config__skin-card"
                      :class="{ 'is-active': form.skinPolicy.skin === skin.id }"
                      :data-skin="skin.id"
                      @click="form.skinPolicy.skin = skin.id">
                <span class="v2-nav-config__skin-preview" :style="{ background: skin.bg, borderColor: skin.ink + '33' }">
                  <i :style="{ background: skin.ink }" />
                  <i :style="{ background: skin.ink }" class="is-short" />
                  <b :style="{ background: skin.accent }" />
                </span>
                <span class="v2-nav-config__skin-meta">
                  <strong>{{ skin.label }}</strong>
                  <small>{{ skin.desc }}</small>
                </span>
              </button>
            </div>
            <div class="v2-nav-config__skin-policy">
              <div class="v2-nav-config__skin-policy-item">
                <span class="v2-nav-config__material-title">用户能否自选</span>
                <el-radio-group v-model="form.skinPolicy.policy" data-test="nav-skin-mode">
                  <el-radio-button value="USER_CHOICE">允许自选（默认）</el-radio-button>
                  <el-radio-button value="FORCED">强制统一</el-radio-button>
                </el-radio-group>
              </div>
              <div class="v2-nav-config__skin-policy-item">
                <span class="v2-nav-config__material-title">底栏跟随皮肤</span>
                <el-switch v-model="form.skinPolicy.tabBarFollowSkin" data-test="nav-skin-follow" />
                <span class="v2-nav-config__material-state" :class="{ 'is-on': form.skinPolicy.tabBarFollowSkin }">
                  {{ form.skinPolicy.tabBarFollowSkin ? '跟随：底栏换用皮肤色板' : '不跟随：底栏用下方自己的配色' }}
                </span>
              </div>
            </div>
          </div>

          <!-- 整栏风格：先选普通/液态，再选一套，再改颜色/材质。槽位的页面、图标、文案不跟着变。 -->
          <div class="v2-nav-config__styles" data-test="nav-style-presets">
            <div class="v2-nav-config__styles-head">
              <div>
                <h4 class="v2-nav-config__group">{{ '底栏材质与风格' }}</h4>
                <p class="v2-nav-config__hint">{{ '液态玻璃是单独开关：关掉就是普通实底，没有模糊、折射、高光与悬浮；打开后才有半透明玻璃质感。' }}</p>
              </div>
            </div>

            <div class="v2-nav-config__material">
              <div class="v2-nav-config__material-main">
                <span class="v2-nav-config__material-title">{{ '液态玻璃' }}</span>
                <el-switch v-model="liquidEnabled" data-test="nav-liquid-switch" />
                <span class="v2-nav-config__material-state" :class="{ 'is-on': liquidEnabled }">
                  {{ liquidEnabled ? '开：半透明 + 模糊 + 折射 + 高光' : '关：普通实底，无模糊/折射/高光' }}
                </span>
              </div>
              <p class="v2-nav-config__hint">
                {{ '液态玻璃只在 H5 生效；微信小程序原生底栏按普通实底渲染。普通模式在 H5 为贴底通栏，液态模式为悬浮胶囊。' }}
              </p>
            </div>

            <div v-if="liquidEnabled" class="v2-nav-config__glass-quick" data-test="nav-glass-quick">
              <div class="v2-nav-config__glass-quick-head">
                <strong>{{ '液态快捷调参' }}</strong>
                <span class="v2-nav-config__hint">{{ '先在这里调手感；下面的「全局样式」还有完整参数。' }}</span>
              </div>
              <div class="v2-nav-config__glass-quick-grid">
                <label v-for="ctl in GLASS_QUICK" :key="ctl.key" class="v2-nav-config__glass-quick-item">
                  <span>{{ ctl.label }} <b>{{ glassNumber(ctl.key) }}{{ ctl.unit }}</b></span>
                  <input type="range" :min="ctl.min" :max="ctl.max" :step="ctl.step"
                         :value="glassNumber(ctl.key)" @input="onQuickGlassInput(ctl.key, $event)" />
                  <small>{{ ctl.hint }}</small>
                </label>
              </div>
            </div>

            <div class="v2-nav-config__base-lib">
              <div>
                <strong>基础底栏模板库（{{ NAV_BASE_TEMPLATES.length }} 套）</strong>
                <span class="v2-nav-config__hint">只留原生白底和原生夜间；颜色、液态参数、选中态形状和图标都按当前配置自己改。</span>
              </div>
              <el-button type="primary" plain @click="openTemplatePicker">打开模板库</el-button>
            </div>

            <div v-for="group in STYLE_GROUPS" v-show="group.presets.length" :key="group.key" class="v2-nav-config__style-section">
              <div class="v2-nav-config__style-section-head">
                <strong>{{ group.title }}</strong>
                <span class="v2-nav-config__hint">{{ group.hint }}</span>
              </div>
              <div class="v2-nav-config__style-grid">
                <button v-for="preset in group.presets" :key="preset.key" type="button"
                        class="v2-nav-config__style-card" :class="{ 'is-active': stylePresetActive(preset) }"
                        :data-preset="preset.key" @click="applyStylePreset(preset)">
                  <div class="v2-nav-config__style-mini" :style="stylePreviewBar(preset)">
                    <span v-for="(item, index) in form.items" :key="item.key" class="v2-nav-config__style-mini-item"
                          :class="{ 'is-active': index === 0, 'is-raised': item.raised }"
                          :style="index === 0 ? stylePreviewActive(preset) : undefined">
                      <span class="v2-nav-config__style-dot"
                            :style="stylePreviewIcon(item, preset, index === 0)" />
                      <span v-if="item.labelVisible !== false" class="v2-nav-config__style-label"
                            :style="{ color: index === 0 ? preset.selectedColor : preset.color }">{{ item.label || '•' }}</span>
                    </span>
                  </div>
                  <div class="v2-nav-config__style-name-row">
                    <strong class="v2-nav-config__style-name">{{ preset.name }}</strong>
                    <em class="v2-nav-config__style-mode">{{ preset.mode === 'solid' ? '普通' : '液态' }}</em>
                  </div>
                  <small class="v2-nav-config__style-desc">{{ preset.description }}</small>
                </button>
              </div>
            </div>

            <div class="v2-nav-config__menu-presets">
              <span class="v2-nav-config__menu-presets-title">{{ '菜单组合（替换 5 个槽位）' }}</span>
              <button v-for="menu in NAV_MENU_PRESETS" :key="menu.key" type="button"
                      class="v2-nav-config__menu-preset" :data-menu-preset="menu.key"
                      @click="applyMenuPreset(menu)">
                <strong>{{ menu.name }}</strong>
                <small>{{ menu.description }}</small>
              </button>
            </div>
          </div>

          <h4 class="v2-nav-config__group">{{ t('admin.v2.navConfig.global') }}</h4>
          <el-form label-width="150px" class="v2-nav-config__form">
            <el-form-item :label="t('admin.v2.navConfig.labelBackground')">
              <el-color-picker v-model="form.backgroundColor" />
            </el-form-item>
            <el-form-item :label="t('admin.v2.navConfig.labelColor')">
              <el-color-picker v-model="form.color" />
            </el-form-item>
            <el-form-item :label="t('admin.v2.navConfig.labelSelectedColor')">
              <el-color-picker v-model="form.selectedColor" />
            </el-form-item>
            <el-form-item :label="t('admin.v2.navConfig.labelHeight')">
              <div class="v2-nav-config__row">
                <el-slider v-model="form.height" :min="80" :max="220" :step="4" show-input class="v2-nav-config__slider" />
                <span class="v2-nav-config__hint">{{ t('admin.v2.navConfig.heightUnit') }}</span>
              </div>
            </el-form-item>
            <el-form-item :label="t('admin.v2.navConfig.labelBorderStyle')">
              <el-radio-group v-model="form.borderStyle">
                <el-radio value="black">{{ t('admin.v2.navConfig.borderStyleBlack') }}</el-radio>
                <el-radio value="white">{{ t('admin.v2.navConfig.borderStyleWhite') }}</el-radio>
                <el-radio value="none">{{ t('admin.v2.navConfig.borderStyleNone') }}</el-radio>
              </el-radio-group>
            </el-form-item>
            <el-form-item :label="t('admin.v2.navConfig.labelBorderWidth')">
              <div class="v2-nav-config__row">
                <el-slider v-model="form.borderWidth" :min="0" :max="16" :step="1" show-input
                           class="v2-nav-config__slider" :disabled="form.borderStyle === 'none'" />
                <span class="v2-nav-config__hint">{{ t('admin.v2.navConfig.borderWidthUnit') }}</span>
              </div>
            </el-form-item>
            <el-form-item :label="t('admin.v2.navConfig.labelBorderLineStyle')">
              <el-radio-group v-model="form.borderLineStyle" :disabled="form.borderStyle === 'none'">
                <el-radio value="solid">{{ t('admin.v2.navConfig.borderLineSolid') }}</el-radio>
                <el-radio value="dashed">{{ t('admin.v2.navConfig.borderLineDashed') }}</el-radio>
                <el-radio value="dotted">{{ t('admin.v2.navConfig.borderLineDotted') }}</el-radio>
              </el-radio-group>
            </el-form-item>
            <el-form-item :label="t('admin.v2.navConfig.labelBorderColor')">
              <div class="v2-nav-config__row">
                <el-input v-model="form.borderColor" maxlength="7" clearable style="width: 180px"
                          :placeholder="t('admin.v2.navConfig.borderColorPlaceholder')"
                          :disabled="form.borderStyle === 'none'" />
                <span v-if="form.borderColor && !colorError(form.borderColor)" class="v2-nav-config__swatch"
                      :style="{ background: form.borderColor }" />
              </div>
            </el-form-item>
          </el-form>

          <!-- 共用布局：关掉液态后仍然生效，不能藏在“液态玻璃”分组下面。 -->
          <template v-for="group in LAYOUT_GROUPS" :key="group.title">
            <h4 class="v2-nav-config__group">{{ group.title }}</h4>
            <p class="v2-nav-config__hint v2-nav-config__group-hint">{{ group.hint }}</p>
            <el-form label-width="150px" class="v2-nav-config__form">
              <el-form-item v-for="sw in group.switches" :key="`lsw-${sw.key}`" :label="sw.label">
                <el-switch :model-value="glassBool(sw.key)" @update:model-value="(v: boolean) => setGlassBool(sw.key, v)" />
                <span v-if="sw.key === 'labelVisible'" class="v2-nav-config__hint">
                  关闭后所有槽位都不显示文字；开启时再到下面单槽关闭
                </span>
              </el-form-item>
              <el-form-item v-for="field in group.colors" :key="`lc-${field.key}`" :label="field.label">
                <div class="v2-nav-config__row">
                  <el-color-picker :model-value="glassColor(field.key)"
                                   @update:model-value="(v: string | null) => setGlassColor(field.key, v)" />
                  <span class="v2-nav-config__swatch" :style="{ background: glassColor(field.key) }" />
                  <span class="v2-nav-config__hint">{{ glassColor(field.key) }}</span>
                </div>
              </el-form-item>
              <el-form-item v-for="field in group.numbers" :key="`ln-${field.key}`" :label="field.label">
                <div class="v2-nav-config__row">
                  <el-slider :model-value="glassNumber(field.key)" :min="field.min" :max="field.max"
                             :step="field.step" show-input class="v2-nav-config__slider"
                             @update:model-value="(v: number | number[]) => setGlassNumber(field.key, v)" />
                  <span class="v2-nav-config__hint">{{ field.unit }}</span>
                </div>
              </el-form-item>
            </el-form>
          </template>

          <div v-if="!glassBool('enabled')" class="v2-nav-config__glass-off" data-test="nav-glass-off">
            液态玻璃已关闭：当前按普通实底渲染，不启用模糊、折射、高光和深色玻璃材质。需要液态效果时，打开上方「液态玻璃」开关，这里才会出现材质参数。
          </div>
          <!-- 液态玻璃全维度：材质 / 尺寸 / 边框光影 / 选中与发布 / 深色，全部受控数值与色板 -->
          <template v-for="group in (glassBool('enabled') ? GLASS_GROUPS : [])" :key="group.title">
            <h4 class="v2-nav-config__group">{{ t(group.title) }}</h4>
            <p class="v2-nav-config__hint v2-nav-config__group-hint">{{ t(group.hint) }}</p>
            <el-form label-width="150px" class="v2-nav-config__form">
              <el-form-item v-for="sw in group.switches" :key="`sw-${sw.key}`" :label="t(sw.label)">
                <el-switch :model-value="glassBool(sw.key)" @update:model-value="(v: boolean) => setGlassBool(sw.key, v)" />
              </el-form-item>
              <el-form-item v-for="field in group.colors" :key="`c-${field.key}`" :label="t(field.label)">
                <div class="v2-nav-config__row">
                  <el-color-picker :model-value="glassColor(field.key)"
                                   @update:model-value="(v: string | null) => setGlassColor(field.key, v)" />
                  <span class="v2-nav-config__swatch" :style="{ background: glassColor(field.key) }" />
                  <span class="v2-nav-config__hint">{{ glassColor(field.key) }}</span>
                </div>
              </el-form-item>
              <el-form-item v-for="field in group.numbers" :key="`n-${field.key}`" :label="t(field.label)">
                <div class="v2-nav-config__row">
                  <el-slider :model-value="glassNumber(field.key)" :min="field.min" :max="field.max"
                             :step="field.step" show-input class="v2-nav-config__slider"
                             @update:model-value="(v: number | number[]) => setGlassNumber(field.key, v)" />
                  <span class="v2-nav-config__hint">{{ field.unit }}</span>
                </div>
              </el-form-item>
            </el-form>
          </template>

          <h4 class="v2-nav-config__group">
            {{ t('admin.v2.navConfig.slots') }}（{{ form.items.length }}/5 · {{ t('admin.v2.navConfig.maxSlots') }}）
          </h4>
          <div class="v2-nav-config__slots">
            <el-card v-for="(item, index) in form.items" :key="item.key" class="v2-nav-config__slot"
                     :class="{ 'v2-nav-config__slot--error': slotError(index) }">
              <div class="v2-nav-config__slot-head">
                <span class="v2-nav-config__slot-index">{{ index + 1 }}</span>
                <span class="v2-nav-config__slot-title">{{ item.label || (item.raised ? '发布键' : item.key) }}</span>
                <el-button-group>
                  <el-button size="small" :disabled="index === 0" @click="moveSlot(index, -1)">↑</el-button>
                  <el-button size="small" :disabled="index === form.items.length - 1" @click="moveSlot(index, 1)">↓</el-button>
                  <el-button size="small" @click="resetSlotStyle(index)">重置样式</el-button>
                  <el-button size="small" type="danger" plain @click="removeSlot(index)">{{ t('admin.v2.navConfig.removeSlot') }}</el-button>
                </el-button-group>
              </div>
              <!-- 每栏独立图标：不用点弹窗也能直接选内置图标；选中态可以选另一枚，完全逐项自定义。 -->
              <div class="v2-nav-config__slot-icon-quick" :data-slot-icon-quick="item.key">
                <div class="v2-nav-config__slot-icon-row">
                  <span class="v2-nav-config__slot-icon-label">{{ '未选中图标' }}</span>
                  <button v-for="ic in BUILTIN_NAV_ICONS" :key="`i-${ic.key}`" type="button"
                          class="v2-nav-config__slot-icon-btn" :class="{ 'is-active': item.icon === ic.key }"
                          :title="ic.label" :style="{ backgroundImage: builtinIconDataUri(ic.key, item.icon === ic.key ? form.selectedColor : form.color) }"
                          @click="setItemBuiltinIcon(index, 'icon', ic.key)" />
                  <button type="button" class="v2-nav-config__slot-icon-more" @click="openPicker(index, 'icon', 'library')">
                    {{ item.icon.startsWith('media:') ? '已上传✓' : '上传/素材' }}
                  </button>
                </div>
                <div class="v2-nav-config__slot-icon-row">
                  <span class="v2-nav-config__slot-icon-label">{{ '选中图标' }}</span>
                  <button v-for="ic in BUILTIN_NAV_ICONS" :key="`s-${ic.key}`" type="button"
                          class="v2-nav-config__slot-icon-btn" :class="{ 'is-active': !item.useSameSelectedIcon && item.selectedIcon === ic.key }"
                          :title="ic.label" :style="{ backgroundImage: builtinIconDataUri(ic.key, form.selectedColor) }"
                          @click="setItemBuiltinIcon(index, 'selectedIcon', ic.key)" />
                  <button type="button" class="v2-nav-config__slot-icon-more" @click="openPicker(index, 'selectedIcon', 'library')">
                    {{ item.useSameSelectedIcon ? '上传选中图' : '更换选中图' }}
                  </button>
                  <span class="v2-nav-config__hint">{{ item.useSameSelectedIcon ? '当前与未选中相同' : '已启用独立选中图标' }}</span>
                </div>
                <p class="v2-nav-config__slot-upload-hint">
                  图标库：PNG/JPG/WebP，单边 64–512 px，≤ 2 MB；未选中/选中可各传一张，建议正方形透明底。
                </p>
              </div>
              <el-form label-width="118px" label-position="left" class="v2-nav-config__slot-form">
                <el-form-item :label="t('admin.v2.navConfig.itemLabel')">
                  <el-input v-model="item.label" maxlength="8" show-word-limit />
                </el-form-item>
                <el-form-item :label="t('admin.v2.navConfig.itemKey')">
                  <div class="v2-nav-config__keyrow">
                    <el-select v-model="item.key" filterable allow-create default-first-option
                               class="v2-nav-config__key"
                               :placeholder="t('admin.v2.navConfig.presetHint')"
                               @change="applyPresetByKey(index, $event)">
                      <el-option v-for="p in NAV_ITEM_PRESETS" :key="p.key"
                                 :label="`${p.label || t('admin.v2.navConfig.presetNoLabel')}（${p.key}）`"
                                 :value="p.key" />
                    </el-select>

                  </div>
                  <div class="v2-nav-config__hint v2-nav-config__keyhint" :title="t('admin.v2.navConfig.presetKeyHint')">{{ t('admin.v2.navConfig.presetKeyHint') }}</div>
                  <span v-if="keyError(item)" class="v2-nav-config__err">{{ keyError(item) }}</span>
                </el-form-item>
                <el-form-item :label="t('admin.v2.navConfig.itemIcon')">
                  <div class="v2-nav-config__row">
                    <div class="v2-nav-config__icon-preview" :style="iconBg(item, false)" :title="iconPreviewTitle(item, false)"></div>
                    <el-button size="small" @click="openPicker(index, 'icon')">{{ t('admin.v2.navConfig.iconPickerTitle') }}</el-button>
                  </div>
                </el-form-item>
                <el-form-item :label="t('admin.v2.navConfig.itemSelectedIcon')">
                  <div class="v2-nav-config__row">
                    <el-switch v-model="item.useSameSelectedIcon" />
                    <span class="v2-nav-config__hint">{{ t('admin.v2.navConfig.sameAsIcon') }}</span>
                    <template v-if="!item.useSameSelectedIcon">
                      <div class="v2-nav-config__icon-preview" :style="iconBg(item, true)" :title="iconPreviewTitle(item, true)"></div>
                      <el-button size="small" @click="openPicker(index, 'selectedIcon')">{{ t('admin.v2.navConfig.iconPickerTitle') }}</el-button>
                    </template>
                  </div>
                </el-form-item>
                <el-form-item :label="t('admin.v2.navConfig.iconSize')">
                  <div class="v2-nav-config__row">
                    <el-slider v-model="item.iconSize" :min="20" :max="96" :step="4" show-input class="v2-nav-config__slider" />
                    <span class="v2-nav-config__hint">{{ t('admin.v2.navConfig.iconSizeUnit') }}</span>
                  </div>
                </el-form-item>
                <el-form-item :label="t('admin.v2.navConfig.itemSelectedIconSize')">
                  <div class="v2-nav-config__row">
                    <el-slider v-model="item.selectedIconSize" :min="0" :max="96" :step="4" show-input
                               class="v2-nav-config__slider" data-test="nav-item-selected-icon-size" />
                    <span class="v2-nav-config__hint">{{ t('admin.v2.navConfig.itemSelectedIconSizeHint') }}</span>
                  </div>
                </el-form-item>
                <el-form-item :label="t('admin.v2.navConfig.itemColor')">
                  <el-color-picker v-model="item.color" @change="markColorExplicit(index, 'color')" />
                  <span class="v2-nav-config__hint">（{{ t('admin.v2.navConfig.labelColor') }}）</span>
                </el-form-item>
                <el-form-item :label="t('admin.v2.navConfig.itemSelectedColor')">
                  <el-color-picker v-model="item.selectedColor" @change="markColorExplicit(index, 'selectedColor')" />
                  <span class="v2-nav-config__hint">（{{ t('admin.v2.navConfig.labelSelectedColor') }}）</span>
                </el-form-item>
                <el-form-item :label="t('admin.v2.navConfig.itemPath')">
                  <el-select v-model="item.path" filterable class="v2-nav-config__path">
                    <el-option-group v-for="group in pageGroups" :key="group" :label="group">
                      <el-option v-for="page in NAV_PAGE_REGISTRY.filter((p) => p.group === group)" :key="page.path"
                                 :label="page.label" :value="page.path" />
                    </el-option-group>
                  </el-select>
                  <div class="v2-nav-config__hint v2-nav-config__pathhint" :title="item.path">{{ item.path }}</div>
                  <span v-if="pathError(item)" class="v2-nav-config__err">{{ pathError(item) }}</span>
                </el-form-item>
                <el-form-item :label="t('admin.v2.navConfig.itemRaised')">
                  <el-switch v-model="item.raised" />
                </el-form-item>
                <el-form-item v-if="item.badge === 'unread'" :label="t('admin.v2.navConfig.itemBadgeColor')">
                  <div class="v2-nav-config__row">
                    <el-color-picker v-model="item.badgeColor" data-test="nav-item-badge-color" />
                    <el-button size="small" :disabled="!item.badgeColor" @click="item.badgeColor = ''">
                      {{ t('admin.v2.navConfig.followGlobalBadgeColor') }}
                    </el-button>
                    <span class="v2-nav-config__hint">{{ t('admin.v2.navConfig.itemBadgeColorHint') }}</span>
                  </div>
                </el-form-item>
                <el-form-item v-if="item.badge === 'unread'" :label="t('admin.v2.navConfig.itemBadgeSize')">
                  <div class="v2-nav-config__row">
                    <el-slider v-model="item.badgeSize" :min="0" :max="28" :step="1" show-input
                               class="v2-nav-config__slider" data-test="nav-item-badge-size" />
                    <span class="v2-nav-config__hint">{{ t('admin.v2.navConfig.itemBadgeSizeHint') }}</span>
                  </div>
                </el-form-item>
                <el-form-item v-if="!item.raised" :label="t('admin.v2.navConfig.itemLabelVisible')">
                  <div class="v2-nav-config__row">
                    <el-switch v-model="item.labelVisible" />
                    <span class="v2-nav-config__hint">全局总开关关闭时全部隐藏；开启后可在这里单独关</span>
                  </div>
                </el-form-item>
                <el-form-item v-if="!item.raised" :label="t('admin.v2.navConfig.itemLabelFontSize')">
                  <div class="v2-nav-config__row">
                    <el-slider v-model="item.labelFontSize" :min="0" :max="40" :step="1" show-input
                               class="v2-nav-config__slider" />
                    <span class="v2-nav-config__hint">{{ t('admin.v2.navConfig.itemLabelFontSizeHint') }}</span>
                  </div>
                </el-form-item>
                <el-form-item v-if="!item.raised" :label="t('admin.v2.navConfig.itemSlotWidth')">
                  <div class="v2-nav-config__row">
                    <el-slider v-model="item.slotWidth" :min="0" :max="180" :step="4" show-input
                               class="v2-nav-config__slider" />
                    <span class="v2-nav-config__hint">{{ t('admin.v2.navConfig.itemSlotWidthHint') }}</span>
                  </div>
                </el-form-item>
                <el-form-item v-if="!item.raised" label="选中态样式">
                  <el-select v-model="item.activeStyle" style="width: 180px" data-test="nav-item-active-style">
                    <el-option label="跟随整栏材质" value="inherit" />
                    <el-option label="下划线" value="underline" />
                    <el-option label="胶囊底" value="pill" />
                    <el-option label="光晕" value="glow" />
                    <el-option label="只换色，不画形状" value="none" />
                  </el-select>
                  <span class="v2-nav-config__hint">用本栏选中色画形状，可与其他按钮不同</span>
                </el-form-item>
                <el-form-item :label="item.raised ? '发布键形状色' : '选中形状色'">
                  <div class="v2-nav-config__row">
                    <el-color-picker v-model="item.activeBgColor" data-test="nav-item-active-bg" />
                    <el-button size="small" :disabled="!item.activeBgColor" @click="item.activeBgColor = ''">
                      跟随选中色
                    </el-button>
                    <span class="v2-nav-config__hint">留空=用选中色；形状可与文字异色</span>
                  </div>
                  <div v-if="item.raised" class="v2-nav-config__hint">
                    发布键的宽度、圆角、底片浓度和描边统一在上方“选中态与发布键”里调；这里只决定它的形状色。
                  </div>
                </el-form-item>
                <el-form-item v-if="!item.raised && item.activeStyle === 'pill'" :label="t('admin.v2.navConfig.itemActiveBgOpacity')">
                  <div class="v2-nav-config__row">
                    <el-slider v-model="item.activeBgOpacity" :min="0" :max="100" :step="1" show-input
                               class="v2-nav-config__slider" data-test="nav-item-active-bg-opacity" />
                    <span class="v2-nav-config__hint">0=透明；100=实色底片</span>
                  </div>
                </el-form-item>
                <el-form-item v-if="item.raised || (!item.raised && item.activeStyle === 'pill')"
                               :label="item.raised ? '描边透明度' : t('admin.v2.navConfig.itemActiveBorderOpacity')">
                  <div class="v2-nav-config__row">
                    <el-slider v-model="item.activeBorderOpacity" :min="0" :max="100" :step="1" show-input
                               class="v2-nav-config__slider" data-test="nav-item-active-border-opacity" />
                    <span class="v2-nav-config__hint">0=无描边；100=实色描边</span>
                  </div>
                </el-form-item>
                <el-form-item v-if="item.raised || (!item.raised && item.activeStyle === 'pill')"
                               :label="item.raised ? '描边颜色' : '胶囊描边颜色'">
                  <div class="v2-nav-config__row">
                    <el-color-picker v-model="item.activeBorderColor" data-test="nav-item-active-border-color" />
                    <el-button size="small" :disabled="!item.activeBorderColor" @click="item.activeBorderColor = ''">
                      跟随形状色
                    </el-button>
                    <span class="v2-nav-config__hint">留空=用本槽形状色；可单独设边框色</span>
                  </div>
                </el-form-item>
                <el-form-item v-if="item.raised || (!item.raised && item.activeStyle === 'pill')"
                               :label="item.raised ? '描边粗细' : '胶囊描边粗细'">
                  <div class="v2-nav-config__row">
                    <el-slider v-model="item.activeBorderWidth" :min="0" :max="8" :step="1" show-input
                               class="v2-nav-config__slider" data-test="nav-item-active-border-width" />
                    <span class="v2-nav-config__hint">px；0=无边框</span>
                  </div>
                </el-form-item>
                <el-form-item v-if="!item.raised && item.activeStyle === 'underline'" :label="t('admin.v2.navConfig.itemUnderlineWidth')">
                  <div class="v2-nav-config__row">
                    <el-slider v-model="item.underlineWidth" :min="0" :max="8" :step="1" show-input
                               class="v2-nav-config__slider" data-test="nav-item-underline-width" />
                    <span class="v2-nav-config__hint">px；0=不画线，仅换文字色</span>
                  </div>
                </el-form-item>
                <el-form-item v-if="!item.raised && item.activeStyle === 'glow'" :label="t('admin.v2.navConfig.itemGlowOpacity')">
                  <div class="v2-nav-config__row">
                    <el-slider v-model="item.glowOpacity" :min="0" :max="100" :step="1" show-input
                               class="v2-nav-config__slider" data-test="nav-item-glow-opacity" />
                    <span class="v2-nav-config__hint">0=无光晕；100=最亮</span>
                  </div>
                </el-form-item>
                <el-form-item v-if="!item.raised && item.activeStyle === 'glow'" :label="t('admin.v2.navConfig.itemGlowRadius')">
                  <div class="v2-nav-config__row">
                    <el-slider v-model="item.glowRadius" :min="0" :max="16" :step="1" show-input
                               class="v2-nav-config__slider" data-test="nav-item-glow-radius" />
                    <span class="v2-nav-config__hint">px；0=只换色，不发光</span>
                  </div>
                </el-form-item>
                <el-form-item v-if="!item.raised" :label="t('admin.v2.navConfig.itemIdleStyle')">
                  <el-select v-model="item.idleStyle" style="width: 180px" data-test="nav-item-idle-style">
                    <el-option label="不画形状" value="none" />
                    <el-option label="底板" value="pill" />
                    <el-option label="文字下划线" value="underline" />
                  </el-select>
                  <span class="v2-nav-config__hint">用本栏未选中色画形状；有未读红点时红点仍保持原亮度</span>
                </el-form-item>
                <el-form-item v-if="!item.raised && item.idleStyle !== 'none'" :label="t('admin.v2.navConfig.itemIdleBgColor')">
                  <div class="v2-nav-config__row">
                    <el-color-picker v-model="item.idleBgColor" data-test="nav-item-idle-bg" />
                    <el-button size="small" :disabled="!item.idleBgColor" @click="item.idleBgColor = ''">
                      {{ t('admin.v2.navConfig.followIdleColor') }}
                    </el-button>
                    <span class="v2-nav-config__hint">{{ t('admin.v2.navConfig.itemIdleBgColorHint') }}</span>
                  </div>
                </el-form-item>
                <el-form-item v-if="!item.raised && item.idleStyle !== 'none'" :label="t('admin.v2.navConfig.itemIdleBgOpacity')">
                  <div class="v2-nav-config__row">
                    <el-slider v-model="item.idleBgOpacity" :min="0" :max="100" :step="1" show-input
                               class="v2-nav-config__slider" data-test="nav-item-idle-bg-opacity" />
                    <span class="v2-nav-config__hint">0=看不到形状；20 左右是轻底板</span>
                  </div>
                </el-form-item>
                <el-form-item v-if="!item.raised && item.idleStyle === 'pill'" :label="t('admin.v2.navConfig.itemIdleBorderOpacity')">
                  <div class="v2-nav-config__row">
                    <el-slider v-model="item.idleBorderOpacity" :min="0" :max="100" :step="1" show-input
                               class="v2-nav-config__slider" data-test="nav-item-idle-border-opacity" />
                    <span class="v2-nav-config__hint">0=无描边；100=实色描边；粗细为 0 时不生效</span>
                  </div>
                </el-form-item>
                <el-form-item v-if="!item.raised && item.idleStyle === 'pill'" :label="t('admin.v2.navConfig.itemIdleBorderColor')">
                  <div class="v2-nav-config__row">
                    <el-color-picker v-model="item.idleBorderColor" data-test="nav-item-idle-border-color" />
                    <el-button size="small" :disabled="!item.idleBorderColor" @click="item.idleBorderColor = ''">
                      {{ t('admin.v2.navConfig.followIdleShapeColor') }}
                    </el-button>
                    <span class="v2-nav-config__hint">留空=用本槽未选中形状色</span>
                  </div>
                </el-form-item>
                <el-form-item v-if="!item.raised && item.idleStyle === 'pill'" :label="t('admin.v2.navConfig.itemIdleBorderWidth')">
                  <div class="v2-nav-config__row">
                    <el-slider v-model="item.idleBorderWidth" :min="0" :max="8" :step="1" show-input
                               class="v2-nav-config__slider" data-test="nav-item-idle-border-width" />
                    <span class="v2-nav-config__hint">px；0=无边框（默认）</span>
                  </div>
                </el-form-item>
                <el-form-item v-if="!item.raised" label="未选中透明度">
                  <div class="v2-nav-config__row">
                    <el-slider v-model="item.idleOpacity" :min="20" :max="100" :step="1" show-input
                               class="v2-nav-config__slider" data-test="nav-item-idle-opacity" />
                    <span class="v2-nav-config__hint">100 = 原样；调低后未选中图标文字变淡，红点不变</span>
                  </div>
                </el-form-item>
              </el-form>
            </el-card>
          </div>
          <div class="v2-nav-config__addrow">
            <el-button type="primary" :disabled="form.items.length >= 5" @click="openPresetPicker">
              <el-icon><Plus /></el-icon>{{ t('admin.v2.navConfig.addSlot') }}
            </el-button>
            <el-button :disabled="form.items.length >= 5" @click="addSlot">
              {{ t('admin.v2.navConfig.presetCustom') }}
            </el-button>
            <span class="v2-nav-config__hint">{{ t('admin.v2.navConfig.addSlotHint') }}</span>
          </div>
          <div v-if="summaryError" class="v2-nav-config__err v2-nav-config__err--summary">{{ summaryError }}</div>
        </div>

        <div class="v2-nav-config__preview">
          <div class="v2-nav-config__preview-head">
            <h4 class="v2-nav-config__group">{{ t('admin.v2.navConfig.preview') }}</h4>
            <span class="v2-nav-config__preview-mode">{{ previewDark ? t('admin.v2.navConfig.previewDark') : t('admin.v2.navConfig.previewLight') }}</span>
            <el-switch v-model="previewDark" class="v2-nav-config__preview-switch"
                       :aria-label="previewDark ? t('admin.v2.navConfig.previewDark') : t('admin.v2.navConfig.previewLight')" />
          </div>
          <p class="v2-nav-config__hint">{{ t('admin.v2.navConfig.previewHint') }}</p>
          <div class="v2-nav-config__phone" :class="{ 'v2-nav-config__phone--dark': previewDark }">
            <div class="v2-nav-config__screen">
              <div class="v2-nav-config__screen-text">{{ previewTitle }}</div>
              <div class="v2-nav-config__screen-blob v2-nav-config__screen-blob--one"></div>
              <div class="v2-nav-config__screen-blob v2-nav-config__screen-blob--two"></div>
              <div class="v2-nav-config__screen-blob v2-nav-config__screen-blob--three"></div>
              <div class="v2-nav-config__screen-card">
                <span class="v2-nav-config__screen-line"></span>
                <span class="v2-nav-config__screen-line v2-nav-config__screen-line--short"></span>
              </div>
              <div class="v2-nav-config__screen-card v2-nav-config__screen-card--tall">
                <span class="v2-nav-config__screen-line"></span>
                <span class="v2-nav-config__screen-line v2-nav-config__screen-line--short"></span>
              </div>
              <div class="v2-nav-config__glassbar" :style="barStyle()">
                <div v-for="item in form.items" :key="item.key" class="v2-nav-config__glassbar-item"
                     :class="{ 'v2-nav-config__glassbar-item--active': previewActive === item.key,
                               'v2-nav-config__glassbar-item--raised': item.raised }"
                     :style="barItemStyle(item)"
                     @click="previewActive = item.key">
                  <div class="v2-nav-config__glassbar-icon" :style="barIconStyle(item)" :title="iconPreviewTitle(item, previewActive === item.key)"></div>
                  <div v-if="item.label" class="v2-nav-config__glassbar-label"
                       :style="barLabelStyle(item)">{{ item.label }}</div>
                  <div v-if="item.badge === 'unread'" class="v2-nav-config__glassbar-dot" :style="barDotStyle(item)"></div>
                </div>
              </div>
            </div>
          </div>
        </div>
      </div>

      <el-form v-if="form" label-width="128px" class="v2-nav-config__foot">
        <el-form-item :label="t('admin.v2.navConfig.reasonLabel')">
          <el-input v-model="reason" type="textarea" :rows="2" maxlength="200"
                    :placeholder="t('admin.v2.navConfig.reasonPlaceholder')" />
        </el-form-item>
      </el-form>

      <!-- 失败态没有可保存的内容：footer 整体不渲染，避免「点了没反应」的误导 -->
      <template v-if="form" #footer>
        <el-button :disabled="loading || saving" @click="resetDefaults">{{ t('admin.v2.navConfig.reset') }}</el-button>
        <el-button :disabled="saving" @click="load">{{ t('admin.v2.navConfig.cancel') }}</el-button>
        <el-button type="primary" :disabled="loading || saving" @click="save">
          {{ saving ? t('admin.v2.navConfig.saving') : t('admin.v2.navConfig.save') }}
        </el-button>
      </template>
    </el-card>

    <el-dialog v-model="iconPicker.open" :title="iconPicker.which === 'icon' ? '选择未选中图标' : '选择选中图标'" width="560px" @closed="iconFocus.restore()">
      <p class="v2-nav-config__slot-upload-hint">
        图标文件：PNG/JPG/WebP，单边 64–512 px，≤ 2 MB，建议正方形透明底；未选中与选中可各上传一张。
      </p>
      <el-tabs v-model="iconPicker.tab">
        <el-tab-pane :label="t('admin.v2.navConfig.iconTabBuiltin')" name="builtin">
          <div class="v2-nav-config__icon-grid">
            <div v-for="ic in BUILTIN_NAV_ICONS" :key="ic.key" class="v2-nav-config__icon-cell"
                 @click="pickBuiltin(ic.key)">
              <div class="v2-nav-config__icon-cell-icon"
                   :style="{ backgroundImage: builtinIconDataUri(ic.key, pickerTint()) }"></div>
              <span>{{ ic.label }}</span>
            </div>
          </div>
        </el-tab-pane>
        <el-tab-pane :label="t('admin.v2.navConfig.iconTabLibrary')" name="library">
          <div class="v2-nav-config__lib-actions">
            <input ref="uploadInput" type="file" accept="image/png,image/jpeg,image/webp"
                   class="v2-nav-config__hidden" @change="onUploadFileChange" />
            <el-button :disabled="uploading" @click="triggerUpload">{{ t('admin.v2.navConfig.iconUpload') }}</el-button>
            <span class="v2-nav-config__hint">{{ t('admin.v2.navConfig.iconUploadHint') }}</span>
          </div>
          <!-- 库不可用（403 缺 media.review 等）：面板内常驻说明 + 替代路径，替代一闪而过的 toast -->
          <el-alert v-if="library.unavailable" type="warning" :closable="false" show-icon
                    class="v2-nav-config__lib-alert" data-test="nav-media-library-unavailable">
            {{ t('admin.v2.navConfig.mediaLibraryUnavailable') }}
          </el-alert>
          <div v-if="library.items.length" class="v2-nav-config__icon-grid">
            <div v-for="lib in library.items" :key="lib.id" class="v2-nav-config__icon-cell"
                 :class="{ 'v2-nav-config__icon-cell--selected': selectedLibraryId === lib.id }"
                 @click="pickLibrary(lib.id)">
              <div class="v2-nav-config__icon-cell-icon"
                   :style="libraryPreview(lib.id) ? { backgroundImage: `url(${libraryPreview(lib.id)})` } : {}"></div>
            </div>
          </div>
          <el-empty v-else-if="!library.loading && !uploading && !library.unavailable" :description="t('admin.v2.navConfig.iconLibraryEmpty')" />
          <div v-if="library.hasMore" class="v2-nav-config__lib-more">
            <el-button size="small" :loading="library.loading" @click="fetchLibraryPage(library.nextCursor)">
              {{ t('admin.v2.navConfig.iconLibraryMore') }}
            </el-button>
          </div>
        </el-tab-pane>
      </el-tabs>
    </el-dialog>

    <el-dialog v-model="presetPicker.open" :title="t('admin.v2.navConfig.presetPickerTitle')" width="720px" @closed="presetFocus.restore()">
      <p class="v2-nav-config__hint">{{ t('admin.v2.navConfig.presetPickerHint') }}</p>
      <div class="v2-nav-config__preset-grid">
        <div v-for="p in NAV_ITEM_PRESETS" :key="p.key"
             class="v2-nav-config__preset"
             :class="{ 'v2-nav-config__preset--taken': presetTakenKeys.includes(p.key) }"
             :data-preset="p.key"
             role="button"
             :tabindex="presetTakenKeys.includes(p.key) ? -1 : 0"
             :aria-disabled="presetTakenKeys.includes(p.key)"
             @click="addPresetSlot(p.key)"
             @keydown.enter.prevent="addPresetSlot(p.key)"
             @keydown.space.prevent="addPresetSlot(p.key)">
          <div class="v2-nav-config__preset-icon" :style="{ backgroundImage: builtinIconDataUri(p.icon, '#000000') }" />
          <div class="v2-nav-config__preset-text">
            <strong>{{ p.label || t('admin.v2.navConfig.presetNoLabel') }}</strong>
            <span class="v2-nav-config__hint">{{ p.key }} · {{ p.note }}</span>
          </div>
          <el-tag v-if="presetTakenKeys.includes(p.key)" size="small" type="info">
            {{ t('admin.v2.navConfig.presetTaken') }}
          </el-tag>
        </div>
      </div>
      <template #footer>
        <el-button @click="presetPicker.open = false">{{ t('admin.v2.navConfig.cancel') }}</el-button>
        <el-button type="primary" plain @click="addCustomFromPicker">{{ t('admin.v2.navConfig.presetCustom') }}</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="templatePicker.open" title="底栏模板库" width="880px" @closed="templateFocus.restore()">
      <p class="v2-nav-config__hint">
        选一套完整底栏作为起点：整栏材质、配色和 5 个入口一次配好。套用会覆盖当前 5 个槽位和整栏样式，之后仍可逐项改图标、上传普通/选中图、改颜色与选中态形状。
      </p>
      <div class="v2-nav-config__template-grid">
        <button v-for="t in NAV_BASE_TEMPLATES" :key="t.key" type="button"
                class="v2-nav-config__template-card" :data-template="t.key"
                @click="applyBaseTemplate(t)">
          <div class="v2-nav-config__style-mini" :style="stylePreviewBar(templateStyle(t))">
            <span v-for="(entry, index) in templateEntries(t)" :key="entry.key"
                  class="v2-nav-config__style-mini-item"
                  :class="{ 'is-active': index === 0, 'is-raised': entry.raised }"
                  :style="index === 0 ? stylePreviewActive(templateStyle(t)) : undefined">
              <span class="v2-nav-config__style-dot"
                    :style="templateIconStyle(templateStyle(t), entry, index === 0)" />
              <span class="v2-nav-config__style-label"
                    :style="{ color: index === 0 ? templateStyle(t).selectedColor : templateStyle(t).color }">{{ entry.label || '+' }}</span>
            </span>
          </div>
          <div class="v2-nav-config__template-name">
            <strong>{{ t.name }}</strong>
            <em>{{ templateStyle(t).mode === 'solid' ? '普通实底' : '液态玻璃' }}</em>
          </div>
          <small>{{ t.description }}</small>
        </button>
      </div>
      <template #footer>
        <el-button @click="templatePicker.open = false">不套模板，保持当前配置自己改</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
/**
 * V107 底部导航管控页。
 *
 * 服务端事实：GET/PUT /api/v2/admin/nav-config（乐观锁 expectedVersion + 理由必填 + 全量替换）；
 * 约束与 NavConfigService.validateAndNormalize 同口径：槽位 1~5、key 正则、path 正则、
 * 颜色 #RRGGBB、iconSize 20~96、height 80~220、内置图标白名单或 media:<uuid>。
 * 客户端提交前做同构预检（服务端仍会 400，这里先拦下来给运营看）。
 *
 * 图标：内置库（BUILTIN_NAV_ICONS，与小程序两端共享同一套官方 path）或本租户已过审媒体
 * （listAdminMedia + getAdminMediaDownloadUrl 短时签名预览；上传走 createMedia→MinIO PUT→complete，
 * 过审后进库）。存储只写 media:<uuid>，不落短时效 URL。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  completeMediaUpload,
  createMedia,
  getAdminMediaDownloadUrl,
  getNavConfig,
  listAdminMedia,
  updateNavConfig,
  type AdminNavConfig,
  type AdminNavConfigUpdateRequest,
} from '../../api/admin'
import { formatRfc3339 } from '../shared/format'
import { describeActionFailure } from '../shared/errors'
import { useDialogFocusReturn } from '../../shared/dialog-focus'
import { BUILTIN_NAV_ICONS, builtinIconDataUri } from './nav-icons'
import { NAV_PAGE_REGISTRY } from './page-registry'
import { NAV_ITEM_PRESETS, findNavItemPreset, type NavItemPreset } from './nav-presets'
import { NAV_STYLE_PRESETS, NAV_MENU_PRESETS, type NavStylePreset, type NavMenuPreset } from './nav-style-presets'
import { NAV_BASE_TEMPLATES, type NavBaseTemplate } from './nav-base-templates'
import { Plus } from '@element-plus/icons-vue'

const { t } = useI18n()

const KEY_RE = /^[A-Za-z0-9_-]{1,32}$/
const PATH_RE = /^\/[A-Za-z0-9_\-/]+$/
const HEX_RE = /^#[0-9a-fA-F]{6}$/
// 与服务端/共享层同一 UUID 形态（预检只认 media:<uuid>；写回时服务端仍会兜底校验）
const MEDIA_RE = /^media:[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$/

/** 玻璃参数在草稿里必须字段齐全：服务端可空缺省，但后台不该把"没填"显示成 0。 */
type DraftGlass = Required<NonNullable<AdminNavConfig['glass']>>

const GLASS_DEFAULTS: DraftGlass = {
  enabled: true,
  fillColor: '#FFFFFF',
  fillOpacity: 12,
  tintColor: '#FFFFFF',
  tintOpacity: 18,
  materialOpacity: 50,
  blur: 12,
  saturation: 210,
  refractionEnabled: true,
  refraction: 36,
  radius: 60,
  sideMargin: 16,
  bottomGap: 16,
  borderWidth: 2,
  borderColor: '#FFFFFF',
  borderOpacity: 52,
  highlightOpacity: 92,
  hairlineColor: '#101828',
  hairlineOpacity: 12,
  shadowColor: '#101828',
  shadowOpacity: 24,
  shadowBlur: 88,
  shadowY: 36,
  activeFillColor: '#FFFFFF',
  activeFillOpacity: 14,
  activeBorderOpacity: 52,
  activeRadius: 36,
  activeIconScale: 100,
  createWidth: 100,
  createRadius: 32,
  createFillOpacity: 14,
  badgeSize: 16,
  badgeColor: '#E5484D',
  labelVisible: true,
  labelFontSize: 24,
  labelWeight: 500,
  iconLabelGap: 4,
  itemGap: 4,
  itemPaddingY: 8,
  itemRadius: 36,
  darkFillColor: '#141416',
  darkFillOpacity: 26,
  darkTintColor: '#FFFFFF',
  darkTintOpacity: 4,
  darkBorderColor: '#FFFFFF',
  darkBorderOpacity: 22,
  darkHairlineColor: '#FFFFFF',
  darkHairlineOpacity: 10,
  darkShadowColor: '#000000',
  darkShadowOpacity: 62,
}

const STYLE_GROUPS: Array<{ key: string; title: string; hint: string; presets: NavStylePreset[] }> = [
  {
    key: 'solid',
    title: '普通实底',
    hint: '无 blur / 折射 / 高光；H5 贴底通栏，微信小程序同口径',
    presets: NAV_STYLE_PRESETS.filter((preset) => preset.mode === 'solid'),
  },
  {
    key: 'glass',
    title: '液态玻璃',
    hint: '半透明 + backdrop blur + 折射 + 高光；悬浮胶囊，仅 H5',
    presets: NAV_STYLE_PRESETS.filter((preset) => preset.mode === 'glass'),
  },
]

interface GlassQuickControl {
  key: keyof DraftGlass
  label: string
  min: number
  max: number
  step: number
  unit: string
  hint: string
}

const GLASS_QUICK: GlassQuickControl[] = [
  { key: 'fillOpacity', label: '底色透明度', min: 0, max: 60, step: 1, unit: '%', hint: '越小越透；浅色页建议 10–24' },
  { key: 'tintOpacity', label: '下半部底色', min: 0, max: 60, step: 1, unit: '%', hint: '托住图标文字，避免糊在正文上' },
  { key: 'blur', label: '模糊', min: 0, max: 40, step: 1, unit: 'px', hint: '越大背景越糊；0 = 不磨砂' },
  { key: 'saturation', label: '饱和度', min: 100, max: 300, step: 5, unit: '%', hint: '把背景颜色带进玻璃；越高越艳' },
  { key: 'refraction', label: '折射强度', min: 0, max: 100, step: 2, unit: '', hint: '0 = 关掉边缘弯折；Chromium 才生效' },
  { key: 'radius', label: '圆角', min: 0, max: 60, step: 2, unit: 'rpx', hint: '越大越像胶囊' },
  { key: 'sideMargin', label: '左右边距', min: 0, max: 40, step: 2, unit: 'rpx', hint: '悬浮离屏幕边的距离' },
  { key: 'bottomGap', label: '底部间距', min: 0, max: 40, step: 2, unit: 'rpx', hint: '悬浮离底部的距离' },
  { key: 'activeFillOpacity', label: '选中胶囊透明度', min: 0, max: 50, step: 1, unit: '%', hint: '选中项底片的浓度' },
  { key: 'activeIconScale', label: '选中放大', min: 90, max: 130, step: 5, unit: '%', hint: '100 = 不放大' },
  { key: 'highlightOpacity', label: '顶部高光', min: 0, max: 100, step: 2, unit: '%', hint: '玻璃上沿的镜面反光' },
]

interface GlassNumberField {
  key: keyof DraftGlass
  label: string
  min: number
  max: number
  step: number
  unit: string
}

interface GlassColorField {
  key: keyof DraftGlass
  label: string
}

interface GlassSwitchField {
  key: keyof DraftGlass
  label: string
}

interface GlassGroup {
  title: string
  hint: string
  switches: GlassSwitchField[]
  colors: GlassColorField[]
  numbers: GlassNumberField[]
}

/**
 * 普通实底与液态玻璃共用的布局/文字/选中参数。
 * 这些值虽然仍存在 glass 对象里（契约不拆字段），但关掉液态后 H5 和微信也照样消费，
 * 所以必须单独成组展示，不能藏在“液态玻璃”下面让运营以为只在玻璃态生效。
 */
const LAYOUT_GROUPS: GlassGroup[] = [
  {
    title: '全局布局与文字',
    hint: '普通实底和液态玻璃都生效；整栏共用，单槽还能在下面覆盖图标大小、字号和固定宽度。',
    switches: [{ key: 'labelVisible', label: '显示文字（总开关）' }],
    colors: [{ key: 'badgeColor', label: '红点颜色' }],
    numbers: [
      { key: 'itemGap', label: '按钮间距', min: 0, max: 24, step: 2, unit: 'rpx' },
      { key: 'itemPaddingY', label: '按钮上下留白', min: 0, max: 24, step: 2, unit: 'rpx' },
      { key: 'iconLabelGap', label: '图标与文字间距', min: 0, max: 20, step: 2, unit: 'rpx' },
      { key: 'labelFontSize', label: '文字大小', min: 16, max: 40, step: 1, unit: 'rpx' },
      { key: 'labelWeight', label: '文字粗细', min: 300, max: 800, step: 100, unit: '' },
      { key: 'badgeSize', label: '红点大小', min: 8, max: 28, step: 1, unit: 'rpx' },
    ],
  },
  {
    title: '选中态与发布键',
    hint: '普通实底和液态玻璃共用：选中放大、胶囊圆角、发布键尺寸与浓度可独立调；发布键颜色取本栏选中色。',
    switches: [],
    colors: [],
    numbers: [
      { key: 'activeBorderOpacity', label: '选中描边透明度', min: 0, max: 100, step: 1, unit: '%' },
      { key: 'activeRadius', label: '选中胶囊圆角', min: 0, max: 60, step: 2, unit: 'rpx' },
      { key: 'activeIconScale', label: '选中图标放大', min: 90, max: 130, step: 5, unit: '%' },
      { key: 'createWidth', label: '发布键宽度', min: 60, max: 140, step: 4, unit: 'rpx' },
      { key: 'createRadius', label: '发布键圆角', min: 0, max: 60, step: 2, unit: 'rpx' },
      { key: 'createFillOpacity', label: '发布键底色透明度', min: 0, max: 50, step: 1, unit: '%' },
    ],
  },
]

/** 液态玻璃专属参数分组。 */
const GLASS_GROUPS: GlassGroup[] = [
  {
    title: 'admin.v2.navConfig.glassGroupMaterial',
    hint: 'admin.v2.navConfig.glassGroupMaterialHint',
    switches: [
      { key: 'enabled', label: 'admin.v2.navConfig.glassEnabled' },
      { key: 'refractionEnabled', label: 'admin.v2.navConfig.glassRefractionEnabled' },
    ],
    colors: [
      { key: 'fillColor', label: 'admin.v2.navConfig.glassFillColor' },
      { key: 'tintColor', label: 'admin.v2.navConfig.glassTintColor' },
    ],
    numbers: [
      { key: 'fillOpacity', label: 'admin.v2.navConfig.glassFillOpacity', min: 0, max: 60, step: 1, unit: '%' },
      { key: 'tintOpacity', label: 'admin.v2.navConfig.glassTintOpacity', min: 0, max: 60, step: 1, unit: '%' },
      { key: 'materialOpacity', label: 'admin.v2.navConfig.glassMaterialOpacity', min: 0, max: 100, step: 1, unit: '%' },
      { key: 'blur', label: 'admin.v2.navConfig.glassBlur', min: 0, max: 40, step: 1, unit: 'px' },
      { key: 'saturation', label: 'admin.v2.navConfig.glassSaturation', min: 100, max: 300, step: 5, unit: '%' },
      { key: 'refraction', label: 'admin.v2.navConfig.glassRefraction', min: 0, max: 60, step: 1, unit: 'px' },
    ],
  },
  {
    title: 'admin.v2.navConfig.glassGroupLayout',
    hint: 'admin.v2.navConfig.glassGroupLayoutHint',
    switches: [],
    colors: [],
    numbers: [
      { key: 'radius', label: 'admin.v2.navConfig.glassRadius', min: 0, max: 80, step: 2, unit: 'rpx' },
      { key: 'sideMargin', label: 'admin.v2.navConfig.glassSideMargin', min: 0, max: 40, step: 2, unit: 'rpx' },
      { key: 'bottomGap', label: 'admin.v2.navConfig.glassBottomGap', min: 0, max: 40, step: 2, unit: 'rpx' },
      { key: 'borderWidth', label: 'admin.v2.navConfig.glassBorderWidth', min: 0, max: 8, step: 1, unit: 'rpx' },
      { key: 'itemRadius', label: 'admin.v2.navConfig.glassItemRadius', min: 0, max: 60, step: 2, unit: 'rpx' },
    ],
  },
  {
    title: 'admin.v2.navConfig.glassGroupBorder',
    hint: 'admin.v2.navConfig.glassGroupBorderHint',
    switches: [],
    colors: [
      { key: 'borderColor', label: 'admin.v2.navConfig.glassBorderColor' },
      { key: 'hairlineColor', label: 'admin.v2.navConfig.glassHairlineColor' },
      { key: 'shadowColor', label: 'admin.v2.navConfig.glassShadowColor' },
    ],
    numbers: [
      { key: 'borderOpacity', label: 'admin.v2.navConfig.glassBorderOpacity', min: 0, max: 100, step: 1, unit: '%' },
      { key: 'highlightOpacity', label: 'admin.v2.navConfig.glassHighlightOpacity', min: 0, max: 100, step: 1, unit: '%' },
      { key: 'hairlineOpacity', label: 'admin.v2.navConfig.glassHairlineOpacity', min: 0, max: 40, step: 1, unit: '%' },
      { key: 'shadowOpacity', label: 'admin.v2.navConfig.glassShadowOpacity', min: 0, max: 100, step: 1, unit: '%' },
      { key: 'shadowBlur', label: 'admin.v2.navConfig.glassShadowBlur', min: 0, max: 160, step: 4, unit: 'rpx' },
      { key: 'shadowY', label: 'admin.v2.navConfig.glassShadowY', min: 0, max: 80, step: 2, unit: 'rpx' },
    ],
  },
  {
    title: 'admin.v2.navConfig.glassGroupComponents',
    hint: 'admin.v2.navConfig.glassGroupComponentsHint',
    switches: [],
    colors: [{ key: 'activeFillColor', label: 'admin.v2.navConfig.glassActiveFillColor' }],
    numbers: [
      { key: 'activeFillOpacity', label: 'admin.v2.navConfig.glassActiveFillOpacity', min: 0, max: 50, step: 1, unit: '%' },
    ],
  },
  {
    title: 'admin.v2.navConfig.glassGroupDark',
    hint: 'admin.v2.navConfig.glassGroupDarkHint',
    switches: [],
    colors: [
      { key: 'darkFillColor', label: 'admin.v2.navConfig.glassDarkFillColor' },
      { key: 'darkTintColor', label: 'admin.v2.navConfig.glassDarkTintColor' },
      { key: 'darkBorderColor', label: 'admin.v2.navConfig.glassDarkBorderColor' },
      { key: 'darkHairlineColor', label: 'admin.v2.navConfig.glassDarkHairlineColor' },
      { key: 'darkShadowColor', label: 'admin.v2.navConfig.glassDarkShadowColor' },
    ],
    numbers: [
      { key: 'darkFillOpacity', label: 'admin.v2.navConfig.glassDarkFillOpacity', min: 0, max: 60, step: 1, unit: '%' },
      { key: 'darkTintOpacity', label: 'admin.v2.navConfig.glassDarkTintOpacity', min: 0, max: 60, step: 1, unit: '%' },
      { key: 'darkBorderOpacity', label: 'admin.v2.navConfig.glassDarkBorderOpacity', min: 0, max: 100, step: 1, unit: '%' },
      { key: 'darkHairlineOpacity', label: 'admin.v2.navConfig.glassDarkHairlineOpacity', min: 0, max: 40, step: 1, unit: '%' },
      { key: 'darkShadowOpacity', label: 'admin.v2.navConfig.glassDarkShadowOpacity', min: 0, max: 100, step: 1, unit: '%' },
    ],
  },
]

/** 解析/校验/模板展示都要覆盖“共用 + 液态”两组，避免从分组里移走的字段读不回。 */
const ALL_CONTROL_GROUPS: GlassGroup[] = [...LAYOUT_GROUPS, ...GLASS_GROUPS]

interface DraftItem {
  key: string
  label: string
  icon: string
  selectedIcon: string | null
  useSameSelectedIcon: boolean
  iconSize: number
  /** 选中态图标尺寸（rpx）；0=跟随未选中尺寸，仍叠加全局选中缩放。 */
  selectedIconSize: number
  color: string
  selectedColor: string
  // 槽位色是否显式指定（服务端语义：非 null = 显式；null = 继承全局）。
  // 非显式槽位的颜色跟随全局——改全局色实时透传、保存时不下发；显式固化的照发照存。
  colorExplicit: boolean
  selectedColorExplicit: boolean
  path: string
  raised: boolean
  badge: '' | 'unread'
  /** 该槽红点独立色；空字符串=跟随全局 badgeColor。 */
  badgeColor: string
  /** 该槽红点尺寸（rpx）；0=跟随全局 badgeSize。 */
  badgeSize: number
  /** 是否显示文字（逐项覆盖全局）；发布键可关。 */
  labelVisible: boolean
  /** 逐项字号（rpx）；0=继承玻璃全局字号。 */
  labelFontSize: number
  /** 逐项固定宽度（rpx）；0=按剩余空间均分。 */
  slotWidth: number
  /** 逐项选中态形状；inherit=跟随整栏材质。 */
  activeStyle: 'inherit' | 'underline' | 'pill' | 'glow' | 'none'
  /** 逐项选中形状独立颜色 #RRGGBB；''=跟随选中色。 */
  activeBgColor: string
  /** 显式胶囊底片透明度（%）；inherit 液态用全局 activeFillOpacity。 */
  activeBgOpacity: number
  /** 显式胶囊描边透明度（%）；0=无描边。 */
  activeBorderOpacity: number
  /** 显式胶囊/发布键描边颜色；''=跟随本槽形状色。 */
  activeBorderColor: string
  /** 显式胶囊/发布键描边粗细（px）；0=无边框。 */
  activeBorderWidth: number
  /** 显式下划线粗细（px）；0=不画线。 */
  underlineWidth: number
  /** 显式光晕强度（%）。 */
  glowOpacity: number
  /** 显式光晕扩散半径（px）。 */
  glowRadius: number
  /** 逐项未选中透明度（%）；100=原样。 */
  idleOpacity: number
  /** 逐项未选中形状；none=不画。 */
  idleStyle: 'none' | 'pill' | 'underline'
  /** 未选中形状独立色；空字符串=跟随本槽未选中色。 */
  idleBgColor: string
  /** 未选中形状浓度（%）；0=不画形状。 */
  idleBgOpacity: number
  /** 未选中 pill 描边颜色；空字符串=跟随本槽未选中形状色。 */
  idleBorderColor: string
  /** 未选中 pill 描边粗细（px）；0=无边框（默认）。 */
  idleBorderWidth: number
  /** 未选中 pill 描边透明度（%）；默认 36。 */
  idleBorderOpacity: number
}

interface DraftSkinPolicy {
  skin: 'threads' | 'sunny' | 'mint' | 'ocean' | 'blossom' | 'sand'
  policy: 'USER_CHOICE' | 'FORCED'
  tabBarFollowSkin: boolean
}

interface DraftForm {
  items: DraftItem[]
  backgroundColor: string
  color: string
  selectedColor: string
  height: number
  borderStyle: 'black' | 'white' | 'none'
  /** 上边框粗细（rpx）：0=无边框 */
  borderWidth: number
  /** 上边框颜色 #RRGGBB；''=按 borderStyle 预设 */
  borderColor: string
  borderLineStyle: 'solid' | 'dashed' | 'dotted'
  glass: DraftGlass
  /** 全站皮肤策略：默认/强制 + 底栏是否跟随（与小程序的 ui-skins 注册表对齐） */
  skinPolicy: DraftSkinPolicy
}

const SKIN_OPTIONS: Array<{ id: DraftSkinPolicy['skin']; label: string; desc: string; accent: string; bg: string; ink: string }> = [
  { id: 'threads', label: '经典黑白', desc: 'Threads 式黑白，默认基线', accent: '#111111', bg: '#FFFFFF', ink: '#111111' },
  { id: 'sunny', label: '明亮黄', desc: '奶油黄页底 + 黄行动键', accent: '#FFD43B', bg: '#FFF7DE', ink: '#1A1A1A' },
  { id: 'mint', label: '薄荷绿', desc: '清爽绿，深绿行动键', accent: '#067647', bg: '#F2FBF6', ink: '#10231A' },
  { id: 'ocean', label: '海盐蓝', desc: '浅蓝页底 + 深蓝行动键', accent: '#1565C0', bg: '#F3F8FF', ink: '#0A1B2E' },
  { id: 'blossom', label: '樱花粉', desc: '奶油粉页底 + 玫红行动键', accent: '#B3155A', bg: '#FFF5F7', ink: '#2B1219' },
  { id: 'sand', label: '暖沙棕', desc: '燕麦页底 + 焦糖棕行动键', accent: '#7A4A1E', bg: '#FAF4EA', ink: '#2A1D11' },
]

const DEFAULT_SKIN_POLICY: DraftSkinPolicy = { skin: 'threads', policy: 'USER_CHOICE', tabBarFollowSkin: false }

function toDraftSkinPolicy(raw: Partial<DraftSkinPolicy> | undefined | null): DraftSkinPolicy {
  if (!raw) return { ...DEFAULT_SKIN_POLICY }
  return {
    skin: SKIN_OPTIONS.some((option) => option.id === raw.skin) ? raw.skin as DraftSkinPolicy['skin'] : 'threads',
    policy: raw.policy === 'FORCED' ? 'FORCED' : 'USER_CHOICE',
    tabBarFollowSkin: raw.tabBarFollowSkin === true,
  }
}

function clampGlassNumber(value: unknown, min: number, max: number, fallback: number): number {
  if (typeof value !== 'number' || !Number.isFinite(value)) return fallback
  return Math.min(max, Math.max(min, Math.round(value)))
}

function toDraftGlass(raw: AdminNavConfig['glass']): DraftGlass {
  const out: DraftGlass = { ...GLASS_DEFAULTS }
  if (!raw) return out
  const colorKeys = ALL_CONTROL_GROUPS.flatMap((group) => group.colors.map((c) => c.key))
  const numberFields = ALL_CONTROL_GROUPS.flatMap((group) => group.numbers)
  const switchKeys = ALL_CONTROL_GROUPS.flatMap((group) => group.switches.map((s) => s.key))
  const source = raw as Record<string, unknown>
  for (const key of colorKeys) {
    const value = source[key as string]
    if (typeof value === 'string' && HEX_RE.test(value)) (out as Record<string, unknown>)[key as string] = value
  }
  for (const field of numberFields) {
    (out as Record<string, unknown>)[field.key as string] = clampGlassNumber(source[field.key as string], field.min, field.max, GLASS_DEFAULTS[field.key] as number)
  }
  for (const key of switchKeys) {
    const value = source[key as string]
    if (typeof value === 'boolean') (out as Record<string, unknown>)[key as string] = value
  }
  return out
}

function toDraftItem(item: AdminNavConfig['items'][number], cfg: AdminNavConfig): DraftItem {
  return {
    key: item.key,
    label: item.label ?? '',
    icon: item.icon,
    selectedIcon: item.selectedIcon ?? null,
    useSameSelectedIcon: item.selectedIcon === null || item.selectedIcon === undefined,
    iconSize: item.iconSize ?? 52,
    selectedIconSize: typeof item.selectedIconSize === 'number' ? item.selectedIconSize : 0,
    color: item.color ?? cfg.color,
    selectedColor: item.selectedColor ?? cfg.selectedColor,
    colorExplicit: item.color !== null && item.color !== undefined,
    selectedColorExplicit: item.selectedColor !== null && item.selectedColor !== undefined,
    path: item.path,
    raised: item.raised === true,
    badge: item.badge === 'unread' ? 'unread' : '',
    badgeColor: item.badgeColor ?? '',
    badgeSize: typeof item.badgeSize === 'number' ? item.badgeSize : 0,
    labelVisible: item.labelVisible !== false,
    labelFontSize: typeof item.labelFontSize === 'number' ? item.labelFontSize : 0,
    slotWidth: typeof item.slotWidth === 'number' ? item.slotWidth : 0,
    activeStyle: item.activeStyle ?? 'inherit',
    activeBgColor: typeof item.activeBgColor === 'string' ? item.activeBgColor : '',
    activeBgOpacity: typeof item.activeBgOpacity === 'number' ? item.activeBgOpacity : 16,
    activeBorderOpacity: typeof item.activeBorderOpacity === 'number' ? item.activeBorderOpacity : 36,
    activeBorderColor: typeof item.activeBorderColor === 'string' ? item.activeBorderColor : '',
    activeBorderWidth: typeof item.activeBorderWidth === 'number' ? item.activeBorderWidth : 1,
    underlineWidth: typeof item.underlineWidth === 'number' ? item.underlineWidth : 2,
    glowOpacity: typeof item.glowOpacity === 'number' ? item.glowOpacity : 42,
    glowRadius: typeof item.glowRadius === 'number' ? item.glowRadius : 5,
    idleOpacity: typeof item.idleOpacity === 'number' ? item.idleOpacity : 100,
    idleStyle: item.idleStyle ?? 'none',
    idleBgColor: item.idleBgColor ?? '',
    idleBgOpacity: typeof item.idleBgOpacity === 'number' ? item.idleBgOpacity : 20,
    idleBorderColor: item.idleBorderColor ?? '',
    idleBorderWidth: typeof item.idleBorderWidth === 'number' ? item.idleBorderWidth : 0,
    idleBorderOpacity: typeof item.idleBorderOpacity === 'number' ? item.idleBorderOpacity : 36,
  }
}

/** 槽位实际生效色：显式固化值优先；否则跟随当前全局色（改全局实时透传）。 */
function effectiveColor(item: DraftItem, selected: boolean): string {
  const explicit = selected ? item.selectedColorExplicit : item.colorExplicit
  const value = selected ? item.selectedColor : item.color
  if (explicit && value) return value
  const global = selected ? (form.value?.selectedColor ?? '#000000') : (form.value?.color ?? '#000000')
  return global
}

function idleShapeColor(item: DraftItem): string {
  return item.idleBgColor || effectiveColor(item, false)
}

const loading = ref(false)
const saving = ref(false)
const version = ref(0)
const loaded = ref<AdminNavConfig | null>(null)
/** 加载失败原因（可见错误块用；空串 = 无错误）。失败时 form 保持 null，绝不塞默认值——
 *  那样会让运营在「一份并不存在的配置」上编辑并保存，直接覆盖线上底栏。 */
const loadError = ref('')
const form = ref<DraftForm | null>(null)
const reason = ref('')
const snapshotJson = ref('')
const previewActive = ref('')
// 深色预览：模拟「页面环境」深色（只影响 screen 区；底栏如实显示运营配置色——与线上语义一致）
const previewDark = ref(false)
const previewTitle = computed(() => {
  const item = form.value?.items.find((it) => it.key === previewActive.value)
  if (!item) return '…'
  return item.label || NAV_PAGE_REGISTRY.find((p) => p.path === item.path)?.label || item.key
})

const dirty = computed(() => form.value !== null && form.value !== undefined && snapshotJson.value !== '' && JSON.stringify(pruneDraft(form.value)) !== snapshotJson.value)

/** 材质总开关：开=液态玻璃，关=普通实底。只改 glass.enabled，不覆盖槽位。 */
const liquidEnabled = computed({
  get: () => form.value?.glass.enabled !== false,
  set: (value: boolean) => {
    if (form.value) form.value.glass.enabled = value
  },
})

function onQuickGlassInput(key: keyof DraftGlass, event: Event): void {
  const target = event.target as HTMLInputElement | null
  if (target) setGlassNumber(key, Number(target.value))
}

/** 风格卡是否就是当前草稿的全局样式（只比整栏字段，不比槽位内容）。 */
function stylePresetActive(preset: NavStylePreset): boolean {
  const f = form.value
  if (!f) return false
  const base = { ...GLASS_DEFAULTS, ...(preset.glass as Partial<DraftGlass>) } as Record<string, unknown>
  const current = f.glass as unknown as Record<string, unknown>
  return f.backgroundColor === preset.backgroundColor
    && f.color === preset.color
    && f.selectedColor === preset.selectedColor
    && f.height === preset.height
    && f.borderStyle === preset.borderStyle
    && f.borderWidth === preset.borderWidth
    && Object.keys(base).every((key) => current[key] === base[key])
}

/** 套用整栏风格：只改全局色/高度/边框/材质，槽位的路径、图标、文案原样保留。 */
function applyStylePreset(preset: NavStylePreset, quiet = false): void {
  const f = form.value
  if (!f) return
  f.backgroundColor = preset.backgroundColor
  f.color = preset.color
  f.selectedColor = preset.selectedColor
  f.height = preset.height
  f.borderStyle = preset.borderStyle
  f.borderWidth = preset.borderWidth
  f.borderColor = preset.borderColor
  f.borderLineStyle = preset.borderLineStyle
  f.glass = { ...GLASS_DEFAULTS, ...(preset.glass as Partial<DraftGlass>) }
  // 旧的自定义槽位色会挡住新风格：套用时恢复为“跟随全局”，槽位自己的图标/页面不动。
  for (const item of f.items) {
    item.color = preset.color
    item.selectedColor = preset.selectedColor
    item.colorExplicit = false
    item.selectedColorExplicit = false
  }
  if (!quiet) ElMessage.success(`已套用「${preset.name}」风格`)
}

function stylePreviewBar(preset: NavStylePreset): Record<string, string> {
  return {
    background: preset.backgroundColor,
    borderTop: preset.borderStyle === 'none'
      ? '0 solid transparent'
      : `2px ${preset.borderLineStyle} ${preset.borderColor || (preset.borderStyle === 'white' ? '#ffffff' : '#111111')}`,
    borderRadius: preset.mode === 'solid'
      ? '0'
      : `${Math.min(28, Math.max(12, Math.round(Number(preset.glass.radius ?? 24) / 4)))}px`,
  }
}

function stylePreviewActive(preset: NavStylePreset): Record<string, string> {
  if (preset.mode === 'solid') {
    return {
      background: 'transparent',
      border: '0',
      borderBottom: `2px solid ${preset.selectedColor}`,
      borderRadius: '0',
    }
  }
  return {
    background: `${preset.selectedColor}1A`,
    border: `1px solid ${preset.selectedColor}33`,
  }
}

/** 风格卡里的图标：内置图标按该风格的选中/未选中色渲染；自定义素材退化为色点。 */
function stylePreviewIcon(item: DraftItem, preset: NavStylePreset, active: boolean): Record<string, string> {
  const color = active ? preset.selectedColor : preset.color
  if (BUILTIN_NAV_ICONS.some((icon) => icon.key === item.icon)) {
    return {
      backgroundImage: builtinIconDataUri(item.icon, color),
      backgroundSize: '100% 100%',
      backgroundColor: 'transparent',
    }
  }
  return { backgroundColor: color }
}

/** 把菜单组合展开成 5 个槽位；颜色/字号/形状都取当前草稿默认。 */
function menuItems(menu: NavMenuPreset, f: DraftForm): DraftItem[] {
  const items: DraftItem[] = []
  for (const itemKey of menu.itemKeys) {
    const preset = findNavItemPreset(itemKey)
    if (!preset) continue
    items.push({
      key: preset.key,
      label: preset.label,
      icon: preset.icon,
      selectedIcon: null,
      useSameSelectedIcon: true,
      iconSize: 52,
      selectedIconSize: 0,
      color: f.color,
      selectedColor: f.selectedColor,
      colorExplicit: false,
      selectedColorExplicit: false,
      path: preset.path,
      raised: preset.raised === true,
      badge: preset.badge === 'unread' ? 'unread' : '',
      badgeColor: '',
      badgeSize: 0,
      labelVisible: true,
      labelFontSize: 0,
      slotWidth: 0,
      activeStyle: 'inherit',
      activeBgColor: '',
      activeBgOpacity: 16,
      activeBorderOpacity: 36,
      activeBorderColor: '',
      activeBorderWidth: 1,
      underlineWidth: 2,
      glowOpacity: 42,
      glowRadius: 5,
      idleOpacity: 100,
      idleStyle: 'none',
      idleBgColor: '',
      idleBgOpacity: 20,
      idleBorderColor: '',
      idleBorderWidth: 0,
      idleBorderOpacity: 36,
    })
  }
  return items
}

/** 整栏菜单组合：替换 5 个槽位的入口，保留当前风格/颜色。 */
async function applyMenuPreset(menu: NavMenuPreset): Promise<void> {
  const f = form.value
  if (!f) return
  try {
    await ElMessageBox.confirm(
      `套用「${menu.name}」会替换当前 5 个槽位的入口（页面、图标、文字、凸起与红点），当前风格和颜色保留。`,
      '套用菜单组合',
      { type: 'warning', confirmButtonText: '套用', cancelButtonText: '取消' },
    )
  } catch {
    return
  }
  const items = menuItems(menu, f)
  if (items.length !== 5) {
    ElMessage.error('菜单组合缺少有效入口，未套用')
    return
  }
  f.items = items
  previewActive.value = items[0]?.key ?? ''
  ElMessage.success(`已套用「${menu.name}」菜单组合`)
}

function templateStyle(t: NavBaseTemplate): NavStylePreset {
  return NAV_STYLE_PRESETS.find((preset) => preset.key === t.styleKey) ?? NAV_STYLE_PRESETS[0]!
}

function templateEntries(t: NavBaseTemplate): NavItemPreset[] {
  const menu = NAV_MENU_PRESETS.find((preset) => preset.key === t.menuKey)
  return (menu?.itemKeys ?? [])
    .map((key) => findNavItemPreset(key))
    .filter((entry): entry is NavItemPreset => entry !== undefined)
}

function templateIconStyle(
  style: NavStylePreset,
  entry: NavItemPreset,
  active: boolean,
): Record<string, string> {
  const color = active ? style.selectedColor : style.color
  if (BUILTIN_NAV_ICONS.some((icon) => icon.key === entry.icon)) {
    return { backgroundImage: builtinIconDataUri(entry.icon, color), backgroundSize: '100% 100%' }
  }
  return { backgroundColor: color }
}

/** 套用完整基础模板：整栏样式 + 5 个入口一起换；套用后仍可逐项改图标/上传/颜色。 */
async function applyBaseTemplate(t: NavBaseTemplate): Promise<void> {
  const f = form.value
  if (!f) return
  try {
    await ElMessageBox.confirm(
      `套用「${t.name}」会把当前底栏换成 ${templateStyle(t).mode === 'solid' ? '普通实底' : '液态玻璃'} 风格，并替换 5 个槽位入口。已上传的图标和当前菜单会被覆盖。`,
      '套用基础模板',
      { type: 'warning', confirmButtonText: '套用模板', cancelButtonText: '取消' },
    )
  } catch {
    return
  }
  applyStylePreset(templateStyle(t), true)
  const menu = NAV_MENU_PRESETS.find((preset) => preset.key === t.menuKey)
  if (!menu) {
    ElMessage.error('模板菜单不存在，未套用')
    return
  }
  const items = menuItems(menu, f)
  if (items.length !== 5) {
    ElMessage.error('模板入口不完整，未套用')
    return
  }
  f.items = items
  previewActive.value = items[0]?.key ?? ''
  templatePicker.open = false
  ElMessage.success(`已套用「${t.name}」基础模板`)
}

const pageGroups = computed(() => [...new Set(NAV_PAGE_REGISTRY.map((p) => p.group))])

function pruneDraft(f: DraftForm): DraftForm {
  return {
    ...f,
    glass: { ...f.glass },
    items: f.items.map((it) => ({ ...it })),
  }
}

function keyError(item: DraftItem): string {
  if (!item.key || !KEY_RE.test(item.key)) return t('admin.v2.navConfig.invalidKey')
  const dup = form.value?.items.find((other) => other !== item && other.key === item.key)
  return dup ? t('admin.v2.navConfig.duplicateKey') : ''
}

function pathError(item: DraftItem): string {
  if (!PATH_RE.test(item.path)) return t('admin.v2.navConfig.invalidPath')
  return ''
}

function colorError(color: string | undefined): boolean {
  return color !== null && color !== undefined && color !== '' && !HEX_RE.test(color)
}

function slotError(index: number): boolean {
  const item = form.value?.items[index]
  if (!item) return false
  return Boolean(keyError(item)) || Boolean(pathError(item)) || colorError(item.color)
    || colorError(item.selectedColor) || colorError(item.activeBgColor)
}

const summaryError = computed(() => {
  if (!form.value) return ''
  if (form.value.items.length < 1) return t('admin.v2.navConfig.minSlots')
  for (const item of form.value.items) {
    // label 可空（Threads 式无字发布键，服务端口径：≤8 字可空）
    if (keyError(item)) return keyError(item)
    if (pathError(item)) return pathError(item)
    if (colorError(item.color) || colorError(item.selectedColor)) return t('admin.v2.navConfig.invalidColor')
    if (colorError(item.activeBgColor)) return t('admin.v2.navConfig.invalidColor')
  }
  // 全局三色是契约必填 string（NavConfigPayload.backgroundColor/color/selectedColor）：
  // 清空（picker 回 null/''）或敲成非 #RRGGBB 都会被服务端 400，就地拦到保存前。
  for (const value of [form.value.backgroundColor, form.value.color, form.value.selectedColor]) {
    if (!value || !HEX_RE.test(value)) return t('admin.v2.navConfig.invalidColor')
  }
  if (form.value.borderColor && !HEX_RE.test(form.value.borderColor)) return t('admin.v2.navConfig.invalidBorderColor')
  for (const group of ALL_CONTROL_GROUPS) {
    for (const field of group.colors) {
      const value = form.value.glass[field.key]
      if (typeof value === 'string' && !HEX_RE.test(value)) return t('admin.v2.navConfig.invalidGlassColor')
    }
  }
  return ''
})

async function load(): Promise<void> {
  loading.value = true
  loadError.value = ''
  try {
    const cfg = await getNavConfig()
    applyConfig(cfg)
  } catch (error) {
    const rec = error as { httpStatus?: number; code?: string; message?: string }
    loadError.value = rec.httpStatus
      ? `HTTP ${rec.httpStatus}${rec.code ? ' · ' + rec.code : ''}`
      : (rec.code || rec.message || 'network error')
    ElMessage.error(t('admin.v2.navConfig.loadFailed'))
  } finally {
    loading.value = false
  }
}

function applyConfig(cfg: AdminNavConfig): void {
  loaded.value = cfg
  version.value = cfg.version
  form.value = {
    items: (cfg.items ?? []).map((item) => toDraftItem(item, cfg)),
    backgroundColor: cfg.backgroundColor,
    color: cfg.color,
    selectedColor: cfg.selectedColor,
    height: cfg.height,
    borderStyle: cfg.borderStyle === 'white' || cfg.borderStyle === 'none' ? cfg.borderStyle : 'black',
    borderWidth: typeof cfg.borderWidth === 'number' ? Math.min(16, Math.max(0, cfg.borderWidth)) : 1,
    borderColor: typeof cfg.borderColor === 'string' && HEX_RE.test(cfg.borderColor) ? cfg.borderColor : '',
    borderLineStyle: cfg.borderLineStyle === 'dashed' || cfg.borderLineStyle === 'dotted' ? cfg.borderLineStyle : 'solid',
    glass: toDraftGlass(cfg.glass),
    skinPolicy: toDraftSkinPolicy(cfg.skinPolicy),
  }
  snapshotJson.value = JSON.stringify(pruneDraft(form.value))
  reason.value = ''
  previewActive.value = form.value.items[0]?.key ?? ''
  resolveMediaRefs()
}

/** 服务端 DEFAULT_CONFIG 同构的默认五槽草稿（同序同路径同样式）。 */
function defaultDraftForm(): DraftForm {
  const item = (key: string, label: string, icon: string, path: string, raised = false, badge: '' | 'unread' = ''): DraftItem => ({
    key, label, icon, selectedIcon: null, useSameSelectedIcon: true, iconSize: 52, selectedIconSize: 0,
    color: '#000000', selectedColor: '#000000',
    colorExplicit: false, selectedColorExplicit: false,
    path, raised, badge, badgeColor: '', badgeSize: 0, labelVisible: true, labelFontSize: 0, slotWidth: 0, activeStyle: 'inherit', activeBgColor: '', activeBgOpacity: 16, activeBorderOpacity: 36, activeBorderColor: '', activeBorderWidth: 1, underlineWidth: 2, glowOpacity: 42, glowRadius: 5, idleOpacity: 100, idleStyle: 'none', idleBgColor: '', idleBgOpacity: 20, idleBorderColor: '', idleBorderWidth: 0, idleBorderOpacity: 36,
  })
  return {
    items: [
      item('home', '首页', 'home', '/v2/pages/feed/index'), // bug4-ignore: 导航项数据默认值（小程序内容，不是后台 UI 文案）
      item('dm', '消息', 'dm', '/v2/pages/dm-list/index'), // bug4-ignore: 导航项数据默认值（小程序内容，不是后台 UI 文案）
      item('create', '', 'create', '/v2/pages/publish/index', true),
      item('notifications', '通知', 'notifications', '/v2/pages-trade/notifications/index', false, 'unread'), // bug4-ignore: 导航项数据默认值（小程序内容，不是后台 UI 文案）
      item('profile', '我的', 'profile', '/v2/pages/profile/index'), // bug4-ignore: 导航项数据默认值（小程序内容，不是后台 UI 文案）
    ],
    backgroundColor: '#ffffff',
    color: '#000000',
    selectedColor: '#000000',
    height: 120,
    borderStyle: 'black',
    borderWidth: 1,
    borderColor: '',
    borderLineStyle: 'solid',
    glass: { ...GLASS_DEFAULTS },
    skinPolicy: { ...DEFAULT_SKIN_POLICY },
  }
}

/** 恢复默认：本地重置为默认草稿（保存后客户端生效），不直接写库。 */
async function resetDefaults(): Promise<void> {
  if (!form.value) return
  try {
    await ElMessageBox.confirm(t('admin.v2.navConfig.resetConfirm'), t('admin.v2.navConfig.resetTitle'), { type: 'warning' })
  } catch {
    return
  }
  form.value = defaultDraftForm()
  previewActive.value = form.value.items[0]?.key ?? ''
  ElMessage.info(t('admin.v2.navConfig.resetDone'))
}

function moveSlot(index: number, delta: number): void {
  const items = form.value?.items
  if (!items) return
  const target = index + delta
  if (target < 0 || target >= items.length) return
  const [moved] = items.splice(index, 1)
  items.splice(target, 0, moved)
}

/** 只重置该槽的视觉参数，不动页面、名称、入口属性和已上传图标。 */
async function resetSlotStyle(index: number): Promise<void> {
  const item = form.value?.items[index]
  const f = form.value
  if (!item || !f) return
  try {
    await ElMessageBox.confirm('只重置这一栏的大小、颜色、字号、宽度和选中态，不动页面、名称和图标。', '重置本栏样式', {
      type: 'warning',
      confirmButtonText: '重置',
      cancelButtonText: '取消',
    })
  } catch {
    return
  }
  item.iconSize = 52
  item.selectedIconSize = 0
  item.color = f.color
  item.selectedColor = f.selectedColor
  item.colorExplicit = false
  item.selectedColorExplicit = false
  item.labelVisible = true
  item.labelFontSize = 0
  item.slotWidth = 0
  item.activeStyle = 'inherit'
  item.activeBgColor = ''
  item.activeBgOpacity = 16
  item.activeBorderOpacity = 36
  item.activeBorderColor = ''
  item.activeBorderWidth = 1
  item.underlineWidth = 2
  item.glowOpacity = 42
  item.glowRadius = 5
  item.idleOpacity = 100
  item.idleStyle = 'none'
  item.idleBgColor = ''
  item.idleBgOpacity = 20
  item.idleBorderColor = ''
  item.idleBorderWidth = 0
  item.idleBorderOpacity = 36
  item.badgeColor = ''
  item.badgeSize = 0
  ElMessage.success('已重置本栏样式')
}

function addSlot(): void {
  const items = form.value?.items
  if (!items || items.length >= 5) return
  const index = items.length + 1
  items.push({
    key: `slot-${index}`,
    label: '',
    icon: 'home',
    selectedIcon: null,
    useSameSelectedIcon: true,
    iconSize: 52,
    selectedIconSize: 0,
    // 新槽位默认继承全局色（非显式）：改全局色会跟着变；用户点选颜色后固化为显式
    color: form.value?.color ?? '#000000',
    selectedColor: form.value?.selectedColor ?? '#000000',
    colorExplicit: false,
    selectedColorExplicit: false,
    path: '/v2/pages/feed/index',
    raised: false,
    badge: '',
    badgeColor: '',
    badgeSize: 0,
    labelVisible: true,
    labelFontSize: 0,
    slotWidth: 0,
    activeStyle: 'inherit',
    activeBgColor: '',
    activeBgOpacity: 16,
    activeBorderOpacity: 36,
    activeBorderColor: '',
    activeBorderWidth: 1,
    underlineWidth: 2,
    glowOpacity: 42,
    glowRadius: 5,
    idleOpacity: 100,
    idleStyle: 'none',
    idleBgColor: '',
    idleBgOpacity: 20,
    idleBorderColor: '',
    idleBorderWidth: 0,
    idleBorderOpacity: 36,
  })
}

/** 预设对话框状态 */
const presetPicker = reactive({ open: false })
const templatePicker = reactive({ open: false })
const templateFocus = useDialogFocusReturn()

function openTemplatePicker(): void {
  templateFocus.remember()
  templatePicker.open = true
}

/** 当前草稿里已占用的预设键（用于在对话框里标「已添加」并禁止重复加）。 */
const presetTakenKeys = computed(() => (form.value?.items ?? []).map((it) => it.key))

const presetFocus = useDialogFocusReturn()
const iconFocus = useDialogFocusReturn()

function openPresetPicker(): void {
  presetFocus.remember()
  if (!form.value || form.value.items.length >= 5) return
  presetPicker.open = true
}

/** 按预设加一个槽位：key/名称/图标/路径/凸起/角标一次到位，不需要运营自己编 key。 */
function addPresetSlot(presetKey: string): void {
  const items = form.value?.items
  const preset = findNavItemPreset(presetKey)
  if (!items || !preset) return
  if (items.some((it) => it.key === preset.key)) {
    ElMessage.warning(t('admin.v2.navConfig.presetTaken'))
    return
  }
  if (items.length >= 5) return
  items.push({
    key: preset.key,
    label: preset.label,
    icon: preset.icon,
    selectedIcon: null,
    useSameSelectedIcon: true,
    iconSize: 52,
    selectedIconSize: 0,
    color: form.value?.color ?? '#000000',
    selectedColor: form.value?.selectedColor ?? '#000000',
    colorExplicit: false,
    selectedColorExplicit: false,
    path: preset.path,
    raised: preset.raised === true,
    badge: preset.badge === 'unread' ? 'unread' : '',
    badgeColor: '',
    badgeSize: 0,
    labelVisible: true,
    labelFontSize: 0,
    slotWidth: 0,
    activeStyle: 'inherit',
    activeBgColor: '',
    activeBgOpacity: 16,
    activeBorderOpacity: 36,
    activeBorderColor: '',
    activeBorderWidth: 1,
    underlineWidth: 2,
    glowOpacity: 42,
    glowRadius: 5,
    idleOpacity: 100,
    idleStyle: 'none',
    idleBgColor: '',
    idleBgOpacity: 20,
    idleBorderColor: '',
    idleBorderWidth: 0,
    idleBorderOpacity: 36,
  })
  presetPicker.open = false
  previewActive.value = preset.key
}

function addCustomFromPicker(): void {
  presetPicker.open = false
  addSlot()
}

/** 槽位内切换「唯一键」：选中预设键时把名称/图标/路径/凸起/角标一起补齐（自定义键则只改 key）。 */
function applyPresetByKey(index: number, value: string | number | boolean): void {
  const item = form.value?.items[index]
  if (!item) return
  const key = String(value ?? '')
  const preset = findNavItemPreset(key)
  // 自定义键：只落 key（el-select 的 v-model 通常已写入，这里保证 handler 直调也不丢）
  if (!preset) {
    item.key = key
    return
  }
  item.key = preset.key
  item.label = preset.label
  item.icon = preset.icon
  item.selectedIcon = null
  item.useSameSelectedIcon = true
  item.path = preset.path
  item.raised = preset.raised === true
  item.badge = preset.badge === 'unread' ? 'unread' : ''
}

/** 每栏快捷选内置图标；选“选中图标”即自动切到独立选中态。 */
function setItemBuiltinIcon(index: number, field: 'icon' | 'selectedIcon', iconKey: string): void {
  const item = form.value?.items[index]
  if (!item) return
  item[field] = iconKey
  if (field === 'selectedIcon') item.useSameSelectedIcon = false
}

/**
 * 槽位色固化开关：点选颜色后固化为显式（不再随全局色透传）。
 * 清空（el-color-picker 清空回 null）则回退继承态——否则 buildPayload 会把
 * JSON null 发给服务端（契约 string），是必然 400。
 */
function markColorExplicit(index: number, which: 'color' | 'selectedColor'): void {
  const item = form.value?.items[index]
  if (!item) return
  if (which === 'color') item.colorExplicit = item.color !== null && item.color !== ''
  else item.selectedColorExplicit = item.selectedColor !== null && item.selectedColor !== ''
}

async function removeSlot(index: number): Promise<void> {
  const items = form.value?.items
  if (!items) return
  try {
    await ElMessageBox.confirm(t('admin.v2.navConfig.removeConfirmBody'), t('admin.v2.navConfig.removeConfirmTitle'), {
      type: 'warning',
      confirmButtonText: t('admin.v2.navConfig.removeSlot'),
      cancelButtonText: t('admin.v2.navConfig.cancel'),
    })
  } catch {
    return
  }
  items.splice(index, 1)
}

// ---------- 图标选择器 ----------
const iconPicker = reactive({
  open: false,
  tab: 'builtin' as 'builtin' | 'library',
  slotIndex: 0,
  which: 'icon' as 'icon' | 'selectedIcon',
})
const uploadInput = ref<HTMLInputElement | null>(null)
const uploading = ref(false)
const selectedLibraryId = ref('')
const library = reactive({ items: [] as Array<{ id: string; mimeType: string }>, nextCursor: '', hasMore: false, loading: false, unavailable: false })
const mediaUrls = ref<Record<string, string>>({})
const mediaPromises = new Map<string, Promise<void>>()

function openPicker(index: number, which: 'icon' | 'selectedIcon', tab: 'builtin' | 'library' = 'builtin'): void {
  iconFocus.remember()
  iconPicker.slotIndex = index
  iconPicker.which = which
  iconPicker.tab = tab
  iconPicker.open = true
  selectedLibraryId.value = ''
  if (library.items.length === 0) void fetchLibraryPage('')
}

function pickerTint(): string {
  const item = form.value?.items[iconPicker.slotIndex]
  if (!item) return '#000000'
  return effectiveColor(item, iconPicker.which === 'selectedIcon')
}

function pickBuiltin(key: string): void {
  applyPick(key)
  iconPicker.open = false
}

function pickLibrary(id: string): void {
  applyPick(`media:${id}`)
  iconPicker.open = false
}

function applyMediaRef(index: number, which: 'icon' | 'selectedIcon', value: string): void {
  const item = form.value?.items[index]
  if (!item) return
  if (which === 'icon') item.icon = value
  else {
    item.selectedIcon = value
    item.useSameSelectedIcon = false
  }
}

function applyPick(value: string): void {
  applyMediaRef(iconPicker.slotIndex, iconPicker.which, value)
}

function triggerUpload(): void {
  uploadTarget.value = { index: iconPicker.slotIndex, which: iconPicker.which }
  uploadInput.value?.click()
}

// ---------- 媒体库：已过审素材列表 + 短时签名预览 ----------
function mediaIdOf(ref: string): string {
  return ref.replace(/^media:/, '')
}

function fetchLibraryPage(cursor: string): void {
  if (library.loading) return
  library.loading = true
  listAdminMedia(cursor ? { cursor, limit: 30 } : { limit: 30 })
    .then((page) => {
      const items = (page.items ?? []).filter((m) => m.mimeType.startsWith('image/')).map((m) => ({ id: String(m.id), mimeType: String(m.mimeType) }))
      library.items = cursor ? [...library.items, ...items] : items
      library.nextCursor = page.nextCursor ?? ''
      library.hasMore = page.hasMore === true
      library.unavailable = false
      for (const item of items) void ensureMediaUrl(item.id)
    })
    .catch(() => {
      // 库列表拉不到（本页只挂 miniapp.nav，而媒体接口要 media.review，403 是常见成因）：
      // 面板内常驻说明（含替代路径"改用自定义图标地址"），不再用一闪而过的 toast。
      library.unavailable = true
    })
    .finally(() => {
      library.loading = false
    })
}

function ensureMediaUrl(id: string): Promise<void> {
  if (mediaUrls.value[id]) return Promise.resolve()
  const pending = mediaPromises.get(id)
  if (pending) return pending
  const p = getAdminMediaDownloadUrl(id)
    .then((res) => {
      if (res.url) mediaUrls.value = { ...mediaUrls.value, [id]: res.url }
    })
    .catch(() => undefined)
    .finally(() => mediaPromises.delete(id))
  mediaPromises.set(id, p)
  return p
}

function libraryPreview(id: string): string {
  return mediaUrls.value[id] ?? ''
}

/** 表单里所有 media:<uuid> 引用统一换签（不落 storage，只供预览）。 */
async function resolveMediaRefs(): Promise<void> {
  const ids = new Set<string>()
  for (const item of form.value?.items ?? []) {
    if (MEDIA_RE.test(item.icon)) ids.add(mediaIdOf(item.icon))
    if (item.selectedIcon && MEDIA_RE.test(item.selectedIcon)) ids.add(mediaIdOf(item.selectedIcon))
  }
  await Promise.all([...ids].map((id) => ensureMediaUrl(id)))
}

/** 槽位小预览：选中/未选中各用一张图；内置键按生效色渲染（显式固化色或全局继承色）。 */
function iconBg(item: DraftItem, selected: boolean): string {
  const ref = selected && !item.useSameSelectedIcon && item.selectedIcon ? item.selectedIcon : item.icon
  if (BUILTIN_NAV_ICONS.some((i) => i.key === ref)) {
    const color = effectiveColor(item, selected)
    return `background-image:${builtinIconDataUri(ref, color)};background-size:100% 100%;`
  }
  if (MEDIA_RE.test(ref)) {
    const url = mediaUrls.value[mediaIdOf(ref)]
    // 签名失败（常见为缺 media.review 权限）：灰块占位而非纯黑方块——黑块会被读成"图标就是黑的"。
    return url ? `background-image:url(${url});background-size:contain;` : 'background-color:#d9d9d9;'
  }
  if (/^https?:\/\//.test(ref)) return `background-image:url(${ref});background-size:contain;`
  return 'background-color:#000000;'
}

/** 媒体图标预览悬浮提示：仅当引用的是 media:<uuid> 且还没有签名 URL 时非空。 */
function iconPreviewTitle(item: DraftItem, selected: boolean): string {
  const ref = selected && !item.useSameSelectedIcon && item.selectedIcon ? item.selectedIcon : item.icon
  if (!MEDIA_RE.test(ref)) return ''
  return mediaUrls.value[mediaIdOf(ref)] ? '' : t('admin.v2.navConfig.mediaLibraryUnavailable')
}

// ---------- 实时预览（手机壳）----------
function glassNumber(key: keyof DraftGlass): number {
  const value = form.value?.glass[key]
  return typeof value === 'number' ? value : 0
}
function setGlassNumber(key: keyof DraftGlass, value: number | number[]): void {
  if (!form.value) return
  const v = Array.isArray(value) ? (value[0] ?? 0) : value
  ;(form.value.glass as Record<string, unknown>)[key as string] = Math.round(v)
}
function glassColor(key: keyof DraftGlass): string {
  const value = form.value?.glass[key]
  return typeof value === 'string' ? value : '#FFFFFF'
}
function setGlassColor(key: keyof DraftGlass, value: string | null): void {
  if (!form.value) return
  if (!value) return
  ;(form.value.glass as Record<string, unknown>)[key as string] = value
}
function glassBool(key: keyof DraftGlass): boolean {
  return form.value?.glass[key] === true
}
function setGlassBool(key: keyof DraftGlass, value: boolean): void {
  if (!form.value) return
  ;(form.value.glass as Record<string, unknown>)[key as string] = value
}
function hexToRgba(hex: string, percent: number): string {
  const h = hex.replace('#', '')
  return `rgba(${parseInt(h.slice(0, 2), 16)}, ${parseInt(h.slice(2, 4), 16)}, ${parseInt(h.slice(4, 6), 16)}, ${Math.max(0, Math.min(100, percent)) / 100})`
}

function barStyle(): string {
  const f = form.value
  if (!f) return ''
  const g = f.glass
  const dark = previewDark.value
  const height = Math.max(22, Math.round(f.height * 0.5))
  const side = Math.round(g.sideMargin * 0.5)
  const bottom = Math.round(g.bottomGap * 0.5)
  const radius = Math.round(g.radius * 0.5)
  const shadowBlur = Math.round(g.shadowBlur * 0.5)
  const shadowY = Math.round(g.shadowY * 0.5)
  if (!g.enabled) {
    const line = f.borderWidth > 0 && f.borderStyle !== 'none'
      ? `border-top:${Math.max(1, f.borderWidth / 2)}px ${f.borderLineStyle} ${f.borderColor || (f.borderStyle === 'white' ? '#ffffff' : '#000000')};`
      : 'border:0;'
    // 普通实底：贴底通栏、无圆角、无悬浮间距，和液态的胶囊彻底分开。
    return `left:0;right:0;bottom:0;height:auto;min-height:${height}px;background:${f.backgroundColor};border-radius:0;${line}`
      + `padding:0 3px;gap:${Math.round(g.itemGap * 0.5)}px;box-sizing:border-box;`
  }
  const fill = hexToRgba(dark ? g.darkFillColor : g.fillColor, dark ? g.darkFillOpacity : g.fillOpacity)
  const border = hexToRgba(dark ? g.darkBorderColor : g.borderColor, dark ? g.darkBorderOpacity : g.borderOpacity)
  const hairline = hexToRgba(dark ? g.darkHairlineColor : g.hairlineColor, dark ? g.darkHairlineOpacity : g.hairlineOpacity)
  const shadow = hexToRgba(dark ? g.darkShadowColor : g.shadowColor, dark ? g.darkShadowOpacity : g.shadowOpacity)
  const highlight = hexToRgba('#FFFFFF', g.highlightOpacity)
  const borderWidth = Math.max(0, g.borderWidth / 2)
  return `left:${side}px;right:${side}px;bottom:${bottom}px;height:auto;min-height:${height}px;background:${fill};border:${borderWidth}px solid ${border};border-radius:${radius}px;`
    + `box-shadow:0 ${shadowY}px ${shadowBlur}px ${shadow},0 3px 10px ${shadow},0 0 0 1px ${hairline},inset 0 1.5px 0 ${highlight},inset 0 0 0 ${borderWidth}px ${border};`
    + `-webkit-backdrop-filter:blur(${g.blur}px) saturate(${g.saturation}%);backdrop-filter:blur(${g.blur}px) saturate(${g.saturation}%);`
    + `padding:1px 3px;gap:${Math.round(g.itemGap * 0.5)}px;`
}

function activeStyleOf(item: DraftItem): 'underline' | 'pill' | 'glow' | 'none' {
  if (item.activeStyle !== 'inherit') return item.activeStyle
  return form.value?.glass.enabled ? 'pill' : 'underline'
}

function barItemStyle(item: DraftItem): string {
  const f = form.value
  if (!f) return ''
  const g = f.glass
  const on = previewActive.value === item.key
  const base = `gap:${Math.round(g.iconLabelGap * 0.5)}px;padding:${Math.round(g.itemPaddingY * 0.5)}px 0;`
  const width = item.slotWidth > 0
    ? `flex:0 0 ${Math.round(item.slotWidth * 0.5)}px;width:${Math.round(item.slotWidth * 0.5)}px;`
    : 'flex:1;'
  // 凸起发布键在两端都是固定宽度，不参与整栏均分——与 H5 .h5-bottomnav-item--create 同口径。
  if (item.raised) {
    const createWidth = Math.round(g.createWidth * 0.5)
    const raisedWidth = `flex:0 0 ${createWidth}px;width:${createWidth}px;min-width:${createWidth}px;`
    const createFill = hexToRgba(g.activeFillColor, g.createFillOpacity)
    const createShape = item.activeBgColor || effectiveColor(item, true)
    const createBorderColor = item.activeBorderColor || (g.enabled ? g.activeFillColor : createShape)
    const createBorderWidth = item.activeBorderWidth > 0 ? item.activeBorderWidth : 0
    const createBorder = hexToRgba(createBorderColor, item.activeBorderOpacity)
    if (!g.enabled) {
      return raisedWidth + base
        + `background:${hexToRgba(createShape, g.createFillOpacity)};border:${createBorderWidth}px solid ${createBorder};`
        + `border-radius:${Math.round(g.createRadius * 0.5)}px;box-shadow:none;`
    }
    return raisedWidth + base
      + `border:${createBorderWidth}px solid ${createBorder};`
      + `border-radius:${Math.round(g.createRadius * 0.5)}px;`
      + `background:${createFill};`
      + `box-shadow:0 0 0 1px ${hexToRgba(g.hairlineColor, g.hairlineOpacity)},inset 0 1px 0 ${hexToRgba('#FFFFFF', g.highlightOpacity)},0 4px 12px ${hexToRgba(g.shadowColor, g.shadowOpacity)};`
  }
  if (!on) {
    if (item.idleStyle === 'pill') {
      const idleShape = idleShapeColor(item)
      // 未选中 pill 的可选描边：与运行端同口径，粗细 0 时不写边框。
      const idleBorderWidth = item.idleBorderWidth > 0 ? item.idleBorderWidth : 0
      const idleBorder = hexToRgba(item.idleBorderColor || idleShape, item.idleBorderOpacity)
      return width + base
        + `background:${hexToRgba(idleShape, item.idleBgOpacity)};`
        + (idleBorderWidth > 0
          ? `border:${idleBorderWidth}px solid ${idleBorder};box-sizing:border-box;`
          : 'border:0;')
        + 'box-shadow:none;'
        + `border-radius:${Math.round(g.activeRadius * 0.5)}px;`
    }
    return `${width}${base}background:transparent;border:0;border-radius:${Math.round(g.itemRadius * 0.5)}px;`
  }
  const selected = effectiveColor(item, true)
  const shape = item.activeBgColor || selected
  const activeStyle = activeStyleOf(item)
  if (activeStyle === 'underline') {
    return width + base + 'background:transparent;border:0;border-radius:0;box-shadow:none;'
  }
  if (activeStyle === 'pill') {
    const borderColor = item.activeBorderColor || shape
    const borderWidth = item.activeBorderWidth > 0 ? item.activeBorderWidth : 0
    return width + base
      + `background:${hexToRgba(shape, item.activeBgOpacity)};border:${borderWidth}px solid ${hexToRgba(borderColor, item.activeBorderOpacity)};`
      + `border-radius:${Math.round(g.activeRadius * 0.5)}px;box-shadow:none;`
  }
  if (activeStyle === 'glow') {
    return width + base + 'background:transparent;border:0;box-shadow:none;'
  }
  if (activeStyle === 'none') {
    return width + base + 'background:transparent;border:0;box-shadow:none;'
  }
  // inherit 走到这里只剩「液态胶囊」
  return width + base
    + `background:${hexToRgba(g.activeFillColor, g.activeFillOpacity)};`
    + `border:${Math.max(0, g.borderWidth / 2)}px solid ${hexToRgba(g.activeFillColor, g.activeBorderOpacity)};`
    + `border-radius:${Math.round(g.activeRadius * 0.5)}px;`
    + `box-shadow:0 0 0 1px ${hexToRgba(g.hairlineColor, g.hairlineOpacity)},inset 0 1px 0 ${hexToRgba('#FFFFFF', g.highlightOpacity)},0 2px 7px rgba(16,24,40,.1);`
}

function barIconStyle(item: DraftItem): string {
  const on = previewActive.value === item.key
  const baseSize = on && item.selectedIconSize > 0 ? item.selectedIconSize : (item.iconSize ?? 52)
  const px = Math.max(10, Math.round(baseSize * 0.5))
  const scale = on ? `transform:scale(${(form.value?.glass.activeIconScale ?? 100) / 100});` : ''
  const opacity = on ? 1 : Math.max(20, Math.min(100, item.idleOpacity)) / 100
  const glow = on && !item.raised && activeStyleOf(item) === 'glow'
    ? `filter:drop-shadow(0 0 ${item.glowRadius}px ${hexToRgba(item.activeBgColor || effectiveColor(item, true), item.glowOpacity)});`
    : ''
  return `width:${px}px;height:${px}px;${barIconBg(item, on)}${scale}${glow}opacity:${opacity};`
}

function barIconBg(item: DraftItem, on: boolean): string {
  const bg = iconBg(item, on)
  return bg
}

function barLabelStyle(item: DraftItem): string {
  const f = form.value
  if (!f) return ''
  const g = f.glass
  const on = previewActive.value === item.key
  // 发布键在 H5/微信都固定不显示文字，预览不能例外。
  const show = !item.raised && item.labelVisible && g.labelVisible && Boolean(item.label)
  const size = item.labelFontSize > 0 ? item.labelFontSize : g.labelFontSize
  const opacity = on ? 1 : Math.max(20, Math.min(100, item.idleOpacity)) / 100
  const shape = item.activeBgColor || effectiveColor(item, true)
  const glow = on && activeStyleOf(item) === 'glow'
    ? `text-shadow:0 0 ${item.glowRadius}px ${hexToRgba(shape, item.glowOpacity)};`
    : ''
  const underline = on && activeStyleOf(item) === 'underline'
    ? (item.underlineWidth > 0
      ? `text-decoration:underline ${item.underlineWidth}px ${shape};text-underline-offset:3px;text-decoration-color:${shape};`
      : 'text-decoration:none;')
    : ''
  const idleUnderline = !on && !item.raised && item.idleStyle === 'underline'
    ? `text-decoration:underline 2px ${hexToRgba(idleShapeColor(item), item.idleBgOpacity)};text-underline-offset:3px;`
    : ''
  return `display:${show ? 'block' : 'none'};font-size:${Math.max(8, Math.round(size * 0.5))}px;`
    + `font-weight:${on ? Math.min(800, g.labelWeight + 100) : g.labelWeight};`
    + `color:${effectiveColor(item, on)};opacity:${opacity};${underline}${idleUnderline}${glow}`
}

function barDotStyle(item: DraftItem): string {
  const g = form.value?.glass
  if (!g) return 'display:none;'
  const size = Math.max(4, Math.round((item.badgeSize > 0 ? item.badgeSize : g.badgeSize) * 0.5))
  return `display:block;width:${size}px;height:${size}px;background:${item.badgeColor || g.badgeColor};`
}

// ---------- 保存 ----------
function buildPayload(): AdminNavConfigUpdateRequest {
  const f = form.value
  if (!f) throw new Error('form not ready')
  return {
    expectedVersion: version.value,
    reason: reason.value.trim(),
    items: f.items.map((it) => ({
      key: it.key.trim(),
      label: it.label.trim(),
      icon: it.icon,
      ...(it.useSameSelectedIcon || !it.selectedIcon ? {} : { selectedIcon: it.selectedIcon }),
      iconSize: it.iconSize,
      selectedIconSize: it.selectedIconSize,
      // 显式固化的槽位色照发（服务端存原值，不再随全局变）；非显式（继承）或已清空
      // （picker 回 null）不下发 → 服务端落 null → 后续改全局色可整链透传。
      // 这里必须把 null 滤掉：契约字段是 string，JSON null 进服务端是必然 400。
      ...(it.colorExplicit && it.color ? { color: it.color } : {}),
      ...(it.selectedColorExplicit && it.selectedColor ? { selectedColor: it.selectedColor } : {}),
      path: it.path,
      ...(it.raised ? { raised: true } : {}),
      ...(it.badge ? { badge: it.badge } : {}),
      ...(it.badge && it.badgeColor ? { badgeColor: it.badgeColor } : {}),
      ...(it.badge && it.badgeSize > 0 ? { badgeSize: it.badgeSize } : {}),
      labelVisible: it.labelVisible,
      ...(it.labelFontSize > 0 ? { labelFontSize: it.labelFontSize } : {}),
      ...(it.slotWidth > 0 ? { slotWidth: it.slotWidth } : {}),
      activeStyle: it.activeStyle,
      ...(it.activeBgColor ? { activeBgColor: it.activeBgColor } : {}),
      activeBgOpacity: it.activeBgOpacity,
      activeBorderOpacity: it.activeBorderOpacity,
      ...(it.activeBorderColor ? { activeBorderColor: it.activeBorderColor } : {}),
      activeBorderWidth: it.activeBorderWidth,
      underlineWidth: it.underlineWidth,
      glowOpacity: it.glowOpacity,
      glowRadius: it.glowRadius,
      idleOpacity: it.idleOpacity,
      idleStyle: it.raised ? 'none' : it.idleStyle,
      idleBgColor: it.raised ? '' : it.idleBgColor,
      idleBgOpacity: it.raised ? 20 : it.idleBgOpacity,
      // 未选中描边只对 idleStyle=pill 有意义：凸起发布键与非 pill 槽位一并回落缺省，
      // 服务端也按"两侧都无 pill 就不发"记录，避免无意义差异。
      ...(it.raised || it.idleStyle !== 'pill' || !it.idleBorderColor ? {} : { idleBorderColor: it.idleBorderColor }),
      ...(it.raised || it.idleStyle !== 'pill' ? {} : { idleBorderWidth: it.idleBorderWidth }),
      ...(it.raised || it.idleStyle !== 'pill' ? {} : { idleBorderOpacity: it.idleBorderOpacity }),
    })),
    backgroundColor: f.backgroundColor,
    color: f.color,
    selectedColor: f.selectedColor,
    height: f.height,
    borderStyle: f.borderStyle,
    borderWidth: f.borderWidth,
    ...(f.borderColor ? { borderColor: f.borderColor } : {}),
    borderLineStyle: f.borderLineStyle,
    glass: { ...f.glass },
    skinPolicy: { ...f.skinPolicy },
  }
}

async function save(): Promise<void> {
  if (!form.value) return
  if (reason.value.trim().length < 2) {
    ElMessage.warning(t('admin.v2.navConfig.reasonRequired'))
    return
  }
  if (summaryError.value) {
    ElMessage.warning(summaryError.value)
    return
  }
  if (!dirty.value) {
    // 没改动 ≠ 有未保存的修改：两个提示是反义，混用会把管理员推进"改哪都没反应"的死胡同。
    ElMessage.info(t('admin.v2.navConfig.noChanges'))
    return
  }
  // 强制统一是全员覆盖，且用户自己选过的皮肤会被压掉：保存前必须二次确认，避免误点。
  const wasForced = loaded.value?.skinPolicy?.policy === 'FORCED'
  if (form.value.skinPolicy.policy === 'FORCED' && !wasForced) {
    try {
      await ElMessageBox.confirm(
        t('admin.v2.navConfig.skinForceConfirmBody'),
        t('admin.v2.navConfig.skinForceConfirmTitle'),
        { type: 'warning', confirmButtonText: t('admin.v2.navConfig.save'), cancelButtonText: t('admin.v2.navConfig.cancel') },
      )
    } catch {
      return
    }
  }
  saving.value = true
  try {
    const cfg = await updateNavConfig(buildPayload())
    applyConfig(cfg)
    ElMessage.success(t('admin.v2.navConfig.saved'))
  } catch (error) {
    const record = error as { httpStatus?: number; code?: string }
    if (record.httpStatus === 409) {
      ElMessage.warning(t('admin.v2.navConfig.conflict'))
      await load()
    } else {
      // 其余失败原话透出（校验/权限各有各的成因）：折叠成一句"保存失败"会让管理员
      // 对着必然再失败的保存反复重试。page-release/roles 等页同款 describeActionFailure。
      ElMessage.error(describeActionFailure(error))
    }
  } finally {
    saving.value = false
  }
}

// ---------- 上传：createMedia → MinIO 直传 PUT → complete；过审后进素材库 ----------
const ICON_FILE_MAX_BYTES = 2 * 1024 * 1024
const ICON_MIN_PX = 64
const ICON_MAX_PX = 512
const uploadTarget = ref<{ index: number; which: 'icon' | 'selectedIcon' } | null>(null)

/** 读图片原始像素尺寸；解码失败返回 null，按非法文件处理。 */
function readImageSize(file: File): Promise<{ width: number; height: number } | null> {
  return new Promise((resolve) => {
    const url = URL.createObjectURL(file)
    const img = new Image()
    img.onload = () => {
      URL.revokeObjectURL(url)
      resolve({ width: img.naturalWidth, height: img.naturalHeight })
    }
    img.onerror = () => {
      URL.revokeObjectURL(url)
      resolve(null)
    }
    img.src = url
  })
}

/** 上传前同口径校验：格式、大小、单边 64–512 px；不合规直接说清楚，不偷偷压缩。 */
async function validateIconFile(file: File): Promise<boolean> {
  const ext = file.name.toLowerCase().split('.').pop() ?? ''
  const typeOk = ['image/png', 'image/jpeg', 'image/webp'].includes(file.type)
    || ['png', 'jpg', 'jpeg', 'webp'].includes(ext)
  if (!typeOk) {
    ElMessage.error('图标只支持 PNG / JPG / WebP')
    return false
  }
  if (file.size > ICON_FILE_MAX_BYTES) {
    ElMessage.error(`图标文件不能超过 2 MB（当前 ${(file.size / 1024 / 1024).toFixed(1)} MB）`)
    return false
  }
  const size = await readImageSize(file)
  if (!size) {
    ElMessage.error('图片无法解码，请换一张 PNG / JPG / WebP')
    return false
  }
  if (size.width < ICON_MIN_PX || size.height < ICON_MIN_PX
    || size.width > ICON_MAX_PX || size.height > ICON_MAX_PX) {
    ElMessage.error(`图标尺寸需在 ${ICON_MIN_PX}–${ICON_MAX_PX} px（当前 ${size.width}×${size.height} px）`)
    return false
  }
  return true
}

async function onUploadFileChange(event: Event): Promise<void> {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  if (!file) return
  const target = uploadTarget.value ? { ...uploadTarget.value } : null
  if (!(await validateIconFile(file))) {
    input.value = ''
    return
  }
  uploading.value = true
  try {
    const buffer = await (file.arrayBuffer
      ? file.arrayBuffer.call(file)
      : new Promise<ArrayBuffer>((resolve, reject) => {
        const reader = new FileReader()
        reader.onload = () => resolve(reader.result as ArrayBuffer)
        reader.onerror = () => reject(new Error('file read failed'))
        reader.readAsArrayBuffer(file)
      }))
    const digest = await crypto.subtle.digest('SHA-256', buffer)
    const sha256Hex = Array.from(new Uint8Array(digest)).map((b) => b.toString(16).padStart(2, '0')).join('')
    const media = await createMedia({
      fileName: file.name,
      mimeType: file.type || (file.name.toLowerCase().endsWith('.webp') ? 'image/webp'
        : file.name.toLowerCase().endsWith('.png') ? 'image/png' : 'image/jpeg'),
      sizeBytes: file.size,
      checksumSha256: sha256Hex,
      purpose: 'CONTENT_IMAGE',
    })
    if (!media.uploadUrl) throw new Error('no upload url')
    const put = await fetch(media.uploadUrl, { method: 'PUT', body: file })
    if (!put.ok) throw new Error(`PUT ${put.status}`)
    const completed = await completeMediaUpload(media.id)
    const passed = completed.state === 'AVAILABLE' && completed.moderationVerdict === 'PASS'
    // 过审素材立即可选；未过审的走审核流，入库后自动出现在「我的图标库」
    ElMessage.success(passed
      ? t('admin.v2.navConfig.iconUploadedReady')
      : t('admin.v2.navConfig.iconUploaded'))
    if (passed && target) {
      void ensureMediaUrl(media.id)
      applyMediaRef(target.index, target.which, `media:${media.id}`)
      iconPicker.open = false
    }
    library.items = []
    library.nextCursor = ''
    library.hasMore = false
    await fetchLibraryPage('')
  } catch {
    ElMessage.error(t('admin.v2.navConfig.iconUploadFailed'))
  } finally {
    uploading.value = false
    input.value = ''
  }
}

onMounted(() => {
  void load()
})
</script>

<style scoped>
/* Element Plus 卡片默认 overflow:hidden 会把内部 position:sticky 的实时预览变成普通文档流，
   滚到槽位区后右栏直接空掉。这里放开卡片裁剪，让预览在当前主滚动区里真正吸顶。 */
.v2-nav-config :deep(.el-card) {
  overflow: visible;
}
.v2-nav-config :deep(.el-card__body) {
  overflow: visible;
}
.v2-nav-config__bar {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.v2-nav-config__title {
  font-weight: 600;
  font-size: 15px;
}
.v2-nav-config__dirty {
  color: var(--feige-warning-text);
  font-size: 12px;
}
.v2-nav-config__meta {
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-nav-config__note {
  margin-bottom: 12px;
}
.v2-nav-config__layout {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 340px;
  gap: 16px;
}
@media (max-width: 1100px) {
  .v2-nav-config__layout {
    grid-template-columns: 1fr;
  }
}
.v2-nav-config__group {
  font-size: 14px;
  margin: 12px 0 10px;
  color: var(--feige-text-primary);
  border-left: 3px solid var(--feige-primary);
  padding-left: 8px;
}
.v2-nav-config__form {
  max-width: 640px;
}
.v2-nav-config__row {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.v2-nav-config__slider {
  width: 240px;
}
.v2-nav-config__hint {
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-nav-config__swatch {
  display: inline-block;
  width: 18px;
  height: 18px;
  margin-left: 8px;
  border: 1px solid var(--feige-border-color);
  border-radius: 4px;
}
.v2-nav-config__err {
  color: var(--feige-danger);
  font-size: 12px;
  margin-left: 8px;
}
.v2-nav-config__err--summary {
  margin: 10px 0 0;
  display: block;
}
.v2-nav-config__slots {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(340px, 1fr));
  gap: 12px;
}
.v2-nav-config__slot {
  border: 1px solid var(--feige-border-color-strong);
}
.v2-nav-config__slot--error {
  border-color: var(--feige-danger);
}
.v2-nav-config__slot-head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 8px;
}
.v2-nav-config__slot-index {
  width: 22px;
  height: 22px;
  border-radius: 50%;
  background: var(--feige-primary);
  color: var(--feige-text-inverse);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  font-size: 12px;
}
.v2-nav-config__slot-title {
  font-weight: 600;
  flex: 1;
}
.v2-nav-config__slot-icon-quick {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 8px 10px;
  margin-bottom: 10px;
  border: 1px dashed var(--feige-border-color-strong);
  border-radius: 8px;
  background: var(--feige-bg-subtle, #f8fafc);
}
.v2-nav-config__slot-upload-hint {
  margin: 0;
  padding: 0 2px 6px;
  color: var(--feige-text-secondary);
  font-size: 11px;
  line-height: 1.45;
}
.v2-nav-config__slot-icon-row {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.v2-nav-config__slot-icon-label {
  width: 72px;
  flex: 0 0 72px;
  font-size: 12px;
  color: var(--feige-text-secondary);
}
.v2-nav-config__slot-icon-btn {
  width: 30px;
  height: 30px;
  padding: 0;
  border: 1px solid transparent;
  border-radius: 8px;
  background-color: transparent;
  background-repeat: no-repeat;
  background-position: center;
  background-size: 18px 18px;
  cursor: pointer;
}
.v2-nav-config__slot-icon-btn:hover {
  background-color: var(--feige-primary-5);
}
.v2-nav-config__slot-icon-btn.is-active {
  border-color: var(--feige-primary-text);
  background-color: var(--feige-primary-5);
}
.v2-nav-config__slot-icon-btn:focus-visible {
  outline: 2px solid var(--feige-primary-text);
  outline-offset: 1px;
}
.v2-nav-config__slot-icon-more {
  padding: 4px 8px;
  border: 1px solid var(--feige-border-color-strong);
  border-radius: 6px;
  background: transparent;
  font-size: 12px;
  cursor: pointer;
}
.v2-nav-config__slot-icon-more:hover {
  border-color: var(--feige-primary-text);
  color: var(--feige-primary-text);
}
.v2-nav-config__slot-form :deep(.el-form-item) {
  margin-bottom: 12px;
}
/* 槽位卡在 1440 宽下只有 ~300px 内容区：标签 128 + 控件固定 220 会横向顶出卡片被裁掉。
   统一让内容列可收缩、输入/选择器吃满可用宽度，并把长提示折到控件下一行。 */
.v2-nav-config__slot-form :deep(.el-form-item__content) {
  min-width: 0;
}
.v2-nav-config__slot-form :deep(.el-input),
.v2-nav-config__slot-form :deep(.el-input-number),
.v2-nav-config__slot-form :deep(.el-select),
.v2-nav-config__slot-form :deep(.el-slider),
.v2-nav-config__slot-form :deep(.el-radio-group) {
  width: 100%;
  min-width: 0;
}
/* show-input 的数字框默认 130px，再吃满 100% 会向右顶出 30px 的偏移量，把卡片边框外的
   「+」按钮裁掉。槽位卡里给数字框固定窄宽，滑轨自己吃掉剩余空间。 */
.v2-nav-config__slot-form :deep(.el-slider__input) {
  width: 110px;
  flex: 0 0 110px;
}
.v2-nav-config__slot-form .v2-nav-config__hint {
  flex: 1 1 100%;
  line-height: 1.5;
  white-space: normal;
  overflow-wrap: anywhere;
}
.v2-nav-config__icon-preview {
  width: 34px;
  height: 34px;
  border-radius: 6px;
  background-color: var(--el-fill-color-light);
  background-repeat: no-repeat;
  background-position: center;
}
.v2-nav-config__path {
  width: 320px;
  max-width: 100%;
}
.v2-nav-config__pathhint {
  display: block;
  margin-top: 4px;
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.v2-nav-config__foot {
  max-width: 640px;
  margin-top: 8px;
}
.v2-nav-config__preview {
  position: sticky;
  top: 12px;
  align-self: start;
}
.v2-nav-config__preview-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.v2-nav-config__preview-mode {
  font-size: 12px;
  color: var(--feige-text-secondary);
}
.v2-nav-config__preview-switch {
  flex: none;
  --el-switch-on-color: var(--feige-primary);
  --el-switch-off-color: var(--feige-primary-lighter);
}
.v2-nav-config__group-hint {
  margin: -4px 0 8px 11px;
}
.v2-nav-config__glass-off {
  margin: 10px 0 4px 11px;
  padding: 10px 12px;
  border-left: 3px solid var(--el-color-info);
  border-radius: 6px;
  background: var(--el-fill-color-lighter);
  color: var(--el-text-color-secondary);
  font-size: 13px;
  line-height: 1.6;
}
.v2-nav-config__phone {
  width: 280px;
  margin: 0 auto;
  border-radius: 30px;
  border: 6px solid var(--feige-border-color);
  background: var(--feige-surface);
  overflow: hidden;
  box-shadow: 0 10px 30px rgba(16, 24, 40, 0.12);
}
/* 深色预览：只模拟「页面环境」深色（screen 区），底栏如实呈现运营配置色/边框——与线上深浅主题语义一致 */
.v2-nav-config__phone--dark {
  background: var(--feige-surface);
}
.v2-nav-config__phone--dark .v2-nav-config__screen {
  background:
    radial-gradient(120% 82% at 50% 0%, #1d3a63 0%, rgba(13, 27, 48, 0) 62%),
    linear-gradient(180deg, #10203a 0%, #0b1424 55%, #091320 100%);
  color: #e8f1ff;
}
.v2-nav-config__screen {
  position: relative;
  height: 400px;
  overflow: hidden;
  padding: 18px 14px;
  box-sizing: border-box;
  background:
    radial-gradient(100% 70% at 8% 4%, #dcecff 0%, rgba(220, 236, 255, 0) 62%),
    radial-gradient(90% 70% at 96% 34%, #ffe6ef 0%, rgba(255, 230, 239, 0) 58%),
    linear-gradient(180deg, #f7fbff 0%, #edf3fb 100%);
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-nav-config__screen-text {
  position: relative;
  z-index: 2;
  font-size: 15px;
  font-weight: 700;
  color: inherit;
  margin-bottom: 14px;
}
.v2-nav-config__screen-blob {
  position: absolute;
  border-radius: 50%;
  filter: blur(1px);
  pointer-events: none;
}
.v2-nav-config__screen-blob--one {
  width: 120px;
  height: 120px;
  left: -34px;
  top: 96px;
  background: radial-gradient(circle at 32% 28%, #8fd3ff 0%, #4f8cff 52%, #6c5cff 100%);
}
.v2-nav-config__screen-blob--two {
  width: 110px;
  height: 110px;
  right: -26px;
  top: 178px;
  background: radial-gradient(circle at 34% 30%, #ffd1e2 0%, #ff7fae 54%, #ff5d7a 100%);
}
.v2-nav-config__screen-blob--three {
  width: 96px;
  height: 96px;
  left: 78px;
  bottom: 44px;
  background: radial-gradient(circle at 40% 34%, #fff1a8 0%, #ffd15c 58%, #ff9f43 100%);
}
.v2-nav-config__screen-card {
  position: relative;
  z-index: 1;
  display: flex;
  flex-direction: column;
  gap: 7px;
  height: 64px;
  margin: 0 0 10px;
  padding: 12px;
  border-radius: 12px;
  background: rgba(255, 255, 255, 0.62);
  border: 1px solid rgba(255, 255, 255, 0.72);
  box-shadow: 0 6px 18px rgba(16, 24, 40, 0.08);
  box-sizing: border-box;
}
.v2-nav-config__screen-card--tall {
  height: 88px;
}
.v2-nav-config__screen-line {
  display: block;
  width: 72%;
  height: 6px;
  border-radius: 99px;
  background: rgba(16, 24, 40, 0.18);
}
.v2-nav-config__screen-line--short {
  width: 44%;
  background: rgba(16, 24, 40, 0.1);
}
.v2-nav-config__glassbar {
  position: absolute;
  z-index: 3;
  display: flex;
  align-items: center;
  justify-content: space-around;
  box-sizing: border-box;
  overflow: hidden;
  color: #1d2939;
  transition: background 180ms ease, border-radius 180ms ease, box-shadow 180ms ease;
}
.v2-nav-config__glassbar-item {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 2px;
  position: relative;
  min-width: 0;
  padding: 3px 0;
  cursor: pointer;
  box-sizing: border-box;
  transition: background 180ms ease, transform 180ms ease;
}
.v2-nav-config__glassbar-item--raised {
  margin-top: -6px;
  margin-bottom: -6px;
  padding: 8px 0;
}
.v2-nav-config__glassbar-icon {
  background-repeat: no-repeat;
  background-position: center;
  background-size: 100% 100%;
  transition: transform 180ms ease;
}
.v2-nav-config__glassbar-label {
  max-width: 100%;
  line-height: 1.2;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.v2-nav-config__glassbar-dot {
  position: absolute;
  top: 1px;
  right: calc(50% - 10px);
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--feige-danger);
}
.v2-nav-config__hidden {
  display: none;
}
.v2-nav-config__lib-actions {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  margin-bottom: 10px;
}
.v2-nav-config__lib-alert {
  margin-bottom: 10px;
}
.v2-nav-config__icon-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(64px, 1fr));
  gap: 8px;
  max-height: 320px;
  overflow: auto;
}
.v2-nav-config__icon-cell {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 4px;
  padding: 8px 4px;
  border-radius: 8px;
  cursor: pointer;
  border: 1px solid transparent;
  font-size: 12px;
  color: var(--feige-text-regular);
}
.v2-nav-config__icon-cell:hover {
  background: var(--el-fill-color-light);
}
.v2-nav-config__icon-cell--selected {
  border-color: var(--feige-primary-text);
  background: var(--feige-primary-10);
}
.v2-nav-config__icon-cell-icon {
  width: 40px;
  height: 40px;
  background-repeat: no-repeat;
  background-position: center;
  background-size: contain;
}
.v2-nav-config__loadfail {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 10px;
  padding: 20px 18px;
  border: 1px dashed var(--feige-danger);
  border-radius: 10px;
  background: var(--feige-danger-bg, #fdecea);
  margin-bottom: 14px;
}
.v2-nav-config__loadfail-text strong {
  font-size: 14px;
  color: var(--feige-danger-text);
}
.v2-nav-config__loadfail-text p {
  margin: 6px 0 0;
}
.v2-nav-config__keyrow {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.v2-nav-config__key {
  width: 100%;
  max-width: 220px;
}
.v2-nav-config__keyhint {
  display: block;
  margin-top: 4px;
  /* 槽位卡内容区在 1440 下只有 ~200px：单行省略会把「跳转页」吞掉，允许折两行看全。 */
  white-space: normal;
  overflow: visible;
  line-height: 1.5;
}
.v2-nav-config__slot-title {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.v2-nav-config__addrow {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.v2-nav-config__preset-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(200px, 1fr));
  gap: 10px;
  max-height: 420px;
  overflow: auto;
  margin-top: 10px;
}
.v2-nav-config__preset {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 12px;
  border: 1px solid var(--feige-border-color-strong);
  border-radius: 10px;
  cursor: pointer;
  transition: none;
}
.v2-nav-config__preset:hover {
  border-color: var(--feige-primary-text);
  background: var(--feige-primary-5);
}
/* 卡片是 div 充当按钮：键盘走到这里必须有可见焦点环，否则 Tab 一次就找不到自己在哪 */
.v2-nav-config__preset:focus-visible {
  border-color: var(--feige-primary-text);
  background: var(--feige-primary-5);
  outline: 2px solid var(--feige-primary-text);
  outline-offset: 2px;
}
.v2-nav-config__preset--taken:focus-visible {
  outline: none;
}
.v2-nav-config__preset--taken {
  border-style: dashed;
  cursor: not-allowed;
}
.v2-nav-config__preset-icon {
  width: 26px;
  height: 26px;
  flex: 0 0 26px;
  background-repeat: no-repeat;
  background-position: center;
  background-size: 100% 100%;
}
.v2-nav-config__preset-text {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
  flex: 1;
}
.v2-nav-config__preset-text strong {
  font-size: 13px;
  color: var(--feige-text-primary);
}
.v2-nav-config__lib-more {
  text-align: center;
  margin-top: 8px;
}

/* 底栏整栏风格卡：mini bar 直接预演选中/未选中、凸起键和边框，点卡片即套用。 */
.v2-nav-config__styles {
  margin-bottom: 20px;
  padding: 16px;
  border: 1px solid var(--feige-border-color-strong);
  border-radius: 12px;
  background: var(--feige-bg-elevated, #fff);
}
.v2-nav-config__styles-head h4 {
  margin: 0 0 4px;
}
.v2-nav-config__material {
  margin-top: 12px;
  padding: 12px;
  border: 1px solid var(--feige-border-color-strong);
  border-radius: 10px;
  background: var(--feige-bg-subtle, #f8fafc);
}
.v2-nav-config__material-main {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.v2-nav-config__material-title {
  font-weight: 600;
  font-size: 14px;
}
.v2-nav-config__material-state {
  font-size: 12px;
  color: var(--feige-text-secondary);
}
.v2-nav-config__material-state.is-on {
  color: var(--feige-primary-text);
}
.v2-nav-config__glass-quick {
  margin-top: 12px;
  padding: 12px;
  border: 1px dashed var(--feige-primary-text);
  border-radius: 10px;
  background: var(--feige-primary-5);
}
.v2-nav-config__glass-quick-head {
  display: flex;
  align-items: baseline;
  gap: 10px;
  flex-wrap: wrap;
}
.v2-nav-config__glass-quick-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(190px, 1fr));
  gap: 10px 14px;
  margin-top: 10px;
}
.v2-nav-config__glass-quick-item {
  display: flex;
  flex-direction: column;
  gap: 3px;
  font-size: 12px;
}
.v2-nav-config__glass-quick-item span {
  display: flex;
  justify-content: space-between;
  gap: 8px;
}
.v2-nav-config__glass-quick-item b {
  font-weight: 600;
}
.v2-nav-config__glass-quick-item input[type='range'] {
  width: 100%;
  accent-color: var(--feige-primary);
}
.v2-nav-config__glass-quick-item small {
  color: var(--feige-text-secondary);
  font-size: 11px;
  line-height: 1.3;
}
.v2-nav-config__base-lib {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
  margin-top: 16px;
  padding: 12px 14px;
  border: 1px dashed var(--feige-primary-text);
  border-radius: 12px;
  background: color-mix(in srgb, var(--feige-primary) 6%, transparent);
}
.v2-nav-config__base-lib > div {
  display: flex;
  flex-direction: column;
  gap: 3px;
}
.v2-nav-config__template-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(250px, 1fr));
  gap: 12px;
  max-height: 560px;
  overflow: auto;
}
.v2-nav-config__template-card {
  display: flex;
  flex-direction: column;
  gap: 7px;
  padding: 12px;
  border: 1px solid var(--feige-border-color-strong);
  border-radius: 12px;
  background: var(--feige-bg-elevated, #fff);
  color: inherit;
  text-align: left;
  cursor: pointer;
}
.v2-nav-config__template-card:hover {
  border-color: var(--feige-primary-text);
}
.v2-nav-config__template-card:focus-visible {
  outline: 3px solid var(--feige-primary-text);
  outline-offset: 2px;
}
.v2-nav-config__template-name {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 8px;
}
.v2-nav-config__template-name em {
  color: var(--feige-text-secondary);
  font-size: 11px;
  font-style: normal;
}
.v2-nav-config__template-card > small {
  color: var(--feige-text-secondary);
  font-size: 11px;
  line-height: 1.4;
}
.v2-nav-config__style-section {
  margin-top: 16px;
}
.v2-nav-config__style-section-head {
  display: flex;
  align-items: baseline;
  gap: 10px;
  flex-wrap: wrap;
}
.v2-nav-config__style-section-head strong {
  font-size: 13px;
}
.v2-nav-config__style-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(210px, 1fr));
  gap: 12px;
  margin-top: 12px;
}
.v2-nav-config__style-card {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 10px;
  border: 1px solid var(--feige-border-color-strong);
  border-radius: 12px;
  background: var(--feige-bg-elevated, #fff);
  color: inherit;
  text-align: left;
  cursor: pointer;
}
.v2-nav-config__style-card.is-active {
  border-color: var(--feige-primary-text);
  box-shadow: 0 0 0 1px var(--feige-primary-text) inset;
}
.v2-nav-config__style-card:focus-visible {
  outline: 3px solid var(--feige-primary-text);
  outline-offset: 2px;
}
.v2-nav-config__style-mini {
  position: relative;
  display: flex;
  align-items: center;
  justify-content: space-around;
  min-height: 54px;
  padding: 6px 8px;
  overflow: hidden;
}
.v2-nav-config__style-name-row {
  display: flex;
  align-items: center;
  gap: 6px;
}
.v2-nav-config__style-mode {
  font-size: 10px;
  font-style: normal;
  line-height: 1;
  padding: 2px 5px;
  border-radius: 4px;
  color: var(--feige-text-secondary);
  background: rgba(0, 0, 0, 0.06);
}
.v2-nav-config__style-mini-item {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 3px;
  padding: 3px 8px;
  border-radius: 12px;
}
.v2-nav-config__style-mini-item.is-raised {
  transform: translateY(-4px);
}
.v2-nav-config__style-mini-item.is-active {
  transform: scale(1.06);
}
.v2-nav-config__style-dot {
  width: 18px;
  height: 18px;
  border-radius: 50%;
  display: block;
  background-repeat: no-repeat;
  background-position: center;
}
.v2-nav-config__style-label {
  font-size: 9px;
  line-height: 1;
  max-width: 40px;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}
.v2-nav-config__style-name {
  font-size: 14px;
}
.v2-nav-config__style-desc {
  color: var(--feige-text-secondary);
  font-size: 12px;
  line-height: 1.4;
}
.v2-nav-config__menu-presets {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
  margin-top: 16px;
  padding-top: 14px;
  border-top: 1px dashed var(--feige-border-color-strong);
}
.v2-nav-config__menu-presets-title {
  grid-column: 1 / -1;
  font-size: 13px;
  font-weight: 600;
}
.v2-nav-config__menu-preset {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 8px 12px;
  border: 1px solid var(--feige-border-color-strong);
  border-radius: 10px;
  background: transparent;
  color: inherit;
  text-align: left;
  cursor: pointer;
}
.v2-nav-config__menu-preset:hover {
  border-color: var(--feige-primary-text);
  background: var(--feige-primary-5);
}
.v2-nav-config__menu-preset:focus-visible {
  outline: 2px solid var(--feige-primary-text);
  outline-offset: 2px;
}
.v2-nav-config__menu-preset strong {
  font-size: 13px;
}
.v2-nav-config__menu-preset small {
  color: var(--feige-text-secondary);
  font-size: 11px;
}
.v2-nav-config__skins {
  margin-bottom: 18px;
  padding-bottom: 16px;
  border-bottom: 1px dashed var(--feige-border-color-strong);
}
.v2-nav-config__skin-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
  margin-top: 12px;
}
.v2-nav-config__skin-card {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px;
  border: 1px solid var(--feige-border-color-strong);
  border-radius: 10px;
  background: transparent;
  color: inherit;
  text-align: left;
  cursor: pointer;
}
.v2-nav-config__skin-card:hover {
  background: var(--feige-primary-5);
}
.v2-nav-config__skin-card.is-active {
  border-color: var(--feige-primary-text);
  box-shadow: 0 0 0 2px var(--feige-primary-5);
}
.v2-nav-config__skin-preview {
  display: flex;
  flex-direction: column;
  gap: 3px;
  width: 34px;
  height: 34px;
  padding: 6px;
  box-sizing: border-box;
  border: 1px solid;
  border-radius: 8px;
  flex-shrink: 0;
}
.v2-nav-config__skin-preview i {
  display: block;
  width: 14px;
  height: 3px;
  border-radius: 2px;
  opacity: 0.8;
}
.v2-nav-config__skin-preview i.is-short {
  width: 9px;
  opacity: 0.45;
}
.v2-nav-config__skin-preview b {
  margin-top: auto;
  width: 14px;
  height: 4px;
  border-radius: 2px;
}
.v2-nav-config__skin-meta {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.v2-nav-config__skin-meta strong {
  font-size: 13px;
}
.v2-nav-config__skin-meta small {
  color: var(--feige-text-secondary);
  font-size: 11px;
  white-space: normal;
}
.v2-nav-config__skin-policy {
  display: flex;
  flex-wrap: wrap;
  gap: 16px;
  margin-top: 14px;
}
.v2-nav-config__skin-policy-item {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
}
</style>
