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
