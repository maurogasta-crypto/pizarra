package com.maurogasta.pizarra

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.widget.FrameLayout
import android.widget.TextView
import android.view.View
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/** pizarra-92: «Mis apps», un widget con todas las apps del ecosistema. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AppsWidgetTest {
    @get:org.junit.Rule val sinRed = SinRed()
    private val ahora = instante("2026-12-23T12:00:00Z")!!
    private fun aviso(id: String, sitio: String, leido: Boolean = false, creado: String = "2026-12-23T11:00:00Z") = Aviso(id, sitio, "novedades", "x", creado, leido)
    private val c: Context get() = RuntimeEnvironment.getApplication()
    private fun instalar(paquete: String) {
        val cn = ComponentName(paquete, "$paquete.MainActivity")
        shadowOf(c.packageManager).addActivityIfNotPresent(cn)
        shadowOf(c.packageManager).addIntentFilterForActivity(cn, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) })
    }

    @Test fun lasInstaladasPrimeroYLosAvisosDeCadaUna() {
        val l = celdasDeApps(setOf("com.maurogasta.pizarra", "com.maurogasta.panel"),
            listOf(aviso("1", "panel"), aviso("2", "panel"), aviso("3", "panel", leido = true), aviso("4", "casaverde"), aviso("5", "tiempos", creado = "2026-12-01T11:00:00Z")), ahora)
        assertEquals(APPS_ECO.size, l.size)
        assertEquals(listOf("timon", "panel", "casaverde"), l.take(3).map { it.app.id })
        assertEquals("el aviso viejo no cuenta", listOf(0, 2, 1), l.take(3).map { it.sinLeer })
        assertEquals("🔔 1 sin leer", estadoDeApps(1))
    }

    @Test fun lasQueNoTienenAvisosNoSumanLosDeNadie() =
        assertTrue(celdasDeApps(emptySet(), listOf(aviso("1", "")), ahora).all { it.sinLeer == 0 })

    @Test fun lasAppsSonLasDeLaPaginaYElTelefonoLasPuedeVer() {
        val m = File("src/main/AndroidManifest.xml").readText().substringAfter("<queries>").substringBefore("</queries>")
        for (a in APPS_ECO.drop(1)) assertTrue(a.paquete, m.contains("\"${a.paquete}\""))
        for (p in APPS_PROPIAS.keys) assertTrue(p, APPS_ECO.any { it.paquete == p })
        for (a in APPS_ECO) if (a.sitio.isNotEmpty()) assertTrue(a.sitio, SITIOS.any { it.id == a.sitio })
        val pagina = File("../../datos-taller/apps.html")   // en GitHub no está al lado: se compara acá
        if (pagina.exists()) assertEquals(Regex("\\{ id: '([^']+)'").findAll(pagina.readText()).map { it.groupValues[1] }.toSet(), APPS_ECO.map { it.id }.toSet())
        // El link de cada una es el de la página: si uno cambia, cambia el otro.
        if (pagina.exists()) for (a in APPS_ECO)
            assertTrue(a.id, pagina.readText().lines().any { it.contains("id: '${a.id}'") && it.contains("repo: 'maurogasta-crypto/${a.repo}'") && it.contains("apk: '${a.apk}'") })
        assertEquals("Timón se baja del mismo lugar que se actualiza", APK_ULTIMA, APPS_ECO.first().enlace)
    }

    private fun textos(v: View): List<String> = when (v) {
        is android.view.ViewGroup -> (0 until v.childCount).flatMap { textos(v.getChildAt(it)) }
        is TextView -> listOf(v.text.toString())
        else -> emptyList()
    }

    @Test fun laQueFaltaMuestraSuLinkYLasOtras() {
        instalar("com.maurogasta.panel")
        val a = org.robolectric.Robolectric.buildActivity(BajarActivity::class.java, Intent().putExtra("app", "casaverde")).setup().get()
        val t = textos(a.window.decorView)
        assertTrue(t.toString(), t.contains("🏡 Instalar Casa Verde") && t.contains("Instalar") && t.contains("Compartir el link"))
        assertTrue(t.contains("https://github.com/maurogasta-crypto/casaverde-apk/releases/download/ultimo/CasaVerde.apk"))
        assertTrue("ofrece las otras", t.contains("🔨 remate"))
        assertFalse("la instalada y Timón no", t.any { it.contains("El panel") || it.contains("Timón") })
    }

    @Test fun conTodasInstaladasLoDice() {
        for (a in APPS_ECO.drop(1)) instalar(a.paquete)
        val a = org.robolectric.Robolectric.buildActivity(BajarActivity::class.java).setup().get()
        assertTrue(textos(a.window.decorView).contains("Ya tenés todas"))
    }

    @Test fun elAvanceDeLaBajada() {
        assertEquals(50, porciento(5, 10)); assertEquals(0, porciento(5, -1)); assertEquals(100, porciento(11, 10))
    }

    @Test fun elToqueAbreLaAppYSiNoEstaLaOfreceParaInstalar() {
        assertEquals(TiemposActivity::class.java.name, intentDeAppEco(c, "timon").component?.className)
        assertEquals(BajarActivity::class.java.name, intentDeAppEco(c, "casaverde").component?.className)
        assertEquals("casaverde", intentDeAppEco(c, "casaverde").getStringExtra("app"))
        instalar("com.maurogasta.casaverde")
        assertEquals("com.maurogasta.casaverde", intentDeAppEco(c, "casaverde").component?.packageName)
        assertEquals("una que no existe no rompe", URL_APPS, intentDeAppEco(c, "../x").dataString)
    }

    @Test fun elWidgetSePoneYCadaCeldaSeDibuja() {
        instalar("com.maurogasta.panel")
        with(Buzon) { c.avisosGuardados = listOf(Aviso("1", "panel", "novedades", "x", java.time.Instant.now().toString(), false)) }
        val id = shadowOf(AppWidgetManager.getInstance(c)).createWidget(AppsWidget::class.java, R.layout.widget_apps)
        AppsWidget.dibujar(c)
        val v = shadowOf(AppWidgetManager.getInstance(c)).getViewFor(id)
        assertEquals("🔔 1 sin leer", v.findViewById<TextView>(R.id.estado_apps).text.toString())
        val f = CeldasApps(c).apply { onDataSetChanged() }
        assertEquals(APPS_ECO.size, f.count)
        val panel = f.getViewAt(1).apply(c, FrameLayout(c))
        assertEquals("El panel", panel.findViewById<TextView>(R.id.app_nombre).text.toString())
        assertEquals("1", panel.findViewById<TextView>(R.id.app_cuenta).text.toString())
        // En el banco no hay ícono de verdad: queda el dibujo, nunca un hueco.
        assertEquals("🗂", panel.findViewById<TextView>(R.id.app_emoji).text.toString())
        assertEquals(View.VISIBLE, panel.findViewById<View>(R.id.app_emoji).visibility)
        val falta = f.getViewAt(2).apply(c, FrameLayout(c))
        assertEquals("⬇ Casa Verde", falta.findViewById<TextView>(R.id.app_nombre).text.toString())
        assertEquals(View.GONE, falta.findViewById<View>(R.id.app_cuenta).visibility)
    }
}
