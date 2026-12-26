package com.maurogasta.pizarra

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

// pizarra-94 (23-dic-2026, Mauro: «es muy complicado entender lo que sucede y cómo se manda un mensaje»): se
// habla con PERSONAS, y lo que es para otro no se muestra. Antes (pizarra-76), una pestaña por aparato.
class ConversacionesTest {
    private val docs = "projects/tiempos-71d42/databases/(default)/documents"
    private val gente = mapOf("yo" to "Mauro", "flor" to "Florencia")
    private fun m(id: String, de: String, nombre: String, tel: String, para: String, t: String, texto: String = "texto $id") =
        Mensaje(id, de, nombre, tel, texto, "2026-12-24T12:$t:00Z", para)

    // Mauro tiene el 15 y el 13C; Florencia, el A15. Lo viejo iba a un aparato; lo de ahora, a la persona.
    private val ms = listOf(
        m("1", "flor", "Florencia", "A15", "", "00"),                 // a todos (y lo que se escribe desde el sitio)
        m("2", "flor", "Florencia", "A15", "yo|15", "01"),            // a un teléfono de Mauro
        m("3", "yo", "Mauro", "13C", "flor|A15", "02"),               // del 13C a Florencia
        m("4", "yo", "Mauro", "15", "flor|*", "03"),                  // del 15 a Florencia
        m("5", "yo", "Mauro", "13C", "yo|15", "04"),                  // de un teléfono suyo a otro
        m("6", "agente", "Claude", APARATO_CLAUDE, "yo|15", "05"),    // Claude, al 15 de Mauro
        m("7", "yo", "Mauro", APARATO_WEB, "", "06"),                 // desde el sitio, a todos
    ).sortedByDescending { it.creado }
    private fun de(clave: String, yo: String) = ms.filter { esDeConversacion(it, clave, yo) }.map { it.id }.sorted()

    @Test fun florencia_veDosCosas_yNadaDeLoQueEsParaMauro() {
        val cs = conversaciones(ms, "flor", "A15", gente)
        assertEquals("la captura del 23-dic: tenía cuatro pestañas y mensajes de Claude a otro", listOf("Mauro"), cs.map { it.nombre })
        assertEquals(listOf("1", "2", "3", "4", "7"), de("yo|*", "flor"))
        assertNull("Claude a Mauro no es de ella", claveDeMensaje(ms.first { it.id == "6" }, "flor"))
        assertNull("ni lo que Mauro se pasa entre los suyos", claveDeMensaje(ms.first { it.id == "5" }, "flor"))
    }

    @Test fun mauro_tieneAFlorenciaUnaSolaVez_seaDelTelefonoQueSea() {
        val cs = conversaciones(ms, "yo", "15", gente)
        assertEquals(listOf("flor|*", "agente|Claude", "yo|*"), conversaciones(ms, "yo", "15", gente) { Long.MAX_VALUE }.map { it.clave })
        assertEquals(setOf("Florencia", "Claude", "Mis otros teléfonos"), cs.map { it.nombre }.toSet())
        assertEquals(listOf("1", "2", "3", "4", "7"), de("flor|*", "yo"))
        assertEquals(listOf("5"), de("yo|*", "yo")); assertEquals(listOf("6"), de("agente|Claude", "yo"))
        // desde el 13C es lo mismo: la conversación es con la persona, no con el aparato
        assertEquals(cs.map { it.clave }.toSet(), conversaciones(ms, "yo", "13C", gente).map { it.clave }.toSet())
    }

    @Test fun seLePuedeEscribirAQuienNuncaEscribio() {
        val cs = conversaciones(emptyList(), "yo", "15", gente)
        assertEquals(listOf("flor|*"), cs.map { it.clave })
        assertEquals("Todavía no se escribieron", resumenDeConversacion(cs[0], "yo", "15"))
        assertTrue("sin sesión, nadie", conversaciones(ms, "", "15", gente).isEmpty())
    }

    @Test fun unaClaveDeAntes_abreLaPersona() {
        assertEquals("flor|*", claveAlDia("flor|A15")); assertEquals("flor|*", claveAlDia("flor|*"))
        assertEquals("agente|Claude", claveAlDia("agente|Claude")); assertEquals("", claveAlDia(""))
    }

    @Test fun esParaMi_loDelOtro_yLoQueMePaseAMisTelefonos() {
        fun x(id: String) = ms.first { it.id == id }
        assertTrue(esParaMi(x("1"), "yo", "13C")); assertTrue("a un teléfono mío, me sirve en todos", esParaMi(x("2"), "yo", "13C"))
        assertFalse(esParaMi(x("3"), "yo", "15")); assertTrue(esParaMi(x("3"), "flor", "A15"))
        assertTrue(esParaMi(x("5"), "yo", "15")); assertFalse(esParaMi(x("5"), "yo", "Note9"))
        assertTrue(esParaMi(x("6"), "yo", "15")); assertFalse("Claude eligió el 15", esParaMi(x("6"), "yo", "13C"))
        assertFalse("lo que escribí en el sitio no me avisa a mí", esParaMi(x("7"), "yo", "15")); assertTrue(esParaMi(x("7"), "flor", "A15"))
        val a = m("8", "yo", "Mauro", "15", "yo|*", "10")
        assertTrue("a mis otros teléfonos", esParaMi(a, "yo", "13C")); assertFalse("a éste no", esParaMi(a, "yo", "15")); assertFalse(esParaMi(a, "flor", "A15"))
    }

    @Test fun sinLeer_seBorraAlVer_oAlContestarDesdeCualquierTelefono() {
        val l = listOf(m("a", "flor", "Florencia", "A15", "yo|*", "10"), m("b", "flor", "Florencia", "A15", "yo|*", "20"))
        assertEquals(2, cuantosSinLeer(l, "flor|*", "yo", "15", 0L))
        assertEquals(1, cuantosSinLeer(l, "flor|*", "yo", "15", instante("2026-12-24T12:15:00Z")!!))
        assertEquals("contestó desde el 13C", 0, cuantosSinLeer(l + m("c", "yo", "Mauro", "13C", "flor|*", "30"), "flor|*", "yo", "15", 0L))
        assertEquals("lo que es para otro teléfono no cuenta", 0, cuantosSinLeer(ms, "agente|Claude", "yo", "13C", 0L))
        val cs = conversaciones(ms + m("z", "agente", "Claude", APARATO_CLAUDE, "yo|*", "40"), "yo", "15", gente) { if (it == "flor|*") Long.MAX_VALUE else 0L }
        assertEquals("lo que falta leer va primero", "Claude", cs[0].nombre)
    }

    @Test fun deQueLadoVa_yCuandoSeDiceElTelefono() {
        fun x(id: String) = ms.first { it.id == id }
        assertTrue("lo mío, a la derecha, salga de donde salga", esMia(x("3"), "flor|*", "yo", "15"))
        assertFalse(esMia(x("5"), "yo|*", "yo", "15")); assertTrue(esMia(x("5"), "yo|*", "yo", "13C"))
        assertEquals("con otra persona no se dice", "", desdeQueTelefono(x("1"), "flor|*", "yo", "15"))
        assertEquals("aunque use dos", "", desdeQueTelefono(x("3"), "yo|*", "flor", "A15"))
        assertEquals("entre los míos siempre", "13C", desdeQueTelefono(x("5"), "yo|*", "yo", "15"))
    }

    @Test fun loQueDiceCadaRenglon() {
        val voz = m("v", "flor", "Florencia", "A15", "yo|*", "10", "🎙 Mensaje de voz (0:07)").copy(audio = "a", dur = 7)
        assertEquals("Mensaje de voz · 0:07", resumenDeMensaje(voz))
        assertEquals("Foto", resumenDeMensaje(voz.copy(audio = "", archivo = "x", texto = "📷 Foto (20 KB)")))
        assertEquals("Archivo: lista.pdf", resumenDeMensaje(voz.copy(audio = "", archivo = "x", nombreArchivo = "lista.pdf", texto = "📎 lista.pdf (2 KB)")))
        val c = Conversacion("flor|*", "Florencia", m("q", "yo", "Mauro", "13C", "flor|*", "10", "ya\nvoy"))
        assertEquals("Vos: ya voy", resumenDeConversacion(c, "yo", "15"))
    }

    @Test fun cuando_enPalabras() {
        val z = ZoneId.of("America/Sao_Paulo"); val hoy = LocalDate.of(2026, 12, 23)
        assertEquals("14:34", cuandoCorto("2026-12-23T17:34:22.123456Z", hoy, z)); assertEquals("ayer", cuandoCorto("2026-12-22T17:34:00Z", hoy, z))
        assertEquals("lunes", cuandoCorto("2026-12-21T17:34:00Z", hoy, z)); assertEquals("23/11", cuandoCorto("2026-11-23T17:34:00Z", hoy, z))
        assertEquals("Hoy", diaDeCharla("2026-12-23T17:34:00Z", hoy, z)); assertEquals("Lunes 21 de diciembre", diaDeCharla("2026-12-21T17:34:00Z", hoy, z))
        assertEquals("", cuandoCorto("cualquiera", hoy, z))
    }

    @Test fun elWidget_lasPersonasPrimero_yLosAvisosAparte() {
        val ahora = instante("2026-12-23T18:00:00Z")!!
        val av = listOf(Aviso("1", "tiempos", "novedades", "nuevo", "2026-12-22T10:00:00Z", false),
            Aviso("2", "tiempos", "novedades", "el del 23-nov que seguía ahí", "2026-11-23T10:00:00Z", false),
            Aviso("3", "tiempos", "novedades", "ya leído", "2026-12-22T10:00:00Z", true),
            Aviso("4", "tiempos", "novedades", "para el 15", "2026-12-22T10:00:00Z", false, "yo|15"))
        assertEquals(listOf("1"), avisosVivos(av, "yo|13C", emptyMap(), ahora).map { it.id })
        assertEquals(listOf("1", "4"), avisosVivos(av, "yo|Redmi", mapOf("yo|15" to "Redmi"), ahora).map { it.id })
        val r = renglonesDelWidget(conversaciones(ms, "flor", "A15", gente), avisosVivos(av, "x", emptyMap(), ahora), "flor", "A15", LocalDate.of(2026, 12, 24))
        assertEquals(listOf("charla", "titulo", "aviso"), r.map { it.tipo })
        assertEquals("yo|*", r[0].clave); assertEquals("Un aviso sin leer", r[1].titulo); assertEquals("1", r[2].aviso)
        assertEquals("sin avisos no hay título", listOf("charla"), renglonesDelWidget(conversaciones(ms, "flor", "A15", gente), emptyList(), "flor", "A15", LocalDate.of(2026, 12, 24)).map { it.tipo })
    }

    @Test fun lasPersonas_salenDeMiembros() {
        val r = JSONArray("""[{"document":{"name":"x/miembros/flor","fields":{"nombre":{"stringValue":"Florencia"},"email":{"stringValue":"no@se.usa"}}}},{"document":{"name":"x/miembros/z","fields":{}}},{"readTime":"x"}]""")
        assertEquals(mapOf("flor" to "Florencia"), personasDeConsulta(r))
    }

    @Test fun elMensajeConPara_llevaElCampo_ySinParaNo() {
        val con = cuerpoMensaje(docs, "m1", "yo", "Mauro", "Redmi 15", "hola", "flor|*").getJSONArray("writes").getJSONObject(0)
            .getJSONObject("update").getJSONObject("fields")
        assertEquals("flor|*", con.getJSONObject("para").getString("stringValue"))
        val sin = cuerpoMensaje(docs, "m1", "yo", "Mauro", "Redmi 15", "hola").getJSONArray("writes").getJSONObject(0)
            .getJSONObject("update").getJSONObject("fields")
        assertFalse(sin.has("para"))
        val r = java.io.File("../../tiempos/firestore.rules")
        if (!r.exists()) return
        val bloque = r.readText().substringAfter("\n    match /mensajes/{id}").substringBefore("\n    }")
        assertTrue("la regla v17 no nombra «para»", bloque.contains("'para'"))
    }
}
