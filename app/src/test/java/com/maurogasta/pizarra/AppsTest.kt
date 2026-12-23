package com.maurogasta.pizarra

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** pizarra-91: Claude manda un mensaje o un aviso a UN teléfono, y el toque abre la app que corresponda. */
class AppsTest {
    @Test fun cadaDireccionVaASuApp() {
        assertEquals("com.maurogasta.casaverde" to "reservas.html?id=1", appDe("https://casaverdecanas.com.br/interno/reservas.html?id=1"))
        assertEquals("com.maurogasta.casaverde" to "", appDe("https://www.casaverdecanas.com.br/interno/"))
        assertEquals("com.maurogasta.casayourte" to "admin.html", appDe("https://casayourte.com/admin.html"))
        assertEquals("com.maurogasta.remate" to "panel.html", appDe("https://rematetaller.github.io/remate/interno/panel.html"))
        assertEquals("com.maurogasta.panel" to "", appDe("https://maurogasta-crypto.github.io/datos/"))
        for (s in listOf("casaverde", "casayourte", "remate")) assertNotNull(s, appDe(SITIOS.first { it.id == s }.panel))
    }

    @Test fun loDemasSigueEnElNavegador() {
        for (u in listOf("https://maurogasta-crypto.github.io/datos/apps.html", "https://maurogasta-crypto.github.io/datos/pizarra.html?x=1",
            "https://casaverdecanas.com.br/", "https://casaverdecanas.com.br.malo.com/interno/", "https://malo.com/https://casayourte.com/",
            "https://casayourte.com/../otra", "https://casayourte.com//malo.com", "https://maurogasta-crypto.github.io/tiempos/", ""))
            assertNull(u, appDe(u))
    }

    @Test fun elManifiestoDejaVerlasATodas() {
        val m = File("src/main/AndroidManifest.xml").readText().substringAfter("<queries>").substringBefore("</queries>")
        for (p in APPS_PROPIAS.keys) assertTrue(p, m.contains("\"$p\""))
    }

    @Test fun unAvisoParaUnTelefonoSuenaSoloEnEse() {
        val hoy = instante("2026-12-23T12:00:00Z")!!
        fun a(id: String, aparato: String) = Aviso(id, "tiempos", "novedades", "x", "2026-12-23T11:00:00Z", false, aparato)
        val l = listOf(a("todos", ""), a("quince", "yo|15"), a("viejo", "yo|Redmi 15"))
        val renombres = mapOf("yo|Redmi 15" to "15")
        assertEquals(listOf("todos", "quince", "viejo"), paraNotificar(l, emptySet(), hoy, "yo|15", renombres).map { it.id })
        assertEquals(listOf("todos"), paraNotificar(l, emptySet(), hoy, "yo|13c", renombres).map { it.id })
    }

    @Test fun elMensajeDeClaudeVaAlTelefonoQueDice() {
        fun m(para: String) = Mensaje("1", "agente", "Claude", APARATO_CLAUDE, "hola", "2026-12-23T11:00:00Z", para)
        assertTrue(esParaMi(m("yo|15"), "yo", "15")); assertFalse(esParaMi(m("yo|15"), "yo", "13c"))
        assertTrue(esParaMi(m("yo|*"), "yo", "13c")); assertFalse(esParaMi(m("yo|*"), "flor", "A15"))
        assertEquals("Claude → este teléfono", firmaMensaje(m("yo|15"), "yo", "15"))
        val c = conversaciones(listOf(m("yo|15")), "yo", "15").single()
        assertEquals("🤖 Claude", etiquetaConversacion(c, listOf(c), "yo"))
        assertEquals("y contestarle lleva a él", "agente|Claude", c.clave)
    }
}
