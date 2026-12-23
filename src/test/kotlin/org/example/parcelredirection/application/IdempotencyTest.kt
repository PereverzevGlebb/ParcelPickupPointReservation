package org.example.parcelredirection.application

import org.example.parcelredirection.TestData
import org.example.parcelredirection.parcel
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.DynamicTest.dynamicTest
import org.junit.jupiter.api.TestFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/** [CheckedService] verifies the invariants after every call and an unchanged state after every rejection. */
class IdempotencyTest {

    /** P4 is a second eligible parcel of U1; the task data has only one. */
    private fun newService() = CheckedService(
        parcels = TestData.parcels + parcel(id = "P4", owner = "U1", grams = 1000),
        points = TestData.points,
    )

    @Test
    fun `identical retry returns the original receipt even when the point is full`() {
        val service = newService()
        val first = service.confirm("U1", "P1", "A", "k1")
        first.receipt()
        val afterFirst = service.snapshot()
        assertEquals(0, afterFirst.points.getValue("A").slots)

        repeat(2) { assertEquals(first, service.confirm("U1", "P1", "A", "k1")) }

        assertEquals(afterFirst, service.snapshot())
    }

    @Test
    fun `identical retry does not consume another free slot`() {
        val service = newService()
        val first = service.confirm("U1", "P1", "B", "k1")
        first.receipt()

        assertEquals(first, service.confirm("U1", "P1", "B", "k1"))
        assertEquals(1, service.snapshot().points.getValue("B").slots)
    }

    @TestFactory
    fun `successful key with different own inputs is a conflict`(): List<DynamicTest> =
        listOf(
            Triple("another available point", "P1", "B"),
            Triple("unknown point", "P1", "Z"),
            Triple("incompatible point", "P1", "D"),
            Triple("full point", "P1", "E"),
            Triple("another eligible parcel, same point", "P4", "A"),
            Triple("another eligible parcel and point", "P4", "B"),
            Triple("another parcel that is not eligible", "P3", "A"),
        ).map { (name, parcelId, pointId) ->
            dynamicTest(name) {
                val service = newService()
                service.confirm("U1", "P1", "A", "k1").receipt()

                assertEquals("REQUEST_KEY_CONFLICT", service.confirm("U1", parcelId, pointId, "k1").errorCode())
            }
        }

    @Test
    fun `failed attempts do not reserve the key`() {
        val service = newService()

        assertEquals("PARCEL_NOT_FOUND", service.confirm("U1", "P2", "A", "k").errorCode())
        assertEquals("PARCEL_NOT_ELIGIBLE", service.confirm("U1", "P3", "A", "k").errorCode())
        assertEquals("POINT_NOT_FOUND", service.confirm("U1", "P1", "Z", "k").errorCode())
        assertEquals("POINT_NOT_ELIGIBLE", service.confirm("U1", "P1", "D", "k").errorCode())
        assertEquals("POINT_FULL", service.confirm("U1", "P1", "E", "k").errorCode())

        assertEquals("B", service.confirm("U1", "P1", "B", "k").receipt().pointId)
    }

    @Test
    fun `key rejected for a redirected parcel can be used for another parcel`() {
        val service = newService()
        service.confirm("U1", "P1", "A", "k1").receipt()
        assertEquals("PARCEL_ALREADY_REDIRECTED", service.confirm("U1", "P1", "B", "k2").errorCode())

        assertEquals("P4", service.confirm("U1", "P4", "B", "k2").receipt().parcelId)
    }

    @Test
    fun `equal keys of different callers are independent`() {
        val service = newService()

        val first = service.confirm("U1", "P1", "B", "k1")
        val second = service.confirm("U2", "P2", "B", "k1")

        assertNotEquals(first.receipt(), second.receipt())
        assertEquals(first, service.confirm("U1", "P1", "B", "k1"))
        assertEquals(second, service.confirm("U2", "P2", "B", "k1"))
    }

    @Test
    fun `another caller cannot obtain a receipt with the owner's request`() {
        val service = newService()
        service.confirm("U1", "P1", "A", "k1").receipt()

        assertEquals(
            ConfirmResult.Rejected(RedirectionError.ParcelNotFound),
            service.confirm("U2", "P1", "A", "k1"),
        )
    }

    @Test
    fun `successful key with an inaccessible parcel gives the generic error`() {
        val service = newService()
        service.confirm("U1", "P1", "A", "k1").receipt()

        val notFound = ConfirmResult.Rejected(RedirectionError.ParcelNotFound)
        assertEquals(notFound, service.confirm("U1", "P2", "A", "k1"))
        assertEquals(notFound, service.confirm("U1", "P999", "A", "k1"))
    }

    @TestFactory
    fun `keys are compared exactly`(): List<DynamicTest> =
        listOf(" k", "k ", "K").map { otherKey ->
            dynamicTest("'$otherKey' differs from 'k'") {
                val service = newService()
                service.confirm("U1", "P1", "A", "k").receipt()

                assertEquals("PARCEL_ALREADY_REDIRECTED", service.confirm("U1", "P1", "A", otherKey).errorCode())
                assertEquals("P4", service.confirm("U1", "P4", "B", otherKey).receipt().parcelId)
            }
        }
}
