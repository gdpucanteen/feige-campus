const { chromium } = require('C:/Users/Admin/Desktop/feige-campus/apps/admin/node_modules/@playwright/test');
(async () => {
  const b = await chromium.launch({ headless: true });
  const p = await b.newPage({ viewport: { width: 390, height: 844 }, deviceScaleFactor: 1 });
  await p.goto('file:///C:/Users/Admin/Desktop/feige-campus/design/theme-v1/04-profile.html');
  await p.waitForTimeout(200);
  console.log(JSON.stringify(await p.evaluate(() => {
    const s = document.querySelector('.screen'); const t = document.querySelector('.tabbar');
    return { screen: s.getBoundingClientRect(), tab: t.getBoundingClientRect(), bodyH: document.body.scrollHeight, htmlH: document.documentElement.scrollHeight, bg: getComputedStyle(document.body).backgroundColor };
  })));
  await b.close();
})();
