package com.maurogasta.pizarra

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

// ─────────────────────────────────────────────────────────────────────────────
// Conversaciones.kt — Con QUIÉN se habla. Lógica pura, sin Android. Sello: pizarra-94
//
// Mauro, 23-dic-2026: «es muy complicado entender lo que sucede y cómo se manda
// un mensaje, los mensajes recibidos… Hace falta una reestructuración en base a
// las funcionalidades de esta aplicación que le dé utilidad real».
//
// Desde pizarra-76 una conversación era entre DOS APARATOS: cinco pestañas para
// dos personas, y a cada teléfono le aparecía lo que era para otro. Ahora se
// habla con PERSONAS, como en cualquier app de mensajes:
//
//   «<uid>|*»       una persona, con todos sus teléfonos;
//   «<uid>|Claude»  Claude;
//   «<yo>|*»        «Mis otros teléfonos»: lo que uno se pasa de uno a otro.
//
// Lo que es para otro NO se muestra. El teléfono desde el que se escribió queda
// como un dato chiquito, y sólo cuando la persona usa más de uno.
// En la base no cambia nada: `para` sigue siendo «uid|teléfono» o «uid|*», y lo
// viejo (dirigido a un aparato, o a todos) se lee en la conversación que le toca.
// ─────────────────────────────────────────────────────────────────────────────

/** La dirección de una persona: todos sus teléfonos. */
fun claveDePersona(uid: String) = "$uid|*"

/** La dirección de un teléfono: «<uid>|<nombre del teléfono>». */
fun claveDe(uid: String, dispositivo: String) = "$uid|$dispositivo"

/** pizarra-91 (reglas v30 de Timón): lo que escribe el chat de Claude. La regla no deja que otro firme así con su cuenta. */
const val APARATO_CLAUDE = "Claude"

/** Desde el sitio (no desde un teléfono) los mensajes salen firmados así. */
const val APARATO_WEB = "Timón"

/** Con quién se habla. `clave` es lo que va en `para`. */
data class Conversacion(val clave: String, val nombre: String, val ultimo: Mensaje? = null, val sinLeer: Int = 0) {
    val uid: String get() = clave.substringBefore('|')
    val esClaude: Boolean get() = clave.endsWith("|$APARATO_CLAUDE")
}

private fun uidDePara(m: Mensaje) = m.para.substringBefore('|')
private fun deClaude(m: Mensaje, yo: String) = m.dispositivo == APARATO_CLAUDE && m.de != yo

/** ¿Es para mí y para ESTE teléfono? (lo que suena y avisa). Lo mío nunca es para mí, salvo que lo mande a mis teléfonos. */
fun esParaMi(m: Mensaje, yo: String, miTelefono: String): Boolean = when {
    m.para.isEmpty() -> m.de != yo
    m.para == claveDe(yo, miTelefono) -> true
    uidDePara(m) != yo -> false
    m.para == claveDePersona(yo) -> m.de != yo || m.dispositivo != miTelefono
    // Claude, o yo desde otro teléfono, nombró UNO que no es éste.
    deClaude(m, yo) || m.de == yo -> false
    else -> true
}

/** Lo de antes (una clave de aparato) dicho como se dice ahora. */
fun claveAlDia(clave: String): String =
    if (!clave.contains('|') || clave.endsWith("|$APARATO_CLAUDE")) clave else claveDePersona(clave.substringBefore('|'))

/**
 * ¿De qué conversación es un mensaje, mirado por [yo]? `null`: es entre otros y no se muestra.
 * «» es lo que mandé a todos: va con cada persona.
 */
fun claveDeMensaje(m: Mensaje, yo: String): String? = when {
    m.de == yo && m.para.isEmpty() -> ""
    m.de == yo -> claveAlDia(m.para)
    m.para.isNotEmpty() && uidDePara(m) != yo -> null
    deClaude(m, yo) -> claveDe(m.de, APARATO_CLAUDE)
    else -> claveDePersona(m.de)
}

fun esDeConversacion(m: Mensaje, clave: String, yo: String): Boolean {
    val k = claveDeMensaje(m, yo) ?: return false
    return k == clave || (k.isEmpty() && clave != claveDePersona(yo) && !clave.endsWith("|$APARATO_CLAUDE"))
}

/** Una burbuja va a la derecha si es mía; con mis otros teléfonos, si salió de éste. */
fun esMia(m: Mensaje, clave: String, yo: String, miTelefono: String): Boolean =
    m.de == yo && (clave != claveDePersona(yo) || m.dispositivo == miTelefono)

/** Sin leer: para mí, después de lo último que vi ACÁ y de lo último que contesté (desde donde sea). */
fun cuantosSinLeer(ms: List<Mensaje>, clave: String, yo: String, miTelefono: String, visto: Long): Int {
    val suyos = ms.filter { esDeConversacion(it, clave, yo) }
    val contestado = suyos.filter { esMia(it, clave, yo, miTelefono) }.mapNotNull { instante(it.creado) }.maxOrNull() ?: 0L
    val desde = maxOf(visto, contestado)
    return suyos.count { !esMia(it, clave, yo, miTelefono) && esParaMi(it, yo, miTelefono) && (instante(it.creado) ?: 0L) > desde }
}

/**
 * Con quiénes se puede hablar: cada persona de la familia (aunque nunca haya escrito), Claude si alguna vez
 * escribió, y mis otros teléfonos si tengo. [personas] es uid → nombre; [vistos], clave → hasta cuándo se leyó.
 */
fun conversaciones(ms: List<Mensaje>, yo: String, miTelefono: String, personas: Map<String, String> = emptyMap(),
                   vistos: (String) -> Long = { 0L }): List<Conversacion> {
    if (yo.isEmpty()) return emptyList()
    val nombres = LinkedHashMap<String, String>()
    personas.filterKeys { it != yo }.forEach { (u, n) -> nombres[claveDePersona(u)] = n }
    for (m in ms) {
        val k = claveDeMensaje(m, yo) ?: continue
        if (k.isEmpty()) continue
        when {
            k.endsWith("|$APARATO_CLAUDE") -> nombres.putIfAbsent(k, "Claude")
            k == claveDePersona(yo) -> nombres.putIfAbsent(k, "Mis otros teléfonos")
            m.de != yo && m.nombre.isNotBlank() -> nombres.putIfAbsent(k, m.nombre)
        }
    }
    // Otro teléfono mío que escribió alguna vez: ya hay a quién pasarle algo.
    if (ms.any { it.de == yo && it.dispositivo.isNotBlank() && it.dispositivo != miTelefono && it.dispositivo != APARATO_WEB })
        nombres.putIfAbsent(claveDePersona(yo), "Mis otros teléfonos")
    fun orden(c: Conversacion) = when { c.clave == claveDePersona(yo) -> 2; c.esClaude -> 1; else -> 0 }
    return nombres.map { (k, n) ->
        Conversacion(k, n.trim().ifEmpty { "Alguien" }, ms.filter { esDeConversacion(it, k, yo) }.maxByOrNull { it.creado },
            cuantosSinLeer(ms, k, yo, miTelefono, vistos(k)))
    // Lo que tiene algo sin leer, primero; después las personas, Claude y mis teléfonos: el lugar de cada uno no baila.
    }.sortedWith(compareBy({ if (it.sinLeer > 0) 0 else 1 }, { orden(it) }, { it.nombre }))
}

/** Lo que dice un mensaje en un renglón. */
fun resumenDeMensaje(m: Mensaje): String = when {
    m.audio.isNotEmpty() -> "Mensaje de voz · " + duracionTexto(m.dur)
    m.archivo.isNotEmpty() -> if (m.texto.startsWith("📷")) "Foto" else "Archivo: " + m.nombreArchivo.ifBlank { "documento" }
    else -> m.texto.replace(Regex("\\s+"), " ").trim()
}

/** El renglón de una conversación: lo último que se dijo, y si lo dije yo. */
fun resumenDeConversacion(c: Conversacion, yo: String, miTelefono: String): String {
    val m = c.ultimo ?: return if (c.clave == claveDePersona(yo)) "Pasate una foto, un archivo o un texto" else "Todavía no se escribieron"
    return (if (esMia(m, c.clave, yo, miTelefono)) "Vos: " else "") + resumenDeMensaje(m)
}

/** Desde qué teléfono: sólo entre los míos. Con otra persona no importa cuál usó (lo que conteste le llega a todos). */
fun desdeQueTelefono(m: Mensaje, clave: String, yo: String, miTelefono: String): String =
    if (clave == claveDePersona(yo) && !esMia(m, clave, yo, miTelefono)) m.dispositivo else ""

private val ES = Locale("es")
private val HORA = DateTimeFormatter.ofPattern("HH:mm")
private fun local(iso: String, zona: ZoneId) = instante(iso)?.let { Instant.ofEpochMilli(it).atZone(zona) }

fun soloHora(iso: String, zona: ZoneId = ZoneId.systemDefault()): String = local(iso, zona)?.let { HORA.format(it) }.orEmpty()

/** Cuándo, corto: «14:34», «ayer», «lunes», «23/11». */
fun cuandoCorto(iso: String, hoy: LocalDate, zona: ZoneId = ZoneId.systemDefault()): String {
    val z = local(iso, zona) ?: return ""
    return when (ChronoUnit.DAYS.between(z.toLocalDate(), hoy)) {
        in Long.MIN_VALUE..0L -> HORA.format(z)
        1L -> "ayer"
        in 2L..6L -> z.format(DateTimeFormatter.ofPattern("EEEE", ES))
        else -> z.format(DateTimeFormatter.ofPattern("dd/MM"))
    }
}

/** El título de un día entre las burbujas: «Hoy», «Ayer», «Lunes 21 de diciembre». */
fun diaDeCharla(iso: String, hoy: LocalDate, zona: ZoneId = ZoneId.systemDefault()): String {
    val d = local(iso, zona)?.toLocalDate() ?: return ""
    return when (ChronoUnit.DAYS.between(d, hoy)) {
        in Long.MIN_VALUE..0L -> "Hoy"
        1L -> "Ayer"
        else -> d.format(DateTimeFormatter.ofPattern("EEEE d 'de' MMMM", ES)).replaceFirstChar { it.uppercase() }
    }
}

/** Un renglón del widget: una conversación, el título de los avisos, o un aviso. */
data class Renglon(val tipo: String, val titulo: String, val texto: String, val cuando: String, val clave: String = "", val sinLeer: Int = 0,
                   val url: String = "", val aviso: String = "")

const val AVISOS_DEL_WIDGET = 5
private const val VIDA_AVISO_MS = 7L * 24 * 3600_000L

/** Los avisos que todavía dicen algo: sin leer, de la última semana y para este teléfono. */
fun avisosVivos(avisos: List<Aviso>, esteAparato: String, renombres: Map<String, String>, ahora: Long): List<Aviso> = avisos.filter { a ->
    !a.leido && (a.aparato.isEmpty() || nombreAlDia(a.aparato, renombres) == esteAparato) &&
        (instante(a.creado)?.let { ahora - it < VIDA_AVISO_MS } ?: false)
}.sortedByDescending { it.creado }

/** Todo lo del widget: con quién se habla y, abajo, los avisos sin leer (nunca mezclados). */
fun renglonesDelWidget(cs: List<Conversacion>, avisos: List<Aviso>, yo: String, miTelefono: String, hoy: LocalDate): List<Renglon> {
    val l = cs.map { Renglon("charla", it.nombre, resumenDeConversacion(it, yo, miTelefono), it.ultimo?.let { m -> cuandoCorto(m.creado, hoy) }.orEmpty(),
        it.clave, it.sinLeer) }.toMutableList()
    if (avisos.isNotEmpty()) l.add(Renglon("titulo", if (avisos.size == 1) "Un aviso sin leer" else "${avisos.size} avisos sin leer", "", ""))
    avisos.take(AVISOS_DEL_WIDGET).forEach { l.add(Renglon("aviso", nombreSitio(it.sitio), it.texto, cuandoCorto(it.creado, hoy), url = destinoDeAviso(it), aviso = it.id)) }
    return l
}

/** Las personas de la familia: `miembros/` de Timón, uid → nombre. */
fun consultaPersonas(): JSONObject = JSONObject().put("structuredQuery", JSONObject()
    .put("from", JSONArray().put(JSONObject().put("collectionId", "miembros"))).put("limit", 20))

fun personasDeConsulta(r: JSONArray): Map<String, String> = (0 until r.length()).mapNotNull { i ->
    val d = r.optJSONObject(i)?.optJSONObject("document") ?: return@mapNotNull null
    val nombre = d.optJSONObject("fields")?.optJSONObject("nombre")?.optString("stringValue").orEmpty().trim().take(40)
    val uid = d.optString("name").substringAfterLast('/')
    if (uid.isEmpty() || nombre.isEmpty()) null else uid to nombre
}.toMap()
