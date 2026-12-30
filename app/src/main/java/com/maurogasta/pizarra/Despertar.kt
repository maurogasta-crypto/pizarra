package com.maurogasta.pizarra

import android.content.Context
import android.os.Handler
import android.os.Looper

// ─────────────────────────────────────────────────────────────────────────────
// Despertar.kt — Ponerse al día, POR PARTES. Sello: pizarra-74
//
// Mauro, 24-oct-2026: «renovar todas las pizarras en cada modificación, además
// de una vez por hora»; y después: «los mensajes en el ecosistema tienen que
// usar ese canal para notificar despertando el dispositivo». Es el UNO lugar
// que se llama cuando hay que ponerse al día.
//
// pizarra-74 (28-oct-2026, tiempos:A42): el 27-oct la base de Tiempos se quedó
// SIN CUPO de lecturas (50.000 por día, Firebase Spark). Hasta pizarra-73 cada
// aviso —un mensaje, una tarea tachada, una prueba del enlace— hacía que CADA
// Pizarra de la base bajara TODO: las tareas enteras (dos veces: la pizarra y
// la agenda), la agenda, las alarmas, los avisos, la charla y el enlace. Y
// cada 10 minutos, lo mismo. Eso crece con (tareas × teléfonos × avisos) y no
// entra en el cupo con 10 personas. Desde acá:
//   · el aviso trae SÓLO la parte que cambió (`partesDe(que)`): un mensaje
//     trae la charla; una tarea, la pizarra y la agenda; una alerta, las
//     alarmas y la agenda. El «todo» del enlace trae el enlace y la charla;
//   · una misma parte no se trae dos veces en `ESPACIO_MS`: una ráfaga de
//     avisos se junta en una vuelta más al final (`demora`), así no se pierde
//     el último cambio;
//   · cada 10 minutos (de 8 a 23, `Charla.agendar`) sólo lo barato —la charla
//     desde lo último, el enlace y las llamadas: una lectura cada uno si no hay
//     nada—, y TODO cada `TODO_CADA_MS` como red por si se perdió un aviso.
// CUPO (Spark: 50.000 lecturas por día por base), con unas 150 tareas. Traer
// todo son ~200 lecturas (las tareas, 150; la agenda y las alarmas, ~45; lo
// demás, unas pocas); una tarea que cambia, ~170 (tareas y agenda juntas,
// `conTareasCompartidas`); un mensaje, ~1. Por teléfono y por día: lo barato
// cada 10 min, 3 × 90 = 270; la red de seguridad, ~3 × 200 = 600. Con 10
// teléfonos: ~9.000, más ~1.700 por cada tarea que cambia (20 por día:
// ~34.000). Unas 43.000: entra, justo. Hoy son 4 teléfonos (~17.000). Si se
// acerca, lo que sigue es traer sólo las tareas cambiadas (anotado en tiempos:A42).
// pizarra-84: el widget «Hoy» suma UNA lectura (`hoy/{uid}`) por aviso de
// tareas y cada 10 minutos: 4 teléfonos × 90 = 360 por día; con 10, 900.
// Las LUCES no: preguntarle a Tuya cada 10 minutos gastaría su cupo de
// consultas (ver Tibio.kt).
// ─────────────────────────────────────────────────────────────────────────────

const val ESPACIO_MS = 20_000L
const val TODO_CADA_MS = 6 * 3600_000L

// pizarra-106 (30-dic-2026, tiempos:A42: sin cupo otra vez el 29-dic). La cuenta de arriba NO contaba lo automático: cada widget
// que se redibuja solo (cada media hora) y el trabajo de cada hora bajaban las tareas (dos veces), la agenda, las alertas y el
// buzón entero, hubiera cambiado algo o no: hasta ~14.000 lecturas por teléfono y por día, y con cuatro, casi todo el cupo.
// Lo que cambia llega por el aviso instantáneo; lo automático es sólo la red por si uno se pierde. Desde acá, lo automático
// espera `AUTOMATICO_CADA_MS` desde la última bajada (las alertas, una hora). Queda en ~3.000 por teléfono: con 10, ~30.000.
// pizarra-107 (el mismo día, Indice.kt): y lo que no cambió no se baja: una pasada sin cambios cuesta 1 lectura. Con unas 90 pasadas por
// día y lo que de verdad cambia, ~1.000 por teléfono (calculado): con 10, ~10.000.
// Cuánto lee de verdad cada teléfono lo dice `salud/` («lee.hoy», «lee.ayer»; Salud.kt).
const val AUTOMATICO_CADA_MS = 3 * 3600_000L
const val ALERTAS_CADA_MS = 55 * 60_000L

/** ¿Le toca a una bajada AUTOMÁTICA? Un reloj corrido hacia atrás no la frena. */
fun tocaAutomatico(ahora: Long, ultima: Long, cada: Long = AUTOMATICO_CADA_MS): Boolean = ultima == 0L || ahora - ultima >= cada || ultima > ahora

/** Las partes que se pueden poner al día por separado. */
val PARTES = listOf("llamadas", "mensajes", "tareas", "agenda", "alarmas", "camioneta", "hoy")
// pizarra-84: «hoy» es UNA lectura (el documento que arma Timón): va con lo barato.
private val BARATAS = setOf("llamadas", "mensajes", "camioneta", "hoy")

/** Qué partes trae un aviso, según lo que cambió (`que` de despertar.mjs). Lo desconocido trae todo. */
fun partesDe(que: String?): Set<String> = when (que) {
    "llamadas" -> setOf("llamadas")
    "mensajes" -> setOf("mensajes")
    "tareas" -> setOf("tareas", "agenda", "hoy")          // pizarra-84: Timón despierta por hoy/ con «tareas»
    "agenda" -> setOf("agenda")
    "alertas" -> setOf("alarmas", "agenda")
    "avisos", "plata" -> setOf("alarmas", "mensajes")     // los avisos de Claude viven en el buzón (Alarmas); el widget Mensajes los muestra
    "reservas", "pedidos" -> emptySet()                   // pizarra-94: lo de Casa Verde llega por «Hoy», que arma Timón (y despierta con «tareas»)
    "todo" -> setOf("camioneta", "mensajes")              // lo usan los avisos de la camioneta (Camioneta.kt)
    else -> PARTES.toSet()
}

/** Lo de cada 10 minutos: lo barato siempre, y todo si pasaron `TODO_CADA_MS` desde la última vez. */
fun partesPeriodicas(ahora: Long, ultimoTodo: Long): Set<String> =
    if (ahora - ultimoTodo >= TODO_CADA_MS) PARTES.toSet() else BARATAS

/** 0: traerla ya. Más de 0: se trajo hace poco; volver a traerla dentro de tanto. */
fun demora(ahora: Long, ultima: Long?): Long =
    if (ultima == null || ahora - ultima >= ESPACIO_MS) 0L else ESPACIO_MS - (ahora - ultima)

object Despertar {
    private val ultima = HashMap<String, Long>()
    private val agendadas = HashSet<String>()
    private val principal by lazy { Handler(Looper.getMainLooper()) }

    /** pizarra-106: cuándo se bajó bien cada cosa por última vez, venga de donde venga. */
    private fun bajadas(c: Context) = c.applicationContext.getSharedPreferences("bajadas", Context.MODE_PRIVATE)
    fun bajada(c: Context, que: String) = bajadas(c).edit().putLong(que, System.currentTimeMillis()).apply()
    fun toca(c: Context, que: String, cada: Long = AUTOMATICO_CADA_MS) = tocaAutomatico(System.currentTimeMillis(), bajadas(c).getLong(que, 0L), cada)

    /** Todo lo que se muestra o suena, al día. */
    fun todo(c: Context) = partes(c, PARTES.toSet())

    /** Lo que trae el aviso instantáneo. */
    fun por(c: Context, que: String?) { Indice.llegoAviso(c, que); partes(c, partesDe(que)) }   // pizarra-107: si el índice no explica el aviso, se baja igual

    /** Cada 10 minutos (CharlaReceptor). */
    fun periodico(c: Context) {
        val p = c.applicationContext.getSharedPreferences("despertar", Context.MODE_PRIVATE)
        val ahora = System.currentTimeMillis()
        val cuales = partesPeriodicas(ahora, p.getLong("todo", 0L))
        if (cuales.size == PARTES.size) p.edit().putLong("todo", ahora).apply()
        // pizarra-107: una lectura dice qué cambió desde la vez anterior, y eso se trae: un aviso perdido se nota en 10 minutos y no en horas.
        partes(c, cuales + Indice.partesNuevas(c))
        // pizarra-78: el parte de salud, una vez por hora (Salud.kt).
        // pizarra-90: la versión nueva se busca también sin abrir la app (a lo sumo cada 6 h, Actualizar.kt).
        try { Actualizar.revisar(c.applicationContext) } catch (e: Throwable) { }
        kotlin.concurrent.thread(name = "salud") { try { Salud.subir(c.applicationContext) } catch (e: Throwable) { } }
    }

    /** Cada parte en su hilo y ninguna tira. Las que se trajeron hace poco esperan su turno, una sola vez. */
    fun partes(c: Context, cuales: Set<String>) {
        val app = c.applicationContext
        val ahora = System.currentTimeMillis()
        val ya = mutableSetOf<String>()
        synchronized(this) {
            for (parte in cuales) {
                val d = demora(ahora, ultima[parte])
                if (d == 0L) { ultima[parte] = ahora; ya += parte }
                else if (agendadas.add(parte)) principal.postDelayed({
                    synchronized(this) { agendadas.remove(parte) }
                    partes(app, setOf(parte))
                }, d)
            }
        }
        if ("llamadas" in ya) try { Llamadas.revisar(app) } catch (e: Throwable) { }   // pizarra-63: si alguien está llamando, primero
        if ("mensajes" in ya) try { Charla.ponerAlDia(app) } catch (e: Throwable) { Bitacora.anotar(app, "despertar: mensajes: ${e.javaClass.simpleName}") }
        // La pizarra y la agenda leen las mismas tareas: juntas, se piden una vez.
        if ("tareas" in ya && "agenda" in ya) try { conTareasCompartidas(app) } catch (e: Throwable) { }
        else {
            if ("tareas" in ya) try { PizarraWidget.actualizarDesdeLaRed(app, null, conLuces = false) } catch (e: Throwable) { }
            if ("agenda" in ya) try { AgendaWidget.actualizar(app, null) } catch (e: Throwable) { }
        }
        if ("alarmas" in ya) try { Alarmas.sincronizar(app) } catch (e: Throwable) { }
        if ("hoy" in ya) try { HoyWidget.actualizar(app, null) } catch (e: Throwable) { }   // pizarra-84: el widget «Hoy»
        if ("camioneta" in ya) kotlin.concurrent.thread(name = "camioneta") { try { Camioneta.ponerAlDia(app) } catch (e: Throwable) { } }   // Camioneta.kt: lo que dejó la app de la Hilux
    }

    private fun conTareasCompartidas(app: Context) {
        kotlin.concurrent.thread {
            val tareas = try { Nube(app).let { if (it.conSesion && it.esTiempos) it.tareas() else null } } catch (e: Throwable) { null }
            try { PizarraWidget.actualizarDesdeLaRed(app, null, conLuces = false, tareas = tareas) } catch (e: Throwable) { }
            try { AgendaWidget.actualizar(app, null, tareas = tareas) } catch (e: Throwable) { }
        }
    }
}
