import { useEffect, useRef, useState } from 'react'
import { ArrowRight, Leaf, ShieldCheck, Wind } from 'lucide-react'
import { Activity, Garden, request, streamRequest } from './api'
import { Keeper, plantInfo } from './Art'
import { ImageInput } from './ImageInput'
// Keep the unverified provider-backed image flow hidden until explicitly enabled.
const IMAGE_INPUT_ENABLED = import.meta.env.VITE_ENABLE_IMAGE_INPUT === 'true'

function PendingReply({status,text,cloud}:{status:string;text:string;cloud:boolean}) {
  const [seconds,setSeconds]=useState(0)
  useEffect(()=>{
    const start=performance.now()
    const timer=window.setInterval(()=>setSeconds(Math.floor((performance.now()-start)/1000)),1000)
    return ()=>window.clearInterval(timer)
  },[])
  return <div className="tree-message guide streaming-message">
    <Keeper pose="listen"/>
    <div>
      <small className="reply-source">{status||'正在处理。'}</small>
      <p>{text||<>{cloud?'等待豆包回复':'整理本地引导'}<span aria-hidden="true"> · {seconds} 秒</span></>}</p>
      {cloud && !text && seconds>=10 && <small className="reply-source">仍在等待，暂时不用重复发送。回复通过校验后才会显示。</small>}
    </div>
  </div>
}

const toolNames:Record<string,string>={
  query_garden_state:'请求花园资料', search_knowledge_base:'检索知识',
  search_activities:'查找行动', propose_action:'提出建议', create_task:'请求创建任务'
}
type ToolResult = {name:string;status:'ok'|'empty'|'rejected'|'unavailable';summary:string}
function ToolTrace({calls,results,shared}:{calls:string[];results?:ToolResult[];shared:boolean}) {
  const verified = results?.length===calls.length && results.every((step,i)=>step.name===calls[i]) ? results : undefined
  const labels = {ok:'已执行',empty:'无结果',rejected:'已拒绝',unavailable:'暂不可用'}
  const rejected = verified?.filter(step=>step.status==='rejected').length
  return <details className="knowledge-sources tool-log">
    <summary>工具请求 · {calls.length} 次{rejected ? ` · ${rejected} 次被拒绝` : ''}</summary>
    <ol>{calls.map((call,i)=>{
      const step=verified?.[i]
      const known=Object.prototype.hasOwnProperty.call(toolNames,call)
      return <li key={i}>
        <strong>{known?toolNames[call]:'其他请求'}</strong>
        {step && <span className="tool-state" data-state={step.status}>{labels[step.status]}</span>}
        {step ? <small>{step.summary}</small> : <>
          {call==='query_garden_state'&&!shared&&<small>未授权读取，未提供花园或反馈数据。</small>}
          {call==='create_task'&&<small>聊天工具不能直接创建任务。</small>}
        </>}
        {known&&<code>{call}</code>}
      </li>
    })}</ol>
    <small>{verified?'以上为本轮处理记录，最终引用见来源与审核状态。':'仅显示请求顺序，执行结果未返回。'}</small>
  </details>
}
type Phase = 'CLARIFY' | 'RECOMMEND' | 'PAUSE' | 'SAFETY' | 'EXPLAIN'
type RetrievalTrace = { trigger:string; result:{ mode:string; status:string; filters:{timeLimit:number|null;emotion:string|null;scene:string|null;cognitiveLoad:string|null}; hits:{citation:Citation;vectorSimilarity:number;bm25:number;fusionScore:number}[] } }
function KnowledgeTrace({trace}:{trace:RetrievalTrace[]}) {
  if (!trace.length) return null
  const scenes:Record<string,string>={dormitory:'宿舍',library:'图书馆',classroom:'教室',commute:'通勤'}
  const loads:Record<string,string>={very_low:'极低',low:'低',medium:'中'}
  const emotions:Record<string,string>={anxiety:'焦虑',procrastination:'拖延',frustration:'挫败',confusion:'迷茫'}
  const statuses:Record<string,string>={NO_APPROVED_CONTENT:'暂无已审核内容，启用本地兜底回复',NO_MATCH:'未找到符合本轮条件的知识，尝试重新检索或使用本地兜底',UNAVAILABLE:'知识检索暂不可用，启用本地兜底回复'}
  return <details className="knowledge-sources rag-trace"><summary>查看知识依据 (RAG)</summary>
    <p>以下为实际检索记录；命中不等于被引用，引用请见来源与审核状态。分数用于排序，不表示建议有效性的概率。</p>
    {trace.map(({trigger,result},index)=><section key={index} aria-label={`第 ${index+1} 次检索`}>
      <strong>{index+1}. {trigger==='initial'?'初始检索':trigger==='action_search'?'行动依据检索':'Agent 动态检索'}</strong>
      <p>{result.mode.includes('pgvector')?'pgvector':'内存'} · BM25 + 词面向量 · RRF 融合排序</p>
      <small>筛选：{[result.filters.timeLimit?`不超过 ${result.filters.timeLimit} 分钟`:null,result.filters.scene?scenes[result.filters.scene]:null,result.filters.cognitiveLoad?`负荷不高于${loads[result.filters.cognitiveLoad]}`:null,result.filters.emotion?emotions[result.filters.emotion]:null].filter(Boolean).join(' / ')||'未限定时间、场景或负荷'}</small>
      <p>{result.status==='MATCHED'?`已检索 ${result.hits.length} 条知识`:statuses[result.status]??'本轮未使用检索依据'}</p>
      {result.hits.map(hit=><article key={hit.citation.id}>
        <strong>{hit.citation.title}</strong><small className="rag-id">{hit.citation.id}</small>
        <p>词面向量相似度 {hit.vectorSimilarity.toFixed(3)} · BM25 {hit.bm25.toFixed(3)} · RRF {hit.fusionScore.toFixed(4)}</p>
        <p>{hit.citation.content}</p>
        <small>{hit.citation.sourceRelation}</small>
        <p>{/^https:\/\//.test(hit.citation.source)?<a href={hit.citation.source} target="_blank" rel="noopener noreferrer">{hit.citation.sourceLocator||'查看参考资料'}</a>:hit.citation.source}</p>
        <small>审核状态：{hit.citation.reviewStatus==='APPROVED'?'已审阅':'待审阅'} · {hit.citation.reviewer} {hit.citation.reviewedAt}</small>
      </article>)}
    </section>)}
  </details>
}
function SourceLabels({citations,activitySources}:{citations:Citation[];activitySources:Citation[]}) {
  const items = [...citations, ...activitySources.filter(item=>!citations.some(c=>c.id===item.id))]
  if (!items.length) return null
  return <details className="knowledge-sources"><summary>来源与审核状态（{items.length}）</summary>{items.map(item=><div key={item.id}>
    <p>{citations.some(c=>c.id===item.id)?'本轮引用':'行动来源'}：{item.title}</p>
    <small>审核状态：{item.reviewStatus==='APPROVED'?'已审阅':item.reviewStatus==='REJECTED'?'不予采用':'待审阅'} · 版本 {item.version}{item.reviewStatus==='APPROVED'?` · ${item.reviewer} / ${item.reviewedAt}`:''}</small>
    <p>{/^https:\/\//.test(item.source)?<a href={item.source} target="_blank" rel="noopener noreferrer">查看参考资料</a>:item.source}</p>
    <small>{item.boundary}</small>
  </div>)}</details>
}
type Citation = { id:string; title:string; source:string; content:string; sourceLocator?:string; sourceRelation?:string; boundary:string; version:string; reviewStatus:'PENDING'|'APPROVED'|'REJECTED'; reviewer:string; reviewedAt:string }
type Reply = { text: string; source: string; notice: string; needHelp: boolean; activities: Activity[]; phase?: Phase; recommendationReason?: string; toolTrace?: string[]; toolResults?: ToolResult[]; confirmationToken?: string; citations?:Citation[]; activitySources?:Citation[]; retrievalStatus?:string; retrievalTrace?:RetrievalTrace[] }
type Message = { dismissed?: boolean; entryId?: string; role: 'user' | 'assistant'; text: string; notice?: string; activities?: Activity[]; phase?: Phase; recommendationReason?: string; toolTrace?: string[]; toolResults?: ToolResult[]; confirmationToken?: string; citations?:Citation[]; activitySources?:Citation[]; retrievalStatus?:string; retrievalTrace?:RetrievalTrace[] }
export function Treehouse({garden,busy,onHelp,onBreathe,onSelect,onAdd,onTasks}:{onTasks:()=>void;garden:Garden;busy:boolean;onHelp:()=>void;onBreathe:()=>void;onSelect:(id:string)=>void;onAdd:(activity:Activity,entryId?:string,confirmationToken?:string)=>Promise<Garden|null>}) {
  const latest=garden.entries[garden.entries.length-1]
  const [targetId,setTargetId]=useState(latest?.id??'')
  const target=garden.entries.find(entry=>entry.id===targetId)??latest
  const [adding,setAdding]=useState(false); const addLock=useRef(false)
  const [feedback,setFeedback]=useState('')
  const alreadyAdded=(activity:Activity)=>garden.tasks.some(task=>task.status==='TODO'&&task.activityId===activity.id&&(task.entryId??undefined)===target?.id)
  function selectPlant(id:string) {
    setTargetId(id)
    setFeedback('')
    setError('')
  }
  function actionControls(message:Message,activity:Activity,isLatest:boolean) {
    if(message.dismissed) return <small role="status">已略过这条建议，没有添加任务。</small>
    if(!isLatest) return <small>先前的建议 · 以最新回复为准</small>
    const disabled=pending||busy||adding
    if(activity.id.startsWith('exam_')) {
      const original=garden.entries.find(entry=>entry.id===message.entryId)
      if(!message.confirmationToken || (message.entryId && !original))
        return <small role="status">这条建议已失效，请继续聊聊，获取新的建议。</small>
      if(message.entryId!==target?.id) return <>
        <small role="status">这条建议关联的是另一株植物。继续聊聊，可以为当前植物获取新建议。</small>
        {original && <button className="g-text" disabled={disabled} onClick={()=>selectPlant(original.id)}>切回原来的植物</button>}
      </>
    }
    const added=alreadyAdded(activity)
    return <>
      <button className="g-button secondary" disabled={disabled||added} onClick={()=>void add(activity,message)}>
        {added?'已加入':`加入任务簿：${activity.title}`}
      </button>
      {added && <div className="adjust-action">
        <button className="g-text" disabled={disabled||imageBusy} onClick={onTasks}>去任务簿查看<ArrowRight size={15}/></button>
        <small>离开树屋会清空本页对话和草稿。</small>
      </div>}
      {!added && activity.id.startsWith('exam_') && <div className="adjust-action" role="group" aria-label="调整复习建议">
        <button className="g-text" disabled={disabled||imageBusy} onClick={()=>void send('这一步太难了，能更简单一点吗？')}>太难了，简单点</button>
        <button className="g-text" disabled={disabled||imageBusy} onClick={()=>void send('换一种方法')}>换一种方法</button>
        <button className="g-text" disabled={disabled||imageBusy} onClick={()=>{
          setMessages(items=>items.map(item=>item===message?{...item,dismissed:true,confirmationToken:undefined}:item))
          composer.current?.focus()
        }}>先不加入</button>
        <small>调低难度或换方法会发送一条消息。只有点击“加入任务簿”才创建任务。</small>
      </div>}
    </>
  }
  async function add(activity:Activity,message:Message) {
    if(addLock.current||busy||safetyPaused||alreadyAdded(activity))return
    const {confirmationToken,entryId}=message
    if(activity.id.startsWith('exam_')&&(!confirmationToken||entryId!==target?.id))return
    addLock.current=true;setAdding(true);setFeedback('');setError('')
    try {
      const result=await onAdd(activity,target?.id,confirmationToken)
      if(result&&alive.current)setFeedback(target?'已加入任务簿，完成后会照顾这株'+plantInfo(target.plant).name+'。':'已加入任务簿。这个行动未关联植物。')
    } catch(e) {if(alive.current)setError((e as Error).message)}
    finally {addLock.current=false;if(alive.current)setAdding(false)}
  }
  const [draft,setDraft]=useState(''); const [messages,setMessages]=useState<Message[]>([])
  const [configured,setConfigured]=useState(false); const [cloud,setCloud]=useState(false); const [context,setContext]=useState(false)
  const [localFeedback,setLocalFeedback]=useState(true)
  const [shareFeedback,setShareFeedback]=useState(false); const [safetyPaused,setSafetyPaused]=useState(false)
  const [pending,setPending]=useState(false); const [error,setError]=useState(''); const [statusKnown,setStatusKnown]=useState(false)
  const [streamText,setStreamText]=useState(''); const [streamStatus,setStreamStatus]=useState('')
  const [imageBusy,setImageBusy]=useState(false); const imageLock=useRef(false)
  const returnToDraft=useRef(false)
  const lock=useRef(false); const alive=useRef(true); const bottom=useRef<HTMLDivElement>(null); const composer=useRef<HTMLTextAreaElement>(null)
  useEffect(()=>{
    alive.current=true
    request<{configured:boolean}>('/chat/status').then(status=>{
      if(alive.current)setConfigured(status.configured)
    }).catch(()=>{
      if(alive.current)setError('暂时无法获取豆包状态，仍可使用本地引导。')
    }).finally(()=>{if(alive.current)setStatusKnown(true)})
    return()=>{alive.current=false}
  },[])
  useEffect(()=>{bottom.current?.scrollIntoView({behavior:matchMedia('(prefers-reduced-motion: reduce)').matches?'instant':'smooth',block:'nearest'})},[messages,pending])
  useEffect(()=>{
    const field=composer.current
    if(!field)return
    field.style.height='auto'
    field.style.height=Math.min(field.scrollHeight+2,144)+'px'
  },[draft])
  useEffect(()=>{
    if(pending || !returnToDraft.current) return
    returnToDraft.current=false
    const field=composer.current
    if(!safetyPaused && field && (document.activeElement===document.body || document.activeElement===field)) {
      field.focus({preventScroll:true})
      field.scrollIntoView({block:'nearest',behavior:'instant'})
    }
  },[pending,safetyPaused])
  function resetConversation() {
    setMessages([])
    setDraft('')
    setFeedback('')
    setError('')
  }
  async function send(text:string,fromDraft=false) {
    if(!text.trim()||lock.current||imageLock.current||safetyPaused)return
    returnToDraft.current=fromDraft && document.activeElement===composer.current
    const submittedText=text.trim()
    const history=messages.slice(-12).map(({role,text,activities})=>({role,text,activityId:role==='assistant'&&activities?.[0]?.id.startsWith('exam_')?activities[0].id:undefined}))
    lock.current=true;setPending(true);setError('');setStreamStatus(cloud?'正在连接豆包。':'正在准备本地引导。')
    setFeedback('')
    setMessages(previous=>[...previous,{role:'user',text:submittedText}])
    try {
      const result=await streamRequest<Reply>('/chat/stream',{text:submittedText,cloudConsent:cloud,ignoreLocalFeedback:!cloud&&!localFeedback,includeGardenContext:cloud&&context,includeActionFeedback:cloud&&shareFeedback,entryId:target?.id,history},setStreamStatus,chunk=>setStreamText(previous=>previous+chunk))
      if(!alive.current)return
      setMessages(previous=>[...previous,{role:'assistant',entryId:target?.id,text:result.text,notice:result.notice,activities:result.activities,phase:result.phase,recommendationReason:result.recommendationReason,toolTrace:result.toolTrace,toolResults:result.toolResults,confirmationToken:result.confirmationToken,citations:result.citations,activitySources:result.activitySources,retrievalStatus:result.retrievalStatus,retrievalTrace:result.retrievalTrace}])
      if(fromDraft)setDraft('')
      if(result.needHelp){setSafetyPaused(true);onHelp()}
    } catch(e) {if(alive.current){setMessages(previous=>previous[previous.length-1]?.role==='user'?previous.slice(0,-1):previous);setError((e as Error).message)}}
    finally{lock.current=false;if(alive.current){setPending(false);setStreamText('');setStreamStatus('')}}
  }
  return <section className="treehouse"><header><div><Leaf size={20}/><h2>树屋倾诉</h2></div><span>{!statusKnown?'正在检查服务':configured?(cloud?'豆包 · 复习启动助手':'自助引导 · 可启用豆包'):'本地引导 · 未启用豆包'}</span></header>
    {configured && <div className="chat-consent">
      <label className="consent">
        <input type="checkbox" disabled={pending||imageBusy||adding} checked={cloud} onChange={e=>{
          setCloud(e.target.checked);setContext(false);setShareFeedback(false);resetConversation()
        }}/>
        使用豆包：同意将当前消息及本次对话发送给火山引擎方舟。
      </label>
      <div className="optional-scopes">
        <label className="consent">
          <input type="checkbox" disabled={!cloud||pending||imageBusy||adding} checked={context}
            onChange={e=>{setContext(e.target.checked);resetConversation()}}/>
          同时提供最近三天的情绪诱因与未完成任务。
        </label>
        <label className="consent">
          <input type="checkbox" disabled={!cloud||pending||imageBusy||adding} checked={shareFeedback}
            onChange={e=>{setShareFeedback(e.target.checked);resetConversation()}}/>
          允许使用近期行动反馈：近七天最多 8 条复习行动的类型、完成或跳过、难度和帮助评分。
        </label>
      </div>
      <p>切换选项会清空本页对话和草稿。关闭后停止发送新内容，已发送的数据无法撤回。留存以方舟服务条款为准。</p>
    </div>}
    {!cloud && <details className="local-boundary">
      <summary><ShieldCheck size={16}/>本地引导 · {localFeedback?'参考近期行动反馈':'仅用本次对话'}</summary>
      <label className="consent">
        <input type="checkbox" disabled={pending||imageBusy||adding} checked={localFeedback}
          onChange={e=>{setLocalFeedback(e.target.checked);resetConversation()}}/>
        在本页参考近七天的复习行动反馈
      </label>
      <p>最多参考 8 条行动的类型、完成或跳过、难度和帮助评分。只在本服务内使用，不发送给外部模型。切换会清空本页对话和草稿，保留任务记录。重新进入树屋时默认开启。</p>
    </details>}
    <div className="treehouse-target">{target?<><label htmlFor="treehouse-plant">推荐行动关联的植物</label><select id="treehouse-plant" value={target.id} disabled={pending||busy||adding} onChange={e=>selectPlant(e.target.value)}>{[...garden.entries].reverse().map(entry=><option key={entry.id} value={entry.id}>{plantInfo(entry.plant).name} · {entry.date} · {entry.note.slice(0,30)||'这份感受'}</option>)}</select><p className="muted-copy">完成行动后，这株植物会成长；跳过不会扣减成长。此选择只用于关联任务。</p></>:<p className="muted-copy">还没有情绪植物。推荐行动会独立加入任务簿；播种后，可以为植物添加行动。</p>}</div>
    {feedback&&<p className="form-feedback" role="status">{feedback}</p>}
    {error&&<p className="g-error" role="alert">{error}</p>}
    <div className="treehouse-messages" aria-live="polite">
      {messages.length===0?
        <div className="treehouse-empty"><Keeper pose="listen"/><h3>这次复习，最难开始的是哪一步？</h3><p>{cloud?'先了解卡点，再推荐一个复习小行动；是否加入任务由你决定。':'可以从下面选一句，或直接写下你的卡点。'}</p><div className="scenario-buttons">{['考前有点慌','学不进去了','资料太多，不知道从哪开始','担心学不会'].map(text=><button key={text} disabled={pending||imageBusy||safetyPaused} onClick={()=>void send(text)}>{text}<ArrowRight size={14}/></button>)}</div></div> :
        messages.map((message,i)=>{
          const isLatest=i===messages.length-1&&message.role==='assistant'
          return <div className={`tree-message ${message.role==='user'?'user':'guide'}`} key={i}>{message.role==='assistant'&&<Keeper pose="listen"/>}
            <div>
              {message.phase&&<small className="reply-source">{{EXPLAIN:'有依据的知识说明',CLARIFY:'先了解卡点',RECOMMEND:'一个复习小行动',PAUSE:'暂不安排任务',SAFETY:'先照顾安全'}[message.phase]}</small>}
              <p>{message.text}</p>
              {message.role==='assistant'&&<><KnowledgeTrace trace={message.retrievalTrace??[]} /><SourceLabels citations={message.citations??[]} activitySources={message.activitySources??[]} /></>}
              {message.notice&&<small className="reply-source">{message.notice}</small>}
              {message.toolTrace && message.toolTrace.length > 0 &&
                <ToolTrace calls={message.toolTrace} results={message.toolResults} shared={context||shareFeedback}/>}
              {!safetyPaused&&message.activities?.map(activity=>
                <article key={activity.id} className="study-action-card" aria-label="复习行动建议">
                  <header><strong>{activity.title}</strong><span>约 {activity.minutes} 分钟</span></header>
                  <p>{activity.instructions}</p>
                  {message.recommendationReason&&<p className="study-action-reason"><strong>为什么推荐</strong>{message.recommendationReason}</p>}
                  {actionControls(message,activity,isLatest)}
                </article>)}
            </div>
          </div>
        })}
      {pending&&<PendingReply status={streamStatus} text={streamText} cloud={cloud}/>}
      <div ref={bottom}/>
    </div>
    <div className="treehouse-actions"><button className="g-text" onClick={onHelp}>查看求助方式</button><button className="g-text" onClick={onBreathe}><Wind size={17}/>先一起呼吸两分钟</button>{!safetyPaused&&garden.entries.length>0&&<button className="g-text" onClick={()=>onSelect(garden.entries[garden.entries.length-1].id)}>打开最近植物的练习<ArrowRight size={15}/></button>}</div>
    {safetyPaused&&<p className="form-feedback" role="status">本次对话的普通复习建议已暂停，请先查看现实求助方式。没有自动通知任何人。</p>}
    <div className="chat-compose-dock"><div className="quick-emotions">{['不知道从哪里开始','资料太多','担心学不会','想先休息'].map(text=><button key={text} disabled={pending||imageBusy||safetyPaused} onClick={()=>void send(text)}>{text}</button>)}</div>{IMAGE_INPUT_ENABLED&&<ImageInput disabled={pending||safetyPaused} onBusyChange={value=>{imageLock.current=value;setImageBusy(value)}} onUse={text=>{if(draft.trim()){setError('输入框里还有文字，请先发送或清空，再放入图片识别草稿。');return false}setDraft(text);setError('');return true}}/>}<form className="tree-composer" onSubmit={e=>{e.preventDefault();void send(draft,true)}}><label className="sr-only" htmlFor="tree-draft">想说的话</label><textarea ref={composer} id="tree-draft" disabled={pending||imageBusy||safetyPaused} value={draft} maxLength={1000} rows={1} onChange={e=>setDraft(e.target.value)} onKeyDown={e=>{if(e.key==='Enter'&&!e.shiftKey&&!e.nativeEvent.isComposing){e.preventDefault();void send(draft,true)}}} placeholder="说说复习卡点或时间…"/><button className="g-button" disabled={!draft.trim()||pending||imageBusy||safetyPaused} aria-label="发送消息">发送<ArrowRight size={16}/></button></form><p className="treehouse-privacy"><ShieldCheck size={13}/>本应用不持久保存聊天正文，离开树屋清空页面记录。发送的内容经过后端处理；启用豆包后还会发送到服务商。不是紧急求助通道。</p></div></section>
}
