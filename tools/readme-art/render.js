// Draws the README's banner and feature cards (dark only, his pick 2026-12-19) from the phone
// screenshots in shots/. Run: node render.js  (needs Playwright), then python3 webp.py.
const {chromium} = require('playwright'); const fs = require('fs'); const path = require('path');
const here = __dirname;
const jobs = [
  ['hero.html', 'hero-dark', 1280, 640, {SHOT1: 'shots/browse.jpg', SHOT2: 'shots/camera.jpg', SHOT3: 'shots/place.jpg'}],
  ['feat.html', 'feat-dark', 1280, 1144, {S1: 'shots/card-place.jpg', S2: 'shots/card-camera.jpg', S3: 'shots/card-roundabout.jpg', S4: 'shots/traffic.jpg', S5: 'shots/offline-pick.jpg', S6: 'shots/welcome.jpg'}],
];
(async () => {
  const b = await chromium.launch();
  for (const [src, out, w, h, shots] of jobs) {
    let html = fs.readFileSync(path.join(here, src), 'utf8').replace('THEME', 'dark');
    for (const [k, v] of Object.entries(shots)) html = html.replace(`src="${k}"`, `src="${v}"`);
    const tmp = path.join(here, `_${out}.html`); fs.writeFileSync(tmp, html);
    const p = await b.newPage({viewport: {width: w, height: h}, deviceScaleFactor: 2});
    await p.goto('file://' + tmp); await p.waitForTimeout(400);
    await p.screenshot({path: path.join(here, `${out}.png`), omitBackground: true}); await p.close();
    fs.unlinkSync(tmp);
  }
  await b.close();
})();
