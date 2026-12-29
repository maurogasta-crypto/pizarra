package com.maurogasta.pizarra

import android.Manifest
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/** pizarra-104: «🔄 Versiones» mira todas las apps nuestras de este teléfono y actualiza las viejas. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VersionesTest {
    @get:org.junit.Rule val sinRed = SinRed()
    private val c: Context get() = RuntimeEnvironment.getApplication()
    private fun eco(id: String) = APPS_ECO.first { it.id == id }
    private fun v(id: String, tiene: Long, hay: Long?) = VersionApp(eco(id), tiene, hay)
    private fun tiene(id: String, codigo: Long) = shadowOf(c.packageManager).installPackage(PackageInfo().apply { packageName = eco(id).paquete; longVersionCode = codigo })

    @Before fun antes() { shadowOf(c.packageManager).setCanRequestPackageInstalls(true) }
    @After fun despues() { Versiones.mirar = Versiones::publicada; Actualizar.alContestar = null }

    private fun ver(x: View): List<View> = listOf(x) + if (x is ViewGroup) (0 until x.childCount).flatMap { ver(x.getChildAt(it)) } else emptyList()
    private fun textos(a: VersionesActivity) = ver(a.window.decorView).filterIsInstance<TextView>().map { it.text.toString() }
    private fun boton(a: VersionesActivity, t: String) = ver(a.window.decorView).filterIsInstance<Button>().firstOrNull { it.text.toString().startsWith(t) }
    private fun esperar(a: VersionesActivity, que: (List<String>) -> Boolean): List<String> {
        val hasta = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < hasta) { shadowOf(Looper.getMainLooper()).idle(); if (que(textos(a))) return textos(a); Thread.sleep(10) }
        throw AssertionError("no llegó: ${textos(a)}")
    }
    private fun abrir() = Robolectric.buildActivity(VersionesActivity::class.java).setup().get()

    @Test fun seLeeLoPublicado() {
        assertEquals(29973473L, versionDeJson("{\"versionCode\":29973473}\n"))
        assertEquals("Casa de Puntos: manda la parte de Android", 5L, versionDeJson("{\"versionCode\":9,\"nativa\":5}"))
        for (t in listOf(null, "", "Not Found", "{}", "{\"versionCode\":0}")) assertNull(t, versionDeJson(t))
    }

    @Test fun soloLasViejasYTimonAlFinal() {
        val l = listOf(v("timon", 1, 2), v("casaverde", 1, 1), v("hilux", 1, 9), v("panel", 5, 4), v("remate", 1, null), v("camila", 1, 3))
        assertEquals("la Hilux no va sola: puede estar grabando un viaje", listOf("camila", "timon"), colaDeVersiones(l).map { it.app.id })
        assertEquals("Hay 3 apps para actualizar. Una no se pudo mirar.", resumenDeVersiones(l))
        assertEquals("Todas están al día.", resumenDeVersiones(listOf(v("panel", 5, 4))))
    }

    @Test fun loQueNoSePudoMirarNuncaDiceAlDia() {
        for (l in listOf(emptyList(), listOf(v("panel", 5, null)), listOf(v("panel", 5, 5), v("timon", 1, null))))
            assertFalse(resumenDeVersiones(l), resumenDeVersiones(l).contains("al día"))
    }

    @Test fun elPeso() { assertEquals("", enMegas(0)); assertEquals("1 MB", enMegas(10)); assertEquals("12 MB", enMegas(12_400_000)) }

    @Test fun elWidgetTraeElBotonYCuentaLasViejas() {
        tiene("panel", 5); tiene("casaverde", 5)
        val id = shadowOf(AppWidgetManager.getInstance(c)).createWidget(AppsWidget::class.java, R.layout.widget_apps)
        fun dice(): String { AppsWidget.dibujar(c); return shadowOf(AppWidgetManager.getInstance(c)).getViewFor(id).findViewById<TextView>(R.id.versiones_apps).text.toString() }
        assertEquals("🔄 Versiones", dice())
        Versiones.guardar(c, listOf(v("panel", 5, 8), v("casaverde", 5, null)))
        assertEquals("🔄 Versiones (1)", dice())
        tiene("panel", 8)
        assertEquals("ya se actualizó por otro lado", "🔄 Versiones", dice())
        shadowOf(AppWidgetManager.getInstance(c)).getViewFor(id).findViewById<View>(R.id.versiones_apps).performClick()
        assertEquals(VersionesActivity::class.java.name, shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity.component?.className)
    }

    @Test fun todasAlDia() {
        tiene("panel", 5); Versiones.mirar = { a -> if (a.id == "panel") 5L else 1L }
        val t = esperar(abrir()) { x -> x.any { it == "Al día" } }
        assertTrue(t.toString(), t.contains("Todas están al día.") && t.contains("🗂 El panel") && t.none { it.contains("Casa Verde") })
    }

    @Test fun laViejaSeBajaSolaYSiFallaLoDiceYOfreceDeNuevo() {
        tiene("panel", 5); tiene("hilux", 5); Versiones.mirar = { a -> if (a.id == "timon") 0L else 8L }
        shadowOf(c.getSystemService(android.net.ConnectivityManager::class.java)).setActiveNetworkInfo(null)
        val a = abrir()
        esperar(a) { x -> x.any { it.contains("Estás con datos") || it.startsWith("✖ No se pudo bajar") } }
        boton(a, "Actualizar con datos")?.performClick()
        val t = esperar(a) { x -> x.any { it.startsWith("✖ No se pudo bajar") } }   // en el banco no hay red
        assertNotNull(t.toString(), boton(a, "Actualizar El panel"))
        assertNotNull("la Hilux, con su propio toque", boton(a, "Actualizar Hilux"))
        assertTrue(t.toString(), t.any { it.contains("grabando un viaje") } && t.contains("Hay una versión nueva"))
    }

    @Test fun sinPermisoLoPideYNoBajaNada() {
        shadowOf(c.packageManager).setCanRequestPackageInstalls(false)
        tiene("panel", 5); Versiones.mirar = { a -> if (a.id == "panel") 8L else 0L }
        val a = abrir()
        val t = esperar(a) { x -> x.contains("Dar el permiso") }
        assertTrue(t.toString(), t.none { it.startsWith("Bajando") || it.startsWith("✖") })
    }

    /** Lo que contesta Android llega a quien está esperando, y sólo lo de SU sesión. */
    @Test fun laRespuestaDeAndroidLlega() {
        val oidas = ArrayList<Triple<Int, Int, String>>()
        Actualizar.alContestar = { a, b, d -> oidas.add(Triple(a, b, d)) }
        InstalarReceiver().onReceive(c, Intent().putExtra(PackageInstaller.EXTRA_SESSION_ID, 7).putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE_ABORTED))
        assertEquals(listOf(Triple(7, PackageInstaller.STATUS_FAILURE_ABORTED, "")), oidas)
    }

    @Test fun elManifiestoPideLoJusto() {
        val m = File("src/main/AndroidManifest.xml").readText()
        assertTrue(m.contains(Manifest.permission.UPDATE_PACKAGES_WITHOUT_USER_ACTION) && m.contains(".VersionesActivity"))
        for (id in CON_SU_TOQUE) assertTrue(id, APPS_ECO.any { it.id == id })
    }
}
