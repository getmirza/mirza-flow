package app.getmirza.qalam

/** Posts one outbox batch to `/dictation/quality` with the user's bearer token. Never throws, never logs the body. */
class QualitySender(private val api: MirzaApi) {
    fun send(json: String): Boolean = try {
        api.postQuality(json)
    } catch (_: Exception) {
        false
    }
}
