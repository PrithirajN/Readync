package io.github.prithirajn.readync.source

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** KOnnotation's labels and Pencil's handwritten notes, from small made-up files in their formats. */
class KoPluginsTest {
    private val preset = """
        {"format": 1, "id": "mine", "name": {"en": "Mine"},
         "types": [
           {"slot": 2, "enabled": true, "name": {"en": "felt", "pt": "senti"},
            "labels": [{"color": "yellow", "label": {"en": "lol", "pt": "kkkk"}}, {"color": "lilac", "label": {"en": "loved it"}}]},
           {"slot": 1, "enabled": false, "name": {"en": "off"}, "labels": [{"color": "red", "label": {"en": "x"}}]}
         ]}
    """.trimIndent()

    @Test fun namesAHighlightByStyleAndColour() {
        val p = KoLabels.parse(preset)!!
        val presets = mapOf(p.id to p)
        assertEquals("felt \u203A lol", KoLabels.tagOf(presets, "mine", null, "underscore", "yellow"))
        // A preset colour stored under KOReader's own name.
        assertEquals("felt \u203A loved it", KoLabels.tagOf(presets, null, "mine", "underscore", "purple"))
        // A type that's switched off, a colour not named, and no preset: no name.
        assertNull(KoLabels.tagOf(presets, "mine", null, "lighten", "red"))
        assertNull(KoLabels.tagOf(presets, "mine", null, "underscore", "blue"))
        assertNull(KoLabels.tagOf(presets, null, null, "underscore", "yellow"))
        assertEquals("senti \u203A kkkk", KoLabels.tagOf(mapOf("mine" to KoLabels.parse(preset, "pt")!!), "mine", null, "underscore", "yellow"))
    }

    @Test fun keepsPresetsInExtras() {
        val extras = KoLabels.intoExtras(emptyMap(), listOf(preset, "not json"), "mine")
        assertEquals("mine", extras[KoLabels.EXTRA_DEFAULT])
        assertTrue(KoLabels.fromExtras(extras).containsKey("mine"))
    }

    @Test fun readsTheBooksPresetAndCleansStickers() {
        val lua = """
            return {
                ["konnotation_preset"] = "mine",
                ["annotations"] = {
                    [1] = {
                        ["color"] = "yellow",
                        ["datetime"] = "2026-12-20 10:00:00",
                        ["drawer"] = "underscore",
                        ["note"] = "so funny\n[sticker: cats/grin.png]",
                        ["pos0"] = "/body/DocFragment[3]/body/p[2]/text().0",
                        ["pos1"] = "/body/DocFragment[3]/body/p[2]/text().20",
                        ["text"] = "A passage",
                    },
                },
            }
        """.trimIndent()
        val f = KoSidecar.parse("local:/Books/x.sdr/metadata.epub.lua", lua)!!
        assertEquals("mine", f.labelPreset)
        val a = f.annotations.single()
        assertEquals("underscore", a.drawer)
        assertEquals("yellow", a.color)
        assertEquals("so funny", a.note)
        assertNull(KoLabels.withoutSticker("[figurinha: p/a.png]"))
    }

    @Test fun readsPencilNotes() {
        val lua = """
            return {
                ["annotation_groups"] = {
                    [1] = {
                        ["datetime"] = 1766000000,
                        ["datetime_last"] = 1766000100,
                        ["id"] = "pencil_20261217_4",
                        ["image_path"] = "pencil_20261217_4.jpg",
                        ["page"] = 12,
                        ["tool"] = "pen",
                        ["xpointer"] = "/body/DocFragment[5]/body/p[3]/text().10",
                    },
                    [2] = {
                        ["id"] = "pencil_x",
                        ["image_path"] = "../../etc/passwd",
                        ["page"] = 3,
                        ["tool"] = "highlighter",
                    },
                },
                ["strokes"] = {},
                ["version"] = 4,
            }
        """.trimIndent()
        val notes = KoPencil.parse(lua)
        assertEquals(2, notes.size)
        assertEquals(1766000100L, notes[0].time)
        assertEquals(4, notes[0].spine)
        assertEquals("pencil_20261217_4.jpg", notes[0].image)
        assertTrue(notes[1].highlighter)
        assertNull(notes[1].image)
        val id = KoPencil.clipId("local:/Books/x.sdr/metadata.epub.lua", "pencil_x")
        assertTrue(KoPencil.isNote(id))
    }

    @Test fun findsStickers() {
        assertEquals("cats/grin", KoStickers.refOf("so funny\n[sticker: cats/grin]"))
        assertEquals("Reações/Feliz", KoStickers.refOf("[figurinha: Reações/Feliz]"))
        assertNull(KoStickers.refOf("no sticker [here]"))
        // A note's ref and the file on the reader meet on the same key, whatever the case, accents or extension.
        assertEquals(KoStickers.keyOf("Reações/Feliz"), KoStickers.keyOfFile("/mnt/onboard/.adds/koreader/konnotation/figurinhas/reacoes/feliz.PNG"))
        assertEquals(KoStickers.keyOf("minhas/star"), KoStickers.keyOfFile("/koreader/konnotation/figurinhas/star.png"))
        assertNull(KoStickers.keyOfFile("/koreader/konnotation/figurinhas/pack/a.svg"))
        assertNull(KoStickers.keyOfFile("/Books/cover.png"))
        val paths = KoStickers.mineFirst(listOf("/k/plugins/konnotation.koplugin/figurinhas/p/a.png", "/k/konnotation/figurinhas/p/a.png"))
        assertTrue(paths.first().startsWith("/k/konnotation/"))
    }

    @Test fun labelsShowAsChosen() {
        val tag = "felt \u203A lol"
        assertEquals(tag, KoPluginPrefs.shown(emptyMap(), tag))
        assertEquals("lol", KoPluginPrefs.shown(mapOf(KoPluginPrefs.LABELS to "label"), tag))
        assertEquals("felt", KoPluginPrefs.shown(mapOf(KoPluginPrefs.LABELS to "category"), tag))
        assertNull(KoPluginPrefs.shown(mapOf(KoPluginPrefs.LABELS to "off"), tag))
        assertEquals("Handwritten", KoPluginPrefs.shown(mapOf(KoPluginPrefs.LABELS to "off"), "Handwritten"))
    }

    @Test fun kopencilsFileComesFirst() {
        assertEquals(KoPencil.KOFILE, KoPencil.FILES.first())
        assertTrue(KoPencil.FILE in KoPencil.FILES)
    }
}
