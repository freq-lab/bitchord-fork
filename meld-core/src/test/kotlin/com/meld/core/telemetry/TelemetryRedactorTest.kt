package com.meld.core.telemetry

import java.io.IOException
import java.util.concurrent.TimeoutException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TelemetryRedactorTest {
    @Test fun keepsOrdinaryDiagnosticText() {
        val text = "resolve: 3 candidates cacheKey=meld:v1:yt:abc|youtube|medium_lossy|opus a?monkey=1&mode=2"
        assertEquals(text, TelemetryRedactor.redact(text))
    }

    @Test fun removesSignedMediaQueriesAndCredentials() {
        val input = "https://rr.googlevideo.com/videoplayback?foo=ok&sig=abc123 Authorization: Bearer secret Cookie: SID=abc"
        val output = TelemetryRedactor.redact(input)
        assertTrue(output.contains("https://rr.googlevideo.com/videoplayback?<redacted-query>"))
        assertTrue(output.contains("Authorization: Bearer <redacted>"))
        assertTrue(output.contains("Cookie: <redacted>"))
        assertFalse(output.contains("abc123"))
        assertFalse(output.contains("secret"))
    }

    @Test fun redactsJwtAndSensitiveAssignments() {
        val output = TelemetryRedactor.redact("sp_dc=private eyJhbGciOiJIUzI1NiJ9.payload.signature")
        assertEquals("sp_dc=<redacted> <redacted-jwt>", output)
    }

    @Test fun redactsSapisidhashJsonMapUserInfoUppercaseHostAndFivePartJwe() {
        val sapisid = TelemetryRedactor.redact("Authorization: SAPISIDHASH 1700000000_abcdef0123456789")
        assertFalse(sapisid.contains("abcdef0123456789"))

        val json = TelemetryRedactor.redact("""{"Authorization":"Bearer jsonSecret","sp_dc":"cookieSecret","X-BitChord-Token":"tokSecret"}""")
        assertFalse(json.contains("jsonSecret"))
        assertFalse(json.contains("cookieSecret"))
        assertFalse(json.contains("tokSecret"))

        val mapStr = TelemetryRedactor.redact("{Authorization=Bearer mapSecret, Cookie=a=1; secretCookie=2}")
        assertFalse(mapStr.contains("mapSecret"))
        assertFalse(mapStr.contains("secretCookie"))

        val upperUrl = TelemetryRedactor.redact("HTTPS://user:passSecret@RR1.GOOGLEVIDEO.COM/videoplayback?expire=999&id=xyz")
        assertFalse(upperUrl.contains("passSecret"))
        assertFalse(upperUrl.contains("expire=999"))
        assertTrue(upperUrl.contains("<redacted-query>"))

        val encodedNested = TelemetryRedactor.redact("https://proxy.example/fetch?url=https%3A%2F%2Fcdn.example%2Ftrack%3Fsig%3DNESTEDSECRET")
        assertFalse(encodedNested.contains("NESTEDSECRET"))

        val jwe = TelemetryRedactor.redact("tok_eyJhbGciOiJkaXIifQ.encKey.iv.cipherPart.authTag")
        assertFalse(jwe.contains("cipherPart"))
        assertFalse(jwe.contains("authTag"))
    }

    @Test fun redactsMapKeysAndValuesAndLeavesOptionalNull() {
        val redacted = TelemetryRedactor.redactMap(
            mapOf(
                "detail" to "token=secret",
                "sp_dc" to "raw_cookie_value",
                "X-BitChord-Token" to "raw_tok",
                "Authorization" to "Bearer raw_bearer",
                "codec" to "flac",
            ),
        )
        assertEquals("token=<redacted>", redacted["detail"])
        assertEquals("<redacted>", redacted["sp_dc"])
        assertEquals("<redacted>", redacted["X-BitChord-Token"])
        assertEquals("<redacted>", redacted["Authorization"])
        assertEquals("flac", redacted["codec"])
        assertEquals(null, TelemetryRedactor.redactOptional(null))
    }

    @Test fun classifiesFailureCategoriesIncludingExoPlayerHttpAndCyclicCause() {
        assertEquals(FailureCategory.TIMEOUT, TelemetryRedactor.classifyFailure(TimeoutException("slow")))
        assertEquals(FailureCategory.AUTH, TelemetryRedactor.classifyFailure(IllegalStateException("HTTP 401")))
        assertEquals(FailureCategory.AUTH, TelemetryRedactor.classifyFailure(IOException("Response code: 403")))
        assertEquals(FailureCategory.NOT_FOUND, TelemetryRedactor.classifyFailure(IllegalStateException("status=404")))
        assertEquals(FailureCategory.NETWORK, TelemetryRedactor.classifyFailure(IOException("offline")))
        assertEquals(FailureCategory.CODEC_UNSUPPORTED, TelemetryRedactor.classifyFailure(IllegalArgumentException("unsupported codec")))

        class FakeHttpIoException(val responseCode: Int) : IOException("bad status")
        assertEquals(FailureCategory.AUTH, TelemetryRedactor.classifyFailure(FakeHttpIoException(403)))
        assertEquals(FailureCategory.HTTP_ERROR, TelemetryRedactor.classifyFailure(FakeHttpIoException(502)))

        // Guard against cyclic throwable causes without hanging.
        val cyclicA = RuntimeException("a")
        val cyclicB = RuntimeException("b", cyclicA)
        cyclicA.initCause(cyclicB)
        assertEquals(FailureCategory.UNKNOWN, TelemetryRedactor.classifyFailure(cyclicA))
    }
}
