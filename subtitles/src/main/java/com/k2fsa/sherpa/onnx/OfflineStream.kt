package com.k2fsa.sherpa.onnx

class OfflineStream(ptr: Long) {
    private val handle: java.util.concurrent.atomic.AtomicLong

    init {
        require(ptr != 0L) { "Failed to create native OfflineStream" }
        handle = java.util.concurrent.atomic.AtomicLong(ptr)
    }

    internal fun requirePtr(): Long = handle.get().also { check(it != 0L) { "OfflineStream has been released" } }

    fun acceptWaveform(samples: FloatArray, sampleRate: Int) =
        acceptWaveform(requirePtr(), samples, sampleRate)

    fun setOption(key: String, value: String) = setOption(requirePtr(), key, value)

    fun getOption(key: String): String = getOption(requirePtr(), key)

    protected fun finalize() {
        release()
    }

    fun release() {
        val p = handle.getAndSet(0L)
        if (p != 0L) delete(p)
    }

    fun use(block: (OfflineStream) -> Unit) {
        try {
            block(this)
        } finally {
            release()
        }
    }

    private external fun acceptWaveform(ptr: Long, samples: FloatArray, sampleRate: Int)
    private external fun setOption(ptr: Long, key: String, value: String)
    private external fun getOption(ptr: Long, key: String): String
    private external fun delete(ptr: Long)

    companion object {
        init {
            System.loadLibrary("sherpa-onnx-jni")
        }
    }
}
