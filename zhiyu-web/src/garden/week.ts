import { dateInZone, weekStart, type Garden } from './api'

const weekday = new Intl.DateTimeFormat('zh-CN',{weekday:'short',timeZone:'UTC'})

// A reflection belongs to the day it was recorded, even if its plant is older.
export function gardenWeek(garden:Garden, today:string) {
  const from = weekStart(today)
  const outcomes = garden.tasks.flatMap(task => {
    if (task.status==='TODO' || !task.completedAt) return []
    const completed = new Date(task.completedAt)
    if (Number.isNaN(completed.getTime())) return []
    const date = dateInZone(completed)
    return date>=from && date<=today ? [{date,task}] : []
  })
  return Array.from({length:7}, (_,index) => {
    const day = new Date(from+'T12:00:00Z')
    day.setUTCDate(day.getUTCDate()+index)
    const date = day.toISOString().slice(0,10)
    const entries = garden.entries.filter(entry=>entry.date===date)
    const reflections = garden.entries.filter(entry=>entry.reflection?.date===date)
    const tasks = outcomes.filter(item=>item.date===date).map(item=>item.task)
    const readings = [...entries.map(e=>e.intensity),...reflections.map(e=>e.reflection!.intensity)]
    const average = readings.length ? readings.reduce((sum,v)=>sum+v,0)/readings.length : null
    return {date,label:weekday.format(day),entries,reflections,tasks,average,readingCount:readings.length}
  })
}

export type GardenDay = ReturnType<typeof gardenWeek>[number]
