package app.pdflite.reader

const val MIN_ZOOM = 1f
const val MAX_ZOOM = 3f

fun applyZoom(current: Float, change: Float): Float = (current * change).coerceIn(MIN_ZOOM, MAX_ZOOM)
