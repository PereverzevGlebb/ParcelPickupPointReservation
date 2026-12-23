package org.example.parcelredirection.application

import org.example.parcelredirection.domain.EligibilityRules
import org.example.parcelredirection.domain.Parcel
import org.example.parcelredirection.domain.ParcelStatus
import org.example.parcelredirection.domain.PickupPoint
import org.example.parcelredirection.domain.PointOption
import org.example.parcelredirection.domain.Receipt
import java.util.UUID

/** Validated session data; IDs are unique within each list. */
data class InitialData(
    val parcels: List<Parcel>,
    val points: List<PickupPoint>,
)

/** Request keys are scoped to the caller: equal values from different callers are different keys. */
internal data class RequestKey(
    val callerId: String,
    val value: String,
)

/** Consistent copy of the service state. */
internal data class StateSnapshot(
    val parcels: Map<String, Parcel>,
    val points: Map<String, PickupPoint>,
    val receipts: Map<RequestKey, Receipt>,
)

/** Owns the session state. Every access to it goes through a single [lock]. */
class RedirectionService(initialData: InitialData) {

    private val lock = Any()
    private val parcels = initialData.parcels.associateByTo(HashMap()) { it.id }
    private val points = initialData.points.associateByTo(HashMap()) { it.id }
    private val receipts = HashMap<RequestKey, Receipt>()

    fun findOptions(callerId: String, parcelId: String): FindOptionsResult = synchronized(lock) {
        val parcel = findOwnedParcel(callerId, parcelId)
            ?: return FindOptionsResult.Rejected(RedirectionError.ParcelNotFound)
        if (!EligibilityRules.isEligible(parcel)) {
            return FindOptionsResult.Found(emptyList())
        }
        FindOptionsResult.Found(availableOptions(parcel))
    }

    /**
     * The order of checks is part of the contract. Ownership comes first so that nothing leaks to other callers;
     * the request key comes before the parcel status because a successful request leaves the parcel redirected.
     */
    fun confirm(
        callerId: String,
        parcelId: String,
        pointId: String,
        requestKey: String,
    ): ConfirmResult = synchronized(lock) {
        val parcel = findOwnedParcel(callerId, parcelId)
            ?: return ConfirmResult.Rejected(RedirectionError.ParcelNotFound)
        if (requestKey.isBlank()) {
            return ConfirmResult.Rejected(RedirectionError.InvalidRequestKey)
        }

        val key = RequestKey(callerId, requestKey)
        receipts[key]?.let { original ->
            val isRetry = original.parcelId == parcelId && original.pointId == pointId
            return if (isRetry) {
                ConfirmResult.Confirmed(original)
            } else {
                ConfirmResult.Rejected(RedirectionError.RequestKeyConflict)
            }
        }

        if (parcel.status == ParcelStatus.REDIRECTED) {
            return ConfirmResult.Rejected(RedirectionError.ParcelAlreadyRedirected)
        }
        if (!EligibilityRules.isEligible(parcel)) {
            return ConfirmResult.Rejected(RedirectionError.ParcelNotEligible)
        }
        val point = points[pointId]
            ?: return ConfirmResult.Rejected(RedirectionError.PointNotFound)
        if (!EligibilityRules.isCompatible(parcel, point)) {
            return ConfirmResult.Rejected(RedirectionError.PointNotEligible)
        }
        if (!EligibilityRules.hasFreeSlot(point)) {
            return ConfirmResult.Rejected(RedirectionError.PointFull(availableOptions(parcel).firstOrNull()))
        }

        ConfirmResult.Confirmed(redirect(parcel, point, key))
    }

    internal fun snapshot(): StateSnapshot = synchronized(lock) {
        StateSnapshot(parcels.toMap(), points.toMap(), receipts.toMap())
    }

    private fun findOwnedParcel(callerId: String, parcelId: String): Parcel? =
        parcels[parcelId]?.takeIf { it.owner == callerId }

    /** Must be called with [lock] held. Options are sorted best first. */
    private fun availableOptions(parcel: Parcel): List<PointOption> =
        EligibilityRules.availablePoints(parcel, points.values).map { PointOption(it.id, it.meters) }

    /** Must be called with [lock] held, after all checks have passed. */
    private fun redirect(parcel: Parcel, point: PickupPoint, key: RequestKey): Receipt {
        // Create every new value before the first write, so a failure up to that point leaves the state untouched.
        // The three writes are not a transaction: an unexpected failure between them is not rolled back.
        val redirectedParcel = parcel.copy(status = ParcelStatus.REDIRECTED)
        val reservedPoint = point.copy(slots = point.slots - 1)
        val receipt = Receipt(UUID.randomUUID().toString(), parcel.id, point.id)

        points[point.id] = reservedPoint
        parcels[parcel.id] = redirectedParcel
        receipts[key] = receipt
        return receipt
    }
}
