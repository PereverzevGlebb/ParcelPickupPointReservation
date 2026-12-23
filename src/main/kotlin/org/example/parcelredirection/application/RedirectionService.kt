package org.example.parcelredirection.application

import org.example.parcelredirection.domain.EligibilityRules
import org.example.parcelredirection.domain.Parcel
import org.example.parcelredirection.domain.PickupPoint
import org.example.parcelredirection.domain.PointOption

/** Validated session data; IDs are unique within each list. */
data class InitialData(
    val parcels: List<Parcel>,
    val points: List<PickupPoint>,
)

/** Consistent copy of the service state, keyed by ID. */
internal data class StateSnapshot(
    val parcels: Map<String, Parcel>,
    val points: Map<String, PickupPoint>,
)

/** Owns the session state. Every access to it goes through a single [lock]. */
class RedirectionService(initialData: InitialData) {

    private val lock = Any()
    private val parcels = initialData.parcels.associateByTo(HashMap()) { it.id }
    private val points = initialData.points.associateByTo(HashMap()) { it.id }

    fun findOptions(callerId: String, parcelId: String): FindOptionsResult = synchronized(lock) {
        val parcel = findOwnedParcel(callerId, parcelId)
            ?: return FindOptionsResult.Rejected(RedirectionError.ParcelNotFound)
        if (!EligibilityRules.isEligible(parcel)) {
            return FindOptionsResult.Found(emptyList())
        }
        val options = EligibilityRules.availablePoints(parcel, points.values)
            .map { PointOption(it.id, it.meters) }
        FindOptionsResult.Found(options)
    }

    internal fun snapshot(): StateSnapshot = synchronized(lock) {
        StateSnapshot(parcels.toMap(), points.toMap())
    }

    private fun findOwnedParcel(callerId: String, parcelId: String): Parcel? =
        parcels[parcelId]?.takeIf { it.owner == callerId }
}
