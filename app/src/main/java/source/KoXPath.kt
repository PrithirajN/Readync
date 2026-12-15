package io.github.prithirajn.readync.source

/**
 * KOReader positions as the rest of Readync reads them. KOReader's CREngine DOM 20260812 writes an index on
 * each body ("/body[1]/DocFragment[3]/body[1]/p[5]/text().12"); older ones write none. Both are the same
 * place, so the index is dropped, as CrossPoint's firmware does (normalizeEpubBodies, crosspoint-reader 83e76c7).
 * "…/body.0" (the very start of a chapter) is read as the chapter's body.
 */
object KoXPath {
    private val ROOT = Regex("""^/body\[1]/DocFragment\[""")
    private val INNER = Regex("""^(/body/DocFragment\[\d+])/body\[1](?=$|[/.])""")
    private val START = Regex("""^(/body/DocFragment\[\d+]/body)\.0$""")

    fun normalize(xpath: String): String {
        var x = xpath.trim()
        x = ROOT.replace(x, "/body/DocFragment[")
        x = INNER.replace(x, "$1/body")
        x = START.replace(x, "$1")
        return x
    }
}
