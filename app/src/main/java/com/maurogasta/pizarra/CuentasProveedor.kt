package com.maurogasta.pizarra

import android.content.ContentProvider
import android.content.ContentValues
import android.net.Uri
import android.os.Bundle

// ─────────────────────────────────────────────────────────────────────────────
// CuentasProveedor.kt — La puerta por la que cada APK pide SU sesión. Sello: pizarra-103
//
// Al abrir, la app de Casa Verde (o remate, el panel…) pregunta acá con `call("sesion", <adónde va>)`. Se le contesta
// SÓLO a una de `CLIENTES`: por su paquete y por la huella de su firma —un paquete con el mismo nombre firmado por otro
// no recibe nada—, y sólo la sesión de SU base. Nunca la contraseña: esta app no la tiene.
//
// Contesta: `pagina` (el HTML de un instante que deja la sesión y sigue), `cuando` (para no volver a pedir la misma) y
// `aviso` (lo que falta: confirmar el mail, que aprueben el pedido…), que la APK muestra. Los textos salen de acá, así
// cambiarlos no pide recompilar siete apps.
//
// pizarra-103: `call("avisos")` contesta hasta qué día Timón ya tiene programados los avisos de ESA app (`hasta`, vacío = ninguno). La APK lo pregunta
// antes de sonar y, si avisa Timón, se calla (Central.java). Sólo es cierto si de verdad van a verse: con las notificaciones de Timón
// apagadas contesta vacío, y avisa la app.
// ─────────────────────────────────────────────────────────────────────────────

const val AUTORIDAD_CUENTAS = "com.maurogasta.pizarra.cuentas"

class CuentasProveedor : ContentProvider() {
    override fun onCreate() = true

    override fun call(metodo: String, arg: String?, extras: Bundle?): Bundle? {
        val c = context ?: return null
        if (metodo != "sesion" && metodo != "avisos") return null
        val quien = callingPackage
        val cl = Cuentas.cliente(c, quien)
        if (cl == null) { Bitacora.anotar(c, "cuentas: la puerta rechazó a ${quien ?: "alguien sin nombre"}"); return null }
        if (metodo == "avisos") return try { responderAvisos(c, quien.orEmpty()) } catch (e: Throwable) { Bitacora.anotar(c, "avisos de la app: ${e.javaClass.simpleName}"); null }
        return try { responder(c, cl, arg.orEmpty(), extras?.getLong("usada", 0L) ?: 0L) }
        catch (e: Throwable) { Bitacora.anotar(c, "cuentas: ${e.javaClass.simpleName}"); null }
    }

    override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?) = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, valores: ContentValues?): Uri? = null
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0

    companion object {
        fun responderAvisos(c: android.content.Context, paquete: String): Bundle = Bundle().apply {
            val nm = c.getSystemService(android.app.NotificationManager::class.java)
            val suenan = nm != null && nm.areNotificationsEnabled() && nm.getNotificationChannel(CANAL_RECORDATORIO)?.importance != android.app.NotificationManager.IMPORTANCE_NONE
            putString("hasta", if (suenan) avisosHasta(with(Alarmas) { c.alertasGuardadas }, ALERTAS_DE_APP[paquete]) else "")
        }

        fun responder(c: android.content.Context, cl: Cliente, destino: String, usada: Long): Bundle {
            for (d in cl.destinos) Cuentas.alDia(c, d.cuenta)   // si esperaba, se mira ahora: entrar no depende de la próxima ronda
            val b = Bundle()
            val (sesiones, cuando) = Cuentas.paraLaPagina(c, cl.destinos, usada)
            if (sesiones.length() > 0 && destino.startsWith("https://")) { b.putString("pagina", paginaDeEntrada(sesiones, destino)); b.putLong("cuando", cuando) }
            val primera = cl.destinos.first().cuenta
            b.putString("aviso", avisoParaLaApp(cuenta(primera)!!.nombre, Cuentas.de(c, primera)))
            return b
        }
    }
}
