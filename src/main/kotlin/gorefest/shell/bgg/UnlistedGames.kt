package gorefest.shell.bgg

import gorefest.core.BggId
import gorefest.core.PlayerId
import gorefest.core.game.Game
import gorefest.core.game.UnlistedGame
import gorefest.shell.db.Database
import gorefest.shell.db.Tx
import kotlinx.serialization.json.Json
import java.sql.Timestamp
import java.time.Instant
import kotlin.uuid.toJavaUuid
import kotlin.uuid.toKotlinUuid

/**
 * Games that aren't on BGG (U28), kept in the `games` table beside BGG's with ids below zero, and who added each one,
 * so only they can edit it (U29). Every change also goes into the [catalog], where search and the pages read games.
 */
class UnlistedGames(private val db: Database, private val catalog: Catalog) {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Adds a game that isn't on BGG, for everyone, as added [by] that player, and gives it back; when a game by that name
     * (ignoring case and spacing) is already there, added or known from BGG, gives that one back unchanged instead.
     * The values must have no [UnlistedGame.problems].
     */
    suspend fun add(name: String, minPlayers: Int, maxPlayers: Int, minutes: Int, by: PlayerId, at: Instant): Game {
        val game = db.transaction {
            lockUnlisted()
            gameNamed(name) ?: run {
                val connection = contextOf<Tx>().connection
                val id = connection.prepareStatement("select -nextval('unlisted_game_ids')").use { st -> st.executeQuery().use { it.next(); it.getInt(1) } }
                val created = UnlistedGame.game(BggId(id), name, minPlayers, maxPlayers, minutes)
                connection.prepareStatement("insert into games (bgg_id, data, fetched_at, added_by) values (?, ?::jsonb, ?, ?)").use { st ->
                    st.setInt(1, id)
                    st.setString(2, json.encodeToString(Game.serializer(), created))
                    st.setTimestamp(3, Timestamp.from(at))
                    st.setObject(4, by.value.toJavaUuid())
                    st.executeUpdate()
                }
                created
            }
        }
        catalog.remember(game)
        return game
    }

    /** Who added a game that isn't on BGG (U29); null for BGG's games, older ones, and once the adder's account is gone. */
    suspend fun addedBy(id: BggId): PlayerId? {
        if (id.value >= 0) return null
        return db.transaction {
            contextOf<Tx>().connection.prepareStatement("select added_by from games where bgg_id = ?").use { st ->
                st.setInt(1, id.value)
                st.executeQuery().use { rs -> if (rs.next()) rs.getObject(1, java.util.UUID::class.java)?.toKotlinUuid()?.let(::PlayerId) else null }
            }
        }
    }

    /** The games not on BGG that [player] added, as they are now (for their data file). */
    suspend fun addedBy(player: PlayerId): List<Game> = db.transaction {
        contextOf<Tx>().connection.prepareStatement("select bgg_id from games where added_by = ?").use { st ->
            st.setObject(1, player.value.toJavaUuid())
            st.executeQuery().use { rs -> buildList { while (rs.next()) add(BggId(rs.getInt(1))) } }
        }
    }.mapNotNull { catalog[it] }

    sealed interface Edit {
        data class Edited(val game: Game) : Edit
        /** Not a game [by] added (or no such game): looks the same as no game at all. */
        data object NotYours : Edit
        /** Another game already has that name (ignoring case and spacing). */
        data class NameTaken(val other: Game) : Edit
    }

    /**
     * Changes the name, players and minutes of a game that isn't on BGG, only for the player who added it (U29). The id
     * stays, so the shelves, hearts, comparisons and plays keep it. The values must have no [UnlistedGame.problems].
     */
    suspend fun edit(id: BggId, by: PlayerId, name: String, minPlayers: Int, maxPlayers: Int, minutes: Int, at: Instant): Edit {
        if (id.value >= 0) return Edit.NotYours
        val edit = db.transaction {
            lockUnlisted()
            val connection = contextOf<Tx>().connection
            val mine = connection.prepareStatement("select 1 from games where bgg_id = ? and added_by = ?").use { st ->
                st.setInt(1, id.value)
                st.setObject(2, by.value.toJavaUuid())
                st.executeQuery().use { it.next() }
            }
            val other = gameNamed(name)?.takeIf { it.id != id }
            when {
                !mine -> Edit.NotYours
                other != null -> Edit.NameTaken(other)
                else -> {
                    val edited = UnlistedGame.game(id, name, minPlayers, maxPlayers, minutes)
                    connection.prepareStatement("update games set data = ?::jsonb, fetched_at = ? where bgg_id = ?").use { st ->
                        st.setString(1, json.encodeToString(Game.serializer(), edited))
                        st.setTimestamp(2, Timestamp.from(at))
                        st.setInt(3, id.value)
                        st.executeUpdate()
                    }
                    // Still under the lock, so two saves at once land in memory in the order they reach the table.
                    catalog.remember(edited)
                    Edit.Edited(edited)
                }
            }
        }
        return edit
    }

    /** One at a time, so two people adding or renaming to the same name at once can't both get it. */
    context(tx: Tx)
    private fun lockUnlisted() = tx.connection.prepareStatement("select pg_advisory_xact_lock(hashtext('unlisted_games'))").use { it.execute() }

    /** The game by that name (ignoring case and spacing), added or from BGG, as stored. */
    context(tx: Tx)
    private fun gameNamed(name: String): Game? = tx.connection.prepareStatement("select data from games").use { st ->
        st.executeQuery().use { rs ->
            generateSequence { if (rs.next()) json.decodeFromString(Game.serializer(), rs.getString(1)) else null }
                .firstOrNull { UnlistedGame.sameName(it.name, name) }
        }
    }
}
