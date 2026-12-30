package com.maurogasta.pizarra

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** pizarra-107: bajar sólo lo que cambió (Indice.kt). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class IndiceTest {
    private val u = FS + BASE_DOCS
    private fun claves(cuerpo: JSONObject): List<String> {
        val w = JSONObject(conMarcas(cuerpo.toString())).getJSONArray("writes"); val t = w.getJSONObject(w.length() - 1).optJSONObject("transform") ?: return emptyList()
        if (!t.getString("document").endsWith("/familia/cambios")) return emptyList()
        val f = t.getJSONArray("fieldTransforms"); return (0 until f.length()).map { assertEquals("REQUEST_TIME", f.getJSONObject(it).getString("setToServerValue")); f.getJSONObject(it).getString("fieldPath") }.sorted()
    }

    @Test fun laLista_esLaDelSitio() {
        val f = java.io.File("../../tiempos/indice.js"); if (!f.exists()) return
        val l = f.readText().substringAfter("CON_INDICE = [").substringBefore("]").split(",").map { it.trim().trim('"') }.toSet()
        assertEquals(l, CON_INDICE)
    }

    @Test fun cadaEscritura_llevaSuMarca_enElMismoCommit() {
        assertEquals(listOf("tareas"), claves(cuerpoNuevaTarea("t1", "Pan", "u1")))
        assertEquals(listOf("hoy_u1"), claves(cuerpoSumarAHoy("t1", "Pan", "u1", "2026-12-30")))
        assertEquals(listOf("tareas"), claves(cuerpoFijar("t1", true, "u1")))
        assertEquals(listOf("avisos"), claves(cuerpoLeido(BASE_DOCS, "a1")))
        assertEquals("con un uid raro, entre comillas", listOf("`hoy_a-b`"), claves(cuerpoSumarAHoy("t1", "Pan", "a-b", "2026-12-30")))
        val charla = cuerpoMensaje(BASE_DOCS, "m1", "u1", "M", "tel", "hola", "u2|*").toString()
        assertEquals("lo que no se mira no lleva marca", charla, conMarcas(charla))
        val otra = JSONObject().put("writes", JSONArray().put(JSONObject().put("delete", "projects/otra/databases/(default)/documents/tareas/a"))).toString()
        assertEquals("ni lo de otra base", otra, conMarcas(otra))
        // En una casa aparte la marca se muda con lo demás.
        val c = JSONObject(pedidoDeCasa("$u:commit", conMarcas(cuerpoNuevaTarea("t1", "Pan", "e").toString()), "e").cuerpo).getJSONArray("writes")
        assertEquals("$BASE_DOCS/casas/e/familia/cambios", c.getJSONObject(c.length() - 1).getJSONObject("transform").getString("document"))
    }

    @Test fun seGuardaSolo_loQueTieneMarca() {
        assertEquals("tareas", claveDePedido("$u:runQuery", consultaComunes().toString()))
        assertEquals("eventos", claveDePedido("$u:runQuery", consultaEventos().toString()))
        assertEquals("agendas_u1", claveDePedido("$u:batchGet", pedidoAgenda("u1").toString()))
        assertEquals("los mensajes ya vienen de a lo nuevo", null, claveDePedido("$u:runQuery", consultaMensajes(desde = "").toString()))
        assertEquals("una alerta antes de mandarla se mira como está ahora", null, claveDePedido("$u:batchGet", JSONObject().put("documents", JSONArray().put("$BASE_DOCS/alertas/a")).toString()))
        assertEquals(null, claveDePedido("$u:batchGet", JSONObject().put("documents", JSONArray().put("$BASE_DOCS/$DOC_CAMBIOS")).toString()))
    }

    @Test fun loGuardadoSirve_soloConLaMismaMarca_yPorUnDia() {
        val t = 1_800_000_000_000L
        assertTrue(sirveLoGuardado("m", t, "m", t + 3600_000)); assertFalse(sirveLoGuardado("m", t, "n", t + 1)); assertFalse(sirveLoGuardado("m", t, "m", t + ENTERO_CADA_MS)); assertFalse("el reloj fue para atrás", sirveLoGuardado("m", t, "m", t - 1))
        val c = RuntimeEnvironment.getApplication(); Guardado.borrar(c)
        Guardado.poner(c, "tareas", "p", "m", "[1]"); Guardado.poner(c, "hoy_u1", "p", "m", "[2]")
        assertEquals("[1]", Guardado.leer(c, "tareas", "p", "m")); assertEquals(null, Guardado.leer(c, "tareas", "p", "n")); assertEquals(null, Guardado.leer(c, "tareas", "otro", "m"))
        Guardado.borrar(c, setOf("hoy")); assertEquals(null, Guardado.leer(c, "hoy_u1", "p", "m")); assertEquals("[1]", Guardado.leer(c, "tareas", "p", "m"))
        Guardado.borrar(c); assertEquals(null, Guardado.leer(c, "tareas", "p", "m"))
    }

    @Test fun elIndice_seLeeUnaVez_yDeNuevoSiAlgoCambio() {
        Indice.olvidar(); var n = 0
        val leer = { n++; """[{"found":{"fields":{"tareas":{"timestampValue":"2026-12-30T12:00:00Z"},"listo":{"booleanValue":true}}},"readTime":"2026-12-30T12:10:00Z"}]""" }
        assertEquals(mapOf("tareas" to "2026-12-30T12:00:00Z"), Indice.de("a", leer)!!.de); Indice.de("a", leer); assertEquals(1, n)
        Indice.olvidar(); Indice.de("a", leer); assertEquals(2, n); Indice.de("b", leer); assertEquals("otra cuenta, otro índice", 3, n)
        assertEquals("todavía no existe", emptyMap<String, String>(), marcasDe("""[{"missing":"x","readTime":"2026-12-30T12:10:00Z"}]""")!!.de)
    }

    @Test fun unAvisoSinMarca_noSeCree() {
        val m = Marcas(mapOf("tareas" to "2026-12-30T12:00:00Z", "hoy_u2" to "2026-12-30T12:09:00Z"), "2026-12-30T12:10:00Z")
        assertTrue("cambió hoy/ de otra persona hace un minuto", explicado("tareas", m, m.de))
        val viejo = Marcas(m.de, "2026-12-30T13:10:00Z")
        assertFalse("nada nuevo: lo escribió alguien que no marca", explicado("tareas", viejo, m.de))
        assertTrue("cambió desde lo último que vi, aunque el aviso llegue tarde", explicado("tareas", viejo, m.de + ("tareas" to "2026-12-30T11:00:00Z")))
        assertFalse(explicado("alertas", viejo, emptyMap())); assertTrue("eso no va por el índice", explicado("mensajes", viejo, emptyMap()))
    }

    @Test fun laPasada_traeSoloLoMio() {
        assertEquals(emptySet<String>(), partesDeMarcas(setOf("hoy_u2", "agendas_u2", "movimientos"), "u1"))
        assertEquals(setOf("hoy", "agenda"), partesDeMarcas(setOf("hoy_u1"), "u1")); assertEquals(setOf("alarmas", "agenda"), partesDeMarcas(setOf("alertas"), "u1"))
        assertTrue(PARTES.containsAll(partesDeMarcas(CON_INDICE + "hoy_u1" + "agendas_u1", "u1")))
    }

    @Test fun actualizarAMano_yCambiarDeCuenta_noUsanLoGuardado() {
        fun f(n: String) = java.io.File("src/main/java/com/maurogasta/pizarra/$n.kt").readText()
        for ((n, a) in listOf("PizarraWidget" to "ACCION_ACTUALIZAR -> {", "AgendaWidget" to "== ACCION_AGENDA) {", "Hoy" to "ACCION_HOY -> {"))
            assertTrue(n, f(n).substringAfter(a).take(120).contains("Guardado.borrar(contexto)"))
        for (x in listOf("fun entrar(", "fun salir()")) assertTrue(x, f("Nube").substringAfter(x).take(1400).contains("Guardado.borrar(ctx)"))
        assertTrue(f("Despertar").contains("Indice.llegoAviso(c, que); partes(c, partesDe(que))"))
    }
}
