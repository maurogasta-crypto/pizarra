package com.maurogasta.pizarra

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.content.pm.SigningInfo
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/** pizarra-95: un registro para todas las apps. Las bases de mentira contestan lo que contesta Firebase. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CuentasTest {
    private val c: Context get() = RuntimeEnvironment.getApplication()
    @get:org.junit.Rule val sinRed = SinRed()

    /** Una base: las cuentas (mail → contraseña), los documentos y lo que se escribió. */
    private class Base(val claves: MutableMap<String, String> = mutableMapOf(), val docs: MutableMap<String, JSONObject> = mutableMapOf(),
                       var verificado: Boolean = false, var dejaPedir: Boolean = true) : RedCuentas {
        val hecho = mutableListOf<String>(); val escrito = mutableListOf<JSONObject>()
        private fun sesion(mail: String) = JSONObject().put("email", mail).put("localId", "u1").put("idToken", "id").put("refreshToken", "r1").toString()
        override fun post(c: Cuenta, url: String, cuerpo: String, tipo: String, token: String?): String {
            val que = url.substringAfterLast('/').substringBefore('?').substringAfterLast(':'); hecho += que
            val j = if (tipo == "application/json") JSONObject(cuerpo) else JSONObject()
            return when (que) {
                "signInWithPassword" -> if (claves[j.getString("email")] == j.getString("password")) sesion(j.getString("email")) else throw ErrorCuenta("INVALID_LOGIN_CREDENTIALS")
                "signUp" -> if (j.getString("email") in claves) throw ErrorCuenta("EMAIL_EXISTS") else { claves[j.getString("email")] = j.getString("password"); sesion(j.getString("email")) }
                "token" -> JSONObject().put("id_token", "id2").put("refresh_token", "r2").toString()
                "lookup" -> """{"users":[{"emailVerified":$verificado}]}"""
                "sendOobCode" -> { hecho += j.getString("requestType"); "{}" }
                "commit" -> { if (!dejaPedir) throw ErrorCuenta("PERMISSION_DENIED"); escrito += j.getJSONArray("writes").getJSONObject(0); "{}" }
                else -> error(que)
            }
        }
        override fun leer(c: Cuenta, ruta: String, token: String) = docs[ruta]
    }
    private fun ficha(activo: Boolean, extra: String = "") = JSONObject("""{"fields":{"activo":{"booleanValue":$activo}$extra}}""")
    private fun conectar(b: Base, id: String = "remate", crear: Boolean = true, clave: String = "secreta", docente: Boolean = false) =
        MotorCuentas(b) { 1_790_000_000_000 }.conectar(cuenta(id)!!, "a@b.co", clave, "Ana", crear, docente)

    @Test fun conCuentaYPermisoEntra() {
        val b = Base(mutableMapOf("a@b.co" to "secreta"), mutableMapOf("usuarios/u1" to ficha(true)))
        assertEquals(C_LISTA, conectar(b).estado)
        assertFalse("no crea ni pide nada", b.hecho.any { it == "signUp" || it == "commit" })
    }

    @Test fun sinCuentaNoLaCreaHastaQueSeLoPiden() {
        val b = Base()
        assertEquals(C_FALTA, conectar(b, crear = false).estado)
        assertEquals("nada creado", listOf("signInWithPassword"), b.hecho)
        assertEquals(C_ESPERA, conectar(b).estado)
        val w = b.escrito.single(); val f = w.getJSONObject("update")
        assertTrue(f.getString("name").endsWith("/solicitudes/u1"))
        assertEquals("ni un campo más que los de la regla", setOf("nombre", "mail"), f.getJSONObject("fields").keys().asSequence().toSet())
        assertEquals("creadoEn", w.getJSONArray("updateTransforms").getJSONObject(0).getString("fieldPath"))
        assertFalse("no pisa un pedido", w.getJSONObject("currentDocument").getBoolean("exists"))
    }

    @Test fun conOtraContrasenaLoDiceYNoMandaNada() {
        val b = Base(mutableMapOf("a@b.co" to "otra"))
        assertEquals(C_CLAVE, conectar(b).estado)
        assertFalse(b.hecho.contains("sendOobCode"))
    }

    @Test fun desactivadaYSinReglasSeDicen() {
        assertEquals(C_APAGADA, conectar(Base(mutableMapOf("a@b.co" to "secreta"), mutableMapOf("usuarios/u1" to ficha(false)))).estado)
        assertEquals(C_SIN_PEDIDO, conectar(Base(dejaPedir = false)).estado)
        assertEquals("el pedido ya estaba", C_ESPERA, conectar(Base(docs = mutableMapOf("solicitudes/u1" to ficha(true)), dejaPedir = false)).estado)
    }

    @Test fun cadaBaseRecibeElPedidoConSuForma() {
        fun campos(id: String) = Base().also { conectar(it, id) }.escrito.single().getJSONObject("update").getJSONObject("fields").keys().asSequence().toSet()
        assertEquals(setOf("email", "nombre", "creadoEn"), campos("tiempos"))
        assertEquals(setOf("mail", "nombre", "mensaje", "creadoEn"), campos("panel"))
    }

    @Test fun elDuenioDelPanelNoTieneFicha() {
        val b = Base(mutableMapOf("a@b.co" to "secreta"), mutableMapOf("proyectos/panel" to JSONObject()))
        assertEquals(C_LISTA, conectar(b, "panel").estado); assertTrue(b.escrito.isEmpty())
    }

    @Test fun bandoMapsPideConfirmarElMailYDespuesDejaElPedido() {
        val b = Base()
        val s = conectar(b, "bandomaps", docente = true)
        assertEquals(C_MAIL, s.estado); assertEquals(1, b.hecho.count { it == "VERIFY_EMAIL" })
        val motor = MotorCuentas(b) { 5 }
        assertEquals("mirar de nuevo no manda otro correo", C_MAIL, motor.revisar(cuenta("bandomaps")!!, s).estado)
        assertEquals(1, b.hecho.count { it == "VERIFY_EMAIL" }); assertTrue(b.escrito.isEmpty())
        b.verificado = true
        assertEquals(C_ESPERA, motor.revisar(cuenta("bandomaps")!!, s, docente = true).estado)
        val f = b.escrito.single().getJSONObject("update").getJSONObject("fields")
        assertEquals("docente", f.getJSONObject("pidio").getString("stringValue"))
        assertFalse("no se da permiso solo", f.getJSONObject("activo").getBoolean("booleanValue"))
        b.docs["usuarios/u1"] = ficha(false, ""","pidio":{"stringValue":"docente"}""")
        assertEquals(C_ESPERA, motor.revisar(cuenta("bandomaps")!!, s).estado)
        b.docs["usuarios/u1"] = ficha(true)
        assertEquals(C_LISTA, motor.revisar(cuenta("bandomaps")!!, s).estado)
    }

    /** pizarra-102: cada base contesta por su lado (Timón y Casa Verde no comparten cuentas). */
    private class Varias(val bases: Map<String, Base>) : RedCuentas {
        override fun post(c: Cuenta, url: String, cuerpo: String, tipo: String, token: String?) = bases.getValue(c.id).post(c, url, cuerpo, tipo, token)
        override fun leer(c: Cuenta, ruta: String, token: String) = bases.getValue(c.id).leer(c, ruta, token)
    }
    private val invitacion = JSONObject("""{"fields":{"nombre":{"stringValue":"Ese"},"con":{"mapValue":{"fields":{"m":{"stringValue":"Eme"}}}},"hasta":{"timestampValue":"2027-01-31T00:00:00Z"}}}""")
    private fun entrar(t: Base, v: Base) = MotorCuentas(Varias(mapOf("tiempos" to t, "casaverde" to v))) { 1_790_000_000_000 }.entrar("A@b.co", "secreta")

    @Test fun conLaCuentaDeCasaVerdeYLaInvitacionEntraDerecho() {
        val v = Base(mutableMapOf("A@b.co" to "secreta"), mutableMapOf("usuarios/u1" to ficha(true))); val t = Base(docs = mutableMapOf("invitados/a%40b.co" to invitacion))
        val r = entrar(t, v)
        assertEquals(listOf(C_LISTA, C_LISTA), r.values.map { it.estado }); assertEquals("", avisoDeEntrada(r["tiempos"]!!))
        val f = t.escrito.single().getJSONObject("update"); assertTrue(f.getString("name").endsWith("/casas/u1"))
        assertEquals(setOf("nombre", "con", "email", "creadoEn"), f.getJSONObject("fields").keys().asSequence().toSet())
        assertEquals("a@b.co", f.getJSONObject("fields").getJSONObject("email").getString("stringValue")); assertEquals("Ese", f.getJSONObject("fields").getJSONObject("nombre").getString("stringValue"))
        assertTrue("en Casa Verde no se escribe nada", v.escrito.isEmpty())
    }

    @Test fun sinInvitacionQuedaElPedido_ySinCuentaNoSeCreaNada() {
        val v = Base(mutableMapOf("A@b.co" to "secreta"), mutableMapOf("usuarios/u1" to ficha(true))); val t = Base()
        assertEquals(C_ESPERA, entrar(t, v)["tiempos"]!!.estado); assertTrue(t.escrito.single().getJSONObject("update").getString("name").endsWith("/solicitudes/u1"))
        val nadie = Base(); val r = entrar(nadie, Base()); assertEquals(C_FALTA, r["tiempos"]!!.estado); assertFalse("signUp" in nadie.hecho); assertTrue(avisoDeEntrada(r["tiempos"]!!).contains("no son"))
        val otra = entrar(Base(mutableMapOf("A@b.co" to "vieja")), Base(mutableMapOf("A@b.co" to "secreta"), mutableMapOf("usuarios/u1" to ficha(true))))
        assertTrue(avisoDeEntrada(otra["tiempos"]!!).contains("otra contraseña"))
        val duda = Base(mutableMapOf("A@b.co" to "secreta"), dejaPedir = false).apply { docs["invitados/a%40b.co"] = invitacion }
        assertEquals("la invitación venció: no entra", C_SIN_PEDIDO, entrar(duda, Base())["tiempos"]!!.estado)
    }

    @Test fun laEntradaDejaLasDosSesionesYAUnoDeLaFamiliaTambienLoDeLosChicos() {
        fun b(vararg d: Pair<String, JSONObject>) = Base(mutableMapOf("a@b.co" to "secreta"), mutableMapOf(*d))
        val chicos = listOf(b("usuarios/u1" to ficha(true)), b("usuarios/u1" to ficha(true)))
        fun red(t: Base) = Varias(mapOf("tiempos" to t, "casaverde" to b("usuarios/u1" to ficha(true)), "escuela" to chicos[0], "casapuntos" to chicos[1]))
        try {
            Cuentas.red = red(b("casas/u1" to JSONObject("""{"fields":{}}"""))); assertEquals("", Cuentas.entrar(c, "a@b.co", "secreta"))
            assertTrue(Nube(c).conSesion && Nube(c).esTiempos); assertTrue(CuentaCasaVerde(c).conSesion); assertTrue("a quien tiene su casa no se le prueba nada de los chicos", chicos.all { it.hecho.isEmpty() })
            assertEquals(2, Cuentas.paraLaPagina(c, DESTINOS_TIMON, 0).first.length())
            Cuentas.red = red(b("miembros/u1" to JSONObject("""{"fields":{}}"""))); assertEquals("", Cuentas.entrar(c, "a@b.co", "secreta")); assertEquals(C_LISTA, Cuentas.de(c, "escuela").estado)
        } finally { Cuentas.red = RedDeVerdad }
    }

    @Test fun laEntradaEsMailYContrasena_yLoDemasQuedaPlegado() {
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get(); val t = textos(a.window.decorView)
        assertTrue(t.toString(), t.containsAll(listOf("Entrar", "Olvidé la contraseña", "Otras formas de entrar")))
        fun ver(v: View): List<String> = if (v.visibility != View.VISIBLE) emptyList() else if (v is ViewGroup) (0 until v.childCount).flatMap { ver(v.getChildAt(it)) } else if (v is TextView) listOf(v.text.toString()) else emptyList()
        assertFalse(ver(a.window.decorView).any { it.contains("Entrar en todas") || it.contains("CasaYourte") })
    }

    @Test fun laContrasenaNoQuedaEnNingunLado() {
        Cuentas.poner(c, "remate", conectar(Base(mutableMapOf("a@b.co" to "secreta"), mutableMapOf("usuarios/u1" to ficha(true)))))
        val dir = File(c.applicationInfo.dataDir, "shared_prefs")
        val todo = listOf("cuentas", "luces", "sesion", "casaverde").joinToString { c.getSharedPreferences(it, 0).all.toString() } + dir.listFiles().orEmpty().joinToString { it.readText() }
        assertTrue(todo.contains("r1")); assertFalse(todo.contains("secreta"))
    }

    @Test fun loQueRecibeLaPagina() {
        Cuentas.poner(c, "casapuntos", Sesion(C_LISTA, "a@b.co", "Ana", "u1", "r1", 100))
        Cuentas.poner(c, "escuela", Sesion(C_ESPERA, "a@b.co", "Ana", "u2", "r2", 100))
        // pizarra-109: la llave de firma de Casa de Puntos es pública; recibe sólo la suya, nunca la de la escuela.
        assertEquals(listOf("casapuntos"), CLIENTES["com.maurogasta.casapuntos"]!!.destinos.map { it.cuenta })
        for ((p, cl) in CLIENTES) assertEquals("$p pide sólo la suya", 1, cl.destinos.size)
        val d = listOf(DestinoWeb("casapuntos"), DestinoWeb("escuela"))   // más de una a la vez: Timón adentro (DESTINOS_TIMON)
        val (o, cuando) = Cuentas.paraLaPagina(c, d, 0)
        assertEquals("sólo la que tiene permiso", listOf("firebase:authUser:${cuenta("casapuntos")!!.clave}:[DEFAULT]"), o.keys().asSequence().toList())
        assertEquals(100L, cuando)
        assertEquals("una sola vez", 0, Cuentas.paraLaPagina(c, d, 100).first.length())
        // Aprobaron la otra después: sale ésa y no se repite la primera.
        Cuentas.red = Base(docs = mutableMapOf("usuarios/u2" to ficha(true)))
        try { assertEquals(C_LISTA, Cuentas.alDia(c, "escuela").estado) } finally { Cuentas.red = RedDeVerdad }
        assertEquals(1, Cuentas.paraLaPagina(c, d, 100).first.length())
        val p = paginaDeEntrada(JSONObject().put("k", JSONObject().put("x", "</script><b>")), "https://a.b/\"</script>")
        assertEquals("nada cierra el script", 1, Regex("</script>").findAll(p).count())
    }

    @Suppress("DEPRECATION")
    private fun instalarFirmada(paquete: String, cert: ByteArray) {
        val pm = org.robolectric.Shadows.shadowOf(c.packageManager)
        val si = org.robolectric.shadow.api.Shadow.newInstanceOf(SigningInfo::class.java)
        org.robolectric.Shadows.shadowOf(si).setSignatures(arrayOf(Signature(cert)))
        pm.installPackage(PackageInfo().apply { packageName = paquete; signingInfo = si })
    }

    @Test fun laPuertaSoloAtiendeALasNuestrasYPorSuFirma() {
        assertNull("sin instalar", Cuentas.cliente(c, "com.maurogasta.panel"))
        assertNull(Cuentas.cliente(c, null)); assertNull(Cuentas.cliente(c, "com.otro"))
        instalarFirmada("com.maurogasta.panel", byteArrayOf(1, 2, 3))
        assertNull("mismo nombre, otra firma", Cuentas.cliente(c, "com.maurogasta.panel"))
        assertEquals(huellaDe(byteArrayOf(1, 2, 3)), huellasDe(c, "com.maurogasta.panel").single())
        assertNull("sin quién", CuentasProveedor().apply { attachInfo(c, android.content.pm.ProviderInfo().apply { authority = AUTORIDAD_CUENTAS }) }.call("sesion", "https://x/", null))
        for ((p, cl) in CLIENTES) { assertTrue(p, Regex("[0-9A-F]{64}").matches(cl.huella)); assertTrue(p, APPS_ECO.any { it.paquete == p }) }
        assertEquals("cada llave, una app", CLIENTES.size, CLIENTES.values.map { it.huella }.toSet().size)
    }

    @Test fun losAvisosDeCasaVerdeSalenPorUnSoloLado() {
        val l = listOf(Alerta("cv-u1-2026-12-27-m", "recordatorio", "a", "2026-12-27", "09:00"), Alerta("cv-u1-2027-01-02-t", "recordatorio", "b", "2027-01-02", "18:00"), Alerta("x", "alarma", "c", "2027-05-01", "07:00"))
        assertEquals("2027-01-02", avisosHasta(l, "cv-")); assertEquals("", avisosHasta(l, null)); assertEquals("", avisosHasta(emptyList(), "cv-"))
        with(Alarmas) { c.alertasGuardadas = l }
        assertEquals("2027-01-02", CuentasProveedor.responderAvisos(c, "com.maurogasta.casaverde").getString("hasta"))
        assertEquals("de las otras no avisa", "", CuentasProveedor.responderAvisos(c, "com.maurogasta.remate").getString("hasta"))
        for (p in ALERTAS_DE_APP.keys) assertTrue(p, p in CLIENTES)
        val nm = c.getSystemService(android.app.NotificationManager::class.java)
        org.robolectric.Shadows.shadowOf(nm).setNotificationsEnabled(false)
        assertEquals("con Timón mudo avisa la app", "", CuentasProveedor.responderAvisos(c, "com.maurogasta.casaverde").getString("hasta"))
        // En la barra: lo del día se reemplaza; un recorrido y una alerta propia, cada uno en su lugar.
        assertEquals(lugarEnLaBarra("cv-u1-2026-12-26-t"), lugarEnLaBarra("cv-u1-2026-12-27-m")); assertNotEquals(lugarEnLaBarra("cv-u1-2026-12-27-rA"), lugarEnLaBarra("cv-u1-2026-12-27-m"))
        assertEquals("abc", lugarEnLaBarra("abc"))
        File("../../tiempos/nucleo.js").let { if (it.exists()) assertTrue(it.readText().contains("id: `cv-\${uid}-\${d}-\${k}`")) }
        File("../../casaverde-apk/app/src/main/java/com/maurogasta/casaverde/Central.java").let { if (it.exists()) assertTrue(it.readText().contains(AUTORIDAD_CUENTAS) && it.readText().contains("\"avisos\"")) }
    }

    @Test fun cadaApkMuestraLoQueLeFalta() {
        val cl = CLIENTES["com.maurogasta.bandomaps.alumno"]!!
        Cuentas.poner(c, "bandomaps", Sesion(C_MAIL, "a@b.co", "Ana", "u1", "r1", 100))
        val b = CuentasProveedor.responder(c, cl, "https://x/", 0)
        assertTrue(b.getString("aviso")!!.contains("confirmar tu mail") && b.getString("aviso")!!.contains("a@b.co")); assertNull(b.getString("pagina"))
        Cuentas.poner(c, "bandomaps", Sesion(C_LISTA, "a@b.co", "Ana", "u1", "r1", 100))
        val l = CuentasProveedor.responder(c, cl, "https://x/", 0)
        assertEquals("", l.getString("aviso")); assertEquals(100L, l.getLong("cuando")); assertTrue(l.getString("pagina")!!.replace("\\/", "/").contains("https://x/"))
        // Para probarla con el SDK de verdad en un navegador: CUENTAS_PAGINA=<archivo> deja la página tal como sale.
        System.getenv("CUENTAS_PAGINA")?.let { f ->
            val s = Sesion(C_LISTA, "a@b.co", "Ana", "u1", "refrescar-1", 100)
            for (d in listOf(DestinoWeb("remate"), DestinoWeb("tiempos", "tiempos"))) { val cu = cuenta(d.cuenta)!!
                File("$f-${d.cuenta}.html").writeText(paginaDeEntrada(JSONObject().put(claveWeb(cu, d), usuarioWeb(cu, d, s, "vencido", false)), "https://ejemplo.test/app"))
                File("$f-${d.cuenta}.json").writeText(JSONObject().put("clave", cu.clave).put("app", d.app).toString()) } }
        assertNull("sin usar dos veces", CuentasProveedor.responder(c, cl, "https://x/", 100).getString("pagina"))
        for (e in listOf(C_NADA, C_FALTA, C_LISTA)) assertEquals("", avisoParaLaApp("X", Sesion(e)))
    }

    @Test fun lasClavesSonLasDeCadaSitio() {
        val donde = mapOf("casapuntos" to "casapuntos/index.html", "escuela" to "roli/firebase-init.js", "panel" to "datos-taller/firebase-init.js", "bandomaps" to "tocatoca/public/cuenta/firebase.js")
        for ((id, f) in donde) File("../../$f").let { if (it.exists()) assertTrue(id, it.readText().contains(cuenta(id)!!.clave) && it.readText().contains(cuenta(id)!!.proyecto)) }
        File("../../tiempos/firebase-init.js").let { if (it.exists()) assertTrue(it.readText().contains("initializeApp(CONFIG, \"tiempos\")")) }
        File("../../roli/conector-1.js").let { if (it.exists()) assertTrue(it.readText().contains("\"escuela\")")) }
        File("../../casapuntos/conector-1.js").let { if (it.exists()) assertTrue(it.readText().contains("'casapuntos')")) }
        for (a in CUENTA_DE_APP) { assertNotNull(cuenta(a.value)); assertTrue(APPS_ECO.any { it.id == a.key }) }
    }

    private fun textos(v: View): List<String> = when (v) { is ViewGroup -> (0 until v.childCount).flatMap { textos(v.getChildAt(it)) }; is TextView -> listOf(v.text.toString()); else -> emptyList() }

    @Test fun laPantallaDiceEnQueQuedoCadaUna() {
        Cuentas.poner(c, "remate", Sesion(C_CLAVE, "a@b.co")); Cuentas.poner(c, "casaverde", Sesion(C_LISTA, "a@b.co", "Ana", "u1", "r1", 1))
        Nube.sinRed = true
        val t = textos(Robolectric.buildActivity(CuentasActivity::class.java).setup().get().window.decorView)
        assertTrue(t.toString(), t.containsAll(listOf("Entrar en todas las apps", "✓ Lista", "Elegir otra contraseña para remate", "👁")))
        for (x in CUENTAS) assertTrue(x.id, t.contains(x.nombre))
        assertEquals("Escribí tu nombre.", faltaEscribir(" ", "a@b.co", "123456")); assertEquals("", faltaEscribir("A", "a@b.co", "123456"))
        assertEquals("Entraste en 2. 1 espera que te den permiso.", resumen(mapOf("a" to C_LISTA, "b" to C_LISTA, "c" to C_ESPERA, "d" to C_FALTA)))
    }

    @Test fun elWidgetMarcaLoQueFalta() {
        assertEquals("⏳ ", marcaDeEstado(C_ESPERA)); assertEquals("", marcaDeEstado(C_FALTA))
        Cuentas.poner(c, "tiempos", Sesion(C_ESPERA, "a@b.co", "Ana", "u1", "r1", 1))
        val f = CeldasApps(c).apply { onDataSetChanged() }
        assertEquals("⏳ Timón", f.getViewAt(0).apply(c, FrameLayout(c)).findViewById<TextView>(R.id.app_nombre).text.toString())
    }

    @Test fun entrarSirveTambienParaEstaApp() {
        Cuentas.poner(c, "casaverde", Sesion(C_LISTA, "a@b.co", "Ana", "u1", "r1", 1))
        assertTrue("los pedidos de Casa Verde", CuentaCasaVerde(c).conSesion)
        Cuentas.entrarConLaQueHaya(c)
        assertEquals("quien no es de Timón entra con la suya", "casaverde", Nube(c).sitio.id)
    }
}
