package com.maurogasta.pizarra

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.concurrent.thread

// ─────────────────────────────────────────────────────────────────────────────
// Compartir.kt — «Compartir → Pizarra»: mandar lo que sea a otro teléfono.
// Sello: pizarra-73
//
// Mauro, 27-oct-2026 (general:C5): «si yo estoy ante una imagen o un archivo o
// algo que estoy viendo en otra aplicación y toco compartir, quiero que
// aparezca la pizarra para podérselo enviar a alguno de los otros teléfonos de
// forma directa». Y eligió la opción 1: sin un «drive» propio.
//
// ── CÓMO VIAJA ───────────────────────────────────────────────────────────────
// · Un ARCHIVO (foto, video, documento): por la charla, como el clip
//   (`Archivos.mandar`): la base de Timón, hasta unos 6 MB, la foto achicada, y
//   se borra a los 7 días. Hasta pizarra-107 iba también directo, por el wi-fi o
//   el Bluetooth, a un teléfono cercano; se sacó el 30-dic-2026.
// · Un TEXTO o un link: por la charla.
//
// ── CUPO ─────────────────────────────────────────────────────────────────────
// Lo de `Archivos.kt` (1 escritura por parte, 1 lectura por parte al abrir; se
// va a los 7 días). No hay regla nueva.
//
// La bitácora dice cuánto y de qué tipo, nunca el nombre ni el texto.
// ─────────────────────────────────────────────────────────────────────────────

/** Lo más grande que se manda: lo que entra en la charla. */
const val LEJOS_MAXIMO = PARTE_MAX.toLong() * PARTES_MAX

/** Lo que se va a mandar, dicho en una línea. */
fun resumenCompartido(nombres: List<Pair<String, Long>>, texto: String): String = when {
    nombres.size == 1 -> "📎 ${nombres[0].first} (${tamTexto(nombres[0].second)})"
    nombres.size > 1 -> "📎 ${nombres.size} archivos (${tamTexto(nombres.sumOf { it.second })})"
    texto.isNotBlank() -> "📝 " + texto.take(160) + if (texto.length > 160) "…" else ""
    else -> "Nada para mandar"
}

/** La ventanita que aparece en «Compartir»: qué se manda y a qué teléfono. */
/** pizarra-81: «Llevar a Tiempos» sólo para lo que Tiempos sabe recibir: UNA foto (la factura) o un texto (la pregunta).
    pizarra-87 (30-nov-2026, Mauro: «era una copia de pantalla, pero podría ser un PDF perfectamente»): también UN PDF,
    del que se lleva la primera página como imagen (Imagenes.primeraPaginaDePdf). */
fun puedeIrATiempos(archivos: Int, tipo: String, texto: String): Boolean =
    if (archivos == 0) texto.isNotBlank() else archivos == 1 && (tipo.startsWith("image/") || tipo == "application/pdf")

/** pizarra-100: hasta tres imágenes (o un PDF), o un texto, pueden ser una observación para Claude. */
fun puedeSerObservacion(archivos: Int, tipo: String, texto: String): Boolean =
    if (archivos == 0) texto.isNotBlank() else (archivos <= 3 && tipo.startsWith("image/")) || (archivos == 1 && tipo == "application/pdf")

class EnviarActivity : Activity() {
    private val uris = mutableListOf<Uri>()
    private val info = mutableListOf<Pair<String, Long>>()
    private var texto = ""
    private lateinit var dice: TextView
    private lateinit var lista: LinearLayout
    @Volatile private var mandando = false
    @Volatile private var subiendo = false
    private var botonTiempos: Button? = null
    private var botonObservacion: Button? = null

    override fun onCreate(estado: Bundle?) {
        super.onCreate(estado)
        leerIntent(intent)
        val d = resources.displayMetrics.density
        val caja = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding((20 * d).toInt(), (18 * d).toInt(), (20 * d).toInt(), (12 * d).toInt()) }
        caja.addView(TextView(this).apply { text = "📤 Mandar a…"; textSize = 18f; setTypeface(typeface, android.graphics.Typeface.BOLD) })
        caja.addView(TextView(this).apply { textSize = 14f; setPadding(0, (6 * d).toInt(), 0, (6 * d).toInt()); text = resumenCompartido(info, texto) })
        dice = TextView(this).apply { textSize = 13f; setTextColor(Color.parseColor("#E8D3A2")) }
        lista = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        caja.addView(ScrollView(this).apply { addView(lista) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        caja.addView(dice)
        // pizarra-81: la única entrada de «Compartir». Una foto o un texto también puede ir a Tiempos.
        if (puedeIrATiempos(uris.size, tipoCompartido(), texto)) caja.addView(Button(this).apply {
            text = "📅 Llevar a Timón (factura o pregunta)"; isAllCaps = false
            setOnClickListener { llevarATiempos() }
            botonTiempos = this
        })
        // pizarra-100 (Mauro, 26-dic-2026): lo que se ve en cualquier app se manda al chat que la trabaja, con la captura.
        if (puedeSerObservacion(uris.size, tipoCompartido(), texto)) caja.addView(Button(this).apply {
            text = "💬 Observación para Claude"; isAllCaps = false
            setOnClickListener { subirYAbrirLaObservacion() }
            botonObservacion = this
        })
        caja.addView(Button(this).apply { text = "Cancelar"; setOnClickListener { finish() } })
        setContentView(caja)
        window.setLayout((resources.displayMetrics.widthPixels * 0.92).toInt(), (resources.displayMetrics.heightPixels * 0.7).toInt())
        pintarDestinos()
    }

    private fun leerIntent(i: Intent?) {
        if (i == null) return
        if (i.action == Intent.ACTION_SEND) {
            val u = if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else @Suppress("DEPRECATION") (i.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri)
            if (u != null) uris.add(u)
        } else if (i.action == Intent.ACTION_SEND_MULTIPLE) {
            val l = if (Build.VERSION.SDK_INT >= 33) i.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else @Suppress("DEPRECATION") i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
            l?.let { uris.addAll(it.take(20)) }
        }
        texto = textoCompartido(i.getStringExtra(Intent.EXTRA_SUBJECT), i.getStringExtra(Intent.EXTRA_TEXT))
        for (u in uris) info.add(datosDe(u))
    }

    /** El tipo de lo compartido: el del aviso, o —si no vino— el que dice quien lo guarda. */
    private fun tipoCompartido(): String {
        val t = intent?.type.orEmpty()
        if (uris.size == 1 && (t.isEmpty() || t.endsWith("/*"))) return try { contentResolver.getType(uris[0]).orEmpty().ifEmpty { t } } catch (e: Throwable) { t }
        return t
    }

    /**
     * pizarra-87: «Llevar a Timón» con una FOTO o un PDF es UN toque: se sube acá y se abre el gasto en Timón con la foto ya
     * leída. Antes pasaba por la pantalla de Ajustes y pedía un segundo toque («✨ Seguir en Timón»): quien no lo tocaba
     * veía abrirse la app, como si nada, y la factura no llegaba nunca (30-nov-2026, la de Flor). Un texto sigue por MainActivity.
     */
    private fun llevarATiempos() {
        val u = uris.firstOrNull()
        if (u != null) { subirYAbrirElGasto(u); return }
        llevarTextoATiempos()
    }

    private fun subirYAbrirElGasto(u: Uri) {
        if (subiendo || mandando) return
        val n = Nube(this)
        if (!n.conSesion || !n.esTiempos) { dice.text = "Primero entrá con tu cuenta de Timón (abrí la app) y volvé a compartir."; return }
        subiendo = true
        botonTiempos?.isEnabled = false
        lista.removeAllViews()
        dice.text = "Subiendo la factura…"
        val app = applicationContext
        thread {
            val r = try { Result.success(Imagenes.subir(app, u)) } catch (e: Throwable) { Result.failure(e) }
            runOnUiThread {
                subiendo = false
                r.fold({ url ->
                    Bitacora.anotar(app, "compartir: factura subida, se abre el gasto")
                    try {
                        // NEW_TASK: la app de Timón es una sola; si ya estaba abierta, se le entrega la dirección (onNewIntent).
                        startActivity(Intent(this, TiemposActivity::class.java).putExtra(EXTRA_URL, urlGasto(url))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                        finish()
                    } catch (e: Throwable) {
                        Bitacora.anotar(app, "compartir: no abrió Timón (${e.javaClass.simpleName})")
                        botonTiempos?.isEnabled = true; dice.text = "La factura subió, pero no pude abrir Timón. Abrilo a mano."; pintarDestinos()
                    }
                }, { e ->
                    Bitacora.anotar(app, "compartir: la factura no subió (${e.message})")
                    botonTiempos?.isEnabled = true
                    dice.text = "No pude subir la factura: ${e.message ?: "error"}. Probá de nuevo."
                    pintarDestinos()
                })
            }
        }
    }

    /** Sube las capturas y abre Timón en la observación, con ellas puestas: ahí se elige de qué aplicación es, se escribe y se manda. */
    private fun subirYAbrirLaObservacion() {
        if (subiendo || mandando) return
        val n = Nube(this)
        if (!n.conSesion || !n.esTiempos) { dice.text = "Primero entrá con tu cuenta de Timón (abrí la app) y volvé a compartir."; return }
        subiendo = true
        botonTiempos?.isEnabled = false; botonObservacion?.isEnabled = false
        lista.removeAllViews()
        dice.text = if (uris.isEmpty()) "Abriendo Timón…" else "Subiendo la imagen…"
        val app = applicationContext
        val us = uris.toList()
        thread {
            val r = try { Result.success(us.map { Imagenes.subir(app, it) }) } catch (e: Throwable) { Result.failure(e) }
            runOnUiThread {
                subiendo = false
                val error = r.exceptionOrNull() ?: try {
                    startActivity(Intent(this, TiemposActivity::class.java).putExtra(EXTRA_URL, urlObservar(r.getOrThrow(), texto))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                    Bitacora.anotar(app, "compartir: observación con ${us.size} imagen(es)")
                    finish(); null
                } catch (e: Throwable) { e }
                if (error != null) {
                    Bitacora.anotar(app, "compartir: la observación no salió (${error.javaClass.simpleName})")
                    botonTiempos?.isEnabled = true; botonObservacion?.isEnabled = true
                    dice.text = "No pude abrir la observación: ${error.message ?: "error"}. Probá de nuevo."
                    pintarDestinos()
                }
            }
        }
    }

    /** Lo mismo que hacía «Agendar en Tiempos»: MainActivity lo recibe como siempre, ahora por un intent explícito (sólo un texto). */
    private fun llevarTextoATiempos() {
        val i = Intent(this, MainActivity::class.java).setAction(Intent.ACTION_SEND).setType(intent?.type ?: "text/plain")
        if (texto.isNotBlank()) i.putExtra(Intent.EXTRA_TEXT, texto)
        uris.firstOrNull()?.let { i.putExtra(Intent.EXTRA_STREAM, it); i.clipData = android.content.ClipData.newRawUri("", it)
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        try { startActivity(i) } catch (e: Throwable) { Bitacora.anotar(this, "compartir: no abrió Tiempos (${e.javaClass.simpleName})") }
        finish()
    }

    private fun datosDe(u: Uri): Pair<String, Long> = try {
        contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
            if (it.moveToFirst()) (it.getString(0) ?: "archivo") to (if (it.isNull(1)) -1L else it.getLong(1)) else null
        } ?: ("archivo" to -1L)
    } catch (e: Throwable) { "archivo" to -1L }

    private fun pintarDestinos() {
        lista.removeAllViews()
        val n = Nube(this)
        val conSesion = n.conSesion && n.esTiempos
        val cs = if (conSesion) Charla.charlas(this) else emptyList()
        if (cs.isEmpty()) { dice.text = "Para mandarlo a otro teléfono, entrá primero con tu cuenta de Timón."; return }
        for (x in cs) lista.addView(Button(this).apply {
            text = x.nombre; isAllCaps = false; gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
            setOnClickListener { mandar(x) }
        })
    }

    private fun mandar(d: Conversacion) {
        if (mandando) return
        mandando = true
        lista.removeAllViews()
        dice.text = "Mandando…"
        val app = applicationContext
        thread {
            val error = try {
                for (u in uris) {
                    val tam = info[uris.indexOf(u)].second
                    if (tam > LEJOS_MAXIMO && !esImagen(contentResolver.getType(u) ?: "")) throw ErrorNube("Es muy grande (hasta ${tamTexto(LEJOS_MAXIMO)}).")
                    var err: String? = null
                    val listo = java.util.concurrent.CountDownLatch(1)
                    Archivos.mandar(app, u, d.clave) { e -> err = e; listo.countDown() }
                    listo.await()
                    err?.let { throw ErrorNube(it) }
                }
                if (texto.isNotBlank()) Nube(app).mandarMensaje(texto, nombreDelTelefono(app), d.clave)
                Bitacora.anotar(app, "compartir: ${uris.size} archivo(s)${if (texto.isNotBlank()) " y un texto" else ""}")
                null
            } catch (e: Throwable) { e.message ?: e.javaClass.simpleName }
            runOnUiThread {
                mandando = false
                if (error == null) { dice.text = "✔ Mandado."; lista.postDelayed({ finish() }, 1_200) }
                else { dice.text = "No salió: $error"; pintarDestinos() }
            }
        }
    }
}
