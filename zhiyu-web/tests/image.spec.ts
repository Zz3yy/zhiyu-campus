import { test, expect, type Page } from '@playwright/test'
import { chatStream } from './sse'

const png = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/n2cAAAAASUVORK5CYII=', 'base64')
async function enter(page: Page) {
  await page.emulateMedia({ reducedMotion: 'reduce' })
  await page.route('**/api/garden/images/status', route => route.fulfill({ json: { data: { configured: true, maxBytes: 5242880, maxSide: 4096, maxPixels: 12000000 } } }))
  await page.route('**/api/garden/chat/status', route => route.fulfill({ json: { data: { configured: true, missingConfig: [] } } }))
  await page.goto('/')
  await page.getByRole('checkbox').check()
  await page.getByRole('button', { name: '进入我的花园' }).click()
  await page.getByRole('navigation').getByRole('button', { name: '树屋倾诉' }).click()
}
test('image needs independent consent, creates an editable draft and reaches chat only on explicit send', async ({ page }) => {
  await enter(page)
  let imageCalls = 0
  const chatBodies: Array<Record<string, unknown>> = []
  await page.route('**/api/garden/images/drafts', async route => {
    imageCalls++
    const body = route.request().postDataBuffer()!
    expect(body.toString('utf8')).toContain('name="image"')
    expect(body.toString('utf8')).toContain('name="consent"\r\n\r\ntrue')
    await route.fulfill({ json: { data: { text: '资料太多，不知道从哪里开始' } } })
  })
  await page.route('**/api/garden/chat/stream', async route => {
    chatBodies.push(route.request().postDataJSON())
    await route.fulfill({ status: 200, contentType: 'text/event-stream', body: chatStream({ text: '我们先看看哪一份资料最急。', source: 'local', notice: '', needHelp: false, phase: 'CLARIFY', activities: [] }) })
  })
  await page.getByRole('checkbox', { name: /使用豆包：/ }).check()
  const picker = page.getByLabel('选择复习卡点图片')
  await picker.setInputFiles({ name: 'note.png', mimeType: 'image/png', buffer: png })
  await expect(page.getByRole('img', { name: '待识别图片预览' })).toBeVisible()
  await expect(page.getByRole('button', { name: '识别图片文字' })).toBeDisabled()
  await page.getByRole('checkbox', { name: /同意将这张图片发送给豆包/ }).check()
  await page.getByRole('button', { name: '识别图片文字' }).click()
  await expect(page.getByLabel('待校对的文字草稿')).toHaveValue('资料太多，不知道从哪里开始')
  const review = page.getByLabel('待校对的文字草稿')
  await review.fill('')
  await expect(review).toBeVisible()
  await expect(page.getByRole('button', { name: '放入输入框' })).toBeDisabled()
  await review.fill('校对后只发这一句')
  expect(imageCalls).toBe(1)
  expect(chatBodies).toHaveLength(0)
  await page.getByLabel('想说的话').fill('已有文字草稿')
  await page.getByRole('button', { name: '放入输入框' }).click()
  await expect(page.getByRole('alert')).toContainText('输入框里还有文字')
  await expect(page.getByLabel('想说的话')).toHaveValue('已有文字草稿')
  await page.getByLabel('想说的话').fill('')
  await page.getByRole('button', { name: '放入输入框' }).click()
  await expect(page.getByLabel('想说的话')).toHaveValue('校对后只发这一句')
  await expect(page.getByLabel('待校对的文字草稿')).toHaveCount(0)
  expect(chatBodies).toHaveLength(0)
  await page.getByRole('button', { name: '发送消息' }).click()
  await expect(page.locator('.tree-message.guide').last()).toContainText('哪一份资料最急')
  expect(chatBodies).toHaveLength(1)
  expect(chatBodies[0]).toMatchObject({ text: '校对后只发这一句', cloudConsent: true, history: [] })
})

test('invalid formats and oversized images are rejected before any provider request', async ({ page }) => {
  await enter(page)
  let calls = 0
  await page.route('**/api/garden/images/drafts', route => { calls++; return route.fulfill({ json: { data: { text: '不应请求' } } }) })
  const picker = page.getByLabel('选择复习卡点图片')
  await picker.setInputFiles({ name: 'notes.gif', mimeType: 'image/gif', buffer: Buffer.from('GIF89a') })
  await expect(page.getByRole('alert')).toContainText('请选择 JPG 或 PNG')
  await picker.setInputFiles({ name: 'large.jpg', mimeType: 'image/jpeg', buffer: Buffer.alloc(5 * 1024 * 1024 + 1) })
  await expect(page.getByRole('alert')).toContainText('不能超过 5 MB')
  expect(calls).toBe(0)
})

async function recognize(page: Page) {
  await page.getByLabel('选择复习卡点图片').setInputFiles({ name: 'note.png', mimeType: 'image/png', buffer: png })
  await page.getByRole('checkbox', { name: /同意将这张图片发送给豆包/ }).check()
  await page.getByRole('button', { name: '识别图片文字' }).click()
}

for (const action of ['撤销授权', '取消', '超时']) {
  test(`image ${action} preserves typed text and ignores a late response`, async ({ page }) => {
    await enter(page)
    const input = page.getByLabel('想说的话')
    await input.fill('保留原本的文字')
    if (action === '超时') await page.clock.install()
    let calls = 0
    let release!: () => void
    const held = new Promise<void>(resolve => { release = resolve })
    let finished = false
    await page.route('**/api/garden/images/drafts', async route => {
      calls++
      await held
      try {
        await route.fulfill({ json: { data: { text: '过期结果' } } })
      } catch { /* Cancellation may reach the browser before fulfillment. */ }
      finally { finished = true }
    })
    try {
      await recognize(page)
      await expect.poll(() => calls).toBe(1)
      if (action === '超时') {
        await page.clock.fastForward(61000)
        await expect(page.getByRole('alert')).toContainText('图片识别等待超时')
      } else {
        if (action === '撤销授权') await page.getByRole('checkbox', { name: /同意将这张图片发送给豆包/ }).click()
        else await page.getByRole('button', { name: '取消', exact: true }).click()
        await expect(page.getByRole('img', { name: '待识别图片预览' })).toHaveCount(0)
      }
    } finally { release() }
    await expect.poll(() => finished).toBe(true)
    await expect(page.getByLabel('待校对的文字草稿')).toHaveCount(0)
    await expect(input).toHaveValue('保留原本的文字')
    await expect(input).toBeEnabled()
    await expect(page.getByRole('button', { name: '发送消息' })).toBeEnabled()
    expect(calls).toBe(1)
  })
}

test('image failure leaves local text chat available without resending the picture', async ({ page }) => {
  await enter(page)
  let calls = 0
  await page.route('**/api/garden/images/drafts', route => {
    calls++
    return route.fulfill({ status: 503, json: { message: '图片识别未开放，可以继续打字。' } })
  })
  await recognize(page)
  await expect(page.getByRole('alert')).toContainText('可以继续打字')
  await page.getByLabel('想说的话').fill('我想开始复习')
  const sent = page.waitForRequest('**/api/garden/chat/stream')
  await page.getByRole('button', { name: '发送消息' }).click()
  expect((await sent).postDataJSON()).toMatchObject({ text: '我想开始复习', cloudConsent: false })
  await expect(page.locator('.tree-message.guide').last()).toContainText('担心学不会')
  expect(calls).toBe(1)
})
