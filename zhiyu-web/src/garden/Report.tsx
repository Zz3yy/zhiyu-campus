import { useLayoutEffect, useRef, useState, type KeyboardEvent } from 'react'
import { CheckCircle2, ChevronRight, Leaf, Sprout } from 'lucide-react'
import { type Garden, type Task, stage, streak } from './api'
import { Keeper, Plant, plantInfo, plants } from './Art'
import { gardenWeek, type GardenDay } from './week'

type ReportProps = { garden:Garden; today:string; initialDate?:string; onSelect:(id:string)=>void }

export function Report({garden,today,initialDate,onSelect}:ReportProps) {
  const days = gardenWeek(garden,today)
  const [selectedDate,setSelectedDate] = useState(initialDate ?? today)
  const selected = days.find(day=>day.date===selectedDate) ?? days[6]
  const selectedButton = useRef<HTMLButtonElement>(null)
  useLayoutEffect(()=>{
    if(!initialDate) return
    selectedButton.current?.focus({preventScroll:true})
    selectedButton.current?.scrollIntoView({block:'center',behavior:'instant'})
  },[initialDate])

  function moveDay(event:KeyboardEvent<HTMLButtonElement>,index:number) {
    const next = event.key==='ArrowLeft' ? Math.max(0,index-1)
      : event.key==='ArrowRight' ? Math.min(days.length-1,index+1)
      : event.key==='Home' ? 0 : event.key==='End' ? days.length-1 : null
    if(next===null || event.altKey || event.ctrlKey || event.metaKey) return
    event.preventDefault()
    setSelectedDate(days[next].date)
    event.currentTarget.parentElement?.querySelectorAll('button')[next]?.focus()
  }

  const entries = days.flatMap(day=>day.entries)
  const recordedDays = days.filter(day=>day.readingCount).length
  const done = days.flatMap(day=>day.tasks).filter(task=>task.status==='DONE')
  const distribution = plants.map(p=>({...p,count:entries.filter(e=>e.plant===p.kind).length}))

  return <section className="report-page">
    <div className="report-intro">
      <div>
        <span className="overline">{days[0].date} 至 {today} · 近七天</span>
        <h2>看见生长，也看见自己。</h2>
        <p>{recordedDays ? `这七天，你种下了 ${entries.length} 株情绪植物。选一天，看看当时的感受和行动。` : '这七天还没有感受记录。完成或跳过的行动也可以按日期回看。'}</p>
      </div>
      <Keeper pose="care"/>
    </div>
    <div className="report-counts">
      <div><strong>{recordedDays}<small> / 7 天</small></strong><span>播种或复盘</span></div>
      <div><strong>{done.length}<small> 件</small></strong><span>完成的微行动</span></div>
      <div><strong>{streak(garden.entries,today)}<small> 天</small></strong><span>连续播种</span></div>
    </div>
    <div className="report-journal">
      <Trend days={days} selected={selected.date}/>
      <section className="daily-journal" aria-label="每日回看">
        <h3>每日回看</h3>
        <p className="muted-copy">选择日期查看当天记录，也可用左右方向键切换。</p>
        <div className="week-garden" role="group" aria-label="近七天每日记录">
          {days.map((day,index)=>{
            const active=day.date===selected.date
            const description=day.readingCount || day.tasks.length
              ? `${day.entries.length} 株植物，${day.reflections.length} 次复盘，${day.tasks.length} 项行动` : '没有记录'
            return <button key={day.date} className={`garden-day ${active?'selected':''}`}
              ref={active?selectedButton:null} onKeyDown={event=>moveDay(event,index)}
              aria-pressed={active} onClick={()=>setSelectedDate(day.date)} aria-label={day.date+'，'+description}>
              <span>{day.date===today?'今天':day.label}</span>
              <b>{day.date.slice(-2)}</b>
              <span className="daily-mark">
                {day.readingCount ? <Leaf size={15}/> : day.tasks.length ? <CheckCircle2 size={15}/> : '—'}
              </span>
            </button>
          })}
        </div>
        <DayDetail day={selected} garden={garden} onSelect={onSelect}/>
      </section>
    </div>
    <section className="g-section">
      <h3>近七天的花园分布</h3>
      <p className="muted-copy">占比按播种次数计算。这里仅展示你主动记录的感受。</p>
      <div className="distribution">{distribution.map(p=>{
        const share=entries.length?Math.round(p.count/entries.length*100):0
        return <div key={p.kind}>
          <div className={`distribution-plot ${p.count?'':'no-plants'}`}>
            <Plant kind={p.kind} stage={p.count?2:0}/>
            {p.count>1 && <Plant kind={p.kind} stage={1}/>}
            {p.count>2 && <Plant kind={p.kind} stage={0}/>}
          </div>
          <strong>{p.name} · {p.emotion}</strong>
          <span>{p.count} 株 · {share}%</span>
          <div className="plant-share" role="progressbar" aria-label={p.name+'占比'}
            aria-valuemin={0} aria-valuemax={100} aria-valuenow={share}>
            <i style={{width:share+'%',background:p.color}}/>
          </div>
        </div>
      })}</div>
    </section>
  </section>
}

function taskOutcome(task:Task) {
  if(task.status==='DONE') return task.helpfulScore ? `已完成 · 自评帮助度 ${task.helpfulScore}/5` : '已完成 · 未评分'
  if(task.feedback==='TOO_HARD') return '已跳过 · 太难'
  if(task.feedback==='NOT_HELPFUL') return '已跳过 · 没有帮助'
  return '已跳过'
}

function DayDetail({day,garden,onSelect}:{day:GardenDay;garden:Garden;onSelect:ReportProps['onSelect']}) {
  const records = [
    ...day.entries.map(entry=>({entry,kind:'播种',description:`感受强度 ${entry.intensity}/5`})),
    ...day.reflections.map(entry=>({entry,kind:'复盘',description:`${entry.date.slice(5)} 播种 · 强度 ${entry.intensity} → ${entry.reflection!.intensity}`}))
  ]
  return <div className="day-detail" aria-live="polite">
    <div><strong>{day.date}</strong><span>{day.average===null?'没有强度记录':`均值 ${day.average.toFixed(1)}/5 · ${day.readingCount} 次自评`}</span></div>
    {!records.length && !day.tasks.length && <p className="muted-copy">这一天没有留下记录。</p>}
    <div className="day-detail-entries">
      {records.map(({entry,kind,description})=><button key={kind+entry.id} onClick={()=>onSelect(entry.id)}>
        <Plant kind={entry.plant} stage={stage(entry,garden.tasks)}/>
        <span><strong>{kind} · {plantInfo(entry.plant).name}</strong><small>{description}</small>
          {kind==='复盘' && entry.reflection?.note && <small>{entry.reflection.note}</small>}
        </span>
        <ChevronRight size={17}/>
      </button>)}
      {day.tasks.map(task=><div className="day-outcome" key={task.id}>
        <strong>{task.title}</strong><small>{taskOutcome(task)}</small>
      </div>)}
    </div>
  </div>
}

function Trend({days,selected}:{days:GardenDay[];selected:string}) {
  const chartPoints=days.map((day,index)=>day.average===null?null:{x:55+index*59,y:142-((day.average-1)/4)*100,value:day.average,count:day.readingCount})
  const chartPaths:string[]=[]
  let currentPath=''
  chartPoints.forEach(point=>{
    if(!point){if(currentPath)chartPaths.push(currentPath);currentPath='';return}
    currentPath+=`${currentPath?' L':'M'} ${point.x} ${point.y}`
  })
  if(currentPath)chartPaths.push(currentPath)

  return <section className="g-section report-trend"><div className="section-title"><div><h3>感受强度趋势</h3><p className="muted-copy">播种和复盘的自评分按记录日取平均。空白日不补零。</p></div></div>{days.some(d=>d.readingCount)?<><svg viewBox="0 0 440 184" role="img" aria-label="近七天用户主动记录的感受强度每日均值，范围为一到五；空白日期没有连线" className="intensity-chart"><path className="chart-grid" d="M42 42H430M42 92H430M42 142H430"/><text x="8" y="46">5</text><text x="8" y="96">3</text><text x="8" y="146">1</text>{chartPaths.map((path,index)=><path key={index} className="chart-line" d={path}/>) }{days.map((day,index)=>{const point=chartPoints[index];return <g key={day.date}>{day.date===selected && <rect x={34+index*59} y="12" width="42" height="164" rx="12" fill="#dce8d4" opacity=".68"/>}<text className="chart-day" x={55+index*59} y="172" textAnchor="middle">{day.label}</text>{point?<><circle className="chart-point" cx={point.x} cy={point.y} r="5"><title>{day.date}：感受强度均值 {point.value.toFixed(1)}/5，共 {point.count} 次记录</title></circle><text className="chart-value" x={point.x} y={point.y-12} textAnchor="middle">{point.value.toFixed(1)}</text></>:<text className="chart-empty" x={55+index*59} y="158" textAnchor="middle">—</text>}</g>})}</svg><div className="intensity-legend"><span><i/>用户自评均值</span><span>1 很轻微 · 5 很强烈</span></div></>:<div className="g-empty"><Sprout size={25}/><p>记录感受强度或完成次日复盘后，这里会显示你的七天趋势。</p></div>}</section>
}
