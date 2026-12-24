# Generates the clean speech with the Windows pt-BR voices. Usage: falas.ps1 <output folder>
param([string]$Out, [string[]]$Palavras = @("gabriel", "felipe"), [switch]$Reserva)
New-Item -ItemType Directory -Force $Out | Out-Null
Add-Type -AssemblyName System.Runtime.WindowsRuntime
[void][Windows.Media.SpeechSynthesis.SpeechSynthesizer, Windows.Media.SpeechSynthesis, ContentType = WindowsRuntime]
$asTask = [System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object { $_.Name -eq 'AsTask' -and $_.GetParameters().Count -eq 1 -and $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1' } | Select-Object -First 1
$stream = [Windows.Media.SpeechSynthesis.SpeechSynthesisStream]
$o = [char]0xF4; $a = [char]0xE1; $ao = [char]0xE3 + 'o'; $e = [char]0xE9; $c = [char]0xE7
$pos = "{0}!", "$o {0}!", "{0}, vem c$a um pouco.", "Ei {0}, me ajuda aqui."
$neg = @(
    "O papel est$a em cima da mesa.", "Ela abriu a janela do quarto.", "O Miguel foi no mercado.", "O hotel fica perto da praia.",
    "Eu quero um caf$e com leite.", "A gente vai sair mais tarde.", "Que horas come${c}a o jogo hoje?", "Voc$([char]0xEA) viu o filme ontem?",
    "O c$($e)u est$a azul e bonito.", "Feliz anivers$($a)rio para voc$([char]0xEA).", "O Rafael chegou de viagem.", "Coloca o cabo do carregador ali.",
    "Amanh$([char]0xE3) vai chover no Brasil inteiro.", "O gato subiu no telhado da casa.", "Preciso lavar a lou${c}a agora.", "Ele p$([char]0xF5)e o chap$($e)u em cima da cama.",
    "A Gabriela mora naquela rua.", "O quartel fica depois da ponte.", "N$ao sei se vai dar tempo.", "Abre o arquivo do trabalho, por favor."
)
$gritos = "Miguel!", "Mam$([char]0xE3)e!", "Papai!", "Rafael!", "Socorro!", "Marcelo!", "Vem c$a!", "Gol!"
if ($Reserva) { $gritos = "Daniel!", "Vov$([char]0xF3)!", "Patr$([char]0xED)cia!", "Cachorro!", "Ricardo!", "Amanda!", "Olha s$([char]0xF3)!", "Espera!"; $neg = @(
    "Vou ao banco depois do trabalho.", "Minha irm$([char]0xE3) comprou um carro novo.", "Deixa a luz da sala acesa.", "O mar estava calmo hoje de manh$([char]0xE3).",
    "Voc$([char]0xEA) j$a comeu alguma coisa?", "O professor faltou na aula.", "Ela vai de metr$o para o centro.", "Preciso trocar a senha do computador.",
    "A carne est$a no forno.", "Eles moram nos Estados Unidos.", "Tira o lixo antes de dormir.", "O Mar$($([char]0xED))lio n$ao atendeu o telefone.",
    "Meu Deus, que susto!", "A Clarice fez um bolo de laranja.", "Liga a televis$ao no jornal.", "Esse rem$($e)dio tem gosto ruim.",
    "O time perdeu de novo.", "Passa a manteiga, por favor.", "Vamos marcar para quinta-feira.", "O cachorro fugiu pelo port$ao."
) }
$s = New-Object Windows.Media.SpeechSynthesis.SpeechSynthesizer
function Save-Speech($text, $file) {
    $t = $asTask.MakeGenericMethod($stream).Invoke($null, @($s.SynthesizeTextToStreamAsync($text)))
    $t.Wait()
    $in = [System.IO.WindowsRuntimeStreamExtensions]::AsStreamForRead($t.Result)
    $f = [IO.File]::Create($file); $in.CopyTo($f); $f.Close(); $in.Dispose()
}
foreach ($v in [Windows.Media.SpeechSynthesis.SpeechSynthesizer]::AllVoices | Where-Object Language -eq 'pt-BR') {
    $s.Voice = $v
    $vn = $v.DisplayName.Split(' ')[-1].ToLower()
    foreach ($rate in 0.9, 1.25) {
        $s.Options.SpeakingRate = $rate
        $r = [int]($rate * 100)
        foreach ($w in $Palavras) { for ($i = 0; $i -lt $pos.Count; $i++) { Save-Speech ($pos[$i] -f $w) "$Out\pos__${w}__$vn$r-$i.wav" } }
        if ($rate -lt 1) { for ($i = 0; $i -lt $gritos.Count; $i++) { Save-Speech $gritos[$i] "$Out\grito__x__$vn$r-$i.wav" } }
        if ($rate -gt 1) { for ($i = 0; $i -lt $neg.Count; $i++) { Save-Speech $neg[$i] "$Out\neg__x__$vn$r-$i.wav" } }
    }
}
"files: " + (Get-ChildItem $Out).Count
