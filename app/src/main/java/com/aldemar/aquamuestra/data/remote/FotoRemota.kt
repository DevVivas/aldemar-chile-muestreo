package com.aldemar.aquamuestra.data.remote

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Descarga la foto del servidor a la caché. Si no hay red, usa la última copia. */
object FotoRemota {
    suspend fun obtener(context: Context, id: String): String? = withContext(Dispatchers.IO) {
        val destino = File(context.cacheDir, "remota_$id.jpg")
        val temporal = File(context.cacheDir, "remota_$id.tmp")
        try {
            RetrofitClient.api.descargarFoto(id).byteStream().use { entrada ->
                temporal.outputStream().use { entrada.copyTo(it) }
            }
            temporal.copyTo(destino, overwrite = true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Sin foto en el servidor o sin conexión
        } finally {
            temporal.delete()
        }
        destino.takeIf { it.exists() }?.absolutePath
    }
}
