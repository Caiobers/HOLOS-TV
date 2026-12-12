# PASSO 7 (opcional): libera armazenamento na TV.
#  1) Limpa o cache de todos os apps (cada app recria o seu; ninguem perde login).
#  2) Apaga os dados dos apps de fabrica que ja estao CONGELADOS (eles voltam zerados se reativados).
#  3) Remove os apps que voce escolheu:
#     - instalados por voce: antes de remover, o APK e copiado para backups\apks\ no PC;
#       o .\restore.ps1 reinstala a partir dessa copia (o login do app sera pedido de novo).
#     - de fabrica: 'pm uninstall -k --user 0' (o APK fica na TV); o .\restore.ps1 traz de volta.
# Nunca toca em Google (Play Services, Play Store, voz, Cast), YouTube, Spotify, Apple TV, Lumen e Holos TV.
#
# Uso: .\scripts\07-limpar-espaco.ps1        (mostra o que faria e pede REMOVER para aplicar)
param([string]$Tv)
. "$PSScriptRoot\common.ps1"

$dirs = @(Get-BackupDirs)
if ($dirs.Count -eq 0) { throw 'Rode .\scripts\01-backup.ps1 primeiro.' }
$removedLog = Join-Path $dirs[-1].FullName 'removed.txt'
$apkRoot = Join-Path $Script:Backups 'apks'

# Escolhidos pelo Caio em 2026-12-12 (Send files to TV, gerenciador de arquivos e teclado Homwee ficam).
$remove = [ordered]@{
    'com.omni.play'                 = 'Omniplay (substituido pelo Holos TV)'
    'com.wbd.stream'                = 'Max'
    'org.videolan.vlc'              = 'VLC'
    'com.disney.disneyplus'         = 'Disney+ (de fabrica)'
    'com.netflix.ninja'             = 'Netflix (de fabrica)'
}
$clearIfFrozen = [ordered]@{
    'com.google.android.tvlauncher'      = 'Launcher de fabrica'
    'com.google.android.backdrop'        = 'Protetor de tela do Google'
    'com.amazon.amazonvideo.livingroom'  = 'Prime Video'
}

function Show-Storage([string]$label) {
    $df = Invoke-Tv df -h /data | Select-Object -Last 1
    Write-Host ("Armazenamento {0}: {1}" -f $label, ("$df" -replace '\s+', ' ')) -ForegroundColor Cyan
}

Connect-Tv $Tv
$installed = @(Get-TvPackages)
$third = @(Get-TvPackages '-3')
$disabled = @(Get-TvPackages '-d')

Write-Host ''
Show-Storage 'agora'
Write-Host ''
Write-Host '1) Limpar o cache de todos os apps' -ForegroundColor Yellow
Write-Host '2) Apagar dados de apps congelados:' -ForegroundColor Yellow
$toClear = @($clearIfFrozen.Keys | Where-Object { $disabled -contains $_ })
foreach ($k in $toClear) { Write-Host ("   {0,-40} {1}" -f $k, $clearIfFrozen[$k]) }
Write-Host '3) Remover:' -ForegroundColor Yellow
$toRemove = @($remove.Keys | Where-Object { $installed -contains $_ })
foreach ($k in $toRemove) {
    $how = if ($third -contains $k) { 'copia o APK para o PC e desinstala' } else { 'remove so do seu usuario' }
    Write-Host ("   {0,-40} {1}  ({2})" -f $k, $remove[$k], $how)
}
Write-Host ''
$go = Read-Host 'Digite REMOVER para aplicar (qualquer outra coisa cancela)'
if ($go -ne 'REMOVER') { Write-Host 'Cancelado. Nada foi alterado.'; return }

foreach ($k in $toRemove) {
    if ($third -contains $k) {
        $dest = Join-Path $apkRoot $k
        New-Item -ItemType Directory -Force -Path $dest | Out-Null
        $paths = @(Invoke-Tv pm path $k | ForEach-Object { ($_ -replace '^package:', '').Trim() } | Where-Object { $_ })
        $ok = $paths.Count -gt 0
        foreach ($p in $paths) {
            & $Script:Adb -s $Script:Serial pull $p (Join-Path $dest (Split-Path $p -Leaf)) | Out-Null
            if (-not (Test-Path (Join-Path $dest (Split-Path $p -Leaf)))) { $ok = $false }
        }
        if (-not $ok) { Write-Host "  $k : nao consegui copiar o APK, NAO removido." -ForegroundColor Red; continue }
        $res = & $Script:Adb -s $Script:Serial uninstall $k
    } else {
        $res = Invoke-Tv pm uninstall -k --user 0 $k
    }
    Write-Host "  $k : $res"
    if ("$res" -match 'Success') { Add-Content -Path $removedLog -Value $k -Encoding ascii }
}
foreach ($k in $toClear) { Write-Host ("  limpar dados {0}: {1}" -f $k, (Invoke-Tv pm clear $k)) }
Write-Host 'Limpando caches...'
Invoke-Tv pm trim-caches 999G | Out-Null

Write-Host ''
Show-Storage 'depois'
Write-Host "Registro do que foi removido: $removedLog" -ForegroundColor Green
Write-Host "Copias dos APKs: $apkRoot"
Write-Host 'Para trazer tudo de volta: .\restore.ps1'
