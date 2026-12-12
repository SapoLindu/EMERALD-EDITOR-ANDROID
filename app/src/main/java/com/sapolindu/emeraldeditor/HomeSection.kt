package com.sapolindu.emeraldeditor

/** Botoes da Home. Mesmos nomes e ordem da HomeScreen do Emerald Editor no PC. */
enum class HomeSection(val label: String, val emoji: String, val note: String = "") {
    POKEMON("Pokémon", "\uD83D\uDC32"),
    TRAINERS("Trainers", "\uD83C\uDFAF"),
    OW_SPRITES("Sprites OW", "\uD83E\uDDCD"),
    MOVES("Moves", "\u2694\uFE0F"),
    ITEMS("Items", "\uD83C\uDF92"),
    MAPS("Maps", "\uD83D\uDDFA\uFE0F", "Só no PC por enquanto"),
}
