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
      >{{ t('请上传图片') }}</div>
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
      >{{ t('请添加轮播图') }}</div>
    </div>

    <!-- 视频 -->
    <div
      v-else-if="type === 'video'"
      :style="{ height: (data.height||200)+'px', borderRadius: (data.borderRadius||8)+'px', overflow: 'hidden', background: '#000', display: 'flex', alignItems: 'center', justifyContent: 'center' }"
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
      :style="{ background: `linear-gradient(90deg, ${data.bgColor || '#fff7e6'}, ${data.bgColor || '#fff7e6'}dd)`, padding: '8px 12px', display: 'flex', alignItems: 'center', gap: '8px', borderRadius: (data.borderRadius||0)+'px' }"
    >
      <span style="font-size:16px;flex-shrink:0">{{ data.icon || '📢' }}</span>
      <div style="flex:1;overflow:hidden">
        <span :style="{ color: data.textColor || '#fa8c16', fontSize: '13px', display: 'block', overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }">{{ data.text }}</span>
      </div>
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

    <!-- 倒计时 -->
    <div
      v-else-if="type === 'countdown'"
      :style="{ background: `linear-gradient(135deg, ${data.bgColor || '#4f46e5'}, ${data.bgColor || '#6366f1'})`, color: data.textColor || '#fff', textAlign: 'center', padding: (data.paddingTop||12)+'px 16px', borderRadius: (data.borderRadius||8)+'px' }"
    >
      <div style="font-size:(data.fontSize||16)+'px';font-weight:600;margin-bottom:8px;opacity:0.9">{{ data.label }}</div>
      <div style="display:flex;align-items:center;justify-content:center;gap:6px">
        <div style="display:flex;flex-direction:column;align-items:center">
          <div style="background:rgba(255,255,255,0.2);border-radius:6px;padding:4px 10px;font-size:1.4em;font-weight:800;min-width:36px">00</div>
          <span style="font-size:10px;opacity:0.7;margin-top:2px">天</span>
        </div>
        <span style="font-size:1.2em;opacity:0.5">:</span>
        <div style="display:flex;flex-direction:column;align-items:center">
          <div style="background:rgba(255,255,255,0.2);border-radius:6px;padding:4px 10px;font-size:1.4em;font-weight:800;min-width:36px">00</div>
          <span style="font-size:10px;opacity:0.7;margin-top:2px">时</span>
        </div>
        <span style="font-size:1.2em;opacity:0.5">:</span>
        <div style="display:flex;flex-direction:column;align-items:center">
          <div style="background:rgba(255,255,255,0.2);border-radius:6px;padding:4px 10px;font-size:1.4em;font-weight:800;min-width:36px">00</div>
          <span style="font-size:10px;opacity:0.7;margin-top:2px">分</span>
        </div>
        <span style="font-size:1.2em;opacity:0.5">:</span>
        <div style="display:flex;flex-direction:column;align-items:center">
          <div style="background:rgba(255,255,255,0.2);border-radius:6px;padding:4px 10px;font-size:1.4em;font-weight:800;min-width:36px">00</div>
          <span style="font-size:10px;opacity:0.7;margin-top:2px">秒</span>
        </div>
      </div>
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
      >{{ t('广告位') }}</div>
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

    <!-- 天气组件 -->
    <div
      v-else-if="type === 'weather'"
      :style="weatherStyle"
    >
      <!-- 横条形 -->
      <div v-if="data.variant === 'horizontal'" style="display:flex;align-items:center;justify-content:space-between;gap:12px">
        <div style="display:flex;align-items:center;gap:12px">
          <span :style="{ fontSize: (data.iconSize||28)+'px' }">{{ data.weatherIcon || '☀️' }}</span>
          <div>
            <div :style="{ fontSize: (data.tempFontSize||32)+'px', fontWeight:'700', color: data.tempColor, lineHeight:1 }">{{ data.temp }}°</div>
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
        <span :style="{ fontSize: (data.iconSize||28)+'px' }">{{ data.weatherIcon || '☀️' }}</span>
        <div :style="{ fontSize: (data.tempFontSize||32)+'px', fontWeight:'700', color: data.tempColor, lineHeight:1.2 }">{{ data.temp }}°</div>
        <div style="font-size:13px;opacity:0.8;margin-top:4px">{{ data.city }}</div>
        <div style="font-size:12px;opacity:0.6;margin-top:2px">{{ data.weatherDesc }}</div>
        <div v-if="data.showHumidity || data.showWind" style="display:flex;gap:12px;font-size:11px;opacity:0.6;margin-top:6px">
          <span v-if="data.showHumidity">💧 {{ data.humidity }}</span>
          <span v-if="data.showWind">🌬️ {{ data.windSpeed }}</span>
        </div>
      </div>
      <!-- 紧凑型 -->
      <div v-else-if="data.variant === 'compact'" style="display:flex;align-items:center;gap:8px">
        <span :style="{ fontSize: (data.iconSize||28)+'px' }">{{ data.weatherIcon || '☀️' }}</span>
        <span :style="{ fontSize: (data.tempFontSize||32)+'px', fontWeight:'700', color: data.tempColor }">{{ data.temp }}°</span>
        <span style="font-size:13px;opacity:0.7">{{ data.city }} {{ data.weatherDesc }}</span>
      </div>
      <!-- 玻璃拟态 -->
      <div v-else-if="data.variant === 'glass'" style="position:relative;overflow:hidden;border-radius:12px;padding:20px">
        <div :style="{ position:'absolute',inset:'0',background:`linear-gradient(135deg, ${data.gradientFrom||'#667eea'}, ${data.gradientTo||'#764ba2'})` }" />
        <div style="position:relative;display:flex;align-items:center;justify-content:space-between;gap:12px">
          <div style="display:flex;align-items:center;gap:12px">
            <span :style="{ fontSize: (data.iconSize||28)+'px' }">{{ data.weatherIcon || '☀️' }}</span>
            <div>
              <div :style="{ fontSize: (data.tempFontSize||32)+'px', fontWeight:'700', color:'#fff', lineHeight:1 }">{{ data.temp }}°</div>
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
              <div :style="{ fontSize: (data.tempFontSize||32)+'px', fontWeight:'700', color:'#fff', lineHeight:1.2 }">{{ data.temp }}°</div>
              <div style="font-size:13px;color:rgba(255,255,255,0.8)">{{ data.weatherDesc }}</div>
            </div>
            <span :style="{ fontSize: (data.iconSize||28)+'px' }">{{ data.weatherIcon || '☀️' }}</span>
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
        <div :style="{ flex:1, height:(data.height||12)+'px', background:data.trackColor||'#e8e8e8', borderRadius:(data.borderRadius||6)+'px', overflow:'hidden', position:'relative' }">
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
      <div :style="{ position:'relative', width:(data.size||120)+'px', height:(data.size||120)+'px' }">
        <svg :width="data.size||120" :height="data.size||120" style="transform:rotate(-90deg)">
          <defs>
            <linearGradient :id="'ring-grad-' + (data.size||120)" x1="0%" y1="0%" x2="100%" y2="100%">
              <stop offset="0%" :stop-color="data.ringColor||'#4f46e5'" />
              <stop offset="100%" :stop-color="data.ringColorTo||'#6366f1'" />
            </linearGradient>
          </defs>
          <circle
            :cx="(data.size||120)/2"
            :cy="(data.size||120)/2"
            :r="((data.size||120) - (data.strokeWidth||8)) / 2"
            :fill="'none'"
            :stroke="data.trackColor||'#e8e8e8'"
            :stroke-width="data.strokeWidth||8"
          />
          <circle
            :cx="(data.size||120)/2"
            :cy="(data.size||120)/2"
            :r="((data.size||120) - (data.strokeWidth||8)) / 2"
            :fill="'none'"
            :stroke="'url(#ring-grad-' + (data.size||120) + ')'"
            :stroke-width="data.strokeWidth||8"
            :stroke-linecap="'round'"
            :stroke-dasharray="progressRingCircumference"
            :stroke-dashoffset="progressRingOffset"
            style="transition:stroke-dashoffset 0.6s ease"
          />
        </svg>
        <div v-if="data.showLabel" style="position:absolute;top:50%;left:50%;transform:translate(-50%,-50%);text-align:center">
          <div :style="{ fontSize:(data.labelFontSize||20)+'px', fontWeight:'700', color:data.labelColor||'#333' }">{{ data.labelText || (data.value + '%') }}</div>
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
          <div :style="{ fontSize:(data.textSize||14)+'px', fontWeight:'600', color:'#333' }">{{ item.text }}</div>
          <div v-if="item.desc" :style="{ fontSize:(data.descSize||12)+'px', color:'#999', marginTop:'2px' }">{{ item.desc }}</div>
        </div>
        <span v-if="data.showArrow" style="color:#ccc;font-size:16px">›</span>
      </div>
    </div>

    <!-- 联系人卡片 -->
    <div
      v-else-if="type === 'contact-card'"
      :style="{ background:`linear-gradient(135deg, ${data.gradientFrom||'#667eea'}, ${data.gradientTo||'#764ba2'})`, borderRadius:(data.borderRadius||16)+'px', padding:(data.paddingTop||20)+'px '+(16)+'px', color:'#fff', overflow:'hidden' }"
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
      <div v-else style="display:flex;flex-wrap:wrap;gap:(data.gap||8)+'px';padding:4px 0">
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
      :style="{ background:`linear-gradient(135deg, ${data.gradientFrom||'#667eea'}, ${data.gradientTo||'#764ba2'})`, height:(data.height||120)+'px', borderRadius:(data.borderRadius||0)+'px', display:'flex', alignItems:'center', padding:'0 20px', gap:'16px', overflow:'hidden' }"
    >
      <span v-if="data.showIcon" :style="{ fontSize:(data.iconSize||40)+'px' }">{{ data.icon || '🍲' }}</span>
      <div :style="{ textAlign:data.textAlign||'left', flex:1 }">
        <div :style="{ fontSize:(data.titleSize||24)+'px', fontWeight:'800', color:data.textColor||'#fff', lineHeight:1.3 }">{{ data.title }}</div>
        <div v-if="data.subtitle" :style="{ fontSize:(data.subtitleSize||14)+'px', color:data.textColor||'#fff', opacity:0.8, marginTop:'4px' }">{{ data.subtitle }}</div>
      </div>
    </div>

    <!-- 二维码展示 -->
    <div
      v-else-if="type === 'qrcode-display'"
      :style="{ background:data.bgColor||'#fff', borderRadius:(data.borderRadius||16)+'px', padding:(data.paddingTop||24)+'px 20px', textAlign:'center' }"
    >
      <div v-if="data.showTitle" style="font-size:16px;font-weight:700;color:#333;margin-bottom:4px">{{ data.title }}</div>
      <div v-if="data.showDesc" style="font-size:13px;color:#999;margin-bottom:16px">{{ data.desc }}</div>
      <div :style="{ width:(data.qrSize||160)+'px', height:(data.qrSize||160)+'px', margin:'0 auto', background:'#f5f5f5', borderRadius:'12px', display:'flex', alignItems:'center', justifyContent:'center', border:'1px solid #e8e8e8' }">
        <span style="font-size:48px;color:#999">📋</span>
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
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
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
const parsedIconList = computed(() => parseJson(data.items))
const parsedTags = computed(() => parseJson(data.tags))
// 兼容别名: 防止遗漏的 parsedList(data.xxx) 调用报错（实际应使用上述 computed 版本）
const parsedList = parseJson as (val: unknown) => TableRecord[]

// ==================== 新组件计算属性 ====================

const weatherStyle = computed(() => {
  const isGradient = data.variant === 'glass' || data.variant === 'detailed'
  return {
    background: isGradient ? 'transparent' : (data.bgColor || '#fff'),
    borderRadius: (data.borderRadius || 12) + 'px',
    padding: (data.paddingTop || 16) + 'px ' + (16) + 'px',
    boxShadow: data.variant === 'horizontal' ? '0 2px 12px rgba(0,0,0,0.06)' : 'none',
  }
})

const progressBarStyle = computed(() => {
  const percent = Math.min(100, Math.max(0, ((data.value || 0) / (data.max || 100)) * 100))
  const base: Record<string, string | number> = {
    width: percent + '%',
    height: '100%',
    borderRadius: (data.borderRadius || 6) + 'px',
    background: `linear-gradient(90deg, ${data.barColor || '#4f46e5'}, ${data.barColorTo || '#6366f1'})`,
    transition: 'width 0.6s ease',
  }
  if (data.striped) {
    base.backgroundImage = `linear-gradient(90deg, ${data.barColor || '#4f46e5'}, ${data.barColorTo || '#6366f1'}), repeating-linear-gradient(45deg, rgba(255,255,255,0.15) 0, rgba(255,255,255,0.15) 10px, transparent 10px, transparent 20px)`
  }
  return base
})

const progressRingRadius = computed(() => ((data.size || 120) - (data.strokeWidth || 8)) / 2)
const progressRingCircumference = computed(() => 2 * Math.PI * progressRingRadius.value)
const progressRingOffset = computed(() => {
  const percent = Math.min(100, Math.max(0, ((data.value || 0) / (data.max || 100)) * 100))
  return progressRingCircumference.value * (1 - percent / 100)
})

const statCardStyle = computed(() => ({
  background: `linear-gradient(135deg, ${data.gradientFrom || '#667eea'}, ${data.gradientTo || '#764ba2'})`,
  borderRadius: (data.borderRadius || 16) + 'px',
  padding: (data.paddingTop || 20) + 'px ' + (20) + 'px',
  boxShadow: '0 4px 20px rgba(0,0,0,0.1)',
}))

// eslint-disable-next-line @typescript-eslint/no-explicit-any
const tagStyle = (tag: any) => ({
  display: 'inline-block',
  padding: '4px 12px',
  fontSize: (data.textSize || 13) + 'px',
  color: tag.color || '#4f46e5',
  background: data.tagBg || (data.tagBorder ? 'transparent' : tag.color + '15'),
  border: data.tagBorder ? `1px solid ${tag.color || '#4f46e5'}` : 'none',
  borderRadius: (data.tagRadius || 20) + 'px',
  cursor: 'pointer',
  whiteSpace: 'nowrap',
})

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
