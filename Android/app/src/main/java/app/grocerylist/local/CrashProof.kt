package app.grocerylist.local

/** Throwaway crash proof for the nightly workflow. Do not merge. */
internal object CrashProof {
    @Volatile private var armed = false

    fun arm() {
        armed = true
    }

    fun crashIfArmed() {
        if (armed) throw IllegalStateException("nightly crash proof")
    }
}
