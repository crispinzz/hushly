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

**Modelo:** o app usa o Whisper base original. A primeira rodada de treino inventava nomes em frases com ruído,
e a segunda, com a separação corrigida, foi interrompida antes da época 1. Não há modelo treinado aprovado.

**Pendente:** calibrar `HOLD` e os limiares de semelhança.
