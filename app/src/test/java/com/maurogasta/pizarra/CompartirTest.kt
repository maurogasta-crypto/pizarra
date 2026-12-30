package com.maurogasta.pizarra

import android.content.Intent
import android.net.Uri
import android.os.Looper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

// pizarra-73, general:C5: «Compartir → Mandar a otro teléfono».
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CompartirTest {
    @Test fun elResumen() {
        assertEquals("📎 a.pdf (2 KB)", resumenCompartido(listOf("a.pdf" to 2048L), ""))
        assertTrue(resumenCompartido(listOf("a" to 1L, "b" to 1L), "").startsWith("📎 2 archivos"))
        assertEquals("📝 hola", resumenCompartido(emptyList(), "hola"))
    }

    @Test fun laVentana_abreConUnArchivoCompartido() {
        val i = Intent(Intent.ACTION_SEND).setType("application/pdf").putExtra(Intent.EXTRA_STREAM, Uri.parse("content://x/y.pdf"))
        val a = Robolectric.buildActivity(EnviarActivity::class.java, i).setup().get()
        shadowOf(Looper.getMainLooper()).idle()
        fun textos(v: android.view.View): List<String> = when (v) {
            is android.widget.TextView -> listOf(v.text.toString())
            is android.view.ViewGroup -> (0 until v.childCount).flatMap { textos(v.getChildAt(it)) }
            else -> emptyList()
        }
        assertTrue(textos(a.window.decorView).any { it.contains("Mandar a…") })
        // pizarra-87: un PDF (una factura) también va a Timón: se lleva su primera página.
        assertTrue(textos(a.window.decorView).any { it.contains("Llevar a Timón") })
        assertFalse(a.isFinishing)
    }

    @Test fun elManifiesto_ofreceLaPizarraParaCualquierCosa() {
        val m = listOf("src/main/AndroidManifest.xml", "app/src/main/AndroidManifest.xml").map { File(it) }.first { it.exists() }.readText()
        val b = m.substring(m.indexOf("android:name=\".EnviarActivity\""), m.indexOf("</activity>", m.indexOf("android:name=\".EnviarActivity\"")))
        assertTrue(b.contains("android.intent.action.SEND\""))
        assertTrue(b.contains("android.intent.action.SEND_MULTIPLE"))
        assertTrue(b.contains("android:mimeType=\"*/*\""))
        // pizarra-81: es la ÚNICA entrada de «Compartir»: ninguna otra pantalla escucha SEND.
        assertEquals(1, Regex("android.intent.action.SEND\"").findAll(m).count())
        assertFalse(m.contains("Agendar en Tiempos") || m.contains("Agendar en Timón"))
    }

    @Test fun aTiempos_soloUnaFotoUnPdfOUnTexto() {
        assertTrue(puedeIrATiempos(1, "image/jpeg", ""))
        assertTrue(puedeIrATiempos(0, "text/plain", "¿qué día tengo odontólogo?"))
        assertFalse(puedeIrATiempos(2, "image/*", ""))
        assertTrue("pizarra-87: un PDF también", puedeIrATiempos(1, "application/pdf", ""))
        assertFalse("pero no dos", puedeIrATiempos(2, "application/pdf", ""))
        assertFalse("ni cualquier archivo", puedeIrATiempos(1, "application/zip", ""))
        assertFalse(puedeIrATiempos(0, "text/plain", "  "))
    }

    /** pizarra-100: la captura de cualquier app puede ser una observación para Claude, y el botón está a la vista. */
    @Test fun unaObservacion_hastaTresImagenes_yElBoton() {
        assertTrue(puedeSerObservacion(1, "image/png", "")); assertTrue(puedeSerObservacion(3, "image/*", "")); assertFalse(puedeSerObservacion(4, "image/*", ""))
        assertTrue(puedeSerObservacion(1, "application/pdf", "")); assertFalse(puedeSerObservacion(1, "video/mp4", "")); assertFalse(puedeSerObservacion(0, "text/plain", " "))
        val n = "https://res.cloudinary.com/dnwfu8ffn/image/upload/v1/a.jpg"; val c = java.net.URLEncoder.encode(n, "UTF-8")
        assertEquals(TIEMPOS_URL + "?observar=1&imagen=$c&imagen=$c&texto=No+abre", urlObservar(listOf(n, "https://evil.example/a.jpg", n), " No abre "))
        assertTrue(esDeTiempos(urlObservar(emptyList())))
        val i = Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, Uri.parse("content://x/f.png"))
        val a = Robolectric.buildActivity(EnviarActivity::class.java, i).setup().get()
        shadowOf(Looper.getMainLooper()).idle()
        val vistas = ArrayList<android.view.View>(); a.window.decorView.findViewsWithText(vistas, "Observación para Claude", android.view.View.FIND_VIEWS_WITH_TEXT)
        assertEquals(1, vistas.size); vistas[0].performClick(); shadowOf(Looper.getMainLooper()).idle()
        assertNull("sin cuenta no abre nada", shadowOf(a).nextStartedActivity)
    }

    @Test fun unPdf_seReconocePorComoEmpieza_noPorElNombre() {
        assertTrue(Imagenes.esPdf("%PDF-1.7".toByteArray()))
        assertFalse(Imagenes.esPdf(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())))   // un JPEG
        assertFalse(Imagenes.esPdf("%PD".toByteArray()))
        assertFalse(Imagenes.esPdf(ByteArray(0)))
    }

    /** pizarra-87: con una foto, «Llevar a Timón» es UN toque: sube y abre el gasto; no pasa por la pantalla de Ajustes. */
    @Test fun llevarUnaFoto_noPasaPorAjustes_yDiceQueSubeOQueFalla() {
        val i = Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, Uri.parse("content://x/f.jpg"))
        val a = Robolectric.buildActivity(EnviarActivity::class.java, i).setup().get()
        shadowOf(Looper.getMainLooper()).idle()
        fun botones(v: android.view.View): List<android.widget.Button> = when (v) {
            is android.widget.Button -> listOf(v)
            is android.view.ViewGroup -> (0 until v.childCount).flatMap { botones(v.getChildAt(it)) }
            else -> emptyList()
        }
        fun textos(v: android.view.View): List<String> = when (v) {
            is android.widget.TextView -> listOf(v.text.toString())
            is android.view.ViewGroup -> (0 until v.childCount).flatMap { textos(v.getChildAt(it)) }
            else -> emptyList()
        }
        // Sin cuenta de Timón en este teléfono: lo dice, no se queda mudo.
        botones(a.window.decorView).first { it.text.toString().contains("Llevar a Timón") }.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(textos(a.window.decorView).any { it.contains("entrá con tu cuenta de Timón") })
        val siguiente = shadowOf(a).nextStartedActivity
        assertNull("sin cuenta no abre nada", siguiente)
    }

    @Test fun elCodigo_noVuelveAPasarPorAjustesParaUnaFoto() {
        val f = File("app/src/main/java/com/maurogasta/pizarra/Compartir.kt").takeIf { it.exists() } ?: File("src/main/java/com/maurogasta/pizarra/Compartir.kt")
        val s = f.readText()
        val cuerpo = s.substring(s.indexOf("private fun llevarATiempos()"), s.indexOf("private fun subirYAbrirElGasto"))
        assertTrue("con un archivo sube y abre el gasto acá", cuerpo.contains("subirYAbrirElGasto(u)"))
        assertFalse("y no manda al archivo a MainActivity", cuerpo.contains("MainActivity"))
        val sube = s.substring(s.indexOf("private fun subirYAbrirElGasto"), s.indexOf("private fun llevarTextoATiempos"))
        assertTrue(sube.contains("urlGasto(url)") && sube.contains("TiemposActivity"))
        assertTrue("Timón es UNA sola app: NEW_TASK", sube.contains("FLAG_ACTIVITY_NEW_TASK"))
    }

    @Test fun variasFotos_seMandanYNoOfreceTiempos() {
        val i = Intent(Intent.ACTION_SEND_MULTIPLE).setType("image/*")
            .putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(Uri.parse("content://x/a.jpg"), Uri.parse("content://x/b.jpg")))
        val a = Robolectric.buildActivity(EnviarActivity::class.java, i).setup().get()
        shadowOf(Looper.getMainLooper()).idle()
        fun textos(v: android.view.View): List<String> = when (v) {
            is android.widget.TextView -> listOf(v.text.toString())
            is android.view.ViewGroup -> (0 until v.childCount).flatMap { textos(v.getChildAt(it)) }
            else -> emptyList()
        }
        assertTrue(textos(a.window.decorView).any { it.contains("2 archivos") })
        assertFalse(textos(a.window.decorView).any { it.contains("Llevar a Timón") })
    }

    @Test fun unaFoto_ofreceLlevarlaATiempos() {
        val i = Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, Uri.parse("content://x/f.jpg"))
        val a = Robolectric.buildActivity(EnviarActivity::class.java, i).setup().get()
        shadowOf(Looper.getMainLooper()).idle()
        fun textos(v: android.view.View): List<String> = when (v) {
            is android.widget.TextView -> listOf(v.text.toString())
            is android.view.ViewGroup -> (0 until v.childCount).flatMap { textos(v.getChildAt(it)) }
            else -> emptyList()
        }
        assertTrue(textos(a.window.decorView).any { it.contains("Llevar a Timón") })
    }
}
