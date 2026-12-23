package org.example.parcelredirection.application

import org.example.parcelredirection.domain.Parcel
import org.example.parcelredirection.domain.PickupPoint
import org.example.parcelredirection.parcel
import org.example.parcelredirection.pickupPoint
import org.junit.jupiter.api.Timeout
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Each round starts all threads together on fresh data. Every thread then walks through the same sequence of
 * contests, so one round gives many chances for calls to overlap instead of only the first one after the barrier.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class RedirectionServiceRaceTest {

    private val executor = Executors.newCachedThreadPool { task -> Thread(task).apply { isDaemon = true } }

    @AfterTest
    fun stopThreads() {
        executor.shutdownNow()
    }

    @Test
    fun `last slot is given to exactly one of many parcels`() = repeat(ROUNDS) {
        val round = Round(
            parcels = forEachContestAndThread { c, t -> parcel(id = "P$c-$t", owner = "U$t") },
            points = List(CONTESTS) { contest -> pickupPoint(id = "X$contest", slots = 1) },
        )

        val contests = round.runContests { contest, thread ->
            confirm("U$thread", "P$contest-$thread", "X$contest", "k$contest")
        }

        contests.forEachIndexed { contest, results ->
            assertSingleWinner(results, "POINT_FULL")
            results.filterIsInstance<ConfirmResult.Rejected>().forEach { rejected ->
                val error = assertIs<RedirectionError.PointFull>(rejected.error)
                assertNotEquals("X$contest", error.alternative?.pointId)
            }
        }
        assertTrue(round.verifiedSnapshot().points.values.all { it.slots == 0 })
    }

    @Test
    fun `number of receipts equals the number of slots when parcels outnumber them`() = repeat(ROUNDS) {
        val slots = THREADS * CONTESTS / 2
        val round = Round(
            parcels = forEachContestAndThread { c, t -> parcel(id = "P$c-$t", owner = "U$t") },
            points = listOf(pickupPoint(id = "X", slots = slots)),
        )

        val results = round.runContests { contest, thread ->
            confirm("U$thread", "P$contest-$thread", "X", "k$contest")
        }.flatten()

        assertEquals(slots, results.count { it is ConfirmResult.Confirmed })
        val pointFull = ConfirmResult.Rejected(RedirectionError.PointFull(alternative = null))
        assertEquals(results.size - slots, results.count { it == pointFull })
        assertEquals(0, round.verifiedSnapshot().points.getValue("X").slots)
    }

    @Test
    fun `one parcel is redirected once when confirmed for different points with different keys`() = repeat(ROUNDS) {
        val round = Round(
            parcels = List(CONTESTS) { contest -> parcel(id = "P$contest", owner = "U") },
            points = List(THREADS) { thread -> pickupPoint(id = "X$thread", slots = CONTESTS) },
        )

        val contests = round.runContests { contest, thread ->
            confirm("U", "P$contest", "X$thread", "k$contest-$thread")
        }

        contests.forEach { assertSingleWinner(it, "PARCEL_ALREADY_REDIRECTED") }
        assertEquals(CONTESTS, round.verifiedSnapshot().receipts.size)
    }

    @Test
    fun `identical requests all get the same receipt and consume one slot`() = repeat(ROUNDS) {
        val round = Round(
            parcels = List(CONTESTS) { contest -> parcel(id = "P$contest", owner = "U") },
            points = listOf(pickupPoint(id = "X", slots = THREADS * CONTESTS)),
        )

        val contests = round.runContests { contest, _ -> confirm("U", "P$contest", "X", "k$contest") }

        contests.forEach { results -> assertEquals(1, results.map { it.receipt() }.distinct().size) }
        assertEquals((THREADS - 1) * CONTESTS, round.verifiedSnapshot().points.getValue("X").slots)
    }

    @Test
    fun `one key with different inputs succeeds once and conflicts otherwise`() = repeat(ROUNDS) {
        val round = Round(
            parcels = forEachContestAndThread { contest, thread -> parcel(id = "P$contest-$thread", owner = "U") },
            points = List(THREADS) { thread -> pickupPoint(id = "X$thread", slots = CONTESTS) },
        )

        val contests = round.runContests { contest, thread ->
            confirm("U", "P$contest-$thread", "X$thread", "k$contest")
        }

        contests.forEach { assertSingleWinner(it, "REQUEST_KEY_CONFLICT") }
        assertEquals(CONTESTS, round.verifiedSnapshot().receipts.size)
    }

    @Test
    fun `find during a confirm never sees a partially applied redirection`() = repeat(ROUNDS) {
        // Each contest has its own country, so its parcel is compatible only with its own two points.
        val round = Round(
            parcels = List(CONTESTS) { contest -> parcel(id = "P$contest", owner = "U", country = "C$contest") },
            points = List(CONTESTS) { contest ->
                listOf(
                    pickupPoint(id = "X$contest", country = "C$contest", slots = 1, meters = 100),
                    pickupPoint(id = "Y$contest", country = "C$contest", slots = 1, meters = 200),
                )
            }.flatten(),
        )
        val contestStart = CyclicBarrier(THREADS)

        // One thread confirms while the others keep searching until they see the parcel redirected.
        val contests = round.runContests { contest, thread ->
            contestStart.await(WAIT_SECONDS, TimeUnit.SECONDS)
            val seen = mutableSetOf<List<String>>()
            if (thread == 0) {
                confirm("U", "P$contest", "X$contest", "k$contest").receipt()
            } else {
                do {
                    val found = assertIs<FindOptionsResult.Found>(findOptions("U", "P$contest"))
                    seen += found.options.map { it.pointId }
                    Thread.yield()
                } while (found.options.isNotEmpty() && !Thread.currentThread().isInterrupted)
            }
            seen
        }

        contests.forEachIndexed { contest, seenByThread ->
            val allowed = setOf(listOf("X$contest", "Y$contest"), emptyList())
            assertEquals(emptySet(), seenByThread.flatten().toSet() - allowed, "Find saw a partial state")
        }
        assertEquals(CONTESTS, round.verifiedSnapshot().receipts.size)
    }

    @Test
    fun `every snapshot taken during confirms is consistent`() = repeat(ROUNDS) {
        val total = THREADS * CONTESTS
        val round = Round(
            parcels = forEachContestAndThread { c, t -> parcel(id = "P$c-$t", owner = "U$t") },
            points = List(4) { pickupPoint(id = "X$it", slots = total) },
        )
        val activeWriters = AtomicInteger(THREADS)
        val partialStateSeen = CountDownLatch(1)

        val writers = List(THREADS) { thread ->
            {
                try {
                    repeat(CONTESTS) { contest ->
                        // Hold the second half back until the reader has really observed work in progress.
                        if (contest == CONTESTS / 2) {
                            assertTrue(partialStateSeen.await(WAIT_SECONDS, TimeUnit.SECONDS), "No partial snapshot")
                        }
                        round.service.confirm("U$thread", "P$contest-$thread", "X${contest % 4}", "k$contest").receipt()
                    }
                } finally {
                    activeWriters.decrementAndGet()
                }
            }
        }
        val reader = {
            try {
                var previous = round.initial
                while (activeWriters.get() > 0) {
                    val current = round.service.snapshot()
                    assertInvariants(round.initial, current)
                    assertReceiptsPreserved(previous, current)
                    if (current.receipts.size in 1 until total) partialStateSeen.countDown()
                    previous = current
                }
            } finally {
                partialStateSeen.countDown()
            }
        }

        runTogether(writers + reader)

        assertEquals(total, round.verifiedSnapshot().receipts.size)
    }

    private inner class Round(parcels: List<Parcel>, points: List<PickupPoint>) {
        val service = RedirectionService(InitialData(parcels, points))
        val initial = service.snapshot()

        /** Returns the results grouped by contest, one per thread. */
        fun <T> runContests(call: RedirectionService.(contest: Int, thread: Int) -> T): List<List<T>> {
            val byThread = runTogether(
                List(THREADS) { thread -> { List(CONTESTS) { contest -> service.call(contest, thread) } } },
            )
            return List(CONTESTS) { contest -> byThread.map { it[contest] } }
        }

        fun verifiedSnapshot(): StateSnapshot = service.snapshot().also { assertInvariants(initial, it) }
    }

    /** Runs every task in its own thread with a common start; a failure in any of them fails the test. */
    private fun <T> runTogether(tasks: List<() -> T>): List<T> {
        val start = CyclicBarrier(tasks.size)
        return tasks
            .map { task ->
                executor.submit(
                    Callable {
                        start.await(WAIT_SECONDS, TimeUnit.SECONDS)
                        task()
                    },
                )
            }
            .map { it.get() }
    }

    private fun assertSingleWinner(results: List<ConfirmResult>, expectedLoserCode: String) {
        val (winners, losers) = results.partition { it is ConfirmResult.Confirmed }
        assertEquals(1, winners.size, "Exactly one confirm must succeed")
        assertEquals(List(THREADS - 1) { expectedLoserCode }, losers.map { it.errorCode() })
    }

    private fun <T> forEachContestAndThread(create: (contest: Int, thread: Int) -> T): List<T> =
        List(CONTESTS) { contest -> List(THREADS) { thread -> create(contest, thread) } }.flatten()

    private companion object {
        const val THREADS = 8
        const val CONTESTS = 20
        const val ROUNDS = 200
        const val WAIT_SECONDS = 10L
    }
}
