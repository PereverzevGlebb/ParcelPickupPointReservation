package org.example.parcelredirection.application

import org.example.parcelredirection.TestData
import org.example.parcelredirection.domain.PointOption
import org.example.parcelredirection.parcel
import org.example.parcelredirection.pickupPoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** [CheckedService] verifies the invariants after every call and an unchanged state after every rejection. */
class RecoveryTest {

    private fun taskService() = CheckedService(TestData.parcels, TestData.points)

    private fun ConfirmResult.pointFull(): RedirectionError.PointFull =
        assertIs<RedirectionError.PointFull>(assertIs<ConfirmResult.Rejected>(this).error)

    @Test
    fun `full point gives the reason and the best alternative`() {
        val error = taskService().confirm("U1", "P1", "E", "k").pointFull()

        assertEquals("POINT_FULL", error.code)
        assertEquals("Pickup point is full. An alternative is available.", error.message)
        assertEquals(PointOption("A", 800), error.alternative)
    }

    @Test
    fun `no alternative is reported explicitly when all other points are full or incompatible`() {
        val service = CheckedService(
            parcels = TestData.parcels,
            points = listOf(TestData.A.copy(slots = 0), TestData.B.copy(slots = 0), TestData.C, TestData.D, TestData.E),
        )

        val error = service.confirm("U1", "P1", "A", "k").pointFull()

        assertEquals("POINT_FULL", error.code)
        assertEquals("Pickup point is full. No other eligible pickup points remain.", error.message)
        assertEquals(null, error.alternative)
    }

    @Test
    fun `alternative is the first find option, not a closer unavailable point`() {
        val service = CheckedService(
            parcels = listOf(parcel(id = "P", owner = "U", grams = 1000)),
            points = listOf(
                pickupPoint(id = "REQUESTED", slots = 0, meters = 10),
                pickupPoint(id = "FULL", slots = 0, meters = 20),
                pickupPoint(id = "LIGHT", maxGrams = 999, meters = 30),
                pickupPoint(id = "ABROAD", country = "DE", meters = 40),
                pickupPoint(id = "FAR", meters = 60),
                pickupPoint(id = "BEST", meters = 50),
            ),
        )

        val alternative = service.confirm("U", "P", "REQUESTED", "k").pointFull().alternative

        assertEquals(PointOption("BEST", 50), alternative)
        assertEquals(alternative, assertIs<FindOptionsResult.Found>(service.findOptions("U", "P")).options.first())
    }

    @Test
    fun `slot taken between find and confirm leads to an alternative that needs its own confirmation`() {
        val service = taskService()
        val options = assertIs<FindOptionsResult.Found>(service.findOptions("U1", "P1")).options
        assertEquals(listOf("A", "B"), options.map { it.pointId })
        service.confirm("U2", "P2", "A", "k").receipt()

        assertEquals(PointOption("B", 800), service.confirm("U1", "P1", "A", "k").pointFull().alternative)

        // Nothing was switched automatically, and the failed attempt left the key free for the alternative.
        assertEquals("B", service.confirm("U1", "P1", "B", "k").receipt().pointId)
    }

    @Test
    fun `suggested point is not reserved and a new suggestion follows once it is full`() {
        val service = CheckedService(
            parcels = listOf(parcel(id = "P", owner = "U"), parcel(id = "OTHER", owner = "V")),
            points = listOf(
                pickupPoint(id = "FIRST", slots = 0, meters = 100),
                pickupPoint(id = "SECOND", slots = 1, meters = 200),
                pickupPoint(id = "THIRD", slots = 1, meters = 300),
            ),
        )
        assertEquals("SECOND", service.confirm("U", "P", "FIRST", "k").pointFull().alternative?.pointId)

        service.confirm("V", "OTHER", "SECOND", "k").receipt()

        assertEquals(PointOption("THIRD", 300), service.confirm("U", "P", "SECOND", "k").pointFull().alternative)
    }
}
