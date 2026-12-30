package com.maurogasta.pizarra

import android.content.Context
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/** pizarra-108 (Mauro, 30-dic-2026: «Eliminemos todo lo de la conexión cerca de wifi y Bluetooth»): no vuelve sin querer. */
class SinConexionCercaTest {
    private val fuente = File("src/main/java/com/maurogasta/pizarra").listFiles()!!.filter { it.extension == "kt" }
        .associate { f -> f.name to f.readText().lines().filterNot { it.trim().startsWith("//") || it.trim().startsWith("*") }.joinToString("\n") }

    @Test fun laAppNoAbreNingunaPuertaEnLaRed() {
        for ((n, t) in fuente) for (x in listOf("ServerSocket", "NsdManager", "BluetoothAdapter", "BluetoothManager", "Rfcomm", "MulticastLock", "WifiLock", "java.net.Socket"))
            assertFalse("$n usa $x", t.contains(x))
    }

    @Test fun niPideSusPermisos() {
        val m = File("src/main/AndroidManifest.xml").readText()
        for (x in listOf("BLUETOOTH", "WIFI", "CONNECTED_DEVICE", "connectedDevice", "NEARBY", "EnlaceServicio")) assertFalse(x, m.contains(x))
        assertTrue("queda la puerta de la app de la Hilux", m.contains("android:name=\".CamionetaProveedor\"") && m.contains("android:authorities=\"$AUTORIDAD_ENLACE\""))
        assertTrue(m.contains("<package android:name=\"$PAQUETE_HILUX\""))
    }
}

// Camioneta.kt: lo que avisa la app de la Hilux, por la base de Timón.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CamionetaTest {
    @get:org.junit.Rule val sinRed = SinRed()

    private val ahora = 1_800_000_000_000L

    private fun textos(v: android.view.View): List<String> = when (v) {
        is android.widget.TextView -> listOf(v.text.toString())
        is android.view.ViewGroup -> (0 until v.childCount).flatMap { textos(v.getChildAt(it)) }
        else -> emptyList()
    }

    @Test fun alActualizar_seVaLoDeCerca_yQuedaLoElegido() {
        val c = RuntimeEnvironment.getApplication()
        val p = c.getSharedPreferences("enlace", Context.MODE_PRIVATE)
        p.edit().clear().putBoolean("prendido", true).putString("codigoCuenta", "ABCDEFGHJK").putString("codigo", "ZZZZZZZZZZ").putString("btConocido", "x").commit()
        Salud.contar(c, "enlace.conexiones", 6614); Salud.contar(c, "voz.acuse.escucho"); Salud.contar(c, "audio.mandados", 3)
        CamionetaAjustes.limpiarLoDeCerca(c); shadowOf(Looper.getMainLooper()).idle()
        assertTrue("los avisos de la camioneta siguen como estaban", CamionetaAjustes.prendido(c))
        assertEquals("ABCDEFGHJK", CamionetaAjustes.codigo(c))
        assertFalse(p.contains("codigo") || p.contains("btConocido"))
        val n = Salud.contadores(c)
        assertFalse(n.keys.any { it.startsWith("enlace.") || it.startsWith("voz.") }); assertEquals(3, n["audio.mandados"])
    }

    @Test fun losAjustes_yaNoHablanDeWifiNiBluetooth() {
        val c = RuntimeEnvironment.getApplication()
        c.getSharedPreferences("sesion", Context.MODE_PRIVATE).edit().clear().putString("refresh", "x").putString("uid", "u").putString("mail", "a@b.c").commit()
        val t = textos(Robolectric.buildActivity(MainActivity::class.java).setup().get().window.decorView)
        assertTrue(t.any { it.contains("Avisos de la camioneta") }); assertTrue(t.any { it.contains("Este teléfono") })
        assertFalse(t.any { x -> listOf("wi-fi", "bluetooth", "Enlace cerca", "Handy cerca").any { x.contains(it, ignoreCase = true) } })
    }

    @Test fun loDeLaHilux_salesinCoordenadasNiTiposRaros() {
        val o = mensajeDeApp("hilux", """{"tipo":"vivo","kmh":82.4,"km":34.2,"lat":-34.9,"lon":-56.1,"Latitud":1,"posicion":"x","objeto":{"a":1}}""", "Note 9", ahora)!!
        assertFalse(o.has("lat")); assertFalse(o.has("lon")); assertFalse(o.has("Latitud")); assertFalse(o.has("posicion"))
        assertFalse(o.has("objeto"))
        assertEquals("hilux", o.getString("app"))
        assertEquals(ahora, o.getLong("t"))
        assertEquals("Note 9", o.getString("de"))
        assertNull(mensajeDeApp("hilux", """{"tipo":"borrar_todo"}""", "x", ahora))
        assertNull(mensajeDeApp("hilux", "no es json", "x", ahora))
    }

    @Test fun loDeLaHilux_noPisaQuienLoManda() {
        val o = mensajeDeApp("hilux", """{"tipo":"evento","de":"otro","t":1,"app":"falsa","v":9}""", "Note 9", ahora)!!
        assertEquals("Note 9", o.getString("de")); assertEquals(ahora, o.getLong("t"))
        assertEquals("hilux", o.getString("app")); assertEquals(VERSION_ENLACE, o.getInt("v"))
    }

    @Test fun elTextoEnVivo() {
        val o = JSONObject().put("app", "hilux").put("kmh", 82.4).put("rpm", 2104.0).put("marcha", 5).put("km", 34.25)
        assertEquals("🚙 82 km/h · 2.100 RPM · 5.ª · 34,3 km", textoVivo(o))
        assertEquals("📡 en vivo", textoVivo(JSONObject()))
    }

    @Test fun laHuella_tieneLaFormaDeLaDeLaHilux() {
        val h = huellaDe(byteArrayOf(1, 2, 3))
        assertEquals(64, h.length)
        assertTrue(h.all { it in "0123456789ABCDEF" })
        assertEquals(64, HUELLA_HILUX.length)
    }

    @Test fun laPuerta_noAtiendeAOtraApp() {
        val p = Robolectric.buildContentProvider(CamionetaProveedor::class.java).create().get()
        assertNull(p.insert(android.net.Uri.parse("content://$AUTORIDAD_ENLACE/mensajes"),
            android.content.ContentValues().apply { put("mensaje", """{"tipo":"evento","texto":"x"}""") }))
        assertNull(p.query(android.net.Uri.parse("content://$AUTORIDAD_ENLACE/mensajes"), null, null, null, null))
    }

    @Test fun elPar_esUnResumenDelCodigo_nuncaElCodigo() {
        val p = parDe("ABCDEFGHJK")
        assertEquals(16, p.length)
        assertEquals(p, parDe("ABCDEFGHJK"))
        assertFalse(p.contains("ABCDE", ignoreCase = true))
        assertFalse(p == parDe("ABCDEFGHJM"))
    }

    @Test fun losDocumentos_tienenSuNombre() {
        assertEquals("e-123", idEnlace(JSONObject().put("tipo", "evento").put("t", 123L)))
        assertEquals("vivo", idEnlace(JSONObject().put("tipo", "vivo")))
        assertEquals("mira", idEnlace(JSONObject().put("tipo", "mira")))
        assertNull("la voz no va por la base", idEnlace(JSONObject().put("tipo", "voz")))
    }

    @Test fun loQueSube_tieneLaFormaDeLaReglaYNingunaCoordenada() {
        val o = mensajeDeApp("hilux", """{"tipo":"evento","titulo":"🚙 Hilux · viaje terminado","texto":"12,3 km","lat":-34.9,"lon":-56.1}""", "Note 9", 1_800_000_000_000L)!!
        val c = cuerpoEnlace(BASE_DOCS, "0123456789abcdef", "uidX", o)!!
        val w = c.getJSONArray("writes").getJSONObject(0)
        val campos = w.getJSONObject("update").getJSONObject("fields").keys().asSequence().toSet() + "creadoEn"
        assertTrue("campos que la regla no deja: ${campos - CAMPOS_ENLACE.toSet()}", CAMPOS_ENLACE.containsAll(campos))
        assertFalse(c.toString().contains("-34.9")); assertFalse(c.toString().contains("lat"))
        assertTrue(w.getJSONObject("update").getString("name").endsWith("/enlace/0123456789abcdef/cosas/e-1800000000000"))
        assertFalse("un evento no pisa", w.getJSONObject("currentDocument").getBoolean("exists"))
        assertEquals("uidX", w.getJSONObject("update").getJSONObject("fields").getJSONObject("de").getString("stringValue"))
        assertEquals("Note 9", w.getJSONObject("update").getJSONObject("fields").getJSONObject("dispositivo").getString("stringValue"))
        // El vivo se pisa.
        val v = cuerpoEnlace(BASE_DOCS, "0123456789abcdef", "uidX", JSONObject().put("tipo", "vivo").put("t", 5L).put("kmh", 82.4).put("rpm", 2100).put("de", "Note 9"))!!
        assertFalse(v.getJSONArray("writes").getJSONObject(0).has("currentDocument"))
        assertNull(cuerpoEnlace(BASE_DOCS, "0123456789abcdef", "uidX", JSONObject().put("tipo", "voz").put("t", 5L)))
    }

    @Test fun laFormaDeLaRegla_esLaMisma_siTiemposEstaAlLado() {
        val r = java.io.File("../../tiempos/firestore.rules")
        if (!r.exists()) return
        val texto = r.readText()
        val esperado = "hasOnly([" + CAMPOS_ENLACE.joinToString(", ") { "'$it'" } + "])"
        assertTrue("la regla v21 de Tiempos y CAMPOS_ENLACE dicen lo mismo", texto.contains(esperado))
        assertTrue(texto.contains("match /$COLECCION_ENLACE/{par}/$SUBCOLECCION_ENLACE/{id}"))
    }

    @Test fun loQueBaja_vuelveComoMensajeDelEnlace() {
        val doc = JSONObject().put("name", "x/enlace/p/cosas/e-77").put("fields", JSONObject()
            .put("de", JSONObject().put("stringValue", "uidX")).put("dispositivo", JSONObject().put("stringValue", "Note 9"))
            .put("tipo", JSONObject().put("stringValue", "evento")).put("t", JSONObject().put("integerValue", "77"))
            .put("titulo", JSONObject().put("stringValue", "🚙 Hilux")).put("kmh", JSONObject().put("doubleValue", 81.5)))
        val o = enlaceDeConsulta(JSONArray().put(JSONObject().put("document", doc)).put(JSONObject().put("readTime", "x")))
        assertEquals(1, o.size)
        assertEquals("Note 9", o[0].getString("de")); assertEquals("uidX", o[0].getString("uid"))
        assertEquals(77L, o[0].getLong("t")); assertEquals("e-77", o[0].getString("id")); assertEquals("internet", o[0].getString("por"))
        assertEquals(81.5, o[0].getDouble("kmh"), 0.001)
    }

    @Test fun seMuestraSoloLoNuevoDeOtroTelefono() {
        val e = JSONObject().put("tipo", "evento").put("t", 100L).put("de", "Note 9")
        assertTrue(esParaMostrar(e, "Redmi 15", 50L))
        assertFalse("lo mío no", esParaMostrar(e, "Note 9", 50L))
        assertFalse("lo ya visto no", esParaMostrar(e, "Redmi 15", 100L))
        assertFalse("un vivo no suena", esParaMostrar(JSONObject().put("tipo", "vivo").put("t", 100L).put("de", "Note 9"), "Redmi 15", 50L))
    }

    @Test fun alguienMira_soloConUnaMiraReciente() {
        val m = JSONObject().put("tipo", "mira").put("t", 1_000_000L).put("de", "Redmi 15")
        assertTrue(alguienMira(m, "Note 9", 1_000_000L + 60_000L))
        assertFalse(alguienMira(m, "Note 9", 1_000_000L + MIRA_VALE_MS + 1))
        assertFalse("mi propia mira no cuenta", alguienMira(m, "Redmi 15", 1_000_000L))
        assertFalse(alguienMira(null, "Note 9", 1L))
    }

    @Test fun laConsulta_esPorT_sinIndiceCompuesto() {
        val q = consultaEnlace(42L).getJSONObject("structuredQuery")
        assertEquals(SUBCOLECCION_ENLACE, q.getJSONArray("from").getJSONObject(0).getString("collectionId"))
        val f = q.getJSONObject("where").getJSONObject("fieldFilter")
        assertEquals("t", f.getJSONObject("field").getString("fieldPath")); assertEquals("GREATER_THAN", f.getString("op"))
        assertEquals("LESS_THAN", consultaEnlace(0, 9L).getJSONObject("structuredQuery").getJSONObject("where").getJSONObject("fieldFilter").getString("op"))
    }

    @Test fun enVivo_abre() {
        val c = Robolectric.buildActivity(EnVivoActivity::class.java).setup()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(c.get().isFinishing)
        c.destroy()
    }

    @Test fun laLlave_saleDeLaCuenta_yNoSePisa() {
        val w = cuerpoLlaveFamilia("projects/p/databases/(default)/documents", "yo", "ABCDEFGHJK").getJSONArray("writes").getJSONObject(0)
        assertTrue(w.getJSONObject("update").getString("name").endsWith("/enlace_llave/familia"))
        assertFalse("nunca pisa la que ya está", w.getJSONObject("currentDocument").getBoolean("exists"))
        val f = w.getJSONObject("update").getJSONObject("fields")
        assertEquals(setOf("codigo", "creadoPor"), f.keys().asSequence().toSet())
        assertEquals("ABCDEFGHJK", codigoDeLlave(JSONArray().put(JSONObject().put("found", JSONObject().put("fields",
            JSONObject().put("codigo", JSONObject().put("stringValue", "ABCDEFGHJK")))))))
        assertNull(codigoDeLlave(JSONArray().put(JSONObject().put("missing", "x"))))
        assertNull("un código sin forma no se usa", codigoDeLlave(JSONArray().put(JSONObject().put("found", JSONObject().put("fields",
            JSONObject().put("codigo", JSONObject().put("stringValue", "0000")))))))
        // La regla v22 de Tiempos, si está al lado: el mismo alfabeto que codigoNuevo.
        val r = java.io.File("../../tiempos/firestore.rules")
        if (r.exists()) assertTrue(r.readText().contains("codigo.matches('[A-HJ-NP-Z2-9]{10}')"))
        repeat(20) { assertTrue(Regex("[A-HJ-NP-Z2-9]{10}").matches(codigoNuevo())) }
    }
}
