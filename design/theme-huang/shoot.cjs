const { chromium } = require('C:/Users/Admin/Desktop/feige-campus/apps/admin/node_modules/@playwright/test');
const path = require('path');
const fs = require('fs');

const DIR = 'C:/Users/Admin/Desktop/feige-campus/design/theme-huang';
const OUT = path.join(DIR, 'shots');
fs.mkdirSync(OUT, { recursive: true });
const SCREENS = [
  '01-home', '02-list', '03-detail', '04-profile', '05-tabbar', '06-forum', '07-errand',
  '08-messages', '09-notifications', '10-publish', '11-publish-item', '12-publish-errand',
  '13-activity', '14-lostfound', '15-orders', '16-settings',
  '17-chat', '18-search', '19-auth', '20-checkout', '21-post', '22-wallet',
];
const ONLY = process.argv.slice(2);

(async () => {
  const b = await chromium.launch({ headless: true });
  for (const name of SCREENS) {
    if (ONLY.length && !ONLY.includes(name)) continue;
    const p = await b.newPage({ viewport: { width: 390, height: 844 }, deviceScaleFactor: 2 });
    await p.goto('file:///' + path.join(DIR, name + '.html').replace(/\\/g, '/'), { waitUntil: 'load' });
    await p.waitForTimeout(300);
    // 布局体检：内容最后一块必须落在底栏/行动条之上，否则真机就是被压住
    const fit = await p.evaluate(() => {
      const bars = ['.tabbar', '.actionbar', '.composer'];
      const bar = bars.map((s) => document.querySelector(s)).find(Boolean);
      const barTop = bar ? Math.round(bar.getBoundingClientRect().top) : null;
      const cards = [...document.querySelectorAll('.card, .bal, .logout, .more, .foot')];
      const last = cards.length ? cards[cards.length - 1] : null;
      const lastBottom = last ? Math.round(last.getBoundingClientRect().bottom) : null;
      const overflowY = Math.max(
        0,
        Math.round(document.documentElement.scrollHeight - window.innerHeight),
      );
      return { barTop, lastBottom, overflowY };
    });
    const file = path.join(OUT, name + '.png');
    await p.screenshot({ path: file });
    const bad = fit.barTop !== null && fit.lastBottom !== null && fit.lastBottom > fit.barTop;
    console.log(
      `${bad ? 'CHECK' : 'OK   '} ${name} bar=${fit.barTop} last=${fit.lastBottom} overflow=${fit.overflowY} bytes=${fs.statSync(file).size}`,
    );
    await p.close();
  }
  await b.close();
})();
