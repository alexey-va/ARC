package ru.arc.weaving

/** One ASCII digit per control. Order and choice indices are part of the v2 item format. */
internal enum class PotteryField(val label: String, vararg val names: String) {
    SHAPE("Форма", "Амфора", "Чаша", "Кувшин", "Бутыль", "Ваза", "Горшок"),
    HEIGHT("Высота"),
    BASE("Основание"),
    BELLY("Бока"),
    SHOULDERS("Плечики"),
    NECK("Горло"),
    RIM("Край"),
    HANDLES("Ручки", "Без ручек", "Одна", "Две", "Ушки", "Скобы"),
    GLAZE("Глазурь", "Бирюза", "Фарфор", "Корица", "Полночь", "Сакура", "Мёд", "Малахит", "Сирень"),
    PATTERN("Орнамент", "Гладь", "Ромбы", "Волна", "Лотос", "Меандр", "Пояски"),
    ACCENT("Акцент", "Золото", "Кобальт", "Сливки", "Коралл", "Лагуна", "Графит", "Мята", "Медь"),
    FOOT("Ножка", "Плоская", "Кольцо", "Рюмка", "Раструб");

    val count = if (names.isEmpty()) 7 else names.size
}

internal data class PotteryDesign(private val digits: String = "043333320101") {
    init { require(valid(digits)) }

    operator fun get(field: PotteryField) = digits[field.ordinal] - '0'

    fun adjust(field: PotteryField, step: Int): PotteryDesign {
        val n = Math.floorMod(this[field] + step % field.count, field.count)
        return copy(digits = digits.replaceRange(field.ordinal, field.ordinal + 1, n.toString()))
    }

    fun value(field: PotteryField): String {
        val n = this[field]
        return field.names.getOrNull(n) ?: "${n + 1}/${field.count}"
    }

    /** New wheel choices compose an entire silhouette or palette. Never normalise an existing item. */
    fun nextForm(): PotteryDesign {
        val shape = (this[PotteryField.SHAPE] + 1) % presets.size
        val form = if (shape == jug[PotteryField.SHAPE]) jug else presets[shape]
        return form.withValue(PotteryField.GLAZE, this[PotteryField.GLAZE])
            .withValue(PotteryField.ACCENT, this[PotteryField.ACCENT])
            .withValue(PotteryField.PATTERN, this[PotteryField.PATTERN])
    }

    fun nextGlaze(): PotteryDesign {
        val next = adjust(PotteryField.GLAZE, 1)
        return next.withValue(PotteryField.ACCENT, trims[next[PotteryField.GLAZE]])
    }

    private fun withValue(field: PotteryField, value: Int) = adjust(field, value - this[field])

    val title get() = "${value(PotteryField.SHAPE)} «${value(PotteryField.GLAZE)}»"

    fun encode() = PREFIX + digits

    fun draw(f: ExhibitFrame, product: Boolean, phase: Double) {
        if (!product) f.potteryWheel(phase)
        drawVessel(f, product, phase)
    }

    fun drawSample(f: ExhibitFrame, key: String, x: Double, y: Double, z: Double, scale: Double) =
        drawSmallVessel(f, key, x, y, z, scale)

    companion object {
        private const val PREFIX = "v2-"
        val jug = PotteryDesign("233432420101")
        // Gold, cobalt, cream, gold, copper, graphite, gold and cream in the order of the eight glazes.
        private val trims = intArrayOf(0, 1, 2, 0, 7, 5, 0, 2)
        val presets = listOf(
            PotteryDesign(),                // Амфора «Бирюза»
            PotteryDesign("123444401212"),  // Чаша «Фарфор»
            PotteryDesign("233432412321"),  // Кувшин «Корица»
            PotteryDesign("352311203503"),  // Бутыль «Полночь»
            PotteryDesign("452224504332"),  // Ваза «Сакура»
            PotteryDesign("514544335440"),  // Горшок «Мёд»
        )

        private fun valid(s: String) = s.length == PotteryField.entries.size &&
            PotteryField.entries.all { s[it.ordinal] - '0' in 0 until it.count }

        fun decode(raw: String): PotteryDesign? {
            if (raw.length != PREFIX.length + PotteryField.entries.size || !raw.startsWith(PREFIX)) return null
            return raw.drop(PREFIX.length).takeIf(::valid)?.let(::PotteryDesign)
        }
    }
}
