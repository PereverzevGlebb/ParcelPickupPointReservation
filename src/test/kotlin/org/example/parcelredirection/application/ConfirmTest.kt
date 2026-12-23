package org.example.parcelredirection.application

import org.example.parcelredirection.TestData
import org.example.parcelredirection.domain.ParcelStatus
import org.example.parcelredirection.parcel
import org.example.parcelredirection.pickupPoint
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.DynamicTest.dynamicTest
import org.junit.jupiter.api.TestFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** [CheckedService] verifies the invariants after every call and an unchanged state after every rejection. */
class ConfirmTest {

    private data class Case(
        val name: String,
        val callerId: String,
        val parcelId: String,
        val pointId: String,
        val requestKey: String,
        val expectedCode: String,
    )

    private fun newService() = CheckedService(
        parcels = TestData.parcels + parcel(id = "REDIRECTED", owner = "U1", status = ParcelStatus.REDIRECTED),
        points = TestData.points +
            pickupPoint(id = "FULL_LIGHT", maxGrams = 1, slots = 0) +
            pickupPoint(id = "FULL_ABROAD", country = "DE", maxGrams = 9000, slots = 0),
    )

    private fun rejections(vararg cases: Case): List<DynamicTest> = cases.map { case ->
        dynamicTest(case.name) {
            val result = newService().confirm(case.callerId, case.parcelId, case.pointId, case.requestKey)

            assertEquals(case.expectedCode, result.errorCode())
        }
    }

    @Test
    fun `successful confirm consumes one slot, redirects the parcel and returns a receipt`() {
        val service = newService()
        val before = service.snapshot()

        val receipt = service.confirm("U1", "P1", "A", "k1").receipt()

        assertTrue(receipt.confirmationId.isNotBlank())
        assertEquals("P1", receipt.parcelId)
        assertEquals("A", receipt.pointId)
        assertEquals(
            StateSnapshot(
                parcels = before.parcels + ("P1" to TestData.P1.copy(status = ParcelStatus.REDIRECTED)),
                points = before.points + ("A" to TestData.A.copy(slots = 0)),
                receipts = mapOf(RequestKey("U1", "k1") to receipt),
            ),
            service.snapshot(),
        )
    }

    @Test
    fun `different redirections get different confirmation ids`() {
        val service = newService()

        val first = service.confirm("U1", "P1", "B", "k1").receipt()
        val second = service.confirm("U2", "P2", "B", "k1").receipt()

        assertNotEquals(first.confirmationId, second.confirmationId)
        assertEquals(0, service.snapshot().points.getValue("B").slots)
    }

    @Test
    fun `last slot cannot be booked twice`() {
        val service = newService()
        service.confirm("U2", "P2", "A", "k1").receipt()

        assertEquals("POINT_FULL", service.confirm("U1", "P1", "A", "k1").errorCode())
    }

    @Test
    fun `unknown and other people's parcels give equal results`() {
        val service = newService()

        val foreign = service.confirm("U1", "P2", "A", "k")

        assertEquals(ConfirmResult.Rejected(RedirectionError.ParcelNotFound), foreign)
        assertEquals(foreign, service.confirm("U1", "P999", "A", "k"))
    }

    @Test
    fun `redirected parcel cannot be redirected again with a new key`() {
        val service = newService()
        service.confirm("U1", "P1", "A", "k1").receipt()

        assertEquals("PARCEL_ALREADY_REDIRECTED", service.confirm("U1", "P1", "B", "k2").errorCode())
        assertEquals("PARCEL_ALREADY_REDIRECTED", service.confirm("U1", "P1", "A", "k3").errorCode())
        assertEquals(2, service.snapshot().points.getValue("B").slots)
    }

    @TestFactory
    fun `each violated condition is rejected without changing state`() = rejections(
        Case("another owner's parcel", "U1", "P2", "A", "k", "PARCEL_NOT_FOUND"),
        Case("another owner's delivered parcel", "U2", "P3", "A", "k", "PARCEL_NOT_FOUND"),
        Case("another owner's redirected parcel", "U2", "REDIRECTED", "A", "k", "PARCEL_NOT_FOUND"),
        Case("unknown parcel", "U1", "P999", "A", "k", "PARCEL_NOT_FOUND"),
        Case("empty caller", "", "P1", "A", "k", "PARCEL_NOT_FOUND"),
        Case("empty key", "U1", "P1", "A", "", "INVALID_REQUEST_KEY"),
        Case("whitespace key", "U1", "P1", "A", " \t", "INVALID_REQUEST_KEY"),
        Case("initially redirected parcel", "U1", "REDIRECTED", "A", "k", "PARCEL_ALREADY_REDIRECTED"),
        Case("delivered parcel", "U1", "P3", "A", "k", "PARCEL_NOT_ELIGIBLE"),
        Case("unknown point", "U1", "P1", "Z", "k", "POINT_NOT_FOUND"),
        Case("empty point id", "U1", "P1", "", "k", "POINT_NOT_FOUND"),
        Case("point in another country", "U1", "P1", "D", "k", "POINT_NOT_ELIGIBLE"),
        Case("parcel one gram over the limit", "U1", "P1", "C", "k", "POINT_NOT_ELIGIBLE"),
        Case("full point", "U1", "P1", "E", "k", "POINT_FULL"),
    )

    /** Conflict priorities need an earlier successful request and are covered by [IdempotencyTest]. */
    @TestFactory
    fun `first violated condition determines the error`() = rejections(
        Case("ownership before key", "U1", "P2", "A", "", "PARCEL_NOT_FOUND"),
        Case("unknown parcel before key", "U1", "P999", "A", " ", "PARCEL_NOT_FOUND"),
        Case("ownership before point", "U1", "P2", "Z", "k", "PARCEL_NOT_FOUND"),
        Case("key before redirected status", "U1", "REDIRECTED", "A", "", "INVALID_REQUEST_KEY"),
        Case("key before delivered status", "U1", "P3", "A", "", "INVALID_REQUEST_KEY"),
        Case("key before point", "U1", "P1", "Z", "", "INVALID_REQUEST_KEY"),
        Case("redirected status before unknown point", "U1", "REDIRECTED", "Z", "k", "PARCEL_ALREADY_REDIRECTED"),
        Case("redirected status before full point", "U1", "REDIRECTED", "E", "k", "PARCEL_ALREADY_REDIRECTED"),
        Case("delivered status before unknown point", "U1", "P3", "Z", "k", "PARCEL_NOT_ELIGIBLE"),
        Case("delivered status before incompatible point", "U1", "P3", "D", "k", "PARCEL_NOT_ELIGIBLE"),
        Case("delivered status before full point", "U1", "P3", "E", "k", "PARCEL_NOT_ELIGIBLE"),
        Case("weight limit before full point", "U1", "P1", "FULL_LIGHT", "k", "POINT_NOT_ELIGIBLE"),
        Case("country before full point", "U1", "P1", "FULL_ABROAD", "k", "POINT_NOT_ELIGIBLE"),
    )
}
