package com.maurogasta.pizarra

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.ZoneId
import kotlin.concurrent.thread

// ─────────────────────────────────────────────────────────────────────────────
// WhatsappPropio.kt — «💬 Aviso por WhatsApp» (pizarra-98, 24-dic-2026).
//
// Mauro: «Activa en Timón también ese mismo canal para avisos concretos e
// importantes con la categoría aviso por WhatsApp». Una alerta marcada
// (`whatsapp: true`, la marca la persona en Timón) suena acá como siempre y,
// a la misma hora, este teléfono la manda al WhatsApp DE SU DUEÑO por
// CallMeBot. No pasa por la ronda, que corre tres veces por día.
//
//   · El número y la clave salen de `avisos_contacto/{uid}` de Casa Verde, con
//     la sesión de Casa Verde de este teléfono. No se guardan ni se anotan.
//   · Con varios teléfonos sale UNO: el primero que logra anotar `whatsappEn`
//     en la alerta (con `updateTime`: el que llega segundo pierde y se calla).
//     Guarda «día hora», así que si la alerta se corre a otra hora vuelve a salir.
//   · Sin señal se reintenta en el trabajo de cada hora, hasta tres horas
//     después: más tarde, un aviso viejo confunde.
//   · Nunca a otra persona: es un recordatorio propio.
// ─────────────────────────────────────────────────────────────────────────────

private const val TARDE_MS = 3 * 3600_000L

/** Lo que dice la base de una alerta a la hora de mandarla. */
data class AlertaWa(val alerta: Alerta, val updateTime: String, val en: String)

/** De la respuesta de batchGet. Null si la borraron o ya no está marcada. */
fun alertaWaDe(respuesta: JSONArray): AlertaWa? {
    val d = respuesta.optJSONObject(0)?.optJSONObject("found") ?: return null
    val a = alertaDe(d) ?: return null
    if (!a.whatsapp || d.optString("updateTime").isEmpty()) return null
    return AlertaWa(a, d.optString("updateTime"), d.optJSONObject("fields")?.optJSONObject("whatsappEn")?.optString("stringValue").orEmpty())
}

fun marcaWa(a: Alerta) = a.dia + " " + a.hora

/** ¿Toca mandarla ahora? Ni antes de hora (la corrieron), ni tres horas tarde, ni dos veces. */
fun tocaWa(x: AlertaWa, ahora: Long, zona: ZoneId): Boolean {
    val t = instanteDe(x.alerta, zona) ?: return false
    return x.en != marcaWa(x.alerta) && ahora >= t - 60_000L && ahora - t <= TARDE_MS
}

/** Se pasaron las tres horas y no salió. */
fun vencioWa(x: AlertaWa, ahora: Long, zona: ZoneId): Boolean =
    x.en != marcaWa(x.alerta) && (instanteDe(x.alerta, zona)?.let { ahora - it > TARDE_MS } ?: false)

/** Anota quién la manda. Con [updateTime], sólo si nadie la tocó en el medio. */
fun cuerpoMarcaWa(docs: String, id: String, en: String, mal: String, updateTime: String?): JSONObject =
    JSONObject().put("writes", JSONArray().put(JSONObject()
        .put("update", JSONObject().put("name", "$docs/alertas/$id").put("fields", JSONObject()
            .put("whatsappEn", JSONObject().put("stringValue", en))
            .put("whatsappMal", JSONObject().put("stringValue", mal))))
        .put("updateMask", JSONObject().put("fieldPaths", JSONArray().put("whatsappEn").put("whatsappMal")))
        .put("currentDocument", if (updateTime != null) JSONObject().put("updateTime", updateTime) else JSONObject().put("exists", true))))

/** Un WhatsApp se ve con la pantalla bloqueada y pasa por un tercero: sin números largos, plata ni mails (PROTOCOLO-AVISOS § 3). */
fun textoWa(a: Alerta): String = "💬 Timón · ${a.hora}\n" + a.texto
    .replace(Regex("""[\w.+-]+@[\w-]+\.[\w.]+"""), "[mail]")
    .replace(Regex("(R[$]|US[$]|U[$]S|[$]|€)\\s?\\d[\\d.,]*", RegexOption.IGNORE_CASE), "[monto]")
    .replace(Regex("""\+?\d(?:[\s.-]?\d){7,}"""), "[número]")

/** CallMeBot contesta 200 aunque rechace: «» si salió, y si no, por qué. La misma cuenta que `callmebot.js` de `datos`. */
fun falloWa(respuesta: String): String {
    val j = try { JSONObject(respuesta) } catch (e: Exception) { return "el servidor no contestó bien" }
    if (!j.optBoolean("ok")) return "el servidor de avisos no pudo mandarlo"
    val crudo = j.optString("respuesta"); val b = crudo.lowercase()
    return when {
        "paused" in b || "pausada" in b -> "CallMeBot está en pausa: mandale «resume» al bot"
        "apikey" in b && listOf("not valid", "invalid", "missing", "wrong").any { it in b } -> "CallMeBot no acepta la clave"
        "not found" in b || "not registered" in b || "no registrado" in b -> "ese número no está dado de alta en CallMeBot"
        "limit" in b || "too many" in b -> "CallMeBot frenó por límite de uso"
        "color:red" in b -> "CallMeBot lo rechazó"
        else -> ""
    }
}

/** (teléfono, clave) de la ficha propia, o null si falta algo. */
fun contactoWa(campos: JSONObject?): Pair<String, String>? {
    val tel = campos?.optJSONObject("telefono")?.optString("stringValue").orEmpty().filter { it.isDigit() }
    val clave = campos?.optJSONObject("apikey")?.let { it.optString("stringValue").ifEmpty { it.optString("integerValue") } }.orEmpty().trim()
    return if (tel.length < 8 || clave.isEmpty()) null else tel to clave
}

/** Lo que se le manda al servidor: el aviso, a quién, y la sesión de Casa Verde de quien lo manda (pizarra-109). */
fun cuerpoWa(contacto: Pair<String, String>, texto: String, sesion: String): String =
    JSONObject().put("text", texto).put("phone", contacto.first).put("apikey", contacto.second).put("token", sesion).toString()

object WhatsappPropio {
    private fun prefs(c: Context) = c.getSharedPreferences("whatsapp-propio", Context.MODE_PRIVATE)
    private fun faltan(c: Context): Set<String> = prefs(c).getStringSet("faltan", emptySet()) ?: emptySet()
    @Synchronized private fun anotar(c: Context, id: String, falta: Boolean) {
        prefs(c).edit().putStringSet("faltan", if (falta) faltan(c) + id else faltan(c) - id).commit()
    }

    /** Llegó la hora: se manda en un hilo. Nunca tira; [listo] se llama siempre. */
    fun aLaHora(c: Context, id: String, listo: () -> Unit) {
        val app = c.applicationContext
        anotar(app, id, true)
        val t = thread(name = "whatsapp") { intentar(app, id) }
        thread(name = "whatsapp-fin") { try { t.join(40_000) } catch (e: Throwable) {} finally { listo() } }  // Android corta la difusión al minuto
    }

    /** Desde el trabajo de cada hora: lo que no salió por falta de señal. */
    fun pendientes(c: Context) { for (id in faltan(c)) intentar(c.applicationContext, id) }

    @Synchronized private fun intentar(c: Context, id: String) {
        try {
            val nube = Nube(c); val cv = CuentaCasaVerde(c)
            val x = nube.alertaWa(id); val ahora = System.currentTimeMillis()
            if (x == null || !tocaWa(x, ahora, ZoneId.systemDefault())) {
                // Se venció sin que ninguno pudiera: que se vea en Timón, en vez de callarse.
                if (x != null && vencioWa(x, ahora, ZoneId.systemDefault()))
                    try { nube.marcarWa(id, marcaWa(x.alerta), "ningún teléfono pudo mandarlo a tiempo (hace falta señal y la sesión de Casa Verde)", x.updateTime) } catch (e: ErrorNube) {}
                anotar(c, id, false); return
            }
            if (!cv.conSesion) { Bitacora.anotar(c, "whatsapp: este teléfono no entró a Casa Verde"); return }
            val contacto = cv.contactoWa()
            val marca = marcaWa(x.alerta)
            // El que llega segundo recibe un error de la base y no manda. Si el proceso muere en el medio, queda dicho «no se supo».
            try { nube.marcarWa(id, marca, "no se supo si salió", x.updateTime) }
            catch (e: ErrorNube) { if (e.message.orEmpty().startsWith("Sin conexión")) throw e; anotar(c, id, false); return }
            val mal = if (contacto == null) "falta tu número o tu clave en Casa Verde → Mis avisos"
                else try { falloWa(mandar(cuerpoWa(contacto, textoWa(x.alerta), cv.sesionParaElServidor()))) }
                catch (e: java.net.ConnectException) { nube.marcarWa(id, "", "", null); return }      // no llegó a salir: se reintenta
                catch (e: java.net.UnknownHostException) { nube.marcarWa(id, "", "", null); return }
                catch (e: Exception) { "no se supo si salió" }                                        // pudo haber salido: no se repite
            nube.marcarWa(id, marca, mal, null)
            anotar(c, id, false)
            Bitacora.anotar(c, "whatsapp: " + mal.ifEmpty { "mandado" })
        } catch (e: Throwable) {
            Bitacora.anotar(c, "whatsapp: queda para el próximo intento (${e.javaClass.simpleName})")
        }
    }

    private fun mandar(cuerpo: String): String {
        if (Nube.sinRed) throw java.net.ConnectException()
        val h = URL("$SERVIDOR/notify-whatsapp").openConnection() as HttpURLConnection
        try {
            h.requestMethod = "POST"; h.connectTimeout = 10_000; h.readTimeout = 25_000; h.doOutput = true
            h.setRequestProperty("Content-Type", "application/json")
            h.outputStream.use { it.write(cuerpo.toByteArray(Charsets.UTF_8)) }
            return (if (h.responseCode in 200..299) h.inputStream else h.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
        } finally { h.disconnect() }
    }
}
