/**
 * 分享卡片生成 — Canvas 绘制自定义分享图
 *
 * 使用方式:
 * 1. 在页面中放置 <canvas canvas-id="shareCard" style="width:600px;height:900px;position:fixed;left:-9999px" />
 * 2. 调用 generateShareCard() 获取临时图片路径
 * 3. 将路径设置到 useShareAppMessage 的 imageUrl
 */

import Taro from '@tarojs/taro'

interface ShareCardData {
  title: string
  content: string
  authorName: string
  authorAvatar?: string
  coverUrl?: string
  contentId: string
}

const CANVAS_ID = 'shareCard'
const CANVAS_WIDTH = 600
const CANVAS_HEIGHT = 900

/** 截断文本，超出显示省略号 */
const truncateText = (ctx: Taro.CanvasContext, text: string, maxWidth: number, maxLines: number): string[] => {
  const lines: string[] = []
  let currentLine = ''

  for (const char of text) {
    const charWidth = ctx.measureText(currentLine + char).width
    if (charWidth > maxWidth && currentLine) {
      lines.push(currentLine)
      currentLine = char
      if (lines.length >= maxLines - 1) {
        // 最后一行加省略号
        while (ctx.measureText(currentLine + '...').width > maxWidth && currentLine) {
          currentLine = currentLine.slice(0, -1)
        }
        lines.push(currentLine + '...')
        return lines
      }
    } else {
      currentLine += char
    }
  }
  if (currentLine) lines.push(currentLine)
  return lines
}

export const useShareCard = () => {
  /** 生成分享卡片图片 */
  const generateShareCard = async (data: ShareCardData): Promise<string> => {
    return new Promise((resolve, reject) => {
      const ctx = Taro.createCanvasContext(CANVAS_ID)

      // 背景
      ctx.setFillStyle('#ffffff')
      ctx.fillRect(0, 0, CANVAS_WIDTH, CANVAS_HEIGHT)

      // 顶部品牌区域
      ctx.setFillStyle('#4f46e5')
      ctx.fillRect(0, 0, CANVAS_WIDTH, 80)
      ctx.setFillStyle('#ffffff')
      ctx.setFontSize(28)
      ctx.setTextAlign('left')
      ctx.fillText('肥哥校园', 30, 50)

      let y = 120

      // 封面图
      if (data.coverUrl) {
        try {
          ctx.drawImage(data.coverUrl, 30, y, CANVAS_WIDTH - 60, 300)
          y += 330
        } catch {
          // 封面加载失败，跳过
        }
      }

      // 标题
      ctx.setFillStyle('#1a1a1a')
      ctx.setFontSize(32)
      const titleLines = truncateText(ctx, data.title, CANVAS_WIDTH - 60, 2)
      for (const line of titleLines) {
        ctx.fillText(line, 30, y)
        y += 42
      }
      y += 20

      // 内容摘要
      ctx.setFillStyle('#666666')
      ctx.setFontSize(24)
      const contentLines = truncateText(ctx, data.content, CANVAS_WIDTH - 60, 3)
      for (const line of contentLines) {
        ctx.fillText(line, 30, y)
        y += 34
      }
      y += 30

      // 分隔线
      ctx.setStrokeStyle('#f0f0f0')
      ctx.setLineWidth(1)
      ctx.beginPath()
      ctx.moveTo(30, y)
      ctx.lineTo(CANVAS_WIDTH - 30, y)
      ctx.stroke()
      y += 30

      // 作者信息
      if (data.authorAvatar) {
        try {
          ctx.drawImage(data.authorAvatar, 30, y - 20, 40, 40)
        } catch { /* ignore */ }
      }
      ctx.setFillStyle('#999999')
      ctx.setFontSize(22)
      ctx.fillText(data.authorName || '校园用户', 80, y)

      // 底部提示
      ctx.setFillStyle('#4f46e5')
      ctx.setFontSize(20)
      ctx.setTextAlign('right')
      ctx.fillText('点击查看更多', CANVAS_WIDTH - 30, y)
      ctx.setTextAlign('left')

      // 底部品牌水印
      ctx.setFillStyle('#f5f5f5')
      ctx.fillRect(0, CANVAS_HEIGHT - 60, CANVAS_WIDTH, 60)
      ctx.setFillStyle('#cccccc')
      ctx.setFontSize(18)
      ctx.setTextAlign('center')
      ctx.fillText('肥哥校园 · 校园社区系统', CANVAS_WIDTH / 2, CANVAS_HEIGHT - 25)
      ctx.setTextAlign('left')

      ctx.draw(false, () => {
        setTimeout(() => {
          Taro.canvasToTempFilePath({
            canvasId: CANVAS_ID,
            width: CANVAS_WIDTH,
            height: CANVAS_HEIGHT,
            destWidth: CANVAS_WIDTH * 2,
            destHeight: CANVAS_HEIGHT * 2,
            fileType: 'png',
            quality: 0.9,
            success: (res) => resolve(res.tempFilePath),
            fail: (err) => reject(err),
          })
        }, 300)
      })
    })
  }

  /** 获取 Canvas 元素 ID（供模板使用） */
  const canvasId = CANVAS_ID
  const canvasWidth = CANVAS_WIDTH
  const canvasHeight = CANVAS_HEIGHT

  return {
    generateShareCard,
    canvasId,
    canvasWidth,
    canvasHeight,
  }
}
