// Run after RetrievalEvaluationTest. Synthetic browser state stays in an isolated context.
import { chromium, expect } from '@playwright/test'
import { readFile } from 'node:fs/promises'

const dir = process.argv.includes('--blind') ? 'holdout/blind' : 'rag'
const url = new URL(`../../zhiyu-server/target/${dir}/review.html`, import.meta.url)
const browser = await chromium.launch({ channel:process.platform === 'win32' ? 'msedge' : undefined })
try {
  const page = await browser.newPage({ offline:true, viewport:{width:1366,height:850} })
  const errors = []
  page.on('pageerror', error => errors.push(error.message))
  await page.goto(url.href)
  const {worksheet,blank} = await page.locator('#data').evaluate(el=>JSON.parse(el.textContent))
  const total = dir==='rag'?32:40
  const first = worksheet.prompts[0].eligible[0]
  expect(worksheet.prompts).toHaveLength(total)
  const save = async () => {
    const [download] = await Promise.all([page.waitForEvent('download'), page.locator('#save').click()])
    return {name:download.suggestedFilename(), buffer:await readFile(await download.path()), mimeType:'application/json'}
  }
  await expect(page.locator('#next')).toBeDisabled()
  await page.locator('#reviewer').fill('fixture')
  await page.locator('#slot').selectOption('b')
  await page.locator('#search').fill(first)
  await expect(page.locator('article label')).toHaveCount(1)
  await page.locator('article input').check()
  await expect(page.locator('#none')).toBeDisabled()
  await page.locator('#next').click()
  await expect(page.locator('#message')).toContainText('清空筛选')
  await page.locator('#search').fill('')
  await page.keyboard.press('Control+Enter')
  await page.locator('#none').check()
  const draft = await save()
  expect(draft.name).toBe('b-draft.json')
  await page.reload()
  await page.locator('#file').setInputFiles(draft)
  await expect(page.locator('#number')).toHaveText(worksheet.prompts[1].question.id)
  await expect(page.locator('#none')).toBeChecked()
  await page.locator('#file').setInputFiles({...draft,buffer:Buffer.from('{"version":"wrong"}')})
  await expect(page.locator('#message')).toContainText('无法导入')
  await expect(page.locator('#number')).toHaveText(worksheet.prompts[1].question.id)
  for(let i=2;i<=total;i++){
    await page.locator('#none').check()
    await page.locator('#next').click()
  }
  const output = await save()
  expect(output.name).toBe('b.json')
  const sheet = JSON.parse(output.buffer)
  expect(sheet.labels).toHaveLength(total)
  expect(sheet.labels[0].relevant).toEqual([first])
  expect(sheet.labels[1].relevant).toEqual([])
  await page.reload()
  await page.locator('#file').setInputFiles(output)
  await expect(page.locator('#progress')).toContainText(`${total} / ${total}`)
  await page.locator('#only').check()
  await expect(page.locator('article input')).toBeChecked()
  for(const width of [1366,360,390]) {
    await page.setViewportSize({width,height:800})
    expect(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth)).toBeTruthy()
  }
  await page.goto(new URL('resolve.html',url).href)
  const second = structuredClone(sheet)
  second.reviewer = 'other-fixture'
  second.labels[0].relevant = []
  const upload = data=>page.locator('#b').setInputFiles({...output,buffer:Buffer.from(JSON.stringify(data))})
  await page.locator('#a').setInputFiles(output)
  for(const bad of [sheet,{...second,version:'old'},{...second,labels:[]}]) {
    await upload(bad)
    await page.locator('#load').click()
    await expect(page.locator('#status')).toContainText('无法核对')
  }
  await upload({...sheet,reviewer:'different'})
  await page.locator('#load').click()
  await expect(page.locator('#status')).toContainText('无分歧')
  await upload(second)
  await page.locator('#load').click()
  await expect(page.locator('section')).toHaveCount(1)
  await page.locator('#reviewer').fill('arbitrator')
  await page.locator('section>label input').first().check()
  await page.locator('#save').click()
  await expect(page.locator('#status')).toContainText('理由')
  await page.locator('textarea').fill('fixture')
  const resolved = await save()
  expect(resolved.name).toBe('resolution.json')
  expect(JSON.parse(resolved.buffer)).toMatchObject({version:blank.version,labels:[
    {id:worksheet.prompts[0].question.id,relevant:[first],reason:'fixture'}
  ]})
  expect(errors).toEqual([])
  console.log('Offline review: filters, draft, version rejection, export, reload, layout and arbitration passed.')
} finally {
  await browser.close()
}
