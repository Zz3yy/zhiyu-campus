import { ArrowRight, ChevronRight, Leaf, MessageCircle, Sprout, X } from 'lucide-react'
import { type Activity, type Garden, type Entry, longestStreak, stage, streak } from './api'
import { Keeper, Landscape, Plant, plantInfo } from './Art'
import { gardenWeek } from './week'

type HomeProps = {
  garden:Garden
  today:string
  planted:string|null
  activities:Activity[]
  pending?:Entry
  onDismiss:()=>void
  onSelect:(id:string)=>void
  onPage:(page:'seed'|'chat'|'tasks'|'report',date?:string)=>void
}

export function GardenHome({garden,today,planted,activities,pending,onDismiss,onSelect,onPage}:HomeProps) {
  const week = gardenWeek(garden,today)
  const countToday = week[6].entries.length
  const todo = garden.tasks.filter(t=>t.status==='TODO')
  const unlocked = longestStreak(garden.entries)
  return <>
        <section className="garden-scene"><Landscape/><div className="scene-copy"><span className="overline">我的一方小天地</span><h2>所有情绪，<br/>都值得被接纳。</h2><p>{countToday?`今天，你已安放了 ${countToday} 份感受。`:'今天的花园，等你种下第一份感受。'}</p><button className="g-button" onClick={()=>onPage('seed')}><Sprout size={18}/>去花园播种<ArrowRight size={17}/></button></div><button className="scene-treehouse" onClick={()=>onPage('chat')} aria-label="走进树屋倾诉"><MessageCircle size={15}/> 树屋倾诉<ChevronRight size={14}/></button><div className="scene-plants">{garden.entries.slice(-8).map((entry,i)=><button key={entry.id} className={`scene-plant ${planted===entry.id?'just-planted':''}`} style={{left:`${9+(i%4)*21}%`,bottom:`${i<4?5:57}px`,zIndex:i<4?3:2}} onClick={()=>onSelect(entry.id)} aria-label={`查看${entry.date}的${plantInfo(entry.plant).name}，${plantInfo(entry.plant).emotion}`}><Plant kind={entry.plant} stage={stage(entry,garden.tasks)}/><span>{plantInfo(entry.plant).name}</span></button>)}</div><Keeper className="scene-keeper" pose={planted?'celebrate':'welcome'}/>{garden.entries.length===0 && <div className="scene-empty"><Sprout size={22}/><span>这里会慢慢长出你的故事</span></div>}{unlocked>=3 && <span className="dew" aria-label="已解锁晨露">晨露已点亮</span>}{unlocked>=7 && <span className="butterfly" aria-label="已解锁蝴蝶">୨୧</span>}</section>
    <section className="garden-stats" aria-label="花园今日概览">
      <div><span>今日播种</span><strong>{countToday}<small> 株</small></strong></div>
      <div><span>待完成微行动</span><strong>{todo.length}<small> 件</small></strong></div>
      <div><span>连续播种</span><strong>{streak(garden.entries,today)}<small> 天</small></strong></div>
      <p><Leaf size={20}/>没有需要赶上的进度，<br/>每一次回来，都算数。</p>
    </section>
        {pending && <section className="reflection-banner"><Plant kind={pending.plant} stage={stage(pending,garden.tasks)}/><div><h3>去看看先前的情绪植物吧</h3><p>{pending.date} 的{plantInfo(pending.plant).name}，现在是什么感觉？</p></div><button className="g-button secondary" onClick={()=>onSelect(pending.id)}>轻轻回看<ArrowRight size={15}/></button><button className="g-icon" aria-label="本次暂不提醒" onClick={onDismiss}><X size={17}/></button></section>}
    <div className="home-journal">
      <section className="home-steps">
        <div className="section-title">
          <h2>今天的小行动</h2>
          <button className="g-text" onClick={()=>onPage('tasks')}>打开任务簿<ArrowRight size={16}/></button>
        </div>
        {todo.length ? <div className="home-tasks">
          {todo.slice(-3).reverse().map(task=>{
            const activity=activities.find(a=>a.id===task.activityId)
            const entry=garden.entries.find(e=>e.id===task.entryId)
            return <button key={task.id} onClick={()=>onPage('tasks')}>
              <span className="task-leaf"><Leaf size={18}/></span>
              <span><strong>{task.title}</strong><small>{entry?plantInfo(entry.plant).name:activity?'独立行动':'自定义'}{activity?` · 约 ${activity.minutes} 分钟`:''}</small></span>
              <ChevronRight size={16}/>
            </button>
          })}
        </div> : <button className="home-start" onClick={()=>onPage('chat')}>
          <Keeper pose="listen"/>
          <span><strong>{week[6].tasks.some(task=>task.status==='DONE')?'今天已经完成了小行动。':'复习不知从哪儿开始？'}</strong>
          <small>去树屋聊聊，找一个愿意试的小步骤。</small></span><ArrowRight size={18}/>
        </button>}
      </section>
      <section className="home-week">
        <div className="section-title">
          <h2>近七天</h2>
          <button className="g-text" onClick={()=>onPage('report')}>查看成长报告<ArrowRight size={16}/></button>
        </div>
        <div className="week-preview" role="group" aria-label="按日期打开成长报告">
          {week.map(day=>{
            const entry=day.entries[day.entries.length-1] ?? day.reflections[day.reflections.length-1]
            return <button key={day.date} onClick={()=>onPage('report',day.date)}
              aria-label={`${day.date}，播种 ${day.entries.length} 次，复盘 ${day.reflections.length} 次，行动 ${day.tasks.length} 项`}
              aria-current={day.date===today?'date':undefined}>
              <span>{day.date===today?'今天':day.label}</span>
              {entry?<Plant kind={entry.plant} stage={stage(entry,garden.tasks)}/>:day.tasks.length?<Leaf size={16}/>:<i/>}
              <b>{day.date.slice(-2)}</b>
            </button>
          })}
        </div>
      </section>
    </div>
        {garden.entries.length>0 && <section className="g-section"><div className="section-title"><h2>花园里的故事</h2><span className="muted-copy">点击植物，回看成长日记</span></div><div className="entry-shelf">{[...garden.entries].reverse().map(entry=><button key={entry.id} onClick={()=>onSelect(entry.id)}><Plant kind={entry.plant} stage={stage(entry,garden.tasks)}/><strong>{plantInfo(entry.plant).name}</strong><span>{plantInfo(entry.plant).emotion} · {entry.date.slice(5)}</span></button>)}</div></section>}
  </>
}
