# JeecgBoot 一键启动脚本：后端 + 前端
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$backendDir = Join-Path $root 'jeecg-boot\jeecg-module-system\jeecg-system-start'
$backendJar = Join-Path $backendDir 'target\jeecg-system-start-3.9.6.jar'
$frontendDir = Join-Path $root 'jeecgboot-vue3'

Write-Host '========================================'
Write-Host '  JeecgBoot 一键启动（后端 + 前端）'
Write-Host '========================================'
Write-Host ''

function Test-PortListening([int]$Port) {
    $conn = Get-NetTCPConnection -State Listen -LocalPort $Port -ErrorAction SilentlyContinue
    return [bool]$conn
}

function Wait-PortListening([int]$Port, [int]$TimeoutSec = 60) {
    $deadline = (Get-Date).AddSeconds($TimeoutSec)
    while ((Get-Date) -lt $deadline) {
        if (Test-PortListening $Port) { return $true }
        Start-Sleep -Milliseconds 500
    }
    return $false
}

# ---------- 后端 ----------
if (Test-PortListening 8080) {
    Write-Host '[后端] 端口 8080 已被占用，跳过启动。'
} else {
    $needPackage = $true
    if (Test-Path $backendJar) {
        $jarTime = (Get-Item $backendJar).LastWriteTime.ToString('yyyy-MM-dd HH:mm:ss')
        $answer = Read-Host "[后端] 已存在 jar 包（$jarTime 打包），是否重新打包替换？输入 y 替换，直接回车使用现有 jar"
        if ($answer -match '^(y|yes)$') {
            $needPackage = $true
        } else {
            $needPackage = $false
        }
    }
    if ($needPackage) {
        Write-Host '[后端] 正在打包，请稍候...'
        Push-Location (Join-Path $root 'jeecg-boot')
        try {
            & mvn -q -DskipTests -pl jeecg-module-system/jeecg-system-start -am package
        } finally {
            Pop-Location
        }
        if ($LASTEXITCODE -ne 0 -or -not (Test-Path $backendJar)) {
            Write-Host '[后端] 打包失败，请检查 Maven 环境后重试。'
            exit 1
        }
    }
    Write-Host '[后端] 正在启动...'
    Start-Process -FilePath 'cmd.exe' -WorkingDirectory $backendDir `
        -ArgumentList '/k', 'java', '-Xms512m', '-Xmx2g', '-Dfile.encoding=UTF-8', '-jar', 'target\jeecg-system-start-3.9.6.jar'
    if (Wait-PortListening 8080 90) {
        Write-Host '[后端] 已就绪: http://localhost:8080/jeecg-boot'
    } else {
        Write-Host '[后端] 启动超时，请检查弹出的命令行窗口是否报错。'
    }
}

# ---------- 前端 ----------
if (Test-PortListening 3100) {
    Write-Host '[前端] 端口 3100 已被占用，跳过启动。'
} else {
    if (-not (Test-Path (Join-Path $frontendDir 'node_modules'))) {
        Write-Host '[前端] 未找到 node_modules，正在安装依赖...'
        Push-Location $frontendDir
        try {
            & pnpm install
        } finally {
            Pop-Location
        }
    }
    Write-Host '[前端] 正在启动...'
    Start-Process -FilePath 'cmd.exe' -WorkingDirectory $frontendDir -ArgumentList '/k', 'pnpm.cmd', 'dev'
    if (Wait-PortListening 3100 60) {
        Write-Host '[前端] 已就绪: http://localhost:3100'
    } else {
        Write-Host '[前端] 启动超时，请检查弹出的命令行窗口是否报错。'
    }
}

Write-Host ''
Write-Host '启动命令已发出：'
Write-Host '  前端: http://localhost:3100'
Write-Host '  后端: http://localhost:8080/jeecg-boot'
Write-Host '  账号: admin / 123456'
Write-Host '关闭弹出的命令行窗口即可停止对应服务。'
