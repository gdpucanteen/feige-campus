# V2 Alertbridge

This service is the only notification egress for the V2 Alertmanager stack. It
accepts Alertmanager webhooks on the internal Docker network and forwards them
as DingTalk Markdown messages.

## Required production configuration

```dotenv
ALERT_DINGTALK_ENABLED=true
ALERT_DINGTALK_WEBHOOK_URL=https://oapi.dingtalk.com/robot/send?access_token=...
ALERT_DINGTALK_SECRET=...
```

The webhook URL must be HTTPS. The secret is optional, but is required when the
DingTalk robot has signature verification enabled. Credentials are injected as
environment variables and are never written to the repository or application
logs.

The service deliberately reports `/ready` as unhealthy when notification
configuration is absent or the last delivery failed. `alertmanager` depends on
that health check, so a misconfigured notification channel blocks a deployment
instead of silently dropping alerts. The container exposes no host port.
