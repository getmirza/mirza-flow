package com.k2fsa.sherpa.onnx

// Stand-ins shaped like the real engine classes (checked against `javap` of sherpa-onnx 2.0.1), so the
// reflection in SherpaBridge is tested without the native library. The real classes only exist in the
// downloaded engine pack.

object Probe {
    var config: OfflineRecognizerConfig? = null
    var decoded: FloatArray? = null
    var rate = 0
    var streamsReleased = 0
    var recognizerReleased = false
}

class FeatureConfig { var sampleRate = 0; var featureDim = 0 }
class OfflineNemoEncDecCtcModelConfig { var model = "" }
class OfflineModelConfig {
    var nemo = OfflineNemoEncDecCtcModelConfig()
    var tokens = ""
    var numThreads = 0
    var debug = true
    var provider = ""
}
class OfflineRecognizerConfig {
    var featConfig = FeatureConfig()
    var modelConfig = OfflineModelConfig()
    var decodingMethod = ""
}
class OfflineRecognizerResult(val text: String)

class OfflineStream {
    var samples: FloatArray = FloatArray(0)
    fun acceptWaveform(s: FloatArray, sampleRate: Int) { samples = s; Probe.rate = sampleRate }
    fun release() { Probe.streamsReleased++ }
}

class OfflineRecognizer(assetManager: android.content.res.AssetManager?, config: OfflineRecognizerConfig) {
    init { Probe.config = config }
    fun createStream() = OfflineStream()
    fun decode(stream: OfflineStream) { Probe.decoded = stream.samples }
    fun getResult(stream: OfflineStream) = OfflineRecognizerResult("متن ${stream.samples.size}")
    fun release() { Probe.recognizerReleased = true }
}
