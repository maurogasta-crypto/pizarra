package com.maurogasta.pizarra

import android.Manifest
import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

// ─────────────────────────────────────────────────────────────────────────────
// Radio.kt — El botón del handy de una conversación. Sello: pizarra-108
//
// Mantener apretado, hablar y soltar: va por internet como un mensaje de voz con
// `handy: true` (reglas v22), despierta al otro teléfono y suena solo al llegar.
// Queda en la charla (y Claude lo escucha), como cualquier audio.
// Hasta pizarra-107 había además un camino «en vivo», por el wi-fi o el
// Bluetooth; se sacó el 30-dic-2026 a pedido de Mauro (ver Camioneta.kt).
// ─────────────────────────────────────────────────────────────────────────────

/** Graba mientras se aprieta y manda al soltar. [dice] recibe lo que pasa, en palabras, para mostrar al lado del botón. */
object Pulsador {
    @Volatile var hablando = false; private set
    private var grabador: Grabador? = null
    private var para = ""

    /** Devuelve false si falta el permiso del micrófono (lo pide quien llama). */
    fun apretar(c: Context, clave: String, dice: (String) -> Unit): Boolean {
        if (!Handy.tienePermiso(c)) return false
        if (hablando) return true
        para = clave
        val n = Nube(c)
        if (!n.conSesion || !n.esTiempos) { dice("Primero entrá con tu cuenta de Timón."); return true }
        try { grabador = Grabador(c).also { it.empezar { } }; hablando = true }
        catch (e: Throwable) { grabador = null; dice("No se pudo grabar.") }
        return true
    }

    fun soltar(c: Context, cancelar: Boolean, dice: (String) -> Unit) {
        hablando = false
        val g = grabador ?: return
        grabador = null
        val r = if (cancelar) { g.cancelar(); null } else g.terminar()
        if (r == null) dice(if (cancelar) "Cortado: no se mandó." else "Muy corto: no se mandó.")
        else {
            dice("Mandando…")
            Handy.mandar(c, r.first, r.second, g.tipo, para, handy = true) { err -> dice(err ?: "✓ Mandado: le suena al llegar.") }
        }
    }
}

/** El handy: el botón grande que se mantiene apretado. Se entra por «Hablar con el handy» de una conversación (extra «clave»). */
class RadioActivity : Activity() {
    private lateinit var dice: TextView
    private var clave = ""
    private var nombre = ""
    private var paso = ""      // qué pasó con lo último que se dijo

    override fun onCreate(estado: Bundle?) {
        super.onCreate(estado)
        clave = claveAlDia(intent.getStringExtra("clave").orEmpty()); nombre = intent.getStringExtra("nombre").orEmpty()
        if (clave.isEmpty()) { finish(); return }
        val d = resources.displayMetrics.density
        val caja = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding((20 * d).toInt(), (18 * d).toInt(), (20 * d).toInt(), (12 * d).toInt()) }
        caja.addView(TextView(this).apply { text = "Handy con $nombre"; textSize = 18f; setTypeface(typeface, android.graphics.Typeface.BOLD) })
        caja.addView(TextView(this).apply {
            textSize = 13f; setTextColor(Color.parseColor("#8A8F98"))
            text = "Mantené apretado y hablá: apenas soltás le suena solo, sin que toque nada. Va por internet y queda en la conversación. Con su teléfono en silencio no suena."
        })
        dice = TextView(this).apply { textSize = 15f; gravity = Gravity.CENTER; setPadding(0, (12 * d).toInt(), 0, (12 * d).toInt()) }
        caja.addView(dice)
        val boton = Button(this).apply {
            text = "Mantené apretado para hablar"; isAllCaps = false; textSize = 18f
            minHeight = (120 * d).toInt()
            setOnTouchListener { v, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { empezar(); true }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { soltar(e.actionMasked == MotionEvent.ACTION_CANCEL); v.performClick(); true }
                    else -> false
                }
            }
            setOnClickListener { }
        }
        caja.addView(boton)
        caja.addView(Button(this).apply { text = "Cerrar"; setOnClickListener { finish() } })
        setContentView(caja)
        window.setLayout((resources.displayMetrics.widthPixels * 0.92).toInt(), WindowManager.LayoutParams.WRAP_CONTENT)
        tic()
    }

    private fun soltar(cancelar: Boolean) {
        if (Pulsador.hablando) Pulsador.soltar(this, cancelar) { t -> runOnUiThread { paso = t; tic() } }
    }

    private fun tic() {
        dice.text = when { Pulsador.hablando -> "🔴 Hablando… soltá para mandar"; paso.isNotEmpty() -> paso; else -> "Va por internet" }
    }

    private fun empezar() {
        paso = ""
        if (!Pulsador.apretar(this, clave) { t -> paso = t }) requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 71)
        tic()
    }

    override fun onPause() { soltar(true); super.onPause() }
    override fun onDestroy() { soltar(true); super.onDestroy() }
}
