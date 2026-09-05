<template>
  <div
    class="block-renderer"
    :style="wrapperStyle"
  >
    <div
      v-if="isSampleBusinessData"
      class="block-renderer__sample-data"
      data-testid="preview-sample-data"
      role="status"
    >
      {{ t('示例数据，仅用于编辑器预览') }}
    </div>

    <!-- 文本 -->
    <div
      v-if="type === 'text'"
      :style="textStyle"
    >
      {{ data.content }}
    </div>

    <!-- 标题 -->
    <div v-else-if="type === 'title'">
      <div :style="{ fontSize: toNumber(data.fontSize, 20)+'px', color: data.color, fontWeight: data.fontWeight, textAlign: data.textAlign }">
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
      :style="{ fontSize: toNumber(data.fontSize, 14)+'px', color: data.color, lineHeight: 1.8 }"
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
        :style="{ width: data.width, height: toNumber(data.height, 120)+'px', borderRadius: toNumber(data.borderRadius, 8)+'px', background: '#f5f5f5', display: 'flex', alignItems: 'center', justifyContent: 'center', color: '#ccc', fontSize: '13px' }"
      >{{ t('请上传图片') }}</div>
    </div>

    <!-- 轮播图 P2-29: 自动轮播 + 手动切换 -->
    <div
      v-else-if="type === 'carousel'"
      :style="{ height: toNumber(data.height, 160)+'px', borderRadius: toNumber(data.borderRadius, 12)+'px', overflow: 'hidden', background: '#f5f5f5', position: 'relative' }"
    >
      <template v-if="parsedImages.length">
        <img
          :src="parsedImages[carouselIndex]?.src || parsedImages[0]?.src"
          style="width:100%;height:100%;object-fit:cover;transition:opacity 0.5s"
          loading="lazy"
        >
        <div style="position:absolute;bottom:8px;left:50%;transform:translateX(-50%);display:flex;gap:4px">
          <span
            v-for="(_, i) in parsedImages"
            :key="i"
            :style="{ width:'6px', height:'6px', borderRadius:'50%', background: i===carouselIndex ? '#4f46e5' : 'rgba(255,255,255,0.6)', cursor: isInteractive ? 'pointer' : 'default' }"
            @click="handleCarouselIndicator(i)"
          />
        </div>
      </template>
      <div
        v-else
        style="display:flex;align-items:center;justify-content:center;height:100%;color:#ccc;font-size:13px"
      >{{ t('请添加轮播图') }}</div>
    </div>

    <!-- 视频 -->
    <div
      v-else-if="type === 'video'"
      :style="{ height: toNumber(data.height, 200)+'px', borderRadius: toNumber(data.borderRadius, 8)+'px', overflow: 'hidden', background: '#000', display: 'flex', alignItems: 'center', justifyContent: 'center' }"
    >
      <span
        v-if="!data.src"
        style="color:#666;font-size:13px"
      >{{ t('请输入视频地址') }}</span>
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
        :style="{ display: 'grid', gridTemplateColumns: `repeat(${toNumber(data.columns, 3)}, 1fr)`, gap: toNumber(data.gap, 8)+'px' }"
      >
        <div
          v-for="(item, i) in parsedImages"
          :key="i"
          :style="{ height: toNumber(data.height, 100)+'px', borderRadius: toNumber(data.borderRadius, 8)+'px', overflow: 'hidden', background: '#f5f5f5' }"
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
        :style="{ display: 'flex', gap: toNumber(data.gap, 8)+'px', overflowX: 'auto' }"
      >
        <div
          v-for="(item, i) in parsedImages"
          :key="i"
          :style="{ minWidth: toNumber(data.height, 100)+'px', height: toNumber(data.height, 100)+'px', borderRadius: toNumber(data.borderRadius, 8)+'px', overflow: 'hidden', background: '#f5f5f5' }"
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
      <div :style="{ display: 'grid', gridTemplateColumns: `repeat(${toNumber(data.columns, 4)}, 1fr)`, gap: '8px' }">
        <div
          v-for="(item, i) in parsedItems"
          :key="i"
          style="display:flex;flex-direction:column;align-items:center;gap:4px;cursor:pointer;padding:8px 0"
        >
          <span :style="{ fontSize: toNumber(data.iconSize, 28)+'px' }">{{ item.icon }}</span>
          <span :style="{ fontSize: toNumber(data.textSize, 12)+'px', color: data.textColor || '#333' }">{{ item.text }}</span>
        </div>
      </div>
    </div>

    <!-- 分割线 -->
    <div
      v-else-if="type === 'divider'"
      :style="{ height: toNumber(data.height, 1)+'px', background: data.color || '#e8e8e8', margin: toNumber(data.margin, 8)+'px 0', borderTop: data.dashed ? `1px dashed ${data.color}` : 'none', borderBottom: data.dashed ? 'none' : 'none' }"
    />

    <!-- 间距 -->
    <div
      v-else-if="type === 'spacer'"
      :style="{ height: toNumber(data.height, 16)+'px', background: data.bgColor || '#f5f5f5' }"
    />

    <!-- 标签页 P2-28: 点击切换激活项 -->
    <div
      v-else-if="type === 'tabs'"
      :style="{ display: 'flex', borderBottom: '1px solid #f0f0f0', background: data.bgColor || '#fff' }"
    >
      <div
        v-for="(tab, i) in parsedList(data.tabs)"
        :key="i"
        :style="tabStyle(data, i)"
        @click="handleTabClick(i)"
      >
        {{ tab.text }}
      </div>
    </div>

    <!-- 卡片容器 -->
    <div
      v-else-if="type === 'card'"
      :style="{ background: data.bgColor || '#fff', borderRadius: toNumber(data.borderRadius, 12)+'px', boxShadow: data.shadow ? '0 2px 12px rgba(0,0,0,0.08)' : 'none', overflow: 'hidden' }"
    >
      <div
        v-if="data.showTitle"
        :style="{ padding: '12px 16px', fontSize: '16px', fontWeight: '600', color: data.titleColor || '#333', borderBottom: '1px solid #f5f5f5' }"
      >
        {{ data.title }}
      </div>
      <div :style="{ padding: toNumber(data.bodyPadding, 12)+'px', fontSize: '14px', color: '#666', lineHeight: 1.6 }">
        {{ data.content }}
      </div>
    </div>

    <!-- 弹性布局 -->
    <div
      v-else-if="type === 'flex'"
      :style="{ display: 'flex', flexDirection: data.direction, justifyContent: data.justify, alignItems: data.align, gap: toNumber(data.gap, 8)+'px' }"
    >
      <div
        v-for="(child, i) in parsedChildren"
        :key="i"
        :style="flexChildStyle(child)"
      >
        {{ child.text }}
      </div>
    </div>

    <!-- 公告栏 P2-27: 滚动动画 -->
    <div
      v-else-if="type === 'notice'"
      :style="{ background: `linear-gradient(90deg, ${data.bgColor || '#fff7e6'}, ${data.bgColor || '#fff7e6'}dd)`, padding: '8px 12px', display: 'flex', alignItems: 'center', gap: '8px', borderRadius: toNumber(data.borderRadius, 0)+'px' }"
    >
      <span style="font-size:16px;flex-shrink:0">{{ data.icon || '📢' }}</span>
      <div style="flex:1;overflow:hidden">
        <span
          v-if="data.scrollable"
          class="notice-scroll-text"
          :style="{ color: data.textColor || '#fa8c16', fontSize: '13px', display: 'inline-block', whiteSpace: 'nowrap', animation: `notice-scroll ${data.speed || 60}s linear infinite` }"
        >{{ data.text }}</span>
        <span
          v-else
          :style="{ color: data.textColor || '#fa8c16', fontSize: '13px', display: 'block', overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }"
        >{{ data.text }}</span>
      </div>
    </div>

    <!-- 搜索栏 P2-32: 点击交互 -->
    <div
      v-else-if="type === 'search-bar'"
      style="padding:0"
    >
      <div
        :style="{ background: data.bgColor || '#f5f5f5', borderRadius: data.shape === 'round' ? '20px' : '4px', padding: '8px 16px', display: 'flex', alignItems: 'center', gap: '8px', cursor: isInteractive && data.actionType === 'navigate' ? 'pointer' : 'default' }"
        @click="handleSearchClick"
      >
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
            <span style="font-size:13px;color:#666">{{ t('用户') }}{{ i }}</span>
          </div>
          <div style="display:flex;gap:8px">
            <div style="flex:1">
              <div style="font-size:14px;font-weight:600;margin-bottom:4px">
                {{ t('示例帖子标题') }} {{ i }}
              </div>
              <div style="font-size:12px;color:#999;line-height:1.5">
                {{ t('这是帖子的摘要内容，支持多行文字展示...') }}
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
      <div :style="{ display: 'grid', gridTemplateColumns: `repeat(${toNumber(data.columns, 2)}, 1fr)`, gap: '8px' }">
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
        :style="{ width: toNumber(data.avatarSize, 48)+'px', height: toNumber(data.avatarSize, 48)+'px', borderRadius: '50%', background: 'linear-gradient(135deg, #667eea, #764ba2)', display: 'flex', alignItems: 'center', justifyContent: 'center', color: '#fff', fontSize: toNumber(data.avatarSize, 48)*0.4+'px' }"
      >
        U
      </div>
      <div style="flex:1">
        <div
          v-if="data.showNickname"
          style="font-size:16px;font-weight:600"
        >{{ t('用户昵称') }}</div>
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

    <!-- 倒计时 P2-26: 实时倒计时 -->
    <div
      v-else-if="type === 'countdown'"
      :style="{ background: `linear-gradient(135deg, ${data.bgColor || '#4f46e5'}, ${data.bgColor || '#6366f1'})`, color: data.textColor || '#fff', textAlign: 'center', padding: toNumber(data.paddingTop, 12)+'px 16px', borderRadius: toNumber(data.borderRadius, 8)+'px' }"
    >
      <div :style="{ fontSize: toNumber(data.fontSize, 16)+'px', fontWeight: 600, marginBottom: '8px', opacity: 0.9 }">{{ data.label }}</div>
      <div style="display:flex;align-items:center;justify-content:center;gap:6px">
        <div style="display:flex;flex-direction:column;align-items:center">
          <div style="background:rgba(255,255,255,0.2);border-radius:6px;padding:4px 10px;font-size:1.4em;font-weight:800;min-width:36px">{{ String(countdownTime.days).padStart(2, '0') }}</div>
          <span style="font-size:10px;opacity:0.7;margin-top:2px">天</span>
        </div>
        <span style="font-size:1.2em;opacity:0.5">:</span>
        <div style="display:flex;flex-direction:column;align-items:center">
          <div style="background:rgba(255,255,255,0.2);border-radius:6px;padding:4px 10px;font-size:1.4em;font-weight:800;min-width:36px">{{ String(countdownTime.hours).padStart(2, '0') }}</div>
          <span style="font-size:10px;opacity:0.7;margin-top:2px">时</span>
        </div>
        <span style="font-size:1.2em;opacity:0.5">:</span>
        <div style="display:flex;flex-direction:column;align-items:center">
          <div style="background:rgba(255,255,255,0.2);border-radius:6px;padding:4px 10px;font-size:1.4em;font-weight:800;min-width:36px">{{ String(countdownTime.minutes).padStart(2, '0') }}</div>
          <span style="font-size:10px;opacity:0.7;margin-top:2px">分</span>
        </div>
        <span style="font-size:1.2em;opacity:0.5">:</span>
        <div style="display:flex;flex-direction:column;align-items:center">
          <div style="background:rgba(255,255,255,0.2);border-radius:6px;padding:4px 10px;font-size:1.4em;font-weight:800;min-width:36px">{{ String(countdownTime.seconds).padStart(2, '0') }}</div>
          <span style="font-size:10px;opacity:0.7;margin-top:2px">秒</span>
        </div>
      </div>
    </div>

    <!-- 优惠券 -->
    <div
      v-else-if="type === 'coupon'"
      :style="{ background: data.bgColor || '#ff4d4f', color: data.textColor || '#fff', borderRadius: toNumber(data.borderRadius, 8)+'px', display: 'flex', alignItems: 'center', overflow: 'hidden', opacity: data.expired ? 0.5 : 1 }"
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
      :style="{ background: data.bgColor || '#fff', borderRadius: toNumber(data.borderRadius, 12)+'px' }"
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
        <span style="flex:1;font-size:14px">{{ t('用户') }}{{ i }}</span>
        <span
          v-if="data.showScore"
          style="font-size:13px;color:#4f46e5;font-weight:600"
        >{{ 1000 - i * 50 }}分</span>
      </div>
    </div>

    <!-- 活动卡片 -->
    <div
      v-else-if="type === 'activity-card'"
      :style="{ background: data.bgColor || '#fff', borderRadius: toNumber(data.borderRadius, 12)+'px', overflow: 'hidden', boxShadow: '0 2px 12px rgba(0,0,0,0.08)' }"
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

    <!-- 悬浮按钮 P2-33: position 空值保护 -->
    <div v-else-if="type === 'float-button'">
      <div :style="{ position: 'relative', display: 'flex', justifyContent: (data.position || '').includes('right') ? 'flex-end' : 'flex-start' }">
        <div :style="{ width: toNumber(data.size, 48)+'px', height: toNumber(data.size, 48)+'px', borderRadius: '50%', background: data.bgColor, color: data.textColor, display: 'flex', alignItems: 'center', justifyContent: 'center', fontSize: toNumber(data.size, 48)*0.5+'px', boxShadow: '0 4px 12px rgba(0,0,0,0.2)' }">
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
        :style="{ height: toNumber(data.height, 80)+'px', borderRadius: toNumber(data.borderRadius, 12)+'px', overflow: 'hidden' }"
      >
        <img
          :src="data.src"
          style="width:100%;height:100%;object-fit:cover"
          loading="lazy"
        >
      </div>
      <div
        v-else
        :style="{ height: toNumber(data.height, 80)+'px', borderRadius: toNumber(data.borderRadius, 12)+'px', background: 'linear-gradient(135deg, #667eea, #764ba2)', display: 'flex', alignItems: 'center', justifyContent: 'center', color: '#fff', fontSize: '14px' }"
      >{{ t('广告位') }}</div>
    </div>

    <!-- 步骤指引 P2-34: 统一使用 parsedSteps -->
    <div
      v-else-if="type === 'step-guide'"
      :style="{ background: data.bgColor || '#fff', borderRadius: toNumber(data.borderRadius, 12)+'px' }"
    >
      <div
        v-for="(step, i) in parsedSteps"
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
      :style="{ background: data.bgColor || '#fff', borderRadius: toNumber(data.borderRadius, 12)+'px', display: 'grid', gridTemplateColumns: `repeat(${toNumber(data.columns, 3)}, 1fr)` }"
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

    <!-- 天气组件 -->
    <div
      v-else-if="type === 'weather'"
      :style="weatherStyle"
    >
      <!-- 横条形 -->
      <div v-if="data.variant === 'horizontal'" style="display:flex;align-items:center;justify-content:space-between;gap:12px">
        <div style="display:flex;align-items:center;gap:12px">
          <span :style="{ fontSize: toNumber(data.iconSize, 28)+'px' }">{{ data.weatherIcon || '☀️' }}</span>
          <div>
            <div :style="{ fontSize: toNumber(data.tempFontSize, 32)+'px', fontWeight:'700', color: data.tempColor, lineHeight:1 }">{{ data.temp }}°</div>
            <div style="font-size:13px;opacity:0.8;margin-top:2px">{{ data.city }} · {{ data.weatherDesc }}</div>
          </div>
        </div>
        <div v-if="data.showHumidity || data.showWind" style="display:flex;gap:12px;font-size:12px;opacity:0.7">
          <span v-if="data.showHumidity">💧 {{ data.humidity }}</span>
          <span v-if="data.showWind">🌬️ {{ data.windSpeed }}</span>
        </div>
      </div>
      <!-- 方形 -->
      <div v-else-if="data.variant === 'square'" style="display:flex;flex-direction:column;align-items:center;text-align:center;padding:8px">
        <span :style="{ fontSize: toNumber(data.iconSize, 28)+'px' }">{{ data.weatherIcon || '☀️' }}</span>
        <div :style="{ fontSize: toNumber(data.tempFontSize, 32)+'px', fontWeight:'700', color: data.tempColor, lineHeight:1.2 }">{{ data.temp }}°</div>
        <div style="font-size:13px;opacity:0.8;margin-top:4px">{{ data.city }}</div>
        <div style="font-size:12px;opacity:0.6;margin-top:2px">{{ data.weatherDesc }}</div>
        <div v-if="data.showHumidity || data.showWind" style="display:flex;gap:12px;font-size:11px;opacity:0.6;margin-top:6px">
          <span v-if="data.showHumidity">💧 {{ data.humidity }}</span>
          <span v-if="data.showWind">🌬️ {{ data.windSpeed }}</span>
        </div>
      </div>
      <!-- 紧凑型 -->
      <div v-else-if="data.variant === 'compact'" style="display:flex;align-items:center;gap:8px">
        <span :style="{ fontSize: toNumber(data.iconSize, 28)+'px' }">{{ data.weatherIcon || '☀️' }}</span>
        <span :style="{ fontSize: toNumber(data.tempFontSize, 32)+'px', fontWeight:'700', color: data.tempColor }">{{ data.temp }}°</span>
        <span style="font-size:13px;opacity:0.7">{{ data.city }} {{ data.weatherDesc }}</span>
      </div>
      <!-- 玻璃拟态 -->
      <div v-else-if="data.variant === 'glass'" style="position:relative;overflow:hidden;border-radius:12px;padding:20px">
        <div :style="{ position:'absolute',inset:'0',background:`linear-gradient(135deg, ${data.gradientFrom||'#667eea'}, ${data.gradientTo||'#764ba2'})` }" />
        <div style="position:relative;display:flex;align-items:center;justify-content:space-between;gap:12px">
          <div style="display:flex;align-items:center;gap:12px">
            <span :style="{ fontSize: toNumber(data.iconSize, 28)+'px' }">{{ data.weatherIcon || '☀️' }}</span>
            <div>
              <div :style="{ fontSize: toNumber(data.tempFontSize, 32)+'px', fontWeight:'700', color:'#fff', lineHeight:1 }">{{ data.temp }}°</div>
              <div style="font-size:13px;color:rgba(255,255,255,0.9);margin-top:2px">{{ data.city }} · {{ data.weatherDesc }}</div>
            </div>
          </div>
          <div v-if="data.showHumidity || data.showWind" style="display:flex;gap:12px;font-size:12px;color:rgba(255,255,255,0.8)">
            <span v-if="data.showHumidity">💧 {{ data.humidity }}</span>
            <span v-if="data.showWind">🌬️ {{ data.windSpeed }}</span>
          </div>
        </div>
      </div>
      <!-- 详细型 -->
      <div v-else-if="data.variant === 'detailed'" style="position:relative;overflow:hidden;border-radius:12px;padding:20px">
        <div :style="{ position:'absolute',inset:'0',background:`linear-gradient(135deg, ${data.gradientFrom||'#667eea'}, ${data.gradientTo||'#764ba2'})` }" />
        <div style="position:relative">
          <div style="display:flex;align-items:flex-start;justify-content:space-between">
            <div>
              <div style="font-size:14px;color:rgba(255,255,255,0.9)">{{ data.city }}</div>
              <div :style="{ fontSize: toNumber(data.tempFontSize, 32)+'px', fontWeight:'700', color:'#fff', lineHeight:1.2 }">{{ data.temp }}°</div>
              <div style="font-size:13px;color:rgba(255,255,255,0.8)">{{ data.weatherDesc }}</div>
            </div>
            <span :style="{ fontSize: toNumber(data.iconSize, 28)+'px' }">{{ data.weatherIcon || '☀️' }}</span>
          </div>
          <div style="display:flex;gap:16px;margin-top:16px;padding-top:12px;border-top:1px solid rgba(255,255,255,0.15)">
            <div v-if="data.showHumidity" style="display:flex;flex-direction:column;align-items:center;flex:1">
              <span style="font-size:20px">💧</span>
              <span style="font-size:11px;color:rgba(255,255,255,0.7);margin-top:2px">湿度</span>
              <span style="font-size:14px;color:#fff;font-weight:600">{{ data.humidity }}</span>
            </div>
            <div v-if="data.showWind" style="display:flex;flex-direction:column;align-items:center;flex:1">
              <span style="font-size:20px">🌬️</span>
              <span style="font-size:11px;color:rgba(255,255,255,0.7);margin-top:2px">风力</span>
              <span style="font-size:14px;color:#fff;font-weight:600">{{ data.windSpeed }}</span>
            </div>
          </div>
        </div>
      </div>
    </div>

    <!-- 进度条 -->
    <div v-else-if="type === 'progress-bar'">
      <div v-if="data.labelPosition === 'top'" style="display:flex;justify-content:space-between;margin-bottom:6px">
        <span style="font-size:13px;color:#666">{{ data.labelText || (data.value + '%') }}</span>
      </div>
      <div style="display:flex;align-items:center;gap:8px">
        <div :style="{ flex:1, height:toNumber(data.height, 12)+'px', background:data.trackColor||'#e8e8e8', borderRadius:toNumber(data.borderRadius, 6)+'px', overflow:'hidden', position:'relative' }">
          <div :style="progressBarStyle" />
        </div>
        <span v-if="data.showLabel && data.labelPosition === 'right'" style="font-size:13px;color:#666;min-width:40px;text-align:right">{{ data.labelText || (data.value + '%') }}</span>
      </div>
      <div v-if="data.showLabel && data.labelPosition === 'inside'" style="position:relative">
        <span style="position:absolute;right:8px;top:50%;transform:translateY(-50%);font-size:11px;color:#fff;font-weight:600">{{ data.labelText || (data.value + '%') }}</span>
      </div>
    </div>

    <!-- 圆环进度 -->
    <div
      v-else-if="type === 'progress-ring'"
      style="display:flex;flex-direction:column;align-items:center;justify-content:center"
    >
      <div :style="{ position:'relative', width:toNumber(data.size, 120)+'px', height:toNumber(data.size, 120)+'px' }">
        <svg :width="toNumber(data.size, 120)" :height="toNumber(data.size, 120)" style="transform:rotate(-90deg)">
          <defs>
            <linearGradient :id="'ring-grad-' + toNumber(data.size, 120)" x1="0%" y1="0%" x2="100%" y2="100%">
              <stop offset="0%" :stop-color="data.ringColor||'#4f46e5'" />
              <stop offset="100%" :stop-color="data.ringColorTo||'#6366f1'" />
            </linearGradient>
          </defs>
          <circle
            :cx="toNumber(data.size, 120)/2"
            :cy="toNumber(data.size, 120)/2"
            :r="(toNumber(data.size, 120) - toNumber(data.strokeWidth, 8)) / 2"
            :fill="'none'"
            :stroke="data.trackColor||'#e8e8e8'"
            :stroke-width="toNumber(data.strokeWidth, 8)"
          />
          <circle
            :cx="toNumber(data.size, 120)/2"
            :cy="toNumber(data.size, 120)/2"
            :r="(toNumber(data.size, 120) - toNumber(data.strokeWidth, 8)) / 2"
            :fill="'none'"
            :stroke="'url(#ring-grad-' + toNumber(data.size, 120) + ')'"
            :stroke-width="toNumber(data.strokeWidth, 8)"
            :stroke-linecap="'round'"
            :stroke-dasharray="progressRingCircumference"
            :stroke-dashoffset="progressRingOffset"
            style="transition:stroke-dashoffset 0.6s ease"
          />
        </svg>
        <div v-if="data.showLabel" style="position:absolute;top:50%;left:50%;transform:translate(-50%,-50%);text-align:center">
          <div :style="{ fontSize:toNumber(data.labelFontSize, 20)+'px', fontWeight:'700', color:data.labelColor||'#333' }">{{ data.labelText || (data.value + '%') }}</div>
        </div>
      </div>
    </div>

    <!-- 统计卡片 -->
    <div
      v-else-if="type === 'stat-card'"
      :style="statCardStyle"
    >
      <div :style="{ display:'flex', alignItems:'center', gap:'16px', flexDirection: data.layout === 'vertical' ? 'column' : 'row' }">
        <div :style="{ width:'48px', height:'48px', borderRadius:'12px', background:data.iconBg||'rgba(255,255,255,0.2)', display:'flex', alignItems:'center', justifyContent:'center', fontSize:'24px', flexShrink:0 }">
          {{ data.icon || '📊' }}
        </div>
        <div :style="{ flex:1, textAlign: data.layout === 'vertical' ? 'center' : 'left' }">
          <div :style="{ fontSize:'12px', opacity:0.8, color:data.textColor||'#fff' }">{{ data.label }}</div>
          <div style="display:flex;align-items:baseline;gap:4px;justify-content:flex-start">
            <span :style="{ fontSize:'28px', fontWeight:'800', color:data.textColor||'#fff' }">{{ data.value }}</span>
            <span :style="{ fontSize:'13px', opacity:0.7, color:data.textColor||'#fff' }">{{ data.unit }}</span>
          </div>
          <div v-if="data.trendType !== 'none' && data.trend" :style="{ fontSize:'12px', marginTop:'2px', color: data.trendType === 'up' ? '#4ade80' : '#f87171' }">
            {{ data.trendType === 'up' ? '↑' : '↓' }} {{ data.trend }}%
          </div>
        </div>
      </div>
    </div>

    <!-- 图标列表 -->
    <div v-else-if="type === 'icon-list'">
      <div
        v-for="(item, i) in parsedIconList"
        :key="i"
        :style="{ display:'flex', alignItems:'center', gap:'12px', padding:'12px 16px', cursor:'pointer', borderBottom: (data.showDivider && i < parsedIconList.length - 1) ? '1px solid #f5f5f5' : 'none' }"
      >
        <div :style="{ width:'36px', height:'36px', borderRadius:'8px', background:data.iconBg||'#f5f3ff', display:'flex', alignItems:'center', justifyContent:'center', fontSize:'18px', flexShrink:0 }">
          {{ item.icon || '📋' }}
        </div>
        <div style="flex:1">
          <div :style="{ fontSize:toNumber(data.textSize, 14)+'px', fontWeight:'600', color:'#333' }">{{ item.text }}</div>
          <div v-if="item.desc" :style="{ fontSize:toNumber(data.descSize, 12)+'px', color:'#999', marginTop:'2px' }">{{ item.desc }}</div>
        </div>
        <span v-if="data.showArrow" style="color:#ccc;font-size:16px">›</span>
      </div>
    </div>

    <!-- 联系人卡片 -->
    <div
      v-else-if="type === 'contact-card'"
      :style="{ background:`linear-gradient(135deg, ${data.gradientFrom||'#667eea'}, ${data.gradientTo||'#764ba2'})`, borderRadius:toNumber(data.borderRadius, 16)+'px', padding:toNumber(data.paddingTop, 20)+'px '+(16)+'px', color:'#fff', overflow:'hidden' }"
    >
      <div style="display:flex;align-items:center;gap:16px">
        <div v-if="data.avatar" style="width:56px;height:56px;border-radius:50%;overflow:hidden;flex-shrink:0;border:2px solid rgba(255,255,255,0.3)">
          <img :src="data.avatar" style="width:100%;height:100%;object-fit:cover" loading="lazy">
        </div>
        <div v-else style="width:56px;height:56px;border-radius:50%;background:rgba(255,255,255,0.2);display:flex;align-items:center;justify-content:center;font-size:22px;font-weight:700;flex-shrink:0">
          {{ (data.name || 'U')[0] }}
        </div>
        <div>
          <div style="font-size:18px;font-weight:700">{{ data.name }}</div>
          <div style="font-size:13px;opacity:0.8;margin-top:2px">{{ data.position }}</div>
        </div>
      </div>
      <div style="margin-top:16px;display:flex;flex-direction:column;gap:8px">
        <div style="display:flex;align-items:center;gap:8px;font-size:13px;opacity:0.9">
          <span>📞</span><span>{{ data.phone }}</span>
        </div>
        <div v-if="data.showEmail && data.email" style="display:flex;align-items:center;gap:8px;font-size:13px;opacity:0.9">
          <span>✉️</span><span>{{ data.email }}</span>
        </div>
        <div v-if="data.showAddress && data.address" style="display:flex;align-items:flex-start;gap:8px;font-size:13px;opacity:0.9">
          <span>📍</span><span>{{ data.address }}</span>
        </div>
      </div>
      <div v-if="data.showCallButton" style="margin-top:16px">
        <button style="width:100%;padding:10px;border:none;border-radius:8px;background:rgba(255,255,255,0.2);color:#fff;font-size:14px;font-weight:600;cursor:pointer;backdrop-filter:blur(4px)">
          📞 拨打电话
        </button>
      </div>
    </div>

    <!-- 标签云 -->
    <div v-else-if="type === 'tag-cloud'">
      <div v-if="data.layout === 'scroll'" style="display:flex;gap:8px;overflow-x:auto;padding:4px 0">
        <span
          v-for="(tag, i) in parsedTags"
          :key="i"
          :style="tagStyle(tag)"
        >{{ tag.text }}</span>
      </div>
      <div
        v-else
        :style="{ display: 'flex', flexWrap: 'wrap', gap: toNumber(data.gap, 8) + 'px', padding: '4px 0' }"
      >
        <span
          v-for="(tag, i) in parsedTags"
          :key="i"
          :style="tagStyle(tag)"
        >{{ tag.text }}</span>
      </div>
    </div>

    <!-- 渐变标题栏 -->
    <div
      v-else-if="type === 'gradient-header'"
      :style="{ background:`linear-gradient(135deg, ${data.gradientFrom||'#667eea'}, ${data.gradientTo||'#764ba2'})`, height:toNumber(data.height, 120)+'px', borderRadius:toNumber(data.borderRadius, 0)+'px', display:'flex', alignItems:'center', padding:'0 20px', gap:'16px', overflow:'hidden' }"
    >
      <span v-if="data.showIcon" :style="{ fontSize:toNumber(data.iconSize, 40)+'px' }">{{ data.icon || '🍲' }}</span>
      <div :style="{ textAlign:data.textAlign||'left', flex:1 }">
        <div :style="{ fontSize:toNumber(data.titleSize, 24)+'px', fontWeight:'800', color:data.textColor||'#fff', lineHeight:1.3 }">{{ data.title }}</div>
        <div v-if="data.subtitle" :style="{ fontSize:toNumber(data.subtitleSize, 14)+'px', color:data.textColor||'#fff', opacity:0.8, marginTop:'4px' }">{{ data.subtitle }}</div>
      </div>
    </div>

    <!-- 二维码展示 (#134修复: 集成 qrcode 库生成真实二维码) -->
    <div
      v-else-if="type === 'qrcode-display'"
      :style="{ background:data.bgColor||'#fff', borderRadius:toNumber(data.borderRadius, 16)+'px', padding:toNumber(data.paddingTop, 24)+'px 20px', textAlign:'center' }"
    >
      <div v-if="data.showTitle" style="font-size:16px;font-weight:700;color:#333;margin-bottom:4px">{{ data.title }}</div>
      <div v-if="data.showDesc" style="font-size:13px;color:#999;margin-bottom:16px">{{ data.desc }}</div>
      <div :style="{ width:toNumber(data.qrSize, 160)+'px', height:toNumber(data.qrSize, 160)+'px', margin:'0 auto', background:'#f5f5f5', borderRadius:'12px', display:'flex', alignItems:'center', justifyContent:'center', border:'1px solid #e8e8e8', overflow:'hidden' }">
        <img v-if="qrCodeDataUrl" :src="qrCodeDataUrl" :style="{ width:toNumber(data.qrSize, 160)+'px', height:toNumber(data.qrSize, 160)+'px' }" alt="QR Code">
        <span v-else style="font-size:48px;color:#999">📋</span>
      </div>
    </div>

    <!-- ============ P2-31: 20个业务组件渲染分支 ============ -->

    <!-- 跑腿订单列表 -->
    <div
      v-else-if="type === 'errand-list'"
      style="padding:8px"
    >
      <div style="display:flex;gap:8px;flex-direction:column">
        <div
          v-for="i in 3"
          :key="i"
          style="background:#fff;border-radius:8px;padding:12px;box-shadow:0 1px 4px rgba(0,0,0,0.04)"
        >
          <div style="display:flex;justify-content:space-between;align-items:center">
            <span style="font-size:13px;color:#666">📦 跑腿订单 #{{ 1000 + i }}</span>
            <el-tag size="small" type="warning">待接单</el-tag>
          </div>
          <div style="font-size:14px;margin-top:6px">代取快递 / 代买奶茶</div>
          <div style="display:flex;justify-content:space-between;margin-top:8px">
        <span style="font-size:12px;color:#999">👤 {{ t('用户') }}{{ i }}</span>
        <span style="font-size:15px;color:#ff4d4f;font-weight:bold">¥{{ i * 5 + 3 }}</span>
          </div>
        </div>
      </div>
    </div>

    <!-- 抽奖转盘 -->
    <div
      v-else-if="type === 'lottery-wheel'"
      :style="{ background: data.bgColor || '#fff7e6', borderRadius: toNumber(data.borderRadius, 12)+'px', padding: '16px', textAlign: 'center' }"
    >
      <div style="font-size:18px;font-weight:700;margin-bottom:12px">{{ data.title || '幸运抽奖' }}</div>
      <div style="display:grid;grid-template-columns:repeat(3,1fr);gap:6px;max-width:200px;margin:0 auto">
        <div
          v-for="i in 9"
          :key="i"
          :style="{ padding:'12px 4px', borderRadius:'8px', background: i===5 ? '#ff4d4f' : '#fff', color: i===5 ? '#fff' : '#666', fontSize:'12px', fontWeight: i===5 ? '700' : '400', border:'1px solid #ffe0b2' }"
        >{{ i === 5 ? '🎉' : `奖品${i}` }}</div>
      </div>
      <div style="margin-top:12px;font-size:12px;color:#999">已有 {{ data.participantCount || 0 }} 人参与</div>
    </div>

    <!-- 打卡日历 -->
    <div
      v-else-if="type === 'clock-in-calendar'"
      :style="{ background: data.bgColor || '#fff', borderRadius: toNumber(data.borderRadius, 12)+'px', padding: '16px' }"
    >
      <div style="font-size:16px;font-weight:600;margin-bottom:12px">📅 打卡日历</div>
      <div style="display:grid;grid-template-columns:repeat(7,1fr);gap:4px;text-align:center">
        <div
          v-for="d in 28"
          :key="d"
          :style="{ padding:'6px 0', borderRadius:'4px', fontSize:'12px', background: d % 3 === 0 ? (data.accentColor || '#4f46e5') : '#f5f5f5', color: d % 3 === 0 ? '#fff' : '#666', fontWeight: d % 3 === 0 ? 'bold' : 'normal' }"
        >{{ d }}</div>
      </div>
      <div style="margin-top:12px;text-align:center;font-size:13px;color:#666">
        🔥 连续打卡 {{ data.continuousDays || 0 }} 天
      </div>
    </div>

    <!-- 评分卡片 -->
    <div
      v-else-if="type === 'rating-card'"
      :style="{ background: data.bgColor || '#fff', borderRadius: toNumber(data.borderRadius, 12)+'px', padding: '8px' }"
    >
      <div
        v-for="i in 3"
        :key="i"
        style="display:flex;align-items:center;gap:12px;padding:10px;border-bottom:1px solid #f5f5f5"
      >
        <div style="width:40px;height:40px;border-radius:8px;background:#f0f0f0;display:flex;align-items:center;justify-content:center;font-size:18px">📚</div>
        <div style="flex:1">
          <div style="font-size:14px;font-weight:600">课程/教师 {{ i }}</div>
          <div style="font-size:12px;color:#999;margin-top:2px">
            <span style="color:#faad14">★★★★★</span> {{ (4.5 + i * 0.1).toFixed(1) }}分 · {{ i * 28 }}条评价
          </div>
        </div>
      </div>
    </div>

    <!-- 悬赏任务列表 -->
    <div
      v-else-if="type === 'reward-list'"
      style="padding:8px"
    >
      <div
        v-for="i in 3"
        :key="i"
        style="background:#fff;border-radius:8px;padding:12px;margin-bottom:8px;box-shadow:0 1px 4px rgba(0,0,0,0.04)"
      >
        <div style="display:flex;justify-content:space-between;align-items:center">
          <span style="font-size:14px;font-weight:600">🎯 悬赏任务 {{ i }}</span>
          <el-tag size="small" type="success">进行中</el-tag>
        </div>
        <div style="font-size:12px;color:#999;margin-top:4px">帮助解答编程问题，提供详细思路</div>
        <div style="display:flex;justify-content:space-between;align-items:center;margin-top:8px">
          <span style="font-size:12px;color:#999">👤 发布者{{ i }}</span>
          <span style="font-size:16px;color:#ff4d4f;font-weight:bold">{{ i * 50 }} 积分</span>
        </div>
      </div>
    </div>

    <!-- 积分兑换商品 -->
    <div
      v-else-if="type === 'exchange-grid'"
      :style="{ background: data.bgColor || '#fff', borderRadius: toNumber(data.borderRadius, 12)+'px', padding: '8px' }"
    >
      <div :style="{ display: 'grid', gridTemplateColumns: `repeat(${toNumber(data.columns, 2)}, 1fr)`, gap: '8px' }">
        <div
          v-for="i in 4"
          :key="i"
          style="background:#f9f9f9;border-radius:8px;overflow:hidden"
        >
          <div style="height:80px;background:#f0f0f0;display:flex;align-items:center;justify-content:center;font-size:28px">🎁</div>
          <div style="padding:8px">
            <div style="font-size:13px;font-weight:600">兑换商品 {{ i }}</div>
            <div style="display:flex;justify-content:space-between;margin-top:4px">
              <span style="font-size:14px;color:#4f46e5;font-weight:bold">{{ i * 500 }} 积分</span>
              <span style="font-size:11px;color:#999">库存 {{ 20 - i * 3 }}</span>
            </div>
          </div>
        </div>
      </div>
    </div>

    <!-- 钱包余额卡片 -->
    <div
      v-else-if="type === 'wallet-card'"
      :style="{ background: `linear-gradient(135deg, ${data.accentColor || '#4f46e5'}, ${data.accentColor || '#6366f1'}99)`, borderRadius: toNumber(data.borderRadius, 12)+'px', padding: '20px', color: '#fff' }"
    >
      <div style="font-size:13px;opacity:0.8">钱包余额</div>
      <div style="font-size:32px;font-weight:800;margin-top:4px">¥ 128.50</div>
      <div style="display:flex;gap:16px;margin-top:16px">
        <div>
          <div style="font-size:11px;opacity:0.7">本月收益</div>
          <div style="font-size:16px;font-weight:600">+¥45.20</div>
        </div>
        <div>
          <div style="font-size:11px;opacity:0.7">已提现</div>
          <div style="font-size:16px;font-weight:600">¥200.00</div>
        </div>
        <div style="margin-left:auto">
        {{ t('提现') }} →
        </div>
      </div>
    </div>

    <!-- 签到日历 -->
    <div
      v-else-if="type === 'sign-calendar'"
      :style="{ background: data.bgColor || '#fff', borderRadius: toNumber(data.borderRadius, 12)+'px', padding: '16px' }"
    >
      <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:12px">
        <span style="font-size:16px;font-weight:600">✅ 每日签到</span>
        <span style="font-size:13px;color:#999">连续 {{ data.continuousDays || 0 }} 天</span>
      </div>
      <div style="display:flex;gap:6px;justify-content:center">
        <div
          v-for="i in (data.totalDays || 7)"
          :key="i"
          :style="{ width:'36px',height:'36px',borderRadius:'50%',display:'flex',alignItems:'center',justifyContent:'center',fontSize:'12px',fontWeight:'600', background: i <= 3 ? (data.accentColor || '#10b981') : '#f0f0f0', color: i <= 3 ? '#fff' : '#999' }"
        >{{ i <= 3 ? '✓' : i }}</div>
      </div>
      <div style="text-align:center;margin-top:12px;font-size:12px;color:#999">{{ t('签到 7 天可获得额外奖励') }}</div>
    </div>

    <!-- 七日情侣入口 -->
    <div
      v-else-if="type === 'seven-day-entry'"
      :style="{ background: data.bgColor || '#fdf2f8', borderRadius: toNumber(data.borderRadius, 12)+'px', padding: '20px', textAlign:'center' }"
    >
      <div style="font-size:48px;margin-bottom:8px">💕</div>
      <div style="font-size:18px;font-weight:700;color:#333">{{ data.title || '七日情侣' }}</div>
      <div style="font-size:13px;color:#999;margin-top:4px">{{ data.desc || '匹配你的专属缘分' }}</div>
      <div :style="{ background: data.accentColor || '#ec4899', color: '#fff', borderRadius: '20px', padding: '8px 24px', fontSize: '14px', fontWeight: '600', display: 'inline-block', marginTop: '12px' }">
        {{ t('立即匹配') }} →
      </div>
    </div>

    <!-- 会员卡片 -->
    <div
      v-else-if="type === 'vip-card'"
      :style="{ background: `linear-gradient(135deg, ${data.bgColor || '#1a1a2e'}, #16213e)`, borderRadius: toNumber(data.borderRadius, 12)+'px', padding: '20px', color: '#fff' }"
    >
      <div style="display:flex;justify-content:space-between;align-items:center">
        <div>
          <div :style="{ fontSize:'14px', color: data.accentColor || '#f59e0b', fontWeight:'600' }">👑 VIP {{ data.level || 1 }}</div>
          <div style="font-size:20px;font-weight:700;margin-top:4px">尊享会员</div>
        </div>
        <div :style="{ fontSize: '36px', color: data.accentColor || '#f59e0b' }">👑</div>
      </div>
      <div v-if="data.showBenefits" style="display:flex;gap:12px;margin-top:16px;font-size:12px;opacity:0.8">
        <span>✓ 无限AI问答</span>
        <span>✓ 专属标识</span>
        <span>✓ 优先客服</span>
      </div>
      <div v-if="data.expireTime" style="font-size:11px;opacity:0.6;margin-top:12px">到期时间: {{ data.expireTime }}</div>
    </div>

    <!-- 邀请海报 -->
    <div
      v-else-if="type === 'invite-poster'"
      :style="{ background: data.bgColor || '#fff', borderRadius: toNumber(data.borderRadius, 12)+'px', padding: '20px', textAlign: 'center' }"
    >
      <div style="font-size:18px;font-weight:700;margin-bottom:8px">{{ t('邀好友 赚积分') }}</div>
      <div style="font-size:13px;color:#999;margin-bottom:16px">{{ t('每邀请一位好友注册，双方各得 500 积分') }}</div>
      <div v-if="data.showQrcode" style="width:120px;height:120px;margin:0 auto;background:#f5f5f5;border-radius:12px;display:flex;align-items:center;justify-content:center;font-size:36px;color:#999;border:1px solid #e8e8e8">
        📱
      </div>
      <div :style="{ background: data.accentColor || '#4f46e5', color: '#fff', borderRadius: '8px', padding: '10px 20px', fontSize: '14px', fontWeight: '600', marginTop: '16px', display: 'inline-block' }">
        邀请码: {{ data.inviteCode || 'XXXXXX' }}
      </div>
    </div>

    <!-- 课程表展示 -->
    <div
      v-else-if="type === 'schedule-table'"
      :style="{ background: data.bgColor || '#fff', borderRadius: toNumber(data.borderRadius, 0)+'px', padding: '8px' }"
    >
      <div style="display:grid;grid-template-columns:40px repeat(5,1fr);gap:2px;font-size:11px">
        <div style="background:#f5f5f5;padding:6px 0;text-align:center;font-weight:600">节次</div>
        <div
          v-for="day in ['一','二','三','四','五']"
          :key="day"
          :style="{ background: data.accentColor || '#4f46e5', color:'#fff', padding:'6px 0', textAlign:'center', fontWeight:'600' }"
        >周{{ day }}</div>
        <div
          v-for="n in 15"
          :key="n"
          :style="{ background: n === 1 ? '#e0e7ff' : '#f9f9f9', padding:'8px 0', textAlign:'center', color: n === 1 ? (data.accentColor || '#4f46e5') : '#999' }"
        >{{ n % 3 === 0 ? '📚' : n }}</div>
      </div>
    </div>

    <!-- 板块列表 -->
    <div
      v-else-if="type === 'plate-grid'"
      :style="{ background: data.bgColor || '#fff', borderRadius: toNumber(data.borderRadius, 12)+'px', padding: '12px' }"
    >
      <div :style="{ display: 'grid', gridTemplateColumns: `repeat(${toNumber(data.columns, 3)}, 1fr)`, gap: '12px' }">
        <div
          v-for="i in 6"
          :key="i"
          style="text-align:center"
        >
          <div style="width:48px;height:48px;border-radius:12px;background:linear-gradient(135deg,#667eea,#764ba2);margin:0 auto;display:flex;align-items:center;justify-content:center;font-size:24px">
            {{ ['🏫','📚','🎮','🍕','🏃','🎵'][i-1] }}
          </div>
          <div style="font-size:12px;margin-top:4px;font-weight:600">板块{{ i }}</div>
          <div v-if="data.showPostNum" style="font-size:10px;color:#999">{{ i * 123 }}帖</div>
        </div>
      </div>
    </div>

    <!-- 私信入口 -->
    <div
      v-else-if="type === 'chat-entry'"
      :style="{ background: data.bgColor || '#fff', borderRadius: toNumber(data.borderRadius, 12)+'px', padding: '12px', display:'flex',alignItems:'center',gap:'12px' }"
    >
      <div style="width:44px;height:44px;border-radius:50%;background:linear-gradient(135deg,#4f46e5,#6366f1);display:flex;align-items:center;justify-content:center;color:#fff;font-size:20px;flex-shrink:0">
        💬
      </div>
      <div style="flex:1">
        <div style="display:flex;justify-content:space-between;align-items:center">
          <span style="font-size:14px;font-weight:600">私信</span>
          <el-badge v-if="data.unreadCount" :value="data.unreadCount" type="danger" />
        </div>
        <div style="font-size:12px;color:#999;margin-top:2px">{{ data.previewText || '暂无新消息' }}</div>
      </div>
    </div>

    <!-- AI聊天入口 -->
    <div
      v-else-if="type === 'ai-chat-entry'"
      :style="{ background: data.bgColor || '#eef2ff', borderRadius: toNumber(data.borderRadius, 12)+'px', padding: '20px', display:'flex',alignItems:'center',gap:'16px' }"
    >
      <div :style="{ width:'56px',height:'56px',borderRadius:'16px',background:data.accentColor || '#6366f1',display:'flex',alignItems:'center',justifyContent:'center',fontSize:'28px',flexShrink:0 }">🤖</div>
      <div style="flex:1">
        <div style="font-size:16px;font-weight:700;color:#333">{{ data.title || 'AI助手' }}</div>
        <div style="font-size:13px;color:#999;margin-top:2px">{{ data.desc || '智能问答，随时为你服务' }}</div>
      </div>
      <div :style="{ background: data.accentColor || '#6366f1', color: '#fff', borderRadius: '20px', padding: '8px 20px', fontSize: '13px', fontWeight: '600', flexShrink: 0 }">
        {{ t('开始对话') }} →
      </div>
    </div>

    <!-- 骑手收益排行 -->
    <div
      v-else-if="type === 'rider-ranking'"
      :style="{ background: data.bgColor || '#fff', borderRadius: toNumber(data.borderRadius, 12)+'px' }"
    >
      <div style="padding:12px 16px;font-size:16px;font-weight:600;border-bottom:1px solid #f5f5f5">
        🏆 {{ data.title || '骑手排行榜' }}
      </div>
      <div
        v-for="i in 5"
        :key="i"
        style="display:flex;align-items:center;gap:12px;padding:10px 16px"
      >
        <span :style="{ width:'24px',textAlign:'center',fontSize:'16px',fontWeight:'bold',color: i<=3 ? ['#ff4d4f','#fa8c16','#faad14'][i-1] : '#ccc' }">{{ i }}</span>
        <div style="width:32px;height:32px;border-radius:50%;background:#4f46e5;display:flex;align-items:center;justify-content:center;color:#fff;font-size:13px">R{{ i }}</div>
        <span style="flex:1;font-size:14px">骑手{{ i }}</span>
        <span style="font-size:13px;color:#ff4d4f;font-weight:600">¥{{ 1000 - i * 80 }}</span>
      </div>
    </div>

    <!-- 二手动态列表 -->
    <div
      v-else-if="type === 'secondhand-list'"
      style="padding:8px"
    >
      <div :style="{ display: 'grid', gridTemplateColumns: `repeat(${toNumber(data.columns, 2)}, 1fr)`, gap: '8px' }">
        <div
          v-for="i in 4"
          :key="i"
          style="background:#fff;border-radius:8px;overflow:hidden;box-shadow:0 1px 4px rgba(0,0,0,0.06)"
        >
          <div style="height:90px;background:#f5f5f5;display:flex;align-items:center;justify-content:center;font-size:24px">📦</div>
          <div style="padding:8px">
            <div style="font-size:13px;font-weight:600">二手商品 {{ i }}</div>
            <div style="display:flex;justify-content:space-between;margin-top:4px">
              <span style="font-size:14px;color:#ff4d4f;font-weight:bold">¥{{ i * 29 }}</span>
              <span style="font-size:11px;color:#999">卖家{{ i }}</span>
            </div>
          </div>
        </div>
      </div>
    </div>

    <!-- 组局列表 -->
    <div
      v-else-if="type === 'party-list'"
      style="padding:8px"
    >
      <div
        v-for="i in 3"
        :key="i"
        style="background:#fff;border-radius:8px;padding:12px;margin-bottom:8px;box-shadow:0 1px 4px rgba(0,0,0,0.04)"
      >
        <div style="display:flex;justify-content:space-between;align-items:center">
          <span style="font-size:14px;font-weight:600">🎉 组局活动 {{ i }}</span>
          <el-tag size="small" type="success">报名中</el-tag>
        </div>
        <div style="font-size:12px;color:#999;margin-top:4px">周末篮球赛 / 密室逃脱 / 桌游聚会</div>
        <div style="display:flex;gap:12px;margin-top:8px;font-size:12px;color:#999">
          <span>🕐 本周末</span>
          <span>📍 体育馆</span>
          <span>👥 {{ i * 3 }}/{{ i * 5 }}人</span>
        </div>
      </div>
    </div>

    <!-- 活动报名列表 -->
    <div
      v-else-if="type === 'activity-signup-list'"
      style="padding:8px"
    >
      <div
        v-for="i in 3"
        :key="i"
        style="background:#fff;border-radius:12px;overflow:hidden;margin-bottom:8px;box-shadow:0 1px 4px rgba(0,0,0,0.06)"
      >
        <div style="height:80px;background:linear-gradient(135deg,#667eea,#764ba2);display:flex;align-items:center;justify-content:center;font-size:28px;color:#fff">🎯</div>
        <div style="padding:12px">
          <div style="font-size:14px;font-weight:600">活动报名 {{ i }}</div>
          <div style="font-size:12px;color:#999;margin-top:2px">校园歌手大赛 / 社团招新 / 志愿活动</div>
          <div style="display:flex;justify-content:space-between;align-items:center;margin-top:8px">
            <span style="font-size:12px;color:#4f46e5">已报名 {{ i * 15 }} 人</span>
        {{ t('立即报名') }}
          </div>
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
import { computed, ref, onUnmounted, watch, type CSSProperties } from 'vue'
import type { TableRecord } from '@/api'
import { sanitizeHtml, toNumber } from './renderers/shared'
import QRCode from 'qrcode'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const { type, data, preview = false } = defineProps<{
  type: string
  data: TableRecord
  preview?: boolean
}>()

const noop = () => { /* noop */ }

// P2-30: 预览模式下禁用所有交互（仅展示效果，不响应点击）
const isInteractive = computed(() => !preview)

// Business blocks are rendered without user-scoped API calls in the admin editor.
// Keep that distinction visible so operators never mistake placeholders for live data.
const SAMPLE_BUSINESS_TYPES = new Set([
  'post-list', 'errand-list', 'lottery-wheel', 'clock-in-calendar', 'rating-card',
  'reward-list', 'exchange-grid', 'wallet-card', 'sign-calendar', 'seven-day-entry',
  'vip-card', 'invite-poster', 'schedule-table', 'plate-grid', 'chat-entry',
  'ai-chat-entry', 'rider-ranking', 'secondhand-list', 'party-list', 'activity-signup-list',
])
const isSampleBusinessData = computed(() => SAMPLE_BUSINESS_TYPES.has(type))

// ==================== P2-26: 倒计时实时更新 ====================
const countdownTime = ref({ days: 0, hours: 0, minutes: 0, seconds: 0 })
let countdownTimer: ReturnType<typeof setInterval> | null = null

const updateCountdown = () => {
  const endTime = data.endTime
  if (!endTime) {
    countdownTime.value = { days: 0, hours: 0, minutes: 0, seconds: 0 }
    return
  }
  const end = new Date(endTime).getTime()
  if (isNaN(end)) {
    countdownTime.value = { days: 0, hours: 0, minutes: 0, seconds: 0 }
    return
  }
  const diff = end - Date.now()
  if (diff <= 0) {
    countdownTime.value = { days: 0, hours: 0, minutes: 0, seconds: 0 }
    return
  }
  countdownTime.value = {
    days: Math.floor(diff / (1000 * 60 * 60 * 24)),
    hours: Math.floor((diff % (1000 * 60 * 60 * 24)) / (1000 * 60 * 60)),
    minutes: Math.floor((diff % (1000 * 60 * 60)) / (1000 * 60)),
    seconds: Math.floor((diff % (1000 * 60)) / 1000),
  }
}

// ==================== P2-29: 轮播图自动播放 ====================
const carouselIndex = ref(0)
let carouselTimer: ReturnType<typeof setInterval> | null = null

const startCarousel = () => {
  if (carouselTimer) { clearInterval(carouselTimer); carouselTimer = null }
  if (parsedImages.value.length <= 1) return
  carouselTimer = setInterval(() => {
    if (parsedImages.value.length > 0) {
      carouselIndex.value = (carouselIndex.value + 1) % parsedImages.value.length
    }
  }, 3000)
}

// ==================== P2-28: 标签页交互 ====================
const activeTab = ref(0)
const handleTabClick = (i: number) => {
  if (!isInteractive.value) return
  activeTab.value = i
}

// ==================== P2-32: 搜索栏交互 ====================
const handleSearchClick = () => {
  if (!isInteractive.value) return
  if (data.actionType === 'navigate' && data.actionUrl) {
    // Admin 预览环境仅打印日志，小程序端会执行真实路由跳转
    console.warn('[search-bar] navigate to:', data.actionUrl)
  }
}

// ==================== 轮播图指示器点击 ====================
const handleCarouselIndicator = (i: number) => {
  if (!isInteractive.value) return
  carouselIndex.value = i
  // 手动切换后重启定时器
  startCarousel()
}

// XSS防护: 统一使用 shared.ts 的 sanitizeHtml 净化函数
// S6修复: 移除 style 属性白名单，防止 CSS expression / background:url(javascript:) 绕过
const sanitizedHtml = computed(() => sanitizeHtml(data.html))

// 修复 A1: 运算符优先级BUG — 原代码 (toNumber(data.limit, 10) > 5 ? 5 : data.limit) 因优先级错误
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

// 监听组件类型变化，启动/停止对应的定时器（在 parsedImages 定义后注册，避免 TDZ）
watch(() => type, (newType) => {
  if (countdownTimer) { clearInterval(countdownTimer); countdownTimer = null }
  if (carouselTimer) { clearInterval(carouselTimer); carouselTimer = null }
  if (newType === 'countdown') {
    updateCountdown()
    countdownTimer = setInterval(updateCountdown, 1000)
  } else if (newType === 'carousel') {
    carouselIndex.value = 0
    startCarousel()
  } else if (newType === 'tabs') {
    activeTab.value = 0
  }
}, { immediate: true })

// 轮播图图片变化时重置索引并重启
watch(parsedImages, () => {
  if (carouselIndex.value >= parsedImages.value.length) {
    carouselIndex.value = 0
  }
  if (type === 'carousel') startCarousel()
})

// 组件卸载时清理所有定时器
onUnmounted(() => {
  if (countdownTimer) clearInterval(countdownTimer)
  if (carouselTimer) clearInterval(carouselTimer)
})
const parsedItems = computed(() => parseJson(data.items))
const parsedChildren = computed(() => parseJson(data.children))
const parsedProducts = computed(() => parseJson(data.products))
const parsedSteps = computed(() => parseJson(data.steps))
const parsedStats = computed(() => parseJson(data.stats))
const parsedIconList = computed(() => parseJson(data.items))
const parsedTags = computed(() => parseJson(data.tags))
// 兼容别名: 防止遗漏的 parsedList(data.xxx) 调用报错（实际应使用上述 computed 版本）
const parsedList = parseJson as (val: unknown) => TableRecord[]

// ==================== 新组件计算属性 ====================

// #134修复: 使用 qrcode 库生成真实二维码
const qrCodeDataUrl = ref('')
const generateQrCode = async () => {
  if (type !== 'qrcode-display') return
  const content = String(data.qrContent || '')
  if (!content) { qrCodeDataUrl.value = ''; return }
  try {
    const size = Number(data.qrSize) || 160
    qrCodeDataUrl.value = await QRCode.toDataURL(content, { width: size, margin: 1 })
  } catch {
    qrCodeDataUrl.value = ''
  }
}
watch(() => [type, data.qrContent, data.qrSize], generateQrCode, { immediate: true })

// #133修复: flex 子元素支持 flex/width/height/align 属性
const flexChildStyle = (child: TableRecord): CSSProperties => {
  const flexVal = Number(child.flex) || 0
  const style: CSSProperties = {
    background: String(child.bgColor || ''),
    padding: '12px 16px',
    borderRadius: '6px',
    fontSize: '13px',
    textAlign: 'center',
  }
  if (flexVal > 0) {
    style.flex = flexVal
  } else {
    style.flex = '0 0 auto'
    const w = Number(child.width)
    if (w > 0) style.width = w + 'px'
  }
  const h = Number(child.height)
  if (h > 0) style.height = h + 'px'
  if (child.align) {
    style.alignSelf = String(child.align) as CSSProperties['alignSelf']
  }
  return style
}

const weatherStyle = computed(() => {
  const isGradient = data.variant === 'glass' || data.variant === 'detailed'
  return {
    background: isGradient ? 'transparent' : (data.bgColor || '#fff'),
    borderRadius: toNumber(data.borderRadius, 12) + 'px',
    padding: toNumber(data.paddingTop, 16) + 'px ' + (16) + 'px',
    boxShadow: data.variant === 'horizontal' ? '0 2px 12px rgba(0,0,0,0.06)' : 'none',
  }
})

const progressBarStyle = computed(() => {
  const percent = Math.min(100, Math.max(0, (toNumber(data.value, 0) / toNumber(data.max, 100)) * 100))
  const base: Record<string, string | number> = {
    width: percent + '%',
    height: '100%',
    borderRadius: toNumber(data.borderRadius, 6) + 'px',
    background: `linear-gradient(90deg, ${data.barColor || '#4f46e5'}, ${data.barColorTo || '#6366f1'})`,
    transition: 'width 0.6s ease',
  }
  if (data.striped) {
    base.backgroundImage = `linear-gradient(90deg, ${data.barColor || '#4f46e5'}, ${data.barColorTo || '#6366f1'}), repeating-linear-gradient(45deg, rgba(255,255,255,0.15) 0, rgba(255,255,255,0.15) 10px, transparent 10px, transparent 20px)`
  }
  return base
})

const progressRingRadius = computed(() => (toNumber(data.size, 120) - toNumber(data.strokeWidth, 8)) / 2)
const progressRingCircumference = computed(() => 2 * Math.PI * progressRingRadius.value)
const progressRingOffset = computed(() => {
  const percent = Math.min(100, Math.max(0, (toNumber(data.value, 0) / toNumber(data.max, 100)) * 100))
  return progressRingCircumference.value * (1 - percent / 100)
})

const statCardStyle = computed(() => ({
  background: `linear-gradient(135deg, ${data.gradientFrom || '#667eea'}, ${data.gradientTo || '#764ba2'})`,
  borderRadius: toNumber(data.borderRadius, 16) + 'px',
  padding: toNumber(data.paddingTop, 20) + 'px ' + (20) + 'px',
  boxShadow: '0 4px 20px rgba(0,0,0,0.1)',
}))

const tagStyle = (tag: { color?: string; text?: string }) => ({
  display: 'inline-block',
  padding: '4px 12px',
  fontSize: toNumber(data.textSize, 13) + 'px',
  color: tag.color || '#4f46e5',
  background: data.tagBg || (data.tagBorder ? 'transparent' : tag.color + '15'),
  border: data.tagBorder ? `1px solid ${tag.color || '#4f46e5'}` : 'none',
  borderRadius: toNumber(data.tagRadius, 20) + 'px',
  cursor: 'pointer',
  whiteSpace: 'nowrap',
})

const wrapperStyle = computed(() => ({
  marginTop: toNumber(data.marginTop, 0) + 'px',
  marginBottom: toNumber(data.marginBottom, 0) + 'px',
  marginLeft: toNumber(data.marginLeft, 0) + 'px',
  marginRight: toNumber(data.marginRight, 0) + 'px',
  paddingTop: toNumber(data.paddingTop, 0) + 'px',
  paddingBottom: toNumber(data.paddingBottom, 0) + 'px',
  borderRadius: toNumber(data.borderRadius, 0) + 'px',
  background: data.bgColor && data.bgColor !== 'transparent' ? data.bgColor : 'transparent',
  border: toNumber(data.borderWidth, 0) > 0 ? `${toNumber(data.borderWidth, 0)}px solid ${data.borderColor || '#e8e8e8'}` : 'none',
  overflow: 'hidden',
}))

const textStyle = computed<CSSProperties>(() => ({
  fontSize: toNumber(data.fontSize, 14) + 'px',
  color: data.color || '#333',
  fontWeight: data.fontWeight || 'normal',
  textAlign: data.textAlign || 'left',
  lineHeight: data.lineHeight || 1.6,
  letterSpacing: toNumber(data.letterSpacing, 0) + 'px',
  wordBreak: 'break-word',
}))

const imgStyle = computed<CSSProperties>(() => ({
  width: data.width || '100%',
  height: toNumber(data.height, 120) + 'px',
  borderRadius: toNumber(data.borderRadius, 8) + 'px',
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
  fontSize: toNumber(data.fontSize, 14) + 'px',
  fontWeight: data.bold ? 'bold' : 'normal',
  cursor: 'pointer',
}))

const postCardStyle = (d: TableRecord) => ({
  background: d.bgColor && d.bgColor !== 'transparent' ? d.bgColor : '#fff',
  borderRadius: '8px',
  padding: '12px',
  boxShadow: '0 1px 4px rgba(0,0,0,0.04)',
})

const tabStyle = (d: TableRecord, i: number) => ({
  padding: '12px 16px',
  fontSize: '14px',
  fontWeight: activeTab.value === i ? 'bold' : 'normal',
  color: activeTab.value === i ? d.activeColor : d.inactiveColor,
  borderBottom: activeTab.value === i ? `2px solid ${d.activeColor}` : '2px solid transparent',
  cursor: 'pointer',
  whiteSpace: 'nowrap',
})
</script>

<style>
.block-renderer__sample-data {
  display: inline-flex;
  align-items: center;
  min-height: 20px;
  margin: 0 0 6px;
  padding: 2px 8px;
  border: 1px solid #f3d19e;
  border-radius: 4px;
  color: #8a5a00;
  background: #fdf6ec;
  font-size: 11px;
  line-height: 16px;
}

/* P2-27: 公告栏滚动动画 — 从右侧滑入，向左侧滑出 */
@keyframes notice-scroll {
  0% { transform: translateX(100%); }
  100% { transform: translateX(-100%); }
}
</style>
