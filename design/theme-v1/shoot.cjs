const { chromium } = require('C:/Users/Admin/Desktop/feige-campus/apps/admin/node_modules/@playwright/test');
const path = require('path');
const fs = require('fs');

const DIR = 'C:/Users/Admin/Desktop/feige-campus/design/theme-v1';
const OUT = path.join(DIR, 'shots');
fs.mkdirSync(OUT, { recursive: true });
const SCREENS = ['01-home', '02-list', '03-detail', '04-profile', '05-tabbar'];

(async () => {
  const b = await chromium.launch({ headless: true });
  for (const name of SCREENS) {
    const p = await b.newPage({ viewport: { width: 390, height: 844 }, deviceScaleFactor: 2 });
    await p.goto('file:///' + path.join(DIR, name + '.html').replace(/\\/g, '/'), { waitUntil: 'load' });
    await p.waitForTimeout(300);
    const file = path.join(OUT, name + '.png');
    await p.screenshot({ path: file });
    console.log('SHOT ' + file + ' ' + fs.statSync(file).size);
    await p.close();
  }
  await b.close();
})();
