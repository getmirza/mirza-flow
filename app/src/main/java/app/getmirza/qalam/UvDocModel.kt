package app.getmirza.qalam

// The only place for the model's address, size and SHA-256 (the file `tools/uvdoc/export_onnx.py` makes).
private const val UVDOC_FILE = "uvdoc.onnx"
// The web server serves `models/<id>/model.onnx` (and LICENSE beside it); on the phone the file keeps its own name.
private const val UVDOC_URL = "${EnginePack.BASE_URL}/models/uvdoc/model.onnx"
private const val UVDOC_BYTES = 15_823_658L
private const val UVDOC_SHA256 = "95d42c3e483f389a54e972deb77791053625d2d9dbd0f0f546fe96ae389b4f17"

/**
 * The file of «صاف‌کردن خودکار خمیدگی» in the scanner ([PageUnwarp]): UVDoc (Tanguy Magne, MIT), our own ONNX copy of
 * the author's weights, hosted beside the speech models. See [PhoneModel].
 */
object UvDocModel : PhoneModel("unwarp", "scan-uvdoc", listOf(ModelFile(UVDOC_FILE, UVDOC_BYTES, UVDOC_SHA256, listOf(UVDOC_URL)))) {
    const val FILE = UVDOC_FILE
    /** The licence asks for the author's name beside the model. */
    const val CREDIT = "UVDoc © Tanguy Magne, MIT"
}
