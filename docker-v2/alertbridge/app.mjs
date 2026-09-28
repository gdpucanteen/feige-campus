import crypto from 'node:crypto';
import http from 'node:http';

const MAX_BODY_BYTES = 512 * 1024;
const MAX_ALERTS = 20;
const REQUEST_TIMEOUT_MS = 2_000;
const MAX_ATTEMPTS = 3;
const MAX_IN_FLIGHT = 8;

function parseBoolean(value, fallback = false) {
  if (value === undefined || value === null || value === '') return fallback;
  return ['1', 'true', 'yes', 'on'].includes(String(value).trim().toLowerCase());
}

function parseConfig(env = process.env) {
  const enabled = parseBoolean(env.ALERT_DINGTALK_ENABLED, false);
  const rawUrl = String(env.ALERT_DINGTALK_WEBHOOK_URL ?? '').trim();
  if (enabled && !rawUrl) {
    throw new Error('ALERT_DINGTALK_WEBHOOK_URL is required when ALERT_DINGTALK_ENABLED=true');
  }

  let webhookUrl = null;
  if (rawUrl) {
    try {
      webhookUrl = new URL(rawUrl);
    } catch {
      throw new Error('ALERT_DINGTALK_WEBHOOK_URL must be a valid URL');
    }
    if (webhookUrl.protocol !== 'https:') {
      throw new Error('ALERT_DINGTALK_WEBHOOK_URL must use https');
    }
  }

  const secret = String(env.ALERT_DINGTALK_SECRET ?? '').trim();
  return {
    enabled,
    ready: enabled && webhookUrl !== null,
    webhookUrl,
    secret,
    port: Number.parseInt(env.ALERTBRIDGE_PORT ?? '8060', 10),
  };
}

function routePath(pathname) {
  if (pathname === '/dingtalk/default') return 'default';
  if (pathname === '/dingtalk/critical') return 'critical';
  throw new Error('unsupported alertbridge route');
}

function text(value, fallback = '') {
  return String(value ?? fallback).replace(/[\r\n]+/g, ' ').trim();
}

function buildDingTalkPayload(route, alertmanagerPayload) {
  const alerts = Array.isArray(alertmanagerPayload?.alerts)
    ? alertmanagerPayload.alerts.slice(0, MAX_ALERTS)
    : [];
  const status = text(alertmanagerPayload?.status, 'unknown').toUpperCase();
  const lines = [
    `### V2 告警（${route} / ${status}）`,
    '',
  ];

  if (!alerts.length) lines.push('无告警明细，请检查 Alertmanager payload。');
  for (const alert of alerts) {
    const labels = alert?.labels ?? {};
    const annotations = alert?.annotations ?? {};
    const alertName = text(labels.alertname, 'unnamed');
    const severity = text(labels.severity, route);
    const summary = text(annotations.summary, '无摘要');
    const description = text(annotations.description, '');
    const runbook = text(annotations.runbook_url, '');
    lines.push(`- **${alertName}** [${severity}] ${summary}`);
    if (description) lines.push(`  ${description}`);
    if (runbook) lines.push(`  [Runbook](${runbook})`);
  }
  if (alerts.length < (Array.isArray(alertmanagerPayload?.alerts) ? alertmanagerPayload.alerts.length : 0)) {
    lines.push(`- 其余告警已截断（最多 ${MAX_ALERTS} 条）。`);
  }

  return {
    msgtype: 'markdown',
    markdown: {
      title: `V2 告警 [${route}]`,
      text: lines.join('\n'),
    },
  };
}

function signDingTalkUrl(baseUrl, secret, timestamp = Date.now()) {
  const url = new URL(baseUrl);
  if (!secret) return url.toString();
  const stringToSign = `${timestamp}\n${secret}`;
  const sign = crypto.createHmac('sha256', secret).update(stringToSign).digest('base64');
  url.searchParams.set('timestamp', String(timestamp));
  url.searchParams.set('sign', sign);
  return url.toString();
}

async function readJson(request) {
  const chunks = [];
  let bytes = 0;
  for await (const chunk of request) {
    bytes += chunk.length;
    if (bytes > MAX_BODY_BYTES) throw new Error('payload too large');
    chunks.push(chunk);
  }
  try {
    return JSON.parse(Buffer.concat(chunks).toString('utf8'));
  } catch {
    throw new Error('payload must be valid JSON');
  }
}

async function postWithRetry(config, payload) {
  let lastError;
  for (let attempt = 1; attempt <= MAX_ATTEMPTS; attempt += 1) {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), REQUEST_TIMEOUT_MS);
    try {
      const url = signDingTalkUrl(config.webhookUrl, config.secret);
      const response = await fetch(url, {
        method: 'POST',
        headers: { 'content-type': 'application/json' },
        body: JSON.stringify(payload),
        signal: controller.signal,
      });
      const body = await response.text();
      let parsed;
      try { parsed = JSON.parse(body); } catch { parsed = {}; }
      if (response.ok && (parsed.errcode === undefined || parsed.errcode === 0)) return;
      lastError = new Error(`DingTalk returned HTTP ${response.status}`);
    } catch (error) {
      lastError = error;
    } finally {
      clearTimeout(timer);
    }
    if (attempt < MAX_ATTEMPTS) await new Promise((resolve) => setTimeout(resolve, 250 * attempt));
  }
  throw lastError ?? new Error('DingTalk delivery failed');
}

function sendJson(response, status, body) {
  response.writeHead(status, { 'content-type': 'application/json; charset=utf-8' });
  response.end(JSON.stringify(body));
}

function createServer(config, deliver = (payload) => postWithRetry(config, payload)) {
  let inFlight = 0;
  let healthFailure = false;
  return http.createServer(async (request, response) => {
    if (request.method === 'GET' && (request.url === '/health' || request.url === '/ready')) {
      const ready = config.ready && !healthFailure;
      return sendJson(response, ready ? 200 : 503, { status: ready ? 'ok' : 'not_ready' });
    }
    if (request.method !== 'POST') return sendJson(response, 405, { error: 'method_not_allowed' });
    let route;
    try {
      route = routePath(new URL(request.url, 'http://alertbridge').pathname);
    } catch {
      return sendJson(response, 404, { error: 'route_not_found' });
    }
    if (!config.ready) return sendJson(response, 503, { error: 'alertbridge_not_ready' });
    if (inFlight >= MAX_IN_FLIGHT) return sendJson(response, 429, { error: 'delivery_queue_full' });
    inFlight += 1;
    try {
      const body = await readJson(request);
      await deliver(buildDingTalkPayload(route, body));
      healthFailure = false;
      return sendJson(response, 200, { status: 'delivered' });
    } catch (error) {
      if (error.message === 'payload too large') return sendJson(response, 413, { error: 'payload_too_large' });
      if (error.message === 'payload must be valid JSON') return sendJson(response, 400, { error: 'invalid_json' });
      healthFailure = true;
      return sendJson(response, 502, { error: 'delivery_failed' });
    } finally {
      inFlight -= 1;
    }
  });
}

export { buildDingTalkPayload, createServer, parseConfig, routePath, signDingTalkUrl };
