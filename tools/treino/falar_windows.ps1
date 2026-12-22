# Sintetiza uma lista de falas com uma voz pt-BR do Windows. Uso: falar_windows.ps1 <lista.tsv> <voz>
# Cada linha da lista: texto<TAB>arquivo.wav<TAB>velocidade
param([string]$Lista, [string]$Voz)
Add-Type -AssemblyName System.Runtime.WindowsRuntime
[void][Windows.Media.SpeechSynthesis.SpeechSynthesizer, Windows.Media.SpeechSynthesis, ContentType = WindowsRuntime]
$asTask = [System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object { $_.Name -eq 'AsTask' -and $_.GetParameters().Count -eq 1 -and $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1' } | Select-Object -First 1
$stream = [Windows.Media.SpeechSynthesis.SpeechSynthesisStream]
$s = New-Object Windows.Media.SpeechSynthesis.SpeechSynthesizer
$s.Voice = [Windows.Media.SpeechSynthesis.SpeechSynthesizer]::AllVoices | Where-Object { $_.Language -eq 'pt-BR' -and $_.DisplayName -like "*$Voz*" } | Select-Object -First 1
foreach ($linha in [IO.File]::ReadAllLines($Lista, [Text.Encoding]::UTF8)) {
    $p = $linha.Split("`t")
    $s.Options.SpeakingRate = [double]::Parse($p[2], [Globalization.CultureInfo]::InvariantCulture)
    $t = $asTask.MakeGenericMethod($stream).Invoke($null, @($s.SynthesizeTextToStreamAsync($p[0])))
    $t.Wait()
    $in = [System.IO.WindowsRuntimeStreamExtensions]::AsStreamForRead($t.Result)
    $f = [IO.File]::Create($p[1]); $in.CopyTo($f); $f.Close(); $in.Dispose()
}
