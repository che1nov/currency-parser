import assert from 'node:assert/strict';
import {writeFile} from 'node:fs/promises';
import {fileURLToPath} from 'node:url';
import {chromium} from '../.local-tools/node_modules/playwright/index.mjs';
const browser = await chromium.launch({headless:true,
  ...(process.env.BROWSER_EXECUTABLE ? {executablePath:process.env.BROWSER_EXECUTABLE} : {})});
const page = await browser.newPage({viewport:{width:1280,height:1000},locale:'ru-RU'});
const cdp = await page.context().newCDPSession(page);
await cdp.send('Network.enable');
const network=[], errors=[];
page.on('pageerror',error => errors.push(error.message));
cdp.on('Network.responseReceived',event => {
  if (event.response.url.includes('/api/') || event.response.url.includes('/answer')) {
    network.push({url:event.response.url,status:event.response.status});
  }
});
try {
  await page.goto(process.env.HEX_BASE_URL,{waitUntil:'networkidle'});
  assert.match(await page.locator('#source-note').innerText(),/учебные/);
  const rest = await page.evaluate(async () => {
    const response = await fetch('/api/collect',{method:'POST',headers:{'Content-Type':'application/json'},
      body:JSON.stringify({date:'2024-03-05'})});
    return {status:response.status,body:await response.json()};
  });
  assert.equal(rest.status,200); assert.equal(rest.body.rates.length,5);
  assert.match(rest.body.sourceUrl,/^file:/);
  await page.click('#start');
  await page.waitForFunction(() => window.lastMeasurement?.state === 'SUCCEEDED');
  const measurement = await page.evaluate(() => window.lastMeasurement);
  assert.equal(measurement.result.rates.find(r=>r.currency==='USD').rate,102);
  const saved = await page.evaluate(async () => (await fetch('/answer?date=2024-03-05&currency=USD')).json());
  assert.equal(saved[0].change,2);
  assert.deepEqual(errors,[]);
  await page.screenshot({path:fileURLToPath(new URL('../report/images/hexagonal-file-demo.png',import.meta.url)),fullPage:true});
  await writeFile(new URL('../results/hexagonal/browser.json',import.meta.url),
    JSON.stringify({browser:browser.version(),fixtureLabelVisible:true,rest,saved,network,errors},null,2)+'\n');
} finally { await browser.close(); }
