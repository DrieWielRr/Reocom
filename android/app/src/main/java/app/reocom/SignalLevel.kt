package app.reocom

/** Connection quality as the status strip shows it: bars from the round trip to the camera, and their colour. */
object SignalLevel {
    const val WHITE = 0xFFFFFFFF.toInt()
    const val ORANGE = 0xFFFFA726.toInt()
    const val RED = 0xFFEF5350.toInt()
    const val DIM = 0x55FFFFFF
    const val DIM_RED = 0x66EF5350

    /** Round trip in milliseconds to 0..5 bars: a settled Wi-Fi is under 40 ms, a VPN a little more, a poor link much more. */
    fun forRoundTrip(millis: Int): Int = when {
        millis < 40 -> 5
        millis < 80 -> 4
        millis < 150 -> 3
        millis < 300 -> 2
        millis < 1000 -> 1
        else -> 0
    }

    /** White while it is good, orange at two bars, red at one. */
    fun litColor(level: Int): Int = when {
        level <= 1 -> RED
        level == 2 -> ORANGE
        else -> WHITE
    }

    /** The bars that are not lit: dim, and red-tinted when nothing answers at all. */
    fun unlitColor(level: Int?): Int = if (level == 0) DIM_RED else DIM
}
