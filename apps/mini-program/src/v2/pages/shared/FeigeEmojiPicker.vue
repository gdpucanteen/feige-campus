<template>
  <view class="feige-emoji">
    <view class="feige-emoji__cats">
      <text
        v-for="cat in CATEGORIES"
        :key="cat.key"
        class="feige-emoji__cat"
        :class="{ 'feige-emoji__cat--on': activeCat === cat.key }"
        @tap="activeCat = cat.key"
      >{{ cat.icon }}</text>
    </view>
    <scroll-view class="feige-emoji__grid" scroll-y :scroll-top="0">
      <view v-if="activeCat === 'recent' && recent.length === 0" class="feige-emoji__empty">
        <text>{{ t('mini.emojiPicker.emptyRecent') }}</text>
      </view>
      <view v-else class="feige-emoji__cells">
        <text
          v-for="face in visibleFaces"
          :key="face"
          class="feige-emoji__cell"
          @tap="pick(face)"
        >{{ face }}</text>
      </view>
    </scroll-view>
    <view
      class="feige-emoji__backspace"
      @tap="emit('backspace')"
      @touchstart="startBackspaceRepeat"
      @touchend="stopBackspaceRepeat"
      @touchcancel="stopBackspaceRepeat"
    >
      <view class="feige-i feige-emoji__backspace-icon" :class="'feige-i-' + backspaceIcon" />
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * Threads/IG 式分类 emoji 面板：顶部分类 tab（图标），网格滚动，右下删除键。
 * 只管呈现与插入信号（insert/backspace），草稿由宿主页持有。
 * - 「最近使用」档：emoji-recent 本地持久化（去重置顶），IG 面板同位
 * - 面板入场：自底部上滑（统一 bottom-sheet 口径，300ms）
 * - 选中弹跳：按压 emoji 时 scale 1→1.3→1 弹性回弹（150ms 弹簧曲线）
 * - 删除键：点按删一个，长按 400ms 后连删（110ms/个），系统键盘同手感
 */
import { computed, onUnmounted, ref } from 'vue'
import { loadRecentEmojis, pushRecentEmoji } from '../../shared/emoji-recent'
import { useMiniI18n } from '../../i18n'

const { t } = useMiniI18n()

const CATEGORIES = [
  { key: 'recent', icon: '🕘' },
  { key: 'smileys', icon: '😀' },
  { key: 'people', icon: '👋' },
  { key: 'hearts', icon: '❤️' },
  { key: 'animals', icon: '🐱' },
  { key: 'food', icon: '🍔' },
  { key: 'activity', icon: '⚽' },
  { key: 'objects', icon: '💡' },
  { key: 'symbols', icon: '✨' },
] as const

type CatKey = (typeof CATEGORIES)[number]['key']

const EMOJI_SET: Record<Exclude<CatKey, 'recent'>, string[]> = {
  smileys: ['😀','😃','😄','😁','😆','😅','🤣','😂','🙂','🙃','😉','😊','😇','🥰','😍','🤩','😘','😗','😚','😙','🥲','😋','😛','😜','🤪','😝','🤑','🤗','🤭','🤫','🤔','🤐','🤨','😐','😑','😶','😏','😒','🙄','😬','😮‍💨','🤥','😌','😔','😪','🤤','😴','😷','🤒','🤕','🤢','🤮','🥵','🥶','🥴','😵','🤯','🤠','🥳','🥸','😎','🤓','🧐','😕','😟','🙁','😮','😯','😲','😳','🥺','😦','😧','😨','😰','😥','😢','😭','😱','😖','😣','😞','😓','😩','😫','🥱','😤','😡','😠','🤬','😈','👿','💀','💩','🤡','👻','👽','🤖'],
  people: ['👋','🤚','✋','🖖','👌','🤌','🤏','✌️','🤞','🤟','🤘','🤙','👈','👉','👆','👇','☝️','👍','👎','✊','👊','🤛','🤜','👏','🙌','👐','🤲','🤝','🙏','💪','🦾','✍️','💅','🤳','👶','🧑','👨','👩','🧓','👴','👵','🙆','🙅','🙋','🧏','🤦','🤷','💆','💇','🧖','💃','🕺','👯','🧑‍🤝‍🧑','👨‍👩‍👧','👫','👬','👭','🤰','🫄','🤱','🙅‍♂️','🙅‍♀️','🙆‍♂️','🙆‍♀️','🙋‍♂️','🙋‍♀️','🤷‍♂️','🤷‍♀️','🤦‍♂️','🤦‍♀️'],
  hearts: ['❤️','🧡','💛','💚','💙','💜','🖤','🤍','🤎','💔','❣️','💕','💞','💓','💗','💖','💘','💝','💟','♥️','💌','🫶','💋','👩‍❤️‍👨','👩‍❤️‍👩','👨‍❤️‍👨','😍','🥰','😘','😗','😙','😚','🤩','🥲','😎','🤗','🫂'],
  animals: ['🐶','🐱','🐭','🐹','🐰','🦊','🐻','🐼','🐨','🐯','🦁','🐮','🐷','🐸','🐵','🙈','🙉','🙊','🐔','🐧','🐦','🐤','🦆','🦅','🦉','🦇','🐺','🐗','🐴','🦄','🐝','🐛','🦋','🐌','🐞','🐜','🕷️','🦂','🐢','🐍','🦎','🐙','🦑','🦐','🦞','🦀','🐡','🐠','🐟','🐬','🐳','🐋','🦈','🐊','🐅','🐆','🦓','🦍','🐘','🦛','🐪','🐫','🦒','🦘','🐄','🐎','🐖','🐏','🐑','🦙','🐐','🦌','🐕','🐩','🦮','🐈','🐈‍⬛','🐓','🦃','🦚','🦜','🦢','🦩','🕊️','🐇','🦝','🦨','🦡','🦦','🦥','🐁','🐀','🐿️'],
  food: ['🍏','🍎','🍐','🍊','🍋','🍌','🍉','🍇','🍓','🫐','🍈','🍒','🍑','🥭','🍍','🥥','🥝','🍅','🍆','🥑','🥦','🥬','🥒','🌶️','🫑','🌽','🥕','🧄','🧅','🥔','🍠','🥐','🥯','🍞','🥖','🥨','🧀','🥚','🍳','🧈','🥞','🧇','🥓','🥩','🍗','🍖','🌭','🍔','🍟','🍕','🥪','🥙','🧆','🌮','🌯','🥗','🥘','🫕','🥫','🍝','🍜','🍲','🍛','🍣','🍱','🥟','🍤','🍙','🍚','🍘','🥠','🥮','🍢','🍡','🍧','🍨','🍦','🥧','🧁','🍰','🎂','🍮','🍭','🍬','🍫','🍿','🧂','🍩','🍪','🌰','🥜','🍯','🥛','🍼','☕','🍵','🧃','🥤','🧋','🍶','🍺','🍻','🥂','🍷','🥃','🍸','🍹','🧉'],
  activity: ['⚽','🏀','🏈','⚾','🥎','🎾','🏐','🏉','🥏','🎱','🪀','🏓','🏸','🏒','🥍','🏏','🪃','🥅','⛳','🪁','🏹','🎣','🤿','🥊','🥋','🎽','🛹','🛼','🛷','⛸️','🥌','🎿','⛷️','🏂','🪂','🏋️','🤼','🤸','⛹️','🤺','🤾','🏌️','🏇','🧘','🏄','🏊','🤽','🚣','🧗','🚵','🚴','🏆','🥇','🥈','🥉','🏅','🎖️','🏵️','🎗️','🎫','🎟️','🎪','🤹','🎭','🩰','🎨','🎬','🎤','🎧','🎼','🎹','🥁','🎷','🎺','🎸','🪕','🎻','🎲','♟️','🎯','🎳','🎮','🎰','🧩'],
  objects: ['⌚','📱','💻','⌨️','🖥️','🖨️','🖱️','💽','💾','💿','📀','📷','📸','📹','🎥','📞','☎️','📟','📠','📺','📻','🎙️','⏰','⌛','⏳','🔋','🔌','💡','🔦','🕯️','🧯','🛢️','💸','💵','💴','💷','🪙','💰','💳','💎','⚖️','🪜','🧰','🔧','🔨','⚒️','🛠️','⛏️','🪛','🔩','⚙️','🗜️','🧲','🔫','💣','🧨','🪓','🔪','🗡️','⚔️','🛡️','🚬','⚰️','🪦','⚱️','🏺','🔮','📿','🧿','💈','⚗️','🔭','🔬','🕳️','🩹','🩺','💊','💉','🩸','🧬','🦠','🧫','🧪','🌡️','🧹','🪠','🧺','🧻','🚽','🚰','🚿','🛁','🛀','🧼','🪥','🪒','🧽','🪣','🧴','🛎️','🔑','🗝️','🚪','🪑','🛋️','🛏️','🧸','🪆','🖼️','🪞','🪟','🛍️','🛒','🎁','🎈','🎏','🎀','🪄','🪅','🎊','🎉','🎎','🏮','🎐','🧧','✉️','📩','📨','📧','💌','📥','📤','📦','🏷️','🪧','📪','📫','📬','📭','📮','📯','📜','📃','📄','📑','🧾','📊','📈','📉','🗒️','🗓️','📆','📅','🗑️','📇','🗃️','🗳️','🗄️','📋','📁','📂','🗂️','🗞️','📰','📓','📔','📒','📕','📗','📘','📙','📚','📖','🔖','🧷','🔗','📎','🖇️','📐','📏','🧮','📌','📍','✂️','🖊️','🖋️','✒️','🖌️','🖍️','📝','✏️','🔍','🔎','🔏','🔐','🔒','🔓','💶'],
  symbols: ['✨','⚡','🔥','💧','🌊','🌈','☀️','🌤️','⛅','🌧️','⛈️','🌩️','🌨️','❄️','☃️','⛄','🌬️','💨','🌪️','🌫️','🌊','🌙','🌜','🌚','🌝','🌞','🪐','⭐','🌟','💫','✨','☄️','💥','💫','♻️','✅','❌','❎','➕','➖','➗','✖️','♾️','‼️','⁉️','❓','❔','❕','❗','〰️','💱','💲','⚕️','♻️','⚜️','🔱','📛','🔰','⚠️','🚸','⛔','🚫','🚳','🚭','🚯','🚱','🚷','📵','🔞','☢️','☣️','⬆️','↗️','➡️','↘️','⬇️','↙️','⬅️','↖️','↕️','↔️','↩️','↪️','⤴️','⤵️','🔃','🔄','🔙','🔛','🔚','🔜','🔝','🈁','🗄️','🔴','🟠','🟡','🟢','🔵','🟣','⚫','⚪','🟤','🔺','🔻','🔸','🔹','🔶','🔷','🔳','🔲','▪️','▫️','◾','◽','◼️','◻️','🟥','🟧','🟨','🟩','🟦','🟪','⬛','⬜','🟫','🔈','🔇','🔉','🔊','🔔','🔕','🎵','🎶','➰','➿','〽️','✳️','✴️','❇️','©️','®️','™️','#️⃣','*️⃣','0️⃣','1️⃣','2️⃣','3️⃣','4️⃣','5️⃣','6️⃣','7️⃣','8️⃣','9️⃣','🔟'],
}

const emit = defineEmits<{ insert: [face: string]; backspace: [] }>()
const activeCat = ref<CatKey>('smileys')
const recent = ref<string[]>(loadRecentEmojis())
const backspaceIcon = 'chevron-gray'

const visibleFaces = computed(() => (activeCat.value === 'recent' ? recent.value : EMOJI_SET[activeCat.value]))

function pick(face: string): void {
  emit('insert', face)
  recent.value = pushRecentEmoji(face)
}

// ---------- 删除键长按连删（touchstart/touchend 口径，weapp/H5 同一事件名） ----------
const HOLD_DELAY_MS = 400
const REPEAT_INTERVAL_MS = 110
let holdTimer: ReturnType<typeof setTimeout> | null = null
let repeatTimer: ReturnType<typeof setInterval> | null = null

function stopBackspaceRepeat(): void {
  if (holdTimer !== null) { clearTimeout(holdTimer); holdTimer = null }
  if (repeatTimer !== null) { clearInterval(repeatTimer); repeatTimer = null }
}

function startBackspaceRepeat(): void {
  stopBackspaceRepeat()
  holdTimer = setTimeout(() => {
    holdTimer = null
    repeatTimer = setInterval(() => emit('backspace'), REPEAT_INTERVAL_MS)
  }, HOLD_DELAY_MS)
}

onUnmounted(stopBackspaceRepeat)
</script>

<style lang="scss">
.feige-emoji {
  display: flex;
  flex-direction: column;
  background: var(--feige-bg);
  border-top: var(--feige-divider-width) solid var(--feige-divider-color);
  position: relative;
  /* 不做 translateY(100%) 入场：面板挂在 position:fixed 的创作栏里，入场动画一旦被
     冻结在 currentTime=0（发布页 panel 同族问题，audit-findings §7.补.33 实测），整块面板
     停在视口下方，用户看到的是"点表情没反应、东西弹不出来"。常显即常可点。 */
}
.feige-emoji__cats {
  display: flex;
  gap: 4rpx;
  padding: 10rpx 20rpx 0;
}
/* IG 分类 tab 口径：选中=全不透明 + 短下划线（替代灰底块），未选中半透明 */
.feige-emoji__cat {
  flex: 1;
  text-align: center;
  font-size: calc(38rpx * var(--feige-font-scale, 1));
  /* 分类 tab 原 8/12rpx 留白时整行约 66rpx(33px)，抬到 14/16 后约 76rpx(38px) 并保持文字基线稳定 */
  padding: 14rpx 0 16rpx;
  opacity: 0.45;
  position: relative;
  transition: opacity 120ms ease, transform 120ms ease;
  &:active { transform: scale(1.1); }
}
.feige-emoji__cat--on {
  opacity: 1;
  &::after {
    content: '';
    position: absolute;
    left: 50%;
    bottom: 0;
    transform: translateX(-50%);
    width: 40rpx;
    height: 5rpx;
    border-radius: 3rpx;
    background: var(--feige-text);
  }
}
/* 面板高度固定且不超过屏幕 60% */
.feige-emoji__grid {
  height: 460rpx;
  max-height: 60vh;
}
.feige-emoji__empty {
  height: 100%;
  display: flex;
  align-items: center;
  justify-content: center;
  text { color: var(--feige-text-tertiary); font-size: calc(24rpx * var(--feige-font-scale, 1)); }
}
.feige-emoji__cells {
  display: flex;
  flex-wrap: wrap;
  /* 底部留白只给"删除键"让位（88rpx 键 + 20rpx 边距 + 余量），不再叠 safe-area：
     面板挂在创作栏里，Home Indicator 的安全区已由创作栏自身的 padding-bottom 承担，
     这里再加一次会把最后一行表情整体顶高 ~34px。 */
  padding: 12rpx 16rpx 120rpx;
}
.feige-emoji__cell {
  width: 12.5%; /* 每行 8 个 */
  text-align: center;
  font-size: calc(48rpx * var(--feige-font-scale, 1));
  /* 8rpx 上下留白时单格约 78rpx(39px)，低于 44px 触控基线；加到 14rpx 后约 90rpx(45px) */
  padding: 14rpx 0;
  line-height: 1.3;
  /* 选中弹跳：scale 1→1.3→1，150ms 弹簧曲线（按压放大、松手回弹） */
  transition: transform 150ms cubic-bezier(0.34, 1.56, 0.64, 1);
  &:active { transform: scale(1.3); }
}
.feige-emoji__backspace {
  position: absolute;
  right: 20rpx;
  /* 同上：安全区由创作栏负责，面板内不再计一次（否则删除键浮到表情网格中部） */
  bottom: 20rpx;
  /* 72rpx=36px，浮在面板右下角的手指目标，抬到 88rpx(44px) 才算合格热区 */
  width: 88rpx;
  height: 88rpx;
  border-radius: 50%;
  background: var(--feige-surface-muted);
  display: flex;
  align-items: center;
  justify-content: center;
  transition: transform 120ms ease;
  &:active { transform: scale(0.92); }
}
.feige-emoji__backspace-icon { width: 32rpx; height: 32rpx; transform: rotate(180deg); }
</style>
