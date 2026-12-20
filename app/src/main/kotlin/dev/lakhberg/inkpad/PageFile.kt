package dev.lakhberg.inkpad

import androidx.ink.brush.Brush
import androidx.ink.storage.decode
import androidx.ink.storage.encode
import androidx.ink.strokes.Stroke
import androidx.ink.strokes.StrokeInputBatch
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

/**
 * One page = one file.
 * v3 "INK3": count, then per stroke: tool byte, pen level byte, brush (size, colorLong, epsilon), length-prefixed inputs.
 * v2 "INK2": no tool byte (pressure pen only). v1: no magic, no level byte. All three still load.
 */
object PageFile {
    private const val V2 = 0x494E4B32
    private const val V3 = 0x494E4B33

    fun encode(strokes: List<Stroke>): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { d ->
            d.writeInt(V3); d.writeInt(strokes.size)
            for (s in strokes) {
                d.writeByte(Pens.toolOf(s.brush.family).ordinal or (Pens.styleOf(s.brush.family).ordinal shl 4)) // low nibble tool, high nibble line style (old files: 0 = solid)
                d.writeByte(Pens.levelOf(s.brush.family))
                d.writeFloat(s.brush.size); d.writeLong(s.brush.colorLong); d.writeFloat(s.brush.epsilon)
                val inputs = ByteArrayOutputStream().also { s.inputs.encode(it) }.toByteArray()
                d.writeInt(inputs.size); d.write(inputs)
            }
        }
        return out.toByteArray()
    }

    fun save(file: File, strokes: List<Stroke>) {
        val tmp = File(file.parentFile, file.name + ".tmp") // write-then-rename so a crash never corrupts the page
        tmp.writeBytes(encode(strokes))
        tmp.renameTo(file)
    }

    fun load(file: File): List<Stroke> {
        if (!file.exists()) return emptyList()
        return try { decode(file.readBytes()) } catch (e: Exception) {
            // unreadable page: keep the bytes aside (the next save would overwrite them) and open empty
            file.renameTo(File(file.path + ".corrupt")); emptyList()
        }
    }

    fun decode(bytes: ByteArray): List<Stroke> = DataInputStream(ByteArrayInputStream(bytes)).use { d ->
        val first = d.readInt()
        val v3 = first == V3
        val v2 = first == V2
        List(if (v3 || v2) d.readInt() else first) {
            val tb = if (v3) d.readByte().toInt() and 0xFF else 0
            val tool = Tool.entries.getOrElse(tb and 0x0F) { Tool.Pen }
            val style = LineStyle.entries.getOrElse(tb shr 4) { LineStyle.Solid }
            val level = if (v3 || v2) d.readByte().toInt().coerceIn(0, PenCurves.LEVELS - 1) else PenCurves.DEFAULT
            val size = d.readFloat(); val color = d.readLong(); val eps = d.readFloat()
            val inputs = StrokeInputBatch.decode(ByteArrayInputStream(ByteArray(d.readInt()).also { d.readFully(it) }))
            Stroke(Brush.createWithColorLong(Pens.family(tool, level, style), color, size, eps), inputs)
        }
    }
}
