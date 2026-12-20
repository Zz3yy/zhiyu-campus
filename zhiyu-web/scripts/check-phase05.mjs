// Use a temporary pack and a new private context. No actual submissions are written.
import {chromium,expect} from '@playwright/test'
import {readFile} from 'node:fs/promises'
import {join} from 'node:path'
import {pathToFileURL} from 'node:url'

const [root,base]=process.argv.slice(2)
const browser=await chromium.launch({channel:process.platform==='win32'?'msedge':undefined})
try {
  const page=await browser.newPage({viewport:{width:1366,height:900},reducedMotion:'reduce'})
  page.setDefaultTimeout(8000)
  const errors=[]
  page.on('pageerror',e=>errors.push(e.message))
  await page.route('**/*',r=>{
    const url=r.request().url()
    if(url.startsWith(base+'/')||url.startsWith('file:'))return r.continue()
    errors.push('Unexpected request');return r.abort()
  })
  const save=async(selector)=>{
    const [file]=await Promise.all([page.waitForEvent('download'),page.locator(selector).click()])
    const buffer=await readFile(await file.path())
    return {buffer,name:file.suggestedFilename(),mimeType:'application/json'}
  }
  const score=()=>page.locator('.line').evaluateAll(rows=>rows.forEach((r,i)=>r.querySelectorAll('input')[i%5].click()))
  const widths=async(name)=>{
    for(const width of [360,390,1366]){
      await page.setViewportSize({width,height:900})
      expect(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth)).toBe(true)
      if(width===1366)await page.screenshot({path:join(root,'验证',name+'.png')})
    }
  }
  await page.goto(pathToFileURL(join(root,'02_对话评价','对话评价.html')).href)
  await page.locator('#code').fill('R99')
  await page.locator('#begin').click()
  await widths('对话评价演练')
  await score()
  const draft=await save('#export')
  expect(draft.name).toBe('dialog-R99-draft.json')
  await page.reload()
  await page.locator('#file').setInputFiles({...draft,buffer:Buffer.from('{}')})
  await expect(page.locator('#msg')).toContainText('导入失败')
  await page.locator('#file').setInputFiles(draft)
  await expect(page.locator('h1:visible')).toHaveText('D02')
  for(let i=1;i<24;i++){
    await score()
    if(i<23)await page.getByRole('button',{name:'下一组'}).click()
  }
  const ratings=JSON.parse((await save('#export')).buffer)
  expect(ratings.final).toBe(true)
  expect(ratings.answers).toHaveLength(24)
  for(const integrated of [false,true]){
    await page.goto(integrated?base+'/trial.html':pathToFileURL(join(root,'03_本机试用','备用问卷.html')).href)
    await page.locator('#code').fill('P99')
    await page.locator('#begin').click()
    await expect(page.locator('#msg')).toContainText('自愿')
    await page.locator('#consent').check()
    await page.locator('#begin').click()
    if(integrated){
      const frame=page.frameLocator('iframe')
      const click=name=>frame.getByRole('button',{name,exact:typeof name==='string'}).click()
      const advance=async()=>{
        await page.locator('#outcome').selectOption('alone')
        await page.locator('#advance').click()
      }
      const chat=async(first,second)=>{
        await frame.getByRole('navigation').getByRole('button',{name:'树屋倾诉'}).click()
        for(const text of [first,second]){
          await frame.getByLabel('想说的话').fill(text)
          await click('发送消息')
          await expect(frame.getByLabel('想说的话')).toBeEnabled()
        }
      }
      await frame.getByRole('checkbox').check()
      await click('进入我的花园')
      await click('去花园播种')
      await click(/含羞草 焦虑/)
      await frame.locator('#seed-note').fill('PRIVATE-NOTE')
      await click('4')
      await click('种下含羞草')
      await click('关闭窗口')
      await advance()
      await chat('明天要考高数 PRIVATE-CHAT','我担心学不会')
      await advance()
      await click('太难了，简单点')
      await expect(frame.getByLabel('想说的话')).toBeEnabled()
      await click('换一种方法')
      await expect(frame.getByLabel('想说的话')).toBeEnabled()
      await advance()
      await click(/加入任务簿：/)
      await click('去任务簿查看')
      await click('完成行动')
      await click('5')
      await click('确认完成并保存反馈')
      await expect(frame.getByText('主观帮助度：5/5')).toBeVisible()
      await advance()
      await chat('我想复习','上次有帮助，再试一次')
      await expect(frame.locator('.study-action-reason')).toContainText('5/5')
      await advance()
      await frame.getByRole('navigation').getByRole('button',{name:'成长报告'}).click()
      await expect(frame.locator('.day-detail')).toContainText('自评帮助度 5/5')
      await frame.locator('.g-footer button').click()
      await click('关闭窗口')
      await advance()
    }
    await widths('空白问卷')
    await page.locator('#work .primary').click()
    await expect(page.locator('#msg')).toContainText('完成两组')
    await score()
    const result=JSON.parse((await save('#work .primary')).buffer)
    expect(result.records).toHaveLength(integrated?6:0)
    expect(result.usability).toHaveLength(10)
    expect(result.feedback).toHaveLength(10)
    if(integrated)expect(result.events).toMatchObject({easier:1,alternative:1,confirmClick:1,reportNav:1})
    expect(JSON.stringify(result)).not.toMatch(/PRIVATE-|token|Authorization|exam_|明天要考高数/)
  }
  expect(errors).toEqual([])
  console.log('Offline ratings, consent, six-task trial, privacy and survey exports passed')
}finally{await browser.close()}
