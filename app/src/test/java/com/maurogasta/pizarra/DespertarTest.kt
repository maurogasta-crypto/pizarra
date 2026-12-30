package com.maurogasta.pizarra

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// pizarra-74, tiempos:A42: un aviso trae SÓLO lo que cambió, y cada 10 minutos sólo lo barato.
class DespertarTest {
    @Test fun unMensaje_traeSoloLaCharla() {
        assertEquals(setOf("mensajes"), partesDe("mensajes"))
        assertEquals(setOf("llamadas"), partesDe("llamadas"))
        assertFalse("un mensaje no relee las tareas", "tareas" in partesDe("mensajes"))
        assertEquals(setOf("tareas", "agenda", "hoy"), partesDe("tareas"))
        assertEquals(setOf("alarmas", "agenda"), partesDe("alertas"))
        assertEquals("lo de la camioneta no trae las tareas", setOf("camioneta", "mensajes"), partesDe("todo"))
    }

    @Test fun loDesconocido_traeTodo() {
        assertEquals(PARTES.toSet(), partesDe(null))
        assertEquals(PARTES.toSet(), partesDe("algo-nuevo"))
    }

    @Test fun cadaQueDelServidor_tieneSuParte() {
        // Los `que` de despertar.mjs de Casa Verde (QUE_CAMBIO acá): ninguno cae en «todo» sin querer.
        // pizarra-94: «reservas» y «pedidos» no traen nada a propósito: lo de Casa Verde llega en «Hoy», que arma Timón.
        val deTimon = setOf("reservas", "pedidos")
        for (q in QUE_CAMBIO) assertEquals("$q", q in deTimon, partesDe(q).isEmpty())
        assertTrue(QUE_CAMBIO.filter { it != "todo" }.all { partesDe(it).size < PARTES.size })
    }

    @Test fun cadaDiezMinutos_loBarato_yTodoCadaSeisHoras() {
        val t = 1_800_000_000_000L
        val barato = partesPeriodicas(t, t - 3600_000L)
        assertFalse("tareas" in barato); assertFalse("agenda" in barato); assertFalse("alarmas" in barato)
        assertTrue("mensajes" in barato && "camioneta" in barato && "llamadas" in barato)
        assertEquals(PARTES.toSet(), partesPeriodicas(t, t - TODO_CADA_MS))
        assertEquals(PARTES.toSet(), partesPeriodicas(t, 0L))
    }

    @Test fun unaRafaga_seJuntaEnUnaVueltaMas() {
        val t = 1_800_000_000_000L
        assertEquals(0L, demora(t, null))
        assertEquals(0L, demora(t, t - ESPACIO_MS))
        assertEquals(ESPACIO_MS - 5_000L, demora(t, t - 5_000L))
    }

    @Test fun laPizarraYLaAgenda_compartenLasTareas() {
        val d = java.io.File("src/main/java/com/maurogasta/pizarra/Despertar.kt").readText()
        assertTrue(d.contains("actualizarDesdeLaRed(app, null, conLuces = false, tareas = tareas)"))
        assertTrue(d.contains("AgendaWidget.actualizar(app, null, tareas = tareas)"))
        val n = java.io.File("src/main/java/com/maurogasta/pizarra/Nube.kt").readText()
        assertTrue(n.contains("tareas ?: tareas()"))
    }

    // pizarra-106: sin cupo el 29-dic. Lo que se redibuja solo no puede volver a bajar todo cada media hora.
    @Test fun loAutomatico_esperaTresHoras_yLoPedidoNo() {
        val t = 1_800_000_000_000L
        assertTrue(tocaAutomatico(t, 0L)); assertTrue(tocaAutomatico(t, t + 5_000L))
        assertFalse(tocaAutomatico(t, t - 30 * 60_000L)); assertTrue(tocaAutomatico(t, t - AUTOMATICO_CADA_MS))
        assertTrue("las alertas, cada hora", tocaAutomatico(t, t - 3600_000L, ALERTAS_CADA_MS))
        fun f(n: String) = java.io.File("src/main/java/com/maurogasta/pizarra/$n.kt").readText()
        for (n in listOf("PizarraWidget", "AgendaWidget")) {
            val x = f(n).substringAfter("override fun onUpdate").substringBefore("override fun onReceive")
            assertTrue("$n se redibuja solo", x.contains("automatico = true"))
        }
        val job = f("Alarmas").substringAfter("override fun onStartJob").substringBefore("override fun onStopJob")
        assertEquals(2, Regex("automatico = true").findAll(job).count())
    }

    @Test fun lasLecturas_seCuentan_comoLasCobraLaBase() {
        val u = "https://firestore.googleapis.com/v1/$BASE_DOCS"
        val q = "{\"structuredQuery\":{\"from\":[{\"collectionId\":\"tareas\"}]}}"
        assertEquals("tareas" to 2, lecturasDe("$u:runQuery", q, "[{\"document\": {}}, {\"document\":{}}]"))
        assertEquals("vacía cobra una", "tareas" to 1, lecturasDe("$u:runQuery", q, "[{\"readTime\":\"x\"}]"))
        assertEquals("sueltas" to 2, lecturasDe("$u:batchGet", "{}", "[{\"found\":{}},{\"missing\":\"a\"}]"))
        assertEquals(null, lecturasDe("$u:commit", "{}", "{}"))
        assertEquals("la base de otro sitio no es este cupo", null, lecturasDe("https://firestore.googleapis.com/v1/projects/otra/databases/(default)/documents:runQuery", q, "[]"))
        val o = org.json.JSONObject()
        sumarLecturas(o, "2026-12-29", "tareas", 40); sumarLecturas(o, "2026-12-29", "avisos", 5); sumarLecturas(o, "2026-12-30", "tareas", 7)
        val c = contadoresDeLecturas(o)
        assertEquals(7, c["lee.hoy"]); assertEquals(45, c["lee.ayer"]); assertEquals(40, c["lee.ayer.tareas"])
        assertEquals("un día sin nada no es ayer", 0, contadoresDeLecturas(sumarLecturas(o, "2027-01-02", "tareas", 1))["lee.ayer"])
        assertEquals("2026-12-29", diaDelCupo(java.time.Instant.parse("2026-12-30T07:59:00Z").toEpochMilli()))
        assertEquals("2026-12-30", diaDelCupo(java.time.Instant.parse("2026-12-30T08:01:00Z").toEpochMilli()))
    }
}
