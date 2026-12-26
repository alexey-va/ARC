package ru.arc.helpcenter

/** Search the compact label too, but never attach it to a renamed or retranslated entry. */
internal object PylonNames {
    private val compact = requireNotNull(javaClass.getResourceAsStream("/pylon/short-names.tsv"))
        .bufferedReader(Charsets.UTF_8).useLines { rows ->
            rows.associate {
                val (id, name, label) = it.split('\t')
                id to (name to label)
            }
        }

    fun short(id: String, name: String): String? = compact[id]?.takeIf { it.first == name }?.second

    fun matches(id: String, name: String, needle: String, original: String? = null): Boolean =
        needle in normalizePylon(name) || (original != null && needle in normalizePylon(original)) ||
            short(id, name)?.let { needle in normalizePylon(it) } == true
}
