package io.github.prithirajn.readync.sync

import io.github.prithirajn.readync.data.Book
import io.github.prithirajn.readync.data.Snapshot

/**
 * The language a book's pages are printed in, for reading a photo of one. Books in the Latin alphabet
 * need nothing. For any other script the pages are read by Tesseract (open source, on the phone) with
 * that language's file, fetched once. Set once per book; until then it's guessed from the title's script.
 */
object PageLang {
    /** [code]: Tesseract's name for it. [bytes] and [sha256] of its file, checked when it's fetched. */
    data class Lang(val code: String, val name: String, val script: Character.UnicodeScript, val bytes: Int, val sha256: String) {
        val size: String get() = String.format(java.util.Locale.ROOT, "%.1f MB", bytes / 1_000_000.0)
        val rightToLeft: Boolean get() = script == Character.UnicodeScript.ARABIC || script == Character.UnicodeScript.HEBREW
    }

    /** What's kept for a book you said is in the Latin alphabet. */
    const val LATIN = "latin"
    private const val KEY = "pagelang."

    /** The release of Tesseract's language files these sizes and fingerprints are for. */
    const val FILES = "https://raw.githubusercontent.com/tesseract-ocr/tessdata_fast/4.1.0/"

    val all: List<Lang> = listOf(
        Lang("hin", "Hindi", Character.UnicodeScript.DEVANAGARI, 1_122_751, "4c73ffc59d497c186b19d1e90f5d721d678ea6b2e277b719bee4e2af12271825"),
        Lang("mar", "Marathi", Character.UnicodeScript.DEVANAGARI, 2_118_233, "0ba3f2d116972e72fe9e176bc84c38e81dfb6670f4ed1f7f6c8e16a27da7cb61"),
        Lang("nep", "Nepali", Character.UnicodeScript.DEVANAGARI, 1_002_911, "280ba9450b4f21afbf5985e0de87857b75a972577c50ef0603c141ddde4f1cb8"),
        Lang("san", "Sanskrit", Character.UnicodeScript.DEVANAGARI, 12_404_677, "a399958921c64e7d2319369ade1e74b4db2577744ac5bfeabd16663cf743b91c"),
        Lang("ben", "Bengali", Character.UnicodeScript.BENGALI, 855_841, "31163084c279aaebd376216f0c3d5c17ad4b5fee8db49dae79c20000b5de5964"),
        Lang("asm", "Assamese", Character.UnicodeScript.BENGALI, 2_045_427, "299c7f6135ac72ca4820d4c39e3cf65b32b24127fc78c4938d11153adbb9fa77"),
        Lang("ori", "Odia", Character.UnicodeScript.ORIYA, 1_480_066, "36f3135e61d501a3acfad41f5fe60b8e791274fff4c5375c969fdcca980cdbac"),
        Lang("guj", "Gujarati", Character.UnicodeScript.GUJARATI, 1_418_394, "fa69658614b4946a9afae8853d67e0689838803dfa3d12c2e35ec53ee6f8df34"),
        Lang("pan", "Punjabi", Character.UnicodeScript.GURMUKHI, 497_721, "1ec0907fc3534065ea9ae190c6bb7ec9e5c74fd9d2fa996aaec7407f11ad8131"),
        Lang("tam", "Tamil", Character.UnicodeScript.TAMIL, 3_237_963, "d02fbec24be4b07e32e80d0ccfc3b6b67a3c5d61c9d0a7c8532677990912c6ec"),
        Lang("tel", "Telugu", Character.UnicodeScript.TELUGU, 2_769_654, "d10691fddd5b67802e1c12800ebb321d3b8bcd8d24a2ac3ff206f93188c04ab5"),
        Lang("kan", "Kannada", Character.UnicodeScript.KANNADA, 3_608_331, "bd31e6b6ae93271e3bcf5383d306d8eefbb91542937cd6d735a5930c970e61d8"),
        Lang("mal", "Malayalam", Character.UnicodeScript.MALAYALAM, 5_275_996, "bd05cbf1b197e7810d2903419aedb06f9ef77bfedf50b358673c1d18d707cdb4"),
        Lang("sin", "Sinhala", Character.UnicodeScript.SINHALA, 1_727_413, "bc75c6df2375a30c9f7e759fa7d4b58ae3ecf9ce72668a702d01acb13e551422"),
        Lang("urd", "Urdu", Character.UnicodeScript.ARABIC, 1_398_718, "62e8250ce2a994106e313a82e26a516a39e2cf159d0ce3c5b5008387fd0d555f"),
        Lang("snd", "Sindhi", Character.UnicodeScript.ARABIC, 1_694_035, "f25cae3b325b0a6dc4dd5d8aeb3ac40b129a18bdd92666317022ee198f7878a7"),
        Lang("ara", "Arabic", Character.UnicodeScript.ARABIC, 1_432_056, "e3206d3dc87fd50c24a0fb9f01838615911d25168f4e64415244b67d2bb3e729"),
        Lang("fas", "Persian", Character.UnicodeScript.ARABIC, 431_500, "db1c0a91208aff00d3cf1ed2c1d23f76419afd5f024688b4f71adc3f2ce4a505"),
        Lang("heb", "Hebrew", Character.UnicodeScript.HEBREW, 961_404, "11f9e43ab227f786352a50f75c94c2e9906f1baba86d93276da19da7ce0904db"),
        Lang("rus", "Russian", Character.UnicodeScript.CYRILLIC, 3_861_738, "e16e5e036cce1d9ec2b00063cf8b54472625b9e14d893a169e2b0dedeb4df225"),
        Lang("ukr", "Ukrainian", Character.UnicodeScript.CYRILLIC, 3_825_102, "d59e53e2bded32f4445f124b4b00240fcac7e8044c003ab822ccb94f0b3db59b"),
        Lang("bul", "Bulgarian", Character.UnicodeScript.CYRILLIC, 1_675_212, "aebc9b0fcc8cfaf8a9f38a02bb7b85052bd850744696a2c11cf0081820e5b21e"),
        Lang("srp", "Serbian", Character.UnicodeScript.CYRILLIC, 2_149_931, "aa41ae3d9cc705e60d398ab38a5c3cc8b772c0d420c7d4f0859beb13d0e321b6"),
        Lang("kaz", "Kazakh", Character.UnicodeScript.CYRILLIC, 4_734_644, "fcc01eed3815a42b9c6321c4c9d3606f39b166cbf95ade98b7d8d12063eae53d"),
        Lang("mon", "Mongolian", Character.UnicodeScript.CYRILLIC, 2_137_042, "a151a3806d61ac43619cd383896d551ba5c3b07388ffec6fc83c8c604d677570"),
        Lang("ell", "Greek", Character.UnicodeScript.GREEK, 1_419_514, "4fba8a0b461038d51f1c20d043d4f2ac38c4e778f1b90830847f7bd8fa3ba726"),
        Lang("chi_sim", "Chinese, simplified", Character.UnicodeScript.HAN, 2_469_156, "a5fcb6f0db1e1d6d8522f39db4e848f05984669172e584e8d76b6b3141e1f730"),
        Lang("chi_tra", "Chinese, traditional", Character.UnicodeScript.HAN, 2_366_642, "529c5b5797d64b126065cd55f2bb4c7fd7b15790798091b1ff259941a829330b"),
        Lang("jpn", "Japanese", Character.UnicodeScript.HIRAGANA, 2_471_260, "1f5de9236d2e85f5fdf4b3c500f2d4926f8d9449f28f5394472d9e8d83b91b4d"),
        Lang("kor", "Korean", Character.UnicodeScript.HANGUL, 1_677_415, "6b85e11d9bbf07863b97b3523b1b112844c43e713df8b66418a081fd1060b3b2"),
        Lang("tha", "Thai", Character.UnicodeScript.THAI, 1_072_600, "294227cc2d1292b0acb28d61d4115c88252b96d466ca90b417cf4cf0c67bf07c"),
        Lang("mya", "Burmese", Character.UnicodeScript.MYANMAR, 4_640_561, "02aa6c25cfe9e583fa7b5d4131eac948f962308983f0f397df077dea58212b03"),
        Lang("khm", "Khmer", Character.UnicodeScript.KHMER, 1_446_926, "47f110575341b322052f3becbefee61a3ecf1ef549352b5d4d33d28afe30d099"),
        Lang("lao", "Lao", Character.UnicodeScript.LAO, 6_386_744, "20124962e93e68121e02c49a949d1f9df5db87dd62e5e4aa578362ca532444f8"),
        Lang("kat", "Georgian", Character.UnicodeScript.GEORGIAN, 2_524_769, "557abb6f1c68bc1b286f1bdd00bb6b82f85a427a91899807dab6c2f6c7986731"),
        Lang("hye", "Armenian", Character.UnicodeScript.ARMENIAN, 3_463_717, "b701d0d95799a716143dedb0197504e56f27a1bb133d6607ff5778c6988cb67c"),
        Lang("amh", "Amharic", Character.UnicodeScript.ETHIOPIC, 5_470_094, "3ec3311833a108e07d58a1152b00c0cf1848752e4f85769d46e8ca2b718a2ccc"),
    )

    fun byCode(code: String?): Lang? = all.firstOrNull { it.code == code }

    /** [b]'s page language: the one you set, else guessed from its title; null for the Latin alphabet. */
    fun of(s: Snapshot, b: Book): Lang? = when (val set = s.extras[KEY + b.document]) {
        null -> guess(b.title)
        LATIN -> null
        else -> byCode(set)
    }

    fun set(s: Snapshot, document: String, code: String): Snapshot = s.copy(extras = s.extras + (KEY + document to code))

    /** The first language of the script most of [title]'s letters are in; null when that's Latin. */
    fun guess(title: String?): Lang? {
        val scripts = title.orEmpty().codePoints().toArray().filter { Character.isLetter(it) }.map { Character.UnicodeScript.of(it) }
        if (scripts.isEmpty()) return null
        // Kana anywhere is Japanese, however much of it is in Chinese characters.
        if (scripts.any { it == Character.UnicodeScript.HIRAGANA || it == Character.UnicodeScript.KATAKANA }) return byCode("jpn")
        val most = scripts.groupingBy { it }.eachCount().maxByOrNull { it.value }!!.key
        return all.firstOrNull { it.script == most }
    }

    /** Any script's own digits as 0-9 (\u0969\u096A is 34). */
    fun digits(text: String): String = buildString { for (c in text) { val d = if (c.isDigit()) Character.digit(c, 10) else -1; append(if (d >= 0) '0' + d else c) } }

    private val gaps = Regex("(?<=[\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}\u3001\u3002\u300C-\u300F\uFF01-\uFF1F]) +(?=[\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}\u3001\u3002\u300C-\u300F\uFF01-\uFF1F])")

    /** Chinese and Japanese are written without spaces: the ones left between words and lines taken out. */
    fun unspaced(text: String): String = gaps.replace(text, "")
}
