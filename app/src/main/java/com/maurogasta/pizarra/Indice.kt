package com.maurogasta.pizarra

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

// ─────────────────────────────────────────────────────────────────────────────
// Indice.kt — Bajar sólo lo que cambió. Sello: pizarra-107
//
// Mauro, 30-dic-2026: «debería haber indicador de qué tuvo cambios para bajar solo lo modificado… sin perder
// actualización ni precisión». Un documento, `familia/cambios`, dice cuándo cambió por última vez cada colección
// (`indice.js` de `tiempos`, que lo explica entero). Leerlo cuesta UNA lectura. Si la marca es la de la última vez,
// se contesta con la respuesta guardada en el teléfono, y ningún widget se entera: arma todo igual que siempre.
//
//   · **El cambio y su marca van en la misma escritura** (`conMarcas`, en `Nube.pedir`): los dos o ninguno.
//   · **Un aviso sin marca no se cree**: si llega un despertar y el índice no dice que eso cambió (lo escribió un
//     aparato con una versión vieja), se baja igual (`explicado`).
//   · **Una bajada entera por día**, y ⟳ siempre trae todo de la base.
//   · Lo que hay que mirar como está AHORA (una alerta antes de mandarla por WhatsApp) nunca sale de lo guardado.
// `CON_INDICE` es la lista de `indice.js`: si cambia allá, cambia acá (IndiceTest las compara si `tiempos` está al lado).
// ─────────────────────────────────────────────────────────────────────────────

val CON_INDICE = setOf("tareas", "items", "eventos", "turnos", "deseos", "propuestas", "alertas", "avisos", "hoy", "agendas",
    "marcas", "bloques", "movimientos", "recurrentes", "extractos", "auditoria")
private val POR_PERSONA = setOf("hoy", "agendas")
const val DOC_CAMBIOS = "familia/cambios"
const val ENTERO_CADA_MS = 24 * 3600_000L

/** «tareas/abc» → «tareas»; «hoy/u» → «hoy_u»; null si no lleva marca. */
fun claveIndice(ruta: String): String? {
    val p = ruta.split("/")
    if (p.size != 2 || p[0] !in CON_INDICE) return null
    return if (p[0] in POR_PERSONA) p[0] + "_" + p[1] else p[0]
}

private val SIMPLE = Regex("[A-Za-z_][A-Za-z0-9_]*")

/** El mismo commit, con la marca de cada colección que toca. Igual si no toca ninguna. */
fun conMarcas(cuerpo: String): String {
    val j = JSONObject(cuerpo); val w = j.optJSONArray("writes") ?: return cuerpo
    val claves = LinkedHashSet<String>()
    for (i in 0 until w.length()) {
        val x = w.getJSONObject(i)
        val n = x.optJSONObject("update")?.optString("name") ?: x.optJSONObject("transform")?.optString("document") ?: x.optString("delete")
        if (n.startsWith("$BASE_DOCS/")) claveIndice(n.removePrefix("$BASE_DOCS/"))?.let { claves += it }
    }
    if (claves.isEmpty()) return cuerpo
    w.put(JSONObject().put("transform", JSONObject().put("document", "$BASE_DOCS/$DOC_CAMBIOS").put("fieldTransforms", JSONArray().apply {
        claves.forEach { put(JSONObject().put("fieldPath", if (SIMPLE.matches(it)) it else "`$it`").put("setToServerValue", "REQUEST_TIME")) }
    })))
    return j.toString()
}

/** De qué marca depende un pedido; null si no se guarda. Un documento suelto, sólo `hoy/` y `agendas/`: lo demás se pide suelto para verlo como está ahora. */
fun claveDePedido(url: String, cuerpo: String): String? = when {
    !url.startsWith(FS + BASE_DOCS) -> null
    url.endsWith(":runQuery") -> JSONObject(cuerpo).optJSONObject("structuredQuery")?.optJSONArray("from")?.optJSONObject(0)?.optString("collectionId")
        ?.takeIf { it in CON_INDICE && it !in POR_PERSONA }
    url.endsWith(":batchGet") -> JSONObject(cuerpo).optJSONArray("documents")?.takeIf { it.length() == 1 }?.optString(0)
        ?.removePrefix("$BASE_DOCS/")?.let { claveIndice(it) }?.takeIf { it.substringBefore('_') in POR_PERSONA }
    else -> null
}

/** El índice como vino: cada clave con su hora, y la hora de la base al contestar. */
data class Marcas(val de: Map<String, String>, val ahora: String)

fun marcasDe(respuesta: String): Marcas? {
    val r = JSONArray(respuesta).optJSONObject(0) ?: return null
    val f = r.optJSONObject("found")?.optJSONObject("fields") ?: JSONObject()
    val m = f.keys().asSequence().mapNotNull { k -> f.optJSONObject(k)?.optString("timestampValue")?.takeIf { it.isNotEmpty() }?.let { k to it } }.toMap()
    return Marcas(m, r.optString("readTime"))
}

/** Lo guardado sirve si la marca es la misma y no pasó un día. Un reloj corrido hacia atrás no lo estira. */
fun sirveLoGuardado(marcaGuardada: String, en: Long, marca: String, ahora: Long): Boolean =
    marcaGuardada == marca && ahora - en in 0 until ENTERO_CADA_MS

/** Qué colecciones nombra cada «qué» de un despertar. Vacío: no es del índice. */
fun coleccionesDe(que: String?): Set<String> = when (que) {
    "tareas" -> setOf("tareas", "items", "hoy")
    "agenda" -> setOf("agendas", "eventos", "deseos", "turnos")
    "alertas" -> setOf("alertas")
    "avisos" -> setOf("avisos")
    "todo" -> setOf("propuestas")
    else -> emptySet()
}
private fun deColeccion(clave: String, cols: Set<String>) = clave in cols || (clave.substringBefore('_') in POR_PERSONA && clave.substringBefore('_') in cols)

const val RECIEN_MS = 3 * 60_000L
/** ¿El índice explica el aviso? Sí, si algo de ese «qué» cambió desde lo último que se vio, o hace menos de tres minutos (hora de la base). */
fun explicado(que: String?, m: Marcas, vistas: Map<String, String>): Boolean {
    val cols = coleccionesDe(que); if (cols.isEmpty()) return true
    val ahora = try { java.time.Instant.parse(m.ahora).toEpochMilli() } catch (e: Exception) { return false }
    return m.de.any { (k, t) -> deColeccion(k, cols) && (vistas[k] != t || try { ahora - java.time.Instant.parse(t).toEpochMilli() < RECIEN_MS } catch (e: Exception) { false }) }
}

/** Qué partes poner al día si cambió esto (la pasada de cada 10 minutos). Lo de otra persona no toca nada mío. */
fun partesDeMarcas(cambiadas: Set<String>, yo: String): Set<String> = cambiadas.flatMap { k ->
    when (k) {
        "tareas" -> setOf("tareas", "agenda")
        "eventos" -> setOf("agenda")
        "alertas" -> setOf("alarmas", "agenda")
        "avisos" -> setOf("alarmas")
        "agendas_$yo" -> setOf("agenda")
        "hoy_$yo" -> setOf("hoy", "agenda")
        else -> emptySet()
    }
}.toSet()

/** Las respuestas guardadas en este teléfono, fuera de las copias de seguridad. Se borran al entrar y al salir. */
object Guardado {
    private fun dir(c: Context) = File(c.applicationContext.noBackupFilesDir, "guardado").apply { mkdirs() }
    private fun nombre(clave: String, pedido: String) = clave.substringBefore('_') + "-" +
        MessageDigest.getInstance("SHA-1").digest(pedido.toByteArray()).joinToString("") { "%02x".format(it) } + ".json"

    fun leer(c: Context, clave: String, pedido: String, marca: String): String? = try {
        val f = File(dir(c), nombre(clave, pedido))
        if (!f.exists()) null else JSONObject(f.readText()).let { if (sirveLoGuardado(it.getString("m"), it.getLong("en"), marca, System.currentTimeMillis())) it.getString("r") else null }
    } catch (e: Throwable) { null }

    fun poner(c: Context, clave: String, pedido: String, marca: String, respuesta: String) {
        try {
            val d = dir(c); val f = File(d, nombre(clave, pedido)); val t = File.createTempFile("nuevo", ".tmp", d)
            t.writeText(JSONObject().put("m", marca).put("en", System.currentTimeMillis()).put("r", respuesta).toString())
            if (!t.renameTo(f)) t.delete()
            d.listFiles()?.forEach { if (System.currentTimeMillis() - it.lastModified() > 3 * ENTERO_CADA_MS) it.delete() }   // consultas que ya no se hacen
        } catch (e: Throwable) { }
    }

    fun borrar(c: Context, colecciones: Set<String>? = null) {
        try { dir(c).listFiles()?.forEach { if (colecciones == null || it.name.substringBefore('-') in colecciones) it.delete() } } catch (e: Throwable) { }
        Indice.olvidar()
    }
}

/** El índice de este ratito: varios pedidos seguidos (la agenda hace cinco) lo leen una sola vez. */
object Indice {
    private const val VALE_MS = 5_000L
    private var marcas: Marcas? = null; private var en = 0L; private var de = ""
    @Volatile private var vuelta = 0

    /** Algo cambió (un aviso, una escritura de acá, ⟳): el próximo pedido lo lee de nuevo. */
    fun olvidar() { vuelta++ }
    private var vueltaDe = -1

    @Synchronized fun de(quien: String, leer: () -> String): Marcas? {
        val v = vuelta; val t = System.currentTimeMillis()
        marcas?.let { if (de == quien && vueltaDe == v && t - en in 0..VALE_MS) return it }
        // La marca se lee ANTES que los datos: si algo cambia en el medio, queda guardado con la marca vieja y la próxima vez se baja.
        return marcasDe(leer())?.also { marcas = it; en = t; de = quien; vueltaDe = v }
    }

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("indice", Context.MODE_PRIVATE)
    fun vistas(c: Context): Map<String, String> = try { JSONObject(prefs(c).getString("vistas", "{}") ?: "{}").let { o -> o.keys().asSequence().associateWith { o.getString(it) } } } catch (e: Throwable) { emptyMap() }
    fun ver(c: Context, m: Marcas) = prefs(c).edit().putString("vistas", JSONObject(m.de).toString()).apply()

    /** Llegó un aviso: si el índice no lo explica, lo guardado de eso no se usa. Nunca tira. */
    fun llegoAviso(c: Context, que: String?) {
        olvidar()
        val cols = coleccionesDe(que); if (cols.isEmpty()) return
        val claro = try { Nube(c).marcas()?.let { m -> explicado(que, m, vistas(c)).also { ver(c, m) } } ?: false } catch (e: Throwable) { false }
        if (!claro) Guardado.borrar(c, cols)
    }

    /** Cada 10 minutos, una lectura: qué partes cambiaron desde la última vez, por si se perdió un aviso. */
    fun partesNuevas(c: Context): Set<String> = try {
        olvidar(); val n = Nube(c)
        n.marcas()?.let { m -> val v = vistas(c); ver(c, m); partesDeMarcas(m.de.filter { (k, t) -> v[k] != t }.keys, n.uid.orEmpty()) } ?: emptySet()
    } catch (e: Throwable) { emptySet() }
}
