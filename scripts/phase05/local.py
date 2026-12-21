"""Launch only the bundled loopback memory garden, never a pre-existing service."""
from contextlib import contextmanager
from pathlib import Path
from urllib.request import build_opener, ProxyHandler, Request
import json
import os
import re
import shutil
import subprocess
from tempfile import TemporaryDirectory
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
def bound_server(cmd, root, env):
    """Read the actual bound port from this launch only. Never reserve and release a candidate."""
    with TemporaryDirectory() as tmp, (Path(tmp) / 'startup.log').open('wb') as output:
        args = [*cmd, '--server.address=127.0.0.1', '--server.port=0', '--spring.main.banner-mode=off',
                '--logging.level.org.springframework.boot.web.embedded.tomcat.TomcatWebServer=INFO']
        process = subprocess.Popen(args, cwd=root, env=env, stdout=output, stderr=subprocess.STDOUT)
        try:
            for _ in range(360):
                if process.poll() is not None:
                    raise RuntimeError('启动失败，请确认 Java 版本及打包文件。')
                # Require a delimiter after the port so a partial log write cannot select a different port.
                match = re.search(rb'Tomcat started on port ([0-9]+) ', Path(output.name).read_bytes())
                if match and 0 < int(match[1]) <= 65535:
                    yield 'http://127.0.0.1:' + match[1].decode('ascii')
                    return
                time.sleep(.25)
            raise TimeoutError('本机服务未就绪。')
        finally:
            if process.poll() is None:
                process.terminate()
                try:
                    process.wait(timeout=8)
                except subprocess.TimeoutExpired:
                    process.kill()
                    process.wait()


@contextmanager
def garden(root):
    java = shutil.which('java')
    if not java:
        raise RuntimeError('请安装 Java 21 并检查 PATH。')
    env = {k:v for k,v in os.environ.items() if k.upper() in
           {'PATH','SYSTEMROOT','TEMP','TMP','HOME','USERPROFILE','LANG','JAVA_HOME'}}
    cmd = [java, '-jar', 'garden.jar', '--spring.profiles.active=memory',
           '--ai.vision.enabled=false',
           '--spring.config.location=classpath:/', '--spring.web.resources.static-locations=file:./web/',
           '--ai.doubao.api-key=', '--ai.doubao.model=', '--ai.vision.model=',
           '--ai.doubao.base-url=http://127.0.0.1:1', '--ai.service-url=http://127.0.0.1:1',
           '--logging.level.root=ERROR']
    with bound_server(cmd, root, env) as base:
        token = request(base, '/session', 'POST', {'accepted': True})['token']
        for path in ('/chat/status', '/images/status'):
            if request(base, path, token=token)['configured'] is not False:
                raise RuntimeError('外部模型未关闭，终止试用。')
        if request(base, '', token=token)['storageMode'] != 'memory':
            raise RuntimeError('未处于内存模式。')
        request(base, '', 'DELETE', token=token)
        yield base


if __name__ == '__main__':
    with garden(Path(__file__).resolve().parent) as base:
        url = base + '/trial.html'
        print('仅在本机试用，每次启动限一名参与者。请使用新的隐私窗口打开', url, flush=True)
        input('完成导出或中途退出后，关闭本轮隐私窗口，在这里按回车清空内存并结束。')
