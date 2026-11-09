import { chromium } from '@playwright/test'
const baseURL='https://101.43.54.190:8443', u='test_admin', p='test'
const auth='Basic '+Buffer.from(u+':'+p).toString('base64')
const strategyId='E2E-BROWSER-A'
const api=async(path,opts={})=>{const r=await fetch(baseURL+path,{...opts,headers:{Authorization:auth,'Content-Type':'application/json'}});const t=await r.text();if(!r.ok)throw new Error(path+' '+r.status+' '+t);return t?JSON.parse(t):null}
try{await api('/api/v1/strategies',{method:'POST',body:JSON.stringify({name:strategyId,strategyType:'custom',status:'DRAFT',version:'v1',configJson:'{}'})})}catch(e){console.log('create',e.message)}
try{await api('/api/v1/agents/agent-simvenue-01/strategies',{method:'POST',body:JSON.stringify({strategyId,version:'v1',orsId:'ors-simvenue-001',processKey:'e2e'})})}catch(e){console.log('bind',e.message)}
try{await api('/api/v1/strategy-deployments',{method:'POST',body:JSON.stringify({strategyId,version:'v1',mode:'SHADOW',orsId:'ors-simvenue-001'})})}catch(e){console.log('deploy',e.message)}
const browser=await chromium.launch({headless:true});const ctx=await browser.newContext({ignoreHTTPSErrors:true,baseURL});await ctx.addInitScript(({u,p})=>localStorage.setItem('qf_basic_auth',btoa(u+':'+p)),{u,p});const page=await ctx.newPage();page.on('dialog',d=>{console.log('dialog',d.type(),d.message());d.type()==='prompt'?d.accept('E2E-BROWSER-FORK'):d.accept()});page.on('response',async r=>{if(r.url().includes('/api/v1/')&&(r.status()>=400||r.url().includes('emergency/stop')||r.url().includes('/fork'))){console.log('HTTP',r.status(),r.url(),(await r.text()).slice(0,300))}});
await page.goto('/strategy-center',{waitUntil:'networkidle'});
const row=page.getByRole('row').filter({hasText:strategyId}).first();
await row.click();
await page.waitForTimeout(1000);
const body=await page.locator('body').innerText();
await page.getByRole('button', { name: '更新版本' }).evaluate((el) => el.click())
await page.waitForTimeout(500)
const dialog = page.getByRole('dialog')
await dialog.waitFor({ state: 'visible' })
await dialog.locator('input').first().fill('v2')
await dialog.getByRole('button', { name: '保存并部署' }).click({ force: true })
await page.waitForTimeout(1500)
const version = (await page.locator('body').innerText()).includes('v2')
await page.getByRole('button', { name: '停止并平仓' }).evaluate((el) => el.click())
await page.waitForTimeout(1500)
const emergency = (await page.locator('body').innerText()).includes('已执行停止/撤单/平仓')
await page.getByRole('button', { name: '复制策略' }).evaluate((el) => el.click())
await page.waitForTimeout(500)
const copyDialog = page.getByRole('dialog')
await copyDialog.locator('input').first().fill('E2E-BROWSER-FORK-2')
await copyDialog.getByRole('button', { name: '复制' }).click({ force: true })
await page.waitForTimeout(2000)
const forked = (await page.locator('body').innerText()).includes('已复制为')
console.log(JSON.stringify({ detail: body.includes('规则 / 账户'), version, emergency, forked }, null, 2))
await browser.close()
