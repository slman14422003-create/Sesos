package com.sesos.app

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class ErrorClassifierTest {
    private fun c(msg: String) = ErrorClassifier.classify(RuntimeException(msg))

    @Test fun networkExceptionsAreNetwork() {
        assertEquals(ErrorType.NETWORK, ErrorClassifier.classify(UnknownHostException("host")))
        assertEquals(ErrorType.NETWORK, ErrorClassifier.classify(SocketTimeoutException("slow")))
        assertEquals(ErrorType.NETWORK, ErrorClassifier.classify(RuntimeException("wrapped", SocketTimeoutException())))
    }

    @Test fun httpStatuses() {
        assertEquals(ErrorType.HTTP_403, c("ERROR: unable to download video data: HTTP Error 403: Forbidden"))
        assertEquals(ErrorType.EXPIRED_URL, c("HTTP Error 410: Gone"))
        assertEquals(ErrorType.EXPIRED_URL, c("HTTP Error 403: the link has expired"))
        assertEquals(ErrorType.NETWORK, c("HTTP Error 503: Service Unavailable"))
        assertEquals(ErrorType.AUTH, c("HTTP Error 401: Unauthorized"))
    }

    @Test fun authAndFormat() {
        assertEquals(ErrorType.AUTH, c("ERROR: [facebook] Cannot parse data; login required"))
        assertEquals(ErrorType.AUTH, c("This video is private video"))
        assertEquals(ErrorType.UNSUPPORTED, c("ERROR: Unsupported URL: https://example.com/x"))
        assertEquals(ErrorType.UNSUPPORTED, c("Requested format is not available"))
        assertEquals(ErrorType.UNSUPPORTED, c("no output file"))
    }

    @Test fun storage() {
        assertEquals(ErrorType.STORAGE, ErrorClassifier.classify(IOException("No space left on device")))
        assertEquals(ErrorType.STORAGE, c("MediaStore insert failed"))
    }

    @Test fun unknown() {
        assertEquals(ErrorType.UNKNOWN, c("something odd"))
    }

    @Test fun failureCarriesItsType() {
        assertEquals(ErrorType.AUTH, ErrorClassifier.classify(DownloadFailure(ErrorType.AUTH, "x", null)))
    }
}
