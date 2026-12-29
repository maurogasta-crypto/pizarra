package com.maurogasta.pizarra

import android.Manifest
import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.concurrent.thread

// ─────────────────────────────────────────────────────────────────────────────
// MainActivity.kt — Los ajustes de la app, y Compartir. Sello: pizarra-48
//
// pizarra-15 (10-oct-2026, Mauro): «📝 La pizarra» está PLEGADA y se abre con
// un toque; adentro, las tareas por categoría (`paraElegirPorCategoria`). Y el
// cuadro de arriba ya no es «Para la agenda» sino «✨ Pedile a la IA»: lo que
// se escribe ahí puede ser cualquier cosa que Tiempos registra —un gasto, los
// chicos, la agenda, una alarma, un deseo, compras—, y el plan lo arma Tiempos.
//
// pizarra-14 (tiempos:V10, 9-oct-2026): la Pizarra es de todo el equipo. Al
// entrar se elige el sitio; arriba de todo van los AVISOS de Claude (Avisos.kt)
// con su configuración —un canal de Android por sitio—, y lo de Tiempos sólo
// aparece con una cuenta de Tiempos.
//
// pizarra-12 (7-oct-2026, tiempos:V7): Tiempos se abre ADENTRO de la app
// (TiemposActivity), y ésta pasa a ser la pantalla de ajustes —la cuenta del
// widget, la bodega, el diagnóstico— y la que recibe «Compartir». Sin botón de
// dictado: se dicta con el micrófono del teclado (Mauro: «sacar el dictado»).
// Lo que sigue cuenta cómo era.
//
// pizarra-2 (5-oct-2026, «que la Pizarra sea la app de Tiempos»): arriba de
// todo, 🎙 Dictar —con el reconocedor de Android, el mismo del teclado— y el
// texto corregible que se le pasa a Tiempos; después «⭐ Hoy se puede» y las
// próximas alarmas. El widget abre directo en el dictado.
//
// La pantalla se arma en código y no en XML: son dos estados (sin sesión y con
// sesión) y una lista, y así se lee de arriba abajo en un solo archivo.
//
// Elegir una tarea escribe `pizarra.<mi uid>` en ESA tarea, en la base: la
// selección sobrevive a reinstalar la app y no depende del teléfono.
// ─────────────────────────────────────────────────────────────────────────────

private const val PEDIDO_CAPTURA = 43

class MainActivity : Activity() {
    private lateinit var nube: Nube
    private lateinit var raiz: LinearLayout
    private lateinit var aviso: TextView
    private lateinit var barraNueva: LinearLayout

    override fun onCreate(estado: Bundle?) {
        super.onCreate(estado)
        nube = Nube(this)
        raiz = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(28), dp(18), dp(28))
            // Que la caja del dictado no se lleve el foco al abrir (y con él el
            // teclado, tapando los botones): el foco arranca acá.
            isFocusableInTouchMode = true
            descendantFocusability = android.view.ViewGroup.FOCUS_BEFORE_DESCENDANTS
        }
        val vista = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#16191C"))
            addView(raiz)
        }
        // pizarra-3: desde Android 15 la app se dibuja DEBAJO de las barras del
        // sistema y del teclado, y «adjustResize» ya no achica nada. Sin esto lo
        // de arriba queda bajo la hora y lo de abajo bajo los botones del
        // sistema o el teclado: se ve, y no se puede tocar.
        if (Build.VERSION.SDK_INT >= 30) vista.setOnApplyWindowInsetsListener { v, ins ->
            val m = ins.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.ime() or
                android.view.WindowInsets.Type.displayCutout())
            v.setPadding(m.left, m.top, m.right, m.bottom)
            ins
        }
        setContentView(vista)
        raiz.requestFocus()
        Bitacora.anotar(this, "pantalla: abre (sesión ${if (nube.conSesion) "sí" else "no"})")
        pintar()
        recibirCompartido(intent)
        mandarPendiente()
        if (intent?.getBooleanExtra(EXTRA_ACTUALIZAR, false) == true) Actualizar.instalar(this) { decir(it) }
        Actualizar.revisar(this) { runOnUiThread { ponerBarraNueva() } }
    }

    /* pizarra-88: arriba de todo, si hay una versión nueva publicada. Sólo esta barra se rehace (no la pantalla entera). */
    private fun ponerBarraNueva() {
        if (!::barraNueva.isInitialized) return
        barraNueva.removeAllViews()
        val n = Actualizar.nueva(this) ?: run { barraNueva.visibility = View.GONE; return }
        barraNueva.visibility = View.VISIBLE
        barraNueva.addView(texto("✨ Hay una versión nueva de Timón (corrida $n).", 15f, "#FFD27A"))
        barraNueva.addView(boton("Actualizar") { Actualizar.instalar(this) { decir(it) } })
    }

    /* pizarra-3: si la vez anterior se cerró o se trabó, se manda a Tiempos. */
    private fun mandarPendiente() {
        val p = Bitacora.pendiente(this) ?: return
        if (!nube.conSesion || nube.enSuCasa) return   // pizarra-101: del teléfono de quien no es de la familia no sale nada solo (queda el botón)
        thread {
            val ok = try { nube.mandarFalla(p, "no-anda"); true } catch (e: Throwable) {
                Bitacora.anotar(this, "no se pudo mandar la falla: ${e.message}"); false }
            if (ok) Bitacora.olvidarPendiente(this)
            runOnUiThread { decir(if (ok) "La vez anterior la app falló: ya se lo mandé a Claude." else "La vez anterior la app falló; lo mando cuando haya señal.") }
        }
    }

    private fun mandarDiagnostico() {
        val b = Bodega(this); val cv = CuentaCasaVerde(this)
        val estado = listOf(
            "${Build.MANUFACTURER} ${Build.MODEL} · $SELLO",
            "Bodega: " + (if (Bodega.tieneAcceso(this)) "lee notificaciones" else "NO puede leer notificaciones") +
                (if (b.conToken) " · token sí" else " · SIN token") + " · último envío: " + b.ultimaSubida.ifEmpty { "nada" } +
                (if (b.ultimoError.isNotEmpty()) " · problema: ${b.ultimoError}" else ""),
            "Casa Verde: " + (if (cv.conSesion) "con sesión" else "sin sesión") +
                (if (cv.ultimo.isNotEmpty()) " · pedidos: ${cv.ultimo}" else "") +
                (if (cv.respuestas.isNotEmpty()) " · respuestas: ${cv.respuestas}" else ""),
            "Notificaciones a Casa Verde: " + Notificaciones.estado(this),
            "Lector de Facebook: " + Pantalla.estado(this))
        val texto = Bitacora.armarDiagnostico(estado, Bitacora.ultimos(this, 120))
        decir("Mandando…")
        enSegundo({ Salud.subir(this, ya = true); nube.mandarFalla(texto, "traba") }) { decir("Mandado a Claude. Contale en el chat qué estabas tocando.") }
    }

    // El widget con la app ya abierta: singleTop entrega acá.
    /* pizarra-5: al VOLVER a la app (del navegador, después de dictar) se pone
       al día. Una alarma «para dentro de 2 minutos» la guarda el sitio, y la
       app no se enteraba hasta la próxima media hora: no sonó (5-oct, 00:45). */
    private var yaAbrio = false
    override fun onResume() {
        super.onResume()
        if (!yaAbrio) { yaAbrio = true; return }      // la primera vez ya cargó onCreate
        // pizarra-95: volvió de «Entrar en todas» con la sesión puesta.
        if (pintadaSinSesion && nube.conSesion) {
            if (nube.esTiempos) { startActivity(Intent(this, TiemposActivity::class.java)); finish() } else pintar()
            return
        }
        refrescarBodega()
        Actualizar.revisar(this) { runOnUiThread { ponerBarraNueva() } }
        if (!nube.conSesion || alertasVista == null) return
        Bitacora.anotar(this, "vuelve a la app: se pone al día")
        cargarTiempos()
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        setIntent(i)
        recibirCompartido(i)
        if (i.getBooleanExtra(EXTRA_ACTUALIZAR, false)) Actualizar.instalar(this) { decir(it) }
    }

    private var pintadaSinSesion = false
    private fun pintar() {
        pintadaSinSesion = !nube.conSesion
        raiz.removeAllViews()
        raiz.addView(titulo(if (!nube.conSesion || nube.esTiempos) "Timón" else "Timón · ${nube.sitio.nombre}"))
        barraNueva = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        raiz.addView(barraNueva)
        ponerBarraNueva()
        aviso = texto("", 13f, "#9AA0A6")
        when {
            !nube.conSesion -> pintarEntrada()
            nube.esTiempos -> { pintarAvisos(); pintarEleccion(); val antes = nube.enSuCasa
                thread { val ahora = try { nube.averiguarCasa() } catch (e: Throwable) { antes }; if (ahora != antes) runOnUiThread { pintar() } } }
            else -> { pintarAvisos(); pintarEnlace(); pintarCuenta() }
        }
    }

    private var sitioElegido = "tiempos"

    private fun pintarEntrada() {
        // pizarra-102 (Mauro, 26-dic: «simple e intuitiva»): mail, contraseña y adentro. Lo demás queda plegado abajo.
        raiz.addView(texto("Entrá con tu mail y tu contraseña de siempre: los de Casa Verde sirven.", 16f, "#C8CCD0"))
        val otras = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        otras.addView(boton("🔑 Entrar en todas las apps, una sola vez") { startActivity(Intent(this, CuentasActivity::class.java)) })
        otras.addView(texto("O elegí de qué sitio es tu cuenta y entrá arriba:", 14f, "#C8CCD0"))
        val grupo = android.widget.RadioGroup(this)
        for (s in SITIOS.filter { it.cuenta }) grupo.addView(android.widget.RadioButton(this).apply {
            id = View.generateViewId()
            text = s.nombre
            textSize = 15f
            setTextColor(Color.parseColor("#F2F2F2"))
            isChecked = s.id == sitioElegido
            setOnCheckedChangeListener { _, si -> if (si) sitioElegido = s.id }
        })
        otras.addView(grupo)
        val mail = campo("Mail", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
        val clave = campo("Contraseña", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        raiz.addView(mail)
        raiz.addView(conOjo(clave))
        raiz.addView(boton("Entrar") {
            val m = mail.text.toString().trim()
            val c = clave.text.toString()
            if (m.isEmpty() || c.isEmpty()) { decir("Falta el mail o la contraseña."); return@boton }
            decir("Entrando…")
            if (sitioElegido == "tiempos") return@boton enSegundo({ Cuentas.entrar(this, m, c) }) { if (it.isEmpty()) adentro() else decir(it) }
            enSegundo({ nube.entrar(m, c, sitioElegido) }) {
                Bitacora.anotar(this, "entró con ${nube.sitio.id}")
                pintar()   // Timón se abre adentro (arriba); con otro sitio, esta pantalla.
            }
        })
        // pizarra-17: sin esto, quien no recordaba la contraseña tenía que ir a
        // la web a pedir el mail. Es el mismo mail que manda la web del sitio.
        raiz.addView(boton("Olvidé la contraseña") {
            val m = mail.text.toString().trim()
            if (m.isEmpty()) { decir("Escribí tu mail arriba y tocá de nuevo."); return@boton }
            decir("Pidiendo el mail…")
            // Quien usa la de Casa Verde puede no tener todavía una de Timón: se pide en las dos y alcanza con que una lo mande.
            enSegundo({ if (sitioElegido != "tiempos") nube.restablecer(m, sitioElegido) else {
                val fallas = listOf("casaverde", "tiempos").mapNotNull { s -> try { nube.restablecer(m, s); null } catch (e: ErrorNube) { e } }
                if (fallas.size == 2) throw fallas[0] } }) {
                Bitacora.anotar(this, "pidió restablecer la contraseña (${sitioElegido})")
                decir("Te mandamos un mail a $m para elegir una contraseña nueva. Mirá también en spam.")
            }
        })
        raiz.addView(aviso)
        raiz.addView(boton("Otras formas de entrar") { otras.visibility = if (otras.visibility == View.GONE) View.VISIBLE else View.GONE })
        raiz.addView(otras)
        // Pidió acceso y todavía no se lo habían dado: se mira solo, sin escribir nada.
        val antes = Cuentas.de(this, "tiempos")
        if (antes.estado == C_ESPERA) { decir(avisoDeEntrada(antes)); enSegundo({ Cuentas.alDia(this, "tiempos") }) { if (it.estado == C_LISTA) adentro() } }
    }

    private fun adentro() {
        Bitacora.anotar(this, "entró con tiempos")
        startActivity(Intent(this, TiemposActivity::class.java)); finish()
    }

    /* ── pizarra-14: los avisos de Claude, de todo el ecosistema ── */

    private var avisosVista: LinearLayout? = null

    private fun pintarAvisos() {
        raiz.addView(subtitulo("🔔 Avisos de Claude"))
        raiz.addView(texto("Lo que Claude te avisa de ${if (nube.esTiempos) "todos los sitios" else nube.sitio.nombre}. Llegan solos como notificación (puede tardar hasta una hora). Tocar uno —acá, en la barra o en el widget— te lleva a lo que dice y lo marca leído. Cada sitio tiene su canal: lo silenciás o lo dejás sonar en «Configurar».", 13f, "#9AA0A6"))
        val lista = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        avisosVista = lista
        raiz.addView(lista)
        val fila = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fila.addView(boton("⟳ Traer") { traerAvisos() })
        fila.addView(boton("⚙ Configurar") { configurarAvisos() })
        fila.addView(boton("＋ Widget «Mis apps»") { ponerWidget(AppsWidget::class.java) })   // pizarra-92
        if (!nube.enSuCasa) fila.addView(boton("🔑 Entrar en todas") { startActivity(Intent(this, CuentasActivity::class.java)) })   // pizarra-95
        if (!nube.enSuCasa) fila.addView(boton("⬇ Instalar otra app") { startActivity(Intent(this, BajarActivity::class.java)) })   // pizarra-93
        fila.addView(boton("🔄 Versiones de las apps") { startActivity(Intent(this, VersionesActivity::class.java)) })   // pizarra-104
        raiz.addView(fila)
        raiz.addView(texto("WhatsApp se prende o se apaga en «Mis avisos por WhatsApp» de tu sitio.", 12f, "#6F757B").apply {
            setOnClickListener { abrir(nube.sitio.panel) }
        })
        Buzon.crearCanales(this)
        permisos()
        Alarmas.asegurarTrabajo(this)
        pintarListaAvisos(with(Buzon) { avisosGuardados })
        traerAvisos()
    }

    private fun traerAvisos() {
        enSegundo({ Buzon.ponerAlDia(this, nube) }) { pintarListaAvisos(it) }
    }

    private fun pintarListaAvisos(avisos: List<Aviso>) {
        val v = avisosVista ?: return
        v.removeAllViews()
        if (avisos.isEmpty()) { v.addView(texto("Todavía no hay avisos.", 13f, "#6F757B")); return }
        for (a in avisos.take(15)) {
            val cuando = instante(a.creado)?.let {
                java.time.format.DateTimeFormatter.ofPattern("dd/MM HH:mm").withZone(java.time.ZoneId.systemDefault()).format(java.time.Instant.ofEpochMilli(it))
            }.orEmpty()
            v.addView(texto("${if (a.leido) "" else "● "}${iconoTema(a.tema)} ${nombreSitio(a.sitio)} · $cuando\n${a.texto}", 14f,
                if (a.leido) "#8A8F98" else "#F2F2F2").apply {
                setPadding(0, dp(6), 0, dp(6))
                setOnClickListener {
                    if (!a.leido) enSegundo({ nube.marcarLeido(a.id) }) {
                        pintarListaAvisos(with(Buzon) { avisosGuardados }.map { x -> if (x.id == a.id) x.copy(leido = true) else x })
                    }
                    // pizarra-58: lleva a lo que dice el aviso (destinoDeAviso, el mismo de la barra y el widget).
                    destinoDeAviso(a).takeIf { it.isNotEmpty() }?.let { abrir(it) }
                }
            })
        }
    }

    /** La configuración de los avisos: la pantalla de notificaciones de la app,
     *  con un canal por sitio. Es de Android: no hay que inventar otra. */
    private fun configurarAvisos() {
        Buzon.crearCanales(this)
        try { startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)) }
        catch (e: ActivityNotFoundException) { decir("Buscá en Ajustes → Aplicaciones → Timón → Notificaciones.") }
    }

    /** Lo que queda abajo con una cuenta que no es de Tiempos. */
    private fun pintarCuenta() {
        raiz.addView(aviso)
        raiz.addView(texto("Entraste como ${nube.mail ?: "—"} (${nube.sitio.nombre}) · $SELLO", 12f, "#6F757B"))
        raiz.addView(boton("Abrir ${nube.sitio.nombre}") { abrir(nube.sitio.panel) })
        raiz.addView(boton("Salir") { nube.salir(); pintar() })
    }

    /* ── pizarra-2: dictar, hoy se puede, alarmas ── */

    private var dictado: EditText? = null
    private var hoyVista: LinearLayout? = null
    private var proponeVista: LinearLayout? = null
    private var alertasVista: TextView? = null

    private fun pintarTiempos() {
        // pizarra-32 (15-oct-2026, sugerir-22 de Tiempos): la IA sólo CONTESTA.
        // Mauro: «quiero que sea para hacer una consulta, como qué día tengo
        // odontólogo… no fue bueno editando». Lo escrito es una pregunta; la
        // foto de una factura abre el gasto de Tiempos (plata-16).
        raiz.addView(subtitulo("❓ Preguntale a la IA"))
        raiz.addView(texto("Escribí o dictá una pregunta: qué día tenés algo, qué tienen los chicos, cuánto se gastó. Con la foto de una factura, Timón abre el gasto y la IA lo llena.", 13f, "#9AA0A6"))
        val caja = EditText(this).apply {
            hint = "Ej.: ¿qué día tengo el odontólogo? · ¿qué tienen los chicos el jueves?"
            minLines = 2
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#6F757B"))
        }
        dictado = caja
        raiz.addView(caja)
        compartidoPendiente?.let { caja.setText(it); compartidoPendiente = null }
        val fila = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fila.addView(boton("📷 Foto de factura") { elegirCaptura() })
        raiz.addView(fila)
        capturaVista = texto("", 12f, "#9AA0A6")
        raiz.addView(capturaVista)
        pintarCaptura()
        raiz.addView(boton("✨ Seguir en Timón") { seguir() })
        // Los avisos de la pantalla van acá arriba, al lado del dictado.
        raiz.addView(aviso)

        // pizarra-11 (tiempos:V3): lo que Claude te propone. Aceptar es en Tiempos.
        raiz.addView(subtitulo("🤖 Claude propone"))
        proponeVista = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        raiz.addView(proponeVista)

        raiz.addView(subtitulo("⭐ Hoy se puede"))
        hoyVista = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        raiz.addView(hoyVista)

        raiz.addView(subtitulo("⏰ Alarmas y recordatorios"))
        alertasVista = texto("", 13f, "#C8CCD0")
        raiz.addView(alertasVista)
        permisos()
        cargarTiempos()
    }

    /* ── pizarra-7: Compartir desde otra app (Instagram, Facebook, TikTok…) ── */

    private var captura: Uri? = null
    private var capturaVista: TextView? = null
    private var compartidoPendiente: String? = null

    /** Lo que llegó por «Compartir»: el texto a la caja; una imagen, como captura. */
    private fun recibirCompartido(i: Intent?) {
        if (i?.action != Intent.ACTION_SEND) return
        i.action = null                                   // que girar la pantalla no lo repita
        val img = if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else @Suppress("DEPRECATION") (i.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri)
        if (img != null && (i.type ?: "").startsWith("image/")) guardarCaptura(img)
        val t = textoCompartido(i.getStringExtra(Intent.EXTRA_SUBJECT), i.getStringExtra(Intent.EXTRA_TEXT))
        Bitacora.anotar(this, "compartido: " + (if (img != null) "imagen " else "") + linksDe(t).map { redDe(it) })
        if (t.isNotEmpty()) {
            val caja = dictado
            if (caja == null) compartidoPendiente = t else caja.setText(t)
        }
        if (!nube.conSesion) { decir("Entrá con tu cuenta y lo compartido queda en la caja del dictado."); return }
        val links = linksDe(t)
        decir(when {
            captura != null -> "Factura lista: tocá ✨ Seguir en Timón y se abre el gasto."
            links.isNotEmpty() -> "La IA de Timón sólo contesta preguntas. Para guardar esto como deseo: Timón → Tareas → Deseos, ＋ Agregar."
            else -> "Escribí tu pregunta y tocá ✨ Seguir en Timón."
        })
    }

    private fun elegirCaptura() {
        val i = Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE)
        try { @Suppress("DEPRECATION") startActivityForResult(Intent.createChooser(i, "Foto de la factura"), PEDIDO_CAPTURA) }
        catch (e: ActivityNotFoundException) { decir("No hay dónde elegir una imagen en este teléfono.") }
    }

    /** Se copia ya: el permiso para leer lo compartido dura lo que dura esta pantalla. */
    private fun guardarCaptura(u: Uri) {
        try {
            val f = java.io.File(cacheDir, "captura.img")
            contentResolver.openInputStream(u)?.use { ent -> f.outputStream().use { ent.copyTo(it) } }
            captura = Uri.fromFile(f)
        } catch (e: Throwable) {
            Bitacora.anotar(this, "captura: no se pudo copiar: ${e.message}")
            decir("No pude leer esa imagen.")
        }
        pintarCaptura()
    }

    private fun pintarCaptura() {
        val v = capturaVista ?: return
        v.text = if (captura != null) "🧾 Factura lista · al tocar Seguir se sube y abre el gasto  (tocá acá para sacarla)" else ""
        v.visibility = if (captura != null) View.VISIBLE else View.GONE
        v.setOnClickListener { captura = null; pintarCaptura() }
    }

    private fun seguir() {
        val caja = dictado ?: return
        val t = caja.text.toString().trim()
        val c = captura
        if (c == null) {
            if (t.isEmpty()) { decir("Escribí una pregunta o agregá la foto de una factura."); return }
            abrir(urlDictado(t)); caja.setText(""); return
        }
        // Con una factura, el gasto: se sube acá y Tiempos la lee sin volver a subirla.
        decir("Subiendo la factura…")
        enSegundo({ Imagenes.subir(this, c) }) { url ->
            Bitacora.anotar(this, "factura subida")
            abrir(urlGasto(url))
            captura = null; pintarCaptura(); decir("")
        }
    }

    @Deprecated("Activity a secas, sin bibliotecas: es la forma que hay")
    override fun onActivityResult(pedido: Int, resultado: Int, datos: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(pedido, resultado, datos)
        if (pedido == PEDIDO_CAPTURA) { if (resultado == RESULT_OK) datos?.data?.let { guardarCaptura(it) }; return }
    }

    private fun cargarTiempos() {
        Alarmas.asegurarTrabajo(this)
        Alarmas.sincronizar(this) { m -> Bitacora.anotar(this, "alarmas: $m"); runOnUiThread { pintarAlertas() } }
        thread {
            val hoy = java.time.LocalDate.now().toString()
            val r = try { Result.success(posiblesDelDia(nube.deseos(), hoy)) } catch (e: Throwable) { Result.failure(e) }
            Bitacora.anotar(this, "hoy se puede: " + r.fold({ "${it.size}" }, { "error ${it.message}" }))
            runOnUiThread { pintarHoy(r) }
        }
        thread {
            val r = try { Result.success(nube.propuestas()) } catch (e: Throwable) { Result.failure(e) }
            Bitacora.anotar(this, "claude propone: " + r.fold({ "${it.size}" }, { "error ${it.message}" }))
            runOnUiThread { pintarPropone(r) }
        }
    }

    private fun pintarPropone(r: Result<List<Propuesta>>) {
        val v = proponeVista ?: return
        v.removeAllViews()
        val ps = r.getOrElse { v.addView(texto("No se pudo traer: ${it.message}", 13f, "#9AA0A6")); return }
        if (ps.isEmpty()) { v.addView(texto("Nada pendiente.", 13f, "#9AA0A6")); return }
        for (p in ps) {
            val cuando = listOf(p.dia, p.hora).filter { it.isNotEmpty() }.joinToString(" ")
            val que = (when (p.clase) { "consulta" -> "❓ "; "analisis" -> "📊 "; "deseo" -> "⭐ "; else -> "📅 " }) + p.titulo.ifEmpty { p.resumen }
            v.addView(texto(que + (if (cuando.isNotEmpty()) "  · $cuando" else ""), 14f, "#F2F2F2"))
        }
        v.addView(boton("Ver y aceptar en Timón") { abrir(TIEMPOS_URL) })
    }

    private fun pintarHoy(r: Result<List<Deseo>>) {
        val v = hoyVista ?: return
        v.removeAllViews()
        val lista = r.getOrElse { v.addView(texto(it.message ?: "No se pudo traer.", 13f, "#9AA0A6")); return }
        if (lista.isEmpty()) { v.addView(texto("Nada para hoy en los deseos. Se cargan desde Timón (un flyer, «me gustaría…»).", 13f, "#6F757B")); return }
        for (d in lista) {
            val hora = if (d.hi.isNotEmpty()) d.hi + (if (d.hf.isNotEmpty()) "–" + d.hf else "") + "  " else ""
            v.addView(texto(hora + d.titulo + (if (d.lugar.isNotEmpty()) " · " + d.lugar else "") +
                (if (d.fecha.isNotEmpty()) "  (sólo hoy)" else ""), 15f, "#F2F2F2").apply {
                setOnClickListener { abrir(TIEMPOS_URL) }
            })
        }
    }

    private fun pintarAlertas() {
        val v = alertasVista ?: return
        val zona = java.time.ZoneId.systemDefault()
        val prox = with(Alarmas) { paraProgramar(alertasGuardadas, System.currentTimeMillis(), zona) }
        val partes = mutableListOf<String>()
        if (prox.isEmpty()) partes.add("No hay ninguna por delante. Se crean dictando («poné una alarma…»).")
        prox.take(6).forEach { (a, _) -> partes.add((if (a.tipo == "alarma") "⏰ " else "🔔 ") + a.dia.substring(8) + "/" + a.dia.substring(5, 7) + " " + a.hora + "  " + a.texto) }
        if (!Alarmas.exactasPermitidas(this)) partes.add("⚠ Android no deja alarmas exactas: pueden sonar unos minutos tarde. Tocá acá para permitirlas.")
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            partes.add("⚠ Sin permiso de notificaciones no suena nada. Tocá acá.")
        v.text = partes.joinToString("\n")
        v.setOnClickListener { permisos(insistir = true) }
    }

    /** Notificaciones y alarmas exactas: se piden una vez; si se negaron, se manda a Ajustes. */
    private fun permisos(insistir: Boolean = false) {
        Bitacora.anotar(this, "permisos (insistir=$insistir)")
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            if (insistir && !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS) && pedidoYa)
                startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
            else { pedidoYa = true; requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 42) }
            return
        }
        if (insistir && !Alarmas.exactasPermitidas(this) && Build.VERSION.SDK_INT >= 31)
            startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")))
    }
    private var pedidoYa = false

    override fun onRequestPermissionsResult(pedido: Int, permisos: Array<out String>, resultados: IntArray) {
        super.onRequestPermissionsResult(pedido, permisos, resultados)
        pintarAlertas()
    }

    /** Tiempos se abre ADENTRO (pizarra-12); lo demás, en el navegador. */
    private fun abrir(url: String) {
        if (esDeTiempos(url)) { startActivity(Intent(this, TiemposActivity::class.java).putExtra(EXTRA_URL, url)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)); return }
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
        catch (e: ActivityNotFoundException) { decir("No hay navegador para abrir Timón.") }
    }

    private fun subtitulo(t: String) = texto(t, 18f, "#E8D3A2").apply { setPadding(0, dp(18), 0, dp(4)) }

    private fun pintarEleccion() {
        pintarTiempos()
        // pizarra-15: plegada. Se abre con un toque, y recién ahí la lista.
        val titulo = subtitulo("").apply { isClickable = true }
        val cuerpo = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        cuerpo.addView(texto("Tildá lo que querés en la pizarra. Desde el widget, tocar una tarea la tacha en Timón para todos; tocarla de nuevo la vuelve a pendiente.", 14f, "#C8CCD0"))
        val fila = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fila.addView(boton("⟳ Actualizar") { cargar() })
        fila.addView(boton("Poner el widget") { ponerWidget() })
        cuerpo.addView(fila)
        val lista = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; id = View.generateViewId() }
        cuerpo.addView(lista)
        cuerpo.addView(boton("Sacar las tachadas de la pizarra") { sacarTachadas() })
        pizarraTitulo = titulo
        pizarraCuerpo = cuerpo
        titulo.setOnClickListener { pizarraAbierta = !pizarraAbierta; pintarPliegue() }
        if (!nube.enSuCasa) { raiz.addView(titulo); raiz.addView(cuerpo) }   // pizarra-102: en su casa, el widget es «Hoy»
        else raiz.addView(boton("＋ Widget «Hoy»") { ponerWidget(HoyWidget::class.java) })
        pintarPliegue()
        // pizarra-101: quien tiene su casa aparte no ve nada que lea su teléfono ni que pida un permiso especial.
        if (!nube.enSuCasa) { pintarBodega(); pintarCasaVerde(); pintarLuces(); pintarEnlace() }
        raiz.addView(texto("Entraste como ${nube.mail ?: "—"} · $SELLO", 12f, "#6F757B"))
        raiz.addView(boton("🩺 Mandar diagnóstico a Claude") { mandarDiagnostico() })
        raiz.addView(boton("Salir") {
            nube.salir()
            Cache(this).filas = emptyList()
            PizarraWidget.dibujar(this); AgendaWidget.dibujar(this); HoyWidget.dibujar(this); AppsWidget.dibujar(this)
            pintar()
        })
        listaVista = lista
        cargar()
    }

    /* ── pizarra-70: el enlace CERCA, sin datos (Enlace.kt, general:C4) ──
       Dos Pizarras con el mismo código se hablan por el wi-fi de la casa o por
       Bluetooth en el auto, sin internet. El resultado se dice AL LADO. */
    private fun pintarEnlace() {
        raiz.addView(subtitulo("📡 Enlace cerca (sin datos)"))
        raiz.addView(texto("Para que tus teléfonos con Timón se avisen y se hablen: en la casa por el mismo wi-fi y en el auto por Bluetooth, sin datos; lejos, por internet. Los que entraron con una cuenta de Timón (la tuya o la de Florencia) se reconocen solos: no hace falta ningún código. Para el auto, emparejá los dos teléfonos UNA vez en los ajustes de Bluetooth de Android. Conviene dejarle a Timón la batería «sin restricciones».", 13f, "#9AA0A6"))
        val dice = texto("", 14f, "#E8D3A2")
        fun estado() { dice.text = if (EnlaceAjustes.prendido(this)) "Estado: ${EnlaceServicio.estado}" else "Apagado." }
        // pizarra-75 (Mauro: «un nombre más distintivo de cada dispositivo y un color diferente»).
        val nombre = texto("📱 Este teléfono se llama «${nombreDelTelefono(this)}» para los otros teléfonos.", 15f, "#F2F2F2")
        raiz.addView(nombre)
        val nuevoNombre = campo("Nombre nuevo (ej.: Note 9 · Hilux)", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS)
        raiz.addView(nuevoNombre)
        raiz.addView(boton("Ponerle este nombre") {
            val n = aliasValido(nuevoNombre.text.toString())
            if (n == null) { dice.text = "Un nombre de 2 a 40 letras, sin «|»."; return@boton }
            ponerAlias(this, n); Bitacora.anotar(this, "teléfono: nombre nuevo")
            nombre.text = "📱 Este teléfono se llama «$n» para los otros teléfonos."
            // pizarra-80: el nombre nuevo se publica y los demás lo ven en su próxima puesta al día.
            dice.text = "Listo. Los otros teléfonos lo van a ver con este nombre, y lo que le manden al nombre viejo le llega igual."
            thread { try { Charla.ponerAlDia(applicationContext) } catch (e: Throwable) { Bitacora.anotar(applicationContext, "nombre: ${e.javaClass.simpleName}") } }
            if (EnlaceAjustes.prendido(this)) { EnlaceServicio.detener(this); EnlaceServicio.arrancar(this) }
        })
        val prender = CheckBox(this).apply {
            text = "Prender el enlace en este teléfono"
            textSize = 15f
            setTextColor(Color.parseColor("#F2F2F2"))
            isChecked = EnlaceAjustes.prendido(this@MainActivity)
            setOnCheckedChangeListener { _, si ->
                EnlaceAjustes.prender(this@MainActivity, si)
                Bitacora.anotar(this@MainActivity, "enlace: ${if (si) "prendido" else "apagado"}")
                if (si) { permisosEnlace(); EnlaceServicio.arrancar(this@MainActivity) } else EnlaceServicio.detener(this@MainActivity)
                estado()
            }
        }
        raiz.addView(prender)
        // pizarra-83: lo congelado del plan «Timón» (§ 5 de ARQUITECTURA.md de datos): las
        // llamadas y el lector de Facebook vienen APAGADOS; su interruptor vive acá, a la vista.
        raiz.addView(CheckBox(this).apply {
            text = "📞 Llamadas entre teléfonos"
            textSize = 15f; setTextColor(Color.parseColor("#F2F2F2"))
            isChecked = Congelado.llamadas(this@MainActivity)
            setOnCheckedChangeListener { _, si ->
                Congelado.llamadas(this@MainActivity, si)
                Bitacora.anotar(this@MainActivity, "llamadas: ${if (si) "prendidas" else "apagadas"}")
            }
        })
        raiz.addView(CheckBox(this).apply {
            text = "👁 Lector de Facebook por la pantalla (el teléfono de captura)"
            textSize = 15f; setTextColor(Color.parseColor("#F2F2F2"))
            isChecked = Congelado.lector(this@MainActivity)
            setOnCheckedChangeListener { _, si ->
                Congelado.lector(this@MainActivity, si)
                Bitacora.anotar(this@MainActivity, "lector: ${if (si) "prendido" else "apagado"}")
            }
        })
        raiz.addView(texto("Las llamadas y el lector vienen apagados (plan Timón, 10-nov) hasta que lo central ande: se prenden acá cuando hagan falta.", 12f, "#6F757B"))
        // pizarra-75 (Mauro: «el código no creo que sea necesario dentro de aplicaciones que ya traen un usuario
        // y un logueo»): la llave sale de la cuenta. El código a mano queda para un teléfono sin cuenta de Tiempos.
        val llave = texto(if (EnlaceAjustes.porCuenta(this) != null) "🔐 Se reconoce con tu cuenta de Timón: sin código." else "🔐 Todavía no trajo la llave de la cuenta.", 14f, "#A8D5A2")
        raiz.addView(llave)
        if (EnlaceAjustes.porCuenta(this) == null && !EnlaceAjustes.usaAMano(this)) thread {
            val r = EnlaceAjustes.traerDeLaCuenta(this)
            runOnUiThread { llave.text = if (r == null) "🔐 Se reconoce con tu cuenta de Timón: sin código." else "🔐 $r" }
        }
        val avanzado = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        raiz.addView(boton("Avanzado: un teléfono sin cuenta de Timón") { avanzado.visibility = if (avanzado.visibility == View.GONE) View.VISIBLE else View.GONE })
        avanzado.addView(texto("Sólo si uno de los teléfonos no tiene cuenta de Timón: las dos tienen que usar el MISMO código a mano.", 13f, "#E8D3A2"))
        avanzado.addView(CheckBox(this).apply {
            text = "Usar el código a mano en este teléfono"; textSize = 14f; setTextColor(Color.parseColor("#F2F2F2"))
            isChecked = EnlaceAjustes.usaAMano(this@MainActivity)
            setOnCheckedChangeListener { _, si -> EnlaceAjustes.usarAMano(this@MainActivity, si); if (EnlaceAjustes.prendido(this@MainActivity)) { EnlaceServicio.detener(this@MainActivity); EnlaceServicio.arrancar(this@MainActivity) } }
        })
        avanzado.addView(texto("El código del enlace en este teléfono: ${codigoParaLeer(EnlaceAjustes.aMano(this))}", 15f, "#F2F2F2"))
        val otro = campo("Código del otro teléfono", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS)
        avanzado.addView(otro)
        avanzado.addView(boton("Usar ese código") {
            if (!EnlaceAjustes.usarCodigo(this, otro.text.toString())) { dice.text = "Eso no es un código: son 10 letras y números, como el que muestra el otro teléfono."; return@boton }
            Bitacora.anotar(this, "enlace: usa el código de otra Pizarra")
            if (EnlaceAjustes.prendido(this)) { EnlaceServicio.detener(this); EnlaceServicio.arrancar(this) }
            pintar()
        })
        raiz.addView(avanzado)
        val fila = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fila.addView(boton("Probar") {
            if (!EnlaceAjustes.prendido(this)) { dice.text = "Primero prendé el enlace."; return@boton }
            EnlaceServicio.enviar(this, org.json.JSONObject().put("v", VERSION_ENLACE).put("app", "pizarra").put("tipo", "prueba")
                .put("texto", "Prueba del enlace").put("t", System.currentTimeMillis()).put("de", nombreDelTelefono(this)))
            dice.text = "Mandé una prueba. En el otro teléfono tiene que aparecer un aviso. Estado: ${EnlaceServicio.estado}"
            // pizarra-72: la otra contesta; si en 6 s no contestó, se dice por qué puede ser.
            val desde = System.currentTimeMillis()
            dice.postDelayed({
                dice.text = if (EnlaceServicio.ultimoAcuseEn >= desde) EnlaceServicio.ultimoAcuse
                else "El otro teléfono no contestó. Estado: ${EnlaceServicio.estado}. Mirá que las dos tengan el enlace prendido y estén en el mismo wi-fi (o emparejadas por Bluetooth)."
            }, 6_000)
        })
        raiz.addView(fila)
        // pizarra-71: la radio (cerca, en vivo) y lo que manda el detector (cerca o por internet).
        val fila2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fila2.addView(boton("📻 Handy cerca") { startActivity(Intent(this, RadioActivity::class.java)) })
        fila2.addView(boton("🚙 En vivo") { startActivity(Intent(this, EnVivoActivity::class.java)) })
        raiz.addView(fila2)
        raiz.addView(dice)
        estado()
    }

    /** Bluetooth (Android 12+) y notificaciones: sin el primero el auto no conecta; sin el segundo no se ve nada. */
    private fun permisosEnlace() {
        val faltan = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 31 && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED)
            faltan.add(Manifest.permission.BLUETOOTH_CONNECT)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            faltan.add(Manifest.permission.POST_NOTIFICATIONS)
        if (faltan.isNotEmpty()) requestPermissions(faltan.toTypedArray(), 43)
    }

    /* ── pizarra-9: los mensajes de Airbnb a la bodega (Bodega.kt) ──
       Lo que Termux:API no pudo en este Xiaomi. Tres cosas a la vista: si
       Android le dio el acceso, si está el token, y qué subió por última vez. */
    private var bodegaVista: TextView? = null
    /* ── pizarra-24: las luces de remate, para los dos botoncitos del widget ── */
    private fun pintarLuces() {
        val luces = Luces(this)
        raiz.addView(subtitulo("💡 Luces de remate (en el widget)"))
        // pizarra-28 (13-oct, Flor: «al tocar Entrar a remate no hace nada»): el
        // mensaje iba arriba de todo, fuera de la vista. Ahora va ACÁ, debajo del
        // botón, y en el mismo color que un error si es un error.
        val dice = texto("", 14f, "#E8D3A2").apply { visibility = View.GONE }
        fun mostrar(t: String, error: Boolean = false) = runOnUiThread {
            dice.text = t; dice.visibility = View.VISIBLE
            dice.setTextColor(Color.parseColor(if (error) "#E08B8B" else "#E8D3A2"))
        }
        fun enFondo(trabajo: () -> Unit) = thread {
            try { trabajo() } catch (e: Throwable) {
                Bitacora.anotar(this, "luces: " + (e.message ?: e.toString()))
                mostrar(e.message ?: "Algo salió mal.", error = true)
            }
        }
        if (luces.conSesion) {
            raiz.addView(texto("Entraste con ${luces.mail}. Los botones «Entrada» y «Depósito» de arriba del widget prenden y apagan las luces; cada toque queda en el registro de remate, a tu nombre. De 8 a 23 la conexión se mantiene despierta, para que el botón reaccione enseguida.", 13f, "#9AA0A6"))
            val fila = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            fila.addView(boton("Ver cómo están") {
                mostrar("Preguntando…")
                enFondo {
                    val l = luces.luces()
                    mostrar(l.joinToString(" · ") { "${it.label}: ${when { it.enLinea == false -> "no contesta"; it.encendida == true -> "prendida"; it.encendida == false -> "apagada"; else -> "?" }}" })
                    runOnUiThread { PizarraWidget.dibujar(this) }
                }
            })
            fila.addView(boton("Salir de remate") { luces.salir(); Tibio.agendar(this); PizarraWidget.dibujar(this); pintar() })
            raiz.addView(fila)
            raiz.addView(dice)
            return
        }
        raiz.addView(texto("Para prender las luces desde el widget, entrá con tu cuenta de remate (la de rematetaller.github.io). La contraseña se usa una vez y no queda guardada; tu cuenta tiene que tener el permiso de luces.", 13f, "#9AA0A6"))
        val mail = campo("Mail de remate", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
        val clave = campo("Contraseña de remate", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        raiz.addView(mail)
        raiz.addView(conOjo(clave))
        raiz.addView(boton("Entrar a remate") {
            val m = mail.text.toString().trim(); val c = clave.text.toString()
            if (m.isEmpty() || c.isEmpty()) { mostrar("Falta el mail o la contraseña de remate.", true); return@boton }
            mostrar("Entrando a remate…")
            enFondo {
                luces.entrar(m, c)
                mostrar("Entraste. Preguntando cómo están las luces…")
                luces.luces()
                runOnUiThread {
                    Bitacora.anotar(this, "luces: entró a remate")
                    Tibio.agendar(this)                   // pizarra-26: tibia de 8 a 23
                    PizarraWidget.dibujar(this)
                    pintar()
                    decir("Listo: las luces responden.")
                }
            }
        })
        raiz.addView(boton("Olvidé la contraseña de remate") {
            val m = mail.text.toString().trim()
            if (m.isEmpty()) { mostrar("Escribí tu mail de remate arriba y tocá de nuevo.", true); return@boton }
            mostrar("Pidiendo el mail…")
            enFondo { luces.restablecer(m); mostrar("Te mandamos un mail a $m para elegir una contraseña nueva de remate. Mirá también en spam.") }
        })
        raiz.addView(dice)
    }

    /* ── pizarra-36: la cuenta de Casa Verde, para la lista de pedidos de alquiler ──
       Sólo hace falta en el teléfono de captura (el Redmi 13C). Mismo molde que
       la de remate: el resultado se dice AL LADO de los botones. */
    private fun pintarCasaVerde() {
        val cv = CuentaCasaVerde(this)
        raiz.addView(subtitulo("🏠 Pedidos de alquiler → Casa Verde"))
        val dice = texto("", 14f, "#E8D3A2").apply { visibility = View.GONE }
        fun mostrar(t: String, error: Boolean = false) = runOnUiThread {
            dice.text = t; dice.visibility = View.VISIBLE
            dice.setTextColor(Color.parseColor(if (error) "#E08B8B" else "#E8D3A2"))
        }
        fun enFondo(trabajo: () -> Unit) = thread {
            try { trabajo() } catch (e: Throwable) {
                Bitacora.anotar(this, "casaverde: " + (e.message ?: e.toString()))
                mostrar(e.message ?: "Algo salió mal.", error = true)
            }
        }
        if (cv.conSesion) {
            raiz.addView(texto("Entraste con ${cv.mail}. Las búsquedas de Facebook que coinciden van a «Pedidos de alquiler» de Casa Verde, que ve todo el equipo, y Casa Verde marca 🟢 las que caen en fechas libres." +
                (if (cv.ultimo.isNotEmpty()) "\nÚltimo: ${cv.ultimo}" else "") +
                (if (cv.respuestas.isNotEmpty()) "\nEn la lista: ${cv.respuestas}" else "") +
                "\nTodas las notificaciones de este teléfono van también a Casa Verde, con los códigos tapados, para que Claude las revise en la ronda: " +
                Notificaciones.estado(this), 13f, "#9AA0A6"))
            // pizarra-44: el lector de Facebook por accesibilidad (Pantalla.kt).
            raiz.addView(texto("Lector de Facebook: " + Pantalla.estado(this) +
                "\nEncendido, mientras recorrés un grupo guarda en silencio cada búsqueda de alojamiento que pasa, con sus fechas y cuántos son. Cuando tocás «Comentar», un cartel corto dice si hay lugar y la respuesta queda copiada: el teclado te la ofrece arriba y la pegás. Sólo lee y sólo dentro de Facebook: no toca nada.", 13f, "#9AA0A6"))
            if (!Pantalla.encendido(this)) raiz.addView(boton("Encender el lector de Facebook") {
                try { startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)) } catch (e: Exception) { }
                mostrar("En Accesibilidad: «Apps descargadas» → Timón · lector de Facebook → encender. Si sale «Ajuste restringido»: Ajustes → Apps → Timón → ⋮ → «Permitir ajustes restringidos», y volvé a probar.")
            })
            raiz.addView(boton("Abrir Pedidos de alquiler") { abrir(URL_PEDIDOS_CV) })
            raiz.addView(boton("Salir de Casa Verde") { cv.salir(); pintar() })
            raiz.addView(dice)
            return
        }
        raiz.addView(texto("Sólo en el teléfono que lee Facebook: entrá con tu cuenta de Casa Verde (la de casaverdecanas.com.br) para que los pedidos de alquiler vayan a su lista. La contraseña se usa una vez y no queda guardada.", 13f, "#9AA0A6"))
        val mail = campo("Mail de Casa Verde", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
        val clave = campo("Contraseña de Casa Verde", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        raiz.addView(mail)
        raiz.addView(conOjo(clave))
        raiz.addView(boton("Entrar a Casa Verde") {
            val m = mail.text.toString().trim(); val c = clave.text.toString()
            if (m.isEmpty() || c.isEmpty()) { mostrar("Falta el mail o la contraseña de Casa Verde.", true); return@boton }
            mostrar("Entrando a Casa Verde…")
            enFondo {
                cv.entrar(m, c)
                runOnUiThread { Bitacora.anotar(this, "casaverde: entró"); pintar(); decir("Listo: los pedidos van a la lista de Casa Verde.") }
            }
        })
        raiz.addView(boton("Olvidé la contraseña de Casa Verde") {
            val m = mail.text.toString().trim()
            if (m.isEmpty()) { mostrar("Escribí tu mail de Casa Verde arriba y tocá de nuevo.", true); return@boton }
            mostrar("Pidiendo el mail…")
            enFondo { cv.restablecer(m); mostrar("Te mandamos un mail a $m para elegir una contraseña nueva de Casa Verde. Mirá también en spam.") }
        })
        raiz.addView(dice)
    }

    private fun pintarBodega() {
        raiz.addView(subtitulo("📬 Mensajes de Airbnb → Claude"))
        val estado = texto("", 14f, "#C8CCD0"); bodegaVista = estado
        raiz.addView(estado)
        raiz.addView(boton("Dar acceso a notificaciones") { abrirAccesoNotificaciones() })
        val token = campo("Token de la bodega (lo pegás una vez)", android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD)
        raiz.addView(token)
        val fila = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fila.addView(boton("Guardar token") { guardarToken(token) })
        fila.addView(boton("Subir ahora") { subirAhora() })
        raiz.addView(fila)
        refrescarBodega()
    }

    private fun refrescarBodega() {
        val b = Bodega(this)
        val acceso = Bodega.tieneAcceso(this)
        bodegaVista?.text = listOf(
            if (acceso) "✔ Puede leer las notificaciones." else "✖ Todavía no puede leer las notificaciones. Si el interruptor sale gris: Ajustes → Aplicaciones → Timón → ⋮ → «Permitir ajustes restringidos», y volvé a tocar el botón.",
            if (b.conToken) "✔ Token de la bodega guardado." else "✖ Falta el token de la bodega (en Termux: cat ~/.config/bodega/token).",
            Bodega.escucha(this).let { e -> if (!acceso) "" else if (e.ultima == 0L) "✖ Android todavía no conectó el lector: tocá «Subir ahora» (lo apaga y lo prende para destrabarlo)." else "✔ Escucha: última notificación ${cuandoCorto(isoUtc(e.ultima), java.time.LocalDate.now())}, ${e.hoy} hoy." },
            "Último envío: " + b.ultimaSubida.ifEmpty { "todavía nada" },
            if (b.ultimoError.isNotEmpty()) "Último problema: ${b.ultimoError}" else "",
        ).filter { it.isNotEmpty() }.joinToString("\n")
    }

    private fun abrirAccesoNotificaciones() {
        Bitacora.anotar(this, "bodega: abre el acceso a notificaciones")
        val comp = ComponentName(this, LectorAirbnb::class.java)
        val directo = if (Build.VERSION.SDK_INT >= 30) Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
            .putExtra(android.provider.Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, comp.flattenToString()) else null
        for (i in listOfNotNull(directo, Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))) {
            try { startActivity(i); return } catch (e: Exception) { }
        }
        decir("Buscá «acceso a notificaciones» en Ajustes y prendé Timón.")
    }

    private fun guardarToken(campo: EditText) {
        // pizarra-10: copiado de la pantalla de Termux, un token largo llega
        // partido en renglones (Termux corta la línea al ancho de la pantalla)
        // y GitHub contesta 401. Un token no lleva espacios ni saltos: se sacan.
        val t = limpiarToken(campo.text.toString())
        if (t.length < 20) { decir("Pegá el token entero."); return }
        val b = Bodega(this)
        b.guardarToken(t)
        campo.setText("")
        decir("Probando el token…")
        enSegundo({ conError(b) { b.probar(); b.latir(Bodega.fallaActual(this), forzar = true) } }) {
            Bitacora.anotar(this, "bodega: token guardado y probado (${t.length} caracteres)")
            decir("Listo: la bodega contesta y ya latió.")
            refrescarBodega()
        }
    }

    /** El error queda ESCRITO en la sección, no sólo arriba de la pantalla
     *  (pizarra-10: Mauro tocaba «Subir ahora» y «no hacía nada»). */
    private fun <T> conError(b: Bodega, trabajo: () -> T): T = try {
        trabajo().also { b.ultimoError = "" }
    } catch (e: Throwable) {
        b.ultimoError = e.message ?: e.toString()
        runOnUiThread { refrescarBodega() }
        throw e
    }

    private fun subirAhora() {
        val b = Bodega(this)
        if (!b.conToken) { decir("Primero guardá el token de la bodega."); return }
        decir("Subiendo…")
        LectorAirbnb.reconectar(this)
        enSegundo({ conError(b) { b.latir(Bodega.fallaActual(this), forzar = true) } }) {
            decir(if (Bodega.tieneAcceso(this)) "Latió. Lo que esté en la barra de Airbnb sube enseguida." else "Latió, avisando que no puede leer: falta el acceso.")
            refrescarBodega()
        }
    }

    private var listaVista: LinearLayout? = null
    private var tareas: List<Tarea> = emptyList()
    private var pizarraAbierta = false
    private var pizarraTitulo: TextView? = null
    private var pizarraCuerpo: LinearLayout? = null

    /** El título dice cuántas hay en la pizarra, y una flecha si está abierta o no. */
    private fun pintarPliegue() {
        val fijadas = tareas.count { it.enMiPizarra && !it.hecho }
        pizarraTitulo?.text = (if (pizarraAbierta) "▾ " else "▸ ") + "📝 La pizarra" + (if (fijadas > 0) "  ($fijadas)" else "")
        pizarraCuerpo?.visibility = if (pizarraAbierta) View.VISIBLE else View.GONE
    }

    private fun cargar() {
        decir("Trayendo las tareas…")
        enSegundo({ nube.tareas() }) { t ->
            tareas = t
            pintarLista()
            decir(if (t.isEmpty()) "No hay tareas en Timón." else "")
            PizarraWidget.actualizarDesdeLaRed(this, null); AgendaWidget.actualizar(this, null); HoyWidget.actualizar(this, null)
        }
    }

    private fun pintarLista() {
        val lista = listaVista ?: return
        lista.removeAllViews()
        pintarPliegue()
        val porId = tareas.associateBy { it.id }
        for ((cat, grupo) in paraElegirPorCategoria(tareas)) {
          val enEsta = grupo.count { it.enMiPizarra }
          lista.addView(texto((CATEGORIAS[cat] ?: cat) + (if (enEsta > 0) "  · $enEsta en la pizarra" else ""), 15f, "#E8D3A2").apply {
              setPadding(0, dp(12), 0, dp(2)) })
          for (t in grupo) {
            val padre = t.parentId?.let { porId[it]?.titulo }
            val nombre = (if (padre != null) "$padre › " else "") + t.titulo +
                (if (t.alcance == "personal") "  · personal" else "") + (if (t.hecho) "  · hecha" else "")
            lista.addView(CheckBox(this).apply {
                text = nombre
                textSize = 15f
                setTextColor(Color.parseColor(if (t.hecho) "#8A8F98" else "#F2F2F2"))
                isChecked = t.enMiPizarra
                setPadding(0, dp(6), 0, dp(6))
                setOnCheckedChangeListener { caja, marcada ->
                    caja.isEnabled = false
                    enSegundo({ nube.fijar(t.id, marcada) }, {
                        caja.isEnabled = true
                        caja.isChecked = !marcada
                    }) {
                        caja.isEnabled = true
                        tareas = tareas.map { if (it.id == t.id) it.copy(enMiPizarra = marcada) else it }
                        pintarPliegue()
                        PizarraWidget.actualizarDesdeLaRed(this@MainActivity, null); AgendaWidget.actualizar(this@MainActivity, null); HoyWidget.actualizar(this@MainActivity, null)
                    }
                }
            })
          }
        }
    }

    private fun sacarTachadas() {
        val hechas = tareas.filter { it.enMiPizarra && it.hecho }
        if (hechas.isEmpty()) { decir("No hay tachadas en la pizarra."); return }
        decir("Sacando ${hechas.size}…")
        enSegundo({ hechas.forEach { nube.fijar(it.id, false) } }) { cargar() }
    }

    private fun ponerWidget(cual: Class<*> = PizarraWidget::class.java) {
        val m = getSystemService(AppWidgetManager::class.java)
        if (m != null && m.isRequestPinAppWidgetSupported) {
            m.requestPinAppWidget(ComponentName(this, cual), null, null)
        } else {
            decir("Mantené apretada la pantalla de inicio → Widgets → Timón.")
        }
    }

    /* ── Utilidades ── */

    /** Corre `trabajo` fuera de la pantalla y vuelve con el resultado o el error. */
    private fun <T> enSegundo(trabajo: () -> T, siFalla: (() -> Unit)? = null, listo: (T) -> Unit) {
        thread {
            try {
                val r = trabajo()
                runOnUiThread { listo(r) }
            } catch (e: Throwable) {
                Bitacora.anotar(this, "error: " + (e.message ?: e.toString()))
                runOnUiThread {
                    decir(e.message ?: "Algo salió mal.")
                    siFalla?.invoke()
                    if (e is ErrorNube && e.sinSesion && !nube.conSesion) pintar()
                }
            }
        }
    }

    private fun decir(t: String) {
        aviso.text = t
        aviso.visibility = if (t.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    private fun titulo(t: String) = texto(t, 26f, "#FFFFFF").apply { setPadding(0, 0, 0, dp(10)) }

    private fun texto(t: String, tam: Float, color: String) = TextView(this).apply {
        text = t
        textSize = tam
        setTextColor(Color.parseColor(color))
        setPadding(0, dp(6), 0, dp(6))
    }

    private fun campo(pista: String, tipo: Int) = EditText(this).apply {
        hint = pista
        inputType = tipo
        setTextColor(Color.WHITE)
        setHintTextColor(Color.parseColor("#6F757B"))
    }

    /** pizarra-18: el ojo 👁 para ver la contraseña mientras se tipea, como en
     *  los cinco sitios (Mauro: «en todos los sitios»). El campo y el ojo en un
     *  renglón; tocar el ojo alterna entre ver y ocultar, y el cursor queda al
     *  final para seguir escribiendo. */
    private fun conOjo(clave: EditText): LinearLayout {
        val oculta = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        val visible = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        val ojo = boton("👁") {}.apply {
            contentDescription = "Mostrar la contraseña"
            setBackgroundColor(Color.TRANSPARENT)
        }
        ojo.setOnClickListener {
            val ver = clave.inputType == oculta
            clave.inputType = if (ver) visible else oculta
            clave.setSelection(clave.text.length)
            ojo.text = if (ver) "🙈" else "👁"
            ojo.contentDescription = if (ver) "Ocultar la contraseña" else "Mostrar la contraseña"
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(clave, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(ojo, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
    }

    private fun boton(t: String, alTocar: () -> Unit) = Button(this).apply {
        text = t
        isAllCaps = false
        gravity = Gravity.CENTER
        setOnClickListener { alTocar() }
    }
}
