package com.flowpilot.app.places

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.flowpilot.app.data.security.SecretCipher
import java.security.MessageDigest

/** App-private encrypted preferences, deliberately outside automation storage and every export path. */
internal object PlacesAccess {
    private const val KEY = "places_api_key"
    private fun preferences(context: Context) =
        context.applicationContext.getSharedPreferences("google_places", Context.MODE_PRIVATE)

    fun configured(context: Context) = preferences(context).contains(KEY)
    fun valid(key: String) = key.length in 20..180 && key.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it in "_-" }

    fun read(context: Context): String? {
        val encrypted = preferences(context).getString(KEY, null) ?: return null
        if (!SecretCipher.isEncrypted(encrypted)) return null
        return SecretCipher.decryptOrNull(encrypted)?.takeIf(::valid)
    }

    fun save(context: Context, key: String?): Boolean {
        val edit = preferences(context).edit()
        if (key == null) return edit.remove(KEY).commit()
        require(valid(key))
        val encrypted = SecretCipher.encrypt(key)
        check(SecretCipher.isEncrypted(encrypted))
        return edit.putString(KEY, encrypted).commit()
    }

    // Google's Android key restriction uses the SHA-1 signing certificate fingerprint.
    @Suppress("DEPRECATION")
    fun fingerprint(context: Context): String {
        val pm = context.packageManager
        val cert = if (Build.VERSION.SDK_INT >= 28) {
            pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                .signingInfo?.apkContentsSigners?.firstOrNull()
        } else {
            pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES).signatures?.firstOrNull()
        }
        return MessageDigest.getInstance("SHA-1").digest(requireNotNull(cert).toByteArray())
            .joinToString("") { "%02X".format(it.toInt() and 255) }
    }
}
