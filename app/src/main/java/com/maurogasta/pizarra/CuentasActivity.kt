package com.maurogasta.pizarra

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.WindowInsets
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.concurrent.thread

// ─────────────────────────────────────────────────────────────────────────────
// CuentasActivity.kt — «Entrar en todas»: el registro, una sola vez. Sello: pizarra-95
//
// Se llega con la 🔑 del widget «Mis apps», desde la entrada de Timón o desde Más → Conexiones. Nombre, mail y
// contraseña; se prueba en todas a la vez. Donde no entró se pregunta UNA vez, con el mail a la vista, si se pide
// permiso: así un mail mal escrito no crea cuentas en nueve bases. Qué se decide con cada una: Cuentas.kt.
// ─────────────────────────────────────────────────────────────────────────────

class CuentasActivity : Activity() {
    private lateinit var raiz: LinearLayout
    private lateinit var lista: LinearLayout
    private lateinit var aviso: TextView
    private lateinit var nombre: EditText
    private lateinit var mail: EditText
    private lateinit var clave: EditText
    private var ocupado = false

    override fun onCreate(estado: Bundle?) {
        super.onCreate(estado)
        raiz = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(FONDO); setPadding(dp(20), dp(20), dp(20), dp(28)) }
        val vista = ScrollView(this).apply { setBackgroundColor(FONDO); isFillViewport = true; addView(raiz) }
        if (Build.VERSION.SDK_INT >= 30) vista.setOnApplyWindowInsetsListener { v, ins ->
            val m = ins.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime() or WindowInsets.Type.displayCutout())
            v.setPadding(m.left, m.top, m.right, m.bottom); ins
        }
        setContentView(vista)
        raiz.addView(texto("Entrar en todas las apps", 24f, "#FFFFFF"))
        raiz.addView(texto("Escribís tu mail y tu contraseña una sola vez. Donde no tengas cuenta, queda hecho el pedido para que te den permiso.", 15f, "#C8CDD3"))
        nombre = campo("Tu nombre", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS, Cuentas.nombre(this))
        mail = campo("Mail", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, Cuentas.mail(this).ifEmpty { Nube(this).mail.orEmpty() })
        clave = campo("Contraseña", OCULTA, "")
        raiz.addView(nombre); raiz.addView(mail); raiz.addView(conOjo(clave))
        raiz.addView(boton("Entrar en todas") { empezar() })
        aviso = texto("La contraseña no se guarda en el teléfono.", 14f, "#9AA3AB")
        raiz.addView(aviso)
        lista = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(12), 0, 0) }
        raiz.addView(lista)
        pintar()
        ponerAlDia()
    }

    /** Las que esperaban se miran al abrir: si ya las aprobaron, aparece acá. */
    private fun ponerAlDia() {
        val ids = CUENTAS.map { it.id }.filter { Cuentas.de(this, it).estado in POR_VENIR }
        if (ids.isEmpty()) return
        val app = applicationContext
        thread { try { ids.forEach { Cuentas.alDia(app, it) }; AppsWidget.dibujar(app) } catch (e: Throwable) { Bitacora.anotar(app, "cuentas: ${e.javaClass.simpleName}") }
            runOnUiThread { if (!isDestroyed && !ocupado) pintar() } }
    }

    private fun pintar() {
        lista.removeAllViews()
        for (c in CUENTAS) {
            val s = Cuentas.de(this, c.id)
            lista.addView(texto(c.nombre, 17f, "#FFFFFF").apply { setPadding(0, dp(12), 0, 0) })
            lista.addView(texto(decirEstado(s), 14f, when (s.estado) { C_LISTA -> "#8FD6A6"; C_NADA -> "#9AA3AB"; else -> "#EAD9A0" }).apply { setPadding(0, 0, 0, dp(2)) })
            when (s.estado) {
                C_CLAVE -> lista.addView(boton("Elegir otra contraseña para ${c.nombre}") { olvide(c, s.mail) })
                C_FALTA -> lista.addView(boton("Pedir permiso en ${c.nombre}") { if (completo()) correr(listOf(c), true) })
                C_MAIL -> lista.addView(boton("Mandar de nuevo el correo") { reenviar(c, s) })
            }
        }
        if (Cuentas.hayRegistro(this)) lista.addView(boton("Olvidar mis cuentas en este teléfono") {
            AlertDialog.Builder(this).setMessage("Timón deja de dar tu sesión a las otras apps. En las que ya entraste, seguís adentro hasta que toques «Salir».")
                .setPositiveButton("Olvidar") { _, _ -> Cuentas.olvidar(this); AppsWidget.dibujar(this); pintar() }.setNegativeButton("Cancelar", null).show()
        }.apply { (layoutParams as LinearLayout.LayoutParams).topMargin = dp(24) })
    }

    private fun completo(): Boolean {
        val falta = faltaEscribir(nombre.text.toString(), mail.text.toString(), clave.text.toString())
        if (falta.isNotEmpty()) aviso.text = falta
        return falta.isEmpty() && !ocupado
    }

    private fun empezar() { if (completo()) correr(CUENTAS.filter { Cuentas.de(this, it.id).estado != C_LISTA || !mismoMail(it) }, false) }
    private fun mismoMail(c: Cuenta) = Cuentas.de(this, c.id).mail.equals(mail.text.toString().trim(), ignoreCase = true)

    /** Prueba [cuales] a la vez. Sin [crear], al terminar ofrece pedir permiso donde no entró. */
    private fun correr(cuales: List<Cuenta>, crear: Boolean) {
        if (cuales.isEmpty()) { aviso.text = "Ya estás en todas."; return }
        ocupado = true
        val m = mail.text.toString().trim(); val k = clave.text.toString(); val n = nombre.text.toString().trim(); val app = applicationContext
        Cuentas.recordar(app, m, n)
        aviso.text = if (crear) "Pidiendo permiso…" else "Entrando en todas…"
        thread {
            val motor = MotorCuentas(Cuentas.red); val docente = Cuentas.tieneDocente(app)
            val hilos = Executors.newFixedThreadPool(cuales.size)
            val fallas = mutableListOf<String>()
            try {
                cuales.map { c -> c to hilos.submit(Callable { motor.conectar(c, m, k, n, crear, docente) }) }.forEach { (c, f) ->
                    try { Cuentas.poner(app, c.id, f.get()) } catch (e: Throwable) { fallas += "${c.nombre}: ${(e.cause ?: e).message ?: "no contestó"}" }
                }
                Cuentas.entrarConLaQueHaya(app)
                AppsWidget.dibujar(app)
            } catch (e: Throwable) { fallas += e.message ?: e.javaClass.simpleName } finally { hilos.shutdown() }
            Bitacora.anotar(app, "cuentas: " + CUENTAS.joinToString(" ") { "${it.id}=${Cuentas.de(app, it.id).estado.ifEmpty { "-" }}" })
            runOnUiThread {
                ocupado = false
                if (isDestroyed) return@runOnUiThread
                pintar()
                val sin = CUENTAS.filter { Cuentas.de(this, it.id).estado == C_FALTA }
                aviso.text = if (fallas.isNotEmpty()) fallas.distinct().joinToString("\n") else resumen(Cuentas.estados(this))
                if (!crear && sin.isNotEmpty()) ofrecerPedido(sin, m)
            }
        }
    }

    private fun ofrecerPedido(sin: List<Cuenta>, m: String) {
        // Marcadas, las de las apps que están en este teléfono: nadie pide sin querer entrar a la app de otro.
        val instaladas = APPS_ECO.filter { Cuentas.instalada(this, it.paquete) }.mapNotNull { CUENTA_DE_APP[it.id] }.toSet()
        val si = BooleanArray(sin.size) { sin[it].id in instaladas || (sin[it].id == "escuela" && "casapuntos" in instaladas) }
        AlertDialog.Builder(this).setTitle("¿Pido permiso con $m?")
            .setMultiChoiceItems(sin.map { it.nombre }.toTypedArray(), si) { _, i, v -> si[i] = v }
            .setPositiveButton("Pedir") { _, _ -> val q = sin.filterIndexed { i, _ -> si[i] }; if (q.isNotEmpty() && completo()) correr(q, true) }
            .setNegativeButton("Ahora no", null).show()
    }

    private fun olvide(c: Cuenta, m: String) = enFondo("Pidiendo el correo…", "Si ese mail tiene cuenta en ${c.nombre}, te llega un correo para elegir la contraseña (mirá también en spam). Poné la misma que acá y tocá «Entrar en todas».") {
        MotorCuentas(Cuentas.red).olvide(c, m) }
    private fun reenviar(c: Cuenta, s: Sesion) = enFondo("Mandando…", "Listo, te lo mandamos a ${s.mail}. Mirá también en spam.") {
        val motor = MotorCuentas(Cuentas.red); motor.mandarConfirmacion(c, motor.token(c, s.refresh).id) }

    private fun enFondo(antes: String, despues: String, hacer: () -> Unit) {
        if (ocupado) return
        ocupado = true; aviso.text = antes
        thread {
            val r = try { hacer(); despues } catch (e: Throwable) { e.message ?: "No se pudo." }
            runOnUiThread { ocupado = false; if (!isDestroyed) { aviso.text = r; aviso.requestRectangleOnScreen(android.graphics.Rect(0, 0, aviso.width, aviso.height)) } }
        }
    }

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun texto(t: String, tam: Float, color: String) = TextView(this).apply { text = t; textSize = tam; setTextColor(Color.parseColor(color)); setPadding(0, dp(6), 0, dp(6)) }
    private fun boton(t: String, alTocar: () -> Unit) = Button(this).apply { text = t; isAllCaps = false; textSize = 16f; minHeight = dp(52); gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT); setOnClickListener { alTocar() } }
    private fun campo(pista: String, tipo: Int, valor: String) = EditText(this).apply { hint = pista; inputType = tipo; textSize = 17f; minHeight = dp(52); setText(valor)
        setTextColor(Color.WHITE); setHintTextColor(Color.parseColor("#9AA3AB")) }

    private fun conOjo(k: EditText): LinearLayout {
        val ojo = Button(this).apply { text = "👁"; isAllCaps = false; contentDescription = "Mostrar la contraseña"; setBackgroundColor(Color.TRANSPARENT) }
        ojo.setOnClickListener {
            val ver = k.inputType == OCULTA
            k.inputType = if (ver) VISIBLE else OCULTA
            k.setSelection(k.text.length); ojo.text = if (ver) "🙈" else "👁"
            ojo.contentDescription = if (ver) "Ocultar la contraseña" else "Mostrar la contraseña"
        }
        return LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL
            addView(k, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)); addView(ojo) }
    }

    companion object {
        private val FONDO = Color.parseColor("#14181C")
        private const val OCULTA = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        private const val VISIBLE = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
    }
}

/** Lo que falta escribir, dicho para la persona; «» si está todo. (Lo mismo que `falta` de alta.js.) */
fun faltaEscribir(nombre: String, mail: String, clave: String): String = when {
    nombre.isBlank() -> "Escribí tu nombre."
    !Regex("^\\S+@\\S+\\.\\S+$").matches(mail.trim()) -> "Escribí tu mail."
    clave.length < 6 -> "La contraseña tiene al menos 6 letras o números."
    else -> ""
}

/** Una línea al terminar: en cuántas entró y si queda algo por hacer. */
fun resumen(estados: Map<String, String>): String {
    val listas = estados.values.count { it == C_LISTA }; val esperan = estados.values.count { it == C_ESPERA }
    val hacer = estados.values.count { it == C_CLAVE || it == C_MAIL || it == C_INVITADA }
    return listOfNotNull(
        if (listas > 0) "Entraste en $listas." else null,
        if (esperan > 0) "$esperan ${if (esperan == 1) "espera" else "esperan"} que te den permiso." else null,
        if (hacer > 0) "En $hacer te falta un paso: mirá abajo." else null).joinToString(" ").ifEmpty { "No entró en ninguna con esa contraseña." }
}
