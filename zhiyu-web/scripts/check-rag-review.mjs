// Run after RetrievalEvaluationTest. Synthetic browser state stays in an isolated context.
import { chromium, expect } from '@playwright/test'
import { readFile } from 'node:fs/promises'

const url = new URL('../../zhiyu-server/target/rag/review.html', import.meta.url)
const browser = await chromium.launch({ channel:process.platform === 'win32' ? 'msedge' : undefined })
try {
  const page = await browser.newPage({ offline:true, viewport:{width:1366,height:850} })
  const errors = []
  page.on('pageerror', error => errors.push(error.message))
  await page.goto(url.href)
  const save = async () => {
    const [download] = await Promise.all([page.waitForEvent('download'), page.locator('#save').click()])
    return {name:download.suggestedFilename(), buffer:await readFile(await download.path()), mimeType:'application/json'}
  }
  await expect(page.locator('#next')).toBeDisabled()
  await page.locator('#reviewer').fill('fixture')
  await page.locator('#slot').selectOption('b')
  await page.locator('#search').fill('activity-exam_open')
  await expect(page.locator('article label')).toHaveCount(1)
  await page.locator('article input').check()
  await expect(page.locator('#none')).toBeDisabled()
  await page.locator('#next').click()
  await page.locator('#none').check()
  const draft = await save()
  expect(draft.name).toBe('b-draft.json')
  await page.reload()
  await page.locator('#file').setInputFiles(draft)
  await expect(page.locator('#number')).toHaveText('Q02')
  await expect(page.locator('#none')).toBeChecked()
  await page.locator('#file').setInputFiles({...draft,buffer:Buffer.from('{"version":"wrong"}')})
  await expect(page.locator('#message')).toContainText('无法导入')
  await expect(page.locator('#number')).toHaveText('Q02')
  for(let i=2;i<=32;i++){
    await page.locator('#none').check()
    await page.locator('#next').click()
  }
  const output = await save()
  expect(output.name).toBe('b.json')
  const sheet = JSON.parse(output.buffer)
  expect(sheet.labels).toHaveLength(32)
  expect(sheet.labels[0].relevant).toEqual(['activity-exam_open'])
  expect(sheet.labels[1].relevant).toEqual([])
  await page.reload()
  await page.locator('#file').setInputFiles(output)
  await expect(page.locator('#progress')).toContainText('32 / 32')
  await page.locator('#only').check()
  await expect(page.locator('article input')).toBeChecked()
  for(const width of [1366,360,390]) {
    await page.setViewportSize({width,height:800})
    expect(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth)).toBeTruthy()
  }
  expect(errors).toEqual([])
  console.log('Offline review: filters, draft, version rejection, export, reload and layout passed.')
} finally {
  await browser.close()
}
