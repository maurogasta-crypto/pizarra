package com.maurogasta.pizarra

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup
import android.content.pm.PackageManager
import android.webkit.GeolocationPermissions
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout

// ─────────────────────────────────────────────────────────────────────────────
// TiemposActivity.kt — Tiempos ADENTRO de la app. Sello: pizarra-102
//
// pizarra-14 (tiempos:V10): la Pizarra es de todo el equipo. Sin cuenta, o con
// una de otro sitio, el ícono abre la pantalla de la app (entrar y los avisos):
// Tiempos es de Mauro y Florencia.
//
// 7-oct-2026, tiempos:V7 (Mauro): «no es práctico dos aplicaciones para hacer
// lo mismo». La app muestra el sitio de Tiempos en su propia pantalla (sin
// navegador) y conserva lo que sólo puede hacer una app: el widget, las
// alarmas, la lectura de Airbnb y Compartir. La lógica sigue siendo UNA, la del
// sitio: nada de Tiempos se copia acá.
//
// Lo que se abre adentro es SÓLO el sitio de Tiempos; cualquier otro enlace
// (Instagram, Casa Verde) va al navegador. Desde pizarra-85 los ajustes se piden desde «Más» → «Ajustes de la app» (el sitio la muestra sólo si el user agent trae PizarraApp/, y pide ?app=ajustes, que acá se atrapa). Antes era un ⚙ flotante abajo a la izquierda, que lleva
// a los ajustes de la app (MainActivity): la cuenta del widget, la bodega, el
// diagnóstico.
// ─────────────────────────────────────────────────────────────────────────────

const val EXTRA_URL = "url"

/** Lo que se queda adentro: el sitio de Tiempos y nada más. */
fun esDeTiempos(url: String?): Boolean = url != null && url.startsWith(TIEMPOS_URL)

class TiemposActivity : Activity() {
    private lateinit var web: WebView
    private var archivos: ValueCallback<Array<Uri>>? = null
    // pizarra-13: la ubicación APROXIMADA, sólo para el sitio de Tiempos (de
    // qué país sale la alarma de salir: lugares.js). Se pide al usarla.
    private var ubicacion: Pair<String, GeolocationPermissions.Callback>? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(estado: Bundle?) {
        super.onCreate(estado)
        val nube = Nube(this)
        if (!nube.conSesion || !nube.esTiempos) {
            startActivity(Intent(this, MainActivity::class.java))
            finish()
            return
        }
        Bitacora.anotar(this, "tiempos: abre adentro")
        Actualizar.revisar(this)   // pizarra-90: el ícono abre ESTA pantalla; hasta la 89 sólo miraban los ajustes
        web = WebView(this).apply {
            setBackgroundColor(Color.parseColor("#14161a"))
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true          // la sesión de Firebase vive en IndexedDB
            settings.databaseEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.userAgentString = settings.userAgentString + " PizarraApp/$SELLO"
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean = desviar(r.url.toString())
            }
            settings.setGeolocationEnabled(true)
            webChromeClient = object : WebChromeClient() {
                override fun onGeolocationPermissionsShowPrompt(origen: String, cb: GeolocationPermissions.Callback) {
                    if (Nube(this@TiemposActivity).enSuCasa || !esDeTiempos(origen) && !TIEMPOS_URL.startsWith(origen)) { cb.invoke(origen, false, false); return }
                    if (Build.VERSION.SDK_INT < 23 || checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                        cb.invoke(origen, true, false); return
                    }
                    ubicacion = origen to cb
                    requestPermissions(arrayOf(android.Manifest.permission.ACCESS_COARSE_LOCATION), PEDIDO_UBICACION)
                }
                // <input type="file">: el flyer, la boleta, la captura.
                override fun onShowFileChooser(v: WebView, cb: ValueCallback<Array<Uri>>, p: FileChooserParams): Boolean {
                    archivos?.onReceiveValue(null)
                    archivos = cb
                    return try { startActivityForResult(p.createIntent(), PEDIDO_ARCHIVO); true }
                    catch (e: ActivityNotFoundException) { archivos = null; false }
                }
            }
        }
        val marco = FrameLayout(this)
        marco.addView(web, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        // Desde Android 15 la app se dibuja debajo de las barras: el sitio no
        // tiene que quedar abajo de la hora ni de los botones del sistema.
        if (Build.VERSION.SDK_INT >= 30) marco.setOnApplyWindowInsetsListener { v, ins ->
            val m = ins.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.ime())
            v.setPadding(m.left, m.top, m.right, m.bottom)
            ins
        }
        setContentView(marco)
        if (estado != null) web.restoreState(estado)
        if (web.url == null && !ponerCuentas(urlPedida(intent))) web.loadUrl(urlPedida(intent))
        // pizarra-102: antes esto sólo lo hacía la pantalla de ajustes, y quien entra por el ícono puede no abrirla nunca.
        Buzon.crearCanales(this)
        Alarmas.asegurarTrabajo(this)
        if (estado == null) prepararTelefono()
    }

    /** La primera vez: que las notificaciones suenen y, a quien tiene su propia casa, el widget «Hoy» en la pantalla de inicio. Una vez cada cosa; los dos
     *  carteles son los de Android y se puede decir que no. Ningún permiso especial. */
    private fun prepararTelefono() {
        val p = getSharedPreferences("primera_vez", MODE_PRIVATE)
        if (Build.VERSION.SDK_INT >= 33 && !p.getBoolean("avisos", false) && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            p.edit().putBoolean("avisos", true).apply()
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), PEDIDO_AVISOS)
        } else ofrecerWidget()
    }
    private fun ofrecerWidget() {
        val p = getSharedPreferences("primera_vez", MODE_PRIVATE)
        if (p.getBoolean("widget", false)) return
        kotlin.concurrent.thread {
            val suya = try { Nube(this).averiguarCasa() } catch (e: Throwable) { false }
            if (suya) runOnUiThread {
                val m = getSystemService(android.appwidget.AppWidgetManager::class.java)
                if (isFinishing || m == null) return@runOnUiThread
                p.edit().putBoolean("widget", true).apply()
                val cual = android.content.ComponentName(this, HoyWidget::class.java)
                if (m.isRequestPinAppWidgetSupported && m.getAppWidgetIds(cual).isEmpty()) m.requestPinAppWidget(cual, null, null)
            }
        }
    }

    /** pizarra-95: lo que se registró en «Entrar en todas» también vale adentro de Timón (y para Casa Verde, la escuela y Puntos). Una vez cada sesión. */
    private fun ponerCuentas(destino: String): Boolean {
        val p = getSharedPreferences("cuentas_web", MODE_PRIVATE)
        val (sesiones, cuando) = Cuentas.paraLaPagina(this, DESTINOS_TIMON, p.getLong("usada", 0L))
        if (sesiones.length() == 0) return false
        p.edit().putLong("usada", cuando).apply()
        web.loadDataWithBaseURL(TIEMPOS_URL + "entrada-timon", paginaDeEntrada(sesiones, destino), "text/html", "utf-8", null)
        return true
    }

    override fun onResume() {
        super.onResume()
        if (::web.isInitialized && web.url != null) ponerCuentas(web.url?.takeIf { esDeTiempos(it) } ?: TIEMPOS_URL)
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        setIntent(i)
        if (::web.isInitialized) i.getStringExtra(EXTRA_URL)?.let { if (esDeTiempos(it)) web.loadUrl(it) }
    }

    private fun urlPedida(i: Intent?): String = i?.getStringExtra(EXTRA_URL)?.takeIf { esDeTiempos(it) } ?: TIEMPOS_URL

    /** true = lo manejo yo (afuera); false = se carga adentro. */
    private fun desviar(url: String): Boolean {
        // pizarra-85: «Más» → «Ajustes de la app» pide ?app=ajustes: se abre MainActivity y no se carga nada.
        if (esDeTiempos(url) && url.contains("?app=ajustes")) { startActivity(Intent(this, MainActivity::class.java)); return true }
        // pizarra-94: «Mensajes» de Timón abre la charla de verdad (voz, fotos, avisos que se van), no una copia.
        if (esDeTiempos(url) && url.contains("?app=mensajes")) { startActivity(CharlaActivity.abrir(this, "")); return true }
        // pizarra-95: Más → Conexiones ofrece entrar en todas las apps de una vez.
        if (esDeTiempos(url) && url.contains("?app=cuentas")) { startActivity(Intent(this, CuentasActivity::class.java)); return true }
        if (esDeTiempos(url)) return false
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (e: Exception) { }
        return true
    }

    @Deprecated("Activity sin AndroidX")
    override fun onActivityResult(pedido: Int, resultado: Int, datos: Intent?) {
        super.onActivityResult(pedido, resultado, datos)
        if (pedido != PEDIDO_ARCHIVO) return
        archivos?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(resultado, datos))
        archivos = null
    }

    override fun onRequestPermissionsResult(pedido: Int, permisos: Array<out String>, resultados: IntArray) {
        super.onRequestPermissionsResult(pedido, permisos, resultados)
        if (pedido == PEDIDO_AVISOS) return ofrecerWidget()
        if (pedido != PEDIDO_UBICACION) return
        val (origen, cb) = ubicacion ?: return
        ubicacion = null
        val si = resultados.firstOrNull() == PackageManager.PERMISSION_GRANTED
        Bitacora.anotar(this, "tiempos: ubicación aproximada " + if (si) "permitida" else "negada")
        cb.invoke(origen, si, false)
    }

    @Deprecated("Activity sin AndroidX")
    override fun onBackPressed() {
        if (web.canGoBack()) web.goBack() else @Suppress("DEPRECATION") super.onBackPressed()
    }

    // pizarra-20: al salir de Tiempos, los dos widgets se ponen al día, así lo
    // que se movió en la agenda o se tachó se ve en la pantalla de inicio.
    override fun onPause() {
        super.onPause()
        // pizarra-106: por acá las dos comparten las tareas (antes se bajaban dos veces en cada salida).
        Despertar.partes(this, setOf("tareas", "agenda", "hoy"))   // pizarra-84: lo que se tocó en Timón, ya en el widget «Hoy»
        AppsWidget.dibujar(this)
    }

    override fun onSaveInstanceState(s: Bundle) { super.onSaveInstanceState(s); if (::web.isInitialized) web.saveState(s) }

    companion object { private const val PEDIDO_ARCHIVO = 41; private const val PEDIDO_UBICACION = 42; private const val PEDIDO_AVISOS = 43 }
}
