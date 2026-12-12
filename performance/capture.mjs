import {chromium} from '../.local-tools/node_modules/playwright/index.mjs';
import {readFile, mkdir} from 'node:fs/promises';
import {gunzipSync} from 'node:zlib';
import {pathToFileURL} from 'node:url';
import path from 'node:path';

const browser = await chromium.launch({headless:true,
  ...(process.env.BROWSER_EXECUTABLE ? {executablePath:process.env.BROWSER_EXECUTABLE} : {})});
const dir = 'report/images/final';
await mkdir(dir,{recursive:true});
try {
  for (const [phase, work] of [['before',process.argv[2]],['after',process.argv[3]]]) {
    const page = await browser.newPage({viewport:{width:1540,height:1030},timezoneId:'Europe/Samara'});
    const folder = 'results/final/'+phase;
    const lines = gunzipSync(await readFile(folder+'/load.jtl.gz')).toString().trim().split('\n').slice(1);
    const start = Math.min(...lines.map(s=>Number(s.split(',')[0])));
    const end = Math.max(...lines.map(s=>Number(s.split(',')[0])+Number(s.split(',')[1])));
    await page.goto('http://127.0.0.1:13001/d/currency-final/rates?orgId=1&kiosk&from='+start+'&to='+end);
    await page.getByText('Успешные сборы в секунду',{exact:true}).first().waitFor({timeout:20000});
    await page.waitForTimeout(3000);
    console.log(phase,(await page.locator('body').innerText()).slice(0,500));
    await page.screenshot({path:dir+'/grafana-'+phase+'.png',fullPage:true});
    const trace = JSON.parse(await readFile(folder+'/trace.json','utf8')).data[0];
    await page.goto('http://127.0.0.1:16687/trace/'+trace.traceID);
    await page.getByText('rates.collect',{exact:true}).first().waitFor({timeout:15000});
    await page.waitForTimeout(800);
    await page.screenshot({path:dir+'/jaeger-'+phase+'.png',fullPage:true});
    await page.setViewportSize({width:1920,height:1150});
    await page.goto(pathToFileURL(path.resolve(work,'dashboard/index.html')).href);
    const table = page.locator('#statisticsTable');
    await table.getByText('GET answer',{exact:true}).first().waitFor();
    await table.screenshot({path:dir+'/jmeter-'+phase+'.png'});
    await page.close();
  }
} finally { await browser.close(); }
