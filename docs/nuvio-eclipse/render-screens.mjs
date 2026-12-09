import { chromium } from 'playwright';
import { mkdir } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';
const out = new URL('./screens/', import.meta.url);
await mkdir(fileURLToPath(out), { recursive: true });
const browser = await chromium.launch({headless:true});
try {
  const page = await browser.newPage({viewport:{width:1000,height:1200},deviceScaleFactor:2});
  await page.goto(new URL('./preview.html',import.meta.url).href);
  const screens=['Home','Discover','Hidden Gems','Catalogues','Preferences','Search','Quick Actions','Details','Library','Profile','Statistics','Exclusions','Rating','Sources','Player','Watch Next','Continue Watching','Downloads','Extensions','Settings','Player Controls','Blocked Sources','Import'];
  for (const [i, screen] of screens.entries()) {
    await page.evaluate(s=>{window.preview.go(s);},screen);
    await page.locator('#phone').screenshot({path:fileURLToPath(new URL(String(i+1).padStart(2,'0')+'-'+screen.toLowerCase().replaceAll(' ','-')+'.png',out))});
  }
  for (const statTab of ['Taste','Habits']) {
    await page.evaluate(t=>{window.preview.go('Statistics');window.preview.S.statTab=t;window.preview.render();},statTab);
    await page.locator('#phone').screenshot({path:fileURLToPath(new URL('statistics-'+statTab.toLowerCase()+'.png',out))});
  }
  console.log('25 screen references rendered in screens/');
} finally { await browser.close(); }
