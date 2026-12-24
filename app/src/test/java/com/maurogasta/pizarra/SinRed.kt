package com.maurogasta.pizarra

import android.os.Looper
import org.junit.rules.ExternalResource
import org.robolectric.Shadows.shadowOf

/**
 * Para toda prueba que abre una pantalla: no sale a internet, y al terminar espera a los hilos que abrió esa pantalla.
 * Sin esto el banco dependía de la suerte (pizarra-96): un hilo de una prueba contestaba adentro de la siguiente.
 */
class SinRed : ExternalResource() {
    private var antes = emptySet<Thread>()
    override fun before() { Nube.sinRed = true; antes = Thread.getAllStackTraces().keys.toSet() }
    override fun after() {
        val hasta = System.currentTimeMillis() + 3_000
        // Los de la app son los de `thread {}`, que se llaman «Thread-N».
        Thread.getAllStackTraces().keys.filter { it !in antes && it !== Thread.currentThread() && it.name.startsWith("Thread-") }
            .forEach { it.join((hasta - System.currentTimeMillis()).coerceAtLeast(1)) }
        shadowOf(Looper.getMainLooper()).idle()
    }
}
