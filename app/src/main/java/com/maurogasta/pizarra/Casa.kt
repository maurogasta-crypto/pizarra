package com.maurogasta.pizarra

import org.json.JSONArray
import org.json.JSONObject

// ─────────────────────────────────────────────────────────────────────────────
// Casa.kt — La casa aparte: Timón para alguien que no es de la familia. Sello: pizarra-101
//
// Mauro, 26-dic-2026, para Esteban: «puede gestionar tareas propias suyas en su agenda… que no se cruce con lo de la
// casa de Flor y de Mauro». Todo lo suyo vive en `casas/{su uid}/…` de la base de Timón (reglas v31). La mudanza se
// hace en UN lugar, donde sale cada pedido (`Nube.pedir`): los widgets, las alarmas y la agenda no se enteran.
// `COL_DE_LA_CASA` es la lista de `casas/` en firestore.rules y `COL_DE_TODOS`, `FUERA_DE_CASA` de firebase-init.js de
// `tiempos`: si cambian allá, cambian acá (CasaTest las compara si `tiempos` está al lado).
// Lo demás (los audios, los archivos, las llamadas, el enlace, la salud) es de la familia: no se pide ni se manda.
// Mauro, el mismo día: «que nos brinde la herramienta de conexión de chat entre ambos sin tocar permisos especiales de su
// dispositivo ni invadir la privacidad». Se habla por texto, la app no le ofrece nada que pida un permiso especial, y Claude no lee esa charla.
// ─────────────────────────────────────────────────────────────────────────────

val COL_DE_LA_CASA = setOf("tareas", "items", "hoy", "agendas", "alertas", "eventos", "turnos", "dias", "familia", "marcas", "bloques",
    "sesiones", "movimientos", "recurrentes", "extractos", "propuestas", "auditoria", "deseos", "comentarios",
    "mensajes")   // su charla con la familia: `casas/{uid}/mensajes`, lo único de su casa que ella lee
val COL_DE_TODOS = setOf("solicitudes", "avisos", "reportes", "compartidas", "invitados")
/** Lo que una persona manda a propósito: si no se puede, se dice. */
private val COL_DE_CHARLA = setOf("audios", "archivos", "llamadas")

const val FS = "https://firestore.googleapis.com/v1/"

const val SOLO_TEXTO = "En esta charla va sólo texto."
const val AVISO_CHARLA_DE_CASA = "Esta charla es entre ustedes. Claude no la lee."

/** Con quién habla quien tiene su casa: `con` de su ficha (uid → nombre). */
fun contactosDeFicha(f: JSONObject?): Map<String, String> {
    val m = f?.optJSONObject("con")?.optJSONObject("mapValue")?.optJSONObject("fields") ?: return emptyMap()
    return m.keys().asSequence().map { it to m.optJSONObject(it)?.optString("stringValue").orEmpty().trim().take(40) }.filter { it.second.isNotEmpty() }.toMap()
}
/** Las personas con su casa aparte: la familia las ve por nombre, para escribirles. */
fun consultaCasas(): JSONObject = JSONObject().put("structuredQuery", JSONObject().put("from", JSONArray().put(JSONObject().put("collectionId", "casas"))).put("limit", 20))

/** Un pedido ya mudado, o la respuesta vacía de lo que esa casa no tiene. */
data class PedidoDeCasa(val url: String, val cuerpo: String, val respuesta: String? = null)

/** «…/documents/tareas/abc» → «…/documents/casas/<uid>/tareas/abc»; igual si es de todos; null si es de la familia. */
fun nombreEnCasa(nombre: String, uid: String): String? {
    val resto = nombre.removePrefix("$BASE_DOCS/")
    val col = resto.substringBefore('/')
    return when {
        resto == nombre || col in COL_DE_TODOS -> nombre
        col in COL_DE_LA_CASA -> "$BASE_DOCS/casas/$uid/$resto"
        else -> null
    }
}

/** El mismo pedido, sobre la casa de `uid`. Sólo entiende las tres formas que usa la app: runQuery, batchGet y commit. */
fun pedidoDeCasa(url: String, cuerpo: String, uid: String): PedidoDeCasa {
    val base = FS + BASE_DOCS
    val nada = PedidoDeCasa(url, cuerpo, "[]")
    return when (url) {
        "$base:runQuery" -> {
            val col = JSONObject(cuerpo).optJSONObject("structuredQuery")?.optJSONArray("from")?.optJSONObject(0)?.optString("collectionId").orEmpty()
            when (col) { in COL_DE_TODOS -> PedidoDeCasa(url, cuerpo); in COL_DE_LA_CASA -> PedidoDeCasa("$base/casas/$uid:runQuery", cuerpo); else -> nada }
        }
        "$base:batchGet" -> {
            val j = JSONObject(cuerpo); val docs = j.getJSONArray("documents")
            val van = (0 until docs.length()).mapNotNull { nombreEnCasa(docs.getString(it), uid) }
            if (van.isEmpty()) nada else PedidoDeCasa(url, j.put("documents", JSONArray(van)).toString())
        }
        "$base:commit" -> {
            val escrituras = JSONObject(cuerpo).getJSONArray("writes"); val van = JSONArray()
            for (i in 0 until escrituras.length()) {
                val w = escrituras.getJSONObject(i)
                val u = w.optJSONObject("update"); val t = w.optJSONObject("transform")
                val nombre = u?.optString("name") ?: t?.optString("document") ?: w.optString("delete")
                val alla = nombreEnCasa(nombre, uid)
                if (alla == null) {
                    if (nombre.removePrefix("$BASE_DOCS/").substringBefore('/') in COL_DE_CHARLA) throw ErrorNube(SOLO_TEXTO)
                    continue
                }
                if (u != null) u.put("name", alla) else if (t != null) t.put("document", alla) else w.put("delete", alla)
                van.put(w)
            }
            if (van.length() == 0) PedidoDeCasa(url, cuerpo, "{}") else PedidoDeCasa(url, JSONObject().put("writes", van).toString())
        }
        else -> nada
    }
}
