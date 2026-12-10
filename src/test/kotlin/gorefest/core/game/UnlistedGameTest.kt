package gorefest.core.game

import gorefest.contract.Obligation
import gorefest.core.BggId
import gorefest.core.game.UnlistedGame.Problem
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class UnlistedGameTest {
    @Test
    @Obligation("SH-40")
    fun `a name, a player range and minutes in bounds can be added`() {
        UnlistedGame.problems("Kim's Castles", 2, 5, 45).shouldBeEmpty()
        UnlistedGame.problems("x".repeat(80), 1, 20, 5).shouldBeEmpty()
        UnlistedGame.problems("Solo", 1, 1, 1440).shouldBeEmpty()
    }

    @Test
    @Obligation("SH-40")
    fun `each wrong value says what is wrong`() {
        UnlistedGame.problems("   ", 2, 4, 30) shouldContainExactly setOf(Problem.NAME_MISSING)
        UnlistedGame.problems("x".repeat(81), 2, 4, 30) shouldContainExactly setOf(Problem.NAME_TOO_LONG)
        UnlistedGame.problems("A", 0, 4, 30) shouldContainExactly setOf(Problem.PLAYERS_OUT_OF_RANGE)
        UnlistedGame.problems("A", 2, 21, 30) shouldContainExactly setOf(Problem.PLAYERS_OUT_OF_RANGE)
        UnlistedGame.problems("A", null, 4, 30) shouldContainExactly setOf(Problem.PLAYERS_OUT_OF_RANGE)
        UnlistedGame.problems("A", 2, null, 30) shouldContainExactly setOf(Problem.PLAYERS_OUT_OF_RANGE)
        UnlistedGame.problems("A", 5, 4, 30) shouldContainExactly setOf(Problem.PLAYERS_THE_WRONG_WAY_ROUND)
        UnlistedGame.problems("A", 2, 4, 4) shouldContainExactly setOf(Problem.MINUTES_OUT_OF_RANGE)
        UnlistedGame.problems("A", 2, 4, 1441) shouldContainExactly setOf(Problem.MINUTES_OUT_OF_RANGE)
        UnlistedGame.problems("A", 2, 4, null) shouldContainExactly setOf(Problem.MINUTES_OUT_OF_RANGE)
        UnlistedGame.problems("", 0, 4, null) shouldContainExactly setOf(Problem.NAME_MISSING, Problem.PLAYERS_OUT_OF_RANGE, Problem.MINUTES_OUT_OF_RANGE)
    }

    @Test
    @Obligation("SH-39")
    fun `names that differ only in case and spacing are the same game`() {
        UnlistedGame.name("  Kim's   Castles ") shouldBe "Kim's Castles"
        UnlistedGame.sameName("kim's castles", " Kim's  Castles") shouldBe true
        UnlistedGame.sameName("Kim's Castles", "Kim's Castle") shouldBe false
    }

    @Test
    @Obligation("SH-44")
    fun `the game plays at every count in its range, for its minutes, and is not on BGG`() {
        val game = UnlistedGame.game(BggId(-1), " Kim's  Castles", 2, 4, 45)

        game.name shouldBe "Kim's Castles"
        game.onBgg shouldBe false
        game.goodPlayerCounts shouldBe setOf(2, 3, 4)
        game.minPlaytime shouldBe 45
        game.maxPlaytime shouldBe 45
        game.playingTime shouldBe 45
        game.popularityRank shouldBe null
        shouldThrow<IllegalArgumentException> { UnlistedGame.game(BggId(5), "A", 2, 4, 45) }
    }
}
