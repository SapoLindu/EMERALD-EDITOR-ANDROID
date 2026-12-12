package com.sapolindu.emeraldeditor.trainers

/** Tabelas de src/data/trainer_battle_music.h, no mesmo formato do editor desktop. */
data class Overrides(val battle: Map<String, String> = emptyMap(), val encounter: Map<String, String> = emptyMap())

fun parseOverrides(text: String): Overrides {
    fun table(name: String): Map<String, String> {
        val body = text.replace("\r", "").substringAfter("$name[]", "").substringBefore("\n};")
        return Regex("""\[(TRAINER_\w+)]\s*=\s*(MUS_\w+)""").findAll(body).associate { it.groupValues[1] to it.groupValues[2] }
    }
    return Overrides(table("sTrainerBattleMusicOverride"), table("sTrainerEncounterMusicOverride"))
}

fun formatOverrides(o: Overrides): String {
    fun table(getter: String, name: String, map: Map<String, String>): String {
        val body = map.toSortedMap().entries.joinToString("") { "    [${it.key}] = ${it.value},\n" }.ifEmpty { "    0,\n" }
        return "static const u16 $name[] =\n{\n$body};\n\n" +
            "static inline u16 $getter(u16 trainerId)\n{\n    return trainerId < ARRAY_COUNT($name) ? $name[trainerId] : 0;\n}\n\n"
    }
    return "// AUTO-GERADO por trainer_tool_web.py - nao edite a mao (use a aba Musica).\n" +
        "// getters retornam 0 se o trainer nao tem musica propria\n" +
        "#ifndef GUARD_TRAINER_BATTLE_MUSIC_H\n#define GUARD_TRAINER_BATTLE_MUSIC_H\n\n" +
        "#include \"constants/opponents.h\"\n#include \"constants/songs.h\"\n\n" +
        table("GetTrainerBattleMusicOverride", "sTrainerBattleMusicOverride", o.battle) +
        table("GetTrainerEncounterMusicOverride", "sTrainerEncounterMusicOverride", o.encounter) +
        "#endif // GUARD_TRAINER_BATTLE_MUSIC_H\n"
}

/*
 * Ligacao das musicas proprias com o codigo do jogo. O .h so guarda as tabelas: quem toca e o jogo,
 * em PlayTrainerEncounterMusic (battle_setup.c) e GetBattleBGM (pokemon.c).
 */

const val ENCOUNTER_GETTER = "GetTrainerEncounterMusicOverride"
const val BATTLE_GETTER = "GetTrainerBattleMusicOverride"
private const val MUSIC_INCLUDE = "#include \"data/trainer_battle_music.h\""

private fun opponent(code: String) =
    if ("TRAINER_BATTLE_PARAM" in code) "TRAINER_BATTLE_PARAM.opponentA" else "gTrainerBattleOpponent_A"

/** Poe o include logo acima da funcao (ali tudo o que o .h usa ja foi incluido). */
private fun withInclude(code: String, functionStart: Int): String {
    if (MUSIC_INCLUDE in code) return code
    return code.substring(0, functionStart) + "$MUSIC_INCLUDE\n\n" + code.substring(functionStart)
}

private fun function(code: String, signature: String, file: String): MatchResult =
    checkNotNull(Regex("""(?m)^[A-Za-z0-9_ ]*\b$signature\s*\(void\)\s*\{[ \t]*\n""").find(code)) {
        "Não achei a função $signature em src/$file."
    }

/** battle_setup.c: a musica propria de encontro vale antes da musica do grupo. */
fun hookEncounterMusic(source: String): String {
    if (ENCOUNTER_GETTER in source) return source
    val code = source.replace("\r\n", "\n")
    val start = function(code, "PlayTrainerEncounterMusic", "battle_setup.c")
    val end = code.indexOf("\n}", start.range.last)
    val use = code.indexOf("GetTrainerEncounterMusicId(trainerId", start.range.last)
    check(use in 0 until end) { "PlayTrainerEncounterMusic está diferente do esperado; ligue à mão." }
    val at = code.lastIndexOf('\n', use) + 1
    val hook = "    // musica propria do trainer (Emerald Editor)\n" +
        "    if ($ENCOUNTER_GETTER(trainerId))\n    {\n" +
        "        PlayNewMapMusic($ENCOUNTER_GETTER(trainerId));\n        return;\n    }\n\n"
    val out = withInclude(code.substring(0, at) + hook + code.substring(at), start.range.first)
    return if ("\r\n" in source) out.replace("\n", "\r\n") else out
}

/** pokemon.c: a musica propria de batalha vale so em batalha comum contra trainer. */
fun hookBattleMusic(source: String): String {
    if (BATTLE_GETTER in source) return source
    val code = source.replace("\r\n", "\n")
    val start = function(code, "GetBattleBGM", "pokemon.c")
    val opponent = opponent(code)
    val hook = "    // musica propria do trainer (Emerald Editor)\n" +
        "    if ((gBattleTypeFlags & BATTLE_TYPE_TRAINER)\n" +
        "     && !(gBattleTypeFlags & (BATTLE_TYPE_LINK | BATTLE_TYPE_RECORDED_LINK | BATTLE_TYPE_FRONTIER | BATTLE_TYPE_TRAINER_HILL))\n" +
        "     && $BATTLE_GETTER($opponent))\n" +
        "        return $BATTLE_GETTER($opponent);\n\n"
    val at = start.range.last + 1
    var out = withInclude(code.substring(0, at) + hook + code.substring(at), start.range.first)
    if ("#include \"battle_setup.h\"" !in out) out = "#include \"global.h\"\n".let { global ->
        check(global in out) { "src/pokemon.c está diferente do esperado; ligue à mão." }
        out.replaceFirst(global, global + "#include \"battle_setup.h\"\n")
    }
    return if ("\r\n" in source) out.replace("\n", "\r\n") else out
}
