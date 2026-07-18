<template>
  <div
    class="block-renderer"
    :style="wrapperStyle"
  >
    <!-- 文本 -->
    <div
      v-if="type === 'text'"
      :style="textStyle"
    >
      {{ data.content }}
    </div>

    <!-- 标题 -->
    <div v-else-if="type === 'title'">
      <div :style="{ fontSize: (data.fontSize||20)+'px', color: data.color, fontWeight: data.fontWeight, textAlign: data.textAlign }">
        {{ data.content }}
      </div>
      <div
        v-if="data.subTitle"
        :style="{ fontSize: '13px', color: data.subColor, marginTop: '4px', textAlign: data.textAlign }"
      >
        {{ data.subTitle }}
      </div>
      <div
        v-if="data.showDivider"
        :style="{ height: '1px', background: data.dividerColor, marginTop: '8px' }"
      />
    </div>

    <!-- 按钮 -->
    <div
      v-else-if="type === 'button'"
      style="padding: 0"
    >
      <button
        :style="btnStyle"
        @click="noop"
      >
        {{ data.text }}
      </button>
    </div>

    <!-- 富文本 (XSS修复: 通过 DOMPurify 净化后渲染) -->
    <div
      v-else-if="type === 'rich-text'"
      :style="{ fontSize: (data.fontSize||14)+'px', color: data.color, lineHeight: 1.8 }"
      v-html="sanitizedHtml"
    />

    <!-- 图片 -->
    <div v-else-if="type === 'image'">
      <img
        v-if="data.src"
        :src="data.src"
        :style="imgStyle"
        loading="lazy"
      >
      <div
        v-else
        :style="{ width: data.width, height: (data.height||120)+'px', borderRadius: (data.borderRadius||8)+'px', background: '#f5f5f5', display: 'flex', alignItems: 'center', justifyContent: 'center', color: '#ccc', fontSize: '13px' }"
      >
        请上传图片
      </div>
    </div>

    <!-- 轮播图 -->
    <div
      v-else-if="type === 'carousel'"
      :style="{ height: (data.height||160)+'px', borderRadius: (data.borderRadius||12)+'px', overflow: 'hidden', background: '#f5f5f5', position: 'relative' }"
    >
      <template v-if="parsedImages.length">
        <img
          :src="parsedImages[0].src"
          style="width:100%;height:100%;object-fit:cover"
          loading="lazy"
        >
        <div style="position:absolute;bottom:8px;left:50%;transform:translateX(-50%);display:flex;gap:4px">
          <span
            v-for="(_, i) in parsedImages"
            :key="i"
            :style="{ width:'6px', height:'6px', borderRadius:'50%', background: i===0 ? '#4f46e5' : 'rgba(255,255,255,0.6)' }"
          />
        </div>
      </template>
      <div
        v-else
        style="display:flex;align-items:center;justify-content:center;height:100%;color:#ccc;font-size:13px"
      >
        请添加轮播图
      </div>
    </div>

    <!-- 视频 -->
    <div
      v-else-if="type === 'video'"
      :style="{ height: (data.height||200)+'px', borderRadius: (data.borderRadius||8)+'px', overflow: 'hidden', background: '#000', display: 'flex', alignItems: 'center', justifyContent: 'center' }"
    >
      <span
        v-if="!data.src"
        style="color:#666;font-size:13px"
      >请输入视频地址</span>
      <video
        v-else
        :src="data.src"
        :poster="data.poster"
        :controls="data.controls"
        :loop="data.loop"
        style="width:100%;height:100%;object-fit:cover"
        loading="lazy"
      />
    </div>

    <!-- 图片组 -->
    <div v-else-if="type === 'image-group'">
      <div
        v-if="data.layout === 'grid'"
        :style="{ display: 'grid', gridTemplateColumns: `repeat(${data.columns||3}, 1fr)`, gap: (data.gap||8)+'px' }"
      >
        <div
          v-for="(item, i) in parsedImages"
          :key="i"
          :style="{ height: (data.height||100)+'px', borderRadius: (data.borderRadius||8)+'px', overflow: 'hidden', background: '#f5f5f5' }"
        >
          <img
            v-if="item.src"
            :src="item.src"
            style="width:100%;height:100%;object-fit:cover"
            loading="lazy"
          >
          <div
            v-else
            style="display:flex;align-items:center;justify-content:center;height:100%;color:#ccc;font-size:12px"
          >
            图片{{ i+1 }}
          </div>
        </div>
      </div>
      <div
        v-else
        style="display:flex;gap:(data.gap||8)+'px';overflow-x:auto"
      >
        <div
          v-for="(item, i) in parsedImages"
          :key="i"
          :style="{ minWidth: (data.height||100)+'px', height: (data.height||100)+'px', borderRadius: (data.borderRadius||8)+'px', overflow: 'hidden', background: '#f5f5f5' }"
        >
          <img
            v-if="item.src"
            :src="item.src"
            style="width:100%;height:100%;object-fit:cover"
            loading="lazy"
          >
        </div>
      </div>
    </div>

    <!-- 宫格导航 -->
    <div
      v-else-if="type === 'grid'"
      :style="{ background: data.bgColor || '#fff' }"
    >
      <div :style="{ display: 'grid', gridTemplateColumns: `repeat(${data.columns||4}, 1fr)`, gap: '8px' }">
        <div
          v-for="(item, i) in parsedItems"
          :key="i"
          style="display:flex;flex-direction:column;align-items:center;gap:4px;cursor:pointer;padding:8px 0"
        >
          <span :style="{ fontSize: (data.iconSize||28)+'px' }">{{ item.icon }}</span>
          <span :style="{ fontSize: (data.textSize||12)+'px', color: data.textColor || '#333' }">{{ item.text }}</span>
        </div>
      </div>
    </div>

    <!-- 分割线 -->
    <div
      v-else-if="type === 'divider'"
      :style="{ height: (data.height||1)+'px', background: data.color || '#e8e8e8', margin: (data.margin||8)+'px 0', borderTop: data.dashed ? `1px dashed ${data.color}` : 'none', borderBottom: data.dashed ? 'none' : 'none' }"
    />

    <!-- 间距 -->
    <div
      v-else-if="type === 'spacer'"
      :style="{ height: (data.height||16)+'px', background: data.bgColor || '#f5f5f5' }"
    />

    <!-- 标签页 -->
    <div
      v-else-if="type === 'tabs'"
      :style="{ display: 'flex', borderBottom: '1px solid #f0f0f0', background: data.bgColor || '#fff' }"
    >
      <div
        v-for="(tab, i) in parsedList(data.tabs)"
        :key="i"
        :style="tabStyle(data, i, 0)"
      >
        {{ tab.text }}
      </div>
    </div>

    <!-- 卡片容器 -->
    <div
      v-else-if="type === 'card'"
      :style="{ background: data.bgColor || '#fff', borderRadius: (data.borderRadius||12)+'px', boxShadow: data.shadow ? '0 2px 12px rgba(0,0,0,0.08)' : 'none', overflow: 'hidden' }"
    >
      <div
        v-if="data.showTitle"
        :style="{ padding: '12px 16px', fontSize: '16px', fontWeight: '600', color: data.titleColor || '#333', borderBottom: '1px solid #f5f5f5' }"
      >
        {{ data.title }}
      </div>
      <div :style="{ padding: (data.bodyPadding||12)+'px', fontSize: '14px', color: '#666', lineHeight: 1.6 }">
        {{ data.content }}
      </div>
    </div>

    <!-- 弹性布局 -->
    <div
      v-else-if="type === 'flex'"
      :style="{ display: 'flex', flexDirection: data.direction, justifyContent: data.justify, alignItems: data.align, gap: (data.gap||8)+'px' }"
    >
      <div
        v-for="(child, i) in parsedChildren"
        :key="i"
        :style="{ background: child.bgColor, padding: '12px 16px', borderRadius: '6px', fontSize: '13px', flex: 1, textAlign: 'center' }"
      >
        {{ child.text }}
      </div>
    </div>

    <!-- 公告栏 -->
    <div
      v-else-if="type === 'notice'"
      :style="{ background: data.bgColor || '#fff7e6', padding: '8px 12px', display: 'flex', alignItems: 'center', gap: '8px' }"
    >
      <span style="font-size:16px">{{ data.icon || '📢' }}</span>
      <span :style="{ color: data.textColor || '#fa8c16', fontSize: '13px', overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap', flex: 1 }">{{ data.text }}</span>
    </div>

    <!-- 搜索栏 -->
    <div
      v-else-if="type === 'search-bar'"
      style="padding:0"
    >
      <div :style="{ background: data.bgColor || '#f5f5f5', borderRadius: data.shape === 'round' ? '20px' : '4px', padding: '8px 16px', display: 'flex', alignItems: 'center', gap: '8px' }">
        <span style="font-size:14px">🔍</span>
        <span :style="{ color: data.textColor || '#999', fontSize: '13px' }">{{ data.placeholder }}</span>
      </div>
    </div>

    <!-- 帖子列表 -->
    <div
      v-else-if="type === 'post-list'"
      style="padding:8px"
    >
      <div style="display:flex;gap:8px;flex-direction:column">
        <div
          v-for="i in 3"
          :key="i"
          :style="postCardStyle(data)"
        >
          <div
            v-if="data.showAuthor"
            style="display:flex;align-items:center;gap:8px;margin-bottom:8px"
          >
            <div style="width:28px;height:28px;border-radius:50%;background:#4f46e5;display:flex;align-items:center;justify-content:center;color:#fff;font-size:12px">
              U
            </div>
            <span style="font-size:13px;color:#666">用户{{ i }}</span>
          </div>
          <div style="display:flex;gap:8px">
            <div style="flex:1">
              <div style="font-size:14px;font-weight:600;margin-bottom:4px">
                示例帖子标题 {{ i }}
              </div>
              <div style="font-size:12px;color:#999;line-height:1.5">
                这是帖子的摘要内容，支持多行文字展示...
              </div>
            </div>
            <div
              v-if="data.showImage"
              style="width:60px;height:60px;border-radius:6px;background:#f0f0f0;display:flex;align-items:center;justify-content:center;font-size:20px"
            >
              🖼️
            </div>
          </div>
          <div
            v-if="data.showStats"
            style="font-size:12px;color:#999;margin-top:8px;display:flex;gap:12px"
          >
            <span>👍 {{ i * 3 }}</span><span>💬 {{ i * 2 }}</span><span>👁 {{ i * 10 }}</span>
          </div>
        </div>
      </div>
    </div>

    <!-- 商品卡片 -->
    <div v-else-if="type === 'product-card'">
      <div :style="{ display: 'grid', gridTemplateColumns: `repeat(${data.columns||2}, 1fr)`, gap: '8px' }">
        <div
          v-for="(item, i) in parsedProducts"
          :key="i"
          :style="{ background: '#fff', borderRadius: '8px', overflow: 'hidden', boxShadow: '0 1px 4px rgba(0,0,0,0.06)' }"
        >
          <div :style="{ height: '120px', background: '#f5f5f5', display: 'flex', alignItems: 'center', justifyContent: 'center', fontSize: '24px', color: '#ccc' }">
            <img
              v-if="item.image"
              :src="item.image"
              style="width:100%;height:100%;object-fit:cover"
              loading="lazy"
            >
            <span v-else>📦</span>
          </div>
          <div style="padding:8px">
            <div style="font-size:13px;font-weight:600;overflow:hidden;textOverflow:ellipsis;whiteSpace:nowrap">
              {{ item.title }}
            </div>
            <div style="display:flex;align-items:center;justify-content:space-between;margin-top:4px">
              <span
                v-if="data.showPrice"
                style="font-size:15px;color:#ff4d4f;font-weight:bold"
              >¥{{ item.price }}</span>
              <el-tag
                v-if="data.showTag && item.tag"
                size="small"
                type="danger"
              >
                {{ item.tag }}
              </el-tag>
            </div>
          </div>
        </div>
      </div>
    </div>

    <!-- 用户卡片 -->
    <div
      v-else-if="type === 'user-card'"
      :style="{ background: data.bgColor || '#fff', display: 'flex', alignItems: 'center', gap: '12px' }"
    >
      <div
        v-if="data.showAvatar"
        :style="{ width: (data.avatarSize||48)+'px', height: (data.avatarSize||48)+'px', borderRadius: '50%', background: 'linear-gradient(135deg, #667eea, #764ba2)', display: 'flex', alignItems: 'center', justifyContent: 'center', color: '#fff', fontSize: (data.avatarSize||48)*0.4+'px' }"
      >
        U
      </div>
      <div style="flex:1">
        <div
          v-if="data.showNickname"
          style="font-size:16px;font-weight:600"
        >
          用户昵称
        </div>
        <div style="display:flex;gap:8px;margin-top:2px">
          <span
            v-if="data.showScore"
            style="font-size:12px;color:#999"
          >积分: 1000</span>
          <span
            v-if="data.showLevel"
            style="font-size:12px;color:#4f46e5"
          >Lv.{{ data.level || 1 }}</span>
        </div>
      </div>
    </div>

    <!-- 倒计时 -->
    <div
      v-else-if="type === 'countdown'"
      :style="{ background: data.bgColor || '#4f46e5', color: data.textColor || '#fff', textAlign: 'center', fontSize: (data.fontSize||16)+'px', fontWeight: '600' }"
    >
      <span>{{ data.label }}</span>
      <span style="margin-left:8px;font-size:1.2em">00:00:00</span>
    </div>

    <!-- 优惠券 -->
    <div
      v-else-if="type === 'coupon'"
      :style="{ background: data.bgColor || '#ff4d4f', color: data.textColor || '#fff', borderRadius: (data.borderRadius||8)+'px', display: 'flex', alignItems: 'center', overflow: 'hidden', opacity: data.expired ? 0.5 : 1 }"
    >
      <div style="flex:0 0 auto;padding:12px 20px;text-align:center;border-right:2px dashed rgba(255,255,255,0.3)">
        <div style="font-size:24px;font-weight:bold">
          ¥{{ data.amount }}
        </div>
        <div style="font-size:11px;opacity:0.8">
          {{ data.unit }}
        </div>
      </div>
      <div style="flex:1;padding:12px">
        <div style="font-size:14px;font-weight:600">
          {{ data.title }}
        </div>
        <div style="font-size:12px;opacity:0.8;margin-top:2px">
          {{ data.desc }}
        </div>
      </div>
    </div>

    <!-- 排行榜 -->
    <div
      v-else-if="type === 'ranking'"
      :style="{ background: data.bgColor || '#fff', borderRadius: (data.borderRadius||12)+'px' }"
    >
      <div style="padding:12px 16px;font-size:16px;font-weight:600;border-bottom:1px solid #f5f5f5">
        {{ data.title }}
      </div>
      <div
        v-for="i in rankingLimit"
        :key="i"
        style="display:flex;align-items:center;gap:12px;padding:10px 16px"
      >
        <span :style="{ width:'24px', textAlign:'center', fontSize:'16px', fontWeight:'bold', color: i<=3 ? ['#ff4d4f','#fa8c16','#faad14'][i-1] : '#ccc' }">{{ i }}</span>
        <div
          v-if="data.showAvatar"
          :style="{ width:'32px',height:'32px',borderRadius:'50%',background:'#4f46e5',display:'flex',alignItems:'center',justifyContent:'center',color:'#fff',fontSize:'13px' }"
        >
          U{{ i }}
        </div>
        <span style="flex:1;font-size:14px">用户{{ i }}</span>
        <span
          v-if="data.showScore"
          style="font-size:13px;color:#4f46e5;font-weight:600"
        >{{ 1000 - i * 50 }}分</span>
      </div>
    </div>

    <!-- 活动卡片 -->
    <div
      v-else-if="type === 'activity-card'"
      :style="{ background: data.bgColor || '#fff', borderRadius: (data.borderRadius||12)+'px', overflow: 'hidden', boxShadow: '0 2px 12px rgba(0,0,0,0.08)' }"
    >
      <div :style="{ height: '140px', background: '#f5f5f5', display: 'flex', alignItems: 'center', justifyContent: 'center', fontSize: '32px', color: '#ccc' }">
        <img
          v-if="data.image"
          :src="data.image"
          style="width:100%;height:100%;object-fit:cover"
          loading="lazy"
        >
        <span v-else>🎯</span>
      </div>
      <div style="padding:12px 16px">
        <div style="font-size:16px;font-weight:600;margin-bottom:4px">
          {{ data.title }}
        </div>
        <div style="font-size:13px;color:#999;line-height:1.5;margin-bottom:8px">
          {{ data.desc }}
        </div>
        <div style="display:flex;gap:12px;font-size:12px;color:#999">
          <span v-if="data.startTime">🕐 {{ data.startTime }}</span>
          <span v-if="data.location">📍 {{ data.location }}</span>
        </div>
        <div style="margin-top:8px;font-size:12px;color:#4f46e5">
          已报名 {{ data.joinCount || 0 }} 人
        </div>
      </div>
    </div>

    <!-- 悬浮按钮 -->
    <div v-else-if="type === 'float-button'">
      <div :style="{ position: 'relative', display: 'flex', justifyContent: data.position.includes('right') ? 'flex-end' : 'flex-start' }">
        <div :style="{ width: (data.size||48)+'px', height: (data.size||48)+'px', borderRadius: '50%', background: data.bgColor, color: data.textColor, display: 'flex', alignItems: 'center', justifyContent: 'center', fontSize: (data.size||48)*0.5+'px', boxShadow: '0 4px 12px rgba(0,0,0,0.2)' }">
          {{ data.icon || '➕' }}
        </div>
      </div>
    </div>

    <!-- 自定义HTML (XSS修复: 通过 DOMPurify 净化) -->
    <div
      v-else-if="type === 'html'"
      v-html="sanitizedHtml"
    />

    <!-- 广告位 -->
    <div v-else-if="type === 'ad-banner'">
      <div
        v-if="data.src"
        :style="{ height: (data.height||80)+'px', borderRadius: (data.borderRadius||12)+'px', overflow: 'hidden' }"
      >
        <img
          :src="data.src"
          style="width:100%;height:100%;object-fit:cover"
          loading="lazy"
        >
      </div>
      <div
        v-else
        :style="{ height: (data.height||80)+'px', borderRadius: (data.borderRadius||12)+'px', background: 'linear-gradient(135deg, #667eea, #764ba2)', display: 'flex', alignItems: 'center', justifyContent: 'center', color: '#fff', fontSize: '14px' }"
      >
        广告位
      </div>
    </div>

    <!-- 步骤指引 -->
    <div
      v-else-if="type === 'step-guide'"
      :style="{ background: data.bgColor || '#fff', borderRadius: (data.borderRadius||12)+'px' }"
    >
      <div
        v-for="(step, i) in parsedList(data.steps)"
        :key="i"
        :style="{ display: 'flex', gap: '12px', padding: '12px 16px', position: 'relative' }"
      >
        <div :style="{ width: '32px', height: '32px', borderRadius: '50%', background: data.activeColor || '#4f46e5', color: '#fff', display: 'flex', alignItems: 'center', justifyContent: 'center', fontSize: '14px', fontWeight: 'bold', flexShrink: 0 }">
          <span v-if="!step.icon">{{ i + 1 }}</span>
          <span
            v-else
            style="font-size:16px"
          >{{ step.icon }}</span>
        </div>
        <div style="flex:1">
          <div style="font-size:14px;font-weight:600">
            {{ step.title }}
          </div>
          <div style="font-size:12px;color:#999;margin-top:2px">
            {{ step.desc }}
          </div>
        </div>
        <div
          v-if="i < parsedSteps.length - 1"
          :style="{ position: 'absolute', left: '32px', top: '44px', bottom: '-12px', width: '2px', background: data.activeColor || '#4f46e5', opacity: 0.2 }"
        />
      </div>
    </div>

    <!-- 数据统计 -->
    <div
      v-else-if="type === 'data-stats'"
      :style="{ background: data.bgColor || '#fff', borderRadius: (data.borderRadius||12)+'px', display: 'grid', gridTemplateColumns: `repeat(${data.columns||3}, 1fr)` }"
    >
      <div
        v-for="(stat, i) in parsedStats"
        :key="i"
        style="text-align:center;padding:12px"
      >
        <div style="font-size:24px">
          {{ stat.icon }}
        </div>
        <div style="font-size:20px;font-weight:bold;color:#4f46e5;margin-top:4px">
          {{ stat.value }}<span style="font-size:12px;color:#999;font-weight:normal;margin-left:2px">{{ stat.unit }}</span>
        </div>
        <div style="font-size:12px;color:#999;margin-top:2px">
          {{ stat.label }}
        </div>
      </div>
    </div>

    <!-- 默认 -->
    <div
      v-else
      style="padding:12px;color:#ccc;text-align:center;font-size:13px"
    >
      未知组件: {{ type }}
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, type CSSProperties } from 'vue'
import type { TableRecord } from '@/api'
import DOMPurify from 'dompurify'

const { type, data, preview: _preview } = defineProps<{
  type: string
  // eslint-disable-next-line @typescript-eslint/no-explicit-any
  data: Record<string, any>
  preview?: boolean
}>()

const noop = () => { /* noop */ }

// XSS防护: 对所有 v-html 内容进行 DOMPurify 净化
const sanitizedHtml = computed(() => {
  const raw = data.html || ''
  return DOMPurify.sanitize(raw, {
    ALLOWED_TAGS: ['p', 'br', 'b', 'i', 'strong', 'em', 'u', 's', 'a', 'img', 'ul', 'ol', 'li', 'h1', 'h2', 'h3', 'h4', 'h5', 'h6', 'blockquote', 'code', 'pre', 'span', 'div', 'table', 'thead', 'tbody', 'tr', 'th', 'td', 'hr'],
    ALLOWED_ATTR: ['href', 'src', 'alt', 'title', 'style', 'class', 'target', 'width', 'height'],
    ALLOW_DATA_ATTR: false,
  })
})

// 修复 A1: 运算符优先级BUG — 原代码 (data.limit||10 > 5 ? 5 : data.limit) 因优先级错误
// 实际执行为 data.limit || (10 > 5 ? 5 : data.limit)，导致 limit 为 truthy 时始终返回 limit
const rankingLimit = computed(() => {
  const limit = data.limit || 10
  return limit > 5 ? 5 : limit
})

// 记忆化: 用 computed 缓存 JSON.parse 结果，避免模板中重复调用导致每次渲染重新解析
const parseJson = (val: unknown): TableRecord[] => {
  try { return Array.isArray(val) ? val : JSON.parse((val as string) || '[]') } catch { return [] }
}

const parsedImages = computed(() => parseJson(data.images))
const parsedItems = computed(() => parseJson(data.items))
const parsedChildren = computed(() => parseJson(data.children))
const parsedProducts = computed(() => parseJson(data.products))
const parsedSteps = computed(() => parseJson(data.steps))
const parsedStats = computed(() => parseJson(data.stats))
// 兼容别名: 防止遗漏的 parsedList(data.xxx) 调用报错（实际应使用上述 computed 版本）
const parsedList = parseJson as (val: unknown) => TableRecord[]

const wrapperStyle = computed(() => ({
  marginTop: (data.marginTop || 0) + 'px',
  marginBottom: (data.marginBottom || 0) + 'px',
  marginLeft: (data.marginLeft || 0) + 'px',
  marginRight: (data.marginRight || 0) + 'px',
  paddingTop: (data.paddingTop || 0) + 'px',
  paddingBottom: (data.paddingBottom || 0) + 'px',
  borderRadius: (data.borderRadius || 0) + 'px',
  background: data.bgColor && data.bgColor !== 'transparent' ? data.bgColor : 'transparent',
  border: (data.borderWidth || 0) > 0 ? `${data.borderWidth}px solid ${data.borderColor || '#e8e8e8'}` : 'none',
  overflow: 'hidden',
}))

const textStyle = computed<CSSProperties>(() => ({
  fontSize: (data.fontSize || 14) + 'px',
  color: data.color || '#333',
  fontWeight: data.fontWeight || 'normal',
  textAlign: data.textAlign || 'left',
  lineHeight: data.lineHeight || 1.6,
  letterSpacing: (data.letterSpacing || 0) + 'px',
  wordBreak: 'break-word',
}))

const imgStyle = computed<CSSProperties>(() => ({
  width: data.width || '100%',
  height: (data.height || 120) + 'px',
  borderRadius: (data.borderRadius || 8) + 'px',
  objectFit: data.mode === 'aspectFill' ? 'cover' : data.mode === 'aspectFit' ? 'contain' : data.mode === 'center' ? 'contain' : 'fill',
  display: 'block',
}))

const btnStyle = computed(() => ({
  width: data.fullWidth ? '100%' : 'auto',
  padding: '8px 24px',
  background: data.bgColor,
  color: data.textColor,
  border: 'none',
  borderRadius: data.round ? '24px' : '6px',
  fontSize: (data.fontSize || 14) + 'px',
  fontWeight: data.bold ? 'bold' : 'normal',
  cursor: 'pointer',
}))

const postCardStyle = (d: TableRecord) => ({
  background: d.bgColor && d.bgColor !== 'transparent' ? d.bgColor : '#fff',
  borderRadius: '8px',
  padding: '12px',
  boxShadow: '0 1px 4px rgba(0,0,0,0.04)',
})

const tabStyle = (d: TableRecord, _i: number, active: number) => ({
  padding: '12px 16px',
  fontSize: '14px',
  fontWeight: active === 0 ? 'bold' : 'normal',
  color: active === 0 ? d.activeColor : d.inactiveColor,
  borderBottom: active === 0 ? `2px solid ${d.activeColor}` : '2px solid transparent',
  cursor: 'pointer',
  whiteSpace: 'nowrap',
})
</script>
