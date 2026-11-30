package com.maurogasta.pizarra

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

// ─────────────────────────────────────────────────────────────────────────────
// Imagenes.kt — Subir la captura de un reel o un flyer. Sello: pizarra-13 (pizarra-87: también la 1.ª página de un PDF)
//
// La misma cuenta y el mismo preset SIN FIRMA que `CV2.subirImagen` de Casa
// Verde (públicos por diseño: identifican, no abren nada), a la carpeta
// `tiempos`. Se sube al tocar «Seguir en Tiempos», que es mandar —nunca al
// elegirla—, achicada a 1600 px como `comprimirImagen` del sitio.
// ─────────────────────────────────────────────────────────────────────────────

private const val PRESET = "preset-comprobantes"
private const val LADO = 1600

object Imagenes {
    /** ¿Es un PDF? Se mira cómo EMPIEZA el archivo (%PDF), no lo que diga el nombre o el tipo: WhatsApp y el correo no siempre lo dicen. */
    fun esPdf(cabecera: ByteArray): Boolean =
        cabecera.size >= 4 && cabecera[0] == '%'.code.toByte() && cabecera[1] == 'P'.code.toByte() && cabecera[2] == 'D'.code.toByte() && cabecera[3] == 'F'.code.toByte()

    /**
     * pizarra-87: la PRIMERA página de un PDF, como imagen blanca de hasta LADO px, para subirla como cualquier foto de factura.
     * Una factura o un comprobante es una página; si trae más, las otras no viajan. PdfRenderer necesita un archivo que se pueda
     * recorrer, así que se copia a la caché y se borra al terminar. Un PDF con contraseña o roto dice por qué.
     */
    fun primeraPaginaDePdf(c: Context, uri: Uri): Bitmap {
        val f = File(c.cacheDir, "factura.pdf")
        try {
            c.contentResolver.openInputStream(uri)?.use { ent -> f.outputStream().use { ent.copyTo(it) } } ?: throw ErrorNube("No pude leer el PDF.")
            val fd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
            try {
                val r = PdfRenderer(fd)
                try {
                    if (r.pageCount == 0) throw ErrorNube("El PDF está vacío.")
                    val p = r.openPage(0)
                    try {
                        val k = minOf(4f, LADO.toFloat() / maxOf(p.width, p.height))
                        val bmp = Bitmap.createBitmap(maxOf(1, (p.width * k).toInt()), maxOf(1, (p.height * k).toInt()), Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(Color.WHITE)                       // PdfRenderer deja el fondo transparente: sin esto, queda negro
                        p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        return bmp
                    } finally { p.close() }
                } finally { r.close() }
            } finally { try { fd.close() } catch (e: Exception) { } }
        } catch (e: ErrorNube) { throw e
        } catch (e: SecurityException) { throw ErrorNube("El PDF tiene contraseña: no lo puedo abrir.")
        } catch (e: Throwable) { throw ErrorNube("No pude leer el PDF.") }
        finally { f.delete() }
    }

    /** La imagen achicada, en JPEG (una foto, o la primera página de un PDF). */
    fun comprimir(c: Context, uri: Uri): ByteArray {
        val r = c.contentResolver
        val cabecera = ByteArray(4)
        val leidos = try { r.openInputStream(uri)?.use { it.read(cabecera) } ?: 0 } catch (e: Exception) { 0 }
        if (leidos == 4 && esPdf(cabecera)) {
            val pagina = primeraPaginaDePdf(c, uri)
            return ByteArrayOutputStream().also { pagina.compress(Bitmap.CompressFormat.JPEG, 82, it) }.toByteArray()
        }
        val medidas = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        r.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, medidas) }
        var paso = 1
        while (maxOf(medidas.outWidth, medidas.outHeight) / (paso * 2) >= LADO) paso *= 2
        val bmp = r.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = paso }) }
            ?: throw ErrorNube("No pude leer la imagen.")
        val escala = minOf(1f, LADO.toFloat() / maxOf(bmp.width, bmp.height))
        val chica = if (escala < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * escala).toInt(), (bmp.height * escala).toInt(), true) else bmp
        return ByteArrayOutputStream().also { chica.compress(Bitmap.CompressFormat.JPEG, 82, it) }.toByteArray()
    }

    /** Sube y devuelve la dirección de entrega. */
    fun subir(c: Context, uri: Uri): String {
        if (Nube.sinRed) throw ErrorNube("Sin conexión (banco de pruebas).")
        val datos = comprimir(c, uri)
        val borde = "----tiempos" + System.nanoTime()
        val cuerpo = ByteArrayOutputStream().apply {
            fun campo(n: String, v: String) = write("--$borde\r\nContent-Disposition: form-data; name=\"$n\"\r\n\r\n$v\r\n".toByteArray())
            campo("upload_preset", PRESET)
            campo("asset_folder", "tiempos")
            write("--$borde\r\nContent-Disposition: form-data; name=\"file\"; filename=\"captura.jpg\"\r\nContent-Type: image/jpeg\r\n\r\n".toByteArray())
            write(datos)
            write("\r\n--$borde--\r\n".toByteArray())
        }.toByteArray()
        val con = URL("https://api.cloudinary.com/v1_1/$CLOUDINARY_CUENTA/image/upload").openConnection() as HttpURLConnection
        try {
            con.requestMethod = "POST"; con.doOutput = true
            con.connectTimeout = 15_000; con.readTimeout = 30_000
            con.setRequestProperty("Content-Type", "multipart/form-data; boundary=$borde")
            con.outputStream.use { it.write(cuerpo) }
            val ok = con.responseCode in 200..299
            val t = (if (ok) con.inputStream else con.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (!ok) throw ErrorNube("Cloudinary contestó ${con.responseCode}.")
            val u = JSONObject(t).optString("secure_url")
            if (!esImagenNuestra(u)) throw ErrorNube("Cloudinary no devolvió la dirección.")
            return u
        } catch (e: ErrorNube) { throw e } catch (e: Exception) {
            throw ErrorNube("Sin conexión para subir la captura.")
        } finally { con.disconnect() }
    }
}
