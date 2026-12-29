package com.maurogasta.pizarra

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService

// ─────────────────────────────────────────────────────────────────────────────
// AppsWidget.kt — «Mis apps»: todas las del ecosistema en un solo widget. Sello: pizarra-104
//
// Mauro, 23-dic-2026: «Quiero generar un widget que pueda unir todas las apps
// del ecosistema». Una grilla: el ícono abre la app; el numerito son los avisos
// de Claude sin leer de ese sitio. La que no está en este teléfono queda al
// final, apagada, y su toque ofrece instalarla ahí mismo (Bajar.kt, pizarra-93).
//
// No pide nada a la red: la lista está acá y los avisos son los que Timón ya
// trajo. Si una app cambia de paquete o entra una nueva, cambia acá, en
// `<queries>` del manifiesto y en `apps.html` de `datos` (AppsWidgetTest).
// ─────────────────────────────────────────────────────────────────────────────

const val URL_APPS = URL_PANEL + "apps.html"

/** `id`, `repo` y `apk` son los de apps.html; `sitio`, el de los avisos (vacío: no tiene). */
data class AppEco(val id: String, val nombre: String, val emoji: String, val paquete: String, val repo: String, val apk: String, val sitio: String = "") {
    /** El link de descarga: el mismo que da apps.html, siempre la última versión y sin cuenta. */
    val enlace get() = "$release/$apk"
    val release get() = "https://github.com/maurogasta-crypto/$repo/releases/download/ultimo"
}

val APPS_ECO = listOf(
    AppEco("timon", "Timón", "🧭", "com.maurogasta.pizarra", "pizarra", "Timon.apk", "tiempos"),
    AppEco("casaverde", "Casa Verde", "🏡", "com.maurogasta.casaverde", "casaverde-apk", "CasaVerde.apk", "casaverde"),
    AppEco("casayourte", "CasaYourte", "⛺", "com.maurogasta.casayourte", "casayourte-apk", "CasaYourte.apk", "casayourte"),
    AppEco("casapuntos", "Puntos", "⭐", "com.maurogasta.casapuntos", "casapuntos", "CasaDePuntos.apk", "casapuntos"),
    AppEco("remate", "remate", "🔨", "com.maurogasta.remate", "remate-apk", "RemateTaller.apk", "remate"),
    AppEco("panel", "El panel", "🗂", "com.maurogasta.panel", "panel-apk", "Panel.apk", "panel"),
    AppEco("hilux", "Hilux", "🚙", "uy.gasta.sitd_hilux", "sitd-hilux", "sitd-hilux.apk", "hilux"),
    AppEco("bandomaps-alumno", "BandoMaps", "🎹", "com.maurogasta.bandomaps.alumno", "bandomaps-alumno-apk", "BandoMaps.apk"),
    AppEco("bandomaps-docente", "Profesor", "🎼", "com.maurogasta.bandomaps.docente", "bandomaps-docente-apk", "BandoMapsProfesor.apk", "harmonia"),
    AppEco("camila", "Kamilly", "🖼️", "com.maurogasta.cami", "cami-apk", "Kamilly.apk"),
    AppEco("gestos", "Theremin", "👋", "com.maurogasta.gestos", "gestos", "gestos.apk"),
)

data class CeldaApp(val app: AppEco, val instalada: Boolean, val sinLeer: Int, /** pizarra-95: qué falta para entrar («»: nada o no se sabe). */ val estado: String = "")

/** Las instaladas primero, cada grupo en su orden de siempre: el dedo las encuentra en el mismo lugar. Un aviso de más de 7 días ya no cuenta. */
fun celdasDeApps(instaladas: Set<String>, avisos: List<Aviso>, ahora: Long): List<CeldaApp> {
    val porSitio = avisos.filter { a -> !a.leido && (instante(a.creado)?.let { ahora - it < 7 * 24 * 3600_000L } ?: false) }.groupingBy { it.sitio }.eachCount()
    return APPS_ECO.map { CeldaApp(it, it.paquete in instaladas, if (it.sitio.isEmpty()) 0 else porSitio[it.sitio] ?: 0) }.sortedBy { !it.instalada }
}

fun estadoDeApps(avisos: Int): String = when (avisos) { 0 -> ""; else -> "🔔 $avisos" }

fun textoVersiones(viejas: Int): String = "🔄 Versiones" + if (viejas > 0) " ($viejas)" else ""

/** Qué abre el toque: Timón adentro, la app si está, y si no la pantallita que la instala o da el link. */
fun intentDeAppEco(c: Context, id: String): Intent {
    val a = APPS_ECO.firstOrNull { it.id == id }
    val i = when {
        a == null -> null
        a.paquete == c.packageName -> Intent(c, TiemposActivity::class.java)
        else -> c.packageManager.getLaunchIntentForPackage(a.paquete) ?: Intent(c, BajarActivity::class.java).putExtra("app", a.id)
    } ?: Intent(Intent.ACTION_VIEW, Uri.parse(URL_APPS))
    return i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}

class AppsWidget : AppWidgetProvider() {
    override fun onUpdate(contexto: Context, manager: AppWidgetManager, ids: IntArray) = dibujar(contexto)

    companion object {
        fun celdas(c: Context): List<CeldaApp> = Cuentas.estados(c).let { est -> celdasDeApps(
            APPS_ECO.map { it.paquete }.filter { it == c.packageName || c.packageManager.getLaunchIntentForPackage(it) != null }.toSet(),
            with(Buzon) { c.avisosGuardados }, System.currentTimeMillis()).map { it.copy(estado = est[CUENTA_DE_APP[it.app.id]].orEmpty()) } }

        fun dibujar(contexto: Context) {
            val manager = AppWidgetManager.getInstance(contexto)
            val ids = manager.getAppWidgetIds(ComponentName(contexto, AppsWidget::class.java))
            if (ids.isEmpty()) return
            val sinLeer = celdas(contexto).sumOf { it.sinLeer }
            for (id in ids) {
                val v = RemoteViews(contexto.packageName, R.layout.widget_apps)
                val lista = Intent(contexto, AppsServicio::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                lista.data = Uri.parse(lista.toUri(Intent.URI_INTENT_SCHEME))
                v.setRemoteAdapter(R.id.grilla_apps, lista)
                v.setTextViewText(R.id.estado_apps, estadoDeApps(sinLeer))
                v.setContentDescription(R.id.estado_apps, if (sinLeer > 0) "$sinLeer avisos sin leer" else "Sin avisos nuevos")
                v.setOnClickPendingIntent(R.id.titulo_apps, PendingIntent.getActivity(contexto, 92,
                    Intent(contexto, MainActivity::class.java).putExtra("avisos", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
                // pizarra-95: la 🔑 registra una vez y entra en todas (CuentasActivity.kt).
                v.setTextViewText(R.id.entrar_apps, if (Cuentas.hayRegistro(contexto)) "🔑" else "🔑 Entrar")
                v.setOnClickPendingIntent(R.id.entrar_apps, PendingIntent.getActivity(contexto, 94,
                    Intent(contexto, CuentasActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
                // pizarra-104: mira las versiones de todas y actualiza las viejas (Versiones.kt). El número es el de la última vez que se miró.
                val viejas = Versiones.viejas(contexto)
                v.setTextViewText(R.id.versiones_apps, textoVersiones(viejas))
                v.setContentDescription(R.id.versiones_apps, "Revisar las versiones de las apps y actualizarlas")
                v.setOnClickPendingIntent(R.id.versiones_apps, PendingIntent.getActivity(contexto, 95,
                    Intent(contexto, VersionesActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
                // La plantilla de una grilla tiene que ser MUTABLE para que cada celda diga cuál es.
                v.setPendingIntentTemplate(R.id.grilla_apps, PendingIntent.getActivity(contexto, 93,
                    Intent(contexto, AbrirActivity::class.java).setAction("app"), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE))
                manager.updateAppWidget(id, v)
                manager.notifyAppWidgetViewDataChanged(id, R.id.grilla_apps)
            }
        }
    }
}

class AppsServicio : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory = CeldasApps(applicationContext)
}

class CeldasApps(private val contexto: Context) : RemoteViewsService.RemoteViewsFactory {
    private var celdas: List<CeldaApp> = emptyList()
    override fun onCreate() {}
    override fun onDataSetChanged() { celdas = try { AppsWidget.celdas(contexto) } catch (e: Throwable) { emptyList() } }
    override fun onDestroy() {}
    override fun getCount() = celdas.size
    override fun getLoadingView(): RemoteViews? = null
    override fun getViewTypeCount() = 1
    override fun getItemId(i: Int) = i.toLong()
    override fun hasStableIds() = false

    override fun getViewAt(i: Int): RemoteViews {
        val v = RemoteViews(contexto.packageName, R.layout.widget_app_celda)
        val c = celdas.getOrNull(i) ?: return v
        val icono = if (c.instalada) icono(c.app.paquete) else null
        v.setViewVisibility(R.id.app_icono, if (icono != null) View.VISIBLE else View.GONE)
        v.setViewVisibility(R.id.app_emoji, if (icono == null) View.VISIBLE else View.GONE)
        if (icono != null) v.setImageViewBitmap(R.id.app_icono, icono) else v.setTextViewText(R.id.app_emoji, c.app.emoji)
        v.setTextViewText(R.id.app_nombre, if (c.instalada) marcaDeEstado(c.estado) + c.app.nombre else "⬇ ${c.app.nombre}")
        v.setTextColor(R.id.app_nombre, if (c.instalada) 0xFFE8EAED.toInt() else 0xFF8A8F98.toInt())
        v.setViewVisibility(R.id.app_cuenta, if (c.sinLeer > 0) View.VISIBLE else View.GONE)
        v.setTextViewText(R.id.app_cuenta, if (c.sinLeer > 9) "9+" else "${c.sinLeer}")
        v.setContentDescription(R.id.app_celda, (if (c.instalada) "Abrir ${c.app.nombre}" else "Bajar ${c.app.nombre}") + if (c.sinLeer > 0) ", ${c.sinLeer} sin leer" else "")
        v.setOnClickFillInIntent(R.id.app_celda, Intent().putExtra("app", c.app.id))
        return v
    }

    private fun icono(paquete: String): Bitmap? = try {
        val lado = (44 * contexto.resources.displayMetrics.density).toInt().coerceIn(44, 160)
        val d = contexto.packageManager.getApplicationIcon(paquete)
        Bitmap.createBitmap(lado, lado, Bitmap.Config.ARGB_8888).also { d.setBounds(0, 0, lado, lado); d.draw(Canvas(it)) }
    } catch (e: Throwable) { null }
}
