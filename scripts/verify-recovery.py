"""Exercise the packaged application and backup.sh only inside a disposable database."""
from contextlib import contextmanager
import os
from pathlib import Path
import re
import secrets
import subprocess
import tempfile
from phase05.local import bound_server, request

ROOT = Path(__file__).resolve().parents[1]
JAR = ROOT / 'zhiyu-server/target/zhiyu-server-0.1.0-SNAPSHOT.jar'


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


@contextmanager
def database():
    password = secrets.token_hex(24)
    cid = subprocess.check_output([
        'docker', 'run', '--rm', '-d', '-p', '127.0.0.1::5432', '-e', 'POSTGRES_DB=zhiyu',
        '-e', 'POSTGRES_PASSWORD', 'pgvector/pgvector:pg16'
    ], env=dict(os.environ, POSTGRES_PASSWORD=password), text=True).strip()
    require(re.fullmatch('[0-9a-f]{64}', cid), 'Unexpected Docker container id')
    try:
        def shell(script):
            return subprocess.check_output(['docker', 'exec', '-i', cid, 'bash', '-seu'],
                                           input=script.encode(), timeout=60).decode().strip()

        shell('for i in {1..60}; do pg_isready -h 127.0.0.1 -U postgres -q && exit 0; sleep .5; done; exit 1')
        addr = subprocess.check_output(['docker', 'port', cid, '5432/tcp'], text=True).strip()
        require(re.fullmatch(r'127\.0\.0\.1:\d+', addr), 'Expected a single loopback database binding')
        yield shell, addr, password
    finally:
        subprocess.run(['docker', 'stop', '-t', '3', cid], check=True, timeout=30, stdout=subprocess.DEVNULL)


@contextmanager
def server(addr, password, name, target='latest'):
    env = {k: v for k, v in os.environ.items() if k.upper() in
           {'PATH', 'SYSTEMROOT', 'TEMP', 'TMP', 'HOME', 'USERPROFILE', 'LANG', 'JAVA_HOME'}}
    env.update(POSTGRES_USER='postgres', POSTGRES_PASSWORD=password)
    cmd = ['java', '-jar', str(JAR), '--logging.level.root=ERROR',
           '--spring.config.location=classpath:/', '--spring.flyway.target=' + target,
           f'--spring.datasource.url=jdbc:postgresql://{addr}/{name}',
           '--ai.doubao.api-key=', '--ai.doubao.model=', '--ai.vision.model=',
           '--ai.doubao.base-url=http://127.0.0.1:1', '--ai.service-url=http://127.0.0.1:1']
    with tempfile.TemporaryDirectory() as tmp, bound_server(cmd, tmp, env) as base:
        def api(path='', token=None, data=None, method=None):
            return request(base, path, method or ('POST' if data is not None else 'GET'), data, token)
        yield api


RESTORE = r"""
set -o pipefail
cd /var/backups/zhiyu
files=(garden-*.dump)
test "${#files[@]}" -eq 1
dump=${files[0]}
test -s "$dump"
test "$(stat -c %a "$dump")" = 600
test "$(stat -c %a .)" = 700
test ! -e "$dump.partial"
pg_restore --list "$dump" > /dev/null
createdb -U postgres rejected
head -c "$(( $(stat -c %s "$dump") / 2 ))" "$dump" > truncated.dump
if pg_restore -U postgres -d rejected --single-transaction --exit-on-error truncated.dump 2> restore.err; then
    echo 'Damaged backup unexpectedly restored' >&2
    exit 1
fi
test "$(psql -XAt -U postgres -d rejected -c "select count(*) from pg_tables where schemaname='public'")" = 0
createdb -U postgres restored
pg_restore -U postgres -d restored --single-transaction --exit-on-error "$dump"
"""


def run():
    require(JAR.is_file(), 'Run Maven package first')
    with database() as (shell, addr, password):
        def sql(name, query):
            return shell(f'psql -XAt -U postgres -d {name} -v ON_ERROR_STOP=1 <<\'SQL\'\n{query}\nSQL\n')

        def versions(name):
            return sql(name, "select string_agg(version, ',' order by installed_rank) "
                             "from flyway_schema_history where success")

        with server(addr, password, 'zhiyu', '2') as api:
            require(versions('zhiyu') == '1,2', 'Expected schema V2')
            session = api('/session', data={'accepted': True})
            require(session['storageMode'] == 'postgres', 'Expected persistent garden')
            token = session['token']
            seed = dict(requestId='recovery-1', plant='mimosa', intensity=4, note='合成记录', timezone='Asia/Shanghai')
            entry = api('/entries', token, seed)['entries'][0]
            task = api('/tasks', token, dict(entryId=entry['id'], activityId='exam_open'))['tasks'][0]
            api('/tasks/' + task['id'], token, dict(status='DONE', helpfulScore=5), 'PUT')
            original = api(token=token)['garden']
            require(original['tasks'][0]['helpfulScore'] == 5, 'Missing feedback before migration')
        print('V2: persisted consent, entry, linked task and feedback', flush=True)
        with server(addr, password, 'zhiyu') as api:
            require(versions('zhiyu') == '1,2,3,4', 'Unexpected migration history')
            require(api(token=token)['garden'] == original, 'Garden changed during upgrade')
            require(not api('/chat/status', token)['configured'], 'Cloud model must be disabled')
            require(not api('/images/status', token)['configured'], 'Vision model must be disabled')
        print('V4: migration retained the complete garden', flush=True)
        sql('zhiyu', """insert into garden_knowledge_documents
            (id,content_hash,title,content,source,boundary,version,review_status,embedding_model,embedding,scenes)
            values ('fixture','sample','合成标题','合成内容','local','test','1','PENDING','test',
                    array_fill(1::real, array[256])::vector, array['dormitory'])""")
        shell((ROOT / 'deploy/backup.sh').read_text(encoding='utf8'))
        shell(RESTORE)
        require(versions('restored') == '1,2,3,4', 'Missing restored migrations')
        require(sql('restored', """select count(*) from garden_knowledge_documents where id='fixture'
                    and vector_dims(embedding)=256 and embedding=array_fill(1::real,array[256])::vector
                    and scenes=array['dormitory'] and review_status='PENDING'""") == '1', 'Missing vector data')
        print('Backup: restrictive permissions, rejected truncation, restored Flyway history and vector', flush=True)
        with server(addr, password, 'restored') as api:
            require(api(token=token)['garden'] == original, 'Restored state differs')
            reply = api('/chat', token, dict(text='我想开始复习', cloudConsent=True, history=[]))
            require(reply['source'] == 'fallback' and reply['text'] and '未启用外部模型' in reply['notice'],
                    'No local guidance when the provider is unavailable')
            require(api(token=token)['garden'] == original, 'Fallback changed saved state')
            require(api('/entries', token, seed) == original, 'Duplicate retry after recovery')
            api('/tasks', token, dict(title='恢复后写入'))
            require(len(api(token=token)['garden']['tasks']) == 2, 'Restored garden is not writable')
        require(sql('zhiyu', "select json_array_length(state_json::json->'tasks') from garden_spaces") == '1',
                'Source database changed')
        print('Restored API: original session, exact data, local fallback, idempotent retry and isolated write passed')


if __name__ == '__main__':
    run()
