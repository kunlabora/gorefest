package gorefest.shell.gameday

import gorefest.core.BggId
import gorefest.core.PlayLogged
import gorefest.core.PlayerId

/** One play log, in words: which game, who sat at the table, and for how long. */
/** [guests]: how many played without an account (U31). */
data class RecapLine(val game: String, val players: List<String>, val minutes: Int, val guests: Int = 0) {
    /** Who sat at the table, in words: "Tim, Anna + 2 without an account". */
    val who: String get() = whoPlayed(players, guests)
}

/** [names], then how many played without an account (U31), if any. */
fun whoPlayed(names: List<String>, guests: Int): String =
    (names + listOfNotNull(if (guests > 0) "+ $guests without an account" else null)).joinToString(", ").replace(", +", " +")

/** What was played at a game day: one line per play log, plus the totals. */
data class Recap(val lines: List<RecapLine>) {
    val games: Int get() = lines.size
    val minutes: Int get() = lines.sumOf { it.minutes }

    companion object {
        fun of(plays: List<PlayLogged>, gameName: (BggId) -> String?, playerName: (PlayerId) -> String?) = Recap(
            plays.map { play ->
                RecapLine(
                    game = gameName(play.game) ?: "A game",
                    players = play.players.map { playerName(it) ?: "someone" },
                    minutes = play.minutes,
                    guests = play.guests,
                )
            },
        )
    }
}
