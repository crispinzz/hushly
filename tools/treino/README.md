# Medição e treino do Hushly

Ferramentas para medir o app no PC e, se valer a pena, ajustar o Whisper base à voz de quem usa.

> **Privacidade:** `data/`, `cache/` e `out/` ficam fora do git. Nunca publique `data/gravacoes`.
> Um modelo treinado com essas gravações iria dentro do APK: peça autorização à pessoa antes de distribuir.

## Processo

Rodar nesta pasta, com `.venv/Scripts/python -W ignore` (exceto onde indicado).

| Passo | Comando |
|---|---|
| Gravar no navegador | `gravador/servidor.py` |
| Fala corrida para medir falsos (com `.venv-tts`) | `corrida.py` |
| Montar treino, validação e teste | `preparar_reais.py` |
| Treinar (salva a cada meia época) | `finetune.py --epochs 2 --lr 1e-5 --treino treino_real --valid valid_real` |
| Exportar | `exportar.py out/epochN.pt out/ft` |
| Comparar os motores | `bench.py data/teste_real --encoder X --decoder Y --workers 4` |
| Extrair o vocabulário do Vosk | `vocabulario.py` |
| Anotar as suspeitas do Vosk (uns 15 min) | `suspeitas.py dev` e `suspeitas.py teste` |
| Comparar regras de confirmação na hora | `avaliar.py dev` |
| Testar regras do Vosk | `regras.py data/valid_real '{"hold":2}' '{"hold":5}'` |
| Atualizar os casos que o Kotlin confere | `paridade.py` |

Defina `OPENBLAS_NUM_THREADS=1`. Mais de 4 processos estouram 16 GB de RAM.
Ao mudar os dados, apague `data/enc_treino_real.npy` e o `.ok`, senão o treino usa o cache antigo.

## Separação dos dados

- `valid_real` escolhe a época e as regras.
- `teste_real` só decide, no fim, se o modelo treinado é melhor. As duas partes são reservadas também como ruído de fundo.
- A fala corrida usa duas vozes sintéticas (Maria e Jeff) que não entram no treino.

Limites: os chamados são todos de uma pessoa, e a maior parte dos negativos é de voz sintética.
Os números servem para comparar versões, não para prever o acerto no celular.

## Resultados (22/12/2026)

**Palavras curtas com igualdade exata** (só Vosk, em `valid_real`, 6,9 min de negativos):

| Regra | "oi" | Nomes | Falsos |
|---|:---:|:---:|:---:|
| Semelhança também para palavras curtas | 15/25 | 20/40 | 3 (26/h) |
| Igualdade exata até 3 letras (adotada) | 15/25 | 20/40 | 1 (9/h) |

Com tão poucos eventos, a taxa por hora é só uma indicação.

## Resultados (24/12/2026)

**Confirmação do Vosk**, em 1844 áudios de ajuste (85 min de negativos) e 123 de teste (15 min):

| Regra | Nomes (ajuste) | Curtas (ajuste) | Falsos (ajuste) | Acertos (teste) | Falsos (teste) |
|---|:---:|:---:|:---:|:---:|:---:|
| 1.1: semelhança 0,6 | 184/262 | 28/36 | 78 (55/h) | 44/50 | 17 (68/h) |
| 0,72, curta só na primeira hipótese, Whisper desempata (adotada) | 185/262 | 28/36 | 15 (11/h) | 45/50 | 0 |

A regra das palavras curtas foi escolhida depois de ver um falso do teste ("coitado" → "oi"), então o zero é otimista.
Boa parte dos negativos foi feita para confundir; no dia a dia a taxa deve ser outra.

**Menos silêncio no fim do áudio do Whisper** (200 quadros em vez de 1000): 25/60 acertos contra 26/60, com 33% menos processamento.

**Modelo:** o app usa o Whisper base original. A primeira rodada de treino inventava nomes em frases com ruído,
e a segunda, com a separação corrigida, foi interrompida antes da época 1. Não há modelo treinado aprovado.

**Sensibilidade do gatilho** (`HOLD`, blocos seguidos para virar suspeita), com a mesma regra de confirmação:

| `HOLD` | Nomes (ajuste) | Curtas (ajuste) | Falsos (ajuste) | Acertos (teste) | Falsos (teste) | Conferências por minuto (ajuste) |
|---|:---:|:---:|:---:|:---:|:---:|:---:|
| 3 (mantido) | 185/262 | 28/36 | 15 | 45/50 | 0 | 6,6 |
| 2 | 187/262 | 29/36 | 13 | 45/50 | 0 | 10,1 |

A diferença cabe no acaso e custa 50% mais conferências, cada uma de 0,9 a 2,8 s num emulador de 2 núcleos.
