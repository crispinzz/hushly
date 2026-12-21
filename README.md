<p align="center"><img src="docs/logo.png" width="140" alt="Hushly"></p>

<h1 align="center">Hushly</h1>
<p align="center"><b>Te chamaram? A música abaixa sozinha.</b><br>App Android que ouve o seu nome e abre espaço para a conversa, sem você tirar o fone.</p>

<p align="center"><img src="docs/telas.png" alt="Telas reais do Hushly"></p>

## O problema

Com o fone no ouvido e a música alta, você não escuta quando alguém te chama. A pessoa repete, grita "ANAAAA!", e no fim precisa cutucar seu ombro. Tirar o fone toda vez que acha que ouviu algo também cansa.

## A solução

O Hushly fica ouvindo pelo microfone do celular. Quando alguém diz o seu nome ou outra palavra que você escolheu, ele:

1. **abaixa a música** até o nível que você definiu (ou pausa);
2. **vibra** para avisar;
3. opcionalmente **repassa a voz** do microfone para o fone, como um modo ambiente;
4. **devolve o volume** alguns segundos depois que a conversa acaba.

Tudo roda **offline, no próprio celular**. Nenhum áudio é gravado, salvo ou enviado. A tela *Ao redor* mostra o que o app está entendendo: o texto aparece e evapora segundos depois, e nada fica guardado.

## Como funciona o reconhecimento

Dois reconhecedores ouvem o mesmo áudio, cada um no que faz melhor:

| | Vosk (`Spotter.kt`) | Whisper base (`Whisper.kt`) |
|---|---|---|
| Ponto forte | ouve **de longe** (ganho automático + confirmação em 2 etapas) | entende **fala normal** com precisão, em frases inteiras |
| Como decide | um reconhecedor que só conhece as palavras-chave levanta a suspeita; o vocabulário completo confirma | o Silero VAD separa os trechos de fala, o Whisper transcreve e a palavra é procurada no texto |
| Gritos esticados | — | "FEEELIPEEEE" vira "felipe" antes da comparação (letras repetidas e acentos são ignorados) |

Qualquer um dos dois que reconheça o chamado já dispara. A comparação aceita pequenas diferenças (distância de Levenshtein), então "Gabriel" ainda vale quando o reconhecedor entende "Grabriel".

### Medição (`androidTest/Bench.kt`)

360 áudios gerados com vozes pt-BR e degradados para simular distância e grito.

| Situação | Vosk | Whisper |
|---|---|---|
| Perto, fala normal | ~32/32 | 30/32 |
| 3 m | 31/32 | 17/32 |
| 6 m | 23/32 | 7/32 |
| 10 m | 9/32 | 1/32 |
| Disparos falsos (80 frases sem a palavra) | 8/80 | **2/80** |

O Whisper erra muito menos à toa; o Vosk alcança mais longe. Por isso o app usa os dois.

## Telas

| Carregando | Início | Te chamaram | Palavras e ajustes | Ao redor |
|---|---|---|---|---|
| <img src="docs/1-carregando.png" width="150"> | <img src="docs/2-inicio.png" width="150"> | <img src="docs/3-chamado.png" width="150"> | <img src="docs/4-palavras.png" width="150"> | <img src="docs/5-ao-redor.png" width="150"> |

- **Várias palavras-chave**: seu nome, apelidos, ligue e desligue cada uma.
- **Discador de volume**: quanto a música abaixa (ou pausa).
- **Régua de tempo**: em quantos segundos o volume volta.

## Compilar

Os modelos não ficam no Git (o decoder do Whisper tem 130 MB). Baixe-os antes:

```powershell
# biblioteca sherpa-onnx 2.0.4 -> app/libs/sherpa-onnx-2.0.4.aar
# https://github.com/k2-fsa/sherpa-onnx/releases
# Whisper base int8 (base-encoder.int8.onnx, base-decoder.int8.onnx, base-tokens.txt) e silero_vad.onnx -> app/src/main/assets/whisper/
# vosk-model-small-pt-0.3 (https://alphacephei.com/vosk/models) -> app/src/main/assets/model-pt/
./gradlew assembleDebug
```

Android 8+ (minSdk 26). Kotlin + Jetpack Compose.

## Limites

- O controle nativo do modo ambiente de cada fone (ex.: QCY) é proprietário. Por isso o app repassa a voz pelo microfone do celular.
- Muito ruído de fundo ou distâncias acima de ~6 m ainda reduzem os acertos.

## Créditos

[Vosk](https://alphacephei.com/vosk) · [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) · [Whisper](https://github.com/openai/whisper) · [Silero VAD](https://github.com/snakers4/silero-vad)
