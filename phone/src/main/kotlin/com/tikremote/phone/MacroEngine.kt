package com.tikremote.phone

/**
 * Ngôn ngữ macro đơn giản. Tọa độ là PHẦN TRĂM màn hình (0-100) nên không phụ thuộc độ phân giải.
 *
 *   TAP x y
 *   DOUBLE x y
 *   LONG x y [ms]
 *   SWIPE x1 y1 x2 y2 [ms]
 *   WAIT ms
 *   BACK | HOME
 *   REPEAT n ... END        (có thể lồng nhau)
 *
 * Các lệnh cách nhau bằng xuống dòng hoặc dấu ';'. Dòng bắt đầu bằng '#' là ghi chú.
 */
sealed class MStep {
    data class Tap(val x: Float, val y: Float) : MStep()
    data class DoubleTap(val x: Float, val y: Float) : MStep()
    data class LongPress(val x: Float, val y: Float, val ms: Long) : MStep()
    data class Swipe(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val ms: Long) : MStep()
    data class Wait(val ms: Long) : MStep()
    object Back : MStep()
    object Home : MStep()
    data class Repeat(val n: Int, val body: List<MStep>) : MStep()
}

class MacroError(message: String) : Exception(message)

object MacroParser {
    private const val MAX_STEPS = 2000

    fun parse(src: String): List<MStep> {
        val root = ArrayList<MStep>()
        val parents = ArrayList<ArrayList<MStep>>()
        val counts = ArrayList<Int>()
        var cur = root
        var n = 0
        for (raw in src.split('\n', ';')) {
            val line = raw.substringBefore('#').trim()
            if (line.isEmpty()) continue
            n++
            val t = line.split(Regex("\\s+"))
            val cmd = t[0].uppercase()
            val index = n

            fun num(i: Int, name: String, min: Double, max: Double): Double {
                val v = t.getOrNull(i)?.replace(',', '.')?.toDoubleOrNull()
                    ?: throw MacroError("Lệnh #$index ($cmd): thiếu hoặc sai số '$name'")
                if (v < min || v > max) {
                    throw MacroError("Lệnh #$index ($cmd): '$name' phải từ $min đến $max")
                }
                return v
            }

            fun opt(i: Int, name: String, def: Double, min: Double, max: Double): Double =
                if (t.size > i) num(i, name, min, max) else def

            when (cmd) {
                "TAP" -> cur.add(MStep.Tap(num(1, "x", 0.0, 100.0).toFloat(), num(2, "y", 0.0, 100.0).toFloat()))
                "DOUBLE" -> cur.add(MStep.DoubleTap(num(1, "x", 0.0, 100.0).toFloat(), num(2, "y", 0.0, 100.0).toFloat()))
                "LONG" -> cur.add(
                    MStep.LongPress(
                        num(1, "x", 0.0, 100.0).toFloat(),
                        num(2, "y", 0.0, 100.0).toFloat(),
                        opt(3, "ms", 600.0, 50.0, 10000.0).toLong()
                    )
                )
                "SWIPE" -> cur.add(
                    MStep.Swipe(
                        num(1, "x1", 0.0, 100.0).toFloat(), num(2, "y1", 0.0, 100.0).toFloat(),
                        num(3, "x2", 0.0, 100.0).toFloat(), num(4, "y2", 0.0, 100.0).toFloat(),
                        opt(5, "ms", 200.0, 30.0, 5000.0).toLong()
                    )
                )
                "WAIT" -> cur.add(MStep.Wait(num(1, "ms", 0.0, 600000.0).toLong()))
                "BACK" -> cur.add(MStep.Back)
                "HOME" -> cur.add(MStep.Home)
                "REPEAT" -> {
                    val c = num(1, "n", 1.0, 500.0).toInt()
                    parents.add(cur)
                    counts.add(c)
                    cur = ArrayList()
                }
                "END" -> {
                    if (parents.isEmpty()) throw MacroError("Lệnh #$index: END thừa, không có REPEAT")
                    val body = cur
                    cur = parents.removeAt(parents.size - 1)
                    val c = counts.removeAt(counts.size - 1)
                    cur.add(MStep.Repeat(c, body))
                }
                else -> throw MacroError("Lệnh #$index: không hiểu '${t[0]}'")
            }
        }
        if (parents.isNotEmpty()) throw MacroError("Thiếu END cho REPEAT")
        return root
    }

    /** Trải phẳng các REPEAT thành danh sách bước tuần tự. */
    fun flatten(steps: List<MStep>): List<MStep> {
        val out = ArrayList<MStep>()
        fun walk(list: List<MStep>) {
            for (s in list) {
                if (s is MStep.Repeat) {
                    for (k in 0 until s.n) walk(s.body)
                } else {
                    out.add(s)
                }
                if (out.size > MAX_STEPS) throw MacroError("Macro quá dài (tối đa $MAX_STEPS bước)")
            }
        }
        walk(steps)
        return out
    }
}
