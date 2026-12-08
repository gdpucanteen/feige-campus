const { chromium } = require('C:/Users/Admin/Desktop/feige-campus/apps/admin/node_modules/@playwright/test');
(async () => {
  const b = await chromium.launch({ headless: true });
  const p = await b.newPage({ viewport: { width: 1680, height: 900 }, deviceScaleFactor: 1.5 });
  await p.goto('file:///C:/Users/Admin/Desktop/feige-campus/design/theme-v1/board.html', { waitUntil: 'load' });
  await p.waitForTimeout(500);
  const h = await p.evaluate(() => document.body.scrollHeight);
  await p.setViewportSize({ width: 1680, height: h });
  await p.screenshot({ path: 'C:/Users/Admin/Desktop/feige-campus/design/theme-v1/shots/00-board.png' });
  console.log('BOARD ' + h);
  await b.close();
})();
