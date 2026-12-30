package com.maurogasta.pizarra

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import kotlin.concurrent.thread

// ─────────────────────────────────────────────────────────────────────────────
// Camioneta.kt — Lo que avisa la app de la Hilux, por internet, a los otros
// teléfonos. Sello: pizarra-108
//
// Hasta pizarra-107 esto era la parte «lejos» del enlace entre teléfonos. El
// 30-dic-2026 Mauro sacó la parte «cerca» («Eliminemos todo lo de la conexión
// cerca de wifi y Bluetooth... No tuvo utilidad»): un servicio siempre prendido
// que escuchaba en el wi-fi y el Bluetooth, sin comprobar quién se conectaba.
// **La app ya no abre ninguna puerta en la red** (`SinConexionCercaTest`).
// Queda lo que va por la base de Timón, con la cuenta de cada uno:
//   · un EVENTO (empezó o terminó un viaje, algo fuera de lo normal) se guarda
//     en `enlace/<par>/cosas/e-<t>` y despierta a los otros teléfonos («todo»);
//   · el VIVO (velocidad, km, RPM) sube SÓLO si alguien lo mira: la pantalla
//     «En vivo» deja `mira` cada minuto mientras está abierta, y el teléfono de
//     la camioneta escribe `vivo` cada 10 s mientras vea una `mira` reciente.
//
// `par` es un resumen del código de la familia (`enlace_llave/familia`, reglas
// v22): el código no sale del teléfono. Las colecciones y las reglas no cambian.
//
// Cupo: un evento, 1 escritura y 1 lectura por teléfono. Mirar en vivo, 6
// lecturas y 7 escrituras por minuto. Ponerse al día cada 10 minutos, 1 lectura.
// Lo de cada uno se borra a los 7 días. **Ninguna coordenada**: `mensajeDeApp`
// las saca y la regla sólo deja los campos de `CAMPOS_ENLACE`.
// ─────────────────────────────────────────────────────────────────────────────

const val VERSION_ENLACE = 1
const val LARGO_MAXIMO = 4096
const val LARGO_CODIGO = 10
private const val LETRAS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"   // sin 0/O ni 1/I: se dictan sin dudas
const val PAQUETE_HILUX = "uy.gasta.sitd_hilux"
/** La firma de la app de la Hilux (`empaquetado` de `proyectos/hilux`): si allá cambia, cambia acá. */
const val HUELLA_HILUX = "E494A3F3F8D349E4FED167FFF6AB2684B0F7C577E1F2E348FDF858266D8425F2"
const val AUTORIDAD_ENLACE = "com.maurogasta.pizarra.enlace"
const val CANAL_CAMIONETA = "camioneta"
const val COLECCION_ENLACE = "enlace"
const val SUBCOLECCION_ENLACE = "cosas"
/** Cada cuánto sube el vivo mientras alguien mira. */
const val VIVO_LEJOS_CADA_MS = 10_000L
/** Una `mira` vale esto: la pantalla la renueva cada minuto. */
const val MIRA_VALE_MS = 90_000L
const val MIRA_CADA_MS = 60_000L
const val VIDA_ENLACE_MS = 7 * 24 * 3600_000L
/** Los tipos que viajan por la base. */
val TIPOS_LEJOS = setOf("evento", "prueba", "vivo", "mira")
/** Los campos de un documento de `enlace/`: los mismos que deja la regla v21 de Tiempos. */
val CAMPOS_ENLACE = listOf("de", "dispositivo", "tipo", "app", "titulo", "texto", "kmh", "km", "rpm", "marcha", "t", "creadoEn")

/** Un código nuevo, al azar. */
fun codigoNuevo(azar: SecureRandom = SecureRandom()): String =
    (1..LARGO_CODIGO).map { LETRAS[azar.nextInt(LETRAS.length)] }.joinToString("")

/** Lo que alguien tecleó, en la forma del código: mayúsculas, sin espacios ni guiones. `null` si no es un código. */
fun normalizarCodigo(t: String): String? {
    val c = t.uppercase().filter { !it.isWhitespace() && it != '-' && it != '·' && it != '.' }
    return if (c.length == LARGO_CODIGO && c.all { it in LETRAS }) c else null
}

/** El par: un resumen del código, el mismo en todos los teléfonos de la familia. Nunca el código. */
fun parDe(codigo: String): String =
    MessageDigest.getInstance("SHA-256").digest("pizarra-enlace-par:$codigo".toByteArray())
        .joinToString("") { "%02x".format(it) }.take(16)

/** El documento de un mensaje: `e-<t>` para un evento, `vivo` y `mira` fijos (se pisan). */
fun idEnlace(o: JSONObject): String? = when (o.optString("tipo")) {
    "evento", "prueba" -> "e-" + o.optLong("t")
    "vivo" -> "vivo"
    "mira" -> "mira"
    else -> null
}

/** Escribir un mensaje en la base, con la forma exacta de la regla. `de` es la cuenta; el teléfono va en `dispositivo`. */
fun cuerpoEnlace(docs: String, par: String, uid: String, o: JSONObject): JSONObject? {
    val id = idEnlace(o) ?: return null
    fun s(v: String) = JSONObject().put("stringValue", v)
    fun n(v: Long) = JSONObject().put("integerValue", v.toString())
    val f = JSONObject().put("de", s(uid)).put("dispositivo", s(o.optString("de").take(60)))
        .put("tipo", s(o.optString("tipo"))).put("t", n(o.optLong("t")))
    if (o.has("app")) f.put("app", s(o.optString("app").take(20)))
    if (o.has("titulo")) f.put("titulo", s(o.optString("titulo").take(80)))
    if (o.has("texto")) f.put("texto", s(o.optString("texto").take(300)))
    if (o.has("kmh")) f.put("kmh", JSONObject().put("doubleValue", o.optDouble("kmh")))
    if (o.has("km")) f.put("km", JSONObject().put("doubleValue", o.optDouble("km")))
    if (o.has("rpm")) f.put("rpm", n(o.optDouble("rpm").toLong()))
    if (o.has("marcha")) f.put("marcha", n(o.optLong("marcha")))
    val w = JSONObject().put("update", JSONObject().put("name", "$docs/$COLECCION_ENLACE/$par/$SUBCOLECCION_ENLACE/$id").put("fields", f))
        .put("updateTransforms", JSONArray().put(JSONObject().put("fieldPath", "creadoEn").put("setToServerValue", "REQUEST_TIME")))
    // Un evento nunca pisa a otro; el vivo y la mira se pisan a propósito.
    if (id.startsWith("e-")) w.put("currentDocument", JSONObject().put("exists", false))
    return JSONObject().put("writes", JSONArray().put(w))
}

/**
 * pizarra-75 (reglas v22 de Tiempos): la llave sale de la CUENTA, no de un código a mano. Es un
 * código como los de siempre, guardado una vez en `enlace_llave/familia`; lo crea el primer teléfono que lo
 * pide, sin pisar uno que ya esté, y nadie lo cambia. Lo leen sólo los miembros: el agente no.
 */
const val COLECCION_LLAVE = "enlace_llave"
fun cuerpoLlaveFamilia(docs: String, uid: String, codigo: String): JSONObject =
    JSONObject().put("writes", JSONArray().put(JSONObject()
        .put("update", JSONObject().put("name", "$docs/$COLECCION_LLAVE/familia").put("fields", JSONObject()
            .put("codigo", JSONObject().put("stringValue", codigo)).put("creadoPor", JSONObject().put("stringValue", uid))))
        .put("updateTransforms", JSONArray().put(JSONObject().put("fieldPath", "creadoEn").put("setToServerValue", "REQUEST_TIME")))
        .put("currentDocument", JSONObject().put("exists", false))))

/** El código guardado en la respuesta de un batchGet de `enlace_llave/familia`, si está y tiene forma. */
fun codigoDeLlave(r: JSONArray): String? =
    r.optJSONObject(0)?.optJSONObject("found")?.optJSONObject("fields")?.optJSONObject("codigo")?.optString("stringValue")
        ?.let { normalizarCodigo(it) }

/** Lo que llegó después de [desde] (por `t`, sin índice compuesto). */
fun consultaEnlace(desde: Long, antes: Long? = null): JSONObject {
    fun filtro(op: String, v: Long) = JSONObject().put("fieldFilter", JSONObject()
        .put("field", JSONObject().put("fieldPath", "t")).put("op", op).put("value", JSONObject().put("integerValue", v.toString())))
    val donde = if (antes == null) filtro("GREATER_THAN", desde) else filtro("LESS_THAN", antes)
    return JSONObject().put("structuredQuery", JSONObject()
        .put("from", JSONArray().put(JSONObject().put("collectionId", SUBCOLECCION_ENLACE)))
        .put("where", donde)
        .put("orderBy", JSONArray().put(JSONObject().put("field", JSONObject().put("fieldPath", "t")).put("direction", "ASCENDING")))
        .put("limit", 40))
}

/** Un documento de la base, de vuelta como mensaje del enlace (`de` = el teléfono, `uid` = la cuenta). */
fun enlaceDeDoc(d: JSONObject): JSONObject? {
    val f = d.optJSONObject("fields") ?: return null
    fun s(k: String) = f.optJSONObject(k)?.optString("stringValue")
    fun n(k: String) = f.optJSONObject(k)?.let { it.optString("integerValue").toLongOrNull() ?: it.optDouble("doubleValue", Double.NaN).takeIf { x -> !x.isNaN() }?.toLong() }
    fun dbl(k: String) = f.optJSONObject(k)?.let { if (it.has("doubleValue")) it.optDouble("doubleValue") else it.optString("integerValue").toDoubleOrNull() }
    val tipo = s("tipo") ?: return null
    if (tipo !in TIPOS_LEJOS) return null
    val o = JSONObject().put("v", VERSION_ENLACE).put("tipo", tipo).put("t", n("t") ?: return null)
        .put("de", s("dispositivo").orEmpty()).put("uid", s("de").orEmpty()).put("por", "internet")
        .put("id", d.optString("name").substringAfterLast('/'))
    s("app")?.let { o.put("app", it) }; s("titulo")?.let { o.put("titulo", it) }; s("texto")?.let { o.put("texto", it) }
    dbl("kmh")?.let { o.put("kmh", it) }; dbl("km")?.let { o.put("km", it) }
    n("rpm")?.let { o.put("rpm", it) }; n("marcha")?.let { o.put("marcha", it) }
    return o
}

fun enlaceDeConsulta(r: JSONArray): List<JSONObject> =
    (0 until r.length()).mapNotNull { r.optJSONObject(it)?.optJSONObject("document")?.let { d -> enlaceDeDoc(d) } }

/** Un evento de OTRO teléfono que todavía no se mostró. */
fun esParaMostrar(o: JSONObject, miTelefono: String, ultimoVisto: Long): Boolean =
    o.optString("tipo") in setOf("evento", "prueba") && o.optString("de") != miTelefono && o.optLong("t") > ultimoVisto

/** Alguien (otro teléfono) está mirando en vivo, según su última `mira`. */
fun alguienMira(mira: JSONObject?, miTelefono: String, ahora: Long): Boolean =
    mira != null && mira.optString("de") != miTelefono && ahora - mira.optLong("t") in -MIRA_VALE_MS..MIRA_VALE_MS

/** Lo que puede mandar otra app por la puerta local. */
val TIPOS_DE_APP = setOf("vivo", "evento", "prueba")

/**
 * Lo que manda la app de la Hilux, leído con desconfianza: sólo `tipo` conocido,
 * campos de texto y números chicos, y SIN coordenadas aunque vinieran (la posición
 * de la camioneta no viaja por acá). Le pone `v`, `app`, `t` y `de`.
 */
fun mensajeDeApp(app: String, json: String, de: String, ahora: Long): JSONObject? {
    if (json.length > LARGO_MAXIMO) return null
    val o = try { JSONObject(json) } catch (e: Throwable) { return null }
    val tipo = o.optString("tipo")
    if (tipo !in TIPOS_DE_APP) return null
    val salida = JSONObject().put("v", VERSION_ENLACE).put("app", app).put("tipo", tipo).put("t", ahora).put("de", de.take(60))
    for (k in o.keys()) {
        if (k in setOf("v", "app", "tipo", "t", "de") || k.lowercase() in setOf("lat", "lon", "latitud", "longitud", "posicion")) continue
        when (val x = o.get(k)) {
            is String -> salida.put(k.take(30), x.take(300))
            is Number, is Boolean -> salida.put(k.take(30), x)
        }
    }
    return salida
}

/** El renglón de la notificación quieta de un «vivo»: «🚙 82 km/h · 2.100 RPM · 5.ª · 34,2 km». */
fun textoVivo(o: JSONObject): String {
    val partes = mutableListOf<String>()
    if (o.has("kmh")) partes.add("${o.optDouble("kmh").let { Math.round(it) }} km/h")
    if (o.has("rpm")) partes.add("${o.optDouble("rpm").let { (Math.round(it / 10) * 10).toInt() }.let { "%,d".format(it).replace(',', '.') }} RPM")
    if (o.has("marcha")) partes.add("${o.optInt("marcha")}.ª")
    if (o.has("km")) partes.add("%.1f km".format(java.util.Locale.ROOT, o.optDouble("km")).replace('.', ','))
    val titulo = if (o.optString("app") == "hilux") "🚙" else "📡"
    return "$titulo " + (if (partes.isEmpty()) o.optString("texto", "en vivo").take(120) else partes.joinToString(" · "))
}

/** El texto de un «evento», para la notificación que suena. */
fun textoEvento(o: JSONObject): Pair<String, String> {
    val titulo = o.optString("titulo").ifEmpty { if (o.optString("app") == "hilux") "🚙 Hilux" else "Otro teléfono" }.take(80)
    val cuerpo = o.optString("texto").take(300)
    return titulo to (if (o.optString("de").isNotEmpty()) "$cuerpo\n· desde ${o.optString("de")}" else cuerpo)
}

/** Si un evento es de los que tienen que sonar (todos, salvo una prueba: ésa avisa sin hacer ruido de más). */
fun suena(o: JSONObject): Boolean = o.optString("tipo") == "evento"

/** La huella SHA-256 de un certificado, en mayúsculas y sin dos puntos, como `HUELLA_HILUX`. */
fun huellaDe(certificado: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(certificado).joinToString("") { "%02X".format(it) }

/** Si este teléfono manda y recibe lo de la camioneta, y la llave de la familia. Vive en «enlace», fuera de las copias. */
object CamionetaAjustes {
    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("enlace", Context.MODE_PRIVATE)
    fun prendido(c: Context) = prefs(c).getBoolean("prendido", false)
    fun prender(c: Context, v: Boolean) = prefs(c).edit().putBoolean("prendido", v).apply()
    /** El código de la familia: se trae una vez de la cuenta y queda en el teléfono. En un hilo; tira si no se puede. */
    fun codigo(c: Context): String = prefs(c).getString("codigoCuenta", null)
        ?: Nube(c).llaveFamilia().also { prefs(c).edit().putString("codigoCuenta", it).apply() }

    /** pizarra-108: lo que dejó la conexión cerca en el teléfono (avisos, canales, ajustes, contadores). Una vez. */
    fun limpiarLoDeCerca(c: Context) {
        val p = prefs(c)
        if (p.getBoolean("sinCerca", false)) return
        try {
            val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            listOf(7070, 7071, 7072).forEach { nm.cancel(it) }
            listOf("enlace", "enlace_eventos").forEach { nm.deleteNotificationChannel(it) }
            Salud.olvidar(c) { it.startsWith("enlace.") || it.startsWith("voz.") || it.contains("acuse") }
            java.io.File(c.cacheDir, "recibiendo").deleteRecursively()
            p.edit().remove("codigo").remove("usarAMano").remove("radio").remove("btConocido").putBoolean("sinCerca", true).apply()
        } catch (e: Throwable) { }
    }
}

object Camioneta {
    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("enlace_lejos", Context.MODE_PRIVATE)
    @Volatile private var mirandoHasta = 0L
    @Volatile private var ultimoVivo = 0L
    @Volatile private var ultimaMirada = 0L

    /** Hace falta una cuenta de Tiempos y tenerlo prendido. */
    fun puede(c: Context): Boolean = try {
        CamionetaAjustes.prendido(c) && Nube(c).let { it.conSesion && it.esTiempos } && !Nube.sinRed
    } catch (e: Throwable) { false }

    private fun par(c: Context) = parDe(CamionetaAjustes.codigo(c))

    /** Lo que manda la app de la camioneta. Devuelve si va a intentarlo o si no corresponde. En su hilo, nunca tira. */
    fun mandar(c: Context, o: JSONObject): Boolean {
        if (!puede(c)) return false
        val app = c.applicationContext
        val tipo = o.optString("tipo")
        if (tipo == "vivo") {
            val ahora = System.currentTimeMillis()
            // ¿Alguien mira? Se pregunta una vez por minuto mientras hay vivo.
            if (ahora - ultimaMirada >= MIRA_CADA_MS) {
                ultimaMirada = ahora
                thread(name = "camioneta-mira") {
                    try {
                        val m = Nube(app).enlaceLeer(par(app), "mira")
                        if (alguienMira(m, nombreDelTelefono(app), System.currentTimeMillis())) mirandoHasta = m!!.optLong("t") + MIRA_VALE_MS
                    } catch (e: Throwable) { }
                }
            }
            if (ahora > mirandoHasta || ahora - ultimoVivo < VIVO_LEJOS_CADA_MS) return true
            ultimoVivo = ahora
        } else if (tipo !in setOf("evento", "prueba")) return false
        thread(name = "camioneta") {
            try {
                val n = Nube(app)
                n.enlaceEscribir(par(app), o)
                if (tipo != "vivo") {
                    n.avisarCambio("todo")
                    Bitacora.anotar(app, "camioneta: salió un aviso")
                }
            } catch (e: Throwable) { Bitacora.anotar(app, "camioneta: no subió (${e.message?.take(80) ?: e.javaClass.simpleName})") }
        }
        return true
    }

    /** Lo que dejó el otro teléfono en la base: los eventos suenan, una `mira` despierta el vivo. Lo llama Despertar (la parte «camioneta»). */
    fun ponerAlDia(c: Context) {
        if (!puede(c)) return
        val app = c.applicationContext
        val p = prefs(app)
        val yo = nombreDelTelefono(app)
        val n = Nube(app)
        val par = par(app)
        // La primera vez, sólo lo de la última hora: no suena una semana entera de golpe.
        val visto = p.getLong("visto", System.currentTimeMillis() - 3600_000L)
        var max = visto
        for (o in n.enlaceNuevos(par, visto)) {
            max = maxOf(max, o.optLong("t"))
            when {
                o.optString("tipo") == "mira" && alguienMira(o, yo, System.currentTimeMillis()) -> mirandoHasta = o.optLong("t") + MIRA_VALE_MS
                esParaMostrar(o, yo, visto) -> mostrar(app, o)
            }
        }
        p.edit().putLong("visto", max).apply()
        // Una vez por día, lo mío de más de 7 días se borra.
        val ahora = System.currentTimeMillis()
        if (ahora - p.getLong("limpio", 0L) > 24 * 3600_000L) {
            p.edit().putLong("limpio", ahora).apply()
            try { n.enlaceBorrarViejos(par, ahora - VIDA_ENLACE_MS) } catch (e: Throwable) { }
        }
    }

    /** La pantalla «En vivo» avisa que mira; la primera vez, además despierta al detector. */
    fun mirar(c: Context, despertar: Boolean) {
        val app = c.applicationContext
        val n = Nube(app)
        n.enlaceEscribir(par(app), JSONObject().put("tipo", "mira").put("t", System.currentTimeMillis()).put("de", nombreDelTelefono(app)))
        if (despertar) n.avisarCambio("todo")
    }

    /** El último vivo del detector, por la base. */
    fun vivo(c: Context): JSONObject? = Nube(c.applicationContext).enlaceLeer(par(c), "vivo")

    /** Un evento de la camioneta: una notificación que suena. */
    private fun mostrar(c: Context, o: JSONObject) {
        try {
            val m = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            m.createNotificationChannel(NotificationChannel(CANAL_CAMIONETA, "La camioneta", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Un viaje que empezó o terminó, o algo fuera de lo normal."
            })
            val abrir = PendingIntent.getActivity(c, 0, Intent(c, EnVivoActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
            val (titulo, cuerpo) = textoEvento(o)
            m.notify(("enlace:" + o.optLong("t")).hashCode(), Notification.Builder(c, CANAL_CAMIONETA)
                .setSmallIcon(android.R.drawable.stat_notify_more).setContentTitle(titulo).setContentText(cuerpo.lineSequence().first())
                .setStyle(Notification.BigTextStyle().bigText(cuerpo)).setAutoCancel(true).setContentIntent(abrir).build())
            Bitacora.anotar(c, "camioneta: llegó un aviso desde ${o.optString("de")}")
        } catch (e: Throwable) { }
    }
}

/**
 * La puerta local: la app de la Hilux de ESTE teléfono deja acá lo que quiere avisar (una línea, `contentResolver.insert`).
 * **Sólo la atiende a ella, por su paquete Y por la huella de su firma**; lo que llega se lee con desconfianza (`mensajeDeApp`)
 * y no deja leer nada: sólo `insert`. El nombre de la puerta no cambia: lo usa la app de la Hilux ya instalada.
 */
class CamionetaProveedor : ContentProvider() {
    override fun onCreate() = true

    override fun insert(uri: Uri, valores: ContentValues?): Uri? {
        val c = context ?: return null
        val quien = callingPackage
        if (quien != PAQUETE_HILUX || HUELLA_HILUX !in huellasDe(c, quien)) {
            Bitacora.anotar(c, "camioneta: la puerta rechazó a ${quien ?: "alguien sin nombre"}")
            return null
        }
        if (!CamionetaAjustes.prendido(c)) return null
        val o = mensajeDeApp("hilux", valores?.getAsString("mensaje").orEmpty(), nombreDelTelefono(c), System.currentTimeMillis()) ?: return null
        return if (Camioneta.mandar(c, o)) uri else null
    }

    override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
}

/** «🚙 En vivo»: el viaje de la camioneta, por internet, mientras esta pantalla está abierta. */
class EnVivoActivity : Activity() {
    private lateinit var dice: TextView
    private lateinit var como: TextView
    private val reloj = Handler(Looper.getMainLooper())
    private var ultimaMira = 0L
    @Volatile private var ultimo: JSONObject? = null

    override fun onCreate(estado: Bundle?) {
        super.onCreate(estado)
        val d = resources.displayMetrics.density
        val caja = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding((20 * d).toInt(), (18 * d).toInt(), (20 * d).toInt(), (12 * d).toInt()) }
        caja.addView(TextView(this).apply { text = "🚙 En vivo"; textSize = 18f; setTypeface(typeface, android.graphics.Typeface.BOLD) })
        dice = TextView(this).apply { textSize = 22f; gravity = Gravity.CENTER; setPadding(0, (16 * d).toInt(), 0, (8 * d).toInt()) }
        caja.addView(dice)
        como = TextView(this).apply { textSize = 13f; setTextColor(Color.parseColor("#8A8F98")); gravity = Gravity.CENTER }
        caja.addView(como)
        caja.addView(Button(this).apply { text = "Cerrar"; setOnClickListener { finish() } })
        setContentView(caja)
        window.setLayout((resources.displayMetrics.widthPixels * 0.92).toInt(), WindowManager.LayoutParams.WRAP_CONTENT)
        if (!CamionetaAjustes.prendido(this)) { dice.text = "—"; como.text = "Los avisos de la camioneta están apagados: prendelos en los ajustes de Timón."; return }
        tic()
    }

    private fun tic() {
        val ahora = System.currentTimeMillis()
        // Mira cada minuto (la primera vez despierta al detector) y trae el vivo cada 10 s.
        if (Camioneta.puede(this) && ahora - (ultimo?.optLong("leido") ?: 0L) >= VIVO_LEJOS_CADA_MS) {
            val despertar = ultimaMira == 0L
            val mirar = ahora - ultimaMira >= MIRA_CADA_MS
            if (mirar) ultimaMira = ahora
            ultimo = (ultimo ?: JSONObject()).put("leido", ahora)
            val app = applicationContext
            thread(name = "en-vivo") {
                try {
                    if (mirar) Camioneta.mirar(app, despertar)
                    Camioneta.vivo(app)?.let { ultimo = it.put("leido", System.currentTimeMillis()) }
                } catch (e: Throwable) { }
            }
        }
        val o = ultimo?.takeIf { it.has("tipo") }
        if (o == null || ahora - o.optLong("t") > 5 * 60_000L) {
            dice.text = "Todavía nada"
            como.text = "Aparece cuando la camioneta está midiendo un viaje y su teléfono tiene prendidos estos avisos y señal (cada 10 segundos)."
        } else {
            dice.text = textoVivo(o)
            val hace = ((ahora - o.optLong("t")) / 1000).coerceAtLeast(0)
            como.text = "desde ${o.optString("de")} · hace $hace s"
        }
        reloj.postDelayed({ tic() }, 1_000)
    }

    override fun onDestroy() { reloj.removeCallbacksAndMessages(null); super.onDestroy() }
}
