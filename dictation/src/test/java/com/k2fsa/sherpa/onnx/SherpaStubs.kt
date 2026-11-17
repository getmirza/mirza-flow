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

// Streaming transducer (Nemotron-style), same shapes as sherpa-onnx 2.0.1's OnlineRecognizer API.
object OnlineProbe {
    var config: OnlineRecognizerConfig? = null
    var options = mutableMapOf<String, String>()
    var fed = 0
    var finished = false
    var decodes = 0
    var streamsReleased = 0
    var recognizerReleased = false
    fun reset() { config = null; options = mutableMapOf(); fed = 0; finished = false; decodes = 0; streamsReleased = 0; recognizerReleased = false }
}

class OnlineTransducerModelConfig { var encoder = ""; var decoder = ""; var joiner = "" }
class OnlineModelConfig {
    var transducer = OnlineTransducerModelConfig()
    var tokens = ""
    var numThreads = 0
    var debug = true
    var provider = ""
    var modelType = ""
}
class OnlineRecognizerConfig {
    var featConfig = FeatureConfig()
    var modelConfig = OnlineModelConfig()
    var enableEndpoint = true
    var decodingMethod = ""
}
class OnlineRecognizerResult(val text: String)

class OnlineStream {
    var pending = 0
    fun acceptWaveform(s: FloatArray, sampleRate: Int) { OnlineProbe.fed += s.size; pending += s.size; Probe.rate = sampleRate }
    fun inputFinished() { OnlineProbe.finished = true }
    fun setOption(key: String, value: String) { OnlineProbe.options[key] = value }
    fun release() { OnlineProbe.streamsReleased++ }
}

class OnlineRecognizer(assetManager: android.content.res.AssetManager?, config: OnlineRecognizerConfig) {
    init { OnlineProbe.config = config }
    fun createStream(hotwords: String) = OnlineStream()
    fun isReady(stream: OnlineStream) = stream.pending >= 1600
    fun decode(stream: OnlineStream) { stream.pending -= 1600; OnlineProbe.decodes++ }
    fun getResult(stream: OnlineStream) = OnlineRecognizerResult(" live ${OnlineProbe.fed} ")
    fun release() { OnlineProbe.recognizerReleased = true }
}
