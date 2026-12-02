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
        assertEquals(100, corridaDelTitulo("pizarra · corrida 100"))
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
        assertTrue("el título dice «corrida N»", t.contains("--title \"pizarra · corrida \$CORRIDA\""))
    }
}
