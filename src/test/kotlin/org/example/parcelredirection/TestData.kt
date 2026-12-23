package org.example.parcelredirection

import org.example.parcelredirection.domain.Parcel
import org.example.parcelredirection.domain.ParcelStatus
import org.example.parcelredirection.domain.PickupPoint

/** Data from the original task. */
object TestData {
    val P1 = Parcel(id = "P1", owner = "U1", country = "PL", grams = 5000, status = ParcelStatus.IN_TRANSIT)
    val P2 = Parcel(id = "P2", owner = "U2", country = "PL", grams = 2500, status = ParcelStatus.IN_TRANSIT)
    val P3 = Parcel(id = "P3", owner = "U1", country = "PL", grams = 1000, status = ParcelStatus.DELIVERED)

    val A = PickupPoint(id = "A", country = "PL", maxGrams = 5000, slots = 1, meters = 800)
    val B = PickupPoint(id = "B", country = "PL", maxGrams = 8000, slots = 2, meters = 800)
    val C = PickupPoint(id = "C", country = "PL", maxGrams = 4999, slots = 1, meters = 100)
    val D = PickupPoint(id = "D", country = "DE", maxGrams = 9000, slots = 1, meters = 200)
    val E = PickupPoint(id = "E", country = "PL", maxGrams = 9000, slots = 0, meters = 300)

    val parcels = listOf(P1, P2, P3)
    val points = listOf(A, B, C, D, E)
}

fun parcel(
    id: String = "P",
    owner: String = "U",
    country: String = "PL",
    grams: Int = 1000,
    status: ParcelStatus = ParcelStatus.IN_TRANSIT,
) = Parcel(id, owner, country, grams, status)

fun pickupPoint(
    id: String = "X",
    country: String = "PL",
    maxGrams: Int = 5000,
    slots: Int = 1,
    meters: Int = 100,
) = PickupPoint(id, country, maxGrams, slots, meters)
