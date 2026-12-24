package com.maurogasta.pizarra

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// El guardián de Bitacora.kt: una pantalla trabada se anota; un teléfono dormido, no (pizarra-99).
class GuardianTest {
    @Test fun trabada_ocupadaYSinContestar_seAnota() {
        assertTrue(trabadaDeVerdad(false, 5003, "read"))
        assertTrue(trabadaDeVerdad(false, 5003, null))
    }
    @Test fun contesto_noEsTrabada() = assertFalse(trabadaDeVerdad(true, 5003, "read"))
    @Test fun quietaEsperandoTrabajo_noEsTrabada() = assertFalse(trabadaDeVerdad(false, 5003, "nativePollOnce"))
    @Test fun elTelefonoLaTeniaDormida_noEsTrabada() = assertFalse(trabadaDeVerdad(false, 640_000, "read"))
}
