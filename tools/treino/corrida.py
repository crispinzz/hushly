"""Fala corrida SEM as palavras-chave, para medir disparos falsos por hora.

Duas vozes que nunca entram no treino (Maria, do Windows, e Jeff, do Piper) leem conversas do dia a dia, cheias de
palavras parecidas com os chamados ("foi", "dois", "abriu", "depois", "crise"). Textos da validação e do teste são diferentes.

Uso (com .venv-tts): corrida.py   → data/limpo/corrida/<valid|teste>-<voz>-<n>.wav
"""
import os

import numpy as np
import soundfile as sf

import gerar_dados as G

VALID = [
    "Ontem eu fui ao mercado e estava uma confusão. Comprei arroz, feijão e dois pacotes de café, porque o preço subiu de novo. "
    "Depois passei na farmácia, mas já tinha fechado. O rapaz da porta falou que abre às oito.",
    "A gente precisa decidir o que vai fazer no feriado. Minha irmã quer ir para a praia, meu pai prefere ficar no sítio. "
    "Eu acho que dá para fazer as duas coisas, se todo mundo sair cedo. O problema é o trânsito na volta.",
    "O computador do escritório travou três vezes hoje. Chamei o técnico e ele abriu a máquina, trocou uma peça e limpou a poeira. "
    "Agora está rápido. Ele disse que o ideal é fazer isso a cada seis meses.",
    "Você lembra daquele restaurante perto da estação? Mudou de dono. A comida continua boa, só que ficou mais caro. "
    "Pedi um prato de peixe com legumes e um suco de abacaxi. Demorou quase quarenta minutos para chegar.",
    "Meu vizinho comprou um cachorro enorme. Ele late a noite toda e ninguém dorme direito. Já falei com o síndico, "
    "que prometeu resolver até sexta. Vamos ver se foi só conversa.",
]
TESTE = [
    "Hoje de manhã choveu tanto que a rua ficou alagada. O ônibus não passou e eu tive que esperar quase uma hora. "
    "Quando cheguei no trabalho, a reunião já tinha acabado. Pelo menos alguém anotou tudo e me mandou depois.",
    "Estou pensando em trocar de celular. O meu descarrega muito rápido e a tela tem um risco no canto. "
    "Vi um modelo mais simples por um preço bom, mas a câmera não é grande coisa. Talvez eu espere a promoção de janeiro.",
    "A crise pegou todo mundo de surpresa. A loja da esquina fechou, o preço da carne subiu e o aluguel foi reajustado. "
    "Meu primo abriu um negócio próprio e está vendendo pão de queijo na feira. Dizem que é muito bom.",
    "No domingo a família inteira se reuniu na casa da minha avó. Ela fez lasanha, salada e um pudim enorme. "
    "As crianças correram pelo quintal, quebraram um vaso e ninguém quis assumir a culpa. No fim todo mundo riu.",
    "O médico pediu dois exames e mandou voltar em quinze dias. Falou para beber mais água, dormir cedo e caminhar um pouco. "
    "Eu sei que ele tem razão, mas depois do serviço bate uma preguiça. Vou tentar começar na segunda.",
    "O filme era sobre um grupo de amigos que encontra um mapa antigo. O começo é lento, mas a segunda metade prende bastante. "
    "O herói descobre que o papel era falso e precisa refazer o caminho. Gostei mais do que eu esperava.",
    "Para fazer o bolo, bata os ovos com o açúcar até ficar claro. Coloque a farinha aos poucos, depois o leite e o fermento. "
    "Asse por quarenta minutos em forno médio. Se espetar um palito e sair limpo, está pronto. Sirva com café.",
    "O jogo foi decidido nos últimos minutos. O goleiro defendeu um pênalti, o time saiu no contra-ataque e fez o gol da vitória. "
    "A torcida invadiu a avenida e ficou cantando até tarde. Hoje ninguém consegue falar de outra coisa.",
    "Preciso arrumar o quarto antes da visita chegar. Tem roupa na cadeira, livro no chão e uma caixa que eu nunca abri desde a mudança. "
    "Se eu começar agora, termino antes das cinco. Depois ainda tenho que passar pano na cozinha.",
    "A professora explicou que o trabalho pode ser feito em dupla. Cada grupo escolhe um assunto e apresenta em oito minutos. "
    "Nós ficamos com a história da cidade. Vou pesquisar na biblioteca, porque lá tem jornal antigo e fotografia.",
    "O carro começou a fazer um barulho estranho na subida. Levei no mecânico e ele disse que era a correia. "
    "Trocou a peça, conferiu o óleo e cobrou menos do que eu imaginava. Ainda assim, foi um gasto que eu não esperava.",
    "Esses dias eu li que dormir pouco atrapalha a memória. Faz sentido, porque quando eu durmo mal esqueço tudo, até onde deixei a chave. "
    "Agora desligo a televisão às dez e leio um pouco. Nos primeiros dias foi difícil, mas já estou me acostumando.",
]

if __name__ == "__main__":
    out = os.path.join(G.DATA, "limpo", "corrida")
    os.makedirs(out, exist_ok=True)
    for voz in ("win:Maria", "piper:jeff-medium"):
        nome = voz.split(":")[1].split("-")[0].lower()
        itens = [("valid", i, t) for i, t in enumerate(VALID)] + [("teste", i, t) for i, t in enumerate(TESTE)]
        for (parte, i, _), x in zip(itens, G.synth_all(voz, [(t, 1.05) for *_, t in itens])):
            sf.write(os.path.join(out, f"{parte}-{nome}-{i}.wav"),
                     np.clip(np.round(x), -32767, 32767).astype(np.int16), G.R, subtype="PCM_16")
        print(nome, "ok", flush=True)
