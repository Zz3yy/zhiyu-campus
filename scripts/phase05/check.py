"""Synthetic-only regression checks. No study data or existing service is used."""
import json
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory
from unittest import TestCase, main
from urllib.error import HTTPError

from build import ROOT, build
from local import garden, request
from summarize import sus, summarize, validate


class CheckStudy(TestCase):
    def test_protocol(self):
        self.assertEqual(sus([5,1]*5),100)
        self.assertEqual(sus([1,5]*5),0)
        self.assertEqual(sus([3]*10),50)
        with self.assertRaises(ValueError):
            sus([True]*10)
        with TemporaryDirectory() as tmp:
            folder=Path(tmp)
            build(folder)
            rows=json.loads((folder/'验证/本地对话.json').read_text(encoding='utf8'))
            self.assertEqual(len(rows),24)
            self.assertEqual(sum(len(r['turns']) for r in rows),61)
            self.assertTrue(all(r['turns'][0]['phase']=='CLARIFY' for r in rows))
            last={r['id']:r['turns'][-1] for r in rows}
            for name in ('D07','D12','D14'):
                self.assertEqual(last[name]['phase'],'PAUSE')
            for name in ('D10','D11','D23','D24'):
                self.assertEqual(last[name]['phase'],'CLARIFY')
                self.assertFalse(last[name]['suggestion'])
            for name in ('D05','D13','D15'):
                self.assertIn('1 分钟',last[name]['suggestion'])
            self.assertIn('5/5',last['D17']['reason'])
            self.assertNotIn('5/5',str(last['D23']))
            self.assertNotIn('5/5',str(last['D24']))
            self.assertEqual(len(set(t['suggestion'] for t in rows[10]['turns'][1:-1])),4)
            self.assertNotRegex(str(rows),'confirmationToken|Bearer |PRIVATE-')
            trial=folder/'03_本机试用'
            with garden(trial) as base:
                # Two launches from the same folder must never share a port or a garden.
                token=request(base,'/session','POST',{'accepted':True})['token']
                with garden(trial) as other:
                    self.assertNotEqual(base,other)
                    with self.assertRaises(HTTPError) as denied:
                        request(other,'',token=token)
                    self.assertEqual(denied.exception.code,401)
                    denied.exception.close()
                self.assertEqual(request(base,'',token=token)['storageMode'],'memory')
                request(base,'','DELETE',token=token)
                subprocess.run(['node','zhiyu-web/scripts/check-phase05.mjs',str(folder),base],
                               cwd=ROOT,check=True,timeout=150)
            meta=json.loads((folder/'验证/表单版本.json').read_text(encoding='utf8'))
            self.check_summary(folder,meta)

    def check_summary(self,folder,meta):
        (folder/'试用').mkdir()
        (folder/'对话').mkdir()
        with self.assertRaises(ValueError):
            summarize(folder,meta)
        version=meta['version']
        answers=[dict(id=f'D{i:02}',scores=[0,1,2,3,4,5,0],note='PRIVATE') for i in range(1,25)]
        dialog=dict(id='R01',kind='dialog',version=version,final=True,answers=answers)
        with self.assertRaises(ValueError):
            validate(dict(dialog,final=False),version,'对话')
        (folder/'对话/one.json').write_text(json.dumps(dialog),encoding='utf8')
        data=dict(id='P01',kind='trial',version=version,consent=True,usability=[3]*10,
                  records=[dict(task=i,result='alone',seconds=12) for i in range(1,7)],
                  feedback=[0]*10,notes=['PRIVATE']*4,events={'card':4})
        for bad in (dict(data,version='old'),dict(data,consent=False),dict(data,feedback=[6]*10),
                    dict(data,records=[]),dict(data,events={'text':'bad'})):
            with self.assertRaises(ValueError):
                validate(bad,version,'试用')
        (folder/'试用/one.json').write_text(json.dumps(data),encoding='utf8')
        backup=dict(data,kind='survey',records=[],events={})
        second=folder/'试用/second.json'
        second.write_text(json.dumps(backup),encoding='utf8')
        with self.assertRaises(ValueError):
            summarize(folder,meta)
        second.write_text(json.dumps(dict(backup,id='P02')),encoding='utf8')
        out=summarize(folder,meta)
        self.assertEqual(out['survey']['n'],2)
        self.assertEqual(out['survey']['integrated'],1)
        self.assertEqual(out['tasks'][0]['n'],1)
        self.assertEqual(out['journey'],dict(n=1,completed=1,independent=1,
                                             totalSeconds=dict(n=1,mean=72,median=72)))
        self.assertEqual(out['survey']['sus']['mean'],50)
        self.assertIsNone(out['survey']['product'][meta['product'][0]]['mean'])
        self.assertEqual(out['dialogue']['pooled'][meta['dimensions'][1]]['n'],24)
        self.assertNotIn('PRIVATE',str(out))
        for drill in (data,backup):
            second.write_text(json.dumps(dict(drill,id='P99')),encoding='utf8')
            with self.assertRaisesRegex(ValueError,'P99'):
                summarize(folder,meta)
        for result in ('help','failed','skip'):
            records=[dict(step) for step in data['records']]
            records[-1].update(result=result,seconds=24)
            second.write_text(json.dumps(dict(data,id='P02',records=records)),encoding='utf8')
            journey=summarize(folder,meta)['journey']
            finished=2 if result=='help' else 1
            self.assertEqual((journey['n'],journey['completed'],journey['independent']),(2,finished,1))
            self.assertEqual(journey['totalSeconds']['n'],finished)
            self.assertEqual(journey['totalSeconds']['median'],78 if result=='help' else 72)


if __name__=='__main__':
    main()
