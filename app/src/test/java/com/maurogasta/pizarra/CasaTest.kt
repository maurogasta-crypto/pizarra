package com.maurogasta.pizarra

import android.appwidget.AppWidgetManager
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

// pizarra-101: la casa aparte de quien no es de la familia. Lo que cuida: que NINGÚN pedido suyo toque lo de la familia, ni al revés.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CasaTest {
    @get:org.junit.Rule val sinRed = SinRed()
    private val base = FS + BASE_DOCS

    @Test fun losNombresVanASuCasa() {
        assertEquals("$BASE_DOCS/casas/e/tareas/t1", nombreEnCasa("$BASE_DOCS/tareas/t1", "e"))
        assertEquals("$BASE_DOCS/casas/e/hoy/e", nombreEnCasa("$BASE_DOCS/hoy/e", "e"))
        for (c in COL_DE_TODOS) assertEquals("$BASE_DOCS/$c/x", nombreEnCasa("$BASE_DOCS/$c/x", "e"))
        for (c in listOf("archivos", "audios", "salud", "enlace", "enlace_llave", "miembros")) assertNull(c, nombreEnCasa("$BASE_DOCS/$c/x", "e"))
    }

    @Test fun lasConsultasVanASuCasa_yLoDeLaFamiliaNoSePide() {
        assertEquals("$base/casas/e:runQuery", pedidoDeCasa("$base:runQuery", consultaMias("e").toString(), "e").url)
        assertEquals("$base/casas/e:runQuery", pedidoDeCasa("$base:runQuery", consultaEventos().toString(), "e").url)
        assertEquals("los avisos son de todos", "$base:runQuery", pedidoDeCasa("$base:runQuery", consultaAvisos("e").toString(), "e").url)
        assertEquals("[]", pedidoDeCasa("$base:runQuery", consultaPersonas().toString(), "e").respuesta)
        assertEquals("[]", pedidoDeCasa("$base/enlace/x:runQuery", "{}", "e").respuesta)
        val a = pedidoDeCasa("$base:batchGet", pedidoAgenda("e").toString(), "e")
        assertNull(a.respuesta); assertEquals("$BASE_DOCS/casas/e/agendas/e", JSONObject(a.cuerpo).getJSONArray("documents").getString(0))
        assertEquals("[]", pedidoDeCasa("$base:batchGet", JSONObject().put("documents", JSONArray().put("$BASE_DOCS/enlace_llave/familia")).toString(), "e").respuesta)
    }

    @Test fun loQueSeEscribeVaASuCasa_yUnMensajeNoSale() {
        val w = JSONObject(pedidoDeCasa("$base:commit", cuerpoNuevaTarea("t", "Pagar", "e").toString(), "e").cuerpo).getJSONArray("writes").getJSONObject(0)
        assertEquals("$BASE_DOCS/casas/e/tareas/t", w.getJSONObject("update").getString("name")); assertFalse(w.getJSONObject("currentDocument").getBoolean("exists"))
        val r = renglonDeValor(renglonDeTareaNueva("t", " Pagar  la luz ", "e", "2026-12-26"))!!
        val dos = JSONObject(pedidoDeCasa("$base:commit", cuerpoTildar(r, true, "e").toString(), "e").cuerpo).getJSONArray("writes")
        assertEquals("$BASE_DOCS/casas/e/tareas/t", dos.getJSONObject(0).getJSONObject("update").getString("name"))
        assertEquals("$BASE_DOCS/casas/e/hoy/e", dos.getJSONObject(1).getJSONObject("transform").getString("document"))
        val m = JSONObject(pedidoDeCasa("$base:commit", cuerpoMensaje(BASE_DOCS, "m", "e", "E", "tel", "hola", "f|*").toString(), "e").cuerpo).getJSONArray("writes").getJSONObject(0).getJSONObject("update")
        assertEquals("$BASE_DOCS/casas/e/mensajes/m", m.getString("name"))
        assertEquals("la forma exacta que deja la regla", setOf("de", "nombre", "dispositivo", "texto", "para"), m.getJSONObject("fields").keys().asSequence().toSet())
        try { pedidoDeCasa("$base:commit", cuerpoAudio(BASE_DOCS, "a", "e", byteArrayOf(1), 1, "audio/mp4").toString(), "e"); fail("un audio no va") }
        catch (e: ErrorNube) { assertEquals(SOLO_TEXTO, e.message) }
        assertEquals("la salud del teléfono es de la familia: no se sube, y no molesta", "{}",
            pedidoDeCasa("$base:commit", """{"writes":[{"update":{"name":"$BASE_DOCS/salud/e","fields":{}}}]}""", "e").respuesta)
        assertTrue("la falla se reporta donde la lee Claude", pedidoDeCasa("$base:commit", cuerpoFalla("f", "e", "", "no anda", "molesta").toString(), "e").cuerpo.replace("\\/", "/").contains("documents/reportes/"))
    }

    @Test fun lasListasSonLasDeTimon() {
        val t = File("../../tiempos"); if (!File(t, "firestore.rules").exists()) return
        val reglas = File(t, "firestore.rules").readText().substringAfter("match /casas/{uid}").substringAfter("col in [").substringBefore("]")
        assertEquals(Regex("'(\\w+)'").findAll(reglas).map { it.groupValues[1] }.toSet() + "mensajes", COL_DE_LA_CASA)
        val fuera = File(t, "firebase-init.js").readText().substringAfter("FUERA_DE_CASA = [").substringBefore("]")
        assertEquals(Regex("\"(\\w+)\"").findAll(fuera).map { it.groupValues[1] }.toSet(), COL_DE_TODOS)
    }

    private fun entro(vararg extra: Pair<String, String>) = RuntimeEnvironment.getApplication().also { app ->
        app.getSharedPreferences("sesion", android.content.Context.MODE_PRIVATE).edit().clear().putString("refresh", "r").putString("uid", "e").putString("sitio", "tiempos")
            .apply { extra.forEach { putString(it.first, it.second) } }.commit() }
    private fun textos(v: android.view.View): String = when (v) { is android.widget.TextView -> v.text.toString() + "\n"
        is android.view.ViewGroup -> (0 until v.childCount).joinToString("") { textos(v.getChildAt(it)) }; else -> "" }

    @Test fun enSuTelefonoNoSeOfreceNadaQuePidaUnPermisoEspecial() {
        entro("casa" to "e")
        val suyo = textos(org.robolectric.Robolectric.buildActivity(MainActivity::class.java).setup().get().window.decorView)
        entro("casa" to "")
        val nuestro = textos(org.robolectric.Robolectric.buildActivity(MainActivity::class.java).setup().get().window.decorView)
        for (t in listOf("Avisos de la camioneta", "Luces de remate")) { assertTrue(t, nuestro.contains(t)); assertFalse(t, suyo.contains(t)) }
        assertFalse("ni el lector de notificaciones", suyo.contains("bodega", ignoreCase = true) || suyo.contains("Facebook"))
        assertFalse("sin lo que no usa", suyo.contains("Entrar en todas") || suyo.contains("Instalar otra app")); assertTrue(suyo.contains("Widget «Hoy»"))
        assertTrue("sí sus alarmas", suyo.contains("Alarmas y recordatorios"))
    }

    @Test fun laCharlaConEsaPersonaEsSoloTexto_yDiceQueClaudeNoLaLee() {
        val app = entro("casa" to "e")
        with(Charla) { app.personas = mapOf("m" to "Eme")
            app.mensajesGuardados = listOf(Mensaje(id = "1", de = "e", nombre = "E", dispositivo = "otro", texto = "yo", creado = "2026-12-26T10:00:00Z", para = "m|*")) }
        assertEquals("ni «Mis otros teléfonos» ni Claude", listOf("m|*"), Charla.charlas(app).map { it.clave })
        val a = org.robolectric.Robolectric.buildActivity(CharlaActivity::class.java, CharlaActivity.abrir(app, "m|*")).setup().get()
        val t = textos(a.window.decorView)
        assertTrue(t, t.contains(AVISO_CHARLA_DE_CASA)); assertFalse(t.contains(AVISO_CLAUDE_LEE))
        val dice = mutableListOf<String>(); fun mira(v: android.view.View) { v.contentDescription?.let { dice += it.toString() }; if (v is android.view.ViewGroup) for (i in 0 until v.childCount) mira(v.getChildAt(i)) }
        mira(a.window.decorView)
        assertTrue(dice.toString(), "Mandar" in dice); assertFalse("sin archivos ni micrófono", dice.any { it.contains("foto") || it.contains("voz") || it.contains("Llamar") })
    }

    @Test fun cadaTelefonoSeDespiertaConLoSuyo() {
        assertEquals(setOf("pizarra-tiempos-casa-e"), temasPara("tiempos", true, "e")); assertEquals(setOf("pizarra-tiempos"), temasPara("tiempos", false))
        assertEquals("e", JSONObject(cuerpoDespertar("tiempos", "mensajes", "e")).getString("casa")); assertFalse(JSONObject(cuerpoDespertar("tiempos", "mensajes")).has("casa"))
        val con = JSONObject().put("con", JSONObject().put("mapValue", JSONObject().put("fields", JSONObject().put("m", JSONObject().put("stringValue", "Eme")))))
        assertEquals(mapOf("m" to "Eme"), contactosDeFicha(con)); assertEquals(emptyMap<String, String>(), contactosDeFicha(null))
    }

    @Test fun loAgregadoYaEstaEnHoy_conLaFormaDeTimon() {
        val r = renglonDeValor(renglonDeTareaNueva("abc", " Comprar   cinta ", "yo", "2026-12-26"))!!
        assertEquals("it:f:abc", r.clave); assertEquals("Comprar cinta", r.texto); assertEquals("mio", r.espacio); assertEquals("", r.hora); assertEquals("", r.proyecto)
        assertEquals("tareas", r.coleccion); assertEquals("abc", r.doc); assertTrue(r.campos!!.getJSONObject("hecho").getBoolean("booleanValue"))
        val w = cuerpoSumarAHoy("abc", "Comprar cinta", "yo", "2026-12-26").getJSONArray("writes").getJSONObject(0)
        assertEquals("$BASE_DOCS/hoy/yo", w.getJSONObject("transform").getString("document")); assertTrue("no inventa el documento", w.getJSONObject("currentDocument").getBoolean("exists"))
    }

    @Test fun laSemanaTraeLoDeCasaVerde() {
        fun r(dia: String, texto: String, hora: String) = RenglonHoy(dia, texto, "mio", hora, "it:cv:$texto", "", "", null, null, JSONObject())
        val f = agendaDeLaSemana("2026-12-26", null, emptyList(), emptyList(), casaVerde = listOf(r("2026-12-26", "Cortar el pasto", "vencido"), r("2026-12-28", "Limpiar la azul", "10:00"), r("2027-02-01", "Lejos", "")))
        val cv = f.filter { it.clase == "casaverde" }
        assertEquals(listOf("Cortar el pasto", "Limpiar la azul"), cv.map { it.titulo }); assertEquals("", cv[0].hora); assertTrue(cv[0].sub.contains("sin contestar")); assertEquals("10:00", cv[1].hora)
        assertEquals("un toque abre esa cosa en Timón", true, urlItem(cv[1].clave).contains("abrir=it%3Acv%3A"))
    }

    @Test fun elWidgetHoyTieneElMasYElGasto() {
        val app = RuntimeEnvironment.getApplication(); val m = shadowOf(AppWidgetManager.getInstance(app))
        val id = m.createWidget(HoyWidget::class.java, R.layout.widget_hoy); HoyWidget.dibujar(app)
        m.getViewFor(id).findViewById<android.view.View>(R.id.agregar_hoy).performClick()
        assertEquals(AgregarActivity::class.java.name, shadowOf(app).nextStartedActivity.component?.className)
        assertTrue(m.getViewFor(id).findViewById<android.view.View>(R.id.gasto_hoy).hasOnClickListeners())
    }
}
