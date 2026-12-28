package app.cautley

import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream

/** [write] says whether all of it is there: a picture does not fail when the phone is full, it only says so. */
private fun File.filled(write: (OutputStream) -> Boolean) = FileOutputStream(this).use {
    check(write(it)) { "No room for $name" }
    it.fd.sync()
}

/** Writes what is to take the place of this file, next to it, or fails and leaves nothing behind. */
fun File.fresh(write: (OutputStream) -> Boolean) = File("$path.new").also { new -> runCatching { new.filled(write) }.onFailure { new.delete() }.getOrThrow() }

/** Puts a [new] file in the place of this one, or fails and leaves it as it was. */
fun File.become(new: File) = check(new.renameTo(this)) { "$name stays as it was" }

/** Writes this file again, or fails and leaves it as it was. Half of it could pass for all of it. */
fun File.renew(write: (OutputStream) -> Boolean) = become(fresh(write))

/** Copies what is left of this, or fails once that is more than [most]. Says how much it was. */
fun InputStream.copyTo(to: OutputStream, most: Long): Long {
    val part = ByteArray(16_384)
    var much = 0L
    while (true) {
        val more = read(part)
        if (more < 0) return much
        much += more
        check(much <= most) { "Too big" }
        to.write(part, 0, more)
    }
}
