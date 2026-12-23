package org.example.parcelredirection.application

import org.example.parcelredirection.domain.Parcel
import org.example.parcelredirection.domain.ParcelStatus
import org.example.parcelredirection.domain.PickupPoint
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Checks INV-1 to INV-5 for a state reached from [initial], the snapshot taken before any confirmation. */
internal fun assertInvariants(initial: StateSnapshot, current: StateSnapshot) {
    val receipts = current.receipts.values

    current.points.values.forEach { point ->
        assertTrue(point.slots >= 0, "INV-1: ${point.id} has ${point.slots} slots")
    }

    val expectedPoints = initial.points.mapValues { (id, point) ->
        point.copy(slots = point.slots - receipts.count { it.pointId == id })
    }
    assertEquals(expectedPoints, current.points, "INV-2: used slots must match receipts")

    val redirectedIds = receipts.map { it.parcelId }
    assertEquals(redirectedIds.distinct(), redirectedIds, "INV-3: at most one receipt per parcel")

    // Parcels that were already REDIRECTED in the initial data have no receipt and must stay as they were.
    redirectedIds.forEach { id ->
        assertEquals(ParcelStatus.IN_TRANSIT, initial.parcels[id]?.status, "INV-4: receipt for ineligible parcel $id")
    }
    val expectedParcels = initial.parcels.mapValues { (id, parcel) ->
        if (id in redirectedIds) parcel.copy(status = ParcelStatus.REDIRECTED) else parcel
    }
    assertEquals(expectedParcels, current.parcels, "INV-4: redirected parcels must match receipts")

    current.receipts.forEach { (key, receipt) ->
        assertEquals(initial.parcels[receipt.parcelId]?.owner, key.callerId, "Receipt must belong to the parcel owner")
    }
    val confirmationIds = receipts.map { it.confirmationId }
    assertEquals(confirmationIds.distinct(), confirmationIds, "Confirmation IDs must be unique")
}

/** INV-5: a receipt stays bound to its key and never changes. */
internal fun assertReceiptsPreserved(before: StateSnapshot, after: StateSnapshot) {
    before.receipts.forEach { (key, receipt) ->
        assertEquals(receipt, after.receipts[key], "INV-5: receipt for $key must not change")
    }
}

/** Wraps a service so that every confirm also checks the invariants and that a rejection changes nothing. */
internal class CheckedService(parcels: List<Parcel>, points: List<PickupPoint>) {

    private val service = RedirectionService(InitialData(parcels, points))
    private val initial = service.snapshot()

    fun snapshot(): StateSnapshot = service.snapshot()

    fun findOptions(callerId: String, parcelId: String): FindOptionsResult = service.findOptions(callerId, parcelId)

    fun confirm(callerId: String, parcelId: String, pointId: String, requestKey: String): ConfirmResult {
        val before = service.snapshot()
        val result = service.confirm(callerId, parcelId, pointId, requestKey)
        val after = service.snapshot()

        assertInvariants(initial, after)
        assertReceiptsPreserved(before, after)
        if (result is ConfirmResult.Rejected) {
            assertEquals(before, after, "Rejected confirm must not change state")
        }
        return result
    }
}

internal fun ConfirmResult.receipt() = when (this) {
    is ConfirmResult.Confirmed -> receipt
    is ConfirmResult.Rejected -> throw AssertionError("Expected a receipt but got $error")
}

internal fun ConfirmResult.errorCode() = when (this) {
    is ConfirmResult.Confirmed -> throw AssertionError("Expected a rejection but got $receipt")
    is ConfirmResult.Rejected -> error.code
}
