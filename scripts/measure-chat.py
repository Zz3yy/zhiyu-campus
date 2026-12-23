"""Offline, loopback-only SSE measurements against an isolated memory server and scripted provider."""
import argparse
import json
import os
import re
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
import statistics
import subprocess
import tempfile
import threading
import time
import urllib.request

ROOT = Path(__file__).resolve().parents[1]
DEFAULT_JAR = ROOT / 'zhiyu-server/target/zhiyu-server-0.1.0-SNAPSHOT.jar'
HTTP = urllib.request.build_opener(urllib.request.ProxyHandler({}))
LOOPBACK = '127.0.0.1'
DELAY = 0.25
TIMEOUT_MS = 1000


def encode(value):
    return json.dumps(value, ensure_ascii=False).encode()


def response(payload, case):
    offered = {t['function']['name'] for t in payload.get('tools', [])}
    used = sum(m['role'] == 'tool' for m in payload['messages'])
    reply = dict(reply='听起来资料有些多。你最想先弄清楚的是哪一门课的复习范围？',
                 phase='CLARIFY', needHelp=False, activityIds=[])
    calls = []
    if case == 'clarify' and not used and 'query_garden_state' in offered:
        calls = [('query_garden_state', {'scope': 'both'})]
    if case == 'recommend':
        steps = [('search_knowledge_base', {'query': '复习启动 打开资料'}),
                 ('search_activities', {'blocker': 'START'}),
                 ('propose_action', {'activityId': 'exam_open', 'reason': '先从打开资料开始。'})]
        proposal = next(t['function'] for t in payload['tools'] if t['function']['name'] == 'propose_action')
        if 'reply' in proposal['parameters']['properties']:
            steps[2][1].update(reply='先把范围缩小一点，打开一份资料就可以停下来。',
                               needHelp=False, citationId='activity-exam_open')
        calls = steps[used:used + 1]
        reply.update(phase='RECOMMEND', reply='先把范围缩小一点，打开一份资料就可以停下来。',
                     activityIds=['exam_open'], citationIds=['activity-exam_open'])
    if calls:
        name, args = calls[0]
        if name not in offered:
            raise ValueError('required study tool missing')
        return {'finish_reason': 'tool_calls', 'message': {'content': '', 'tool_calls': [
            {'type': 'function', 'id': str(used), 'function': {'name': name, 'arguments': json.dumps(args)}}]}}
    return {'finish_reason': 'stop', 'message': {'content': json.dumps(reply)}}


class Provider(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_POST(self):
        size = int(self.headers['Content-Length'])
        payload = json.loads(self.rfile.read(size))
        self.server.request_bytes += size
        case = self.server.case
        self.server.calls += 1
        body = encode({'choices': [response(payload, case)]})
        time.sleep(TIMEOUT_MS / 1000 + 0.5 if case == 'timeout' else DELAY)
        try:
            self.send_response(200)
            self.send_header('Content-Type', 'application/json')
            self.send_header('Content-Length', str(len(body)))
            self.end_headers()
            self.wfile.write(body)
        except ConnectionError:
            if case != 'timeout':
                raise


def measure(base, provider, case):
    provider.case, provider.calls, provider.request_bytes = case, 0, 0
    headers = {'Content-Type': 'application/json'}

    def request(path='', body=None, method=None):
        data = encode(body) if body is not None else None
        return HTTP.open(urllib.request.Request(base + '/api/garden' + path, data, headers, method=method), timeout=10)

    with request('/session', {'accepted': True}) as res:
        headers['Authorization'] = 'Bearer ' + json.load(res)['data']['token']
    try:
        msg = dict(text='考试资料太多', history=[], cloudConsent=True,
                   includeGardenContext=False, includeActionFeedback=False)
        if case == 'recommend':
            msg.update(text='只打开一份复习资料', history=[dict(role='user', text='资料太多')])
        start = time.perf_counter()
        first = done = result = None
        chunks = []
        event = ''
        with request('/chat/stream', msg) as res:
            for line in res:
                if line.startswith(b'event:'):
                    event = line[6:].decode().strip()
                elif line.startswith(b'data:'):
                    ms = (time.perf_counter() - start) * 1000
                    if event == 'delta':
                        if first is None:
                            first = ms
                        chunks.append(json.loads(line[5:])['text'])
                    if event == 'complete':
                        done, result = ms, json.loads(line[5:])
        if first is None or result is None or first > done:
            raise RuntimeError('missing or unordered stream events')
        if ''.join(chunks) != result['text']:
            raise RuntimeError('streamed text differs from validated reply')
        expected = 'fallback' if case == 'timeout' else 'doubao'
        if result['source'] != expected or result['phase'] != ('RECOMMEND' if case == 'recommend' else 'CLARIFY'):
            raise RuntimeError(f'{case}: unexpected {result["source"]} / {result["phase"]}')
        if case == 'timeout' and ('超时' not in result['notice'] or provider.calls != 1):
            raise RuntimeError('timeout did not fall back after one attempt')
        if case == 'recommend' and (not result['confirmationToken'] or not result['citations']):
            raise RuntimeError('missing proposal evidence')
        with request() as res:
            snapshot = json.load(res)['data']
            if snapshot['storageMode'] != 'memory' or snapshot['garden']['tasks']:
                raise RuntimeError('unexpected storage or task creation')
        return provider.calls, round(first, 1), round(done, 1), provider.request_bytes
    finally:
        request(method='DELETE').close()


def run(jar, count):
    with ThreadingHTTPServer((LOOPBACK, 0), Provider) as provider, tempfile.TemporaryDirectory() as tmp:
        threading.Thread(target=provider.serve_forever, daemon=True).start()
        # Let Tomcat allocate its own port. Read only its startup line, never a live service.
        cmd = ['java', '-jar', str(jar.resolve(strict=True)), '--spring.profiles.active=memory',
               '--server.address=127.0.0.1', '--server.port=0', '--spring.output.ansi.enabled=never',
               '--ai.doubao.api-key=offline-fixture', '--ai.doubao.model=offline-fixture',
               f'--ai.doubao.base-url=http://{LOOPBACK}:{provider.server_port}',
               f'--ai.doubao.request-timeout-ms={TIMEOUT_MS}']
        env = {k: v for k, v in os.environ.items() if not k.upper().startswith(('ARK_', 'AI_', 'SPRING_'))}
        log = Path(tmp) / 'boot.log'
        with log.open('wb') as out:
            app = subprocess.Popen(cmd, cwd=tmp, env=env, stdout=out, stderr=subprocess.STDOUT)
        try:
            for _ in range(300):
                lines = log.read_text(encoding='utf-8', errors='replace').splitlines()
                ports = [s.split('Tomcat started on port ')[1].split()[0] for s in lines if 'Tomcat started on port ' in s]
                if ports:
                    break
                if app.poll() is not None:
                    raise RuntimeError('test server stopped during startup')
                time.sleep(0.1)
            else:
                raise TimeoutError('test server startup')
            base = f'http://{LOOPBACK}:{int(ports[-1])}'
            for case in ('clarify', 'recommend', 'timeout'):
                measure(base, provider, case)
                rows = [measure(base, provider, case) for _ in range(count)]
                print(case, 'median(calls, firstMs, completeMs, requestBytes)', [statistics.median(c) for c in zip(*rows)], rows)
                stats = [dict(re.findall(r'(\w+)=(\d+)', line))
                         for line in log.read_text(encoding='utf-8', errors='replace').splitlines()
                         if 'Chat stream completed phase=' in line]
                if stats:  # Older builds have no stage timings.
                    fields = ('modelCalls', 'modelMs', 'searches', 'retrievalMs', 'tools', 'toolOverheadMs',
                              'validationMs', 'queueMs', 'firstDeltaMs', 'totalMs')
                    print('server medians', {k: statistics.median(int(row[k]) for row in stats[-count:]) for k in fields})
        finally:
            app.terminate()
            try:
                app.wait(timeout=5)
            except subprocess.TimeoutExpired:
                app.kill()
                app.wait()
            provider.shutdown()


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--jar', type=Path, default=DEFAULT_JAR)
    parser.add_argument('--count', type=int, default=5, choices=range(1, 51))
    args = parser.parse_args()
    run(args.jar, args.count)
