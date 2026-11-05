# PMX-P1-09 证据：陌生私信发起方自己接受

- 日期：2026-11-03
- 基线：`0ff6a057`（main）

## 改动

- `Conversation.acceptRequest` 增加 `requireReceiver(participantId, "接受")`：发起方接受自己的请求
  抛 `VALIDATION_FAILED`（400），请求态保留；接收方接受与“回复即接受”路径不变，重复接受仍幂等。
- 新增单测：发起方自接受被拒且 `pendingRequest` 仍为 true。

## 读数

`mvn -B -ntp -pl feige-social -am -Dtest=DirectMessagePolicyTest -Dsurefire.failIfNoSpecifiedTests=false -Djacoco.skip=true test`
→ `Tests run: 9, Failures: 0, Errors: 0, Skipped: 0`（BUILD SUCCESS）

## 未验证

- HTTP 层 E2E 未单跑（应用服务即端口，控制器无额外方向逻辑）。

## 回滚

纯代码。
