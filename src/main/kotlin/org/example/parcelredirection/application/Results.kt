package org.example.parcelredirection.application

import org.example.parcelredirection.domain.PointOption
import org.example.parcelredirection.domain.Receipt

sealed interface FindOptionsResult {
    data class Found(val options: List<PointOption>) : FindOptionsResult
    data class Rejected(val error: RedirectionError) : FindOptionsResult
}

sealed interface ConfirmResult {
    data class Confirmed(val receipt: Receipt) : ConfirmResult
    data class Rejected(val error: RedirectionError) : ConfirmResult
}

sealed interface RedirectionError {
    val code: String
    val message: String

    /** Covers both unknown and other people's parcels, so callers cannot tell them apart. */
    data object ParcelNotFound : RedirectionError {
        override val code = "PARCEL_NOT_FOUND"
        override val message = "Parcel not found."
    }

    data object InvalidRequestKey : RedirectionError {
        override val code = "INVALID_REQUEST_KEY"
        override val message = "Request key must not be blank."
    }

    data object RequestKeyConflict : RedirectionError {
        override val code = "REQUEST_KEY_CONFLICT"
        override val message = "Request key was already used with different inputs."
    }

    data object ParcelAlreadyRedirected : RedirectionError {
        override val code = "PARCEL_ALREADY_REDIRECTED"
        override val message = "Parcel has already been redirected."
    }

    data object ParcelNotEligible : RedirectionError {
        override val code = "PARCEL_NOT_ELIGIBLE"
        override val message = "Parcel is not eligible for redirection."
    }

    data object PointNotFound : RedirectionError {
        override val code = "POINT_NOT_FOUND"
        override val message = "Pickup point not found."
    }

    data object PointNotEligible : RedirectionError {
        override val code = "POINT_NOT_ELIGIBLE"
        override val message = "Pickup point cannot accept this parcel."
    }

    /** [alternative] is only a suggestion: it is not reserved and needs its own confirmation. */
    data class PointFull(val alternative: PointOption?) : RedirectionError {
        override val code = "POINT_FULL"
        override val message =
            if (alternative != null) {
                "Pickup point is full. An alternative is available."
            } else {
                "Pickup point is full. No other eligible pickup points remain."
            }
    }
}
