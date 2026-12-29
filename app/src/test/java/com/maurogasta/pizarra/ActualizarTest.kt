package com.maurogasta.pizarra

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** pizarra-88: el aviso de versión nueva compara la corrida del release con la instalada, y nunca ofrece «bajar» a una más vieja. */
class ActualizarTest {
    @Test fun laCorridaSaleDelTituloDelRelease() {
        assertEquals(100, corridaDelTitulo("Timón · corrida 100"))
        assertEquals("las de antes de pizarra-90", 100, corridaDelTitulo("pizarra · corrida 100"))
        assertNull(corridaDelTitulo("pizarra"))
        assertNull(corridaDelTitulo(null))
    }

    @Test fun soloSeOfreceLoMasNuevo() {
        assertTrue(hayVersionNueva(100, 101))
        assertFalse(hayVersionNueva(101, 101))
        assertFalse("una armada a mano con número más alto no se pisa", hayVersionNueva(200, 101))
        assertFalse(hayVersionNueva(100, null))
    }

    @Test fun elWorkflowPoneLaCorridaEnElTituloYEnElVersionCode() {
        val w = File("../.github/workflows/apk.yml").takeIf { it.exists() } ?: File(".github/workflows/apk.yml")
        val t = w.readText()
        assertTrue("el versionCode es la corrida", t.contains("-PcodigoVersion=\${{ github.run_number }}"))
        assertTrue("el título dice «corrida N»", t.contains("--title \"Timón · corrida \$CORRIDA\""))
        assertTrue("se publica con el nombre nuevo", APK_ULTIMA.endsWith("/Timon.apk") && t.contains("Timon.apk pizarra.apk"))
        assertTrue("y su version.json, para «🔄 Versiones»", t.contains("--prerelease Timon.apk pizarra.apk version.json"))
        assertTrue("y con el viejo: las versiones 88 y 89 bajan pizarra.apk", t.contains("cp Timon.apk pizarra.apk"))
    }

    /** pizarra-90: hasta la 89 sólo miraban los ajustes, y quien entraba por el ícono no se enteraba nunca. */
    @Test fun seMiraDesdeElIconoYSinAbrirLaApp() {
        val dir = File("src/main/java/com/maurogasta/pizarra").takeIf { it.exists() } ?: File("app/src/main/java/com/maurogasta/pizarra")
        assertTrue("el ícono", File(dir, "TiemposActivity.kt").readText().contains("Actualizar.revisar(this)"))
        assertTrue("cada 10 minutos", File(dir, "Despertar.kt").readText().substringAfter("fun periodico").substringBefore("fun partes").contains("Actualizar.revisar("))
    }
}
