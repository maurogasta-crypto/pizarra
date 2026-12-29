package com.maurogasta.pizarra

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.graphics.Color
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.FileNotFoundException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread
import org.json.JSONObject

// ─────────────────────────────────────────────────────────────────────────────
// Versiones.kt — «🔄 Versiones»: mira todas las apps nuestras de este teléfono y actualiza las viejas. Sello: pizarra-104
//
// Mauro, 29-dic-2026: «revisar versiones para que actualice automáticamente y descargue de los repositorios las últimas
// versiones y corra las actualizaciones en las que estén desactualizadas». Se llega con el botón del widget «Mis apps» o
// desde los ajustes. Un toque: mira, baja e instala una por una. Timón va al final, porque al actualizarse se cierra.
//
// Android deja actualizar sin preguntar (12 o más nuevo) sólo lo que instaló esta misma app: la primera vez pide
// confirmar cada una y después, si el teléfono lo respeta, ya no. Dos cosas NO van solas: la de la Hilux (instalarla
// cierra la app y corta el viaje que esté grabando) y bajar con datos móviles (se dice cuánto pesa y se espera el toque).
// Sólo toca lo de APPS_ECO que ya está instalado; Android rechaza una APK que no tenga la misma firma.
// ─────────────────────────────────────────────────────────────────────────────

/** Lo publicado según `version.json`. `nativa` (Casa de Puntos): el último cambio de la parte de Android; lo demás de esa app ya llega solo. */
fun versionDeJson(t: String?): Long? = try {
    JSONObject(t.orEmpty()).let { o -> o.optLong("nativa", 0).takeIf { it > 0 } ?: o.optLong("versionCode", 0).takeIf { it > 0 } }
} catch (e: Throwable) { null }

data class VersionApp(val app: AppEco, val instalada: Long, /** null: no se pudo mirar. Nunca se dice «al día» sin saberlo. */ val publicada: Long?, val bytes: Long = 0) {
    val vieja get() = publicada != null && publicada > instalada
}

/** No se actualizan solas: piden su propio toque. */
val CON_SU_TOQUE = setOf("hilux")

/** Las que se actualizan solas, en orden: Timón, última. */
fun colaDeVersiones(l: List<VersionApp>): List<VersionApp> = l.filter { it.vieja && it.app.id !in CON_SU_TOQUE }.sortedBy { it.app.id == "timon" }

fun resumenDeVersiones(l: List<VersionApp>): String {
    if (l.isEmpty()) return "No se pudo mirar. Probá otra vez."
    val viejas = l.count { it.vieja }; val sin = l.count { it.publicada == null }
    val a = when { viejas == 1 -> "Hay 1 app para actualizar."; viejas > 1 -> "Hay $viejas apps para actualizar."; sin == 0 -> "Todas están al día."; else -> "" }
    val b = when { sin == 0 -> ""; sin == l.size -> "No se pudo mirar ninguna. Fijate si hay señal y probá otra vez."; sin == 1 -> "Una no se pudo mirar."; else -> "$sin no se pudieron mirar." }
    return "$a $b".trim()
}

fun enMegas(b: Long): String = if (b <= 0) "" else "${((b + 524_288) / 1_048_576).coerceAtLeast(1)} MB"

object Versiones {
    private fun prefs(c: Context) = c.getSharedPreferences("versiones", Context.MODE_PRIVATE)

    fun instalada(c: Context, paquete: String): Long? = try {
        val p = c.packageManager.getPackageInfo(paquete, 0)
        if (Build.VERSION.SDK_INT >= 28) p.longVersionCode else @Suppress("DEPRECATION") p.versionCode.toLong()
    } catch (e: Throwable) { null }

    /** Cuántas quedaron viejas según la última vez que se miró. No sale a la red: es lo que pinta el widget. */
    fun viejas(c: Context): Int = APPS_ECO.count { a -> prefs(c).getLong(a.id, 0).let { it > 0 && it > (instalada(c, a.paquete) ?: Long.MAX_VALUE) } }

    fun guardar(c: Context, l: List<VersionApp>) = prefs(c).edit().apply { for (v in l) if (v.publicada != null) putLong(v.app.id, v.publicada) }.apply()

    private fun abrir(url: String): HttpURLConnection {
        if (Nube.sinRed) throw ErrorNube("Sin conexión (banco de pruebas).")
        return (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true; connectTimeout = 10_000; readTimeout = 15_000
            setRequestProperty("User-Agent", "timon-android")
        }
    }
    /** Cuánto pesa la APK. Se pide como la bajada y se corta: a un HEAD, GitHub le contesta 401 en algunas. */
    private fun pesa(url: String): Long = abrir(url).run { setRequestProperty("Accept-Encoding", "identity"); try { contentLengthLong.coerceAtLeast(0) } finally { disconnect() } }
    private fun leer(url: String) = abrir(url).inputStream.bufferedReader().use { it.readText() }

    /** El `version.json` de su release; la que todavía no lo publica (Hilux, Theremin) dice la corrida en el título. */
    fun publicada(a: AppEco): Long? = try { versionDeJson(leer("${a.release}/version.json")) }
        catch (e: FileNotFoundException) { corridaDelTitulo(JSONObject(leer("https://api.github.com/repos/maurogasta-crypto/${a.repo}/releases/tags/ultimo")).optString("name"))?.toLong() }

    /** Para el banco: se cambia por una respuesta inventada. */
    @Volatile var mirar: (AppEco) -> Long? = ::publicada

    /** Mira todas a la vez. Se llama desde un hilo. */
    fun revisar(c: Context, conPeso: Boolean): List<VersionApp> {
        val hay = APPS_ECO.mapNotNull { a -> instalada(c, a.paquete)?.let { a to it } }
        val salida = arrayOfNulls<VersionApp>(hay.size)
        hay.mapIndexed { i, (a, v) -> thread {
            var x = VersionApp(a, v, null)
            try {
                x = x.copy(publicada = mirar(a))
                if (conPeso && x.vieja) x = x.copy(bytes = pesa(a.enlace))
            } catch (e: Throwable) { Bitacora.anotar(c, "versiones: ${a.id} no se pudo mirar del todo (${e.javaClass.simpleName})") }
            salida[i] = x
        } }.forEach { it.join() }
        return salida.filterNotNull().also { guardar(c, it) }
    }
}

class VersionesActivity : Activity() {
    private lateinit var raiz: LinearLayout
    private var lista: List<VersionApp> = emptyList()
    private val dicho = HashMap<String, String>()      // id de la app → qué pasó con ella
    private var cola: List<VersionApp> = emptyList()   // lo que falta hacer solo
    private var actual: VersionApp? = null
    private var bajando = false                        // la APK está viniendo
    private var sesion = -1                            // lo que se le pidió a Android
    private var mirando = false
    private var conDatos = false                       // dijo que sí a bajar con datos móviles

    override fun onCreate(estado: Bundle?) {
        super.onCreate(estado)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        raiz = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(FONDO_V); setPadding(dp(20), dp(20), dp(20), dp(28)) }
        val vista = ScrollView(this).apply { setBackgroundColor(FONDO_V); isFillViewport = true; addView(raiz) }
        if (Build.VERSION.SDK_INT >= 30) vista.setOnApplyWindowInsetsListener { v, ins ->
            val m = ins.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            v.setPadding(m.left, m.top, m.right, m.bottom); ins
        }
        setContentView(vista)
        Actualizar.alContestar = { id, como, detalle -> if (id == sesion) contesto(como, detalle) }
        revisar()
    }

    override fun onDestroy() { Actualizar.alContestar = null; super.onDestroy() }

    /** Tocar otra vez el botón del widget con todo quieto: se mira de nuevo. */
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); if (!mirando && actual == null) revisar() }

    override fun onResume() {
        super.onResume()
        val a = actual
        // Hay teléfonos que instalan y no avisan: al volver se comprueba.
        if (a != null && !bajando && (Versiones.instalada(this, a.app.paquete) ?: 0) >= (a.publicada ?: Long.MAX_VALUE)) contesto(PackageInstaller.STATUS_SUCCESS, "")
        else if (a == null && !mirando) seguir()   // volvió de dar el permiso
    }

    private fun revisar() {
        mirando = true; dicho.clear(); lista = emptyList(); cola = emptyList(); pintar()
        val conPeso = medida()
        thread {
            val l = try { Versiones.revisar(applicationContext, conPeso) } catch (e: Throwable) { Bitacora.anotar(applicationContext, "versiones: ${e.javaClass.simpleName}"); emptyList() }
            runOnUiThread { if (!isDestroyed) { mirando = false; lista = l; cola = colaDeVersiones(l); AppsWidget.dibujar(applicationContext); seguir() } }
        }
    }

    private fun medida() = try { getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered } catch (e: Throwable) { false }
    private fun puede() = packageManager.canRequestPackageInstalls()

    /** La siguiente de la cola, si nada la frena. */
    private fun seguir() {
        if (actual == null && cola.isNotEmpty() && puede() && (conDatos || !medida())) { val v = cola.first(); cola = cola.drop(1); instalar(v, true) }
        else pintar()
    }

    private fun instalar(v: VersionApp, sola: Boolean) {
        actual = v; bajando = true; sesion = -1
        dicho[v.app.id] = "Bajando…"; pintar()
        val app = applicationContext
        thread {
            try {
                Actualizar.bajar(app, v.app.enlace, v.app.paquete, sola, { p -> runOnUiThread { if (actual === v && bajando) { dicho[v.app.id] = "Bajando… $p %"; pintar() } } }) { id -> sesion = id }
                runOnUiThread { if (actual === v) { bajando = false; dicho[v.app.id] = "Instalando…"; pintar() } }
            } catch (e: Throwable) {
                Bitacora.anotar(app, "versiones: no se pudo bajar ${v.app.id} (${e.javaClass.simpleName})")
                runOnUiThread { if (actual === v) { actual = null; bajando = false; dicho[v.app.id] = "✖ No se pudo bajar. Probá otra vez."; if (!isDestroyed) seguir() } }
            }
        }
    }

    /** Lo que dijo Android de la que se está instalando. */
    private fun contesto(como: Int, detalle: String) {
        val v = actual ?: return
        bajando = false
        if (como == PackageInstaller.STATUS_PENDING_USER_ACTION) { dicho[v.app.id] = "Esperando que confirmes en la pantalla de Android."; pintar(); return }
        actual = null
        dicho[v.app.id] = when (como) {
            PackageInstaller.STATUS_SUCCESS -> { lista = lista.map { if (it.app.id == v.app.id) it.copy(instalada = Versiones.instalada(this, it.app.paquete) ?: it.instalada) else it }; "✔ Actualizada" }
            PackageInstaller.STATUS_FAILURE_ABORTED -> "Quedó sin actualizar: dijiste que no."
            PackageInstaller.STATUS_FAILURE_STORAGE -> "✖ No hay lugar en el teléfono."
            PackageInstaller.STATUS_FAILURE_CONFLICT -> "✖ Tiene otra firma: hay que desinstalarla e instalarla de nuevo."
            else -> "✖ Android no la dejó instalar${if (detalle.isEmpty()) "." else ": ${detalle.take(80)}"}"
        }
        seguir()
    }

    private fun pintar() {
        raiz.removeAllViews()
        raiz.addView(texto("Versiones", 24f, "#FFFFFF"))
        if (mirando) { raiz.addView(texto("Mirando si hay versiones nuevas…", 16f, "#C8CDD3")); return }
        raiz.addView(texto(resumenDeVersiones(lista), 16f, "#C8CDD3"))
        if (actual == null && lista.any { it.vieja }) {
            if (!puede()) {
                raiz.addView(texto("Para actualizar, Timón necesita tu permiso: activá «Instalar apps desconocidas» y volvé acá. Sigue solo.", 15f, "#FFD27A"))
                raiz.addView(boton("Dar el permiso") {
                    try { startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))) } catch (e: Throwable) { Bitacora.anotar(this, "versiones: sin pantalla de permiso") } })
            } else if (cola.isNotEmpty()) {   // lo único que la frena acá son los datos móviles
                val peso = if (cola.all { it.bytes > 0 }) enMegas(cola.sumOf { it.bytes }) else ""
                raiz.addView(texto("Estás con datos móviles.", 15f, "#FFD27A"))
                raiz.addView(boton("Actualizar con datos" + if (peso.isEmpty()) "" else " ($peso)") { conDatos = true; seguir() })
            }
        }
        for (v in lista.sortedByDescending { it.vieja || dicho.containsKey(it.app.id) }) {
            val d = dicho[v.app.id] ?: when { v.publicada == null -> "No se pudo mirar"; v.vieja -> "Hay una versión nueva"; else -> "Al día" }
            raiz.addView(texto("${v.app.emoji} ${v.app.nombre}", 17f, "#FFFFFF").apply { setPadding(0, dp(12), 0, 0) })
            raiz.addView(texto(d, 14f, if (v.vieja || d.startsWith("✖")) "#FFD27A" else "#9AA3AB").apply { setPadding(0, 0, 0, dp(4)) })
            if (actual != null || !v.vieja || !puede()) continue
            if (v.app.id in CON_SU_TOQUE) raiz.addView(texto("No va sola: si está grabando un viaje, lo corta.", 14f, "#C8CDD3"))
            if (v.app.id in CON_SU_TOQUE || dicho.containsKey(v.app.id))
                raiz.addView(boton("Actualizar ${v.app.nombre}" + enMegas(v.bytes).let { if (it.isEmpty()) "" else " ($it)" }) { if (actual == null) instalar(v, false) })
        }
        val a = actual
        if (a != null) {
            if (a.app.id == "timon") raiz.addView(texto("Timón se cierra al actualizarse: volvé a abrirlo.", 15f, "#FFD27A"))
            if (!bajando) raiz.addView(boton("Dejar esta y seguir") { actual = null; dicho[a.app.id] = "Quedó sin terminar."; seguir() })   // por si la pantalla de Android se cerró sin contestar
            return
        }
        raiz.addView(boton("🔄 Revisar otra vez") { if (!mirando && actual == null) revisar() }.apply { (layoutParams as? LinearLayout.LayoutParams)?.topMargin = dp(16) })
    }

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun texto(t: String, tam: Float, color: String) = TextView(this).apply { text = t; textSize = tam; setTextColor(Color.parseColor(color)); setPadding(0, dp(6), 0, dp(6)) }
    private fun boton(t: String, alTocar: () -> Unit) = Button(this).apply {
        text = t; isAllCaps = false; textSize = 16f; minHeight = dp(52); setOnClickListener { alTocar() }
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
    }
    private companion object { val FONDO_V = Color.parseColor("#14181C") }
}
