package com.maurogasta.pizarra

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// pizarra-40: los mensajes (cómo van y vienen de la base) y sus avisos. Con quién se habla: ConversacionesTest; la pantalla: CharlaTest.
class MensajesTest {
    private val docs = "projects/tiempos-71d42/databases/(default)/documents"

    @Test fun elMensaje_tieneLaFormaQueDejaLaRegla() {
        val w = cuerpoMensaje(docs, "m1", "uidM", "Mauro", "Redmi 13C", "  hola  ").getJSONArray("writes").getJSONObject(0)
        assertEquals("$docs/mensajes/m1", w.getJSONObject("update").getString("name"))
        val f = w.getJSONObject("update").getJSONObject("fields")
        assertEquals(setOf("de", "nombre", "dispositivo", "texto"), f.keys().asSequence().toSet())
        assertEquals("hola", f.getJSONObject("texto").getString("stringValue"))
        assertEquals("creadoEn", w.getJSONArray("updateTransforms").getJSONObject(0).getString("fieldPath"))
        assertEquals(false, w.getJSONObject("currentDocument").getBoolean("exists"))
        val r = java.io.File("../../tiempos/firestore.rules")
        if (!r.exists()) return
        val bloque = r.readText().substringAfter("\n    match /mensajes/{id}").substringBefore("\n    }")
        for (k in f.keys().asSequence() + "creadoEn") assertTrue("la regla no nombra «$k»", bloque.contains("'$k'"))
    }

    @Test fun laConsulta_traeLosMasNuevos_yLaRespuestaSeLeeConDesconfianza() {
        val q = consultaMensajes().getJSONObject("structuredQuery")
        assertEquals("DESCENDING", q.getJSONArray("orderBy").getJSONObject(0).getString("direction"))
        val r = JSONArray("""[{"document":{"name":"x/mensajes/a","fields":{"de":{"stringValue":"u1"},"nombre":{"stringValue":"Flor"},"dispositivo":{"stringValue":"Redmi Note 13"},"texto":{"stringValue":"hola"},"creadoEn":{"timestampValue":"2026-10-18T16:00:00Z"}}}},
            {"document":{"name":"x/mensajes/b","fields":{"de":{"stringValue":"u1"},"texto":{"stringValue":"  "}}}},{"readTime":"x"}]""")
        val l = mensajesDeConsulta(r)
        assertEquals(1, l.size); assertEquals("Flor", l[0].nombre); assertEquals("Redmi Note 13", l[0].dispositivo)
    }

    @Test fun avisa_loDelOtro_yLoQueMePaseDeOtroTelefono_nuncaLoDeEste() {
        val ahora = instante("2026-10-18T17:00:00Z")!!
        val l = listOf(
            Mensaje("a", "flor", "Flor", "Note", "hola", "2026-10-18T16:00:00Z"),
            Mensaje("b", "yo", "Mauro", "Redmi 13C", "desde el 13C", "2026-10-18T16:10:00Z", "yo|*"),
            Mensaje("c", "yo", "Mauro", "Redmi 15", "desde acá", "2026-10-18T16:20:00Z"),
            Mensaje("e", "yo", "Mauro", "Redmi 13C", "a Flor, desde el otro", "2026-10-18T16:30:00Z", "flor|*"),
            Mensaje("d", "flor", "Flor", "Note", "viejo", "2026-10-15T16:00:00Z"))
        assertEquals(listOf("a", "b"), mensajesParaAvisar(l, "yo", "Redmi 15", emptySet(), ahora).map { it.id })
        assertEquals(listOf("b"), mensajesParaAvisar(l, "yo", "Redmi 15", setOf("a"), ahora).map { it.id })
    }

    // pizarra-58: cada toque lleva a algún lado claro.
    @Test fun cadaAviso_llevaALoQueDice() {
        fun av(sitio: String, tema: String, texto: String) = Aviso("x", sitio, tema, texto, "2026-10-21T10:00:00Z", false)
        assertEquals("https://casaverdecanas.com.br/interno/llegada.html?r=abc",
            destinoDeAviso(av("casaverde", "llegada", "Llega Ana: https://casaverdecanas.com.br/interno/llegada.html?r=abc.")))
        assertEquals(URL_RESERVAS_CV, destinoDeAviso(av("casaverde", "llegada", "Llega un huésped mañana")))
        assertEquals(TIEMPOS_URL + "?solapa=agenda", destinoDeAviso(av("tiempos", "recordatorio", "Hoy: odontólogo")))
        assertEquals(URL_PANEL, destinoDeAviso(av("panel", "novedades", "3 cosas")))
        assertEquals("https://casayourte.com/admin.html", destinoDeAviso(av("casayourte", "pedido", "Quedó hecho")))
        assertEquals("", destinoDeAviso(av("hilux", "urgente", "El teléfono no sube")))
        assertEquals("https://casaverdecanas.com.br/interno/x", destinoDeAviso(av("casaverde", "pedido", "Mirá «https://casaverdecanas.com.br/interno/x»")))
    }

    // pizarra-94: un aviso por conversación, se contesta desde la barra y el toque abre SU conversación.
    @Test fun elAviso_esUnoPorConversacion_ySeContestaAhiMismo() {
        val m = java.io.File("src/main/java/com/maurogasta/pizarra/Mensajes.kt").readText()
        assertTrue(m.contains("Builder(null, \"Responder\", responder)") && m.contains("CharlaActivity.abrir(c, clave)"))
        assertTrue("lo que se está mirando no avisa", m.contains("if (clave == enPantalla) continue"))
        val x = java.io.File("src/main/AndroidManifest.xml").readText()
        assertTrue(Regex("\\.ResponderCharlaReceptor\"\\s+android:exported=\"false\"").containsMatchIn(x))
        assertFalse("la ventana flotante de escribir se retiró", x.contains(".EscribirActivity") || x.contains(".HandyActivity"))
        // el aviso y el renglón del widget van a la pantalla que decide
        assertTrue(m.contains("Intent(c, AbrirActivity::class.java)"))
        val avisos = java.io.File("src/main/java/com/maurogasta/pizarra/Avisos.kt").readText()
        assertTrue(avisos.contains("Intent(c, AbrirActivity::class.java)")); assertFalse(avisos.contains("PendingIntent.getActivity(c, 20,"))
    }

    @Test fun lasRespuestasNoGastanNotificaciones() {
        val codigo = java.io.File("src/main/java/com/maurogasta/pizarra/Responder.kt").readText()
        assertFalse(codigo.contains("Respuesta lista ·")); assertFalse(codigo.contains("fun avisarLista"))
        assertFalse(codigo.contains("Responder.cerrar(this, id, \"respondido\")"))
    }

    // pizarra-59: cada 10 minutos se pone al día TODO por un solo lugar, el mismo que va a usar el aviso instantáneo.
    @Test fun despertarPoneTodoAlDia_sinPreguntarleATuya() {
        val d = java.io.File("src/main/java/com/maurogasta/pizarra/Despertar.kt").readText()
        for (x in listOf("Charla.ponerAlDia(", "PizarraWidget.actualizarDesdeLaRed(app, null, conLuces = false)", "AgendaWidget.actualizar(", "Alarmas.sincronizar("))
            assertTrue("falta $x", d.contains(x))
        assertFalse(d.contains("Luces("))
        val m = java.io.File("src/main/java/com/maurogasta/pizarra/Mensajes.kt").readText()
        assertTrue(m.contains("if (enHorario(LocalDateTime.now())) Despertar.periodico(c)"))
        val w = java.io.File("src/main/java/com/maurogasta/pizarra/PizarraWidget.kt").readText()
        assertTrue(w.contains("if (conLuces) try { Luces(contexto)"))
    }
}
