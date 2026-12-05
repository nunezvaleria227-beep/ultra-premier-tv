package com.example.mitvplayer

import android.content.Context
import android.os.Build
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Avisos de fallas al celular del dueño de la app (sin que el cliente tenga que hacer nada), por ntfy.sh: el dueño
 * instala la app "ntfy" en su celular y se suscribe al tema [TOPIC] (el mismo de Red Max Plus y Facst Play TV).
 *
 * Por ahora avisa cuando un cliente entra pero el servidor no le manda canales, películas ni series: llega qué
 * contestó el servidor, para saber qué pasa. Nunca se manda la contraseña.
 * Para no llenar el celular de avisos: el mismo aviso una vez cada 2 horas por aparato, y como mucho 20 al día.
 */
object FailureReport {
    /** Tema de ntfy al que se suscribe el dueño. Quien lo sepa puede leer los avisos: no compartirlo. */
    const val TOPIC = "redmaxplus-fallas-5k9g5lmgh3"
    private const val URL = "https://ntfy.sh/"
    private const val SAME_FAILURE_MS = 2 * 60 * 60 * 1000L
    private const val MAX_PER_DAY = 20

    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    /** No se avisa desde las compilaciones de prueba ni de depuración. */
    private fun enabled(context: Context): Boolean =
        !Config.QA_BUILD && (context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) == 0

    /**
     * Entró, pero el servidor no mandó canales, películas ni series (ni probando otras identificaciones y los otros
     * servidores). Lleva lo que contestó el servidor, para saber qué pasa. Nunca la contraseña.
     */
    fun noContent(context: Context, user: String, lines: List<String>) {
        if (!enabled(context)) return
        val app = context.applicationContext
        Thread({
            sendBlocking(
                app,
                key = "sin-contenido:$user",
                title = "Ultra Premier TV · entró sin contenido: ${user.ifBlank { "—" }}",
                lines = lines,
                priority = 4,
                tags = listOf("tv")
            )
        }, "aviso-sin-contenido").start()
    }

    private fun sendBlocking(
        context: Context,
        key: String,
        title: String,
        lines: List<String>,
        priority: Int,
        tags: List<String>
    ): Boolean {
        val prefs = context.getSharedPreferences("avisos_fallas", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val today = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(now))
        val sentToday = if (prefs.getString("dia", null) == today) prefs.getInt("cuantos", 0) else 0
        if (sentToday >= MAX_PER_DAY) return false
        val lastSame = prefs.getLong("k:" + key.hashCode(), 0L)
        if (now - lastSame < SAME_FAILURE_MS) return true

        val message = (lines + device(context)).joinToString("\n")
        val json = JSONObject()
            .put("topic", TOPIC)
            .put("title", title.take(120))
            .put("message", message.take(3_500))
            .put("priority", priority)
            .put("tags", JSONArray(tags))
        return try {
            val request = Request.Builder()
                .url(URL)
                .post(json.toString().toRequestBody("application/json".toMediaType()))
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return false
            }
            prefs.edit()
                .putString("dia", today)
                .putInt("cuantos", sentToday + 1)
                .putLong("k:" + key.hashCode(), now)
                .apply()
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun device(context: Context): List<String> {
        val version = try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"
        } catch (e: Exception) {
            "?"
        }
        return listOf(
            "App: Ultra Premier TV $version",
            "Aparato: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE})"
        )
    }
}
