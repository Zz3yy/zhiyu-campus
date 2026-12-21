import { test, expect, type Locator, type Page } from '@playwright/test'

const base=(process.env.E2E_API_BASE_URL ?? 'http://127.0.0.1:8080')+'/api/garden'

async function reach(page:Page, target:Locator, key='Tab') {
  await expect(target).toBeVisible()
  for(let step=0;step<50;step++) {
    if(await target.evaluate(node=>node===document.activeElement)) break
    await page.keyboard.press(key)
  }
  await expect(target).toBeFocused()
  await expect.poll(()=>target.evaluate(node=>{
    const rect=node.getBoundingClientRect()
    const hit=document.elementFromPoint(rect.x+rect.width/2,rect.y+rect.height/2)
    const edge=document.elementFromPoint(rect.x+rect.width/2,rect.bottom-2)
    return node.contains(edge) && node.contains(hit) && node.matches(':focus-visible') && getComputedStyle(node).outlineStyle!=='none'
  }),{message:'keyboard focus should be visible and clear of the fixed navigation'}).toBe(true)
}

for(const [width,height] of [[360,640],[390,844],[1366,900]]) {
  test(`keyboard study loop at ${width}px with reduced motion`,async({page})=>{
    test.setTimeout(90000)
    await page.setViewportSize({width,height})
    await page.emulateMedia({reducedMotion:'reduce'})
    const press=async(target:Locator,key='Tab')=>{
      await reach(page,target,key)
      await page.keyboard.press('Enter')
    }
    const capture=async(name:string)=>{
      expect(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth)).toBe(true)
      await page.screenshot({path:`test-results/keyboard-${width}-${name}.png`})
    }
    const button=(name:string|RegExp)=>page.getByRole('button',{name,exact:typeof name==='string'})
    await page.goto('/')
    await reach(page,page.getByRole('checkbox'))
    await page.keyboard.press('Space')
    await press(button('进入我的花园'))
    await expect(page.locator('.garden-scene')).toBeVisible()
    const token=await page.evaluate(()=>localStorage.getItem('zhiyu.garden.token'))
    const headers={Authorization:`Bearer ${token}`}
    try {
      await capture('empty')
      await press(button('去花园播种'))
      await press(button(/含羞草 焦虑/))
      await reach(page,page.locator('#seed-note'))
      await page.keyboard.insertText('合成演练，明天复习高数')
      await press(button('种下含羞草'))
      await expect(page.getByRole('dialog')).toBeVisible()
      await page.keyboard.press('Escape')
      await expect(page.getByRole('dialog')).toHaveCount(0)
      await press(button('走进树屋倾诉'))
      const draft=page.getByLabel('想说的话')
      await expect(draft).toBeVisible()
      await expect(page.getByLabel('选择复习卡点图片')).toHaveCount(0)
      for(const text of ['担心学不会','只有一分钟，在图书馆']) {
        await reach(page,draft)
        await page.keyboard.insertText(text)
        await page.keyboard.press('Enter')
        await expect(page.locator('.tree-message.user').last()).toHaveText(text)
        await expect(draft).toBeEnabled()
      }
      await expect(draft).toBeFocused()
      await reach(page,draft)
      await expect(draft).toBeInViewport({ratio:1})
      expect(await page.locator('.quick-emotions').evaluate(n=>n.scrollWidth<=n.clientWidth)).toBe(true)
      await capture('chat')
      await press(button(/加入任务簿：/),'Shift+Tab')
      await press(button('去任务簿查看'))
      await press(button('完成行动'))
      await press(page.getByRole('dialog').getByRole('button',{name:'5',exact:true}))
      await press(button('确认完成并保存反馈'))
      await expect(page.getByText('主观帮助度：5/5')).toBeVisible()
      await press(page.getByRole('navigation').getByRole('button',{name:'我的花园'}))
      const today=page.getByRole('group',{name:'按日期打开成长报告'}).getByRole('button').last()
      await reach(page,today)
      await expect(today).toBeInViewport({ratio:1})
      await capture('garden')
      await page.keyboard.press('Enter')
      const selected=page.getByRole('button',{pressed:true})
      await expect(selected).toBeFocused()
      await expect(page.locator('.day-detail')).toContainText('自评帮助度 5/5')
      await capture('report')
      await page.keyboard.press('ArrowLeft')
      await expect(page.getByRole('group',{name:'近七天每日记录'}).getByRole('button').nth(5)).toBeFocused()
      await page.keyboard.press('End')
      await expect(page.locator('.day-detail')).toContainText('自评帮助度 5/5')
      await press(page.locator('.g-footer').getByRole('button',{name:'隐私与我的数据'}))
      await expect(page.getByRole('dialog')).toBeVisible()
      await page.keyboard.press('Escape')
      await expect(page.locator('.g-footer button')).toBeFocused()
    } finally {
      expect((await page.request.delete(base,{headers})).ok()).toBeTruthy()
    }
  })
}
