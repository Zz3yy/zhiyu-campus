# Requires PowerShell 7 and the locally built JAR and web bundle.
# Run from a private interactive terminal. Never put provider credentials in arguments.
[CmdletBinding()]
param([switch] $Offline, [switch] $Database, [ValidateRange(1024, 65535)][int] $Port = 18543)
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$jar = Join-Path $root 'zhiyu-server/target/zhiyu-server-0.1.0-SNAPSHOT.jar'
if (!(Test-Path -LiteralPath $jar) -or !(Test-Path -LiteralPath (Join-Path $root 'zhiyu-web/dist/index.html'))) {
    throw '请先在项目根目录运行 mvn -f zhiyu-server/pom.xml package 和 pnpm --dir zhiyu-web build。'
}
if ($Database -and !$PSBoundParameters.ContainsKey('Port')) { $Port = 8080 }
if ([Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners().Port -contains $Port) {
    throw "端口 $Port 已被占用，请检查服务或用 -Port 指定另一个端口。"
}
$profileName = if ($Database) { 'local' } else { 'memory' }
if ($Database) {
    & docker compose -f (Join-Path $root 'deploy/docker-compose.yml') up -d --wait --wait-timeout 120 postgres redis
    if ($LASTEXITCODE -ne 0) { throw '本机 PostgreSQL 或 Redis 未就绪，请检查 Docker Desktop。' }
}
$launch = [System.Diagnostics.ProcessStartInfo]::new()
$launch.FileName = (Get-Command java -CommandType Application -ErrorAction Stop | Select-Object -First 1).Source
$launch.WorkingDirectory = $root
$launch.UseShellExecute = $false
foreach ($arg in @('-jar', $jar, "--spring.profiles.active=$profileName", '--server.address=127.0.0.1',
    "--server.port=$Port", '--spring.web.resources.static-locations=file:./zhiyu-web/dist/',
    '--ai.doubao.base-url=https://ark.cn-beijing.volces.com/api/v3')) {
    $launch.ArgumentList.Add($arg)
}
if ($Database) {
    $launch.ArgumentList.Add('--spring.datasource.url=jdbc:postgresql://127.0.0.1:5432/zhiyu')
    $launch.ArgumentList.Add('--spring.data.redis.host=127.0.0.1')
    $launch.ArgumentList.Add('--spring.data.redis.port=6379')
    $launch.ArgumentList.Add('--ai.service-url=http://127.0.0.1:8000')
}
$launch.Environment['AI_DOUBAO_API_KEY'] = ''
$launch.Environment['AI_DOUBAO_MODEL'] = ''
$launch.Environment['ARK_API_KEY'] = ''
$launch.Environment['ARK_MODEL'] = ''
$secret = $null
try {
    if (!$Offline) {
        $mode = if ($Database) { 'PostgreSQL 持久化版' } else { '内存预览' }
        Write-Host "知愈校园 | 豆包 $mode" -ForegroundColor Green
        Write-Host '两项均为隐藏输入，每项填完按回车。仅传给本次 Java 服务，不写入项目。'
        Write-Host '启动不会请求模型。进入树屋勾选使用豆包并发送消息后，方舟可能按量计费。'
        $secret = Read-Host '1/2  方舟 API Key' -AsSecureString
        if (!$secret.Length) { throw '已取消启动。' }
        $model = (Read-Host '2/2  方舟模型 ID 或接入点 ID' -MaskInput).Trim()
        if (!$model) { throw '未填写模型 ID，已取消启动。' }
        $launch.Environment['AI_DOUBAO_MODEL'] = $model
        $launch.Environment['AI_DOUBAO_API_KEY'] = [System.Net.NetworkCredential]::new('', $secret).Password.Trim()
    }
    $server = [System.Diagnostics.Process]::Start($launch)
} finally {
    $launch.Environment.Clear()
    if ($null -ne $secret) { $secret.Dispose() }
    $model = $null
}
Write-Host "正在启动 http://127.0.0.1:$Port/  请保持窗口打开，按 Ctrl+C 停止。"
if ($Database) { Write-Host '花园保存在本机 PostgreSQL 数据卷中。请使用同一浏览器和地址访问。' }
else { Write-Host '重启会清空本次内存花园。' }
$server.WaitForExit()
if ($server.ExitCode -ne 0) { throw '服务已停止，请检查端口是否占用、JDK 版本是否为 21。' }
