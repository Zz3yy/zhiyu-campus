"""Launch only the bundled loopback memory garden, never a pre-existing service."""
from contextlib import contextmanager
from pathlib import Path
from urllib.request import build_opener, ProxyHandler, Request
import json
import os
import shutil
import socket
import subprocess
import time

http = build_opener(ProxyHandler({}))


def request(base, path, method='GET', body=None, token=None):
    headers = {'Content-Type': 'application/json'}
    if token:
        headers['Authorization'] = 'Bearer ' + token
    data = json.dumps(body).encode() if body is not None else None
    with http.open(Request(base+'/api/garden'+path, data, headers, method=method), timeout=8) as resp:
        result = json.load(resp)
    if result.get('code') != 0:
        raise ValueError('Garden request failed: ' + path)
    return result.get('data')


@contextmanager
def garden(root):
    java = shutil.which('java')
    if not java:
        raise RuntimeError('请安装 Java 21 并检查 PATH。')
    with socket.socket() as sock:
        sock.bind(('127.0.0.1', 0))
        port = sock.getsockname()[1]
    base = f'http://127.0.0.1:{port}'
    env = {k:v for k,v in os.environ.items() if k.upper() in
           {'PATH','SYSTEMROOT','TEMP','TMP','HOME','USERPROFILE','LANG','JAVA_HOME'}}
    cmd = [java, '-jar', 'garden.jar', '--spring.profiles.active=memory',
           '--server.address=127.0.0.1', f'--server.port={port}',
           '--spring.config.location=classpath:/', '--spring.web.resources.static-locations=file:./web/',
           '--ai.doubao.api-key=', '--ai.doubao.model=', '--ai.vision.model=',
           '--ai.doubao.base-url=http://127.0.0.1:1', '--ai.service-url=http://127.0.0.1:1',
           '--logging.level.root=ERROR']
    process = subprocess.Popen(cmd, cwd=root, env=env)
    try:
        for _ in range(120):
            if process.poll() is not None:
                raise RuntimeError('启动失败，请确认 Java 版本及打包文件。')
            try:
                token = request(base, '/session', 'POST', {'accepted': True})['token']
            except OSError:
                time.sleep(.5)
                continue
            if request(base, '/chat/status', token=token)['configured'] is not False:
                raise RuntimeError('外部模型未关闭，终止试用。')
            if request(base, '', token=token)['storageMode'] != 'memory':
                raise RuntimeError('未处于内存模式。')
            request(base, '', 'DELETE', token=token)
            yield base
            return
        raise TimeoutError('本机服务未就绪。')
    finally:
        if process.poll() is None:
            process.terminate()
            try:
                process.wait(timeout=8)
            except subprocess.TimeoutExpired:
                process.kill()
                process.wait()


if __name__ == '__main__':
    with garden(Path(__file__).resolve().parent) as base:
        url = base + '/trial.html'
        print('仅在本机试用，每次启动限一名参与者。请使用新的隐私窗口打开', url, flush=True)
        input('完成导出或中途退出后，关闭本轮隐私窗口，在这里按回车清空内存并结束。')
