<template>
  <div class="fixture">
    <!-- 违规形状：注册表原文直渲（英文键/类型名/显示名直接摆给管理员） -->
    <span>{{ componentType }}</span>
    <span>{{ actionType }}</span>
    <el-tag :title="actionType" />
    <el-tag :label="m.actionType" />
    <span>{{ item.displayName }}</span>
    <el-input :placeholder="source.displayName" />
    <span v-text="componentType" />
    <span>{{ schema.description }}</span>
    <el-tag :title="manifest.description" />
    <span>{{
      componentType
    }}</span>
    <el-tooltip
      :title="cond
        ? actionType
        : ''"
    />
    <!-- 安全形状：标签管线族豁免（族模式 /\b\w*(?:Name|Label|Desc|Display|Category)\w*\s*\(/） -->
    <span>{{ componentNameOf(componentType) }}</span>
    <el-tag :title="actionDescOf(actionType)" />
    <span>{{ actionEdit ? actionFieldLabelOf(actionEdit.actionType, field.key, field.label) : field.label }}</span>
    <!-- 安全形状：映射后的描述符叫 desc（2026-10-14 改名后原文/映射读写出语法区别） -->
    <span>{{ field.desc }}</span>
    <el-tag :title="itemProp.desc ?? undefined" />
    <!-- 安全形状：非渲染位不收 -->
    <el-option :key="m.componentType" :value="m.actionType" :label="actionNameOf(m.actionType)" />
    <span :data-test="`prop-${componentType}`" />
    <span v-if="componentType === 'text'" />
    <button @click="pick(actionType)" />
    <el-select :model-value="actionEdit.actionType" />
    <!-- 安全形状：模板字面量里原文被管线包裹（page-editor-v3 数据源候选的真实形状） -->
    <el-option :label="`${dataSourceNameOf(source.sourceId, source.displayName)}（${source.sourceId}）`" />
    <span>{{ t('some.key') }}</span>
    <span>{{ pe('common.ok') }}</span>
  </div>
</template>

<script setup lang="ts">
// 脚本层不在门禁范围：注册表原文只在脚本里被送进管线（数据流分析缺口，靠评审兜）
const rawName = manifest.displayName
const rawKey = manifest.componentType
// 脚本层字符串里长得像"渲染位"的文本同样不是渲染位（动态拼模板的场景），不许误伤
const hint = '{{ componentType }}'
const attrShape = ':title="actionType"'
</script>
