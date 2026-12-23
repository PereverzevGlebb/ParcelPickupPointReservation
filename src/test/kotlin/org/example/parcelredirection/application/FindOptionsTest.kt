package org.example.parcelredirection.application

import org.example.parcelredirection.TestData
import org.example.parcelredirection.domain.ParcelStatus
import org.example.parcelredirection.domain.PointOption
import org.example.parcelredirection.parcel
import org.example.parcelredirection.pickupPoint
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.DynamicTest.dynamicTest
import org.junit.jupiter.api.TestFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class FindOptionsTest {

    private val service = RedirectionService(InitialData(TestData.parcels, TestData.points))

    @Test
    fun `P1 owner sees A then B`() {
        assertEquals(
            FindOptionsResult.Found(listOf(PointOption("A", 800), PointOption("B", 800))),
            service.findOptions("U1", "P1"),
        )
    }

    @Test
    fun `P2 owner sees C then A then B`() {
        assertEquals(
            FindOptionsResult.Found(listOf(PointOption("C", 100), PointOption("A", 800), PointOption("B", 800))),
            service.findOptions("U2", "P2"),
        )
    }

    @TestFactory
    fun `inaccessible parcels all give the same generic error`(): List<DynamicTest> =
        listOf(
            Triple("another owner's parcel", "U1", "P2"),
            Triple("another owner's parcel that is not in transit", "U2", "P3"),
            Triple("unknown parcel", "U1", "P999"),
            Triple("empty parcel id", "U1", ""),
            Triple("unknown caller", "U999", "P1"),
            Triple("empty caller", "", "P1"),
        ).map { (name, callerId, parcelId) ->
            dynamicTest(name) {
                val result = assertIs<FindOptionsResult.Rejected>(service.findOptions(callerId, parcelId))

                assertEquals(RedirectionError.ParcelNotFound, result.error)
                assertEquals("PARCEL_NOT_FOUND", result.error.code)
                assertEquals("Parcel not found.", result.error.message)
            }
        }

    @TestFactory
    fun `own parcel that is not in transit gives an empty list`(): List<DynamicTest> =
        listOf(ParcelStatus.DELIVERED, ParcelStatus.REDIRECTED).map { status ->
            dynamicTest(status.name) {
                val service = RedirectionService(
                    InitialData(listOf(parcel(id = "P", owner = "U", status = status)), listOf(pickupPoint())),
                )

                assertEquals(FindOptionsResult.Found(emptyList()), service.findOptions("U", "P"))
            }
        }

    @Test
    fun `eligible parcel without available points gives an empty list`() {
        val points = listOf(TestData.A.copy(slots = 0), TestData.B.copy(slots = 0), TestData.C, TestData.D, TestData.E)
        val service = RedirectionService(InitialData(TestData.parcels, points))

        assertEquals(FindOptionsResult.Found(emptyList()), service.findOptions("U1", "P1"))
    }

    @Test
    fun `find does not change state`() {
        val before = service.snapshot()

        service.findOptions("U1", "P1")
        service.findOptions("U1", "P2")
        service.findOptions("U1", "P3")

        assertEquals(before, service.snapshot())
        assertEquals(TestData.parcels.associateBy { it.id }, before.parcels)
        assertEquals(TestData.points.associateBy { it.id }, before.points)
    }
}
