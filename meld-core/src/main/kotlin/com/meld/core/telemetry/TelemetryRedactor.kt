package com.meld.core.telemetry

import java.io.IOException
import java.net.SocketTimeoutException
import java.net.URI
import java.util.Collections
import java.util.IdentityHashMap
import java.util.Locale
import java.util.concurrent.TimeoutException
import kotlinx.coroutines.CancellationException

object TelemetryRedactor {
    private const val REDACTED = "<redacted>"
    private const val REDACTED_QUERY = "<redacted-query>"
    private const val MAX_CAUSE_DEPTH = 16

    private val urlPattern = Regex("""https?://[^\s"'<>)\]}]+""", RegexOption.IGNORE_CASE)
    private val jwtPattern = Regex("""(?<![A-Za-z0-9-])eyJ[A-Za-z0-9_-]{3,}(?:\.[A-Za-z0-9_-]*){2,4}""")

    // Header lines: Authorization / Proxy-Authorization (any scheme including SAPISIDHASH, Bearer, Basic, OAuth, AWS4),
    // Cookie / Set-Cookie, X-BitChord-Token / Proof, X-Api-Key.
    private val authHeaderPattern = Regex(
        """(?i)(\b(?:proxy-)?authorization\s*:\s*(?:(?:bearer|basic|token|oauth|digest|sapisidhash|aws4-hmac-sha256)\s+)?)[^\s,}"']+""",
    )
    private val cookieHeaderPattern = Regex("""(?i)(\b(?:set-)?cookie\s*:\s*)[^\r\n}"']+""")
    private val customTokenHeaderPattern = Regex("""(?i)(\b(?:x-bitchord-(?:token|proof)|x-api-key)\s*:\s*)[^\s,}"']+""")

    // JSON-formatted credentials: "Authorization": "...", "sp_dc": "...", "Cookie": "..."
    private val jsonSensitiveFieldPattern = Regex(
        """(?i)("(?:(?:proxy-)?authorization|(?:set-)?cookie|x-bitchord-(?:token|proof)|x-api-key|sp_dc|sp_key|sp_t|access_token|refresh_token|id_token|client_secret|api_?key|secret|password|token|signature|sig|lsig|pot|sapisid|__secure-[13]p(?:api)?sid|login_info|sidcc)"\s*:\s*")[^"]*(")""",
    )

    // Map.toString() / key=value header forms: {Authorization=Bearer xxx, Cookie=a=1; b=2}
    private val mapHeaderPattern = Regex(
        """(?i)(\b(?:(?:proxy-)?authorization|(?:set-)?cookie|x-bitchord-(?:token|proof)|x-api-key)=)[^,}\r\n]+""",
    )

    private val sensitiveKeys = setOf(
        "access_token", "refresh_token", "id_token", "token", "sig", "lsig", "signature",
        "api_key", "apikey", "x-api-key", "key", "auth", "authorization", "proxy-authorization",
        "proof", "cookie", "set-cookie", "pot", "session", "secret", "client_secret", "code",
        "password", "sp_dc", "sp_key", "sp_t", "x-amz-signature", "x-amz-security-token",
        "x-amz-credential", "awsaccesskeyid", "x-goog-signature", "x-goog-credential",
        "expires", "expire", "policy", "hdnts", "hdnea", "hmac", "at",
        "x-bitchord-token", "x-bitchord-proof",
        "sapisid", "apisid", "sid", "hsid", "ssid", "sidcc", "login_info",
        "__secure-1psid", "__secure-3psid", "__secure-1papisid", "__secure-3papisid",
    )

    private val querySensitiveParamPattern = Regex(
        """(?i)([?&](?:access_token|refresh_token|id_token|token|sig|lsig|signature|api_?key|x-api-key|key|auth|proof|cookie|pot|session|secret|client_secret|code|password|sp_dc|sp_key|sp_t|x-amz-signature|x-amz-security-token|x-amz-credential|awsaccesskeyid|x-goog-signature|x-goog-credential|expires?|policy|hdnts|hdnea|hmac|at)=)[^&\s"'<>)\]}]+""",
    )

    private val encodedSensitiveParamPattern = Regex(
        """(?i)((?:%3f|%26)(?:access_token|refresh_token|id_token|token|sig|lsig|signature|api_?key|key|auth|proof|cookie|pot|session|secret|code|password|sp_dc|x-amz-signature|x-goog-signature|expires?|policy|hdnts|hdnea|hmac|at)%3d)[^%\s&"'<>)\]}]+(?:%[0-9a-f]{2}[^%\s&"'<>)\]}]*)*""",
    )

    private val sensitiveAssignmentPattern = Regex(
        """(?i)(\b(?:sp_dc|sp_key|sp_t|sapisid|apisid|sid|hsid|ssid|sidcc|login_info|__secure-1psid|__secure-3psid|__secure-1papisid|__secure-3papisid|access_token|refresh_token|id_token|client_secret|token)=)[^;\s,&"'<>)\]}]+""",
    )

    private val httpStatusPattern = Regex("""(?i)\b(?:http|status|response\s*code)\D{0,6}(\d{3})\b""")

    fun redact(input: String): String {
        if (input.isEmpty()) return input
        var out = urlPattern.replace(input) { redactUrl(it.value) }
        out = jsonSensitiveFieldPattern.replace(out) { "${it.groupValues[1]}$REDACTED${it.groupValues[2]}" }
        out = authHeaderPattern.replace(out) { "${it.groupValues[1]}$REDACTED" }
        out = cookieHeaderPattern.replace(out) { "${it.groupValues[1]}$REDACTED" }
        out = customTokenHeaderPattern.replace(out) { "${it.groupValues[1]}$REDACTED" }
        out = mapHeaderPattern.replace(out) { "${it.groupValues[1]}$REDACTED" }
        out = querySensitiveParamPattern.replace(out) { "${it.groupValues[1]}$REDACTED" }
        out = encodedSensitiveParamPattern.replace(out) { "${it.groupValues[1]}$REDACTED" }
        out = sensitiveAssignmentPattern.replace(out) { "${it.groupValues[1]}$REDACTED" }
        out = jwtPattern.replace(out, "<redacted-jwt>")
        return out
    }

    fun redactOptional(input: String?): String? = input?.let(::redact)

    fun redactMap(values: Map<String, String>): Map<String, String> =
        values.mapValues { (key, value) ->
            if (isSensitiveKey(key)) REDACTED else redact(value)
        }

    fun redactEvent(event: TelemetryEvent): TelemetryEvent = when (event) {
        is TelemetryEvent.ResolveStarted -> event.copy(
            trackKey = redact(event.trackKey),
            policyMode = redact(event.policyMode),
        )
        is TelemetryEvent.ProviderCandidateTimed -> event.copy(
            trackKey = redact(event.trackKey),
            sourceId = redact(event.sourceId),
            codec = redactOptional(event.codec),
        )
        is TelemetryEvent.ResolveCompleted -> event.copy(
            trackKey = redact(event.trackKey),
            chosenSourceId = redactOptional(event.chosenSourceId),
            codec = redactOptional(event.codec),
        )
        is TelemetryEvent.CacheLookup -> event.copy(
            trackKey = redact(event.trackKey),
            cacheKey = redact(event.cacheKey),
        )
        is TelemetryEvent.FirstAudioRendered -> event.copy(
            trackKey = redact(event.trackKey),
            sourceId = redactOptional(event.sourceId),
            codec = redactOptional(event.codec),
        )
        is TelemetryEvent.PrefetchMeasured -> event.copy(
            trackKey = redact(event.trackKey),
            cacheKey = redact(event.cacheKey),
        )
        is TelemetryEvent.SkipLoadingTapped -> event.copy(
            trackKey = redact(event.trackKey),
        )
        is TelemetryEvent.SourceSwitchAttempted -> event.copy(
            trackKey = redact(event.trackKey),
            fromSourceId = redactOptional(event.fromSourceId),
            toSourceId = redactOptional(event.toSourceId),
            reason = redact(event.reason),
        )
        is TelemetryEvent.InterTrackTransition -> event.copy(
            trackKey = redact(event.trackKey),
            fromTrackKey = redactOptional(event.fromTrackKey),
            fromCodec = redactOptional(event.fromCodec),
            toCodec = redactOptional(event.toCodec),
        )
        is TelemetryEvent.PlaybackRebuffer -> event.copy(
            trackKey = redact(event.trackKey),
        )
        is TelemetryEvent.PlaybackFailure -> event.copy(
            trackKey = redact(event.trackKey),
            sourceId = redactOptional(event.sourceId),
            sanitizedDetail = redact(event.sanitizedDetail),
        )
    }

    fun classifyFailure(error: Throwable?): FailureCategory {
        if (error == null) return FailureCategory.UNKNOWN
        val visited = Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>())
        val chain = mutableListOf<Throwable>()
        var cursor: Throwable? = error
        while (cursor != null && chain.size < MAX_CAUSE_DEPTH && visited.add(cursor)) {
            chain += cursor
            cursor = cursor.cause
        }
        if (chain.any { it is CancellationException }) return FailureCategory.CANCELLED
        if (chain.any { it is TimeoutException || it is SocketTimeoutException || it.javaClass.simpleName.contains("Timeout", true) }) {
            return FailureCategory.TIMEOUT
        }
        val status = chain.firstNotNullOfOrNull(::httpStatus)
        if (status != null) {
            return when (status) {
                401, 403 -> FailureCategory.AUTH
                404 -> FailureCategory.NOT_FOUND
                in 400..599 -> FailureCategory.HTTP_ERROR
                else -> FailureCategory.UNKNOWN
            }
        }
        if (chain.any(::isCodecError)) return FailureCategory.CODEC_UNSUPPORTED
        if (chain.any { it is IOException }) return FailureCategory.NETWORK
        val msg = chain.mapNotNull { it.message }.joinToString(" ").lowercase(Locale.ROOT)
        return when {
            "unauthorized" in msg || "forbidden" in msg -> FailureCategory.AUTH
            "not found" in msg -> FailureCategory.NOT_FOUND
            "timeout" in msg || "timed out" in msg -> FailureCategory.TIMEOUT
            else -> FailureCategory.UNKNOWN
        }
    }

    private fun isSensitiveKey(key: String): Boolean {
        val normalized = key.trim().lowercase(Locale.ROOT)
        return normalized in sensitiveKeys ||
            normalized.endsWith("_token") ||
            normalized.endsWith("-token") ||
            normalized.endsWith("_secret") ||
            normalized.endsWith("-secret")
    }

    private fun redactUrl(url: String): String {
        val sanitizedUserInfo = redactUrlUserInfo(url)
        val qIdx = sanitizedUserInfo.indexOf('?')
        if (qIdx < 0) return sanitizedUserInfo
        val base = sanitizedUserInfo.substring(0, qIdx)
        val query = sanitizedUserInfo.substring(qIdx + 1)
        val host = runCatching { URI(sanitizedUserInfo).host?.lowercase(Locale.ROOT) }.getOrNull().orEmpty()
        val signedHost = host == "googlevideo.com" || host.endsWith(".googlevideo.com")
        val hasSensitiveParam = query.split('&').any { part ->
            val key = part.substringBefore('=').lowercase(Locale.ROOT)
            val value = part.substringAfter('=', "")
            key in sensitiveKeys ||
                value.contains("%3f", ignoreCase = true) && value.contains("%3d", ignoreCase = true) ||
                value.contains("http://", ignoreCase = true) ||
                value.contains("https://", ignoreCase = true)
        }
        return if (signedHost || hasSensitiveParam) "$base?$REDACTED_QUERY" else sanitizedUserInfo
    }

    private fun redactUrlUserInfo(url: String): String {
        val schemeEnd = url.indexOf("://")
        if (schemeEnd < 0) return url
        val authorityStart = schemeEnd + 3
        val pathStart = url.indexOfAny(charArrayOf('/', '?', '#'), authorityStart).let { if (it < 0) url.length else it }
        val authority = url.substring(authorityStart, pathStart)
        val atIdx = authority.lastIndexOf('@')
        if (atIdx < 0) return url
        return url.substring(0, authorityStart) + REDACTED + "@" + authority.substring(atIdx + 1) + url.substring(pathStart)
    }

    private fun httpStatus(error: Throwable): Int? {
        val methodNames = listOf("getResponseCode", "getStatusCode", "getCode", "responseCode", "statusCode", "status", "code")
        for (name in methodNames) {
            val code = runCatching {
                error.javaClass.methods.firstOrNull { it.name == name && it.parameterCount == 0 }?.invoke(error) as? Int
            }.getOrNull()
            if (code != null && code in 100..599) return code
        }
        val fieldNames = listOf("responseCode", "statusCode")
        for (name in fieldNames) {
            val code = runCatching {
                var cls: Class<*>? = error.javaClass
                var found: Int? = null
                while (cls != null && found == null) {
                    val field = cls.declaredFields.firstOrNull { it.name == name }
                    if (field != null) {
                        field.isAccessible = true
                        found = field.get(error) as? Int
                    }
                    cls = cls.superclass
                }
                found
            }.getOrNull()
            if (code != null && code in 100..599) return code
        }
        val msg = error.message ?: return null
        return httpStatusPattern.find(msg)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 100..599 }
    }

    private fun isCodecError(error: Throwable): Boolean {
        val text = "${error.javaClass.name} ${error.message.orEmpty()}".lowercase(Locale.ROOT)
        return "codec" in text || "parser" in text || "extractor" in text || "container" in text || "unsupported media" in text
    }
}
