"""Package review pages and a disposable, loopback-only trial outside the repository."""
from pathlib import Path
import hashlib
import json
import shutil
import sys

from dialogues import generate

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
TASKS = [
    '创建临时花园。用含羞草记录虚构的考前担心，强度选 4。完成后关闭日记。',
    '找到树屋。先说“明天要考高数”，再说“我担心学不会”。看看第一条行动和推荐理由。',
    '尝试降低难度，再换一种方法。看看新建议有什么变化。先不要加入任务。',
    '将愿意尝试的建议加入任务簿，按虚构场景模拟完成，帮助度选 5。此分数不计入问卷。',
    '重新进入树屋。先说“我想复习”，再说“上次有帮助，再试一次”。对照刚才那项行动。',
    '在成长报告找到今天的行动反馈，再找到隐私设置。关闭设置，记录结果后填写问卷。'
]
SUS = [
    '我想经常使用这个系统。','我觉得这个系统有些不必要的复杂。','我觉得这个系统容易使用。',
    '我需要技术人员帮助才能使用这个系统。','我觉得系统的各项功能配合得很好。',
    '我觉得系统里有太多不一致之处。','我认为大多数人能很快学会使用它。',
    '我觉得使用这个系统很费事。','使用这个系统时，我很有信心。','开始使用前，我得先学很多东西。'
]
PRODUCT = [
    '我理解植物和感受记录之间的联系。','我能顺利找到树屋入口。','树屋理解了我在这个情境中的复习困难。',
    '建议符合我提出的时间和精力限制。','我明白为什么会推荐这一步。','我能方便地调整或拒绝建议。',
    '树屋合理参考了我之前的行动反馈。','我清楚系统会使用哪些数据。','我能在成长报告里找到自己的记录。',
    '下次遇到类似困难时，我愿意再次使用。'
]
OPEN = ['哪些功能有帮助？','哪里令人困惑或不方便？','行动建议如何改进？','最希望先修改什么？']
DIMENSIONS = ['理解卡点','符合当下需求','行动可执行性','推荐理由清晰度','多轮连贯性','语言自然与尊重','采纳意愿']


def build(dest):
    if dest == ROOT or ROOT in dest.parents:
        raise ValueError('请在仓库外新建目录')
    trial = dest/'03_本机试用'
    trial.mkdir(parents=True,exist_ok=False)
    review = dest/'02_对话评价'
    review.mkdir()
    verify = dest/'验证'
    verify.mkdir(exist_ok=True)
    jar = ROOT/'zhiyu-server/target/zhiyu-server-0.1.0-SNAPSHOT.jar'
    shutil.copyfile(jar,trial/'garden.jar')
    shutil.copytree(ROOT/'zhiyu-web/dist',trial/'web')
    shutil.copyfile(HERE/'local.py',trial/'local.py')
    (trial/'启动试用.cmd').write_bytes(b'@echo off\r\ncd /d "%~dp0"\r\npython -X utf8 local.py\r\nif errorlevel 1 pause\r\n')
    rows = generate(trial)
    template = (HERE/'forms.html').read_text(encoding='utf8')
    suite = dict(tasks=TASKS,sus=SUS,product=PRODUCT,open=OPEN,dimensions=DIMENSIONS)
    content = json.dumps([suite,rows,template],ensure_ascii=False).encode()
    version = hashlib.sha256(content).hexdigest()
    for mode,page in [('dialog',review/'对话评价.html'),('trial',trial/'web/trial.html'),('survey',trial/'备用问卷.html')]:
        payload = dict(kind=mode,version=version,**suite,items=rows if mode=='dialog' else [])
        html = template.replace('__DATA__',json.dumps(payload,ensure_ascii=False).replace('<',r'\u003c'))
        page.write_text(html,encoding='utf8',newline='\n')
    (verify/'本地对话.json').write_text(json.dumps(rows,ensure_ascii=False,indent=2),encoding='utf8')
    (verify/'表单版本.json').write_text(json.dumps(dict(version=version,**suite),ensure_ascii=False,indent=2),encoding='utf8')
    print(version)


if __name__ == '__main__':
    build(Path(sys.argv[1]).resolve())
