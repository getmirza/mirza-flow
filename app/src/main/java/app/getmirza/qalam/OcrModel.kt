package app.getmirza.qalam

import android.content.Context

private const val BINA = "https://huggingface.co/Reza2kn/Bina-0.4-Microscopy/resolve/78886cef0ba985b47f9807a0a059f60be94087bc"

private fun bina(name: String, bytes: Long, sha256: String) = ModelFile(name, bytes, sha256, listOf("$BINA/$name"))

/**
 * The files of «خواندن متن عکس بدون اینترنت»: downloaded on request from the author's Hugging Face repository at one
 * fixed revision (we do not host them). See [PhoneModel].
 */
object OcrModel : PhoneModel("ocr", "ocr-bina", listOf(
    bina("vocab.json", 20_007L, "d4330d46b65dca6f328fa6191bf02240c819ad83d9216bd9c78c13de895048dc"),
    bina("det_main.onnx", 2_858_861L, "19834986995b2445d4242b4ddf691568fd9c62f23ad639310f460f8f839122b4"),
    bina("det_print.onnx", 2_858_861L, "fe5aa44fa6092c79ee165a1f3fc741bb27e2c5f2d935cf099f0591a86a5b7ee8"),
    bina("reader.int8.onnx", 8_912_732L, "6f63a4f371541961c46afe32a7887ff73d173458187eca2971bfd80a06c308e2"),
)) {
    const val CREDIT = "Bina 0.4 Microscopy, Reza2kn, CC BY-NC 4.0"

    // Pictures and PDFs that waited for this are read now.
    override fun arrived(app: Context) = Sources.get(app).readWaitingOnPhone()
}
