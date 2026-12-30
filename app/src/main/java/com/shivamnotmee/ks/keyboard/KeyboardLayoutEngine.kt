package com.shivamnotmee.ks.keyboard

enum class KeyboardLayer {
    ALPHA,
    NUMBERS,
    SYMBOLS,
    EMOJI
}

enum class KeyAction {
    CHAR,
    SHIFT,
    BACKSPACE,
    LAYER_NUMBERS,
    LAYER_ALPHA,
    LAYER_SYMBOLS,
    LAYER_EMOJI,
    SPACE,
    ENTER,
    SWITCH_IME
}

data class KeySpec(
    val label: String,
    val code: String,
    val action: KeyAction = KeyAction.CHAR,
    val weight: Float = 1f,
    val isSpecial: Boolean = false
)

data class KeyRect(
    val spec: KeySpec,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
)

object KeyboardLayoutEngine {

    private val alphaRows = listOf(
        listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p"),
        listOf("a", "s", "d", "f", "g", "h", "j", "k", "l"),
        listOf("SHIFT", "z", "x", "c", "v", "b", "n", "m", "DEL"),
        listOf("123", "EMOJI", "SPACE", "IME", "RETURN")
    )

    private val numberRows = listOf(
        listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0"),
        listOf("-", "/", ":", ";", "(", ")", "$", "&", "@", "\""),
        listOf("#+=", ".", ",", "?", "!", "'", "DEL"),
        listOf("ABC", "EMOJI", "SPACE", ".", "RETURN")
    )

    private val symbolRows = listOf(
        listOf("[", "]", "{", "}", "#", "%", "^", "*", "+", "="),
        listOf("_", "\\", "|", "~", "<", ">", "€", "£", "¥", "•"),
        listOf("123", ".", ",", "?", "!", "'", "DEL"),
        listOf("ABC", "EMOJI", "SPACE", "/", "RETURN")
    )

    private val emojiRows = listOf(
        listOf("😀", "😂", "😍", "🔥", "👍", "🙏", "🎉", "❤", "✨"),
        listOf("😎", "🤔", "😢", "😡", "👏", "💯", "🚀", "⚡", "🌟"),
        listOf("📱", "📄", "✅", "❌", "⭐", "🎵", "📷", "DEL"),
        listOf("ABC", "123", "SPACE", "IME", "RETURN")
    )

    private fun mapRows(raw: List<List<String>>, layer: KeyboardLayer, uppercase: Boolean): List<List<KeySpec>> {
        return raw.map { row ->
            row.map { token ->
                when (token) {
                    "SHIFT" -> KeySpec(if (uppercase) "⬆" else "⇧", "", KeyAction.SHIFT, 1.45f, true)
                    "DEL" -> KeySpec("⌫", "", KeyAction.BACKSPACE, 1.45f, true)
                    "123" -> KeySpec("123", "", KeyAction.LAYER_NUMBERS, 1.35f, true)
                    "ABC" -> KeySpec("ABC", "", KeyAction.LAYER_ALPHA, 1.35f, true)
                    "#+=" -> KeySpec("#+=", "", KeyAction.LAYER_SYMBOLS, 1.45f, true)
                    "EMOJI" -> KeySpec("☺", "", KeyAction.LAYER_EMOJI, 1.15f, true)
                    "IME" -> KeySpec("🌐", "", KeyAction.SWITCH_IME, 1.1f, true)
                    "SPACE" -> KeySpec("space", " ", KeyAction.SPACE, 4.4f, false)
                    "RETURN" -> KeySpec("return", "\n", KeyAction.ENTER, 1.9f, true)
                    else -> {
                        val ch = if (layer == KeyboardLayer.ALPHA && uppercase) token.uppercase() else token
                        KeySpec(ch, ch, KeyAction.CHAR, 1f, false)
                    }
                }
            }
        }
    }

    private val cachedAlphaLower = mapRows(alphaRows, KeyboardLayer.ALPHA, false)
    private val cachedAlphaUpper = mapRows(alphaRows, KeyboardLayer.ALPHA, true)
    private val cachedNumbers = mapRows(numberRows, KeyboardLayer.NUMBERS, false)
    private val cachedSymbols = mapRows(symbolRows, KeyboardLayer.SYMBOLS, false)
    private val cachedEmoji = mapRows(emojiRows, KeyboardLayer.EMOJI, false)

    fun buildRows(layer: KeyboardLayer, uppercase: Boolean): List<List<KeySpec>> {
        return when (layer) {
            KeyboardLayer.ALPHA -> if (uppercase) cachedAlphaUpper else cachedAlphaLower
            KeyboardLayer.NUMBERS -> cachedNumbers
            KeyboardLayer.SYMBOLS -> cachedSymbols
            KeyboardLayer.EMOJI -> cachedEmoji
        }
    }

    fun layoutKeys(
        layer: KeyboardLayer,
        uppercase: Boolean,
        widthPx: Float,
        heightPx: Float,
        gapPx: Float,
        sidePadPx: Float
    ): List<KeyRect> {
        val rows = buildRows(layer, uppercase)
        val result = ArrayList<KeyRect>(42)
        val rowCount = rows.size
        val rowHeight = (heightPx - gapPx * (rowCount + 1)) / rowCount

        for (rIdx in 0 until rowCount) {
            val row = rows[rIdx]
            var totalWeight = 0f
            for (i in 0 until row.size) {
                totalWeight += row[i].weight
            }
            val rowPad = if (layer == KeyboardLayer.ALPHA && rIdx == 1) sidePadPx * 2.5f else sidePadPx
            val usableW = (widthPx - rowPad * 2f - gapPx * (row.size - 1)).coerceAtLeast(10f)
            val top = gapPx + rIdx * (rowHeight + gapPx)
            val bottom = top + rowHeight
            var x = rowPad
            for (i in 0 until row.size) {
                val spec = row[i]
                val kw = usableW * (spec.weight / totalWeight)
                result.add(KeyRect(spec, x, top, x + kw, bottom))
                x += kw + gapPx
            }
        }
        return result
    }

    fun hitTest(keys: List<KeyRect>, x: Float, y: Float): KeyRect? {
        if (keys.isEmpty() || !x.isFinite() || !y.isFinite()) return null
        var rowHeight = 0f
        for (i in 0 until keys.size) {
            val k = keys[i]
            if (rowHeight <= 0f) {
                rowHeight = (k.bottom - k.top).coerceAtLeast(1f)
            }
            if (x >= k.left && x <= k.right && y >= k.top && y <= k.bottom) {
                return k
            }
        }

        // Snap to nearest key within the same row across inter-key gaps or edge margins
        val maxHorizSnap = rowHeight * 0.75f
        var bestSameRow: KeyRect? = null
        var bestSameRowDx = Float.MAX_VALUE
        for (i in 0 until keys.size) {
            val k = keys[i]
            if (y >= k.top && y <= k.bottom) {
                val dx = when {
                    x < k.left -> k.left - x
                    x > k.right -> x - k.right
                    else -> 0f
                }
                if (dx <= maxHorizSnap && dx < bestSameRowDx) {
                    bestSameRowDx = dx
                    bestSameRow = k
                }
            }
        }
        if (bestSameRow != null) return bestSameRow

        // Snap across small vertical gaps between rows or top/bottom row edges
        val maxVertSnap = rowHeight * 0.6f
        var bestAny: KeyRect? = null
        var bestDistSq = Float.MAX_VALUE
        for (i in 0 until keys.size) {
            val k = keys[i]
            val dx = when {
                x < k.left -> k.left - x
                x > k.right -> x - k.right
                else -> 0f
            }
            val dy = when {
                y < k.top -> k.top - y
                y > k.bottom -> y - k.bottom
                else -> 0f
            }
            if (dx <= maxHorizSnap && dy <= maxVertSnap) {
                val distSq = dx * dx + dy * dy
                if (distSq < bestDistSq) {
                    bestDistSq = distSq
                    bestAny = k
                }
            }
        }
        return bestAny
    }
}
