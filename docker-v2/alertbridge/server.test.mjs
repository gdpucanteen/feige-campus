import test from 'node:test';
import assert from 'node:assert/strict';

import {
  buildDingTalkPayload,
  createServer,
  parseConfig,
  routePath,
  signDingTalkUrl,
} from './app.mjs';

test('rejects an enabled bridge without a webhook URL', () => {
  assert.throws(
    () => parseConfig({ ALERT_DINGTALK_ENABLED: 'true' }),
    /ALERT_DINGTALK_WEBHOOK_URL/,
  );
});

test('accepts disabled development configuration but marks it unavailable', () => {
  const config = parseConfig({ ALERT_DINGTALK_ENABLED: 'false' });
  assert.equal(config.enabled, false);
  assert.equal(config.ready, false);
});

test('only exposes the two configured Alertmanager paths', () => {
  assert.equal(routePath('/dingtalk/default'), 'default');
  assert.equal(routePath('/dingtalk/critical'), 'critical');
  assert.throws(() => routePath('/dingtalk/unknown'), /route/);
});

test('formats Alertmanager alerts into a DingTalk markdown message', () => {
  const payload = buildDingTalkPayload('critical', {
    status: 'firing',
    alerts: [{
      labels: { alertname: 'V2LedgerImbalance', severity: 'critical' },
      annotations: {
        summary: '账本不平',
        description: '发现借贷不平记录',
        runbook_url: 'https://runbook.invalid/v2-alert-runbook',
      },
    }],
  });

  assert.equal(payload.msgtype, 'markdown');
  assert.match(payload.markdown.title, /V2 告警/);
  assert.match(payload.markdown.text, /V2LedgerImbalance/);
  assert.match(payload.markdown.text, /账本不平/);
  assert.match(payload.markdown.text, /runbook.invalid/);
  assert.match(payload.markdown.text, /critical/);
});

test('signs DingTalk requests with the documented HMAC-SHA256 scheme', () => {
  const signed = signDingTalkUrl(
    'https://oapi.dingtalk.com/robot/send?access_token=token',
    'secret',
    1700000000000,
  );
  assert.match(signed, /timestamp=1700000000000/);
  assert.match(signed, /sign=/);
  assert.notEqual(signed, 'https://oapi.dingtalk.com/robot/send?access_token=token');
});

async function withServer(config, deliver, verify) {
  const server = createServer(config, deliver);
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  try {
    await verify(`http://127.0.0.1:${server.address().port}`);
  } finally {
    await new Promise((resolve) => server.close(resolve));
  }
}

test('unconfigured bridge cannot accept notifications or report ready', async () => {
  await withServer(parseConfig({ ALERT_DINGTALK_ENABLED: 'false' }), async () => {}, async (base) => {
    assert.equal((await fetch(`${base}/ready`)).status, 503);
    assert.equal((await fetch(`${base}/dingtalk/critical`, { method: 'POST' })).status, 503);
  });
});

test('delivery failure returns 502 and marks readiness failed until a successful retry', async () => {
  const config = parseConfig({
    ALERT_DINGTALK_ENABLED: 'true',
    ALERT_DINGTALK_WEBHOOK_URL: 'https://oapi.dingtalk.com/robot/send?access_token=test',
  });
  let fail = true;
  await withServer(config, async () => {
    if (fail) throw new Error('upstream unavailable');
  }, async (base) => {
    const options = { method: 'POST', headers: { 'content-type': 'application/json' }, body: '{"alerts":[]}' };
    assert.equal((await fetch(`${base}/ready`)).status, 200);
    assert.equal((await fetch(`${base}/dingtalk/critical`, options)).status, 502);
    assert.equal((await fetch(`${base}/ready`)).status, 503);
    fail = false;
    assert.equal((await fetch(`${base}/dingtalk/critical`, options)).status, 200);
    assert.equal((await fetch(`${base}/ready`)).status, 200);
  });
});

test('rejects malformed payloads and caps concurrent deliveries', async () => {
  const config = parseConfig({
    ALERT_DINGTALK_ENABLED: 'true',
    ALERT_DINGTALK_WEBHOOK_URL: 'https://oapi.dingtalk.com/robot/send?access_token=test',
  });
  let release;
  let started = 0;
  const gate = new Promise((resolve) => { release = resolve; });
  await withServer(config, () => { started += 1; return gate; }, async (base) => {
    const endpoint = `${base}/dingtalk/default`;
    const options = { method: 'POST', body: '{"alerts":[]}' };
    assert.equal((await fetch(endpoint, { method: 'POST', body: 'not-json' })).status, 400);
    const pending = Array.from({ length: 8 }, () => fetch(endpoint, options));
    for (let attempts = 0; started < 8 && attempts < 100; attempts += 1) {
      await new Promise((resolve) => setTimeout(resolve, 1));
    }
    assert.equal(typeof release, 'function');
    assert.equal((await fetch(endpoint, options)).status, 429);
    release();
    assert.deepEqual(await Promise.all((await Promise.all(pending)).map((response) => response.status)), Array(8).fill(200));
  });
});
