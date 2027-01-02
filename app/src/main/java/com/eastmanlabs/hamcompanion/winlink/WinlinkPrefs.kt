package com.eastmanlabs.hamcompanion.winlink

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface SecretBox {
    fun seal(plain: String): String
    fun open(sealed: String): String
}

/** AES-GCM with a key that never leaves the Android Keystore. Stored form: base64(iv + ciphertext). */
class KeystoreBox(private val alias: String = "winlink") : SecretBox {
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    override fun seal(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.encodeToString(c.iv + c.doFinal(plain.toByteArray()), Base64.NO_WRAP)
    }
    override fun open(sealed: String): String {
        val b = Base64.decode(sealed, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 0, 12)) }
        return String(c.doFinal(b, 12, b.size - 12))
    }
}

/** Winlink settings. The password is only ever stored sealed and is never logged or shown. */
class WinlinkPrefs(ctx: Context, private val box: SecretBox = KeystoreBox()) {
    private val p = ctx.applicationContext.getSharedPreferences("winlink", Context.MODE_PRIVATE)
    var password: String?
        get() = p.getString("password", null)?.let { runCatching { box.open(it) }.getOrNull() }
        set(raw) { val v = raw?.trim(); p.edit().apply { if (v.isNullOrEmpty()) remove("password") else putString("password", box.seal(v)) }.commit() } // trim: stray pasted spaces broke login
    val hasPassword get() = p.contains("password")
    /** "internet", "radio" or "hf": the Winlink page's Connect via switch. */
    var connectVia: String get() = p.getString("connectVia", "internet")!!; set(v) { p.edit().putString("connectVia", v).apply() }
    /** The id of the packet gateway picked last. */
    var gateway: String? get() = p.getString("gateway", null); set(v) { p.edit().putString("gateway", v).apply() }
    /** Packet gateways typed in by hand, newest first. */
    var typed: List<com.eastmanlabs.hamcompanion.station.Station>
        get() = typedGateways(p.getString("typedGateways", "")!!)
        set(v) { p.edit().putString("typedGateways", typedGatewaysText(v.take(10))).apply() }
    /** The HF modem: the one inside the app, or the separate XARA app. */
    var hfBuiltIn: Boolean get() = p.getBoolean("hfBuiltIn", true); set(v) { p.edit().putBoolean("hfBuiltIn", v).apply() }
    /** The HF radio whose frequency the app sets when the XARA app is the modem. Null: set by hand. */
    var hfRig: HfRig? get() = HfRig.entries.firstOrNull { it.name == p.getString("hfRig", null) }; set(v) { p.edit().putString("hfRig", v?.name).apply() }
    var hfBand: HfBand get() = HfBand.entries.firstOrNull { it.name == p.getString("hfBand", null) } ?: HfBand.M40; set(v) { p.edit().putString("hfBand", v.name).apply() }
}
