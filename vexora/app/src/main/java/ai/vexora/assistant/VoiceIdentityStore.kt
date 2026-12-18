package ai.vexora.assistant

import android.content.Context
import android.content.res.AssetManager
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import java.nio.ByteBuffer
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.math.sqrt

/** On-device speaker embedding storage; raw enrollment audio is never persisted. */
object VoiceIdentityStore {
    private const val PREFS = "vexora_voice_identity"
    private const val VALUE = "encrypted_owner_embedding"
    private const val KEY_ALIAS = "vexora_owner_voice_aes"
    private const val MODEL = "3dspeaker_speech_eres2net_base_sv_zh-cn_3dspeaker_16k.onnx"
    private const val SAMPLE_RATE = 16000

    fun createExtractor(assets: AssetManager): SpeakerEmbeddingExtractor =
        SpeakerEmbeddingExtractor(
            assetManager = assets,
            config = SpeakerEmbeddingExtractorConfig(
                model = MODEL, numThreads = 2, debug = false, provider = "cpu"
            )
        )

    fun computeEmbedding(extractor: SpeakerEmbeddingExtractor, chunks: List<FloatArray>): FloatArray? {
        if (chunks.isEmpty()) return null
        val stream: OnlineStream = extractor.createStream()
        return try {
            chunks.forEach { stream.acceptWaveform(it, sampleRate = SAMPLE_RATE) }
            stream.inputFinished()
            if (extractor.isReady(stream)) extractor.compute(stream) else null
        } finally {
            stream.release()
        }
    }

    fun isEnrolled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).contains(VALUE)

    fun save(context: Context, embedding: FloatArray): Boolean = runCatching {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val encrypted = cipher.doFinal(encode(embedding))
        val packed = ByteBuffer.allocate(4 + cipher.iv.size + encrypted.size)
            .putInt(cipher.iv.size).put(cipher.iv).put(encrypted).array()
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(VALUE, Base64.encodeToString(packed, Base64.NO_WRAP)).commit()
    }.getOrDefault(false)

    fun matches(context: Context, candidate: FloatArray): Boolean {
        val saved = load(context) ?: return false
        if (saved.size != candidate.size) return false
        var dot = 0.0
        var left = 0.0
        var right = 0.0
        for (i in saved.indices) {
            dot += saved[i] * candidate[i]
            left += saved[i] * saved[i]
            right += candidate[i] * candidate[i]
        }
        if (left <= 0.0 || right <= 0.0) return false
        return dot / (sqrt(left) * sqrt(right)) >= 0.52
    }

    private fun load(context: Context): FloatArray? = runCatching {
        val encoded = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(VALUE, null) ?: return null
        val packed = Base64.decode(encoded, Base64.NO_WRAP)
        val buffer = ByteBuffer.wrap(packed)
        val ivSize = buffer.int
        require(ivSize in 12..16)
        val iv = ByteArray(ivSize).also { buffer.get(it) }
        val encrypted = ByteArray(buffer.remaining()).also { buffer.get(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
        decode(cipher.doFinal(encrypted))
    }.getOrNull()

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private fun encode(values: FloatArray): ByteArray =
        ByteBuffer.allocate(4 + values.size * 4).putInt(values.size).apply {
            values.forEach { putFloat(it) }
        }.array()

    private fun decode(bytes: ByteArray): FloatArray {
        val buffer = ByteBuffer.wrap(bytes)
        val size = buffer.int
        require(size in 1..4096 && buffer.remaining() == size * 4)
        return FloatArray(size) { buffer.float }
    }
}
