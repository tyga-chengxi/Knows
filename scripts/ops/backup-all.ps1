<#
.SYNOPSIS
    Knows Windows 运维便捷封装：自动加载 .env 环境变量并调用 backup-all.sh（或 restore-drill.sh）。

.DESCRIPTION
    - 兼容 Windows PowerShell 5.1+ 与 PowerShell 7+。
    - 严禁在脚本中硬编码任何口令或密钥；所有敏感凭据仅从 -EnvFile 或当前进程环境变量注入，且不在控制台回显。
    - 自动探测 WSL 或 Git Bash 运行时，将 Windows 路径转换为 POSIX 路径后执行对应运维脚本。

.EXAMPLE
    .\scripts\ops\backup-all.ps1 -EnvFile .env -Mode docker

.EXAMPLE
    .\scripts\ops\backup-all.ps1 -EnvFile .env -Mode direct -DryRun

.EXAMPLE
    .\scripts\ops\backup-all.ps1 -RunDrill -BackupDir .\backups\20261226-030000
#>
[CmdletBinding()]
param(
    [string]$EnvFile = "",
    [string]$BackupRoot = "",
    [ValidateSet("docker", "direct")]
    [string]$Mode = "docker",
    [int]$RetentionDays = 0,
    [ValidateSet("auto", "wsl", "git-bash")]
    [string]$Shell = "auto",
    [switch]$DryRun,
    [switch]$RunDrill,
    [string]$BackupDir = ""
)

$ErrorActionPreference = "Stop"

$ScriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$RepoRoot = (Resolve-Path (Join-Path $ScriptDir "..\..")).Path

if ([string]::IsNullOrWhiteSpace($EnvFile)) {
    $DefaultEnv = Join-Path $RepoRoot ".env"
    if (Test-Path $DefaultEnv) {
        $EnvFile = $DefaultEnv
    }
}

if ([string]::IsNullOrWhiteSpace($BackupRoot)) {
    $BackupRoot = Join-Path $RepoRoot "backups"
}

function Import-DotEnvSafe {
    param([string]$Path)
    if ([string]::IsNullOrWhiteSpace($Path) -or -not (Test-Path $Path)) {
        return
    }
    $placeholderKeys = New-Object System.Collections.Generic.List[string]
    foreach ($rawLine in Get-Content -Path $Path -Encoding UTF8) {
        $line = $rawLine.Trim()
        if ([string]::IsNullOrWhiteSpace($line) -or $line.StartsWith("#")) {
            continue
        }
        $eqIdx = $line.IndexOf("=")
        if ($eqIdx -le 0) {
            continue
        }
        $key = $line.Substring(0, $eqIdx).Trim()
        $val = $line.Substring($eqIdx + 1).Trim()
        if (($val.StartsWith('"') -and $val.EndsWith('"')) -or ($val.StartsWith("'") -and $val.EndsWith("'"))) {
            if ($val.Length -ge 2) {
                $val = $val.Substring(1, $val.Length - 2)
            }
        }
        if ($val -like "*__CHANGE_ME__*") {
            $placeholderKeys.Add($key)
        }
        # 仅在当前进程未显式设置该变量时注入，避免覆盖手工传入的演练覆盖项
        $existing = [Environment]::GetEnvironmentVariable($key, "Process")
        if ([string]::IsNullOrEmpty($existing)) {
            [Environment]::SetEnvironmentVariable($key, $val, "Process")
        }
    }
    if ($placeholderKeys.Count -gt 0) {
        Write-Warning ("检测到环境文件仍包含未替换占位符（仅列出键名，不回显值）: " + ($placeholderKeys -join ", "))
    }
}

function Resolve-BashRuntime {
    param([string]$Preference)
    if ($Preference -eq "wsl" -or $Preference -eq "auto") {
        $wslCmd = Get-Command wsl.exe -ErrorAction SilentlyContinue
        if ($null -ne $wslCmd) {
            return @{ Kind = "wsl"; Exe = $wslCmd.Source }
        }
        if ($Preference -eq "wsl") {
            throw "未找到 wsl.exe，请安装 WSL 或改用 -Shell git-bash。"
        }
    }

    $candidates = @(
        "C:\Program Files\Git\bin\bash.exe",
        "C:\Program Files\Git\usr\bin\bash.exe"
    )
    $pathBash = Get-Command bash.exe -ErrorAction SilentlyContinue
    if ($null -ne $pathBash) {
        $candidates += $pathBash.Source
    }
    foreach ($cand in $candidates) {
        if (-not [string]::IsNullOrWhiteSpace($cand) -and (Test-Path $cand)) {
            return @{ Kind = "git-bash"; Exe = $cand }
        }
    }
    throw "未检测到可用的 Bash 运行时（WSL 或 Git Bash）。请安装 Git for Windows 或启用 WSL 后重试。"
}

function Convert-ToPosixPath {
    param(
        [string]$WinPath,
        [string]$RuntimeKind
    )
    $full = [System.IO.Path]::GetFullPath($WinPath)
    if ($full -match '^([A-Za-z]):\\(.*)$') {
        $drive = $Matches[1].ToLowerInvariant()
        $rest = $Matches[2] -replace '\\', '/'
        if ($RuntimeKind -eq "wsl") {
            return "/mnt/$drive/$rest"
        }
        return "/$drive/$rest"
    }
    return ($full -replace '\\', '/')
}

Import-DotEnvSafe -Path $EnvFile

$runtime = Resolve-BashRuntime -Preference $Shell
Write-Host ("[Knows Ops] 使用 Bash 运行时: {0} ({1})" -f $runtime.Kind, $runtime.Exe)

$posixBackupRoot = Convert-ToPosixPath -WinPath $BackupRoot -RuntimeKind $runtime.Kind

if ($RunDrill) {
    $targetWinScript = Join-Path $ScriptDir "restore-drill.sh"
    $posixScript = Convert-ToPosixPath -WinPath $targetWinScript -RuntimeKind $runtime.Kind
    $scriptArgs = @($posixScript, "--backup-root", $posixBackupRoot)
    if (-not [string]::IsNullOrWhiteSpace($BackupDir)) {
        $posixBackupDir = Convert-ToPosixPath -WinPath $BackupDir -RuntimeKind $runtime.Kind
        $scriptArgs += @("--backup-dir", $posixBackupDir)
    }
} else {
    $targetWinScript = Join-Path $ScriptDir "backup-all.sh"
    $posixScript = Convert-ToPosixPath -WinPath $targetWinScript -RuntimeKind $runtime.Kind
    $scriptArgs = @($posixScript, "--mode", $Mode, "--backup-root", $posixBackupRoot)
    if ($RetentionDays -gt 0) {
        $scriptArgs += @("--retention-days", "$RetentionDays")
    }
    if ($DryRun) {
        $scriptArgs += "--dry-run"
    }
}

if ($runtime.Kind -eq "wsl") {
    # 通过 WSLENV 透传运维所需环境变量名（绝不拼接凭据到命令行）
    $forwardNames = @(
        "BACKUP_MODE", "BACKUP_ROOT", "BACKUP_RETENTION_DAYS", "INCLUDE_ASR_TEMP",
        "MYSQL_HOST", "MYSQL_HOST_PORT", "MYSQL_PORT", "MYSQL_DATABASE", "MYSQL_USER", "MYSQL_PASSWORD",
        "MYSQL_BACKUP_USER", "MYSQL_BACKUP_PASSWORD",
        "MINIO_API_PORT", "MINIO_ROOT_USER", "MINIO_ROOT_PASSWORD", "MINIO_BACKUP_ENDPOINT",
        "QDRANT_HTTP_PORT", "QDRANT_BACKUP_URL", "QDRANT_API_KEY", "SKIP_MINIO", "SKIP_QDRANT",
        "DRILL_ISOLATED_CONFIRMED", "DRILL_MYSQL_HOST", "DRILL_MYSQL_PORT", "DRILL_MYSQL_DATABASE",
        "DRILL_MYSQL_USER", "DRILL_MYSQL_PASSWORD", "DRILL_MINIO_ENDPOINT",
        "DRILL_MINIO_ROOT_USER", "DRILL_MINIO_ROOT_PASSWORD", "DRILL_QDRANT_URL", "DRILL_QDRANT_API_KEY"
    )
    $existingWslEnv = [Environment]::GetEnvironmentVariable("WSLENV", "Process")
    $wslEnvList = New-Object System.Collections.Generic.List[string]
    if (-not [string]::IsNullOrWhiteSpace($existingWslEnv)) {
        $wslEnvList.Add($existingWslEnv)
    }
    foreach ($n in $forwardNames) {
        if (-not [string]::IsNullOrEmpty([Environment]::GetEnvironmentVariable($n, "Process"))) {
            $wslEnvList.Add($n)
        }
    }
    [Environment]::SetEnvironmentVariable("WSLENV", ($wslEnvList -join ":"), "Process")
    & $runtime.Exe bash @scriptArgs
} else {
    & $runtime.Exe @scriptArgs
}

$exitCode = $LASTEXITCODE
if ($exitCode -ne 0) {
    Write-Error ("[Knows Ops] 脚本执行失败，退出码: {0}" -f $exitCode)
    exit $exitCode
}

Write-Host ("[Knows Ops] 执行成功。备份根目录: {0}" -f $BackupRoot)
exit 0
