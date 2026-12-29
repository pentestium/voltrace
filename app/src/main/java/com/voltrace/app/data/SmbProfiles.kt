package com.voltrace.app.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** A saved file server: where it is and who to sign in as. */
data class SmbProfile(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val host: String,
    /** Optional share to open straight away; empty lists all shares. */
    val share: String = "",
    /** Empty means guest access. */
    val user: String = "",
    val domain: String = "",
    /** The password encrypted with a key held in the Android Keystore, or null if not saved. */
    val savedPassword: String? = null,
    /** Old servers that only speak SMB1. Off by default because SMB1 is insecure. */
    val allowSmb1: Boolean = false,
) {
    val title: String get() = name.ifBlank { host }
    val summary: String
        get() = (if (user.isBlank()) "guest" else user) + " @ " + host + (if (share.isBlank()) "" else "/$share")
}

/** Encrypts small secrets with a key that never leaves the phone's secure hardware. */
object Secrets {
    private const val ALIAS = "voltrace_smb"

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return generator.generateKey()
    }

    fun encrypt(text: String): String? = try {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        Base64.encodeToString(cipher.iv + cipher.doFinal(text.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
    } catch (e: Exception) {
        null
    }

    fun decrypt(stored: String): String? = try {
        val bytes = Base64.decode(stored, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        String(cipher.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8)
    } catch (e: Exception) {
        null
    }
}

object SmbProfiles {
    private fun sp(context: Context) = context.getSharedPreferences("smb", Context.MODE_PRIVATE)

    fun load(context: Context): List<SmbProfile> {
        val out = ArrayList<SmbProfile>()
        try {
            val array = JSONArray(sp(context).getString("profiles", "[]"))
            for (i in 0 until array.length()) {
                val o = array.getJSONObject(i)
                out.add(
                    SmbProfile(
                        id = o.getString("id"),
                        name = o.optString("name"),
                        host = o.getString("host"),
                        share = o.optString("share"),
                        user = o.optString("user"),
                        domain = o.optString("domain"),
                        savedPassword = if (o.has("password")) o.getString("password") else null,
                        allowSmb1 = o.optBoolean("smb1"),
                    )
                )
            }
        } catch (_: Exception) {
        }
        return out.sortedBy { it.title.lowercase() }
    }

    private fun store(context: Context, profiles: List<SmbProfile>) {
        val array = JSONArray()
        for (p in profiles) {
            val o = JSONObject()
            o.put("id", p.id).put("name", p.name).put("host", p.host).put("share", p.share)
                .put("user", p.user).put("domain", p.domain).put("smb1", p.allowSmb1)
            if (p.savedPassword != null) o.put("password", p.savedPassword)
            array.put(o)
        }
        sp(context).edit().putString("profiles", array.toString()).apply()
    }

    fun save(context: Context, profile: SmbProfile): List<SmbProfile> {
        store(context, load(context).filter { it.id != profile.id } + profile)
        return load(context)
    }

    fun delete(context: Context, id: String): List<SmbProfile> {
        store(context, load(context).filter { it.id != id })
        return load(context)
    }
}
