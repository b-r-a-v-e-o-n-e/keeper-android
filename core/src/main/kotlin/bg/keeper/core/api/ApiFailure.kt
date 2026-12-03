package bg.keeper.core.api

/**
 * Every way a call to the NVR can fail, already interpreted for the UI.
 * Mapping table: docs/api-contract.md §9. The raw server code is kept for diagnostics (codes are not secret).
 */
sealed class ApiFailure(open val code: String?) {
    /** No HTTP answer at all (no route, timeout, SOCKS/transport failure). */
    data class Unreachable(val reason: String) : ApiFailure(null)

    /** 401 `unauthorized`: no / expired session, or a session created on another network (LAN vs Tor vs Ygg). */
    data object SessionExpired : ApiFailure("unauthorized")

    /** 401 `invalid_credentials` from /auth/login. Never retried automatically. */
    data object InvalidCredentials : ApiFailure("invalid_credentials")

    /** 401 `invalid_code` from /auth/2fa (wrong, used, expired or foreign challenge) or 400 `invalid_code` elsewhere. */
    data object InvalidSecondFactorCode : ApiFailure("invalid_code")

    /** Password accepted, second factor needed (silent re-login of a 2FA account ends here). */
    data class SecondFactorRequired(val challenge: String) : ApiFailure(null) {
        override fun toString(): String = "SecondFactorRequired(<challenge>)"
    }

    /** 403 `csrf` that survived one refresh-and-retry. */
    data object CsrfRejected : ApiFailure("csrf")

    /** 403 `network_denied`: this role may not use this network (LAN/Tor/Yggdrasil). */
    data object NetworkDenied : ApiFailure("network_denied")

    /** 403 `forbidden`: role too low. */
    data object Forbidden : ApiFailure("forbidden")

    /** 403 `no_access`: no right for this camera. */
    data object NoCameraAccess : ApiFailure("no_access")

    /** Other 403s: wrong_password, bad_setup_token, wrong_passphrase, cannot_*, bad_origin. */
    data class Refused(override val code: String) : ApiFailure(code)

    /** 429 `rate_limited`: IP or account ban. Over Tor this is shared by every Tor user of this NVR. */
    data class RateLimited(val retryAfterSecs: Long?) : ApiFailure("rate_limited")

    /** 429 `export_busy`: two exports already run. Not a ban, no Retry-After. */
    data object ExportBusy : ApiFailure("export_busy")

    data class NotFound(override val code: String) : ApiFailure(code)
    data class Conflict(override val code: String) : ApiFailure(code)
    data class Invalid(override val code: String) : ApiFailure(code)
    data class ServerError(val status: Int, override val code: String?) : ApiFailure(code)

    /** A status/body we do not understand (e.g. a non-KEEPER server answered). Body is never kept. */
    data class Unexpected(val status: Int) : ApiFailure(null)
}

class ApiException(val failure: ApiFailure) : Exception(failure.toString())

object ApiErrors {
    /** Pure classification of an error response. `path` is the API path (without /api/v1), used where the NVR reuses a code. */
    fun classify(status: Int, code: String?, retryAfter: String?, path: String): ApiFailure = when (status) {
        401 -> when (code) {
            "invalid_credentials" -> ApiFailure.InvalidCredentials
            "invalid_code" -> ApiFailure.InvalidSecondFactorCode
            "unauthorized" -> ApiFailure.SessionExpired
            else -> if (path.startsWith("/auth/2fa")) ApiFailure.InvalidSecondFactorCode else ApiFailure.SessionExpired
        }
        403 -> when (code) {
            "csrf" -> ApiFailure.CsrfRejected
            "network_denied" -> ApiFailure.NetworkDenied
            "forbidden" -> ApiFailure.Forbidden
            "no_access" -> ApiFailure.NoCameraAccess
            null -> ApiFailure.Unexpected(status)
            else -> ApiFailure.Refused(code)
        }
        429 -> when (code) {
            "export_busy" -> ApiFailure.ExportBusy
            else -> ApiFailure.RateLimited(parseRetryAfter(retryAfter))
        }
        404 -> ApiFailure.NotFound(code ?: "not_found")
        409 -> ApiFailure.Conflict(code ?: "conflict")
        400 -> if (code == "invalid_code") ApiFailure.InvalidSecondFactorCode else ApiFailure.Invalid(code ?: "validation")
        in 500..599 -> ApiFailure.ServerError(status, code)
        else -> ApiFailure.Unexpected(status)
    }

    /** Retry-After as delta seconds (the NVR never sends an HTTP date). Garbage → null. */
    fun parseRetryAfter(v: String?): Long? = v?.trim()?.toLongOrNull()?.takeIf { it in 0..(31L * 86_400) }
}
