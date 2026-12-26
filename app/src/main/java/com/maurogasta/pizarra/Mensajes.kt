package com.maurogasta.pizarra

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.concurrent.thread

// ─────────────────────────────────────────────────────────────────────────────
// Mensajes.kt — Traer, guardar, avisar y mandar los mensajes; y su widget. Sello: pizarra-94
//
// Con QUIÉN se habla (las conversaciones) es Conversaciones.kt; la pantalla,
// CharlaActivity.kt. Acá queda lo que va y viene de la base.
//
// ── LOS MENSAJES ─────────────────────────────────────────────────────────────
// Viven en `mensajes/` de Timón (reglas v15 a v30): `de` (el uid), `nombre`,
// `dispositivo` (el teléfono del que salió), `texto` y `para` («uid|*», una
// persona; «uid|teléfono», lo viejo y lo que Claude manda a uno solo; sin él, a
// todos). No se editan; cada uno borra los suyos.
//
// ── EL WIDGET (pizarra-94) ──────────────────────────────────────────────────
// Un renglón por persona, con lo último que se dijo y cuántos hay sin leer: un
// toque abre ESA conversación, lista para escribir. Abajo y aparte, los avisos
// sin leer de la última semana; al tocarlos se abren y se van. Lo que espera en
// Casa Verde ya no se cuenta acá: desde el 23-dic lo trae «Hoy».
//
// ── CADA CUÁNTO ──────────────────────────────────────────────────────────────
// El aviso instantáneo (Instantaneo.kt); si se pierde, de 8 a 23 cada 10
// minutos, con el trabajo de cada hora y al abrir los mensajes.
// ─────────────────────────────────────────────────────────────────────────────

const val COLECCION_MENSAJES = "mensajes"
const val CANAL_MENSAJES = "mensajes"
private const val ACCION_CHARLA = "com.maurogasta.pizarra.CHARLA"
const val URL_PEDIDOS_CV = "https://casaverdecanas.com.br/interno/pedidos-alquiler.html"
const val URL_RESERVAS_CV = "https://casaverdecanas.com.br/interno/reservas.html"

data class Mensaje(val id: String, val de: String, val nombre: String, val dispositivo: String, val texto: String, val creado: String,
                   val para: String = "", val audio: String = "", val dur: Int = 0,
                   val archivo: String = "", val nombreArchivo: String = "", val partes: Int = 0,
                   /** pizarra-75 (reglas v22): un audio del HANDY, que el otro teléfono escucha solo al llegar. */
                   val handy: Boolean = false)

/** Los últimos mensajes, del más nuevo al más viejo. Sin filtro: no pide índice compuesto. */
fun consultaMensajes(cuantos: Int = 150, desde: String = ""): JSONObject = JSONObject().put("structuredQuery", JSONObject()
    .put("from", JSONArray().put(JSONObject().put("collectionId", COLECCION_MENSAJES)))
    // pizarra-62: después de la primera vez, sólo lo NUEVO (un filtro y un orden del mismo campo: sin índice compuesto).
    // Cada pasada sin novedades cuesta UNA lectura, no 150: con 10 teléfonos cada 10 minutos entra holgado en el cupo gratis.
    .apply { if (desde.isNotEmpty()) put("where", JSONObject().put("fieldFilter", JSONObject()
        .put("field", JSONObject().put("fieldPath", "creadoEn")).put("op", "GREATER_THAN")
        .put("value", JSONObject().put("timestampValue", desde)))) }
    .put("orderBy", JSONArray().put(JSONObject().put("field", JSONObject().put("fieldPath", "creadoEn")).put("direction", "DESCENDING")))
    .put("limit", cuantos))

/** Lo que contesta la base, con desconfianza: sin texto o sin quién, no entra. */
fun mensajesDeConsulta(r: JSONArray): List<Mensaje> = (0 until r.length()).mapNotNull { i ->
    val d = r.optJSONObject(i)?.optJSONObject("document") ?: return@mapNotNull null
    val f = d.optJSONObject("fields") ?: return@mapNotNull null
    fun s(k: String) = f.optJSONObject(k)?.let { it.optString("stringValue", "").ifEmpty { it.optString("timestampValue", "") } }.orEmpty()
    val id = d.optString("name").substringAfterLast('/')
    if (id.isEmpty() || s("texto").isBlank() || s("de").isEmpty()) null
    else Mensaje(id, s("de"), s("nombre").take(40), s("dispositivo").take(60), s("texto").take(2000), s("creadoEn"), s("para").take(140),
        s("audio").take(40), (f.optJSONObject("dur")?.optString("integerValue")?.toIntOrNull() ?: 0).coerceIn(0, 60),
        s("archivo").take(40), s("nombreArchivo").take(120), (f.optJSONObject("partes")?.optString("integerValue")?.toIntOrNull() ?: 0).coerceIn(0, PARTES_MAX),
        f.optJSONObject("handy")?.optBoolean("booleanValue", false) == true && s("audio").isNotEmpty())
}.sortedByDescending { it.creado }

/** pizarra-77: el `limpiadoEn` de `familia/charla` en la respuesta de un batchGet, o «». */
fun limpiezaDeRespuesta(r: JSONArray): String =
    r.optJSONObject(0)?.optJSONObject("found")?.optJSONObject("fields")?.optJSONObject("limpiadoEn")
        ?.let { it.optString("stringValue", "").ifEmpty { it.optString("timestampValue", "") } }.orEmpty().take(40)

/**
 * pizarra-77: ¿hay que traer la charla ENTERA? La primera vez, cada 6 horas (por si alguien borró un mensaje
 * suyo), y cuando el gestor de Claude la limpió después de la última vez que se trajo entera.
 */
fun hayQueTraerTodo(guardados: Int, ahora: Long, ultimoCompleto: Long, limpiadoEn: String, limpiezaVista: String): Boolean =
    guardados == 0 || ahora - ultimoCompleto > 6 * 3600_000L || (limpiadoEn.isNotEmpty() && limpiadoEn > limpiezaVista)

/** Lo guardado más lo nuevo, sin repetir, del más nuevo al más viejo. */
fun mezclarMensajes(guardados: List<Mensaje>, nuevos: List<Mensaje>, tope: Int = 150): List<Mensaje> =
    (nuevos + guardados).distinctBy { it.id }.sortedByDescending { it.creado }.take(tope)

/** El mensaje nuevo, con la forma EXACTA que deja crear la regla de Tiempos: la v15 sin `para`, la v17 con él. */
fun cuerpoMensaje(docs: String, id: String, uid: String, nombre: String, dispositivo: String, texto: String, para: String = "",
                  audio: String = "", dur: Int = 0, archivo: String = "", nombreArchivo: String = "", partes: Int = 0,
                  handy: Boolean = false): JSONObject {
    fun s(v: String) = JSONObject().put("stringValue", v)
    val campos = JSONObject().put("de", s(uid)).put("nombre", s(nombre.take(40))).put("dispositivo", s(dispositivo.take(60)))
        .put("texto", s(texto.trim().take(2000)))
    if (para.isNotBlank()) campos.put("para", s(para.take(140)))
    // pizarra-62 (reglas v18): un mensaje de voz lleva el id del audio y cuántos segundos dura.
    if (audio.isNotBlank()) campos.put("audio", s(audio.take(40))).put("dur", JSONObject().put("integerValue", dur.coerceIn(1, 60).toString()))
    // pizarra-75 (reglas v22): del handy, para que suene solo del otro lado. Sólo con audio: la regla lo pide.
    if (handy && audio.isNotBlank()) campos.put("handy", JSONObject().put("booleanValue", true))
    // pizarra-64 (reglas v20): un archivo, por su id, su nombre y en cuántas partes está.
    if (archivo.isNotBlank()) campos.put("archivo", s(archivo.take(40))).put("nombreArchivo", s(nombreArchivo.take(120)))
        .put("partes", JSONObject().put("integerValue", partes.coerceIn(1, PARTES_MAX).toString()))
    return JSONObject().put("writes", JSONArray().put(JSONObject()
        .put("update", JSONObject().put("name", "$docs/$COLECCION_MENSAJES/$id").put("fields", campos))
        .put("updateTransforms", JSONArray().put(JSONObject().put("fieldPath", "creadoEn").put("setToServerValue", "REQUEST_TIME")))
        .put("currentDocument", JSONObject().put("exists", false))))
}

/** Lo que avisa: lo que es para mí y este teléfono no mostró, de las últimas 24 h. */
fun mensajesParaAvisar(l: List<Mensaje>, yo: String, miTelefono: String, mostrados: Set<String>, ahora: Long): List<Mensaje> = l.filter { m ->
    m.id !in mostrados && (m.de != yo || m.dispositivo != miTelefono) && esParaMi(m, yo, miTelefono) &&
        (instante(m.creado)?.let { ahora - it < 24 * 3600_000L } ?: false)
}

/** El nombre del teléfono como lo ve la persona («Redmi 13C»); si no, marca y modelo. */
fun nombreDelTelefono(c: Context): String {
    // pizarra-75 (Mauro: «agregar un nombre más distintivo de cada dispositivo»): el que se le ponga en la
    // Pizarra manda; si no, el del sistema.
    aliasDelTelefono(c)?.let { return it }
    return nombreDelSistema(c)
}

/** pizarra-80: el nombre que el teléfono tiene sin que se le ponga ninguno (el de Ajustes, o la marca y el modelo). */
fun nombreDelSistema(c: Context): String {
    val n = try { android.provider.Settings.Global.getString(c.contentResolver, android.provider.Settings.Global.DEVICE_NAME) } catch (e: Throwable) { null }
    return (n?.trim()?.takeIf { it.isNotEmpty() } ?: "${Build.MANUFACTURER} ${Build.MODEL}").take(60)
}

/** pizarra-75: el nombre que se le puso a este teléfono en la Pizarra, o null. Fuera de las copias (prefs «telefono»). */
fun aliasDelTelefono(c: Context): String? =
    c.applicationContext.getSharedPreferences("telefono", Context.MODE_PRIVATE).getString("alias", null)?.trim()?.takeIf { it.isNotEmpty() }

/** Un nombre de teléfono que se puede usar: sin «|» (separa uid y teléfono en `para`), sin saltos, de 2 a 40. */
fun aliasValido(t: String): String? {
    val n = t.replace(Regex("[|\\n\\r\\t]"), " ").replace(Regex(" +"), " ").trim()
    return n.takeIf { it.length in 2..40 }
}

fun ponerAlias(c: Context, t: String?) {
    // pizarra-80: el nombre que deja de usar se recuerda, para publicar que ahora es éste (Telefonos.kt).
    val antes = nombreDelTelefono(c)
    if (t != null && antes != t) Telefonos.recordar(c, antes)
    val p = c.applicationContext.getSharedPreferences("telefono", Context.MODE_PRIVATE).edit()
    if (t == null) p.remove("alias") else p.putString("alias", t)
    p.apply()
}

object Charla {
    /** La conversación que se está mirando: lo que llega ahí no avisa, se ve. */
    @Volatile var enPantalla = ""
    /** La pantalla de mensajes, si está a la vista: se entera de lo que llega. */
    @Volatile var alCambiar: (() -> Unit)? = null

    private fun prefs(c: Context) = c.getSharedPreferences("charla", Context.MODE_PRIVATE)

    var Context.mensajesGuardados: List<Mensaje>
        // pizarra-80: con los nombres de hoy (Telefonos.kt): lo guardado dice el nombre que tenía cada teléfono al mandar.
        get() = aplicarRenombres(mensajesCrudos, Telefonos.renombres(this))
        set(v) { mensajesCrudos = v }

    private var Context.mensajesCrudos: List<Mensaje>
        get() = try { JSONArray(prefs(this).getString("lista", "[]")).let { a -> (0 until a.length()).map { i -> a.getJSONObject(i).let {
            Mensaje(it.optString("id"), it.optString("de"), it.optString("nombre"), it.optString("dispositivo"), it.optString("texto"), it.optString("creado"),
                it.optString("para"), it.optString("audio"), it.optInt("dur"), it.optString("archivo"), it.optString("nombreArchivo"),
                it.optInt("partes"), it.optBoolean("handy")) } } } }
            catch (e: Exception) { emptyList() }
        set(v) = prefs(this).edit().putString("lista", JSONArray().apply { v.take(150).forEach { put(JSONObject().put("id", it.id).put("de", it.de)
            .put("nombre", it.nombre).put("dispositivo", it.dispositivo).put("texto", it.texto).put("creado", it.creado).put("para", it.para)
            .put("audio", it.audio).put("dur", it.dur).put("archivo", it.archivo).put("nombreArchivo", it.nombreArchivo)
            .put("partes", it.partes).put("handy", it.handy)) } }.toString()).apply()

    /**
     * pizarra-80: una vez por hora trae los cambios de nombre de los demás, y si este teléfono tiene un
     * nombre que todavía no publicó (también uno puesto antes de esta versión), lo publica: sus nombres
     * viejos —el del sistema y los que tuvo— apuntan al de hoy. Una lectura por hora; una escritura por cambio.
     */
    private fun ponerAlDiaLosNombres(c: Context, nube: Nube, yo: String, tel: String) {
        val p = prefs(c)
        val alias = aliasDelTelefono(c)
        val publicar = alias != null && Telefonos.faltaPublicar(c, alias)
        if (!publicar && System.currentTimeMillis() - p.getLong("nombresEn", 0) < 3600_000L) return
        if (publicar) {
            val viejos = Telefonos.anteriores(c) + nombreDelSistema(c)
            nube.publicarRenombre(viejos, alias!!)
            Telefonos.publicado(c, alias)
            Bitacora.anotar(c, "teléfono: nombre publicado")
        }
        Telefonos.guardar(c, Telefonos.renombres(c) + nube.renombres())
        p.edit().putLong("nombresEn", System.currentTimeMillis()).apply()
    }

    /** Las personas de la familia (uid → nombre), como las dijo la base la última vez. */
    var Context.personas: Map<String, String>
        get() = try { JSONObject(prefs(this).getString("personas", "{}") ?: "{}").let { o -> o.keys().asSequence().associateWith { o.optString(it) } } } catch (e: Exception) { emptyMap() }
        set(v) = prefs(this).edit().putString("personas", JSONObject(v).toString()).apply()

    /**
     * Hasta cuándo leyó este teléfono cada conversación. La primera vez vale el momento en que se instaló
     * pizarra-94: lo de antes no aparece de golpe como sin leer.
     */
    fun visto(c: Context, clave: String): Long {
        val p = prefs(c)
        if (!p.contains("vistoBase")) p.edit().putLong("vistoBase", System.currentTimeMillis()).apply()
        return p.getLong("visto:$clave", p.getLong("vistoBase", 0L))
    }

    /** Se vio la conversación: se anota hasta el último mensaje (hora de la base) y se va su aviso de la barra. */
    fun marcarVisto(c: Context, clave: String) {
        val yo = Nube(c).uid.orEmpty()
        val ultimo = c.mensajesGuardados.filter { esDeConversacion(it, clave, yo) }.mapNotNull { instante(it.creado) }.maxOrNull()
        if (ultimo != null && ultimo > visto(c, clave)) { prefs(c).edit().putLong("visto:$clave", ultimo).apply(); MensajesWidget.dibujar(c) }
        try { c.getSystemService(NotificationManager::class.java)?.cancel(avisoDe(clave)) } catch (e: Throwable) { }
    }

    /** Con quiénes se habla desde este teléfono, con lo guardado (sin red). */
    fun charlas(c: Context): List<Conversacion> =
        conversaciones(c.mensajesGuardados, Nube(c).uid.orEmpty(), nombreDelTelefono(c), c.personas) { visto(c, it) }
            .filterNot { Nube(c).enSuCasa && (it.clave == claveDePersona(Nube(c).uid.orEmpty()) || it.esClaude) }   // pizarra-101: esa charla la lee la familia: no es para anotarse cosas a uno mismo

    fun renglones(c: Context): List<Renglon> {
        val yo = Nube(c).uid.orEmpty(); val tel = nombreDelTelefono(c)
        val avisos = avisosVivos(with(Buzon) { c.avisosGuardados }, claveDe(yo, tel), Telefonos.renombres(c), System.currentTimeMillis())
        return renglonesDelWidget(charlas(c), avisos, yo, tel, java.time.LocalDate.now())
    }

    private fun avisoDe(clave: String) = "charla:$clave".hashCode()

    /** Por qué no se pudo poner al día, o «» si está al día: lo que anda bien no se dice. */
    var Context.estadoCharla: String
        get() = prefs(this).getString("estado", "").orEmpty()
        set(v) = prefs(this).edit().putString("estado", v).apply()

    /** Trae todo, avisa lo nuevo y redibuja el widget. Lo llaman el reloj, el trabajo de cada hora, la app y ⟳. Nunca tira. */
    fun ponerAlDia(c: Context) {
        val nube = Nube(c)
        try {
            if (!nube.conSesion || !nube.esTiempos) { c.estadoCharla = "Entrá con tu cuenta de Timón"; return }
            val yo = nube.uid.orEmpty(); val tel = nombreDelTelefono(c)
            val p = prefs(c)
            // pizarra-62: completo cada 6 horas (por si alguien borró uno); en el medio, sólo lo nuevo.
            val guardados = c.mensajesGuardados
            // pizarra-77: si el gestor de Claude limpió la charla, se trae entera: lo borrado se va de este teléfono.
            val limpiado = try { nube.limpiezaCharla() } catch (e: Throwable) { "" }
            val completo = hayQueTraerTodo(guardados.size, System.currentTimeMillis(), p.getLong("completo", 0), limpiado, p.getString("limpiezaVista", "").orEmpty())
            val ms = if (completo) nube.mensajes() else mezclarMensajes(guardados, nube.mensajes(guardados.maxOf { it.creado }))
            if (completo || c.personas.isEmpty()) try { nube.personas().takeIf { it.isNotEmpty() }?.let { c.personas = it } } catch (e: Throwable) { }   // pizarra-94: 2 lecturas cada 6 h
            if (completo) p.edit().putLong("completo", System.currentTimeMillis()).putString("limpiezaVista", limpiado).apply()
            try { ponerAlDiaLosNombres(c, nube, yo, tel) } catch (e: Throwable) { Bitacora.anotar(c, "nombres: ${e.javaClass.simpleName}") }
            c.mensajesGuardados = ms
            val vistos = p.getStringSet("mostrados", emptySet()) ?: emptySet()
            val nuevos = mensajesParaAvisar(ms, yo, tel, vistos, System.currentTimeMillis())
            avisar(c, ms, nuevos, yo, tel)
            // pizarra-62: un audio para mí, recién llegado, se escucha solo si así se eligió (Handy.kt).
            try { Handy.alLlegar(c, nube, nuevos) } catch (e: Throwable) { Bitacora.anotar(c, "handy: ${e.javaClass.simpleName}") }
            try { Handy.limpiar(c, nube) } catch (e: Throwable) { }
            try { Archivos.limpiar(c, nube) } catch (e: Throwable) { }
            p.edit().putStringSet("mostrados", (vistos intersect ms.map { it.id }.toSet()) + nuevos.map { it.id }).apply()
            c.estadoCharla = ""
            if (nuevos.isNotEmpty()) Bitacora.anotar(c, "mensajes: ${nuevos.size} nuevo(s)")
        } catch (e: Throwable) {
            c.estadoCharla = "Sin actualizar: " + (e.message ?: "no se pudo")
        } finally {
            MensajesWidget.dibujar(c)
            try { alCambiar?.invoke() } catch (e: Throwable) { }
        }
    }

    fun mandar(c: Context, texto: String, para: String = "", id: String = idNuevo()) {
        val nube = Nube(c)
        try { nube.mandarMensaje(texto.trim(), nombreDelTelefono(c), para, id) }
        catch (e: ErrorNube) {
            // Sin las reglas v17 la base no acepta `para`: se dice qué falta, no «no se pudo».
            if (para.isNotEmpty() && (e.message ?: "").startsWith("La base no deja"))
                throw ErrorNube("Para escribirle a un teléfono hay que publicar las reglas v17 de Timón.")
            throw e
        }
        ponerAlDia(c)
    }

    /**
     * Un aviso POR CONVERSACIÓN (no uno por mensaje), con lo que falta leer y «Responder» ahí mismo, sin abrir
     * nada (pizarra-94). Un toque abre esa conversación; al abrirla, el aviso se va.
     */
    private fun avisar(c: Context, ms: List<Mensaje>, nuevos: List<Mensaje>, yo: String, tel: String) {
        if (nuevos.isEmpty()) return
        val nm = c.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel(CANAL_MENSAJES, "Mensajes", NotificationManager.IMPORTANCE_HIGH)
            .apply { description = "Lo que te escriben en Timón." })
        val cs = conversaciones(ms, yo, tel, c.personas) { visto(c, it) }
        for (clave in nuevos.mapNotNull { claveDeMensaje(it, yo) }.distinct()) {
            if (clave == enPantalla) continue
            val con = cs.firstOrNull { it.clave == clave } ?: continue
            val sinLeer = ms.filter { esDeConversacion(it, clave, yo) && !esMia(it, clave, yo, tel) && esParaMi(it, yo, tel) }
                .take(maxOf(1, con.sinLeer).coerceAtMost(5)).reversed()
            val ultimo = sinLeer.lastOrNull() ?: continue
            val abrir = PendingIntent.getActivity(c, avisoDe(clave), CharlaActivity.abrir(c, clave), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            // Mutable: Android pone ahí adentro lo que se escribe. El Intent nombra a su receptor, que no se exporta.
            val responder = PendingIntent.getBroadcast(c, avisoDe(clave), Intent(c, ResponderCharlaReceptor::class.java).putExtra("clave", clave),
                PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0))
            val estilo = Notification.InboxStyle()
            sinLeer.forEach { estilo.addLine(resumenDeMensaje(it)) }
            val n = Notification.Builder(c, CANAL_MENSAJES).setSmallIcon(android.R.drawable.sym_action_chat)
                .setContentTitle(con.nombre).setContentText(resumenDeMensaje(ultimo))
                .setStyle(if (sinLeer.size == 1) Notification.BigTextStyle().bigText(if (ultimo.audio.isEmpty() && ultimo.archivo.isEmpty()) ultimo.texto else resumenDeMensaje(ultimo)) else estilo)
                .setCategory(Notification.CATEGORY_MESSAGE).setContentIntent(abrir).setAutoCancel(true)
                .addAction(Notification.Action.Builder(null, "Responder", responder)
                    .addRemoteInput(android.app.RemoteInput.Builder("texto").setLabel("Escribile a ${con.nombre}").build()).build())
                .apply { if (ultimo.audio.isEmpty() && ultimo.archivo.isEmpty()) addAction(Notification.Action.Builder(null, "Copiar",
                    PendingIntent.getBroadcast(c, ("copiar:" + ultimo.id).hashCode(), Intent(c, CopiarReceptor::class.java)
                        .putExtra("texto", ultimo.texto).putExtra("aviso", avisoDe(clave)),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build()) }
                .build()
            try { nm.notify(avisoDe(clave), n) } catch (e: SecurityException) { }
        }
    }

    /** Cómo salió lo que se respondió desde la barra: si salió, el aviso se va; si no, queda dicho y no se pierde el texto. */
    fun respondido(c: Context, clave: String, texto: String, error: String?) {
        if (error == null) { marcarVisto(c, clave); return }
        val nm = c.getSystemService(NotificationManager::class.java) ?: return
        val abrir = PendingIntent.getActivity(c, avisoDe(clave), CharlaActivity.abrir(c, clave, texto), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        try { nm.notify(avisoDe(clave), Notification.Builder(c, CANAL_MENSAJES).setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle("Tu respuesta no salió").setContentText("Tocá para mandarla de nuevo: $texto").setContentIntent(abrir).setAutoCancel(true).build()) } catch (e: SecurityException) { }
    }

    /** De 8 a 23, cada 10 minutos (proximoTibio); sin sesión de Tiempos, nada. */
    fun agendar(c: Context) {
        val am = c.getSystemService(AlarmManager::class.java) ?: return
        val pi = PendingIntent.getBroadcast(c, 40, Intent(c, CharlaReceptor::class.java).setAction(ACCION_CHARLA),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = Nube(c)
        if (!n.conSesion || !n.esTiempos) { am.cancel(pi); return }
        val cuando = proximoTibio(LocalDateTime.now()).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        am.setWindow(AlarmManager.RTC_WAKEUP, cuando, 2 * 60_000L, pi)
    }
}

/** pizarra-81: copiar un mensaje al portapapeles, desde la charla o desde su aviso. */
fun copiarTexto(c: Context, texto: String) {
    try { c.getSystemService(android.content.ClipboardManager::class.java)
        ?.setPrimaryClip(android.content.ClipData.newPlainText("Timón", texto)) } catch (e: Throwable) { }
}

class CopiarReceptor : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        copiarTexto(c, i.getStringExtra("texto").orEmpty())
        val id = i.getIntExtra("aviso", 0)
        if (id != 0) try { c.getSystemService(NotificationManager::class.java)?.cancel(id) } catch (e: Throwable) { }
        Bitacora.anotar(c, "charla: copiado desde el aviso")
    }
}

class CharlaReceptor : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val pendiente = goAsync()
        thread {
            // pizarra-59: cada 10 minutos se pone al día por Despertar; desde pizarra-74, lo barato
            // cada vez y todo cada 6 h (el cupo: Despertar.kt).
            try { if (enHorario(LocalDateTime.now())) Despertar.periodico(c) } catch (e: Throwable) { }
            finally { try { Charla.agendar(c) } catch (e: Throwable) { }; pendiente.finish() }
        }
    }
}

/** «Responder» desde la barra: manda sin abrir la app (pizarra-94). */
class ResponderCharlaReceptor : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val texto = android.app.RemoteInput.getResultsFromIntent(i)?.getCharSequence("texto")?.toString()?.trim().orEmpty()
        val clave = i.getStringExtra("clave").orEmpty()
        if (texto.isEmpty() || clave.isEmpty()) return
        val app = c.applicationContext
        val fin = goAsync()
        thread {
            val error = try { Charla.mandar(app, texto, clave); null } catch (e: Throwable) {
                Bitacora.anotar(app, "mensajes: la respuesta no salió: " + e.javaClass.simpleName); e.message ?: "no se pudo" }
            try { Charla.respondido(app, clave, texto, error) } catch (e: Throwable) { }
            fin.finish()
        }
    }
}

/** pizarra-62 (Mauro: «quiero que la IA pueda auditar las comunicaciones… siempre se incluirá la IA»): quien escribe o habla lo sabe antes. No se saca. */
const val AVISO_CLAUDE_LEE = "Claude lee y escucha esta charla para ayudar a coordinar."

/** El widget «Mensajes»: con quién se habla y, aparte, los avisos sin leer (pizarra-94). */
class MensajesWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, manager: AppWidgetManager, ids: IntArray) {
        dibujar(c)
        val p = goAsync(); thread { try { Charla.ponerAlDia(c) } finally { p.finish() } }
        Charla.agendar(c)
    }

    companion object {
        fun dibujar(c: Context) {
            val manager = AppWidgetManager.getInstance(c)
            val ids = manager.getAppWidgetIds(ComponentName(c, MensajesWidget::class.java))
            if (ids.isEmpty()) return
            val banderas = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val estado = with(Charla) { c.estadoCharla }
            // «Escribir» va a la persona (la primera que no es Claude ni uno mismo); si hay varias, a la lista.
            val yo = Nube(c).uid.orEmpty()
            val gente = Charla.charlas(c).filter { !it.esClaude && it.uid != yo }
            for (id in ids) {
                val v = RemoteViews(c.packageName, R.layout.widget_mensajes)
                val lista = Intent(c, MensajesServicio::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                lista.data = Uri.parse(lista.toUri(Intent.URI_INTENT_SCHEME))
                v.setRemoteAdapter(R.id.lista_mensajes, lista)
                v.setEmptyView(R.id.lista_mensajes, R.id.vacia_mensajes)
                v.setTextViewText(R.id.vacia_mensajes, if (Nube(c).conSesion) "Todavía no hay mensajes." else "Tocá y entrá con tu cuenta de Timón.")
                v.setTextViewText(R.id.estado_mensajes, estado)
                v.setViewVisibility(R.id.estado_mensajes, if (estado.isEmpty()) android.view.View.GONE else android.view.View.VISIBLE)
                val todas = PendingIntent.getActivity(c, 4300 + id, CharlaActivity.abrir(c, ""), banderas)
                v.setOnClickPendingIntent(R.id.titulo_mensajes, todas)
                v.setOnClickPendingIntent(R.id.vacia_mensajes, todas)
                v.setOnClickPendingIntent(R.id.escribir_mensaje, PendingIntent.getActivity(c, 4200 + id,
                    CharlaActivity.abrir(c, gente.singleOrNull()?.clave.orEmpty()).putExtra("teclado", true), banderas))
                v.setPendingIntentTemplate(R.id.lista_mensajes, PendingIntent.getActivity(c, 44,
                    Intent(c, AbrirActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE))
                manager.updateAppWidget(id, v)
                manager.notifyAppWidgetViewDataChanged(id, R.id.lista_mensajes)
            }
        }
    }
}

class MensajesServicio : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory = FilasMensajes(applicationContext)
}

class FilasMensajes(private val c: Context) : RemoteViewsService.RemoteViewsFactory {
    private var filas: List<Renglon> = emptyList()
    override fun onCreate() {}
    override fun onDataSetChanged() { filas = try { Charla.renglones(c) } catch (e: Throwable) { emptyList() } }
    override fun onDestroy() {}
    override fun getCount() = filas.size
    override fun getLoadingView(): RemoteViews? = null
    override fun getViewTypeCount() = 3
    override fun getItemId(posicion: Int) = posicion.toLong()
    override fun hasStableIds() = false
    override fun getViewAt(posicion: Int): RemoteViews {
        val f = filas.getOrNull(posicion) ?: return RemoteViews(c.packageName, R.layout.widget_mensaje_fila)
        if (f.tipo == "titulo") return RemoteViews(c.packageName, R.layout.widget_mensaje_titulo).apply { setTextViewText(R.id.mensaje_seccion, f.titulo) }
        if (f.tipo == "aviso") return RemoteViews(c.packageName, R.layout.widget_mensaje_aviso).apply {
            setTextViewText(R.id.aviso_sitio, f.titulo); setTextViewText(R.id.aviso_hora, f.cuando); setTextViewText(R.id.aviso_texto, f.texto)
            setOnClickFillInIntent(R.id.aviso_fila, Intent().putExtra("url", f.url).putExtra("aviso", f.aviso))
        }
        return RemoteViews(c.packageName, R.layout.widget_mensaje_fila).apply {
            setTextViewText(R.id.mensaje_inicial, inicialDe(f.titulo)); setInt(R.id.mensaje_inicial, "setBackgroundResource", circuloDe(f.clave, Nube(c).uid.orEmpty()))
            setTextViewText(R.id.mensaje_titulo, f.titulo); setTextViewText(R.id.mensaje_hora, f.cuando); setTextViewText(R.id.mensaje_texto, f.texto)
            setTextColor(R.id.mensaje_texto, Color.parseColor(if (f.sinLeer > 0) "#FFFFFF" else "#B9C0C8"))
            setTextViewText(R.id.mensaje_sin_leer, if (f.sinLeer > 9) "9+" else f.sinLeer.toString())
            setViewVisibility(R.id.mensaje_sin_leer, if (f.sinLeer > 0) android.view.View.VISIBLE else android.view.View.GONE)
            setOnClickFillInIntent(R.id.mensaje_fila, Intent().putExtra("que", "charla").putExtra("clave", f.clave))
        }
    }
}

fun inicialDe(nombre: String) = nombre.trim().take(1).uppercase()

/** El color de cada uno, siempre el mismo: Claude y mis teléfonos tienen el suyo; las personas se reparten los demás. */
fun circuloDe(clave: String, yo: String): Int = when {
    clave == claveDePersona(yo) -> R.drawable.circulo_mio
    clave.endsWith("|$APARATO_CLAUDE") -> R.drawable.circulo_claude
    else -> listOf(R.drawable.circulo_a, R.drawable.circulo_b, R.drawable.circulo_c)[Math.floorMod(clave.hashCode(), 3)]
}
