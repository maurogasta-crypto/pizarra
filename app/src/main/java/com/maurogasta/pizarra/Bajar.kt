package com.maurogasta.pizarra

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowInsets
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

// ─────────────────────────────────────────────────────────────────────────────
// Bajar.kt — instalar una app del ecosistema que falta en este teléfono. Sello: pizarra-93
//
// Mauro, 23-dic-2026: «Que brinde el link de descarga a las apks que falte
// instalar». Se llega tocando una app apagada de «Mis apps» o desde los ajustes.
// Instala con la misma cuenta que el botón «Actualizar» (Actualizar.instalar) o
// da el link, para abrirlo o mandarlo a otro teléfono. Android siempre pide
// confirmar. Sólo ofrece lo de APPS_ECO: nunca un link que venga de afuera.
// ─────────────────────────────────────────────────────────────────────────────

/** Las que faltan en este teléfono, en el orden de siempre. */
fun appsQueFaltan(c: Context): List<AppEco> = AppsWidget.celdas(c).filter { !it.instalada }.map { it.app }

/** Lo que se manda al compartir. */
fun textoParaCompartir(a: AppEco): String = "${a.nombre}, para instalar en Android:\n${a.enlace}"

class BajarActivity : Activity() {
    private lateinit var raiz: LinearLayout
    private var elegida = ""
    private var bajando = false

    override fun onCreate(estado: Bundle?) {
        super.onCreate(estado)
        elegida = intent.getStringExtra("app").orEmpty()
        raiz = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.parseColor("#14181C")); setPadding(dp(20), dp(20), dp(20), dp(20)) }
        val vista = ScrollView(this).apply { setBackgroundColor(Color.parseColor("#14181C")); isFillViewport = true; addView(raiz) }
        if (Build.VERSION.SDK_INT >= 30) vista.setOnApplyWindowInsetsListener { v, ins ->
            val m = ins.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            v.setPadding(m.left, m.top, m.right, m.bottom); ins
        }
        setContentView(vista)
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); if (!bajando) elegida = i.getStringExtra("app").orEmpty() }

    /** Al volver de instalar una, la lista ya no la muestra. */
    override fun onResume() { super.onResume(); if (!bajando) pintar() }

    private fun pintar() {
        raiz.removeAllViews()
        val faltan = appsQueFaltan(this)
        val a = faltan.firstOrNull { it.id == elegida } ?: faltan.firstOrNull()
        if (a == null) {
            raiz.addView(texto("Ya tenés todas", 24f, "#FFFFFF"))
            raiz.addView(texto("No falta ninguna app en este teléfono.", 16f, "#C8CDD3"))
            raiz.addView(boton("Cerrar") { finish() })
            return
        }
        raiz.addView(texto("${a.emoji} Instalar ${a.nombre}", 24f, "#FFFFFF"))
        val estado = texto("Es nuestra, no viene de Play Store: Android te va a pedir que confirmes.", 16f, "#C8CDD3")
        raiz.addView(estado)
        raiz.addView(boton("Instalar") {
            if (!bajando) {
                bajando = packageManager.canRequestPackageInstalls()
                Actualizar.instalar(this, a.enlace, a.nombre) { t -> estado.text = t; if (!t.startsWith("Bajando")) bajando = false }
            }
        })
        raiz.addView(boton("Abrir el link en el navegador") { abrir(Intent(Intent.ACTION_VIEW, Uri.parse(a.enlace)), estado) })
        raiz.addView(boton("Compartir el link") {
            abrir(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, textoParaCompartir(a)), "Compartir el link"), estado) })
        raiz.addView(texto(a.enlace, 13f, "#9AA3AB").apply { setTextIsSelectable(true) })
        val otras = faltan.filter { it.id != a.id }
        if (otras.isEmpty()) return
        raiz.addView(texto("También faltan", 18f, "#EAD9A0").apply { setPadding(0, dp(20), 0, dp(4)) })
        for (o in otras) raiz.addView(boton("${o.emoji} ${o.nombre}") { if (!bajando) { elegida = o.id; pintar() } })
    }

    private fun abrir(i: Intent, estado: TextView) { try { startActivity(i) } catch (e: Throwable) { estado.text = "No hay con qué abrirlo en este teléfono." } }
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun texto(t: String, tam: Float, color: String) = TextView(this).apply { text = t; textSize = tam; setTextColor(Color.parseColor(color)); setPadding(0, dp(6), 0, dp(6)) }
    private fun boton(t: String, alTocar: () -> Unit) = Button(this).apply { text = t; isAllCaps = false; textSize = 16f; minHeight = dp(52); setOnClickListener { alTocar() } }
}
