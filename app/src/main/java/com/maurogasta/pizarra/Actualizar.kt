package com.maurogasta.pizarra

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread
import org.json.JSONObject

/* pizarra-88 (2-dic-2026, Mauro: «que le llegue el mensaje de que está disponible para actualizar y se actualice», para todas las APK).
   pizarra-90 (23-dic-2026, Mauro: «queda desactualizada hasta reinstalar la versión»): hasta la 89 esto SÓLO se miraba en «Ajustes de
   Timón», así que quien abre Timón por el ícono no se enteraba nunca (dos teléfonos se quedaron en la 88 con la 89 publicada). Ahora lo
   miran también el ícono (TiemposActivity) y el trabajo de cada 10 minutos (Despertar.periodico), siempre con el mismo freno de 6 h: el
   aviso llega sin abrir nada. Y la APK se baja como `Timon.apk`; `pizarra.apk` se sigue publicando, igual, para las versiones de antes.
   La app mira el release «ultimo» de este repo (a lo sumo cada 6 h): su título dice «Timón · corrida N» y N es el `versionCode` que
   le pone el workflow (`-PcodigoVersion=${{ github.run_number }}`). Si es más nuevo que el instalado, avisa (una notificación y una barra
   en la pantalla principal) y «Actualizar» baja la APK y le pide a Android que la instale ENCIMA (misma firma: no se pierde nada). Android
   siempre pide un toque para confirmar; eso no se puede saltear. Si el teléfono no deja instalar desde la app, se abre el permiso; si la
   bajada falla, se abre el enlace en el navegador. Un hilo nunca tira. */

const val RELEASE_ULTIMO = "https://api.github.com/repos/maurogasta-crypto/pizarra/releases/tags/ultimo"
const val APK_ULTIMA = "https://github.com/maurogasta-crypto/pizarra/releases/download/ultimo/Timon.apk"
const val EXTRA_ACTUALIZAR = "actualizar"
private const val CANAL_ACTUALIZAR = "actualizar"
private const val CADA = 6 * 3600_000L

/** La corrida que dice el título del release («Timón · corrida 100» → 100). */
fun corridaDelTitulo(t: String?): Int? = Regex("""corrida (\d+)""").find(t.orEmpty())?.groupValues?.get(1)?.toIntOrNull()

/** Hay que actualizar sólo si lo publicado es MÁS nuevo (una APK armada a mano, con un número más alto, no se pisa). */
fun hayVersionNueva(instalada: Long, publicada: Int?): Boolean = publicada != null && publicada > instalada

object Actualizar {
    private fun prefs(c: Context) = c.getSharedPreferences("actualizar", Context.MODE_PRIVATE)

    fun instalada(c: Context): Long {
        val p = c.packageManager.getPackageInfo(c.packageName, 0)
        return if (Build.VERSION.SDK_INT >= 28) p.longVersionCode else @Suppress("DEPRECATION") p.versionCode.toLong()
    }

    /** La corrida nueva que ya se sabe que existe (null si no hay). */
    fun nueva(c: Context): Int? = prefs(c).getInt("nueva", 0).takeIf { hayVersionNueva(instalada(c), it) }

    fun revisar(c: Context, ya: Boolean = false, alTerminar: (Int?) -> Unit = {}) {
        val p = prefs(c)
        val ahora = System.currentTimeMillis()
        if (!ya && ahora - p.getLong("mirado", 0) < CADA) { alTerminar(nueva(c)); return }
        thread {
            try {
                if (Nube.sinRed) throw ErrorNube("Sin conexión (banco de pruebas).")
                val con = URL(RELEASE_ULTIMO).openConnection() as HttpURLConnection
                con.connectTimeout = 10_000; con.readTimeout = 15_000
                con.setRequestProperty("Accept", "application/vnd.github+json")
                con.setRequestProperty("User-Agent", "timon-android")
                val n = corridaDelTitulo(JSONObject(con.inputStream.bufferedReader().use { it.readText() }).optString("name"))
                p.edit().putLong("mirado", ahora).putInt("nueva", n ?: 0).apply()
                val nv = nueva(c)
                if (nv != null && p.getInt("avisada", 0) != nv) { avisar(c, nv); p.edit().putInt("avisada", nv).apply() }
                Bitacora.anotar(c, "actualizar: publicada ${n ?: "?"}, instalada ${instalada(c)}")
                alTerminar(nv)
            } catch (e: Throwable) {
                Bitacora.anotar(c, "actualizar: no se pudo mirar (${e.javaClass.simpleName})")
                try { alTerminar(nueva(c)) } catch (_: Throwable) { }
            }
        }
    }

    private fun avisar(c: Context, n: Int) {
        try {
            val nm = c.getSystemService(NotificationManager::class.java) ?: return
            nm.createNotificationChannel(NotificationChannel(CANAL_ACTUALIZAR, "Versión nueva de Timón", NotificationManager.IMPORTANCE_DEFAULT))
            val abrir = PendingIntent.getActivity(c, 88, Intent(c, MainActivity::class.java).putExtra(EXTRA_ACTUALIZAR, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val n2 = android.app.Notification.Builder(c, CANAL_ACTUALIZAR)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("Hay una versión nueva de Timón")
                .setContentText("Tocá para actualizar (corrida $n).")
                .setContentIntent(abrir).setAutoCancel(true).build()
            nm.notify(CANAL_ACTUALIZAR.hashCode(), n2)
        } catch (e: Throwable) { Bitacora.anotar(c, "actualizar: no se pudo avisar (${e.javaClass.simpleName})") }
    }

    /** Baja la APK nueva de Timón y le pide a Android que la instale encima. `decir` cuenta qué pasa. */
    fun instalar(a: Activity, decir: (String) -> Unit) = instalar(a, APK_ULTIMA, "la versión nueva", decir)

    /** Lo mismo para cualquier app nuestra (pizarra-93, Bajar.kt). `decir` se llama siempre en el hilo de la pantalla. */
    fun instalar(a: Activity, url: String, que: String, decir: (String) -> Unit) {
        if (!a.packageManager.canRequestPackageInstalls()) {
            decir("Permití «Instalar apps desconocidas» para Timón, volvé acá y tocá el botón otra vez.")
            try { a.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + a.packageName))) } catch (_: Throwable) { }
            return
        }
        decir("Bajando $que…")
        thread {
            try {
                val dicho = { p: Int -> a.runOnUiThread { decir("Bajando $que… $p %") } }
                bajar(a, url, "", false, dicho) { }
                Bitacora.anotar(a, "actualizar: APK bajada ($que), pidiendo instalar")
                a.runOnUiThread { decir("Listo: confirmá en la pantalla de Android.") }
            } catch (e: Throwable) {
                Bitacora.anotar(a, "actualizar: no se pudo bajar $que (${e.javaClass.simpleName})")
                a.runOnUiThread {
                    decir("No se pudo bajar desde la app; la abro en el navegador.")
                    try { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (_: Throwable) { }
                }
            }
        }
    }

    /** pizarra-104: a quién le interesa lo que contesta Android (Versiones.kt): sesión, resultado y detalle. En el hilo de la pantalla. */
    @Volatile var alContestar: ((Int, Int, String) -> Unit)? = null

    /**
     * Baja una APK y se la entrega a Android. Se llama desde un hilo y TIRA si no pudo. `antes` recibe el número de sesión justo
     * antes de pedir la instalación (la respuesta puede llegar enseguida). `sola`: que no pregunte, donde Android lo permite
     * (12 o más nuevo y sólo lo que instaló Timón); si no lo permite, pregunta como siempre.
     */
    fun bajar(c: Context, url: String, paquete: String, sola: Boolean, avance: (Int) -> Unit, antes: (Int) -> Unit) {
        if (Nube.sinRed) throw ErrorNube("Sin conexión (banco de pruebas).")
        val pi = c.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        if (paquete.isNotEmpty()) params.setAppPackageName(paquete)   // si la APK fuera otra, Android la rechaza
        if (sola && Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        val id = pi.createSession(params)
        try {
            pi.openSession(id).use { s ->
                val con = URL(url).openConnection() as HttpURLConnection
                con.instanceFollowRedirects = true; con.connectTimeout = 15_000; con.readTimeout = 60_000
                con.setRequestProperty("User-Agent", "timon-android")
                con.inputStream.use { ins -> s.openWrite("app.apk", 0, -1).use { out ->
                    val total = con.contentLengthLong; val b = ByteArray(64 * 1024); var van = 0L; var dicho = 0
                    while (true) {
                        val n = ins.read(b); if (n < 0) break
                        out.write(b, 0, n); van += n
                        val p = porciento(van, total)
                        if (p >= dicho + 10) { dicho = p; avance(p) }
                    }
                    s.fsync(out)
                } }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                antes(id)
                s.commit(PendingIntent.getBroadcast(c, id, Intent(c, InstalarReceiver::class.java), flags).intentSender)
            }
        } catch (e: Throwable) { try { pi.abandonSession(id) } catch (_: Throwable) { }; throw e }   // una bajada cortada no deja basura
    }
}

/** Cuánto va de la bajada; 0 si el servidor no dijo el tamaño. */
fun porciento(van: Long, total: Long): Int = if (total <= 0) 0 else (van * 100 / total).toInt().coerceIn(0, 100)

/** Lo que contesta Android al instalar: si pide la confirmación de la persona, se la muestra. */
class InstalarReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        try {
            val como = i.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)
            Actualizar.alContestar?.invoke(i.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1), como, i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty())
            when (como) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    @Suppress("DEPRECATION") val confirmar = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                    c.startActivity(confirmar.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                PackageInstaller.STATUS_SUCCESS -> { Bitacora.anotar(c, "actualizar: instalada"); AppsWidget.dibujar(c) }   // deja de decir «⬇»
                PackageInstaller.STATUS_FAILURE_ABORTED -> Bitacora.anotar(c, "actualizar: la persona dijo que no")
                else -> Bitacora.anotar(c, "actualizar: Android dijo ${i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty().take(80)}")
            }
        } catch (e: Throwable) { Bitacora.anotar(c, "actualizar: ${e.javaClass.simpleName}") }
    }
}
