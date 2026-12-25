package com.directgames.core

/** How a game's threads wait for each other. */
enum class Sync(val title: String, val id: String, val environment: Map<String, String>) {
    ESYNC("esync", "esync", mapOf("WINEESYNC" to "1")),
    NTSYNC("ntsync", "ntsync", mapOf("WINENTSYNC" to "1", "WINEESYNC" to "1")),
    SERVER("Wine server", "server", mapOf("WINEESYNC" to "0"));

    companion object {
        val names = setOf("WINEESYNC", "WINENTSYNC", "WINEFSYNC")
        fun byId(id: String?) = entries.firstOrNull { it.id == id }
        fun of(game: GameEntry) = byId(game.sync) ?: byId(Settings.sync) ?: Fixes.sync(Fixes.of(game)) ?: ESYNC
    }
}
