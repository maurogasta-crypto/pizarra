package com.maurogasta.pizarra

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneId

/** «💬 Aviso por WhatsApp» (pizarra-98): sobre todo lo que NO pasa: dos veces, tarde, sin marca, con datos adentro. */
class WhatsappPropioTest {
    private val z = ZoneId.of("America/Montevideo")
    private fun s(v: String) = JSONObject().put("stringValue", v)
    private fun resp(wa: Boolean?, en: String? = null, hora: String = "15:30") = JSONArray().put(JSONObject().put("found", JSONObject()
        .put("name", "$BASE_DOCS/alertas/a1").put("updateTime", "2026-12-24T10:00:00Z").put("fields", JSONObject().put("tipo", s("recordatorio"))
            .put("texto", s("Pagar la luz")).put("dia", s("2026-12-26")).put("hora", s(hora))
            .apply { if (wa != null) put("whatsapp", JSONObject().put("booleanValue", wa)); if (en != null) put("whatsappEn", s(en)) })))
    private fun a(h: Int, m: Int) = java.time.ZonedDateTime.of(2026, 12, 26, h, m, 0, 0, z).toInstant().toEpochMilli()

    @Test fun elServidorRecibeLaSesion() {
        val j = JSONObject(cuerpoWa("59811111111" to "1234567", "hola", "la-sesion"))
        assertEquals("hola 59811111111 1234567 la-sesion", listOf("text", "phone", "apikey", "token").joinToString(" ") { j.getString(it) })
    }
    @Test fun soloLaMarcada() {
        assertNull(alertaWaDe(resp(null))); assertNull(alertaWaDe(resp(false)))
        assertNull(alertaWaDe(JSONArray().put(JSONObject().put("missing", "x"))))
        assertTrue(alertaWaDe(resp(true))!!.alerta.whatsapp)
    }
    @Test fun aSuHora_unaVez_yNoTarde() {
        val x = alertaWaDe(resp(true))!!
        assertTrue(tocaWa(x, a(15, 30), z)); assertTrue(tocaWa(x, a(17, 0), z))
        assertFalse("la corrieron a más tarde", tocaWa(x, a(14, 0), z)); assertFalse("tres horas tarde", tocaWa(x, a(19, 0), z))
        assertTrue(vencioWa(x, a(19, 0), z)); assertFalse(vencioWa(x, a(14, 0), z)); assertFalse(vencioWa(alertaWaDe(resp(true, "2026-12-26 15:30"))!!, a(19, 0), z))
        assertFalse("ya salió", tocaWa(alertaWaDe(resp(true, "2026-12-26 15:30"))!!, a(15, 30), z))
        assertTrue("salió la de otra hora", tocaWa(alertaWaDe(resp(true, "2026-12-26 12:00"))!!, a(15, 30), z))
    }
    @Test fun conVariosTelefonos_ganaUno() {
        val w = cuerpoMarcaWa("d", "a1", "2026-12-26 15:30", "", "T").getJSONArray("writes").getJSONObject(0)
        assertEquals("T", w.getJSONObject("currentDocument").getString("updateTime"))
        assertEquals("[\"whatsappEn\",\"whatsappMal\"]", w.getJSONObject("updateMask").getJSONArray("fieldPaths").toString())
    }
    @Test fun elTextoNoLlevaPlataNiTelefonosNiMails() {
        val t = textoWa(Alerta("a", "recordatorio", "Cobrar R$ 1.500 o US$ 20 a ana@x.com, +598 99 123 456, a las 15:30 del 26/12", "2026-12-26", "15:30"))
        assertFalse(t, t.contains("1.500") || t.contains("US$ 20") || t.contains("ana@") || t.contains("99 123"))
        assertTrue(t, t.contains("a las 15:30 del 26/12")); assertTrue(t.startsWith("💬 Timón · 15:30\n"))
    }
    @Test fun un200NoQuiereDecirQueSalio() {
        fun r(t: String) = JSONObject().put("ok", true).put("respuesta", t).toString()
        assertEquals("", falloWa(r("Message queued. You will receive it in a few seconds.")))
        assertTrue(falloWa(r("Your account is paused")).contains("resume")); assertTrue(falloWa(r("APIKey is invalid")).contains("clave"))
        assertNotEquals("", falloWa(r("<p style=\"color:red\">x</p>"))); assertNotEquals("", falloWa("<html>"))
    }
    @Test fun elContactoEntero_oNada() {
        assertEquals("5548999990000" to "123456", contactoWa(JSONObject().put("telefono", s("+55 48 99999-0000")).put("apikey", s("123456"))))
        assertNull(contactoWa(null)); assertNull(contactoWa(JSONObject().put("telefono", s("+5548999990000"))))
    }
    @Test fun loGuardadoEnElTelefonoNoPierdeLaMarca() {
        val x = Alerta("a", "alarma", "x", "2026-12-26", "15:30", whatsapp = true)
        assertTrue(alertasDeJson(alertasAJson(listOf(x)))[0].whatsapp)
        assertFalse(alertasDeJson("""[{"id":"a","tipo":"alarma","texto":"x","dia":"2026-12-26","hora":"15:30"}]""")[0].whatsapp)
    }
}
