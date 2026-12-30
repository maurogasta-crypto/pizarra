package com.maurogasta.pizarra

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

// ─────────────────────────────────────────────────────────────────────────────
// Cuentas.kt — Un solo registro para todas las apps de «Mis apps». Sello: pizarra-102
//
// Mauro, 24-dic-2026: «Todas las apps que se cargan en el widget es el widget que las loguea haciendo el
// registro una sola vez. Los usuarios que no estén generados hace la solicitud y queda para ser aprobados, si es
// necesario la confirmación de mail se avisa en la apk a la que se intenta acceder».
//
// Cada app sigue teniendo SU base y SU cuenta. Con el mail y la contraseña, tipeados una vez, se entra en cada una;
// donde no hay cuenta se crea y se deja el pedido (`solicitudes/`, lo mismo que hace alta.js de `datos`). **Crear la
// cuenta no da permiso**: lo da un administrador de esa app, y lo garantizan las reglas de cada base.
//
// ── LO QUE SE GUARDA ────────────────────────────────────────────────────────
// La contraseña NO (se usa y se olvida). Queda el `refreshToken` de cada app, como el de Timón: se revoca desde la
// consola sin tocar la contraseña. Fuera de las copias (`sin_copias.xml`).
//
// ── QUIÉN LO RECIBE ─────────────────────────────────────────────────────────
// Cada APK, sólo lo SUYO, por CuentasProveedor.kt, y sólo si su paquete Y la huella de su firma son los de acá.
// Si una llave de firma cambia, cambia su huella acá en la misma tanda.
// ─────────────────────────────────────────────────────────────────────────────

/** Dónde queda escrita la sesión en la página de esa app: `app` es el nombre con que ESA página arma Firebase. */
data class DestinoWeb(val cuenta: String, val app: String = "[DEFAULT]")

data class Cuenta(
    val id: String, val nombre: String, val proyecto: String, val clave: String, val referer: String,
    /** La colección donde está la ficha de quien tiene permiso. */
    val fichas: String = "usuarios",
    /** Cómo se pide: «comun» (solicitudes/ de alta.js), «timon», «panel» o «bandomaps» (exige el mail confirmado). */
    val pedido: String = "comun",
) { val docs get() = "projects/$proyecto/databases/(default)/documents" }

private fun deSitio(id: String, nombre: String, fichas: String = "usuarios", pedido: String = "comun") =
    SITIOS.first { it.id == id }.let { Cuenta(id, nombre, it.proyecto, it.clave, it.referer, fichas, pedido) }

// Las claves web son públicas por diseño (están en el código de cada sitio). La Hilux y el Theremin no tienen cuenta de persona.
val CUENTAS = listOf(
    deSitio("tiempos", "Timón", "miembros", "timon"),
    deSitio("casaverde", "Casa Verde"),
    deSitio("casayourte", "CasaYourte"),
    Cuenta("casapuntos", "Casa de Puntos", "casapuntos-743e8", "AIzaSyD7N5xyOLqGQfT_UP-oJDWI5wUUusUjZNI", "https://maurogasta-crypto.github.io/casapuntos/"),
    Cuenta("escuela", "Escuela", "roli-467a4", "AIzaSyBJHfPcCoYZkm7As--nMxeVieqFEKduAMk", "https://maurogasta-crypto.github.io/roli/"),
    deSitio("remate", "remate"),
    Cuenta("panel", "El panel", "datos-830f8", "AIzaSyAxWOM9ZEHt6CXh8Nf1qU6FvL2uh1wFbug", "https://maurogasta-crypto.github.io/datos/", "personas", "panel"),
    Cuenta("bandomaps", "BandoMaps", "tocatoca-621a5", "AIzaSyDdBEPqcKk9815MS2CdOlaFHmJcEup2UFU", "https://tocatoca-il7f.vercel.app/", pedido = "bandomaps"),
    Cuenta("camila", "Kamilly", "cami-ab0dc", "AIzaSyBj8OZFyInP_GuC42RGBHhZvzqxkzxJQk8", "https://maurogasta-crypto.github.io/Cami/"),
)
fun cuenta(id: String?): Cuenta? = CUENTAS.firstOrNull { it.id == id }

/** Qué cuenta usa cada app de «Mis apps» (`APPS_ECO`); las que no están acá no tienen cuenta. */
val CUENTA_DE_APP = mapOf("timon" to "tiempos", "casaverde" to "casaverde", "casayourte" to "casayourte", "casapuntos" to "casapuntos",
    "remate" to "remate", "panel" to "panel", "bandomaps-alumno" to "bandomaps", "bandomaps-docente" to "bandomaps", "camila" to "camila")

/** Las APK que pueden pedir su sesión: su huella de firma (SHA-256) y dónde la usa su página. La primera cuenta es la que da los avisos. */
data class Cliente(val huella: String, val destinos: List<DestinoWeb>)
val CLIENTES = mapOf(
    "com.maurogasta.casaverde" to Cliente("3C4372900949BB9237721B101338FB85088F1750DC3BBDEE271AEA9C84CF8005", listOf(DestinoWeb("casaverde"))),
    "com.maurogasta.casayourte" to Cliente("9F97D00393D0640181C7C658301A988A6475DF3E1D8D7AD94596717600765230", listOf(DestinoWeb("casayourte"))),
    // pizarra-109: a Casa de Puntos, SÓLO la suya. Su llave de firma es pública (así lo decidió Mauro), o sea que la firma no alcanza para saber que es ella:
    // otra app con el mismo nombre podría pedir. La de la escuela (fichas, fotos y evaluaciones de los chicos) se entra una vez adentro, con la cuenta de la casa.
    "com.maurogasta.casapuntos" to Cliente("8216C4E9FBCDE5B34A2A9F26E595E80550D1466F39C3C7A2380AF1AA818B0AF8", listOf(DestinoWeb("casapuntos"))),
    "com.maurogasta.remate" to Cliente("94CC9A45226AED26270FADD31AB0689ABD8B7EC6AABFC5AE8A752B17190F08C1", listOf(DestinoWeb("remate"))),
    "com.maurogasta.panel" to Cliente("FEADA876FDC18C4CB3E45829E479908E5D2C1D27B8750889419803735136780B", listOf(DestinoWeb("panel"))),
    "com.maurogasta.bandomaps.alumno" to Cliente("1F93670E5BF6AB761EAE882E8534C200C042F5F52CFFEC0F3594C8A5A2F5B7EF", listOf(DestinoWeb("bandomaps"))),
    "com.maurogasta.bandomaps.docente" to Cliente("47B9E9EDA0FC31A1CB66979AA2F6E7D2115E8CDBBAFAFFB4EF1A8250EF736E2A", listOf(DestinoWeb("bandomaps"))),
    "com.maurogasta.cami" to Cliente("CEAECAC8ACF09A46C530E67AF65D73D73B28D13465D8AC8540A252F32F97026D", listOf(DestinoWeb("camila"))),
)
/** Las que usa el sitio de Timón adentro de esta app: los nombres son los de `firebase-init.js` y los conectores de cada sitio. */
val DESTINOS_TIMON = listOf(DestinoWeb("tiempos", "tiempos"), DestinoWeb("casaverde"), DestinoWeb("escuela", "escuela"), DestinoWeb("casapuntos", "casapuntos"))

// ── En qué quedó cada una ───────────────────────────────────────────────────
const val C_NADA = ""             // todavía no se probó
const val C_LISTA = "lista"       // entró y tiene permiso
const val C_ESPERA = "espera"     // el pedido quedó hecho
const val C_MAIL = "mail"         // falta confirmar el mail
const val C_INVITADA = "invitada" // hay una invitación: se termina en la propia app
const val C_CLAVE = "clave"       // ese mail ya tiene cuenta, con otra contraseña
const val C_FALTA = "falta"       // con esta contraseña no entró y todavía no se creó
const val C_APAGADA = "apagada"   // un administrador la desactivó
const val C_SIN_PEDIDO = "sin-pedido" // la cuenta quedó, pero la base no dejó guardar el pedido
val POR_VENIR = setOf(C_ESPERA, C_MAIL, C_INVITADA, C_SIN_PEDIDO)   // se vuelven a mirar solas

data class Sesion(val estado: String = C_NADA, val mail: String = "", val nombre: String = "", val uid: String = "", val refresh: String = "",
                  /** Desde cuándo sirve esta sesión: cada app usa una sesión UNA vez, así «Salir» en esa app sigue siendo salir. */
                  val cuando: Long = 0)

fun sesionDeJson(t: String?): Sesion = try { JSONObject(t.orEmpty()).let {
    Sesion(it.optString("estado"), it.optString("mail"), it.optString("nombre"), it.optString("uid"), it.optString("refresh"), it.optLong("cuando")) }
} catch (e: Exception) { Sesion() }
fun sesionAJson(s: Sesion): String = JSONObject().put("estado", s.estado).put("mail", s.mail).put("nombre", s.nombre).put("uid", s.uid)
    .put("refresh", s.refresh).put("cuando", s.cuando).toString()

/** Lo que ve la persona al lado de cada app, en «Entrar en todas». */
fun decirEstado(s: Sesion): String = when (s.estado) {
    C_LISTA -> "✓ Lista"
    C_ESPERA -> "Pedido hecho: falta que un administrador lo apruebe"
    C_MAIL -> "Falta confirmar el mail: tocá el enlace que te mandamos"
    C_INVITADA -> "Tenés una invitación: abrí la app y completá tu nombre"
    C_CLAVE -> "Tu cuenta acá tiene otra contraseña"
    C_FALTA -> "Con esa contraseña no entró"
    C_APAGADA -> "Tu cuenta está desactivada: hablá con un administrador"
    C_SIN_PEDIDO -> "La cuenta quedó creada, pero no pude dejar el pedido: avisale a un administrador"
    else -> "Sin entrar todavía"
}

/** Lo que muestra la propia APK cuando se la quiere abrir y falta algo; vacío = nada que decir. */
fun avisoParaLaApp(nombre: String, s: Sesion): String = when (s.estado) {
    C_MAIL -> "Falta confirmar tu mail. Te mandamos un correo a ${s.mail}: tocá el enlace (mirá también en spam) y volvé a abrir $nombre."
    C_ESPERA -> "Tu pedido para entrar a $nombre ya está hecho. Cuando un administrador lo apruebe, entrás solo: no hace falta escribir nada."
    C_INVITADA -> "Tenés una invitación para $nombre. Entrá con ${s.mail} y tu contraseña para terminar el registro."
    C_CLAVE -> "Tu cuenta de $nombre tiene otra contraseña. Entrá con ésa, o elegí una nueva desde Timón → Entrar en todas."
    C_APAGADA -> "Tu cuenta de $nombre está desactivada. Hablá con un administrador."
    C_SIN_PEDIDO -> "Tu cuenta de $nombre quedó creada, pero falta que un administrador te dé permiso. Avisale."
    else -> ""
}

/** pizarra-102: qué se le dice a quien quiso entrar a Timón y todavía no puede; vacío = entró. */
fun avisoDeEntrada(t: Sesion): String = when (t.estado) {
    C_LISTA -> ""
    C_FALTA -> "El mail o la contraseña no son. Son los mismos de Casa Verde."
    C_CLAVE -> "Tu cuenta de Timón tiene otra contraseña. Tocá «Olvidé la contraseña» y poné la misma que en Casa Verde."
    else -> avisoParaLaApp("Timón", t)
}

/** El dibujito delante del nombre, en el widget. */
fun marcaDeEstado(estado: String): String = when (estado) { C_ESPERA, C_SIN_PEDIDO -> "⏳ "; C_MAIL, C_INVITADA -> "✉ "; C_CLAVE -> "🔑 "; else -> "" }

// ── Lo que se le manda a cada base ──────────────────────────────────────────
private fun txt(v: String) = JSONObject().put("stringValue", v)

/** El pedido, exactamente con los campos que deja la regla de cada base. */
fun cuerpoSolicitud(c: Cuenta, uid: String, mail: String, nombre: String, ahora: String): JSONObject {
    val f = JSONObject()
    val hora = JSONObject().put("timestampValue", ahora)
    when (c.pedido) {
        "timon" -> f.put("email", txt(mail)).put("nombre", txt(nombre.take(40))).put("creadoEn", hora)
        "panel" -> f.put("mail", txt(mail)).put("nombre", txt(nombre.take(80))).put("mensaje", txt("")).put("creadoEn", txt(ahora.take(10)))
        else -> f.put("mail", txt(mail)).put("nombre", txt(nombre.take(60)))
    }
    val w = JSONObject().put("update", JSONObject().put("name", "${c.docs}/solicitudes/$uid").put("fields", f))
        .put("currentDocument", JSONObject().put("exists", false))
    // La hora de los pedidos comunes la pone el servidor: las reglas la comparan con la suya.
    if (c.pedido == "comun") w.put("updateTransforms", JSONArray().put(JSONObject().put("fieldPath", "creadoEn").put("setToServerValue", "REQUEST_TIME")))
    return JSONObject().put("writes", JSONArray().put(w))
}

/** BandoMaps no usa `solicitudes/`: el pedido es la propia ficha, inactiva (reglas v3; `fichaPendiente` de registro.js). */
fun cuerpoFichaBandoMaps(c: Cuenta, uid: String, mail: String, nombre: String, docente: Boolean, ahora: Long): JSONObject =
    JSONObject().put("writes", JSONArray().put(JSONObject()
        .put("update", JSONObject().put("name", "${c.docs}/usuarios/$uid").put("fields", JSONObject()
            .put("nombre", txt(nombre.take(60))).put("mail", txt(mail.lowercase())).put("rol", txt("alumno"))
            .put("activo", JSONObject().put("booleanValue", false)).put("pidio", txt(if (docente) "docente" else "alumno"))
            .put("creado", JSONObject().put("integerValue", ahora.toString()))))
        .put("currentDocument", JSONObject().put("exists", false))))

/** pizarra-102: quien Mauro invitó abre SU Timón al entrar (reglas v32 de Tiempos): el nombre y los contactos, tal cual los de la invitación. */
fun cuerpoCasaPropia(c: Cuenta, uid: String, mail: String, invitacion: JSONObject, ahora: String): JSONObject =
    JSONObject().put("writes", JSONArray().put(JSONObject()
        .put("update", JSONObject().put("name", "${c.docs}/casas/$uid").put("fields", JSONObject()
            .put("nombre", invitacion.getJSONObject("nombre")).put("con", invitacion.getJSONObject("con")).put("email", txt(mail)).put("creadoEn", txt(ahora))))
        .put("currentDocument", JSONObject().put("exists", false))))

/** El usuario tal como lo guarda el SDK web de Firebase (`user.toJSON()`): lo que la página encuentra al abrir. */
fun usuarioWeb(c: Cuenta, d: DestinoWeb, s: Sesion, idToken: String, verificado: Boolean): JSONObject = JSONObject()
    .put("uid", s.uid).put("email", s.mail).put("emailVerified", verificado).put("isAnonymous", false)
    .put("providerData", JSONArray().put(JSONObject().put("providerId", "password").put("uid", s.mail).put("displayName", JSONObject.NULL)
        .put("email", s.mail).put("phoneNumber", JSONObject.NULL).put("photoURL", JSONObject.NULL)))
    // Sin vencimiento: la página renueva apenas arranca y el token de una hora no se usa.
    .put("stsTokenManager", JSONObject().put("refreshToken", s.refresh).put("accessToken", idToken).put("expirationTime", 1))
    .put("createdAt", s.cuando.toString()).put("lastLoginAt", s.cuando.toString()).put("apiKey", c.clave).put("appName", d.app)
fun claveWeb(c: Cuenta, d: DestinoWeb) = "firebase:authUser:${c.clave}:${d.app}"

/** La página de un instante que deja las sesiones y sigue a [destino]. Nada de lo de adentro puede cerrar el <script>. */
fun paginaDeEntrada(sesiones: JSONObject, destino: String): String {
    val j = sesiones.toString().replace("<", "\\u003c")
    return "<!doctype html><meta charset=utf-8><script>try{var s=$j;for(var k in s)localStorage.setItem(k,JSON.stringify(s[k]))}catch(e){}" +
        "location.replace(${JSONObject.quote(destino).replace("<", "\\u003c")})</script>"
}

/** La red, aparte: el banco prueba lo que se decide sin salir a internet. */
interface RedCuentas {
    /** Devuelve el cuerpo, o tira ErrorCuenta con el código que dio Firebase. */
    fun post(c: Cuenta, url: String, cuerpo: String, tipo: String = "application/json", token: String? = null): String
    /** El documento, o null si no existe. */
    fun leer(c: Cuenta, ruta: String, token: String): JSONObject?
}
class ErrorCuenta(val codigo: String, mensaje: String = codigo) : Exception(mensaje)

object RedDeVerdad : RedCuentas {
    override fun post(c: Cuenta, url: String, cuerpo: String, tipo: String, token: String?) = ir(c, url, "POST", cuerpo, tipo, token)
    override fun leer(c: Cuenta, ruta: String, token: String): JSONObject? = try {
        JSONObject(ir(c, "https://firestore.googleapis.com/v1/${c.docs}/$ruta", "GET", null, "", token))
    } catch (e: ErrorCuenta) { if (e.codigo == "NOT_FOUND") null else throw e }

    private fun ir(c: Cuenta, url: String, metodo: String, cuerpo: String?, tipo: String, token: String?): String {
        if (Nube.sinRed) throw ErrorCuenta("SIN_RED", "Sin conexión.")
        val h = URL(url).openConnection() as HttpURLConnection
        try {
            h.requestMethod = metodo; h.connectTimeout = 8_000; h.readTimeout = 12_000
            h.setRequestProperty("Referer", c.referer)
            if (token != null) h.setRequestProperty("Authorization", "Bearer $token")
            if (cuerpo != null) { h.doOutput = true; h.setRequestProperty("Content-Type", tipo); h.outputStream.use { it.write(cuerpo.toByteArray(Charsets.UTF_8)) } }
            val n = h.responseCode
            val t = (if (n in 200..299) h.inputStream else h.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (n !in 200..299) throw ErrorCuenta(codigoDeError(t, n), motivo(n, t))
            return t
        } catch (e: ErrorCuenta) { throw e } catch (e: Exception) { throw ErrorCuenta("SIN_RED", "Sin conexión. Probá de nuevo cuando haya señal.") } finally { h.disconnect() }
    }
}

/** «INVALID_LOGIN_CREDENTIALS», «EMAIL_EXISTS», «NOT_FOUND»…: Auth lo dice en `message` y Firestore en `status`. */
fun codigoDeError(texto: String, http: Int): String = try {
    val e = JSONObject(texto).getJSONObject("error")
    val m = e.optString("message").substringBefore(' ')
    if (m.isNotEmpty() && m == m.uppercase()) m else e.optString("status").ifEmpty { "HTTP_$http" }
} catch (e: Exception) { "HTTP_$http" }

/** Lo que se decide con cada app. Sin Android: recibe la red y devuelve cómo quedó. */
class MotorCuentas(private val red: RedCuentas, private val ahora: () -> Long = System::currentTimeMillis) {
    private fun auth(c: Cuenta, que: String) = "https://identitytoolkit.googleapis.com/v1/accounts:$que?key=${c.clave}"

    data class Token(val id: String, val refresh: String)

    /** Entra con el mail y la contraseña. Sin [crear], una cuenta que no entra queda «falta» y no se crea nada. */
    fun conectar(c: Cuenta, mail: String, clave: String, nombre: String, crear: Boolean, docente: Boolean = false): Sesion {
        val cuerpo = JSONObject().put("email", mail).put("password", clave).put("returnSecureToken", true).toString()
        val j = JSONObject(try { red.post(c, auth(c, "signInWithPassword"), cuerpo) } catch (e: ErrorCuenta) {
            if (e.codigo == "USER_DISABLED") return Sesion(C_APAGADA, mail, nombre)
            if (e.codigo !in setOf("INVALID_LOGIN_CREDENTIALS", "EMAIL_NOT_FOUND", "INVALID_PASSWORD")) throw e
            if (!crear) return Sesion(C_FALTA, mail, nombre)
            // Firebase no dice si el mail existe: lo dice al querer crearla.
            try { red.post(c, auth(c, "signUp"), cuerpo) } catch (e2: ErrorCuenta) {
                if (e2.codigo == "EMAIL_EXISTS") return Sesion(C_CLAVE, mail, nombre)
                throw e2
            }
        })
        // El mail, como quedó en la cuenta y no como se tipeó: es lo que comparan las reglas.
        val s = Sesion(C_NADA, j.optString("email").ifEmpty { mail }, nombre, j.getString("localId"), j.getString("refreshToken"), ahora())
        return revisar(c, s, Token(j.getString("idToken"), s.refresh), docente)
    }

    fun token(c: Cuenta, refresh: String): Token {
        val j = JSONObject(red.post(c, "https://securetoken.googleapis.com/v1/token?key=${c.clave}",
            "grant_type=refresh_token&refresh_token=" + URLEncoder.encode(refresh, "UTF-8"), "application/x-www-form-urlencoded"))
        return Token(j.getString("id_token"), j.optString("refresh_token").ifEmpty { refresh })
    }

    fun verificado(c: Cuenta, idToken: String): Boolean =
        JSONObject(red.post(c, auth(c, "lookup"), JSONObject().put("idToken", idToken).toString()))
            .optJSONArray("users")?.optJSONObject(0)?.optBoolean("emailVerified") ?: false

    /** ¿Tiene permiso? Si no, deja el pedido (una vez) y dice qué falta. */
    fun revisar(c: Cuenta, s: Sesion, con: Token? = null, docente: Boolean = false): Sesion {
        var t = con ?: token(c, s.refresh)
        val quien = s.copy(refresh = t.refresh)
        // El dueño del panel no tiene ficha: las reglas lo conocen por su UID.
        if (c.pedido == "panel" && try { red.leer(c, "proyectos/panel", t.id) != null } catch (e: ErrorCuenta) { if (e.codigo == "SIN_RED") throw e; false }) return quien.copy(estado = C_LISTA)
        val ficha = (red.leer(c, "${c.fichas}/${s.uid}", t.id)
            // pizarra-101: en Timón también tiene permiso quien tiene su propia casa (con las reglas de antes, la base dice que no: es lo mismo que no tener).
            ?: if (c.pedido == "timon") try { red.leer(c, "casas/${s.uid}", t.id) } catch (e: ErrorCuenta) { if (e.codigo == "SIN_RED") throw e; null } else null)?.optJSONObject("fields")
        if (ficha != null) {
            val activo = ficha.optJSONObject("activo")?.optBoolean("booleanValue", true) ?: true
            val pidio = ficha.optJSONObject("pidio")?.optString("stringValue").orEmpty()
            val rechazado = ficha.optJSONObject("rechazado")?.let { it.optBoolean("booleanValue") || it.optString("stringValue").isNotEmpty() || it.has("integerValue") } ?: false
            return quien.copy(estado = if (activo) C_LISTA else if (c.pedido == "bandomaps" && pidio.isNotEmpty() && !rechazado) C_ESPERA else C_APAGADA)
        }
        if (c.pedido == "bandomaps") {
            if (!verificado(c, t.id)) {
                // Un correo por registro, no uno cada vez que se mira.
                if (s.estado != C_MAIL) mandarConfirmacion(c, t.id)
                return quien.copy(estado = C_MAIL)
            }
            t = token(c, t.refresh)   // el mail recién confirmado viaja en un token nuevo
            val inv = try { red.leer(c, "invitaciones/" + URLEncoder.encode(s.mail.lowercase(), "UTF-8"), t.id) } catch (e: ErrorCuenta) { if (e.codigo == "SIN_RED") throw e; null }
            if (inv != null) return quien.copy(estado = C_INVITADA, refresh = t.refresh)
            return guardarPedido(c, quien.copy(refresh = t.refresh), t) { cuerpoFichaBandoMaps(c, s.uid, s.mail, nombreDe(s), docente, ahora()) }
        }
        if (c.pedido == "timon" && abrirSuCasa(c, quien, t)) return quien.copy(estado = C_LISTA)
        return guardarPedido(c, quien, t) { cuerpoSolicitud(c, s.uid, s.mail, nombreDe(s), java.time.Instant.ofEpochMilli(ahora()).toString()) }
    }

    private fun abrirSuCasa(c: Cuenta, s: Sesion, t: Token): Boolean = try {
        val mail = s.mail.lowercase()
        val inv = red.leer(c, "invitados/" + URLEncoder.encode(mail, "UTF-8"), t.id)?.optJSONObject("fields")
        if (inv == null) false else {
            red.post(c, "https://firestore.googleapis.com/v1/${c.docs}:commit", cuerpoCasaPropia(c, s.uid, mail, inv, java.time.Instant.ofEpochMilli(ahora()).toString()).toString(), token = t.id)
            true
        }
    } catch (e: ErrorCuenta) { if (e.codigo == "SIN_RED") throw e; false }   // venció o faltan las reglas: queda el pedido, como siempre

    /**
     * pizarra-102 (Mauro, 26-dic: «tiene que ser simple e intuitiva»): la entrada de todos. Un mail y una contraseña abren Timón y Casa Verde;
     * a quien tiene cuenta en Casa Verde y no en Timón, se le hace con la misma. Nunca crea una para quien no tiene ninguna.
     */
    fun entrar(mail: String, clave: String): Map<String, Sesion> {
        val t = cuenta("tiempos")!!; val v = cuenta("casaverde")!!
        val cv = try { conectar(v, mail, clave, "", false) } catch (e: ErrorCuenta) { if (e.codigo == "SIN_RED") throw e; Sesion(C_NADA, mail) }
        var ti = conectar(t, mail, clave, "", false)
        if (ti.estado == C_FALTA && cv.estado == C_LISTA) ti = conectar(t, mail, clave, "", true)
        return mapOf("tiempos" to ti, "casaverde" to cv)
    }

    fun mandarConfirmacion(c: Cuenta, idToken: String) {
        try { red.post(c, auth(c, "sendOobCode"), JSONObject().put("requestType", "VERIFY_EMAIL").put("idToken", idToken).toString()) }
        catch (e: ErrorCuenta) { if (e.codigo == "SIN_RED") throw e }   // «demasiados correos»: el anterior sigue sirviendo
    }

    /** «Elegir otra contraseña»: el correo lo manda la base de ESA app. */
    fun olvide(c: Cuenta, mail: String) {
        red.post(c, auth(c, "sendOobCode"), JSONObject().put("requestType", "PASSWORD_RESET").put("email", mail).toString())
    }

    private fun nombreDe(s: Sesion) = s.nombre.trim().ifEmpty { s.mail.substringBefore('@') }

    private fun guardarPedido(c: Cuenta, s: Sesion, t: Token, cuerpo: () -> JSONObject): Sesion = try {
        red.post(c, "https://firestore.googleapis.com/v1/${c.docs}:commit", cuerpo().toString(), token = t.id)
        s.copy(estado = C_ESPERA)
    } catch (e: ErrorCuenta) {
        when (e.codigo) {
            "SIN_RED" -> throw e
            // Ya estaba: pedir dos veces es lo mismo que una. (Una regla sin «update» contesta 403 aunque el pedido exista: se mira.)
            "ALREADY_EXISTS", "FAILED_PRECONDITION" -> s.copy(estado = C_ESPERA)
            else -> s.copy(estado = if (c.pedido != "bandomaps" && existe(c, "solicitudes/${s.uid}", t)) C_ESPERA else C_SIN_PEDIDO)
        }
    }
    private fun existe(c: Cuenta, ruta: String, t: Token) = try { red.leer(c, ruta, t.id) != null } catch (e: ErrorCuenta) { false }
}

/** Las cuentas de ESTE teléfono: guardar, poner al día y repartir. */
object Cuentas {
    @Volatile var red: RedCuentas = RedDeVerdad   // el banco pone la suya
    private const val CADA_MS = 30 * 60_000L

    private fun prefs(c: Context) = c.getSharedPreferences("cuentas", Context.MODE_PRIVATE)
    fun de(c: Context, id: String): Sesion = sesionDeJson(prefs(c).getString("s.$id", null))
    fun poner(c: Context, id: String, s: Sesion) {
        prefs(c).edit().putString("s.$id", sesionAJson(s)).apply()
        if (s.estado == C_LISTA) adoptar(c, id, s)
    }
    fun mail(c: Context): String = prefs(c).getString("mail", "").orEmpty()
    fun nombre(c: Context): String = prefs(c).getString("nombre", "").orEmpty()
    fun recordar(c: Context, mail: String, nombre: String) = prefs(c).edit().putString("mail", mail).putString("nombre", nombre).apply()
    fun estados(c: Context): Map<String, String> = CUENTAS.associate { it.id to de(c, it.id).estado }
    fun hayRegistro(c: Context): Boolean = CUENTAS.any { de(c, it.id).refresh.isNotEmpty() }
    fun olvidar(c: Context) { prefs(c).edit().clear().apply() }

    /** Lo que esta app ya usaba por su cuenta (Timón, los pedidos de Casa Verde, las luces) toma la misma sesión, si no tenía una. */
    private fun adoptar(c: Context, id: String, s: Sesion) {
        fun enPrefs(nombre: String, sitio: Boolean = false) {
            val p = c.getSharedPreferences(nombre, Context.MODE_PRIVATE)
            if (p.getString("refresh", null) != null) return
            p.edit().apply { if (sitio) putString("sitio", id) }.putString("refresh", s.refresh).putString("uid", s.uid).putString("mail", s.mail).apply()
            Instantaneo.iniciar(c)
        }
        when (id) {
            "tiempos" -> enPrefs("sesion", true)
            "casaverde" -> enPrefs("casaverde")
            "remate" -> enPrefs("luces")
        }
    }

    /** pizarra-102: la entrada simple. Devuelve lo que hay que decir, o vacío si ya entró. Corre en un hilo. */
    fun entrar(c: Context, mail: String, clave: String): String {
        val r = MotorCuentas(red).entrar(mail, clave)
        for ((id, s) in r) if (s.refresh.isNotEmpty() || s.estado == C_CLAVE) poner(c, id, s)
        val t = r.getValue("tiempos")
        // A la familia, además, la escuela y Casa de Puntos (si usan la misma contraseña; no se crea nada). A quien tiene su propia casa, no.
        if (t.estado == C_LISTA && red.leer(cuenta("tiempos")!!, "miembros/${t.uid}", MotorCuentas(red).token(cuenta("tiempos")!!, t.refresh).id) != null)
            for (id in listOf("escuela", "casapuntos")) try {
                MotorCuentas(red).conectar(cuenta(id)!!, mail, clave, "", false).let { if (it.refresh.isNotEmpty()) poner(c, id, it) }
            } catch (e: ErrorCuenta) { /* se completa en Más → Conexiones */ }
        return avisoDeEntrada(t)
    }

    /** Quien no es de Timón entra a esta app con la primera de sus cuentas que la app conoce. */
    fun entrarConLaQueHaya(c: Context) {
        val p = c.getSharedPreferences("sesion", Context.MODE_PRIVATE)
        if (p.getString("refresh", null) != null) return
        val s = SITIOS.firstOrNull { it.cuenta && de(c, it.id).estado == C_LISTA } ?: return
        val x = de(c, s.id)
        p.edit().putString("sitio", s.id).putString("refresh", x.refresh).putString("uid", x.uid).putString("mail", x.mail).apply()
        Instantaneo.iniciar(c)
    }

    fun tieneDocente(c: Context) = instalada(c, "com.maurogasta.bandomaps.docente")
    fun instalada(c: Context, paquete: String) = paquete == c.packageName || c.packageManager.getLaunchIntentForPackage(paquete) != null

    /** Vuelve a mirar una que esperaba. Sin señal, queda como estaba. */
    fun alDia(c: Context, id: String): Sesion {
        val antes = de(c, id); val cu = cuenta(id) ?: return antes
        if (antes.estado !in POR_VENIR || antes.refresh.isEmpty()) return antes
        return try {
            // Recién con el permiso la sesión se reparte: cuenta como nueva desde ahora.
            MotorCuentas(red).revisar(cu, antes, docente = tieneDocente(c)).let { if (it.estado == C_LISTA) it.copy(cuando = System.currentTimeMillis()) else it }
                .also { poner(c, id, it) }
        } catch (e: ErrorCuenta) {
            // Una cuenta borrada o una contraseña cambiada: esa sesión ya no sirve y se dice.
            if (e.codigo in setOf("TOKEN_EXPIRED", "INVALID_REFRESH_TOKEN", "USER_NOT_FOUND")) Sesion(C_NADA, antes.mail, antes.nombre).also { poner(c, id, it) } else antes
        } catch (e: Exception) { antes }
    }

    /** Con el trabajo de fondo: las que esperaban y ya tienen permiso se avisan. Como mucho cada media hora. */
    fun revisarPendientes(c: Context, ahora: Long = System.currentTimeMillis()): List<String> {
        val p = prefs(c)
        val esperan = CUENTAS.filter { de(c, it.id).let { s -> s.estado in POR_VENIR && s.refresh.isNotEmpty() } }
        if (esperan.isEmpty() || ahora - p.getLong("miradas", 0) < CADA_MS) return emptyList()
        p.edit().putLong("miradas", ahora).apply()
        val listas = esperan.filter { alDia(c, it.id).estado == C_LISTA }.map { it.nombre }
        if (listas.isNotEmpty()) { avisarListas(c, listas); AppsWidget.dibujar(c) }
        return listas
    }

    private fun avisarListas(c: Context, nombres: List<String>) {
        try {
            Buzon.crearCanales(c)
            c.getSystemService(android.app.NotificationManager::class.java)?.notify("cuentas".hashCode(),
                android.app.Notification.Builder(c, Buzon.canal("tiempos")).setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle("Ya podés entrar").setContentText("Te dieron permiso en " + nombres.joinToString(", ") + ".")
                    .setContentIntent(android.app.PendingIntent.getActivity(c, 95, android.content.Intent(c, CuentasActivity::class.java)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK), android.app.PendingIntent.FLAG_IMMUTABLE)).setAutoCancel(true).build())
        } catch (e: Throwable) { /* sin permiso de notificaciones: lo muestra el widget */ }
    }

    /** Las sesiones listas de [destinos] que esa app todavía no usó ([usada] = la última que recibió), como las espera la página. */
    fun paraLaPagina(c: Context, destinos: List<DestinoWeb>, usada: Long): Pair<JSONObject, Long> {
        val o = JSONObject(); var cuando = usada
        for (d in destinos) {
            val cu = cuenta(d.cuenta) ?: continue; val s = de(c, d.cuenta)
            if (s.estado != C_LISTA || s.refresh.isEmpty() || s.cuando <= usada) continue
            o.put(claveWeb(cu, d), usuarioWeb(cu, d, s, "vencido", false)); cuando = maxOf(cuando, s.cuando)
        }
        return o to cuando
    }

    /** Si [paquete] es una de las nuestras Y está firmado con su llave. */
    fun cliente(c: Context, paquete: String?): Cliente? {
        val cl = CLIENTES[paquete] ?: return null
        return if (cl.huella in huellasDe(c, paquete!!)) cl else null
    }
}

/** Las huellas SHA-256 de la firma de un paquete instalado. */
fun huellasDe(c: Context, paquete: String): List<String> = try {
    val pm = c.packageManager
    val certs = if (Build.VERSION.SDK_INT >= 28) {
        val i = pm.getPackageInfo(paquete, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo
        if (i == null) emptyList() else if (i.hasMultipleSigners()) i.apkContentsSigners.toList() else i.signingCertificateHistory.toList()
    } else @Suppress("DEPRECATION") pm.getPackageInfo(paquete, PackageManager.GET_SIGNATURES).signatures.orEmpty().toList()
    certs.map { huellaDe(it.toByteArray()) }
} catch (e: Throwable) { emptyList() }
