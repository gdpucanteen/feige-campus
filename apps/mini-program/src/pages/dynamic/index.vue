<template>
  <view class="dynamic-page">
    <CustomNavBar :title="pageName || t('加载中...')" show-back />
    <view v-if="loading" class="dynamic-loading">
      <text>⏳ 页面加载中...</text>
    </view>

    <template v-else-if="visibleBlocks.length > 0">
      <view v-for="block in visibleBlocks" :key="block.id" class="dynamic-block" :style="getWrapperStyle(block.props)">
        <!-- 文本 -->
        <view v-if="block.type === 'text'" :style="getTextStyle(block.props)">{{ block.props.content }}</view>

        <!-- 标题 -->
        <view v-else-if="block.type === 'title'">
          <view :style="{ fontSize: (block.props.fontSize||20)*2+'rpx', color: block.props.color, fontWeight: block.props.fontWeight, textAlign: block.props.textAlign || 'left' }">{{ block.props.content }}</view>
          <view v-if="block.props.subTitle" :style="{ fontSize: '26rpx', color: block.props.subColor, marginTop: '8rpx', textAlign: block.props.textAlign || 'left' }">{{ block.props.subTitle }}</view>
          <view v-if="block.props.showDivider" :style="{ height: '2rpx', background: block.props.dividerColor, marginTop: '16rpx' }" />
        </view>

        <!-- 按钮 -->
        <view v-else-if="block.type === 'button'">
          <button :style="getBtnStyle(block.props)" @tap="handleAction(block.props)">{{ block.props.text }}</button>
        </view>

        <!-- 富文本 -->
        <rich-text v-else-if="block.type === 'rich-text'" :nodes="sanitizeHtml(block.props.html)" :style="{ fontSize: (block.props.fontSize||14)*2+'rpx', color: block.props.color }" />

        <!-- 图片 -->
        <view v-else-if="block.type === 'image'">
          <image v-if="block.props.src" :src="block.props.src" :mode="block.props.mode || 'aspectFill'"
            :style="{ width: block.props.width || '100%', height: (block.props.height || 120) * 2 + 'rpx', borderRadius: (block.props.borderRadius || 8) * 2 + 'rpx' }"
            @tap="handleAction(block.props)" />
          <view v-else :style="{ width: block.props.width || '100%', height: (block.props.height || 120) * 2 + 'rpx', borderRadius: (block.props.borderRadius || 8) * 2 + 'rpx', background: '#f5f5f5', display: 'flex', alignItems: 'center', justifyContent: 'center' }">
            <text style="color:#ccc;font-size:24rpx">{{ t('请上传图片') }}</text>
          </view>
        </view>

        <!-- 轮播图 -->
        <swiper v-else-if="block.type === 'carousel'"
          :indicator-dots="block.props.indicatorDots !== false" :autoplay="block.props.autoplay" :interval="block.props.interval || 3000"
          :circular="block.props.circular !== false"
          :style="{ height: (block.props.height || 160) * 2 + 'rpx' }">
          <swiper-item v-for="(img, i) in parseList(block.props.images)" :key="i" @tap="navigateTo(img.url)">
            <image :src="img.src" mode="aspectFill" style="width:100%;height:100%" />
          </swiper-item>
        </swiper>

        <!-- 视频 -->
        <video v-else-if="block.type === 'video'" :src="block.props.src" :poster="block.props.poster"
          :autoplay="block.props.autoplay" :loop="block.props.loop" :controls="block.props.controls"
          :style="{ width: '100%', height: (block.props.height || 200) * 2 + 'rpx', borderRadius: (block.props.borderRadius || 8) * 2 + 'rpx' }" />

        <!-- 图片组 -->
        <view v-else-if="block.type === 'image-group'">
          <view v-if="block.props.layout === 'grid'" :style="{ display: 'flex', flexWrap: 'wrap' }">
            <view v-for="(item, i) in parseList(block.props.images)" :key="i"
              :style="{ width: (100 / (block.props.columns || 3)) + '%', padding: (block.props.gap||8) + 'rpx', boxSizing: 'border-box' }"
              @tap="navigateTo(item.url)">
              <image v-if="item.src" :src="item.src" :mode="block.props.mode || 'aspectFill'"
                :style="{ width: '100%', height: (block.props.height || 100) * 2 + 'rpx', borderRadius: (block.props.borderRadius || 8) * 2 + 'rpx' }" />
            </view>
          </view>
          <scroll-view v-else scroll-x :style="{ whiteSpace: 'nowrap' }">
            <view v-for="(item, i) in parseList(block.props.images)" :key="i"
              :style="{ display: 'inline-block', width: (block.props.height || 100) * 2 + 'rpx', height: (block.props.height || 100) * 2 + 'rpx', marginRight: (block.props.gap||8) * 2 + 'rpx' }"
              @tap="navigateTo(item.url)">
              <image v-if="item.src" :src="item.src" mode="aspectFill" style="width:100%;height:100%;border-radius:16rpx" />
            </view>
          </scroll-view>
        </view>

        <!-- 宫格导航 -->
        <view v-else-if="block.type === 'grid'" :style="{ background: block.props.bgColor || '#fff' }">
          <view :style="{ display: 'flex', flexWrap: 'wrap' }">
            <view v-for="(item, i) in parseList(block.props.items)" :key="i"
              :style="{ width: (100 / (block.props.columns || 4)) + '%', display: 'flex', flexDirection: 'column', alignItems: 'center', padding: '16rpx 0' }"
              @tap="navigateTo(item.url)">
              <text :style="{ fontSize: (block.props.iconSize || 28) * 2 + 'rpx' }">{{ item.icon }}</text>
              <text :style="{ fontSize: (block.props.textSize || 12) * 2 + 'rpx', color: block.props.textColor || '#333', marginTop: '8rpx' }">{{ item.text }}</text>
            </view>
          </view>
        </view>

        <!-- 分割线 -->
        <view v-else-if="block.type === 'divider'"
          :style="{ height: (block.props.height || 1) * 2 + 'rpx', background: block.props.dashed ? 'transparent' : (block.props.color || '#e8e8e8'), margin: (block.props.margin || 8) * 2 + 'rpx 0', borderTop: block.props.dashed ? `2rpx dashed ${block.props.color || '#e8e8e8'}` : 'none' }" />

        <!-- 间距 -->
        <view v-else-if="block.type === 'spacer'" :style="{ height: (block.props.height || 16) * 2 + 'rpx', background: block.props.bgColor || '#f5f5f5' }" />

        <!-- 标签页 -->
        <view v-else-if="block.type === 'tabs'" :style="getTabsContainerStyle(block.props)">
          <view v-for="(tab, i) in parseList(block.props.tabs)" :key="i"
            :style="getTabItemStyle(block.props, block.id, i)"
            @tap="activeTabs[block.id] = i; navigateTo(tab.url)">{{ tab.text }}</view>
        </view>

        <!-- 卡片容器 -->
        <view v-else-if="block.type === 'card'" :style="{ background: block.props.bgColor || '#fff', borderRadius: (block.props.borderRadius || 12) * 2 + 'rpx', boxShadow: block.props.shadow ? '0 4rpx 24rpx rgba(0,0,0,0.08)' : 'none', overflow: 'hidden' }">
          <view v-if="block.props.showTitle" :style="{ padding: '24rpx 32rpx', fontSize: '32rpx', fontWeight: '600', color: block.props.titleColor || '#333', borderBottom: '1rpx solid #f5f5f5' }">{{ block.props.title }}</view>
          <view :style="{ padding: (block.props.bodyPadding || 12) * 2 + 'rpx', fontSize: '28rpx', color: '#666', lineHeight: 1.6 }">{{ block.props.content }}</view>
        </view>

        <!-- 弹性布局 -->
        <view v-else-if="block.type === 'flex'" :style="{ display: 'flex', flexDirection: block.props.direction, justifyContent: block.props.justify, alignItems: block.props.align, gap: (block.props.gap || 8) * 2 + 'rpx' }">
          <view v-for="(child, i) in parseList(block.props.children)" :key="i" :style="{ background: child.bgColor, padding: '24rpx 32rpx', borderRadius: '12rpx', fontSize: '26rpx', flex: 1, textAlign: 'center' }">{{ child.text }}</view>
        </view>

        <!-- 公告栏 -->
        <view v-else-if="block.type === 'notice'" :style="{ background: 'linear-gradient(90deg, ' + (block.props.bgColor || '#fff7e6') + ', ' + (block.props.bgColor || '#fff7e6') + 'dd)', padding: '16rpx 24rpx', display: 'flex', alignItems: 'center', borderRadius: (block.props.borderRadius || 0) * 2 + 'rpx' }">
          <text style="font-size: 32rpx; margin-right: 16rpx; flex-shrink: 0">{{ block.props.icon || '📢' }}</text>
          <view style="flex: 1; overflow: hidden">
            <text v-if="block.props.scrollable" :style="{ color: block.props.textColor || '#fa8c16', fontSize: '26rpx', overflow: 'hidden' }">
              <text class="notice-scroll" :style="{ animationDuration: (block.props.speed || 60) / 8 + 's' }">{{ block.props.text }}</text>
            </text>
            <text v-else :style="{ color: block.props.textColor || '#fa8c16', fontSize: '26rpx', overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }">{{ block.props.text }}</text>
          </view>
        </view>

        <!-- 搜索栏 -->
        <view v-else-if="block.type === 'search-bar'" @tap="handleAction(block.props)">
          <view :style="{ background: block.props.bgColor || '#f5f5f5', borderRadius: block.props.shape === 'round' ? '40rpx' : '8rpx', padding: '16rpx 32rpx', display: 'flex', alignItems: 'center' }">
            <text style="font-size: 28rpx; margin-right: 12rpx">🔍</text>
            <text :style="{ color: block.props.textColor || '#999', fontSize: '26rpx' }">{{ block.props.placeholder }}</text>
          </view>
        </view>

        <!-- 帖子列表 — 真实数据 -->
        <view v-else-if="block.type === 'post-list'" :style="{ background: block.props.bgColor && block.props.bgColor !== 'transparent' ? block.props.bgColor : '#f5f5f5' }">
          <view v-for="item in getPostList(block.id)" :key="item.contentId"
            :style="getPostItemStyle(block.props)"
            @tap="goContentDetail(item.contentId)">
            <view v-if="block.props.showAuthor" style="display: flex; align-items: center; margin-bottom: 16rpx">
              <view style="width: 48rpx; height: 48rpx; border-radius: 50%; background: linear-gradient(135deg, #667eea, #764ba2); display: flex; align-items: center; justify-content: center; color: #fff; font-size: 22rpx">
                {{ item.nickName?.[0] || 'U' }}
              </view>
              <text style="font-size: 24rpx; color: #666; margin-left: 12rpx">{{ item.nickName }}</text>
            </view>
            <view style="display: flex; gap: 16rpx">
              <view style="flex: 1">
                <text style="font-size: 30rpx; font-weight: 600; display: -webkit-box; -webkit-line-clamp: 2; line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden;">{{ item.title }}</text>
                <text v-if="item.summary" style="font-size: 24rpx; color: #999; margin-top: 8rpx; display: -webkit-box; -webkit-line-clamp: 2; line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden;">{{ item.summary }}</text>
              </view>
              <image v-if="block.props.showImage && item.coverImage" :src="item.coverImage" mode="aspectFill" style="width: 120rpx; height: 120rpx; border-radius: 12rpx; flex-shrink: 0" />
            </view>
            <view v-if="block.props.showStats" style="display: flex; gap: 24rpx; margin-top: 16rpx">
              <text style="font-size: 22rpx; color: #999">👍 {{ item.upNum || 0 }}</text>
              <text style="font-size: 22rpx; color: #999">💬 {{ item.commentNum || 0 }}</text>
              <text style="font-size: 22rpx; color: #999">👁 {{ item.viewNum || 0 }}</text>
            </view>
          </view>
          <view v-if="getPostList(block.id).length === 0" style="text-align: center; padding: 48rpx; color: #ccc">
            <text style="font-size: 28rpx">{{ t('暂无帖子') }}</text>
          </view>
        </view>

        <!-- 商品卡片 -->
        <view v-else-if="block.type === 'product-card'">
          <view :style="{ display: 'flex', flexWrap: 'wrap' }">
            <view v-for="(item, i) in parseList(block.props.products)" :key="i"
              :style="{ width: (100 / (block.props.columns || 2)) + '%', padding: '8rpx', boxSizing: 'border-box' }"
              @tap="navigateTo(item.url)">
              <view style="background:#fff;border-radius:16rpx;overflow:hidden;box-shadow:0 2rpx 8rpx rgba(0,0,0,0.06)">
                <view :style="{ height: '240rpx', background: '#f5f5f5', display: 'flex', alignItems: 'center', justifyContent: 'center' }">
                  <image v-if="item.image" :src="item.image" mode="aspectFill" style="width:100%;height:100%" />
                  <text v-else style="font-size: 48rpx">📦</text>
                </view>
                <view style="padding: 16rpx">
                  <text style="font-size: 26rpx; font-weight: 600; display: block; overflow: hidden; text-overflow: ellipsis; white-space: nowrap">{{ item.title }}</text>
                  <view style="display: flex; align-items: center; justify-content: space-between; margin-top: 8rpx">
                    <text v-if="block.props.showPrice" style="font-size: 30rpx; color: #ff4d4f; font-weight: bold">¥{{ item.price }}</text>
                    <text v-if="block.props.showTag && item.tag" style="font-size: 20rpx; color: #ff4d4f; border: 1rpx solid #ff4d4f; padding: 2rpx 8rpx; border-radius: 4rpx">{{ item.tag }}</text>
                  </view>
                </view>
              </view>
            </view>
          </view>
        </view>

        <!-- 用户卡片 -->
        <view v-else-if="block.type === 'user-card'" :style="{ background: block.props.bgColor || '#fff', display: 'flex', alignItems: 'center' }" @tap="handleAction(block.props)">
          <view v-if="block.props.showAvatar" :style="{ width: (block.props.avatarSize || 48) * 2 + 'rpx', height: (block.props.avatarSize || 48) * 2 + 'rpx', borderRadius: '50%', background: 'linear-gradient(135deg, #667eea, #764ba2)', display: 'flex', alignItems: 'center', justifyContent: 'center', color: '#fff', fontSize: (block.props.avatarSize || 48) * 0.8 + 'rpx' }">
            {{ auth.user?.nickname?.[0] || 'U' }}
          </view>
          <view style="flex: 1; margin-left: 24rpx">
            <text v-if="block.props.showNickname" style="font-size: 32rpx; font-weight: 600">{{ auth.user?.nickname || t('未登录') }}</text>
            <view style="display: flex; gap: 16rpx; margin-top: 4rpx">
              <text v-if="block.props.showScore" style="font-size: 24rpx; color: #999">积分: {{ auth.user?.score || 0 }}</text>
              <text v-if="block.props.showLevel" style="font-size: 24rpx; color: #4f46e5">Lv.{{ block.props.level || 1 }}</text>
            </view>
          </view>
        </view>

        <!-- 倒计时 -->
        <view v-else-if="block.type === 'countdown'" :style="{ background: 'linear-gradient(135deg, ' + (block.props.bgColor || '#4f46e5') + ', ' + (block.props.bgColor || '#6366f1') + ')', color: block.props.textColor || '#fff', textAlign: 'center', padding: (block.props.paddingTop || 12) * 2 + 'rpx 32rpx', borderRadius: (block.props.borderRadius || 8) * 2 + 'rpx' }">
          <text :style="{ fontSize: (block.props.fontSize || 16) * 2 + 'rpx', fontWeight: 600, opacity: 0.9, display: 'block', marginBottom: '16rpx' }">{{ block.props.label }}</text>
          <view style="display: flex; align-items: center; justify-content: center">
            <view style="display: flex; flex-direction: column; align-items: center">
              <view style="background: rgba(255,255,255,0.2); border-radius: 12rpx; padding: 8rpx 20rpx; min-width: 72rpx">
                <text style="font-size: 56rpx; font-weight: 800">{{ getCountdownParts(block).days }}</text>
              </view>
              <text style="font-size: 20rpx; opacity: 0.7; margin-top: 4rpx">天</text>
            </view>
            <text style="font-size: 48rpx; opacity: 0.5; margin: 0 8rpx">:</text>
            <view style="display: flex; flex-direction: column; align-items: center">
              <view style="background: rgba(255,255,255,0.2); border-radius: 12rpx; padding: 8rpx 20rpx; min-width: 72rpx">
                <text style="font-size: 56rpx; font-weight: 800">{{ getCountdownParts(block).hours }}</text>
              </view>
              <text style="font-size: 20rpx; opacity: 0.7; margin-top: 4rpx">时</text>
            </view>
            <text style="font-size: 48rpx; opacity: 0.5; margin: 0 8rpx">:</text>
            <view style="display: flex; flex-direction: column; align-items: center">
              <view style="background: rgba(255,255,255,0.2); border-radius: 12rpx; padding: 8rpx 20rpx; min-width: 72rpx">
                <text style="font-size: 56rpx; font-weight: 800">{{ getCountdownParts(block).minutes }}</text>
              </view>
              <text style="font-size: 20rpx; opacity: 0.7; margin-top: 4rpx">分</text>
            </view>
            <text style="font-size: 48rpx; opacity: 0.5; margin: 0 8rpx">:</text>
            <view style="display: flex; flex-direction: column; align-items: center">
              <view style="background: rgba(255,255,255,0.2); border-radius: 12rpx; padding: 8rpx 20rpx; min-width: 72rpx">
                <text style="font-size: 56rpx; font-weight: 800">{{ getCountdownParts(block).seconds }}</text>
              </view>
              <text style="font-size: 20rpx; opacity: 0.7; margin-top: 4rpx">秒</text>
            </view>
          </view>
        </view>

        <!-- 优惠券 -->
        <view v-else-if="block.type === 'coupon'" :style="{ background: block.props.bgColor || '#ff4d4f', color: block.props.textColor || '#fff', borderRadius: (block.props.borderRadius || 8) * 2 + 'rpx', display: 'flex', alignItems: 'center', overflow: 'hidden', opacity: block.props.expired ? 0.5 : 1 }">
          <view style="flex: 0 0 auto; padding: 24rpx 40rpx; text-align: center; border-right: 2rpx dashed rgba(255,255,255,0.3)">
            <text style="font-size: 48rpx; font-weight: bold">¥{{ block.props.amount }}</text>
            <text style="font-size: 22rpx; opacity: 0.8; display: block">{{ block.props.unit }}</text>
          </view>
          <view style="flex: 1; padding: 24rpx">
            <text style="font-size: 28rpx; font-weight: 600">{{ block.props.title }}</text>
            <text style="font-size: 24rpx; opacity: 0.8; margin-top: 4rpx; display: block">{{ block.props.desc }}</text>
          </view>
        </view>

        <!-- 排行榜 -->
        <view v-else-if="block.type === 'ranking'" :style="{ background: block.props.bgColor || '#fff', borderRadius: (block.props.borderRadius || 12) * 2 + 'rpx' }">
          <view style="padding: 24rpx 32rpx; font-size: 32rpx; font-weight: 600; border-bottom: 1rpx solid #f5f5f5">{{ block.props.title }}</view>
          <view v-for="(item, i) in getRankingList(block)" :key="i" style="display: flex; align-items: center; gap: 24rpx; padding: 20rpx 32rpx">
            <text :style="{ width: '48rpx', textAlign: 'center', fontSize: '32rpx', fontWeight: 'bold', color: i < 3 ? ['#ff4d4f','#fa8c16','#faad14'][i] : '#ccc' }">{{ i + 1 }}</text>
            <view v-if="block.props.showAvatar" style="width: 64rpx; height: 64rpx; border-radius: 50%; background: #4f46e5; display: flex; align-items: center; justify-content: center; color: #fff; font-size: 26rpx">{{ item.name?.[0] || 'U' }}</view>
            <text style="flex: 1; font-size: 28rpx">{{ item.name || ('用户' + (i+1)) }}</text>
            <text v-if="block.props.showScore" style="font-size: 26rpx; color: #4f46e5; font-weight: 600">{{ item.score || (1000 - i * 50) }}分</text>
          </view>
        </view>

        <!-- 活动卡片 -->
        <view v-else-if="block.type === 'activity-card'" :style="{ background: block.props.bgColor || '#fff', borderRadius: (block.props.borderRadius || 12) * 2 + 'rpx', overflow: 'hidden', boxShadow: '0 4rpx 24rpx rgba(0,0,0,0.08)' }">
          <view :style="{ height: '280rpx', background: '#f5f5f5', display: 'flex', alignItems: 'center', justifyContent: 'center' }">
            <image v-if="block.props.image" :src="block.props.image" mode="aspectFill" style="width:100%;height:100%" />
            <text v-else style="font-size: 64rpx">🎯</text>
          </view>
          <view style="padding: 24rpx 32rpx">
            <text style="font-size: 32rpx; font-weight: 600">{{ block.props.title }}</text>
            <text style="font-size: 26rpx; color: #999; margin-top: 8rpx; display: block">{{ block.props.desc }}</text>
            <view style="display: flex; gap: 24rpx; margin-top: 16rpx">
              <text v-if="block.props.startTime" style="font-size: 24rpx; color: #999">🕐 {{ block.props.startTime }}</text>
              <text v-if="block.props.location" style="font-size: 24rpx; color: #999">📍 {{ block.props.location }}</text>
            </view>
            <text style="font-size: 24rpx; color: #4f46e5; margin-top: 16rpx; display: block">已报名 {{ block.props.joinCount || 0 }} 人</text>
          </view>
        </view>

        <!-- 悬浮按钮 -->
        <view v-else-if="block.type === 'float-button'"
          :style="getFloatStyle(block.props)"
          @tap="handleAction(block.props)">
          <text :style="{ fontSize: (block.props.size || 48) * 2 + 'rpx', color: block.props.textColor || '#fff' }">{{ block.props.icon || '➕' }}</text>
          <text v-if="block.props.text" :style="{ fontSize: '24rpx', color: block.props.textColor || '#fff', marginLeft: '8rpx' }">{{ block.props.text }}</text>
        </view>

        <!-- 自定义HTML -->
        <rich-text v-else-if="block.type === 'html'" :nodes="sanitizeHtml(block.props.html)" />

        <!-- 广告位 -->
        <view v-else-if="block.type === 'ad-banner'" @tap="handleAction(block.props)">
          <image v-if="block.props.src" :src="block.props.src" mode="aspectFill" :style="{ width: '100%', height: (block.props.height || 80) * 2 + 'rpx', borderRadius: (block.props.borderRadius || 12) * 2 + 'rpx' }" />
          <view v-else :style="{ height: (block.props.height || 80) * 2 + 'rpx', borderRadius: (block.props.borderRadius || 12) * 2 + 'rpx', background: 'linear-gradient(135deg, #667eea, #764ba2)', display: 'flex', alignItems: 'center', justifyContent: 'center' }">
            <text style="color: #fff; font-size: 28rpx">{{ t('广告位') }}</text>
          </view>
        </view>

        <!-- 步骤指引 -->
        <view v-else-if="block.type === 'step-guide'" :style="{ background: block.props.bgColor || '#fff', borderRadius: (block.props.borderRadius || 12) * 2 + 'rpx' }">
          <view v-for="(step, i) in parseList(block.props.steps)" :key="i" :style="{ display: 'flex', gap: '24rpx', padding: '24rpx 32rpx', position: 'relative' }">
            <view :style="{ width: '64rpx', height: '64rpx', borderRadius: '50%', background: block.props.activeColor || '#4f46e5', color: '#fff', display: 'flex', alignItems: 'center', justifyContent: 'center', fontSize: '28rpx', fontWeight: 'bold', flexShrink: 0 }">
              <text v-if="!step.icon">{{ i + 1 }}</text>
              <text v-else style="font-size: 32rpx">{{ step.icon }}</text>
            </view>
            <view style="flex: 1">
              <text style="font-size: 28rpx; font-weight: 600">{{ step.title }}</text>
              <text style="font-size: 24rpx; color: #999; margin-top: 4rpx; display: block">{{ step.desc }}</text>
            </view>
            <view v-if="i < parseList(block.props.steps).length - 1" :style="{ position: 'absolute', left: '64rpx', top: '88rpx', bottom: '-24rpx', width: '4rpx', background: block.props.activeColor || '#4f46e5', opacity: 0.2 }" />
          </view>
        </view>

        <!-- 数据统计 -->
        <view v-else-if="block.type === 'data-stats'" :style="{ background: block.props.bgColor || '#fff', borderRadius: (block.props.borderRadius || 12) * 2 + 'rpx', display: 'flex', flexWrap: 'wrap' }">
          <view v-for="(stat, i) in parseList(block.props.stats)" :key="i" :style="{ width: (100 / (block.props.columns || 3)) + '%', textAlign: 'center', padding: '24rpx 16rpx', boxSizing: 'border-box' }">
            <text style="font-size: 48rpx; display: block">{{ stat.icon }}</text>
            <view style="margin-top: 8rpx">
              <text style="font-size: 40rpx; font-weight: bold; color: #4f46e5">{{ stat.value }}</text>
              <text style="font-size: 24rpx; color: #999">{{ stat.unit }}</text>
            </view>
            <text style="font-size: 24rpx; color: #999; margin-top: 4rpx; display: block">{{ stat.label }}</text>
          </view>
        </view>

        <!-- 天气组件 -->
        <view v-else-if="block.type === 'weather'" :style="getWeatherStyle(block.props)">
          <!-- 横条形 -->
          <view v-if="block.props.variant === 'horizontal'" style="display: flex; align-items: center; justify-content: space-between">
            <view style="display: flex; align-items: center">
              <text :style="{ fontSize: (block.props.iconSize || 28) * 2 + 'rpx', marginRight: '16rpx' }">{{ block.props.weatherIcon || '☀️' }}</text>
              <view>
                <text :style="{ fontSize: (block.props.tempFontSize || 32) * 2 + 'rpx', fontWeight: '700', color: block.props.tempColor, lineHeight: 1 }">{{ block.props.temp }}°</text>
                <text style="font-size: 26rpx; color: #666; display: block; margin-top: 4rpx">{{ block.props.city }} · {{ block.props.weatherDesc }}</text>
              </view>
            </view>
            <view v-if="block.props.showHumidity || block.props.showWind" style="display: flex">
              <text v-if="block.props.showHumidity" style="font-size: 24rpx; color: #999; margin-left: 16rpx">💧 {{ block.props.humidity }}</text>
              <text v-if="block.props.showWind" style="font-size: 24rpx; color: #999; margin-left: 16rpx">🌬️ {{ block.props.windSpeed }}</text>
            </view>
          </view>
          <!-- 方形 -->
          <view v-else-if="block.props.variant === 'square'" style="display: flex; flex-direction: column; align-items: center; text-align: center">
            <text :style="{ fontSize: (block.props.iconSize || 28) * 2 + 'rpx' }">{{ block.props.weatherIcon || '☀️' }}</text>
            <text :style="{ fontSize: (block.props.tempFontSize || 32) * 2 + 'rpx', fontWeight: '700', color: block.props.tempColor, lineHeight: 1.2 }">{{ block.props.temp }}°</text>
            <text style="font-size: 26rpx; color: #666; margin-top: 8rpx">{{ block.props.city }}</text>
            <text style="font-size: 24rpx; color: #999; margin-top: 4rpx">{{ block.props.weatherDesc }}</text>
            <view v-if="block.props.showHumidity || block.props.showWind" style="display: flex; margin-top: 12rpx">
              <text v-if="block.props.showHumidity" style="font-size: 22rpx; color: #999; margin-right: 16rpx">💧 {{ block.props.humidity }}</text>
              <text v-if="block.props.showWind" style="font-size: 22rpx; color: #999">🌬️ {{ block.props.windSpeed }}</text>
            </view>
          </view>
          <!-- 紧凑型 -->
          <view v-else-if="block.props.variant === 'compact'" style="display: flex; align-items: center">
            <text :style="{ fontSize: (block.props.iconSize || 28) * 2 + 'rpx', marginRight: '8rpx' }">{{ block.props.weatherIcon || '☀️' }}</text>
            <text :style="{ fontSize: (block.props.tempFontSize || 32) * 2 + 'rpx', fontWeight: '700', color: block.props.tempColor, marginRight: '12rpx' }">{{ block.props.temp }}°</text>
            <text style="font-size: 26rpx; color: #999">{{ block.props.city }} {{ block.props.weatherDesc }}</text>
          </view>
          <!-- 玻璃拟态 / 详细型 -->
          <view v-else-if="block.props.variant === 'glass' || block.props.variant === 'detailed'" :style="{ position: 'relative', borderRadius: '24rpx', overflow: 'hidden', padding: '40rpx' }">
            <view :style="{ position: 'absolute', top: 0, left: 0, right: 0, bottom: 0, background: 'linear-gradient(135deg, ' + (block.props.gradientFrom || '#667eea') + ', ' + (block.props.gradientTo || '#764ba2') + ')' }" />
            <view style="position: relative">
              <view style="display: flex; align-items: flex-start; justify-content: space-between">
                <view>
                  <text style="font-size: 28rpx; color: rgba(255,255,255,0.9)">{{ block.props.city }}</text>
                  <text :style="{ fontSize: (block.props.tempFontSize || 32) * 2 + 'rpx', fontWeight: '700', color: '#fff', lineHeight: 1.2, display: 'block' }">{{ block.props.temp }}°</text>
                  <text style="font-size: 26rpx; color: rgba(255,255,255,0.8)">{{ block.props.weatherDesc }}</text>
                </view>
                <text :style="{ fontSize: (block.props.iconSize || 28) * 2 + 'rpx' }">{{ block.props.weatherIcon || '☀️' }}</text>
              </view>
              <view v-if="block.props.variant === 'detailed' && (block.props.showHumidity || block.props.showWind)" style="display: flex; margin-top: 32rpx; padding-top: 24rpx; border-top: 1rpx solid rgba(255,255,255,0.15)">
                <view v-if="block.props.showHumidity" style="display: flex; flex-direction: column; align-items: center; flex: 1">
                  <text style="font-size: 40rpx">💧</text>
                  <text style="font-size: 22rpx; color: rgba(255,255,255,0.7); margin-top: 4rpx">湿度</text>
                  <text style="font-size: 28rpx; color: #fff; font-weight: 600">{{ block.props.humidity }}</text>
                </view>
                <view v-if="block.props.showWind" style="display: flex; flex-direction: column; align-items: center; flex: 1">
                  <text style="font-size: 40rpx">🌬️</text>
                  <text style="font-size: 22rpx; color: rgba(255,255,255,0.7); margin-top: 4rpx">风力</text>
                  <text style="font-size: 28rpx; color: #fff; font-weight: 600">{{ block.props.windSpeed }}</text>
                </view>
              </view>
              <view v-else-if="block.props.showHumidity || block.props.showWind" style="display: flex; margin-top: 16rpx">
                <text v-if="block.props.showHumidity" style="font-size: 24rpx; color: rgba(255,255,255,0.8); margin-right: 24rpx">💧 {{ block.props.humidity }}</text>
                <text v-if="block.props.showWind" style="font-size: 24rpx; color: rgba(255,255,255,0.8)">🌬️ {{ block.props.windSpeed }}</text>
              </view>
            </view>
          </view>
        </view>

        <!-- 进度条 -->
        <view v-else-if="block.type === 'progress-bar'">
          <view v-if="block.props.labelPosition === 'top'" style="display: flex; justify-content: space-between; margin-bottom: 12rpx">
            <text style="font-size: 26rpx; color: #666">{{ block.props.labelText || (block.props.value + '%') }}</text>
          </view>
          <view style="display: flex; align-items: center">
            <view :style="{ flex: 1, height: (block.props.height || 12) * 2 + 'rpx', background: block.props.trackColor || '#e8e8e8', borderRadius: (block.props.borderRadius || 6) * 2 + 'rpx', overflow: 'hidden', position: 'relative' }">
              <view :style="getProgressBarStyle(block.props)" />
            </view>
            <text v-if="block.props.showLabel && block.props.labelPosition === 'right'" style="font-size: 26rpx; color: #666; margin-left: 16rpx; min-width: 80rpx; text-align: right">{{ block.props.labelText || (block.props.value + '%') }}</text>
          </view>
        </view>

        <!-- 圆环进度 -->
        <view v-else-if="block.type === 'progress-ring'" style="display: flex; flex-direction: column; align-items: center; justify-content: center">
          <view :style="{ position: 'relative', width: (block.props.size || 120) * 2 + 'rpx', height: (block.props.size || 120) * 2 + 'rpx' }">
            <view :style="getProgressRingStyle(block.props)" />
            <view :style="getProgressRingInnerStyle(block.props)" />
            <view :style="{ position: 'absolute', top: '50%', left: '50%', transform: 'translate(-50%, -50%)', textAlign: 'center' }">
              <text v-if="block.props.showLabel" :style="{ fontSize: (block.props.labelFontSize || 20) * 2 + 'rpx', fontWeight: '700', color: block.props.labelColor || '#333' }">{{ block.props.labelText || (block.props.value + '%') }}</text>
            </view>
          </view>
        </view>

        <!-- 统计卡片 -->
        <view v-else-if="block.type === 'stat-card'" :style="getStatCardStyle(block.props)">
          <view :style="{ display: 'flex', alignItems: 'center', flexDirection: block.props.layout === 'vertical' ? 'column' : 'row' }">
            <view :style="{ width: '96rpx', height: '96rpx', borderRadius: '24rpx', background: block.props.iconBg || 'rgba(255,255,255,0.2)', display: 'flex', alignItems: 'center', justifyContent: 'center', fontSize: '48rpx' }">
              <text>{{ block.props.icon || '📊' }}</text>
            </view>
            <view :style="{ flex: 1, marginLeft: block.props.layout === 'vertical' ? '0' : '32rpx', textAlign: block.props.layout === 'vertical' ? 'center' : 'left', marginTop: block.props.layout === 'vertical' ? '16rpx' : '0' }">
              <text :style="{ fontSize: '24rpx', color: block.props.textColor || '#fff', opacity: 0.8 }">{{ block.props.label }}</text>
              <view style="display: flex; align-items: baseline">
                <text :style="{ fontSize: '56rpx', fontWeight: '800', color: block.props.textColor || '#fff' }">{{ block.props.value }}</text>
                <text :style="{ fontSize: '26rpx', color: block.props.textColor || '#fff', opacity: 0.7, marginLeft: '8rpx' }">{{ block.props.unit }}</text>
              </view>
              <text v-if="block.props.trendType !== 'none' && block.props.trend" :style="{ fontSize: '24rpx', color: block.props.trendType === 'up' ? '#4ade80' : '#f87171', marginTop: '4rpx' }">{{ block.props.trendType === 'up' ? '↑' : '↓' }} {{ block.props.trend }}%</text>
            </view>
          </view>
        </view>

        <!-- 图标列表 -->
        <view v-else-if="block.type === 'icon-list'" :style="{ background: block.props.bgColor || '#fff', borderRadius: (block.props.borderRadius || 12) * 2 + 'rpx', overflow: 'hidden' }">
          <view v-for="(item, i) in parseList(block.props.items)" :key="i"
            :style="{ display: 'flex', alignItems: 'center', padding: '24rpx 32rpx', borderBottom: (block.props.showDivider && i < parseList(block.props.items).length - 1) ? '1rpx solid #f5f5f5' : 'none' }"
            @tap="navigateTo(item.url)">
            <view :style="{ width: '72rpx', height: '72rpx', borderRadius: '16rpx', background: block.props.iconBg || '#f5f3ff', display: 'flex', alignItems: 'center', justifyContent: 'center', fontSize: '36rpx', flexShrink: 0 }">
              <text>{{ item.icon || '📋' }}</text>
            </view>
            <view style="flex: 1; margin-left: 24rpx">
              <text :style="{ fontSize: (block.props.textSize || 14) * 2 + 'rpx', fontWeight: '600', color: '#333' }">{{ item.text }}</text>
              <text v-if="item.desc" :style="{ fontSize: (block.props.descSize || 12) * 2 + 'rpx', color: '#999', display: 'block', marginTop: '4rpx' }">{{ item.desc }}</text>
            </view>
            <text v-if="block.props.showArrow" style="color: #ccc; font-size: 32rpx">›</text>
          </view>
        </view>

        <!-- 联系人卡片 -->
        <view v-else-if="block.type === 'contact-card'" :style="{ background: 'linear-gradient(135deg, ' + (block.props.gradientFrom || '#667eea') + ', ' + (block.props.gradientTo || '#764ba2') + ')', borderRadius: (block.props.borderRadius || 16) * 2 + 'rpx', padding: '40rpx 32rpx', overflow: 'hidden' }">
          <view style="display: flex; align-items: center">
            <image v-if="block.props.avatar" :src="block.props.avatar" mode="aspectFill" style="width: 112rpx; height: 112rpx; border-radius: 50%; flex-shrink: 0; border: 4rpx solid rgba(255,255,255,0.3)" />
            <view v-else style="width: 112rpx; height: 112rpx; border-radius: 50%; background: rgba(255,255,255,0.2); display: flex; align-items: center; justify-content: center; flex-shrink: 0">
              <text style="font-size: 44rpx; font-weight: 700; color: #fff">{{ (block.props.name || 'U')[0] }}</text>
            </view>
            <view style="margin-left: 32rpx">
              <text style="font-size: 36rpx; font-weight: 700; color: #fff">{{ block.props.name }}</text>
              <text style="font-size: 26rpx; color: rgba(255,255,255,0.8); display: block; margin-top: 4rpx">{{ block.props.position }}</text>
            </view>
          </view>
          <view style="margin-top: 32rpx; display: flex; flex-direction: column">
            <view style="display: flex; align-items: center; margin-bottom: 16rpx">
              <text style="font-size: 28rpx; margin-right: 16rpx">📞</text>
              <text style="font-size: 26rpx; color: rgba(255,255,255,0.9)">{{ block.props.phone }}</text>
            </view>
            <view v-if="block.props.showEmail && block.props.email" style="display: flex; align-items: center; margin-bottom: 16rpx">
              <text style="font-size: 28rpx; margin-right: 16rpx">✉️</text>
              <text style="font-size: 26rpx; color: rgba(255,255,255,0.9)">{{ block.props.email }}</text>
            </view>
            <view v-if="block.props.showAddress && block.props.address" style="display: flex; align-items: flex-start">
              <text style="font-size: 28rpx; margin-right: 16rpx">📍</text>
              <text style="font-size: 26rpx; color: rgba(255,255,255,0.9); flex: 1">{{ block.props.address }}</text>
            </view>
          </view>
          <view v-if="block.props.showCallButton" style="margin-top: 32rpx" @tap="handleCall(block.props.phone)">
            <view style="padding: 20rpx; border-radius: 16rpx; background: rgba(255,255,255,0.2); display: flex; align-items: center; justify-content: center">
              <text style="font-size: 28rpx; font-weight: 600; color: #fff">📞 拨打电话</text>
            </view>
          </view>
        </view>

        <!-- 标签云 -->
        <view v-else-if="block.type === 'tag-cloud'" :style="{ background: block.props.bgColor || '#fff', borderRadius: (block.props.borderRadius || 12) * 2 + 'rpx', padding: (block.props.paddingTop || 16) * 2 + 'rpx ' + '32rpx' }">
          <scroll-view v-if="block.props.layout === 'scroll'" scroll-x style="white-space: nowrap">
            <text v-for="(tag, i) in parseList(block.props.tags)" :key="i"
              :style="getTagStyle(tag, block.props)"
              @tap="navigateTo(tag.url)">{{ tag.text }}</text>
          </scroll-view>
          <view v-else style="display: flex; flex-wrap: wrap">
            <text v-for="(tag, i) in parseList(block.props.tags)" :key="i"
              :style="getTagStyle(tag, block.props)"
              @tap="navigateTo(tag.url)">{{ tag.text }}</text>
          </view>
        </view>

        <!-- 渐变标题栏 -->
        <view v-else-if="block.type === 'gradient-header'" :style="{ background: 'linear-gradient(135deg, ' + (block.props.gradientFrom || '#667eea') + ', ' + (block.props.gradientTo || '#764ba2') + ')', height: (block.props.height || 120) * 2 + 'rpx', borderRadius: (block.props.borderRadius || 0) * 2 + 'rpx', display: 'flex', alignItems: 'center', padding: '0 40rpx' }">
          <text v-if="block.props.showIcon" :style="{ fontSize: (block.props.iconSize || 40) * 2 + 'rpx', marginRight: '32rpx' }">{{ block.props.icon || '🍲' }}</text>
          <view :style="{ textAlign: block.props.textAlign || 'left', flex: 1 }">
            <text :style="{ fontSize: (block.props.titleSize || 24) * 2 + 'rpx', fontWeight: '800', color: block.props.textColor || '#fff' }">{{ block.props.title }}</text>
            <text v-if="block.props.subtitle" :style="{ fontSize: (block.props.subtitleSize || 14) * 2 + 'rpx', color: block.props.textColor || '#fff', opacity: 0.8, display: 'block', marginTop: '8rpx' }">{{ block.props.subtitle }}</text>
          </view>
        </view>

        <!-- 二维码展示 -->
        <view v-else-if="block.type === 'qrcode-display'" :style="{ background: block.props.bgColor || '#fff', borderRadius: (block.props.borderRadius || 16) * 2 + 'rpx', padding: (block.props.paddingTop || 24) * 2 + 'rpx 40rpx', textAlign: 'center' }">
          <text v-if="block.props.showTitle" style="font-size: 32rpx; font-weight: 700; color: #333">{{ block.props.title }}</text>
          <text v-if="block.props.showDesc" style="font-size: 26rpx; color: #999; display: block; margin-top: 8rpx; margin-bottom: 32rpx">{{ block.props.desc }}</text>
          <view :style="{ width: (block.props.qrSize || 160) * 2 + 'rpx', height: (block.props.qrSize || 160) * 2 + 'rpx', margin: '0 auto', background: '#f5f5f5', borderRadius: '24rpx', display: 'flex', alignItems: 'center', justifyContent: 'center', border: '2rpx solid #e8e8e8' }">
            <text style="font-size: 96rpx; color: #999">📋</text>
          </view>
        </view>

        <!-- 未知组件 -->
        <view v-else style="padding: 24rpx; color: #ccc; text-align: center">
          <text style="font-size: 28rpx">未知组件: {{ block.type }}</text>
        </view>
      </view>
    </template>

    <!-- 空状态 -->
    <view v-else-if="!loading" class="dynamic-empty">
      <text style="font-size: 80rpx">📄</text>
      <text style="font-size: 28rpx; color: #999; margin-top: 16rpx">{{ t('页面内容为空') }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, reactive, computed, onUnmounted } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { pageBuilderApi, contentApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { sanitizeHtml } from '@/utils/sanitize'
import type { BlockData } from '@feige/page-renderer-schema'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const auth = useAuthStore()
const loading = ref(true)
const blocks = ref<BlockData[]>([])
const pageName = ref('')
const activeTabs = reactive<Record<string, number>>({})
// eslint-disable-next-line @typescript-eslint/no-explicit-any
const postListMap = reactive<Record<string, any[]>>({})
const rankingMap = reactive<Record<string, Array<{ name: string; score: number }>>>({})
// eslint-disable-next-line @typescript-eslint/no-explicit-any
const countdownMap = reactive<Record<string, any>>({})

// 过滤隐藏的组件
const visibleBlocks = computed(() => blocks.value.filter(b => !b.props?._hidden))

const countdownTimers: ReturnType<typeof setInterval>[] = []
const pageKey = ref('home')

useLoad((options) => {
  pageKey.value = options?.key || 'home'
  loadPage()
})

const loadPage = async () => {
// 修复P7: loadPage 前先清除旧定时器，防止重复调用时定时器堆积
countdownTimers.forEach(timer => clearInterval(timer))
countdownTimers.length = 0
loading.value = true
  try {
    const res = await pageBuilderApi.getPublished(pageKey.value) as { pageName?: string; schema?: string }
    pageName.value = res.pageName || t('页面')
    blocks.value = res.schema ? JSON.parse(res.schema) : []

    // 加载帖子列表组件的数据
    const postListBlocks = blocks.value.filter(b => b.type === 'post-list')
    for (const block of postListBlocks) {
      try {
        const params: Record<string, string | number | boolean | undefined> = { page: 1, pageSize: block.props.pageSize || 10, schoolId: auth.schoolId }
        if (block.props.sortType === 'hot') params.requestType = 'hot'
        if (block.props.plateId) params.plateId = block.props.plateId
        const result = await contentApi.getHome(params)
        postListMap[block.id] = result.list || []
      } catch (e) { console.warn('帖子列表加载失败', e); postListMap[block.id] = [] }
    }

    // 初始化标签页状态
    blocks.value.forEach(block => {
      if (block.type === 'tabs') activeTabs[block.id] = 0
      if (block.type === 'countdown' && block.props.endTime) startCountdown(block)
    })
  } catch {
    Taro.showToast({ title: t('页面加载失败'), icon: 'none' })
  } finally {
    loading.value = false
  }
}

// P3性能优化: parseList 添加记忆化缓存，避免模板中重复调用时每次重新 JSON.parse
// eslint-disable-next-line @typescript-eslint/no-explicit-any
const parseCache = new Map<string, any[]>()
// eslint-disable-next-line @typescript-eslint/no-explicit-any
const parseList = (val: any): any[] => {
  if (Array.isArray(val)) return val
  if (!val || typeof val !== 'string') return []
  const cached = parseCache.get(val)
  if (cached) return cached
  try {
    const result = JSON.parse(val || '[]')
    const arr = Array.isArray(result) ? result : []
    parseCache.set(val, arr)
    return arr
  } catch { return [] }
}

const getPostList = (blockId: string) => postListMap[blockId] || []

const getRankingList = (block: BlockData) => {
  // 静态展示，后续可接入后端排行API
  return rankingMap[block.id] || Array.from({ length: Math.min(block.props.limit || 10, 5) }, (_, i) => ({
    name: t('用户') + (i + 1),
    score: 1000 - i * 50,
  }))
}

// eslint-disable-next-line @typescript-eslint/no-explicit-any
const getTextStyle = (props: Record<string, any>) => ({
  fontSize: (props.fontSize || 14) * 2 + 'rpx',
  color: props.color || '#333',
  fontWeight: props.fontWeight || 'normal',
  textAlign: props.textAlign || 'left',
  lineHeight: props.lineHeight || 1.6,
  letterSpacing: (props.letterSpacing || 0) * 2 + 'rpx',
  padding: ((props.paddingTop ?? 8) * 2) + 'rpx ' + '24rpx',
  wordBreak: 'break-word' as const,
})

// eslint-disable-next-line @typescript-eslint/no-explicit-any
const getWrapperStyle = (props: Record<string, any>) => ({
  marginTop: (props.marginTop || 0) * 2 + 'rpx',
  marginBottom: (props.marginBottom || 0) * 2 + 'rpx',
  marginLeft: (props.marginLeft || 0) * 2 + 'rpx',
  marginRight: (props.marginRight || 0) * 2 + 'rpx',
  paddingTop: (props.paddingTop || 0) * 2 + 'rpx',
  paddingBottom: (props.paddingBottom || 0) * 2 + 'rpx',
  borderRadius: (props.borderRadius || 0) * 2 + 'rpx',
  background: props.bgColor && props.bgColor !== 'transparent' ? props.bgColor : 'transparent',
  borderWidth: (props.borderWidth || 0) > 0 ? props.borderWidth + 'px' : '0',
  borderColor: props.borderColor || 'transparent',
  borderStyle: 'solid',
  overflow: 'hidden',
})

// eslint-disable-next-line @typescript-eslint/no-explicit-any
const getBtnStyle = (props: Record<string, any>) => ({
  width: props.fullWidth ? '100%' : 'auto',
  padding: '16rpx 48rpx',
  background: props.bgColor,
  color: props.textColor,
  border: 'none',
  borderRadius: props.round ? '48rpx' : '12rpx',
  fontSize: (props.fontSize || 14) * 2 + 'rpx',
  fontWeight: props.bold ? 'bold' : 'normal',
})

// eslint-disable-next-line @typescript-eslint/no-explicit-any
const getFloatStyle = (props: Record<string, any>) => {
  const pos: Record<string, string | number> = { position: 'fixed', zIndex: 999 }
  if (props.position === 'bottom-right') { pos.bottom = (props.offsetBottom || 80) * 2 + 'rpx'; pos.right = (props.offsetSide || 24) * 2 + 'rpx' }
  else if (props.position === 'bottom-left') { pos.bottom = (props.offsetBottom || 80) * 2 + 'rpx'; pos.left = (props.offsetSide || 24) * 2 + 'rpx' }
  else if (props.position === 'top-right') { pos.top = (props.offsetBottom || 80) * 2 + 'rpx'; pos.right = (props.offsetSide || 24) * 2 + 'rpx' }
  else if (props.position === 'top-left') { pos.top = (props.offsetBottom || 80) * 2 + 'rpx'; pos.left = (props.offsetSide || 24) * 2 + 'rpx' }
  pos.width = (props.size || 48) * 2 + 'rpx'
  pos.height = (props.size || 48) * 2 + 'rpx'
  pos.borderRadius = '50%'
  pos.background = props.bgColor
  pos.display = 'flex'
  pos.alignItems = 'center'
  pos.justifyContent = 'center'
  pos.boxShadow = '0 8rpx 24rpx rgba(0,0,0,0.2)'
  return pos
}

// ==================== 新增辅助函数 ====================

// eslint-disable-next-line @typescript-eslint/no-explicit-any
const getTabsContainerStyle = (props: Record<string, any>) => {
  const type = props.type || 'line'
  const base: Record<string, string | number> = {
    display: 'flex',
    background: props.bgColor || '#fff',
    position: props.fixed ? 'sticky' : 'relative',
    top: props.fixed ? '0' : 'auto',
    zIndex: 10,
  }
  if (type === 'line') {
    base.borderBottom = '1rpx solid #f0f0f0'
  } else if (type === 'card') {
    base.padding = '16rpx 24rpx'
    base.gap = '8rpx'
  } else if (type === 'pill') {
    base.padding = '20rpx 24rpx'
    base.gap = '12rpx'
    base.justifyContent = 'center'
  }
  return base
}

// eslint-disable-next-line @typescript-eslint/no-explicit-any
const getTabItemStyle = (props: Record<string, any>, blockId: string, index: number) => {
  const type = props.type || 'line'
  const isActive = activeTabs[blockId] === index
  const activeColor = props.activeColor || '#4f46e5'
  const inactiveColor = props.inactiveColor || '#999'
  const base: Record<string, string | number> = {
    fontSize: '28rpx',
    whiteSpace: 'nowrap',
  }
  if (type === 'line') {
    base.padding = '20rpx 32rpx'
    base.fontWeight = isActive ? 'bold' : 'normal'
    base.color = isActive ? activeColor : inactiveColor
    base.borderBottom = isActive ? '4rpx solid ' + activeColor : '4rpx solid transparent'
  } else if (type === 'card') {
    base.padding = '16rpx 32rpx'
    base.fontWeight = isActive ? 'bold' : 'normal'
    base.color = isActive ? '#fff' : inactiveColor
    base.background = isActive ? activeColor : 'transparent'
    base.borderRadius = '8rpx'
  } else if (type === 'pill') {
    base.padding = '16rpx 40rpx'
    base.fontWeight = isActive ? 'bold' : 'normal'
    base.color = isActive ? '#fff' : inactiveColor
    base.background = isActive ? activeColor : '#f0f0f0'
    base.borderRadius = '40rpx'
  }
  return base
}

// eslint-disable-next-line @typescript-eslint/no-explicit-any
const getPostItemStyle = (props: Record<string, any>) => {
  const layout = props.layout || 'list'
  if (layout === 'card') {
    return {
      background: '#fff',
      borderRadius: '16rpx',
      padding: '24rpx',
      margin: '16rpx',
      boxShadow: '0 2rpx 8rpx rgba(0,0,0,0.04)',
    }
  }
  // list 布局：更紧凑，无阴影
  return {
    background: '#fff',
    padding: '24rpx',
    borderBottom: '1rpx solid #f5f5f5',
  }
}

// ==================== 新组件辅助函数 ====================

// eslint-disable-next-line @typescript-eslint/no-explicit-any
const getWeatherStyle = (props: Record<string, any>) => {
  const isGradient = props.variant === 'glass' || props.variant === 'detailed'
  return {
    background: isGradient ? 'transparent' : (props.bgColor || '#fff'),
    borderRadius: (props.borderRadius || 12) * 2 + 'rpx',
    padding: (props.paddingTop || 16) * 2 + 'rpx ' + '32rpx',
    boxShadow: props.variant === 'horizontal' ? '0 4rpx 24rpx rgba(0,0,0,0.06)' : 'none',
  }
}

// eslint-disable-next-line @typescript-eslint/no-explicit-any
const getProgressBarStyle = (props: Record<string, any>) => {
  const percent = Math.min(100, Math.max(0, ((props.value || 0) / (props.max || 100)) * 100))
  const barColor = props.barColor || '#4f46e5'
  const barColorTo = props.barColorTo || '#6366f1'
  let background = `linear-gradient(90deg, ${barColor}, ${barColorTo})`
  if (props.striped) {
    background = `repeating-linear-gradient(45deg, ${barColor}cc, ${barColor}cc 8rpx, ${barColor}99 8rpx, ${barColor}99 16rpx)`
  }
  const style: Record<string, string | number> = {
    width: percent + '%',
    height: '100%',
    borderRadius: (props.borderRadius || 6) * 2 + 'rpx',
    background,
    transition: props.animated ? 'width 0.8s ease' : 'width 0.6s ease',
  }
  return style
}

// eslint-disable-next-line @typescript-eslint/no-explicit-any
const getProgressRingStyle = (props: Record<string, any>) => {
  const size = (props.size || 120) * 2
  const percent = Math.min(100, Math.max(0, ((props.value || 0) / (props.max || 100)) * 100))
  return {
    width: size + 'rpx',
    height: size + 'rpx',
    borderRadius: '50%',
    background: `conic-gradient(${props.ringColor || '#4f46e5'} ${percent}%, ${props.trackColor || '#e8e8e8'} ${percent}%)`,
    position: 'absolute' as const,
    top: '0',
    left: '0',
  }
}

// eslint-disable-next-line @typescript-eslint/no-explicit-any
const getProgressRingInnerStyle = (props: Record<string, any>) => {
  const size = (props.size || 120) * 2
  const stroke = (props.strokeWidth || 8) * 2
  const innerSize = size - stroke * 2
  return {
    width: innerSize + 'rpx',
    height: innerSize + 'rpx',
    borderRadius: '50%',
    background: props.bgColor && props.bgColor !== 'transparent' ? props.bgColor : '#f5f5f5',
    position: 'absolute' as const,
    top: stroke + 'rpx',
    left: stroke + 'rpx',
  }
}

// eslint-disable-next-line @typescript-eslint/no-explicit-any
const getStatCardStyle = (props: Record<string, any>) => ({
  background: `linear-gradient(135deg, ${props.gradientFrom || '#667eea'}, ${props.gradientTo || '#764ba2'})`,
  borderRadius: (props.borderRadius || 16) * 2 + 'rpx',
  padding: (props.paddingTop || 20) * 2 + 'rpx ' + '40rpx',
  boxShadow: '0 8rpx 40rpx rgba(0,0,0,0.1)',
})

// eslint-disable-next-line @typescript-eslint/no-explicit-any
const getTagStyle = (tag: any, props: Record<string, any>) => ({
  display: 'inline-block',
  padding: '8rpx 24rpx',
  fontSize: (props.textSize || 13) * 2 + 'rpx',
  color: tag.color || '#4f46e5',
  background: props.tagBg && props.tagBg !== 'transparent' ? props.tagBg : (props.tagBorder ? 'transparent' : (tag.color || '#4f46e5') + '15'),
  border: props.tagBorder ? `1rpx solid ${tag.color || '#4f46e5'}` : 'none',
  borderRadius: (props.tagRadius || 20) * 2 + 'rpx',
  marginRight: (props.gap || 8) * 2 + 'rpx',
  marginBottom: (props.gap || 8) * 2 + 'rpx',
})

const handleCall = (phone: string) => {
  if (phone) Taro.makePhoneCall({ phoneNumber: phone })
}

const startCountdown = (block: BlockData) => {
  const update = () => {
    const end = new Date(block.props.endTime).getTime()
    const now = Date.now()
    const diff = end - now
    if (diff <= 0) {
      countdownMap[block.id] = { days: '00', hours: '00', minutes: '00', seconds: '00', text: '已结束' }
      return
    }
    const d = Math.floor(diff / 86400000)
    const h = Math.floor((diff % 86400000) / 3600000)
    const m = Math.floor((diff % 3600000) / 60000)
    const s = Math.floor((diff % 60000) / 1000)
    countdownMap[block.id] = {
      days: String(d).padStart(2, '0'),
      hours: String(h).padStart(2, '0'),
      minutes: String(m).padStart(2, '0'),
      seconds: String(s).padStart(2, '0'),
      text: (d > 0 ? d + t('天') + ' ' : '') + String(h).padStart(2, '0') + ':' + String(m).padStart(2, '0') + ':' + String(s).padStart(2, '0'),
    }
  }
  update()
  const timer = setInterval(update, 1000)
  countdownTimers.push(timer)
}

const _getCountdown = (block: BlockData) => countdownMap[block.id]?.text || '00:00:00'
 
const getCountdownParts = (block: BlockData) => countdownMap[block.id] || { days: '00', hours: '00', minutes: '00', seconds: '00' }

// S2/S5修复: URL 白名单校验，禁止跳转到未授权外部域名
const ALLOWED_HOSTS = ['feige.com', 'www.feige.com', 'mp.feige.com']
const isAllowedUrl = (url: string): boolean => {
  if (!url) return false
  // 允许内部路径（以 / 开头且非 //）
  if (url.startsWith('/') && !url.startsWith('//')) return true
  // 允许 tel: 协议（电话拨打）
  if (url.startsWith('tel:')) return true
  // 外部 URL 必须为 https 且域名在白名单中
  try {
    const parsed = new URL(url)
    return parsed.protocol === 'https:' && ALLOWED_HOSTS.some(h => parsed.hostname === h || parsed.hostname.endsWith('.' + h))
  } catch {
    return false
  }
}

// eslint-disable-next-line @typescript-eslint/no-explicit-any
const handleAction = (props: Record<string, any>) => {
  if (!props.actionType || props.actionType === 'none') return
  const url = props.actionUrl
  if (!url) return

  if (props.actionType === 'call') {
    Taro.makePhoneCall({ phoneNumber: url.replace(/^tel:/, '') })
    return
  }

  // 非 call 类型均需白名单校验
  if (!isAllowedUrl(url)) {
    Taro.showToast({ title: t('不允许跳转到该地址'), icon: 'none' })
    return
  }

  if (props.actionType === 'navigate') {
    Taro.navigateTo({ url })
  } else if (props.actionType === 'redirectTo') {
    Taro.redirectTo({ url })
  } else if (props.actionType === 'switchTab') {
    Taro.switchTab({ url })
  } else if (props.actionType === 'webview') {
    Taro.navigateTo({ url: '/package_misc/pages/webview/index?url=' + encodeURIComponent(url) })
  }
}

const navigateTo = (url: string) => {
  if (url && isAllowedUrl(url)) {
    Taro.navigateTo({ url })
  }
}
const goContentDetail = (id: string) => Taro.navigateTo({ url: `/pages/content-detail/index?id=${id}` })

// 页面卸载时清除所有定时器
onUnmounted(() => {
  countdownTimers.forEach(timer => clearInterval(timer))
})
</script>

<style lang="scss">
.dynamic-page { min-height: 100vh; background: #f5f5f5; }
.dynamic-loading { display: flex; align-items: center; justify-content: center; height: 60vh; color: #999; }
.dynamic-empty { display: flex; flex-direction: column; align-items: center; justify-content: center; height: 60vh; }
.dynamic-block { position: relative; }
.notice-scroll {
  display: inline-block;
  white-space: nowrap;
  animation: scroll-left linear infinite;
}
@keyframes scroll-left {
  from { transform: translateX(100%); }
  to { transform: translateX(-100%); }
}
</style>
