package app.getmirza.qalam

/**
 * True when the batch is finished with and leaves the outbox: 2xx (taken) or 400, 413, 422 (the server refuses this
 * batch for good, so it is dropped, not retried forever). Everything else (401, 429, 5xx, a network error) is retried.
 */
fun qualityBatchFinished(httpStatus: Int): Boolean = httpStatus in 200..299 || httpStatus == 400 || httpStatus == 413 || httpStatus == 422

/** Posts one outbox batch to `/dictation/quality` with the user's bearer token. Never throws, never logs the body. */
class QualitySender(private val api: MirzaApi) {
    fun send(json: String): Boolean = try {
        api.postQuality(json)
    } catch (_: Exception) {
        false
    }
}
