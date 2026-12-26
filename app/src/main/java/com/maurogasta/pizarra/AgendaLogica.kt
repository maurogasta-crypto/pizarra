package com.maurogasta.pizarra

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

// ─────────────────────────────────────────────────────────────────────────────
// AgendaLogica.kt — La agenda de la semana, para el widget. Sello: pizarra-29
//
// Pedido de Mauro, 12-oct-2026: «quiero dos widgets en la Pizarra: uno para la
// pizarra y otro para la agenda semanal de ese usuario». Lo que muestra es la
// MISMA agenda de Tiempos (`piezasDelDia` de agenda.js), las tres clases:
//   · sus actividades   — `agendas/{uid}.actividades` (título, día, desde, hf)
//   · sus tareas        — `agendas/{uid}.items["f:<tarea>"]` (día, hora…),
//                         con el título de la tarea; una sin día flota en hoy,
//                         y una hecha no va, como allá (`ubicarEnSemana`)
//   · las de los chicos — `eventos/`, de una fecha o de todas las semanas
//                         (`eventosDelDia` de nucleo.js: `semanal`, `hasta`,
//                         `excepto`)
//   · sus alarmas y recordatorios — `alertas/` (pizarra-21, Mauro: «que el
//                         widget de agenda muestre las alarmas»), en su día y a
//                         su hora, como renglón propio con ⏰ o 🔔
// pizarra-29 (13-oct, Mauro: «sigue viéndose así… ¿por qué?»): una alarma
// que es DE una pieza (`sobre` = su clave, como las que arma «⏰ Avisarme» y,
// desde sugerir-20, el pedido a la IA) va adentro del renglón de esa pieza y
// no en uno aparte; la nota de la pieza se ve; y el horario va en dos líneas
// («16:00» / «17:00») porque «16:00–17:00» no entra en la columna.
// Lo de Casa Verde (`cv:`) vive en la base de Casa Verde, y el widget entra
// sólo a la de Tiempos: no va, y la pantalla lo dice.
//
// No toca red ni Android: lo corre el banco. Si cambia cómo Tiempos guarda una
// actividad, una tarea en la agenda o un evento, cambia acá en la misma tanda.
// ─────────────────────────────────────────────────────────────────────────────

data class EventoChicos(
    val id: String, val titulo: String, val fecha: String, val hora: String, val horaFin: String,
    val semanal: Boolean, val hasta: String, val excepto: List<String>, val lugar: String,
    /** pizarra-86: los días de la semana de una semanal (0 = domingo); vacío = el de su fecha (`diasDeEvento`). */
    val dias: List<Int> = emptyList(),
)

/** Un renglón del widget: el encabezado de un día, o una cosa de ese día. */
data class FilaAgenda(
    val dia: String, val hora: String, val titulo: String, val sub: String,
    val clase: String,                     // "dia" | "act" | "tarea" | "chicos" | "alerta"
    val hoy: Boolean = false,
    /** pizarra-22: la pieza que abre al tocarla (`?abrir=` de Tiempos, agenda-16);
     *  una alarma lleva a la suya. Vacía: sólo el día. */
    val clave: String = "",
)

/** Tiempos en la Agenda, en ese día y con esa pieza abierta (agenda-16 / app-33). */
fun urlPieza(dia: String, clave: String): String =
    TIEMPOS_URL + "?solapa=agenda&dia=" + dia + (if (clave.isEmpty()) "" else "&abrir=" + java.net.URLEncoder.encode(clave, "UTF-8"))

private val DIAS = listOf("domingo", "lunes", "martes", "miércoles", "jueves", "viernes", "sábado")
private val ISO = Regex("^\\d{4}-\\d{2}-\\d{2}$")
private val NOMBRE_CLASE = mapOf("trabajo" to "Trabajo", "tarea" to "Tarea",
    "personal" to "Personal", "ninos" to "Con los chicos")

/** Lo de Casa Verde en `hoy/`: su clave empieza con «it:cv» (`cv:` y `cvp:` de nucleo.js de Timón). */
const val PROYECTO_CV = "Casa Verde"
private val HORA_FILA = Regex("^\\d{2}:\\d{2}$")
fun sumarDiasIso(iso: String, n: Int): String = LocalDate.parse(iso).plusDays(n.toLong()).toString()
/** 0 = domingo, como `getDay()` de JavaScript. */
fun diaSemanaIso(iso: String): Int = LocalDate.parse(iso).dayOfWeek.value % 7
fun nombreDia(iso: String): String = "${DIAS[diaSemanaIso(iso)]} ${iso.substring(8).toInt()}/${iso.substring(5, 7).toInt()}"

private fun txt(f: JSONObject?, c: String): String =
    f?.optJSONObject(c)?.let { if (it.has("stringValue")) it.optString("stringValue") else null }.orEmpty()
private fun bool(f: JSONObject?, c: String): Boolean = f?.optJSONObject(c)?.optBoolean("booleanValue", false) ?: false
private fun mapa(f: JSONObject?, c: String): JSONObject? = f?.optJSONObject(c)?.optJSONObject("mapValue")?.optJSONObject("fields")

fun eventosDeConsulta(r: JSONArray): List<EventoChicos> = (0 until r.length()).mapNotNull { i ->
    val d = r.optJSONObject(i)?.optJSONObject("document") ?: return@mapNotNull null
    val f = d.optJSONObject("fields") ?: return@mapNotNull null
    val fecha = txt(f, "fecha")
    if (!ISO.matches(fecha)) return@mapNotNull null
    val exc = f.optJSONObject("excepto")?.optJSONObject("arrayValue")?.optJSONArray("values")
    EventoChicos(
        id = d.optString("name").substringAfterLast('/'), titulo = txt(f, "titulo").ifEmpty { "Actividad" }.take(120),
        fecha = fecha, hora = txt(f, "hora"), horaFin = txt(f, "horaFin"), semanal = bool(f, "semanal"),
        hasta = txt(f, "hasta"), lugar = txt(f, "lugar"),
        excepto = if (exc == null) emptyList() else (0 until exc.length()).map { exc.optJSONObject(it)?.optString("stringValue").orEmpty() },
        dias = diasDe(f),
    )
}

/** `dias` de un evento: los números 0…6 (como `leerDias` de nucleo.js, que también acepta nombres). */
private fun diasDe(f: JSONObject): List<Int> {
    val v = f.optJSONObject("dias")?.optJSONObject("arrayValue")?.optJSONArray("values") ?: return emptyList()
    return (0 until v.length()).mapNotNull { i ->
        val x = v.optJSONObject(i) ?: return@mapNotNull null
        when {
            x.has("integerValue") -> x.optString("integerValue").toIntOrNull()
            x.has("doubleValue") -> x.optDouble("doubleValue").toInt()
            x.has("stringValue") -> NUMERO_DIA[x.optString("stringValue").lowercase().replace("á", "a").replace("é", "e").removeSuffix("s")]
            else -> null
        }
    }.filter { it in 0..6 }.distinct().sorted()
}
private val NUMERO_DIA = mapOf("domingo" to 0, "lune" to 1, "lunes" to 1, "marte" to 2, "martes" to 2, "miercole" to 3, "jueve" to 4,
    "vierne" to 5, "sabado" to 6)

/** Lo mismo que `eventosDelDia` / `diasDeEvento` de nucleo.js. */
fun eventoEnDia(e: EventoChicos, iso: String): Boolean {
    if (iso in e.excepto) return false
    if (!e.semanal) return e.fecha == iso
    if (iso < e.fecha || (ISO.matches(e.hasta) && iso > e.hasta)) return false
    val dias = e.dias.ifEmpty { listOf(diaSemanaIso(e.fecha)) }
    return diaSemanaIso(iso) in dias
}

private fun hhmm(t: String): String = if (t.length >= 16) t.substring(11, 16) else ""
private fun rango(desde: String, hasta: String) = if (desde.isNotEmpty() && hasta.isNotEmpty()) "$desde\n$hasta" else desde
/** Los renglones de abajo del título: la clase y el lugar, y la nota si hay. */
private fun sub(vararg lineas: String) = lineas.filter { it.isNotEmpty() }.joinToString("\n")

/**
 * La semana desde `hoy`, día por día. `agenda` son los `fields` del documento
 * `agendas/{uid}` (o null si todavía no tiene). Cada día lleva su encabezado,
 * aunque esté libre: así se ve la semana entera de un vistazo.
 */
fun agendaDeLaSemana(hoy: String, agenda: JSONObject?, eventos: List<EventoChicos>, tareas: List<Tarea>, dias: Int = 7,
                     alertas: List<Alerta> = emptyList(), casaVerde: List<RenglonHoy> = emptyList()): List<FilaAgenda> {
    val porId = tareas.associateBy { it.id }
    val porDia = mutableMapOf<String, MutableList<FilaAgenda>>()
    val ultimo = sumarDiasIso(hoy, dias - 1)
    fun meter(d: String, f: FilaAgenda) { if (d in hoy..ultimo) porDia.getOrPut(d) { mutableListOf() }.add(f) }

    mapa(agenda, "actividades")?.let { acts ->
        for (id in acts.keys()) {
            val a = acts.optJSONObject(id)?.optJSONObject("mapValue")?.optJSONObject("fields") ?: continue
            val d = txt(a, "dia")
            if (!ISO.matches(d)) continue
            val hf = txt(a, "hf")
            meter(d, FilaAgenda(d, rango(hhmm(txt(a, "desde")), if (hf.isEmpty()) "" else hhmm(txt(a, "hasta"))),
                txt(a, "titulo").ifEmpty { "Actividad" }.take(120),
                sub(listOf(NOMBRE_CLASE[txt(a, "tipo")].orEmpty(), txt(a, "lugar")).filter { it.isNotEmpty() }.joinToString(" · "),
                    txt(a, "nota").take(120).let { if (it.isEmpty()) "" else "📝 $it" }), "act", clave = "act:$id"))
        }
    }
    mapa(agenda, "items")?.let { items ->
        for (clave in items.keys()) {
            if (!clave.startsWith("f:")) continue                  // lo de Casa Verde vive en su base
            val m = items.optJSONObject(clave)?.optJSONObject("mapValue")?.optJSONObject("fields") ?: continue
            val t = porId[clave.removePrefix("f:")] ?: continue
            if (t.hecho) continue
            val dia = txt(m, "dia")
            val flota = !ISO.matches(dia)
            val d = if (flota) hoy else dia
            val padre = t.parentId?.let { porId[it]?.titulo }
            meter(d, FilaAgenda(d, rango(txt(m, "hora"), txt(m, "hasta")), if (padre != null) "$padre › ${t.titulo}" else t.titulo,
                sub(listOf("Tarea", txt(m, "lugar"), if (flota) "sin día" else "").filter { it.isNotEmpty() }.joinToString(" · "),
                    txt(m, "nota").take(120).let { if (it.isEmpty()) "" else "📝 $it" }), "tarea", clave = clave))
        }
    }
    for (i in 0 until dias) {
        val d = sumarDiasIso(hoy, i)
        for (e in eventos) if (eventoEnDia(e, d))
            meter(d, FilaAgenda(d, rango(e.hora, e.horaFin), e.titulo,
                listOf("Con los chicos", e.lugar).filter { it.isNotEmpty() }.joinToString(" · "), "chicos", clave = "ev:${e.id}|$d"))
    }

    // pizarra-101 (26-dic-2026, Mauro: «hacer más fluida la interconectividad… entre Timón y Casa Verde»): lo que toca allá, en su día.
    for (r in casaVerde) meter(maxOf(r.dia, hoy), FilaAgenda(maxOf(r.dia, hoy), if (HORA_FILA.matches(r.hora)) r.hora else "", r.texto,
        sub(PROYECTO_CV, if (r.hora == "vencido") "De antes, sin contestar" else ""), "casaverde", clave = r.clave))

    for (a in alertas) {
        val icono = if (a.tipo == "alarma") "⏰ " else "🔔 "
        // pizarra-29: la de una pieza que está en la semana va en su renglón.
        val lista = if (a.sobre.isEmpty()) null else porDia.values.firstOrNull { l -> l.any { it.clave == a.sobre } }
        if (lista != null) {
            val i = lista.indexOfFirst { it.clave == a.sobre }
            val f = lista[i]
            val cuando = (if (a.dia != f.dia) nombreDia(a.dia) + " " else "") + a.hora
            lista[i] = f.copy(sub = sub(f.sub, "$icono$cuando · ${a.texto}"))
            continue
        }
        meter(a.dia, FilaAgenda(a.dia, a.hora, icono + a.texto,
            if (a.tipo == "alarma") "Alarma" else "Recordatorio", "alerta", clave = a.sobre))
    }

    val out = mutableListOf<FilaAgenda>()
    for (i in 0 until dias) {
        val d = sumarDiasIso(hoy, i)
        val del = porDia[d].orEmpty().sortedWith(compareBy({ it.hora.ifEmpty { "99" } }, { it.titulo.lowercase() }))
        val nombre = (if (i == 0) "Hoy · " else if (i == 1) "Mañana · " else "") + nombreDia(d)
        out.add(FilaAgenda(d, "", if (del.isEmpty()) "$nombre · libre" else nombre, "", "dia", hoy = i == 0))
        out.addAll(del)
    }
    return out
}

fun filasAgendaAJson(l: List<FilaAgenda>): String = JSONArray().apply {
    l.forEach { put(JSONObject().put("d", it.dia).put("h", it.hora).put("t", it.titulo).put("s", it.sub).put("c", it.clase).put("y", it.hoy).put("k", it.clave)) }
}.toString()

fun filasAgendaDeJson(s: String?): List<FilaAgenda> = try {
    val a = JSONArray(s ?: "[]")
    (0 until a.length()).map { i -> a.getJSONObject(i).let {
        FilaAgenda(it.optString("d"), it.optString("h"), it.optString("t"), it.optString("s"), it.optString("c"), it.optBoolean("y"), it.optString("k")) } }
} catch (e: Exception) { emptyList() }

/** El cuerpo de un `batchGet` del documento de mi agenda. */
fun pedidoAgenda(uid: String): JSONObject =
    JSONObject().put("documents", JSONArray().put("$BASE_DOCS/agendas/$uid"))

/** Los `fields` de mi agenda, de la respuesta del `batchGet` (null si no existe). */
fun agendaDeRespuesta(r: JSONArray): JSONObject? =
    (0 until r.length()).firstNotNullOfOrNull { r.optJSONObject(it)?.optJSONObject("found")?.optJSONObject("fields") }

/** Todas las actividades de los chicos: las ven los dos. */
fun consultaEventos(): JSONObject =
    JSONObject().put("structuredQuery", JSONObject().put("from", JSONArray().put(JSONObject().put("collectionId", "eventos"))))
