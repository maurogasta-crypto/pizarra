package com.maurogasta.pizarra

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// pizarra-75: el handy de una conversación y el nombre de cada teléfono. Desde pizarra-108 va sólo por internet.
class HandyConversacionTest {
    @Test fun elHandyPorInternet_llevaSuMarca_ySuenaAunqueNoSeHayaElegido() {
        val f = cuerpoMensaje("docs", "m1", "yo", "Mauro", "Redmi 15", textoDeHandy(7), "flor|*", "a1", 7, handy = true)
            .getJSONArray("writes").getJSONObject(0).getJSONObject("update").getJSONObject("fields")
        assertTrue(f.getJSONObject("handy").getBoolean("booleanValue"))
        assertEquals("📻 Handy (0:07)", f.getJSONObject("texto").getString("stringValue"))
        val sinAudio = cuerpoMensaje("docs", "m2", "yo", "Mauro", "Redmi 15", "hola", handy = true)
            .getJSONArray("writes").getJSONObject(0).getJSONObject("update").getJSONObject("fields")
        assertFalse("sin audio no hay handy (la regla lo pide)", sinAudio.has("handy"))
        val ahora = System.currentTimeMillis()
        val creado = java.time.Instant.ofEpochMilli(ahora - 30_000).toString()
        val m = Mensaje("1", "flor", "Flor", "Galaxy A15", "📻", creado, "yo|*", "a1", 5, handy = true)
        assertTrue("el handy suena aunque «escuchar solos» esté apagado", debeSonarSolo(m, "yo", "Note 9", ahora, activado = false))
        assertFalse("un audio común, no", debeSonarSolo(m.copy(handy = false), "yo", "Note 9", ahora, activado = false))
        val leido = mensajesDeConsulta(JSONArray().put(JSONObject().put("document", JSONObject().put("name", "x/mensajes/1")
            .put("fields", JSONObject().put("de", JSONObject().put("stringValue", "flor")).put("texto", JSONObject().put("stringValue", "📻"))
                .put("audio", JSONObject().put("stringValue", "a1")).put("handy", JSONObject().put("booleanValue", true))))))
        assertTrue(leido.single().handy)
    }

    @Test fun cadaTelefono_tieneUnNombreQueSePuedeUsar() {
        assertEquals("Note 9 · Hilux", aliasValido("  Note 9 · Hilux "))
        assertEquals("a b", aliasValido("a|b"))
        assertNull(aliasValido("x")); assertNull(aliasValido("x".repeat(41)))
    }

    @Test fun elHandy_seAbreDesdeLaConversacion_yVaPorInternet() {
        val src = java.io.File("src/main/java/com/maurogasta/pizarra/Radio.kt").readText().substringAfter("class RadioActivity")
        assertTrue(src.contains("Pulsador.apretar(") && src.contains("Pulsador.soltar("))
        assertTrue(java.io.File("src/main/java/com/maurogasta/pizarra/CharlaActivity.kt").readText().contains("\"Hablar con el handy\""))
    }
}
