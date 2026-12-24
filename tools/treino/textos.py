"""Training and validation texts. Validation names and voices NEVER appear in training."""

# names a user may register; the validation ones test whether the model generalizes to new names
NOMES_TREINO = [
    "Felipe", "Gabriel", "Rafael", "Lucas", "Mateus", "Pedro", "João", "Thiago", "Bruno", "Diego",
    "Rodrigo", "Vinícius", "Leonardo", "Gustavo", "Henrique", "Caio", "Igor", "Murilo", "Otávio", "Renan",
    "Ana", "Júlia", "Beatriz", "Camila", "Larissa", "Fernanda", "Letícia", "Mariana", "Bianca", "Carol",
    "Isabela", "Yasmin", "Thaís", "Priscila", "Débora", "Luana", "Raquel", "Sabrina", "Vitória", "Kauã",
    "Davi", "Enzo", "Heitor", "Nicolas", "Bia", "Duda", "Gabi", "Lia", "Nina", "Léo",
]
NOMES_VALID = [
    "André", "Marcos", "Paulo", "Samuel", "Daniela", "Juliana", "Patrícia", "Sofia", "Cauê", "Lara",
    "Fábio", "Eduarda",
]
# short calls: evaluated separately, because "oi" was the one that failed most
CURTAS = ["oi", "ei", "ô", "psiu", "alô"]

POS_TREINO = [
    "{w}!", "Ô {w}!", "{w}, vem cá.", "Ei {w}, me ajuda aqui.", "Oi {w}, tudo bem?", "{w}?",
    "Ô {w}, olha isso.", "{w}, você tá ouvindo?",
]
POS_VALID = ["{w}!", "Ô {w}!", "{w}, chega aqui um minuto.", "Ei {w}, o almoço tá pronto."]

CURTAS_TREINO = ["Oi!", "Oi, tudo bem?", "Oi, vem cá.", "Ei!", "Ei, você!", "Psiu!", "Alô!", "Ô!", "Oi oi!", "Ei, olha aqui."]
CURTAS_VALID = ["Oi!", "Oi, me escuta.", "Ei!", "Psiu, aqui!", "Alô?"]

# ordinary conversation; includes words that sound like names and calls ("foi", "abriu", "Gabriela", "papel")
NEG_TREINO = [
    "Foi ontem que ele chegou.", "Ela abriu a porta devagar.", "O papel caiu no chão.", "Feliz Natal para todos.",
    "Por favor, fecha a janela.", "Hoje vai fazer calor.", "Eu comprei oito laranjas.", "O ônibus atrasou de novo.",
    "A Gabriela mandou mensagem.", "Ele ligou pro Rafaela ontem.", "O jogo foi muito bom.", "Vou fazer o almoço agora.",
    "Passa o sal, por favor.", "Acho que vai chover mais tarde.", "O cachorro latiu a noite toda.", "Meu celular tá sem bateria.",
    "Que filme legal esse.", "Ela gosta de café sem açúcar.", "O trânsito tava horrível hoje.", "Amanhã tem reunião cedo.",
    "Esqueci a chave em casa.", "O mercado fecha às dez.", "Vamos pedir uma pizza?", "Ele trabalha no centro.",
    "A conta de luz veio alta.", "Eu li esse livro ano passado.", "Fala mais baixo, o bebê tá dormindo.", "Põe a roupa no varal.",
    "O professor passou muita lição.", "Minha mãe fez bolo de cenoura.", "O carro tá na oficina.", "Ela vai viajar na sexta.",
    "Tem pão na cozinha.", "O time ganhou de três a zero.", "Liga o ventilador, tá quente.", "A internet caiu de novo.",
    "Eu acho que sim.", "Não sei, depois a gente vê.", "Tá bom, pode ser.", "Ele saiu faz uma hora.",
]
NEG_VALID = [
    "Ele foi embora cedo.", "Abriu uma loja nova ali.", "O Gabrielzinho é sobrinho dela.", "Feliz aniversário, tudo de bom.",
    "Pode deixar que eu faço.", "A comida tá pronta já.", "Fecha a geladeira, por favor.", "O vizinho tá fazendo obra.",
    "Vou tomar banho e já volto.", "Que horas são agora?", "Esse sofá é muito confortável.", "A praia tava cheia.",
    "Eu prefiro chá de manhã.", "O ônibus passa de meia em meia hora.", "Compra leite quando voltar.", "Tá frio aqui dentro.",
]

VOZES_TREINO = ["piper:faber-medium", "piper:cadu-medium", "piper:edresson-low", "win:Daniel"]
VOZES_VALID = ["piper:jeff-medium", "win:Maria"]
