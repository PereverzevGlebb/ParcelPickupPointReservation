package org.example.parcelredirection.domain

enum class ParcelStatus {
    IN_TRANSIT,
    DELIVERED,
    REDIRECTED,
}

data class Parcel(
    val id: String,
    val owner: String,
    val country: String,
    val grams: Int,
    val status: ParcelStatus,
)

data class PickupPoint(
    val id: String,
    val country: String,
    val maxGrams: Int,
    val slots: Int,
    val meters: Int,
)

data class PointOption(
    val pointId: String,
    val meters: Int,
)

data class Receipt(
    val confirmationId: String,
    val parcelId: String,
    val pointId: String,
)
