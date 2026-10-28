<template>
  <div class="v2-feed-settings">
    <el-card>
      <template #header>
        <div class="v2-feed-settings__bar">
          <span class="v2-feed-settings__title">Feed 推荐设置</span>
          <el-tag size="small">版本 {{ version }}</el-tag>
          <el-button :disabled="loading" @click="load">刷新</el-button>
        </div>
      </template>

      <el-alert
        type="info"
        :closable="false"
        show-icon
        title="推荐模式已接入设置中心（GET/PUT /api/v2/admin/forum/settings）"
        description="推荐模式经 forum_setting 键 feed.recommendMode 落库，保存后热生效（60s 缓存收敛）。ON=个性化叠加位（当前数据面为时间线）；OFF=纯时间线；COLD_START=新账号无信号回退近 14 天热门流。下方四项排序权重尚未在后端登记，保持禁用，不做假保存。"
      />

      <el-form
        v-if="values"
        label-width="140px"
        class="v2-feed-settings__form"
      >
        <el-form-item label="推荐状态">
          <el-radio-group v-model="modeDraft">
            <el-radio-button :value="1">ON（开启，默认）</el-radio-button>
            <el-radio-button :value="0">OFF（纯时间线）</el-radio-button>
            <el-radio-button :value="2">COLD_START（冷启动回退热门）</el-radio-button>
          </el-radio-group>
          <div class="v2-feed-settings__hint">
            该开关真实控制 GET /api/v2/feed 的 RECOMMEND/SCHOOL 分支：COLD_START 时回退热门流排序。
          </div>
        </el-form-item>

        <el-form-item label="时间权重">
          <el-input-number v-model="weightTime" :min="0" :max="100" disabled />
          <span class="v2-feed-settings__hint">时间衰减对排序的影响（0~100，待后端权重契约）</span>
        </el-form-item>

        <el-form-item label="互动权重">
          <el-input-number v-model="weightEngagement" :min="0" :max="100" disabled />
          <span class="v2-feed-settings__hint">点赞/评论/收藏对排序的影响（0~100，待后端权重契约）</span>
        </el-form-item>

        <el-form-item label="关注权重">
          <el-input-number v-model="weightFollow" :min="0" :max="100" disabled />
          <span class="v2-feed-settings__hint">关注关系对排序的影响（0~100，待后端权重契约）</span>
        </el-form-item>

        <el-form-item label="新内容加权">
          <el-input-number v-model="weightFresh" :min="0" :max="100" disabled />
          <span class="v2-feed-settings__hint">24 小时内新内容的额外曝光加权（0~100，待后端权重契约）</span>
        </el-form-item>

        <el-form-item label="变更理由">
          <el-input v-model="reason" type="textarea" :rows="2" maxlength="200"
                    placeholder="必填，2~200 字，进 forum_setting 行内审计" />
        </el-form-item>

        <el-form-item>
          <el-button type="primary" :disabled="loading || saving || !dirty" @click="save">
            {{ saving ? '保存中…' : '保存推荐模式' }}
          </el-button>
        </el-form-item>
      </el-form>
    </el-card>
  </div>
</template>

<script setup lang="ts">
/**
 * Feed 推荐设置 — 推荐模式已接真（2026-10-28）。
 *
 * 后端事实：
 *  - 复用通用设置端点 GET/PUT /api/v2/admin/forum/settings（不改 openapi）；
 *  - 键 feed.recommendMode 为 int 档位：0=OFF / 1=ON(默认) / 2=COLD_START；
 *  - 保存走 expectedVersion 乐观锁 + reason 必填（落 forum_setting.reason 行内审计）；
 *  - 后端 ContentApplicationService.recommendFeed() 每次请求经装配 Supplier 读该值，热生效。
 *
 * 排序权重（time/engagement/follow/fresh）后端尚未登记：保持 disabled，不发请求、不做假保存。
 */
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { getForumSettings, updateForumSettings } from '../../api/admin'
import type { AdminForumSettings } from '../../api/admin'
import { describeActionFailure } from '../shared/errors'

const MODE_KEY = 'feed.recommendMode'

const loading = ref(false)
const saving = ref(false)
const version = ref(0)
const values = ref<AdminForumSettings['values'] | null>(null)
const modeDraft = ref<0 | 1 | 2>(1)
const reason = ref('')

// 权重无后端：仅本地展示，禁用且不参与保存。
const weightTime = ref(40)
const weightEngagement = ref(30)
const weightFollow = ref(20)
const weightFresh = ref(10)

const currentMode = computed(() => Number(values.value?.[MODE_KEY] ?? 1))
const dirty = computed(() => values.value !== null && modeDraft.value !== currentMode.value)

async function load(): Promise<void> {
  loading.value = true
  try {
    const data = await getForumSettings()
    values.value = data.values
    version.value = data.version
    modeDraft.value = (Number(data.values?.[MODE_KEY] ?? 1) === 0 ? 0
      : Number(data.values?.[MODE_KEY] ?? 1) === 2 ? 2 : 1) as 0 | 1 | 2
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  } finally {
    loading.value = false
  }
}

async function save(): Promise<void> {
  const text = reason.value.trim()
  if (text.length < 2) {
    ElMessage.warning('变更理由为必填项（2~200 字）')
    return
  }
  if (!dirty.value) return
  saving.value = true
  try {
    const saved = await updateForumSettings({
      expectedVersion: version.value,
      reason: text,
      overrides: { [MODE_KEY]: modeDraft.value },
    })
    values.value = saved.values
    version.value = saved.version
    reason.value = ''
    ElMessage.success(`推荐模式已保存（版本 ${saved.version}），60s 内全实例收敛`)
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  } finally {
    saving.value = false
  }
}

defineExpose({ load, save, values, modeDraft, version, reason, dirty, weightTime, weightEngagement, weightFollow, weightFresh })

onMounted(() => {
  void load()
})
</script>

<style scoped>
.v2-feed-settings__bar {
  display: flex;
  align-items: center;
  gap: 12px;
}
.v2-feed-settings__title {
  font-weight: 600;
}
.v2-feed-settings__form {
  margin-top: 20px;
  max-width: 640px;
}
.v2-feed-settings__hint {
  margin-left: 12px;
  color: var(--feige-text-secondary, #646a73);
  font-size: 12px;
}
</style>
