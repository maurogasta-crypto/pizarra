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
    }

    @Test fun elToqueAbreLaAppYSiNoEstaLaPaginaParaBajarla() {
        assertEquals(TiemposActivity::class.java.name, intentDeAppEco(c, "timon").component?.className)
        assertEquals(URL_APPS, intentDeAppEco(c, "casaverde").dataString)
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
