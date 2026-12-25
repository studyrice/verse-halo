# Prints one JSON line per second describing what Windows says is playing.
$ErrorActionPreference = 'Stop'
$out = New-Object IO.StreamWriter([Console]::OpenStandardOutput(), (New-Object Text.UTF8Encoding $false))
$out.AutoFlush = $true
function Send($o) { try { $out.WriteLine((ConvertTo-Json $o -Compress)) } catch { exit } }
try {
    Add-Type -AssemblyName System.Runtime.WindowsRuntime
    $null = [Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager, Windows.Media.Control, ContentType = WindowsRuntime]
    $null = [Windows.Storage.Streams.IRandomAccessStreamWithContentType, Windows.Storage.Streams, ContentType = WindowsRuntime]
    $asTask = ([System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object {
        $_.Name -eq 'AsTask' -and $_.GetParameters().Count -eq 1 -and $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1' })[0]
    function Await($op, $type) {
        $task = $asTask.MakeGenericMethod($type).Invoke($null, @($op))
        if (-not $task.Wait(3000)) { throw 'Windows media request timed out' }
        $task.Result
    }
    $toStream = [System.IO.WindowsRuntimeStreamExtensions].GetMethod('AsStreamForRead', [Type[]]@([Windows.Storage.Streams.IInputStream]))
    $managerType = [Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager]
    $manager = Await ($managerType::RequestAsync()) $managerType
} catch { Send @{ error = "$_" }; exit 1 }

$lastKey = ''; $tries = 0; $lastArt = ''
# the mod writes "play-pause", "next" or "previous" here
$commands = New-Object IO.StreamReader([Console]::OpenStandardInput())
$command = $commands.ReadLineAsync()
while ($true) {
    try {
        $s = $manager.GetSessions() | Where-Object { $_.SourceAppUserModelId -match 'Spotify' } | Select-Object -First 1
        if (-not $s) { $s = $manager.GetCurrentSession() }
        if (-not $s) { Send @{ title = '' } }
        else {
            $p = Await ($s.TryGetMediaPropertiesAsync()) ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionMediaProperties])
            $line = $s.GetTimelineProperties()
            $playing = "$($s.GetPlaybackInfo().PlaybackStatus)" -eq 'Playing'
            $duration = $line.EndTime.TotalSeconds
            $position = $line.Position.TotalMilliseconds
            # apps only update the timeline now and then, so add the time since the last update
            if ($playing -and $line.LastUpdatedTime.Year -gt 2000) {
                $position += ([DateTimeOffset]::UtcNow - $line.LastUpdatedTime).TotalMilliseconds
            }
            if ($duration -gt 0) { $position = [Math]::Min($position, $duration * 1000) }
            $msg = @{ title = "$($p.Title)"; artist = "$($p.Artist)"; playing = $playing
                position = [long]$position; duration = [long][Math]::Floor($duration)
                at = [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds() }

            $key = "$($p.Title)|$($p.Artist)"
            if ($key -ne $lastKey) { $lastKey = $key; $tries = 0; $lastArt = '' }
            # the picture can lag behind the title, so look a few times
            if ($tries -lt 5 -and $p.Thumbnail) {
                $tries++
                try {
                    $winrt = Await ($p.Thumbnail.OpenReadAsync()) ([Windows.Storage.Streams.IRandomAccessStreamWithContentType])
                    $net = $toStream.Invoke($null, @($winrt))
                    $memory = New-Object IO.MemoryStream
                    $net.CopyTo($memory)
                    $net.Dispose()
                    $art = [Convert]::ToBase64String($memory.ToArray())
                    if ($art -ne $lastArt) { $lastArt = $art; $msg.art = $art }
                } catch { }
            }
            Send $msg
        }
    } catch { Send @{ error = "$_" } }
    # waits a second, or less if a command arrives
    if ($command.Wait(1000)) {
        $action = $command.Result
        if ($null -eq $action) { exit }
        try {
            if ($s) {
                $op = switch ($action) {
                    'play-pause' { $s.TryTogglePlayPauseAsync() }
                    'next' { $s.TrySkipNextAsync() }
                    'previous' { $s.TrySkipPreviousAsync() }
                }
                if ($op) { $null = Await $op ([bool]) }
            }
        } catch { Send @{ error = "$_" } }
        $command = $commands.ReadLineAsync()
    }
}
