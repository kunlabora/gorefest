package gorefest.core.game

import gorefest.core.BggId

/**
 * A game that isn't on BGG (a friend's own design, U28), added by a player for everyone. It is a [Game] like any other,
 * with an id below zero, so the shelf, wishes, comparisons and matching need nothing new. Only its name, player range and
 * typical time are known; the taste model learns it from comparisons alone.
 */
object UnlistedGame {
    const val MAX_NAME_LENGTH = 80
    const val MAX_PLAYERS = 20
    const val MIN_MINUTES = 5
    const val MAX_MINUTES = 1440

    enum class Problem { NAME_MISSING, NAME_TOO_LONG, PLAYERS_OUT_OF_RANGE, PLAYERS_THE_WRONG_WAY_ROUND, MINUTES_OUT_OF_RANGE }

    /** The name as it is stored and compared: trimmed, with runs of whitespace as one space. */
    fun name(typed: String): String = typed.trim().replace(Regex("\\s+"), " ")

    /** Two names are the same game when they only differ in case and spacing. */
    fun sameName(a: String, b: String): Boolean = name(a).equals(name(b), ignoreCase = true)

    /** What is wrong with the form's values; null numbers are ones that weren't numbers. Empty when it can be added. */
    fun problems(name: String, minPlayers: Int?, maxPlayers: Int?, minutes: Int?): Set<Problem> = buildSet {
        val n = name(name)
        if (n.isEmpty()) add(Problem.NAME_MISSING)
        if (n.length > MAX_NAME_LENGTH) add(Problem.NAME_TOO_LONG)
        val players = listOfNotNull(minPlayers, maxPlayers).filter { it in 1..MAX_PLAYERS }
        if (players.size < 2) add(Problem.PLAYERS_OUT_OF_RANGE)
        else if (players[0] > players[1]) add(Problem.PLAYERS_THE_WRONG_WAY_ROUND)
        if (minutes == null || minutes !in MIN_MINUTES..MAX_MINUTES) add(Problem.MINUTES_OUT_OF_RANGE)
    }

    /** The game, for values [problems] has nothing against. Every player count in the range counts as a good one. */
    fun game(id: BggId, name: String, minPlayers: Int, maxPlayers: Int, minutes: Int): Game {
        require(id.value < 0) { "Games not on BGG have ids below zero" }
        return Game(
            id = id, name = name(name), minPlayers = minPlayers, maxPlayers = maxPlayers,
            minPlaytime = minutes, maxPlaytime = minutes, playingTime = minutes,
        )
    }
}
