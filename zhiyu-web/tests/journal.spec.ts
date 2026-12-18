import { test, expect } from '@playwright/test'

test.use({timezoneId:'Asia/Shanghai'})

test('a reflection from an older plant and task feedback follow their own local dates',async({page})=>{
  await page.clock.setFixedTime(new Date('2026-12-17T12:00:00+08:00'))
  await page.setViewportSize({width:1440,height:950})
  await page.addInitScript(()=>localStorage.setItem('zhiyu.garden.token','journal-fixture'))
  const garden={
    entries:[
      {id:'old',date:'2026-12-10',plant:'mimosa',intensity:4,timezone:'Asia/Shanghai',note:'合成记录',
        reflection:{date:'2026-12-11',intensity:2,note:'合成复盘记录',change:'LIGHTER'}},
      {id:'today',date:'2026-12-17',plant:'daisy',intensity:3,timezone:'Asia/Shanghai',note:'合成记录'}
    ],
    tasks:[
      {id:'a',title:'试着看一页',status:'SKIPPED',feedback:'TOO_HARD',completedAt:'2026-12-10T16:01:00Z'},
      {id:'b',title:'读目录',status:'DONE',helpfulScore:4,completedAt:'2026-12-16T12:00:00Z'},
      {id:'c',title:'不在周期内',status:'DONE',completedAt:'2026-12-10T15:59:59Z'}
    ]
  }
  await page.route('**/api/garden',route=>route.fulfill({json:{success:true,data:{garden,activities:[],storageMode:'memory'}}}))
  await page.goto('/')
  const strip=page.getByRole('group',{name:'按日期打开成长报告'})
  await expect(strip.getByRole('button')).toHaveCount(7)
  await strip.getByRole('button',{name:/2026-12-11/}).press('Enter')
  const detail=page.locator('.day-detail')
  await expect(detail).toContainText('合成复盘记录')
  await expect(detail).toContainText('强度 4 → 2')
  await expect(detail).toContainText('已跳过 · 太难')
  await expect(detail).not.toContainText('不在周期内')
  await expect(page.locator('.report-counts strong')).toHaveText(['2 / 7 天','1 件','1 天'])
  await expect(page.locator('.chart-point')).toHaveCount(2)
  await expect(page.locator('.chart-line')).toHaveCount(2)
  await page.screenshot({path:'test-results/journal-desktop.png',fullPage:true})
  await page.setViewportSize({width:390,height:844})
  await expect(detail).toContainText('合成复盘记录')
  expect(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth)).toBeTruthy()
  await page.screenshot({path:'test-results/journal-390.png',fullPage:true})
  await page.getByRole('button',{name:/2026-12-16/}).click()
  await expect(detail).toContainText('自评帮助度 4/5')
  await expect(detail).toContainText('没有强度记录')
  await page.getByRole('button',{name:/2026-12-13/}).click()
  await expect(detail).toContainText('这一天没有留下记录')
  await page.setViewportSize({width:360,height:640})
  await page.getByRole('button',{name:/2026-12-11/}).click()
  await expect(detail).toContainText('复盘 · 含羞草')
  await page.screenshot({path:'test-results/journal-mobile.png',fullPage:true})
  expect(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth)).toBeTruthy()
  await page.getByRole('navigation').getByRole('button',{name:'我的花园'}).click()
  await expect(strip).toBeVisible()
  expect(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth)).toBeTruthy()
})
