"""Strict offline summary of trial and local dialogue responses. No raw text in output."""
import json
import math
import re
from collections import Counter
from pathlib import Path
from statistics import mean, median
import sys

EVENTS = {'turn', 'card', 'alert', 'confirmClick', 'reportNav', 'alternative', 'easier', 'dismiss'}
RESULTS = ('alone','help','failed','skip')


def require(ok, message):
    if not ok:
        raise ValueError(message)


def scales(values, length, lower=0):
    require(isinstance(values,list) and len(values)==length and
            all(type(x) is int and lower<=x<=5 for x in values), '评分缺失或越界')


def sus(scores):
    scales(scores,10,1)
    return sum(v-1 if i%2==0 else 5-v for i,v in enumerate(scores))*2.5


def validate(data, version, group):
    require(data['version']==version,'版本错误')
    key=data['id']
    common={'kind','version','id'}
    if group=='对话':
        require(re.fullmatch(r'R(?!00)\d{2}',key) and data['kind']=='dialog','代号或类型错误')
        require(set(data)==common|{'answers','final'} and data['final'] is True,'草稿或多余字段')
        require(len(data['answers'])==24,'对话数量不完整')
        for i,row in enumerate(data['answers'],1):
            require(set(row)=={'id','scores','note'} and row['id']==f'D{i:02}','对话题号错误')
            scales(row['scores'],7)
            require(isinstance(row['note'],str) and len(row['note'])<=300,'备注格式错误')
    else:
        require(re.fullmatch(r'P(?!00)\d{2}',key) and data['kind'] in ('trial','survey'),'编号或类型错误')
        require(set(data)==common|{'consent','usability','feedback','notes','records','events'} and
                data['consent'] is True,'缺少同意或有多余字段')
        sus(data['usability'])
        scales(data['feedback'],10)
        require(isinstance(data['notes'],list) and len(data['notes'])==4 and
                all(isinstance(v,str) and len(v)<=300 for v in data['notes']),'意见格式错误')
        require(isinstance(data['records'],list) and len(data['records'])==(6 if data['kind']=='trial' else 0),'任务数量错误')
        for i,row in enumerate(data['records'],1):
            require(set(row)=={'task','result','seconds'} and row['task']==i and row['result'] in RESULTS,'任务结果错误')
            t=row['seconds']
            require(type(t) in (int,float) and math.isfinite(t) and t>=0,'任务耗时错误')
        require(isinstance(data['events'],dict) and set(data['events'])<=EVENTS and
                all(type(v) is int and v>=0 for v in data['events'].values()),'事件格式错误')
        require(data['kind']=='trial' or not data['events'],'备用问卷不能携带行为事件')


def describe(values):
    return dict(n=len(values),mean=round(mean(values),3) if values else None,
                median=median(values) if values else None)


def ratings(rows,names):
    output={}
    for i,label in enumerate(names):
        scores=[r[i] for r in rows]
        output[label]=dict(**describe([v for v in scores if v]),na=scores.count(0),
                           distribution=[scores.count(s) for s in range(1,6)])
    return output


def summarize(root,meta):
    groups={'对话':[],'试用':[]}
    for name,rows in groups.items():
        seen=set()
        for path in sorted((root/name).glob('*.json')):
            try:
                data=json.loads(path.read_text(encoding='utf8'))
                validate(data,meta['version'],name)
                require(data['id']!='P99','P99 为内部演练编号，请移出计分目录')
                require(data['id'] not in seen,'重复编号')
                seen.add(data['id'])
                rows.append(data)
            except (ValueError,TypeError,KeyError,AttributeError) as error:
                raise ValueError(f'{path.name} 无法纳入。{error}') from error
    require(any(groups.values()),'暂无正式问卷或对话终稿，未生成统计')
    output={'version':meta['version']}
    if groups['对话']:
        answers=[r['answers'] for r in groups['对话']]
        output['dialogue']={'reviewers':len(answers),
            'pooled':ratings([a['scores'] for row in answers for a in row],meta['dimensions']),
            'perCase':{case[0]['id']:ratings([v['scores'] for v in case],meta['dimensions'])
                       for case in zip(*answers)}}
    trials=[r for r in groups['试用'] if r['kind']=='trial']
    if groups['试用']:
        output['survey']=dict(n=len(groups['试用']),integrated=len(trials),
            sus=describe([sus(r['usability']) for r in groups['试用']]),
            product=ratings([r['feedback'] for r in groups['试用']],meta['product']))
    if trials:
        completed=[r for r in trials if all(step['result'] in ('alone','help') for step in r['records'])]
        output['journey']=dict(n=len(trials), completed=len(completed),
            independent=sum(all(step['result']=='alone' for step in r['records']) for r in completed),
            totalSeconds=describe([sum(step['seconds'] for step in r['records']) for r in completed]))
        output['events']={k:sum(r['events'].get(k,0) for r in trials) for k in sorted(EVENTS)}
        output['tasks']=[]
        output['reviewTiming']=[]
        for i in range(6):
            rows=[r['records'][i] for r in trials]
            counts=Counter(r['result'] for r in rows)
            output['tasks'].append(dict(task=i+1,n=len(rows),counts={k:counts[k] for k in RESULTS},
                completion=(counts['alone']+counts['help'])/len(rows),independent=counts['alone']/len(rows),
                completedSeconds=describe([r['seconds'] for r in rows if r['result'] in ('alone','help')])))
            output['reviewTiming'] += [(trial['id'],i+1) for trial,r in zip(trials,rows)
                                        if r['result']!='skip' and not 1<=r['seconds']<=1800]
    return output


if __name__=='__main__':
    folder=Path(sys.argv[1]).resolve() if len(sys.argv)>1 else Path(__file__).resolve().parent
    meta=json.loads((folder/'验证/表单版本.json').read_text(encoding='utf8'))
    result=summarize(folder/'04_仅放正式回收文件',meta)
    from datetime import datetime
    path=folder/('本机汇总-'+datetime.now().strftime('%Y%m%d-%H%M%S')+'.json')
    with path.open('x',encoding='utf8') as f:
        json.dump(result,f,ensure_ascii=False,indent=2,allow_nan=False)
    print(path)
