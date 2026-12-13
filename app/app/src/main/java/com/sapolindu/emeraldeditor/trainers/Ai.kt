package com.sapolindu.emeraldeditor.trainers

/** [parts] vazio = opcao simples; senao e um preset do jogo. */
data class AiFlag(val name: String, val comment: String, val parts: List<String>)

fun aiNorm(s: String) = s.trim().uppercase().removePrefix("AI_FLAG_").replace(Regex("[^A-Z0-9]+"), "_").trim('_')

fun aiTitle(name: String) = name.split('_').joinToString(" ") { w ->
    w.lowercase().replace(Regex("[a-z]+")) { it.value.replaceFirstChar(Char::uppercase) }
}

fun aiTokens(line: String) = line.split('/').map { aiNorm(it) }.filter { it.isNotEmpty() }.distinct()

fun parseAi(header: String): List<AiFlag> {
    val def = Regex("""^\s*#define\s+AI_FLAG_(\w+)\s+(.+?)\s*(?://\s*(.*))?$""")
    val raw = header.replace("\r", "").replace("\\\n", " ").split("\n").mapNotNull { def.find(it) }
    val values = raw.associate { it.groupValues[1] to it.groupValues[2] }
    fun expand(n: String, depth: Int): List<String> =
        if (depth > 5) emptyList() else Regex("""AI_FLAG_(\w+)""").findAll(values[n].orEmpty())
            .flatMap { m -> expand(m.groupValues[1], depth + 1).ifEmpty { listOf(m.groupValues[1]) } }.distinct().toList()
    return raw.map { AiFlag(it.groupValues[1], it.groupValues[3], expand(it.groupValues[1], 0)) }
        .filterNot { it.name.endsWith("COUNT") }
}

/** Descricoes copiadas do editor desktop (traineraitab.h). */
val AI_INFO = mapOf(
    "CHECK_BAD_MOVE" to "A IA evita golpes que vão falhar ou não fazer efeito na situação atual.",
    "TRY_TO_FAINT" to "A IA dá prioridade a nocautear o seu Pokémon quando consegue.",
    "CHECK_VIABILITY" to "A IA avalia o dano e o efeito dos golpes para escolher o melhor do momento.",
    "FORCE_SETUP_FIRST_TURN" to "No primeiro turno, prioriza golpes de preparação (aumentar atributos etc.) acima de tudo.",
    "RISKY" to "Joga de forma arriscada: prefere dano a precisão, usa explosões etc.",
    "TRY_TO_2HKO" to "Dá pontos a golpes que nocauteiam em um ou em dois acertos.",
    "PREFER_BATON_PASS" to "Prefere aumentar os próprios atributos e passá-los com Baton Pass.",
    "DOUBLE_BATTLE" to "Cuida do comportamento com o parceiro em batalha dupla. O jogo já liga sozinho nas duplas.",
    "HP_AWARE" to "Escolhe certos efeitos de golpe conforme o HP que resta dos dois lados.",
    "POWERFUL_STATUS" to "Prefere golpes que criam efeitos de campo ou de lado, mesmo podendo nocautear.",
    "NEGATE_UNAWARE" to "Desvantagem: a IA NÃO percebe efeitos que anulam outros (Wonder Room, Mold Breaker etc.).",
    "WILL_SUICIDE" to "A IA aceita usar golpes que nocauteiam o próprio Pokémon (Explosion, Self-Destruct, Final Gambit).",
    "PREFER_STATUS_MOVES" to "Dá pontos extras a golpes de status. Use junto com CHECK_BAD_MOVE.",
    "STALL" to "Enrola a batalha: prefere dano indireto, prender o alvo etc. (incompleta no jogo).",
    "SMART_SWITCHING" to "Troca de Pokémon com bem mais critério. Já inclui SMART_MON_CHOICES.",
    "ACE_POKEMON" to "O último Pokémon do time é o principal: só entra quando não sobrar outro.",
    "OMNISCIENT" to "A IA conhece todos os seus golpes, habilidades e itens.",
    "SMART_MON_CHOICES" to "Escolhe melhor qual Pokémon mandar na troca e depois de um nocaute.",
    "CONSERVATIVE" to "Calcula o dano dos golpes sempre pelo valor mais baixo possível.",
    "SEQUENCE_SWITCHING" to "Manda os Pokémon na ordem do time e nunca troca no meio da batalha.",
    "DOUBLE_ACE_POKEMON" to "Os dois últimos Pokémon do time são os principais e só entram por último.",
    "WEIGH_ABILITY_PREDICTION" to "Tenta adivinhar a sua habilidade pela nota (aiRating) das possíveis.",
    "PREFER_HIGHEST_DAMAGE_MOVE" to "Dá pontos ao golpe de maior dano, ignorando precisão e efeitos.",
    "PREDICT_SWITCH" to "Tenta prever quando você vai trocar e quem vai entrar. Combina com OMNISCIENT.",
    "PREDICT_INCOMING_MON" to "Se prevê uma troca, escolhe o golpe contra quem vai entrar. Precisa de PREDICT_SWITCH.",
    "PP_STALL_PREVENTION" to "Lembra das suas trocas para um Pokémon imune ao golpe, para não gastar PP à toa.",
    "PREDICT_MOVE" to "Tenta prever o seu golpe. Combina com OMNISCIENT.",
    "SMART_TERA" to "Decide melhor quando terastalizar (o padrão é usar sempre que puder).",
    "ASSUME_STAB" to "A IA conhece só os seus golpes do mesmo tipo do Pokémon (STAB).",
    "ASSUME_STATUS_MOVES" to "Tem chance de saber alguns golpes sem dano, além de Fake Out e Super Fang.",
    "ATTACKS_PARTNER" to "Só em duplas: a IA pode atacar o próprio parceiro de propósito.",
    "KNOW_OPPONENT_PARTY" to "Sabe as espécies do seu time, mas não golpes, itens ou habilidades não vistos.",
    "RANDOMIZE_SWITCHIN" to "Sorteia entre os candidatos de troca igualmente bons, em vez de pegar o último.",
    "RANDOMIZE_PARTY_INDICES" to "Embaralha a ordem do time, inclusive o primeiro Pokémon.",
    "ABILITY_OMNISCIENCE" to "A IA sabe a habilidade do seu Pokémon.",
    "ITEM_OMNISCIENCE" to "A IA sabe o item do seu Pokémon.",
    "MOVE_OMNISCIENCE" to "A IA sabe os golpes do seu Pokémon.",
    "DYNAMIC_FUNC" to "Para batalhas especiais com função de IA própria, definida por script (setdynamicaifunc).",
    "ROAMING" to "Uso interno do jogo para Pokémon errantes. Não é para trainers comuns.",
    "SAFARI" to "Uso interno do jogo na Safari Zone. Não é para trainers comuns.",
    "FIRST_BATTLE" to "Uso interno do jogo na primeira batalha. Não é para trainers comuns.",
    "BASIC_TRAINER" to "Trainer básico: não erra à toa, busca o nocaute e avalia os golpes.",
    "SMART_TRAINER" to "Trainer esperto: o básico, mais conhecer o seu time e trocar bem.",
    "PREDICTION" to "Tenta prever as suas trocas e os seus golpes.",
    "ASSUMPTIONS" to "Faz suposições sobre o seu time sem saber tudo.",
)
