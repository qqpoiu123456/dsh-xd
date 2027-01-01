package io.github.jackwener.dsh.core.platform

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.charset.Charset

/**
 * Reading a response without letting the other side decide how much memory a phone spends.
 *
 * Every one of these paths talks to an address the user typed (a provider's base URL, an MCP
 * endpoint, a URL a model printed), so the body's size is not ours to trust: `readBytes()` followed
 * by `take(n)` still allocates the whole body first and a 2 GB answer kills the app before the
 * truncation ever runs. Read through these instead.
 *
 * `InputStream.readNBytes` is Android 13 (API 33); minSdk is 29, hence the loops.
 */
object BoundedIo {
    /** The body was larger than the caller's budget (a fault, a hijacked/misbehaving gateway, or a stream that never ends). */
    class TooLarge(val limit: Int) : IOException("response larger than $limit bytes")

    /** Up to [max] bytes of [input]; [TooLarge] (and nothing allocated beyond [max]) when it is longer. */
    fun readBytes(input: InputStream, max: Int): ByteArray {
        if (max <= 0) return ByteArray(0)
        val out = ByteArrayOutputStream(minOf(max, 8192))
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > max) throw TooLarge(max)
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    /**
     * Up to [max] bytes of [input], truncated instead of failing: for error bodies, whose text is
     * only quoted back to the user and must never cost more than a few KB.
     */
    fun readBytesTruncated(input: InputStream, max: Int): ByteArray {
        val out = ByteArrayOutputStream(minOf(max, 8192))
        val buf = ByteArray(8192)
        var total = 0
        while (total < max) {
            val n = input.read(buf, 0, minOf(buf.size, max - total))
            if (n < 0) break
            out.write(buf, 0, n)
            total += n
        }
        return out.toByteArray()
    }

    /** [readBytes] decoded as text (BOM-less UTF-8; a charset mismatch only garbles the message). */
    fun readText(input: InputStream, max: Int, charset: Charset = Charsets.UTF_8): String =
        readBytes(input, max).toString(charset)

    /** [readBytesTruncated] decoded as text. */
    fun readTextTruncated(input: InputStream, max: Int, charset: Charset = Charsets.UTF_8): String =
        readBytesTruncated(input, max).toString(charset)

    /** Reading a zip entry with a budget: a small archive can decompress into hundreds of MB of XML. */
    fun readZipEntryTruncated(input: InputStream, max: Int): String = input.use { readTextTruncated(it, max) }
}

/** Budgets shared by the response readers (one place to see how much a body may cost). */
object ReadLimits {
    /** `GET /models`: a large gateway lists a few thousand models, ~1 KB each. */
    const val MODELS_BODY = 8 shl 20
    /** An error body, quoted back to the user (the message is cut to 160–300 characters anyway). */
    const val ERROR_BODY = 64 shl 10
    /** A transcription answer: `{"text": …}` for a long recording. */
    const val TRANSCRIPT_BODY = 2 shl 20
    /** Exporting a chat image (save / share): the original bytes, not a re-encode. */
    const val IMAGE_BYTES = 24 shl 20
    /** One Office XML part (document.xml, a slide, sharedStrings.xml) after decompression. */
    const val OFFICE_XML = 32 shl 20
}
