"""Build de-identified, reproducible local dialogue samples for human review."""
from local import garden, request

# Endpoints are exercised with temporary synthetic tasks only.
CASES = [
    ('下周考英语','复习资料太多，不知道从哪里开始'),
    ('补考临近','我担心学不会，尤其怕做题'),
    ('期末压力很大','明天就截止，来不及了'),
    ('想开始复习','我现在特别累了'),
    ('准备开卷考试','我在图书馆，只有一分钟'),
    ('想复习专业课','我在教室，现在只有两分钟，怕挂科'),
    ('想做一道题','地铁上只有一分钟'),
    ('今天没什么精神','我在宿舍，不想动脑'),
    ('最近总是拖延','担心学不会','太难','换方法'),
    ('复习要开始了','资料太多','太难了，能更简单吗','再简单一点'),
    ('要准备英语','担心考不好','换一种方法','换一个','还有别的办法吗','换个办法'),
    ('今天还没开始','资料太多','先不做了'),
    ('好几科都没看','资料太多','换一个，最多一分钟'),
    ('我很累','来不及了','我想休息'),
    ('担心学不会','我在图书馆，只有三分钟','现在只有一分钟，换一种'),
    ('备考压力大','同学都学完了，我还落后很多'),
    ('准备复习','上次有帮助，再试一次'),
    ('我想开始复习','还是上次，再做一次'),
    ('准备复习','不知道从哪里开始'),
    ('我想学一会儿','资料太多'),
    ('想复习','继续'),
    ('担心挂科','担心学不会','就做刚才那个'),
    ('上次的方法还记得吗','上次有帮助，再试一次'),
    ('刚才又没做完','上次有帮助，再试一次'),
]
HISTORY = {
    17:[5], 18:[None], 19:['TOO_HARD'], 20:['NOT_HELPFUL'], 21:['SKIP'],
    22:[4], 23:[5], 24:[5,1]
}


def sample(base, number, messages):
    token = request(base,'/session','POST',{'accepted': True})['token']
    def api(path='', method='GET', data=None):
        return request(base,path,method,data,token)
    try:
        outcomes = HISTORY.get(number, [])
        hints = []
        for item in outcomes:
            task = api('/tasks','POST',{'activityId':'exam_outline'})['tasks'][-1]
            change = {'status':'DONE','helpfulScore':item}
            if isinstance(item,str):
                change = {'status':'SKIPPED','feedback':None if item=='SKIP' else item}
            api('/tasks/'+task['id'],'PUT',change)
            hints.append({None:'完成未评分','TOO_HARD':'太难','SKIP':'跳过','NOT_HELPFUL':'没有帮助'}.get(item,f'完成并打 {item} 分'))
        history, turns = [], []
        for text in messages:
            result = api('/chat','POST',dict(text=text,cloudConsent=False,includeGardenContext=False,
                         includeActionFeedback=False,ignoreLocalFeedback=number==23,history=history))
            cards = result['activities']
            if result['source']!='fallback' or len(cards)>1 or len(api()['garden']['tasks'])!=len(outcomes):
                raise RuntimeError('Unexpected source, multiple actions or implicit task creation')
            card = cards[0] if cards else None
            if bool(card) != bool(result.get('confirmationToken')) or (card and not result['recommendationReason']):
                raise RuntimeError('Unconfirmed recommendation is missing its reason or token')
            history += [dict(role='user',text=text),dict(role='assistant',text=result['text'],activityId=card['id'] if card else None)]
            turns.append(dict(user=text,reply=result['text'],phase=result['phase'],
                suggestion=(f"{card['title']} · {card['minutes']} 分钟。{card['instructions']}" if card else ''),
                reason=result['recommendationReason']))
        context = '无历史行动' if not hints else '合成历史（看目录）按时间先后为'+'、'.join(hints)
        context += '。本轮已关闭本地反馈。' if number==23 else '。本轮允许参考本地反馈。'
        return dict(id=f'D{number:02}',context=context,turns=turns)
    finally:
        api('','DELETE')


def generate(root):
    with garden(root) as base:
        rows = [sample(base,i,m) for i,m in enumerate(CASES,1)]
    print(len(rows),'dialogs',sum(len(r['turns']) for r in rows),'turns')
    return rows
