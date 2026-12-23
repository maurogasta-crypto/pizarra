package com.maurogasta.pizarra

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Instant

// pizarra-94: los mensajes abiertos de verdad (Robolectric). Con CAPTURAS=<carpeta> además deja una imagen de cada pantalla.
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h780dp-xxhdpi")
class CharlaTest {
    private val c: Context get() = RuntimeEnvironment.getApplication()
    private fun hace(min: Long) = Instant.now().minusSeconds(min * 60).toString()

    @Before fun preparar() {
        Nube.sinRed = true
        c.getSharedPreferences("sesion", Context.MODE_PRIVATE).edit().putString("refresh", "x").putString("uid", "flor").putString("mail", "a@b.c").commit()
        ponerAlias(c, "A15")
        c.getSharedPreferences("charla", Context.MODE_PRIVATE).edit().putLong("vistoBase", System.currentTimeMillis() - 60 * 60_000L).putLong("completo", System.currentTimeMillis()).commit()
        with(Charla) {
            c.personas = mapOf("flor" to "Florencia", "mauro" to "Mauro")
            c.mensajesGuardados = listOf(
                Mensaje("9", "agente", "Claude", APARATO_CLAUDE, "Prueba para otro teléfono", hace(2), "mauro|15"),
                Mensaje("8", "mauro", "Mauro", "15", "¿Compraste pan? Si no, paso yo a la vuelta.", hace(4), "flor|*"),
                Mensaje("7", "mauro", "Mauro", "13C", "🎙 Mensaje de voz (0:07)", hace(9), "flor|A15", "a1", 7),
                Mensaje("6", "agente", "Claude", APARATO_CLAUDE, "Quedó cargada la visita a la escuela.", hace(300), "flor|*"),
                Mensaje("5", "flor", "Florencia", "A15", "Llego a las seis", hace(1500), "mauro|*"),
                Mensaje("4", "mauro", "Mauro", "15", "📷 Foto (210 KB)", hace(1510), "flor|*", archivo = "f", nombreArchivo = "a.jpg", partes = 1))
        }
        with(Buzon) { c.avisosGuardados = listOf(Aviso("a1", "casaverde", "llegada", "Mañana llega una familia a la cabaña del fondo.", hace(60), false),
            Aviso("a2", "tiempos", "novedades", "Uno viejo", "2026-11-23T10:00:00Z", false)) }
    }

    /** Los hilos de la pantalla («charla», «mandar») terminan antes del caso que sigue: no se cruzan con la app de otro. */
    @After fun esperarLosHilos() {
        Charla.alCambiar = null; Charla.enPantalla = ""
        Thread.getAllStackTraces().keys.filter { it.name == "charla" || it.name == "mandar" }.forEach { it.join(5_000) }
    }

    private fun textos(v: View): List<TextView> = when (v) {
        is ViewGroup -> (0 until v.childCount).flatMap { textos(v.getChildAt(it)) }
        is TextView -> listOf(v)
        else -> emptyList()
    }
    private fun todas(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { todas(v.getChildAt(it)) } else emptyList()
    private fun abrir(clave: String = "") = Robolectric.buildActivity(CharlaActivity::class.java, CharlaActivity.abrir(c, clave)).setup().also { quieto() }
    private fun quieto() = shadowOf(Looper.getMainLooper()).idle()
    private fun CharlaActivity.dice() = textos(window.decorView).filter { it.isShown }.map { it.text.toString() }
    private fun CharlaActivity.boton(que: String) = todas(window.decorView).first { it.contentDescription == que }
    private fun CharlaActivity.tocar(texto: String) { var v: View = textos(window.decorView).first { it.text.toString() == texto }
        while (!v.hasOnClickListeners()) v = v.parent as View
        v.performClick(); quieto() }

    private fun capturar(v: View, nombre: String) {
        val dir = System.getenv("CAPTURAS") ?: return
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(Canvas(b))
        File(dir, "$nombre.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    @Test fun laLista_diceConQuienHablo_yNadaDeOtros() {
        val a = abrir().get(); val t = a.dice()
        assertTrue(t.toString(), "Mauro" in t && "Claude" in t && "¿Compraste pan? Si no, paso yo a la vuelta." in t)
        assertTrue("dos sin leer de Mauro", "2" in t)
        assertFalse("lo de otro teléfono", t.any { it.contains("otro teléfono") || it.contains("Todos") || it.contains("📱") })
        assertTrue("Claude lee, a la vista", AVISO_CLAUDE_LEE in t)
        capturar(a.window.decorView, "lista")
        a.tocar("Mauro"); assertTrue("Llego a las seis" in a.dice())
    }

    @Test fun laCharla_seLee_seEscribe_yDejaDeEstarSinLeer() {
        val a = abrir("mauro|15").get(); val t = a.dice()    // una clave de antes, de un aparato, también sirve
        assertTrue(t.toString(), "Llego a las seis" in t && "▶  Mensaje de voz · 0:07" in t && "Foto · abrir" in t && "Hoy" in t)
        assertFalse(t.contains("Quedó cargada la visita a la escuela.")); assertTrue(AVISO_CLAUDE_LEE in t)
        assertFalse("con una persona no importa el teléfono", t.any { it.startsWith("Desde ") })
        assertEquals(0, Charla.charlas(c).first { it.clave == "mauro|*" }.sinLeer)
        // Las burbujas toman el ancho de lo que dicen: la primera captura salió con el texto cortado en tres letras.
        for (v in textos(a.window.decorView).filter { it.isShown && it.layout != null && it.text.isNotEmpty() })
            assertTrue("cortado: ${v.text}", v.layout.height <= v.height && (v.layout.lineCount <= 3))
        capturar(a.window.decorView, "charla")
        val campo = todas(a.window.decorView).filterIsInstance<EditText>().single()
        assertTrue(a.boton("Grabar un mensaje de voz").isShown)
        campo.setText("Sí, ya compré")
        a.boton("Mandar").performClick(); quieto()
        assertEquals("", campo.text.toString()); assertTrue("lo escrito aparece ya", "Sí, ya compré" in a.dice())
        // Sin red no sale: queda en la charla y se puede reintentar.
        for (k in 0 until 50) { Thread.sleep(40); quieto(); if (a.dice().any { it.startsWith("No salió") }) break }
        assertTrue(a.dice().toString(), a.dice().any { it.startsWith("No salió. Tocá") } && "Sí, ya compré" in a.dice())
        capturar(a.window.decorView, "charla-error")
    }

    @Test fun loQueQuedoEscrito_noSePierdeAlSalir() {
        val x = abrir("agente|Claude"); val campo = todas(x.get().window.decorView).filterIsInstance<EditText>().single()
        campo.setText("a medio escribir"); x.pause().stop().destroy()
        val y = abrir("agente|Claude").get()
        assertEquals("a medio escribir", todas(y.window.decorView).filterIsInstance<EditText>().single().text.toString())
        assertTrue(y.dice().any { it.contains("no al instante") })
        todas(y.window.decorView).filterIsInstance<EditText>().single().setText("")
        y.finish()
    }

    @Test fun losAjustes_tienenLoQueSeTocaUnaVez() {
        val a = abrir().get()
        a.boton("Ajustes de mensajes").performClick(); quieto()
        val t = a.dice()
        assertTrue(t.toString(), "A15" in t && "Llamadas" in t && "Que los audios suenen al llegar" in t && t.any { it.startsWith("Sin internet: ") })
        assertFalse("las llamadas vienen apagadas", Congelado.llamadas(c))
        capturar(a.window.decorView, "ajustes")
        a.boton("Volver").performClick(); quieto(); assertTrue("Mensajes" in a.dice())
    }

    @Test @Config(qualifiers = "w390dp-h780dp-night-xxhdpi") fun deNoche() {
        val a = abrir("mauro|*").get(); assertTrue(Tono.de(a.resources).noche); capturar(a.window.decorView, "charla-noche")
        a.boton("Volver").performClick(); quieto(); capturar(a.window.decorView, "lista-noche")
    }

    @Test fun sinSesion_llevaAEntrar() {
        c.getSharedPreferences("sesion", Context.MODE_PRIVATE).edit().clear().commit()
        assertTrue(Robolectric.buildActivity(CharlaActivity::class.java).setup().get().isFinishing)
    }

    @Test fun elHandy_seAbreConLaPersona_ySeCierraSinCaerse() {
        val x = Robolectric.buildActivity(RadioActivity::class.java, Intent().putExtra("clave", "mauro|*").putExtra("nombre", "Mauro")).setup()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(textos(x.get().window.decorView).map { it.text.toString() }.let { "Handy con Mauro" in it && "Va por internet" in it })
        x.pause().stop().destroy()
    }

    // El widget: las vistas que sale a mostrar, dibujadas como las dibuja el launcher.
    @Test fun elWidget_unRenglonPorPersona_yLosAvisosAparte() {
        val f = FilasMensajes(c); f.onDataSetChanged()
        val vistas = (0 until f.count).map { f.getViewAt(it) }
        val caja = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        vistas.forEach { caja.addView(it.apply(c, caja)) }
        val t = textos(caja).map { it.text.toString() }
        assertEquals(listOf("Mauro", "Claude"), t.filter { it == "Mauro" || it == "Claude" })
        assertTrue(t.toString(), "Un aviso sin leer" in t && t.any { it.startsWith("Mañana llega") })
        assertFalse("ni viejo ni de otro", t.any { it.contains("Uno viejo") || it.contains("otro teléfono") })
        val todo = android.widget.RemoteViews(c.packageName, R.layout.widget_mensajes).apply(c, LinearLayout(c)) as ViewGroup
        val marco = todo.getChildAt(1) as ViewGroup; marco.removeAllViews(); marco.addView(caja)
        val fondo = LinearLayout(c).apply { setBackgroundColor(Color.parseColor("#7A8C93")); setPadding(30, 30, 30, 30); addView(todo, LinearLayout.LayoutParams(-1, -1)) }
        fondo.measure(View.MeasureSpec.makeMeasureSpec(1100, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1100, View.MeasureSpec.EXACTLY)); fondo.layout(0, 0, 1100, 1100)
        capturar(fondo, "widget")
    }
}
