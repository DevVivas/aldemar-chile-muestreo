package com.aldemar.aquamuestra.data.local

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Cifra la credencial guardada con una llave AES del Android Keystore. */
object CifradoCredencial {
    private const val ALIAS = "aquamuestra_sesion"
    private const val MODO = "AES/GCM/NoPadding"

    private fun llave(): SecretKey {
        val almacen = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (almacen.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val usos = KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, usos)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build()
            )
        }.generateKey()
    }

    fun cifrar(texto: String): String {
        val cifrador = Cipher.getInstance(MODO).apply { init(Cipher.ENCRYPT_MODE, llave()) }
        val datos = cifrador.iv + cifrador.doFinal(texto.toByteArray())
        return Base64.encodeToString(datos, Base64.NO_WRAP)
    }

    /** Devuelve null si no se puede descifrar (habrá que iniciar sesión otra vez). */
    fun descifrar(valor: String): String? {
        // Sesiones guardadas antes de este cambio (sin cifrar)
        if (valor.startsWith("Basic ")) return valor
        return try {
            val datos = Base64.decode(valor, Base64.NO_WRAP)
            val cifrador = Cipher.getInstance(MODO)
            cifrador.init(Cipher.DECRYPT_MODE, llave(), GCMParameterSpec(128, datos, 0, 12))
            String(cifrador.doFinal(datos, 12, datos.size - 12))
        } catch (e: Exception) {
            null
        }
    }
}
