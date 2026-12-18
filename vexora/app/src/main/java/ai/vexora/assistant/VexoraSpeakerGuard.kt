package ai.vexora.assistant

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * On-device speaker embedding enrollment and similarity check.
 * This is a convenience voice match, not liveness detection or a secure authentication factor.
 */
class VexoraSpeakerGuard(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val extractor = SpeakerEmbeddingExtractor(
        assetManager = appContext.assets,
        config = SpeakerEmbeddingExtractorConfig(
            model = MODEL_ASSET,
            numThreads = 2,
            debug = false,
            provider = "cpu"
        )
    )

    fun enroll(samples: FloatArray) {
        require(samples.size >= MIN_ENROLL_SAMPLES) {
            "Ses kaydı en az 3 saniye olmalı. Gürültüsüz bir ortamda tekrar dene."
        }
        val embedding = createEmbedding(samples)
        prefs.edit().putString(PROFILE_KEY, encrypt(encodeEmbedding(embedding))).apply()
    }

    fun verify(samples: FloatArray): Float {
        require(samples.size >= MIN_VERIFY_SAMPLES) { "Ses doğrulama için konuşma çok kısa." }
        val encoded = prefs.getString(PROFILE_KEY, null)
            ?: throw IllegalStateException("Henüz sahip sesi tanıtılmamış.")
        val owner = decodeEmbedding(decrypt(encoded))
        val current = createEmbedding(samples)
        return cosineSimilarity(owner, current)
    }

    fun release() {
        runCatching { extractor.release() }
    }

    private fun createEmbedding(samples: FloatArray): FloatArray {
        val stream = extractor.createStream()
        return try {
            // Split large recordings into manageable chunks for the native API.
            var offset = 0
            while (offset < samples.size) {
                val end = minOf(offset + CHUNK_SAMPLES, samples.size)
                stream.acceptWaveform(samples.copyOfRange(offset, end), SAMPLE_RATE)
                offset = end
            }
            stream.inputFinished()
            check(extractor.isReady(stream)) { "Ses kaydından bir ses profili çıkarılamadı." }
            extractor.compute(stream)
        } finally {
            stream.release()
        }
    }

    private fun encodeEmbedding(embedding: FloatArray): String {
        val buffer = ByteBuffer.allocate(4 + embedding.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        buffer.putInt(embedding.size)
        embedding.forEach(buffer::putFloat)
        return Base64.encodeToString(buffer.array(), Base64.NO_WRAP)
    }

    private fun decodeEmbedding(value: String): FloatArray {
        val bytes = Base64.decode(value, Base64.NO_WRAP)
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val size = buffer.int
        require(size in 1..4096 && bytes.size == 4 + size * 4) { "Kayıtlı ses profili bozuk." }
        return FloatArray(size) { buffer.float }
    }

    private fun encrypt(value: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP)
    }

    private fun decrypt(value: String): String {
        val combined = Base64.decode(value, Base64.NO_WRAP)
        require(combined.size > 12) { "Şifreli ses profili bozuk." }
        val iv = combined.copyOfRange(0, 12)
        val ciphertext = combined.copyOfRange(12, combined.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(ciphertext), Charsets.UTF_8)
    }

    private fun getOrCreateKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private fun cosineSimilarity(first: FloatArray, second: FloatArray): Float {
        require(first.size == second.size) { "Ses modeli boyutları uyuşmuyor." }
        var dot = 0.0
        var normA = 0.0
        var normB = 0.0
        for (i in first.indices) {
            dot += first[i] * second[i]
            normA += first[i] * first[i]
            normB += second[i] * second[i]
        }
        if (normA <= 0.0 || normB <= 0.0) return 0f
        return (dot / (kotlin.math.sqrt(normA) * kotlin.math.sqrt(normB))).toFloat()
    }

    companion object {
        private const val PREFS_NAME = "vexora_private"
        private const val PROFILE_KEY = "owner_voice_profile_enc"
        private const val KEY_ALIAS = "vexora_owner_voice_key_v1"
        private const val MODEL_ASSET = "speaker-id.onnx"
        private const val SAMPLE_RATE = 16000
        private const val CHUNK_SAMPLES = 16000
        private const val MIN_ENROLL_SAMPLES = SAMPLE_RATE * 3
        private const val MIN_VERIFY_SAMPLES = SAMPLE_RATE * 12 / 10

        fun hasProfile(context: Context): Boolean =
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .contains(PROFILE_KEY)

        fun removeProfile(context: Context) {
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().remove(PROFILE_KEY).apply()
        }
    }
}
