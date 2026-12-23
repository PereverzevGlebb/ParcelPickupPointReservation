package org.example.parcelredirection.domain

import org.example.parcelredirection.TestData
import org.example.parcelredirection.parcel
import org.example.parcelredirection.pickupPoint
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.DynamicTest.dynamicTest
import org.junit.jupiter.api.TestFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EligibilityRulesTest {

    @TestFactory
    fun `only in-transit parcels are eligible`(): List<DynamicTest> {
        val expected = mapOf(
            ParcelStatus.IN_TRANSIT to true,
            ParcelStatus.DELIVERED to false,
            ParcelStatus.REDIRECTED to false,
        )
        return ParcelStatus.entries.map { status ->
            dynamicTest(status.name) {
                assertEquals(expected[status], EligibilityRules.isEligible(parcel(status = status)))
            }
        }
    }

    @Test
    fun `point is compatible when parcel weight equals the limit`() {
        val parcel = parcel(grams = 5000)
        val point = pickupPoint(maxGrams = 5000)

        assertTrue(EligibilityRules.isCompatible(parcel, point))
        assertEquals(listOf(point), EligibilityRules.availablePoints(parcel, listOf(point)))
    }

    @Test
    fun `point is incompatible when parcel is one gram over the limit`() {
        val parcel = parcel(grams = 5001)
        val point = pickupPoint(maxGrams = 5000)

        assertFalse(EligibilityRules.isCompatible(parcel, point))
        assertEquals(emptyList(), EligibilityRules.availablePoints(parcel, listOf(point)))
    }

    @Test
    fun `point in another country is incompatible`() {
        val parcel = parcel(country = "PL")
        val point = pickupPoint(country = "DE")

        assertFalse(EligibilityRules.isCompatible(parcel, point))
        assertEquals(emptyList(), EligibilityRules.availablePoints(parcel, listOf(point)))
    }

    @Test
    fun `country comparison is case sensitive`() {
        assertFalse(EligibilityRules.isCompatible(parcel(country = "PL"), pickupPoint(country = "pl")))
    }

    @Test
    fun `full point is compatible but not available`() {
        val parcel = parcel()
        val point = pickupPoint(slots = 0)

        assertTrue(EligibilityRules.isCompatible(parcel, point))
        assertFalse(EligibilityRules.hasFreeSlot(point))
        assertEquals(emptyList(), EligibilityRules.availablePoints(parcel, listOf(point)))
    }

    @Test
    fun `available points are sorted by meters then by id as a string`() {
        val near = pickupPoint(id = "Z", meters = 100)
        val a10 = pickupPoint(id = "A10", meters = 800)
        val a2 = pickupPoint(id = "A2", meters = 800)
        val far = pickupPoint(id = "A1", meters = 1000)
        val expected = listOf(near, a10, a2, far)

        listOf(
            listOf(near, a10, a2, far),
            listOf(far, a2, a10, near),
            listOf(a2, far, near, a10),
        ).forEach { input ->
            assertEquals(expected, EligibilityRules.availablePoints(parcel(), input))
        }
    }

    @Test
    fun `id ordering is case sensitive`() {
        val lower = pickupPoint(id = "a")
        val upper = pickupPoint(id = "B")

        assertEquals(listOf(upper, lower), EligibilityRules.availablePoints(parcel(), listOf(lower, upper)))
    }

    @Test
    fun `task data gives A then B for P1`() {
        assertEquals(
            listOf(TestData.A, TestData.B),
            EligibilityRules.availablePoints(TestData.P1, TestData.points),
        )
    }

    @Test
    fun `task data gives C then A then B for P2`() {
        assertEquals(
            listOf(TestData.C, TestData.A, TestData.B),
            EligibilityRules.availablePoints(TestData.P2, TestData.points),
        )
    }

    @Test
    fun `no available points gives an empty list`() {
        val points = listOf(TestData.C, TestData.D, TestData.E)

        assertEquals(emptyList(), EligibilityRules.availablePoints(TestData.P1, points))
        assertEquals(emptyList(), EligibilityRules.availablePoints(TestData.P1, emptyList()))
    }
}
