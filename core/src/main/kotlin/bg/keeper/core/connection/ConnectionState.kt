package bg.keeper.core.connection

import bg.keeper.core.address.Transport
import bg.keeper.core.api.ApiFailure

/**
 * Honest connection state of one device profile (master prompt §4.3). `Connected` is only ever produced from a
 * successful authenticated answer of the NVR (`/auth/me` or `/system/status`), never from "Tor/Ygg is up".
 */
sealed class ConnectionState {
    data object Disconnected : ConnectionState()
    data class TransportStarting(val transport: Transport, val torBootstrapPercent: Int? = null, val yggPeers: Int? = null) : ConnectionState()
    data class TransportReady(val transport: Transport) : ConnectionState()
    data object Authenticating : ConnectionState()
    data object NeedSecondFactor : ConnectionState()
    data class Connected(val username: String, val transport: Transport, val encryptedByTransport: Boolean) : ConnectionState()
    data class Failed(val reason: FailureReason, val retryAfterSecs: Long? = null) : ConnectionState()
}

/** The concrete reason shown by "Test connection" (master prompt §4.2 item 4). */
enum class FailureReason {
    NO_NETWORK,
    TOR_NOT_READY,
    YGG_NO_PEERS,
    UNREACHABLE,
    NOT_A_KEEPER_NVR,
    WRONG_CREDENTIALS,
    WRONG_SECOND_FACTOR,
    NETWORK_DENIED,
    BANNED,
    SESSION_EXPIRED,
    OTHER,
    ;

    companion object {
        fun of(f: ApiFailure): FailureReason = when (f) {
            is ApiFailure.Unreachable -> UNREACHABLE
            ApiFailure.InvalidCredentials -> WRONG_CREDENTIALS
            ApiFailure.InvalidSecondFactorCode -> WRONG_SECOND_FACTOR
            ApiFailure.NetworkDenied -> NETWORK_DENIED
            is ApiFailure.RateLimited -> BANNED
            ApiFailure.SessionExpired -> SESSION_EXPIRED
            is ApiFailure.Unexpected -> NOT_A_KEEPER_NVR
            else -> OTHER
        }
    }
}
