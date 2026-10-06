# 通知扩展技术设计——投票/串文事件通知（下一轮开工蓝图）

## 现状
通知系统（social 模块 NotificationAction 枚举 + NotificationApplicationService.issue
+ bootstrap SocialNotificationEventHandler 消费 notification.issued 事件）
只覆盖：COMMENT/REPLY/LIKE/COLLECT/REPOST/FOLLOW/REPORT/MENTION/DIRECT_MESSAGE/SYSTEM。

## 缺口
有人给你投票/续串时无通知——社交体验断裂。

## 设计（三步）

### Step 1: social 枚举扩展
`Notification.NotificationAction` 加 `VOTE, THREAD_CONTINUE`。
`SocialNotificationEventHandler.KNOWN_ACTIONS` 白名单同步加 "VOTE","THREAD_CONTINUE"。

### Step 2: content 发事件（跨模块桥接）
content 模块不能 import social → 用 DomainEventPublisher 发 content 域事件：
- `content.poll.voted`：负载 { pollCreatorId, voterId, pollId }（votePoll 成功后发）
- `content.thread.continued`：负载 { rootCreatorId, continuerId, rootContentId, appendageId }（publishInTx threadRootId!=null 后发）

bootstrap 新增 `ContentEngagementNotificationEventHandler`：
- 消费 `content.poll.voted` → social NotificationApplicationService.issue(VOTE)
- 消费 `content.thread.continued` → issue(THREAD_CONTINUE)

### Step 3: FE 通知页标签映射
notifications/index.vue 的 categoryLabels 加 VOTE→"投票"、THREAD_CONTINUE→"续写串"。

## 文件清单
| 文件 | 变更 |
|-----|------|
| feige-social/.../Notification.java | enum +VOTE,THREAD_CONTINUE |
| feige-content/.../ContentApplicationService.java | votePoll 发事件、publishInTx threadRoot 发事件 |
| feige-content/.../port/DomainEventPublisher.java | 可能需新事件类型 |
| feige-bootstrap/.../event/ContentEngagementNotificationEventHandler.java | 新文件 |
| packages/api-contract/openapi.yaml | Notification.kind 枚举扩展（如有） |
| mini-program notifications page | 标签映射 |

## 约束
- content 不可 import social（跨模块边界）
- 事件通过 outbox 保证至少一次投递
- 通知去重由 social Notification.scopeOf 幂等键承担
