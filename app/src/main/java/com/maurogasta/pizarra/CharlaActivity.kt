package com.maurogasta.pizarra

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.time.LocalDate
import kotlin.concurrent.thread

// ─────────────────────────────────────────────────────────────────────────────
// CharlaActivity.kt — Los mensajes, en pantalla entera. Sello: pizarra-94
//
// Hasta pizarra-93 era una ventana con todo a la vista: en qué teléfono estás,
// un permiso, una pestaña por aparato, una casilla, el botón del handy y cuatro
// botones más. Ahora es lo que cualquiera ya sabe usar:
//
//   LISTA     con quién hablo, qué fue lo último y cuántos hay sin leer;
//   CHARLA    las burbujas y, siempre abajo, dónde se escribe: 📎, texto, y el
//             micrófono que se vuelve «mandar» cuando hay algo escrito;
//   AJUSTES   lo que se toca una vez: el nombre del teléfono, las llamadas,
//             los audios que suenan solos y el enlace sin internet.
//
// ── ESCRIBIR ─────────────────────────────────────────────────────────────────
// Lo escrito aparece ya en la charla («mandando…») y si no sale queda ahí, con
// un toque para reintentar: nunca se pierde. El teclado se mide de dos maneras
// (`WindowInsets` y, por si un Android no lo dice, el marco visible): las de
// antes fallaban porque esto era una ventana flotante, y por eso existía
// EscribirActivity, que se retiró.
//
// ── EL CUPO ──────────────────────────────────────────────────────────────────
// Con la charla a la vista se pregunta cada 10 s, hasta 5 minutos después del
// último toque: 12 lecturas por minuto. Diez personas charlando 10 minutos por
// día son 1200 lecturas, de 50 000 gratis.
// ─────────────────────────────────────────────────────────────────────────────

/** Los colores de Timón, de día y de noche (los mismos de `simple.css`). */
class Tono(val noche: Boolean) {
    private fun c(dia: String, deNoche: String) = Color.parseColor(if (noche) deNoche else dia)
    val fondo = c("#EEF4F4", "#0B1C21"); val caja = c("#FFFFFE", "#142B32"); val linea = c("#D5E1E3", "#2A4148")
    val texto = c("#10272E", "#E9F2F3"); val gris = c("#4C6268", "#A9BFC4"); val acento = c("#0E4A5B", "#8FD3E2")
    val mal = c("#B3340F", "#FF9B7A"); val mia = c("#CDE9E0", "#1B4B45")
    val cabecera = Color.parseColor("#0E4A5A"); val enCabecera = Color.parseColor("#FFFFFD"); val enCabecera2 = Color.parseColor("#CFE4E8")
    val ambar = Color.parseColor("#FFC84A"); val enAmbar = Color.parseColor("#2B2100")
    companion object {
        fun de(r: Resources) = Tono(r.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES)
    }
}

/** Lo que se está mandando y la base todavía no devolvió. */
private class Envio(val id: String, val clave: String, val texto: String, var error: String? = null)

class CharlaActivity : Activity() {
    companion object {
        /** Abre una conversación («» = la lista). [texto] viene ya escrito (lo que no salió). */
        fun abrir(c: Context, clave: String, texto: String = ""): Intent = Intent(c, CharlaActivity::class.java).putExtra("clave", clave)
            .apply { if (texto.isNotEmpty()) putExtra("texto", texto) }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        private val borradores = HashMap<String, String>()
        private val envios = mutableListOf<Envio>()
        private const val PREGUNTA_CADA_MS = 10_000L
        private const val PREGUNTA_HASTA_MS = 5 * 60_000L
    }

    private lateinit var t: Tono
    private lateinit var raiz: LinearLayout
    private lateinit var cabecera: LinearLayout
    private lateinit var lista: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var pie: LinearLayout
    private var campo: EditText? = null
    private var dice: TextView? = null
    private var pantalla = "lista"
    private var clave = ""
    private var directo = false               // se entró derecho a una conversación: «atrás» cierra
    private var pintado = ""
    private var grabador: Grabador? = null
    private var ultimoToque = 0L
    private val reloj = Handler(Looper.getMainLooper())

    private fun dp(x: Int) = (x * resources.displayMetrics.density).toInt()

    override fun onCreate(estado: Bundle?) {
        super.onCreate(estado)
        val n = Nube(this)
        if (!n.conSesion || !n.esTiempos) {
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); finish(); return
        }
        t = Tono.de(resources)
        raiz = columna().apply { setBackgroundColor(t.cabecera) }
        cabecera = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(8), dp(8), dp(10)); minimumHeight = dp(64) }
        lista = columna().apply { setPadding(dp(14), dp(12), dp(14), dp(12)) }
        scroll = ScrollView(this).apply { setBackgroundColor(t.fondo); isFillViewport = true; addView(lista) }
        pie = columna().apply { setBackgroundColor(t.fondo) }
        raiz.addView(cabecera, ancho())
        raiz.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        raiz.addView(pie, ancho())
        setContentView(raiz)
        medirElTeclado()
        leer(intent)
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); setIntent(i); if (::raiz.isInitialized) leer(i) }

    private fun leer(i: Intent?) {
        val pedida = claveAlDia(i?.getStringExtra("clave").orEmpty())
        val cual = Charla.charlas(this).firstOrNull { it.clave == pedida }?.clave.orEmpty()
        i?.getStringExtra("texto")?.takeIf { it.isNotEmpty() && cual.isNotEmpty() }?.let { borradores[cual] = it }
        directo = cual.isNotEmpty()
        if (cual.isEmpty()) irALista() else irACharla(cual, i?.getBooleanExtra("teclado", false) == true)
    }

    override fun onResume() {
        super.onResume()
        if (!::raiz.isInitialized) return
        ultimoToque = System.currentTimeMillis()
        Charla.alCambiar = { runOnUiThread { if (!isFinishing) pintar() } }
        if (pantalla == "charla") Charla.enPantalla = clave
        if (pantalla == "ajustes") irAAjustes() else pintar()
        preguntar()
    }

    override fun onPause() {
        reloj.removeCallbacksAndMessages(null)
        Charla.alCambiar = null; Charla.enPantalla = ""
        campo?.let { borradores[clave] = it.text.toString() }
        cancelarGrabacion()
        super.onPause()
    }

    override fun onUserInteraction() { super.onUserInteraction(); ultimoToque = System.currentTimeMillis() }

    /** Trae lo nuevo ahora y, mientras se usa, cada 10 segundos. */
    private fun preguntar() {
        reloj.removeCallbacks(otraVez)
        val app = applicationContext
        if (System.currentTimeMillis() - ultimoToque < PREGUNTA_HASTA_MS) thread(name = "charla") { try { Charla.ponerAlDia(app) } catch (e: Throwable) { } }
        reloj.postDelayed(otraVez, PREGUNTA_CADA_MS)
    }
    private val otraVez = Runnable { preguntar() }

    @Deprecated("Activity sin AndroidX")
    override fun onBackPressed() {
        when {
            pantalla == "ajustes" -> if (clave.isEmpty()) irALista() else irACharla(clave)
            pantalla == "charla" && !directo -> irALista()
            else -> @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    // ── Las piezas ───────────────────────────────────────────────────────────

    private fun columna() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun ancho() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    private fun justo() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    private fun redondo(color: Int, radio: Int) = GradientDrawable().apply { cornerRadius = dp(radio).toFloat(); setColor(color) }
    private fun texto(s: String, tam: Float, color: Int = t.texto, fuerte: Boolean = false) = TextView(this).apply {
        text = s; textSize = tam; setTextColor(color); if (fuerte) setTypeface(typeface, Typeface.BOLD) }
    private fun icono(cual: Int, que: String, color: Int, hace: (View) -> Unit) = ImageView(this).apply {
        setImageResource(cual); setColorFilter(color); scaleType = ImageView.ScaleType.CENTER; contentDescription = que
        isFocusable = true; setOnClickListener(hace); layoutParams = LinearLayout.LayoutParams(dp(48), dp(48)) }
    private fun boton(s: String, lleno: Boolean = true, hace: () -> Unit) = texto(s, 16f, if (lleno) t.enAmbar else t.acento, true).apply {
        gravity = Gravity.CENTER; minHeight = dp(48); setPadding(dp(18), 0, dp(18), 0); isFocusable = true
        if (lleno) background = redondo(t.ambar, 24); setOnClickListener { hace() } }
    private fun caja() = columna().apply { background = redondo(t.caja, 20); setPadding(dp(16), dp(6), dp(16), dp(6))
        layoutParams = ancho().apply { bottomMargin = dp(14) } }
    private fun avatar(clave: String, nombre: String, lado: Int) = texto(inicialDe(nombre), lado * 0.44f, Color.WHITE, true).apply {
        gravity = Gravity.CENTER; setBackgroundResource(circuloDe(clave, Nube(this@CharlaActivity).uid.orEmpty()))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO; layoutParams = LinearLayout.LayoutParams(dp(lado), dp(lado)) }

    private fun encabezar(titulo: String, sub: String, volver: (() -> Unit)?, conQuien: String = "", derecha: List<View> = emptyList()) {
        cabecera.removeAllViews()
        if (volver != null) cabecera.addView(icono(R.drawable.ic_atras, "Volver", t.enCabecera) { volver() })
        if (conQuien.isNotEmpty()) cabecera.addView(avatar(conQuien, titulo, 38))
        val c = columna().apply { setPadding(dp(if (volver == null) 12 else 10), 0, dp(8), 0) }
        c.addView(texto(titulo, if (volver == null) 26f else 20f, t.enCabecera, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        if (sub.isNotEmpty()) c.addView(texto(sub, 14f, t.enCabecera2))
        cabecera.addView(c, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        derecha.forEach { cabecera.addView(it) }
    }

    // ── La lista ─────────────────────────────────────────────────────────────

    private fun irALista() {
        dejarLaCharla(); pantalla = "lista"; clave = ""; directo = false
        encabezar("Mensajes", "", null, derecha = listOf(icono(R.drawable.ic_puntos, "Ajustes de mensajes", t.enCabecera) { irAAjustes() }))
        pie.removeAllViews()
        if (Nube(this).enSuCasa) pie.addView(texto(AVISO_CHARLA_DE_CASA, 13f, t.gris).apply { gravity = Gravity.CENTER; setPadding(dp(16), dp(8), dp(16), dp(14)) })
        else pie.addView(texto(AVISO_CLAUDE_LEE, 13f, t.gris).apply { gravity = Gravity.CENTER; setPadding(dp(16), dp(8), dp(16), dp(14)) })
        pintado = ""; pintar(); scroll.scrollTo(0, 0)
    }

    private fun pintarLista() {
        val cs = Charla.charlas(this); val yo = Nube(this).uid.orEmpty(); val tel = nombreDelTelefono(this)
        val estado = with(Charla) { estadoCharla }
        if (!cambio("lista|$estado|${LocalDate.now()}|" + cs.joinToString { it.clave + it.nombre + it.sinLeer + it.ultimo?.id })) return
        lista.removeAllViews()
        if (estado.isNotEmpty()) lista.addView(texto(estado, 14f, t.mal).apply { setPadding(dp(4), 0, dp(4), dp(10)) })
        if (cs.isEmpty()) { lista.addView(texto(if (Nube(this).enSuCasa) "Todavía no hay con quién hablar." else "Buscando a tu familia…", 16f, t.gris).apply { setPadding(dp(4), dp(8), dp(4), 0) }); return }
        val caja = caja()
        cs.forEachIndexed { k, c ->
            if (k > 0) caja.addView(View(this).apply { setBackgroundColor(t.linea) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1).apply { marginStart = dp(60) })
            val fila = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(72); isFocusable = true
                setPadding(0, dp(10), 0, dp(10)); setOnClickListener { irACharla(c.clave) } }
            fila.addView(avatar(c.clave, c.nombre, 48))
            val medio = columna().apply { setPadding(dp(12), 0, dp(8), 0) }
            medio.addView(texto(c.nombre, 18f, t.texto, true))
            medio.addView(texto(resumenDeConversacion(c, yo, tel), 15f, if (c.sinLeer > 0) t.texto else t.gris, c.sinLeer > 0).apply {
                maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END })
            fila.addView(medio, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val der = columna().apply { gravity = Gravity.END }
            c.ultimo?.let { der.addView(texto(cuandoCorto(it.creado, LocalDate.now()), 13f, t.gris), justo()) }
            if (c.sinLeer > 0) der.addView(texto(if (c.sinLeer > 9) "9+" else c.sinLeer.toString(), 13f, t.enAmbar, true).apply {
                gravity = Gravity.CENTER; background = redondo(t.ambar, 12); minWidth = dp(24); setPadding(dp(7), 0, dp(7), 0)
                contentDescription = "${c.sinLeer} sin leer"; layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(24)).apply { topMargin = dp(4) } })
            fila.addView(der)
            caja.addView(fila)
        }
        lista.addView(caja)
    }

    // ── La conversación ──────────────────────────────────────────────────────

    private fun irACharla(k: String, conTeclado: Boolean = false) {
        dejarLaCharla(); pantalla = "charla"; clave = k
        Charla.enPantalla = k
        val c = Charla.charlas(this).firstOrNull { it.clave == k } ?: run { irALista(); return }
        val yo = Nube(this).uid.orEmpty()
        val derecha = mutableListOf<View>()
        if (!c.esClaude && !soloTexto(k) && Congelado.llamadas(this)) derecha.add(icono(R.drawable.ic_llamar, "Llamar a ${c.nombre}", t.enCabecera) {
            startActivity(Intent(this, LlamadaActivity::class.java).putExtra("para", k).putExtra("nombre", c.nombre)) })
        derecha.add(icono(R.drawable.ic_puntos, "Más", t.enCabecera) { menu(it, c) })
        encabezar(c.nombre, when { c.esClaude -> "Lo lee en su revisión, no al instante"; c.uid == yo -> "Lo que mandes llega a todos"; else -> "" },
            { irALista() }, k, derecha)
        armarPie(c)
        pintado = ""; pintar()
        if (conTeclado) campo?.let { it.requestFocus(); it.postDelayed({ getSystemService(InputMethodManager::class.java)?.showSoftInput(it, 0) }, 250) }
    }

    private fun dejarLaCharla() {
        campo?.let { if (clave.isNotEmpty()) borradores[clave] = it.text.toString()
            getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(it.windowToken, 0) }
        cancelarGrabacion(); campo = null; dice = null; Charla.enPantalla = ""
    }

    private fun soloTexto(k: String) = Nube(this).charlaDeCasa(k)

    private fun menu(desde: View, c: Conversacion) {
        val p = PopupMenu(this, desde)
        if (!c.esClaude && !soloTexto(c.clave)) p.menu.add("Hablar con el handy").setOnMenuItemClickListener {
            startActivity(Intent(this, RadioActivity::class.java).putExtra("clave", c.clave).putExtra("nombre", c.nombre)); true }
        p.menu.add("Ajustes de mensajes").setOnMenuItemClickListener { irAAjustes(); true }
        p.show()
    }

    /** Dónde se escribe: siempre a la vista, siempre igual. */
    private fun armarPie(c: Conversacion) {
        pie.removeAllViews()
        dice = texto("", 14f, t.gris).apply { gravity = Gravity.CENTER; setPadding(dp(16), dp(4), dp(16), dp(2)); visibility = View.GONE
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        pie.addView(dice)
        val puroTexto = soloTexto(c.clave)   // pizarra-101: con quien tiene su casa aparte
        if (puroTexto) pie.addView(texto(AVISO_CHARLA_DE_CASA, 12f, t.gris).apply { gravity = Gravity.CENTER; setPadding(dp(12), dp(4), dp(12), dp(4)) })
        else pie.addView(texto(AVISO_CLAUDE_LEE, 12f, t.gris).apply { gravity = Gravity.CENTER; setPadding(dp(12), dp(4), dp(12), dp(4)) })
        val barra = LinearLayout(this).apply { gravity = Gravity.BOTTOM; setPadding(dp(8), dp(2), dp(8), dp(10)) }
        if (!puroTexto) barra.addView(icono(R.drawable.ic_clip, "Mandar una foto o un documento", t.acento) { elegirArchivo() })
        val e = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
            hint = "Escribí un mensaje"; textSize = 17f; maxLines = 5; minHeight = dp(48); setTextColor(t.texto); setHintTextColor(t.gris)
            background = redondo(t.caja, 24).apply { setStroke(dp(1), t.linea) }; setPadding(dp(16), dp(11), dp(16), dp(11))
            filters = arrayOf(android.text.InputFilter.LengthFilter(2000)); setText(borradores[c.clave].orEmpty()); setSelection(text.length)
        }
        campo = e
        barra.addView(e, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
        val accion = icono(R.drawable.ic_microfono, "", t.enAmbar) { if (e.text.isNotBlank()) mandar(e.text.toString()) else if (!puroTexto) grabar() }
        accion.background = redondo(t.ambar, 24)
        fun pintarAccion() { val hay = puroTexto || e.text.isNotBlank()
            accion.setImageResource(if (hay) R.drawable.ic_mandar else R.drawable.ic_microfono); accion.contentDescription = if (hay) "Mandar" else "Grabar un mensaje de voz" }
        pintarAccion()
        e.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) = pintarAccion()
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        barra.addView(accion)
        pie.addView(barra, ancho())
    }

    private fun decir(s: String, mal: Boolean = false) = runOnUiThread {
        dice?.apply { text = s; setTextColor(if (mal) t.mal else t.gris); visibility = if (s.isEmpty()) View.GONE else View.VISIBLE }
    }

    /** true si lo que hay que pintar cambió: no se rehace la pantalla por nada (ni se mueve lo que se está leyendo). */
    private fun cambio(huella: String): Boolean = (huella != pintado).also { pintado = huella }

    private fun pintar() { when (pantalla) { "lista" -> pintarLista(); "charla" -> pintarCharla() } }

    private fun pintarCharla() {
        val yo = Nube(this).uid.orEmpty(); val tel = nombreDelTelefono(this); val hoy = LocalDate.now()
        val todos = with(Charla) { mensajesGuardados }
        val ms = todos.filter { esDeConversacion(it, clave, yo) }.take(80).reversed()
        envios.removeAll { e -> todos.any { it.id == e.id } }
        val enCamino = envios.filter { it.clave == clave }
        if (Charla.enPantalla == clave) Charla.marcarVisto(this, clave)
        if (!cambio("charla|$clave|$hoy|" + ms.joinToString { it.id } + enCamino.joinToString { it.id + it.error })) return
        val abajo = scroll.childCount == 0 || lista.height - scroll.height - scroll.scrollY < dp(120)
        lista.removeAllViews()
        if (ms.isEmpty() && enCamino.isEmpty()) lista.addView(texto(if (clave == claveDePersona(yo)) "Lo que mandes acá aparece en tus otros teléfonos: una foto, un archivo o un texto para copiar."
            else "Todavía no se escribieron.", 16f, t.gris).apply { gravity = Gravity.CENTER; setPadding(dp(16), dp(28), dp(16), 0) })
        var dia = ""
        for (m in ms) {
            diaDeCharla(m.creado, hoy).let { d -> if (d != dia) { dia = d; lista.addView(texto(d, 13f, t.gris).apply { gravity = Gravity.CENTER; setPadding(0, dp(10), 0, dp(6)) }) } }
            burbuja(m, esMia(m, clave, yo, tel), desdeQueTelefono(m, clave, yo, tel))
        }
        for (e in enCamino) burbujaDeEnvio(e)
        if (abajo || enCamino.isNotEmpty()) scroll.post { scroll.fullScroll(View.FOCUS_DOWN).also { campo?.takeIf { it.isFocused || enCamino.isNotEmpty() }?.requestFocus() } }
    }

    private fun globo(mia: Boolean): LinearLayout {
        val g = columna().apply { background = redondo(if (mia) t.mia else t.caja, 18); setPadding(dp(14), dp(8), dp(14), dp(7)) }
        lista.addView(LinearLayout(this).apply { gravity = if (mia) Gravity.END else Gravity.START; setPadding(if (mia) dp(48) else 0, dp(3), if (mia) 0 else dp(48), dp(3)); addView(g) }, ancho())
        return g
    }

    private fun burbuja(m: Mensaje, mia: Boolean, telefono: String) {
        val g = globo(mia)
        if (telefono.isNotEmpty()) g.addView(texto("Desde $telefono", 12f, t.gris), justo())
        val esTexto = m.audio.isEmpty() && m.archivo.isEmpty()
        g.addView(texto(when { m.audio.isNotEmpty() -> "▶  " + resumenDeMensaje(m); m.archivo.isNotEmpty() -> resumenDeMensaje(m) + " · abrir"; else -> m.texto },
            17f, if (esTexto) t.texto else t.acento, !esTexto).apply {
            if (esTexto) { android.text.util.Linkify.addLinks(this, android.text.util.Linkify.WEB_URLS); setLinkTextColor(t.acento) }
            else { minHeight = dp(40); gravity = Gravity.CENTER_VERTICAL }
        }, justo())
        g.addView(texto(soloHora(m.creado), 12f, t.gris).apply { gravity = Gravity.END; layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { gravity = Gravity.END } })
        if (m.audio.isNotEmpty()) g.setOnClickListener { decir("Escuchando…"); Handy.escuchar(this, m.audio, m.dur, { decir("") }) { decir(it, true) } }
        else if (m.archivo.isNotEmpty()) g.setOnClickListener { decir("Abriendo…"); reloj.postDelayed({ decir("") }, 4_000); Archivos.abrir(this, m.archivo, m.partes, m.nombreArchivo) { decir(it, true) } }
        else {
            // pizarra-81 (Mauro: «no tengo la forma de copiar»): mantener apretado copia.
            val copiar = View.OnLongClickListener { copiarTexto(this, m.texto); Toast.makeText(this, "Copiado", Toast.LENGTH_SHORT).show(); true }
            g.setOnLongClickListener(copiar); for (k in 0 until g.childCount) g.getChildAt(k).setOnLongClickListener(copiar)
        }
    }

    private fun burbujaDeEnvio(e: Envio) {
        val g = globo(true)
        g.addView(texto(e.texto, 17f), justo())
        g.addView(texto(if (e.error == null) "Mandando…" else "No salió. Tocá para mandarlo de nuevo.", 13f, if (e.error == null) t.gris else t.mal), justo())
        if (e.error != null) g.setOnClickListener { e.error = null; pintar(); salir(e) }
    }

    private fun mandar(s: String) {
        val e = Envio(idNuevo(), clave, s.trim())
        envios.add(e); campo?.setText(""); borradores.remove(clave); decir("")
        pintar(); salir(e)
    }

    private fun salir(e: Envio) {
        val app = applicationContext
        thread(name = "mandar") {
            val error = try { Charla.mandar(app, e.texto, e.clave, e.id); null } catch (x: Throwable) {
                Bitacora.anotar(app, "mensajes: no salió: " + (x.message ?: x.javaClass.simpleName)); x.message ?: "no se pudo" }
            runOnUiThread { e.error = error; if (error != null && e.clave == clave) decir(error, true); pintar() }
        }
    }

    private fun elegirArchivo() {
        val i = Intent(Intent.ACTION_GET_CONTENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "application/pdf", "text/*", "application/msword",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "application/vnd.ms-excel",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "application/zip"))
        try { @Suppress("DEPRECATION") startActivityForResult(Intent.createChooser(i, "Mandar"), 64) } catch (e: Throwable) { decir("No hay dónde elegir un archivo.", true) }
    }

    @Deprecated("startActivityForResult de siempre: la app no tiene androidx")
    override fun onActivityResult(codigo: Int, resultado: Int, datos: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(codigo, resultado, datos)
        val uri = datos?.data
        if (codigo != 64 || resultado != RESULT_OK || uri == null || clave.isEmpty()) return
        decir("Mandando el archivo…")
        Archivos.mandar(this, uri, clave) { err -> decir(err.orEmpty(), err != null) }
    }

    // ── La voz: un toque graba, otro manda ───────────────────────────────────

    private fun grabar() {
        if (!Handy.tienePermiso(this)) { requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 62); return }
        val g = Grabador(this)
        try { g.empezar { runOnUiThread { mandarGrabacion() } } } catch (e: Throwable) { decir("No se pudo grabar.", true); return }
        grabador = g
        val barra = pie.getChildAt(pie.childCount - 1) as LinearLayout
        barra.visibility = View.GONE
        val grabando = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(2), dp(8), dp(10)) }
        val cuanto = texto("", 17f, t.mal, true)
        grabando.addView(cuanto, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        grabando.addView(boton("Cancelar", lleno = false) { cancelarGrabacion() })
        grabando.addView(boton("Mandar") { mandarGrabacion() })
        pie.addView(grabando, ancho())
        val tic = object : Runnable { override fun run() { if (grabador !== g) return; cuanto.text = "● Grabando ${duracionTexto(g.segundos)}"; reloj.postDelayed(this, 250) } }
        tic.run()
    }

    private fun cerrarGrabacion() {
        if (pie.childCount < 2) return
        pie.removeViewAt(pie.childCount - 1); pie.getChildAt(pie.childCount - 1).visibility = View.VISIBLE
    }

    private fun cancelarGrabacion() { val g = grabador ?: return; grabador = null; g.cancelar(); cerrarGrabacion() }

    private fun mandarGrabacion() {
        val g = grabador ?: return
        grabador = null; cerrarGrabacion()
        val r = g.terminar()
        if (r == null) { decir("Muy corto: no se mandó."); return }
        decir("Mandando el mensaje de voz…")
        Handy.mandar(this, r.first, r.second, g.tipo, clave) { err -> decir(err.orEmpty(), err != null) }
    }

    override fun onRequestPermissionsResult(codigo: Int, permisos: Array<out String>, resultados: IntArray) {
        super.onRequestPermissionsResult(codigo, permisos, resultados)
        if (codigo != 62 || pantalla != "charla") return
        if (Handy.tienePermiso(this)) grabar() else decir("Sin el micrófono no se puede grabar.", true)
    }

    // ── Los ajustes: lo que se toca una vez ──────────────────────────────────

    @android.annotation.SuppressLint("UseSwitchCompatOrMaterialCode")
    private fun irAAjustes() {
        dejarLaCharla(); pantalla = "ajustes"; pintado = ""
        encabezar("Ajustes de mensajes", "", { @Suppress("DEPRECATION") onBackPressed() })
        pie.removeAllViews(); lista.removeAllViews(); scroll.scrollTo(0, 0)
        fun nota(s: String) = texto(s, 15f, t.gris).apply { setPadding(0, dp(2), 0, dp(10)) }
        fun llave(s: String, si: Boolean, alCambiar: (Boolean) -> Unit) = Switch(this).apply { text = s; textSize = 17f; setTextColor(t.texto)
            minHeight = dp(52); isChecked = si; setOnCheckedChangeListener { _, v -> alCambiar(v) } }

        val tel = caja()
        tel.addView(texto("Este teléfono", 15f, t.gris).apply { setPadding(0, dp(8), 0, 0) })
        val fila = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        fila.addView(texto(nombreDelTelefono(this), 18f, t.texto, true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        fila.addView(boton("Cambiar", lleno = false) { renombrar() })
        tel.addView(fila)
        tel.addView(nota("El nombre sirve para reconocerlo cuando usás más de uno. Los mensajes llegan a todos tus teléfonos."))
        lista.addView(tel)
        if (Nube(this).enSuCasa) { lista.addView(texto(AVISO_CHARLA_DE_CASA, 14f, t.gris).apply { setPadding(dp(4), 0, dp(4), dp(16)) }); return }

        val audios = caja()
        audios.addView(llave("Que los audios suenen al llegar", Handy.soloActivado(this)) { Handy.elegirSolo(this, it) })
        audios.addView(nota("Apagado, se escuchan cuando tocás ▶. En silencio o en una llamada no suenan nunca."))
        lista.addView(audios)

        val llamadas = caja()
        llamadas.addView(llave("Llamadas", Congelado.llamadas(this)) { Congelado.llamadas(this, it); irAAjustes() })
        llamadas.addView(nota("Por internet, sin guardar nada. Las dos personas tienen que tenerlas prendidas."))
        if (Congelado.llamadas(this) && Llamadas.faltaPantallaCompleta(this))
            llamadas.addView(boton("Que la llamada aparezca con el teléfono bloqueado", lleno = false) { Llamadas.pedirPantallaCompleta(this) })
        lista.addView(llamadas)

        val cerca = caja()
        cerca.addView(texto("Sin internet: " + if (EnlaceAjustes.prendido(this)) "prendido" else "apagado", 17f).apply { setPadding(0, dp(12), 0, 0) })
        cerca.addView(nota("Handy y archivos entre dos teléfonos cercanos, por el wi-fi de la casa o el Bluetooth del auto."))
        cerca.addView(boton("Cambiarlo en los ajustes de Timón", lleno = false) { startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) })
        lista.addView(cerca)
        lista.addView(texto(AVISO_CLAUDE_LEE, 14f, t.gris).apply { setPadding(dp(4), 0, dp(4), dp(16)) })
    }

    private fun renombrar() {
        val nuevo = EditText(this).apply { setText(nombreDelTelefono(this@CharlaActivity)); setSelection(text.length); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES }
        AlertDialog.Builder(this).setTitle("Nombre de este teléfono").setView(nuevo)
            .setPositiveButton("Guardar") { _, _ ->
                val n = aliasValido(nuevo.text.toString())
                if (n == null) Toast.makeText(this, "Un nombre de 2 a 40 letras.", Toast.LENGTH_LONG).show()
                else { ponerAlias(this, n); Bitacora.anotar(this, "teléfono: nombre nuevo"); irAAjustes() }
            }
            .setNegativeButton("Cancelar", null).show()
    }

    // ── El teclado ───────────────────────────────────────────────────────────

    /**
     * Desde Android 15 la app se dibuja DEBAJO del teclado y de las barras: se mide y se corre todo. Si un
     * Android no lo informa (`tapado`), se compara con lo que de verdad se ve: el campo nunca queda tapado.
     */
    private fun medirElTeclado() {
        var tapado = 0
        if (Build.VERSION.SDK_INT >= 30) raiz.setOnApplyWindowInsetsListener { v, ins ->
            val m = ins.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime() or WindowInsets.Type.displayCutout())
            tapado = 0
            v.setPadding(m.left, m.top, m.right, m.bottom)
            ins
        }
        raiz.viewTreeObserver.addOnGlobalLayoutListener {
            val visible = Rect().also { raiz.getWindowVisibleDisplayFrame(it) }
            if (visible.isEmpty || raiz.height == 0) return@addOnGlobalLayoutListener
            val esquina = IntArray(2).also { raiz.getLocationOnScreen(it) }
            val sobra = esquina[1] + raiz.height - raiz.paddingBottom - visible.bottom
            if (sobra > dp(80)) { tapado += sobra; raiz.setPadding(raiz.paddingLeft, raiz.paddingTop, raiz.paddingRight, raiz.paddingBottom + sobra) }
            else if (tapado > 0 && esquina[1] + raiz.height - visible.bottom < dp(80)) {
                raiz.setPadding(raiz.paddingLeft, raiz.paddingTop, raiz.paddingRight, raiz.paddingBottom - tapado); tapado = 0 }
        }
        @Suppress("DEPRECATION") window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        if (Build.VERSION.SDK_INT < 35) @Suppress("DEPRECATION") { window.statusBarColor = t.cabecera; window.navigationBarColor = t.cabecera }
    }
}
