package app.getmirza.qalam

class FakeQualityClock(var now: Long = 0L) : QualityClock {
    override fun nowMs(): Long = now
}

class MemoryQualityStore : QualityStore {
    var text: String? = null
    override fun read(): String? = text
    override fun write(text: String) {
        this.text = text
    }
    override fun delete() {
        text = null
    }
}

fun uuidOf(n: Int): String = "00000000-0000-4000-8000-%012d".format(n)
