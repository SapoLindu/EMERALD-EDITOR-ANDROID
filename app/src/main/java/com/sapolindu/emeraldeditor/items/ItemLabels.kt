package com.sapolindu.emeraldeditor.items

/* Nomes em português (os mesmos do editor do PC). Valor fora da tabela aparece com o nome da constante. */

val POCKET_NAMES = mapOf(
    "POCKET_ITEMS" to "Itens",
    "POCKET_POKE_BALLS" to "Poké Balls",
    "POCKET_TM_HM" to "TMs/HMs",
    "POCKET_BERRIES" to "Berries",
    "POCKET_KEY_ITEMS" to "Itens-chave",
)

class UseTypeInfo(val pt: String, val help: String)

val USE_TYPES = mapOf(
    "ITEM_USE_BAG_MENU" to UseTypeInfo("Menu da bolsa", "Sem callback de saída: o item fica no menu da bolsa (comentário do código). Ex.: Poké Ball."),
    "ITEM_USE_PARTY_MENU" to UseTypeInfo("Menu do time (escolhe Pokémon)", "Abre o menu do time para escolher o Pokémon (pelo nome). Ex.: Oran Berry."),
    "ITEM_USE_FIELD" to UseTypeInfo("Uso direto no campo", "Uso direto no mapa, sem escolher Pokémon (pelo nome). Ex.: Mach Bike."),
    "ITEM_USE_MAIL" to UseTypeInfo("Carta (mail)", "Item de carta (pelo nome)."),
    "ITEM_USE_PBLOCK_CASE" to UseTypeInfo("Pokéblock Case", "Abre o Pokéblock Case (pelo nome)."),
    "ITEM_USE_PARTY_MENU_MOVES" to UseTypeInfo("Menu do time, escolhe golpe", "Menu do time seguido de escolha de golpe (pelo nome)."),
    "ITEM_USE_BATTLER" to UseTypeInfo("Em batalha: escolhe Pokémon", "Escolhe sozinho em Singles; em Doubles deixa escolher no menu do time (comentário do código)."),
)

val ITEM_FIELD_LABELS = mapOf(
    "price" to "Preço",
    "pocket" to "Bolsa",
    "type" to "Tipo de uso",
    "sortType" to "Ordenação na bolsa",
    "fieldUseFunc" to "Função de uso no campo",
    "battleUsage" to "Uso em batalha",
    "holdEffect" to "Efeito ao segurar",
    "holdEffectParam" to "Parâmetro do efeito",
    "importance" to "Importância (0-3 ou símbolo)",
    "flingPower" to "Poder de arremesso (0-255)",
    "notConsumed" to "Não é consumido ao usar",
)

private fun short(sym: String, prefix: String) = if (sym.startsWith(prefix)) sym.substring(prefix.length) else sym

fun pocketDisplay(sym: String) = POCKET_NAMES[sym]?.let { "$it  [${short(sym, "POCKET_")}]" } ?: short(sym, "POCKET_")
fun useTypeDisplay(sym: String) = USE_TYPES[sym]?.let { "${it.pt}  [${short(sym, "ITEM_USE_")}]" } ?: short(sym, "ITEM_USE_")
fun useTypeHelp(sym: String): String = when {
    sym.isEmpty() -> ""
    USE_TYPES.containsKey(sym) -> USE_TYPES.getValue(sym).help
    sym.startsWith("ITEM_USE_") -> "Tipo novo do projeto (sem descrição na tabela do editor)."
    else -> "Valor fora da lista de tipos do projeto (macro ou expressão). Só troque se souber o que faz."
}
fun battleDisplay(sym: String) = short(sym, "EFFECT_ITEM_")
fun fieldFuncDisplay(sym: String) = short(sym, "ItemUseOutOfBattle_")
fun sortDisplay(sym: String) = short(sym, "ITEM_TYPE_")

// ---- efeito ao segurar

private val HOLD_BY_SYM: Map<String, HoldInfo> = HOLD_INFO.associateBy { it.sym }

fun holdShort(full: String) = short(full, "HOLD_EFFECT_")
fun holdInfoFor(full: String): HoldInfo? = HOLD_BY_SYM[holdShort(full)]

fun holdDisplay(full: String): String {
    if (full.isEmpty()) return holdDisplay("HOLD_EFFECT_NONE")
    val hi = holdInfoFor(full) ?: return holdShort(full)
    return "${hi.pt}  [${holdShort(full)}]"
}

fun holdParamHint(full: String): String {
    if (full.isEmpty()) return "não usa parâmetro (deixe vazio)"
    val hi = holdInfoFor(full) ?: return "número ou constante (depende do efeito)"
    return hi.param
}

fun holdWhat(full: String): String = holdInfoFor(full)?.what.orEmpty()
