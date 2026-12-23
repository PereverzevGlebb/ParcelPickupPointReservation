package org.example.parcelredirection.domain

/** Single definition of the eligibility rules shared by find, confirm and the alternative lookup. */
object EligibilityRules {

    private val pointOrder = compareBy<PickupPoint> { it.meters }.thenBy { it.id }

    fun isEligible(parcel: Parcel): Boolean = parcel.status == ParcelStatus.IN_TRANSIT

    /** Ignores free slots: a full point can still be compatible, which is what makes recovery possible. */
    fun isCompatible(parcel: Parcel, point: PickupPoint): Boolean =
        point.country == parcel.country && point.maxGrams >= parcel.grams

    fun hasFreeSlot(point: PickupPoint): Boolean = point.slots > 0

    /** Returns compatible points with a free slot, best first. Does not check the parcel status. */
    fun availablePoints(parcel: Parcel, points: Collection<PickupPoint>): List<PickupPoint> =
        points
            .filter { isCompatible(parcel, it) && hasFreeSlot(it) }
            .sortedWith(pointOrder)
}
